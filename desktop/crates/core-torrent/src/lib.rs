use librqbit::api::TorrentIdOrHash;
use librqbit::{AddTorrent, AddTorrentOptions, Api, Session, SessionOptions};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::io::SeekFrom;
use std::net::SocketAddr;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncSeekExt, AsyncWriteExt, BufReader};
use tokio::net::TcpListener;
use tokio::sync::Mutex;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TorrentPolicy {
    pub p2p_enabled: bool,
    pub privacy_acknowledged: bool,
    pub max_connections: u32,
    pub max_download_kbps: u64,
    pub max_upload_kbps: u64,
    pub max_cache_mb: u64,
}

impl Default for TorrentPolicy {
    fn default() -> Self {
        Self {
            p2p_enabled: false,
            privacy_acknowledged: false,
            max_connections: 40,
            max_download_kbps: 0,
            max_upload_kbps: 256,
            max_cache_mb: 2048,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TorrentStreamRequest {
    pub info_hash: String,
    #[serde(default)]
    pub file_idx: Option<usize>,
    #[serde(default)]
    pub display_name: Option<String>,
    #[serde(default)]
    pub trackers: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TorrentStreamInfo {
    pub info_hash: String,
    pub file_idx: usize,
    pub local_http_url: String,
    pub cache_dir: String,
    pub state: String,
    pub bytes_buffered: u64,
    pub total_bytes: u64,
}

pub fn validate_info_hash(raw: &str) -> Result<String, String> {
    let clean = raw.trim().to_ascii_lowercase();
    if clean.len() != 40 || !clean.chars().all(|c| c.is_ascii_hexdigit()) {
        return Err("infoHash inválido: esperado SHA-1 hexadecimal de 40 caracteres.".into());
    }
    Ok(clean)
}

struct ActiveRqbit {
    session: Arc<Session>,
    http_addr: SocketAddr,
    _server_task: tokio::task::JoinHandle<()>,
}

/// Minimal loopback-only HTTP Range streaming server exposing ONLY `/stream/<id>/<file_idx>`.
/// Zero management endpoints, zero LAN exposure.
async fn run_loopback_range_server(listener: TcpListener, api: Api) {
    loop {
        let Ok((stream, _peer)) = listener.accept().await else {
            break;
        };
        let api = api.clone();
        tokio::spawn(async move {
            let (rd, mut wr) = stream.into_split();
            let mut reader = BufReader::new(rd);
            let mut req_line = String::new();
            if reader.read_line(&mut req_line).await.unwrap_or(0) == 0 {
                return;
            }
            let parts: Vec<&str> = req_line.split_whitespace().collect();
            let path = parts.get(1).copied().unwrap_or("");
            let mut range_hdr: Option<String> = None;
            loop {
                let mut h = String::new();
                if reader.read_line(&mut h).await.unwrap_or(0) == 0 || h == "\r\n" || h == "\n" {
                    break;
                }
                if let Some((k, v)) = h.split_once(':') {
                    if k.trim().eq_ignore_ascii_case("range") {
                        range_hdr = Some(v.trim().to_string());
                    }
                }
            }
            let segs: Vec<&str> = path.trim_start_matches('/').split('/').collect();
            if segs.len() == 3 && segs[0] == "stream" {
                if let (Ok(tid), Ok(fid)) = (segs[1].parse::<usize>(), segs[2].parse::<usize>()) {
                    if let Ok(mut fstream) = api.api_stream(TorrentIdOrHash::Id(tid), fid).await {
                        let total = fstream.len();
                        let (start, end, partial) = parse_byte_range(range_hdr.as_deref(), total);
                        if partial {
                            let _ = fstream.seek(SeekFrom::Start(start)).await;
                        }
                        let len = end.saturating_sub(start) + 1;
                        let head = if partial {
                            format!(
                                "HTTP/1.1 206 Partial Content\r\nAccept-Ranges: bytes\r\nContent-Range: bytes {start}-{end}/{total}\r\nContent-Length: {len}\r\nContent-Type: application/octet-stream\r\nConnection: close\r\n\r\n"
                            )
                        } else {
                            format!(
                                "HTTP/1.1 200 OK\r\nAccept-Ranges: bytes\r\nContent-Length: {total}\r\nContent-Type: application/octet-stream\r\nConnection: close\r\n\r\n"
                            )
                        };
                        let _ = wr.write_all(head.as_bytes()).await;
                        let mut remaining = len;
                        let mut buf = vec![0u8; 64 * 1024];
                        while remaining > 0 {
                            let to_read = (remaining as usize).min(buf.len());
                            match fstream.read(&mut buf[..to_read]).await {
                                Ok(0) | Err(_) => break,
                                Ok(n) => {
                                    if wr.write_all(&buf[..n]).await.is_err() {
                                        break;
                                    }
                                    remaining -= n as u64;
                                }
                            }
                        }
                        return;
                    }
                }
            }
            let _ = wr
                .write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 9\r\nConnection: close\r\n\r\nNot Found")
                .await;
        });
    }
}

fn parse_byte_range(hdr: Option<&str>, total: u64) -> (u64, u64, bool) {
    if total == 0 {
        return (0, 0, false);
    }
    let Some(h) = hdr.and_then(|s| s.strip_prefix("bytes=")) else {
        return (0, total - 1, false);
    };
    let Some((a, b)) = h.split_once('-') else {
        return (0, total - 1, false);
    };
    let start = a.trim().parse::<u64>().unwrap_or(0).min(total - 1);
    let end = b
        .trim()
        .parse::<u64>()
        .unwrap_or(total - 1)
        .min(total - 1)
        .max(start);
    (start, end, true)
}

/// Manages opt-in P2P progressive streaming sessions powered by `librqbit` 9.1.0.
/// Strictly refuses to initialize `Session` or open ANY network socket until both
/// `p2p_enabled` and `privacy_acknowledged` are explicitly set to `true`.
pub struct TorrentSessionManager {
    cache_root: PathBuf,
    policy: Arc<Mutex<TorrentPolicy>>,
    sessions: Arc<Mutex<HashMap<String, TorrentStreamInfo>>>,
    engine: Arc<Mutex<Option<ActiveRqbit>>>,
}

impl TorrentSessionManager {
    pub fn new(cache_root: PathBuf) -> Self {
        Self {
            cache_root,
            policy: Arc::new(Mutex::new(TorrentPolicy::default())),
            sessions: Arc::new(Mutex::new(HashMap::new())),
            engine: Arc::new(Mutex::new(None)),
        }
    }

    pub async fn get_policy(&self) -> TorrentPolicy {
        self.policy.lock().await.clone()
    }

    pub async fn set_policy(&self, policy: TorrentPolicy) -> Result<TorrentPolicy, String> {
        if policy.p2p_enabled && !policy.privacy_acknowledged {
            return Err("É obrigatório confirmar o aviso de privacidade P2P antes de ativar BitTorrent.".into());
        }
        *self.policy.lock().await = policy.clone();
        if !policy.p2p_enabled {
            self.stop_all().await;
        }
        Ok(policy)
    }

    pub async fn is_engine_running(&self) -> bool {
        self.engine.lock().await.is_some()
    }

    pub async fn ensure_stream_allowed(&self, req: &TorrentStreamRequest) -> Result<String, String> {
        let p = self.policy.lock().await;
        if !p.p2p_enabled || !p.privacy_acknowledged {
            return Err("BitTorrent está desativado. Ative explicitamente nas Configurações após aceitar o aviso de privacidade P2P.".into());
        }
        validate_info_hash(&req.info_hash)
    }

    /// Lazily initializes `librqbit` + loopback-only HTTP Range streaming server (`127.0.0.1:0`).
    pub async fn ensure_engine_started(&self) -> Result<(Arc<Session>, SocketAddr), String> {
        let p = self.policy.lock().await.clone();
        if !p.p2p_enabled || !p.privacy_acknowledged {
            return Err("BitTorrent bloqueado: consentimento explícito P2P não fornecido.".into());
        }
        let mut eng = self.engine.lock().await;
        if let Some(active) = eng.as_ref() {
            return Ok((active.session.clone(), active.http_addr));
        }
        std::fs::create_dir_all(&self.cache_root).map_err(|e| e.to_string())?;
        let mut opts = SessionOptions::default();
        opts.fastresume = false;
        opts.dht = None;
        opts.disable_local_service_discovery = true;
        opts.peer_limit = Some(p.max_connections.clamp(4, 200) as usize);
        let session = Session::new_with_opts(self.cache_root.clone(), opts)
            .await
            .map_err(|e| format!("Falha inicializando librqbit: {e}"))?;
        let api = Api::new(session.clone(), None);
        let listener = TcpListener::bind("127.0.0.1:0")
            .await
            .map_err(|e| format!("Falha bind loopback HTTP Range: {e}"))?;
        let addr = listener.local_addr().map_err(|e| e.to_string())?;
        let task = tokio::spawn(run_loopback_range_server(listener, api));
        *eng = Some(ActiveRqbit {
            session: session.clone(),
            http_addr: addr,
            _server_task: task,
        });
        Ok((session, addr))
    }

    pub async fn start_stream(&self, req: TorrentStreamRequest) -> Result<TorrentStreamInfo, String> {
        let ih = self.ensure_stream_allowed(&req).await?;
        let (session, addr) = self.ensure_engine_started().await?;
        let magnet = build_magnet_uri(&ih, req.display_name.as_deref(), &req.trackers)?;
        let out_dir = safe_torrent_subpath(&self.cache_root, &ih)?;
        let _ = std::fs::create_dir_all(&out_dir);
        let resp = session
            .add_torrent(
                AddTorrent::from_url(magnet),
                Some(AddTorrentOptions {
                    output_folder: Some(out_dir.to_string_lossy().into_owned()),
                    overwrite: true,
                    ..Default::default()
                }),
            )
            .await
            .map_err(|e| format!("Erro adicionando torrent: {e}"))?;
        let file_idx = req.file_idx.unwrap_or(0);
        let tid = resp.into_handle().map(|h| h.id()).unwrap_or(0);
        let info = TorrentStreamInfo {
            info_hash: ih.clone(),
            file_idx,
            local_http_url: format!("http://{addr}/stream/{tid}/{file_idx}"),
            cache_dir: out_dir.to_string_lossy().into_owned(),
            state: "streaming".into(),
            bytes_buffered: 0,
            total_bytes: 0,
        };
        self.sessions.lock().await.insert(ih, info.clone());
        Ok(info)
    }

    pub async fn stop_all(&self) {
        if let Some(active) = self.engine.lock().await.take() {
            active._server_task.abort();
            active.session.stop().await;
        }
        self.sessions.lock().await.clear();
    }

    pub async fn list_sessions(&self) -> Vec<TorrentStreamInfo> {
        self.sessions.lock().await.values().cloned().collect()
    }

    pub async fn cleanup_cache(&self) -> Result<u64, String> {
        self.stop_all().await;
        let mut removed = 0u64;
        if self.cache_root.exists() {
            if let Ok(rd) = std::fs::read_dir(&self.cache_root) {
                for entry in rd.flatten() {
                    let path = entry.path();
                    if let Ok(meta) = entry.metadata() {
                        removed += meta.len();
                    }
                    let _ = if path.is_dir() {
                        std::fs::remove_dir_all(&path)
                    } else {
                        std::fs::remove_file(&path)
                    };
                }
            }
        }
        Ok(removed)
    }

    pub fn cache_dir_for(&self, info_hash: &str) -> PathBuf {
        self.cache_root.join(info_hash)
    }
}

pub fn build_magnet_uri(info_hash: &str, name: Option<&str>, trackers: &[String]) -> Result<String, String> {
    let ih = validate_info_hash(info_hash)?;
    let mut uri = format!("magnet:?xt=urn:btih:{ih}");
    if let Some(n) = name.filter(|s| !s.trim().is_empty()) {
        let enc: String = n
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.' {
                    c.to_string()
                } else if c == ' ' {
                    "+".into()
                } else {
                    format!("%{:02X}", c as u32)
                }
            })
            .collect();
        uri.push_str("&dn=");
        uri.push_str(&enc);
    }
    for tr in trackers {
        let t = tr.trim();
        if t.starts_with("udp://") || t.starts_with("http://") || t.starts_with("https://") {
            uri.push_str("&tr=");
            uri.push_str(t);
        }
    }
    Ok(uri)
}

/// Ensures path traversal cannot escape `cache_root`.
pub fn safe_torrent_subpath(cache_root: &Path, info_hash: &str) -> Result<PathBuf, String> {
    let ih = validate_info_hash(info_hash)?;
    Ok(cache_root.join(ih))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn blocks_p2p_until_explicit_consent_and_starts_loopback_api() {
        let tmp = tempfile::tempdir().unwrap();
        let mgr = TorrentSessionManager::new(tmp.path().to_path_buf());
        let req = TorrentStreamRequest {
            info_hash: "0123456789abcdef0123456789abcdef01234567".into(),
            file_idx: Some(0),
            display_name: Some("Sample".into()),
            trackers: vec![],
        };
        assert!(!mgr.is_engine_running().await);
        assert!(mgr.ensure_stream_allowed(&req).await.is_err());
        assert!(mgr.ensure_engine_started().await.is_err());
        assert!(mgr
            .set_policy(TorrentPolicy {
                p2p_enabled: true,
                privacy_acknowledged: false,
                ..Default::default()
            })
            .await
            .is_err());
        assert!(!mgr.is_engine_running().await);

        mgr.set_policy(TorrentPolicy {
            p2p_enabled: true,
            privacy_acknowledged: true,
            ..Default::default()
        })
        .await
        .unwrap();
        assert!(mgr.ensure_stream_allowed(&req).await.is_ok());

        let (_sess, addr) = mgr.ensure_engine_started().await.unwrap();
        assert!(addr.ip().is_loopback(), "HTTP Range server must be loopback-only");
        assert!(mgr.is_engine_running().await);
        mgr.stop_all().await;
        assert!(!mgr.is_engine_running().await);
    }

    #[test]
    fn validates_info_hash_and_magnet() {
        assert!(validate_info_hash("not-a-hash").is_err());
        let ih = "0123456789ABCDEF0123456789abcdef01234567";
        let uri = build_magnet_uri(ih, Some("Big Buck Bunny"), &["udp://tracker.test:6969".into()]).unwrap();
        assert!(uri.starts_with("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"));
        assert!(uri.contains("&dn=Big+Buck+Bunny"));
        assert!(uri.contains("&tr=udp://tracker.test:6969"));
    }

    #[test]
    fn parses_http_byte_ranges() {
        assert_eq!(parse_byte_range(None, 1000), (0, 999, false));
        assert_eq!(parse_byte_range(Some("bytes=100-199"), 1000), (100, 199, true));
        assert_eq!(parse_byte_range(Some("bytes=500-"), 1000), (500, 999, true));
    }
}
