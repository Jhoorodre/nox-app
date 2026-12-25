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
use std::path::PathBuf;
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

fn find_libmpv_candidates() -> Vec<PathBuf> {
    let mut out = Vec::new();
    #[cfg(target_os = "linux")]
    {
        if let Ok(appdir) = std::env::var("APPDIR") {
            let base = PathBuf::from(&appdir);
            out.push(base.join("usr/lib/mpv/libmpv.so.2"));
            out.push(base.join("usr/lib/libmpv.so.2"));
            out.push(base.join("usr/lib/libmpv.so"));
        }
        // Flatpak bundled paths
        out.push(PathBuf::from("/app/lib/mpv/libmpv.so.2"));
        out.push(PathBuf::from("/app/lib/libmpv.so.2"));
        if let Ok(exe) = std::env::current_exe() {
            if let Some(dir) = exe.parent() {
                out.push(dir.join("../lib/mpv/libmpv.so.2"));
                out.push(dir.join("../lib/libmpv.so.2"));
                out.push(dir.join("libmpv.so.2"));
            }
        }
        out.push(PathBuf::from("libmpv.so.2"));
        out.push(PathBuf::from("libmpv.so"));
    }
    #[cfg(target_os = "windows")]
    {
        if let Ok(exe) = std::env::current_exe() {
            if let Some(dir) = exe.parent() {
                out.push(dir.join("libmpv-2.dll"));
                out.push(dir.join("mpv-2.dll"));
                out.push(dir.join("libmpv.dll"));
            }
        }
        out.push(PathBuf::from("libmpv-2.dll"));
        out.push(PathBuf::from("mpv-2.dll"));
    }
    out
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
            backend_path: found,
        }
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

        let mut last_err = String::from("libmpv não encontrada");
        let mut loaded_lib: Option<Library> = None;
        let mut loaded_name = String::new();
        for cand in find_libmpv_candidates() {
            match unsafe { Library::new(&cand) } {
                Ok(lib) => {
                    loaded_name = cand.to_string_lossy().to_string();
                    loaded_lib = Some(lib);
                    break;
                }
                Err(e) => last_err = format!("{}: {e}", cand.display()),
            }
        }
        let lib = loaded_lib.ok_or_else(|| format!("libmpv indisponível ({last_err})"))?;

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
                return Err("mpv_create retornou nulo".into());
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
                return Err(format!("mpv_initialize falhou (code {rc})"));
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
                return Err(format!("mpv_render_context_create (sw) falhou (code {rrc}) — {loaded_name}"));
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
        let Ok(guard) = self.runtime.lock() else { return };
        let Some(rt) = guard.as_ref() else { return };
        let get_str = |k: &str| -> Option<String> {
            let raw = prefs.get(k)?;
            serde_json::from_str::<String>(raw).ok().or_else(|| Some(raw.trim_matches('"').to_string()))
        };
        let get_bool = |k: &str| -> Option<bool> {
            let raw = prefs.get(k)?;
            serde_json::from_str::<bool>(raw).ok()
        };
        let get_num = |k: &str| -> Option<f64> {
            let raw = prefs.get(k)?;
            serde_json::from_str::<f64>(raw).ok()
        };
        unsafe {
            let set_str = |k: &str, v: &str| {
                if let (Ok(ck), Ok(cv)) = (CString::new(k), CString::new(v)) {
                    (rt.fn_set_prop_str)(rt.ctx, ck.as_ptr(), cv.as_ptr());
                }
            };
            if let Some(hw) = get_bool("player.hwdec") {
                set_str("hwdec", if hw { "auto-copy" } else { "no" });
            }
            if let Some(sec) = get_num("player.cacheSec") {
                set_str("cache-secs", &format!("{}", sec.clamp(10.0, 600.0).round() as i64));
            }
            if let Some(sl) = get_str("player.subLang") {
                if !sl.trim().is_empty() { set_str("slang", sl.trim()); }
            }
            if let Some(al) = get_str("player.audioLang") {
                if !al.trim().is_empty() { set_str("alang", al.trim()); }
            }
            if let Some(cap) = get_num("player.volumeBoostCap") {
                set_str("volume-max", &format!("{}", cap.clamp(100.0, 300.0).round() as i64));
            }
            if let Some(pitch) = get_bool("player.audioPitch") {
                set_str("audio-pitch-correction", if pitch { "yes" } else { "no" });
            }
            if let Some(ch) = get_str("player.audioChannels") {
                if ["auto-safe", "auto", "stereo", "mono", "5.1"].contains(&ch.as_str()) {
                    set_str("audio-channels", &ch);
                }
            }
            if let Some(fs) = get_num("player.subFontSize") {
                set_str("sub-font-size", &format!("{}", fs.clamp(16.0, 120.0).round() as i64));
            }
            if let Some(sp) = get_num("player.subPos") {
                set_str("sub-pos", &format!("{}", sp.clamp(0.0, 100.0).round() as i64));
            }
            if let Some(sb) = get_bool("player.subBold") {
                set_str("sub-bold", if sb { "yes" } else { "no" });
            }
            if let Some(si) = get_bool("player.subItalic") {
                set_str("sub-italic", if si { "yes" } else { "no" });
            }
            if let Some(sd) = get_num("player.subDelay") {
                set_str("sub-delay", &format!("{sd:.2}"));
            }
            if let Some(sb) = get_bool("player.subBlackBars") {
                set_str("sub-use-margins", if sb { "yes" } else { "no" });
            }
            if let Some(spd) = get_num("player.speed") {
                set_str("speed", &format!("{:.2}", spd.clamp(0.25, 4.0)));
            }
            if let Some(asp) = get_str("player.aspect") {
                let mapped = match asp.as_str() {
                    "16:9" | "4:3" => asp.as_str(),
                    "auto" | "fit" | _ => "-1",
                };
                set_str("video-aspect-override", mapped);
            }
            if let Some(deb) = get_str("player.debanding") {
                set_str("deband", if deb == "NONE" { "no" } else { "yes" });
            }
            if let Some(sec) = get_num("player.cacheSec") {
                set_str("demuxer-readahead-secs", &format!("{}", sec.clamp(10.0, 600.0).round() as i64));
            }
            if let Some(conf) = get_str("player.mpvConf") {
                for line in conf.lines() {
                    let l = line.trim();
                    if l.is_empty() || l.starts_with('#') { continue; }
                    if let Some((k, v)) = l.split_once('=') {
                        let key = k.trim();
                        // Block dangerous shell/script hooks from arbitrary mpv.conf lines
                        if key.starts_with("script") || key.starts_with("run") || key == "include" || key == "load-scripts" {
                            continue;
                        }
                        set_str(key, v.trim());
                    }
                }
            }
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
        EmbeddedPlayerStatus {
            embedded_available: self.backend_path.is_some(),
            backend_name: self.backend_path.clone().unwrap_or_else(|| "libmpv".into()),
            frame_seq: self.frame_seq.load(Ordering::Acquire),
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
}
