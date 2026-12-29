//! Dedicated loopback HTTP/1.1 binary server for MangaReader pages & ultra-tall strip slices.
//! Eliminates base64 JSON IPC for offline chapters, avoids synchronous WebKitGTK custom URI
//! scheme stalls on the main thread, and lazily slices >8192px webtoon strips into GPU-safe chunks.

use crate::cache::{CachedBlob, GlobalCacheManager};
use rand::RngCore;
use serde::Serialize;
use std::collections::HashMap;
use std::io::Cursor;
use std::sync::{Arc, Mutex, OnceLock};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::net::{TcpListener, TcpStream};

pub const DEFAULT_SLICE_THRESHOLD_PX: u32 = 8192;
pub const DEFAULT_SLICE_CHUNK_PX: u32 = 4096;

type SliceLocks = Arc<Mutex<HashMap<String, Arc<Mutex<()>>>>>;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReaderSliceDto {
    pub url: String,
    pub width: u32,
    pub height: u32,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReaderPageRefDto {
    pub index: usize,
    pub name: String,
    pub url: String,
    pub width: Option<u32>,
    pub height: Option<u32>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub slices: Option<Vec<ReaderSliceDto>>,
}

#[derive(Clone)]
pub struct ReaderHttpServer {
    port: u16,
    token: String,
    cache: Arc<GlobalCacheManager>,
    slice_locks: SliceLocks,
    started: Arc<OnceLock<()>>,
}

impl ReaderHttpServer {
    /// Reserves `127.0.0.1:0` immediately so `base_url()` is valid before any WebView loads.
    /// Call `spawn_accept_loop()` once inside the Tokio / Tauri async runtime.
    pub fn bind_sync(cache: Arc<GlobalCacheManager>) -> Result<(Self, std::net::TcpListener), String> {
        let listener = std::net::TcpListener::bind("127.0.0.1:0")
            .map_err(|e| format!("Falha ao reservar servidor HTTP do leitor: {e}"))?;
        listener
            .set_nonblocking(true)
            .map_err(|e| format!("Falha ao configurar socket não-bloqueante: {e}"))?;
        let port = listener
            .local_addr()
            .map_err(|e| format!("Falha ao obter porta local do leitor: {e}"))?
            .port();
        let mut raw = [0u8; 16];
        rand::rngs::OsRng.fill_bytes(&mut raw);
        let token = hex::encode(raw);
        let srv = Self {
            port,
            token,
            cache,
            slice_locks: Arc::new(Mutex::new(HashMap::new())),
            started: Arc::new(OnceLock::new()),
        };
        Ok((srv, listener))
    }

    pub fn spawn_accept_loop(&self, std_listener: std::net::TcpListener) {
        if self.started.set(()).is_err() {
            return;
        }
        let cache = self.cache.clone();
        let locks = self.slice_locks.clone();
        let token = self.token.clone();
        tauri::async_runtime::spawn(async move {
            let listener = match TcpListener::from_std(std_listener) {
                Ok(l) => l,
                Err(e) => {
                    eprintln!("[NOX] Reader HTTP server disabled: {e}");
                    return;
                }
            };
            run_accept_loop(listener, cache, locks, token).await;
        });
    }

    pub fn base_url(&self) -> String {
        format!("http://127.0.0.1:{}/r/{}", self.port, self.token)
    }

    pub fn page_url(&self, key: &str) -> String {
        format!("{}/page/{key}", self.base_url())
    }

    pub fn slice_url(&self, key: &str, slice_idx: usize) -> String {
        format!("{}/slice/{key}/{slice_idx}", self.base_url())
    }

    /// Probes cached image dimensions from headers only and plans GPU-safe slice URLs
    /// for ultra-tall webtoon strips (>8192px). Actual decoding & encoding happen lazily
    /// on the first HTTP GET for a slice so chapter open stays sub-second.
    pub fn build_page_ref(
        &self,
        index: usize,
        name: String,
        key: &str,
        max_slice_height: Option<u32>,
    ) -> ReaderPageRefDto {
        let threshold = max_slice_height
            .unwrap_or(DEFAULT_SLICE_THRESHOLD_PX)
            .max(DEFAULT_SLICE_CHUNK_PX);
        let meta_key = GlobalCacheManager::hash_key("page_dim", key);
        if let Some(meta_blob) = self.cache.get_sync("pages", &meta_key) {
            if let Ok(text) = std::str::from_utf8(&meta_blob.bytes) {
                if let Some(r) = parse_dim_meta(self, index, &name, key, text.trim()) {
                    return r;
                }
            }
        }
        let Some(blob) = self.cache.get_sync("pages", key) else {
            return ReaderPageRefDto {
                index,
                name,
                url: self.page_url(key),
                width: None,
                height: None,
                slices: None,
            };
        };
        let dims = image::ImageReader::new(Cursor::new(&blob.bytes))
            .with_guessed_format()
            .ok()
            .and_then(|r| r.into_dimensions().ok());
        let Some((w, h)) = dims else {
            return ReaderPageRefDto {
                index,
                name,
                url: self.page_url(key),
                width: None,
                height: None,
                slices: None,
            };
        };

        if h <= threshold || w == 0 {
            let meta = format!("{w},{h},0,0");
            let _ = self.cache.put_sync("pages", &meta_key, "text/plain", meta.as_bytes());
            return ReaderPageRefDto {
                index,
                name,
                url: self.page_url(key),
                width: Some(w),
                height: Some(h),
                slices: None,
            };
        }

        let chunk_h = DEFAULT_SLICE_CHUNK_PX.min(threshold);
        let heights = compute_slice_heights(h, chunk_h);
        let slices: Vec<ReaderSliceDto> = heights
            .iter()
            .enumerate()
            .map(|(idx, &sh)| ReaderSliceDto {
                url: self.slice_url(key, idx),
                width: w,
                height: sh,
            })
            .collect();
        let meta = format!(
            "{w},{h},{},{}",
            slices.len(),
            heights
                .iter()
                .map(|sh| sh.to_string())
                .collect::<Vec<_>>()
                .join(":")
        );
        let _ = self.cache.put_sync("pages", &meta_key, "text/plain", meta.as_bytes());
        ReaderPageRefDto {
            index,
            name,
            url: self.page_url(key),
            width: Some(w),
            height: Some(h),
            slices: Some(slices),
        }
    }
}

fn compute_slice_heights(h: u32, chunk_h: u32) -> Vec<u32> {
    let mut out = Vec::new();
    let step = chunk_h.max(1);
    let mut y = 0u32;
    while y < h {
        let sh = step.min(h - y);
        out.push(sh);
        y += sh;
    }
    out
}

fn parse_dim_meta(
    srv: &ReaderHttpServer,
    index: usize,
    name: &str,
    key: &str,
    text: &str,
) -> Option<ReaderPageRefDto> {
    let mut parts = text.split(',');
    let w: u32 = parts.next()?.parse().ok()?;
    let h: u32 = parts.next()?.parse().ok()?;
    let count: usize = parts.next()?.parse().ok()?;
    if count == 0 {
        return Some(ReaderPageRefDto {
            index,
            name: name.to_string(),
            url: srv.page_url(key),
            width: Some(w),
            height: Some(h),
            slices: None,
        });
    }
    let heights_str = parts.next()?;
    let mut slices = Vec::with_capacity(count);
    for (i, hs) in heights_str.split(':').enumerate() {
        let sh: u32 = hs.parse().ok()?;
        slices.push(ReaderSliceDto {
            url: srv.slice_url(key, i),
            width: w,
            height: sh,
        });
    }
    if slices.len() != count {
        return None;
    }
    Some(ReaderPageRefDto {
        index,
        name: name.to_string(),
        url: srv.page_url(key),
        width: Some(w),
        height: Some(h),
        slices: Some(slices),
    })
}

fn ensure_slices_materialized(
    cache: &GlobalCacheManager,
    locks: &SliceLocks,
    parent_key: &str,
    target_idx: usize,
    chunk_h: u32,
) -> Option<CachedBlob> {
    let target_skey = GlobalCacheManager::hash_key("page_slice", &format!("{parent_key}:{target_idx}"));
    if let Some(hit) = cache.get_sync("pages", &target_skey) {
        return Some(hit);
    }

    let key_lock = {
        let mut map = locks.lock().unwrap_or_else(|e| e.into_inner());
        map.entry(parent_key.to_string())
            .or_insert_with(|| Arc::new(Mutex::new(())))
            .clone()
    };
    let _guard = key_lock.lock().unwrap_or_else(|e| e.into_inner());

    // Double-check after acquiring per-strip lock so concurrent GETs decode once.
    if let Some(hit) = cache.get_sync("pages", &target_skey) {
        return Some(hit);
    }

    let parent_blob = cache.get_sync("pages", parent_key)?;
    let decoded = image::load_from_memory(&parent_blob.bytes).ok()?;
    let w = decoded.width();
    let h = decoded.height();
    if w == 0 || h == 0 {
        return None;
    }
    let is_opaque = !decoded.color().has_alpha();
    let heights = compute_slice_heights(h, chunk_h);
    let mut y = 0u32;
    let mut target_out: Option<CachedBlob> = None;

    for (idx, sh) in heights.into_iter().enumerate() {
        let sub = decoded.crop_imm(0, y, w, sh);
        let mut out = Vec::new();
        let (mime, ok) = if is_opaque {
            let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 88);
            ("image/jpeg", enc.encode_image(&sub.to_rgb8()).is_ok())
        } else {
            let ok = sub
                .write_to(&mut Cursor::new(&mut out), image::ImageFormat::Png)
                .is_ok();
            ("image/png", ok)
        };
        if ok && !out.is_empty() {
            let skey = GlobalCacheManager::hash_key("page_slice", &format!("{parent_key}:{idx}"));
            let _ = cache.put_sync("pages", &skey, mime, &out);
            if idx == target_idx {
                target_out = Some(CachedBlob {
                    mime: mime.to_string(),
                    bytes: out,
                });
            }
        }
        y += sh;
    }
    target_out
}

/// Extracts the `pages` cache key from a loopback URL generated by `ReaderHttpServer`.
pub fn extract_reader_http_key(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if !trimmed.starts_with("http://127.0.0.1:") {
        return None;
    }
    let idx = trimmed.find("/r/")?;
    let rest = &trimmed[idx + 3..];
    let mut segs = rest.split('/');
    let _token = segs.next()?;
    let kind = segs.next()?;
    match kind {
        "page" => {
            let key = segs.next()?.split('?').next()?.trim();
            if is_valid_key(key) {
                Some(key.to_string())
            } else {
                None
            }
        }
        "slice" => {
            let key = segs.next()?.trim();
            let sidx = segs.next()?.split('?').next()?.trim();
            if is_valid_key(key) && !sidx.is_empty() && sidx.bytes().all(|b| b.is_ascii_digit()) {
                Some(GlobalCacheManager::hash_key("page_slice", &format!("{key}:{sidx}")))
            } else {
                None
            }
        }
        _ => None,
    }
}

fn is_valid_key(k: &str) -> bool {
    !k.is_empty() && k.len() <= 128 && k.bytes().all(|b| b.is_ascii_hexdigit())
}

async fn run_accept_loop(
    listener: TcpListener,
    cache: Arc<GlobalCacheManager>,
    locks: SliceLocks,
    token: String,
) {
    let token = Arc::new(token);
    loop {
        match listener.accept().await {
            Ok((stream, _addr)) => {
                let _ = stream.set_nodelay(true);
                let cache_c = cache.clone();
                let locks_c = locks.clone();
                let tok_c = token.clone();
                tokio::spawn(async move {
                    let _ = handle_conn(stream, cache_c, locks_c, tok_c).await;
                });
            }
            Err(_) => {
                tokio::time::sleep(std::time::Duration::from_millis(25)).await;
            }
        }
    }
}

async fn handle_conn(
    stream: TcpStream,
    cache: Arc<GlobalCacheManager>,
    locks: SliceLocks,
    token: Arc<String>,
) -> std::io::Result<()> {
    let (rd, mut wr) = stream.into_split();
    let mut reader = BufReader::with_capacity(8192, rd);
    let mut line = String::with_capacity(256);

    loop {
        line.clear();
        let n = match tokio::time::timeout(
            std::time::Duration::from_secs(20),
            reader.read_line(&mut line),
        )
        .await
        {
            Ok(Ok(n)) => n,
            _ => break,
        };
        if n == 0 {
            break;
        }
        let req_line = line.trim_end_matches(&['\r', '\n'][..]).to_string();
        if req_line.is_empty() {
            continue;
        }
        let mut keep_alive = true;
        loop {
            line.clear();
            let hn = match tokio::time::timeout(
                std::time::Duration::from_secs(5),
                reader.read_line(&mut line),
            )
            .await
            {
                Ok(Ok(n)) => n,
                _ => return Ok(()),
            };
            if hn == 0 || line == "\r\n" || line == "\n" {
                break;
            }
            let lower = line.to_ascii_lowercase();
            if lower.starts_with("connection:") && lower.contains("close") {
                keep_alive = false;
            }
        }

        let mut parts = req_line.split_whitespace();
        let method = parts.next().unwrap_or("");
        let path = parts.next().unwrap_or("").split('?').next().unwrap_or("");

        if method == "OPTIONS" {
            let hdr = "HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, HEAD, OPTIONS\r\nContent-Length: 0\r\nConnection: keep-alive\r\n\r\n";
            wr.write_all(hdr.as_bytes()).await?;
            wr.flush().await?;
            continue;
        }
        if method != "GET" && method != "HEAD" {
            write_simple(&mut wr, "405 Method Not Allowed", "text/plain", b"", keep_alive).await?;
            if !keep_alive {
                break;
            }
            continue;
        }

        let prefix = format!("/r/{}/", token.as_str());
        let Some(rest) = path.strip_prefix(&prefix) else {
            write_simple(&mut wr, "403 Forbidden", "text/plain", b"", keep_alive).await?;
            if !keep_alive {
                break;
            }
            continue;
        };

        enum ReqTarget {
            Page(String),
            Slice(String, usize),
        }

        let target_opt = if let Some(k) = rest.strip_prefix("page/") {
            if is_valid_key(k) {
                Some(ReqTarget::Page(k.to_string()))
            } else {
                None
            }
        } else if let Some(tail) = rest.strip_prefix("slice/") {
            let mut sp = tail.split('/');
            let k = sp.next().unwrap_or("");
            let idx_s = sp.next().unwrap_or("");
            if is_valid_key(k) && !idx_s.is_empty() && idx_s.bytes().all(|b| b.is_ascii_digit()) {
                idx_s.parse::<usize>().ok().map(|i| ReqTarget::Slice(k.to_string(), i))
            } else {
                None
            }
        } else {
            None
        };

        let Some(target) = target_opt else {
            write_simple(&mut wr, "404 Not Found", "text/plain", b"", keep_alive).await?;
            if !keep_alive {
                break;
            }
            continue;
        };

        let cache_c = cache.clone();
        let locks_c = locks.clone();
        let blob = tokio::task::spawn_blocking(move || match target {
            ReqTarget::Page(key) => cache_c.get_sync("pages", &key),
            ReqTarget::Slice(parent_key, idx) => ensure_slices_materialized(
                &cache_c,
                &locks_c,
                &parent_key,
                idx,
                DEFAULT_SLICE_CHUNK_PX,
            ),
        })
        .await
        .ok()
        .flatten();

        let Some(blob) = blob else {
            write_simple(&mut wr, "404 Not Found", "text/plain", b"", keep_alive).await?;
            if !keep_alive {
                break;
            }
            continue;
        };

        let conn_hdr = if keep_alive { "keep-alive" } else { "close" };
        let hdr = format!(
            "HTTP/1.1 200 OK\r\nContent-Type: {}\r\nContent-Length: {}\r\nCache-Control: public, max-age=31536000, immutable\r\nAccess-Control-Allow-Origin: *\r\nConnection: {conn_hdr}\r\n\r\n",
            blob.mime,
            blob.bytes.len()
        );
        wr.write_all(hdr.as_bytes()).await?;
        if method == "GET" {
            wr.write_all(&blob.bytes).await?;
        }
        wr.flush().await?;
        if !keep_alive {
            break;
        }
    }
    Ok(())
}

async fn write_simple(
    wr: &mut tokio::net::tcp::OwnedWriteHalf,
    status: &str,
    mime: &str,
    body: &[u8],
    keep_alive: bool,
) -> std::io::Result<()> {
    let conn = if keep_alive { "keep-alive" } else { "close" };
    let hdr = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {mime}\r\nContent-Length: {}\r\nAccess-Control-Allow-Origin: *\r\nConnection: {conn}\r\n\r\n",
        body.len()
    );
    wr.write_all(hdr.as_bytes()).await?;
    if !body.is_empty() {
        wr.write_all(body).await?;
    }
    wr.flush().await
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn serves_raw_bytes_and_rejects_bad_token_or_traversal() {
        let dir = tempfile::tempdir().unwrap();
        let cache = Arc::new(GlobalCacheManager::new(dir.path()));
        let key = "abc123def456";
        let payload = b"\x89PNG\r\n\x1a\nfakebytes";
        cache.put_sync("pages", key, "image/png", payload).unwrap();

        let (srv, std_l) = ReaderHttpServer::bind_sync(cache.clone()).unwrap();
        let listener = TcpListener::from_std(std_l).unwrap();
        let tok = srv.token.clone();
        let task = tokio::spawn(run_accept_loop(listener, cache.clone(), srv.slice_locks.clone(), tok));

        let client = reqwest::Client::new();
        let ok_resp = client.get(srv.page_url(key)).send().await.unwrap();
        assert_eq!(ok_resp.status(), 200);
        assert_eq!(ok_resp.headers().get("content-type").unwrap(), "image/png");
        assert!(ok_resp.headers().get("cache-control").unwrap().to_str().unwrap().contains("immutable"));
        assert_eq!(ok_resp.bytes().await.unwrap().as_ref(), payload);

        let bad_tok = format!("http://127.0.0.1:{}/r/wrongtoken/page/{key}", srv.port);
        assert_eq!(client.get(bad_tok).send().await.unwrap().status(), 403);

        let trav = format!("{}/page/..%2Fsecret", srv.base_url());
        assert_eq!(client.get(trav).send().await.unwrap().status(), 404);

        assert_eq!(extract_reader_http_key(&srv.page_url(key)).as_deref(), Some(key));
        assert_eq!(extract_reader_http_key(&srv.slice_url(key, 2)).as_deref(), Some(GlobalCacheManager::hash_key("page_slice", "abc123def456:2").as_str()));

        task.abort();
    }

    #[tokio::test]
    async fn slices_ultra_tall_webtoon_strip_and_caches_metadata() {
        let dir = tempfile::tempdir().unwrap();
        let cache = Arc::new(GlobalCacheManager::new(dir.path()));
        let img = image::RgbImage::from_fn(200, 9600, |x, y| {
            image::Rgb([(x % 255) as u8, ((y / 40) % 255) as u8, 120])
        });
        let mut buf = Vec::new();
        image::codecs::jpeg::JpegEncoder::new_with_quality(&mut buf, 80)
            .encode_image(&img)
            .unwrap();
        let key = "00112233445566778899aabbccddeeff";
        cache.put_sync("pages", key, "image/jpeg", &buf).unwrap();

        let (srv, std_l) = ReaderHttpServer::bind_sync(cache.clone()).unwrap();
        let r1 = srv.build_page_ref(0, "001.jpg".into(), key, Some(8192));
        assert_eq!(r1.width, Some(200));
        assert_eq!(r1.height, Some(9600));
        let slices = r1.slices.as_ref().expect("should plan slices for >8192px strip");
        assert_eq!(slices.len(), 3);
        assert_eq!(slices.iter().map(|s| s.height).sum::<u32>(), 9600);
        // Lazy: slices must NOT be decoded/encoded before the first HTTP GET.
        assert!(!cache.has_key("pages", &GlobalCacheManager::hash_key("page_slice", &format!("{key}:0"))));

        let listener = TcpListener::from_std(std_l).unwrap();
        let task = tokio::spawn(run_accept_loop(
            listener,
            cache.clone(),
            srv.slice_locks.clone(),
            srv.token.clone(),
        ));
        let client = reqwest::Client::new();
        let mut decoded_sum = 0u32;
        for (idx, s) in slices.iter().enumerate() {
            let resp = client.get(&s.url).send().await.unwrap();
            assert_eq!(resp.status(), 200, "slice {idx} failed");
            let bytes = resp.bytes().await.unwrap();
            let (sw, sh) = image::ImageReader::new(Cursor::new(&bytes))
                .with_guessed_format()
                .unwrap()
                .into_dimensions()
                .unwrap();
            assert_eq!(sw, 200);
            assert_eq!(sh, s.height);
            decoded_sum += sh;
        }
        assert_eq!(decoded_sum, 9600);
        assert!(cache.has_key("pages", &GlobalCacheManager::hash_key("page_slice", &format!("{key}:2"))));

        let r2 = srv.build_page_ref(0, "001.jpg".into(), key, Some(8192));
        assert_eq!(r2.slices.as_ref().unwrap().len(), 3);
        task.abort();
    }
}
