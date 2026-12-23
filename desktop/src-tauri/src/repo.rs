use flate2::read::GzDecoder;
use prost::Message;
use serde::{Deserialize, Serialize};
use std::io::Read;
use std::path::Path;
use std::sync::OnceLock;
use std::time::Duration;
use tokio::sync::Semaphore;
use url::Url;

pub const MAX_CATALOG_BYTES: usize = 25 * 1024 * 1024;
static SHARED_HTTP: OnceLock<reqwest::Client> = OnceLock::new();
static ICON_SEM: OnceLock<Semaphore> = OnceLock::new();

fn icon_semaphore() -> &'static Semaphore {
    ICON_SEM.get_or_init(|| Semaphore::new(8))
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RepoSource {
    pub id: String,
    pub name: String,
    pub lang: String,
    pub base_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RepoExtension {
    pub name: String,
    pub pkg_name: String,
    pub apk_url: String,
    #[serde(default)]
    pub icon_url: String,
    pub version_name: String,
    pub version_code: i64,
    pub lang: String,
    pub is_nsfw: bool,
    #[serde(default)]
    pub is_private: bool,
    #[serde(default)]
    pub repo_url: String,
    #[serde(default)]
    pub repo_name: String,
    #[serde(default = "default_media_type")]
    pub media_type: String,
    pub sources: Vec<RepoSource>,
}

fn default_media_type() -> String {
    "manga".to_string()
}

pub fn canonicalize_lang(raw: &str) -> String {
    let clean = raw.trim().replace('_', "-");
    if clean.is_empty() {
        return "all".to_string();
    }
    match clean.to_ascii_lowercase().as_str() {
        "pt-br" | "pt-brasil" | "ptbr" => "pt-BR".to_string(),
        "pt-pt" => "pt-PT".to_string(),
        "pt" => "pt".to_string(),
        "zh-cn" | "zh-hans" | "zh-sg" => "zh-CN".to_string(),
        "zh-tw" | "zh-hant" | "zh-hk" => "zh-TW".to_string(),
        "en-us" | "en-gb" | "en" => "en".to_string(),
        "es-419" | "es-la" => "es-419".to_string(),
        "es-es" => "es".to_string(),
        "in" => "id".to_string(),
        "multi" | "all" | "other" => "all".to_string(),
        other => other.to_string(),
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RepoCatalog {
    pub repo_url: String,
    pub name: String,
    pub format: String,
    pub signing_key: String,
    #[serde(default = "default_media_type")]
    pub media_type: String,
    pub extension_count: usize,
    pub extensions: Vec<RepoExtension>,
}

// Protobuf definitions matching data/src/main/java/mihon/data/extension/model/NetworkExtensionStore.kt (v0.4.0)
#[derive(Clone, PartialEq, Message)]
struct PbStore {
    #[prost(string, tag = "1")]
    name: String,
    #[prost(string, tag = "2")]
    badge_label: String,
    #[prost(string, tag = "3")]
    signing_key: String,
    #[prost(message, optional, tag = "4")]
    contact: Option<PbContact>,
    #[prost(message, optional, tag = "101")]
    extension_list: Option<PbExtensionList>,
    #[prost(string, optional, tag = "102")]
    extension_list_url: Option<String>,
}

#[derive(Clone, PartialEq, Message)]
struct PbContact {
    #[prost(string, tag = "1")]
    website: String,
    #[prost(string, optional, tag = "2")]
    discord: Option<String>,
}

#[derive(Clone, PartialEq, Message)]
struct PbExtensionList {
    #[prost(message, repeated, tag = "1")]
    extensions: Vec<PbExtension>,
}

#[derive(Clone, PartialEq, Message)]
struct PbExtension {
    #[prost(string, tag = "1")]
    name: String,
    #[prost(string, tag = "2")]
    package_name: String,
    #[prost(message, optional, tag = "3")]
    resources: Option<PbResources>,
    #[prost(string, tag = "4")]
    extension_lib: String,
    #[prost(int64, tag = "5")]
    version_code: i64,
    #[prost(string, tag = "6")]
    version_name: String,
    #[prost(int32, tag = "7")]
    content_warning: i32,
    #[prost(message, repeated, tag = "8")]
    sources: Vec<PbSource>,
    #[prost(message, repeated, tag = "9")]
    anime_sources: Vec<PbSource>,
    #[prost(bool, tag = "99")]
    is_torrent: bool,
}

#[derive(Clone, PartialEq, Message)]
struct PbResources {
    #[prost(string, tag = "1")]
    apk_url: String,
    #[prost(string, tag = "2")]
    icon_url: String,
}

#[derive(Clone, PartialEq, Message)]
struct PbSource {
    #[prost(int64, tag = "1")]
    id: i64,
    #[prost(string, tag = "2")]
    name: String,
    #[prost(string, tag = "3")]
    language: String,
    #[prost(string, tag = "4")]
    home_url: String,
    #[prost(string, repeated, tag = "5")]
    mirror_urls: Vec<String>,
    #[prost(string, optional, tag = "7")]
    message: Option<String>,
}

// Protobuf definitions matching Aniyomi index.pb (data/src/main/java/mihon/data/extension/model/NetworkAniyomiExtensionStore.kt)
// NOTE: Field 8 is `bool is_torrent` (Varint!) and field 9 is `repeated sources` (LengthDelimited)!
#[derive(Clone, PartialEq, Message)]
struct AniyomiPbStore {
    #[prost(string, tag = "1")]
    name: String,
    #[prost(string, tag = "2")]
    badge_label: String,
    #[prost(string, tag = "3")]
    signing_key: String,
    #[prost(message, optional, tag = "4")]
    contact: Option<PbContact>,
    #[prost(message, optional, tag = "101")]
    extension_list: Option<AniyomiPbExtensionList>,
    #[prost(string, optional, tag = "102")]
    extension_list_url: Option<String>,
}

#[derive(Clone, PartialEq, Message)]
struct AniyomiPbExtensionList {
    #[prost(message, repeated, tag = "1")]
    extensions: Vec<AniyomiPbExtension>,
}

#[derive(Clone, PartialEq, Message)]
struct AniyomiPbExtension {
    #[prost(string, tag = "1")]
    name: String,
    #[prost(string, tag = "2")]
    package_name: String,
    #[prost(message, optional, tag = "3")]
    resources: Option<PbResources>,
    #[prost(string, tag = "4")]
    extension_lib: String,
    #[prost(int64, tag = "5")]
    version_code: i64,
    #[prost(string, tag = "6")]
    version_name: String,
    #[prost(int32, tag = "7")]
    content_warning: i32,
    #[prost(bool, tag = "8")]
    is_torrent: bool,
    #[prost(message, repeated, tag = "9")]
    sources: Vec<AniyomiPbSource>,
}

#[derive(Clone, PartialEq, Message)]
struct AniyomiPbSource {
    #[prost(int64, tag = "1")]
    id: i64,
    #[prost(string, tag = "2")]
    name: String,
    #[prost(string, tag = "3")]
    language: String,
    #[prost(string, tag = "4")]
    home_url: String,
    #[prost(string, repeated, tag = "5")]
    mirror_urls: Vec<String>,
    #[prost(string, optional, tag = "6")]
    message: Option<String>,
}

#[derive(Debug, Deserialize)]
struct NovelPluginJson {
    #[serde(default)]
    id: String,
    #[serde(default)]
    name: String,
    #[serde(default)]
    site: String,
    #[serde(default)]
    lang: String,
    #[serde(default)]
    version: String,
    #[serde(default)]
    url: String,
    #[serde(rename = "iconUrl", default)]
    icon_url: String,
    #[serde(default)]
    nsfw: i32,
}

#[derive(Debug, Deserialize)]
struct LegacyRepoJson {
    index_v2: Option<String>,
    meta: LegacyRepoMeta,
}

#[derive(Debug, Deserialize)]
struct LegacyRepoMeta {
    name: String,
    #[serde(default)]
    signing_key_fingerprint: String,
    #[serde(rename = "signingKeyFingerprint", default)]
    signing_key_fingerprint_camel: String,
}

#[derive(Debug, Deserialize)]
struct LegacyExtension {
    name: String,
    pkg: String,
    apk: String,
    lang: String,
    code: i64,
    version: String,
    #[serde(default)]
    nsfw: i32,
    #[serde(default)]
    sources: Vec<LegacySource>,
}

#[derive(Debug, Deserialize)]
struct LegacySource {
    name: String,
    lang: String,
    id: serde_json::Value,
    #[serde(rename = "baseUrl", default)]
    base_url: String,
}

pub fn validate_repo_url(raw: &str) -> Result<Url, String> {
    let trimmed = raw.trim();
    let parsed = Url::parse(trimmed).map_err(|e| format!("URL inválida: {e}"))?;
    match parsed.scheme() {
        "https" => Ok(parsed),
        "http" => {
            let host = parsed.host_str().unwrap_or("");
            if host == "127.0.0.1" || host == "localhost" {
                Ok(parsed)
            } else {
                Err("Somente URLs HTTPS são permitidas (HTTP restrito a localhost/127.0.0.1 em testes).".into())
            }
        }
        other => Err(format!("Esquema de URL não suportado: {other}")),
    }
}

pub fn shared_http_client() -> Result<reqwest::Client, String> {
    if let Some(c) = SHARED_HTTP.get() {
        return Ok(c.clone());
    }
    let client = reqwest::Client::builder()
        .dns_resolver(std::sync::Arc::new(crate::dns_resolver::NoxDnsResolver))
        .timeout(Duration::from_secs(25))
        .connect_timeout(Duration::from_secs(12))
        .pool_max_idle_per_host(12)
        .user_agent("ProjectNoxDesktop/0.4.1")
        .build()
        .map_err(|e| format!("Falha ao criar cliente HTTP: {e}"))?;
    let _ = SHARED_HTTP.set(client.clone());
    Ok(client)
}

pub fn build_http_client(timeout_sec: u64) -> Result<reqwest::Client, String> {
    if timeout_sec == 25 || timeout_sec == 20 || timeout_sec == 12 || timeout_sec == 15 {
        return shared_http_client();
    }
    reqwest::Client::builder()
        .dns_resolver(std::sync::Arc::new(crate::dns_resolver::NoxDnsResolver))
        .timeout(Duration::from_secs(timeout_sec))
        .connect_timeout(Duration::from_secs(timeout_sec.min(15)))
        .user_agent("ProjectNoxDesktop/0.4.1")
        .build()
        .map_err(|e| format!("Falha ao criar cliente HTTP: {e}"))
}

async fn get_with_retry(client: &reqwest::Client, url: &Url) -> Result<reqwest::Response, String> {
    let mut last_err = String::new();
    for attempt in 0..3 {
        match client.get(url.clone()).send().await {
            Ok(resp) => return Ok(resp),
            Err(e) => {
                last_err = format!("{e}");
                if attempt < 2 {
                    let delay = if attempt == 0 { 250 } else { 700 };
                    tokio::time::sleep(Duration::from_millis(delay)).await;
                }
            }
        }
    }
    Err(format!("Falha ao acessar repositório: {last_err}"))
}

async fn read_bounded(mut resp: reqwest::Response, max_bytes: usize) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| format!("Erro de leitura HTTP: {e}"))?
    {
        if out.len() + chunk.len() > max_bytes {
            return Err(format!("Resposta excede limite de {} MiB.", max_bytes / (1024 * 1024)));
        }
        out.extend_from_slice(&chunk);
    }
    Ok(out)
}

fn maybe_decompress_gzip(raw: &[u8]) -> Result<Vec<u8>, String> {
    if raw.len() >= 2 && raw[0] == 0x1f && raw[1] == 0x8b {
        let decoder = GzDecoder::new(raw);
        let mut limited = decoder.take((MAX_CATALOG_BYTES + 1) as u64);
        let mut out = Vec::new();
        limited
            .read_to_end(&mut out)
            .map_err(|e| format!("Falha ao descomprimir GZIP: {e}"))?;
        if out.len() > MAX_CATALOG_BYTES {
            return Err("Payload descomprimido excede limite de segurança (25 MiB).".into());
        }
        Ok(out)
    } else {
        Ok(raw.to_vec())
    }
}

fn first_non_ws(bytes: &[u8]) -> Option<u8> {
    bytes.iter().copied().find(|b| !b.is_ascii_whitespace())
}

fn pb_store_to_extensions(
    pb: PbStore,
    repo_url: &str,
    media_type: &str,
) -> (String, String, Vec<RepoExtension>, Option<String>) {
    let repo_name = if pb.name.trim().is_empty() {
        "Nox Repo v2".to_string()
    } else {
        pb.name.clone()
    };
    let exts = pb
        .extension_list
        .map(|l| {
            l.extensions
                .into_iter()
                .map(|e| {
                    let clean_name = e
                        .name
                        .split("Tachiyomi: ")
                        .last()
                        .unwrap_or(&e.name)
                        .split("Aniyomi: ")
                        .last()
                        .unwrap_or(&e.name)
                        .to_string();
                    let all_sources: Vec<PbSource> = if !e.sources.is_empty() {
                        e.sources
                    } else {
                        e.anime_sources
                    };
                    let langs: std::collections::HashSet<String> = all_sources
                        .iter()
                        .map(|s| canonicalize_lang(&s.language))
                        .collect();
                    let lang = if langs.len() == 1 {
                        langs.into_iter().next().unwrap()
                    } else {
                        "all".to_string()
                    };
                    let (apk_url, icon_url) = match e.resources {
                        Some(r) => (r.apk_url, r.icon_url),
                        None => (String::new(), String::new()),
                    };
                    let sources = all_sources
                        .into_iter()
                        .map(|s| RepoSource {
                            id: s.id.to_string(),
                            name: s.name,
                            lang: canonicalize_lang(&s.language),
                            base_url: s.home_url,
                        })
                        .collect();
                    RepoExtension {
                        name: clean_name,
                        pkg_name: e.package_name,
                        apk_url,
                        icon_url,
                        version_name: e.version_name,
                        version_code: e.version_code,
                        lang,
                        is_nsfw: e.content_warning >= 2,
                        // content_warning == 3 is NSFW (ContentWarning.NSFW), NOT private!
                        is_private: repo_name.to_lowercase().contains("schicksal") || repo_name.to_lowercase().contains("privad"),
                        repo_url: repo_url.to_string(),
                        repo_name: repo_name.clone(),
                        media_type: media_type.to_string(),
                        sources,
                    }
                })
                .collect()
        })
        .unwrap_or_default();
    (pb.name, pb.signing_key, exts, pb.extension_list_url)
}

fn infer_repo_media(
    url: &str,
    name: &str,
    badge_label: &str,
    signing_key: &str,
    exts: &[RepoExtension],
    fallback: &str,
) -> String {
    let u = url.to_ascii_lowercase();
    let n = name.to_ascii_lowercase();
    let b = badge_label.to_ascii_lowercase();
    if u.contains("anime-extensoes")
        || u.contains("aniyomi")
        || signing_key.eq_ignore_ascii_case("ANIME_REPO")
        || b.contains("anime")
        || n.contains("anime")
        || (!exts.is_empty() && exts.iter().all(|e| e.pkg_name.to_ascii_lowercase().contains("animeextension")))
    {
        return "anime".into();
    }
    if u.contains("novel-extensoes")
        || u.contains("lnreader")
        || u.contains("plugins.min.json")
        || b.contains("novel")
        || n.contains("novel")
    {
        return "novel".into();
    }
    if fallback == "anime" || fallback == "novel" || fallback == "manga" {
        fallback.into()
    } else {
        "manga".into()
    }
}

fn aniyomi_pb_to_extensions(
    pb: AniyomiPbStore,
    repo_url: &str,
) -> (String, String, String, Vec<RepoExtension>, Option<String>) {
    let repo_name = if pb.name.trim().is_empty() {
        "Aniyomi Repo v2".to_string()
    } else {
        pb.name.clone()
    };
    let exts = pb
        .extension_list
        .map(|l| {
            l.extensions
                .into_iter()
                .map(|e| {
                    let clean_name = e
                        .name
                        .split("Aniyomi: ")
                        .last()
                        .unwrap_or(&e.name)
                        .split("Tachiyomi: ")
                        .last()
                        .unwrap_or(&e.name)
                        .to_string();
                    let langs: std::collections::HashSet<String> = e
                        .sources
                        .iter()
                        .map(|s| canonicalize_lang(&s.language))
                        .collect();
                    let lang = if langs.len() == 1 {
                        langs.into_iter().next().unwrap()
                    } else {
                        "all".to_string()
                    };
                    let (apk_url, icon_url) = match e.resources {
                        Some(r) => (r.apk_url, r.icon_url),
                        None => (String::new(), String::new()),
                    };
                    let sources = e
                        .sources
                        .into_iter()
                        .map(|s| RepoSource {
                            id: s.id.to_string(),
                            name: s.name,
                            lang: canonicalize_lang(&s.language),
                            base_url: s.home_url,
                        })
                        .collect();
                    RepoExtension {
                        name: clean_name,
                        pkg_name: e.package_name,
                        apk_url,
                        icon_url,
                        version_name: e.version_name,
                        version_code: e.version_code,
                        lang,
                        is_nsfw: e.content_warning >= 2,
                        is_private: repo_name.to_lowercase().contains("schicksal")
                            || repo_name.to_lowercase().contains("privad"),
                        repo_url: repo_url.to_string(),
                        repo_name: repo_name.clone(),
                        media_type: "anime".to_string(),
                        sources,
                    }
                })
                .collect()
        })
        .unwrap_or_default();
    (pb.name, pb.badge_label, pb.signing_key, exts, pb.extension_list_url)
}

pub async fn fetch_catalog(raw_url: &str, timeout_sec: u64) -> Result<RepoCatalog, String> {
    fetch_catalog_for_media(raw_url, "manga", timeout_sec).await
}

pub async fn fetch_catalog_for_media(
    raw_url: &str,
    media_type: &str,
    timeout_sec: u64,
) -> Result<RepoCatalog, String> {
    let parsed = validate_repo_url(raw_url)?;
    let client = build_http_client(timeout_sec)?;
    let resp = get_with_retry(&client, &parsed).await?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {} ao buscar repositório.", resp.status().as_u16()));
    }
    let raw = read_bounded(resp, MAX_CATALOG_BYTES).await?;
    let payload = maybe_decompress_gzip(&raw)?;
    let first = first_non_ws(&payload).ok_or("Catálogo vazio.")?;

    if first == b'<' {
        return Err("Recebido HTML/XML em vez de catálogo válido (index.min.json, plugins.min.json ou index.pb).".into());
    }

    if first == b'[' {
        // Check if this is an LNReader / Project Nox Light Novel plugin index (has `site` + `url` instead of `pkg` + `apk`)
        if let Ok(novels) = serde_json::from_slice::<Vec<NovelPluginJson>>(&payload) {
            let looks_novel = novels.iter().any(|n| !n.id.is_empty() && !n.url.is_empty() && !n.site.is_empty());
            if looks_novel {
                let repo_name = if parsed.as_str().contains("ProjectNox-org") {
                    "Project Nox Novel".to_string()
                } else {
                    "Repositório de Novels".to_string()
                };
                let extensions: Vec<RepoExtension> = novels
                    .into_iter()
                    .filter(|n| !n.id.is_empty() && !n.url.is_empty())
                    .map(|n| {
                        let lang = canonicalize_lang(&n.lang);
                        let pkg = format!("novel.{}", n.id.trim().replace('/', "."));
                        let vc = n.version.split('.').filter_map(|p| p.parse::<i64>().ok()).fold(0i64, |acc, x| acc * 100 + x);
                        RepoExtension {
                            name: if n.name.is_empty() { n.id.clone() } else { n.name.clone() },
                            pkg_name: pkg.clone(),
                            apk_url: n.url.clone(),
                            icon_url: n.icon_url,
                            version_name: if n.version.is_empty() { "1.0.0".into() } else { n.version },
                            version_code: vc.max(1),
                            lang: lang.clone(),
                            is_nsfw: n.nsfw != 0,
                            is_private: false,
                            repo_url: parsed.to_string(),
                            repo_name: repo_name.clone(),
                            media_type: "novel".to_string(),
                            sources: vec![RepoSource {
                                id: format!("novel:{}", n.id),
                                name: if n.name.is_empty() { n.id } else { n.name },
                                lang,
                                base_url: n.site,
                            }],
                        }
                    })
                    .collect();
                let count = extensions.len();
                return Ok(RepoCatalog {
                    repo_url: parsed.to_string(),
                    name: repo_name,
                    format: "plugins.min.json (Light Novel JS)".into(),
                    signing_key: "NOVEL_REPO".into(),
                    media_type: "novel".into(),
                    extension_count: count,
                    extensions,
                });
            }
        }
        let legacy: Vec<LegacyExtension> = serde_json::from_slice(&payload)
            .map_err(|e| format!("JSON de catálogo inválido: {e}"))?;
        let base = parsed
            .as_str()
            .rsplit_once('/')
            .map(|(b, _)| b.to_string())
            .unwrap_or_else(|| parsed.to_string());

        let mut repo_name = "Legacy Repo".to_string();
        let mut signing_key = String::new();
        let mut pb_apk_map: std::collections::HashMap<String, String> =
            std::collections::HashMap::new();
        let mut pb_icon_map: std::collections::HashMap<String, String> =
            std::collections::HashMap::new();

        // Check sibling repo.json (matches ExtensionStoreService.kt v0.4.0)
        if let Ok(r_url) = validate_repo_url(&format!("{base}/repo.json")) {
            if let Ok(r_resp) = client.get(r_url).send().await {
                if r_resp.status().is_success() {
                    if let Ok(r_bytes) = read_bounded(r_resp, 1024 * 1024).await {
                        if let Ok(rj) = serde_json::from_slice::<LegacyRepoJson>(&r_bytes) {
                            repo_name = rj.meta.name;
                            signing_key = if !rj.meta.signing_key_fingerprint_camel.is_empty() {
                                rj.meta.signing_key_fingerprint_camel
                            } else {
                                rj.meta.signing_key_fingerprint
                            };
                            // Project Nox manga-extensoes stores exact GitHub release tag APK URLs in index_v2 (index.pb)
                            if let Some(v2_url) = rj.index_v2 {
                                if let Ok(v2_parsed) = validate_repo_url(&v2_url) {
                                    if let Ok(v2_resp) = client.get(v2_parsed).send().await {
                                        if v2_resp.status().is_success() {
                                            if let Ok(v2_raw) =
                                                read_bounded(v2_resp, MAX_CATALOG_BYTES).await
                                            {
                                                if let Ok(v2_dec) = maybe_decompress_gzip(&v2_raw) {
                                                    if let Ok(pb) = PbStore::decode(v2_dec.as_slice())
                                                    {
                                                        let (_, _, v2_exts, _) =
                                                            pb_store_to_extensions(pb, parsed.as_str(), media_type);
                                                        for ve in v2_exts {
                                                            if !ve.apk_url.is_empty() {
                                                                pb_apk_map
                                                                    .insert(ve.pkg_name.clone(), ve.apk_url);
                                                            }
                                                            if !ve.icon_url.is_empty() {
                                                                pb_icon_map
                                                                    .insert(ve.pkg_name, ve.icon_url);
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        let extensions: Vec<RepoExtension> = legacy
            .into_iter()
            .map(|e| {
                let clean_name = e
                    .name
                    .split("Tachiyomi: ")
                    .last()
                    .unwrap_or(&e.name)
                    .split("Aniyomi: ")
                    .last()
                    .unwrap_or(&e.name)
                    .to_string();
                let apk_url = if let Some(u) = pb_apk_map.get(&e.pkg) {
                    u.clone()
                } else if e.apk.starts_with("http://") || e.apk.starts_with("https://") {
                    e.apk.clone()
                } else {
                    format!("{base}/apk/{}", e.apk)
                };
                let icon_url = if let Some(iu) = pb_icon_map.get(&e.pkg) {
                    iu.clone()
                } else {
                    format!("{base}/icon/{}.png", e.pkg)
                };
                let sources = e
                    .sources
                    .into_iter()
                    .map(|s| {
                        let id_str = match s.id {
                            serde_json::Value::String(v) => v,
                            serde_json::Value::Number(n) => n.to_string(),
                            other => other.to_string(),
                        };
                        RepoSource {
                            id: id_str,
                            name: s.name,
                            lang: canonicalize_lang(&s.lang),
                            base_url: s.base_url,
                        }
                    })
                    .collect();
                RepoExtension {
                    name: clean_name,
                    pkg_name: e.pkg,
                    apk_url,
                    icon_url,
                    version_name: e.version,
                    version_code: e.code,
                    lang: canonicalize_lang(&e.lang),
                    is_nsfw: e.nsfw != 0,
                    is_private: repo_name.to_lowercase().contains("schicksal") || repo_name.to_lowercase().contains("privad"),
                    repo_url: parsed.to_string(),
                    repo_name: repo_name.clone(),
                    media_type: media_type.to_string(),
                    sources,
                }
            })
            .collect();

        let count = extensions.len();
        return Ok(RepoCatalog {
            repo_url: parsed.to_string(),
            name: repo_name,
            format: if pb_apk_map.is_empty() {
                "index.min.json (legado)".into()
            } else {
                "index.min.json + repo.json/index_v2".into()
            },
            signing_key,
            media_type: media_type.to_string(),
            extension_count: count,
            extensions,
        });
    }

    if first == b'{' {
        // Check if user pasted repo.json directly
        if let Ok(rj) = serde_json::from_slice::<LegacyRepoJson>(&payload) {
            if let Some(v2) = rj.index_v2 {
                return Box::pin(fetch_catalog_for_media(&v2, media_type, timeout_sec)).await;
            }
        }
        return Err("Objeto JSON inesperado; informe URL de index.min.json ou index.pb.".into());
    }

    // Protobuf v2 (`index.pb`) — Dual-schema decoder matching Android ExtensionStoreService.kt!
    // Try Aniyomi schema FIRST when URL/hint suggests anime (field 8 = bool is_torrent, field 9 = sources),
    // otherwise try Mihon schema (field 8 = sources) and fall back to Aniyomi on wire-type mismatch.
    let hint_anime = media_type == "anime"
        || parsed.as_str().to_ascii_lowercase().contains("anime-extensoes")
        || parsed.as_str().to_ascii_lowercase().contains("aniyomi");
    let is_gz = raw.len() >= 2 && raw[0] == 0x1f && raw[1] == 0x8b;

    let try_aniyomi = |bytes: &[u8]| -> Option<(String, String, String, Vec<RepoExtension>, Option<String>)> {
        AniyomiPbStore::decode(bytes)
            .ok()
            .map(|pb| aniyomi_pb_to_extensions(pb, parsed.as_str()))
    };
    let try_mihon = |bytes: &[u8]| -> Option<(String, String, String, Vec<RepoExtension>, Option<String>)> {
        PbStore::decode(bytes).ok().map(|pb| {
            let badge = pb.badge_label.clone();
            let (n, sk, exts, lu) = pb_store_to_extensions(pb, parsed.as_str(), media_type);
            (n, badge, sk, exts, lu)
        })
    };

    let (name, badge_label, signing_key, mut extensions, ext_list_url, is_aniyomi_schema) = if hint_anime {
        if let Some((n, b, sk, exts, lu)) = try_aniyomi(payload.as_slice()) {
            (n, b, sk, exts, lu, true)
        } else if let Some((n, b, sk, exts, lu)) = try_mihon(payload.as_slice()) {
            (n, b, sk, exts, lu, false)
        } else {
            let err_a = AniyomiPbStore::decode(payload.as_slice()).err().map(|e| e.to_string()).unwrap_or_default();
            return Err(format!("Protobuf index.pb inválido (Aniyomi/Mihon): {err_a}"));
        }
    } else if let Some((n, b, sk, exts, lu)) = try_mihon(payload.as_slice()) {
        (n, b, sk, exts, lu, false)
    } else if let Some((n, b, sk, exts, lu)) = try_aniyomi(payload.as_slice()) {
        (n, b, sk, exts, lu, true)
    } else {
        let err_m = PbStore::decode(payload.as_slice()).err().map(|e| e.to_string()).unwrap_or_default();
        return Err(format!("Protobuf index.pb inválido: {err_m}"));
    };

    if extensions.is_empty() {
        if let Some(list_url) = ext_list_url {
            let lu = validate_repo_url(&list_url)?;
            let lr = get_with_retry(&client, &lu).await?;
            if lr.status().is_success() {
                let lraw = read_bounded(lr, MAX_CATALOG_BYTES).await?;
                let ldec = maybe_decompress_gzip(&lraw)?;
                if is_aniyomi_schema {
                    if let Ok(plist) = AniyomiPbExtensionList::decode(ldec.as_slice()) {
                        let dummy = AniyomiPbStore {
                            name: name.clone(),
                            badge_label: badge_label.clone(),
                            signing_key: signing_key.clone(),
                            contact: None,
                            extension_list: Some(plist),
                            extension_list_url: None,
                        };
                        extensions = aniyomi_pb_to_extensions(dummy, parsed.as_str()).3;
                    }
                } else {
                    let plist = PbExtensionList::decode(ldec.as_slice())
                        .map_err(|e| format!("Lista Protobuf inválida: {e}"))?;
                    let dummy = PbStore {
                        name: name.clone(),
                        badge_label: badge_label.clone(),
                        signing_key: signing_key.clone(),
                        contact: None,
                        extension_list: Some(plist),
                        extension_list_url: None,
                    };
                    extensions = pb_store_to_extensions(dummy, parsed.as_str(), media_type).2;
                }
            }
        }
    }
    if extensions.is_empty() {
        return Err("Catálogo Protobuf não contém extensões válidas.".into());
    }
    let resolved_media = infer_repo_media(
        parsed.as_str(),
        &name,
        &badge_label,
        &signing_key,
        &extensions,
        if is_aniyomi_schema { "anime" } else { media_type },
    );
    for e in &mut extensions {
        e.media_type = resolved_media.clone();
    }
    let count = extensions.len();
    Ok(RepoCatalog {
        repo_url: parsed.to_string(),
        name: if name.is_empty() { "Nox Repo v2".into() } else { name },
        format: if is_gz {
            if is_aniyomi_schema {
                "index.pb (Aniyomi Protobuf GZIP v2)".into()
            } else {
                "index.pb (Protobuf GZIP v2)".into()
            }
        } else if is_aniyomi_schema {
            "index.pb (Aniyomi Protobuf v2)".into()
        } else {
            "index.pb (Protobuf v2)".into()
        },
        signing_key,
        media_type: resolved_media,
        extension_count: count,
        extensions,
    })
}

pub async fn fetch_icon_data_url_cached(
    raw_url: &str,
    cache_dir: Option<&Path>,
    timeout_sec: u64,
) -> Result<String, String> {
    let parsed = validate_repo_url(raw_url)?;
    let (cache_key, cache_base) = {
        use sha2::{Digest, Sha256};
        let h = hex::encode(Sha256::digest(parsed.as_str().as_bytes()));
        (h, cache_dir.map(|d| d.to_path_buf()))
    };
    if let Some(ref dir) = cache_base {
        for (ext, mime) in [("png", "image/png"), ("webp", "image/webp"), ("jpg", "image/jpeg")] {
            let p = dir.join(format!("{cache_key}.{ext}"));
            if p.is_file() {
                if let Ok(bytes) = std::fs::read(&p) {
                    if !bytes.is_empty() {
                        use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
                        return Ok(format!("data:{mime};base64,{}", B64.encode(&bytes)));
                    }
                }
            }
        }
    }

    let _permit = icon_semaphore()
        .acquire()
        .await
        .map_err(|_| "Semáforo de ícones indisponível".to_string())?;
    let client = build_http_client(timeout_sec)?;
    let resp = client
        .get(parsed)
        .send()
        .await
        .map_err(|e| format!("Falha ao baixar ícone: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let bytes = read_bounded(resp, 512 * 1024).await?;
    if bytes.is_empty() {
        return Err("Ícone vazio".into());
    }
    let (mime, ext) = if bytes.starts_with(b"\x89PNG") {
        ("image/png", "png")
    } else if bytes.starts_with(b"\xFF\xD8\xFF") {
        ("image/jpeg", "jpg")
    } else if bytes.starts_with(b"RIFF") && bytes.len() > 12 && &bytes[8..12] == b"WEBP" {
        ("image/webp", "webp")
    } else if bytes.starts_with(b"<svg") || bytes.starts_with(b"<?xml") {
        return Err("SVG remoto bloqueado por segurança".into());
    } else {
        ("image/png", "png")
    };
    if let Some(ref dir) = cache_base {
        let _ = std::fs::create_dir_all(dir);
        let _ = std::fs::write(dir.join(format!("{cache_key}.{ext}")), &bytes);
    }
    use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
    Ok(format!("data:{mime};base64,{}", B64.encode(&bytes)))
}

pub async fn fetch_icon_data_url(raw_url: &str, timeout_sec: u64) -> Result<String, String> {
    fetch_icon_data_url_cached(raw_url, None, timeout_sec).await
}

pub async fn download_apk_to_file(
    raw_url: &str,
    dest: &std::path::Path,
    timeout_sec: u64,
) -> Result<String, String> {
    let parsed = validate_repo_url(raw_url)?;
    let client = build_http_client(timeout_sec)?;
    let resp = client
        .get(parsed)
        .send()
        .await
        .map_err(|e| format!("Falha ao baixar APK: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {} ao baixar APK.", resp.status().as_u16()));
    }
    let bytes = read_bounded(resp, 100 * 1024 * 1024).await?;
    if bytes.len() < 4 || &bytes[0..2] != b"PK" {
        return Err("Arquivo baixado não é um APK/ZIP válido.".into());
    }
    if let Some(parent) = dest.parent() {
        std::fs::create_dir_all(parent).map_err(|e| format!("Erro criando diretório: {e}"))?;
    }
    std::fs::write(dest, &bytes).map_err(|e| format!("Erro gravando APK: {e}"))?;
    use sha2::{Digest, Sha256};
    let hash = Sha256::digest(&bytes);
    Ok(hex::encode(hash))
}
