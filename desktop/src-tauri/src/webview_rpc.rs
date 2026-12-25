//! Reverse-RPC loopback HTTP server backing `android.webkit.WebView` inside the isolated JVM bridge.
//!
//! Each `wv-*` instance maps to a hidden, unprivileged Tauri `WebviewWindow` (zero Tauri IPC
//! capability because `capabilities/default.json` restricts IPC to `"main"`).
//! ALL Tauri GUI operations (`build`, `navigate`, `eval`, `cookies_for_url`, `destroy`) are
//! marshalled onto the main UI thread via `AppHandle::run_on_main_thread` + `oneshot` channel
//! for GTK/WebKitGTK (Linux) and WebView2 COM STA (Windows) safety.
//! Subresource URLs (`fetch`, `XMLHttpRequest`, media tags, `PerformanceObserver`) are captured
//! via an injected script and returned alongside real cookies so extensions such as `animeq`,
//! `streambetter`, and `mangafire` receive `shouldInterceptRequest` replays.
//! `evaluateJavascript` results return via `on_document_title_changed` (CSP-proof).

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use rand::RngCore;
use serde_json::{json, Value};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex as StdMutex};
use std::time::Duration;
use tauri::webview::PageLoadEvent;
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindowBuilder};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::{oneshot, Mutex};
use url::Url;

const MAX_REQ_BYTES: usize = 2 * 1024 * 1024;
const TITLE_PREFIX: &str = "__NOX_WV_RES__:";

#[derive(Clone)]
pub struct WebViewRpcConfig {
    pub url: String,
    pub token: String,
}

struct PendingMap {
    waiters: HashMap<String, oneshot::Sender<String>>,
    load_waiters: HashMap<String, oneshot::Sender<String>>,
    current_urls: HashMap<String, String>,
}

pub struct WebViewRpcServer {
    app: AppHandle,
    data_root: PathBuf,
    config: WebViewRpcConfig,
    pending: Arc<StdMutex<PendingMap>>,
    shutdown_tx: Mutex<Option<oneshot::Sender<()>>>,
}

fn random_hex(bytes_len: usize) -> String {
    let mut b = vec![0u8; bytes_len];
    rand::thread_rng().fill_bytes(&mut b);
    hex::encode(b)
}

fn ct_eq(a: &str, b: &str) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.bytes().zip(b.bytes()) {
        diff |= x ^ y;
    }
    diff == 0
}

fn window_label_for(id: &str) -> String {
    let safe: String = id
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .take(40)
        .collect();
    format!("wv-rpc-{}", if safe.is_empty() { "default" } else { &safe })
}

fn capture_init_script() -> &'static str {
    r#"(() => {
  if (window.__noxWvInstalled) return;
  window.__noxWvInstalled = true;
  window.__noxWvReqs = [];
  window.__noxWvConsole = [];
  window.__noxJsCalls = [];
  window.__noxRegisterJsInterfaces = function(spec) {
    try {
      if (!spec || typeof spec !== 'object') return;
      for (const iface of Object.keys(spec)) {
        if (!window[iface] || typeof window[iface] !== 'object') window[iface] = {};
        const methods = spec[iface];
        if (!Array.isArray(methods)) continue;
        for (const m of methods) {
          if (typeof m !== 'string' || !m) continue;
          if (typeof window[iface][m] === 'function' && window[iface][m].__noxStub) continue;
          const fn = function() {
            const args = Array.prototype.slice.call(arguments).map(function(a) {
              if (a === null || a === undefined) return null;
              if (typeof a === 'string' || typeof a === 'number' || typeof a === 'boolean') return a;
              try { return JSON.stringify(a); } catch (_) { return String(a); }
            });
            if (window.__noxJsCalls.length < 500) {
              window.__noxJsCalls.push({ iface: iface, method: m, args: args });
            }
          };
          fn.__noxStub = true;
          window[iface][m] = fn;
        }
      }
    } catch (_) {}
  };
  const pushConsole = (level, args) => {
    try {
      if (window.__noxWvConsole.length >= 200) return;
      const msg = Array.prototype.slice.call(args).map((a) => {
        try { return typeof a === 'string' ? a : JSON.stringify(a); } catch (_) { return String(a); }
      }).join(' ');
      window.__noxWvConsole.push({ level, message: msg, sourceId: location.href || '', line: 0 });
    } catch (_) {}
  };
  for (const [m, lvl] of [['log', 'LOG'], ['info', 'LOG'], ['warn', 'WARNING'], ['error', 'ERROR']]) {
    const orig = console[m];
    if (typeof orig === 'function') {
      console[m] = function() {
        pushConsole(lvl, arguments);
        return orig.apply(console, arguments);
      };
    }
  }
  const push = (url, method, headers) => {
    try {
      if (!url || typeof url !== 'string') return;
      if (url.startsWith('data:') || url.startsWith('blob:') || url.startsWith('javascript:')) return;
      if (window.__noxWvReqs.length >= 250) return;
      window.__noxWvReqs.push({ url, method: method || 'GET', mainFrame: false, headers: headers || {} });
    } catch (_) {}
  };
  const origFetch = window.fetch;
  if (typeof origFetch === 'function') {
    window.fetch = function(input, init) {
      try {
        const u = (typeof input === 'string') ? input : (input && input.url) || '';
        const m = (init && init.method) || (input && input.method) || 'GET';
        const h = {};
        const rawH = (init && init.headers) || (input && input.headers);
        if (rawH && typeof rawH.forEach === 'function') {
          rawH.forEach((v, k) => { h[k] = String(v); });
        } else if (rawH && typeof rawH === 'object') {
          for (const k of Object.keys(rawH)) h[k] = String(rawH[k]);
        }
        push(u, String(m).toUpperCase(), h);
      } catch (_) {}
      return origFetch.apply(this, arguments);
    };
  }
  const origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(method, url) {
    try { this.__noxM = method; this.__noxU = String(url); push(this.__noxU, String(method || 'GET').toUpperCase(), {}); } catch (_) {}
    return origOpen.apply(this, arguments);
  };
  try {
    const po = new PerformanceObserver((list) => {
      for (const e of list.getEntries()) push(e.name, 'GET', {});
    });
    po.observe({ type: 'resource', buffered: true });
  } catch (_) {}
})();"#
}

async fn run_on_main<T, F>(app: &AppHandle, f: F) -> Result<T, String>
where
    T: Send + 'static,
    F: FnOnce(AppHandle) -> Result<T, String> + Send + 'static,
{
    let (tx, rx) = oneshot::channel::<Result<T, String>>();
    let app_clone = app.clone();
    app.run_on_main_thread(move || {
        let _ = tx.send(f(app_clone));
    })
    .map_err(|e| format!("Falha ao despachar para thread principal: {e}"))?;
    match tokio::time::timeout(Duration::from_secs(15), rx).await {
        Ok(Ok(res)) => res,
        Ok(Err(_)) => Err("Canal de resposta da thread principal encerrado".into()),
        Err(_) => Err("Timeout aguardando thread principal WebView".into()),
    }
}

impl WebViewRpcServer {
    pub async fn start(app: AppHandle, data_root: PathBuf) -> Result<Arc<Self>, String> {
        let listener = TcpListener::bind("127.0.0.1:0")
            .await
            .map_err(|e| format!("Falha iniciando WebView RPC loopback: {e}"))?;
        let port = listener
            .local_addr()
            .map_err(|e| format!("Falha obtendo porta WebView RPC: {e}"))?
            .port();
        let token = random_hex(24);
        let config = WebViewRpcConfig {
            url: format!("http://127.0.0.1:{port}/wv-rpc"),
            token,
        };
        let (tx, mut rx) = oneshot::channel::<()>();
        let srv = Arc::new(Self {
            app,
            data_root,
            config,
            pending: Arc::new(StdMutex::new(PendingMap {
                waiters: HashMap::new(),
                load_waiters: HashMap::new(),
                current_urls: HashMap::new(),
            })),
            shutdown_tx: Mutex::new(Some(tx)),
        });
        let srv_loop = srv.clone();
        tokio::spawn(async move {
            loop {
                tokio::select! {
                    _ = &mut rx => break,
                    acc = listener.accept() => {
                        match acc {
                            Ok((stream, _)) => {
                                let s = srv_loop.clone();
                                tokio::spawn(async move {
                                    let _ = s.handle_conn(stream).await;
                                });
                            }
                            Err(_) => break,
                        }
                    }
                }
            }
        });
        Ok(srv)
    }

    pub fn config(&self) -> WebViewRpcConfig {
        self.config.clone()
    }

    pub async fn shutdown(&self) {
        if let Some(tx) = self.shutdown_tx.lock().await.take() {
            let _ = tx.send(());
        }
        let _ = run_on_main(&self.app, |app| {
            let labels: Vec<String> = app
                .webview_windows()
                .keys()
                .filter(|k| k.starts_with("wv-rpc-"))
                .cloned()
                .collect();
            for l in labels {
                if let Some(w) = app.get_webview_window(&l) {
                    let _ = w.destroy();
                }
            }
            Ok(())
        })
        .await;
    }

    async fn handle_conn(&self, mut stream: TcpStream) -> Result<(), String> {
        let mut buf = Vec::with_capacity(4096);
        let mut tmp = [0u8; 4096];
        let header_end = loop {
            let n = stream.read(&mut tmp).await.map_err(|e| e.to_string())?;
            if n == 0 {
                return Ok(());
            }
            buf.extend_from_slice(&tmp[..n]);
            if buf.len() > MAX_REQ_BYTES + 16384 {
                write_http(&mut stream, 413, "{\"error\":\"too_large\"}").await;
                return Ok(());
            }
            if let Some(pos) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
                break pos + 4;
            }
        };
        let header_txt = String::from_utf8_lossy(&buf[..header_end]);
        let mut lines = header_txt.lines();
        let req_line = lines.next().unwrap_or("");
        let mut parts = req_line.split_whitespace();
        let method = parts.next().unwrap_or("");
        let path = parts.next().unwrap_or("");
        if method != "POST" || path != "/wv-rpc" {
            write_http(&mut stream, 404, "{\"error\":\"not_found\"}").await;
            return Ok(());
        }
        let mut content_len: usize = 0;
        let mut auth_tok = String::new();
        for line in lines {
            if let Some((k, v)) = line.split_once(':') {
                let kl = k.trim().to_ascii_lowercase();
                if kl == "content-length" {
                    content_len = v.trim().parse::<usize>().unwrap_or(0);
                } else if kl == "x-nox-wv-token" {
                    auth_tok = v.trim().to_string();
                }
            }
        }
        if !ct_eq(&auth_tok, &self.config.token) {
            write_http(&mut stream, 403, "{\"error\":\"forbidden\"}").await;
            return Ok(());
        }
        if content_len > MAX_REQ_BYTES {
            write_http(&mut stream, 413, "{\"error\":\"too_large\"}").await;
            return Ok(());
        }
        while buf.len() < header_end + content_len {
            let n = stream.read(&mut tmp).await.map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            buf.extend_from_slice(&tmp[..n]);
        }
        let body = &buf[header_end..(header_end + content_len).min(buf.len())];
        let payload: Value = match serde_json::from_slice(body) {
            Ok(v) => v,
            Err(_) => {
                write_http(&mut stream, 400, "{\"error\":\"invalid_json\"}").await;
                return Ok(());
            }
        };
        let resp = self.dispatch(payload).await;
        let resp_str = resp.to_string();
        write_http(&mut stream, 200, &resp_str).await;
        Ok(())
    }

    async fn ensure_and_navigate(
        &self,
        id: &str,
        target: Url,
        user_agent: Option<String>,
        js_interfaces: Option<Value>,
    ) -> Result<(), String> {
        let label = window_label_for(id);
        let safe_dir: String = id
            .chars()
            .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
            .take(40)
            .collect();
        let profile_dir = self
            .data_root
            .join("webview-rpc")
            .join(if safe_dir.is_empty() { "default" } else { &safe_dir });
        let pending_title = self.pending.clone();
        let pending_load = self.pending.clone();

        run_on_main(&self.app, move |app| {
            if let Some(win) = app.get_webview_window(&label) {
                win.navigate(target).map_err(|e| format!("Falha ao navegar WebView oculta: {e}"))?;
                return Ok(());
            }
            let _ = std::fs::create_dir_all(&profile_dir);
            let label_for_load = label.clone();
            let mut init_js = capture_init_script().to_string();
            if let Some(spec) = js_interfaces.filter(|v| v.is_object()) {
                let spec_json = serde_json::to_string(&spec).unwrap_or_else(|_| "{}".into());
                init_js.push_str(&format!("\ntry{{if(window.__noxRegisterJsInterfaces)window.__noxRegisterJsInterfaces({spec_json});}}catch(_){{}}"));
            }
            let mut builder =
                WebviewWindowBuilder::new(&app, &label, WebviewUrl::External(target))
                    .title("nox-wv-worker")
                    .inner_size(1280.0, 720.0)
                    .visible(false)
                    .skip_taskbar(true)
                    .data_directory(profile_dir)
                    .initialization_script(&init_js)
                    .on_document_title_changed(move |_win, title| {
                        if let Some(rest) = title.strip_prefix(TITLE_PREFIX) {
                            if let Some((nonce, json_val)) = rest.split_once(':') {
                                if let Ok(mut pm) = pending_title.lock() {
                                    if let Some(tx) = pm.waiters.remove(nonce) {
                                        let _ = tx.send(json_val.to_string());
                                    }
                                }
                            }
                        }
                    })
                    .on_page_load(move |_win, payload| {
                        if matches!(payload.event(), PageLoadEvent::Finished) {
                            let final_u = payload.url().to_string();
                            if let Ok(mut pm) = pending_load.lock() {
                                pm.current_urls.insert(label_for_load.clone(), final_u.clone());
                                if let Some(tx) = pm.load_waiters.remove(&label_for_load) {
                                    let _ = tx.send(final_u);
                                }
                            }
                        }
                    });
            if let Some(ua) = user_agent.filter(|s| !s.trim().is_empty()) {
                builder = builder.user_agent(&ua);
            }
            builder
                .build()
                .map_err(|e| format!("Falha criando WebView oculta: {e}"))?;
            Ok(())
        })
        .await
    }

    async fn eval_and_capture(&self, label: &str, script: &str, timeout: Duration) -> String {
        let nonce = random_hex(8);
        let (tx, rx) = oneshot::channel::<String>();
        if let Ok(mut pm) = self.pending.lock() {
            pm.waiters.insert(nonce.clone(), tx);
        }
        let script_lit = serde_json::to_string(script).unwrap_or_else(|_| "\"\"".into());
        let wrapper = format!(
            r#"(async () => {{
  let __r = null;
  try {{ __r = await eval({script_lit}); }} catch (_e) {{ __r = null; }}
  let __enc = "null";
  try {{ __enc = JSON.stringify(__r === undefined ? null : __r); }} catch (_e) {{ __enc = JSON.stringify(String(__r)); }}
  document.title = "{TITLE_PREFIX}{nonce}:" + __enc;
}})();"#
        );
        let lbl = label.to_string();
        let eval_res = run_on_main(&self.app, move |app| {
            let Some(win) = app.get_webview_window(&lbl) else {
                return Err("WebView não encontrada".into());
            };
            win.eval(&wrapper).map_err(|e| e.to_string())
        })
        .await;
        if eval_res.is_err() {
            if let Ok(mut pm) = self.pending.lock() {
                pm.waiters.remove(&nonce);
            }
            return "null".into();
        }
        match tokio::time::timeout(timeout, rx).await {
            Ok(Ok(v)) => v,
            _ => {
                if let Ok(mut pm) = self.pending.lock() {
                    pm.waiters.remove(&nonce);
                }
                "null".into()
            }
        }
    }

    async fn dispatch(&self, req: Value) -> Value {
        let op = req.get("op").and_then(|v| v.as_str()).unwrap_or("");
        let id = req.get("id").and_then(|v| v.as_str()).unwrap_or("default");
        let label = window_label_for(id);

        match op {
            "load_url" => {
                let raw_url = req.get("url").and_then(|v| v.as_str()).unwrap_or("");
                let parsed = match Url::parse(raw_url) {
                    Ok(u) if matches!(u.scheme(), "http" | "https") => u,
                    _ => return json!({ "error": "invalid_url" }),
                };
                let ua = req.get("userAgent").and_then(|v| v.as_str()).map(|s| s.to_string());
                let js_ifaces = req.get("jsInterfaces").cloned().filter(|v| v.is_object());
                let (ltx, lrx) = oneshot::channel::<String>();
                if let Ok(mut pm) = self.pending.lock() {
                    pm.load_waiters.insert(label.clone(), ltx);
                }
                if let Err(e) = self.ensure_and_navigate(id, parsed.clone(), ua, js_ifaces).await {
                    if let Ok(mut pm) = self.pending.lock() {
                        pm.load_waiters.remove(&label);
                    }
                    return json!({ "error": e });
                }
                let final_url = match tokio::time::timeout(Duration::from_secs(12), lrx).await {
                    Ok(Ok(u)) => u,
                    _ => {
                        if let Ok(mut pm) = self.pending.lock() {
                            pm.load_waiters.remove(&label);
                            pm.current_urls.get(&label).cloned().unwrap_or_else(|| parsed.to_string())
                        } else {
                            parsed.to_string()
                        }
                    }
                };
                tokio::time::sleep(Duration::from_millis(1200)).await;
                let lbl_ck = label.clone();
                let fu_ck = final_url.clone();
                let cookies = run_on_main(&self.app, move |app| {
                    let Some(win) = app.get_webview_window(&lbl_ck) else {
                        return Ok(String::new());
                    };
                    let out = Url::parse(&fu_ck)
                        .ok()
                        .and_then(|u| win.cookies_for_url(u).ok())
                        .map(|list| {
                            list.into_iter()
                                .map(|c| format!("{}={}", c.name(), c.value()))
                                .collect::<Vec<_>>()
                                .join("; ")
                        })
                        .unwrap_or_default();
                    Ok(out)
                })
                .await
                .unwrap_or_default();

                let reqs_raw = self
                    .eval_and_capture(
                        &label,
                        "((() => { const jc = (window.__noxJsCalls || []).splice(0, 500); return { reqs: (window.__noxWvReqs || []).slice(0, 200), console: (window.__noxWvConsole || []).slice(0, 200), jsCalls: jc }; })())",
                        Duration::from_secs(5),
                    )
                    .await;
                let captured: Value = serde_json::from_str(&reqs_raw).unwrap_or_else(|_| json!({}));
                let requests = captured.get("reqs").cloned().unwrap_or_else(|| json!([]));
                let console = captured.get("console").cloned().unwrap_or_else(|| json!([]));
                let js_calls = captured.get("jsCalls").cloned().unwrap_or_else(|| json!([]));
                json!({
                    "finalUrl": final_url,
                    "cookies": cookies,
                    "requests": requests,
                    "console": console,
                    "jsCalls": js_calls
                })
            }
            "load_data" => {
                let data = req.get("data").and_then(|v| v.as_str()).unwrap_or("");
                let mime = req.get("mimeType").and_then(|v| v.as_str()).unwrap_or("text/html");
                let enc = req.get("encoding").and_then(|v| v.as_str()).unwrap_or("UTF-8");
                let data_url = format!("data:{mime};charset={enc};base64,{}", B64.encode(data.as_bytes()));
                let Ok(parsed) = Url::parse(&data_url) else {
                    return json!({ "error": "invalid_data_url" });
                };
                let (ltx, lrx) = oneshot::channel::<String>();
                if let Ok(mut pm) = self.pending.lock() {
                    pm.load_waiters.insert(label.clone(), ltx);
                }
                match self.ensure_and_navigate(id, parsed, None, None).await {
                    Ok(()) => {
                        let _ = tokio::time::timeout(Duration::from_secs(8), lrx).await;
                        json!({ "ok": true })
                    }
                    Err(e) => {
                        if let Ok(mut pm) = self.pending.lock() {
                            pm.load_waiters.remove(&label);
                        }
                        json!({ "error": e })
                    }
                }
            }
            "eval_js" => {
                let script = req.get("script").and_then(|v| v.as_str()).unwrap_or("");
                if let Some(spec) = req.get("jsInterfaces").filter(|v| v.is_object()) {
                    let spec_json = serde_json::to_string(spec).unwrap_or_else(|_| "{}".into());
                    let _ = self.eval_and_capture(
                        &label,
                        &format!("if(window.__noxRegisterJsInterfaces)window.__noxRegisterJsInterfaces({spec_json});true"),
                        Duration::from_secs(3),
                    ).await;
                }
                let val = self.eval_and_capture(&label, script, Duration::from_secs(12)).await;
                let jc_raw = self.eval_and_capture(
                    &label,
                    "((window.__noxJsCalls || []).splice(0, 500))",
                    Duration::from_secs(3),
                ).await;
                let js_calls: Value = serde_json::from_str(&jc_raw).unwrap_or_else(|_| json!([]));
                json!({ "value": val, "jsCalls": js_calls })
            }
            "stop" => {
                let lbl = label.clone();
                let _ = run_on_main(&self.app, move |app| {
                    if let Some(win) = app.get_webview_window(&lbl) {
                        let _ = win.eval("window.stop()");
                    }
                    Ok(())
                })
                .await;
                json!({ "ok": true })
            }
            "destroy" => {
                let lbl = label.clone();
                let _ = run_on_main(&self.app, move |app| {
                    if let Some(win) = app.get_webview_window(&lbl) {
                        let _ = win.destroy();
                    }
                    Ok(())
                })
                .await;
                if let Ok(mut pm) = self.pending.lock() {
                    pm.load_waiters.remove(&label);
                    pm.current_urls.remove(&label);
                }
                let safe_dir: String = id
                    .chars()
                    .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
                    .take(40)
                    .collect();
                let profile_dir = self.data_root.join("webview-rpc").join(safe_dir);
                if profile_dir.exists() {
                    let _ = std::fs::remove_dir_all(&profile_dir);
                }
                json!({ "ok": true })
            }
            _ => json!({ "error": "unknown_op" }),
        }
    }
}

async fn write_http(stream: &mut TcpStream, status: u16, body: &str) {
    let reason = match status {
        200 => "OK",
        400 => "Bad Request",
        403 => "Forbidden",
        404 => "Not Found",
        413 => "Payload Too Large",
        _ => "Error",
    };
    let hdr = format!(
        "HTTP/1.1 {status} {reason}\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        body.len()
    );
    let _ = stream.write_all(hdr.as_bytes()).await;
    let _ = stream.write_all(body.as_bytes()).await;
    let _ = stream.flush().await;
}
