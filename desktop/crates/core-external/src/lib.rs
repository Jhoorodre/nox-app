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
    pub catalogs: Vec<StremioCatalog>,
    pub manifest_url: String,
    pub source_id: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StremioStream {
    pub title: String,
    pub url: String,
    pub headers: HashMap<String, String>,
    pub is_torrent_info_hash: bool,
    pub unsupported_reason: Option<String>,
}

pub fn parse_stremio_manifest(manifest_url: &str, body: &str) -> Result<StremioManifestSummary, ExternalError> {
    let v: serde_json::Value = serde_json::from_str(body)?;
    let id = v.get("id").and_then(|x| x.as_str()).unwrap_or("").trim().to_string();
    let name = v.get("name").and_then(|x| x.as_str()).unwrap_or("").trim().to_string();
    let version = v.get("version").and_then(|x| x.as_str()).unwrap_or("").trim().to_string();
    if id.is_empty() || name.is_empty() || version.is_empty() {
        return Err(ExternalError::Policy("Stremio manifest missing id/name/version".into()));
    }
    let types = v
        .get("types")
        .and_then(|x| x.as_array())
        .map(|a| a.iter().filter_map(|i| i.as_str().map(str::to_string)).collect())
        .unwrap_or_default();
    let catalogs = v
        .get("catalogs")
        .and_then(|x| x.as_array())
        .map(|a| {
            a.iter()
                .filter_map(|c| {
                    Some(StremioCatalog {
                        r#type: c.get("type")?.as_str()?.to_string(),
                        id: c.get("id")?.as_str()?.to_string(),
                        name: c.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string(),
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
}
