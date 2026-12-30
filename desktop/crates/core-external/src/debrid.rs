//! Clean-room native Debrid client strictly aligned with current official API docs
//! (Adendo 12 Sec. 8, verified in `r8-work/adendo12/debrid_api_specs.json`).
//!
//! Supported optional providers (all disconnected by default):
//! - TorBox (`https://api.torbox.app/v1/api`, docs: `https://api-docs.torbox.app/`)
//! - Real-Debrid (`https://api.real-debrid.com/rest/1.0`, docs: `https://api.real-debrid.com/`)
//! - AllDebrid (`https://api.alldebrid.com`, docs: `https://docs.alldebrid.com/`)
//! - Premiumize (`https://www.premiumize.me/api`, docs: `https://www.premiumize.me/api`)
//! - Debrid-Link (`https://debrid-link.com/api/v2`, docs: `https://debrid-link.com/api_doc/v2/introduction`)
//!
//! Security rules:
//! - API keys/tokens are NEVER logged, embedded in error messages, or printed by `Debug`.
//! - Instant-cache checks are ONLY invoked on providers whose official API actively supports them
//!   (TorBox and Premiumize). Deprecated/removed endpoints on Real-Debrid (`error_code 37`),
//!   AllDebrid (`/v4/magnet/instant`), and Debrid-Link (`/seedbox/cached`) are NOT called.

use reqwest::blocking::Client;
use reqwest::header::{AUTHORIZATION, CONTENT_TYPE};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashMap;
use std::time::Duration;
use thiserror::Error;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum DebridProviderId {
    Torbox,
    RealDebrid,
    Alldebrid,
    Premiumize,
    DebridLink,
}

impl DebridProviderId {
    pub const ALL: [DebridProviderId; 5] = [
        DebridProviderId::Torbox,
        DebridProviderId::RealDebrid,
        DebridProviderId::Alldebrid,
        DebridProviderId::Premiumize,
        DebridProviderId::DebridLink,
    ];

    pub fn id(&self) -> &'static str {
        match self {
            DebridProviderId::Torbox => "torbox",
            DebridProviderId::RealDebrid => "real_debrid",
            DebridProviderId::Alldebrid => "alldebrid",
            DebridProviderId::Premiumize => "premiumize",
            DebridProviderId::DebridLink => "debrid_link",
        }
    }

    pub fn display_name(&self) -> &'static str {
        match self {
            DebridProviderId::Torbox => "TorBox",
            DebridProviderId::RealDebrid => "Real-Debrid",
            DebridProviderId::Alldebrid => "AllDebrid",
            DebridProviderId::Premiumize => "Premiumize",
            DebridProviderId::DebridLink => "Debrid-Link",
        }
    }

    pub fn official_docs_url(&self) -> &'static str {
        match self {
            DebridProviderId::Torbox => "https://api-docs.torbox.app/",
            DebridProviderId::RealDebrid => "https://api.real-debrid.com/",
            DebridProviderId::Alldebrid => "https://docs.alldebrid.com/",
            DebridProviderId::Premiumize => "https://www.premiumize.me/api",
            DebridProviderId::DebridLink => "https://debrid-link.com/api_doc/v2/introduction",
        }
    }

    pub fn default_base_url(&self) -> &'static str {
        match self {
            DebridProviderId::Torbox => "https://api.torbox.app",
            DebridProviderId::RealDebrid => "https://api.real-debrid.com/rest/1.0",
            DebridProviderId::Alldebrid => "https://api.alldebrid.com",
            DebridProviderId::Premiumize => "https://www.premiumize.me/api",
            DebridProviderId::DebridLink => "https://debrid-link.com/api/v2",
        }
    }

    /// Only TorBox and Premiumize actively expose official instant-cache endpoints.
    pub fn supports_instant_cache(&self) -> bool {
        matches!(self, DebridProviderId::Torbox | DebridProviderId::Premiumize)
    }

    pub fn instant_cache_note(&self) -> &'static str {
        match self {
            DebridProviderId::Torbox => "Suportado oficialmente via GET/POST /v1/api/torrents/checkcached.",
            DebridProviderId::Premiumize => "Suportado oficialmente via POST /api/cache/check.",
            DebridProviderId::RealDebrid => "Endpoint /torrents/instantAvailability descontinuado pelo Real-Debrid (error_code 37).",
            DebridProviderId::Alldebrid => "Endpoint /v4/magnet/instant removido da API oficial do AllDebrid (HTTP 404).",
            DebridProviderId::DebridLink => "Endpoint /seedbox/cached removido da API pública v2 do Debrid-Link.",
        }
    }
}

#[derive(Debug, Error, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", content = "message", rename_all = "snake_case")]
pub enum DebridError {
    #[error("Credencial inválida ou expirada: {0}")]
    Unauthorized(String),
    #[error("Acesso negado ou recurso restrito ao plano: {0}")]
    Forbidden(String),
    #[error("Recurso não encontrado: {0}")]
    NotFound(String),
    #[error("Conteúdo não disponível em cache no serviço Debrid: {0}")]
    NotCached(String),
    #[error("Limite de requisições atingido (429): {0}")]
    RateLimited(String),
    #[error("Requisição inválida: {0}")]
    BadRequest(String),
    #[error("Erro interno do provedor Debrid: {0}")]
    ServerError(String),
    #[error("Tempo limite excedido ao consultar provedor Debrid: {0}")]
    Timeout(String),
    #[error("Resposta inválida do provedor Debrid: {0}")]
    InvalidResponse(String),
    #[error("Operação não suportada pela API oficial: {0}")]
    UnsupportedOperation(String),
    #[error("Falha de rede: {0}")]
    Network(String),
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DebridAccountInfo {
    pub provider: DebridProviderId,
    pub connected: bool,
    pub username: String,
    pub is_premium: bool,
    pub expires_at: Option<String>,
    pub detail: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DebridFileEntry {
    pub id: String,
    pub name: String,
    pub path: String,
    pub size_bytes: u64,
    pub download_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DebridTorrentSession {
    pub provider: DebridProviderId,
    pub torrent_id: String,
    pub status: String,
    pub files: Vec<DebridFileEntry>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DebridResolvedStream {
    pub provider: DebridProviderId,
    pub url: String,
    pub filename: String,
    pub size_bytes: u64,
    pub cached: Option<bool>,
    pub selected_file_id: Option<String>,
}

/// Remove any raw occurrence of `secret` from diagnostics so tokens can never leak into logs/UI.
pub fn redact_secret(text: &str, secret: &str) -> String {
    let trimmed = secret.trim();
    if trimmed.is_empty() {
        return text.to_string();
    }
    let replaced = text.replace(trimmed, "[REDACTED]");
    let url_encoded = url::form_urlencoded::byte_serialize(trimmed.as_bytes()).collect::<String>();
    if url_encoded != trimmed && !url_encoded.is_empty() {
        replaced.replace(&url_encoded, "[REDACTED]")
    } else {
        replaced
    }
}

fn map_http_status(status: u16, body: &str, secret: &str) -> DebridError {
    let clean = redact_secret(body, secret);
    let snippet: String = clean.chars().take(240).collect();
    match status {
        400 | 422 => DebridError::BadRequest(format!("HTTP {status}: {snippet}")),
        401 => DebridError::Unauthorized(format!("HTTP 401: {snippet}")),
        403 => DebridError::Forbidden(format!("HTTP 403: {snippet}")),
        404 => DebridError::NotFound(format!("HTTP 404: {snippet}")),
        409 => DebridError::NotCached(format!("HTTP 409: {snippet}")),
        429 => DebridError::RateLimited(format!("HTTP 429: {snippet}")),
        500..=599 => DebridError::ServerError(format!("HTTP {status}: {snippet}")),
        _ => DebridError::InvalidResponse(format!("HTTP {status}: {snippet}")),
    }
}

fn check_provider_envelope_error(provider: DebridProviderId, val: &Value, secret: &str) -> Result<(), DebridError> {
    match provider {
        DebridProviderId::Torbox => {
            if val.get("success").and_then(|v| v.as_bool()) == Some(false) {
                let code = val.get("error").and_then(|v| v.as_str()).unwrap_or("UNKNOWN");
                let detail = redact_secret(
                    val.get("detail").and_then(|v| v.as_str()).unwrap_or(code),
                    secret,
                );
                return Err(match code {
                    "NO_AUTH" | "BAD_TOKEN" => DebridError::Unauthorized(format!("{code}: {detail}")),
                    "OVERSIZED" => DebridError::Forbidden(format!("{code}: {detail}")),
                    _ => DebridError::BadRequest(format!("{code}: {detail}")),
                });
            }
        }
        DebridProviderId::RealDebrid => {
            if let Some(err) = val.get("error").and_then(|v| v.as_str()) {
                let code = val.get("error_code").and_then(|v| v.as_i64()).unwrap_or(0);
                let msg = redact_secret(err, secret);
                return Err(match code {
                    8 => DebridError::Unauthorized(format!("code {code}: {msg}")),
                    9 | 14 | 20 => DebridError::Forbidden(format!("code {code}: {msg}")),
                    34 => DebridError::RateLimited(format!("code {code}: {msg}")),
                    37 => DebridError::UnsupportedOperation(format!("code 37 (endpoint descontinuado): {msg}")),
                    _ => DebridError::BadRequest(format!("code {code}: {msg}")),
                });
            }
        }
        DebridProviderId::Alldebrid => {
            if val.get("status").and_then(|v| v.as_str()) == Some("error") {
                let err_obj = val.get("error");
                let code = err_obj.and_then(|o| o.get("code")).and_then(|v| v.as_str()).unwrap_or("ERROR");
                let msg = redact_secret(
                    err_obj.and_then(|o| o.get("message")).and_then(|v| v.as_str()).unwrap_or(code),
                    secret,
                );
                return Err(match code {
                    "AUTH_MISSING_APIKEY" | "AUTH_BAD_APIKEY" => DebridError::Unauthorized(format!("{code}: {msg}")),
                    "AUTH_BLOCKED" | "AUTH_USER_BANNED" => DebridError::Forbidden(format!("{code}: {msg}")),
                    _ => DebridError::BadRequest(format!("{code}: {msg}")),
                });
            }
        }
        DebridProviderId::Premiumize => {
            if val.get("status").and_then(|v| v.as_str()) == Some("error") {
                let msg = redact_secret(
                    val.get("message").and_then(|v| v.as_str()).unwrap_or("error"),
                    secret,
                );
                let low = msg.to_lowercase();
                if low.contains("auth") || low.contains("token") || low.contains("not logged") {
                    return Err(DebridError::Unauthorized(msg));
                }
                return Err(DebridError::BadRequest(msg));
            }
        }
        DebridProviderId::DebridLink => {
            if val.get("success").and_then(|v| v.as_bool()) == Some(false) {
                let err = val.get("error").and_then(|v| v.as_str()).unwrap_or("unknown");
                let clean = redact_secret(err, secret);
                return Err(match err {
                    "badToken" | "badSign" => DebridError::Unauthorized(clean),
                    "floodDetected" => DebridError::RateLimited(clean),
                    "maxTorrent" | "maxData" | "maxLink" => DebridError::Forbidden(clean),
                    "badId" => DebridError::NotFound(clean),
                    _ => DebridError::BadRequest(clean),
                });
            }
        }
    }
    Ok(())
}

fn form_encode(pairs: &[(&str, &str)]) -> String {
    let mut ser = url::form_urlencoded::Serializer::new(String::new());
    for (k, v) in pairs {
        ser.append_pair(k, v);
    }
    ser.finish()
}

fn multipart_encode(boundary: &str, fields: &[(&str, &str)]) -> Vec<u8> {
    let mut body = Vec::new();
    for (name, value) in fields {
        body.extend_from_slice(format!("--{boundary}\r\n").as_bytes());
        body.extend_from_slice(
            format!("Content-Disposition: form-data; name=\"{name}\"\r\n\r\n{value}\r\n").as_bytes(),
        );
    }
    body.extend_from_slice(format!("--{boundary}--\r\n").as_bytes());
    body
}

const VIDEO_EXTENSIONS: &[&str] = &[".mkv", ".mp4", ".avi", ".webm", ".mov", ".m4v", ".ts"];

fn is_video_file(name: &str) -> bool {
    let low = name.to_lowercase();
    if low.contains("sample") && !low.contains("sampler") {
        return false;
    }
    VIDEO_EXTENSIONS.iter().any(|ext| low.ends_with(ext))
}

fn matches_season_episode(name: &str, season: u32, episode: u32) -> bool {
    let low = name.to_lowercase();
    let s2 = format!("s{season:02}e{episode:02}");
    let s1 = format!("s{season}e{episode:02}");
    let s11 = format!("s{season}e{episode}");
    let x2 = format!("{season}x{episode:02}");
    let x22 = format!("{season:02}x{episode:02}");
    let ep_word = format!("ep {episode:02}");
    let ep_dot = format!("e{episode:02}");
    if low.contains(&s2) || low.contains(&s1) || low.contains(&x2) || low.contains(&x22) || low.contains(&ep_word) {
        return true;
    }
    if let Some(pos) = low.find(&s11) {
        let next = low[pos + s11.len()..].chars().next();
        if !matches!(next, Some(c) if c.is_ascii_digit()) {
            return true;
        }
    }
    if season <= 1 {
        if let Some(pos) = low.find(&ep_dot) {
            let prev = low[..pos].chars().last();
            let next = low[pos + ep_dot.len()..].chars().next();
            let prev_ok = !matches!(prev, Some(c) if c.is_ascii_alphanumeric());
            let next_ok = !matches!(next, Some(c) if c.is_ascii_digit());
            if prev_ok && next_ok {
                return true;
            }
        }
    }
    false
}

/// Choose the best video entry from a multi-file season pack without selecting samples or sidecars.
pub fn select_episode_file<'a>(
    files: &'a [DebridFileEntry],
    season: Option<u32>,
    episode: Option<u32>,
    preferred_file_id: Option<&str>,
) -> Option<&'a DebridFileEntry> {
    if files.is_empty() {
        return None;
    }
    if let Some(pid) = preferred_file_id {
        if let Some(f) = files.iter().find(|f| f.id == pid) {
            return Some(f);
        }
    }
    let videos: Vec<&DebridFileEntry> = files
        .iter()
        .filter(|f| is_video_file(&f.name) || is_video_file(&f.path))
        .collect();
    let pool = if videos.is_empty() {
        files.iter().collect::<Vec<_>>()
    } else {
        videos
    };
    if let (Some(s), Some(e)) = (season, episode) {
        if let Some(matched) = pool
            .iter()
            .copied()
            .filter(|f| matches_season_episode(&f.name, s, e) || matches_season_episode(&f.path, s, e))
            .max_by_key(|f| f.size_bytes)
        {
            return Some(matched);
        }
    }
    pool.into_iter().max_by_key(|f| f.size_bytes)
}

pub struct DebridClient {
    http: Client,
    base_overrides: HashMap<DebridProviderId, String>,
}

impl std::fmt::Debug for DebridClient {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("DebridClient")
            .field("base_overrides_count", &self.base_overrides.len())
            .finish()
    }
}

impl DebridClient {
    pub fn new(timeout: Duration) -> Result<Self, DebridError> {
        let http = Client::builder()
            .dns_resolver(std::sync::Arc::new(crate::Ipv4FirstDnsResolver))
            .timeout(timeout)
            .connect_timeout(timeout.min(Duration::from_secs(10)))
            .user_agent("ProjectNox-Desktop/0.4.1")
            .build()
            .map_err(|e| DebridError::Network(e.to_string()))?;
        Ok(Self {
            http,
            base_overrides: HashMap::new(),
        })
    }

    #[cfg(test)]
    pub fn with_base_override(mut self, provider: DebridProviderId, base_url: impl Into<String>) -> Self {
        self.base_overrides.insert(provider, base_url.into().trim_end_matches('/').to_string());
        self
    }

    /// Public helper for controlled local mock integration tests (never exposes secrets).
    pub fn set_base_override(&mut self, provider: DebridProviderId, base_url: impl Into<String>) {
        self.base_overrides.insert(provider, base_url.into().trim_end_matches('/').to_string());
    }

    fn base_url(&self, provider: DebridProviderId) -> &str {
        self.base_overrides
            .get(&provider)
            .map(String::as_str)
            .unwrap_or_else(|| provider.default_base_url())
    }

    fn send_json(
        &self,
        provider: DebridProviderId,
        req: reqwest::blocking::RequestBuilder,
        api_key: &str,
    ) -> Result<(u16, Value), DebridError> {
        let resp = req.send().map_err(|e| {
            let msg = redact_secret(&e.to_string(), api_key);
            if e.is_timeout() {
                DebridError::Timeout(msg)
            } else {
                DebridError::Network(msg)
            }
        })?;
        let status = resp.status().as_u16();
        let body = resp.text().map_err(|e| DebridError::Network(redact_secret(&e.to_string(), api_key)))?;
        if status == 204 {
            return Ok((status, Value::Null));
        }
        if !(200..300).contains(&status) {
            if let Ok(val) = serde_json::from_str::<Value>(&body) {
                check_provider_envelope_error(provider, &val, api_key)?;
            }
            return Err(map_http_status(status, &body, api_key));
        }
        let val: Value = serde_json::from_str(&body)
            .map_err(|e| DebridError::InvalidResponse(redact_secret(&e.to_string(), api_key)))?;
        check_provider_envelope_error(provider, &val, api_key)?;
        Ok((status, val))
    }

    /// Verify credentials against the exact official account endpoint for each provider.
    pub fn check_account(
        &self,
        provider: DebridProviderId,
        api_key: &str,
    ) -> Result<DebridAccountInfo, DebridError> {
        let key = api_key.trim();
        if key.is_empty() {
            return Err(DebridError::Unauthorized("Chave de API vazia.".into()));
        }
        let base = self.base_url(provider);
        let url = match provider {
            DebridProviderId::Torbox => format!("{base}/v1/api/user/me"),
            DebridProviderId::RealDebrid => format!("{base}/user"),
            DebridProviderId::Alldebrid => format!("{base}/v4/user"),
            DebridProviderId::Premiumize => format!("{base}/account/info"),
            DebridProviderId::DebridLink => format!("{base}/account/infos"),
        };
        let req = self.http.get(&url).header(AUTHORIZATION, format!("Bearer {key}"));
        let (_, val) = self.send_json(provider, req, key)?;

        match provider {
            DebridProviderId::Torbox => {
                let data = val.get("data").unwrap_or(&Value::Null);
                let email = data.get("email").and_then(|v| v.as_str()).unwrap_or("conta");
                let plan = data.get("plan").and_then(|v| v.as_i64()).unwrap_or(0);
                let exp = data.get("premium_expires_at").and_then(|v| v.as_str()).map(String::from);
                Ok(DebridAccountInfo {
                    provider,
                    connected: true,
                    username: email.to_string(),
                    is_premium: plan > 0,
                    expires_at: exp,
                    detail: format!("plan={plan}"),
                })
            }
            DebridProviderId::RealDebrid => {
                let username = val.get("username").and_then(|v| v.as_str()).unwrap_or("conta");
                let acc_type = val.get("type").and_then(|v| v.as_str()).unwrap_or("free");
                let exp = val.get("expiration").and_then(|v| v.as_str()).map(String::from);
                Ok(DebridAccountInfo {
                    provider,
                    connected: true,
                    username: username.to_string(),
                    is_premium: acc_type.eq_ignore_ascii_case("premium"),
                    expires_at: exp,
                    detail: acc_type.to_string(),
                })
            }
            DebridProviderId::Alldebrid => {
                let user = val.get("data").and_then(|d| d.get("user")).unwrap_or(&Value::Null);
                let username = user.get("username").and_then(|v| v.as_str()).unwrap_or("conta");
                let is_premium = user.get("isPremium").and_then(|v| v.as_bool()).unwrap_or(false);
                let exp = user.get("premiumUntil").and_then(|v| v.as_i64()).map(|ts| ts.to_string());
                Ok(DebridAccountInfo {
                    provider,
                    connected: true,
                    username: username.to_string(),
                    is_premium,
                    expires_at: exp,
                    detail: if is_premium { "premium" } else { "free" }.to_string(),
                })
            }
            DebridProviderId::Premiumize => {
                let cid = val.get("customer_id").and_then(|v| v.as_str())
                    .or_else(|| val.get("customer_id").and_then(|v| v.as_i64()).map(|_| "customer"))
                    .unwrap_or("conta");
                let exp_num = val.get("premium_until").and_then(|v| v.as_i64());
                let is_premium = exp_num.map(|t| t > 0).unwrap_or(false);
                Ok(DebridAccountInfo {
                    provider,
                    connected: true,
                    username: cid.to_string(),
                    is_premium,
                    expires_at: exp_num.map(|t| t.to_string()),
                    detail: "premiumize".to_string(),
                })
            }
            DebridProviderId::DebridLink => {
                let v = val.get("value").unwrap_or(&Value::Null);
                let username = v.get("username").and_then(|x| x.as_str()).unwrap_or("conta");
                let account_type = v.get("accountType").and_then(|x| x.as_i64()).unwrap_or(0);
                let exp = v.get("premiumLeft").and_then(|x| x.as_i64()).map(|s| s.to_string());
                Ok(DebridAccountInfo {
                    provider,
                    connected: true,
                    username: username.to_string(),
                    is_premium: account_type > 0,
                    expires_at: exp,
                    detail: format!("accountType={account_type}"),
                })
            }
        }
    }

    /// Official instant-cache query (ONLY TorBox and Premiumize actively support this).
    pub fn check_cached(
        &self,
        provider: DebridProviderId,
        api_key: &str,
        hashes: &[String],
    ) -> Result<HashMap<String, bool>, DebridError> {
        if !provider.supports_instant_cache() {
            return Err(DebridError::UnsupportedOperation(provider.instant_cache_note().to_string()));
        }
        let key = api_key.trim();
        if key.is_empty() {
            return Err(DebridError::Unauthorized("Chave de API vazia.".into()));
        }
        if hashes.is_empty() {
            return Ok(HashMap::new());
        }
        let base = self.base_url(provider);
        let mut out = HashMap::new();
        match provider {
            DebridProviderId::Torbox => {
                let joined = hashes.iter().map(|h| h.to_lowercase()).collect::<Vec<_>>().join(",");
                let url = format!("{base}/v1/api/torrents/checkcached?hash={joined}&format=object");
                let req = self.http.get(&url).header(AUTHORIZATION, format!("Bearer {key}"));
                let (_, val) = self.send_json(provider, req, key)?;
                let data = val.get("data").and_then(|v| v.as_object());
                for h in hashes {
                    let low = h.to_lowercase();
                    let hit = data.and_then(|m| m.get(&low)).map(|v| !v.is_null()).unwrap_or(false);
                    out.insert(low, hit);
                }
            }
            DebridProviderId::Premiumize => {
                let pairs: Vec<(&str, &str)> = hashes.iter().map(|h| ("items[]", h.as_str())).collect();
                let url = format!("{base}/cache/check");
                let req = self
                    .http
                    .post(&url)
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&pairs));
                let (_, val) = self.send_json(provider, req, key)?;
                let resp_arr = val.get("response").and_then(|v| v.as_array());
                for (i, h) in hashes.iter().enumerate() {
                    let hit = resp_arr.and_then(|a| a.get(i)).and_then(|v| v.as_bool()).unwrap_or(false);
                    out.insert(h.to_lowercase(), hit);
                }
            }
            _ => return Err(DebridError::UnsupportedOperation(provider.instant_cache_note().to_string())),
        }
        Ok(out)
    }

    /// Add a magnet link and retrieve its file listing according to each provider's real API contract.
    pub fn add_magnet_and_list_files(
        &self,
        provider: DebridProviderId,
        api_key: &str,
        magnet: &str,
    ) -> Result<DebridTorrentSession, DebridError> {
        let key = api_key.trim();
        if key.is_empty() {
            return Err(DebridError::Unauthorized("Chave de API vazia.".into()));
        }
        let base = self.base_url(provider);
        match provider {
            DebridProviderId::Torbox => {
                let boundary = "----NoxTorBoxBoundary7e9a";
                let body = multipart_encode(
                    boundary,
                    &[("magnet", magnet), ("add_only_if_cached", "true"), ("allow_zip", "false")],
                );
                let req = self
                    .http
                    .post(format!("{base}/v1/api/torrents/createtorrent"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, format!("multipart/form-data; boundary={boundary}"))
                    .body(body);
                let (_, created) = self.send_json(provider, req, key)?;
                let tid = created
                    .get("data")
                    .and_then(|d| d.get("torrent_id"))
                    .and_then(|v| v.as_i64().map(|n| n.to_string()).or_else(|| v.as_str().map(String::from)))
                    .ok_or_else(|| DebridError::InvalidResponse("TorBox sem torrent_id".into()))?;
                let info_req = self
                    .http
                    .get(format!("{base}/v1/api/torrents/myitem?id={tid}&files=true"))
                    .header(AUTHORIZATION, format!("Bearer {key}"));
                let (_, info) = self.send_json(provider, info_req, key)?;
                let item = info.get("data").unwrap_or(&Value::Null);
                let files = item
                    .get("files")
                    .and_then(|v| v.as_array())
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|f| {
                                let fid = f.get("id").and_then(|v| v.as_i64()).map(|n| n.to_string())?;
                                let name = f.get("short_name").or_else(|| f.get("name")).and_then(|v| v.as_str()).unwrap_or("").to_string();
                                let path = f.get("name").and_then(|v| v.as_str()).unwrap_or(&name).to_string();
                                let size = f.get("size").and_then(|v| v.as_u64()).unwrap_or(0);
                                Some(DebridFileEntry { id: fid, name, path, size_bytes: size, download_url: None })
                            })
                            .collect::<Vec<_>>()
                    })
                    .unwrap_or_default();
                let status = item.get("download_state").and_then(|v| v.as_str()).unwrap_or("ready").to_string();
                Ok(DebridTorrentSession { provider, torrent_id: tid, status, files })
            }
            DebridProviderId::RealDebrid => {
                let req = self
                    .http
                    .post(format!("{base}/torrents/addMagnet"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("magnet", magnet)]));
                let (_, added) = self.send_json(provider, req, key)?;
                let tid = added
                    .get("id")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| DebridError::InvalidResponse("Real-Debrid sem id".into()))?
                    .to_string();
                let info_req = self
                    .http
                    .get(format!("{base}/torrents/info/{tid}"))
                    .header(AUTHORIZATION, format!("Bearer {key}"));
                let (_, info) = self.send_json(provider, info_req, key)?;
                let files = info
                    .get("files")
                    .and_then(|v| v.as_array())
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|f| {
                                let fid = f.get("id").and_then(|v| v.as_i64()).map(|n| n.to_string())?;
                                let path = f.get("path").and_then(|v| v.as_str()).unwrap_or("").to_string();
                                let name = path.rsplit('/').next().unwrap_or(&path).to_string();
                                let size = f.get("bytes").and_then(|v| v.as_u64()).unwrap_or(0);
                                Some(DebridFileEntry { id: fid, name, path, size_bytes: size, download_url: None })
                            })
                            .collect::<Vec<_>>()
                    })
                    .unwrap_or_default();
                let status = info.get("status").and_then(|v| v.as_str()).unwrap_or("unknown").to_string();
                Ok(DebridTorrentSession { provider, torrent_id: tid, status, files })
            }
            DebridProviderId::Alldebrid => {
                let req = self
                    .http
                    .post(format!("{base}/v4/magnet/upload"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("magnets[]", magnet)]));
                let (_, uploaded) = self.send_json(provider, req, key)?;
                let mag_id = uploaded
                    .get("data")
                    .and_then(|d| d.get("magnets"))
                    .and_then(|v| v.as_array())
                    .and_then(|a| a.first())
                    .and_then(|m| m.get("id"))
                    .and_then(|v| v.as_i64().map(|n| n.to_string()).or_else(|| v.as_str().map(String::from)))
                    .ok_or_else(|| DebridError::InvalidResponse("AllDebrid sem magnet id".into()))?;
                let files_req = self
                    .http
                    .post(format!("{base}/v4.1/magnet/files"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("id[]", &mag_id)]));
                let (_, fres) = self.send_json(provider, files_req, key)?;
                let mut files = Vec::new();
                fn collect_ad_nodes(nodes: &[Value], prefix: &str, out: &mut Vec<DebridFileEntry>) {
                    for node in nodes {
                        let name = node.get("n").and_then(|v| v.as_str()).unwrap_or("");
                        let path = if prefix.is_empty() { name.to_string() } else { format!("{prefix}/{name}") };
                        if let Some(children) = node.get("e").and_then(|v| v.as_array()) {
                            collect_ad_nodes(children, &path, out);
                        } else if let Some(link) = node.get("l").and_then(|v| v.as_str()) {
                            let size = node.get("s").and_then(|v| v.as_u64()).unwrap_or(0);
                            out.push(DebridFileEntry {
                                id: out.len().to_string(),
                                name: name.to_string(),
                                path,
                                size_bytes: size,
                                download_url: Some(link.to_string()),
                            });
                        }
                    }
                }
                if let Some(mags) = fres.get("data").and_then(|d| d.get("magnets")).and_then(|v| v.as_array()) {
                    if let Some(tree) = mags.first().and_then(|m| m.get("files")).and_then(|v| v.as_array()) {
                        collect_ad_nodes(tree, "", &mut files);
                    }
                }
                Ok(DebridTorrentSession { provider, torrent_id: mag_id, status: "ready".into(), files })
            }
            DebridProviderId::Premiumize => {
                let req = self
                    .http
                    .post(format!("{base}/transfer/directdl"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("src", magnet)]));
                let (_, val) = self.send_json(provider, req, key)?;
                let files = val
                    .get("content")
                    .and_then(|v| v.as_array())
                    .map(|arr| {
                        arr.iter()
                            .enumerate()
                            .filter_map(|(i, f)| {
                                let path = f.get("path").and_then(|v| v.as_str()).unwrap_or("").to_string();
                                let name = path.rsplit('/').next().unwrap_or(&path).to_string();
                                let size = f.get("size").and_then(|v| v.as_u64()).unwrap_or(0);
                                let link = f.get("link").and_then(|v| v.as_str()).map(String::from)?;
                                Some(DebridFileEntry {
                                    id: i.to_string(),
                                    name,
                                    path,
                                    size_bytes: size,
                                    download_url: Some(link),
                                })
                            })
                            .collect::<Vec<_>>()
                    })
                    .unwrap_or_default();
                Ok(DebridTorrentSession { provider, torrent_id: "directdl".into(), status: "ready".into(), files })
            }
            DebridProviderId::DebridLink => {
                let req = self
                    .http
                    .post(format!("{base}/seedbox/add"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("url", magnet)]));
                let (_, val) = self.send_json(provider, req, key)?;
                let v = val.get("value").unwrap_or(&Value::Null);
                let tid = v
                    .get("id")
                    .and_then(|x| x.as_str())
                    .ok_or_else(|| DebridError::InvalidResponse("Debrid-Link sem id".into()))?
                    .to_string();
                let files = v
                    .get("files")
                    .and_then(|x| x.as_array())
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|f| {
                                let fid = f.get("id").and_then(|x| x.as_str())?.to_string();
                                let name = f.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string();
                                let size = f.get("size").and_then(|x| x.as_u64()).unwrap_or(0);
                                let dl = f.get("downloadUrl").and_then(|x| x.as_str()).map(String::from);
                                Some(DebridFileEntry { id: fid, name: name.clone(), path: name, size_bytes: size, download_url: dl })
                            })
                            .collect::<Vec<_>>()
                    })
                    .unwrap_or_default();
                Ok(DebridTorrentSession { provider, torrent_id: tid, status: "ready".into(), files })
            }
        }
    }

    /// Resolve a direct playable stream URL for the selected episode file.
    pub fn resolve_file_download(
        &self,
        provider: DebridProviderId,
        api_key: &str,
        torrent_id: &str,
        file: &DebridFileEntry,
    ) -> Result<DebridResolvedStream, DebridError> {
        let key = api_key.trim();
        let base = self.base_url(provider);
        match provider {
            DebridProviderId::Torbox => {
                let encoded_tok = url::form_urlencoded::byte_serialize(key.as_bytes()).collect::<String>();
                let url = format!(
                    "{base}/v1/api/torrents/requestdl?token={encoded_tok}&torrent_id={torrent_id}&file_id={}",
                    file.id
                );
                let req = self.http.get(&url).header(AUTHORIZATION, format!("Bearer {key}"));
                let (_, val) = self.send_json(provider, req, key)?;
                let dl = val
                    .get("data")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| DebridError::InvalidResponse("TorBox requestdl sem URL".into()))?;
                Ok(DebridResolvedStream {
                    provider,
                    url: dl.to_string(),
                    filename: file.name.clone(),
                    size_bytes: file.size_bytes,
                    cached: Some(true),
                    selected_file_id: Some(file.id.clone()),
                })
            }
            DebridProviderId::RealDebrid => {
                let sel_req = self
                    .http
                    .post(format!("{base}/torrents/selectFiles/{torrent_id}"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("files", &file.id)]));
                self.send_json(provider, sel_req, key)?;
                let info_req = self
                    .http
                    .get(format!("{base}/torrents/info/{torrent_id}"))
                    .header(AUTHORIZATION, format!("Bearer {key}"));
                let (_, info) = self.send_json(provider, info_req, key)?;
                let link = info
                    .get("links")
                    .and_then(|v| v.as_array())
                    .and_then(|a| a.first())
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| DebridError::NotCached("Real-Debrid sem link disponível após selectFiles".into()))?;
                let un_req = self
                    .http
                    .post(format!("{base}/unrestrict/link"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("link", link)]));
                let (_, un) = self.send_json(provider, un_req, key)?;
                let dl = un
                    .get("download")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| DebridError::InvalidResponse("Real-Debrid unrestrict sem download URL".into()))?;
                Ok(DebridResolvedStream {
                    provider,
                    url: dl.to_string(),
                    filename: un.get("filename").and_then(|v| v.as_str()).unwrap_or(&file.name).to_string(),
                    size_bytes: un.get("filesize").and_then(|v| v.as_u64()).unwrap_or(file.size_bytes),
                    cached: None,
                    selected_file_id: Some(file.id.clone()),
                })
            }
            DebridProviderId::Alldebrid => {
                let raw_link = file
                    .download_url
                    .as_deref()
                    .ok_or_else(|| DebridError::InvalidResponse("AllDebrid arquivo sem link".into()))?;
                let req = self
                    .http
                    .post(format!("{base}/v4/link/unlock"))
                    .header(AUTHORIZATION, format!("Bearer {key}"))
                    .header(CONTENT_TYPE, "application/x-www-form-urlencoded")
                    .body(form_encode(&[("link", raw_link)]));
                let (_, val) = self.send_json(provider, req, key)?;
                let data = val.get("data").unwrap_or(&Value::Null);
                let dl = data
                    .get("link")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| DebridError::InvalidResponse("AllDebrid unlock sem link".into()))?;
                Ok(DebridResolvedStream {
                    provider,
                    url: dl.to_string(),
                    filename: data.get("filename").and_then(|v| v.as_str()).unwrap_or(&file.name).to_string(),
                    size_bytes: data.get("filesize").and_then(|v| v.as_u64()).unwrap_or(file.size_bytes),
                    cached: None,
                    selected_file_id: Some(file.id.clone()),
                })
            }
            DebridProviderId::Premiumize => {
                let dl = file
                    .download_url
                    .clone()
                    .ok_or_else(|| DebridError::InvalidResponse("Premiumize arquivo sem link direto".into()))?;
                Ok(DebridResolvedStream {
                    provider,
                    url: dl,
                    filename: file.name.clone(),
                    size_bytes: file.size_bytes,
                    cached: Some(true),
                    selected_file_id: Some(file.id.clone()),
                })
            }
            DebridProviderId::DebridLink => {
                if let Some(dl) = file.download_url.clone().filter(|u| !u.is_empty()) {
                    return Ok(DebridResolvedStream {
                        provider,
                        url: dl,
                        filename: file.name.clone(),
                        size_bytes: file.size_bytes,
                        cached: None,
                        selected_file_id: Some(file.id.clone()),
                    });
                }
                Err(DebridError::InvalidResponse("Debrid-Link arquivo sem downloadUrl disponível".into()))
            }
        }
    }

    /// Best-effort Real-Debrid torrent cleanup (matching Nuvio's `finally` behavior).
    pub fn cleanup_real_debrid_torrent(&self, api_key: &str, torrent_id: &str) -> Result<(), DebridError> {
        let key = api_key.trim();
        let base = self.base_url(DebridProviderId::RealDebrid);
        let req = self
            .http
            .delete(format!("{base}/torrents/delete/{torrent_id}"))
            .header(AUTHORIZATION, format!("Bearer {key}"));
        let _ = self.send_json(DebridProviderId::RealDebrid, req, key)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::TcpListener;
    use std::sync::{Arc, Mutex};
    use std::thread;

    struct MockServer {
        base_url: String,
        requests: Arc<Mutex<Vec<String>>>,
        handle: Option<thread::JoinHandle<()>>,
    }

    impl MockServer {
        fn start<F>(handler: F) -> Self
        where
            F: Fn(&str, &str, &str) -> (u16, String, u64) + Send + Sync + 'static,
        {
            let listener = TcpListener::bind("127.0.0.1:0").expect("bind mock server");
            let addr = listener.local_addr().unwrap();
            let requests = Arc::new(Mutex::new(Vec::new()));
            let req_log = Arc::clone(&requests);
            let handler = Arc::new(handler);
            let handle = thread::spawn(move || {
                for stream in listener.incoming().flatten() {
                    let mut stream = stream;
                    let mut buf = [0u8; 8192];
                    let n = stream.read(&mut buf).unwrap_or(0);
                    if n == 0 {
                        continue;
                    }
                    let raw = String::from_utf8_lossy(&buf[..n]).to_string();
                    let mut lines = raw.split("\r\n");
                    let req_line = lines.next().unwrap_or("").to_string();
                    let parts: Vec<&str> = req_line.split_whitespace().collect();
                    if parts.len() < 2 {
                        continue;
                    }
                    let method = parts[0];
                    let path = parts[1];
                    let body = raw.split("\r\n\r\n").nth(1).unwrap_or("");
                    req_log.lock().unwrap().push(format!("{method} {path}"));
                    let (status, resp_body, delay_ms) = handler(method, path, body);
                    if delay_ms > 0 {
                        thread::sleep(Duration::from_millis(delay_ms));
                    }
                    let reason = match status {
                        200 => "OK",
                        204 => "No Content",
                        400 => "Bad Request",
                        401 => "Unauthorized",
                        403 => "Forbidden",
                        404 => "Not Found",
                        409 => "Conflict",
                        429 => "Too Many Requests",
                        500 => "Internal Server Error",
                        503 => "Service Unavailable",
                        _ => "Status",
                    };
                    let header = format!(
                        "HTTP/1.1 {status} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                        resp_body.len()
                    );
                    let _ = stream.write_all(header.as_bytes());
                    if status != 204 {
                        let _ = stream.write_all(resp_body.as_bytes());
                    }
                    let _ = stream.flush();
                }
            });
            Self {
                base_url: format!("http://{addr}"),
                requests,
                handle: Some(handle),
            }
        }
    }

    impl Drop for MockServer {
        fn drop(&mut self) {
            let _ = self.handle.take();
        }
    }

    #[test]
    fn instant_cache_honestly_restricted_to_active_official_providers() {
        let client = DebridClient::new(Duration::from_secs(2)).unwrap();
        assert!(DebridProviderId::Torbox.supports_instant_cache());
        assert!(DebridProviderId::Premiumize.supports_instant_cache());
        assert!(!DebridProviderId::RealDebrid.supports_instant_cache());
        assert!(!DebridProviderId::Alldebrid.supports_instant_cache());
        assert!(!DebridProviderId::DebridLink.supports_instant_cache());
        for p in [DebridProviderId::RealDebrid, DebridProviderId::Alldebrid, DebridProviderId::DebridLink] {
            let err = client.check_cached(p, "tok-secret-123", &["abc".into()]).unwrap_err();
            assert!(matches!(err, DebridError::UnsupportedOperation(_)), "expected unsupported for {p:?}, got {err:?}");
        }
    }

    #[test]
    fn torbox_full_mock_contract_and_secret_redaction() {
        let secret = "tb_super_secret_token_999";
        let srv = MockServer::start(|method, path, _| match (method, path) {
            ("GET", "/v1/api/user/me") => (200, r#"{"success":true,"data":{"email":"u@test.local","plan":1,"premium_expires_at":"2027-01-01"}}"#.into(), 0),
            ("GET", p) if p.starts_with("/v1/api/torrents/checkcached") => (200, r#"{"success":true,"data":{"deadbeef":{"name":"Show.S01"}}}"#.into(), 0),
            ("POST", "/v1/api/torrents/createtorrent") => (200, r#"{"success":true,"data":{"torrent_id":42}}"#.into(), 0),
            ("GET", "/v1/api/torrents/myitem?id=42&files=true") => (200, r#"{"success":true,"data":{"download_state":"cached","files":[{"id":1,"short_name":"Show.S01E01.mkv","name":"Show/Show.S01E01.mkv","size":500},{"id":2,"short_name":"Show.S01E02.mkv","name":"Show/Show.S01E02.mkv","size":700},{"id":3,"short_name":"readme.nfo","name":"Show/readme.nfo","size":10}]}}"#.into(), 0),
            ("GET", p) if p.starts_with("/v1/api/torrents/requestdl") && p.contains("file_id=2") => (200, r#"{"success":true,"data":"https://cdn.example/ep2.mkv"}"#.into(), 0),
            _ => (404, r#"{"success":false,"error":"NOT_FOUND","detail":"missing"}"#.into(), 0),
        });
        let client = DebridClient::new(Duration::from_secs(3)).unwrap().with_base_override(DebridProviderId::Torbox, &srv.base_url);
        let acc = client.check_account(DebridProviderId::Torbox, secret).unwrap();
        assert!(acc.connected && acc.is_premium);
        let cache = client.check_cached(DebridProviderId::Torbox, secret, &["deadbeef".into(), "0000".into()]).unwrap();
        assert_eq!(cache.get("deadbeef"), Some(&true));
        assert_eq!(cache.get("0000"), Some(&false));
        let sess = client.add_magnet_and_list_files(DebridProviderId::Torbox, secret, "magnet:?xt=urn:btih:deadbeef").unwrap();
        let chosen = select_episode_file(&sess.files, Some(1), Some(2), None).unwrap();
        assert_eq!(chosen.id, "2");
        let stream = client.resolve_file_download(DebridProviderId::Torbox, secret, &sess.torrent_id, chosen).unwrap();
        assert_eq!(stream.url, "https://cdn.example/ep2.mkv");
        assert!(!format!("{:?}", client).contains(secret));
        assert!(!redact_secret("echo tb_super_secret_token_999 failed", secret).contains(secret));
    }

    #[test]
    fn real_debrid_alldebrid_premiumize_debrid_link_mock_contracts() {
        let srv = MockServer::start(|method, path, _| match (method, path) {
            // Real-Debrid
            ("GET", "/user") => (200, r#"{"username":"rd_user","type":"premium","expiration":"2027-02-01"}"#.into(), 0),
            ("POST", "/torrents/addMagnet") => (200, r#"{"id":"RD42"}"#.into(), 0),
            ("GET", "/torrents/info/RD42") => (200, r#"{"status":"downloaded","files":[{"id":1,"path":"/S01E01.mkv","bytes":100},{"id":2,"path":"/S01E02.mkv","bytes":200}],"links":["https://real-debrid.com/d/abc"]}"#.into(), 0),
            ("POST", "/torrents/selectFiles/RD42") => (204, String::new(), 0),
            ("POST", "/unrestrict/link") => (200, r#"{"download":"https://rd-cdn.example/ep2.mkv","filename":"S01E02.mkv","filesize":200}"#.into(), 0),
            ("DELETE", "/torrents/delete/RD42") => (204, String::new(), 0),
            // AllDebrid
            ("GET", "/v4/user") => (200, r#"{"status":"success","data":{"user":{"username":"ad_user","isPremium":true,"premiumUntil":1900000000}}}"#.into(), 0),
            ("POST", "/v4/magnet/upload") => (200, r#"{"status":"success","data":{"magnets":[{"id":77}]}}"#.into(), 0),
            ("POST", "/v4.1/magnet/files") => (200, r#"{"status":"success","data":{"magnets":[{"files":[{"n":"Pack","e":[{"n":"Show.S01E01.mp4","s":10,"l":"https://ad/1"},{"n":"Show.S01E03.mp4","s":30,"l":"https://ad/3"}]}]}]}}"#.into(), 0),
            ("POST", "/v4/link/unlock") => (200, r#"{"status":"success","data":{"link":"https://ad-cdn.example/ep3.mp4","filename":"Show.S01E03.mp4","filesize":30}}"#.into(), 0),
            // Premiumize
            ("GET", "/account/info") => (200, r#"{"status":"success","customer_id":"pm_1","premium_until":1900000000}"#.into(), 0),
            ("POST", "/cache/check") => (200, r#"{"status":"success","response":[true,false]}"#.into(), 0),
            ("POST", "/transfer/directdl") => (200, r#"{"status":"success","content":[{"path":"pack/S01E01.mkv","size":50,"link":"https://pm-cdn.example/1"},{"path":"pack/S01E02.mkv","size":90,"link":"https://pm-cdn.example/2"}]}"#.into(), 0),
            // Debrid-Link (must hit /account/infos, NOT /v2/user!)
            ("GET", "/account/infos") => (200, r#"{"success":true,"value":{"username":"dl_user","accountType":1,"premiumLeft":86400}}"#.into(), 0),
            ("POST", "/seedbox/add") => (200, r#"{"success":true,"value":{"id":"dl-9","files":[{"id":"f1","name":"Show.S01E01.mkv","size":100,"downloadUrl":"https://dl-cdn.example/1"},{"id":"f2","name":"sample.mkv","size":9999,"downloadUrl":"https://dl-cdn.example/s"}]}}"#.into(), 0),
            _ => (404, r#"{"error":"not_found"}"#.into(), 0),
        });
        let client = DebridClient::new(Duration::from_secs(3))
            .unwrap()
            .with_base_override(DebridProviderId::RealDebrid, &srv.base_url)
            .with_base_override(DebridProviderId::Alldebrid, &srv.base_url)
            .with_base_override(DebridProviderId::Premiumize, &srv.base_url)
            .with_base_override(DebridProviderId::DebridLink, &srv.base_url);

        // RD
        assert!(client.check_account(DebridProviderId::RealDebrid, "rd_tok").unwrap().is_premium);
        let rd_sess = client.add_magnet_and_list_files(DebridProviderId::RealDebrid, "rd_tok", "magnet:?xt=urn:btih:1").unwrap();
        let rd_f = select_episode_file(&rd_sess.files, Some(1), Some(2), None).unwrap();
        assert_eq!(client.resolve_file_download(DebridProviderId::RealDebrid, "rd_tok", &rd_sess.torrent_id, rd_f).unwrap().url, "https://rd-cdn.example/ep2.mkv");
        client.cleanup_real_debrid_torrent("rd_tok", &rd_sess.torrent_id).unwrap();

        // AD
        assert!(client.check_account(DebridProviderId::Alldebrid, "ad_tok").unwrap().is_premium);
        let ad_sess = client.add_magnet_and_list_files(DebridProviderId::Alldebrid, "ad_tok", "magnet:?xt=urn:btih:2").unwrap();
        let ad_f = select_episode_file(&ad_sess.files, Some(1), Some(3), None).unwrap();
        assert_eq!(client.resolve_file_download(DebridProviderId::Alldebrid, "ad_tok", &ad_sess.torrent_id, ad_f).unwrap().url, "https://ad-cdn.example/ep3.mp4");

        // PM
        assert!(client.check_account(DebridProviderId::Premiumize, "pm_tok").unwrap().is_premium);
        let pm_c = client.check_cached(DebridProviderId::Premiumize, "pm_tok", &["aa".into(), "bb".into()]).unwrap();
        assert_eq!(pm_c.get("aa"), Some(&true));
        assert_eq!(pm_c.get("bb"), Some(&false));
        let pm_sess = client.add_magnet_and_list_files(DebridProviderId::Premiumize, "pm_tok", "magnet:?xt=urn:btih:3").unwrap();
        let pm_f = select_episode_file(&pm_sess.files, Some(1), Some(2), None).unwrap();
        assert_eq!(client.resolve_file_download(DebridProviderId::Premiumize, "pm_tok", &pm_sess.torrent_id, pm_f).unwrap().url, "https://pm-cdn.example/2");

        // DL — skips sample.mkv even though larger!
        assert!(client.check_account(DebridProviderId::DebridLink, "dl_tok").unwrap().is_premium);
        let dl_sess = client.add_magnet_and_list_files(DebridProviderId::DebridLink, "dl_tok", "magnet:?xt=urn:btih:4").unwrap();
        let dl_f = select_episode_file(&dl_sess.files, Some(1), Some(1), None).unwrap();
        assert_eq!(dl_f.name, "Show.S01E01.mkv");
        assert_eq!(client.resolve_file_download(DebridProviderId::DebridLink, "dl_tok", &dl_sess.torrent_id, dl_f).unwrap().url, "https://dl-cdn.example/1");
        let log = srv.requests.lock().unwrap();
        assert!(log.iter().any(|r| r == "GET /account/infos"));
        assert!(!log.iter().any(|r| r.contains("/v2/user")));
    }

    #[test]
    fn maps_http_400_401_403_404_409_429_500_503_and_timeout_without_leaking_token() {
        let secret = "tok_leak_guard_xyz";
        let statuses = [
            (400u16, "bad_req"),
            (401, "unauth"),
            (403, "forbidden"),
            (404, "not_found"),
            (409, "conflict"),
            (429, "rate_limit"),
            (500, "srv_500"),
            (503, "srv_503"),
        ];
        for (code, tag) in statuses {
            let srv = MockServer::start(move |_, _, _| {
                (code, format!(r#"{{"error":"{tag} tok_leak_guard_xyz"}}"#), 0)
            });
            let client = DebridClient::new(Duration::from_secs(2))
                .unwrap()
                .with_base_override(DebridProviderId::Torbox, &srv.base_url);
            let err = client.check_account(DebridProviderId::Torbox, secret).unwrap_err();
            assert!(!err.to_string().contains(secret), "secret leaked in {err:?}");
            match code {
                400 => assert!(matches!(err, DebridError::BadRequest(_))),
                401 => assert!(matches!(err, DebridError::Unauthorized(_))),
                403 => assert!(matches!(err, DebridError::Forbidden(_))),
                404 => assert!(matches!(err, DebridError::NotFound(_))),
                409 => assert!(matches!(err, DebridError::NotCached(_))),
                429 => assert!(matches!(err, DebridError::RateLimited(_))),
                500 | 503 => assert!(matches!(err, DebridError::ServerError(_))),
                _ => unreachable!(),
            }
        }
        // Real-Debrid error_code 37 (disabled instantAvailability)
        let srv_rd = MockServer::start(|_, _, _| {
            (403, r#"{"error":"disabled_endpoint","error_code":37}"#.into(), 0)
        });
        let c_rd = DebridClient::new(Duration::from_secs(2))
            .unwrap()
            .with_base_override(DebridProviderId::RealDebrid, &srv_rd.base_url);
        assert!(matches!(c_rd.check_account(DebridProviderId::RealDebrid, secret).unwrap_err(), DebridError::UnsupportedOperation(_)));

        // Debrid-Link badToken envelope
        let srv_dl = MockServer::start(|_, _, _| {
            (200, r#"{"success":false,"error":"badToken"}"#.into(), 0)
        });
        let c_dl = DebridClient::new(Duration::from_secs(2))
            .unwrap()
            .with_base_override(DebridProviderId::DebridLink, &srv_dl.base_url);
        assert!(matches!(c_dl.check_account(DebridProviderId::DebridLink, secret).unwrap_err(), DebridError::Unauthorized(_)));

        // Timeout
        let srv_to = MockServer::start(|_, _, _| (200, "{}".into(), 800));
        let c_to = DebridClient::new(Duration::from_millis(150))
            .unwrap()
            .with_base_override(DebridProviderId::Torbox, &srv_to.base_url);
        assert!(matches!(c_to.check_account(DebridProviderId::Torbox, secret).unwrap_err(), DebridError::Timeout(_)));
    }
}
