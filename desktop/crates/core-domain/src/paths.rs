use serde::{Deserialize, Serialize};

pub const TOKEN_BASE: &str = "{nox_base}";
pub const TOKEN_DOWNLOADS: &str = "{nox_downloads}";
pub const TOKEN_PROFILE: &str = "{nox_profile}";
pub const TOKEN_BACKUPS: &str = "{nox_backups}";

const KNOWN_ANDROID_ROOTS: &[&str] = &[
    "/storage/emulated/0/ProjectNox",
    "/storage/emulated/0/Mihon",
    "/storage/emulated/0/Tachiyomi",
];

const KNOWN_SUBDIR_TOKENS: &[(&str, &str)] = &[
    ("downloads", TOKEN_DOWNLOADS),
    ("profile", TOKEN_PROFILE),
    ("backups", TOKEN_BACKUPS),
];

const KNOWN_WINDOWS_ROOT_NAMES: &[&str] = &["projectnox", "project-nox-desktop"];

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LocalPathRoots {
    pub base: String,
    pub downloads: String,
    pub profile: String,
    pub backups: String,
}

fn to_forward_slashes(raw: &str) -> String {
    let replaced = raw.trim().replace('\\', "/");
    let mut out = String::with_capacity(replaced.len());
    let mut prev_slash = false;
    for ch in replaced.chars() {
        if ch == '/' {
            if !prev_slash {
                out.push('/');
                prev_slash = true;
            }
        } else {
            out.push(ch);
            prev_slash = false;
        }
    }
    if out.len() > 1 {
        out.trim_end_matches('/').to_string()
    } else {
        out
    }
}

fn is_windows_drive_path(path: &str) -> bool {
    let bytes = path.as_bytes();
    bytes.len() >= 2
        && bytes[0].is_ascii_alphabetic()
        && bytes[1] == b':'
        && (bytes.len() == 2 || bytes[2] == b'/' || bytes[2] == b'\\')
}

fn is_drive_segment(seg: &str) -> bool {
    let bytes = seg.as_bytes();
    bytes.len() == 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':'
}

fn is_absolute_path(path: &str) -> bool {
    path.starts_with('/') || is_windows_drive_path(path) || path.starts_with("//")
}

fn strip_prefix_boundary<'a>(path: &'a str, prefix: &str, case_insensitive: bool) -> Option<&'a str> {
    let p_norm = prefix.trim_end_matches('/');
    if p_norm.is_empty() {
        return None;
    }
    if case_insensitive {
        // Match char-by-char so non-ASCII lengths never panic on byte slicing.
        let mut pi = p_norm.chars();
        let mut si = path.char_indices();
        loop {
            match (pi.next(), si.next()) {
                (None, None) => return Some(""),
                (None, Some((idx, '/'))) => return Some(&path[idx + 1..]),
                (None, Some(_)) => return None,
                (Some(_), None) => return None,
                (Some(pc), Some((_, sc))) => {
                    if !pc.eq_ignore_ascii_case(&sc) && pc.to_lowercase().ne(sc.to_lowercase()) {
                        return None;
                    }
                }
            }
        }
    } else {
        let rest = path.strip_prefix(p_norm)?;
        if rest.is_empty() {
            Some("")
        } else if let Some(after_slash) = rest.strip_prefix('/') {
            Some(after_slash)
        } else {
            None
        }
    }
}

fn classify_subdir_token(remainder: &str) -> String {
    let trimmed = remainder.trim_matches('/');
    if trimmed.is_empty() {
        return TOKEN_BASE.to_string();
    }
    for (dir, token) in KNOWN_SUBDIR_TOKENS {
        if let Some(sub) = strip_prefix_boundary(trimmed, dir, true) {
            return if sub.is_empty() {
                (*token).to_string()
            } else {
                format!("{token}/{sub}")
            };
        }
    }
    format!("{TOKEN_BASE}/{trimmed}")
}

fn clean_relative_forward(path: &str) -> String {
    let mut parts = Vec::new();
    for seg in path.split('/') {
        if seg.is_empty() || seg == "." {
            continue;
        }
        parts.push(seg);
    }
    parts.join("/")
}

fn match_local_root_token(norm: &str, roots: &LocalPathRoots) -> Option<String> {
    let mut pairs = [
        (to_forward_slashes(&roots.downloads), TOKEN_DOWNLOADS),
        (to_forward_slashes(&roots.profile), TOKEN_PROFILE),
        (to_forward_slashes(&roots.backups), TOKEN_BACKUPS),
        (to_forward_slashes(&roots.base), TOKEN_BASE),
    ];
    // Match most-specific (longest) root first so nested subdirs win over base.
    pairs.sort_by(|a, b| b.0.len().cmp(&a.0.len()));
    for (root, token) in pairs {
        if root.is_empty() {
            continue;
        }
        let ci = is_windows_drive_path(&root) || is_windows_drive_path(norm);
        if let Some(rest) = strip_prefix_boundary(norm, &root, ci) {
            return Some(if rest.is_empty() {
                token.to_string()
            } else {
                format!("{token}/{}", rest.trim_start_matches('/'))
            });
        }
    }
    None
}

/// Converts a local or well-known Android/Windows ProjectNox path into a portable
/// forward-slash logical token path (`{nox_downloads}/...`, `{nox_profile}/...`,
/// `{nox_backups}/...`, `{nox_base}/...`), preserving relative paths cleanly.
pub fn normalize_cross_platform_path(raw: &str, local_roots: Option<&LocalPathRoots>) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let norm = to_forward_slashes(trimmed);

    // Already tokenized? Keep canonical forward-slash form.
    for token in [TOKEN_DOWNLOADS, TOKEN_PROFILE, TOKEN_BACKUPS, TOKEN_BASE] {
        if let Some(rest) = strip_prefix_boundary(&norm, token, false) {
            return if rest.is_empty() {
                token.to_string()
            } else {
                format!("{token}/{}", clean_relative_forward(rest))
            };
        }
    }

    // Match explicit local roots first.
    if let Some(roots) = local_roots {
        if let Some(tokenized) = match_local_root_token(&norm, roots) {
            return tokenized;
        }
    }

    // Well-known Android storage roots (case-insensitive for FUSE/sdcardfs).
    for android_root in KNOWN_ANDROID_ROOTS {
        if let Some(rest) = strip_prefix_boundary(&norm, android_root, true) {
            return classify_subdir_token(rest);
        }
    }

    // Well-known Windows drive paths containing a ProjectNox / project-nox-desktop root folder.
    if is_windows_drive_path(&norm) {
        let segs: Vec<&str> = norm.split('/').collect();
        if let Some(pos) = segs[1..]
            .iter()
            .position(|s| KNOWN_WINDOWS_ROOT_NAMES.iter().any(|k| s.eq_ignore_ascii_case(k)))
        {
            let rest = segs[pos + 2..].join("/");
            return classify_subdir_token(&rest);
        }
    }

    if is_absolute_path(&norm) {
        norm
    } else {
        clean_relative_forward(&norm)
    }
}

fn validate_safe_relative(rel: &str) -> Option<String> {
    if rel.contains('\0') {
        return None;
    }
    let norm = to_forward_slashes(rel);
    if norm.is_empty() {
        return Some(String::new());
    }
    if norm.starts_with('/') {
        return None;
    }
    let mut parts = Vec::new();
    for seg in norm.split('/') {
        if seg.is_empty() || seg == "." {
            continue;
        }
        if seg == ".." || is_drive_segment(seg) {
            return None;
        }
        parts.push(seg);
    }
    Some(parts.join("/"))
}

fn join_with_sep(root: &str, rel: &str, use_backslash: bool) -> String {
    let sep = if use_backslash { '\\' } else { '/' };
    let clean_root = root.trim().replace('\\', "/");
    let clean_root = if clean_root.len() > 1 {
        clean_root.trim_end_matches('/')
    } else {
        clean_root.as_str()
    };
    let root_out = if use_backslash {
        clean_root.replace('/', "\\")
    } else {
        clean_root.to_string()
    };
    if rel.is_empty() {
        return if root_out.is_empty() {
            sep.to_string()
        } else {
            root_out
        };
    }
    let rel_out = if use_backslash {
        rel.replace('/', "\\")
    } else {
        rel.to_string()
    };
    if root_out.is_empty() {
        format!("{sep}{rel_out}")
    } else {
        format!("{root_out}{sep}{rel_out}")
    }
}

/// Resolves a logical `{nox_*}` token path (or safe relative path / already-local path)
/// onto `local_roots`, rejecting traversal (`..`), NUL bytes, drive-prefix injection,
/// and unmapped foreign absolute paths.
pub fn resolve_cross_platform_path(
    raw: &str,
    local_roots: &LocalPathRoots,
    use_backslash: bool,
) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.contains('\0') {
        return None;
    }
    let norm = to_forward_slashes(trimmed);

    // Tokenized logical paths
    let token_map = [
        (TOKEN_DOWNLOADS, local_roots.downloads.as_str()),
        (TOKEN_PROFILE, local_roots.profile.as_str()),
        (TOKEN_BACKUPS, local_roots.backups.as_str()),
        (TOKEN_BASE, local_roots.base.as_str()),
    ];
    for (token, root) in token_map {
        if let Some(rest) = strip_prefix_boundary(&norm, token, false) {
            let safe_rel = validate_safe_relative(rest)?;
            return Some(join_with_sep(root, &safe_rel, use_backslash));
        }
    }

    // Reject unknown `{nox_...}` tokens instead of treating them as literal folders.
    if norm.starts_with("{nox_") {
        return None;
    }

    // Absolute path handling: accept only if it already resides inside local_roots.
    if is_absolute_path(&norm) {
        let mut pairs = [
            (to_forward_slashes(&local_roots.downloads), local_roots.downloads.as_str()),
            (to_forward_slashes(&local_roots.profile), local_roots.profile.as_str()),
            (to_forward_slashes(&local_roots.backups), local_roots.backups.as_str()),
            (to_forward_slashes(&local_roots.base), local_roots.base.as_str()),
        ];
        pairs.sort_by(|a, b| b.0.len().cmp(&a.0.len()));
        for (root_norm, root_orig) in pairs {
            if root_norm.is_empty() {
                continue;
            }
            let ci = is_windows_drive_path(&root_norm) || is_windows_drive_path(&norm);
            if let Some(rest) = strip_prefix_boundary(&norm, &root_norm, ci) {
                let safe_rel = validate_safe_relative(rest)?;
                return Some(join_with_sep(root_orig, &safe_rel, use_backslash));
            }
        }
        return None;
    }

    // Safe relative path: route well-known subdir prefixes to their dedicated root.
    let safe_rel = validate_safe_relative(&norm)?;
    if safe_rel.is_empty() {
        return None;
    }
    for (dir, root) in [
        ("downloads", local_roots.downloads.as_str()),
        ("profile", local_roots.profile.as_str()),
        ("backups", local_roots.backups.as_str()),
    ] {
        if let Some(sub) = strip_prefix_boundary(&safe_rel, dir, true) {
            return Some(join_with_sep(root, sub, use_backslash));
        }
    }
    Some(join_with_sep(&local_roots.base, &safe_rel, use_backslash))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn linux_roots() -> LocalPathRoots {
        LocalPathRoots {
            base: "/home/alice/.local/share/project-nox-desktop".into(),
            downloads: "/home/alice/.local/share/project-nox-desktop/downloads".into(),
            profile: "/home/alice/.local/share/project-nox-desktop/profile".into(),
            backups: "/home/alice/.local/share/project-nox-desktop/backups".into(),
        }
    }

    fn windows_roots() -> LocalPathRoots {
        LocalPathRoots {
            base: r"C:\Users\Alice\AppData\Roaming\project-nox-desktop".into(),
            downloads: r"C:\Users\Alice\AppData\Roaming\project-nox-desktop\downloads".into(),
            profile: r"C:\Users\Alice\AppData\Roaming\project-nox-desktop\profile".into(),
            backups: r"C:\Users\Alice\AppData\Roaming\project-nox-desktop\backups".into(),
        }
    }

    #[test]
    fn android_to_linux_and_windows() {
        let dl = normalize_cross_platform_path(
            "/storage/emulated/0/ProjectNox/downloads/One Piece/ch1.cbz",
            None,
        );
        assert_eq!(dl, "{nox_downloads}/One Piece/ch1.cbz");
        assert_eq!(
            resolve_cross_platform_path(&dl, &linux_roots(), false).as_deref(),
            Some("/home/alice/.local/share/project-nox-desktop/downloads/One Piece/ch1.cbz")
        );
        assert_eq!(
            resolve_cross_platform_path(&dl, &windows_roots(), true).as_deref(),
            Some(r"C:\Users\Alice\AppData\Roaming\project-nox-desktop\downloads\One Piece\ch1.cbz")
        );

        let mihon = normalize_cross_platform_path("/storage/emulated/0/Mihon/covers/c1.jpg", None);
        assert_eq!(mihon, "{nox_base}/covers/c1.jpg");
        let tachi = normalize_cross_platform_path(
            "/storage/emulated/0/Tachiyomi/backups/auto.tachibk",
            None,
        );
        assert_eq!(tachi, "{nox_backups}/auto.tachibk");
    }

    #[test]
    fn linux_to_windows_and_windows_to_linux() {
        let l = linux_roots();
        let w = windows_roots();

        let from_linux = normalize_cross_platform_path(
            "/home/alice/.local/share/project-nox-desktop/profile/avatar.png",
            Some(&l),
        );
        assert_eq!(from_linux, "{nox_profile}/avatar.png");
        assert_eq!(
            resolve_cross_platform_path(&from_linux, &w, true).as_deref(),
            Some(r"C:\Users\Alice\AppData\Roaming\project-nox-desktop\profile\avatar.png")
        );

        let from_win_with_roots = normalize_cross_platform_path(
            r"c:\users\alice\appdata\roaming\project-nox-desktop\backups\snap.db",
            Some(&w),
        );
        assert_eq!(from_win_with_roots, "{nox_backups}/snap.db");
        assert_eq!(
            resolve_cross_platform_path(&from_win_with_roots, &l, false).as_deref(),
            Some("/home/alice/.local/share/project-nox-desktop/backups/snap.db")
        );

        let from_win_no_roots = normalize_cross_platform_path(
            r"D:\Media\ProjectNox\downloads\Anime\ep1.mkv",
            None,
        );
        assert_eq!(from_win_no_roots, "{nox_downloads}/Anime/ep1.mkv");
    }

    #[test]
    fn relative_paths_and_rejections() {
        let l = linux_roots();
        let w = windows_roots();

        let rel = normalize_cross_platform_path(r".\downloads\Manga\ch1.cbz", Some(&l));
        assert_eq!(rel, "downloads/Manga/ch1.cbz");
        assert_eq!(
            resolve_cross_platform_path(&rel, &l, false).as_deref(),
            Some("/home/alice/.local/share/project-nox-desktop/downloads/Manga/ch1.cbz")
        );
        assert_eq!(
            resolve_cross_platform_path("custom/sub.bin", &l, false).as_deref(),
            Some("/home/alice/.local/share/project-nox-desktop/custom/sub.bin")
        );

        // Traversal and NUL injection must be rejected
        assert_eq!(resolve_cross_platform_path("{nox_downloads}/../secret", &l, false), None);
        assert_eq!(resolve_cross_platform_path("../../etc/passwd", &l, false), None);
        assert_eq!(resolve_cross_platform_path("{nox_base}/a\0b", &l, false), None);
        assert_eq!(resolve_cross_platform_path("{nox_downloads}/C:/evil.exe", &l, false), None);
        assert_eq!(resolve_cross_platform_path("{nox_unknown}/file", &l, false), None);

        // Unmapped foreign absolute paths must be rejected
        assert_eq!(
            resolve_cross_platform_path("/storage/emulated/0/DCIM/pic.jpg", &l, false),
            None
        );
        assert_eq!(
            resolve_cross_platform_path("/storage/emulated/0/ProjectNox/downloads/a.cbz", &l, false),
            None
        );
        assert_eq!(
            resolve_cross_platform_path(r"C:\Windows\System32\cmd.exe", &l, false),
            None
        );
        assert_eq!(
            resolve_cross_platform_path("/home/bob/data/ch1.cbz", &w, true),
            None
        );
        // Already-local path under roots stays accepted
        assert_eq!(
            resolve_cross_platform_path(
                "/home/alice/.local/share/project-nox-desktop/profile/banner.webp",
                &l,
                false
            )
            .as_deref(),
            Some("/home/alice/.local/share/project-nox-desktop/profile/banner.webp")
        );
    }
}
