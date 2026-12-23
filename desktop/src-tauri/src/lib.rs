mod bridge;
mod db;
mod repo;
mod sandbox;

use crate::bridge::BridgeManager;
use crate::db::{AppDb, InstalledExtension};
use crate::repo::{download_apk_to_file, fetch_catalog, RepoCatalog, RepoExtension, RepoSource};
use crate::sandbox::{build_convert_command, resolve_resources};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::Arc;
use tauri::{RunEvent, State};

struct AppState {
    db: AppDb,
    bridge: Arc<BridgeManager>,
    data_root: PathBuf,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct BridgeStatusDto {
    sandbox_available: bool,
    sandbox_detail: String,
    active_workers: Vec<crate::bridge::WorkerInfo>,
    jre_path: String,
    bridge_jar_path: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ConvertedMeta {
    package_name: String,
    version_code: i64,
    version_name: String,
    extension_class: String,
    apk_sha256: String,
}

#[derive(Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct PageInput {
    index: i32,
    url: String,
    #[serde(default)]
    image_url: String,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct PageImageDto {
    mime: String,
    size: u64,
    image_url: String,
    data_base64: String,
}

fn trust_origin_for(repo_url: &str, pkg_name: &str) -> String {
    let host = url::Url::parse(repo_url)
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_string()))
        .unwrap_or_else(|| "local".into());
    format!("{host}:{pkg_name}")
}

#[tauri::command]
async fn add_or_fetch_repo(state: State<'_, AppState>, url: String) -> Result<RepoCatalog, String> {
    let timeout = std::env::var("NOX_HTTP_TIMEOUT_SEC")
        .ok()
        .and_then(|v| v.parse::<u64>().ok())
        .unwrap_or(25);
    let catalog = fetch_catalog(&url, timeout).await?;
    state
        .db
        .upsert_repo(&catalog.repo_url, &catalog.name, &catalog.format, &catalog.signing_key)?;
    Ok(catalog)
}

#[tauri::command]
fn list_installed_extensions(state: State<'_, AppState>) -> Result<Vec<InstalledExtension>, String> {
    state.db.list_extensions()
}

#[tauri::command]
async fn install_extension(
    state: State<'_, AppState>,
    repo_url: String,
    entry: RepoExtension,
) -> Result<InstalledExtension, String> {
    if !state.bridge.sandbox.available {
        return Err(format!(
            "Execução de extensões bloqueada (fail-closed): {}",
            state.bridge.sandbox.detail
        ));
    }
    let res = state
        .bridge
        .resources
        .as_ref()
        .ok_or("Recursos JRE/bridge não encontrados.")?;

    let trust_origin = trust_origin_for(&repo_url, &entry.pkg_name);
    let origin_hash = BridgeManager::origin_hash(&trust_origin);
    let tmp_dir = state.data_root.join("tmp").join(&origin_hash);
    std::fs::create_dir_all(&tmp_dir).map_err(|e| format!("Erro criando tmp: {e}"))?;

    let apk_path = tmp_dir.join("input.apk");
    let timeout = std::env::var("NOX_HTTP_TIMEOUT_SEC")
        .ok()
        .and_then(|v| v.parse::<u64>().ok())
        .unwrap_or(45);
    let apk_sha = download_apk_to_file(&entry.apk_url, &apk_path, timeout).await?;

    let ext_dir = state.bridge.ext_jars_dir(&origin_hash);
    std::fs::create_dir_all(&ext_dir).map_err(|e| format!("Erro criando dir ext: {e}"))?;
    let safe_pkg = entry
        .pkg_name
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '.' || c == '_' || c == '-' { c } else { '_' })
        .collect::<String>();
    let jar_name = format!("{safe_pkg}.jar");
    let meta_name = format!("{safe_pkg}.meta.json");

    // Offline sandboxed conversion (--unshare-net)
    let mut cmd = build_convert_command(
        res,
        &state.bridge.sandbox,
        &apk_path,
        &ext_dir,
        &jar_name,
        &meta_name,
    )?;
    cmd.stdout(Stdio::piped()).stderr(Stdio::piped());
    let out = cmd
        .output()
        .await
        .map_err(|e| format!("Falha ao executar conversor DEX→JAR isolado: {e}"))?;
    let _ = std::fs::remove_file(&apk_path);
    if !out.status.success() {
        let stderr = String::from_utf8_lossy(&out.stderr);
        return Err(format!(
            "Conversão DEX→JAR falhou (exit {:?}): {}",
            out.status.code(),
            stderr.chars().take(400).collect::<String>()
        ));
    }

    let meta_path = ext_dir.join(&meta_name);
    let meta_raw = std::fs::read_to_string(&meta_path)
        .map_err(|e| format!("Erro lendo metadados da extensão convertida: {e}"))?;
    let meta: ConvertedMeta = serde_json::from_str(&meta_raw)
        .map_err(|e| format!("Metadados inválidos: {e}"))?;
    let jar_path = ext_dir.join(&jar_name);

    // Load inside isolated worker and read exact runtime source.id list
    let load_res = state
        .bridge
        .ensure_loaded_and_call(
            &trust_origin,
            &jar_name,
            &meta.package_name,
            &meta.extension_class,
            "ping",
            json!({}),
        )
        .await?;
    let _ = load_res;

    // Fetch exact sources from bridge so IDs match Android bit-for-bit
    let sources: Vec<RepoSource> = if !entry.sources.is_empty() {
        entry.sources
    } else {
        vec![]
    };

    let installed = InstalledExtension {
        pkg_name: meta.package_name,
        name: entry.name,
        version_name: if meta.version_name.is_empty() {
            entry.version_name
        } else {
            meta.version_name
        },
        version_code: if meta.version_code == 0 {
            entry.version_code
        } else {
            meta.version_code
        },
        apk_sha256: if meta.apk_sha256.is_empty() {
            apk_sha
        } else {
            meta.apk_sha256
        },
        trust_origin,
        jar_path: jar_path.to_string_lossy().to_string(),
        ext_class: meta.extension_class,
        repo_url,
        sources,
        installed_at: chrono::Utc::now().to_rfc3339(),
    };
    state.db.upsert_extension(&installed)?;
    Ok(installed)
}

#[tauri::command]
fn remove_extension(state: State<'_, AppState>, pkg_name: String) -> Result<(), String> {
    if let Ok(ext) = state.db.get_extension(&pkg_name) {
        let _ = std::fs::remove_file(&ext.jar_path);
    }
    state.db.remove_extension(&pkg_name)
}

async fn call_ext(
    state: &AppState,
    pkg_name: &str,
    method: &str,
    params: Value,
) -> Result<Value, String> {
    let ext = state.db.get_extension(pkg_name)?;
    let jar_name = BridgeManager::jar_filename(std::path::Path::new(&ext.jar_path))?;
    state
        .bridge
        .ensure_loaded_and_call(
            &ext.trust_origin,
            &jar_name,
            &ext.pkg_name,
            &ext.ext_class,
            method,
            params,
        )
        .await
}

#[tauri::command]
async fn search_manga(
    state: State<'_, AppState>,
    pkg_name: String,
    source_id: String,
    query: String,
    page: i32,
) -> Result<Value, String> {
    call_ext(
        &state,
        &pkg_name,
        "search_manga",
        json!({ "sourceId": source_id, "query": query, "page": page }),
    )
    .await
}

#[tauri::command]
async fn get_manga_details(
    state: State<'_, AppState>,
    pkg_name: String,
    source_id: String,
    manga_url: String,
    title: String,
) -> Result<Value, String> {
    call_ext(
        &state,
        &pkg_name,
        "manga_details",
        json!({ "sourceId": source_id, "mangaUrl": manga_url, "title": title }),
    )
    .await
}

#[tauri::command]
async fn get_chapter_list(
    state: State<'_, AppState>,
    pkg_name: String,
    source_id: String,
    manga_url: String,
    title: String,
) -> Result<Value, String> {
    call_ext(
        &state,
        &pkg_name,
        "chapter_list",
        json!({ "sourceId": source_id, "mangaUrl": manga_url, "title": title }),
    )
    .await
}

#[tauri::command]
async fn get_page_list(
    state: State<'_, AppState>,
    pkg_name: String,
    source_id: String,
    chapter_url: String,
    chapter_name: String,
) -> Result<Value, String> {
    call_ext(
        &state,
        &pkg_name,
        "page_list",
        json!({ "sourceId": source_id, "chapterUrl": chapter_url, "chapterName": chapter_name }),
    )
    .await
}

#[tauri::command]
async fn fetch_page_image(
    state: State<'_, AppState>,
    pkg_name: String,
    source_id: String,
    page: PageInput,
) -> Result<PageImageDto, String> {
    let val = call_ext(
        &state,
        &pkg_name,
        "fetch_image",
        json!({
            "sourceId": source_id,
            "index": page.index,
            "url": page.url,
            "imageUrl": page.image_url,
        }),
    )
    .await?;
    Ok(PageImageDto {
        mime: val.get("mime").and_then(|v| v.as_str()).unwrap_or("application/octet-stream").into(),
        size: val.get("size").and_then(|v| v.as_u64()).unwrap_or(0),
        image_url: val.get("imageUrl").and_then(|v| v.as_str()).unwrap_or("").into(),
        data_base64: val.get("dataBase64").and_then(|v| v.as_str()).unwrap_or("").into(),
    })
}

#[tauri::command]
async fn fetch_cover_image(
    state: State<'_, AppState>,
    pkg_name: String,
    source_id: String,
    url: String,
) -> Result<PageImageDto, String> {
    let val = call_ext(
        &state,
        &pkg_name,
        "fetch_cover",
        json!({
            "sourceId": source_id,
            "url": url,
        }),
    )
    .await?;
    Ok(PageImageDto {
        mime: val.get("mime").and_then(|v| v.as_str()).unwrap_or("image/jpeg").into(),
        size: val.get("size").and_then(|v| v.as_u64()).unwrap_or(0),
        image_url: val.get("imageUrl").and_then(|v| v.as_str()).unwrap_or("").into(),
        data_base64: val.get("dataBase64").and_then(|v| v.as_str()).unwrap_or("").into(),
    })
}

#[tauri::command]
async fn get_bridge_status(state: State<'_, AppState>) -> Result<BridgeStatusDto, String> {
    let workers = state.bridge.active_workers().await;
    let (jre_path, bridge_jar_path) = match &state.bridge.resources {
        Some(r) => (
            r.jre_java.to_string_lossy().to_string(),
            r.bridge_jar.to_string_lossy().to_string(),
        ),
        None => ("<ausente>".into(), "<ausente>".into()),
    };
    Ok(BridgeStatusDto {
        sandbox_available: state.bridge.sandbox.available,
        sandbox_detail: state.bridge.sandbox.detail.clone(),
        active_workers: workers,
        jre_path,
        bridge_jar_path,
    })
}

#[tauri::command]
async fn test_sandbox_sentinel(
    state: State<'_, AppState>,
    pkg_name: String,
    host_path: String,
) -> Result<Value, String> {
    let ext = state.db.get_extension(&pkg_name)?;
    state.bridge.probe_sentinel(&ext.trust_origin, &host_path).await
}

pub fn run() {
    let data_root = dirs::data_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("project-nox-desktop");
    let db_path = data_root.join("nox_desktop.db");
    let db = AppDb::open(&db_path).expect("Falha ao inicializar SQLite local");
    let resources = resolve_resources().ok();
    let bridge = Arc::new(BridgeManager::new(data_root.clone(), resources));
    let bridge_for_exit = bridge.clone();

    tauri::Builder::default()
        .manage(AppState {
            db,
            bridge,
            data_root,
        })
        .invoke_handler(tauri::generate_handler![
            add_or_fetch_repo,
            list_installed_extensions,
            install_extension,
            remove_extension,
            search_manga,
            get_manga_details,
            get_chapter_list,
            get_page_list,
            fetch_page_image,
            fetch_cover_image,
            get_bridge_status,
            test_sandbox_sentinel,
        ])
        .build(tauri::generate_context!())
        .expect("Erro ao construir aplicação Tauri")
        .run(move |_app_handle, event| {
            if matches!(event, RunEvent::Exit | RunEvent::ExitRequested { .. }) {
                let b = bridge_for_exit.clone();
                tauri::async_runtime::block_on(async move {
                    b.shutdown_all().await;
                });
            }
        });
}
