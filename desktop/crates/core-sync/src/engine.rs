use crate::protocol::{FirstSyncChoice, FirstSyncDecision, SyncError};
use crate::store::SyncStore;
use nox_core_domain::{
    CategoryRecord, ChapterOrEpisodeProgress, ExtensionRef, HistoryRecord, ProfileSyncPayload,
    RepoRef, SharedPreferencesPatch, SourcePrefRecord, SyncCategorySelection, WorkRecord,
    WorkTrackerRecord, XpEvent,
};
use std::path::{Component, Path, PathBuf};

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum BilateralResolution {
    Converged(FirstSyncChoice),
    BlockedDivergence {
        peer_a_choice: FirstSyncChoice,
        peer_b_choice: FirstSyncChoice,
    },
}

/// Enforces the strict bilateral First Sync divergence lock.
///
/// Both peers MUST agree on the exact same `session_id`, `peer_a_id`, `peer_b_id`,
/// `rev_a`, `rev_b`, `scope`, and **absolute** `choice` (`PreferDeviceA`, `PreferDeviceB`,
/// or `Unify`). Any mismatch immediately blocks execution with zero writes.
pub fn evaluate_bilateral_decision(
    a: &FirstSyncDecision,
    b: &FirstSyncDecision,
) -> Result<BilateralResolution, SyncError> {
    if a.session_id != b.session_id
        || a.peer_a_id != b.peer_a_id
        || a.peer_b_id != b.peer_b_id
        || a.rev_a != b.rev_a
        || a.rev_b != b.rev_b
        || a.scope != b.scope
    {
        return Err(SyncError::Protocol(
            "First sync session binding mismatch (stale or tampered decision)".to_string(),
        ));
    }
    if a.choice == b.choice {
        Ok(BilateralResolution::Converged(a.choice))
    } else {
        Ok(BilateralResolution::BlockedDivergence {
            peer_a_choice: a.choice,
            peer_b_choice: b.choice,
        })
    }
}

#[derive(Debug, Clone, Default)]
pub struct DeltaPayloadData {
    pub works: Vec<WorkRecord>,
    pub categories: Vec<CategoryRecord>,
    pub progress: Vec<ChapterOrEpisodeProgress>,
    pub history: Vec<HistoryRecord>,
    pub xp_events: Vec<XpEvent>,
    pub repos: Vec<RepoRef>,
    pub extensions: Vec<ExtensionRef>,
    pub prefs: Option<SharedPreferencesPatch>,
    pub selection: Option<SyncCategorySelection>,
    pub profile: Option<ProfileSyncPayload>,
    pub source_prefs: Vec<SourcePrefRecord>,
    pub work_trackers: Vec<WorkTrackerRecord>,
}

/// Applies an incoming delta batch idempotently and updates the local Lamport clock.
pub fn apply_delta_batch(
    store: &SyncStore,
    batch_lamport: u64,
    data: &DeltaPayloadData,
) -> Result<(u64, u64), SyncError> {
    let mut applied = 0u64;
    for w in &data.works {
        if store.put_work(w, false)? {
            applied += 1;
        }
    }
    for c in &data.categories {
        if store.put_category(c, false)? {
            applied += 1;
        }
    }
    for p in &data.progress {
        if store.put_progress(p, false)? {
            applied += 1;
        }
    }
    for h in &data.history {
        if store.put_history(h, false)? {
            applied += 1;
        }
    }
    for xp in &data.xp_events {
        if store.put_xp_event(xp, false)? {
            applied += 1;
        }
    }
    for r in &data.repos {
        if store.put_repo(r, false)? {
            applied += 1;
        }
    }
    for e in &data.extensions {
        if store.put_extension(e, false)? {
            applied += 1;
        }
    }
    if let Some(prefs) = &data.prefs {
        store.put_shared_prefs(prefs)?;
    }
    let new_lamport = store.observe_lamport(batch_lamport)?;
    Ok((applied, new_lamport))
}

/// Safely joins an untrusted relative media path onto `base_dir`, blocking ZIP Slip,
/// absolute paths, Windows drive letters, NUL bytes, and symlink escapes.
pub fn safe_join_media_path(base_dir: &Path, relative_path: &str) -> Result<PathBuf, SyncError> {
    if relative_path.is_empty() || relative_path.contains('\0') {
        return Err(SyncError::UnsafePath("Empty or NUL path".into()));
    }
    let normalized = relative_path.replace('\\', "/");
    if normalized.starts_with('/') || normalized.contains(':') {
        return Err(SyncError::UnsafePath(format!(
            "Absolute or drive-prefixed path rejected: {relative_path}"
        )));
    }
    let rel = Path::new(&normalized);
    let mut cleaned = PathBuf::new();
    for comp in rel.components() {
        match comp {
            Component::Normal(part) => {
                let s = part.to_string_lossy();
                if s == "." || s == ".." {
                    return Err(SyncError::UnsafePath(format!("Traversal blocked: {relative_path}")));
                }
                cleaned.push(part);
            }
            _ => {
                return Err(SyncError::UnsafePath(format!(
                    "Disallowed path component in: {relative_path}"
                )));
            }
        }
    }
    if cleaned.as_os_str().is_empty() {
        return Err(SyncError::UnsafePath("Empty normalized path".into()));
    }
    let target = base_dir.join(&cleaned);
    // Reject symlinks anywhere along the target path
    let mut cur = base_dir.to_path_buf();
    for comp in cleaned.components() {
        cur.push(comp);
        if let Ok(meta) = std::fs::symlink_metadata(&cur) {
            if meta.file_type().is_symlink() {
                return Err(SyncError::UnsafePath(format!("Symlink rejected: {relative_path}")));
            }
        }
    }
    Ok(target)
}

/// Detects case-insensitive filename collisions before saving media files from Linux -> Windows.
pub fn detect_case_collision(existing_relative_paths: &[String], candidate: &str) -> bool {
    let cand_lower = candidate.replace('\\', "/").to_lowercase();
    existing_relative_paths.iter().any(|p| {
        let norm = p.replace('\\', "/");
        norm != candidate && norm.to_lowercase() == cand_lower
    })
}
