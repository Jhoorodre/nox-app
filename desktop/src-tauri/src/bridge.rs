use crate::sandbox::{build_worker_command, check_sandbox, ResourcePaths, SandboxStatus};
use serde::Serialize;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::process::Stdio;
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
#[cfg(not(target_os = "windows"))]
use tokio::process::{Child, ChildStdin, ChildStdout};
#[cfg(target_os = "windows")]
use tokio::fs::File as TokioFile;
use tokio::sync::Mutex;

#[cfg(not(target_os = "windows"))]
enum WorkerProc {
    Tokio(Child),
}
#[cfg(target_os = "windows")]
enum WorkerProc {
    AppContainer(crate::win_appcontainer::AppContainerProcess),
}

impl WorkerProc {
    fn is_alive(&mut self) -> bool {
        match self {
            #[cfg(not(target_os = "windows"))]
            WorkerProc::Tokio(c) => matches!(c.try_wait(), Ok(None)),
            #[cfg(target_os = "windows")]
            WorkerProc::AppContainer(p) => p.is_alive(),
        }
    }
    fn pid(&self) -> Option<u32> {
        match self {
            #[cfg(not(target_os = "windows"))]
            WorkerProc::Tokio(c) => c.id(),
            #[cfg(target_os = "windows")]
            WorkerProc::AppContainer(p) => Some(p.pid),
        }
    }
    async fn kill_proc(&mut self) {
        match self {
            #[cfg(not(target_os = "windows"))]
            WorkerProc::Tokio(c) => {
                let _ = c.kill().await;
            }
            #[cfg(target_os = "windows")]
            WorkerProc::AppContainer(p) => p.kill(),
        }
    }
    async fn wait_brief(&mut self) -> Result<(), String> {
        match self {
            #[cfg(not(target_os = "windows"))]
            WorkerProc::Tokio(c) => c.wait().await.map(|_| ()).map_err(|e| e.to_string()),
            #[cfg(target_os = "windows")]
            WorkerProc::AppContainer(p) => {
                let _ = p.wait_exit_code(2000)?;
                Ok(())
            }
        }
    }
}

#[cfg(not(target_os = "windows"))]
type PipeIn = ChildStdin;
#[cfg(not(target_os = "windows"))]
type PipeOut = ChildStdout;
#[cfg(target_os = "windows")]
type PipeIn = TokioFile;
#[cfg(target_os = "windows")]
type PipeOut = TokioFile;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkerInfo {
    pub origin_hash: String,
    pub pid: Option<u32>,
    pub alive: bool,
}

struct WorkerHandle {
    child: WorkerProc,
    stdin: PipeIn,
    stdout: BufReader<PipeOut>,
    next_id: u64,
    loaded_jars: HashSet<String>,
    last_used: std::time::Instant,
    stderr_tail: Arc<Mutex<std::collections::VecDeque<String>>>,
}

pub struct BridgeManager {
    pub resources: Option<ResourcePaths>,
    pub sandbox: SandboxStatus,
    pub data_root: PathBuf,
    pub bridge_sha256: String,
    timeout_sec: u64,
    idle_sec: u64,
    max_warm_workers: usize,
    workers: Mutex<HashMap<String, Arc<Mutex<WorkerHandle>>>>,
    wv_rpc: std::sync::Mutex<Option<crate::webview_rpc::WebViewRpcConfig>>,
}

fn sha256_file_hex(path: &Path) -> String {
    match std::fs::read(path) {
        Ok(bytes) => hex::encode(Sha256::digest(&bytes)),
        Err(_) => String::new(),
    }
}

impl BridgeManager {
    pub fn new(data_root: PathBuf, resources: Option<ResourcePaths>) -> Self {
        let sandbox = check_sandbox();
        let bridge_sha256 = resources
            .as_ref()
            .map(|r| sha256_file_hex(&r.bridge_jar))
            .unwrap_or_default();
        let timeout_sec = std::env::var("NOX_BRIDGE_TIMEOUT_SEC")
            .ok()
            .and_then(|v| v.parse::<u64>().ok())
            .filter(|v| *v >= 1 && *v <= 300)
            .unwrap_or(30);
        let idle_sec = std::env::var("NOX_BRIDGE_IDLE_SEC")
            .ok()
            .and_then(|v| v.parse::<u64>().ok())
            .unwrap_or(180);
        let max_warm_workers = std::env::var("NOX_BRIDGE_MAX_WORKERS")
            .ok()
            .and_then(|v| v.parse::<usize>().ok())
            .filter(|v| *v >= 1 && *v <= 16)
            .unwrap_or(4);
        Self {
            resources,
            sandbox,
            data_root,
            bridge_sha256,
            timeout_sec,
            idle_sec,
            max_warm_workers,
            workers: Mutex::new(HashMap::new()),
            wv_rpc: std::sync::Mutex::new(None),
        }
    }

    pub fn set_webview_rpc_config(&self, cfg: crate::webview_rpc::WebViewRpcConfig) {
        if let Ok(mut g) = self.wv_rpc.lock() {
            *g = Some(cfg);
        }
    }

    fn get_webview_rpc_config(&self) -> Option<crate::webview_rpc::WebViewRpcConfig> {
        self.wv_rpc.lock().ok().and_then(|g| g.clone())
    }

    pub fn origin_hash(trust_origin: &str) -> String {
        let h = Sha256::digest(trust_origin.as_bytes());
        hex::encode(&h[..8])
    }

    pub fn ext_jars_dir(&self, origin_hash: &str) -> PathBuf {
        self.data_root.join("extensions").join(origin_hash)
    }

    pub fn sandbox_data_dir(&self, origin_hash: &str) -> PathBuf {
        self.data_root.join("sandbox").join(origin_hash)
    }

    pub async fn active_workers(&self) -> Vec<WorkerInfo> {
        let map = self.workers.lock().await;
        let mut out = Vec::new();
        for (k, w_arc) in map.iter() {
            if let Ok(mut w) = w_arc.try_lock() {
                let alive = w.child.is_alive();
                out.push(WorkerInfo {
                    origin_hash: k.clone(),
                    pid: w.child.pid(),
                    alive,
                });
            } else {
                out.push(WorkerInfo {
                    origin_hash: k.clone(),
                    pid: None,
                    alive: true,
                });
            }
        }
        out
    }

    async fn get_or_spawn(&self, origin_hash: &str) -> Result<Arc<Mutex<WorkerHandle>>, String> {
        let res = self
            .resources
            .as_ref()
            .ok_or("Recursos JRE/bridge não disponíveis.")?;
        let mut map = self.workers.lock().await;
        if let Some(existing) = map.get(origin_hash) {
            let dead = {
                let mut guard = existing.lock().await;
                let alive = guard.child.is_alive();
                if alive {
                    guard.last_used = std::time::Instant::now();
                }
                !alive
            };
            if !dead {
                return Ok(existing.clone());
            }
            map.remove(origin_hash);
        }

        // Prune dead workers and evict least-recently-used idle worker when pool is full
        let mut dead_keys = Vec::new();
        let mut lru_candidate: Option<(String, std::time::Instant)> = None;
        for (k, w_arc) in map.iter() {
            if let Ok(mut w) = w_arc.try_lock() {
                if !w.child.is_alive() {
                    dead_keys.push(k.clone());
                } else if lru_candidate.as_ref().map(|(_, ts)| w.last_used < *ts).unwrap_or(true) {
                    lru_candidate = Some((k.clone(), w.last_used));
                }
            }
        }
        for k in dead_keys {
            map.remove(&k);
        }
        if map.len() >= self.max_warm_workers {
            if let Some((evict_key, _)) = lru_candidate {
                if let Some(evicted) = map.remove(&evict_key) {
                    tokio::spawn(async move {
                        let mut w = evicted.lock().await;
                        let _ = w.stdin.write_all(b"{\"id\":0,\"method\":\"shutdown\",\"params\":{}}\n").await;
                        let _ = w.stdin.flush().await;
                        if tokio::time::timeout(Duration::from_secs(2), w.child.wait_brief()).await.is_err() {
                            w.child.kill_proc().await;
                            let _ = w.child.wait_brief().await;
                        }
                    });
                }
            }
        }

        let origin_data = self.sandbox_data_dir(origin_hash);
        let ext_dir = self.ext_jars_dir(origin_hash);
        let stderr_tail: Arc<Mutex<std::collections::VecDeque<String>>> =
            Arc::new(Mutex::new(std::collections::VecDeque::with_capacity(40)));

        let wv_cfg = self.get_webview_rpc_config();
        let wv_pair = wv_cfg.as_ref().map(|c| (c.url.as_str(), c.token.as_str()));

        #[cfg(not(target_os = "windows"))]
        let (child, stdin, stdout) = {
            let mut cmd = build_worker_command(res, &self.sandbox, &origin_data, &ext_dir, self.idle_sec, wv_pair)?;
            cmd.stdin(Stdio::piped())
                .stdout(Stdio::piped())
                .stderr(Stdio::piped())
                .kill_on_drop(true);
            let mut c = cmd
                .spawn()
                .map_err(|e| format!("Falha ao iniciar processo JVM isolado: {e}"))?;
            let si = c.stdin.take().ok_or("Falha ao abrir stdin do worker")?;
            let so = c.stdout.take().ok_or("Falha ao abrir stdout do worker")?;
            if let Some(stderr) = c.stderr.take() {
                let tail_clone = stderr_tail.clone();
                tokio::spawn(async move {
                    let mut reader = BufReader::new(stderr).lines();
                    while let Ok(Some(line)) = reader.next_line().await {
                        let lower = line.to_ascii_lowercase();
                        if lower.contains("cookie") || lower.contains("password") || lower.contains("senha") || lower.contains("authorization") || lower.contains("token") {
                            continue;
                        }
                        let clipped: String = line.chars().take(240).collect();
                        let mut q = tail_clone.lock().await;
                        if q.len() >= 40 {
                            q.pop_front();
                        }
                        q.push_back(clipped);
                    }
                });
            }
            (WorkerProc::Tokio(c), si, so)
        };

        #[cfg(target_os = "windows")]
        let (child, stdin, stdout) = {
            std::fs::create_dir_all(&origin_data).map_err(|e| e.to_string())?;
            std::fs::create_dir_all(&ext_dir).map_err(|e| e.to_string())?;
            let mut args = vec![
                "-Dfile.encoding=UTF-8".into(),
                "-Xmx256m".into(),
                "-Xss8m".into(),
                format!("-Duser.home={}", origin_data.display()),
            ];
            if let Some((url, token)) = wv_pair {
                args.push(format!("-Dnox.wv.rpc.url={url}"));
                args.push(format!("-Dnox.wv.rpc.token={token}"));
            }
            args.extend([
                "-jar".into(),
                res.bridge_jar.to_string_lossy().into_owned(),
                "--serve".into(),
                "--data-dir".into(),
                origin_data.to_string_lossy().into_owned(),
                "--idle-sec".into(),
                self.idle_sec.to_string(),
            ]);
            let mut proc = crate::win_appcontainer::spawn_jvm_in_appcontainer(
                "ProjectNox.ExtWorker",
                "Project Nox Extension Worker",
                true,
                &[res.jre_dir.as_path(), res.bridge_dir.as_path(), ext_dir.as_path()],
                &[origin_data.as_path()],
                &res.jre_java,
                &args,
            )?;
            let si = TokioFile::from_std(proc.stdin.take().ok_or("Falha abrindo stdin AppContainer")?);
            let so = TokioFile::from_std(proc.stdout.take().ok_or("Falha abrindo stdout AppContainer")?);
            if let Some(se) = proc.stderr.take() {
                let se_async = TokioFile::from_std(se);
                let tail_clone = stderr_tail.clone();
                tokio::spawn(async move {
                    let mut reader = BufReader::new(se_async).lines();
                    while let Ok(Some(line)) = reader.next_line().await {
                        let lower = line.to_ascii_lowercase();
                        if lower.contains("cookie") || lower.contains("password") || lower.contains("senha") || lower.contains("authorization") || lower.contains("token") {
                            continue;
                        }
                        let clipped: String = line.chars().take(240).collect();
                        let mut q = tail_clone.lock().await;
                        if q.len() >= 40 {
                            q.pop_front();
                        }
                        q.push_back(clipped);
                    }
                });
            }
            (WorkerProc::AppContainer(proc), si, so)
        };

        let handle = Arc::new(Mutex::new(WorkerHandle {
            child,
            stdin,
            stdout: BufReader::new(stdout),
            next_id: 1,
            loaded_jars: HashSet::new(),
            last_used: std::time::Instant::now(),
            stderr_tail,
        }));
        map.insert(origin_hash.to_string(), handle.clone());
        Ok(handle)
    }

    async fn send_rpc(
        &self,
        origin_hash: &str,
        method: &str,
        params: Value,
    ) -> Result<Value, String> {
        let handle = self.get_or_spawn(origin_hash).await?;
        let mut w = handle.lock().await;
        let id = w.next_id;
        w.next_id += 1;
        let line = serde_json::to_string(&json!({
            "id": id,
            "method": method,
            "params": params
        }))
        .map_err(|e| format!("Erro serializando RPC: {e}"))?;

        let timeout = Duration::from_secs(self.timeout_sec);
        let res = tokio::time::timeout(timeout, async {
            w.stdin
                .write_all(format!("{line}\n").as_bytes())
                .await
                .map_err(|e| format!("Falha enviando comando ao worker JVM: {e}"))?;
            w.stdin
                .flush()
                .await
                .map_err(|e| format!("Falha no flush IPC: {e}"))?;
            let mut resp_line = String::new();
            let n = w
                .stdout
                .read_line(&mut resp_line)
                .await
                .map_err(|e| format!("Falha lendo resposta do worker JVM: {e}"))?;
            if n == 0 {
                return Err("Processo JVM auxiliar encerrou inesperadamente (EOF). Tente novamente para recuperar.".into());
            }
            Ok::<String, String>(resp_line)
        })
        .await;

        let resp_line = match res {
            Ok(Ok(l)) => l,
            Ok(Err(e)) => {
                // Drop dead worker so next call cleanly restarts it
                w.child.kill_proc().await;
                drop(w);
                self.workers.lock().await.remove(origin_hash);
                return Err(e);
            }
            Err(_) => {
                w.child.kill_proc().await;
                drop(w);
                self.workers.lock().await.remove(origin_hash);
                return Err(format!("Timeout ({}s) aguardando resposta do processo JVM auxiliar; worker reiniciado.", self.timeout_sec));
            }
        };

        let val: Value = serde_json::from_str(&resp_line)
            .map_err(|e| format!("Resposta IPC inválida: {e}"))?;
        if val.get("ok").and_then(|v| v.as_bool()) == Some(true) {
            Ok(val.get("result").cloned().unwrap_or(Value::Null))
        } else {
            let code = val
                .pointer("/error/code")
                .and_then(|v| v.as_str())
                .unwrap_or("ERROR");
            let msg = val
                .pointer("/error/message")
                .and_then(|v| v.as_str())
                .unwrap_or("Erro desconhecido");
            Err(format!("[{code}] {msg}"))
        }
    }

    pub async fn ensure_loaded_and_call(
        &self,
        trust_origin: &str,
        jar_file_name: &str,
        pkg_name: &str,
        ext_class: &str,
        method: &str,
        params: Value,
    ) -> Result<Value, String> {
        let origin_hash = Self::origin_hash(trust_origin);
        let needs_load = {
            let handle = self.get_or_spawn(&origin_hash).await?;
            let w = handle.lock().await;
            !w.loaded_jars.contains(jar_file_name)
        };
        if needs_load {
            #[cfg(target_os = "linux")]
            let container_jar = format!("/ext/{jar_file_name}");
            #[cfg(not(target_os = "linux"))]
            let container_jar = self
                .ext_jars_dir(&origin_hash)
                .join(jar_file_name)
                .to_string_lossy()
                .to_string();
            self.send_rpc(
                &origin_hash,
                "load_extension",
                json!({
                    "jarPath": container_jar,
                    "packageName": pkg_name,
                    "extensionClass": ext_class
                }),
            )
            .await?;
            let handle = self.get_or_spawn(&origin_hash).await?;
            handle.lock().await.loaded_jars.insert(jar_file_name.to_string());
        }
        self.send_rpc(&origin_hash, method, params).await
    }

    pub async fn call_rpc(&self, trust_origin: &str, method: &str, params: Value) -> Result<Value, String> {
        let origin_hash = Self::origin_hash(trust_origin);
        self.send_rpc(&origin_hash, method, params).await
    }

    pub async fn recent_diagnostics(&self) -> Vec<String> {
        let map = self.workers.lock().await;
        let mut out = Vec::new();
        for (origin, w_arc) in map.iter() {
            if let Ok(w) = w_arc.try_lock() {
                if let Ok(q) = w.stderr_tail.try_lock() {
                    for line in q.iter() {
                        out.push(format!("[{origin}] {line}"));
                    }
                }
            }
        }
        out
    }

    pub async fn probe_sentinel(&self, trust_origin: &str, host_path: &str) -> Result<Value, String> {
        let origin_hash = Self::origin_hash(trust_origin);
        self.send_rpc(&origin_hash, "probe_read_file", json!({ "path": host_path }))
            .await
    }

    pub async fn unload_worker(&self, trust_origin: &str) {
        let origin_hash = Self::origin_hash(trust_origin);
        let removed = {
            let mut map = self.workers.lock().await;
            map.remove(&origin_hash)
        };
        if let Some(w_arc) = removed {
            let mut w = w_arc.lock().await;
            let _ = w
                .stdin
                .write_all(b"{\"id\":0,\"method\":\"shutdown\",\"params\":{}}\n")
                .await;
            let _ = w.stdin.flush().await;
            let waited = tokio::time::timeout(Duration::from_secs(2), w.child.wait_brief()).await;
            if waited.is_err() {
                w.child.kill_proc().await;
                let _ = w.child.wait_brief().await;
            }
        }
    }

    pub async fn shutdown_all(&self) {
        let entries: Vec<(String, Arc<Mutex<WorkerHandle>>)> = {
            let mut map = self.workers.lock().await;
            map.drain().collect()
        };
        for (_k, w_arc) in entries {
            let mut w = w_arc.lock().await;
            let _ = w
                .stdin
                .write_all(b"{\"id\":0,\"method\":\"shutdown\",\"params\":{}}\n")
                .await;
            let _ = w.stdin.flush().await;
            let waited = tokio::time::timeout(Duration::from_secs(2), w.child.wait_brief()).await;
            if waited.is_err() {
                w.child.kill_proc().await;
                let _ = w.child.wait_brief().await;
            }
        }
    }

    pub fn jar_filename(jar_path: &Path) -> Result<String, String> {
        jar_path
            .file_name()
            .and_then(|s| s.to_str())
            .map(|s| s.to_string())
            .ok_or_else(|| "Nome de arquivo JAR inválido.".into())
    }
}
