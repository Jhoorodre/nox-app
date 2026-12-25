//! Startup diagnostics, crash-safe GPU fallback sentinel, and Windows WebView2 guards.

use chrono::Utc;
use serde_json::{json, Value};
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, OnceLock};

const LOG_DIR_NAME: &str = "logs";
const LOG_FILE_NAME: &str = "startup.log";
const LOG_ROTATED_NAME: &str = "startup.log.1";
const SENTINEL_FILE_NAME: &str = "startup.inprogress";
const MAX_STARTUP_LOG_BYTES: u64 = 1024 * 1024; // 1 MB
const LOG_TAIL_LINES: usize = 40;
const WEBVIEW2_DISABLE_GPU_FLAGS: &[&str] = &[
    "--disable-gpu",
    "--disable-gpu-compositing",
    "--disable-gpu-sandbox",
];

#[cfg(target_os = "windows")]
const WEBVIEW2_CLIENT_GUID: &str = "{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}";
#[cfg(target_os = "windows")]
const DISPLAY_CLASS_KEY: &str =
    r"SYSTEM\CurrentControlSet\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}";

const SOFTWARE_GPU_KEYWORDS: &[&str] = &[
    "basic display",
    "basic render",
    "qxl",
    "standard vga",
    "bochs",
    "vmware svga",
    "virtualbox",
    "microsoft remote display",
    "llvmpipe",
];

static LOG_MUTEX: Mutex<()> = Mutex::new(());
static PANIC_HOOK_INSTALLED: AtomicBool = AtomicBool::new(false);
static ACTIVE_GPU_MODE: OnceLock<Mutex<String>> = OnceLock::new();

fn active_gpu_mode_slot() -> &'static Mutex<String> {
    ACTIVE_GPU_MODE.get_or_init(|| Mutex::new("uninitialized".to_string()))
}

fn set_active_gpu_mode(mode: &str) {
    if let Ok(mut guard) = active_gpu_mode_slot().lock() {
        *guard = mode.to_string();
    }
}

fn get_active_gpu_mode() -> String {
    active_gpu_mode_slot()
        .lock()
        .map(|g| g.clone())
        .unwrap_or_else(|_| "unknown".to_string())
}

fn logs_dir(data_root: &Path) -> PathBuf {
    data_root.join(LOG_DIR_NAME)
}

fn startup_log_path(data_root: &Path) -> PathBuf {
    logs_dir(data_root).join(LOG_FILE_NAME)
}

fn startup_log_rotated_path(data_root: &Path) -> PathBuf {
    logs_dir(data_root).join(LOG_ROTATED_NAME)
}

fn sentinel_path(data_root: &Path) -> PathBuf {
    logs_dir(data_root).join(SENTINEL_FILE_NAME)
}

fn rotate_log_if_needed(data_root: &Path) {
    let path = startup_log_path(data_root);
    let too_big = fs::metadata(&path)
        .map(|m| m.len() > MAX_STARTUP_LOG_BYTES)
        .unwrap_or(false);
    if too_big {
        let rotated = startup_log_rotated_path(data_root);
        let _ = fs::remove_file(&rotated);
        let _ = fs::rename(&path, &rotated);
    }
}

fn collapse_single_line(raw: &str) -> String {
    raw.chars()
        .map(|c| if c == '\r' || c == '\n' { ' ' } else { c })
        .collect()
}

fn replace_ascii_case_insensitive(haystack: &str, needle: &str, replacement: &str) -> String {
    if needle.is_empty() || needle.len() > haystack.len() {
        return haystack.to_string();
    }
    let h_bytes = haystack.as_bytes();
    let n_bytes = needle.as_bytes();
    let mut out = String::with_capacity(haystack.len());
    let mut i = 0;
    while i < h_bytes.len() {
        if i + n_bytes.len() <= h_bytes.len()
            && haystack.is_char_boundary(i)
            && haystack.is_char_boundary(i + n_bytes.len())
            && h_bytes[i..i + n_bytes.len()].eq_ignore_ascii_case(n_bytes)
        {
            out.push_str(replacement);
            i += n_bytes.len();
        } else if let Some(ch) = haystack[i..].chars().next() {
            out.push(ch);
            i += ch.len_utf8();
        } else {
            break;
        }
    }
    out
}

fn redact_generic_home_paths(input: &str) -> String {
    // Redact Unix `/home/<user>` segments.
    let mut out = String::with_capacity(input.len());
    let mut i = 0;
    let bytes = input.as_bytes();
    while i < bytes.len() {
        if bytes[i..].starts_with(b"/home/") {
            out.push_str("/home/<redacted>");
            i += b"/home/".len();
            while i < bytes.len()
                && !matches!(
                    bytes[i],
                    b'/' | b'\\' | b' ' | b'\t' | b'\r' | b'\n' | b'"' | b'\'' | b':' | b';' | b',' | b')'
                )
            {
                i += 1;
            }
            continue;
        }
        // Redact Windows `<drive>:\Users\<user>` or `<drive>:/Users/<user>` segments.
        if i + 9 <= bytes.len()
            && bytes[i].is_ascii_alphabetic()
            && bytes[i + 1] == b':'
            && (bytes[i + 2] == b'\\' || bytes[i + 2] == b'/')
            && bytes[i + 3..i + 8].eq_ignore_ascii_case(b"users")
            && (bytes[i + 8] == b'\\' || bytes[i + 8] == b'/')
        {
            let sep = bytes[i + 2] as char;
            out.push(bytes[i] as char);
            out.push(':');
            out.push(sep);
            out.push_str("Users");
            out.push(bytes[i + 8] as char);
            out.push_str("<redacted>");
            i += 9;
            while i < bytes.len()
                && !matches!(
                    bytes[i],
                    b'/' | b'\\' | b' ' | b'\t' | b'\r' | b'\n' | b'"' | b'\'' | b':' | b';' | b',' | b')'
                )
            {
                i += 1;
            }
            continue;
        }
        if let Some(ch) = input[i..].chars().next() {
            out.push(ch);
            i += ch.len_utf8();
        } else {
            break;
        }
    }
    out
}

fn redact_secret_values(input: &str) -> String {
    const PREFIXES: &[&str] = &[
        "authorization:",
        "set-cookie:",
        "cookie:",
        "bearer ",
        "access_token=",
        "refresh_token=",
        "api_key=",
        "apikey=",
        "token=",
        "password=",
        "secret=",
        "access_token:",
        "refresh_token:",
        "api_key:",
        "apikey:",
        "token:",
        "password:",
        "secret:",
    ];
    let mut out = String::with_capacity(input.len());
    let mut i = 0;
    let bytes = input.as_bytes();
    while i < bytes.len() {
        let mut matched: Option<&str> = None;
        // Require word/header boundary before key so e.g. "mytoken_count" stays readable.
        let prev_is_boundary = i == 0
            || matches!(
                bytes[i - 1],
                b' ' | b'\t' | b'\r' | b'\n' | b';' | b'&' | b'?' | b',' | b'"' | b'\'' | b'(' | b'[' | b'{'
            );
        if prev_is_boundary {
            for &prefix in PREFIXES {
                if i + prefix.len() <= bytes.len()
                    && input.is_char_boundary(i)
                    && input.is_char_boundary(i + prefix.len())
                    && bytes[i..i + prefix.len()].eq_ignore_ascii_case(prefix.as_bytes())
                {
                    matched = Some(prefix);
                    break;
                }
            }
        }
        if let Some(prefix) = matched {
            out.push_str(&input[i..i + prefix.len()]);
            i += prefix.len();
            // Preserve optional whitespace right after `:` or prefix.
            while i < bytes.len() && matches!(bytes[i], b' ' | b'\t') {
                out.push(bytes[i] as char);
                i += 1;
            }
            let stop_on_space = !prefix.eq_ignore_ascii_case("cookie:")
                && !prefix.eq_ignore_ascii_case("set-cookie:")
                && !prefix.eq_ignore_ascii_case("authorization:");
            let start_val = i;
            while i < bytes.len() {
                let b = bytes[i];
                if matches!(b, b'\r' | b'\n' | b'"' | b'\'' | b')' | b']' | b'}') {
                    break;
                }
                if stop_on_space && matches!(b, b' ' | b'\t' | b';' | b'&' | b',') {
                    break;
                }
                if !stop_on_space && b == b';' {
                    break;
                }
                i += 1;
            }
            if i > start_val {
                out.push_str("<redacted>");
            }
            continue;
        }
        if let Some(ch) = input[i..].chars().next() {
            out.push(ch);
            i += ch.len_utf8();
        } else {
            break;
        }
    }
    out
}

/// Redacts home/profile paths and common credential/cookie/token values from log text.
pub fn redact_sensitive_text(input: &str) -> String {
    let mut s = collapse_single_line(input);
    let mut replacements: Vec<(String, &'static str)> = Vec::new();
    for (var_name, placeholder) in [
        ("LOCALAPPDATA", "%LOCALAPPDATA%"),
        ("APPDATA", "%APPDATA%"),
        ("USERPROFILE", "%USERPROFILE%"),
        ("XDG_DATA_HOME", "$XDG_DATA_HOME"),
        ("XDG_CONFIG_HOME", "$XDG_CONFIG_HOME"),
        ("HOME", "$HOME"),
    ] {
        if let Ok(val) = std::env::var(var_name) {
            let trimmed = val.trim().trim_end_matches(['/', '\\']);
            if trimmed.len() >= 3 {
                replacements.push((trimmed.to_string(), placeholder));
                let alt_slash = trimmed.replace('\\', "/");
                if alt_slash != trimmed {
                    replacements.push((alt_slash, placeholder));
                }
            }
        }
    }
    // Replace longest paths first so `%LOCALAPPDATA%` wins over `%USERPROFILE%`.
    replacements.sort_by(|a, b| b.0.len().cmp(&a.0.len()));
    for (needle, placeholder) in replacements {
        s = replace_ascii_case_insensitive(&s, &needle, placeholder);
    }
    s = redact_generic_home_paths(&s);
    redact_secret_values(&s)
}

fn sanitize_json_value(value: Value) -> Value {
    match value {
        Value::String(s) => Value::String(redact_sensitive_text(&s)),
        Value::Array(arr) => Value::Array(arr.into_iter().map(sanitize_json_value).collect()),
        Value::Object(map) => Value::Object(
            map.into_iter()
                .map(|(k, v)| {
                    let lk = k.to_ascii_lowercase();
                    if lk.contains("token")
                        || lk.contains("cookie")
                        || lk.contains("secret")
                        || lk.contains("password")
                        || lk.contains("api_key")
                        || lk.contains("apikey")
                        || lk == "authorization"
                    {
                        (k, Value::String("<redacted>".to_string()))
                    } else {
                        (k, sanitize_json_value(v))
                    }
                })
                .collect(),
        ),
        other => other,
    }
}

/// Appends a single timestamped, sanitized diagnostic line to `<data_root>/logs/startup.log`,
/// rotating to `startup.log.1` if the file exceeds 1 MB.
pub fn log_step(data_root: &Path, step: &str, detail: &str) {
    let _guard = LOG_MUTEX.lock().unwrap_or_else(|e| e.into_inner());
    let dir = logs_dir(data_root);
    if fs::create_dir_all(&dir).is_err() {
        return;
    }
    rotate_log_if_needed(data_root);
    let path = startup_log_path(data_root);
    let Ok(mut file) = OpenOptions::new().create(true).append(true).open(path) else {
        return;
    };
    let ts = Utc::now().to_rfc3339();
    let safe_step = collapse_single_line(step);
    let safe_detail = redact_sensitive_text(detail);
    let _ = writeln!(file, "[{ts}] [{safe_step}] {safe_detail}");
}

/// Ensures `<data_root>/logs/startup.log` is ready (with rotation > 1 MB) and installs a
/// panic hook that logs sanitized panic location and message without dumping env vars or tokens.
pub fn init_startup_logging(data_root: &Path) {
    let _ = fs::create_dir_all(logs_dir(data_root));
    log_step(
        data_root,
        "startup",
        &format!(
            "pid={} os={} arch={} version={}",
            std::process::id(),
            std::env::consts::OS,
            std::env::consts::ARCH,
            env!("CARGO_PKG_VERSION")
        ),
    );
    if PANIC_HOOK_INSTALLED
        .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
        .is_ok()
    {
        let root = data_root.to_path_buf();
        let prev_hook = std::panic::take_hook();
        std::panic::set_hook(Box::new(move |info| {
            let location = info
                .location()
                .map(|l| format!("{}:{}:{}", l.file(), l.line(), l.column()))
                .unwrap_or_else(|| "unknown".to_string());
            let payload = if let Some(s) = info.payload().downcast_ref::<&str>() {
                (*s).to_string()
            } else if let Some(s) = info.payload().downcast_ref::<String>() {
                s.clone()
            } else {
                "non-string panic payload".to_string()
            };
            log_step(&root, "panic", &format!("at={location} msg={payload}"));
            prev_hook(info);
        }));
    }
}

/// Creates the startup crash sentinel. Returns `true` if a previous startup attempt
/// never called `mark_startup_ready`, indicating a crash or abrupt termination.
pub fn begin_startup_attempt(data_root: &Path) -> bool {
    let dir = logs_dir(data_root);
    let _ = fs::create_dir_all(&dir);
    let sentinel = sentinel_path(data_root);
    let prev_crashed = sentinel.exists();
    let body = format!("ts={}\npid={}\n", Utc::now().to_rfc3339(), std::process::id());
    let _ = fs::write(&sentinel, body);
    log_step(
        data_root,
        "sentinel",
        &format!("begin prev_crashed={prev_crashed}"),
    );
    prev_crashed
}

/// Clears the startup crash sentinel once the window/UI startup completes cleanly.
pub fn mark_startup_ready(data_root: &Path) {
    let sentinel = sentinel_path(data_root);
    match fs::remove_file(&sentinel) {
        Ok(()) => log_step(data_root, "sentinel", "ready cleared=true"),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            log_step(data_root, "sentinel", "ready cleared=false")
        }
        Err(e) => log_step(data_root, "sentinel", &format!("ready clear_err={e}")),
    }
}

fn match_software_gpu_desc(desc: &str) -> bool {
    let lower = desc.to_ascii_lowercase();
    SOFTWARE_GPU_KEYWORDS.iter().any(|kw| lower.contains(kw))
}

#[cfg(target_os = "windows")]
fn to_wide_null(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

#[cfg(target_os = "windows")]
fn read_reg_string(
    root: windows_sys::Win32::System::Registry::HKEY,
    subkey: &str,
    value_name: &str,
) -> Option<String> {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{
        HKEY, KEY_READ, REG_EXPAND_SZ, REG_SZ, RegCloseKey, RegOpenKeyExW, RegQueryValueExW,
    };

    let subkey_w = to_wide_null(subkey);
    let value_w = to_wide_null(value_name);
    let mut hkey: HKEY = std::ptr::null_mut();

    unsafe {
        if RegOpenKeyExW(root, subkey_w.as_ptr(), 0, KEY_READ, &mut hkey) != ERROR_SUCCESS {
            return None;
        }
        let mut val_type: u32 = 0;
        let mut byte_len: u32 = 0;
        let query_sz = RegQueryValueExW(
            hkey,
            value_w.as_ptr(),
            std::ptr::null(),
            &mut val_type,
            std::ptr::null_mut(),
            &mut byte_len,
        );
        if query_sz != ERROR_SUCCESS
            || (val_type != REG_SZ && val_type != REG_EXPAND_SZ)
            || byte_len == 0
            || byte_len > 16384
        {
            let _ = RegCloseKey(hkey);
            return None;
        }
        let mut buf = vec![0u16; (byte_len as usize).div_ceil(2)];
        let mut actual_len = (buf.len() * 2) as u32;
        let rc = RegQueryValueExW(
            hkey,
            value_w.as_ptr(),
            std::ptr::null(),
            &mut val_type,
            buf.as_mut_ptr() as *mut u8,
            &mut actual_len,
        );
        let _ = RegCloseKey(hkey);
        if rc != ERROR_SUCCESS {
            return None;
        }
        let u16_len = (actual_len as usize / 2).min(buf.len());
        let s = String::from_utf16_lossy(&buf[..u16_len]);
        let trimmed = s.trim_end_matches('\0').trim();
        if trimmed.is_empty() {
            None
        } else {
            Some(trimmed.to_string())
        }
    }
}

/// Checks HKLM/HKCU WOW6432Node and native EdgeUpdate registry keys for WebView2 Runtime `pv`.
#[cfg(target_os = "windows")]
pub fn detect_webview2_runtime() -> Option<String> {
    use windows_sys::Win32::System::Registry::{HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE};

    let wow_key = format!(r"SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\{WEBVIEW2_CLIENT_GUID}");
    let native_key = format!(r"SOFTWARE\Microsoft\EdgeUpdate\Clients\{WEBVIEW2_CLIENT_GUID}");
    for (hive, subkey) in [
        (HKEY_LOCAL_MACHINE, wow_key.as_str()),
        (HKEY_LOCAL_MACHINE, native_key.as_str()),
        (HKEY_CURRENT_USER, wow_key.as_str()),
        (HKEY_CURRENT_USER, native_key.as_str()),
    ] {
        if let Some(pv) = read_reg_string(hive, subkey, "pv") {
            if pv != "0.0.0.0" {
                return Some(pv);
            }
        }
    }
    None
}

#[cfg(not(target_os = "windows"))]
pub fn detect_webview2_runtime() -> Option<String> {
    None
}

/// Scans display adapter registry slots `0000..0009` for virtual/software GPUs.
#[cfg(target_os = "windows")]
pub fn detect_virtual_or_software_gpu() -> Option<String> {
    use windows_sys::Win32::System::Registry::HKEY_LOCAL_MACHINE;

    for idx in 0..=9 {
        let subkey = format!(r"{DISPLAY_CLASS_KEY}\{idx:04}");
        if let Some(desc) = read_reg_string(HKEY_LOCAL_MACHINE, &subkey, "DriverDesc") {
            if match_software_gpu_desc(&desc) {
                return Some(desc);
            }
        }
    }
    None
}

#[cfg(not(target_os = "windows"))]
pub fn detect_virtual_or_software_gpu() -> Option<String> {
    None
}

fn decide_gpu_mode(
    prev_crashed: bool,
    software_gpu: Option<&str>,
    nox_gpu_mode_env: Option<&str>,
) -> (bool, String) {
    let forced_hw = nox_gpu_mode_env
        .map(|v| v.trim().eq_ignore_ascii_case("hardware"))
        .unwrap_or(false);
    if forced_hw {
        return (
            false,
            "hardware-forced (NOX_GPU_MODE=hardware)".to_string(),
        );
    }
    if prev_crashed {
        return (
            true,
            "software-fallback (previous-crash-sentinel)".to_string(),
        );
    }
    if let Some(desc) = software_gpu {
        return (
            true,
            format!("software-fallback (virtual-or-software-gpu: {desc})"),
        );
    }
    (false, "hardware-default".to_string())
}

fn merge_webview2_args(existing: &str, extra_flags: &[&str]) -> String {
    let mut tokens: Vec<String> = existing.split_whitespace().map(|s| s.to_string()).collect();
    for &flag in extra_flags {
        if !tokens.iter().any(|t| t == flag) {
            tokens.push(flag.to_string());
        }
    }
    tokens.join(" ")
}

/// On Windows, appends software-rendering WebView2 browser flags when the prior launch crashed
/// or a virtual/software display adapter is detected (unless `NOX_GPU_MODE=hardware`).
#[cfg(target_os = "windows")]
pub fn configure_windows_webview2_fallback(data_root: &Path, prev_crashed: bool) -> String {
    let gpu_env = std::env::var("NOX_GPU_MODE").ok();
    let sw_gpu = detect_virtual_or_software_gpu();
    let (apply_fallback, mode) =
        decide_gpu_mode(prev_crashed, sw_gpu.as_deref(), gpu_env.as_deref());
    if apply_fallback {
        let existing = std::env::var("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS").unwrap_or_default();
        let merged = merge_webview2_args(&existing, WEBVIEW2_DISABLE_GPU_FLAGS);
        std::env::set_var("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS", &merged);
    }
    set_active_gpu_mode(&mode);
    let wv2 = detect_webview2_runtime().unwrap_or_else(|| "missing".to_string());
    log_step(
        data_root,
        "webview2",
        &format!("runtime={wv2} mode={mode} apply_fallback={apply_fallback}"),
    );
    mode
}

#[cfg(not(target_os = "windows"))]
pub fn configure_windows_webview2_fallback(data_root: &Path, prev_crashed: bool) -> String {
    let mode = if prev_crashed {
        "native-non-windows (previous-crash-sentinel)".to_string()
    } else {
        "native-non-windows".to_string()
    };
    set_active_gpu_mode(&mode);
    log_step(data_root, "webview2", &format!("mode={mode}"));
    mode
}

/// Displays a fatal startup error dialog using Win32 `MessageBoxW` on Windows or `eprintln!` elsewhere.
#[cfg(target_os = "windows")]
pub fn show_fatal_dialog(title: &str, message: &str) {
    use windows_sys::Win32::UI::WindowsAndMessaging::{MB_ICONERROR, MB_OK, MessageBoxW};

    let title_w = to_wide_null(title);
    let msg_w = to_wide_null(message);
    unsafe {
        let _ = MessageBoxW(
            std::ptr::null_mut(),
            msg_w.as_ptr(),
            title_w.as_ptr(),
            MB_OK | MB_ICONERROR,
        );
    }
}

#[cfg(not(target_os = "windows"))]
pub fn show_fatal_dialog(title: &str, message: &str) {
    eprintln!("[NOX FATAL] {title}: {message}");
}

#[cfg(target_os = "linux")]
fn read_linux_os_release() -> Value {
    let Ok(raw) = fs::read_to_string("/etc/os-release") else {
        return Value::Null;
    };
    let mut id = None;
    let mut name = None;
    let mut version_id = None;
    for line in raw.lines() {
        let Some((k, v)) = line.split_once('=') else {
            continue;
        };
        let cleaned = v.trim().trim_matches('"').to_string();
        match k.trim() {
            "ID" => id = Some(cleaned),
            "NAME" => name = Some(cleaned),
            "VERSION_ID" => version_id = Some(cleaned),
            _ => {}
        }
    }
    json!({
        "id": id,
        "name": name,
        "versionId": version_id,
    })
}

#[cfg(not(target_os = "linux"))]
fn read_linux_os_release() -> Value {
    Value::Null
}

fn read_trimmed_proc_file(path: &str) -> Option<String> {
    if !cfg!(target_os = "linux") {
        return None;
    }
    fs::read_to_string(path)
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

fn safe_short_session_var(name: &str) -> Option<String> {
    let val = std::env::var(name).ok()?;
    let trimmed = val.trim();
    if trimmed.is_empty() {
        return None;
    }
    // Never expose filesystem paths or unexpectedly long values.
    if trimmed.contains('/') || trimmed.contains('\\') || trimmed.len() > 32 {
        return Some("<set>".to_string());
    }
    Some(trimmed.to_string())
}

fn read_startup_log_tail(data_root: &Path, max_lines: usize) -> Vec<String> {
    let Ok(raw) = fs::read_to_string(startup_log_path(data_root)) else {
        return Vec::new();
    };
    let lines: Vec<String> = raw
        .lines()
        .map(redact_sensitive_text)
        .collect();
    let start = lines.len().saturating_sub(max_lines);
    lines[start..].to_vec()
}

/// Builds a sanitized diagnostic bundle safe to copy/share for troubleshooting (no tokens, cookies, or home paths).
pub fn collect_sanitized_env_diagnostics(
    data_root: &Path,
    app_version: &str,
    bridge_sha256: &str,
    mpv_diag: Value,
    sandbox_detail: &str,
) -> Value {
    let gpu_env_summary = std::env::var("NOX_GPU_MODE").ok().map(|v| {
        let lower = v.trim().to_ascii_lowercase();
        match lower.as_str() {
            "hardware" | "software" | "auto" => lower,
            _ => "<custom>".to_string(),
        }
    });
    json!({
        "timestamp": Utc::now().to_rfc3339(),
        "appVersion": app_version,
        "os": std::env::consts::OS,
        "arch": std::env::consts::ARCH,
        "distro": read_linux_os_release(),
        "kernel": read_trimmed_proc_file("/proc/sys/kernel/osrelease"),
        "session": {
            "xdgSessionType": safe_short_session_var("XDG_SESSION_TYPE"),
            "waylandDisplay": safe_short_session_var("WAYLAND_DISPLAY"),
            "display": safe_short_session_var("DISPLAY"),
        },
        "namespaces": {
            "apparmorRestrictUnprivilegedUserns": read_trimmed_proc_file("/proc/sys/kernel/apparmor_restrict_unprivileged_userns"),
            "maxUserNamespaces": read_trimmed_proc_file("/proc/sys/user/max_user_namespaces"),
        },
        "webview2": {
            "runtimeVersion": detect_webview2_runtime(),
            "gpuMode": get_active_gpu_mode(),
            "detectedSoftwareGpu": detect_virtual_or_software_gpu(),
            "noxGpuModeEnv": gpu_env_summary,
        },
        "bridgeSha256": bridge_sha256,
        "sandboxDetail": redact_sensitive_text(sandbox_detail),
        "mpv": sanitize_json_value(mpv_diag),
        "startupLogTail": read_startup_log_tail(data_root, LOG_TAIL_LINES),
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn startup_log_rotates_when_exceeding_1mb() {
        let tmp = TempDir::new().unwrap();
        let dir = logs_dir(tmp.path());
        fs::create_dir_all(&dir).unwrap();
        let log_path = startup_log_path(tmp.path());
        let big = vec![b'x'; (MAX_STARTUP_LOG_BYTES as usize) + 64];
        fs::write(&log_path, &big).unwrap();

        log_step(tmp.path(), "probe", "after-rotation");

        let rotated = startup_log_rotated_path(tmp.path());
        assert!(rotated.exists(), "expected startup.log.1 to be created");
        let rotated_len = fs::metadata(&rotated).unwrap().len();
        assert!(rotated_len > MAX_STARTUP_LOG_BYTES);
        let fresh = fs::read_to_string(&log_path).unwrap();
        assert!(fresh.len() < 4096);
        assert!(fresh.contains("[probe] after-rotation"));
    }

    #[test]
    fn crash_sentinel_begin_ready_cycle() {
        let tmp = TempDir::new().unwrap();
        assert!(!begin_startup_attempt(tmp.path()));
        // Simulate crash: begin called again without mark_startup_ready.
        assert!(begin_startup_attempt(tmp.path()));
        // Clean completion clears sentinel.
        mark_startup_ready(tmp.path());
        assert!(!begin_startup_attempt(tmp.path()));
        mark_startup_ready(tmp.path());
    }

    #[test]
    fn redacts_home_paths_and_secrets() {
        let sample = "err path=/home/alice/project-nox-desktop/db.sqlite win=C:\\Users\\Bob\\AppData\\Local\\x Authorization: Bearer abc.def.ghi token=supersecret123 Cookie: sid=xyz; foo=bar sha=0123abcd";
        let out = redact_sensitive_text(sample);
        assert!(!out.contains("/home/alice"));
        assert!(!out.contains("C:\\Users\\Bob"));
        assert!(!out.contains("abc.def.ghi"));
        assert!(!out.contains("supersecret123"));
        assert!(!out.contains("sid=xyz"));
        assert!(out.contains("project-nox-desktop"));
        assert!(out.contains("sha=0123abcd"));
        if let Ok(home) = std::env::var("HOME") {
            let trimmed = home.trim().trim_end_matches('/');
            if trimmed.len() >= 3 {
                let with_home = format!("open {trimmed}/data/test.db");
                let red = redact_sensitive_text(&with_home);
                assert!(!red.contains(trimmed));
                assert!(red.contains("$HOME"));
            }
        }
    }

    #[test]
    fn gpu_fallback_decision_respects_override_and_crash() {
        assert!(!decide_gpu_mode(false, None, None).0);
        assert!(decide_gpu_mode(true, None, None).0);
        assert!(decide_gpu_mode(false, Some("Red Hat QXL controller"), None).0);
        assert!(decide_gpu_mode(false, Some("Microsoft Basic Display Adapter"), None).0);
        assert!(!decide_gpu_mode(true, Some("QXL"), Some("hardware")).0);
        assert!(!match_software_gpu_desc("NVIDIA GeForce RTX 4070"));
        assert!(match_software_gpu_desc("VMware SVGA 3D"));
    }

    #[test]
    fn merge_webview2_args_is_idempotent() {
        let once = merge_webview2_args("--lang=pt-BR", WEBVIEW2_DISABLE_GPU_FLAGS);
        let twice = merge_webview2_args(&once, WEBVIEW2_DISABLE_GPU_FLAGS);
        assert_eq!(once, twice);
        assert_eq!(twice.matches("--disable-gpu-compositing").count(), 1);
    }

    #[test]
    fn collect_sanitized_env_diagnostics_caps_tail_and_redacts() {
        let tmp = TempDir::new().unwrap();
        for i in 0..50 {
            log_step(
                tmp.path(),
                "step",
                &format!("idx={i} path=/home/charlie/file token=tok_{i}"),
            );
        }
        let diag = collect_sanitized_env_diagnostics(
            tmp.path(),
            "0.4.1",
            "deadbeef",
            json!({ "loaded": true, "path": "/home/charlie/libmpv.so", "api_key": "k123" }),
            "sandbox ok at C:\\Users\\Charlie\\bin",
        );
        let tail = diag["startupLogTail"].as_array().unwrap();
        assert_eq!(tail.len(), 40);
        let last = tail.last().unwrap().as_str().unwrap();
        assert!(last.contains("idx=49"));
        assert!(!last.contains("charlie"));
        assert!(!last.contains("tok_49"));
        assert!(!diag["mpv"]["path"].as_str().unwrap().contains("charlie"));
        assert_eq!(diag["mpv"]["api_key"].as_str().unwrap(), "<redacted>");
        assert!(!diag["sandboxDetail"].as_str().unwrap().contains("Charlie"));
    }
}
