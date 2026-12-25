//! Global shared disk + bounded RAM LRU cache with singleflight deduplication,
//! concurrency cap, atomic writes, and selective per-category cleanup.
//! Serves covers, extension icons, and reader pages via binary `noxcover://` and `noxpage://`
//! protocols so multi-megabyte Base64 strings never bloat SQLite or JS reactive state.

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio::sync::{Notify, Semaphore};

const MAX_COVER_RAM_BYTES: usize = 64 * 1024 * 1024;
const MAX_PAGE_RAM_BYTES: usize = 128 * 1024 * 1024;
const MAX_ITEM_BYTES: usize = 20 * 1024 * 1024;
const MAX_CONCURRENT_FETCHES: usize = 6;

#[derive(Debug, Clone)]
pub struct CachedBlob {
    pub mime: String,
    pub bytes: Vec<u8>,
}

struct RamLru {
    map: HashMap<String, CachedBlob>,
    order: VecDeque<String>,
    total_bytes: usize,
    max_bytes: usize,
}

impl RamLru {
    fn new(max_bytes: usize) -> Self {
        Self {
            map: HashMap::new(),
            order: VecDeque::new(),
            total_bytes: 0,
            max_bytes,
        }
    }

    fn get(&mut self, key: &str) -> Option<CachedBlob> {
        let val = self.map.get(key)?.clone();
        if let Some(pos) = self.order.iter().position(|k| k == key) {
            self.order.remove(pos);
            self.order.push_back(key.to_string());
        }
        Some(val)
    }

    fn insert(&mut self, key: String, blob: CachedBlob) {
        let size = blob.bytes.len();
        if size > self.max_bytes || size == 0 {
            return;
        }
        if let Some(old) = self.map.remove(&key) {
            self.total_bytes = self.total_bytes.saturating_sub(old.bytes.len());
            if let Some(pos) = self.order.iter().position(|k| k == &key) {
                self.order.remove(pos);
            }
        }
        while self.total_bytes + size > self.max_bytes {
            let Some(evict_key) = self.order.pop_front() else {
                break;
            };
            if let Some(old) = self.map.remove(&evict_key) {
                self.total_bytes = self.total_bytes.saturating_sub(old.bytes.len());
            }
        }
        self.total_bytes += size;
        self.order.push_back(key.clone());
        self.map.insert(key, blob);
    }

    fn clear(&mut self) {
        self.map.clear();
        self.order.clear();
        self.total_bytes = 0;
    }
}

#[derive(Debug, Default, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CacheMetrics {
    pub ram_hits: u64,
    pub disk_hits: u64,
    pub misses: u64,
    pub dedup_waits: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CacheStatsDto {
    pub covers_bytes: u64,
    pub covers_count: u64,
    pub icons_bytes: u64,
    pub icons_count: u64,
    pub pages_bytes: u64,
    pub pages_count: u64,
    pub temp_bytes: u64,
    pub temp_count: u64,
    pub ram_covers_bytes: u64,
    pub ram_pages_bytes: u64,
    pub metadata_entries: u64,
    pub total_bytes: u64,
    pub metrics: CacheMetrics,
}

pub struct GlobalCacheManager {
    pub root: PathBuf,
    covers_lru: Mutex<RamLru>,
    pages_lru: Mutex<RamLru>,
    metrics: Mutex<CacheMetrics>,
    in_flight: Mutex<HashMap<String, Arc<Notify>>>,
    fetch_sem: Arc<Semaphore>,
}

impl GlobalCacheManager {
    pub fn new(data_root: &Path) -> Self {
        let root = data_root.join("cache");
        for sub in ["covers", "icons", "pages", "temp"] {
            let _ = std::fs::create_dir_all(root.join(sub));
        }
        Self {
            root,
            covers_lru: Mutex::new(RamLru::new(MAX_COVER_RAM_BYTES)),
            pages_lru: Mutex::new(RamLru::new(MAX_PAGE_RAM_BYTES)),
            metrics: Mutex::new(CacheMetrics::default()),
            in_flight: Mutex::new(HashMap::new()),
            fetch_sem: Arc::new(Semaphore::new(MAX_CONCURRENT_FETCHES)),
        }
    }

    pub fn hash_key(namespace: &str, raw: &str) -> String {
        hex::encode(Sha256::digest(format!("{namespace}\n{}", raw.trim()).as_bytes()))
    }

    fn is_safe_key(key: &str) -> bool {
        !key.is_empty()
            && key.len() <= 128
            && key.bytes().all(|b| b.is_ascii_hexdigit())
    }

    fn dir_for(&self, bucket: &str) -> PathBuf {
        match bucket {
            "covers" => self.root.join("covers"),
            "icons" => self.root.join("icons"),
            "pages" => self.root.join("pages"),
            _ => self.root.join("temp"),
        }
    }

    pub fn get_sync(&self, bucket: &str, key: &str) -> Option<CachedBlob> {
        if !Self::is_safe_key(key) {
            return None;
        }
        // 1. RAM LRU hit
        let lru = match bucket {
            "pages" => Some(&self.pages_lru),
            "covers" | "icons" => Some(&self.covers_lru),
            _ => None,
        };
        if let Some(m) = lru {
            if let Ok(mut g) = m.lock() {
                if let Some(hit) = g.get(key) {
                    if let Ok(mut met) = self.metrics.lock() {
                        met.ram_hits += 1;
                    }
                    return Some(hit);
                }
            }
        }
        // 2. Disk hit
        let dir = self.dir_for(bucket);
        let data_path = dir.join(format!("{key}.bin"));
        let mime_path = dir.join(format!("{key}.mime"));
        let bytes = std::fs::read(&data_path).ok()?;
        if bytes.is_empty() {
            return None;
        }
        let mime = std::fs::read_to_string(&mime_path)
            .ok()
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| detect_image_mime(&bytes).to_string());
        let blob = CachedBlob { mime, bytes };
        if let Some(m) = lru {
            if let Ok(mut g) = m.lock() {
                g.insert(key.to_string(), blob.clone());
            }
        }
        if let Ok(mut met) = self.metrics.lock() {
            met.disk_hits += 1;
        }
        Some(blob)
    }

    pub fn put_sync(&self, bucket: &str, key: &str, mime: &str, bytes: &[u8]) -> Result<(), String> {
        if !Self::is_safe_key(key) {
            return Err("Chave de cache inválida".into());
        }
        if bytes.is_empty() || bytes.len() > MAX_ITEM_BYTES {
            return Err("Tamanho de item fora do limite de cache".into());
        }
        let resolved_mime = if mime.trim().is_empty() || mime == "application/octet-stream" {
            detect_image_mime(bytes).to_string()
        } else {
            mime.trim().to_string()
        };
        let dir = self.dir_for(bucket);
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        let data_path = dir.join(format!("{key}.bin"));
        let mime_path = dir.join(format!("{key}.mime"));
        let tmp_path = dir.join(format!("{key}.{}.tmp", std::process::id()));
        std::fs::write(&tmp_path, bytes).map_err(|e| e.to_string())?;
        std::fs::rename(&tmp_path, &data_path).map_err(|e| {
            let _ = std::fs::remove_file(&tmp_path);
            e.to_string()
        })?;
        let _ = std::fs::write(&mime_path, resolved_mime.as_bytes());

        let lru = match bucket {
            "pages" => Some(&self.pages_lru),
            "covers" | "icons" => Some(&self.covers_lru),
            _ => None,
        };
        if let Some(m) = lru {
            if let Ok(mut g) = m.lock() {
                g.insert(
                    key.to_string(),
                    CachedBlob {
                        mime: resolved_mime,
                        bytes: bytes.to_vec(),
                    },
                );
            }
        }
        Ok(())
    }

    /// Saves a `data:<mime>;base64,...` URI into the covers cache and returns `noxcover://<key>`.
    /// Leaves non-data URLs untouched.
    pub fn offload_data_uri_cover(&self, raw: &str) -> Option<String> {
        let trimmed = raw.trim();
        if !trimmed.starts_with("data:") {
            return None;
        }
        let (meta, b64) = trimmed.split_once(',')?;
        let mime = meta
            .trim_start_matches("data:")
            .split(';')
            .next()
            .unwrap_or("image/jpeg")
            .trim();
        let bytes = B64.decode(b64.trim()).ok()?;
        if bytes.is_empty() {
            return None;
        }
        let key = hex::encode(Sha256::digest(&bytes));
        self.put_sync("covers", &key, mime, &bytes).ok()?;
        Some(format!("noxcover://{key}"))
    }

    /// Runs `fetcher` with singleflight deduplication and bounded concurrency (max 6).
    pub async fn get_or_fetch<F, Fut>(
        &self,
        bucket: &str,
        key: &str,
        fetcher: F,
    ) -> Result<CachedBlob, String>
    where
        F: FnOnce() -> Fut,
        Fut: std::future::Future<Output = Result<CachedBlob, String>>,
    {
        if let Some(hit) = self.get_sync(bucket, key) {
            return Ok(hit);
        }
        let flight_key = format!("{bucket}:{key}");
        let (notify, is_leader) = {
            let mut map = self.in_flight.lock().map_err(|_| "Cache lock poisoned")?;
            if let Some(existing) = map.get(&flight_key) {
                (existing.clone(), false)
            } else {
                let n = Arc::new(Notify::new());
                map.insert(flight_key.clone(), n.clone());
                (n, true)
            }
        };

        if !is_leader {
            if let Ok(mut met) = self.metrics.lock() {
                met.dedup_waits += 1;
            }
            notify.notified().await;
            if let Some(hit) = self.get_sync(bucket, key) {
                return Ok(hit);
            }
            return Err("Falha ao buscar recurso em cache compartilhado".into());
        }

        if let Ok(mut met) = self.metrics.lock() {
            met.misses += 1;
        }

        let result = async {
            let _permit = self
                .fetch_sem
                .acquire()
                .await
                .map_err(|_| "Semáforo de cache encerrado".to_string())?;
            if let Some(hit) = self.get_sync(bucket, key) {
                return Ok(hit);
            }
            let blob = fetcher().await?;
            let _ = self.put_sync(bucket, key, &blob.mime, &blob.bytes);
            Ok(blob)
        }
        .await;

        if let Ok(mut map) = self.in_flight.lock() {
            map.remove(&flight_key);
        }
        notify.notify_waiters();
        result
    }

    pub fn stats(&self, metadata_entries: u64) -> CacheStatsDto {
        let (covers_bytes, covers_count) = dir_usage(&self.root.join("covers"));
        let (icons_bytes, icons_count) = dir_usage(&self.root.join("icons"));
        let (pages_bytes, pages_count) = dir_usage(&self.root.join("pages"));
        let (temp_bytes, temp_count) = dir_usage(&self.root.join("temp"));
        let ram_covers_bytes = self
            .covers_lru
            .lock()
            .map(|g| g.total_bytes as u64)
            .unwrap_or(0);
        let ram_pages_bytes = self
            .pages_lru
            .lock()
            .map(|g| g.total_bytes as u64)
            .unwrap_or(0);
        let metrics = self.metrics.lock().map(|g| g.clone()).unwrap_or_default();
        CacheStatsDto {
            covers_bytes,
            covers_count,
            icons_bytes,
            icons_count,
            pages_bytes,
            pages_count,
            temp_bytes,
            temp_count,
            ram_covers_bytes,
            ram_pages_bytes,
            metadata_entries,
            total_bytes: covers_bytes + icons_bytes + pages_bytes + temp_bytes,
            metrics,
        }
    }

    /// Selectively clears ONLY disposable cache categories. Never touches library,
    /// history, downloads, extensions, accounts, or settings.
    pub fn clear_category(&self, category: &str) -> u64 {
        let mut freed = 0u64;
        let targets: Vec<&str> = match category {
            "covers" => vec!["covers"],
            "icons" => vec!["icons"],
            "pages" => vec!["pages"],
            "temp" => vec!["temp"],
            "all" | "all_cache" => vec!["covers", "icons", "pages", "temp"],
            _ => vec![],
        };
        for sub in targets {
            let dir = self.dir_for(sub);
            if let Ok(rd) = std::fs::read_dir(&dir) {
                for ent in rd.flatten() {
                    let p = ent.path();
                    if p.is_file() {
                        freed += ent.metadata().map(|m| m.len()).unwrap_or(0);
                        let _ = std::fs::remove_file(p);
                    }
                }
            }
            if sub == "covers" || sub == "icons" {
                if let Ok(mut g) = self.covers_lru.lock() {
                    g.clear();
                }
            } else if sub == "pages" {
                if let Ok(mut g) = self.pages_lru.lock() {
                    g.clear();
                }
            }
        }
        freed
    }
}

fn dir_usage(dir: &Path) -> (u64, u64) {
    let mut bytes = 0u64;
    let mut count = 0u64;
    if let Ok(rd) = std::fs::read_dir(dir) {
        for ent in rd.flatten() {
            let p = ent.path();
            if p.is_file() {
                bytes += ent.metadata().map(|m| m.len()).unwrap_or(0);
                if p.extension().and_then(|e| e.to_str()) == Some("bin") {
                    count += 1;
                }
            }
        }
    }
    (bytes, count)
}

pub fn detect_image_mime(bytes: &[u8]) -> &'static str {
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        "image/jpeg"
    } else if bytes.len() >= 8 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        "image/png"
    } else if bytes.len() >= 6 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        "image/gif"
    } else if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        "image/webp"
    } else if bytes.len() >= 12 && &bytes[4..8] == b"ftyp" {
        "image/avif"
    } else {
        "application/octet-stream"
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[tokio::test]
    async fn singleflight_deduplicates_and_selective_clear_works() {
        let tmp = TempDir::new().unwrap();
        let cache = Arc::new(GlobalCacheManager::new(tmp.path()));
        let key = GlobalCacheManager::hash_key("src", "https://example.com/cover.png");
        let calls = Arc::new(std::sync::atomic::AtomicUsize::new(0));

        let mut handles = Vec::new();
        for _ in 0..8 {
            let c = cache.clone();
            let k = key.clone();
            let cnt = calls.clone();
            handles.push(tokio::spawn(async move {
                c.get_or_fetch("covers", &k, || async move {
                    cnt.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                    tokio::time::sleep(std::time::Duration::from_millis(20)).await;
                    Ok(CachedBlob {
                        mime: "image/png".into(),
                        bytes: vec![0x89, b'P', b'N', b'G', b'\r', b'\n', 0x1a, b'\n', 1, 2, 3],
                    })
                })
                .await
                .unwrap()
            }));
        }
        for h in handles {
            let b = h.await.unwrap();
            assert_eq!(b.mime, "image/png");
        }
        assert_eq!(calls.load(std::sync::atomic::Ordering::SeqCst), 1);

        let st = cache.stats(3);
        assert_eq!(st.covers_count, 1);
        assert_eq!(st.metadata_entries, 3);
        assert!(cache.clear_category("covers") > 0);
        assert_eq!(cache.stats(3).covers_count, 0);
    }
}
