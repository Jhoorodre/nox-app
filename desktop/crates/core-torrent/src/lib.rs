use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;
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

/// Manages opt-in P2P progressive streaming sessions.
/// Strictly refuses to open ANY network socket until both `p2p_enabled` and `privacy_acknowledged` are true.
pub struct TorrentSessionManager {
    cache_root: PathBuf,
    policy: Arc<Mutex<TorrentPolicy>>,
    sessions: Arc<Mutex<HashMap<String, TorrentStreamInfo>>>,
}

impl TorrentSessionManager {
    pub fn new(cache_root: PathBuf) -> Self {
        Self {
            cache_root,
            policy: Arc::new(Mutex::new(TorrentPolicy::default())),
            sessions: Arc::new(Mutex::new(HashMap::new())),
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
        Ok(policy)
    }

    pub async fn ensure_stream_allowed(&self, req: &TorrentStreamRequest) -> Result<String, String> {
        let p = self.policy.lock().await;
        if !p.p2p_enabled || !p.privacy_acknowledged {
            return Err("BitTorrent está desativado. Ative explicitamente nas Configurações após aceitar o aviso de privacidade P2P.".into());
        }
        validate_info_hash(&req.info_hash)
    }

    pub async fn list_sessions(&self) -> Vec<TorrentStreamInfo> {
        self.sessions.lock().await.values().cloned().collect()
    }

    pub async fn cleanup_cache(&self) -> Result<u64, String> {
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
        self.sessions.lock().await.clear();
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
            .map(|c| if c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.' { c.to_string() } else if c == ' ' { "+".into() } else { format!("%{:02X}", c as u32) })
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
    async fn blocks_p2p_until_explicit_consent() {
        let tmp = tempfile::tempdir().unwrap();
        let mgr = TorrentSessionManager::new(tmp.path().to_path_buf());
        let req = TorrentStreamRequest {
            info_hash: "0123456789abcdef0123456789abcdef01234567".into(),
            file_idx: Some(0),
            display_name: Some("Sample".into()),
            trackers: vec![],
        };
        assert!(mgr.ensure_stream_allowed(&req).await.is_err());
        assert!(mgr
            .set_policy(TorrentPolicy {
                p2p_enabled: true,
                privacy_acknowledged: false,
                ..Default::default()
            })
            .await
            .is_err());
        mgr.set_policy(TorrentPolicy {
            p2p_enabled: true,
            privacy_acknowledged: true,
            ..Default::default()
        })
        .await
        .unwrap();
        assert!(mgr.ensure_stream_allowed(&req).await.is_ok());
    }

    #[test]
    fn validates_info_hash_and_magnet() {
        assert!(validate_info_hash("bad").is_err());
        let m = build_magnet_uri(
            "0123456789ABCDEF0123456789abcdef01234567",
            Some("Public Domain Movie"),
            &["udp://tracker.example:6969/announce".into()],
        )
        .unwrap();
        assert!(m.starts_with("magnet:?xt=urn:btih:0123456789abcdef"));
        assert!(m.contains("dn=Public+Domain+Movie"));
    }
}
