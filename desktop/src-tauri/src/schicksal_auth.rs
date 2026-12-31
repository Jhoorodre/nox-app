use crate::db::AppDb;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

pub const OFFICIAL_SCHICKSAL_SITE_URL: &str = "https://projectschicksal.org";
pub const OFFICIAL_SCHICKSAL_SOURCE_ID: &str = "4679942111973328872";
pub const OFFICIAL_SCHICKSAL_PKG: &str = "eu.kanade.tachiyomi.extension.pt.projectnox";

const SETTING_SESSION_SECRET: &str = "schicksal.session_secret_json";
const SETTING_PROFILE_META: &str = "schicksal.profile_meta_json";
const SETTING_DEVICE_PENDING: &str = "schicksal.device_auth_pending_secret_json";

pub fn is_schicksal_source(pkg_name: &str, url: &str) -> bool {
    let p = pkg_name.trim().to_ascii_lowercase();
    if p == OFFICIAL_SCHICKSAL_PKG {
        return true;
    }
    let u = url.trim().to_ascii_lowercase();
    u.contains("projectschicksal.org")
}

pub fn schicksal_base_url() -> String {
    if let Ok(over) = std::env::var("NOX_SCHICKSAL_TEST_BASE_URL") {
        let trimmed = over.trim().trim_end_matches('/');
        if !trimmed.is_empty()
            && (trimmed.starts_with("http://127.0.0.1:")
                || trimmed.starts_with("http://localhost:")
                || trimmed.starts_with("https://"))
        {
            return trimmed.to_string();
        }
    }
    OFFICIAL_SCHICKSAL_SITE_URL.to_string()
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SchicksalSessionSecret {
    pub access_token: String,
    pub refresh_token: String,
    pub expires_at_epoch_ms: i64,
    pub scopes: Vec<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SchicksalProfileMeta {
    pub user_id: String,
    pub username: String,
    pub display_name: String,
    pub avatar_url: String,
    pub banner_url: String,
    pub age_status: String,
    pub xp_eligible: bool,
    pub xp_reason: String,
    pub frame_name: String,
    pub frame_color: String,
    pub equipped_title: String,
    pub level: i32,
    pub season_xp: i64,
    pub progress_percent: i32,
    pub unlocked_ach: i32,
    pub total_ach: i32,
    pub rank_position: i32,
    pub last_verified_epoch_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SchicksalDevicePending {
    pub device_code: String,
    pub user_code: String,
    pub code_verifier: String,
    pub verification_url: String,
    pub interval_sec: u64,
    pub expires_at_epoch_ms: i64,
}

fn now_epoch_ms() -> i64 {
    chrono::Utc::now().timestamp_millis()
}

fn base64url_no_pad(bytes: &[u8]) -> String {
    use base64::engine::general_purpose::URL_SAFE_NO_PAD;
    use base64::Engine as _;
    URL_SAFE_NO_PAD.encode(bytes)
}

pub fn generate_pkce_pair() -> (String, String) {
    use rand::RngCore;
    let mut raw = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut raw);
    let verifier = base64url_no_pad(&raw);
    let challenge = base64url_no_pad(&Sha256::digest(verifier.as_bytes()));
    (verifier, challenge)
}

fn parse_expires_ms(expires_at: Option<&str>, expires_in: Option<i64>) -> i64 {
    if let Some(s) = expires_at.filter(|x| !x.trim().is_empty()) {
        if let Ok(dt) = chrono::DateTime::parse_from_rfc3339(s.trim()) {
            return dt.timestamp_millis();
        }
    }
    now_epoch_ms() + expires_in.unwrap_or(3600).max(60) * 1000
}

pub fn load_session_secret(db: &AppDb) -> Option<SchicksalSessionSecret> {
    let raw = db.get_setting(SETTING_SESSION_SECRET).ok().flatten()?;
    let sec: SchicksalSessionSecret = serde_json::from_str(&raw).ok()?;
    if sec.access_token.trim().is_empty() {
        return None;
    }
    Some(sec)
}

pub fn save_session_secret(db: &AppDb, sec: &SchicksalSessionSecret) -> Result<(), String> {
    let raw = serde_json::to_string(sec).map_err(|e| e.to_string())?;
    db.set_setting(SETTING_SESSION_SECRET, &raw)
}

pub fn load_profile_meta(db: &AppDb) -> Option<SchicksalProfileMeta> {
    let raw = db.get_setting(SETTING_PROFILE_META).ok().flatten()?;
    serde_json::from_str(&raw).ok()
}

pub fn save_profile_meta(db: &AppDb, meta: &SchicksalProfileMeta) -> Result<(), String> {
    let raw = serde_json::to_string(meta).map_err(|e| e.to_string())?;
    db.set_setting(SETTING_PROFILE_META, &raw)
}

pub fn clear_local_auth(db: &AppDb) {
    let _ = db.set_setting(SETTING_SESSION_SECRET, "");
    let _ = db.set_setting(SETTING_PROFILE_META, "");
    let _ = db.set_setting(SETTING_DEVICE_PENDING, "");
}

pub fn load_device_pending(db: &AppDb) -> Option<SchicksalDevicePending> {
    let raw = db.get_setting(SETTING_DEVICE_PENDING).ok().flatten()?;
    serde_json::from_str(&raw).ok()
}

pub fn save_device_pending(db: &AppDb, pending: Option<&SchicksalDevicePending>) -> Result<(), String> {
    match pending {
        Some(p) => {
            let raw = serde_json::to_string(p).map_err(|e| e.to_string())?;
            db.set_setting(SETTING_DEVICE_PENDING, &raw)
        }
        None => db.set_setting(SETTING_DEVICE_PENDING, ""),
    }
}

pub fn build_bridge_auth_payload(sec: &SchicksalSessionSecret, meta: &SchicksalProfileMeta) -> Value {
    json!({
        "sourceId": OFFICIAL_SCHICKSAL_SOURCE_ID,
        "baseUrl": schicksal_base_url(),
        "accessToken": sec.access_token,
        "refreshToken": sec.refresh_token,
        "expiresAtEpochMs": sec.expires_at_epoch_ms,
        "protocolVersion": 2,
        "active": true,
        "userId": meta.user_id,
        "username": meta.username,
        "displayName": if meta.display_name.trim().is_empty() { &meta.username } else { &meta.display_name },
        "avatarUrl": meta.avatar_url,
        "bannerUrl": meta.banner_url,
        "ageStatus": meta.age_status,
        "xpEligible": meta.xp_eligible,
        "xpReason": meta.xp_reason,
        "frameName": meta.frame_name,
        "frameColor": meta.frame_color,
        "equippedTitle": meta.equipped_title,
        "level": meta.level,
        "seasonXp": meta.season_xp,
        "progressPercent": meta.progress_percent,
        "unlockedAch": meta.unlocked_ach,
        "totalAch": meta.total_ach,
        "rankPosition": meta.rank_position,
    })
}

fn parse_profile_from_me(body: &Value) -> SchicksalProfileMeta {
    let user = body.get("user").unwrap_or(&Value::Null);
    let prog = body.get("progression").unwrap_or(&Value::Null);
    let ranking = body.get("ranking").unwrap_or(&Value::Null);
    let ach = body.get("achievements").unwrap_or(&Value::Null);
    let caps = body.get("capabilities").unwrap_or(&Value::Null);
    let frame = user.get("avatar_frame").unwrap_or(&Value::Null);
    let s = |v: &Value, k: &str| v.get(k).and_then(|x| x.as_str()).unwrap_or("").to_string();
    let i = |v: &Value, k: &str, d: i64| v.get(k).and_then(|x| x.as_i64()).unwrap_or(d);
    let b = |v: &Value, k: &str| v.get(k).and_then(|x| x.as_bool()).unwrap_or(false);
    let username = s(user, "username");
    let display_name = {
        let d = s(user, "display_name");
        if d.trim().is_empty() { username.clone() } else { d }
    };
    let xp = i(prog, "xp", 0);
    let season_xp = i(prog, "season_xp", xp).max(xp);
    SchicksalProfileMeta {
        user_id: s(user, "id"),
        username,
        display_name,
        avatar_url: s(user, "avatar_url"),
        banner_url: s(user, "banner_url"),
        age_status: {
            let a = s(caps, "age_status");
            if a.is_empty() { "UNKNOWN".to_string() } else { a }
        },
        xp_eligible: b(caps, "xp_eligible"),
        xp_reason: s(caps, "xp_reason"),
        frame_name: s(frame, "name"),
        frame_color: s(frame, "color"),
        equipped_title: {
            let t = s(user, "equipped_title");
            if t.is_empty() { s(prog, "current_title") } else { t }
        },
        level: i(prog, "level", 1) as i32,
        season_xp,
        progress_percent: i(prog, "progress_percent", 0).clamp(0, 100) as i32,
        unlocked_ach: i(ach, "unlocked_count", 0) as i32,
        total_ach: i(ach, "total_active", 0) as i32,
        rank_position: i(ranking, "position", 0) as i32,
        last_verified_epoch_ms: now_epoch_ms(),
    }
}

pub async fn refresh_access_token(
    client: &reqwest::Client,
    base_url: &str,
    refresh_token: &str,
) -> Result<Option<SchicksalSessionSecret>, String> {
    if refresh_token.trim().is_empty() {
        return Ok(None);
    }
    let resp = client
        .post(format!("{base_url}/api/mihon/v1/auth/refresh"))
        .header("Accept", "application/json")
        .json(&json!({ "refresh_token": refresh_token.trim() }))
        .send()
        .await
        .map_err(|e| format!("Falha ao renovar sessão Project Schicksal: {e}"))?;
    if resp.status().as_u16() == 401 || resp.status().as_u16() == 403 {
        return Ok(None);
    }
    if !resp.status().is_success() {
        return Err(format!("Falha ao renovar sessão ({})", resp.status().as_u16()));
    }
    let body: Value = resp.json().await.map_err(|e| e.to_string())?;
    let access = body.get("access_token").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    if body.get("ok").and_then(|v| v.as_bool()) != Some(true) || access.is_empty() {
        return Ok(None);
    }
    let next_refresh = body
        .get("refresh_token")
        .and_then(|v| v.as_str())
        .filter(|s| !s.trim().is_empty())
        .unwrap_or(refresh_token)
        .to_string();
    let scopes = body
        .get("scopes")
        .and_then(|v| v.as_array())
        .map(|arr| arr.iter().filter_map(|x| x.as_str().map(str::to_string)).collect())
        .unwrap_or_default();
    Ok(Some(SchicksalSessionSecret {
        access_token: access,
        refresh_token: next_refresh,
        expires_at_epoch_ms: parse_expires_ms(
            body.get("expires_at").and_then(|v| v.as_str()),
            body.get("expires_in").and_then(|v| v.as_i64()),
        ),
        scopes,
    }))
}

/// Strictly verifies the saved Bearer token against `GET /api/mihon/v1/me` (refreshing once on 401).
/// Never reports connected unless the live API confirms the session.
pub async fn verify_session_live(
    client: &reqwest::Client,
    db: &AppDb,
) -> Result<(SchicksalSessionSecret, SchicksalProfileMeta), String> {
    let base_url = schicksal_base_url();
    let mut sec = load_session_secret(db).ok_or_else(|| "Conta não conectada.".to_string())?;
    let me_url = format!("{base_url}/api/mihon/v1/me");

    let mut resp = client
        .get(&me_url)
        .header("Accept", "application/json")
        .bearer_auth(&sec.access_token)
        .send()
        .await
        .map_err(|e| format!("Falha ao verificar sessão no Project Schicksal: {e}"))?;

    if resp.status().as_u16() == 401 {
        if let Some(refreshed) = refresh_access_token(client, &base_url, &sec.refresh_token).await? {
            sec = refreshed;
            save_session_secret(db, &sec)?;
            resp = client
                .get(&me_url)
                .header("Accept", "application/json")
                .bearer_auth(&sec.access_token)
                .send()
                .await
                .map_err(|e| format!("Falha ao verificar sessão renovada: {e}"))?;
        } else {
            clear_local_auth(db);
            return Err("Sessão expirada ou revogada. Faça login novamente.".into());
        }
    }

    if resp.status().as_u16() == 401 {
        clear_local_auth(db);
        return Err("Sessão expirada ou revogada. Faça login novamente.".into());
    }
    if !resp.status().is_success() {
        return Err(format!(
            "Não foi possível confirmar a sessão no servidor (HTTP {}).",
            resp.status().as_u16()
        ));
    }
    let body: Value = resp.json().await.map_err(|e| format!("Resposta inválida de /me: {e}"))?;
    if body.get("ok").and_then(|v| v.as_bool()) == Some(false) {
        return Err(
            body.get("error")
                .and_then(|v| v.as_str())
                .unwrap_or("Sessão inválida.")
                .to_string(),
        );
    }
    let meta = parse_profile_from_me(&body);
    save_profile_meta(db, &meta)?;
    Ok((sec, meta))
}

pub async fn login_with_credentials(
    client: &reqwest::Client,
    db: &AppDb,
    identifier: &str,
    password: &str,
    totp_code: Option<&str>,
) -> Result<Value, String> {
    let clean_id = identifier.trim();
    if clean_id.is_empty() {
        return Err("Informe seu e-mail ou @usuário.".into());
    }
    if password.is_empty() {
        return Err("Informe sua senha.".into());
    }
    let base_url = schicksal_base_url();
    let device_name = format!("Project Nox Desktop ({})", std::env::consts::OS);
    let mut payload = json!({
        "identifier": clean_id,
        "password": password,
        "device_name": device_name,
        "client_kind": "nox_app",
    });
    if let Some(code) = totp_code.map(str::trim).filter(|s| !s.is_empty()) {
        payload["totp_code"] = json!(code);
    }
    let resp = client
        .post(format!("{base_url}/api/mihon/v1/auth/login"))
        .header("Accept", "application/json")
        .json(&payload)
        .send()
        .await
        .map_err(|e| format!("Falha de conexão com o Project Schicksal: {e}"))?;
    let status = resp.status().as_u16();
    let body: Value = resp.json().await.unwrap_or_else(|_| json!({}));
    if body.get("requires_2fa").and_then(|v| v.as_bool()) == Some(true) {
        return Ok(json!({
            "ok": false,
            "requires2fa": true,
            "message": body.get("message").and_then(|v| v.as_str()).unwrap_or("Conta com 2FA ativo. Informe o código de verificação."),
        }));
    }
    let access = body.get("access_token").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    if body.get("ok").and_then(|v| v.as_bool()) == Some(true) && !access.is_empty() {
        let sec = SchicksalSessionSecret {
            access_token: access,
            refresh_token: body.get("refresh_token").and_then(|v| v.as_str()).unwrap_or("").to_string(),
            expires_at_epoch_ms: parse_expires_ms(
                body.get("expires_at").and_then(|v| v.as_str()),
                body.get("expires_in").and_then(|v| v.as_i64()),
            ),
            scopes: body
                .get("scopes")
                .and_then(|v| v.as_array())
                .map(|arr| arr.iter().filter_map(|x| x.as_str().map(str::to_string)).collect())
                .unwrap_or_default(),
        };
        save_session_secret(db, &sec)?;
        let (_sec, meta) = verify_session_live(client, db).await?;
        return Ok(json!({
            "ok": true,
            "connected": true,
            "profile": meta,
        }));
    }
    let msg = body
        .get("message")
        .and_then(|v| v.as_str())
        .filter(|s| !s.trim().is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| match status {
            401 => "E-mail/usuário ou senha incorretos.".into(),
            403 => "Sua conta está temporariamente impedida de entrar.".into(),
            429 => "Muitas tentativas seguidas. Aguarde alguns instantes e tente novamente.".into(),
            _ => format!("Não foi possível entrar na sua conta (HTTP {status})."),
        });
    Err(msg)
}

pub async fn start_device_auth(client: &reqwest::Client, db: &AppDb) -> Result<Value, String> {
    let base_url = schicksal_base_url();
    let (verifier, challenge) = generate_pkce_pair();
    let device_name = format!("Project Nox Desktop ({})", std::env::consts::OS);
    let payload = json!({
        "code_challenge": challenge,
        "code_challenge_method": "S256",
        "device_name": device_name,
        "client_kind": "nox_app",
        "scopes": ["catalog:read", "profile:read", "progress:sync", "library:sync", "adult:check", "xp:claim"],
    });
    let resp = client
        .post(format!("{base_url}/api/mihon/v1/auth/device"))
        .header("Accept", "application/json")
        .json(&payload)
        .send()
        .await
        .map_err(|e| format!("Falha ao iniciar aprovação pelo site: {e}"))?;
    let status = resp.status().as_u16();
    let is_ok = resp.status().is_success();
    let body: Value = resp.json().await.unwrap_or_else(|_| json!({}));
    if !is_ok {
        return Err(format!("Erro ao iniciar login pelo site (HTTP {status})."));
    }
    let device_code = body.get("device_code").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    let user_code = body.get("user_code").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    if device_code.is_empty() || user_code.is_empty() {
        return Err(
            body.get("error")
                .and_then(|v| v.as_str())
                .unwrap_or("Resposta inválida do servidor.")
                .to_string(),
        );
    }
    let verification_url = body
        .get("verification_uri_complete")
        .and_then(|v| v.as_str())
        .filter(|s| !s.trim().is_empty())
        .or_else(|| body.get("verification_uri").and_then(|v| v.as_str()))
        .unwrap_or(OFFICIAL_SCHICKSAL_SITE_URL)
        .to_string();
    let interval_sec = body.get("interval").and_then(|v| v.as_u64()).unwrap_or(3).clamp(2, 10);
    let expires_in = body.get("expires_in").and_then(|v| v.as_i64()).unwrap_or(600).clamp(60, 900);
    let pending = SchicksalDevicePending {
        device_code,
        user_code: user_code.clone(),
        code_verifier: verifier,
        verification_url: verification_url.clone(),
        interval_sec,
        expires_at_epoch_ms: now_epoch_ms() + expires_in * 1000,
    };
    save_device_pending(db, Some(&pending))?;
    Ok(json!({
        "ok": true,
        "userCode": user_code,
        "verificationUrl": verification_url,
        "intervalSec": interval_sec,
        "expiresAtEpochMs": pending.expires_at_epoch_ms,
    }))
}

pub async fn poll_device_auth(client: &reqwest::Client, db: &AppDb) -> Result<Value, String> {
    let Some(pending) = load_device_pending(db) else {
        return Ok(json!({ "status": "idle" }));
    };
    if now_epoch_ms() >= pending.expires_at_epoch_ms {
        let _ = save_device_pending(db, None);
        return Ok(json!({ "status": "expired", "message": "Código expirado. Gere um novo." }));
    }
    let base_url = schicksal_base_url();
    let payload = json!({
        "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
        "device_code": pending.device_code,
        "code_verifier": pending.code_verifier,
    });
    let resp = client
        .post(format!("{base_url}/api/mihon/v1/auth/token"))
        .header("Accept", "application/json")
        .json(&payload)
        .send()
        .await
        .map_err(|e| format!("Falha ao consultar aprovação: {e}"))?;
    let body: Value = resp.json().await.unwrap_or_else(|_| json!({}));
    let access = body.get("access_token").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
    if body.get("ok").and_then(|v| v.as_bool()) == Some(true) && !access.is_empty() {
        let sec = SchicksalSessionSecret {
            access_token: access,
            refresh_token: body.get("refresh_token").and_then(|v| v.as_str()).unwrap_or("").to_string(),
            expires_at_epoch_ms: parse_expires_ms(
                body.get("expires_at").and_then(|v| v.as_str()),
                body.get("expires_in").and_then(|v| v.as_i64()),
            ),
            scopes: body
                .get("scopes")
                .and_then(|v| v.as_array())
                .map(|arr| arr.iter().filter_map(|x| x.as_str().map(str::to_string)).collect())
                .unwrap_or_default(),
        };
        save_session_secret(db, &sec)?;
        let _ = save_device_pending(db, None);
        let (_s, meta) = verify_session_live(client, db).await?;
        return Ok(json!({ "status": "authorized", "connected": true, "profile": meta }));
    }
    match body.get("error").and_then(|v| v.as_str()).unwrap_or("") {
        "authorization_pending" | "slow_down" => Ok(json!({ "status": "pending", "userCode": pending.user_code })),
        "access_denied" => {
            let _ = save_device_pending(db, None);
            Ok(json!({ "status": "denied", "message": "Autorização recusada no site." }))
        }
        "expired_token" => {
            let _ = save_device_pending(db, None);
            Ok(json!({ "status": "expired", "message": "Código expirado. Gere um novo." }))
        }
        other => {
            let _ = save_device_pending(db, None);
            let msg = body.get("message").and_then(|v| v.as_str()).unwrap_or(other);
            Ok(json!({ "status": "error", "message": if msg.is_empty() { "Falha ao concluir autorização." } else { msg } }))
        }
    }
}

pub async fn revoke_and_logout(client: &reqwest::Client, db: &AppDb) {
    if let Some(sec) = load_session_secret(db) {
        let base_url = schicksal_base_url();
        let _ = client
            .post(format!("{base_url}/api/mihon/v1/auth/revoke"))
            .header("Accept", "application/json")
            .bearer_auth(&sec.access_token)
            .json(&json!({ "refresh_token": sec.refresh_token }))
            .send()
            .await;
    }
    clear_local_auth(db);
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;

    async fn spawn_mock_schicksal() -> (String, tokio::task::JoinHandle<()>) {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let base = format!("http://127.0.0.1:{}", addr.port());
        let handle = tokio::spawn(async move {
            let mut poll_count = 0usize;
            let mut token_version = 1usize;
            loop {
                let Ok((mut sock, _)) = listener.accept().await else { break };
                let mut buf = vec![0u8; 8192];
                let Ok(n) = sock.read(&mut buf).await else { continue };
                if n == 0 { continue; }
                let req = String::from_utf8_lossy(&buf[..n]).to_string();
                let first_line = req.lines().next().unwrap_or("");
                let (status, body) = if first_line.starts_with("POST /api/mihon/v1/auth/login") {
                    if req.contains("\"totp_code\"") || !req.contains("twofa@example.com") {
                        (200, json!({ "ok": true, "access_token": "tok_login_v1", "refresh_token": "ref_v1", "expires_in": 3600 }).to_string())
                    } else {
                        (200, json!({ "ok": false, "requires_2fa": true, "message": "2FA required" }).to_string())
                    }
                } else if first_line.starts_with("POST /api/mihon/v1/auth/device") {
                    (200, json!({ "device_code": "dc_123", "user_code": "NOX-777", "verification_uri_complete": "https://projectschicksal.org/device?code=NOX-777", "interval": 2, "expires_in": 300 }).to_string())
                } else if first_line.starts_with("POST /api/mihon/v1/auth/token") {
                    poll_count += 1;
                    if poll_count == 1 {
                        (400, json!({ "ok": false, "error": "authorization_pending" }).to_string())
                    } else {
                        (200, json!({ "ok": true, "access_token": "tok_dev_v1", "refresh_token": "ref_dev_v1", "expires_in": 3600 }).to_string())
                    }
                } else if first_line.starts_with("POST /api/mihon/v1/auth/refresh") {
                    if req.contains("ref_expired") {
                        (401, json!({ "ok": false, "error": "invalid_refresh" }).to_string())
                    } else {
                        token_version += 1;
                        (200, json!({ "ok": true, "access_token": format!("tok_v{token_version}"), "refresh_token": format!("ref_v{token_version}"), "expires_in": 3600 }).to_string())
                    }
                } else if first_line.starts_with("GET /api/mihon/v1/me") {
                    if req.contains("Bearer tok_stale") || req.contains("Bearer tok_revoked") {
                        (401, json!({ "ok": false, "error": "unauthorized" }).to_string())
                    } else if req.contains("Bearer ") {
                        (200, json!({
                            "ok": true,
                            "user": { "id": "u-42", "username": "nox_tester", "display_name": "Nox Tester", "avatar_url": "https://projectschicksal.org/a.png" },
                            "progression": { "level": 7, "xp": 900, "season_xp": 900, "progress_percent": 65, "current_title": "Leitor" },
                            "ranking": { "position": 12 },
                            "achievements": { "unlocked_count": 10, "total_active": 50 },
                            "capabilities": { "age_status": "ADULT", "xp_eligible": true, "xp_reason": "" }
                        }).to_string())
                    } else {
                        (401, json!({ "ok": false, "error": "missing_bearer" }).to_string())
                    }
                } else if first_line.starts_with("POST /api/mihon/v1/auth/revoke") {
                    (200, json!({ "ok": true }).to_string())
                } else {
                    (404, "{}".to_string())
                };
                let resp = format!("HTTP/1.1 {status} OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len());
                let _ = sock.write_all(resp.as_bytes()).await;
            }
        });
        (base, handle)
    }

    #[tokio::test]
    async fn schicksal_auth_login_2fa_device_refresh_and_secret_protection() {
        let (base, _srv) = spawn_mock_schicksal().await;
        std::env::set_var("NOX_SCHICKSAL_TEST_BASE_URL", &base);
        let dir = std::env::temp_dir().join(format!("nox_r16_schicksal_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let db = AppDb::open(&dir.join("test.db")).unwrap();
        let client = reqwest::Client::new();

        // Secret keys MUST be blocked from backup export & Nox Sync!
        assert!(AppDb::is_secret_setting_key(SETTING_SESSION_SECRET));
        assert!(AppDb::is_secret_setting_key(SETTING_DEVICE_PENDING));
        assert!(AppDb::is_secret_setting_key("discord.oauthToken"));

        // Unauthenticated fails honestly
        assert!(verify_session_live(&client, &db).await.is_err());

        // 2FA challenge then success
        let r2 = login_with_credentials(&client, &db, "twofa@example.com", "pw", None).await.unwrap();
        assert_eq!(r2["requires2fa"], true);
        let ok = login_with_credentials(&client, &db, "twofa@example.com", "pw", Some("123456")).await.unwrap();
        assert_eq!(ok["connected"], true);
        assert_eq!(ok["profile"]["username"], "nox_tester");

        // Stale token refreshes seamlessly via /auth/refresh
        save_session_secret(&db, &SchicksalSessionSecret {
            access_token: "tok_stale".into(),
            refresh_token: "ref_valid".into(),
            expires_at_epoch_ms: 0,
            scopes: vec![],
        }).unwrap();
        let (sec2, meta2) = verify_session_live(&client, &db).await.unwrap();
        assert!(sec2.access_token.starts_with("tok_v"));
        assert_eq!(meta2.level, 7);

        // Revoked refresh token clears local auth & returns Err (never fake "Conta conectada")
        save_session_secret(&db, &SchicksalSessionSecret {
            access_token: "tok_revoked".into(),
            refresh_token: "ref_expired".into(),
            expires_at_epoch_ms: 0,
            scopes: vec![],
        }).unwrap();
        assert!(verify_session_live(&client, &db).await.is_err());
        assert!(load_session_secret(&db).is_none());

        // Device Auth PKCE S256 flow: pending -> authorized
        let d0 = start_device_auth(&client, &db).await.unwrap();
        assert_eq!(d0["userCode"], "NOX-777");
        let p1 = poll_device_auth(&client, &db).await.unwrap();
        assert_eq!(p1["status"], "pending");
        let p2 = poll_device_auth(&client, &db).await.unwrap();
        assert_eq!(p2["status"], "authorized");
        assert_eq!(p2["profile"]["userId"], "u-42");

        // Backup payload MUST exclude Schicksal tokens!
        let bak = db.export_backup_payload().unwrap();
        let settings_obj = bak["settings"].as_object().unwrap();
        assert!(!settings_obj.contains_key(SETTING_SESSION_SECRET));
        assert!(!settings_obj.contains_key(SETTING_DEVICE_PENDING));

        revoke_and_logout(&client, &db).await;
        assert!(load_session_secret(&db).is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
