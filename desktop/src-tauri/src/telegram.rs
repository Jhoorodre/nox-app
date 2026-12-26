use libloading::Library;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_double, c_int};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TdlibProbe {
    pub library_loaded: bool,
    pub library_path: String,
    pub tdlib_version: String,
    pub session_db_present: bool,
    pub authenticated: bool,
    pub auth_state: String,
    pub detail: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum TelegramUploadMode {
    Original,
    Translated,
    Both,
    TranslatedWhenAuto,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum TelegramTopicMode {
    AutoByWork,
    AutoByMedia,
    Manual,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TelegramTransferPlan {
    pub mode: TelegramUploadMode,
    pub topic_mode: TelegramTopicMode,
    pub message_thread_id: Option<i64>,
    pub topic_routing: String,
    pub skipped_same_language: bool,
    pub upload_original: bool,
    pub upload_translated: bool,
    pub delete_local_after_verify: bool,
    pub status_tag: String,
}

/// Computes exact Telegram Cloud upload semantics matching Android `TelegramCloudManager.kt`.
pub fn plan_cloud_upload(
    mode: TelegramUploadMode,
    translation_succeeded: bool,
    skipped_same_language: bool,
) -> TelegramTransferPlan {
    plan_cloud_upload_with_topic(mode, translation_succeeded, skipped_same_language, TelegramTopicMode::Manual, None)
}

pub fn plan_cloud_upload_with_topic(
    mode: TelegramUploadMode,
    translation_succeeded: bool,
    skipped_same_language: bool,
    topic_mode: TelegramTopicMode,
    message_thread_id: Option<i64>,
) -> TelegramTransferPlan {
    let valid_thread = message_thread_id.filter(|&id| id > 0);
    let routing = match (&topic_mode, valid_thread) {
        (TelegramTopicMode::AutoByWork, Some(id)) => format!("WORK_TOPIC:{id}"),
        (TelegramTopicMode::AutoByWork, None) => "WORK_TOPIC:AUTO_CREATE".into(),
        (TelegramTopicMode::AutoByMedia, Some(id)) => format!("MEDIA_TOPIC:{id}"),
        (TelegramTopicMode::AutoByMedia, None) => "MEDIA_TOPIC:AUTO_CREATE".into(),
        (TelegramTopicMode::Manual, Some(id)) => format!("MANUAL_TOPIC:{id}"),
        (TelegramTopicMode::Manual, None) => "MAIN_CHAT".into(),
    };
    if skipped_same_language {
        return TelegramTransferPlan {
            mode,
            topic_mode,
            message_thread_id: valid_thread,
            topic_routing: routing,
            skipped_same_language: true,
            upload_original: true,
            upload_translated: false,
            delete_local_after_verify: true,
            status_tag: "SKIPPED_SAME_LANGUAGE".into(),
        };
    }
    match mode {
        TelegramUploadMode::Original => TelegramTransferPlan {
            mode,
            topic_mode,
            message_thread_id: valid_thread,
            topic_routing: routing,
            skipped_same_language: false,
            upload_original: true,
            upload_translated: false,
            delete_local_after_verify: true,
            status_tag: "ORIGINAL".into(),
        },
        TelegramUploadMode::Translated => TelegramTransferPlan {
            mode,
            topic_mode,
            message_thread_id: valid_thread,
            topic_routing: routing,
            skipped_same_language: false,
            upload_original: false,
            upload_translated: translation_succeeded,
            delete_local_after_verify: translation_succeeded,
            status_tag: if translation_succeeded { "TRANSLATED" } else { "FAILED_PRESERVED_LOCAL" }.into(),
        },
        TelegramUploadMode::Both => TelegramTransferPlan {
            mode,
            topic_mode,
            message_thread_id: valid_thread,
            topic_routing: routing,
            skipped_same_language: false,
            upload_original: true,
            upload_translated: translation_succeeded,
            delete_local_after_verify: translation_succeeded,
            status_tag: if translation_succeeded { "BOTH" } else { "ORIGINAL_ONLY_PRESERVED_LOCAL" }.into(),
        },
        TelegramUploadMode::TranslatedWhenAuto => TelegramTransferPlan {
            mode,
            topic_mode,
            message_thread_id: valid_thread,
            topic_routing: routing,
            skipped_same_language: false,
            upload_original: translation_succeeded,
            upload_translated: translation_succeeded,
            delete_local_after_verify: translation_succeeded,
            status_tag: if translation_succeeded { "BOTH" } else { "FAILED_PRESERVED_LOCAL" }.into(),
        },
    }
}

/// Builds a TDLib `sendMessage` JSON payload for uploading a document, routing into
/// a Telegram forum topic when `message_thread_id > 0`.
pub fn build_send_document_request(
    chat_id: i64,
    message_thread_id: Option<i64>,
    file_path: &str,
    caption: &str,
) -> Value {
    let mut req = json!({
        "@type": "sendMessage",
        "chat_id": chat_id,
        "input_message_content": {
            "@type": "inputMessageDocument",
            "document": {
                "@type": "inputFileLocal",
                "path": file_path,
            },
            "caption": {
                "@type": "formattedText",
                "text": caption,
            }
        }
    });
    if let Some(tid) = message_thread_id.filter(|&id| id > 0) {
        req["message_thread_id"] = json!(tid);
    }
    req
}

struct TdFfi {
    _lib: Library,
    create_client_id: unsafe extern "C" fn() -> c_int,
    send: unsafe extern "C" fn(c_int, *const c_char),
    receive: unsafe extern "C" fn(c_double) -> *const c_char,
    execute: unsafe extern "C" fn(*const c_char) -> *const c_char,
}

unsafe impl Send for TdFfi {}
unsafe impl Sync for TdFfi {}

impl TdFfi {
    fn load(path: &Path) -> Result<Self, String> {
        unsafe {
            #[cfg(target_os = "windows")]
            {
                use std::os::windows::ffi::OsStrExt;
                extern "system" {
                    fn SetDllDirectoryW(lpPathName: *const u16) -> i32;
                }
                if let Some(parent) = path.parent() {
                    let wide: Vec<u16> = parent.as_os_str().encode_wide().chain(std::iter::once(0)).collect();
                    let _ = SetDllDirectoryW(wide.as_ptr());
                    // Also check sibling ../jre/bin where MSVCP140/VCRUNTIME140 live
                    let res_dir = parent.parent();
                    if let Some(rdir) = res_dir {
                        let jre_bin = rdir.join("jre").join("bin");
                        if jre_bin.is_dir() && !parent.join("VCRUNTIME140.dll").is_file() {
                            let jw: Vec<u16> = jre_bin.as_os_str().encode_wide().chain(std::iter::once(0)).collect();
                            let _ = SetDllDirectoryW(jw.as_ptr());
                        }
                    }
                }
            }
            let lib = Library::new(path).map_err(|e| format!("Falha carregando TDLib: {e}"))?;
            let create_client_id = *lib
                .get::<unsafe extern "C" fn() -> c_int>(b"td_create_client_id\0")
                .map_err(|e| format!("Símbolo td_create_client_id ausente: {e}"))?;
            let send = *lib
                .get::<unsafe extern "C" fn(c_int, *const c_char)>(b"td_send\0")
                .map_err(|e| format!("Símbolo td_send ausente: {e}"))?;
            let receive = *lib
                .get::<unsafe extern "C" fn(c_double) -> *const c_char>(b"td_receive\0")
                .map_err(|e| format!("Símbolo td_receive ausente: {e}"))?;
            let execute = *lib
                .get::<unsafe extern "C" fn(*const c_char) -> *const c_char>(b"td_execute\0")
                .map_err(|e| format!("Símbolo td_execute ausente: {e}"))?;
            Ok(Self {
                _lib: lib,
                create_client_id,
                send,
                receive,
                execute,
            })
        }
    }

    fn execute_json(&self, req: &Value) -> Result<Value, String> {
        let s = serde_json::to_string(req).map_err(|e| e.to_string())?;
        let c = CString::new(s).map_err(|e| e.to_string())?;
        unsafe {
            let ptr = (self.execute)(c.as_ptr());
            if ptr.is_null() {
                return Err("td_execute retornou nulo".into());
            }
            let out = CStr::from_ptr(ptr).to_string_lossy().into_owned();
            serde_json::from_str(&out).map_err(|e| format!("JSON TDLib inválido: {e}"))
        }
    }

    fn send_json(&self, client_id: c_int, req: &Value) -> Result<(), String> {
        let s = serde_json::to_string(req).map_err(|e| e.to_string())?;
        let c = CString::new(s).map_err(|e| e.to_string())?;
        unsafe {
            (self.send)(client_id, c.as_ptr());
        }
        Ok(())
    }

    fn receive_json(&self, timeout_sec: f64) -> Option<Value> {
        unsafe {
            let ptr = (self.receive)(timeout_sec);
            if ptr.is_null() {
                return None;
            }
            let out = CStr::from_ptr(ptr).to_string_lossy().into_owned();
            serde_json::from_str(&out).ok()
        }
    }
}

pub struct TdlibClient {
    ffi: Arc<Mutex<Option<TdFfi>>>,
    client_id: Arc<Mutex<Option<c_int>>>,
    lib_path: Arc<Mutex<String>>,
    version: Arc<Mutex<String>>,
    auth_state: Arc<Mutex<String>>,
    pub session_dir: PathBuf,
}

impl TdlibClient {
    pub fn new(session_dir: PathBuf) -> Self {
        Self {
            ffi: Arc::new(Mutex::new(None)),
            client_id: Arc::new(Mutex::new(None)),
            lib_path: Arc::new(Mutex::new(String::new())),
            version: Arc::new(Mutex::new(String::new())),
            auth_state: Arc::new(Mutex::new("disconnected".into())),
            session_dir,
        }
    }

    pub fn ensure_loaded(&self) -> Result<(String, String), String> {
        let mut guard = self.ffi.lock().map_err(|_| "TDLib lock poisoned")?;
        if guard.is_some() {
            return Ok((
                self.lib_path.lock().unwrap().clone(),
                self.version.lock().unwrap().clone(),
            ));
        }
        let candidates = tdlib_candidates();
        let mut last_err = String::from("libtdjson/tdjson.dll não encontrada nos recursos ou PATH.");
        for cand in candidates {
            match TdFfi::load(&cand) {
                Ok(ffi) => {
                    let _ = ffi.execute_json(&json!({
                        "@type": "setLogVerbosityLevel",
                        "new_verbosity_level": 1
                    }));
                    let ver = ffi
                        .execute_json(&json!({ "@type": "getOption", "name": "version" }))
                        .ok()
                        .and_then(|v| v.get("value").and_then(|s| s.as_str()).map(|s| s.to_string()))
                        .unwrap_or_else(|| "unknown".into());
                    let pstr = cand.to_string_lossy().into_owned();
                    *self.lib_path.lock().unwrap() = pstr.clone();
                    *self.version.lock().unwrap() = ver.clone();
                    *guard = Some(ffi);
                    return Ok((pstr, ver));
                }
                Err(e) => last_err = e,
            }
        }
        Err(last_err)
    }

    pub fn start_session(&self, api_id: i32, api_hash: &str) -> Result<Value, String> {
        self.ensure_loaded()?;
        let _ = std::fs::create_dir_all(&self.session_dir);
        let guard = self.ffi.lock().map_err(|_| "TDLib lock poisoned")?;
        let ffi = guard.as_ref().ok_or("TDLib não carregada")?;
        let mut cid_guard = self.client_id.lock().unwrap();
        let cid = match *cid_guard {
            Some(existing) => existing,
            None => {
                let c = unsafe { (ffi.create_client_id)() };
                *cid_guard = Some(c);
                c
            }
        };
        ffi.send_json(
            cid,
            &json!({
                "@type": "setTdlibParameters",
                "database_directory": self.session_dir.to_string_lossy(),
                "files_directory": self.session_dir.join("files").to_string_lossy(),
                "use_message_database": true,
                "use_secret_chats": false,
                "api_id": api_id,
                "api_hash": api_hash,
                "system_language_code": "pt-BR",
                "device_model": "Project Nox Desktop",
                "application_version": "0.4.1-Preview"
            }),
        )?;
        *self.auth_state.lock().unwrap() = "initializing".into();
        Ok(json!({ "clientId": cid, "state": "initializing" }))
    }

    pub fn send(&self, request: Value) -> Result<(), String> {
        let guard = self.ffi.lock().map_err(|_| "TDLib lock poisoned")?;
        let ffi = guard.as_ref().ok_or("TDLib não carregada")?;
        let cid = self.client_id.lock().unwrap().ok_or("Sessão TDLib não iniciada")?;
        ffi.send_json(cid, &request)
    }

    pub fn poll(&self, timeout_sec: f64) -> Option<Value> {
        let guard = self.ffi.lock().ok()?;
        let ffi = guard.as_ref()?;
        let ev = ffi.receive_json(timeout_sec)?;
        if let Some(t) = ev.pointer("/authorization_state/@type").and_then(|v| v.as_str()) {
            *self.auth_state.lock().unwrap() = t.to_string();
        }
        Some(ev)
    }

    pub fn is_premium(&self) -> bool {
        let Ok(guard) = self.ffi.lock() else { return false; };
        let Some(ffi) = guard.as_ref() else { return false; };
        ffi.execute_json(&json!({ "@type": "getOption", "name": "is_premium" }))
            .ok()
            .and_then(|v| v.get("value").and_then(|b| b.as_bool()))
            .unwrap_or(false)
    }

    pub fn probe(&self) -> TdlibProbe {
        let session_db_present = self.session_dir.join("td.binlog").exists();
        match self.ensure_loaded() {
            Ok((path, ver)) => {
                let auth = self.auth_state.lock().unwrap().clone();
                let authenticated = auth == "authorizationStateReady";
                TdlibProbe {
                    library_loaded: true,
                    library_path: path,
                    tdlib_version: ver.clone(),
                    session_db_present,
                    authenticated,
                    auth_state: auth,
                    detail: format!("TDLib nativa v{ver} carregada e pronta. Configure API ID/Hash para conectar sua conta."),
                }
            }
            Err(e) => TdlibProbe {
                library_loaded: false,
                library_path: String::new(),
                tdlib_version: String::new(),
                session_db_present,
                authenticated: false,
                auth_state: "unavailable".into(),
                detail: e,
            },
        }
    }
}

pub fn tdlib_candidates() -> Vec<PathBuf> {
    let mut cands = Vec::new();
    #[cfg(target_os = "linux")]
    let name = "libtdjson.so";
    #[cfg(target_os = "windows")]
    let name = "tdjson.dll";
    #[cfg(target_os = "macos")]
    let name = "libtdjson.dylib";

    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            cands.push(dir.join(name));
            cands.push(dir.join("lib").join(name));
            cands.push(dir.join("resources").join("tdlib").join(name));
            cands.push(dir.join("../lib").join(name));
            cands.push(dir.join("../share/project-nox-desktop/resources/tdlib").join(name));
        }
    }
    if let Ok(appdir) = std::env::var("APPDIR") {
        cands.push(PathBuf::from(&appdir).join("usr/lib").join(name));
        cands.push(PathBuf::from(&appdir).join("usr/lib/tdlib").join(name));
        cands.push(PathBuf::from(&appdir).join("usr/bin/resources/tdlib").join(name));
        cands.push(PathBuf::from(&appdir).join("usr/share/project-nox-desktop/resources/tdlib").join(name));
    }
    #[cfg(target_os = "linux")]
    {
        cands.push(PathBuf::from("/app/lib").join(name));
        cands.push(PathBuf::from("/app/share/project-nox-desktop/resources/tdlib").join(name));
    }
    cands.push(PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("resources").join("tdlib").join(name));
    cands.push(PathBuf::from(name));
    cands
}

pub fn probe_tdlib(session_dir: &Path) -> TdlibProbe {
    let client = TdlibClient::new(session_dir.to_path_buf());
    client.probe()
}

pub const TELEGRAM_STATE_KEYS: &[&str] = &[
    "tg.lastIndexMessageId",
    "tg.extensionChannelsJson",
    "tg.extensionWorksJson",
    "tg.extensionSchemaVersion",
    "tg.cloudHistoryJson",
    "tg.localCloudUploadQueueJson",
    "tg.localCloudSyncedHashesJson",
    "tg.cloudWorkDestinationsJson",
    "tg.cloudKnownTopicsJson",
    "tg.autoSyncMangaIds",
];

pub fn load_persisted_state_summary(db: &crate::db::AppDb) -> Value {
    let mut map = serde_json::Map::new();
    for key in TELEGRAM_STATE_KEYS {
        let raw = db.get_setting(key).ok().flatten().unwrap_or_default();
        map.insert((*key).to_string(), Value::String(raw));
    }
    Value::Object(map)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn skipped_same_language_uploads_original_once() {
        let p = plan_cloud_upload(TelegramUploadMode::Both, true, true);
        assert!(p.skipped_same_language);
        assert!(p.upload_original);
        assert!(!p.upload_translated);
        assert_eq!(p.status_tag, "SKIPPED_SAME_LANGUAGE");
    }

    #[test]
    fn both_preserves_local_when_translation_fails() {
        let p = plan_cloud_upload(TelegramUploadMode::Both, false, false);
        assert!(p.upload_original);
        assert!(!p.upload_translated);
        assert!(!p.delete_local_after_verify);
    }

    #[test]
    fn forum_topic_routing_and_tdlib_message_thread_id() {
        let p_work = plan_cloud_upload_with_topic(
            TelegramUploadMode::Original, true, false, TelegramTopicMode::AutoByWork, Some(42),
        );
        assert_eq!(p_work.message_thread_id, Some(42));
        assert_eq!(p_work.topic_routing, "WORK_TOPIC:42");

        let p_media = plan_cloud_upload_with_topic(
            TelegramUploadMode::Original, true, false, TelegramTopicMode::AutoByMedia, None,
        );
        assert_eq!(p_media.topic_routing, "MEDIA_TOPIC:AUTO_CREATE");

        let p_manual = plan_cloud_upload_with_topic(
            TelegramUploadMode::Original, true, false, TelegramTopicMode::Manual, Some(-1),
        );
        assert_eq!(p_manual.message_thread_id, None);
        assert_eq!(p_manual.topic_routing, "MAIN_CHAT");

        let req = build_send_document_request(-100123456, Some(77), "/tmp/ch1.cbz", "Cap 1");
        assert_eq!(req["message_thread_id"], 77);
        let req_main = build_send_document_request(-100123456, None, "/tmp/ch1.cbz", "Cap 1");
        assert!(req_main.get("message_thread_id").is_none());
    }
}
