//! Native embedded `libmpv` FFI integration (`client.h` + `render.h` software rendering API)
//! loaded dynamically via `libloading` so:
//! - On Linux AppImage: loads bundled `$APPDIR/usr/lib/mpv/libmpv.so.2` first (zero host `mpv` needed!).
//! - On Linux Flatpak: loads bundled `/app/lib/mpv/libmpv.so.2`.
//! - On Windows: loads bundled `libmpv-2.dll` beside `project-nox-desktop.exe`.
//! - Forces `LC_NUMERIC=C` on Unix so `mpv_create()` never returns NULL under `pt_BR.UTF-8`/`en_CA.UTF-8`.
//! - Tracks `frame_seq` so `mpv_get_frame(last_seq)` skips copying unchanged frames across IPC.

use libloading::Library;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

// Opaque C handles
#[repr(C)]
struct MpvHandle(c_void);
#[repr(C)]
struct MpvRenderContext(c_void);

#[repr(C)]
struct MpvRenderParam {
    param_type: c_int,
    data: *mut c_void,
}

const MPV_FORMAT_STRING: c_int = 1;
const MPV_FORMAT_FLAG: c_int = 3;
const MPV_FORMAT_INT64: c_int = 4;
const MPV_FORMAT_DOUBLE: c_int = 5;

const MPV_RENDER_PARAM_API_TYPE: c_int = 1;
const MPV_RENDER_PARAM_SW_SIZE: c_int = 17;
const MPV_RENDER_PARAM_SW_FORMAT: c_int = 18;
const MPV_RENDER_PARAM_SW_STRIDE: c_int = 19;
const MPV_RENDER_PARAM_SW_POINTER: c_int = 20;

const DEFAULT_FRAME_W: usize = 1280;
const DEFAULT_FRAME_H: usize = 720;

type FnCreate = unsafe extern "C" fn() -> *mut MpvHandle;
type FnInitialize = unsafe extern "C" fn(*mut MpvHandle) -> c_int;
type FnTerminateDestroy = unsafe extern "C" fn(*mut MpvHandle);
type FnSetOptionString = unsafe extern "C" fn(*mut MpvHandle, *const c_char, *const c_char) -> c_int;
type FnCommand = unsafe extern "C" fn(*mut MpvHandle, *mut *const c_char) -> c_int;
type FnGetProperty = unsafe extern "C" fn(*mut MpvHandle, *const c_char, c_int, *mut c_void) -> c_int;
type FnSetPropertyString = unsafe extern "C" fn(*mut MpvHandle, *const c_char, *const c_char) -> c_int;
type FnFree = unsafe extern "C" fn(*mut c_void);
type FnRenderCreate =
    unsafe extern "C" fn(*mut *mut MpvRenderContext, *mut MpvHandle, *mut MpvRenderParam) -> c_int;
type FnRenderFree = unsafe extern "C" fn(*mut MpvRenderContext);
type FnRender = unsafe extern "C" fn(*mut MpvRenderContext, *mut MpvRenderParam) -> c_int;

/// `libmpv` aborts `mpv_create()` returning NULL if `LC_NUMERIC` is not `"C"`.
/// Called once at application startup AND right before `mpv_create()`.
#[cfg(unix)]
pub fn ensure_c_numeric_locale() {
    unsafe {
        libc::setlocale(libc::LC_NUMERIC, b"C\0".as_ptr() as *const c_char);
    }
}

#[cfg(not(unix))]
pub fn ensure_c_numeric_locale() {}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackInfo {
    pub id: i64,
    pub title: String,
    pub lang: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EmbeddedPlayerStatus {
    pub embedded_available: bool,
    pub backend_name: String,
    pub playing: bool,
    pub paused: bool,
    pub title: String,
    pub position_sec: f64,
    pub duration_sec: f64,
    pub volume: f64,
    pub muted: bool,
    pub speed: f64,
    pub hwdec_current: String,
    pub width: usize,
    pub height: usize,
    pub frame_seq: u64,
    pub audio_tracks: Vec<TrackInfo>,
    pub subtitle_tracks: Vec<TrackInfo>,
    pub active_audio: i64,
    pub active_sub: i64,
    pub error: Option<String>,
}

impl Default for EmbeddedPlayerStatus {
    fn default() -> Self {
        Self {
            embedded_available: false,
            backend_name: "libmpv".into(),
            playing: false,
            paused: true,
            title: String::new(),
            position_sec: 0.0,
            duration_sec: 0.0,
            volume: 100.0,
            muted: false,
            speed: 1.0,
            hwdec_current: "auto".into(),
            width: 0,
            height: 0,
            frame_seq: 0,
            audio_tracks: vec![],
            subtitle_tracks: vec![],
            active_audio: -1,
            active_sub: -1,
            error: None,
        }
    }
}

pub struct FrameBuffer {
    pub seq: u64,
    pub width: usize,
    pub height: usize,
    pub rgba: Vec<u8>,
}

struct MpvRuntime {
    _lib: Library,
    ctx: *mut MpvHandle,
    render_ctx: *mut MpvRenderContext,
    fn_terminate: FnTerminateDestroy,
    fn_render_free: FnRenderFree,
    fn_command: FnCommand,
    fn_get_prop: FnGetProperty,
    fn_set_prop_str: FnSetPropertyString,
    fn_free: FnFree,
    fn_render: FnRender,
    title: String,
    playing: bool,
}

unsafe impl Send for MpvRuntime {}

impl Drop for MpvRuntime {
    fn drop(&mut self) {
        unsafe {
            if !self.render_ctx.is_null() {
                (self.fn_render_free)(self.render_ctx);
                self.render_ctx = std::ptr::null_mut();
            }
            if !self.ctx.is_null() {
                (self.fn_terminate)(self.ctx);
                self.ctx = std::ptr::null_mut();
            }
        }
    }
}

#[cfg(target_os = "linux")]
fn find_libmpv_candidates_for(appdir: Option<&Path>, exe_dir: Option<&Path>) -> Vec<PathBuf> {
    let mut out = Vec::new();
    if let Some(base) = appdir {
        if !base.as_os_str().is_empty() {
            out.push(base.join("usr/lib/mpv/libmpv.so.2"));
            out.push(base.join("usr/lib/mpv/libmpv.so.1"));
            out.push(base.join("usr/lib/mpv/libmpv.so"));
            out.push(base.join("usr/lib/libmpv.so.2"));
            out.push(base.join("usr/lib/libmpv.so"));
        }
    }
    // Flatpak bundled paths
    out.push(PathBuf::from("/app/lib/mpv/libmpv.so.2"));
    out.push(PathBuf::from("/app/lib/libmpv.so.2"));
    if let Some(dir) = exe_dir {
        out.push(dir.join("../lib/mpv/libmpv.so.2"));
        out.push(dir.join("../lib/mpv/libmpv.so.1"));
        out.push(dir.join("../lib/mpv/libmpv.so"));
        out.push(dir.join("../lib/libmpv.so.2"));
        out.push(dir.join("../lib/libmpv.so"));
        out.push(dir.join("libmpv.so.2"));
        out.push(dir.join("libmpv.so.1"));
        out.push(dir.join("libmpv.so"));
    }
    // System fallback paths
    out.push(PathBuf::from("libmpv.so.2"));
    out.push(PathBuf::from("libmpv.so.1"));
    out.push(PathBuf::from("libmpv.so"));
    out
}

#[cfg(target_os = "windows")]
fn find_libmpv_candidates_for(_appdir: Option<&Path>, exe_dir: Option<&Path>) -> Vec<PathBuf> {
    let mut out = Vec::new();
    if let Some(dir) = exe_dir {
        out.push(dir.join("libmpv-2.dll"));
        out.push(dir.join("mpv-2.dll"));
        out.push(dir.join("libmpv.dll"));
    }
    out.push(PathBuf::from("libmpv-2.dll"));
    out.push(PathBuf::from("mpv-2.dll"));
    out
}

#[cfg(not(any(target_os = "linux", target_os = "windows")))]
fn find_libmpv_candidates_for(_appdir: Option<&Path>, _exe_dir: Option<&Path>) -> Vec<PathBuf> {
    vec![PathBuf::from("libmpv.dylib"), PathBuf::from("libmpv.so.2")]
}

fn find_libmpv_candidates() -> Vec<PathBuf> {
    let appdir = std::env::var_os("APPDIR").filter(|s| !s.is_empty()).map(PathBuf::from);
    let exe_dir = std::env::current_exe()
        .ok()
        .and_then(|exe| exe.parent().map(Path::to_path_buf));
    find_libmpv_candidates_for(appdir.as_deref(), exe_dir.as_deref())
}

fn format_candidate_errors(attempts: &[(PathBuf, bool, String)]) -> String {
    if attempts.is_empty() {
        return "libmpv não encontrada".into();
    }
    // Surface real dlopen failures on files that EXIST on disk (especially bundled .so)
    // FIRST so missing-file system fallbacks never hide the root cause.
    let mut ordered: Vec<&(PathBuf, bool, String)> = Vec::with_capacity(attempts.len());
    for entry in attempts.iter().filter(|e| e.1) {
        ordered.push(entry);
    }
    for entry in attempts.iter().filter(|e| !e.1) {
        ordered.push(entry);
    }
    ordered
        .into_iter()
        .map(|(p, _, err)| format!("{}: {err}", p.display()))
        .collect::<Vec<_>>()
        .join(" | ")
}

fn is_mpv_conf_key_allowed(raw_key: &str, allow_scripts: bool) -> bool {
    let key = raw_key.trim().trim_start_matches('-').to_ascii_lowercase();
    if key.is_empty() {
        return false;
    }
    const ALWAYS_BLOCKED: &[&str] = &[
        "run",
        "include",
        "input-ipc-server",
        "input-ipc-client",
        "input-conf",
        "config",
        "config-dir",
        "log-file",
        "dump-stats",
        "load-auto-profiles",
        "ytdl",
        "ytdl-raw-options",
        "ytdl-format",
        "terminal",
        "input-terminal",
        "ao-pcm-file",
        "o",
        "of",
        "ovc",
        "oac",
        "ofopts",
        "ovcopts",
        "oacopts",
        // Embedded sw render context requires vo=libmpv; overriding breaks frames
        "vo",
        "gpu-api",
        "gpu-context",
    ];
    if ALWAYS_BLOCKED.contains(&key.as_str())
        || key.starts_with("ytdl-")
        || key.starts_with("input-ipc-")
    {
        return false;
    }
    let is_script_opt = key.starts_with("script")
        || key.starts_with("load-script")
        || key == "osc";
    if is_script_opt && !allow_scripts {
        return false;
    }
    true
}

fn resolve_anime4k_shaders(mode: &str, shaders_dir: Option<&Path>) -> (Vec<PathBuf>, Option<String>) {
    let norm = mode.trim().to_ascii_uppercase();
    if norm.is_empty() || norm == "OFF" || norm == "NONE" {
        return (Vec::new(), None);
    }
    let Some(dir) = shaders_dir else {
        return (
            Vec::new(),
            Some(format!("Anime4K ({norm}) solicitado, mas diretório de shaders não configurado.")),
        );
    };
    if !dir.is_dir() {
        return (
            Vec::new(),
            Some(format!(
                "Anime4K ({norm}) solicitado, mas pasta de shaders não existe: {}",
                dir.display()
            )),
        );
    }
    let mut all_glsl: Vec<PathBuf> = match std::fs::read_dir(dir) {
        Ok(rd) => rd
            .filter_map(|e| e.ok().map(|x| x.path()))
            .filter(|p| {
                p.is_file()
                    && p.extension()
                        .and_then(|e| e.to_str())
                        .map(|s| s.eq_ignore_ascii_case("glsl"))
                        .unwrap_or(false)
            })
            .collect(),
        Err(e) => {
            return (
                Vec::new(),
                Some(format!("Falha ao ler shaders em {}: {e}", dir.display())),
            );
        }
    };
    all_glsl.sort();
    if all_glsl.is_empty() {
        return (
            Vec::new(),
            Some(format!(
                "Anime4K ({norm}) solicitado, mas nenhum arquivo .glsl encontrado em {}.",
                dir.display()
            )),
        );
    }

    let preferred_names: &[&str] = match norm.as_str() {
        "FAST" => &[
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_M.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
            "Anime4K_Upscale_CNN_x2_S.glsl",
        ],
        "QUALITY" => &[
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_VL.glsl",
            "Anime4K_Upscale_CNN_x2_VL.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
        ],
        _ => &[],
    };

    let mut picked = Vec::new();
    for want in preferred_names {
        if let Some(found) = all_glsl.iter().find(|p| {
            p.file_name()
                .and_then(|n| n.to_str())
                .map(|s| s.eq_ignore_ascii_case(want))
                .unwrap_or(false)
        }) {
            picked.push(found.clone());
        }
    }
    if picked.is_empty() {
        picked = all_glsl;
    }
    (picked, None)
}

fn join_shader_paths(paths: &[PathBuf]) -> String {
    let sep = if cfg!(windows) { ";" } else { ":" };
    paths
        .iter()
        .map(|p| p.to_string_lossy().into_owned())
        .collect::<Vec<_>>()
        .join(sep)
}

pub fn is_libmpv_available() -> Option<PathBuf> {
    for cand in find_libmpv_candidates() {
        if cand.is_file() {
            return Some(cand);
        }
    }
    None
}

pub struct EmbeddedMpvController {
    runtime: Arc<Mutex<Option<MpvRuntime>>>,
    frame: Arc<Mutex<FrameBuffer>>,
    frame_seq: Arc<AtomicU64>,
    render_running: Arc<AtomicBool>,
    target_w: Arc<AtomicUsize>,
    target_h: Arc<AtomicUsize>,
    loaded_path: Arc<Mutex<Option<String>>>,
    last_error: Arc<Mutex<Option<String>>>,
    candidate_errors: Arc<Mutex<HashMap<String, Option<String>>>>,
    shaders_dir: Arc<Mutex<Option<PathBuf>>>,
    notes: Arc<Mutex<Vec<String>>>,
    pub backend_path: Option<String>,
}

impl EmbeddedMpvController {
    pub fn new() -> Self {
        let found = is_libmpv_available().map(|p| p.to_string_lossy().to_string());
        Self {
            runtime: Arc::new(Mutex::new(None)),
            frame: Arc::new(Mutex::new(FrameBuffer {
                seq: 0,
                width: 0,
                height: 0,
                rgba: Vec::new(),
            })),
            frame_seq: Arc::new(AtomicU64::new(0)),
            render_running: Arc::new(AtomicBool::new(false)),
            target_w: Arc::new(AtomicUsize::new(DEFAULT_FRAME_W)),
            target_h: Arc::new(AtomicUsize::new(DEFAULT_FRAME_H)),
            loaded_path: Arc::new(Mutex::new(None)),
            last_error: Arc::new(Mutex::new(None)),
            candidate_errors: Arc::new(Mutex::new(HashMap::new())),
            shaders_dir: Arc::new(Mutex::new(None)),
            notes: Arc::new(Mutex::new(Vec::new())),
            backend_path: found,
        }
    }

    pub fn set_shaders_dir(&self, dir: PathBuf) {
        if let Ok(mut g) = self.shaders_dir.lock() {
            *g = Some(dir);
        }
    }

    pub fn diagnostics(&self) -> serde_json::Value {
        let initialized = self.runtime.lock().map(|g| g.is_some()).unwrap_or(false);
        let loaded = self.loaded_path.lock().ok().and_then(|g| g.clone());
        let appdir_path = std::env::var_os("APPDIR").filter(|s| !s.is_empty()).map(PathBuf::from);
        let exe_dir_path = std::env::current_exe()
            .ok()
            .and_then(|p| p.parent().map(Path::to_path_buf));
        let cands = find_libmpv_candidates_for(appdir_path.as_deref(), exe_dir_path.as_deref());

        let mut cached_errs = self
            .candidate_errors
            .lock()
            .map(|g| g.clone())
            .unwrap_or_default();

        // If neither initialized nor previously attempted, probe candidates once so
        // diagnostics surfaces the exact dlopen error without creating an mpv handle.
        if !initialized && cached_errs.is_empty() {
            let mut probe_map = HashMap::new();
            for cand in &cands {
                let key = cand.to_string_lossy().to_string();
                match unsafe { Library::new(cand) } {
                    Ok(_lib) => {
                        probe_map.insert(key, None);
                        break;
                    }
                    Err(e) => {
                        probe_map.insert(key, Some(e.to_string()));
                    }
                }
            }
            if let Ok(mut g) = self.candidate_errors.lock() {
                *g = probe_map.clone();
            }
            cached_errs = probe_map;
        }

        let cand_entries: Vec<serde_json::Value> = cands
            .iter()
            .map(|cand| {
                let key = cand.to_string_lossy().to_string();
                let dlopen_err = if loaded.as_deref() == Some(key.as_str()) {
                    None
                } else {
                    cached_errs.get(&key).cloned().flatten()
                };
                serde_json::json!({
                    "path": key,
                    "exists": cand.is_file(),
                    "dlopenError": dlopen_err,
                })
            })
            .collect();

        let last_err = self.last_error.lock().ok().and_then(|g| g.clone());
        let notes = self.notes.lock().map(|g| g.clone()).unwrap_or_default();
        let backend_path = loaded.clone().or_else(|| self.backend_path.clone());
        let available = loaded.is_some()
            || cands.iter().any(|c| c.is_file())
            || cached_errs.values().any(|v| v.is_none());

        serde_json::json!({
            "available": available,
            "initialized": initialized,
            "backendPath": backend_path,
            "renderApi": "sw",
            "appdir": appdir_path.map(|p| p.to_string_lossy().to_string()),
            "exeDir": exe_dir_path.map(|p| p.to_string_lossy().to_string()),
            "candidates": cand_entries,
            "lastError": last_err,
            "notes": notes,
        })
    }

    pub fn set_render_size(&self, w: usize, h: usize) {
        let cw = w.clamp(320, 3840) & !1;
        let ch = h.clamp(180, 2160) & !1;
        self.target_w.store(cw, Ordering::Relaxed);
        self.target_h.store(ch, Ordering::Relaxed);
    }

    pub fn snapshot_frame(&self) -> (usize, usize, Vec<u8>) {
        if let Ok(g) = self.frame.lock() {
            (g.width, g.height, g.rgba.clone())
        } else {
            (0, 0, Vec::new())
        }
    }

    pub fn snapshot_frame_since(&self, last_seq: u64) -> Option<(u64, usize, usize, Vec<u8>)> {
        let cur = self.frame_seq.load(Ordering::Acquire);
        if cur == 0 || cur == last_seq {
            return None;
        }
        let g = self.frame.lock().ok()?;
        if g.seq == last_seq || g.width == 0 || g.height == 0 || g.rgba.is_empty() {
            return None;
        }
        Some((g.seq, g.width, g.height, g.rgba.clone()))
    }

    pub fn current_frame_seq(&self) -> u64 {
        self.frame_seq.load(Ordering::Acquire)
    }

    pub fn ensure_initialized(&self) -> Result<(), String> {
        let mut guard = self.runtime.lock().map_err(|_| "MPV lock poisoned")?;
        if guard.is_some() {
            return Ok(());
        }
        // Guarantee C numeric locale right before creating the mpv handle (critical on pt_BR / en_CA!)
        ensure_c_numeric_locale();

        let mut attempts: Vec<(PathBuf, bool, String)> = Vec::new();
        let mut err_map: HashMap<String, Option<String>> = HashMap::new();
        let mut loaded_lib: Option<Library> = None;
        let mut loaded_name = String::new();
        for cand in find_libmpv_candidates() {
            let exists = cand.is_file();
            let key = cand.to_string_lossy().to_string();
            match unsafe { Library::new(&cand) } {
                Ok(lib) => {
                    err_map.insert(key.clone(), None);
                    loaded_name = key;
                    loaded_lib = Some(lib);
                    break;
                }
                Err(e) => {
                    let msg = e.to_string();
                    err_map.insert(key, Some(msg.clone()));
                    attempts.push((cand, exists, msg));
                }
            }
        }
        if let Ok(mut g) = self.candidate_errors.lock() {
            *g = err_map;
        }
        let lib = match loaded_lib {
            Some(l) => l,
            None => {
                let detail = format_candidate_errors(&attempts);
                let full_err = format!("libmpv indisponível ({detail})");
                if let Ok(mut g) = self.last_error.lock() {
                    *g = Some(full_err.clone());
                }
                return Err(full_err);
            }
        };

        unsafe {
            let fn_create: FnCreate = *lib.get::<FnCreate>(b"mpv_create\0").map_err(|e| e.to_string())?;
            let fn_init: FnInitialize = *lib.get::<FnInitialize>(b"mpv_initialize\0").map_err(|e| e.to_string())?;
            let fn_terminate: FnTerminateDestroy = *lib.get::<FnTerminateDestroy>(b"mpv_terminate_destroy\0").map_err(|e| e.to_string())?;
            let fn_opt: FnSetOptionString = *lib.get::<FnSetOptionString>(b"mpv_set_option_string\0").map_err(|e| e.to_string())?;
            let fn_command: FnCommand = *lib.get::<FnCommand>(b"mpv_command\0").map_err(|e| e.to_string())?;
            let fn_get_prop: FnGetProperty = *lib.get::<FnGetProperty>(b"mpv_get_property\0").map_err(|e| e.to_string())?;
            let fn_set_prop_str: FnSetPropertyString = *lib.get::<FnSetPropertyString>(b"mpv_set_property_string\0").map_err(|e| e.to_string())?;
            let fn_free: FnFree = *lib.get::<FnFree>(b"mpv_free\0").map_err(|e| e.to_string())?;
            let fn_render_create: FnRenderCreate = *lib.get::<FnRenderCreate>(b"mpv_render_context_create\0").map_err(|e| e.to_string())?;
            let fn_render_free: FnRenderFree = *lib.get::<FnRenderFree>(b"mpv_render_context_free\0").map_err(|e| e.to_string())?;
            let fn_render: FnRender = *lib.get::<FnRender>(b"mpv_render_context_render\0").map_err(|e| e.to_string())?;

            let ctx = fn_create();
            if ctx.is_null() {
                let err = "mpv_create retornou nulo".to_string();
                if let Ok(mut g) = self.last_error.lock() {
                    *g = Some(err.clone());
                }
                return Err(err);
            }

            let set_opt = |k: &str, v: &str| {
                if let (Ok(ck), Ok(cv)) = (CString::new(k), CString::new(v)) {
                    fn_opt(ctx, ck.as_ptr(), cv.as_ptr());
                }
            };
            set_opt("vo", "libmpv");
            set_opt("hwdec", "auto-copy");
            set_opt("audio-display", "no");
            set_opt("keep-open", "yes");
            set_opt("terminal", "no");
            set_opt("msg-level", "all=error");
            set_opt("sub-auto", "fuzzy");
            set_opt("sub-visibility", "yes");
            set_opt("sub-pos", "80");
            set_opt("slang", "pt-BR,por,pt,en,eng");
            set_opt("alang", "jpn,ja,pt-BR,por,pt,en,eng");
            set_opt("sid", "auto");
            set_opt("aid", "auto");
            set_opt("osd-level", "0");
            set_opt("ytdl", "no");
            set_opt("cache", "yes");
            set_opt("demuxer-max-bytes", "64MiB");
            set_opt("network-timeout", "20");

            let rc = fn_init(ctx);
            if rc < 0 {
                fn_terminate(ctx);
                let err = format!("mpv_initialize falhou (code {rc})");
                if let Ok(mut g) = self.last_error.lock() {
                    *g = Some(err.clone());
                }
                return Err(err);
            }

            let api_sw = CString::new("sw").unwrap();
            let mut params = [
                MpvRenderParam {
                    param_type: MPV_RENDER_PARAM_API_TYPE,
                    data: api_sw.as_ptr() as *mut c_void,
                },
                MpvRenderParam {
                    param_type: 0,
                    data: std::ptr::null_mut(),
                },
            ];
            let mut render_ctx: *mut MpvRenderContext = std::ptr::null_mut();
            let rrc = fn_render_create(&mut render_ctx, ctx, params.as_mut_ptr());
            if rrc < 0 || render_ctx.is_null() {
                fn_terminate(ctx);
                let err = format!("mpv_render_context_create (sw) falhou (code {rrc}) — {loaded_name}");
                if let Ok(mut g) = self.last_error.lock() {
                    *g = Some(err.clone());
                }
                return Err(err);
            }

            if let Ok(mut g) = self.loaded_path.lock() {
                *g = Some(loaded_name.clone());
            }
            if let Ok(mut g) = self.last_error.lock() {
                *g = None;
            }
            *guard = Some(MpvRuntime {
                _lib: lib,
                ctx,
                render_ctx,
                fn_terminate,
                fn_render_free,
                fn_command,
                fn_get_prop,
                fn_set_prop_str,
                fn_free,
                fn_render,
                title: String::new(),
                playing: false,
            });
        }
        Ok(())
    }

    pub fn apply_preferences(&self, prefs: &HashMap<String, String>) {
        let configured = self.shaders_dir.lock().ok().and_then(|g| g.clone());
        self.apply_preferences_with_dir(prefs, configured.as_deref());
    }

    pub fn apply_preferences_with_dir(
        &self,
        prefs: &HashMap<String, String>,
        shaders_dir: Option<&Path>,
    ) {
        let get_str = |keys: &[&str]| -> Option<String> {
            for k in keys {
                if let Some(raw) = prefs.get(*k) {
                    return serde_json::from_str::<String>(raw)
                        .ok()
                        .or_else(|| Some(raw.trim_matches('"').to_string()));
                }
            }
            None
        };
        let get_bool = |keys: &[&str]| -> Option<bool> {
            for k in keys {
                if let Some(raw) = prefs.get(*k) {
                    if let Ok(b) = serde_json::from_str::<bool>(raw) {
                        return Some(b);
                    }
                    let low = raw.trim().trim_matches('"').to_ascii_lowercase();
                    if low == "true" || low == "yes" || low == "1" {
                        return Some(true);
                    }
                    if low == "false" || low == "no" || low == "0" {
                        return Some(false);
                    }
                }
            }
            None
        };
        let get_num = |keys: &[&str]| -> Option<f64> {
            for k in keys {
                if let Some(raw) = prefs.get(*k) {
                    if let Ok(n) = serde_json::from_str::<f64>(raw) {
                        return Some(n);
                    }
                    if let Ok(n) = raw.trim().trim_matches('"').parse::<f64>() {
                        return Some(n);
                    }
                }
            }
            None
        };

        let mut new_notes: Vec<String> = Vec::new();
        let gpu_next_req = get_bool(&["player.gpuNext", "player.gpu_next"]).unwrap_or(false);
        if gpu_next_req {
            new_notes.push(
                "gpu-next solicitado, porém o renderizador embutido usa API de software (vo=libmpv, sw); mantendo fallback seguro em software sem trocar vo/gpu-api.".into(),
            );
        }

        let pref_shaders_dir = get_str(&["player.shadersDir", "player.shaders_dir"])
            .filter(|s| !s.trim().is_empty())
            .map(PathBuf::from);
        let appdir_shaders = std::env::var_os("APPDIR")
            .filter(|s| !s.is_empty())
            .map(|a| PathBuf::from(a).join("usr/share/project-nox-desktop/resources/shaders"))
            .filter(|p| p.is_dir());
        let effective_shaders_dir = shaders_dir
            .or(pref_shaders_dir.as_deref())
            .or(appdir_shaders.as_deref());

        let anime4k_mode = get_str(&["player.anime4k", "player.anime4k_mode"]);
        let (anime4k_paths, anime4k_note) = match anime4k_mode.as_deref() {
            Some(m) => resolve_anime4k_shaders(m, effective_shaders_dir),
            None => (Vec::new(), None),
        };
        if let Some(n) = anime4k_note {
            new_notes.push(n);
        } else if !anime4k_paths.is_empty() {
            new_notes.push(
                "Shaders Anime4K carregados em glsl-shaders (requer backend GPU/gpu-next para execução acelerada; renderizador atual é sw).".into(),
            );
        }

        let Ok(guard) = self.runtime.lock() else {
            if let Ok(mut ng) = self.notes.lock() {
                *ng = new_notes;
            }
            return;
        };
        let Some(rt) = guard.as_ref() else {
            if let Ok(mut ng) = self.notes.lock() {
                *ng = new_notes;
            }
            return;
        };
        unsafe {
            let set_str = |k: &str, v: &str| {
                if let (Ok(ck), Ok(cv)) = (CString::new(k), CString::new(v)) {
                    (rt.fn_set_prop_str)(rt.ctx, ck.as_ptr(), cv.as_ptr());
                }
            };
            let run_vf = |op: &str, filter: &str| {
                if let (Ok(c_vf), Ok(c_op), Ok(c_arg)) =
                    (CString::new("vf"), CString::new(op), CString::new(filter))
                {
                    let mut argv = [c_vf.as_ptr(), c_op.as_ptr(), c_arg.as_ptr(), std::ptr::null()];
                    (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                }
            };

            // Decoder & caching
            if let Some(hw) = get_bool(&["player.hwdec"]) {
                set_str("hwdec", if hw { "auto-copy" } else { "no" });
            }
            if let Some(hr) = get_bool(&["player.smoothSeek", "player.hrSeek", "player.hr_seek"]) {
                set_str("hr-seek", if hr { "yes" } else { "no" });
            }
            if let Some(sec) = get_num(&["player.cacheSec", "player.cache_sec"]) {
                let s = format!("{}", sec.clamp(10.0, 600.0).round() as i64);
                set_str("cache-secs", &s);
                set_str("demuxer-readahead-secs", &s);
            }
            if let Some(yuv) = get_bool(&["player.yuv420p", "player.use_yuv420p"]) {
                run_vf("remove", "@nox_yuv420p");
                if yuv {
                    run_vf("add", "@nox_yuv420p:format=yuv420p");
                }
            }

            // Debanding (NONE / CPU / GPU + tuning parameters)
            if let Some(deb) = get_str(&["player.debanding"]) {
                match deb.trim().to_ascii_uppercase().as_str() {
                    "NONE" | "OFF" | "" => set_str("deband", "no"),
                    "CPU" => {
                        set_str("deband", "yes");
                        set_str("deband-iterations", "2");
                        set_str("deband-threshold", "35");
                        set_str("deband-range", "16");
                        set_str("deband-grain", "4");
                    }
                    "GPU" => {
                        set_str("deband", "yes");
                        set_str("deband-iterations", "4");
                        set_str("deband-threshold", "48");
                        set_str("deband-range", "16");
                        set_str("deband-grain", "4");
                    }
                    _ => set_str("deband", "yes"),
                }
            }
            if let Some(v) = get_num(&["player.debandIterations", "player.deband_iterations"]) {
                set_str("deband-iterations", &format!("{}", v.clamp(1.0, 16.0).round() as i64));
            }
            if let Some(v) = get_num(&["player.debandThreshold", "player.deband_threshold"]) {
                set_str("deband-threshold", &format!("{}", v.clamp(0.0, 4096.0).round() as i64));
            }
            if let Some(v) = get_num(&["player.debandRange", "player.deband_range"]) {
                set_str("deband-range", &format!("{}", v.clamp(1.0, 64.0).round() as i64));
            }
            if let Some(v) = get_num(&["player.debandGrain", "player.deband_grain"]) {
                set_str("deband-grain", &format!("{}", v.clamp(0.0, 4096.0).round() as i64));
            }

            // Anime4K GLSL shaders
            if anime4k_mode.is_some() {
                if anime4k_paths.is_empty() {
                    set_str("glsl-shaders", "");
                } else {
                    set_str("glsl-shaders", &join_shader_paths(&anime4k_paths));
                }
            }

            // Audio
            if let Some(al) = get_str(&["player.audioLang", "player.audio_lang"]) {
                if !al.trim().is_empty() {
                    set_str("alang", al.trim());
                }
            }
            if let Some(pitch) = get_bool(&["player.audioPitch", "player.audio_pitch_correction"]) {
                set_str("audio-pitch-correction", if pitch { "yes" } else { "no" });
            }
            if let Some(ch) = get_str(&["player.audioChannels", "player.audio_channels"]) {
                if ["auto-safe", "auto", "stereo", "mono", "5.1", "7.1"].contains(&ch.as_str()) {
                    set_str("audio-channels", &ch);
                }
            }
            if let Some(cap) = get_num(&["player.volumeBoostCap", "player.volume_boost_cap"]) {
                set_str("volume-max", &format!("{}", cap.clamp(100.0, 300.0).round() as i64));
            }

            // Subtitles
            if let Some(sl) = get_str(&["player.subLang", "player.sub_lang"]) {
                if !sl.trim().is_empty() {
                    set_str("slang", sl.trim());
                }
            }
            if let Some(sf) = get_str(&["player.subFont", "player.sub_font"]) {
                if !sf.trim().is_empty() {
                    set_str("sub-font", sf.trim());
                }
            }
            if let Some(fs) = get_num(&["player.subFontSize", "player.sub_font_size"]) {
                set_str("sub-font-size", &format!("{}", fs.clamp(16.0, 120.0).round() as i64));
            }
            if let Some(sc) = get_num(&["player.subScale", "player.sub_scale"]) {
                set_str("sub-scale", &format!("{:.2}", sc.clamp(0.25, 4.0)));
            }
            if let Some(bs) = get_num(&["player.subBorderSize", "player.sub_border_size"]) {
                set_str("sub-border-size", &format!("{:.2}", bs.clamp(0.0, 10.0)));
            }
            if let Some(sb) = get_bool(&["player.subBold", "player.sub_bold"]) {
                set_str("sub-bold", if sb { "yes" } else { "no" });
            }
            if let Some(si) = get_bool(&["player.subItalic", "player.sub_italic"]) {
                set_str("sub-italic", if si { "yes" } else { "no" });
            }
            if let Some(sp) = get_num(&["player.subPos", "player.sub_pos"]) {
                set_str("sub-pos", &format!("{}", sp.clamp(0.0, 100.0).round() as i64));
            }
            if let Some(sd) = get_num(&["player.subDelay", "player.sub_delay"]) {
                set_str("sub-delay", &format!("{:.2}", sd.clamp(-60.0, 60.0)));
            }
            if let Some(ss) = get_num(&["player.subSpeed", "player.sub_speed"]) {
                set_str("sub-speed", &format!("{:.2}", ss.clamp(0.25, 4.0)));
            }
            if let Some(sbb) = get_bool(&["player.subBlackBars", "player.sub_black_bars"]) {
                set_str("sub-use-margins", if sbb { "yes" } else { "no" });
            }

            // Playback & video color controls
            if let Some(spd) = get_num(&["player.speed"]) {
                set_str("speed", &format!("{:.2}", spd.clamp(0.25, 4.0)));
            }
            if let Some(asp) = get_str(&["player.aspect"]) {
                let mapped = match asp.as_str() {
                    "16:9" | "4:3" => asp.as_str(),
                    _ => "-1",
                };
                set_str("video-aspect-override", mapped);
                set_str("panscan", if asp == "zoom" { "1.0" } else { "0.0" });
            }
            for (keys, prop) in [
                (&["player.brightness"][..], "brightness"),
                (&["player.contrast"][..], "contrast"),
                (&["player.saturation"][..], "saturation"),
                (&["player.gamma"][..], "gamma"),
                (&["player.hue"][..], "hue"),
            ] {
                if let Some(val) = get_num(keys) {
                    set_str(prop, &format!("{}", val.clamp(-100.0, 100.0).round() as i64));
                }
            }

            // Sanitized custom mpv.conf lines
            let allow_scripts =
                get_bool(&["player.mpvScripts", "player.mpv_scripts"]).unwrap_or(false);
            if let Some(conf) = get_str(&["player.mpvConf", "player.mpv_conf"]) {
                for line in conf.lines() {
                    let l = line.trim();
                    if l.is_empty() || l.starts_with('#') {
                        continue;
                    }
                    if let Some((k, v)) = l.split_once('=') {
                        let key = k.trim().trim_start_matches('-');
                        if !is_mpv_conf_key_allowed(key, allow_scripts) {
                            new_notes.push(format!("mpv.conf ignorou opção bloqueada: {key}"));
                            continue;
                        }
                        set_str(key, v.trim());
                    }
                }
            }
        }
        drop(guard);
        if let Ok(mut ng) = self.notes.lock() {
            *ng = new_notes;
        }
    }

    fn start_render_loop(&self) {
        if self.render_running.swap(true, Ordering::SeqCst) {
            return;
        }
        let runtime = self.runtime.clone();
        let frame = self.frame.clone();
        let frame_seq = self.frame_seq.clone();
        let flag = self.render_running.clone();
        let tw = self.target_w.clone();
        let th = self.target_h.clone();
        std::thread::spawn(move || {
            let sw_fmt = CString::new("rgb0").unwrap();
            let mut cur_w = tw.load(Ordering::Relaxed);
            let mut cur_h = th.load(Ordering::Relaxed);
            let mut scratch = vec![0u8; cur_w * cur_h * 4];
            let mut seq: u64 = frame_seq.load(Ordering::Relaxed);
            while flag.load(Ordering::SeqCst) {
                let want_w = tw.load(Ordering::Relaxed);
                let want_h = th.load(Ordering::Relaxed);
                if want_w != cur_w || want_h != cur_h {
                    cur_w = want_w;
                    cur_h = want_h;
                    scratch.resize(cur_w * cur_h * 4, 0);
                }
                let mut size = [cur_w as c_int, cur_h as c_int];
                let mut stride: usize = cur_w * 4;
                let rendered = {
                    if let Ok(guard) = runtime.lock() {
                        if let Some(rt) = guard.as_ref() {
                            if rt.playing {
                                let mut params = [
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_SW_SIZE,
                                        data: size.as_mut_ptr() as *mut c_void,
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_SW_FORMAT,
                                        data: sw_fmt.as_ptr() as *mut c_void,
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_SW_STRIDE,
                                        data: (&mut stride as *mut usize) as *mut c_void,
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_SW_POINTER,
                                        data: scratch.as_mut_ptr() as *mut c_void,
                                    },
                                    MpvRenderParam {
                                        param_type: 0,
                                        data: std::ptr::null_mut(),
                                    },
                                ];
                                let rc = unsafe { (rt.fn_render)(rt.render_ctx, params.as_mut_ptr()) };
                                rc == 0
                            } else {
                                false
                            }
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                };
                if rendered {
                    for px in scratch.chunks_exact_mut(4) {
                        px[3] = 255;
                    }
                    seq = seq.wrapping_add(1).max(1);
                    if let Ok(mut fg) = frame.lock() {
                        fg.seq = seq;
                        fg.width = cur_w;
                        fg.height = cur_h;
                        if fg.rgba.len() != scratch.len() {
                            fg.rgba.resize(scratch.len(), 0);
                        }
                        fg.rgba.copy_from_slice(&scratch);
                    }
                    frame_seq.store(seq, Ordering::Release);
                }
                std::thread::sleep(std::time::Duration::from_millis(33));
            }
        });
    }

    pub fn load(
        &self,
        source: &str,
        title: &str,
        start_seconds: f64,
        subtitle_paths: &[String],
        headers: &HashMap<String, String>,
    ) -> Result<EmbeddedPlayerStatus, String> {
        self.ensure_initialized()?;
        {
            let mut guard = self.runtime.lock().map_err(|_| "MPV lock poisoned")?;
            let rt = guard.as_mut().unwrap();
            unsafe {
                let set_str = |k: &str, v: &str| {
                    if let (Ok(ck), Ok(cv)) = (CString::new(k), CString::new(v)) {
                        (rt.fn_set_prop_str)(rt.ctx, ck.as_ptr(), cv.as_ptr());
                    }
                };
                let mut extra_headers = Vec::new();
                for (k, v) in headers {
                    let kl = k.to_ascii_lowercase();
                    if kl == "referer" || kl == "referrer" {
                        set_str("referrer", v);
                    } else if kl == "user-agent" {
                        set_str("user-agent", v);
                    } else if !v.trim().is_empty() {
                        extra_headers.push(format!("{k}: {v}"));
                    }
                }
                if !extra_headers.is_empty() {
                    set_str("http-header-fields", &extra_headers.join(","));
                } else {
                    set_str("http-header-fields", "");
                }
                if start_seconds > 1.0 {
                    set_str("start", &format!("{start_seconds:.1}"));
                } else {
                    set_str("start", "0");
                }
                let c_cmd = CString::new("loadfile").unwrap();
                let c_src = CString::new(source).map_err(|_| "URL/caminho inválido")?;
                let mut argv = [c_cmd.as_ptr(), c_src.as_ptr(), std::ptr::null()];
                let rc = (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                if rc < 0 {
                    return Err(format!("mpv loadfile falhou (code {rc})"));
                }
                for sub in subtitle_paths {
                    if !sub.trim().is_empty() {
                        if let Ok(cs) = CString::new(sub.trim()) {
                            let ca = CString::new("sub-add").unwrap();
                            let mut sargv = [ca.as_ptr(), cs.as_ptr(), std::ptr::null()];
                            (rt.fn_command)(rt.ctx, sargv.as_mut_ptr());
                        }
                    }
                }
                set_str("pause", "no");
                rt.title = title.to_string();
                rt.playing = true;
            }
        }
        self.start_render_loop();
        Ok(self.status())
    }

    pub fn action(&self, action: &str, value: &str) -> Result<EmbeddedPlayerStatus, String> {
        let mut guard = self.runtime.lock().map_err(|_| "MPV lock poisoned")?;
        let Some(rt) = guard.as_mut() else {
            return Ok(self.status_from_none());
        };
        unsafe {
            let set_str = |k: &str, v: &str| {
                if let (Ok(ck), Ok(cv)) = (CString::new(k), CString::new(v)) {
                    (rt.fn_set_prop_str)(rt.ctx, ck.as_ptr(), cv.as_ptr());
                }
            };
            match action {
                "toggle_pause" => {
                    let c = CString::new("cycle").unwrap();
                    let p = CString::new("pause").unwrap();
                    let mut argv = [c.as_ptr(), p.as_ptr(), std::ptr::null()];
                    (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                }
                "toggle_mute" => {
                    let c = CString::new("cycle").unwrap();
                    let p = CString::new("mute").unwrap();
                    let mut argv = [c.as_ptr(), p.as_ptr(), std::ptr::null()];
                    (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                }
                "seek_relative" => {
                    let c = CString::new("seek").unwrap();
                    let v = CString::new(value).unwrap_or_else(|_| CString::new("0").unwrap());
                    let m = CString::new("relative").unwrap();
                    let mut argv = [c.as_ptr(), v.as_ptr(), m.as_ptr(), std::ptr::null()];
                    (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                }
                "seek_absolute" => {
                    let c = CString::new("seek").unwrap();
                    let v = CString::new(value).unwrap_or_else(|_| CString::new("0").unwrap());
                    let m = CString::new("absolute").unwrap();
                    let mut argv = [c.as_ptr(), v.as_ptr(), m.as_ptr(), std::ptr::null()];
                    (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                }
                "set_speed" => set_str("speed", value),
                "set_volume" => set_str("volume", value),
                "set_aid" => set_str("aid", value),
                "set_sid" => set_str("sid", if value == "0" { "no" } else { value }),
                "set_hwdec" => {
                    let allowed = [
                        "auto-copy", "vaapi-copy", "vulkan-copy", "d3d11va-copy", "dxva2-copy",
                        "nvdec-copy", "no",
                    ];
                    if allowed.contains(&value) {
                        set_str("hwdec", value);
                    }
                }
                "set_audio_delay" => set_str("audio-delay", value),
                "set_sub_delay" => set_str("sub-delay", value),
                "set_aspect" => set_str("video-aspect-override", value),
                "set_deband" => set_str("deband", if value == "yes" || value == "true" || value == "1" { "yes" } else { "no" }),
                "add_sub" => {
                    if !value.trim().is_empty() {
                        let c = CString::new("sub-add").unwrap();
                        if let Ok(vp) = CString::new(value.trim()) {
                            let mode = CString::new("select").unwrap();
                            let mut argv = [c.as_ptr(), vp.as_ptr(), mode.as_ptr(), std::ptr::null()];
                            (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                        }
                    }
                }
                "set_zoom" => set_str("video-zoom", value),
                "stop" => {
                    let c = CString::new("stop").unwrap();
                    let mut argv = [c.as_ptr(), std::ptr::null()];
                    (rt.fn_command)(rt.ctx, argv.as_mut_ptr());
                    rt.playing = false;
                }
                _ => {}
            }
        }
        drop(guard);
        Ok(self.status())
    }

    fn status_from_none(&self) -> EmbeddedPlayerStatus {
        let loaded = self.loaded_path.lock().ok().and_then(|g| g.clone());
        let last_err = self.last_error.lock().ok().and_then(|g| g.clone());
        EmbeddedPlayerStatus {
            embedded_available: loaded.is_some() || self.backend_path.is_some(),
            backend_name: loaded
                .or_else(|| self.backend_path.clone())
                .unwrap_or_else(|| "libmpv".into()),
            frame_seq: self.frame_seq.load(Ordering::Acquire),
            error: last_err,
            ..Default::default()
        }
    }

    pub fn status(&self) -> EmbeddedPlayerStatus {
        let Ok(guard) = self.runtime.lock() else {
            return self.status_from_none();
        };
        let Some(rt) = guard.as_ref() else {
            return self.status_from_none();
        };
        unsafe {
            let get_f64 = |name: &str| -> f64 {
                let mut v: f64 = 0.0;
                let cn = CString::new(name).unwrap();
                if (rt.fn_get_prop)(rt.ctx, cn.as_ptr(), MPV_FORMAT_DOUBLE, (&mut v as *mut f64) as *mut c_void) == 0 {
                    v
                } else {
                    0.0
                }
            };
            let get_flag = |name: &str| -> bool {
                let mut v: c_int = 0;
                let cn = CString::new(name).unwrap();
                if (rt.fn_get_prop)(rt.ctx, cn.as_ptr(), MPV_FORMAT_FLAG, (&mut v as *mut c_int) as *mut c_void) == 0 {
                    v != 0
                } else {
                    false
                }
            };
            let get_i64 = |name: &str| -> i64 {
                let mut v: i64 = -1;
                let cn = CString::new(name).unwrap();
                if (rt.fn_get_prop)(rt.ctx, cn.as_ptr(), MPV_FORMAT_INT64, (&mut v as *mut i64) as *mut c_void) == 0 {
                    v
                } else {
                    -1
                }
            };
            let get_str = |name: &str| -> String {
                let mut p: *mut c_char = std::ptr::null_mut();
                let cn = CString::new(name).unwrap();
                if (rt.fn_get_prop)(rt.ctx, cn.as_ptr(), MPV_FORMAT_STRING, (&mut p as *mut *mut c_char) as *mut c_void) == 0 && !p.is_null() {
                    let s = CStr::from_ptr(p).to_string_lossy().into_owned();
                    (rt.fn_free)(p as *mut c_void);
                    s
                } else {
                    String::new()
                }
            };

            let mut audio_tracks = Vec::new();
            let mut subtitle_tracks = Vec::new();
            let tc = get_i64("track-list/count");
            if tc > 0 {
                for i in 0..tc.min(32) {
                    let t_type = get_str(&format!("track-list/{i}/type"));
                    let t_id = get_i64(&format!("track-list/{i}/id"));
                    let t_title = get_str(&format!("track-list/{i}/title"));
                    let t_lang = get_str(&format!("track-list/{i}/lang"));
                    if t_type == "audio" {
                        audio_tracks.push(TrackInfo { id: t_id, title: t_title, lang: t_lang });
                    } else if t_type == "sub" {
                        subtitle_tracks.push(TrackInfo { id: t_id, title: t_title, lang: t_lang });
                    }
                }
            }

            let hwdec = get_str("hwdec-current");
            EmbeddedPlayerStatus {
                embedded_available: true,
                backend_name: "libmpv".into(),
                playing: rt.playing,
                paused: get_flag("pause"),
                title: rt.title.clone(),
                position_sec: get_f64("time-pos"),
                duration_sec: get_f64("duration"),
                volume: get_f64("volume"),
                muted: get_flag("mute"),
                speed: {
                    let s = get_f64("speed");
                    if s > 0.0 { s } else { 1.0 }
                },
                hwdec_current: if hwdec.is_empty() { "sw".into() } else { hwdec },
                width: self.target_w.load(Ordering::Relaxed),
                height: self.target_h.load(Ordering::Relaxed),
                frame_seq: self.frame_seq.load(Ordering::Acquire),
                audio_tracks,
                subtitle_tracks,
                active_audio: get_i64("aid"),
                active_sub: get_i64("sid"),
                error: None,
            }
        }
    }

    pub fn shutdown(&self) {
        self.render_running.store(false, Ordering::SeqCst);
        if let Ok(mut g) = self.runtime.lock() {
            *g = None;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[cfg(unix)]
    #[test]
    fn mpv_create_succeeds_after_non_c_locale() {
        // Reproduce the exact owner bug: non-C numeric locale before mpv initialization!
        unsafe {
            libc::setlocale(libc::LC_NUMERIC, b"en_CA.UTF-8\0".as_ptr() as *const c_char);
        }
        let ctrl = EmbeddedMpvController::new();
        if let Err(e) = ctrl.ensure_initialized() {
            // Skip cleanly only if host container lacks libmpv shared library
            if e.contains("indisponível") {
                return;
            }
            panic!("ensure_initialized failed under non-C locale: {e}");
        }
        assert!(ctrl.status().embedded_available);
        ctrl.shutdown();
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn linux_candidates_prioritize_appdir_mpv_versions() {
        let appdir = Path::new("/tmp/fake-appdir");
        let exe_dir = Path::new("/tmp/fake-appdir/usr/bin");
        let cands = find_libmpv_candidates_for(Some(appdir), Some(exe_dir));
        assert_eq!(cands[0], PathBuf::from("/tmp/fake-appdir/usr/lib/mpv/libmpv.so.2"));
        assert_eq!(cands[1], PathBuf::from("/tmp/fake-appdir/usr/lib/mpv/libmpv.so.1"));
        assert_eq!(cands[2], PathBuf::from("/tmp/fake-appdir/usr/lib/mpv/libmpv.so"));
        assert_eq!(cands[3], PathBuf::from("/tmp/fake-appdir/usr/lib/libmpv.so.2"));
        assert_eq!(cands[4], PathBuf::from("/tmp/fake-appdir/usr/lib/libmpv.so"));
        assert_eq!(cands[5], PathBuf::from("/app/lib/mpv/libmpv.so.2"));
    }

    #[test]
    fn candidate_errors_surface_existing_bundled_error_first() {
        let attempts = vec![
            (
                PathBuf::from("/tmp/AppDir/usr/lib/mpv/libmpv.so.2"),
                true,
                "libjack.so.0: cannot open shared object file".to_string(),
            ),
            (
                PathBuf::from("libmpv.so"),
                false,
                "libmpv.so: cannot open shared object file".to_string(),
            ),
        ];
        let msg = format_candidate_errors(&attempts);
        assert!(msg.starts_with("/tmp/AppDir/usr/lib/mpv/libmpv.so.2: libjack.so.0"));
        assert!(msg.contains("libmpv.so: cannot open shared object file"));
    }

    #[test]
    fn mpv_conf_sanitizer_blocks_dangerous_options() {
        for bad in [
            "run",
            "--run",
            "RUN",
            "load-script",
            "load-scripts",
            "script",
            "scripts",
            "script-opts",
            "include",
            "input-ipc-server",
            "ytdl",
            "ytdl-raw-options",
            "vo",
            "gpu-api",
        ] {
            assert!(!is_mpv_conf_key_allowed(bad, false), "should block {bad}");
        }
        assert!(is_mpv_conf_key_allowed("profile", false));
        assert!(is_mpv_conf_key_allowed("scale", false));
        assert!(is_mpv_conf_key_allowed("dither-depth", false));
        assert!(is_mpv_conf_key_allowed("load-script", true));
        assert!(is_mpv_conf_key_allowed("script", true));
        assert!(!is_mpv_conf_key_allowed("run", true));
        assert!(!is_mpv_conf_key_allowed("include", true));
        assert!(!is_mpv_conf_key_allowed("input-ipc-server", true));
        assert!(!is_mpv_conf_key_allowed("vo", true));
    }

    #[test]
    fn anime4k_resolver_handles_off_and_glsl_files() {
        let dir = std::env::temp_dir().join(format!("nox_mpv_shaders_test_{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join("Anime4K_Clamp_Highlights.glsl"), "// s").unwrap();
        std::fs::write(dir.join("Anime4K_Restore_CNN_M.glsl"), "// s").unwrap();
        std::fs::write(dir.join("README.txt"), "ignore").unwrap();

        let (off, off_note) = resolve_anime4k_shaders("OFF", Some(&dir));
        assert!(off.is_empty());
        assert!(off_note.is_none());

        let (fast, fast_note) = resolve_anime4k_shaders("FAST", Some(&dir));
        assert_eq!(fast.len(), 2);
        assert!(fast_note.is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn diagnostics_contains_expected_fields() {
        let ctrl = EmbeddedMpvController::new();
        let d = ctrl.diagnostics();
        for k in ["available", "backendPath", "appdir", "exeDir", "candidates", "lastError"] {
            assert!(d.get(k).is_some(), "missing diagnostics key {k}");
        }
        assert!(d["candidates"].is_array());
    }
}
