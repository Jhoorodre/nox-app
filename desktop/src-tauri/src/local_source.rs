//! Unified Local Folder scanner & safe reader for Manga (CBZ/ZIP/dirs),
//! Anime (MP4/MKV/WEBM), and Light Novels (EPUB/TXT/HTML/PDF).
//!
//! Security guarantees:
//! - Rejects symlinks pointing outside the configured root directory.
//! - Protects ZIP/CBZ/EPUB extraction against ZIP Slip (`..`, leading `/`, backslashes).
//! - Caps individual decompressed entries against zip-bombs (`MAX_ENTRY_UNCOMPRESSED_BYTES`).
//! - Sanitizes HTML/EPUB chapter content by stripping `<script>`, `<iframe>`, and inline event handlers.

use serde::{Deserialize, Serialize};
use std::io::Read;
use std::path::{Component, Path, PathBuf};
use walkdir::WalkDir;

pub const MAX_ENTRY_UNCOMPRESSED_BYTES: u64 = 64 * 1024 * 1024;
pub const MAX_ARCHIVE_ENTRIES: usize = 5_000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum LocalMediaKind {
    Manga,
    Anime,
    Novel,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalItem {
    pub id: String,
    pub title: String,
    pub kind: LocalMediaKind,
    pub path: String,
    pub format: String,
    pub size_bytes: u64,
}

pub fn scan_unified_local_folder(root: &Path) -> Result<Vec<LocalItem>, String> {
    if !root.exists() {
        return Ok(Vec::new());
    }
    let canon_root = std::fs::canonicalize(root).map_err(|e| format!("Erro acessando pasta local: {e}"))?;
    let mut items = Vec::new();

    for entry in WalkDir::new(&canon_root).follow_links(false).max_depth(4) {
        let Ok(entry) = entry else { continue };
        let path = entry.path();
        if entry.file_type().is_symlink() {
            continue;
        }
        if !entry.file_type().is_file() {
            continue;
        }
        let Ok(canon) = std::fs::canonicalize(path) else { continue };
        if !canon.starts_with(&canon_root) {
            continue;
        }
        let ext = path
            .extension()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_lowercase();
        let kind = match ext.as_str() {
            "cbz" | "cbr" | "zip" => LocalMediaKind::Manga,
            "mp4" | "mkv" | "webm" => LocalMediaKind::Anime,
            "epub" | "mobi" | "azw" | "azw3" | "prc" | "txt" | "html" | "htm" | "pdf" => LocalMediaKind::Novel,
            _ => continue,
        };
        let title = path
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or("Untitled")
            .to_string();
        let size_bytes = entry.metadata().map(|m| m.len()).unwrap_or(0);
        let rel = canon
            .strip_prefix(&canon_root)
            .unwrap_or(&canon)
            .to_string_lossy()
            .to_string();
        items.push(LocalItem {
            id: format!("local:{}:{}", format!("{kind:?}").to_lowercase(), rel),
            title,
            kind,
            path: canon.to_string_lossy().to_string(),
            format: ext,
            size_bytes,
        });
    }
    items.sort_by(|a, b| a.title.to_lowercase().cmp(&b.title.to_lowercase()));
    Ok(items)
}

pub fn validate_zip_entry_name(name: &str) -> Result<(), String> {
    if name.contains('\0') || name.contains('\\') || name.starts_with('/') || name.contains(':') {
        return Err(format!("Entrada ZIP insegura bloqueada: {name}"));
    }
    for comp in Path::new(name).components() {
        match comp {
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                return Err(format!("ZIP Slip bloqueado: {name}"));
            }
            _ => {}
        }
    }
    Ok(())
}

/// Safely reads an archive listing (CBZ/ZIP/EPUB) blocking ZIP Slip and entry bombs.
pub fn list_archive_entries_safe(archive_path: &Path) -> Result<Vec<String>, String> {
    let f = std::fs::File::open(archive_path).map_err(|e| format!("Erro abrindo arquivo: {e}"))?;
    let mut zip = zip::ZipArchive::new(f).map_err(|e| format!("Arquivo ZIP/CBZ/EPUB inválido: {e}"))?;
    if zip.len() > MAX_ARCHIVE_ENTRIES {
        return Err(format!("Arquivo excede limite seguro de entradas ({MAX_ARCHIVE_ENTRIES})"));
    }
    let mut names = Vec::with_capacity(zip.len());
    for i in 0..zip.len() {
        let entry = zip.by_index(i).map_err(|e| format!("Erro lendo entrada ZIP: {e}"))?;
        let name = entry.name().to_string();
        validate_zip_entry_name(&name)?;
        if entry.size() > MAX_ENTRY_UNCOMPRESSED_BYTES {
            return Err(format!("Entrada excede limite de proteção contra zip-bomb: {name}"));
        }
        if !entry.is_dir() {
            names.push(name);
        }
    }
    names.sort();
    Ok(names)
}

/// Safely extracts one entry from a CBZ/EPUB/ZIP with bounded decompression size.
pub fn read_archive_entry_safe(archive_path: &Path, entry_name: &str) -> Result<Vec<u8>, String> {
    validate_zip_entry_name(entry_name)?;
    let f = std::fs::File::open(archive_path).map_err(|e| format!("Erro abrindo arquivo: {e}"))?;
    let mut zip = zip::ZipArchive::new(f).map_err(|e| format!("ZIP inválido: {e}"))?;
    let entry = zip.by_name(entry_name).map_err(|e| format!("Entrada não encontrada: {e}"))?;
    let mut buf = Vec::new();
    entry
        .take(MAX_ENTRY_UNCOMPRESSED_BYTES + 1)
        .read_to_end(&mut buf)
        .map_err(|e| format!("Erro extraindo entrada: {e}"))?;
    if (buf.len() as u64) > MAX_ENTRY_UNCOMPRESSED_BYTES {
        return Err("Entrada excedeu limite anti zip-bomb durante extração".into());
    }
    Ok(buf)
}

/// Strips dangerous HTML tags/scripts before displaying Light Novel chapters in WebView.
pub fn sanitize_novel_html(raw: &str) -> String {
    let mut out = raw.to_string();
    for tag in ["script", "iframe", "object", "embed", "style"] {
        loop {
            let lower = out.to_lowercase();
            let open = format!("<{tag}");
            let close = format!("</{tag}>");
            let Some(start) = lower.find(&open) else { break };
            if let Some(end_rel) = lower[start..].find(&close) {
                let end = start + end_rel + close.len();
                out.replace_range(start..end, "");
            } else if let Some(gt) = lower[start..].find('>') {
                out.replace_range(start..start + gt + 1, "");
            } else {
                out.truncate(start);
                break;
            }
        }
    }
    // Strip inline event handlers (`onload=`, `onerror=`, `onclick=`, etc.) and dangerous URI schemes
    let bytes = out.as_bytes();
    let mut cleaned = String::with_capacity(out.len());
    let mut i = 0;
    let mut in_tag = false;
    while i < bytes.len() {
        let ch = out[i..].chars().next().unwrap();
        let ch_len = ch.len_utf8();
        if ch == '<' {
            in_tag = true;
            cleaned.push(ch);
            i += ch_len;
            continue;
        }
        if ch == '>' {
            in_tag = false;
            cleaned.push(ch);
            i += ch_len;
            continue;
        }
        if in_tag && ch.is_ascii_whitespace() {
            // Look ahead for `on<alpha...>=` attribute name
            let mut j = i;
            while j < bytes.len() && bytes[j].is_ascii_whitespace() {
                j += 1;
            }
            if j + 3 <= bytes.len()
                && bytes[j].eq_ignore_ascii_case(&b'o')
                && bytes[j + 1].eq_ignore_ascii_case(&b'n')
                && bytes[j + 2].is_ascii_alphabetic()
            {
                let mut k = j + 2;
                while k < bytes.len() && (bytes[k].is_ascii_alphanumeric() || bytes[k] == b'_' || bytes[k] == b'-') {
                    k += 1;
                }
                let mut m = k;
                while m < bytes.len() && bytes[m].is_ascii_whitespace() {
                    m += 1;
                }
                if m < bytes.len() && bytes[m] == b'=' {
                    m += 1;
                    while m < bytes.len() && bytes[m].is_ascii_whitespace() {
                        m += 1;
                    }
                    if m < bytes.len() && (bytes[m] == b'"' || bytes[m] == b'\'') {
                        let quote = bytes[m];
                        m += 1;
                        while m < bytes.len() && bytes[m] != quote {
                            m += 1;
                        }
                        if m < bytes.len() {
                            m += 1;
                        }
                    } else {
                        while m < bytes.len() && !bytes[m].is_ascii_whitespace() && bytes[m] != b'>' {
                            m += 1;
                        }
                    }
                    i = m;
                    continue;
                }
            }
        }
        cleaned.push(ch);
        i += ch_len;
    }
    let mut out = cleaned;
    for scheme in ["javascript:", "vbscript:", "data:text/html"] {
        loop {
            let lower = out.to_lowercase();
            let Some(pos) = lower.find(scheme) else { break };
            out.replace_range(pos..pos + scheme.len(), "");
        }
    }
    out
}

pub fn ensure_canonical_under_root(root: &Path, candidate: &Path) -> Result<PathBuf, String> {
    let cr = std::fs::canonicalize(root).map_err(|e| e.to_string())?;
    let cc = std::fs::canonicalize(candidate).map_err(|e| e.to_string())?;
    if !cc.starts_with(&cr) {
        return Err("Acesso fora da Pasta Local Unificada bloqueado".into());
    }
    Ok(cc)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    use tempfile::TempDir;

    #[test]
    fn scans_unified_folder_blocks_zip_slip_and_sanitizes_html() {
        let tmp = TempDir::new().unwrap();
        let cbz = tmp.path().join("manga1.cbz");
        {
            let f = std::fs::File::create(&cbz).unwrap();
            let mut z = zip::ZipWriter::new(f);
            let opt = zip::write::SimpleFileOptions::default();
            z.start_file("001.png", opt).unwrap();
            z.write_all(b"PNG").unwrap();
            z.finish().unwrap();
        }
        std::fs::write(tmp.path().join("ep1.mp4"), b"MP4").unwrap();
        std::fs::write(tmp.path().join("vol1.epub"), b"EPUB").unwrap();

        let items = scan_unified_local_folder(tmp.path()).unwrap();
        assert_eq!(items.len(), 3);
        assert!(items.iter().any(|i| i.kind == LocalMediaKind::Manga));
        assert!(items.iter().any(|i| i.kind == LocalMediaKind::Anime));
        assert!(items.iter().any(|i| i.kind == LocalMediaKind::Novel));

        assert_eq!(list_archive_entries_safe(&cbz).unwrap(), vec!["001.png"]);
        assert!(validate_zip_entry_name("../evil").is_err());
        assert!(validate_zip_entry_name("/etc/passwd").is_err());
        assert!(validate_zip_entry_name("C:\\evil").is_err());

        let dirty = "<p>Hello</p><script>alert(1)</script><iframe src='x'></iframe><img src=x onerror=alert(1)><a href=\"JaVaScRiPt:alert(2)\" ONCLICK='evil()'>Link</a><p>World</p>";
        let clean = sanitize_novel_html(dirty);
        assert!(!clean.to_lowercase().contains("<script"));
        assert!(!clean.to_lowercase().contains("<iframe"));
        assert!(!clean.to_lowercase().contains("onerror="));
        assert!(!clean.to_lowercase().contains("onclick="));
        assert!(!clean.to_lowercase().contains("javascript:"));
        assert!(clean.contains("Hello") && clean.contains("World") && clean.contains("Link"));
    }

    #[test]
    fn corrupt_archive_does_not_abort_folder_scan() {
        // Adapted from Mihon #3997 / Komikku 5e880dc5e6: unreadable files never abort sibling listing.
        let tmp = TempDir::new().unwrap();
        let corrupt = tmp.path().join("broken.cbz");
        std::fs::write(&corrupt, b"not-a-valid-zip-header").unwrap();
        std::fs::write(tmp.path().join("good.mp4"), b"MP4").unwrap();
        std::fs::write(tmp.path().join("book.epub"), b"EPUB").unwrap();
        let items = scan_unified_local_folder(tmp.path()).unwrap();
        assert_eq!(items.len(), 3);
        assert!(list_archive_entries_safe(&corrupt).is_err());
    }
}
