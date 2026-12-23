use serde::{Deserialize, Serialize};
use std::path::PathBuf;
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindowBuilder};
use url::Url;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncedCookie {
    pub name: String,
    pub value: String,
    pub domain: String,
    pub path: String,
    pub expires_at: i64,
    pub secure: bool,
    pub http_only: bool,
    pub host_only: bool,
}

fn validate_webview_url(raw: &str) -> Result<Url, String> {
    let trimmed = raw.trim();
    let parsed = Url::parse(trimmed).map_err(|e| format!("URL inválida: {e}"))?;
    match parsed.scheme() {
        "https" | "http" => Ok(parsed),
        other => Err(format!("Esquema não permitido na WebView: {other}")),
    }
}

pub fn source_window_label(source_id: &str) -> String {
    let safe: String = source_id
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .collect();
    format!("ext-webview-{}", if safe.is_empty() { "default" } else { &safe })
}

pub fn open_isolated_webview(
    app: &AppHandle,
    data_root: &PathBuf,
    source_id: &str,
    url_str: &str,
    title: &str,
    user_agent: Option<&str>,
) -> Result<String, String> {
    let parsed = validate_webview_url(url_str)?;
    let label = source_window_label(source_id);

    if let Some(existing) = app.get_webview_window(&label) {
        let _ = existing.navigate(parsed);
        let _ = existing.show();
        let _ = existing.set_focus();
        return Ok(label);
    }

    let safe_dir: String = source_id
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .collect();
    let data_dir = data_root
        .join("webview-profiles")
        .join(if safe_dir.is_empty() { "default" } else { &safe_dir });
    let _ = std::fs::create_dir_all(&data_dir);

    let win_title = if title.trim().is_empty() {
        "Navegador da Fonte — Project Nox".to_string()
    } else {
        format!("{title} — Project Nox")
    };

    // NOTE: External WebView windows intentionally have NO capability entry in
    // capabilities/default.json (which restricts privileged Tauri IPC to "main").
    let mut builder = WebviewWindowBuilder::new(app, &label, WebviewUrl::External(parsed))
        .title(&win_title)
        .inner_size(1100.0, 760.0)
        .min_inner_size(640.0, 480.0)
        .data_directory(data_dir)
        .incognito(false);

    if let Some(ua) = user_agent.filter(|s| !s.trim().is_empty()) {
        builder = builder.user_agent(ua);
    }

    builder
        .build()
        .map_err(|e| format!("Falha ao abrir WebView isolada: {e}"))?;
    Ok(label)
}

pub fn collect_cookies_for_url(
    app: &AppHandle,
    source_id: &str,
    url_str: &str,
) -> Result<Vec<SyncedCookie>, String> {
    let label = source_window_label(source_id);
    let win = app
        .get_webview_window(&label)
        .ok_or("WebView da fonte não está aberta.")?;
    let parsed = validate_webview_url(url_str)?;
    let cookies = win
        .cookies_for_url(parsed)
        .map_err(|e| format!("Falha ao ler cookies da sessão WebView: {e}"))?;

    let default_exp = chrono::Utc::now().timestamp_millis() + 30i64 * 24 * 3600 * 1000;
    let mut out = Vec::with_capacity(cookies.len());
    for c in cookies {
        let domain = c.domain().unwrap_or("").to_string();
        let path = c.path().unwrap_or("/").to_string();
        let secure = c.secure().unwrap_or(false);
        let http_only = c.http_only().unwrap_or(false);
        let host_only = !domain.starts_with('.');
        out.push(SyncedCookie {
            name: c.name().to_string(),
            value: c.value().to_string(),
            domain: domain.trim_start_matches('.').to_string(),
            path,
            expires_at: default_exp,
            secure,
            http_only,
            host_only,
        });
    }
    Ok(out)
}

pub fn webview_action(app: &AppHandle, source_id: &str, action: &str, url: Option<&str>) -> Result<(), String> {
    let label = source_window_label(source_id);
    let win = app
        .get_webview_window(&label)
        .ok_or("WebView da fonte não está aberta.")?;
    match action {
        "reload" => {
            win.eval("window.location.reload()").map_err(|e| e.to_string())?;
        }
        "back" => {
            win.eval("window.history.back()").map_err(|e| e.to_string())?;
        }
        "forward" => {
            win.eval("window.history.forward()").map_err(|e| e.to_string())?;
        }
        "navigate" => {
            if let Some(u) = url {
                let parsed = validate_webview_url(u)?;
                win.navigate(parsed).map_err(|e| e.to_string())?;
            }
        }
        "close" => {
            win.close().map_err(|e| e.to_string())?;
        }
        _ => return Err(format!("Ação WebView desconhecida: {action}")),
    }
    Ok(())
}

pub fn clear_webview_profile(app: &AppHandle, data_root: &PathBuf, source_id: &str) -> Result<(), String> {
    let label = source_window_label(source_id);
    if let Some(win) = app.get_webview_window(&label) {
        let _ = win.clear_all_browsing_data();
        let _ = win.close();
    }
    let safe_dir: String = source_id
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '-' || *c == '_')
        .collect();
    let data_dir = data_root
        .join("webview-profiles")
        .join(if safe_dir.is_empty() { "default" } else { &safe_dir });
    if data_dir.exists() {
        let _ = std::fs::remove_dir_all(&data_dir);
    }
    Ok(())
}
