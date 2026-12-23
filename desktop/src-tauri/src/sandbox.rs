use std::path::{Path, PathBuf};
use std::process::Stdio;
use tokio::process::Command;

#[derive(Debug, Clone)]
pub struct ResourcePaths {
    pub jre_java: PathBuf,
    pub jre_dir: PathBuf,
    pub bridge_jar: PathBuf,
    pub bridge_dir: PathBuf,
}

#[derive(Debug, Clone)]
pub struct SandboxStatus {
    pub available: bool,
    pub detail: String,
    pub bwrap_path: Option<PathBuf>,
}

pub fn resolve_resources() -> Result<ResourcePaths, String> {
    let mut candidates: Vec<PathBuf> = Vec::new();
    if let Ok(appdir) = std::env::var("APPDIR") {
        candidates.push(PathBuf::from(appdir).join("usr/share/project-nox-desktop/resources"));
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            candidates.push(dir.join("resources"));
            candidates.push(dir.join("../share/project-nox-desktop/resources"));
            candidates.push(dir.join("../../resources"));
        }
    }
    candidates.push(PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("resources"));

    for root in &candidates {
        let jre_dir = root.join("jre");
        let jre_java = if cfg!(target_os = "windows") {
            jre_dir.join("bin/java.exe")
        } else {
            jre_dir.join("bin/java")
        };
        let bridge_dir = root.join("bridge");
        let bridge_jar = bridge_dir.join("nox-ext-bridge.jar");
        if jre_java.is_file() && bridge_jar.is_file() {
            return Ok(ResourcePaths {
                jre_java,
                jre_dir,
                bridge_jar,
                bridge_dir,
            });
        }
    }
    Err(format!(
        "Recursos JRE/bridge não encontrados. Procurado em: {}",
        candidates
            .iter()
            .map(|p| p.display().to_string())
            .collect::<Vec<_>>()
            .join(", ")
    ))
}

#[cfg(target_os = "linux")]
pub fn check_sandbox() -> SandboxStatus {
    let bwrap = PathBuf::from("/usr/bin/bwrap");
    if !bwrap.is_file() {
        return SandboxStatus {
            available: false,
            detail: "bubblewrap (/usr/bin/bwrap) não instalado; execução de APKs externos bloqueada (fail-closed).".into(),
            bwrap_path: None,
        };
    }
    // Quick runtime probe confirming user namespaces actually work
    let status = std::process::Command::new(&bwrap)
        .args([
            "--unshare-pid",
            "--unshare-ipc",
            "--unshare-uts",
            "--unshare-net",
            "--die-with-parent",
            "--ro-bind",
            "/usr",
            "/usr",
            "--symlink",
            "usr/lib",
            "/lib",
            "--symlink",
            "usr/lib64",
            "/lib64",
            "--proc",
            "/proc",
            "--dev",
            "/dev",
            "--tmpfs",
            "/tmp",
            "/usr/bin/true",
        ])
        .stdout(Stdio::null())
        .stderr(Stdio::null())
        .status();
    match status {
        Ok(s) if s.success() => SandboxStatus {
            available: true,
            detail: "bubblewrap ativo (pid/ipc/uts namespaces; net isolado na conversão; sem acesso a $HOME).".into(),
            bwrap_path: Some(bwrap),
        },
        Ok(s) => SandboxStatus {
            available: false,
            detail: format!("bubblewrap falhou no teste de isolamento (exit {:?}); APKs externos bloqueados.", s.code()),
            bwrap_path: None,
        },
        Err(e) => SandboxStatus {
            available: false,
            detail: format!("Erro ao testar bubblewrap ({e}); APKs externos bloqueados."),
            bwrap_path: None,
        },
    }
}

#[cfg(not(target_os = "linux"))]
pub fn check_sandbox() -> SandboxStatus {
    #[cfg(target_os = "windows")]
    {
        return match crate::win_appcontainer::probe_appcontainer() {
            Ok(msg) => SandboxStatus {
                available: true,
                detail: msg,
                bwrap_path: None,
            },
            Err(e) => SandboxStatus {
                available: false,
                detail: format!("AppContainer indisponível (fail-closed): {e}"),
                bwrap_path: None,
            },
        };
    }
    #[cfg(not(target_os = "windows"))]
    {
        SandboxStatus {
            available: false,
            detail: "Sandbox nativa ainda não validada neste SO; APKs externos bloqueados.".into(),
            bwrap_path: None,
        }
    }
}

#[cfg(target_os = "windows")]
pub fn build_convert_command(
    res: &ResourcePaths,
    _sandbox: &SandboxStatus,
    apk_path: &Path,
    out_dir: &Path,
    out_jar_name: &str,
    out_meta_name: &str,
) -> Result<Command, String> {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    std::fs::create_dir_all(out_dir).map_err(|e| format!("Erro criando dir de conversão: {e}"))?;
    let mut cmd = Command::new(&res.jre_java);
    cmd.creation_flags(CREATE_NO_WINDOW);
    cmd.env_clear();
    for k in ["SystemRoot", "TEMP", "TMP", "PATH", "WINDIR"] {
        if let Ok(v) = std::env::var(k) {
            cmd.env(k, v);
        }
    }
    cmd.args(["-Dfile.encoding=UTF-8", "-Xmx384m", "-jar"])
        .arg(&res.bridge_jar)
        .arg("--convert")
        .arg(apk_path)
        .arg(out_dir.join(out_jar_name))
        .arg(out_dir.join(out_meta_name));
    Ok(cmd)
}

#[cfg(target_os = "windows")]
pub fn build_worker_command(
    res: &ResourcePaths,
    _sandbox: &SandboxStatus,
    origin_data_dir: &Path,
    _ext_jars_dir: &Path,
    idle_sec: u64,
) -> Result<Command, String> {
    use std::os::windows::process::CommandExt;
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;
    std::fs::create_dir_all(origin_data_dir)
        .map_err(|e| format!("Erro criando dir sandbox: {e}"))?;
    let mut cmd = Command::new(&res.jre_java);
    cmd.creation_flags(CREATE_NO_WINDOW);
    cmd.env_clear();
    for k in ["SystemRoot", "TEMP", "TMP", "PATH", "WINDIR"] {
        if let Ok(v) = std::env::var(k) {
            cmd.env(k, v);
        }
    }
    cmd.arg("-Dfile.encoding=UTF-8")
        .arg("-Xmx384m")
        .arg(format!("-Duser.home={}", origin_data_dir.display()))
        .arg("-jar")
        .arg(&res.bridge_jar)
        .arg("--serve")
        .arg("--data-dir")
        .arg(origin_data_dir)
        .arg("--idle-sec")
        .arg(idle_sec.to_string());
    Ok(cmd)
}

#[cfg(target_os = "linux")]
pub fn build_convert_command(
    res: &ResourcePaths,
    sandbox: &SandboxStatus,
    apk_path: &Path,
    out_dir: &Path,
    out_jar_name: &str,
    out_meta_name: &str,
) -> Result<Command, String> {
    let bwrap = sandbox
        .bwrap_path
        .as_ref()
        .ok_or_else(|| format!("Sandbox indisponível: {}", sandbox.detail))?;
    std::fs::create_dir_all(out_dir).map_err(|e| format!("Erro criando dir de conversão: {e}"))?;
    let apk_abs = apk_path
        .canonicalize()
        .map_err(|e| format!("APK inválido: {e}"))?;
    let out_abs = out_dir
        .canonicalize()
        .map_err(|e| format!("Dir de saída inválido: {e}"))?;

    let mut cmd = Command::new(bwrap);
    cmd.args([
        "--unshare-pid",
        "--unshare-ipc",
        "--unshare-uts",
        "--unshare-net", // Conversion is strictly offline
        "--die-with-parent",
        "--new-session",
        "--cap-drop",
        "ALL",
        "--ro-bind",
        "/usr",
        "/usr",
        "--symlink",
        "usr/lib",
        "/lib",
        "--symlink",
        "usr/lib64",
        "/lib64",
        "--proc",
        "/proc",
        "--dev",
        "/dev",
        "--tmpfs",
        "/tmp",
        "--ro-bind",
    ]);
    cmd.arg(&res.jre_dir).arg("/opt/nox-jre");
    cmd.arg("--ro-bind").arg(&res.bridge_dir).arg("/opt/nox-bridge");
    cmd.arg("--ro-bind").arg(&apk_abs).arg("/in/ext.apk");
    cmd.arg("--bind").arg(&out_abs).arg("/out");
    cmd.args([
        "--setenv",
        "HOME",
        "/tmp",
        "--setenv",
        "PATH",
        "/usr/bin:/bin",
        "--setenv",
        "LANG",
        "C.UTF-8",
        "--setenv",
        "LC_ALL",
        "C.UTF-8",
        "--",
        "/opt/nox-jre/bin/java",
        "-Dfile.encoding=UTF-8",
        "-Xmx384m",
        "-jar",
        "/opt/nox-bridge/nox-ext-bridge.jar",
        "--convert",
        "/in/ext.apk",
    ]);
    cmd.arg(format!("/out/{out_jar_name}"));
    cmd.arg(format!("/out/{out_meta_name}"));
    Ok(cmd)
}

#[cfg(target_os = "linux")]
pub fn build_worker_command(
    res: &ResourcePaths,
    sandbox: &SandboxStatus,
    origin_data_dir: &Path,
    ext_jars_dir: &Path,
    idle_sec: u64,
) -> Result<Command, String> {
    let bwrap = sandbox
        .bwrap_path
        .as_ref()
        .ok_or_else(|| format!("Sandbox indisponível: {}", sandbox.detail))?;
    std::fs::create_dir_all(origin_data_dir)
        .map_err(|e| format!("Erro criando dir sandbox: {e}"))?;
    std::fs::create_dir_all(ext_jars_dir)
        .map_err(|e| format!("Erro criando dir de extensões: {e}"))?;
    let data_abs = origin_data_dir
        .canonicalize()
        .map_err(|e| format!("Dir sandbox inválido: {e}"))?;
    let ext_abs = ext_jars_dir
        .canonicalize()
        .map_err(|e| format!("Dir extensões inválido: {e}"))?;

    let mut cmd = Command::new(bwrap);
    cmd.args([
        "--unshare-pid",
        "--unshare-ipc",
        "--unshare-uts",
        "--die-with-parent",
        "--new-session",
        "--cap-drop",
        "ALL",
        "--ro-bind",
        "/usr",
        "/usr",
        "--symlink",
        "usr/lib",
        "/lib",
        "--symlink",
        "usr/lib64",
        "/lib64",
        "--ro-bind",
        "/etc/resolv.conf",
        "/etc/resolv.conf",
    ]);
    for etc_dir in ["/etc/ssl", "/etc/ca-certificates", "/etc/pki"] {
        if Path::new(etc_dir).exists() {
            cmd.args(["--ro-bind", etc_dir, etc_dir]);
        }
    }
    cmd.args(["--proc", "/proc", "--dev", "/dev", "--tmpfs", "/tmp"]);
    cmd.arg("--ro-bind").arg(&res.jre_dir).arg("/opt/nox-jre");
    cmd.arg("--ro-bind").arg(&res.bridge_dir).arg("/opt/nox-bridge");
    cmd.arg("--ro-bind").arg(&ext_abs).arg("/ext");
    cmd.arg("--bind").arg(&data_abs).arg("/data");
    cmd.args([
        "--setenv",
        "HOME",
        "/data",
        "--setenv",
        "PATH",
        "/usr/bin:/bin",
        "--setenv",
        "LANG",
        "C.UTF-8",
        "--setenv",
        "LC_ALL",
        "C.UTF-8",
        "--",
        "/opt/nox-jre/bin/java",
        "-Dfile.encoding=UTF-8",
        "-Xmx256m",
        "-jar",
        "/opt/nox-bridge/nox-ext-bridge.jar",
        "--serve",
        "--data-dir",
        "/data",
        "--idle-sec",
    ]);
    cmd.arg(idle_sec.to_string());
    Ok(cmd)
}

#[cfg(not(any(target_os = "linux", target_os = "windows")))]
pub fn build_convert_command(
    _res: &ResourcePaths,
    sandbox: &SandboxStatus,
    _apk_path: &Path,
    _out_dir: &Path,
    _out_jar_name: &str,
    _out_meta_name: &str,
) -> Result<Command, String> {
    Err(format!("Sandbox indisponível: {}", sandbox.detail))
}

#[cfg(not(any(target_os = "linux", target_os = "windows")))]
pub fn build_worker_command(
    _res: &ResourcePaths,
    sandbox: &SandboxStatus,
    _origin_data_dir: &Path,
    _ext_jars_dir: &Path,
    _idle_sec: u64,
) -> Result<Command, String> {
    Err(format!("Sandbox indisponível: {}", sandbox.detail))
}
