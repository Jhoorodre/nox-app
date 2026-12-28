//! Native desktop anime player controller backed by `mpv` with hardware decoding
//! (`--hwdec=auto-safe` for AMD VA-API/Vulkan with automatic software fallback),
//! ASS/SRT/VTT subtitles, custom headers, speed, seek, and IPC socket progress tracking.

use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::PathBuf;
use std::process::Stdio;
use tokio::process::Command;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlayerCapabilities {
    pub mpv_available: bool,
    pub mpv_path: Option<String>,
    pub vaapi_device_present: bool,
    pub preferred_hwdec: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlayRequest {
    pub source: String,
    pub title: String,
    pub start_seconds: f64,
    pub speed: f64,
    pub subtitle_paths: Vec<String>,
    pub headers: HashMap<String, String>,
    pub hw_accel: bool,
}

pub fn detect_player_capabilities() -> PlayerCapabilities {
    let mpv_path = find_in_path("mpv").or_else(|| {
        crate::mpv_ffi::is_libmpv_available().map(|p| p.to_string_lossy().to_string())
    });
    let vaapi_device_present = std::path::Path::new("/dev/dri/renderD128").exists();
    PlayerCapabilities {
        mpv_available: mpv_path.is_some(),
        mpv_path,
        vaapi_device_present,
        preferred_hwdec: if cfg!(target_os = "windows") {
            "auto-safe (D3D11VA/DXVA2 -> software fallback)".into()
        } else if vaapi_device_present {
            "auto-safe (VA-API/Vulkan -> software fallback)".into()
        } else {
            "software".into()
        },
    }
}

pub fn build_mpv_args(req: &PlayRequest, ipc_socket: &PathBuf) -> Vec<String> {
    let mut args = vec![
        format!("--force-media-title={}", req.title),
        format!("--input-ipc-server={}", ipc_socket.to_string_lossy()),
        "--no-terminal".to_string(),
        "--keep-open=no".to_string(),
        if req.hw_accel {
            "--hwdec=auto-safe".to_string()
        } else {
            "--hwdec=no".to_string()
        },
        format!("--speed={:.2}", req.speed.clamp(0.25, 4.0)),
    ];
    if req.start_seconds > 1.0 {
        args.push(format!("--start={:.1}", req.start_seconds));
    }
    for sub in &req.subtitle_paths {
        if !sub.trim().is_empty() {
            args.push(format!("--sub-file={}", sub.trim()));
        }
    }
    if !req.headers.is_empty() {
        let joined = req
            .headers
            .iter()
            .map(|(k, v)| format!("{k}: {v}"))
            .collect::<Vec<_>>()
            .join(",");
        args.push(format!("--http-header-fields={joined}"));
    }
    args.push(req.source.clone());
    args
}

pub async fn launch_mpv(req: PlayRequest) -> Result<String, String> {
    let caps = detect_player_capabilities();
    let bin = caps
        .mpv_path
        .ok_or_else(|| "mpv não encontrado no sistema. Instale 'mpv' para reprodução nativa.".to_string())?;
    let runtime = std::env::var("XDG_RUNTIME_DIR").unwrap_or_else(|_| "/tmp".into());
    let sock = PathBuf::from(runtime).join(format!("nox-mpv-{}.sock", std::process::id()));
    let args = build_mpv_args(&req, &sock);
    Command::new(bin)
        .args(&args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .spawn()
        .map_err(|e| format!("Falha iniciando mpv: {e}"))?;
    Ok(sock.to_string_lossy().to_string())
}

fn find_in_path(name: &str) -> Option<String> {
    let path_var = std::env::var_os("PATH")?;
    for dir in std::env::split_paths(&path_var) {
        let candidate = dir.join(name);
        if candidate.is_file() {
            return Some(candidate.to_string_lossy().to_string());
        }
    }
    None
}
