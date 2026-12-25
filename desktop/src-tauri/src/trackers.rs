//! Official Android Tracker Catalog (15 trackers from `TrackerManager.kt`) +
//! real browser loopback OAuth (AniList implicit `#access_token`, MAL plain PKCE),
//! Kitsu/MangaUpdates credential login, encrypted local vault storage, and live
//! AniList GraphQL (`Viewer`, search, progress update).

use crate::integrations::{load_local_secret, save_local_secret};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::path::Path;
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;

const ANILIST_CLIENT_ID: &str = "16329";
const MAL_CLIENT_ID: &str = "c46c9e24640a64dad5be5ca7a1a53a0f";
const KITSU_CLIENT_ID: &str = "dd031b32d2f56c990b1425efe6c42ad847e7fe3ab46bf1299f05ecd856bdb7dd";
const ANILIST_GRAPHQL_URL: &str = "https://graphql.anilist.co/";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackerCatalogItem {
    pub id: String,
    pub name: String,
    pub desc: String,
    pub media_types: Vec<String>,
    pub auth_kind: String, // "oauth_implicit" | "oauth_pkce" | "credentials" | "webview" | "enhanced"
    pub oauth_hint: String,
}

pub fn tracker_catalog() -> Vec<TrackerCatalogItem> {
    vec![
        TrackerCatalogItem { id: "mal".into(), name: "MyAnimeList".into(), desc: "Mangá e Anime".into(), media_types: vec!["manga".into(), "anime".into()], auth_kind: "oauth_pkce".into(), oauth_hint: "Login pelo navegador (PKCE)".into() },
        TrackerCatalogItem { id: "anilist".into(), name: "AniList".into(), desc: "Mangá, Anime e Light Novel".into(), media_types: vec!["manga".into(), "anime".into(), "novel".into()], auth_kind: "oauth_implicit".into(), oauth_hint: "Login oficial pelo navegador (OAuth2)".into() },
        TrackerCatalogItem { id: "kitsu".into(), name: "Kitsu".into(), desc: "Mangá e Anime".into(), media_types: vec!["manga".into(), "anime".into()], auth_kind: "credentials".into(), oauth_hint: "E-mail e senha (OAuth2)".into() },
        TrackerCatalogItem { id: "mangaupdates".into(), name: "MangaUpdates".into(), desc: "Mangá".into(), media_types: vec!["manga".into()], auth_kind: "credentials".into(), oauth_hint: "Usuário e senha".into() },
        TrackerCatalogItem { id: "shikimori".into(), name: "Shikimori".into(), desc: "Mangá e Anime".into(), media_types: vec!["manga".into(), "anime".into()], auth_kind: "oauth_pkce".into(), oauth_hint: "Token ou OAuth2".into() },
        TrackerCatalogItem { id: "bangumi".into(), name: "Bangumi".into(), desc: "Mangá e Anime".into(), media_types: vec!["manga".into(), "anime".into()], auth_kind: "oauth_pkce".into(), oauth_hint: "Token ou OAuth2".into() },
        TrackerCatalogItem { id: "comick".into(), name: "ComicK".into(), desc: "Mangá".into(), media_types: vec!["manga".into()], auth_kind: "oauth_pkce".into(), oauth_hint: "Token ou OAuth2".into() },
        TrackerCatalogItem { id: "mangabaka".into(), name: "MangaBaka".into(), desc: "Mangá".into(), media_types: vec!["manga".into()], auth_kind: "oauth_pkce".into(), oauth_hint: "Token ou OAuth2".into() },
        TrackerCatalogItem { id: "hikka".into(), name: "Hikka".into(), desc: "Mangá e Anime".into(), media_types: vec!["manga".into(), "anime".into()], auth_kind: "oauth_pkce".into(), oauth_hint: "Token ou OAuth2".into() },
        TrackerCatalogItem { id: "ranobedb".into(), name: "RanobeDB".into(), desc: "Light Novels".into(), media_types: vec!["novel".into()], auth_kind: "webview".into(), oauth_hint: "Token ou sessão".into() },
        TrackerCatalogItem { id: "novellist".into(), name: "NovelList".into(), desc: "Light Novels".into(), media_types: vec!["novel".into()], auth_kind: "webview".into(), oauth_hint: "Token ou sessão".into() },
        TrackerCatalogItem { id: "novelupdates".into(), name: "NovelUpdates".into(), desc: "Light Novels".into(), media_types: vec!["novel".into()], auth_kind: "webview".into(), oauth_hint: "Sessão ou cookie".into() },
        TrackerCatalogItem { id: "komga".into(), name: "Komga".into(), desc: "Servidor próprio (Enhanced)".into(), media_types: vec!["manga".into()], auth_kind: "enhanced".into(), oauth_hint: "URL e credenciais".into() },
        TrackerCatalogItem { id: "kavita".into(), name: "Kavita".into(), desc: "Servidor próprio (Enhanced)".into(), media_types: vec!["manga".into(), "novel".into()], auth_kind: "enhanced".into(), oauth_hint: "URL e API key".into() },
        TrackerCatalogItem { id: "suwayomi".into(), name: "Suwayomi".into(), desc: "Servidor próprio (Enhanced)".into(), media_types: vec!["manga".into()], auth_kind: "enhanced".into(), oauth_hint: "URL local".into() },
    ]
}

fn secret_key(service_id: &str) -> String {
    format!("tracker_{}_token", service_id.trim().to_ascii_lowercase())
}

fn http_client() -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .timeout(Duration::from_secs(15))
        .user_agent("ProjectNox-Desktop/0.4.1")
        .build()
        .map_err(|e| e.to_string())
}

fn generate_pkce_verifier() -> String {
    use rand::RngCore;
    let mut bytes = [0u8; 48];
    rand::rngs::OsRng.fill_bytes(&mut bytes);
    hex::encode(bytes)
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct OAuthStartResult {
    pub service_id: String,
    pub authorize_url: String,
    pub callback_url: String,
    pub browser_opened: bool,
    pub instructions: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackerAuthResult {
    pub service_id: String,
    pub service_name: String,
    pub username: String,
    pub user_id: String,
    pub verified: bool,
}

fn open_system_browser(url: &str) -> bool {
    #[cfg(target_os = "linux")]
    {
        return std::process::Command::new("xdg-open").arg(url).spawn().is_ok();
    }
    #[cfg(target_os = "windows")]
    {
        return std::process::Command::new("rundll32")
            .args(["url.dll,FileProtocolHandler", url])
            .spawn()
            .is_ok();
    }
    #[cfg(target_os = "macos")]
    {
        return std::process::Command::new("open").arg(url).spawn().is_ok();
    }
    #[allow(unreachable_code)]
    false
}

/// Verifies an AniList OAuth2 Bearer token via real GraphQL `Viewer { id name }` query.
pub async fn verify_anilist_token(token: &str) -> Result<(String, String), String> {
    let client = http_client()?;
    let resp = client
        .post(ANILIST_GRAPHQL_URL)
        .bearer_auth(token.trim())
        .json(&json!({ "query": "query { Viewer { id name } }" }))
        .send()
        .await
        .map_err(|e| format!("Falha conectando ao AniList: {e}"))?;
    let status = resp.status();
    let body: Value = resp.json().await.map_err(|e| format!("Resposta inválida do AniList: {e}"))?;
    if !status.is_success() || body.get("errors").is_some() {
        return Err(format!("AniList recusou o token (HTTP {status})."));
    }
    let viewer = body
        .pointer("/data/Viewer")
        .ok_or_else(|| "AniList não retornou dados do perfil Viewer.".to_string())?;
    let id = viewer.get("id").map(|v| v.to_string()).unwrap_or_default();
    let name = viewer
        .get("name")
        .and_then(|v| v.as_str())
        .unwrap_or("AniList User")
        .to_string();
    Ok((id, name))
}

/// Extracts `access_token` from either a raw token string or a full redirect URL (`#access_token=...`).
pub fn extract_token_from_input(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    if let Some(pos) = trimmed.find("access_token=") {
        let rest = &trimmed[pos + "access_token=".len()..];
        let tok = rest.split('&').next().unwrap_or(rest).trim();
        if !tok.is_empty() {
            return Some(tok.to_string());
        }
    }
    if !trimmed.contains(' ') && trimmed.len() >= 16 {
        return Some(trimmed.to_string());
    }
    None
}

/// Starts local loopback callback server + opens system browser for AniList / MAL OAuth.
/// Returns immediately with the `authorize_url` & `callback_url` while background task awaits callback
/// and persists the verified token into the encrypted vault + SQLite.
pub async fn start_browser_oauth(
    service_id: &str,
    vault_dir: std::path::PathBuf,
    on_verified: impl FnOnce(TrackerAuthResult) + Send + 'static,
) -> Result<OAuthStartResult, String> {
    let sid = service_id.trim().to_ascii_lowercase();
    let listener = TcpListener::bind("127.0.0.1:43821")
        .await
        .or_else(|_| Err(()));
    let listener = match listener {
        Ok(l) => l,
        Err(_) => TcpListener::bind("127.0.0.1:0")
            .await
            .map_err(|e| format!("Não foi possível abrir porta loopback local: {e}"))?,
    };
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let callback_url = format!("http://127.0.0.1:{port}/callback");

    let (auth_url, verifier, instructions) = match sid.as_str() {
        "anilist" => (
            format!("https://anilist.co/api/v2/oauth/authorize?client_id={ANILIST_CLIENT_ID}&response_type=token"),
            String::new(),
            "Autorize no navegador. Se o AniList redirecionar para um link `nox://` ou `mihon://`, cole a URL ou o token no campo abaixo.".to_string(),
        ),
        "mal" => {
            let v = generate_pkce_verifier();
            let u = format!(
                "https://myanimelist.net/v1/oauth2/authorize?response_type=code&client_id={MAL_CLIENT_ID}&code_challenge={v}&code_challenge_method=plain&redirect_uri={}",
                url::form_urlencoded::byte_serialize(callback_url.as_bytes()).collect::<String>()
            );
            (
                u,
                v,
                "Autorize no navegador. O MyAnimeList enviará o código automaticamente para o Project Nox.".to_string(),
            )
        }
        _ => return Err(format!("OAuth pelo navegador ainda não configurado para '{sid}'. Use login/token.")),
    };

    let browser_opened = open_system_browser(&auth_url);
    let sid_bg = sid.clone();
    let cb_bg = callback_url.clone();

    tokio::spawn(async move {
        let deadline = tokio::time::Instant::now() + Duration::from_secs(180);
        loop {
            let accept_res = tokio::time::timeout_at(deadline, listener.accept()).await;
            let Ok(Ok((mut sock, _))) = accept_res else { break };
            let mut buf = vec![0u8; 8192];
            let n = match sock.read(&mut buf).await {
                Ok(n) if n > 0 => n,
                _ => continue,
            };
            let req = String::from_utf8_lossy(&buf[..n]).into_owned();
            let first_line = req.lines().next().unwrap_or("");
            let mut parts = first_line.split_whitespace();
            let method = parts.next().unwrap_or("GET");
            let path = parts.next().unwrap_or("/");

            if method == "GET" && path.starts_with("/callback") {
                if let Some(code_idx) = path.find("code=") {
                    let rest = &path[code_idx + 5..];
                    let code = rest.split('&').next().unwrap_or(rest);
                    if sid_bg == "mal" && !code.is_empty() {
                        if let Ok(auth) = exchange_mal_code(code, &verifier, &cb_bg).await {
                            let _ = save_local_secret(&vault_dir, &secret_key("mal"), &auth.user_id);
                            on_verified(auth);
                            let html = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><body style='background:#090610;color:#fff;font-family:sans-serif;text-align:center;padding:48px'><h2>MyAnimeList conectado ao Project Nox!</h2><p>Você já pode fechar esta aba.</p></body></html>";
                            let _ = sock.write_all(html.as_bytes()).await;
                            break;
                        }
                    }
                }
                // Serve tiny fragment-capturing page for implicit OAuth (#access_token=...)
                let html = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n<html><body style='background:#090610;color:#fff;font-family:sans-serif;text-align:center;padding:48px'><h2 id='st'>Finalizando conexão com o Project Nox...</h2><script>const h=new URLSearchParams(location.hash.slice(1));const tok=h.get('access_token');if(tok){fetch('/callback-token',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({token:tok})}).then(r=>{document.getElementById('st').textContent=r.ok?'Conectado ao Project Nox! Você pode fechar esta aba.':'Falha verificando token.';});}else{document.getElementById('st').textContent='Token não encontrado na URL.';}</script></body></html>";
                let _ = sock.write_all(html.as_bytes()).await;
            } else if method == "POST" && path == "/callback-token" {
                let body_str = req.split("\r\n\r\n").nth(1).unwrap_or("");
                let parsed: Value = serde_json::from_str(body_str).unwrap_or(Value::Null);
                let tok = parsed.get("token").and_then(|v| v.as_str()).unwrap_or("");
                if !tok.is_empty() && sid_bg == "anilist" {
                    match verify_anilist_token(tok).await {
                        Ok((uid, uname)) => {
                            let _ = save_local_secret(&vault_dir, &secret_key("anilist"), tok);
                            on_verified(TrackerAuthResult {
                                service_id: "anilist".into(),
                                service_name: "AniList".into(),
                                username: uname,
                                user_id: uid,
                                verified: true,
                            });
                            let _ = sock.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok").await;
                            break;
                        }
                        Err(_) => {
                            let _ = sock.write_all(b"HTTP/1.1 401 Unauthorized\r\nContent-Length: 3\r\nConnection: close\r\n\r\nerr").await;
                        }
                    }
                } else {
                    let _ = sock.write_all(b"HTTP/1.1 400 Bad Request\r\nContent-Length: 3\r\nConnection: close\r\n\r\nbad").await;
                }
            } else {
                let _ = sock.write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").await;
            }
        }
    });

    Ok(OAuthStartResult {
        service_id: sid,
        authorize_url: auth_url,
        callback_url,
        browser_opened,
        instructions,
    })
}

async fn exchange_mal_code(code: &str, verifier: &str, redirect_uri: &str) -> Result<TrackerAuthResult, String> {
    let client = http_client()?;
    let resp = client
        .post("https://myanimelist.net/v1/oauth2/token")
        .form(&[
            ("client_id", MAL_CLIENT_ID),
            ("grant_type", "authorization_code"),
            ("code", code),
            ("code_verifier", verifier),
            ("redirect_uri", redirect_uri),
        ])
        .send()
        .await
        .map_err(|e| format!("Falha trocando código MAL: {e}"))?;
    let val: Value = resp.json().await.map_err(|e| e.to_string())?;
    let access_token = val
        .get("access_token")
        .and_then(|v| v.as_str())
        .ok_or_else(|| "MyAnimeList não retornou access_token.".to_string())?;
    let me_resp = client
        .get("https://api.myanimelist.net/v2/users/@me")
        .bearer_auth(access_token)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    let me: Value = me_resp.json().await.map_err(|e| e.to_string())?;
    let uname = me.get("name").and_then(|v| v.as_str()).unwrap_or("MAL User").to_string();
    Ok(TrackerAuthResult {
        service_id: "mal".into(),
        service_name: "MyAnimeList".into(),
        username: uname,
        user_id: access_token.to_string(),
        verified: true,
    })
}

/// Real credential-based login for Kitsu (OAuth2 password grant) & MangaUpdates (PUT session).
pub async fn login_credentials(
    service_id: &str,
    username: &str,
    password: &str,
    vault_dir: &Path,
) -> Result<TrackerAuthResult, String> {
    let sid = service_id.trim().to_ascii_lowercase();
    let client = http_client()?;
    match sid.as_str() {
        "kitsu" => {
            let resp = client
                .post("https://kitsu.io/api/oauth/token")
                .form(&[
                    ("grant_type", "password"),
                    ("client_id", KITSU_CLIENT_ID),
                    ("username", username.trim()),
                    ("password", password),
                ])
                .send()
                .await
                .map_err(|e| format!("Falha conectando ao Kitsu: {e}"))?;
            if !resp.status().is_success() {
                return Err(format!("Kitsu recusou credenciais (HTTP {}).", resp.status()));
            }
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let tok = val
                .get("access_token")
                .and_then(|v| v.as_str())
                .ok_or_else(|| "Kitsu não retornou access_token.".to_string())?;
            save_local_secret(vault_dir, &secret_key("kitsu"), tok)?;
            Ok(TrackerAuthResult {
                service_id: "kitsu".into(),
                service_name: "Kitsu".into(),
                username: username.trim().to_string(),
                user_id: String::new(),
                verified: true,
            })
        }
        "mangaupdates" => {
            let resp = client
                .put("https://api.mangaupdates.com/v1/account/login")
                .json(&json!({ "username": username.trim(), "password": password }))
                .send()
                .await
                .map_err(|e| format!("Falha conectando ao MangaUpdates: {e}"))?;
            if !resp.status().is_success() {
                return Err(format!("MangaUpdates recusou credenciais (HTTP {}).", resp.status()));
            }
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let tok = val
                .pointer("/context/session_token")
                .and_then(|v| v.as_str())
                .ok_or_else(|| "MangaUpdates não retornou session_token.".to_string())?;
            save_local_secret(vault_dir, &secret_key("mangaupdates"), tok)?;
            Ok(TrackerAuthResult {
                service_id: "mangaupdates".into(),
                service_name: "MangaUpdates".into(),
                username: username.trim().to_string(),
                user_id: val.pointer("/context/uid").map(|v| v.to_string()).unwrap_or_default(),
                verified: true,
            })
        }
        _ => Err(format!("Login por usuário/senha não suportado para '{sid}'.")),
    }
}

pub async fn complete_token_login(
    service_id: &str,
    service_name: &str,
    raw_input: &str,
    username_hint: &str,
    vault_dir: &Path,
) -> Result<TrackerAuthResult, String> {
    let sid = service_id.trim().to_ascii_lowercase();
    let token = extract_token_from_input(raw_input)
        .ok_or_else(|| "Cole a URL completa de retorno ou o token OAuth válido.".to_string())?;
    if sid == "anilist" {
        let (uid, uname) = verify_anilist_token(&token).await?;
        save_local_secret(vault_dir, &secret_key("anilist"), &token)?;
        return Ok(TrackerAuthResult {
            service_id: "anilist".into(),
            service_name: "AniList".into(),
            username: uname,
            user_id: uid,
            verified: true,
        });
    }
    save_local_secret(vault_dir, &secret_key(&sid), &token)?;
    Ok(TrackerAuthResult {
        service_id: sid,
        service_name: service_name.to_string(),
        username: username_hint.trim().to_string(),
        user_id: String::new(),
        verified: false,
    })
}

pub async fn anilist_search_media(query: &str, media_type: &str, vault_dir: &Path) -> Result<Value, String> {
    let gql_type = match media_type.to_ascii_lowercase().as_str() {
        "anime" => "ANIME",
        _ => "MANGA",
    };
    let token = load_local_secret(vault_dir, &secret_key("anilist")).ok().flatten();
    let client = http_client()?;
    let mut req = client.post(ANILIST_GRAPHQL_URL).json(&json!({
        "query": "query ($q: String, $t: MediaType) { Page(perPage: 10) { media(search: $q, type: $t) { id title { romaji english native } coverImage { large } status episodes chapters averageScore } } }",
        "variables": { "q": query, "t": gql_type }
    }));
    if let Some(tok) = token.filter(|t| !t.trim().is_empty()) {
        req = req.bearer_auth(tok);
    }
    let resp = req.send().await.map_err(|e| format!("Falha buscando no AniList: {e}"))?;
    let val: Value = resp.json().await.map_err(|e| e.to_string())?;
    Ok(val.pointer("/data/Page/media").cloned().unwrap_or_else(|| json!([])))
}

pub async fn anilist_update_progress(
    media_id: i64,
    status: &str,
    progress: i64,
    score_raw: Option<f64>,
    vault_dir: &Path,
) -> Result<Value, String> {
    let token = load_local_secret(vault_dir, &secret_key("anilist"))?
        .filter(|t| !t.trim().is_empty())
        .ok_or_else(|| "AniList não autenticado. Conecte sua conta pelo navegador primeiro.".to_string())?;
    let gql_status = match status.to_ascii_lowercase().as_str() {
        "completed" => "COMPLETED",
        "paused" | "on_hold" => "PAUSED",
        "dropped" => "DROPPED",
        "planning" | "plan_to_read" => "PLANNING",
        "repeating" => "REPEATING",
        _ => "CURRENT",
    };
    let client = http_client()?;
    let resp = client
        .post(ANILIST_GRAPHQL_URL)
        .bearer_auth(token)
        .json(&json!({
            "query": "mutation ($mediaId: Int!, $status: MediaListStatus, $progress: Int, $score: Float) { SaveMediaListEntry(mediaId: $mediaId, status: $status, progress: $progress, score: $score) { id status progress score } }",
            "variables": {
                "mediaId": media_id,
                "status": gql_status,
                "progress": progress,
                "score": score_raw,
            }
        }))
        .send()
        .await
        .map_err(|e| format!("Falha atualizando progresso no AniList: {e}"))?;
    let status_code = resp.status();
    let val: Value = resp.json().await.map_err(|e| e.to_string())?;
    if !status_code.is_success() || val.get("errors").is_some() {
        return Err(format!("AniList recusou atualização (HTTP {status_code})."));
    }
    Ok(val.pointer("/data/SaveMediaListEntry").cloned().unwrap_or(val))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn catalog_contains_all_15_android_trackers() {
        let cat = tracker_catalog();
        assert_eq!(cat.len(), 15);
        assert!(cat.iter().any(|t| t.id == "anilist" && t.auth_kind == "oauth_implicit"));
        assert!(cat.iter().any(|t| t.id == "mal" && t.auth_kind == "oauth_pkce"));
        assert!(cat.iter().any(|t| t.id == "ranobedb"));
    }

    #[test]
    fn extracts_anilist_fragment_token() {
        let u = "nox://anilist-auth#access_token=eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.abc&token_type=Bearer&expires_in=31536000";
        assert_eq!(
            extract_token_from_input(u).as_deref(),
            Some("eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.abc")
        );
        assert_eq!(extract_token_from_input("   "), None);
    }
}
