//! Desktop Nox Sync service wrapping `nox-core-sync`.
//! - Persists Ed25519 identity key inside the AES-GCM vault across restarts.
//! - Starts TCP listener (port 49210, fallback ephemeral) and mDNS advertiser automatically.
//! - Keeps `CipherChannel` alive for both `PairStart` and `ResumeStart` sessions.
//! - Bridges real `nox_desktop.db` (`AppDb`) data & binary profile assets with granular `SyncCategorySelection`.

use crate::db::{AppDb, ChapterProgressDto, HistoryEntryDto, LibraryItemDto, WorkTrackerDto};
use crate::integrations::{load_local_secret, save_local_secret};
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use nox_core_domain::{
    sanitize_shared_prefs, CategoryRecord, ChapterOrEpisodeProgress, ContentType, ExtensionRef,
    HistoryRecord, ProfileSyncPayload, ReadStateChange, RepoRef, RevisionMeta,
    SharedPreferencesPatch, SyncCategorySelection, WorkKey, WorkRecord, WorkTrackerRecord,
};
use nox_core_sync::{
    discover_lan_peers, evaluate_bilateral_decision, list_lan_ipv4_candidates,
    pair_as_initiator, pair_as_responder_with_start, recv_and_apply_delta_batch,
    recv_media_resumable, resume_as_initiator, resume_as_responder, send_delta_batch,
    send_media_resumable, BilateralResolution, DeltaPayloadData, DeviceIdentity, DiscoveryPeer,
    FirstSyncChoice, FirstSyncDecision, FirstSyncScope, MdnsAdvertiser, PairingCode,
    PlainHandshakeMsg, QrPairingPayload, SyncStore,
};
use serde::Serialize;
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::net::{TcpListener, TcpStream};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct NoxSyncPeerDto {
    pub device_id: String,
    pub display_name: String,
    pub platform: String,
    pub last_host: String,
    pub last_port: u16,
    pub first_sync_done: bool,
    pub revoked: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct NoxSyncSnapshotDto {
    pub snapshot_id: String,
    pub file_name: String,
    pub size_bytes: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct NoxSyncOverviewDto {
    pub device_id: String,
    pub display_name: String,
    pub fingerprint_short: String,
    pub lan_ips: Vec<String>,
    pub pairing_code: String,
    pub pairing_expires_at_ms: i64,
    pub qr_uri: String,
    pub pending_outbox: u64,
    pub total_xp: i64,
    pub trusted_peers: Vec<NoxSyncPeerDto>,
    pub listen_port: u16,
    pub mdns_active: bool,
}

pub fn desktop_display_name() -> String {
    if cfg!(target_os = "windows") {
        "Project Nox Windows".into()
    } else if cfg!(target_os = "macos") {
        "Project Nox macOS".into()
    } else {
        "Project Nox Linux".into()
    }
}

pub fn desktop_platform_id() -> &'static str {
    if cfg!(target_os = "windows") {
        "windows"
    } else if cfg!(target_os = "macos") {
        "macos"
    } else {
        "linux"
    }
}

fn parse_ct(s: &str) -> ContentType {
    match s.to_ascii_lowercase().as_str() {
        "anime" => ContentType::Anime,
        "novel" => ContentType::Novel,
        _ => ContentType::Manga,
    }
}

fn load_or_create_identity(data_root: &Path, device_id: String) -> DeviceIdentity {
    let vault_dir = data_root.join("vault");
    if let Ok(Some(b64)) = load_local_secret(&vault_dir, "sync_identity_key") {
        if let Ok(bytes) = B64.decode(b64.trim()) {
            if let Ok(arr) = <[u8; 32]>::try_from(bytes.as_slice()) {
                return DeviceIdentity::from_secret_bytes(device_id, arr);
            }
        }
    }
    let id = DeviceIdentity::generate(device_id);
    let _ = save_local_secret(&vault_dir, "sync_identity_key", &B64.encode(id.secret_bytes()));
    id
}

pub fn export_app_db_delta(
    db: &AppDb,
    data_root: &Path,
    device_id: &str,
    lamport: u64,
    selection: &SyncCategorySelection,
) -> DeltaPayloadData {
    let now_ms = chrono::Utc::now().timestamp_millis();
    let mk_rev = || RevisionMeta {
        lamport,
        updated_at_ms: now_ms,
        updated_by_device: device_id.to_string(),
        deleted: false,
    };

    let mut delta = DeltaPayloadData {
        selection: Some(selection.clone()),
        ..Default::default()
    };

    if selection.library {
        if let Ok(items) = db.list_library_items(None) {
            delta.works = items
                .into_iter()
                .map(|it| WorkRecord {
                    key: WorkKey::new(parse_ct(&it.content_type), it.source_id, &it.url),
                    title: it.title,
                    author: it.author,
                    artist: None,
                    description: None,
                    cover_url: it.cover_url,
                    custom_cover_ref: None,
                    status: 0,
                    favorite: it.favorite,
                    category_ids: vec![it.category],
                    genres: vec![],
                    source_name: String::new(),
                    source_lang: String::new(),
                    revision: mk_rev(),
                })
                .collect();
        }
    }

    if selection.categories {
        if let Ok(Some(raw)) = db.get_setting("library.categories") {
            if let Ok(cats) = serde_json::from_str::<Vec<String>>(&raw) {
                delta.categories = cats
                    .into_iter()
                    .enumerate()
                    .map(|(i, name)| CategoryRecord {
                        id: format!("cat_{}", name.to_lowercase().replace(' ', "_")),
                        content_type: ContentType::Manga,
                        name,
                        sort_order: i as i32,
                        flags: 0,
                        revision: mk_rev(),
                    })
                    .collect();
            }
        }
    }

    if selection.progress {
        if let Ok(list) = db.list_all_chapter_progress() {
            delta.progress = list
                .into_iter()
                .map(|p| ChapterOrEpisodeProgress {
                    work_key: WorkKey::new(parse_ct(&p.content_type), 0, &p.manga_url),
                    item_url: p.chapter_url,
                    name: p.chapter_name,
                    number: 0.0,
                    scanlator: Some(p.source_pkg),
                    read_or_watched: p.completed,
                    bookmark: false,
                    last_page_or_ms: if p.content_type == "anime" {
                        (p.position_sec * 1000.0).round() as i64
                    } else {
                        p.page_index
                    },
                    total_pages_or_ms: if p.content_type == "anime" {
                        (p.duration_sec * 1000.0).round() as i64
                    } else {
                        0
                    },
                    novel_pos: None,
                    change_kind: if p.completed {
                        ReadStateChange::ExplicitMarkRead
                    } else {
                        ReadStateChange::ProgressUpdate
                    },
                    last_read_at_ms: now_ms,
                    revision: mk_rev(),
                })
                .collect();
        }
    }

    if selection.history {
        if let Ok(list) = db.list_history(None) {
            delta.history = list
                .into_iter()
                .map(|h| HistoryRecord {
                    work_key: WorkKey::new(
                        parse_ct(&h.content_type),
                        h.source_id.parse::<i64>().unwrap_or(0),
                        &h.manga_url,
                    ),
                    item_url: h.chapter_url,
                    seen_at_ms: chrono::DateTime::parse_from_rfc3339(&h.read_at)
                        .map(|d| d.timestamp_millis())
                        .unwrap_or(now_ms),
                    duration_ms: (h.duration_sec * 1000.0).round() as i64,
                    revision: mk_rev(),
                })
                .collect();
        }
    }

    if selection.repos_extensions {
        if let Ok(repos) = db.list_repos(None) {
            delta.repos = repos
                .into_iter()
                .map(|r| RepoRef {
                    id: r.url.clone(),
                    name: r.name,
                    format: r.format,
                    url: r.url,
                    enabled: true,
                    revision: mk_rev(),
                })
                .collect();
        }
        if let Ok(exts) = db.list_extensions() {
            delta.extensions = exts
                .into_iter()
                .map(|e| ExtensionRef {
                    pkg_name: e.pkg_name,
                    content_type: parse_ct(&e.media_type),
                    source_ids: e
                        .sources
                        .iter()
                        .filter_map(|s| s.id.parse::<i64>().ok())
                        .collect(),
                    repo_url: e.repo_url,
                    version_name: e.version_name,
                    enabled: true,
                    revision: mk_rev(),
                })
                .collect();
        }
    }

    if selection.preferences {
        if let Ok(all) = db.get_all_settings() {
            let mut entries = BTreeMap::new();
            for (k, v) in all {
                if AppDb::is_secret_setting_key(&k) {
                    continue;
                }
                entries.insert(
                    k,
                    serde_json::from_str(&v).unwrap_or_else(|_| serde_json::Value::String(v)),
                );
            }
            let safe = sanitize_shared_prefs(&entries);
            delta.prefs = Some(SharedPreferencesPatch {
                entries: safe,
                revision: Some(mk_rev()),
            });
        }
    }

    if selection.profile_xp {
        if let Ok(snap) = crate::profile::build_showcase_snapshot(db) {
            let prof_dir = data_root.join("profile");
            let avatar_rel = if prof_dir.join("avatar.png").is_file() {
                Some("profile/avatar.png".to_string())
            } else {
                None
            };
            let banner_rel = if prof_dir.join("banner.png").is_file() {
                Some("profile/banner.png".to_string())
            } else {
                None
            };
            delta.profile = Some(ProfileSyncPayload {
                nickname: snap.profile.display_name,
                bio: snap.profile.bio,
                avatar_rel_path: avatar_rel,
                banner_rel_path: banner_rel,
                wallpaper_rel_path: None,
                privacy_hide_nsfw: !snap.profile.show_stats,
                updated_at_ms: now_ms,
            });
        }
    }

    if selection.trackers {
        if let Ok(trackers) = db.list_all_work_trackers() {
            delta.work_trackers = trackers
                .into_iter()
                .map(|t| WorkTrackerRecord {
                    work_key: WorkKey::new(ContentType::Manga, 0, &t.work_key),
                    service_id: t.service_id,
                    remote_id: t.remote_id,
                    remote_title: t.remote_title,
                    status: t.status,
                    progress: t.progress,
                    total_units: t.total_units,
                    score: t.score,
                    started_at: t.started_at,
                    finished_at: t.finished_at,
                    revision: mk_rev(),
                })
                .collect();
        }
    }

    delta
}

pub fn apply_delta_to_app_db(
    db: &AppDb,
    delta: &DeltaPayloadData,
    selection: &SyncCategorySelection,
) -> usize {
    let mut applied = 0usize;
    if selection.library {
        for w in &delta.works {
            if w.revision.deleted {
                let _ = db.remove_library_item(&w.key.stable_id());
                continue;
            }
            let cat = w
                .category_ids
                .first()
                .cloned()
                .unwrap_or_else(|| "Default".into());
            let dto = LibraryItemDto {
                stable_id: w.key.stable_id(),
                content_type: w.key.content_type.as_str().to_string(),
                source_id: w.key.source_id,
                url: w.key.normalized_url.clone(),
                title: w.title.clone(),
                author: w.author.clone(),
                cover_url: w.cover_url.clone(),
                category: cat,
                favorite: w.favorite,
                chapters_read: 0,
                chapters_total: 0,
                updated_at: chrono::Utc::now().to_rfc3339(),
            };
            if db.upsert_library_item(&dto).is_ok() {
                applied += 1;
            }
        }
    }

    if selection.categories && !delta.categories.is_empty() {
        let mut names: Vec<String> = delta.categories.iter().map(|c| c.name.clone()).collect();
        names.dedup();
        if let Ok(js) = serde_json::to_string(&names) {
            let _ = db.set_setting("library.categories", &js);
            applied += names.len();
        }
    }

    if selection.progress {
        for p in &delta.progress {
            let ct = p.work_key.content_type.as_str();
            let dto = ChapterProgressDto {
                content_type: ct.to_string(),
                source_pkg: p.scanlator.clone().unwrap_or_else(|| "sync".into()),
                manga_url: p.work_key.normalized_url.clone(),
                chapter_url: p.item_url.clone(),
                chapter_name: p.name.clone(),
                page_index: if ct == "anime" { 0 } else { p.last_page_or_ms },
                position_sec: if ct == "anime" {
                    (p.last_page_or_ms as f64) / 1000.0
                } else {
                    0.0
                },
                duration_sec: if ct == "anime" {
                    (p.total_pages_or_ms as f64) / 1000.0
                } else {
                    0.0
                },
                completed: p.read_or_watched,
                read_at: chrono::Utc::now().to_rfc3339(),
            };
            if db.upsert_chapter_progress(&dto).is_ok() {
                applied += 1;
            }
        }
    }

    if selection.history {
        for h in &delta.history {
            let dto = HistoryEntryDto {
                content_type: h.work_key.content_type.as_str().to_string(),
                manga_title: String::new(),
                manga_url: h.work_key.normalized_url.clone(),
                chapter_name: h.item_url.clone(),
                chapter_url: h.item_url.clone(),
                source_pkg: "sync".into(),
                source_id: h.work_key.source_id.to_string(),
                cover_url: db.lookup_cover_for_work(
                    h.work_key.content_type.as_str(),
                    &h.work_key.normalized_url,
                    "",
                ),
                page_index: 0,
                position_sec: 0.0,
                duration_sec: (h.duration_ms as f64) / 1000.0,
                read_at: chrono::DateTime::from_timestamp_millis(h.seen_at_ms)
                    .map(|d| d.to_rfc3339())
                    .unwrap_or_else(|| chrono::Utc::now().to_rfc3339()),
            };
            if !dto.manga_url.is_empty() && db.record_history(&dto).is_ok() {
                applied += 1;
            }
        }
    }

    if selection.preferences {
        if let Some(patch) = &delta.prefs {
            let safe = sanitize_shared_prefs(&patch.entries);
            for (k, v) in safe {
                if AppDb::is_secret_setting_key(&k) {
                    continue;
                }
                if let Ok(raw) = serde_json::to_string(&v) {
                    if db.set_setting(&k, &raw).is_ok() {
                        applied += 1;
                    }
                }
            }
        }
    }

    if selection.profile_xp {
        if let Some(prof) = &delta.profile {
            let mut cur = crate::profile::load_profile(db);
            if !prof.nickname.trim().is_empty() {
                cur.display_name = prof.nickname.clone();
            }
            if !prof.bio.is_empty() {
                cur.bio = prof.bio.clone();
            }
            if crate::profile::save_profile(db, cur).is_ok() {
                applied += 1;
            }
        }
    }

    if selection.trackers {
        for t in &delta.work_trackers {
            let dto = WorkTrackerDto {
                id: format!("{}::{}", t.work_key.normalized_url, t.service_id),
                work_key: t.work_key.normalized_url.clone(),
                service_id: t.service_id.clone(),
                remote_title: t.remote_title.clone(),
                remote_id: t.remote_id.clone(),
                status: t.status.clone(),
                progress: t.progress,
                total_units: t.total_units,
                score: t.score,
                started_at: t.started_at.clone(),
                finished_at: t.finished_at.clone(),
                updated_at: chrono::Utc::now().to_rfc3339(),
            };
            if db.upsert_work_tracker(&dto).is_ok() {
                applied += 1;
            }
        }
    }

    applied
}

pub struct DesktopSyncService {
    pub store: Arc<SyncStore>,
    pub identity: Arc<DeviceIdentity>,
    pub active_code: Arc<Mutex<PairingCode>>,
    pub listen_port: Arc<Mutex<u16>>,
    pub snapshot_dir: PathBuf,
    pub data_root: PathBuf,
    pub db_path: PathBuf,
    mdns: Mutex<Option<MdnsAdvertiser>>,
    server_task: Mutex<Option<tauri::async_runtime::JoinHandle<()>>>,
}

impl DesktopSyncService {
    pub fn open(data_root: &Path) -> Result<Self, String> {
        let sync_dir = data_root.join("nox_sync");
        let snapshot_dir = sync_dir.join("snapshots");
        std::fs::create_dir_all(&snapshot_dir).map_err(|e| e.to_string())?;
        let store = Arc::new(
            SyncStore::open(&sync_dir.join("sync.db"), &snapshot_dir).map_err(|e| e.to_string())?,
        );
        let id_path = sync_dir.join("device_id.txt");
        let device_id = if id_path.is_file() {
            std::fs::read_to_string(&id_path)
                .unwrap_or_else(|_| "desk_nox".into())
                .trim()
                .to_string()
        } else {
            let gen = format!("desk_{}", &uuid_hex_short());
            let _ = std::fs::write(&id_path, &gen);
            gen
        };
        let identity = Arc::new(load_or_create_identity(data_root, device_id));
        let active_code = Arc::new(Mutex::new(PairingCode::generate(6)));
        Ok(Self {
            store,
            identity,
            active_code,
            listen_port: Arc::new(Mutex::new(49210)),
            snapshot_dir,
            data_root: data_root.to_path_buf(),
            db_path: data_root.join("nox_desktop.db"),
            mdns: Mutex::new(None),
            server_task: Mutex::new(None),
        })
    }

    /// Starts TCP listener (49210 or ephemeral fallback) and mDNS advertiser automatically.
    /// Keeps the encrypted `CipherChannel` alive for both `PairStart` and `ResumeStart`.
    pub fn start_background(&self) {
        let store = self.store.clone();
        let identity = self.identity.clone();
        let active_code = self.active_code.clone();
        let port_slot = self.listen_port.clone();
        let data_root = self.data_root.clone();
        let db_path = self.db_path.clone();
        let display = desktop_display_name();
        let plat = desktop_platform_id().to_string();

        let std_listener = std::net::TcpListener::bind("0.0.0.0:49210")
            .or_else(|_| std::net::TcpListener::bind("0.0.0.0:0"));
        let Ok(std_listener) = std_listener else {
            return;
        };
        let _ = std_listener.set_nonblocking(true);
        let bound_port = std_listener.local_addr().map(|a| a.port()).unwrap_or(49210);
        *port_slot.lock().unwrap() = bound_port;

        let lan_ips = list_lan_ipv4_candidates();
        let peer_info = DiscoveryPeer {
            device_id: identity.device_id.clone(),
            display_name: display.clone(),
            platform: plat.clone(),
            protocol_version: 1,
            fingerprint_short: identity.fingerprint_short(),
            host: lan_ips.first().cloned().unwrap_or_else(|| "127.0.0.1".into()),
            port: bound_port,
            capabilities: vec!["delta".into(), "media".into(), "bilateral".into(), "resume".into()],
        };
        if let Ok(adv) = MdnsAdvertiser::start(&peer_info) {
            *self.mdns.lock().unwrap() = Some(adv);
        }

        let handle = tauri::async_runtime::spawn(async move {
            let Ok(listener) = TcpListener::from_std(std_listener) else {
                return;
            };
            loop {
                let Ok((mut stream, peer_addr)) = listener.accept().await else {
                    break;
                };
                let store_c = store.clone();
                let id_c = identity.clone();
                let code_c = active_code.clone();
                let disp_c = display.clone();
                let plat_c = plat.clone();
                let dr_c = data_root.clone();
                let dbp_c = db_path.clone();
                tokio::spawn(async move {
                    let Ok(first_raw) = tokio::time::timeout(
                        Duration::from_secs(10),
                        nox_core_sync::protocol::read_frame(&mut stream),
                    )
                    .await
                    else {
                        return;
                    };
                    let Ok(first_raw) = first_raw else { return; };
                    let Ok(start_msg) = serde_json::from_slice::<PlainHandshakeMsg>(&first_raw) else {
                        return;
                    };
                    let now_ms = chrono::Utc::now().timestamp_millis();
                    let session = match &start_msg {
                        PlainHandshakeMsg::PairStart { .. } => {
                            let Some(code) = code_c.lock().ok().map(|c| c.clone()) else { return; };
                            pair_as_responder_with_start(
                                &mut stream, &id_c, &disp_c, &plat_c, &store_c, &code,
                                &peer_addr.ip().to_string(), peer_addr.port(), now_ms, start_msg,
                            )
                            .await
                        }
                        PlainHandshakeMsg::ResumeStart { .. } => {
                            resume_as_responder(&mut stream, &id_c, &store_c, start_msg).await
                        }
                        _ => return,
                    };
                    let Ok((peer, mut ch)) = session else { return; };
                    // Keep encrypted channel alive for delta exchange!
                    while let Ok(Ok((_bid, _applied, is_final, rx))) = tokio::time::timeout(
                        Duration::from_secs(30),
                        recv_and_apply_delta_batch(&mut stream, &mut ch, &store_c),
                    )
                    .await
                    {
                        let sel = rx.selection.clone().unwrap_or_default();
                        if let Ok(app_db) = AppDb::open(&dbp_c) {
                            let _ = apply_delta_to_app_db(&app_db, &rx, &sel);
                            if is_final {
                                let lamport = store_c.next_lamport().unwrap_or(1);
                                let reply = export_app_db_delta(&app_db, &dr_c, &id_c.device_id, lamport, &sel);
                                let _ = send_delta_batch(
                                    &mut stream, &mut ch, "resp_echo", &id_c.device_id, lamport, reply, true,
                                )
                                .await;
                                let _ = store_c.mark_first_sync_done(&peer.device_id);
                                break;
                            }
                        } else if is_final {
                            break;
                        }
                    }
                    // Accept optional incoming binary media asset (avatar/banner)
                    let media_root = dr_c.join("sync_media");
                    let _ = std::fs::create_dir_all(&media_root);
                    let _ = tokio::time::timeout(
                        Duration::from_secs(10),
                        recv_media_resumable(&mut stream, &mut ch, &store_c, &media_root),
                    )
                    .await;
                });
            }
        });
        *self.server_task.lock().unwrap() = Some(handle);
    }

    pub fn stop_background(&self) {
        if let Some(h) = self.server_task.lock().ok().and_then(|mut g| g.take()) {
            h.abort();
        }
        if let Some(adv) = self.mdns.lock().ok().and_then(|mut g| g.take()) {
            adv.stop();
        }
    }

    pub fn overview(&self) -> Result<NoxSyncOverviewDto, String> {
        let code = self.active_code.lock().map_err(|_| "lock poisoned")?.clone();
        let port = *self.listen_port.lock().unwrap();
        let display_name = desktop_display_name();
        let lan_ips = list_lan_ipv4_candidates();
        let host = lan_ips.first().cloned().unwrap_or_else(|| "127.0.0.1".into());
        let qr = QrPairingPayload {
            version: 1,
            device_id: self.identity.device_id.clone(),
            display_name: display_name.clone(),
            host,
            port,
            code: code.code.clone(),
            expires_at_ms: code.expires_at_ms,
        };
        let peers = self
            .store
            .list_trusted_peers()
            .map_err(|e| e.to_string())?
            .into_iter()
            .map(|p| NoxSyncPeerDto {
                device_id: p.device_id,
                display_name: p.display_name,
                platform: p.platform,
                last_host: p.last_host,
                last_port: p.last_port,
                first_sync_done: p.first_sync_done,
                revoked: p.revoked,
            })
            .collect();
        let mdns_active = self.mdns.lock().ok().map(|g| g.is_some()).unwrap_or(false);
        Ok(NoxSyncOverviewDto {
            device_id: self.identity.device_id.clone(),
            display_name,
            fingerprint_short: self.identity.fingerprint_short(),
            lan_ips,
            pairing_code: code.code,
            pairing_expires_at_ms: code.expires_at_ms,
            qr_uri: qr.to_uri(),
            pending_outbox: self.store.pending_outbox_count().unwrap_or(0),
            total_xp: self.store.total_xp().unwrap_or(0),
            trusted_peers: peers,
            listen_port: port,
            mdns_active,
        })
    }

    pub async fn pair_peer(&self, host: &str, port: u16, code: &str) -> Result<NoxSyncPeerDto, String> {
        let addr = format!("{}:{}", host.trim(), port);
        let mut stream = tokio::time::timeout(Duration::from_secs(8), TcpStream::connect(&addr))
            .await
            .map_err(|_| "Tempo esgotado conectando ao dispositivo".to_string())?
            .map_err(|e| format!("Falha conectando em {addr}: {e}"))?;
        let now_ms = chrono::Utc::now().timestamp_millis();
        let (peer, _chan) = pair_as_initiator(
            &mut stream,
            &self.identity,
            &desktop_display_name(),
            desktop_platform_id(),
            &self.store,
            code.trim(),
            host.trim(),
            port,
            now_ms,
        )
        .await
        .map_err(|e| format!("Falha no pareamento PAKE: {e}"))?;
        Ok(NoxSyncPeerDto {
            device_id: peer.device_id,
            display_name: peer.display_name,
            platform: peer.platform,
            last_host: peer.last_host,
            last_port: peer.last_port,
            first_sync_done: peer.first_sync_done,
            revoked: peer.revoked,
        })
    }

    /// Executes a real resumed encrypted TCP delta sync with a paired peer, honoring granular categories.
    pub async fn execute_sync_with_peer(
        &self,
        peer_id: &str,
        selection: SyncCategorySelection,
    ) -> Result<serde_json::Value, String> {
        let peer = self
            .store
            .get_trusted_peer(peer_id)
            .map_err(|e| e.to_string())?
            .ok_or_else(|| "Dispositivo não encontrado ou não pareado.".to_string())?;
        if peer.revoked {
            return Err("Dispositivo revogado.".into());
        }
        let snap = self
            .store
            .create_safety_snapshot("pre_execute_sync")
            .map_err(|e| format!("Falha criando snapshot pré-sync: {e}"))?;
        if self.db_path.is_file() {
            let _ = std::fs::copy(&self.db_path, self.db_path.with_extension("db.pre_sync.bak"));
        }

        let addr = format!("{}:{}", peer.last_host, peer.last_port);
        let mut stream = tokio::time::timeout(Duration::from_secs(8), TcpStream::connect(&addr))
            .await
            .map_err(|_| format!("Tempo esgotado conectando em {addr}"))?
            .map_err(|e| format!("Falha conectando em {addr}: {e}"))?;
        let (_p, mut ch) = resume_as_initiator(&mut stream, &self.identity, &self.store, peer_id)
            .await
            .map_err(|e| format!("Falha retomando sessão criptografada: {e}"))?;

        let app_db = AppDb::open(&self.db_path)?;
        let lamport = self.store.next_lamport().map_err(|e| e.to_string())?;
        let outbound = export_app_db_delta(&app_db, &self.data_root, &self.identity.device_id, lamport, &selection);
        let sent_works = outbound.works.len();
        let sent_progress = outbound.progress.len();
        let batch_id = format!("sync_{}", chrono::Utc::now().timestamp_millis());
        send_delta_batch(&mut stream, &mut ch, &batch_id, &self.identity.device_id, lamport, outbound, true)
            .await
            .map_err(|e| format!("Falha enviando delta: {e}"))?;

        let mut received_applied = 0usize;
        if let Ok(Ok((_bid, _store_app, _fin, rx))) = tokio::time::timeout(
            Duration::from_secs(15),
            recv_and_apply_delta_batch(&mut stream, &mut ch, &self.store),
        )
        .await
        {
            received_applied = apply_delta_to_app_db(&app_db, &rx, &selection);
        }

        let mut media_sent = 0usize;
        if selection.media_assets {
            for rel in ["profile/avatar.png", "profile/banner.png"] {
                let fp = self.data_root.join(rel);
                if fp.is_file() {
                    let tid = format!("media_{}", rel.replace('/', "_"));
                    if send_media_resumable(&mut stream, &mut ch, &tid, rel, &fp).await.is_ok() {
                        media_sent += 1;
                    }
                }
            }
        }

        let _ = self.store.mark_first_sync_done(peer_id);
        Ok(serde_json::json!({
            "ok": true,
            "peerId": peer_id,
            "snapshotId": snap.snapshot_id,
            "sentWorks": sent_works,
            "sentProgress": sent_progress,
            "receivedApplied": received_applied,
            "mediaTransferred": media_sent,
        }))
    }

    pub fn evaluate_first_choice(
        &self,
        local_choice: &str,
        remote_choice: &str,
        remote_peer_id: Option<&str>,
        remote_platform: Option<&str>,
    ) -> Result<serde_json::Value, String> {
        let trusted = self.store.list_trusted_peers().unwrap_or_default();
        let matched_peer = remote_peer_id
            .and_then(|id| trusted.iter().find(|p| p.device_id == id && !p.revoked))
            .or_else(|| trusted.iter().find(|p| !p.revoked));
        let peer_id = remote_peer_id
            .filter(|s| !s.trim().is_empty())
            .map(|s| s.to_string())
            .or_else(|| matched_peer.map(|p| p.device_id.clone()))
            .unwrap_or_else(|| "peer_remote".to_string());
        let peer_plat = remote_platform
            .filter(|s| !s.trim().is_empty())
            .map(|s| s.to_ascii_lowercase())
            .or_else(|| matched_peer.map(|p| p.platform.to_ascii_lowercase()))
            .unwrap_or_else(|| "android".to_string());

        let (android_peer_id, desktop_peer_id, phone_is_b) = if peer_plat == "android" {
            (peer_id.clone(), self.identity.device_id.clone(), true)
        } else {
            (self.identity.device_id.clone(), peer_id.clone(), false)
        };

        let parse = |s: &str| match s.trim().to_lowercase().as_str() {
            "local" | "pc" | "desktop" | "use_local" | "device_a" => {
                if phone_is_b { Ok(FirstSyncChoice::PreferDeviceA) } else { Ok(FirstSyncChoice::PreferDeviceB) }
            }
            "remote" | "phone" | "celular" | "android" | "use_remote" | "device_b" => {
                if phone_is_b { Ok(FirstSyncChoice::PreferDeviceB) } else { Ok(FirstSyncChoice::PreferDeviceA) }
            }
            "merge" | "unificar" | "unify" => Ok(FirstSyncChoice::Unify),
            other => Err(format!("Escolha inválida: {other}")),
        };
        let a_choice = parse(local_choice)?;
        let b_choice = parse(remote_choice)?;
        let snap = self
            .store
            .create_safety_snapshot("pre_first_sync")
            .map_err(|e| format!("Falha criando snapshot pré-sync: {e}"))?;
        let sid = format!("sess_{}", chrono::Utc::now().timestamp_millis());
        let da = FirstSyncDecision {
            session_id: sid.clone(),
            peer_a_id: self.identity.device_id.clone(),
            peer_b_id: peer_id.clone(),
            rev_a: self.store.current_lamport().unwrap_or(0).to_string(),
            rev_b: "0".into(),
            scope: FirstSyncScope::FullLibrary,
            choice: a_choice,
            decided_by_device: self.identity.device_id.clone(),
        };
        let db = FirstSyncDecision {
            choice: b_choice,
            decided_by_device: peer_id,
            ..da.clone()
        };
        let res = evaluate_bilateral_decision(&da, &db).map_err(|e| e.to_string())?;
        Ok(match res {
            BilateralResolution::Converged(c) => serde_json::json!({
                "agreed": true,
                "resolution": format!("{c:?}"),
                "preferredPeerId": match c {
                    FirstSyncChoice::PreferDeviceA => serde_json::Value::String(da.peer_a_id.clone()),
                    FirstSyncChoice::PreferDeviceB => serde_json::Value::String(da.peer_b_id.clone()),
                    FirstSyncChoice::Unify => serde_json::Value::Null,
                },
                "androidPeerId": android_peer_id,
                "desktopPeerId": desktop_peer_id,
                "snapshotId": snap.snapshot_id,
                "lockedOnDivergence": false,
            }),
            BilateralResolution::BlockedDivergence { .. } => serde_json::json!({
                "agreed": false,
                "resolution": serde_json::Value::Null,
                "snapshotId": snap.snapshot_id,
                "lockedOnDivergence": true,
            }),
        })
    }

    pub fn list_snapshots(&self) -> Vec<NoxSyncSnapshotDto> {
        let mut out = Vec::new();
        if let Ok(rd) = std::fs::read_dir(&self.snapshot_dir) {
            for e in rd.flatten() {
                let p = e.path();
                if p.extension().and_then(|x| x.to_str()) == Some("sqlite") {
                    let fname = e.file_name().to_string_lossy().into_owned();
                    let sid = fname.trim_end_matches(".sqlite").to_string();
                    let sz = e.metadata().map(|m| m.len()).unwrap_or(0);
                    out.push(NoxSyncSnapshotDto {
                        snapshot_id: sid,
                        file_name: fname,
                        size_bytes: sz,
                    });
                }
            }
        }
        out.sort_by(|a, b| b.snapshot_id.cmp(&a.snapshot_id));
        out
    }

    pub fn restore_snapshot(&self, snapshot_id: &str) -> Result<(), String> {
        self.store
            .restore_snapshot(snapshot_id)
            .map_err(|e| format!("Erro restaurando snapshot: {e}"))
    }

    pub fn renew_code(&self) -> Result<NoxSyncOverviewDto, String> {
        let fresh = PairingCode::generate(6);
        *self.active_code.lock().map_err(|_| "lock poisoned")? = fresh;
        self.overview()
    }

    pub fn scan_lan(&self) -> Result<Vec<DiscoveryPeer>, String> {
        discover_lan_peers(Duration::from_millis(1200))
    }

    pub fn revoke_peer(&self, device_id: &str) -> Result<(), String> {
        self.store
            .mark_peer_revoked(device_id)
            .map_err(|e| e.to_string())
    }
}

fn uuid_hex_short() -> String {
    use rand::RngCore;
    let mut b = [0u8; 6];
    rand::rngs::OsRng.fill_bytes(&mut b);
    hex::encode(b)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn identity_persists_across_restarts() {
        let tmp = TempDir::new().unwrap();
        let s1 = DesktopSyncService::open(tmp.path()).unwrap();
        let pk1 = s1.identity.public_key_b64();
        let id1 = s1.identity.device_id.clone();
        drop(s1);
        let s2 = DesktopSyncService::open(tmp.path()).unwrap();
        assert_eq!(s2.identity.device_id, id1);
        assert_eq!(s2.identity.public_key_b64(), pk1);
    }

    #[test]
    fn first_sync_prioritizes_android_phone_and_supports_all_3_modes() {
        let tmp = TempDir::new().unwrap();
        let svc = DesktopSyncService::open(tmp.path()).unwrap();

        let r_phone = svc
            .evaluate_first_choice("phone", "phone", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_phone["agreed"], true);
        assert_eq!(r_phone["preferredPeerId"], "phone_1");
        assert_eq!(r_phone["androidPeerId"], "phone_1");

        let r_pc = svc
            .evaluate_first_choice("pc", "pc", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_pc["agreed"], true);
        assert_eq!(r_pc["preferredPeerId"], svc.identity.device_id);

        let r_merge = svc
            .evaluate_first_choice("merge", "merge", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_merge["agreed"], true);
        assert!(r_merge["preferredPeerId"].is_null());

        let r_div = svc
            .evaluate_first_choice("phone", "pc", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_div["agreed"], false);
        assert_eq!(r_div["lockedOnDivergence"], true);

        let r_swap = svc
            .evaluate_first_choice("phone", "phone", Some("desk_2"), Some("windows"))
            .unwrap();
        assert_eq!(r_swap["agreed"], true);
        assert_eq!(r_swap["preferredPeerId"], svc.identity.device_id);
    }

    #[tokio::test]
    async fn real_tcp_resume_syncs_app_db_granularly() {
        let tmp_a = TempDir::new().unwrap();
        let tmp_b = TempDir::new().unwrap();
        let svc_a = DesktopSyncService::open(tmp_a.path()).unwrap();
        let svc_b = DesktopSyncService::open(tmp_b.path()).unwrap();

        let db_a = AppDb::open(&svc_a.db_path).unwrap();
        db_a.upsert_library_item(&LibraryItemDto {
            stable_id: "s1".into(),
            content_type: "manga".into(),
            source_id: 77,
            url: "/m/frieren".into(),
            title: "Frieren".into(),
            author: Some("Yamada".into()),
            cover_url: Some("noxcover://abc".into()),
            category: "Lendo".into(),
            favorite: true,
            chapters_read: 10,
            chapters_total: 120,
            updated_at: String::new(),
        }).unwrap();
        db_a.set_setting("ui.theme", "\"amoled\"").unwrap();
        db_a.set_setting("tg.botToken", "\"NEVER_SYNC\"").unwrap();

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let b_id = svc_b.identity.clone();
        let b_store = svc_b.store.clone();
        let b_code = svc_b.active_code.lock().unwrap().clone();
        let b_dbp = svc_b.db_path.clone();
        let b_dr = svc_b.data_root.clone();

        let srv = tokio::spawn(async move {
            let (mut s1, p1) = listener.accept().await.unwrap();
            let raw1 = nox_core_sync::protocol::read_frame(&mut s1).await.unwrap();
            let hs1: PlainHandshakeMsg = serde_json::from_slice(&raw1).unwrap();
            let _ = pair_as_responder_with_start(
                &mut s1, &b_id, "B", "linux", &b_store, &b_code,
                &p1.ip().to_string(), p1.port(), chrono::Utc::now().timestamp_millis(), hs1,
            ).await.unwrap();
            drop(s1);

            let (mut s2, _) = listener.accept().await.unwrap();
            let raw2 = nox_core_sync::protocol::read_frame(&mut s2).await.unwrap();
            let hs2: PlainHandshakeMsg = serde_json::from_slice(&raw2).unwrap();
            let (_, mut ch2) = resume_as_responder(&mut s2, &b_id, &b_store, hs2).await.unwrap();
            let (_, _, _, rx) = recv_and_apply_delta_batch(&mut s2, &mut ch2, &b_store).await.unwrap();
            let app_db_b = AppDb::open(&b_dbp).unwrap();
            let sel = rx.selection.clone().unwrap_or_default();
            let applied = apply_delta_to_app_db(&app_db_b, &rx, &sel);
            let reply = export_app_db_delta(&app_db_b, &b_dr, &b_id.device_id, 2, &sel);
            send_delta_batch(&mut s2, &mut ch2, "r1", &b_id.device_id, 2, reply, true).await.unwrap();
            applied
        });

        let code_str = svc_b.active_code.lock().unwrap().code.clone();
        let peer = svc_a.pair_peer("127.0.0.1", addr.port(), &code_str).await.unwrap();
        let res = svc_a.execute_sync_with_peer(&peer.device_id, SyncCategorySelection::default()).await.unwrap();
        let applied_b = srv.await.unwrap();
        assert_eq!(res["ok"], true);
        assert_eq!(res["sentWorks"], 1);
        assert!(applied_b >= 2);
        let db_b = AppDb::open(&svc_b.db_path).unwrap();
        assert_eq!(db_b.list_library_items(Some("manga")).unwrap()[0].title, "Frieren");
        assert!(db_b.get_setting("tg.botToken").unwrap().is_none());
    }
}
