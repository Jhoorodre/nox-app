//! Single-instance advisory lock + visible-screen window geometry guard.

use serde::{Deserialize, Serialize};
use std::fs::File;
use std::path::Path;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WindowGeometry {
    pub x: i32,
    pub y: i32,
    pub width: u32,
    pub height: u32,
}

#[derive(Debug, Clone, Copy)]
pub struct MonitorRect {
    pub x: i32,
    pub y: i32,
    pub width: u32,
    pub height: u32,
}

/// Ensures restored window position always stays visible on at least one attached monitor
/// (e.g., never opens off-screen after unplugging a secondary monitor).
pub fn clamp_geometry_to_monitors(saved: &WindowGeometry, monitors: &[MonitorRect]) -> WindowGeometry {
    let w = saved.width.clamp(900, 7680);
    let h = saved.height.clamp(600, 4320);
    if monitors.is_empty() {
        return WindowGeometry { x: 80, y: 80, width: w, height: h };
    }
    let visible = monitors.iter().any(|m| {
        let right = m.x + m.width as i32;
        let bottom = m.y + m.height as i32;
        saved.x >= m.x - 100 && saved.x < right - 100 && saved.y >= m.y - 20 && saved.y < bottom - 100
    });
    if visible {
        WindowGeometry { x: saved.x, y: saved.y, width: w, height: h }
    } else {
        let primary = monitors[0];
        WindowGeometry {
            x: primary.x + 60,
            y: primary.y + 60,
            width: w.min(primary.width),
            height: h.min(primary.height),
        }
    }
}

pub struct SingleInstanceGuard {
    _file: File,
}

impl SingleInstanceGuard {
    /// Acquires an exclusive non-blocking POSIX lock so two Nox Desktop instances never
    /// fight over the same SQLite DB or Nox Sync port.
    pub fn acquire(lock_path: &Path) -> Result<Self, String> {
        if let Some(parent) = lock_path.parent() {
            std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let mut opts = std::fs::OpenOptions::new();
        opts.create(true).read(true).write(true);
        #[cfg(windows)]
        {
            use std::os::windows::fs::OpenOptionsExt;
            opts.share_mode(0);
        }
        let file = opts
            .open(lock_path)
            .map_err(|e| format!("Falha criando lock de instância única: {e}"))?;
        #[cfg(unix)]
        {
            use std::os::unix::io::AsRawFd;
            extern "C" {
                fn flock(fd: i32, operation: i32) -> i32;
            }
            const LOCK_EX: i32 = 2;
            const LOCK_NB: i32 = 4;
            let rc = unsafe { flock(file.as_raw_fd(), LOCK_EX | LOCK_NB) };
            if rc != 0 {
                return Err("Outra instância do Project Nox Desktop já está em execução.".into());
            }
        }
        Ok(Self { _file: file })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn clamps_offscreen_window_back_to_primary_monitor() {
        let mons = [MonitorRect { x: 0, y: 0, width: 1920, height: 1080 }];
        let off = WindowGeometry { x: 3200, y: 200, width: 1280, height: 800 };
        let fixed = clamp_geometry_to_monitors(&off, &mons);
        assert!(fixed.x >= 0 && fixed.x < 1920);
        assert!(fixed.y >= 0 && fixed.y < 1080);
    }

    #[test]
    fn prevents_second_instance_lock() {
        let tmp = TempDir::new().unwrap();
        let lp = tmp.path().join("nox.lock");
        let _g1 = SingleInstanceGuard::acquire(&lp).unwrap();
        assert!(SingleInstanceGuard::acquire(&lp).is_err());
    }
}
