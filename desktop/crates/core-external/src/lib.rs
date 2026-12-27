//! Clean-room external audiovisual ecosystem adapters for Project Nox Desktop (Ponto 7):
//! - Stremio Addon Protocol HTTP client (shared with Nuvio HTTP add-ons)
//! - Nuvio JS plugin repository parser & static safety validator (zero Node.js required)
//! - CloudStream `.cs3` repository parser & ZIP Slip/native-lib validator (zero GPL-3.0 code)

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::io::Read;
use std::path::Path;
use thiserror::Error;
use url::Url;

pub mod debrid;

pub const MAX_MANIFEST_BYTES: usize = 10 * 1024 * 1024;
pub const MAX_PLUGIN_BYTES: u64 = 32 * 1024 * 1024;
pub const ANIME_NAMESPACE_BIT: u64 = 1u64 << 63;

#[derive(Debug, Error)]
pub enum ExternalError {
    #[error("Invalid URL: {0}")]
    InvalidUrl(String),
    #[error("HTTP error: {0}")]
    Http(#[from] reqwest::Error),
    #[error("JSON error: {0}")]
    Json(#[from] serde_json::Error),
    #[error("IO error: {0}")]
    Io(#[from] std::io::Error),
    #[error("ZIP error: {0}")]
    Zip(#[from] zip::result::ZipError),
    #[error("Security policy violation: {0}")]
    Policy(String),
    #[error("Format detection failed")]
    UnknownFormat,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ExternalRepoFormat {
    Aniyomi,
    Stremio,
    NuvioJs,
    Cloudstream,
}

impl ExternalRepoFormat {
    pub fn id(&self) -> &'static str {
        match self {
            ExternalRepoFormat::Aniyomi => "aniyomi",
            ExternalRepoFormat::Stremio => "stremio",
            ExternalRepoFormat::NuvioJs => "nuvio_js",
            ExternalRepoFormat::Cloudstream => "cloudstream",
        }
    }

    pub fn badge_label(&self) -> &'static str {
        match self {
            ExternalRepoFormat::Aniyomi => "Aniyomi",
            ExternalRepoFormat::Stremio => "Stremio",
            ExternalRepoFormat::NuvioJs => "Nuvio JS",
            ExternalRepoFormat::Cloudstream => "CloudStream",
        }
    }
}

/// Deterministic 64-bit anime-namespaced source ID matching Android `ExternalSourceId.compute`.
pub fn compute_external_source_id(format: ExternalRepoFormat, raw_key: &str) -> i64 {
    let namespaced = format!("{}:{}", format.id(), raw_key.trim().to_lowercase());
    let digest = Sha256::digest(namespaced.as_bytes());
    let mut acc: u64 = 0;
    for b in &digest[..8] {
        acc = (acc << 8) | (*b as u64);
    }
    (acc | ANIME_NAMESPACE_BIT) as i64
}

pub fn validate_external_url(raw: &str) -> Result<String, ExternalError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(ExternalError::InvalidUrl("Empty URL".into()));
    }
    let normalized = if trimmed.to_ascii_lowercase().starts_with("stremio://") {
        format!("https://{}", &trimmed["stremio://".len()..])
    } else {
        trimmed.to_string()
    };
    let parsed = Url::parse(&normalized).map_err(|e| ExternalError::InvalidUrl(e.to_string()))?;
    let host = parsed.host_str().unwrap_or("").to_lowercase();
    if host.is_empty() {
        return Err(ExternalError::InvalidUrl("Missing host".into()));
    }
    let is_loopback = host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]";
    let scheme = parsed.scheme().to_lowercase();
    if scheme != "https" && !(scheme == "http" && is_loopback) {
        return Err(ExternalError::Policy(
            "Only HTTPS URLs permitted (HTTP allowed only for loopback tests)".into(),
        ));
    }
    Ok(normalized)
}

pub fn is_html_or_xml(bytes: &[u8]) -> bool {
    bytes
        .iter()
        .copied()
        .find(|b| !b.is_ascii_whitespace())
        .map(|b| b == b'<')
        .unwrap_or(false)
}

pub fn detect_repo_format(url: &str, body: &str) -> Result<Option<ExternalRepoFormat>, ExternalError> {
    let trimmed = body.trim_start();
    if trimmed.starts_with('<') {
        return Err(ExternalError::Policy(
            "Received HTML/XML instead of a valid JSON manifest".into(),
        ));
    }
    let lu = url.to_lowercase();
    let lb = trimmed.to_lowercase();
    if trimmed.starts_with('{') && lb.contains("\"pluginlists\"") {
        return Ok(Some(ExternalRepoFormat::Cloudstream));
    }
    if trimmed.starts_with('[') && lb.contains(".cs3") && lb.contains("\"internalname\"") {
        return Ok(Some(ExternalRepoFormat::Cloudstream));
    }
    if trimmed.starts_with('{')
        && lb.contains("\"resources\"")
        && lb.contains("\"types\"")
        && lb.contains("\"id\"")
        && (lu.ends_with("/manifest.json") || lb.contains("\"catalogs\"") || lb.contains("\"idprefixes\""))
    {
        return Ok(Some(ExternalRepoFormat::Stremio));
    }
    if trimmed.starts_with('{')
        && (lb.contains("\"providers\"") || lb.contains("\"scrapers\"") || lb.contains("\"plugins\""))
        && (lb.contains(".js") || lb.contains("\"scripturl\""))
    {
        return Ok(Some(ExternalRepoFormat::NuvioJs));
    }
    if lu.ends_with("index.min.json") || lu.ends_with("index.pb") {
        return Ok(Some(ExternalRepoFormat::Aniyomi));
    }
    Ok(None)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioCatalog {
    pub r#type: String,
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub supports_search: bool,
    #[serde(default)]
    pub extra_required: Vec<String>,
    #[serde(default)]
    pub extra_supported: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioResourceSpec {
    pub name: String,
    #[serde(default)]
    pub types: Vec<String>,
    #[serde(default)]
    pub id_prefixes: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioSubtitle {
    pub id: String,
    pub url: String,
    pub lang: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioManifestSummary {
    pub id: String,
    pub version: String,
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub types: Vec<String>,
    #[serde(default)]
    pub id_prefixes: Vec<String>,
    #[serde(default)]
    pub resources: Vec<StremioResourceSpec>,
    #[serde(default)]
    pub catalogs: Vec<StremioCatalog>,
    pub manifest_url: String,
    pub source_id: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioStream {
    pub title: String,
    pub url: String,
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub info_hash: Option<String>,
    #[serde(default)]
    pub file_idx: Option<u32>,
    #[serde(default)]
    pub filename: Option<String>,
    #[serde(default)]
    pub video_size: Option<u64>,
    #[serde(default)]
    pub binge_group: Option<String>,
    pub is_torrent_info_hash: bool,
    pub unsupported_reason: Option<String>,
}

/// Canonicalize Stremio addon manifest URL for deduplication (lowercase scheme/host,
/// `stremio://` -> `https://`, preserve `/:config?/` segments, ensure `/manifest.json`).
pub fn canonicalize_stremio_url(raw: &str) -> Result<String, ExternalError> {
    let valid = validate_external_url(raw)?;
    let mut parsed = Url::parse(&valid).map_err(|e| ExternalError::InvalidUrl(e.to_string()))?;
    let trimmed_path = parsed.path().trim_end_matches('/').to_string();
    let final_path = if trimmed_path.to_ascii_lowercase().ends_with("/manifest.json") {
        trimmed_path
    } else {
        format!("{trimmed_path}/manifest.json")
    };
    parsed.set_path(&final_path);
    Ok(parsed.to_string())
}

pub fn parse_stremio_manifest(manifest_url: &str, body: &str) -> Result<StremioManifestSummary, ExternalError> {
    let v: serde_json::Value = serde_json::from_str(body)?;
    let id = v.get("id").and_then(|x| x.as_str()).unwrap_or("").trim().to_string();
    let name = v.get("name").and_then(|x| x.as_str()).unwrap_or("").trim().to_string();
    let version = v.get("version").and_then(|x| x.as_str()).unwrap_or("").trim().to_string();
    if id.is_empty() || name.is_empty() || version.is_empty() {
        return Err(ExternalError::Policy("Stremio manifest missing id/name/version".into()));
    }
    let types: Vec<String> = v
        .get("types")
        .and_then(|x| x.as_array())
        .map(|a| a.iter().filter_map(|i| i.as_str().map(str::to_string)).collect())
        .unwrap_or_default();
    let id_prefixes: Vec<String> = v
        .get("idPrefixes")
        .and_then(|x| x.as_array())
        .map(|a| a.iter().filter_map(|i| i.as_str().map(str::to_string)).collect())
        .unwrap_or_default();
    let resources: Vec<StremioResourceSpec> = v
        .get("resources")
        .and_then(|x| x.as_array())
        .map(|a| {
            a.iter()
                .filter_map(|el| {
                    if let Some(s) = el.as_str() {
                        Some(StremioResourceSpec {
                            name: s.to_string(),
                            types: types.clone(),
                            id_prefixes: id_prefixes.clone(),
                        })
                    } else if let Some(obj) = el.as_object() {
                        let rname = obj.get("name")?.as_str()?.to_string();
                        let rtypes = obj
                            .get("types")
                            .and_then(|x| x.as_array())
                            .map(|arr| arr.iter().filter_map(|i| i.as_str().map(str::to_string)).collect::<Vec<_>>())
                            .filter(|vv| !vv.is_empty())
                            .unwrap_or_else(|| types.clone());
                        let rpref = obj
                            .get("idPrefixes")
                            .and_then(|x| x.as_array())
                            .map(|arr| arr.iter().filter_map(|i| i.as_str().map(str::to_string)).collect::<Vec<_>>())
                            .filter(|vv| !vv.is_empty())
                            .unwrap_or_else(|| id_prefixes.clone());
                        Some(StremioResourceSpec { name: rname, types: rtypes, id_prefixes: rpref })
                    } else {
                        None
                    }
                })
                .collect()
        })
        .unwrap_or_default();
    let catalogs = v
        .get("catalogs")
        .and_then(|x| x.as_array())
        .map(|a| {
            a.iter()
                .filter_map(|c| {
                    let extras = c.get("extra").and_then(|x| x.as_array());
                    let mut extra_required = Vec::new();
                    let mut extra_supported = Vec::new();
                    let mut supports_search = false;
                    if let Some(earr) = extras {
                        for e in earr {
                            if let Some(en) = e.get("name").and_then(|x| x.as_str()) {
                                extra_supported.push(en.to_string());
                                if en.eq_ignore_ascii_case("search") {
                                    supports_search = true;
                                }
                                if e.get("isRequired").and_then(|x| x.as_bool()) == Some(true) {
                                    extra_required.push(en.to_string());
                                }
                            }
                        }
                    }
                    if let Some(es) = c.get("extraSupported").and_then(|x| x.as_array()) {
                        for e in es {
                            if let Some(en) = e.as_str() {
                                if !extra_supported.iter().any(|x| x == en) {
                                    extra_supported.push(en.to_string());
                                }
                                if en.eq_ignore_ascii_case("search") {
                                    supports_search = true;
                                }
                            }
                        }
                    }
                    if let Some(er) = c.get("extraRequired").and_then(|x| x.as_array()) {
                        for e in er {
                            if let Some(en) = e.as_str() {
                                if !extra_required.iter().any(|x| x == en) {
                                    extra_required.push(en.to_string());
                                }
                            }
                        }
                    }
                    Some(StremioCatalog {
                        r#type: c.get("type")?.as_str()?.to_string(),
                        id: c.get("id")?.as_str()?.to_string(),
                        name: c.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                        supports_search,
                        extra_required,
                        extra_supported,
                    })
                })
                .collect()
        })
        .unwrap_or_default();
    Ok(StremioManifestSummary {
        source_id: compute_external_source_id(ExternalRepoFormat::Stremio, &id),
        id,
        version,
        name,
        description: v.get("description").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        types,
        id_prefixes,
        resources,
        catalogs,
        manifest_url: manifest_url.to_string(),
    })
}

/// Static safety gate for Nuvio JS plugins blocking Node.js host/filesystem escape modules.
pub fn validate_nuvio_js_source(source: &str) -> Result<(), ExternalError> {
    if source.len() > 4 * 1024 * 1024 {
        return Err(ExternalError::Policy("JS plugin exceeds 4 MiB limit".into()));
    }
    let lower = source.to_lowercase();
    for forbidden in [
        "require('fs')",
        "require(\"fs\")",
        "require('node:fs')",
        "require(\"node:fs\")",
        "child_process",
        "require('net')",
        "require(\"net\")",
        "require('dgram')",
        "require(\"dgram\")",
        "require('os')",
        "require(\"os\")",
        "require('process')",
        "require(\"process\")",
    ] {
        if lower.contains(forbidden) {
            return Err(ExternalError::Policy(format!(
                "Forbidden host module reference blocked: {forbidden}"
            )));
        }
    }
    Ok(())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ValidatedCs3 {
    pub plugin_class_name: String,
    pub version: i64,
    pub has_dex: bool,
    pub has_native_libs: bool,
    pub sha256: String,
}

/// Validates a CloudStream `.cs3` archive against ZIP Slip, entry bombs, missing dex/manifest,
/// and flags native `.so` libraries so the sandbox can block them.
pub fn validate_cs3_archive(path: &Path) -> Result<ValidatedCs3, ExternalError> {
    let bytes = std::fs::read(path)?;
    if bytes.is_empty() || (bytes.len() as u64) > MAX_PLUGIN_BYTES {
        return Err(ExternalError::Policy("CS3 archive size out of bounds".into()));
    }
    let sha256 = hex::encode(Sha256::digest(&bytes));
    let cursor = std::io::Cursor::new(bytes);
    let mut zip = zip::ZipArchive::new(cursor)?;
    if zip.len() > 2000 {
        return Err(ExternalError::Policy("CS3 archive exceeds max entry count".into()));
    }
    let mut has_dex = false;
    let mut has_native_libs = false;
    let mut manifest_text: Option<String> = None;

    for i in 0..zip.len() {
        let mut entry = zip.by_index(i)?;
        let name = entry.name().to_string();
        if name.starts_with('/') || name.contains("..") || name.contains('\\') {
            return Err(ExternalError::Policy(format!("ZIP Slip blocked: {name}")));
        }
        if entry.is_dir() {
            continue;
        }
        let lower = name.to_lowercase();
        if lower == "classes.dex" || (lower.starts_with("classes") && lower.ends_with(".dex")) {
            has_dex = true;
        } else if lower.starts_with("lib/") && lower.ends_with(".so") {
            has_native_libs = true;
        } else if lower == "manifest.json" {
            let mut buf = Vec::new();
            entry.by_ref().take(2 * 1024 * 1024).read_to_end(&mut buf)?;
            manifest_text = Some(String::from_utf8_lossy(&buf).to_string());
        }
    }
    if !has_dex {
        return Err(ExternalError::Policy("CS3 archive missing classes.dex".into()));
    }
    let mtext = manifest_text.ok_or_else(|| ExternalError::Policy("CS3 archive missing manifest.json".into()))?;
    let mv: serde_json::Value = serde_json::from_str(&mtext)?;
    let plugin_class_name = mv
        .get("pluginClassName")
        .and_then(|x| x.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    if plugin_class_name.is_empty() {
        return Err(ExternalError::Policy("CS3 manifest.json missing pluginClassName".into()));
    }
    let version = mv.get("version").and_then(|x| x.as_i64()).unwrap_or(1);
    Ok(ValidatedCs3 {
        plugin_class_name,
        version,
        has_dex,
        has_native_libs,
        sha256,
    })
}

pub async fn fetch_and_detect_repo(raw_url: &str) -> Result<(String, ExternalRepoFormat, String), ExternalError> {
    let safe = validate_external_url(raw_url)?;
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(15))
        .build()?;
    let bytes = client.get(&safe).send().await?.error_for_status()?.bytes().await?;
    if bytes.len() > MAX_MANIFEST_BYTES {
        return Err(ExternalError::Policy("Manifest exceeds 10 MiB limit".into()));
    }
    if is_html_or_xml(&bytes) {
        return Err(ExternalError::Policy("Received HTML/XML instead of JSON".into()));
    }
    let body = String::from_utf8_lossy(&bytes).to_string();
    let fmt = detect_repo_format(&safe, &body)?.ok_or(ExternalError::UnknownFormat)?;
    Ok((safe, fmt, body))
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioMetaPreview {
    pub id: String,
    pub r#type: String,
    pub name: String,
    #[serde(default)]
    pub poster: String,
    #[serde(default)]
    pub description: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioVideoEpisode {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub season: i32,
    #[serde(default)]
    pub episode: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioMetaDetail {
    pub id: String,
    pub r#type: String,
    pub name: String,
    #[serde(default)]
    pub poster: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub videos: Vec<StremioVideoEpisode>,
}

fn manifest_base_url(manifest_url: &str) -> Result<String, ExternalError> {
    let safe = validate_external_url(manifest_url)?;
    let trimmed = safe.trim_end_matches('/');
    if let Some(base) = trimmed.strip_suffix("/manifest.json") {
        Ok(base.to_string())
    } else {
        Ok(trimmed.to_string())
    }
}

pub async fn fetch_stremio_catalog(
    manifest_url: &str,
    content_type: &str,
    catalog_id: &str,
    search_query: Option<&str>,
) -> Result<Vec<StremioMetaPreview>, ExternalError> {
    let base = manifest_base_url(manifest_url)?;
    let url = match search_query.filter(|s| !s.trim().is_empty()) {
        Some(q) => format!(
            "{base}/catalog/{content_type}/{catalog_id}/search={}.json",
            url::form_urlencoded::byte_serialize(q.trim().as_bytes()).collect::<String>()
        ),
        None => format!("{base}/catalog/{content_type}/{catalog_id}.json"),
    };
    let safe = validate_external_url(&url)?;
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(15))
        .build()?;
    let bytes = client.get(&safe).send().await?.error_for_status()?.bytes().await?;
    if bytes.len() > MAX_MANIFEST_BYTES {
        return Err(ExternalError::Policy("Catalog exceeds 10 MiB limit".into()));
    }
    let v: serde_json::Value = serde_json::from_slice(&bytes)?;
    let items = v
        .get("metas")
        .and_then(|x| x.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|m| {
                    Some(StremioMetaPreview {
                        id: m.get("id")?.as_str()?.to_string(),
                        r#type: m.get("type").and_then(|x| x.as_str()).unwrap_or(content_type).to_string(),
                        name: m.get("name")?.as_str()?.to_string(),
                        poster: m.get("poster").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                        description: m.get("description").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                    })
                })
                .collect()
        })
        .unwrap_or_default();
    Ok(items)
}

pub async fn fetch_stremio_meta(
    manifest_url: &str,
    content_type: &str,
    item_id: &str,
) -> Result<StremioMetaDetail, ExternalError> {
    let base = manifest_base_url(manifest_url)?;
    let url = format!("{base}/meta/{content_type}/{item_id}.json");
    let safe = validate_external_url(&url)?;
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(15))
        .build()?;
    let v: serde_json::Value = client.get(&safe).send().await?.error_for_status()?.json().await?;
    let meta = v.get("meta").unwrap_or(&v);
    let videos = meta
        .get("videos")
        .and_then(|x| x.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|ep| {
                    Some(StremioVideoEpisode {
                        id: ep.get("id")?.as_str()?.to_string(),
                        title: ep.get("title").or_else(|| ep.get("name")).and_then(|x| x.as_str()).unwrap_or("Episode").to_string(),
                        season: ep.get("season").and_then(|x| x.as_i64()).unwrap_or(1) as i32,
                        episode: ep.get("episode").or_else(|| ep.get("number")).and_then(|x| x.as_i64()).unwrap_or(1) as i32,
                    })
                })
                .collect()
        })
        .unwrap_or_default();
    Ok(StremioMetaDetail {
        id: meta.get("id").and_then(|x| x.as_str()).unwrap_or(item_id).to_string(),
        r#type: meta.get("type").and_then(|x| x.as_str()).unwrap_or(content_type).to_string(),
        name: meta.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        poster: meta.get("poster").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        description: meta.get("description").and_then(|x| x.as_str()).unwrap_or("").to_string(),
        videos,
    })
}

pub async fn fetch_stremio_streams(
    manifest_url: &str,
    content_type: &str,
    video_id: &str,
) -> Result<Vec<StremioStream>, ExternalError> {
    let base = manifest_base_url(manifest_url)?;
    let url = format!("{base}/stream/{content_type}/{video_id}.json");
    let safe = validate_external_url(&url)?;
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(15))
        .build()?;
    let v: serde_json::Value = client.get(&safe).send().await?.error_for_status()?.json().await?;
    let streams = v
        .get("streams")
        .and_then(|x| x.as_array())
        .map(|arr| {
            arr.iter()
                .map(|s| {
                    let info_hash = s.get("infoHash").and_then(|x| x.as_str()).unwrap_or("");
                    let raw_url = s.get("url").and_then(|x| x.as_str()).unwrap_or("").to_string();
                    let is_torrent = !info_hash.is_empty() && raw_url.is_empty();
                    let mut headers = HashMap::new();
                    if let Some(hobj) = s
                        .pointer("/behaviorHints/proxyHeaders/request")
                        .and_then(|x| x.as_object())
                    {
                        for (k, val) in hobj {
                            if let Some(vs) = val.as_str() {
                                headers.insert(k.clone(), vs.to_string());
                            }
                        }
                    }
                    StremioStream {
                        title: s
                            .get("title")
                            .or_else(|| s.get("description"))
                            .or_else(|| s.get("name"))
                            .and_then(|x| x.as_str())
                            .unwrap_or("Stream")
                            .to_string(),
                        url: raw_url,
                        headers,
                        info_hash: if info_hash.is_empty() { None } else { Some(info_hash.to_string()) },
                        file_idx: s.get("fileIdx").and_then(|x| x.as_u64()).map(|n| n as u32),
                        filename: s.pointer("/behaviorHints/filename").and_then(|x| x.as_str()).map(str::to_string),
                        video_size: s.pointer("/behaviorHints/videoSize").and_then(|x| x.as_u64()),
                        binge_group: s.pointer("/behaviorHints/bingeGroup").and_then(|x| x.as_str()).map(str::to_string),
                        is_torrent_info_hash: is_torrent,
                        unsupported_reason: if is_torrent {
                            Some("Fonte P2P/infoHash requer ativação opcional de BitTorrent ou serviço Debrid configurado.".into())
                        } else {
                            None
                        },
                    }
                })
                .collect()
        })
        .unwrap_or_default();
    Ok(streams)
}

pub async fn fetch_stremio_subtitles(
    manifest_url: &str,
    content_type: &str,
    video_id: &str,
) -> Result<Vec<StremioSubtitle>, ExternalError> {
    let base = manifest_base_url(manifest_url)?;
    let url = format!("{base}/subtitles/{content_type}/{video_id}.json");
    let safe = validate_external_url(&url)?;
    let client = reqwest::Client::builder()
        .timeout(std::time::Duration::from_secs(15))
        .build()?;
    let v: serde_json::Value = client.get(&safe).send().await?.error_for_status()?.json().await?;
    let subs = v
        .get("subtitles")
        .and_then(|x| x.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|s| {
                    Some(StremioSubtitle {
                        id: s.get("id").and_then(|x| x.as_str()).unwrap_or("").to_string(),
                        url: s.get("url")?.as_str()?.to_string(),
                        lang: s.get("lang").and_then(|x| x.as_str()).unwrap_or("und").to_string(),
                    })
                })
                .collect()
        })
        .unwrap_or_default();
    Ok(subs)
}

/// Validates that an outbound HTTP URL does not target loopback, RFC1918, link-local,
/// unspecified, or cloud metadata addresses (SSRF protection for Nuvio JS plugins).
pub fn is_ip_ssrf_blocked(ip: std::net::IpAddr) -> bool {
    match ip {
        std::net::IpAddr::V4(v4) => {
            v4.is_loopback()
                || v4.is_private()
                || v4.is_link_local()
                || v4.is_unspecified()
                || v4.is_broadcast()
                || v4.is_multicast()
                || v4.octets()[0] == 0
                || (v4.octets()[0] == 100 && (64..=127).contains(&v4.octets()[1]))
        }
        std::net::IpAddr::V6(v6) => {
            v6.is_loopback()
                || v6.is_unspecified()
                || v6.is_multicast()
                || (v6.segments()[0] & 0xfe00) == 0xfc00
                || (v6.segments()[0] & 0xffc0) == 0xfe80
        }
    }
}

pub fn ssrf_guarded_fetch_text(
    raw_url: &str,
    headers_json: Option<&str>,
    allow_loopback_for_test: bool,
) -> Result<String, ExternalError> {
    let parsed = Url::parse(raw_url.trim()).map_err(|e| ExternalError::InvalidUrl(e.to_string()))?;
    let scheme = parsed.scheme().to_ascii_lowercase();
    if scheme != "https" && !(scheme == "http" && allow_loopback_for_test) {
        return Err(ExternalError::Policy(
            "fetchText permits HTTPS only (HTTP blocked outside loopback test)".into(),
        ));
    }
    let host = parsed
        .host_str()
        .ok_or_else(|| ExternalError::InvalidUrl("Missing host".into()))?;
    let port = parsed.port_or_known_default().unwrap_or(443);

    use std::net::ToSocketAddrs;
    let addrs = (host, port)
        .to_socket_addrs()
        .map_err(|e| ExternalError::Policy(format!("DNS resolution failed: {e}")))?;
    let mut resolved_any = false;
    for addr in addrs {
        resolved_any = true;
        if is_ip_ssrf_blocked(addr.ip()) && !(allow_loopback_for_test && addr.ip().is_loopback()) {
            return Err(ExternalError::Policy(format!(
                "SSRF guard blocked target IP {}",
                addr.ip()
            )));
        }
    }
    if !resolved_any {
        return Err(ExternalError::Policy("Host resolved to no addresses".into()));
    }

    let url_owned = parsed.to_string();
    let hdr_owned = headers_json.map(|s| s.to_string());
    // Run blocking HTTP on an isolated OS thread so it never panics inside a Tokio runtime.
    let res = std::thread::spawn(move || -> Result<String, String> {
        let client = reqwest::blocking::Client::builder()
            .timeout(std::time::Duration::from_secs(10))
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .map_err(|e| format!("HTTP client error: {e}"))?;
        let mut req = client.get(&url_owned);
        if let Some(hj) = hdr_owned.filter(|s| !s.trim().is_empty()) {
            if let Ok(map) = serde_json::from_str::<HashMap<String, String>>(&hj) {
                for (k, v) in map {
                    if !k.eq_ignore_ascii_case("host") {
                        req = req.header(k, v);
                    }
                }
            }
        }
        let resp = req.send().map_err(|e| format!("HTTP fetch error: {e}"))?;
        let status = resp.status();
        if !status.is_success() {
            return Err(format!("HTTP {status}"));
        }
        let mut buf = Vec::new();
        resp.take(2 * 1024 * 1024)
            .read_to_end(&mut buf)
            .map_err(|e| format!("Read body error: {e}"))?;
        Ok(String::from_utf8_lossy(&buf).into_owned())
    })
    .join()
    .map_err(|_| ExternalError::Policy("fetchText worker panicked".into()))?;
    res.map_err(ExternalError::Policy)
}

fn boa_fetch_text(
    _this: &boa_engine::JsValue,
    args: &[boa_engine::JsValue],
    ctx: &mut boa_engine::Context,
) -> boa_engine::JsResult<boa_engine::JsValue> {
    let url = args
        .first()
        .and_then(|v| v.as_string())
        .map(|s| s.to_std_string_escaped())
        .unwrap_or_default();
    let hdr = args
        .get(1)
        .and_then(|v| v.as_string())
        .map(|s| s.to_std_string_escaped());
    let allow_loop = std::env::var("NOX_NUVIO_ALLOW_LOOPBACK_TEST")
        .map(|v| v == "1")
        .unwrap_or(false);
    match ssrf_guarded_fetch_text(&url, hdr.as_deref(), allow_loop) {
        Ok(body) => Ok(boa_engine::JsValue::new(boa_engine::js_string!(body))),
        Err(e) => Err(boa_engine::JsNativeError::error()
            .with_message(format!("fetchText blocked: {e}"))
            .into()),
    }
    .map(|v| {
        let _ = ctx;
        v
    })
}

const NUVIO_POLYFILL_JS: &str = include_str!("nuvio_polyfill.js");

/// Runs a Nuvio JS plugin inside an isolated embedded pure-Rust Boa JS engine
/// (ZERO Node.js, ZERO filesystem/env/process globals, strict loop iteration cap,
/// SSRF-guarded `fetchText(url, headersJson)` + `fetch`/`URL`/`atob`/`btoa`/`cheerio`/`CryptoJS` shims).
pub fn execute_nuvio_js_sandboxed(source: &str, call_expr: &str) -> Result<serde_json::Value, ExternalError> {
    validate_nuvio_js_source(source)?;
    use boa_engine::{Context, NativeFunction, Source};
    let mut ctx = Context::default();
    ctx.runtime_limits_mut().set_loop_iteration_limit(2_000_000);
    ctx.runtime_limits_mut().set_recursion_limit(256);
    ctx.register_global_builtin_callable(
        boa_engine::js_string!("__noxHostFetchText"),
        2,
        NativeFunction::from_fn_ptr(boa_fetch_text),
    )
    .map_err(|e| ExternalError::Policy(format!("JS register __noxHostFetchText error: {e}")))?;
    ctx.eval(Source::from_bytes(NUVIO_POLYFILL_JS.as_bytes()))
        .map_err(|e| ExternalError::Policy(format!("JS polyfill error: {e}")))?;
    ctx.eval(Source::from_bytes(source.as_bytes()))
        .map_err(|e| ExternalError::Policy(format!("JS eval error: {e}")))?;
    let wrapped = format!(
        r#"(function() {{
  globalThis.__nox_done = false;
  globalThis.__nox_ok = false;
  globalThis.__nox_val = 'null';
  globalThis.__nox_err = '';
  try {{
    var __r = ({call_expr});
    if (__r && typeof __r.then === 'function') {{
      __r.then(
        function(v) {{
          globalThis.__nox_val = JSON.stringify(v === undefined ? null : v);
          globalThis.__nox_ok = true;
          globalThis.__nox_done = true;
        }},
        function(e) {{
          globalThis.__nox_err = String(e && e.stack ? e.stack : e);
          globalThis.__nox_done = true;
        }}
      );
    }} else {{
      globalThis.__nox_val = JSON.stringify(__r === undefined ? null : __r);
      globalThis.__nox_ok = true;
      globalThis.__nox_done = true;
    }}
  }} catch (e) {{
    globalThis.__nox_err = String(e && e.stack ? e.stack : e);
    globalThis.__nox_done = true;
  }}
}})()"#
    );
    ctx.eval(Source::from_bytes(wrapped.as_bytes()))
        .map_err(|e| ExternalError::Policy(format!("JS call error: {e}")))?;
    // Drive microtask / Promise queue so async Nuvio `getStreams()` calls resolve cleanly.
    let _ = ctx.run_jobs();
    let global = ctx.global_object();
    let done = global
        .get(boa_engine::js_string!("__nox_done"), &mut ctx)
        .map(|v| v.to_boolean())
        .unwrap_or(false);
    if !done {
        return Err(ExternalError::Policy("JS Promise did not settle within sandbox job queue".into()));
    }
    let ok = global
        .get(boa_engine::js_string!("__nox_ok"), &mut ctx)
        .map(|v| v.to_boolean())
        .unwrap_or(false);
    if !ok {
        let err_s = global
            .get(boa_engine::js_string!("__nox_err"), &mut ctx)
            .ok()
            .and_then(|v| v.as_string().map(|s| s.to_std_string_escaped()))
            .unwrap_or_else(|| "unknown JS rejection".into());
        return Err(ExternalError::Policy(format!("JS rejected: {err_s}")));
    }
    let res = global
        .get(boa_engine::js_string!("__nox_val"), &mut ctx)
        .map_err(|e| ExternalError::Policy(format!("JS result read error: {e}")))?;
    let json_str = res
        .as_string()
        .map(|s| s.to_std_string_escaped())
        .unwrap_or_else(|| "null".to_string());
    let val: serde_json::Value = serde_json::from_str(&json_str)?;
    Ok(val)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use tempfile::NamedTempFile;

    #[test]
    fn source_ids_never_collide_and_set_anime_bit() {
        let s = compute_external_source_id(ExternalRepoFormat::Stremio, "same");
        let n = compute_external_source_id(ExternalRepoFormat::NuvioJs, "same");
        let c = compute_external_source_id(ExternalRepoFormat::Cloudstream, "same");
        assert!(s < 0 && n < 0 && c < 0);
        assert_ne!(s, n);
        assert_ne!(n, c);
        assert_ne!(s, c);
    }

    #[test]
    fn detects_formats_and_blocks_unsafe_inputs() {
        assert_eq!(
            detect_repo_format(
                "https://x.test/manifest.json",
                r#"{"id":"a","name":"A","version":"1.0.0","types":["series"],"resources":["stream"],"catalogs":[]}"#
            ).unwrap(),
            Some(ExternalRepoFormat::Stremio)
        );
        assert_eq!(
            detect_repo_format("https://x.test/repo.json", r#"{"name":"CS","pluginLists":["https://x/p.json"]}"#).unwrap(),
            Some(ExternalRepoFormat::Cloudstream)
        );
        assert!(detect_repo_format("https://x.test/bad", "<html>login</html>").is_err());
        assert!(validate_external_url("http://evil.example.com/repo.json").is_err());
        assert!(validate_external_url("http://127.0.0.1:8080/manifest.json").is_ok());
        assert!(validate_nuvio_js_source("const fs = require('fs');").is_err());
        assert!(validate_nuvio_js_source("function getStreams() { return []; }").is_ok());
    }

    #[test]
    fn validates_cs3_and_blocks_zip_slip() {
        let mut f = NamedTempFile::new().unwrap();
        {
            let mut z = zip::ZipWriter::new(&mut f);
            let opt = zip::write::SimpleFileOptions::default();
            z.start_file("manifest.json", opt).unwrap();
            z.write_all(br#"{"pluginClassName":"com.ex.P","version":3}"#).unwrap();
            z.start_file("classes.dex", opt).unwrap();
            z.write_all(b"dex\n035\0").unwrap();
            z.finish().unwrap();
        }
        let info = validate_cs3_archive(f.path()).unwrap();
        assert_eq!(info.plugin_class_name, "com.ex.P");
        assert!(info.has_dex && !info.has_native_libs);

        let mut bad = NamedTempFile::new().unwrap();
        {
            let mut z = zip::ZipWriter::new(&mut bad);
            let opt = zip::write::SimpleFileOptions::default();
            z.start_file("../escape.sh", opt).unwrap();
            z.write_all(b"boom").unwrap();
            z.finish().unwrap();
        }
        assert!(validate_cs3_archive(bad.path()).is_err());
    }

    #[test]
    fn executes_nuvio_js_plugin_in_sandboxed_boa_engine() {
        let plugin = r#"
            function getStreams(id) {
                return [{ title: "1080p MP4 (" + id + ")", url: "https://example.test/v.mp4" }];
            }
        "#;
        let out = execute_nuvio_js_sandboxed(plugin, r#"getStreams("ep-1")"#).unwrap();
        let arr = out.as_array().unwrap();
        assert_eq!(arr.len(), 1);
        assert_eq!(arr[0]["title"], "1080p MP4 (ep-1)");

        // Infinite loop must be killed cleanly by runtime limit
        assert!(execute_nuvio_js_sandboxed("function spin() { while(true){} }", "spin()").is_err());

        // SSRF guard must block private/loopback/metadata IPs unconditionally
        assert!(is_ip_ssrf_blocked("127.0.0.1".parse().unwrap()));
        assert!(is_ip_ssrf_blocked("169.254.169.254".parse().unwrap()));
        assert!(is_ip_ssrf_blocked("10.0.0.5".parse().unwrap()));
        assert!(is_ip_ssrf_blocked("192.168.1.1".parse().unwrap()));
        assert!(!is_ip_ssrf_blocked("1.1.1.1".parse().unwrap()));
        assert!(ssrf_guarded_fetch_text("http://169.254.169.254/latest/meta-data", None, false).is_err());
        assert!(ssrf_guarded_fetch_text("https://127.0.0.1:9999/secret", None, false).is_err());
    }

    #[test]
    fn nuvio_polyfill_supports_url_base64_cheerio_and_blocks_fs() {
        let plugin = r#"
            const cheerio = require('cheerio');
            const CryptoJS = require('crypto-js');
            function extractDemo() {
                const u = new URL('/watch?ep=3&lang=pt', 'https://demo.example/base');
                const enc = btoa('nox-test');
                const dec = atob(enc);
                const $ = cheerio.load('<div class="card"><a href="/v/1" data-q="1080p">Ep 3</a></div>');
                const first = $('.card a').first();
                return {
                    href: u.toString(),
                    ep: u.searchParams.get('ep'),
                    b64ok: dec === 'nox-test',
                    hex: CryptoJS.enc.Hex.stringify('AB'),
                    link: first.attr('href'),
                    quality: first.attr('data-q'),
                    label: first.text(),
                };
            }
            module.exports = { extractDemo };
        "#;
        let out = execute_nuvio_js_sandboxed(plugin, "module.exports.extractDemo()").unwrap();
        assert_eq!(out["href"], "https://demo.example/watch?ep=3&lang=pt");
        assert_eq!(out["ep"], "3");
        assert_eq!(out["b64ok"], true);
        assert_eq!(out["hex"], "4142");
        assert_eq!(out["link"], "/v/1");
        assert_eq!(out["quality"], "1080p");
        assert_eq!(out["label"], "Ep 3");
        assert!(execute_nuvio_js_sandboxed("function bad(){ return require('fs'); }", "bad()").is_err());

        // Async Promise resolution via run_jobs()
        let async_plugin = r#"
            async function getStreams(id) {
                const v = await Promise.resolve({ title: "Async " + id, url: "https://example.test/a.m3u8" });
                return [v];
            }
        "#;
        let aout = execute_nuvio_js_sandboxed(async_plugin, r#"getStreams("ep-7")"#).unwrap();
        assert_eq!(aout[0]["title"], "Async ep-7");
    }

    #[test]
    fn stremio_manifest_supports_full_resources_extras_and_canonical_url() {
        let c1 = canonicalize_stremio_url("stremio://Example.COM/cfg/manifest.json").unwrap();
        let c2 = canonicalize_stremio_url("https://example.com/cfg/").unwrap();
        assert_eq!(c1, "https://example.com/cfg/manifest.json");
        assert_eq!(c1, c2);
        let m = parse_stremio_manifest(
            &c1,
            r#"{"id":"org.demo","name":"Demo","version":"1.2.3","types":["movie","series"],"idPrefixes":["tt"],"resources":[{"name":"stream","types":["movie"],"idPrefixes":["tt"]},{"name":"subtitles"}],"catalogs":[{"type":"movie","id":"top","name":"Top","extra":[{"name":"search","isRequired":false},{"name":"genre","isRequired":true}]}]}"#,
        ).unwrap();
        assert_eq!(m.resources.len(), 2);
        assert_eq!(m.resources[0].types, vec!["movie"]);
        assert_eq!(m.catalogs[0].supports_search, true);
        assert_eq!(m.catalogs[0].extra_required, vec!["genre"]);
    }
}
