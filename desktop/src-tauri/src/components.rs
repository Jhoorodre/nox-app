//! Optional Large Components Manager (P0-05 / P0-06).
//!
//! Essential runtimes (`libmpv`, JRE, bridge JAR, PP-OCRv6 base, MSVC DLLs) are
//! already bundled with the desktop app and are NOT managed here.
//!
//! This module manages strictly optional downloadable assets under
//! `<data_root>/components/<id>/` with:
//! - Explicit version + SHA-256 pinning (never downloads unpinned external URLs or arbitrary executables).
//! - HTTP `Range` resume into `<data_root>/components/.staging/<id>.part` (`206 Partial Content` vs `200 OK`).
//! - Bounded retries, `Arc<AtomicBool>` cancellation, and clear offline/network diagnostics.
//! - Mandatory SHA-256 verification before atomic ZIP extraction and swap (rollback leaves prior version intact).
//! - Hardened ZIP extraction blocking path traversal (`..`, absolute paths, drive prefixes, `\`), symlinks,
//!   special files, executable extensions/bits/magic headers, and zip-bombs.
//! - Atomic consent/state persistence (`declined_once`, `installed_version`, `last_error`) in
//!   `<data_root>/components/state.json`.
//! - ZERO `sudo`, ZERO executable downloads.

use reqwest::header::{ACCEPT_ENCODING, CONTENT_RANGE, RANGE};
use reqwest::StatusCode;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::io::{Read, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;
use url::Url;
use zip::ZipArchive;

const COMPONENTS_DIR_NAME: &str = "components";
const STAGING_DIR_NAME: &str = ".staging";
const STATE_FILE_NAME: &str = "state.json";
const INSTALLED_MANIFEST_FILE: &str = "installed_manifest.json";

const MAX_RETRIES: usize = 3;
const CONNECT_TIMEOUT_SECS: u64 = 10;
const READ_TIMEOUT_SECS: u64 = 30;
const MAX_ARCHIVE_BYTES: u64 = 512 * 1024 * 1024;
const MAX_ZIP_ENTRIES: usize = 2048;
const MAX_SINGLE_FILE_BYTES: u64 = 256 * 1024 * 1024;
const MAX_TOTAL_EXTRACTED_BYTES: u64 = 512 * 1024 * 1024;

const BLOCKED_EXTENSIONS: &[&str] = &[
    "exe", "dll", "so", "dylib", "bat", "cmd", "ps1", "sh", "bash", "zsh", "fish", "msi",
    "appimage", "bin", "elf", "jar", "apk", "dex", "py", "pyc", "js", "mjs", "cjs", "vbs",
    "vbe", "wsf", "scr", "com", "sys", "drv", "pif", "run",
];

static NONCE_COUNTER: AtomicU64 = AtomicU64::new(1);

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentSpec {
    pub id: String,
    pub name: String,
    pub description: String,
    pub version: String,
    pub url: String,
    pub sha256: String,
    pub size_bytes: u64,
    pub optional: bool,
    #[serde(default)]
    pub files: Vec<String>,
    #[serde(default)]
    pub download_available: bool,
    #[serde(default)]
    pub unavailable_reason: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentEntryState {
    #[serde(default)]
    pub declined_once: bool,
    #[serde(default)]
    pub installed_version: Option<String>,
    #[serde(default)]
    pub last_error: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentsState {
    #[serde(default)]
    pub entries: BTreeMap<String, ComponentEntryState>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledManifest {
    pub id: String,
    pub version: String,
    pub archive_sha256: String,
    pub files: BTreeMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentStatusDto {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default)]
    pub version: String,
    #[serde(default)]
    pub has_partial: bool,
    pub spec: ComponentSpec,
    pub installed: bool,
    pub installed_version: Option<String>,
    pub install_dir: String,
    pub part_bytes: u64,
    pub declined_once: bool,
    pub last_error: Option<String>,
    pub download_available: bool,
    pub unavailable_reason: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ComponentProgressEvent {
    pub id: String,
    pub downloaded_bytes: u64,
    pub total_bytes: u64,
    pub percent: f64,
    pub phase: String,
}

/// Built-in catalog of strictly optional components.
/// External URLs remain `download_available: false` until version + SHA-256 are pinned.
pub fn builtin_optional_components() -> Vec<ComponentSpec> {
    vec![
        ComponentSpec {
            id: "anime4k-shaders".into(),
            name: "Shaders Anime4K (GLSL)".into(),
            description: "Pacote opcional oficial de 39 shaders GLSL Anime4K v4.0.1 para upscaling no player mpv.".into(),
            version: "4.0.1".into(),
            url: "https://github.com/bloc97/Anime4K/releases/download/v4.0.1/Anime4K_v4.0.zip".into(),
            sha256: "139cd282086457c5adc79caf7b75b8b825091d71c9b54958c18745fea62d7ed7".into(),
            size_bytes: 776_303,
            optional: true,
            files: Vec::new(),
            download_available: true,
            unavailable_reason: None,
        },
        ComponentSpec {
            id: "ocr-lang-extra".into(),
            name: "Pacote OCR Idiomas Extras".into(),
            description: "Modelos opcionais adicionais para idiomas extras no OCR (PP-OCRv6 base já incluído).".into(),
            version: "unpinned".into(),
            url: String::new(),
            sha256: String::new(),
            size_bytes: 0,
            optional: true,
            files: Vec::new(),
            download_available: false,
            unavailable_reason: Some("SHA-256 aguardando fixação de versão".into()),
        },
    ]
}

pub fn validate_component_id(id: &str) -> Result<(), String> {
    if id.is_empty() || id.len() > 64 {
        return Err(format!("ID de componente inválido: '{id}'"));
    }
    let mut chars = id.chars();
    let first = chars.next().unwrap();
    if !first.is_ascii_lowercase() && !first.is_ascii_digit() {
        return Err(format!("ID de componente deve iniciar com [a-z0-9]: '{id}'"));
    }
    if !chars.all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '-' || c == '_') {
        return Err(format!(
            "ID de componente contém caracteres inválidos: '{id}'"
        ));
    }
    Ok(())
}

fn components_root(data_root: &Path) -> PathBuf {
    data_root.join(COMPONENTS_DIR_NAME)
}

fn staging_root(data_root: &Path) -> PathBuf {
    components_root(data_root).join(STAGING_DIR_NAME)
}

fn component_dir(data_root: &Path, id: &str) -> PathBuf {
    components_root(data_root).join(id)
}

fn part_file_path(data_root: &Path, id: &str) -> PathBuf {
    staging_root(data_root).join(format!("{id}.part"))
}

fn state_file_path(data_root: &Path) -> PathBuf {
    components_root(data_root).join(STATE_FILE_NAME)
}

fn is_valid_sha256_hex(raw: &str) -> bool {
    let s = raw.trim();
    s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit())
}

fn is_spec_downloadable(spec: &ComponentSpec) -> Result<(), String> {
    if !spec.optional {
        return Err(format!(
            "Componente '{}' faz parte do runtime essencial já empacotado.",
            spec.id
        ));
    }
    if !spec.download_available {
        let reason = spec
            .unavailable_reason
            .as_deref()
            .unwrap_or("SHA-256 aguardando fixação de versão");
        return Err(format!(
            "Download indisponível para '{}': {reason}",
            spec.id
        ));
    }
    if !is_valid_sha256_hex(&spec.sha256) {
        return Err(format!(
            "Download bloqueado para '{}': SHA-256 ausente ou inválido (fixação obrigatória).",
            spec.id
        ));
    }
    let parsed = Url::parse(spec.url.trim())
        .map_err(|e| format!("URL inválida para '{}': {e}", spec.id))?;
    match parsed.scheme() {
        "https" => Ok(()),
        "http" => {
            let is_loopback = matches!(
                parsed.host_str(),
                Some("127.0.0.1") | Some("localhost") | Some("[::1]") | Some("::1")
            );
            if is_loopback {
                Ok(())
            } else {
                Err(format!(
                    "URL HTTP não criptografada bloqueada para '{}': use HTTPS.",
                    spec.id
                ))
            }
        }
        other => Err(format!(
            "Esquema de URL não permitido ('{other}') para '{}'.",
            spec.id
        )),
    }
}

fn next_nonce() -> String {
    let seq = NONCE_COUNTER.fetch_add(1, Ordering::Relaxed);
    let ts = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_nanos();
    format!("{}-{ts}-{seq}", std::process::id())
}

pub fn load_state(data_root: &Path) -> ComponentsState {
    let p = state_file_path(data_root);
    let Ok(raw) = std::fs::read_to_string(&p) else {
        return ComponentsState::default();
    };
    serde_json::from_str(&raw).unwrap_or_default()
}

pub fn save_state(data_root: &Path, state: &ComponentsState) -> Result<(), String> {
    let root = components_root(data_root);
    std::fs::create_dir_all(&root)
        .map_err(|e| format!("Erro criando diretório de componentes: {e}"))?;
    let dst = state_file_path(data_root);
    let tmp = root.join(format!("{STATE_FILE_NAME}.{}.tmp", next_nonce()));
    let json = serde_json::to_string_pretty(state).map_err(|e| e.to_string())?;
    let mut f = std::fs::File::create(&tmp)
        .map_err(|e| format!("Erro criando staging de state.json: {e}"))?;
    f.write_all(json.as_bytes())
        .and_then(|_| f.sync_all())
        .map_err(|e| {
            let _ = std::fs::remove_file(&tmp);
            format!("Erro gravando state.json: {e}")
        })?;
    drop(f);
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600));
    }
    std::fs::rename(&tmp, &dst).map_err(|e| {
        let _ = std::fs::remove_file(&tmp);
        format!("Erro substituindo state.json: {e}")
    })?;
    Ok(())
}

fn update_entry_state(
    data_root: &Path,
    id: &str,
    mutate: impl FnOnce(&mut ComponentEntryState),
) -> Result<ComponentEntryState, String> {
    let mut state = load_state(data_root);
    let entry = state.entries.entry(id.to_string()).or_default();
    mutate(entry);
    let snapshot = entry.clone();
    save_state(data_root, &state)?;
    Ok(snapshot)
}

pub fn set_component_declined_once(
    data_root: &Path,
    id: &str,
    declined: bool,
) -> Result<(), String> {
    validate_component_id(id)?;
    update_entry_state(data_root, id, |e| {
        e.declined_once = declined;
    })?;
    Ok(())
}

fn build_status_dto(data_root: &Path, spec: &ComponentSpec, state: &ComponentsState) -> ComponentStatusDto {
    let entry = state.entries.get(&spec.id).cloned().unwrap_or_default();
    let dir = component_dir(data_root, &spec.id);
    let manifest_ok = dir.join(INSTALLED_MANIFEST_FILE).is_file();
    let installed = manifest_ok && entry.installed_version.is_some();
    let part_bytes = std::fs::metadata(part_file_path(data_root, &spec.id))
        .map(|m| m.len())
        .unwrap_or(0);
    let dl_ok = is_spec_downloadable(spec).is_ok();
    let reason = if dl_ok {
        None
    } else {
        Some(
            spec.unavailable_reason
                .clone()
                .unwrap_or_else(|| "SHA-256 aguardando fixação de versão".into()),
        )
    };
    ComponentStatusDto {
        id: spec.id.clone(),
        name: spec.name.clone(),
        description: spec.description.clone(),
        version: spec.version.clone(),
        has_partial: part_bytes > 0,
        spec: spec.clone(),
        installed,
        installed_version: if manifest_ok {
            entry.installed_version
        } else {
            None
        },
        install_dir: dir.to_string_lossy().into_owned(),
        part_bytes,
        declined_once: entry.declined_once,
        last_error: entry.last_error,
        download_available: dl_ok,
        unavailable_reason: reason,
    }
}

pub fn list_components(data_root: &Path) -> Vec<ComponentStatusDto> {
    let state = load_state(data_root);
    builtin_optional_components()
        .iter()
        .map(|spec| build_status_dto(data_root, spec, &state))
        .collect()
}

fn sha256_file(path: &Path) -> Result<String, String> {
    let mut f = std::fs::File::open(path)
        .map_err(|e| format!("Erro abrindo '{}' para SHA-256: {e}", path.display()))?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 32 * 1024];
    loop {
        let n = f
            .read(&mut buf)
            .map_err(|e| format!("Erro lendo '{}' para SHA-256: {e}", path.display()))?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}

fn parse_content_range(header_val: &str) -> Option<(u64, Option<u64>)> {
    let rest = header_val
        .trim()
        .strip_prefix("bytes ")
        .or_else(|| header_val.trim().strip_prefix("BYTES "))?;
    let (range_part, total_part) = rest.split_once('/')?;
    let (start_s, _end_s) = range_part.split_once('-')?;
    let start = start_s.trim().parse::<u64>().ok()?;
    let total = if total_part.trim() == "*" {
        None
    } else {
        Some(total_part.trim().parse::<u64>().ok()?)
    };
    Some((start, total))
}

fn classify_reqwest_error(url: &str, err: &reqwest::Error) -> String {
    if err.is_connect() {
        format!("Sem conexão ou servidor indisponível ao acessar {url}: {err}")
    } else if err.is_timeout() {
        format!("Tempo esgotado na conexão ao acessar {url}: {err}")
    } else {
        format!("Erro de rede ao baixar {url}: {err}")
    }
}

fn validate_zip_entry_path(raw: &str) -> Result<PathBuf, String> {
    if raw.is_empty() {
        return Err("Entrada ZIP vazia rejeitada.".into());
    }
    if raw.contains('\0') {
        return Err(format!("Entrada ZIP com byte nulo rejeitada: '{raw}'"));
    }
    if raw.contains('\\') {
        return Err(format!(
            "Entrada ZIP com separador invertido rejeitada: '{raw}'"
        ));
    }
    if raw.starts_with('/') {
        return Err(format!("Entrada ZIP com caminho absoluto rejeitada: '{raw}'"));
    }
    let bytes = raw.as_bytes();
    if bytes.len() >= 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':' {
        return Err(format!("Entrada ZIP com prefixo de drive rejeitada: '{raw}'"));
    }
    let mut clean = PathBuf::new();
    for comp in Path::new(raw).components() {
        match comp {
            Component::Normal(seg) => {
                let s = seg.to_string_lossy();
                if s == ".." {
                    return Err(format!("Entrada ZIP com traversal '..' rejeitada: '{raw}'"));
                }
                clean.push(seg);
            }
            Component::CurDir => continue,
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                return Err(format!("Entrada ZIP fora da raiz permitida rejeitada: '{raw}'"));
            }
        }
    }
    if clean.as_os_str().is_empty() {
        return Err(format!("Entrada ZIP inválida rejeitada: '{raw}'"));
    }
    Ok(clean)
}

fn is_blocked_extension(path: &Path) -> bool {
    path.extension()
        .and_then(|e| e.to_str())
        .map(|ext| {
            let low = ext.to_ascii_lowercase();
            BLOCKED_EXTENSIONS.contains(&low.as_str())
        })
        .unwrap_or(false)
}

fn is_executable_magic(prefix: &[u8]) -> bool {
    prefix.starts_with(b"\x7fELF")
        || prefix.starts_with(b"MZ")
        || prefix.starts_with(&[0xfe, 0xed, 0xfa, 0xce])
        || prefix.starts_with(&[0xfe, 0xed, 0xfa, 0xcf])
        || prefix.starts_with(&[0xce, 0xfa, 0xed, 0xfe])
        || prefix.starts_with(&[0xcf, 0xfa, 0xed, 0xfe])
        || prefix.starts_with(&[0xca, 0xfe, 0xba, 0xbe])
        || prefix.starts_with(b"#!")
}

fn extract_verified_zip_atomic(
    data_root: &Path,
    spec: &ComponentSpec,
    archive_path: &Path,
    verified_archive_sha: &str,
) -> Result<(), String> {
    let f = std::fs::File::open(archive_path)
        .map_err(|e| format!("Erro abrindo pacote verificado: {e}"))?;
    let mut zip =
        ZipArchive::new(f).map_err(|e| format!("Arquivo ZIP inválido para '{}': {e}", spec.id))?;
    if zip.len() > MAX_ZIP_ENTRIES {
        return Err(format!(
            "Pacote '{}' excede limite seguro de entradas ({MAX_ZIP_ENTRIES}).",
            spec.id
        ));
    }

    let staging = staging_root(data_root);
    std::fs::create_dir_all(&staging)
        .map_err(|e| format!("Erro criando diretório staging: {e}"))?;
    let nonce = next_nonce();
    let extract_dir = staging.join(format!("{}-extract-{nonce}", spec.id));
    let bak_dir = staging.join(format!("{}-bak-{nonce}", spec.id));
    std::fs::create_dir_all(&extract_dir)
        .map_err(|e| format!("Erro criando diretório de extração: {e}"))?;

    let result: Result<BTreeMap<String, String>, String> = (|| {
        let mut total_extracted = 0u64;
        let mut file_hashes = BTreeMap::new();

        for i in 0..zip.len() {
            let entry = zip
                .by_index(i)
                .map_err(|e| format!("Erro lendo entrada #{i} do ZIP: {e}"))?;
            let raw_name = entry.name().to_string();

            if entry.enclosed_name().is_none() {
                return Err(format!(
                    "Entrada ZIP insegura (enclosed_name) rejeitada: '{raw_name}'"
                ));
            }
            let rel = validate_zip_entry_path(&raw_name)?;

            if let Some(mode) = entry.unix_mode() {
                let ftype = mode & 0o170000;
                if ftype == 0o120000 {
                    return Err(format!("Symlink proibido no pacote ZIP: '{raw_name}'"));
                }
                if ftype != 0 && ftype != 0o100000 && ftype != 0o040000 {
                    return Err(format!(
                        "Tipo de arquivo especial proibido no pacote ZIP: '{raw_name}'"
                    ));
                }
                if !entry.is_dir() && (mode & 0o111) != 0 {
                    return Err(format!(
                        "Arquivo executável (permissão +x) proibido no pacote ZIP: '{raw_name}'"
                    ));
                }
            }

            if entry.is_dir() {
                std::fs::create_dir_all(extract_dir.join(&rel))
                    .map_err(|e| format!("Erro criando subdiretório '{}': {e}", rel.display()))?;
                continue;
            }

            if is_blocked_extension(&rel) {
                return Err(format!(
                    "Extensão executável/script proibida no pacote ZIP: '{raw_name}'"
                ));
            }
            if rel.file_name().and_then(|n| n.to_str()) == Some(INSTALLED_MANIFEST_FILE) {
                return Err(format!(
                    "Nome reservado proibido no pacote ZIP: '{INSTALLED_MANIFEST_FILE}'"
                ));
            }

            let dst = extract_dir.join(&rel);
            if let Some(parent) = dst.parent() {
                std::fs::create_dir_all(parent)
                    .map_err(|e| format!("Erro criando diretório pai '{}': {e}", parent.display()))?;
            }

            let mut out = std::fs::File::create(&dst)
                .map_err(|e| format!("Erro criando '{}': {e}", dst.display()))?;
            let mut hasher = Sha256::new();
            let mut magic = [0u8; 8];
            let mut magic_len = 0usize;
            let mut entry_bytes = 0u64;
            let mut limited = entry.take(MAX_SINGLE_FILE_BYTES + 1);
            let mut buf = [0u8; 16 * 1024];

            loop {
                let n = limited
                    .read(&mut buf)
                    .map_err(|e| format!("Erro extraindo '{raw_name}': {e}"))?;
                if n == 0 {
                    break;
                }
                entry_bytes += n as u64;
                if entry_bytes > MAX_SINGLE_FILE_BYTES {
                    return Err(format!(
                        "Arquivo '{raw_name}' excedeu limite anti zip-bomb ({MAX_SINGLE_FILE_BYTES} B)."
                    ));
                }
                total_extracted += n as u64;
                if total_extracted > MAX_TOTAL_EXTRACTED_BYTES {
                    return Err(format!(
                        "Pacote '{}' excedeu limite total extraído ({MAX_TOTAL_EXTRACTED_BYTES} B).",
                        spec.id
                    ));
                }
                if magic_len < magic.len() {
                    let copy_n = (magic.len() - magic_len).min(n);
                    magic[magic_len..magic_len + copy_n].copy_from_slice(&buf[..copy_n]);
                    magic_len += copy_n;
                }
                hasher.update(&buf[..n]);
                out.write_all(&buf[..n])
                    .map_err(|e| format!("Erro gravando '{}': {e}", dst.display()))?;
            }
            if is_executable_magic(&magic[..magic_len]) {
                return Err(format!(
                    "Binário/script executável detectado por assinatura em '{raw_name}'."
                ));
            }
            out.sync_all()
                .map_err(|e| format!("Erro sincronizando '{}': {e}", dst.display()))?;
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = std::fs::set_permissions(&dst, std::fs::Permissions::from_mode(0o644));
            }
            let rel_key = rel
                .components()
                .map(|c| c.as_os_str().to_string_lossy().into_owned())
                .collect::<Vec<_>>()
                .join("/");
            file_hashes.insert(rel_key, hex::encode(hasher.finalize()));
        }

        if file_hashes.is_empty() {
            return Err(format!(
                "Pacote '{}' não contém arquivos instaláveis.",
                spec.id
            ));
        }
        for required in &spec.files {
            let norm = validate_zip_entry_path(required)?
                .components()
                .map(|c| c.as_os_str().to_string_lossy().into_owned())
                .collect::<Vec<_>>()
                .join("/");
            if !file_hashes.contains_key(&norm) {
                return Err(format!(
                    "Arquivo esperado '{norm}' ausente no pacote '{}'.",
                    spec.id
                ));
            }
        }
        Ok(file_hashes)
    })();

    let file_hashes = match result {
        Ok(map) => map,
        Err(e) => {
            let _ = std::fs::remove_dir_all(&extract_dir);
            return Err(e);
        }
    };

    let manifest = InstalledManifest {
        id: spec.id.clone(),
        version: spec.version.clone(),
        archive_sha256: verified_archive_sha.to_string(),
        files: file_hashes,
    };
    let manifest_json = serde_json::to_string_pretty(&manifest).map_err(|e| e.to_string())?;
    let manifest_path = extract_dir.join(INSTALLED_MANIFEST_FILE);
    if let Err(e) = std::fs::File::create(&manifest_path)
        .and_then(|mut f| f.write_all(manifest_json.as_bytes()).and_then(|_| f.sync_all()))
    {
        let _ = std::fs::remove_dir_all(&extract_dir);
        return Err(format!("Erro gravando manifesto de componente: {e}"));
    }

    let target_dir = component_dir(data_root, &spec.id);
    if target_dir.exists() {
        std::fs::rename(&target_dir, &bak_dir).map_err(|e| {
            let _ = std::fs::remove_dir_all(&extract_dir);
            format!("Erro preparando swap atômico de '{}': {e}", spec.id)
        })?;
    }
    if let Err(e) = std::fs::rename(&extract_dir, &target_dir) {
        let _ = std::fs::remove_dir_all(&extract_dir);
        if bak_dir.exists() {
            let _ = std::fs::rename(&bak_dir, &target_dir);
        }
        return Err(format!(
            "Erro finalizando instalação atômica de '{}' (versão anterior preservada): {e}",
            spec.id
        ));
    }
    if bak_dir.exists() {
        let _ = std::fs::remove_dir_all(&bak_dir);
    }
    Ok(())
}

fn verify_and_install_archive(
    data_root: &Path,
    spec: &ComponentSpec,
    archive_path: &Path,
) -> Result<(), String> {
    if !is_valid_sha256_hex(&spec.sha256) {
        return Err(format!(
            "SHA-256 ausente ou inválido para '{}'; instalação bloqueada.",
            spec.id
        ));
    }
    let actual_len = std::fs::metadata(archive_path)
        .map_err(|e| format!("Erro lendo tamanho do pacote: {e}"))?
        .len();
    if spec.size_bytes > 0 && actual_len != spec.size_bytes {
        return Err(format!(
            "Tamanho inválido para '{}': esperado {} B, obtido {actual_len} B.",
            spec.id, spec.size_bytes
        ));
    }
    let got_sha = sha256_file(archive_path)?;
    if !got_sha.eq_ignore_ascii_case(spec.sha256.trim()) {
        return Err(format!(
            "Falha na verificação SHA-256 de '{}': esperado {}, obtido {got_sha}.",
            spec.id,
            spec.sha256.trim()
        ));
    }
    extract_verified_zip_atomic(data_root, spec, archive_path, &got_sha)
}

/// Installs an optional component directly from a local `.zip` file whose SHA-256 matches `spec.sha256`.
pub fn install_component_from_local_zip(
    data_root: &Path,
    spec: &ComponentSpec,
    zip_path: &Path,
) -> Result<ComponentStatusDto, String> {
    validate_component_id(&spec.id)?;
    if !spec.optional {
        return Err(format!(
            "Componente '{}' faz parte do runtime essencial já empacotado.",
            spec.id
        ));
    }
    if let Err(e) = verify_and_install_archive(data_root, spec, zip_path) {
        let _ = update_entry_state(data_root, &spec.id, |st| {
            st.last_error = Some(e.clone());
        });
        return Err(e);
    }
    update_entry_state(data_root, &spec.id, |st| {
        st.installed_version = Some(spec.version.clone());
        st.last_error = None;
    })?;
    let state = load_state(data_root);
    Ok(build_status_dto(data_root, spec, &state))
}

fn record_error_and_return(data_root: &Path, id: &str, err: String) -> Result<ComponentStatusDto, String> {
    let _ = update_entry_state(data_root, id, |st| {
        st.last_error = Some(err.clone());
    });
    Err(err)
}

/// Downloads (with HTTP `Range` resume), verifies SHA-256, and atomically installs an optional component.
pub async fn install_or_resume_component(
    data_root: &Path,
    spec: &ComponentSpec,
    cancel: Arc<AtomicBool>,
) -> Result<ComponentStatusDto, String> {
    install_or_resume_component_with_progress(data_root, spec, cancel, None).await
}

/// Same as [`install_or_resume_component`], optionally emitting throttled progress updates.
pub async fn install_or_resume_component_with_progress(
    data_root: &Path,
    spec: &ComponentSpec,
    cancel: Arc<AtomicBool>,
    on_progress: Option<&(dyn Fn(ComponentProgressEvent) + Send + Sync)>,
) -> Result<ComponentStatusDto, String> {
    let emit = |downloaded_bytes: u64, total_bytes: u64, phase: &str| {
        if let Some(cb) = on_progress {
            let percent = if total_bytes > 0 {
                ((downloaded_bytes as f64 / total_bytes as f64) * 100.0).clamp(0.0, 100.0)
            } else {
                0.0
            };
            cb(ComponentProgressEvent {
                id: spec.id.clone(),
                downloaded_bytes,
                total_bytes,
                percent,
                phase: phase.to_string(),
            });
        }
    };
    validate_component_id(&spec.id)?;
    if let Err(e) = is_spec_downloadable(spec) {
        emit(0, spec.size_bytes, "error");
        return record_error_and_return(data_root, &spec.id, e);
    }
    if cancel.load(Ordering::Relaxed) {
        emit(0, spec.size_bytes, "cancelled");
        return record_error_and_return(
            data_root,
            &spec.id,
            format!("Download de '{}' cancelado.", spec.id),
        );
    }

    let staging = staging_root(data_root);
    if let Err(e) = std::fs::create_dir_all(&staging) {
        return record_error_and_return(
            data_root,
            &spec.id,
            format!("Erro criando diretório staging: {e}"),
        );
    }
    let part_path = part_file_path(data_root, &spec.id);

    let client = match reqwest::Client::builder()
        .dns_resolver(std::sync::Arc::new(crate::dns_resolver::NoxDnsResolver))
        .connect_timeout(Duration::from_secs(CONNECT_TIMEOUT_SECS))
        .read_timeout(Duration::from_secs(READ_TIMEOUT_SECS))
        .redirect(reqwest::redirect::Policy::limited(5))
        .build()
    {
        Ok(c) => c,
        Err(e) => {
            return record_error_and_return(
                data_root,
                &spec.id,
                format!("Erro inicializando cliente HTTP: {e}"),
            );
        }
    };

    let mut last_err: Option<String> = None;
    let mut ready_to_verify = false;

    for attempt in 0..=MAX_RETRIES {
        if cancel.load(Ordering::Relaxed) {
            return record_error_and_return(
                data_root,
                &spec.id,
                format!("Download de '{}' cancelado.", spec.id),
            );
        }

        let mut existing_len = std::fs::metadata(&part_path).map(|m| m.len()).unwrap_or(0);
        if spec.size_bytes > 0 && existing_len > spec.size_bytes {
            let _ = std::fs::remove_file(&part_path);
            existing_len = 0;
        }
        if existing_len > MAX_ARCHIVE_BYTES {
            let _ = std::fs::remove_file(&part_path);
            existing_len = 0;
        }
        if spec.size_bytes > 0 && existing_len == spec.size_bytes {
            if sha256_file(&part_path)
                .map(|h| h.eq_ignore_ascii_case(spec.sha256.trim()))
                .unwrap_or(false)
            {
                ready_to_verify = true;
                break;
            }
            let _ = std::fs::remove_file(&part_path);
            existing_len = 0;
        }

        let mut req = client
            .get(spec.url.trim())
            .header(ACCEPT_ENCODING, "identity");
        if existing_len > 0 {
            req = req.header(RANGE, format!("bytes={existing_len}-"));
        }

        let mut resp = match req.send().await {
            Ok(r) => r,
            Err(e) => {
                let msg = classify_reqwest_error(&spec.url, &e);
                last_err = Some(msg);
                if attempt < MAX_RETRIES {
                    tokio::time::sleep(Duration::from_millis(200 * (1u64 << attempt))).await;
                    continue;
                }
                break;
            }
        };

        let status = resp.status();
        let mut file = if status == StatusCode::PARTIAL_CONTENT && existing_len > 0 {
            let Some(cr_raw) = resp.headers().get(CONTENT_RANGE).and_then(|v| v.to_str().ok()) else {
                let _ = std::fs::remove_file(&part_path);
                last_err = Some("Servidor retornou HTTP 206 sem cabeçalho Content-Range.".into());
                continue;
            };
            let Some((start, total_opt)) = parse_content_range(cr_raw) else {
                let _ = std::fs::remove_file(&part_path);
                last_err = Some(format!("Cabeçalho Content-Range inválido: '{cr_raw}'"));
                continue;
            };
            if start != existing_len {
                let _ = std::fs::remove_file(&part_path);
                last_err = Some(format!(
                    "Offset Content-Range ({start}) diverge do arquivo parcial ({existing_len})."
                ));
                continue;
            }
            if let Some(total) = total_opt {
                if spec.size_bytes > 0 && total != spec.size_bytes {
                    let _ = std::fs::remove_file(&part_path);
                    return record_error_and_return(
                        data_root,
                        &spec.id,
                        format!(
                            "Tamanho remoto ({total} B) diverge do esperado ({} B).",
                            spec.size_bytes
                        ),
                    );
                }
            }
            match std::fs::OpenOptions::new().append(true).open(&part_path) {
                Ok(f) => f,
                Err(e) => {
                    return record_error_and_return(
                        data_root,
                        &spec.id,
                        format!("Erro abrindo arquivo parcial para retomada: {e}"),
                    );
                }
            }
        } else if status == StatusCode::OK {
            existing_len = 0;
            match std::fs::OpenOptions::new()
                .create(true)
                .write(true)
                .truncate(true)
                .open(&part_path)
            {
                Ok(f) => f,
                Err(e) => {
                    return record_error_and_return(
                        data_root,
                        &spec.id,
                        format!("Erro criando arquivo parcial: {e}"),
                    );
                }
            }
        } else if status == StatusCode::RANGE_NOT_SATISFIABLE && existing_len > 0 {
            if sha256_file(&part_path)
                .map(|h| h.eq_ignore_ascii_case(spec.sha256.trim()))
                .unwrap_or(false)
            {
                ready_to_verify = true;
                break;
            }
            let _ = std::fs::remove_file(&part_path);
            last_err = Some("Servidor retornou HTTP 416; arquivo parcial descartado.".into());
            continue;
        } else if status == StatusCode::REQUEST_TIMEOUT
            || status == StatusCode::TOO_MANY_REQUESTS
            || status.is_server_error()
        {
            last_err = Some(format!("Servidor retornou HTTP {status} ao baixar '{}'.", spec.id));
            if attempt < MAX_RETRIES {
                tokio::time::sleep(Duration::from_millis(200 * (1u64 << attempt))).await;
                continue;
            }
            break;
        } else {
            return record_error_and_return(
                data_root,
                &spec.id,
                format!("Falha HTTP {status} ao baixar '{}'.", spec.id),
            );
        };

        let mut written = existing_len;
        let expected_total = if spec.size_bytes > 0 {
            spec.size_bytes
        } else {
            resp.content_length()
                .map(|cl| existing_len.saturating_add(cl))
                .unwrap_or(0)
        };
        let mut last_emit_at = std::time::Instant::now();
        let mut last_emit_bytes = written;
        emit(
            written,
            expected_total,
            if existing_len > 0 { "resuming" } else { "downloading" },
        );
        let mut chunk_err: Option<String> = None;
        loop {
            if cancel.load(Ordering::Relaxed) {
                let _ = file.flush();
                emit(written, expected_total, "cancelled");
                return record_error_and_return(
                    data_root,
                    &spec.id,
                    format!("Download de '{}' cancelado.", spec.id),
                );
            }
            match resp.chunk().await {
                Ok(Some(chunk)) => {
                    written = written.saturating_add(chunk.len() as u64);
                    if written > MAX_ARCHIVE_BYTES
                        || (spec.size_bytes > 0 && written > spec.size_bytes)
                    {
                        let _ = std::fs::remove_file(&part_path);
                        emit(written, expected_total, "error");
                        return record_error_and_return(
                            data_root,
                            &spec.id,
                            format!("Download de '{}' excedeu tamanho máximo permitido.", spec.id),
                        );
                    }
                    if let Err(e) = file.write_all(&chunk) {
                        emit(written, expected_total, "error");
                        return record_error_and_return(
                            data_root,
                            &spec.id,
                            format!("Erro gravando download parcial: {e}"),
                        );
                    }
                    if written.saturating_sub(last_emit_bytes) >= 65_536
                        || last_emit_at.elapsed() >= Duration::from_millis(100)
                    {
                        last_emit_bytes = written;
                        last_emit_at = std::time::Instant::now();
                        emit(written, expected_total, "downloading");
                    }
                }
                Ok(None) => {
                    emit(written, expected_total, "downloading");
                    break;
                }
                Err(e) => {
                    chunk_err = Some(classify_reqwest_error(&spec.url, &e));
                    break;
                }
            }
        }
        let _ = file.flush();
        let _ = file.sync_all();
        drop(file);

        if let Some(err) = chunk_err {
            last_err = Some(err);
            if attempt < MAX_RETRIES {
                tokio::time::sleep(Duration::from_millis(200 * (1u64 << attempt))).await;
                continue;
            }
            break;
        }

        if spec.size_bytes > 0 && written < spec.size_bytes {
            last_err = Some(format!(
                "Download incompleto de '{}': {written}/{} B recebidos.",
                spec.id, spec.size_bytes
            ));
            if attempt < MAX_RETRIES {
                tokio::time::sleep(Duration::from_millis(200 * (1u64 << attempt))).await;
                continue;
            }
            break;
        }

        ready_to_verify = true;
        break;
    }

    if !ready_to_verify {
        let msg = last_err.unwrap_or_else(|| format!("Falha ao baixar '{}'.", spec.id));
        emit(0, spec.size_bytes, "error");
        return record_error_and_return(data_root, &spec.id, msg);
    }

    emit(spec.size_bytes, spec.size_bytes, "verifying");
    if let Err(e) = verify_and_install_archive(data_root, spec, &part_path) {
        // Corrupt archive or unsafe ZIP: discard .part; existing installed dir was never modified.
        let _ = std::fs::remove_file(&part_path);
        emit(0, spec.size_bytes, "error");
        return record_error_and_return(data_root, &spec.id, e);
    }

    let _ = std::fs::remove_file(&part_path);
    update_entry_state(data_root, &spec.id, |st| {
        st.installed_version = Some(spec.version.clone());
        st.last_error = None;
    })?;
    emit(spec.size_bytes, spec.size_bytes, "installed");
    let state = load_state(data_root);
    Ok(build_status_dto(data_root, spec, &state))
}

/// Re-verifies SHA-256 of every installed file recorded in `installed_manifest.json`.
pub fn repair_component(data_root: &Path, id: &str) -> Result<ComponentStatusDto, String> {
    validate_component_id(id)?;
    let dir = component_dir(data_root, id);
    let manifest_path = dir.join(INSTALLED_MANIFEST_FILE);
    let raw = match std::fs::read_to_string(&manifest_path) {
        Ok(r) => r,
        Err(e) => {
            let msg = format!("Componente '{id}' não está instalado ou manifesto ausente: {e}");
            let _ = update_entry_state(data_root, id, |st| {
                st.last_error = Some(msg.clone());
            });
            return Err(msg);
        }
    };
    let manifest: InstalledManifest = match serde_json::from_str(&raw) {
        Ok(m) => m,
        Err(e) => {
            let msg = format!("Manifesto corrompido para '{id}': {e}");
            let _ = update_entry_state(data_root, id, |st| {
                st.last_error = Some(msg.clone());
            });
            return Err(msg);
        }
    };
    if manifest.id != id {
        let msg = format!(
            "Manifesto inconsistente para '{id}' (id interno '{}').",
            manifest.id
        );
        let _ = update_entry_state(data_root, id, |st| {
            st.last_error = Some(msg.clone());
        });
        return Err(msg);
    }

    let mut problems = Vec::new();
    for (rel, expected_sha) in &manifest.files {
        let Ok(clean_rel) = validate_zip_entry_path(rel) else {
            problems.push(format!("{rel} (caminho inválido)"));
            continue;
        };
        let p = dir.join(clean_rel);
        if !p.is_file() {
            problems.push(format!("{rel} (ausente)"));
            continue;
        }
        match sha256_file(&p) {
            Ok(got) if got.eq_ignore_ascii_case(expected_sha) => {}
            Ok(got) => problems.push(format!("{rel} (SHA-256 divergente: {got})")),
            Err(e) => problems.push(format!("{rel} (erro de leitura: {e})")),
        }
    }

    if !problems.is_empty() {
        let msg = format!(
            "Integridade comprometida em '{id}': {}",
            problems.join(", ")
        );
        let _ = update_entry_state(data_root, id, |st| {
            st.last_error = Some(msg.clone());
        });
        return Err(msg);
    }

    update_entry_state(data_root, id, |st| {
        st.installed_version = Some(manifest.version.clone());
        st.last_error = None;
    })?;
    let spec = builtin_optional_components()
        .into_iter()
        .find(|s| s.id == id)
        .unwrap_or(ComponentSpec {
            id: id.to_string(),
            name: id.to_string(),
            description: String::new(),
            version: manifest.version,
            url: String::new(),
            sha256: manifest.archive_sha256,
            size_bytes: 0,
            optional: true,
            files: manifest.files.into_keys().collect(),
            download_available: false,
            unavailable_reason: None,
        });
    let state = load_state(data_root);
    Ok(build_status_dto(data_root, &spec, &state))
}

/// Removes an installed optional component and any `.part` download staging while preserving `declined_once`.
pub fn remove_component(data_root: &Path, id: &str) -> Result<(), String> {
    validate_component_id(id)?;
    let dir = component_dir(data_root, id);
    if dir.exists() {
        std::fs::remove_dir_all(&dir)
            .map_err(|e| format!("Erro removendo componente '{id}': {e}"))?;
    }
    let part = part_file_path(data_root, id);
    if part.exists() {
        let _ = std::fs::remove_file(&part);
    }
    update_entry_state(data_root, id, |st| {
        st.installed_version = None;
        st.last_error = None;
    })?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;
    use tempfile::TempDir;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::TcpListener;
    use zip::write::SimpleFileOptions;
    use zip::ZipWriter;

    fn make_zip_bytes(entries: &[(&str, &[u8], Option<u32>)]) -> Vec<u8> {
        let mut cursor = Cursor::new(Vec::new());
        {
            let mut zw = ZipWriter::new(&mut cursor);
            for (name, data, mode) in entries {
                let mut opts = SimpleFileOptions::default();
                if let Some(m) = mode {
                    opts = opts.unix_permissions(*m);
                }
                zw.start_file(*name, opts).unwrap();
                zw.write_all(data).unwrap();
            }
            zw.finish().unwrap();
        }
        cursor.into_inner()
    }

    fn make_spec(id: &str, version: &str, url: String, payload: &[u8], files: Vec<String>) -> ComponentSpec {
        ComponentSpec {
            id: id.into(),
            name: format!("Test {id}"),
            description: "Unit test component".into(),
            version: version.into(),
            url,
            sha256: hex::encode(Sha256::digest(payload)),
            size_bytes: payload.len() as u64,
            optional: true,
            files,
            download_available: true,
            unavailable_reason: None,
        }
    }

    #[test]
    fn builtin_components_pinning_matches_honest_availability() {
        let tmp = TempDir::new().unwrap();
        let catalog = builtin_optional_components();
        assert!(!catalog.is_empty());
        let a4k = catalog.iter().find(|s| s.id == "anime4k-shaders").unwrap();
        assert!(a4k.optional);
        assert!(a4k.download_available);
        assert_eq!(a4k.version, "4.0.1");
        assert_eq!(a4k.sha256.len(), 64);
        assert!(is_spec_downloadable(a4k).is_ok());

        let ocr_extra = catalog.iter().find(|s| s.id == "ocr-lang-extra").unwrap();
        assert!(ocr_extra.optional);
        assert!(!ocr_extra.download_available);
        assert!(ocr_extra.sha256.is_empty());
        assert!(is_spec_downloadable(ocr_extra).is_err());

        let listed = list_components(tmp.path());
        assert_eq!(listed.len(), catalog.len());
        assert!(listed.iter().all(|c| !c.installed));
        assert!(listed.iter().find(|c| c.spec.id == "anime4k-shaders").unwrap().download_available);
        assert!(!listed.iter().find(|c| c.spec.id == "ocr-lang-extra").unwrap().download_available);
    }

    #[tokio::test]
    async fn range_resume_downloads_missing_tail_and_installs() {
        let payload = make_zip_bytes(&[("shaders/anime4k_test.glsl", b"// GLSL v1\nvoid main() {}", Some(0o100644))]);
        let split = payload.len() / 2;
        let payload_srv = payload.clone();
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();

        let server = tokio::spawn(async move {
            let (mut sock, _) = listener.accept().await.unwrap();
            let mut buf = [0u8; 2048];
            let n = sock.read(&mut buf).await.unwrap();
            let req = String::from_utf8_lossy(&buf[..n]);
            let range_hdr = req
                .lines()
                .find(|l| l.to_ascii_lowercase().starts_with("range:"))
                .unwrap_or("")
                .to_string();
            assert!(range_hdr.contains(&format!("bytes={split}-")), "expected Range header, got: {range_hdr}");
            let tail = &payload_srv[split..];
            let hdr = format!(
                "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {split}-{}/{}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                payload_srv.len() - 1,
                payload_srv.len(),
                tail.len()
            );
            sock.write_all(hdr.as_bytes()).await.unwrap();
            sock.write_all(tail).await.unwrap();
        });

        let tmp = TempDir::new().unwrap();
        let part = part_file_path(tmp.path(), "anime4k-shaders");
        std::fs::create_dir_all(part.parent().unwrap()).unwrap();
        std::fs::write(&part, &payload[..split]).unwrap();

        let spec = make_spec(
            "anime4k-shaders",
            "1.0.0",
            format!("http://127.0.0.1:{port}/pack.zip"),
            &payload,
            vec!["shaders/anime4k_test.glsl".into()],
        );
        let cancel = Arc::new(AtomicBool::new(false));
        let status = install_or_resume_component(tmp.path(), &spec, cancel)
            .await
            .unwrap();
        server.await.unwrap();

        assert!(status.installed);
        assert_eq!(status.installed_version.as_deref(), Some("1.0.0"));
        assert!(!part.exists());
        assert_eq!(
            std::fs::read(component_dir(tmp.path(), "anime4k-shaders").join("shaders/anime4k_test.glsl")).unwrap(),
            b"// GLSL v1\nvoid main() {}"
        );
        let repaired = repair_component(tmp.path(), "anime4k-shaders").unwrap();
        assert!(repaired.installed);
        assert!(repaired.last_error.is_none());
    }

    #[tokio::test]
    async fn server_ignoring_range_with_200_restarts_cleanly() {
        let payload = make_zip_bytes(&[("test.glsl", b"// full file", Some(0o100644))]);
        let payload_srv = payload.clone();
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();

        let server = tokio::spawn(async move {
            let (mut sock, _) = listener.accept().await.unwrap();
            let mut buf = [0u8; 1024];
            let _ = sock.read(&mut buf).await.unwrap();
            let hdr = format!(
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                payload_srv.len()
            );
            sock.write_all(hdr.as_bytes()).await.unwrap();
            sock.write_all(&payload_srv).await.unwrap();
        });

        let tmp = TempDir::new().unwrap();
        let part = part_file_path(tmp.path(), "shader-200");
        std::fs::create_dir_all(part.parent().unwrap()).unwrap();
        std::fs::write(&part, b"STALE_JUNK").unwrap();

        let spec = make_spec(
            "shader-200",
            "1.0.0",
            format!("http://127.0.0.1:{port}/full.zip"),
            &payload,
            vec!["test.glsl".into()],
        );
        let status = install_or_resume_component(tmp.path(), &spec, Arc::new(AtomicBool::new(false)))
            .await
            .unwrap();
        server.await.unwrap();
        assert!(status.installed);
        assert_eq!(
            std::fs::read(component_dir(tmp.path(), "shader-200").join("test.glsl")).unwrap(),
            b"// full file"
        );
    }

    #[tokio::test]
    async fn corrupt_sha256_rejected_with_atomic_rollback() {
        let tmp = TempDir::new().unwrap();
        let v1_payload = make_zip_bytes(&[("shader.glsl", b"// v1 good", Some(0o100644))]);
        let v1_zip = tmp.path().join("v1.zip");
        std::fs::write(&v1_zip, &v1_payload).unwrap();
        let v1_spec = make_spec("anime4k-shaders", "1.0.0", String::new(), &v1_payload, vec![]);
        install_component_from_local_zip(tmp.path(), &v1_spec, &v1_zip).unwrap();

        let v2_expected = make_zip_bytes(&[("shader.glsl", b"// v2 expected", Some(0o100644))]);
        let mut v2_corrupt = v2_expected.clone();
        v2_corrupt[0] ^= 0xFF;

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = tokio::spawn(async move {
            let (mut sock, _) = listener.accept().await.unwrap();
            let mut buf = [0u8; 1024];
            let _ = sock.read(&mut buf).await.unwrap();
            let hdr = format!(
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                v2_corrupt.len()
            );
            sock.write_all(hdr.as_bytes()).await.unwrap();
            sock.write_all(&v2_corrupt).await.unwrap();
        });

        let v2_spec = make_spec(
            "anime4k-shaders",
            "2.0.0",
            format!("http://127.0.0.1:{port}/v2.zip"),
            &v2_expected,
            vec![],
        );
        let err = install_or_resume_component(tmp.path(), &v2_spec, Arc::new(AtomicBool::new(false)))
            .await
            .unwrap_err();
        server.await.unwrap();
        assert!(err.contains("SHA-256"), "unexpected error: {err}");
        assert!(!part_file_path(tmp.path(), "anime4k-shaders").exists());

        // Atomic rollback: v1 stays completely intact.
        assert_eq!(
            std::fs::read(component_dir(tmp.path(), "anime4k-shaders").join("shader.glsl")).unwrap(),
            b"// v1 good"
        );
        let state = load_state(tmp.path());
        let entry = state.entries.get("anime4k-shaders").unwrap();
        assert_eq!(entry.installed_version.as_deref(), Some("1.0.0"));
        assert!(entry.last_error.as_deref().unwrap_or("").contains("SHA-256"));
    }

    #[tokio::test]
    async fn offline_connection_error_reported_cleanly() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        drop(listener);

        let tmp = TempDir::new().unwrap();
        let payload = b"dummy";
        let spec = make_spec(
            "offline-test",
            "1.0.0",
            format!("http://127.0.0.1:{port}/offline.zip"),
            payload,
            vec![],
        );
        let err = install_or_resume_component(tmp.path(), &spec, Arc::new(AtomicBool::new(false)))
            .await
            .unwrap_err();
        assert!(
            err.contains("Sem conexão") || err.contains("Erro de rede") || err.contains("Tempo esgotado"),
            "unexpected offline error: {err}"
        );
        assert!(load_state(tmp.path()).entries["offline-test"].last_error.is_some());
    }

    #[tokio::test]
    async fn cancel_flag_stops_download_cleanly() {
        let tmp = TempDir::new().unwrap();
        let payload = make_zip_bytes(&[("a.glsl", b"// a", Some(0o100644))]);
        let spec = make_spec(
            "cancel-test",
            "1.0.0",
            "http://127.0.0.1:1/never.zip".into(),
            &payload,
            vec![],
        );
        let cancel = Arc::new(AtomicBool::new(true));
        let err = install_or_resume_component(tmp.path(), &spec, cancel)
            .await
            .unwrap_err();
        assert!(err.contains("cancelado"));
    }

    #[test]
    fn zip_slip_symlink_and_executables_rejected() {
        let tmp = TempDir::new().unwrap();
        let cases: &[(&str, Vec<u8>)] = &[
            ("zip-slip", make_zip_bytes(&[("../evil.glsl", b"bad", Some(0o100644))])),
            ("abs-path", make_zip_bytes(&[("/etc/evil.glsl", b"bad", Some(0o100644))])),
            ("backslash", make_zip_bytes(&[("dir\\evil.glsl", b"bad", Some(0o100644))])),
            ("symlink", make_zip_bytes(&[("sym.glsl", b"/etc/passwd", Some(0o120777))])),
            ("ext-sh", make_zip_bytes(&[("run.sh", b"echo hi", Some(0o100644))])),
            ("exec-bit", make_zip_bytes(&[("shader.glsl", b"// hi", Some(0o100755))])),
            ("elf-magic", make_zip_bytes(&[("shader.glsl", b"\x7fELFxxxx", Some(0o100644))])),
        ];
        for (name, bytes) in cases {
            let zip_path = tmp.path().join(format!("{name}.zip"));
            std::fs::write(&zip_path, bytes).unwrap();
            let spec = make_spec(name, "1.0.0", String::new(), bytes, vec![]);
            let res = install_component_from_local_zip(tmp.path(), &spec, &zip_path);
            assert!(res.is_err(), "expected rejection for case '{name}'");
            assert!(!component_dir(tmp.path(), name).exists(), "dir should not exist for '{name}'");
        }
        assert!(!tmp.path().join("components/evil.glsl").exists());
    }

    #[test]
    fn repair_detects_tampering_and_remove_cleans_up_preserving_consent() {
        let tmp = TempDir::new().unwrap();
        let payload = make_zip_bytes(&[("ok.glsl", b"// clean", Some(0o100644))]);
        let zip_path = tmp.path().join("ok.zip");
        std::fs::write(&zip_path, &payload).unwrap();
        let spec = make_spec("repair-test", "1.2.3", String::new(), &payload, vec!["ok.glsl".into()]);
        set_component_declined_once(tmp.path(), "repair-test", true).unwrap();
        install_component_from_local_zip(tmp.path(), &spec, &zip_path).unwrap();

        assert!(repair_component(tmp.path(), "repair-test").is_ok());
        std::fs::write(component_dir(tmp.path(), "repair-test").join("ok.glsl"), b"// tampered").unwrap();
        assert!(repair_component(tmp.path(), "repair-test").is_err());

        remove_component(tmp.path(), "repair-test").unwrap();
        assert!(!component_dir(tmp.path(), "repair-test").exists());
        let st = load_state(tmp.path());
        let entry = st.entries.get("repair-test").unwrap();
        assert!(entry.installed_version.is_none());
        assert!(entry.last_error.is_none());
        assert!(entry.declined_once);
    }
}
