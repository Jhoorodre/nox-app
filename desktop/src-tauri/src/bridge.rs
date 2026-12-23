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
use tokio::process::{Child, ChildStdin, ChildStdout};
use tokio::sync::Mutex;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkerInfo {
    pub origin_hash: String,
    pub pid: Option<u32>,
    pub alive: bool,
}

struct WorkerHandle {
    child: Child,
    stdin: ChildStdin,
    stdout: BufReader<ChildStdout>,
    next_id: u64,
    loaded_jars: HashSet<String>,
    stderr_tail: Arc<Mutex<std::collections::VecDeque<String>>>,
}

pub struct BridgeManager {
    pub resources: Option<ResourcePaths>,
    pub sandbox: SandboxStatus,
    pub data_root: PathBuf,
    timeout_sec: u64,
    idle_sec: u64,
    workers: Mutex<HashMap<String, Arc<Mutex<WorkerHandle>>>>,
}

impl BridgeManager {
    pub fn new(data_root: PathBuf, resources: Option<ResourcePaths>) -> Self {
        let sandbox = check_sandbox();
        let timeout_sec = std::env::var("NOX_BRIDGE_TIMEOUT_SEC")
            .ok()
            .and_then(|v| v.parse::<u64>().ok())
            .filter(|v| *v >= 1 && *v <= 300)
            .unwrap_or(30);
        let idle_sec = std::env::var("NOX_BRIDGE_IDLE_SEC")
            .ok()
            .and_then(|v| v.parse::<u64>().ok())
            .unwrap_or(120);
        Self {
            resources,
            sandbox,
            data_root,
            timeout_sec,
            idle_sec,
            workers: Mutex::new(HashMap::new()),
        }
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
                let alive = matches!(w.child.try_wait(), Ok(None));
                out.push(WorkerInfo {
                    origin_hash: k.clone(),
                    pid: w.child.id(),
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
                !matches!(guard.child.try_wait(), Ok(None))
            };
            if !dead {
                return Ok(existing.clone());
            }
            map.remove(origin_hash);
        }

        let origin_data = self.sandbox_data_dir(origin_hash);
        let ext_dir = self.ext_jars_dir(origin_hash);
        let mut cmd = build_worker_command(res, &self.sandbox, &origin_data, &ext_dir, self.idle_sec)?;
        cmd.stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);

        let mut child = cmd
            .spawn()
            .map_err(|e| format!("Falha ao iniciar processo JVM isolado: {e}"))?;
        let stdin = child.stdin.take().ok_or("Falha ao abrir stdin do worker")?;
        let stdout = child.stdout.take().ok_or("Falha ao abrir stdout do worker")?;
        // Drain stderr continuously so the 64 KB pipe buffer can never deadlock the JVM worker.
        // Keep a tiny sanitized ring buffer for optional diagnostics (never expose passwords/cookies).
        let stderr_tail: Arc<Mutex<std::collections::VecDeque<String>>> =
            Arc::new(Mutex::new(std::collections::VecDeque::with_capacity(40)));
        if let Some(stderr) = child.stderr.take() {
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
        let handle = Arc::new(Mutex::new(WorkerHandle {
            child,
            stdin,
            stdout: BufReader::new(stdout),
            next_id: 1,
            loaded_jars: HashSet::new(),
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
                let _ = w.child.kill().await;
                drop(w);
                self.workers.lock().await.remove(origin_hash);
                return Err(e);
            }
            Err(_) => {
                let _ = w.child.kill().await;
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
            let waited = tokio::time::timeout(Duration::from_secs(2), w.child.wait()).await;
            if waited.is_err() {
                let _ = w.child.kill().await;
                let _ = w.child.wait().await;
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
