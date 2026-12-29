use crate::protocol::{FirstSyncChoice, FirstSyncDecision, SyncError};
use crate::store::SyncStore;
use nox_core_domain::{
    CategoryRecord, ChapterOrEpisodeProgress, ExtensionRef, HistoryRecord, ProfileSyncPayload,
    RepoRef, RevisionMeta, SharedPreferencesPatch, SourcePrefRecord, SyncCategorySelection,
    WorkRecord, WorkTrackerRecord, XpEvent,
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
    let sel = data.selection.clone().unwrap_or_default();
    let mut applied = 0u64;
    if sel.library {
        for w in &data.works {
            if store.put_work(w, false)? {
                applied += 1;
            }
        }
    }
    if sel.categories {
        for c in &data.categories {
            if store.put_category(c, false)? {
                applied += 1;
            }
        }
    }
    if sel.progress {
        for p in &data.progress {
            if store.put_progress(p, false)? {
                applied += 1;
            }
        }
    }
    if sel.history {
        for h in &data.history {
            if store.put_history(h, false)? {
                applied += 1;
            }
        }
    }
    if sel.profile_xp {
        for xp in &data.xp_events {
            if store.put_xp_event(xp, false)? {
                applied += 1;
            }
        }
        if let Some(profile) = &data.profile {
            let rev = RevisionMeta {
                lamport: batch_lamport,
                updated_at_ms: profile.updated_at_ms,
                updated_by_device: String::new(),
                deleted: false,
            };
            if store.put_profile(profile, &rev, false)? {
                applied += 1;
            }
        }
    }
    if sel.repos_extensions {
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
    }
    if sel.preferences {
        if let Some(prefs) = &data.prefs {
            if store.put_shared_prefs(prefs)? {
                applied += 1;
            }
        }
    }
    if sel.source_prefs {
        for sp in &data.source_prefs {
            if store.put_source_pref(sp, false)? {
                applied += 1;
            }
        }
    }
    if sel.trackers {
        for wt in &data.work_trackers {
            if store.put_work_tracker(wt, false)? {
                applied += 1;
            }
        }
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

#[cfg(test)]
mod idempotency_tests {
    use super::*;
    use nox_core_domain::{ContentType, ReadStateChange, WorkKey};
    use std::collections::BTreeMap;

    fn mk_rev(lamport: u64, ts: i64, dev: &str) -> RevisionMeta {
        RevisionMeta {
            lamport,
            updated_at_ms: ts,
            updated_by_device: dev.to_string(),
            deleted: false,
        }
    }

    fn full_delta(lamport: u64, ts: i64, dev: &str) -> DeltaPayloadData {
        let wk = WorkKey::new(ContentType::Manga, 10, "https://example.org/m/1");
        let mut prefs_map = BTreeMap::new();
        prefs_map.insert("theme".into(), serde_json::json!("obsidian"));
        prefs_map.insert("tr.openai_model".into(), serde_json::json!("gpt-4o-mini"));
        prefs_map.insert("tr_openai_key".into(), serde_json::json!("sk-must-strip"));

        DeltaPayloadData {
            works: vec![WorkRecord {
                key: wk.clone(),
                title: "Berserk".into(),
                author: Some("Miura".into()),
                artist: None,
                description: None,
                cover_url: None,
                custom_cover_ref: None,
                status: 1,
                favorite: true,
                category_ids: vec!["cat1".into()],
                genres: vec!["Seinen".into()],
                source_name: "Src".into(),
                source_lang: "pt-BR".into(),
                revision: mk_rev(lamport, ts, dev),
            }],
            categories: vec![CategoryRecord {
                id: "cat1".into(),
                content_type: ContentType::Manga,
                name: "Favoritos".into(),
                sort_order: 0,
                flags: 0,
                revision: mk_rev(lamport, ts, dev),
            }],
            progress: vec![ChapterOrEpisodeProgress {
                work_key: wk.clone(),
                item_url: "/ch/1".into(),
                name: "Cap 1".into(),
                number: 1.0,
                scanlator: None,
                read_or_watched: false,
                bookmark: false,
                last_page_or_ms: 0,
                total_pages_or_ms: 40,
                novel_pos: None,
                change_kind: ReadStateChange::ExplicitMarkUnreadReset,
                last_read_at_ms: 1000,
                revision: mk_rev(lamport, ts, dev),
            }],
            history: vec![HistoryRecord {
                work_key: wk.clone(),
                item_url: "/ch/1".into(),
                seen_at_ms: 1000,
                duration_ms: 5000,
                revision: mk_rev(lamport, ts, dev),
            }],
            xp_events: vec![XpEvent {
                event_id: "xp_1".into(),
                kind: "read_chapter".into(),
                delta_xp: 25,
                occurred_at_ms: 1000,
                device_id: "dev_a".into(),
            }],
            repos: vec![RepoRef {
                id: "r1".into(),
                name: "Repo".into(),
                format: "mihon".into(),
                url: "https://example.org/index.min.json".into(),
                enabled: true,
                revision: mk_rev(lamport, ts, dev),
            }],
            extensions: vec![ExtensionRef {
                pkg_name: "eu.kanade.tachiyomi.extension.pt.demo".into(),
                content_type: ContentType::Manga,
                source_ids: vec![10],
                repo_url: "https://example.org/index.min.json".into(),
                version_name: "1.0.0".into(),
                enabled: true,
                revision: mk_rev(lamport, ts, dev),
            }],
            prefs: Some(SharedPreferencesPatch {
                entries: prefs_map,
                revision: Some(mk_rev(lamport, ts, dev)),
            }),
            selection: None,
            profile: Some(ProfileSyncPayload {
                nickname: "Guts".into(),
                bio: "Struggler".into(),
                avatar_rel_path: Some("{nox_profile}/avatar.png".into()),
                banner_rel_path: None,
                wallpaper_rel_path: None,
                privacy_hide_nsfw: true,
                updated_at_ms: 1000,
                ..Default::default()
            }),
            source_prefs: vec![
                SourcePrefRecord {
                    source_pkg: "eu.kanade.tachiyomi.extension.pt.demo".into(),
                    content_type: ContentType::Manga,
                    key: "preferred_lang".into(),
                    value_json: "\"pt-BR\"".into(),
                    revision: mk_rev(lamport, ts, dev),
                },
                SourcePrefRecord {
                    source_pkg: "eu.kanade.tachiyomi.extension.pt.demo".into(),
                    content_type: ContentType::Manga,
                    key: "api_key".into(),
                    value_json: "\"secret\"".into(),
                    revision: mk_rev(lamport, ts, dev),
                },
            ],
            work_trackers: vec![WorkTrackerRecord {
                work_key: wk,
                service_id: "anilist".into(),
                remote_id: "30002".into(),
                remote_title: "Berserk".into(),
                status: "reading".into(),
                progress: 1,
                total_units: 376,
                score: 10.0,
                started_at: String::new(),
                finished_at: String::new(),
                revision: mk_rev(lamport, ts, dev),
            }],
        }
    }

    #[test]
    fn reapplying_full_delta_even_with_newer_revision_is_strict_zero_apply() {
        let tmp = tempfile::tempdir().unwrap();
        let store = SyncStore::open(&tmp.path().join("sync.db"), &tmp.path().join("snaps")).unwrap();

        let first = full_delta(10, 10_000, "dev_a");
        let (applied1, _) = apply_delta_batch(&store, 10, &first).unwrap();
        assert_eq!(applied1, 11, "11 safe entities (12th source_pref api_key must be dropped)");

        assert_eq!(store.get_profile().unwrap().unwrap().nickname, "Guts");
        assert_eq!(store.list_source_prefs().unwrap().len(), 1);
        assert_eq!(store.list_work_trackers().unwrap().len(), 1);
        let prefs = store.get_shared_prefs_map().unwrap();
        assert!(prefs.contains_key("tr.openai_model"));
        assert!(!prefs.contains_key("tr_openai_key"));

        // Exact same logical content with newer Lamport, timestamp, and device ID -> 0 applied!
        let second = full_delta(99, 99_999, "dev_b");
        let (applied2, _) = apply_delta_batch(&store, 99, &second).unwrap();
        assert_eq!(applied2, 0);

        // Mutating one field in profile applies strictly 1 entity.
        let mut third = full_delta(100, 100_000, "dev_b");
        third.profile.as_mut().unwrap().bio = "Black Swordsman".into();
        let (applied3, _) = apply_delta_batch(&store, 100, &third).unwrap();
        assert_eq!(applied3, 1);
        assert_eq!(store.get_profile().unwrap().unwrap().bio, "Black Swordsman");
    }

    #[test]
    fn apply_delta_batch_honors_category_selection() {
        let tmp = tempfile::tempdir().unwrap();
        let store = SyncStore::open(&tmp.path().join("sync.db"), &tmp.path().join("snaps")).unwrap();
        let mut delta = full_delta(1, 1_000, "dev_a");
        delta.selection = Some(SyncCategorySelection {
            library: false,
            categories: false,
            progress: false,
            history: false,
            profile_xp: true,
            repos_extensions: false,
            preferences: false,
            source_prefs: false,
            trackers: true,
            media_assets: false,
            ..Default::default()
        });
        let (applied, _) = apply_delta_batch(&store, 1, &delta).unwrap();
        assert_eq!(applied, 3, "xp_event + profile + work_tracker only");
        assert!(store.list_works(false).unwrap().is_empty());
        assert!(store.list_source_prefs().unwrap().is_empty());
        assert!(store.get_profile().unwrap().is_some());
        assert_eq!(store.list_work_trackers().unwrap().len(), 1);
    }
}
