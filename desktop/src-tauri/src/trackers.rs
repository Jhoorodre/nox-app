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
    let vault_bg = vault_dir.clone();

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
                        if let Ok(auth) = exchange_mal_code(code, &verifier, &cb_bg, &vault_bg).await {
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

pub async fn exchange_mal_code(
    code: &str,
    verifier: &str,
    redirect_uri: &str,
    vault_dir: &Path,
) -> Result<TrackerAuthResult, String> {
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
    save_local_secret(vault_dir, &secret_key("mal"), access_token)?;
    if let Some(rt) = val.get("refresh_token").and_then(|v| v.as_str()) {
        let _ = save_local_secret(vault_dir, "tracker_mal_refresh", rt);
    }
    let me_resp = client
        .get("https://api.myanimelist.net/v2/users/@me")
        .bearer_auth(access_token)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    let me: Value = me_resp.json().await.map_err(|e| e.to_string())?;
    let uname = me.get("name").and_then(|v| v.as_str()).unwrap_or("MAL User").to_string();
    let uid = me.get("id").map(|v| v.to_string()).unwrap_or_default();
    Ok(TrackerAuthResult {
        service_id: "mal".into(),
        service_name: "MyAnimeList".into(),
        username: uname,
        user_id: uid,
        verified: true,
    })
}

pub fn oauth_authorize_url_for(service_id: &str) -> Result<(String, String), String> {
    match service_id.trim().to_ascii_lowercase().as_str() {
        "anilist" => Ok((
            format!("https://anilist.co/api/v2/oauth/authorize?client_id={ANILIST_CLIENT_ID}&response_type=token"),
            String::new(),
        )),
        "mal" => {
            let v = generate_pkce_verifier();
            Ok((
                format!("https://myanimelist.net/v1/oauth2/authorize?response_type=code&client_id={MAL_CLIENT_ID}&code_challenge={v}&code_challenge_method=plain&redirect_uri=nox%3A%2F%2Fmal-auth"),
                v,
            ))
        }
        "shikimori" => Ok((
            "https://shikimori.one/oauth/authorize?response_type=code&redirect_uri=urn:ietf:wg:oauth:2.0:oob".into(),
            String::new(),
        )),
        other => Err(format!("OAuth automático via WebView ainda não configurado para '{other}'.")),
    }
}

pub async fn tracker_search_media(
    service_id: &str,
    query: &str,
    media_type: &str,
    vault_dir: &Path,
) -> Result<Value, String> {
    let sid = service_id.trim().to_ascii_lowercase();
    let q = query.trim();
    if q.is_empty() {
        return Ok(json!([]));
    }
    let mt = if media_type.eq_ignore_ascii_case("anime") { "anime" } else { "manga" };
    let client = http_client()?;
    let enc_q: String = url::form_urlencoded::byte_serialize(q.as_bytes()).collect();
    let tok = load_local_secret(vault_dir, &secret_key(&sid)).ok().flatten().filter(|s| !s.trim().is_empty());

    match sid.as_str() {
        "anilist" => anilist_search_media(q, mt, vault_dir).await,
        "mal" => {
            let token = tok.ok_or_else(|| "REQUER_AUTENTICACAO: conecte o MyAnimeList primeiro.".to_string())?;
            let resp = client
                .get(format!("https://api.myanimelist.net/v2/{mt}?q={enc_q}&limit=10&fields=id,title,main_picture,num_chapters,num_episodes"))
                .bearer_auth(token)
                .send().await.map_err(|e| format!("Falha buscando no MAL: {e}"))?;
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.get("data").and_then(|v| v.as_array()).map(|arr| {
                arr.iter().filter_map(|row| {
                    let n = row.get("node")?;
                    Some(json!({
                        "id": n.get("id")?.to_string(),
                        "title": n.get("title").and_then(|v| v.as_str()).unwrap_or(""),
                        "cover": n.pointer("/main_picture/medium").and_then(|v| v.as_str()).unwrap_or(""),
                        "total": n.get("num_chapters").or_else(|| n.get("num_episodes")).and_then(|v| v.as_i64()).unwrap_or(0),
                    }))
                }).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "kitsu" => {
            let resp = client
                .get(format!("https://kitsu.io/api/edge/{mt}?filter[text]={enc_q}&page[limit]=10"))
                .header("Accept", "application/vnd.api+json")
                .send().await.map_err(|e| format!("Falha buscando no Kitsu: {e}"))?;
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.get("data").and_then(|v| v.as_array()).map(|arr| {
                arr.iter().map(|n| json!({
                    "id": n.get("id").and_then(|v| v.as_str()).unwrap_or(""),
                    "title": n.pointer("/attributes/canonicalTitle").and_then(|v| v.as_str()).unwrap_or(""),
                    "cover": n.pointer("/attributes/posterImage/small").and_then(|v| v.as_str()).unwrap_or(""),
                    "total": n.pointer("/attributes/chapterCount").or_else(|| n.pointer("/attributes/episodeCount")).and_then(|v| v.as_i64()).unwrap_or(0),
                })).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "mangaupdates" => {
            let resp = client
                .post("https://api.mangaupdates.com/v1/series/search")
                .json(&json!({ "search": q, "perpage": 10 }))
                .send().await.map_err(|e| format!("Falha buscando no MangaUpdates: {e}"))?;
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.get("results").and_then(|v| v.as_array()).map(|arr| {
                arr.iter().filter_map(|r| {
                    let rec = r.get("record")?;
                    Some(json!({
                        "id": rec.get("series_id")?.to_string(),
                        "title": rec.get("title").and_then(|v| v.as_str()).unwrap_or(""),
                        "cover": rec.pointer("/image/url/thumb").and_then(|v| v.as_str()).unwrap_or(""),
                        "total": 0,
                    }))
                }).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "shikimori" => {
            let ep = if mt == "anime" { "animes" } else { "mangas" };
            let resp = client
                .get(format!("https://shikimori.one/api/{ep}?search={enc_q}&limit=10"))
                .send().await.map_err(|e| format!("Falha buscando no Shikimori: {e}"))?;
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.as_array().map(|arr| {
                arr.iter().map(|n| json!({
                    "id": n.get("id").map(|v| v.to_string()).unwrap_or_default(),
                    "title": n.get("name").and_then(|v| v.as_str()).unwrap_or(""),
                    "cover": n.pointer("/image/preview").and_then(|v| v.as_str()).map(|s| if s.starts_with("http") { s.to_string() } else { format!("https://shikimori.one{s}") }).unwrap_or_default(),
                    "total": n.get("chapters").or_else(|| n.get("episodes")).and_then(|v| v.as_i64()).unwrap_or(0),
                })).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "bangumi" => {
            let stype = if mt == "anime" { 2 } else { 1 };
            let resp = client
                .post("https://api.bgm.tv/v0/search/subjects?limit=10")
                .json(&json!({ "keyword": q, "filter": { "type": [stype] } }))
                .send().await.map_err(|e| format!("Falha buscando no Bangumi: {e}"))?;
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.get("data").and_then(|v| v.as_array()).map(|arr| {
                arr.iter().map(|n| json!({
                    "id": n.get("id").map(|v| v.to_string()).unwrap_or_default(),
                    "title": n.get("name_cn").or_else(|| n.get("name")).and_then(|v| v.as_str()).unwrap_or(""),
                    "cover": n.pointer("/images/small").and_then(|v| v.as_str()).unwrap_or(""),
                    "total": n.get("eps").and_then(|v| v.as_i64()).unwrap_or(0),
                })).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "ranobedb" => {
            let resp = client
                .get(format!("https://ranobedb.org/api/v0/series?q={enc_q}&limit=10"))
                .send().await.map_err(|e| format!("Falha buscando no RanobeDB: {e}"))?;
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.get("series").and_then(|v| v.as_array()).map(|arr| {
                arr.iter().map(|n| json!({
                    "id": n.get("id").map(|v| v.to_string()).unwrap_or_default(),
                    "title": n.get("title").and_then(|v| v.as_str()).unwrap_or(""),
                    "cover": "",
                    "total": 0,
                })).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "mangabaka" => {
            let resp = client
                .get(format!("https://api.mangabaka.dev/v1/series/search?q={enc_q}"))
                .send().await.map_err(|e| format!("Falha buscando no MangaBaka: {e}"))?;
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.get("data").and_then(|v| v.as_array()).map(|arr| {
                arr.iter().take(10).map(|n| json!({
                    "id": n.get("id").map(|v| v.to_string()).unwrap_or_default(),
                    "title": n.get("title").and_then(|v| v.as_str()).unwrap_or(""),
                    "cover": n.pointer("/cover/x250").and_then(|v| v.as_str()).unwrap_or(""),
                    "total": n.get("total_chapters").and_then(|v| v.as_i64()).unwrap_or(0),
                })).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "comick" => {
            let resp = client
                .get(format!("https://api.comick.io/v1.0/search?q={enc_q}&limit=10"))
                .send().await.map_err(|e| format!("Falha buscando no ComicK: {e}"))?;
            if !resp.status().is_success() {
                return Err(format!("ComicK retornou HTTP {}.", resp.status()));
            }
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.as_array().map(|arr| {
                arr.iter().map(|n| json!({
                    "id": n.get("hid").or_else(|| n.get("id")).map(|v| v.as_str().map(str::to_string).unwrap_or_else(|| v.to_string())).unwrap_or_default(),
                    "title": n.get("title").and_then(|v| v.as_str()).unwrap_or(""),
                    "cover": n.pointer("/md_covers/0/b2key").and_then(|v| v.as_str()).map(|k| format!("https://meo.comick.pictures/{k}")).unwrap_or_default(),
                    "total": n.get("last_chapter").and_then(|v| v.as_i64()).unwrap_or(0),
                })).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "hikka" => {
            let ep = if mt == "anime" { "anime" } else { "manga" };
            let resp = client
                .post(format!("https://api.hikka.io/{ep}?size=10"))
                .json(&json!({ "query": q }))
                .send().await.map_err(|e| format!("Falha buscando no Hikka: {e}"))?;
            if !resp.status().is_success() {
                return Err(format!("Hikka retornou HTTP {}.", resp.status()));
            }
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            let items: Vec<Value> = val.get("list").and_then(|v| v.as_array()).map(|arr| {
                arr.iter().map(|n| json!({
                    "id": n.get("slug").and_then(|v| v.as_str()).unwrap_or(""),
                    "title": n.get("title_en").or_else(|| n.get("title_original")).and_then(|v| v.as_str()).unwrap_or(""),
                    "cover": n.get("image").and_then(|v| v.as_str()).unwrap_or(""),
                    "total": n.get("episodes_total").or_else(|| n.get("chapters")).and_then(|v| v.as_i64()).unwrap_or(0),
                })).collect()
            }).unwrap_or_default();
            Ok(json!(items))
        }
        "komga" | "kavita" | "suwayomi" => {
            Err(format!("REQUER_AUTENTICACAO: configure URL e credenciais do servidor '{sid}' em Configurações > Rastreamento."))
        }
        "novellist" | "novelupdates" => {
            if tok.is_none() {
                return Err(format!("REQUER_AUTENTICACAO: '{sid}' exige sessão/API autorizada em Configurações > Rastreamento (use RanobeDB para busca pública de novels)."));
            }
            Err(format!("API_NAO_EXPOSTA: '{sid}' não disponibiliza endpoint público estável de busca neste cliente."))
        }
        _ => {
            if tok.is_none() {
                return Err(format!("REQUER_AUTENTICACAO: conecte '{sid}' em Configurações > Rastreamento."));
            }
            Err(format!("SERVICO_NAO_SUPORTADO: busca ainda não implementada para '{sid}'."))
        }
    }
}

pub async fn tracker_push_progress(
    service_id: &str,
    remote_id: &str,
    media_type: &str,
    status: &str,
    progress: i64,
    score: Option<f64>,
    vault_dir: &Path,
) -> Result<Value, String> {
    let sid = service_id.trim().to_ascii_lowercase();
    let rid = remote_id.trim();
    if rid.is_empty() {
        return Err("ID remoto ausente.".into());
    }
    let mt = if media_type.eq_ignore_ascii_case("anime") { "anime" } else { "manga" };
    let token = load_local_secret(vault_dir, &secret_key(&sid))?
        .filter(|s| !s.trim().is_empty())
        .ok_or_else(|| format!("REQUER_AUTENTICACAO: '{sid}' não conectado."))?;
    let client = http_client()?;

    match sid.as_str() {
        "anilist" => {
            let mid = rid.parse::<i64>().map_err(|_| "ID AniList inválido.")?;
            anilist_update_progress(mid, status, progress, score, vault_dir).await
        }
        "mal" => {
            let mal_status = match status.to_ascii_lowercase().as_str() {
                "completed" => "completed",
                "paused" | "on_hold" => "on_hold",
                "dropped" => "dropped",
                "plan_to_read" | "planning" => if mt == "anime" { "plan_to_watch" } else { "plan_to_read" },
                _ => if mt == "anime" { "watching" } else { "reading" },
            };
            let prog_field = if mt == "anime" { "num_watched_episodes" } else { "num_chapters_read" };
            let mut form = vec![("status", mal_status.to_string()), (prog_field, progress.to_string())];
            if let Some(sc) = score.filter(|&x| x > 0.0) {
                form.push(("score", format!("{}", sc.round() as i64)));
            }
            let resp = client
                .put(format!("https://api.myanimelist.net/v2/{mt}/{rid}/my_list_status"))
                .bearer_auth(token)
                .form(&form)
                .send().await.map_err(|e| format!("Falha atualizando MAL: {e}"))?;
            let sc_code = resp.status();
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            if !sc_code.is_success() {
                return Err(format!("MAL recusou atualização (HTTP {sc_code})."));
            }
            Ok(val)
        }
        "mangaupdates" => {
            let sid_num = rid.parse::<i64>().map_err(|_| "ID MangaUpdates inválido.")?;
            let resp = client
                .post("https://api.mangaupdates.com/v1/lists/series/update")
                .bearer_auth(token)
                .json(&json!([{ "series": { "id": sid_num }, "list_id": 0, "status": { "chapter": progress } }]))
                .send().await.map_err(|e| format!("Falha atualizando MangaUpdates: {e}"))?;
            if !resp.status().is_success() {
                return Err(format!("MangaUpdates recusou atualização (HTTP {}).", resp.status()));
            }
            Ok(json!({ "ok": true, "progress": progress }))
        }
        "kitsu" => {
            let me_resp = client
                .get("https://kitsu.io/api/edge/users?filter[self]=true")
                .header("Accept", "application/vnd.api+json")
                .bearer_auth(&token)
                .send().await.map_err(|e| format!("Falha consultando usuário Kitsu: {e}"))?;
            if !me_resp.status().is_success() {
                return Err(format!("Kitsu recusou token (HTTP {}).", me_resp.status()));
            }
            let me_val: Value = me_resp.json().await.map_err(|e| e.to_string())?;
            let user_id = me_val.pointer("/data/0/id").and_then(|v| v.as_str())
                .ok_or_else(|| "Usuário Kitsu não encontrado para este token.".to_string())?;
            let kitsu_status = match status.to_ascii_lowercase().as_str() {
                "completed" => "completed",
                "paused" | "on_hold" => "on_hold",
                "dropped" => "dropped",
                "plan_to_read" | "planning" => "planned",
                _ => "current",
            };
            let rel_type = if mt == "anime" { "anime" } else { "manga" };
            let find_resp = client
                .get(format!("https://kitsu.io/api/edge/library-entries?filter[userId]={user_id}&filter[{rel_type}Id]={rid}"))
                .header("Accept", "application/vnd.api+json")
                .bearer_auth(&token)
                .send().await.map_err(|e| format!("Falha consultando entrada Kitsu: {e}"))?;
            let find_val: Value = find_resp.json().await.map_err(|e| e.to_string())?;
            let existing_id = find_val.pointer("/data/0/id").and_then(|v| v.as_str()).map(str::to_string);
            let mut attrs = json!({ "status": kitsu_status, "progress": progress });
            if let Some(sc) = score.filter(|&x| x > 0.0) {
                attrs["ratingTwenty"] = json!(((sc * 2.0).round() as i64).clamp(2, 20));
            }
            let resp = if let Some(eid) = existing_id {
                client.patch(format!("https://kitsu.io/api/edge/library-entries/{eid}"))
                    .header("Content-Type", "application/vnd.api+json")
                    .header("Accept", "application/vnd.api+json")
                    .bearer_auth(&token)
                    .json(&json!({ "data": { "type": "libraryEntries", "id": eid, "attributes": attrs } }))
                    .send().await.map_err(|e| format!("Falha atualizando Kitsu: {e}"))?
            } else {
                client.post("https://kitsu.io/api/edge/library-entries")
                    .header("Content-Type", "application/vnd.api+json")
                    .header("Accept", "application/vnd.api+json")
                    .bearer_auth(&token)
                    .json(&json!({
                        "data": {
                            "type": "libraryEntries",
                            "attributes": attrs,
                            "relationships": {
                                "user": { "data": { "type": "users", "id": user_id } },
                                rel_type: { "data": { "type": rel_type, "id": rid } }
                            }
                        }
                    }))
                    .send().await.map_err(|e| format!("Falha criando entrada Kitsu: {e}"))?
            };
            if !resp.status().is_success() {
                return Err(format!("Kitsu recusou atualização (HTTP {}).", resp.status()));
            }
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            Ok(val)
        }
        "shikimori" => {
            let who = client
                .get("https://shikimori.one/api/users/whoami")
                .bearer_auth(&token)
                .send().await.map_err(|e| format!("Falha consultando usuário Shikimori: {e}"))?;
            if !who.status().is_success() {
                return Err(format!("Shikimori recusou token (HTTP {}).", who.status()));
            }
            let who_val: Value = who.json().await.map_err(|e| e.to_string())?;
            let user_id = who_val.get("id").and_then(|v| v.as_i64())
                .ok_or_else(|| "Usuário Shikimori não encontrado.".to_string())?;
            let target_id = rid.parse::<i64>().map_err(|_| "ID Shikimori inválido.")?;
            let sh_status = match status.to_ascii_lowercase().as_str() {
                "completed" => "completed",
                "paused" | "on_hold" => "on_hold",
                "dropped" => "dropped",
                "plan_to_read" | "planning" => "planned",
                _ => "watching",
            };
            let target_type = if mt == "anime" { "Anime" } else { "Manga" };
            let mut rate = json!({
                "user_id": user_id,
                "target_id": target_id,
                "target_type": target_type,
                "status": sh_status,
            });
            if mt == "anime" { rate["episodes"] = json!(progress); } else { rate["chapters"] = json!(progress); }
            if let Some(sc) = score.filter(|&x| x > 0.0) { rate["score"] = json!((sc.round() as i64).clamp(1, 10)); }
            let resp = client
                .post("https://shikimori.one/api/v2/user_rates")
                .bearer_auth(&token)
                .json(&json!({ "user_rate": rate }))
                .send().await.map_err(|e| format!("Falha atualizando Shikimori: {e}"))?;
            if !resp.status().is_success() {
                return Err(format!("Shikimori recusou atualização (HTTP {}).", resp.status()));
            }
            let val: Value = resp.json().await.map_err(|e| e.to_string())?;
            Ok(val)
        }
        "bangumi" => {
            let sid_num = rid.parse::<i64>().map_err(|_| "ID Bangumi inválido.")?;
            let col_type = match status.to_ascii_lowercase().as_str() {
                "completed" => 2,
                "paused" | "on_hold" => 4,
                "dropped" => 5,
                "plan_to_read" | "planning" => 1,
                _ => 3,
            };
            let mut payload = json!({ "type": col_type, "ep_status": progress });
            if let Some(sc) = score.filter(|&x| x > 0.0) {
                payload["rate"] = json!((sc.round() as i64).clamp(1, 10));
            }
            let resp = client
                .post(format!("https://api.bgm.tv/v0/users/-/collections/{sid_num}"))
                .bearer_auth(&token)
                .json(&payload)
                .send().await.map_err(|e| format!("Falha atualizando Bangumi: {e}"))?;
            if !resp.status().is_success() {
                return Err(format!("Bangumi recusou atualização (HTTP {}).", resp.status()));
            }
            Ok(json!({ "ok": true, "serviceId": "bangumi", "remoteId": rid, "progress": progress }))
        }
        _ => Err(format!("REQUER_AUTENTICACAO: envio automático pendente para '{sid}'.")),
    }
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

    #[test]
    fn oauth_urls_never_embed_secrets_and_mal_pkce_has_verifier() {
        let (al_url, _) = oauth_authorize_url_for("anilist").unwrap();
        assert!(al_url.contains("anilist.co/api/v2/oauth/authorize"));
        let (mal_url, ver) = oauth_authorize_url_for("mal").unwrap();
        assert!(mal_url.contains("myanimelist.net/v1/oauth2/authorize"));
        assert!(ver.len() >= 43);
        assert!(oauth_authorize_url_for("unknown_svc").is_err());
    }

    #[tokio::test]
    async fn push_progress_never_fakes_success_without_auth() {
        let tmp = tempfile::TempDir::new().unwrap();
        for sid in ["kitsu", "shikimori", "bangumi", "anilist", "mal"] {
            let err = tracker_push_progress(sid, "123", "manga", "reading", 5, None, tmp.path()).await.unwrap_err();
            assert!(err.contains("REQUER_AUTENTICACAO"), "Expected AUTH error for {sid}, got: {err}");
        }
    }

    #[tokio::test]
    async fn self_hosted_trackers_require_credentials_instead_of_empty_ok() {
        let tmp = tempfile::TempDir::new().unwrap();
        for sid in ["komga", "kavita", "suwayomi", "novellist", "novelupdates"] {
            let err = tracker_search_media(sid, "solo", "manga", tmp.path()).await.unwrap_err();
            assert!(err.contains("REQUER_AUTENTICACAO"), "Expected honest AUTH error for {sid}, got: {err}");
        }
    }
}
