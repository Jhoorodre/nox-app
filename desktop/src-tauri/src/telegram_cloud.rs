//! Unified Telegram Cloud Multimedia Engine (Manga, Anime, Light Novel) for Project Nox Desktop.
//!
//! Absolute invariants enforced across all code paths:
//! 1. ONE logical file = ONE single final Telegram file (ZERO `.part1`/`.part2` splitting,
//!    ZERO fragmented ZIPs, ZERO duplicate uploads).
//! 2. Anime uploads preserve the original video container (`.mp4`, `.mkv`, `.webm`, `.m4v`, `.ts`,
//!    `.mov`, `.avi`) with ZERO CBZ conversion and ZERO re-encoding. Temporary playlists (`.m3u8`,
//!    `.mpd`, `.tmp`, `.part*`) are rejected.
//! 3. Zero full-file RAM loads: SHA-256 and HTTP multipart uploads stream from disk with fixed
//!    64 KB buffers; TDLib uses `inputFileLocal` directly.
//! 4. Local deletion requires ALL 5 safety conditions to hold simultaneously.
//! 5. Topic naming separates homonymous works across media:
//!    `[Mangá] <Title>`, `[Anime] <Title>`, `[Light Novel] <Title>`.
//! 6. Fully compatible with Android's `nox_cloud_index.json` (`CloudManga` / `CloudChapter`).

use reqwest::multipart::{Form, Part};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokio::io::AsyncWriteExt;
use tokio_util::io::ReaderStream;

pub const BOT_API_MAX_GETFILE_BYTES: u64 = 20 * 1024 * 1024; // Official Bot API HTTP download limit
pub const TDLIB_STANDARD_MAX_BYTES: u64 = 2_000_000_000; // ~2 GB non-Premium TDLib ceiling
pub const TDLIB_PREMIUM_MAX_BYTES: u64 = 4_000_000_000; // ~4 GB Premium TDLib ceiling
const STREAM_BUF_BYTES: usize = 64 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum CloudMediaType {
    Manga,
    Anime,
    Novel,
}

impl CloudMediaType {
    pub fn as_str(self) -> &'static str {
        match self {
            CloudMediaType::Manga => "MANGA",
            CloudMediaType::Anime => "ANIME",
            CloudMediaType::Novel => "NOVEL",
        }
    }

    pub fn from_str_lossy(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "ANIME" => CloudMediaType::Anime,
            "NOVEL" | "LIGHT_NOVEL" | "LIGHT NOVEL" => CloudMediaType::Novel,
            _ => CloudMediaType::Manga,
        }
    }

    pub fn topic_prefix(self) -> &'static str {
        match self {
            CloudMediaType::Manga => "[Mangá] ",
            CloudMediaType::Anime => "[Anime] ",
            CloudMediaType::Novel => "[Light Novel] ",
        }
    }

    pub fn media_topic_name(self, is_translated: bool) -> &'static str {
        match (self, is_translated) {
            (CloudMediaType::Manga, false) => "Mangás",
            (CloudMediaType::Manga, true) => "Mangás Traduzidos",
            (CloudMediaType::Anime, _) => "Animes",
            (CloudMediaType::Novel, false) => "Novels",
            (CloudMediaType::Novel, true) => "Novels Traduzidas",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudItemDto {
    pub id: String,
    pub media_type: String,
    pub work_title: String,
    pub item_name: String,
    pub variant: String, // "ORIGINAL" | "TRANSLATED"
    pub file_name: String,
    pub file_ext: String,
    pub size_bytes: u64,
    pub sha256: String,
    pub chat_id: i64,
    pub topic_id: i64,
    pub message_id: i64,
    pub file_id: i64,
    pub remote_file_id: String,
    pub created_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CloudQueueJobDto {
    pub id: String,
    pub direction: String, // "UPLOAD" | "RESTORE"
    pub media_type: String,
    pub work_title: String,
    pub item_name: String,
    pub variant: String,
    pub local_path: String,
    pub chat_id: i64,
    pub topic_id: i64,
    pub status: String, // "QUEUED" | "UPLOADING" | "RESTORING" | "DONE" | "FAILED" | "CANCELLED" | "BLOCKED_LIMIT"
    pub progress_bytes: u64,
    pub total_bytes: u64,
    pub sha256: String,
    pub retry_count: i64,
    pub error_msg: String,
    pub updated_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountLimitsDto {
    pub method: String, // "TDLIB_PREMIUM" | "TDLIB_STANDARD" | "BOT_API" | "UNCONFIGURED"
    pub is_premium: bool,
    pub max_single_file_bytes: u64,
    pub single_file_only: bool,
}

/// Backward-compatible mirror of Android `TelegramCloudManager.CloudManga` / `CloudChapter`.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AndroidCloudChapter {
    pub name: String,
    #[serde(rename = "messageId")]
    pub message_id: i64,
    #[serde(rename = "fileId", default)]
    pub file_id: i64,
    #[serde(rename = "remoteFileId", default)]
    pub remote_file_id: String,
    #[serde(default)]
    pub date: i64,
    #[serde(rename = "chatId", default)]
    pub chat_id: i64,
    #[serde(rename = "fileName", default)]
    pub file_name: String,
    #[serde(rename = "fileExt", default)]
    pub file_ext: String,
    #[serde(rename = "fileSizeBytes", default)]
    pub file_size_bytes: u64,
    #[serde(default)]
    pub sha256: String,
    #[serde(rename = "isTranslated", default)]
    pub is_translated: bool,
    #[serde(rename = "topicId", default)]
    pub topic_id: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AndroidCloudManga {
    pub title: String,
    #[serde(default)]
    pub description: String,
    #[serde(rename = "coverUrl", default)]
    pub cover_url: String,
    #[serde(default)]
    pub chapters: Vec<AndroidCloudChapter>,
    #[serde(rename = "isNovel", default)]
    pub is_novel: bool,
    #[serde(rename = "mediaType", default)]
    pub media_type: String,
}

pub fn normalize_title_key(raw: &str) -> String {
    raw.trim()
        .to_lowercase()
        .chars()
        .map(|c| match c {
            'á' | 'à' | 'â' | 'ã' | 'ä' => 'a',
            'é' | 'è' | 'ê' | 'ë' => 'e',
            'í' | 'ì' | 'î' | 'ï' => 'i',
            'ó' | 'ò' | 'ô' | 'õ' | 'ö' => 'o',
            'ú' | 'ù' | 'û' | 'ü' => 'u',
            'ç' => 'c',
            c if c.is_alphanumeric() || c.is_whitespace() => c,
            _ => ' ',
        })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

/// Builds collision-free Telegram forum topic name for a work + media type.
/// Example: `[Mangá] One Piece`, `[Anime] One Piece`, `[Light Novel] One Piece`.
pub fn work_topic_title(media: CloudMediaType, work_title: &str) -> String {
    let clean = work_title.trim();
    let prefix = media.topic_prefix();
    let already_prefixed = clean.starts_with("[Mangá] ")
        || clean.starts_with("[Manga] ")
        || clean.starts_with("[Anime] ")
        || clean.starts_with("[Light Novel] ")
        || clean.starts_with("[Novel] ");
    let base = if already_prefixed {
        clean.to_string()
    } else {
        format!("{prefix}{clean}")
    };
    base.chars().take(128).collect()
}

/// Strict anti-splitting check: rejects any filename shaped like `.part1`, `_part2`, `.z01`, etc.
pub fn is_forbidden_fragment_name(name: &str) -> bool {
    let low = name.to_ascii_lowercase();
    if low.contains(".part") || low.contains("_part") {
        // Ensure a digit follows `.part` or `_part`
        for marker in [".part", "_part"] {
            if let Some(idx) = low.find(marker) {
                let tail = &low[idx + marker.len()..];
                if tail.chars().next().map(|c| c.is_ascii_digit()).unwrap_or(false) {
                    return true;
                }
            }
        }
    }
    if low.len() >= 4 {
        let ext = &low[low.len() - 4..];
        let b = ext.as_bytes();
        if b[0] == b'.' && (b[1] == b'z' || b[1] == b'r') && b[2].is_ascii_digit() && b[3].is_ascii_digit() {
            return true;
        }
    }
    false
}

/// Validates that an Anime episode file is a real consolidated video container (never HLS/DASH playlists).
pub fn validate_anime_video_file(path: &Path) -> Result<String, String> {
    let fname = path
        .file_name()
        .and_then(|s| s.to_str())
        .ok_or_else(|| "Nome de arquivo de vídeo inválido.".to_string())?;
    if is_forbidden_fragment_name(fname) {
        return Err(format!("Arquivo particionado proibido: {fname}. Um episódio deve ser um único arquivo."));
    }
    let ext = path
        .extension()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    match ext.as_str() {
        "mp4" | "mkv" | "webm" | "m4v" | "ts" | "mov" | "avi" | "flv" => Ok(ext),
        "m3u8" | "mpd" => Err(format!(
            "Playlist temporária (.{ext}) não pode ser enviada como episódio completo. Consolide o vídeo antes do upload."
        )),
        "tmp" | "part" => Err(format!("Arquivo incompleto (.{ext}) não pode ser enviado ao Telegram Cloud.")),
        _ => Err(format!("Formato de vídeo não suportado para upload de anime: .{ext}")),
    }
}

/// Validates any media file before enqueueing/uploading, enforcing the single-file ceiling with zero splitting.
pub fn validate_single_file_upload(
    media: CloudMediaType,
    path: &Path,
    size_bytes: u64,
    limits: &AccountLimitsDto,
) -> Result<String, String> {
    let fname = path
        .file_name()
        .and_then(|s| s.to_str())
        .ok_or_else(|| "Nome de arquivo inválido.".to_string())?;
    if is_forbidden_fragment_name(fname) {
        return Err(format!("Regra de arquivo único violada: '{fname}' parece um fragmento particionado."));
    }
    if size_bytes == 0 {
        return Err("O arquivo está vazio (0 bytes).".into());
    }
    let ext = match media {
        CloudMediaType::Anime => validate_anime_video_file(path)?,
        CloudMediaType::Manga => {
            let e = path.extension().and_then(|s| s.to_str()).unwrap_or("").to_ascii_lowercase();
            match e.as_str() {
                "cbz" | "cbr" | "pdf" | "zip" => e,
                "tmp" | "part" => return Err("Capítulo incompleto não pode ser enviado.".into()),
                _ => e,
            }
        }
        CloudMediaType::Novel => {
            let e = path.extension().and_then(|s| s.to_str()).unwrap_or("").to_ascii_lowercase();
            match e.as_str() {
                "epub" | "html" | "htm" | "txt" | "pdf" | "azw3" | "fb2" => e,
                "tmp" | "part" => return Err("Capítulo de novel incompleto não pode ser enviado.".into()),
                _ => e,
            }
        }
    };
    if limits.max_single_file_bytes > 0 && size_bytes > limits.max_single_file_bytes {
        let mb = size_bytes as f64 / (1024.0 * 1024.0);
        let lim_mb = limits.max_single_file_bytes as f64 / (1024.0 * 1024.0);
        return Err(format!(
            "O arquivo ({mb:.1} MB) ultrapassa o limite de arquivo único disponível ({lim_mb:.0} MB via {}). O arquivo local foi preservado e NÃO foi particionado.",
            limits.method
        ));
    }
    Ok(ext)
}

pub fn resolve_account_limits(tdlib_authenticated: bool, tdlib_is_premium: bool, has_bot_token: bool) -> AccountLimitsDto {
    if tdlib_authenticated {
        if tdlib_is_premium {
            AccountLimitsDto {
                method: "TDLIB_PREMIUM".into(),
                is_premium: true,
                max_single_file_bytes: TDLIB_PREMIUM_MAX_BYTES,
                single_file_only: true,
            }
        } else {
            AccountLimitsDto {
                method: "TDLIB_STANDARD".into(),
                is_premium: false,
                max_single_file_bytes: TDLIB_STANDARD_MAX_BYTES,
                single_file_only: true,
            }
        }
    } else if has_bot_token {
        AccountLimitsDto {
            method: "BOT_API".into(),
            is_premium: false,
            max_single_file_bytes: BOT_API_MAX_GETFILE_BYTES,
            single_file_only: true,
        }
    } else {
        AccountLimitsDto {
            method: "UNCONFIGURED".into(),
            is_premium: false,
            max_single_file_bytes: 0,
            single_file_only: true,
        }
    }
}

/// All 5 mandatory guards from Section 8 before deleting a local file after upload.
pub fn can_delete_local_after_upload(
    user_opted_in: bool,
    upload_completed: bool,
    remote_confirmed: bool,
    integrity_verified: bool,
    translation_pending: bool,
) -> bool {
    user_opted_in && upload_completed && remote_confirmed && integrity_verified && !translation_pending
}

/// Computes SHA-256 of any file (including >1 GB videos) using fixed 64 KB streaming buffer.
pub fn compute_file_sha256_streaming(path: &Path) -> Result<(String, u64), String> {
    let mut file = std::fs::File::open(path)
        .map_err(|e| format!("Falha abrindo arquivo para hash: {e}"))?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; STREAM_BUF_BYTES];
    let mut total: u64 = 0;
    loop {
        let n = file.read(&mut buf).map_err(|e| format!("Erro lendo arquivo: {e}"))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
        total += n as u64;
    }
    Ok((hex::encode(hasher.finalize()), total))
}

/// Exports raw Light Novel chapter content/translation as a self-contained UTF-8 HTML document
/// preserving metadata, work title, chapter order, paragraphs, special characters, and embedded images.
pub fn build_novel_chapter_html(
    work_title: &str,
    chapter_name: &str,
    chapter_order: Option<f64>,
    lang: &str,
    is_translated: bool,
    body_html_or_text: &str,
) -> String {
    let esc = |s: &str| {
        s.replace('&', "&amp;")
            .replace('<', "&lt;")
            .replace('>', "&gt;")
            .replace('"', "&quot;")
    };
    let has_html_tags = body_html_or_text.contains("<p")
        || body_html_or_text.contains("<div")
        || body_html_or_text.contains("<br")
        || body_html_or_text.contains("<img");
    let body = if has_html_tags {
        crate::local_source::sanitize_novel_html(body_html_or_text)
    } else {
        body_html_or_text
            .split("\n\n")
            .map(|p| p.trim())
            .filter(|p| !p.is_empty())
            .map(|p| format!("<p>{}</p>", esc(p).replace('\n', "<br/>")))
            .collect::<Vec<_>>()
            .join("\n")
    };
    let variant = if is_translated { "translated" } else { "original" };
    let order_str = chapter_order.map(|n| format!("{n}")).unwrap_or_default();
    format!(
        "<!DOCTYPE html>\n<html lang=\"{lang}\">\n<head>\n<meta charset=\"UTF-8\"/>\n<meta name=\"nox-work-title\" content=\"{wt}\"/>\n<meta name=\"nox-chapter-name\" content=\"{cn}\"/>\n<meta name=\"nox-chapter-order\" content=\"{ord}\"/>\n<meta name=\"nox-variant\" content=\"{variant}\"/>\n<title>{wt} — {cn}</title>\n<style>body{{font-family:Georgia,serif;max-width:740px;margin:2rem auto;padding:0 1.25rem;line-height:1.7;background:#0e0b16;color:#f4f0ff}}img{{max-width:100%;height:auto;border-radius:6px}}h1,h2{{color:#d8b4fe}}</style>\n</head>\n<body>\n<h1>{wt}</h1>\n<h2>{cn}</h2>\n<article>\n{body}\n</article>\n</body>\n</html>\n",
        lang = esc(if lang.is_empty() { "pt-BR" } else { lang }),
        wt = esc(work_title),
        cn = esc(chapter_name),
        ord = esc(&order_str),
        variant = variant,
        body = body
    )
}

/// Consolidates an authorized HLS/DASH playlist into a single lossless MKV/MP4 using `ffmpeg -c copy`.
pub async fn consolidate_stream_copy(input_url_or_path: &str, out_path: &Path) -> Result<u64, String> {
    let ffmpeg_bin = std::env::var_os("PATH")
        .and_then(|paths| {
            std::env::split_paths(&paths).find_map(|d| {
                let c = d.join(if cfg!(windows) { "ffmpeg.exe" } else { "ffmpeg" });
                if c.is_file() { Some(c) } else { None }
            })
        })
        .unwrap_or_else(|| PathBuf::from(if cfg!(windows) { "ffmpeg.exe" } else { "ffmpeg" }));
    let status = tokio::process::Command::new(ffmpeg_bin)
        .args(["-y", "-loglevel", "error", "-i", input_url_or_path, "-c", "copy", "-bsf:a", "aac_adtstoasc"])
        .arg(out_path)
        .status()
        .await
        .map_err(|e| format!("Falha executando ffmpeg: {e}"))?;
    if !status.success() {
        return Err("Falha consolidando stream em arquivo único sem recompressão.".into());
    }
    let meta = tokio::fs::metadata(out_path)
        .await
        .map_err(|e| format!("Arquivo consolidado ausente: {e}"))?;
    if meta.len() == 0 {
        return Err("Arquivo consolidado resultou em 0 bytes.".into());
    }
    Ok(meta.len())
}

/// Parses Android's `nox_cloud_index.json` (preserving legacy manga entries without `mediaType`).
pub fn parse_android_cloud_index(raw_json: &str) -> Result<Vec<AndroidCloudManga>, String> {
    let parsed: Vec<AndroidCloudManga> = serde_json::from_str(raw_json)
        .map_err(|e| format!("Índice Telegram Cloud inválido: {e}"))?;
    Ok(parsed
        .into_iter()
        .map(|mut m| {
            if m.media_type.trim().is_empty() {
                m.media_type = if m.is_novel { "NOVEL".into() } else { "MANGA".into() };
            }
            m
        })
        .collect())
}

/// Streaming Bot API `sendDocument` (strictly <= 20 MB, zero RAM load, single file, optional topic).
pub async fn send_document_bot_api_streaming(
    client: &reqwest::Client,
    api_base: &str,
    bot_token: &str,
    chat_id: i64,
    topic_id: Option<i64>,
    file_path: &Path,
    upload_filename: &str,
    caption: &str,
) -> Result<(i64, String, u64), String> {
    let meta = tokio::fs::metadata(file_path)
        .await
        .map_err(|e| format!("Arquivo inacessível: {e}"))?;
    let total_bytes = meta.len();
    if total_bytes == 0 {
        return Err("Arquivo vazio (0 bytes).".into());
    }
    if total_bytes > BOT_API_MAX_GETFILE_BYTES {
        return Err(format!(
            "Arquivo ({:.1} MB) excede limite da Bot API (20 MB). Conecte sua conta TDLib para enviar arquivos únicos de até 2 GB (4 GB Premium). Nada foi particionado.",
            total_bytes as f64 / (1024.0 * 1024.0)
        ));
    }
    if is_forbidden_fragment_name(upload_filename) {
        return Err(format!("Envio bloqueado: nome de fragmento particionado ({upload_filename})."));
    }
    let f = tokio::fs::File::open(file_path)
        .await
        .map_err(|e| format!("Falha abrindo arquivo para streaming: {e}"))?;
    let stream = ReaderStream::with_capacity(f, STREAM_BUF_BYTES);
    let body = reqwest::Body::wrap_stream(stream);
    let part = Part::stream_with_length(body, total_bytes).file_name(upload_filename.to_string());
    let mut form = Form::new()
        .text("chat_id", chat_id.to_string())
        .text("caption", caption.chars().take(1024).collect::<String>())
        .part("document", part);
    if let Some(tid) = topic_id.filter(|&id| id > 0) {
        form = form.text("message_thread_id", tid.to_string());
    }
    let url = format!("{}/bot{}/sendDocument", api_base.trim_end_matches('/'), bot_token.trim());
    let resp = client
        .post(&url)
        .multipart(form)
        .send()
        .await
        .map_err(|e| format!("Erro de rede enviando ao Telegram: {e}"))?;
    let status = resp.status();
    let json_val: Value = resp
        .json()
        .await
        .map_err(|e| format!("Resposta inválida da Bot API ({status}): {e}"))?;
    if !json_val.get("ok").and_then(|v| v.as_bool()).unwrap_or(false) {
        let desc = json_val.get("description").and_then(|v| v.as_str()).unwrap_or("erro desconhecido");
        return Err(format!("Telegram Bot API rejeitou envio: {desc}"));
    }
    let res = json_val.get("result").cloned().unwrap_or(Value::Null);
    let msg_id = res.get("message_id").and_then(|v| v.as_i64()).unwrap_or(0);
    let doc = res.get("document").or_else(|| res.get("video"));
    let remote_file_id = doc
        .and_then(|d| d.get("file_id"))
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();
    let remote_size = doc
        .and_then(|d| d.get("file_size"))
        .and_then(|v| v.as_u64())
        .unwrap_or(0);
    if msg_id <= 0 || remote_file_id.is_empty() {
        return Err("Resposta do Telegram sem message_id ou file_id confirmados.".into());
    }
    if remote_size > 0 && remote_size != total_bytes {
        return Err(format!(
            "Divergência de integridade: local={total_bytes} B vs remoto={remote_size} B. Arquivo local preservado."
        ));
    }
    Ok((msg_id, remote_file_id, if remote_size > 0 { remote_size } else { total_bytes }))
}

/// Streaming Bot API restore (`getFile` + disk stream + SHA-256 verification).
pub async fn download_document_bot_api_streaming(
    client: &reqwest::Client,
    api_base: &str,
    bot_token: &str,
    remote_file_id: &str,
    dest_path: &Path,
    expected_size: u64,
    expected_sha256: &str,
) -> Result<(u64, String), String> {
    let base = api_base.trim_end_matches('/');
    let gf_url = format!("{base}/bot{}/getFile?file_id={}", bot_token.trim(), urlencoding_simple(remote_file_id));
    let gf: Value = client
        .get(&gf_url)
        .send()
        .await
        .map_err(|e| format!("Falha getFile: {e}"))?
        .json()
        .await
        .map_err(|e| format!("JSON getFile inválido: {e}"))?;
    if !gf.get("ok").and_then(|v| v.as_bool()).unwrap_or(false) {
        return Err("Bot API getFile falhou ou arquivo excede 20 MB.".into());
    }
    let remote_path = gf
        .pointer("/result/file_path")
        .and_then(|v| v.as_str())
        .ok_or_else(|| "file_path ausente em getFile.".to_string())?;
    let dl_url = format!("{base}/file/bot{}/{}", bot_token.trim(), remote_path);
    if let Some(parent) = dest_path.parent() {
        tokio::fs::create_dir_all(parent).await.map_err(|e| e.to_string())?;
    }
    let tmp_path = dest_path.with_extension(format!(
        "{}.noxparttmp",
        dest_path.extension().and_then(|s| s.to_str()).unwrap_or("bin")
    ));
    let mut resp = client
        .get(&dl_url)
        .send()
        .await
        .map_err(|e| format!("Erro baixando do Telegram: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {} ao restaurar arquivo do Telegram.", resp.status()));
    }
    let mut out = tokio::fs::File::create(&tmp_path).await.map_err(|e| e.to_string())?;
    let mut hasher = Sha256::new();
    let mut total: u64 = 0;
    while let Some(chunk) = resp.chunk().await.map_err(|e| e.to_string())? {
        hasher.update(&chunk);
        out.write_all(&chunk).await.map_err(|e| e.to_string())?;
        total += chunk.len() as u64;
    }
    out.flush().await.map_err(|e| e.to_string())?;
    drop(out);
    let actual_sha = hex::encode(hasher.finalize());
    if expected_size > 0 && total != expected_size {
        let _ = tokio::fs::remove_file(&tmp_path).await;
        return Err(format!("Tamanho restaurado divergente: esperado={expected_size} B, recebido={total} B."));
    }
    if !expected_sha256.trim().is_empty() && !actual_sha.eq_ignore_ascii_case(expected_sha256.trim()) {
        let _ = tokio::fs::remove_file(&tmp_path).await;
        return Err("SHA-256 restaurado diverge do registro original. Arquivo corrompido descartado.".into());
    }
    tokio::fs::rename(&tmp_path, dest_path).await.map_err(|e| e.to_string())?;
    Ok((total, actual_sha))
}

pub async fn create_forum_topic_bot_api(
    client: &reqwest::Client,
    api_base: &str,
    bot_token: &str,
    chat_id: i64,
    name: &str,
) -> Result<Option<i64>, String> {
    let clean = name.trim();
    if clean.is_empty() || bot_token.trim().is_empty() || chat_id == 0 {
        return Ok(None);
    }
    let truncated: String = clean.chars().take(128).collect();
    let url = format!("{}/bot{}/createForumTopic", api_base.trim_end_matches('/'), bot_token.trim());
    let resp = client
        .post(&url)
        .json(&serde_json::json!({
            "chat_id": chat_id,
            "name": truncated,
        }))
        .send()
        .await
        .map_err(|e| format!("Falha createForumTopic: {e}"))?;
    let body: Value = resp
        .json()
        .await
        .map_err(|e| format!("JSON createForumTopic inválido: {e}"))?;
    if !body.get("ok").and_then(|v| v.as_bool()).unwrap_or(false) {
        let desc = body.get("description").and_then(|v| v.as_str()).unwrap_or("").to_ascii_lowercase();
        if desc.contains("not a forum") || desc.contains("topics_disabled") || desc.contains("chat_not_modified") {
            return Ok(None);
        }
        return Ok(None);
    }
    Ok(body.pointer("/result/message_thread_id").and_then(|v| v.as_i64()).filter(|&id| id > 0))
}

fn urlencoding_simple(s: &str) -> String {
    s.bytes()
        .map(|b| {
            if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~') {
                (b as char).to_string()
            } else {
                format!("%{b:02X}")
            }
        })
        .collect()
}

/// Active cancellation registry shared across queued Telegram Cloud jobs.
#[derive(Default)]
pub struct TelegramCloudRuntime {
    pub cancels: Mutex<HashMap<String, Arc<std::sync::atomic::AtomicBool>>>,
}

impl TelegramCloudRuntime {
    pub fn new() -> Self {
        Self::default()
    }
    pub fn register(&self, job_id: &str) -> Arc<std::sync::atomic::AtomicBool> {
        let flag = Arc::new(std::sync::atomic::AtomicBool::new(false));
        if let Ok(mut m) = self.cancels.lock() {
            m.insert(job_id.to_string(), flag.clone());
        }
        flag
    }
    pub fn cancel(&self, job_id: &str) -> bool {
        if let Ok(m) = self.cancels.lock() {
            if let Some(f) = m.get(job_id) {
                f.store(true, std::sync::atomic::Ordering::SeqCst);
                return true;
            }
        }
        false
    }
    pub fn finish(&self, job_id: &str) {
        if let Ok(mut m) = self.cancels.lock() {
            m.remove(job_id);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn homonymous_topics_never_collide_across_3_media() {
        let m = work_topic_title(CloudMediaType::Manga, "One Piece");
        let a = work_topic_title(CloudMediaType::Anime, "One Piece");
        let n = work_topic_title(CloudMediaType::Novel, "One Piece");
        assert_eq!(m, "[Mangá] One Piece");
        assert_eq!(a, "[Anime] One Piece");
        assert_eq!(n, "[Light Novel] One Piece");
        assert_ne!(m, a);
        assert_ne!(a, n);
        assert_ne!(m, n);
    }

    #[test]
    fn single_file_policy_enforces_limits_and_blocks_splitting() {
        let bot = resolve_account_limits(false, false, true);
        let std_td = resolve_account_limits(true, false, false);
        let prem_td = resolve_account_limits(true, true, false);

        assert_eq!(bot.max_single_file_bytes, BOT_API_MAX_GETFILE_BYTES);
        assert_eq!(std_td.max_single_file_bytes, TDLIB_STANDARD_MAX_BYTES);
        assert_eq!(prem_td.max_single_file_bytes, TDLIB_PREMIUM_MAX_BYTES);

        assert!(validate_single_file_upload(CloudMediaType::Manga, Path::new("ch1.cbz"), 18 * 1024 * 1024, &bot).is_ok());
        assert!(validate_single_file_upload(CloudMediaType::Manga, Path::new("ch1.cbz"), 25 * 1024 * 1024, &bot).is_err());
        assert!(validate_single_file_upload(CloudMediaType::Manga, Path::new("ch1.cbz"), 300 * 1024 * 1024, &std_td).is_ok());
        assert!(validate_single_file_upload(CloudMediaType::Anime, Path::new("ep1.mkv"), 1_500_000_000, &std_td).is_ok());
        assert!(validate_single_file_upload(CloudMediaType::Anime, Path::new("ep1.mkv"), 2_500_000_000, &std_td).is_err());
        assert!(validate_single_file_upload(CloudMediaType::Anime, Path::new("ep1.mkv"), 2_500_000_000, &prem_td).is_ok());
        assert!(validate_single_file_upload(CloudMediaType::Anime, Path::new("ep1.mkv"), 4_500_000_000, &prem_td).is_err());

        // Partitioned fragment filenames MUST always be rejected
        assert!(is_forbidden_fragment_name("cap18.cbz.part1"));
        assert!(is_forbidden_fragment_name("cap18_part2.cbz"));
        assert!(is_forbidden_fragment_name("archive.z01"));
        assert!(!is_forbidden_fragment_name("apartment_ch1.cbz"));
        assert!(validate_single_file_upload(CloudMediaType::Manga, Path::new("cap18_part1.cbz"), 1024, &std_td).is_err());
    }

    #[test]
    fn anime_format_validation_accepts_video_and_rejects_playlists() {
        for ok in ["ep.mp4", "ep.mkv", "ep.webm", "ep.m4v", "ep.ts", "ep.mov", "ep.avi"] {
            assert!(validate_anime_video_file(Path::new(ok)).is_ok(), "Expected ok for {ok}");
        }
        for bad in ["master.m3u8", "manifest.mpd", "ep.mp4.tmp", "ep.part", "ep_part1.mp4"] {
            assert!(validate_anime_video_file(Path::new(bad)).is_err(), "Expected reject for {bad}");
        }
    }

    #[test]
    fn deletion_guard_requires_all_5_conditions() {
        assert!(can_delete_local_after_upload(true, true, true, true, false));
        assert!(!can_delete_local_after_upload(false, true, true, true, false));
        assert!(!can_delete_local_after_upload(true, false, true, true, false));
        assert!(!can_delete_local_after_upload(true, true, false, true, false));
        assert!(!can_delete_local_after_upload(true, true, true, false, false));
        assert!(!can_delete_local_after_upload(true, true, true, true, true));
    }

    #[test]
    fn legacy_android_manga_index_remains_backward_compatible() {
        let legacy = r#"[{"title":"Berserk","chapters":[{"name":"Cap. 1","messageId":101,"fileId":5,"remoteFileId":"ABC"}],"isNovel":false}]"#;
        let items = parse_android_cloud_index(legacy).unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].media_type, "MANGA");
        assert_eq!(items[0].chapters[0].name, "Cap. 1");
    }

    #[test]
    fn streaming_sha256_and_novel_html_preserve_metadata_and_unicode() {
        let dir = tempfile::tempdir().unwrap();
        let p = dir.path().join("sample.bin");
        let mut f = std::fs::File::create(&p).unwrap();
        let data = b"Project Nox Telegram Cloud R7 streaming hash test!\n";
        f.write_all(data).unwrap();
        let (sha, len) = compute_file_sha256_streaming(&p).unwrap();
        assert_eq!(len, data.len() as u64);
        assert_eq!(sha, hex::encode(Sha256::digest(data)));

        let html = build_novel_chapter_html("Mushoku Tensei", "Capítulo 1 — Prólogo", Some(1.0), "pt-BR", true, "Primeiro parágrafo com acentuação.\n\nSegundo parágrafo.");
        assert!(html.contains("nox-variant\" content=\"translated\""));
        assert!(html.contains("Capítulo 1 — Prólogo"));
        assert!(html.contains("<p>Primeiro parágrafo com acentuação.</p>"));
    }

    #[tokio::test]
    async fn bot_api_streaming_upload_and_restore_roundtrip_sha256() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let payload = b"SINGLE_FILE_R7_TELEGRAM_PAYLOAD_OK_0123456789".to_vec();
        let payload_srv = payload.clone();
        let srv = tokio::spawn(async move {
            // Request 1: sendDocument
            let (mut s1, _) = listener.accept().await.unwrap();
            let mut buf = vec![0u8; 65536];
            let _ = s1.read(&mut buf).await.unwrap();
            let body1 = format!(r#"{{"ok":true,"result":{{"message_id":777,"document":{{"file_id":"FID_R7","file_size":{}}}}}}}"#, payload_srv.len());
            let resp1 = format!("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body1}", body1.len());
            s1.write_all(resp1.as_bytes()).await.unwrap();
            // Request 2: getFile
            let (mut s2, _) = listener.accept().await.unwrap();
            let _ = s2.read(&mut buf).await.unwrap();
            let body2 = r#"{"ok":true,"result":{"file_path":"docs/test.cbz"}}"#;
            let resp2 = format!("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body2}", body2.len());
            s2.write_all(resp2.as_bytes()).await.unwrap();
            // Request 3: file download
            let (mut s3, _) = listener.accept().await.unwrap();
            let _ = s3.read(&mut buf).await.unwrap();
            let hdr3 = format!("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", payload_srv.len());
            s3.write_all(hdr3.as_bytes()).await.unwrap();
            s3.write_all(&payload_srv).await.unwrap();
        });

        let dir = tempfile::tempdir().unwrap();
        let src = dir.path().join("cap1.cbz");
        let dst = dir.path().join("restored_cap1.cbz");
        std::fs::write(&src, &payload).unwrap();
        let (expected_sha, _) = compute_file_sha256_streaming(&src).unwrap();

        let client = reqwest::Client::new();
        let base = format!("http://{addr}");
        let (msg_id, fid, rsize) = send_document_bot_api_streaming(
            &client, &base, "TEST_TOK", -100123456, Some(42), &src, "cap1.cbz", "Test caption"
        ).await.unwrap();
        assert_eq!(msg_id, 777);
        assert_eq!(fid, "FID_R7");
        assert_eq!(rsize, payload.len() as u64);

        let (dl_size, dl_sha) = download_document_bot_api_streaming(
            &client, &base, "TEST_TOK", "FID_R7", &dst, payload.len() as u64, &expected_sha
        ).await.unwrap();
        assert_eq!(dl_size, payload.len() as u64);
        assert_eq!(dl_sha, expected_sha);
        assert_eq!(std::fs::read(&dst).unwrap(), payload);
        let _ = srv.await;
    }
}
