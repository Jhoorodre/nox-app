use nox_core_domain::{
    CategoryRecord, ChapterOrEpisodeProgress, ContentType, NovelSemanticPosition,
    ProfileSyncPayload, ReadStateChange, RepoRef, RevisionMeta, SharedPreferencesPatch,
    SyncCategorySelection, WorkKey, WorkRecord, WorkTrackerRecord, XpEvent,
};
use nox_core_sync::{
    apply_delta_batch, detect_case_collision, evaluate_bilateral_decision, is_usable_lan_ip,
    negotiate_first_sync, pair_as_initiator, pair_as_responder, recv_and_apply_delta_batch,
    recv_media_resumable, resume_as_initiator, resume_as_responder, safe_join_media_path,
    send_delta_batch, send_media_resumable, BilateralResolution, CipherChannel,
    DeltaPayloadData, DeviceIdentity, FirstSyncChoice, FirstSyncDecision, FirstSyncScope,
    PairingCode, PlainHandshakeMsg, QrPairingPayload, Spake2PairingSide, SyncError, SyncStore,
};
use std::collections::BTreeMap;
use std::net::IpAddr;
use std::str::FromStr;
use tempfile::TempDir;
use tokio::net::{TcpListener, TcpStream};

fn make_store(dir: &TempDir, name: &str) -> SyncStore {
    SyncStore::open(&dir.path().join(format!("{name}.db")), &dir.path().join(format!("{name}_snaps"))).unwrap()
}

fn rev(lamport: u64, ts: i64, dev: &str, deleted: bool) -> RevisionMeta {
    RevisionMeta {
        lamport,
        updated_at_ms: ts,
        updated_by_device: dev.to_string(),
        deleted,
    }
}

fn sample_work(ct: ContentType, src: i64, url: &str, title: &str, l: u64, dev: &str) -> WorkRecord {
    WorkRecord {
        key: WorkKey::new(ct, src, url),
        title: title.to_string(),
        author: Some("Author".into()),
        artist: None,
        description: Some("Desc".into()),
        cover_url: None,
        custom_cover_ref: None,
        status: 1,
        favorite: true,
        category_ids: vec!["cat_1".into()],
        genres: vec!["Action".into()],
        source_name: "Demo".into(),
        source_lang: "pt-BR".into(),
        revision: rev(l, l as i64 * 1000, dev, false),
    }
}

#[tokio::test]
async fn pair_01_to_10_spake2_ed25519_security_lifecycle() {
    let tmp = TempDir::new().unwrap();
    let store_a = make_store(&tmp, "a");
    let store_b = make_store(&tmp, "b");
    let id_a = DeviceIdentity::generate("dev_a".into());
    let id_b = DeviceIdentity::generate("dev_b".into());
    let code = PairingCode::generate(6);
    let now = chrono::Utc::now().timestamp_millis();

    // PAIR-01: Successful SPAKE2 + Ed25519 pairing over real loopback TCP
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let code_str = code.code.clone();
    let code_clone = code.clone();
    let server = tokio::spawn(async move {
        let (mut sock, peer) = listener.accept().await.unwrap();
        pair_as_responder(
            &mut sock,
            &id_b,
            "Desktop B",
            "linux",
            &store_b,
            &code_clone,
            &peer.ip().to_string(),
            peer.port(),
            now,
        )
        .await
    });
    let mut client_sock = TcpStream::connect(addr).await.unwrap();
    let (trusted_b, mut ch_a) = pair_as_initiator(
        &mut client_sock,
        &id_a,
        "Phone A",
        "android",
        &store_a,
        &code_str,
        "127.0.0.1",
        addr.port(),
        now,
    )
    .await
    .unwrap();
    let (trusted_a, mut ch_b) = server.await.unwrap().unwrap();
    assert_eq!(trusted_b.device_id, "dev_b");
    assert_eq!(trusted_a.device_id, "dev_a");

    // PAIR-04: Replay attack protection on CipherChannel (seq=1 was IdentityProof during pairing)
    let env1 = ch_a.encrypt(b"hello-1").unwrap();
    assert_eq!(ch_b.decrypt(&env1).unwrap(), b"hello-1");
    assert!(matches!(ch_b.decrypt(&env1), Err(SyncError::ReplayDetected(2))));

    // PAIR-02: Wrong pairing code fails AEAD verification
    let s1 = Spake2PairingSide::start_initiator("AAAAAA", "nox-initiator", "nox-responder");
    let s2 = Spake2PairingSide::start_responder("BBBBBB", "nox-initiator", "nox-responder");
    let m1 = s1.outbound_msg.clone();
    let m2 = s2.outbound_msg.clone();
    let k1 = s1.finish(&m2).unwrap();
    let k2 = s2.finish(&m1).unwrap();
    let mut c1 = CipherChannel::from_root_key(k1, true, b"tx").unwrap();
    let mut c2 = CipherChannel::from_root_key(k2, false, b"tx").unwrap();
    let bad_env = c1.encrypt(b"secret").unwrap();
    assert!(c2.decrypt(&bad_env).is_err());

    // PAIR-03: Expired pairing code rejected
    let expired = PairingCode {
        code: "234567".into(),
        created_at_ms: now - 300_000,
        expires_at_ms: now - 1_000,
    };
    assert!(expired.is_expired(now));

    // PAIR-05: Brute-force rate limiting kicks in after 3 failed attempts
    let store_rl = make_store(&tmp, "rl");
    store_rl.record_pairing_failure("10.0.0.5", now).unwrap();
    store_rl.record_pairing_failure("10.0.0.5", now).unwrap();
    store_rl.record_pairing_failure("10.0.0.5", now).unwrap();
    assert!(matches!(store_rl.check_pairing_rate_limit("10.0.0.5", now), Err(SyncError::RateLimited(_))));

    // PAIR-06: QR URI roundtrip + expiry check
    let qr = QrPairingPayload {
        version: 1,
        device_id: "dev_b".into(),
        display_name: "Desktop B".into(),
        host: "192.168.1.50".into(),
        port: 49210,
        code: code.code.clone(),
        expires_at_ms: now + 60_000,
    };
    let decoded = QrPairingPayload::from_uri(&qr.to_uri(), now).unwrap();
    assert_eq!(decoded, qr);
    assert!(matches!(QrPairingPayload::from_uri(&qr.to_uri(), now + 120_000), Err(SyncError::PairingExpired)));

    // PAIR-07 & PAIR-08: DHCP IP change preserves peer trust + revocation
    store_a.update_peer_endpoint("dev_b", "192.168.1.99", 49211, now + 5000).unwrap();
    let p = store_a.get_trusted_peer("dev_b").unwrap().unwrap();
    assert_eq!(p.last_host, "192.168.1.99");
    assert_eq!(p.ed25519_pubkey_b64, trusted_b.ed25519_pubkey_b64);
    store_a.mark_peer_revoked("dev_b").unwrap();
    assert!(store_a.get_trusted_peer("dev_b").unwrap().unwrap().revoked);

    // PAIR-09: LAN IP filter skips loopback, Docker, Tailscale
    assert!(!is_usable_lan_ip(&IpAddr::from_str("127.0.0.1").unwrap()));
    assert!(!is_usable_lan_ip(&IpAddr::from_str("172.17.0.1").unwrap()));
    assert!(!is_usable_lan_ip(&IpAddr::from_str("100.64.10.2").unwrap()));
    assert!(is_usable_lan_ip(&IpAddr::from_str("192.168.1.42").unwrap()));
}

#[tokio::test]
async fn init_01_to_08_bilateral_lock_and_snapshot_rollback() {
    let tmp = TempDir::new().unwrap();
    let store_a = make_store(&tmp, "ia");
    let store_b = make_store(&tmp, "ib");
    let id_a = DeviceIdentity::generate("dev_a".into());
    let id_b = DeviceIdentity::generate("dev_b".into());
    let code = PairingCode::generate(6);
    let now = chrono::Utc::now().timestamp_millis();

    let w_orig = sample_work(ContentType::Manga, 1, "/manga/keep", "Keep Me", 1, "dev_a");
    store_a.put_work(&w_orig, true).unwrap();
    let snap = store_a.create_safety_snapshot("pre_first_sync").unwrap();

    // Divergent decisions MUST block over real encrypted TCP socket with zero writes
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let code_c = code.clone();
    let server = tokio::spawn(async move {
        let (mut sock, peer) = listener.accept().await.unwrap();
        let (_, mut ch) = pair_as_responder(&mut sock, &id_b, "B", "linux", &store_b, &code_c, &peer.ip().to_string(), peer.port(), now).await.unwrap();
        let dec_b = FirstSyncDecision {
            session_id: "sess_1".into(),
            peer_a_id: "dev_a".into(),
            peer_b_id: "dev_b".into(),
            rev_a: "ra".into(),
            rev_b: "rb".into(),
            scope: FirstSyncScope::FullLibrary,
            choice: FirstSyncChoice::PreferDeviceB,
            decided_by_device: "dev_b".into(),
        };
        negotiate_first_sync(&mut sock, &mut ch, &store_b, &dec_b).await
    });

    let mut client = TcpStream::connect(addr).await.unwrap();
    let (_, mut ch_a) = pair_as_initiator(&mut client, &id_a, "A", "android", &store_a, &code.code, "127.0.0.1", addr.port(), now).await.unwrap();
    let dec_a = FirstSyncDecision {
        session_id: "sess_1".into(),
        peer_a_id: "dev_a".into(),
        peer_b_id: "dev_b".into(),
        rev_a: "ra".into(),
        rev_b: "rb".into(),
        scope: FirstSyncScope::FullLibrary,
        choice: FirstSyncChoice::PreferDeviceA,
        decided_by_device: "dev_a".into(),
    };
    let res_a = negotiate_first_sync(&mut client, &mut ch_a, &store_a, &dec_a).await;
    let res_b = server.await.unwrap();
    assert!(matches!(res_a, Err(SyncError::DivergentChoices)));
    assert!(matches!(res_b, Err(SyncError::DivergentChoices)));
    assert_eq!(store_a.list_works(false).unwrap().len(), 1);

    // Session-binding mismatch rejected
    let stale = FirstSyncDecision { rev_a: "STALE".into(), ..dec_a.clone() };
    assert!(evaluate_bilateral_decision(&dec_a, &stale).is_err());

    // Bilateral convergence (Unify) succeeds
    let dec_b_ok = FirstSyncDecision { choice: FirstSyncChoice::Unify, decided_by_device: "dev_b".into(), ..dec_a.clone() };
    let dec_a_ok = FirstSyncDecision { choice: FirstSyncChoice::Unify, ..dec_a.clone() };
    assert_eq!(evaluate_bilateral_decision(&dec_a_ok, &dec_b_ok).unwrap(), BilateralResolution::Converged(FirstSyncChoice::Unify));

    // Destructive overwrite + snapshot restore brings original work back intact
    store_a.clear_library_for_overwrite().unwrap();
    assert!(store_a.list_works(false).unwrap().is_empty());
    store_a.restore_snapshot(&snap.snapshot_id).unwrap();
    assert_eq!(store_a.list_works(false).unwrap().len(), 1);
    assert_eq!(store_a.list_works(false).unwrap()[0].title, "Keep Me");
}

#[tokio::test]
async fn sync_01_to_12_offline_120_chapters_3_devices_and_resumable_media() {
    let tmp = TempDir::new().unwrap();
    let dev_a = make_store(&tmp, "dev_a");
    let dev_b = make_store(&tmp, "dev_b");
    let dev_c = make_store(&tmp, "dev_c");

    // 3 works (Manga, Anime, Novel) + 120 offline chapters read on Device A
    let w_m = sample_work(ContentType::Manga, 100, "/manga/one", "Shared Title", 1, "dev_a");
    let w_a = sample_work(ContentType::Anime, -100, "/anime/one", "Shared Title", 2, "dev_a");
    let w_n = sample_work(ContentType::Novel, 200, "/novel/one", "Shared Title", 3, "dev_a");
    dev_a.put_work(&w_m, true).unwrap();
    dev_a.put_work(&w_a, true).unwrap();
    dev_a.put_work(&w_n, true).unwrap();
    dev_a
        .put_category(
            &CategoryRecord {
                id: "cat_1".into(),
                content_type: ContentType::Manga,
                name: "Favoritos".into(),
                sort_order: 0,
                flags: 0,
                revision: rev(4, 4000, "dev_a", false),
            },
            true,
        )
        .unwrap();

    let mut progress_list = Vec::new();
    let mut xp_list = Vec::new();
    for i in 1..=120 {
        let ct_work = match i % 3 {
            0 => &w_m,
            1 => &w_a,
            _ => &w_n,
        };
        let p = ChapterOrEpisodeProgress {
            work_key: ct_work.key.clone(),
            item_url: format!("/ep/{i}"),
            name: format!("Item {i}"),
            number: i as f32,
            scanlator: Some("Nox".into()),
            read_or_watched: true,
            bookmark: i % 10 == 0,
            last_page_or_ms: i as i64 * 10,
            total_pages_or_ms: 200,
            novel_pos: if ct_work.key.content_type == ContentType::Novel {
                Some(NovelSemanticPosition {
                    chapter_anchor: format!("ch_{i}"),
                    paragraph_index: 5,
                    char_offset: 42,
                })
            } else {
                None
            },
            change_kind: ReadStateChange::ExplicitMarkRead,
            last_read_at_ms: 10_000 + i as i64,
            revision: rev(10 + i as u64, 10_000 + i as i64, "dev_a", false),
        };
        dev_a.put_progress(&p, true).unwrap();
        progress_list.push(p);

        let xp = XpEvent {
            event_id: format!("xp_read_{i}"),
            kind: "chapter_read".into(),
            delta_xp: 10,
            occurred_at_ms: 20_000 + i as i64,
            device_id: "dev_a".into(),
        };
        dev_a.put_xp_event(&xp, true).unwrap();
        xp_list.push(xp);
    }
    assert_eq!(dev_a.total_xp().unwrap(), 1200);
    assert!(dev_a.pending_outbox_count().unwrap() >= 124);

    // Secrets in prefs & repo URLs must be stripped on sync
    let mut dirty_prefs = BTreeMap::new();
    dirty_prefs.insert("theme".into(), serde_json::json!("amoled"));
    dirty_prefs.insert("openai_api_key".into(), serde_json::json!("sk-secret"));
    dirty_prefs.insert("telegram_session".into(), serde_json::json!("td-secret"));

    let delta = DeltaPayloadData {
        works: vec![w_m.clone(), w_a.clone(), w_n.clone()],
        categories: dev_a.list_categories(false).unwrap(),
        progress: progress_list.clone(),
        history: vec![],
        xp_events: xp_list.clone(),
        repos: vec![RepoRef {
            id: "r1".into(),
            name: "Repo".into(),
            format: "stremio".into(),
            url: "https://example.org/manifest.json?token=TOPSECRET".into(),
            enabled: true,
            revision: rev(200, 200_000, "dev_a", false),
        }],
        extensions: vec![],
        prefs: Some(SharedPreferencesPatch {
            entries: dirty_prefs,
            revision: Some(rev(201, 201_000, "dev_a", false)),
        }),
        selection: Some(SyncCategorySelection::default()),
        profile: Some(ProfileSyncPayload {
            nickname: "NoxReader".into(),
            bio: "Testing granular sync".into(),
            avatar_rel_path: Some("profile/avatar.png".into()),
            banner_rel_path: None,
            wallpaper_rel_path: None,
            privacy_hide_nsfw: true,
            updated_at_ms: 201_000,
            ..Default::default()
        }),
        source_prefs: vec![],
        work_trackers: vec![WorkTrackerRecord {
            work_key: w_m.key.clone(),
            service_id: "anilist".into(),
            remote_id: "30013".into(),
            remote_title: "One Piece".into(),
            status: "reading".into(),
            progress: 1100,
            total_units: 1120,
            score: 9.5,
            started_at: String::new(),
            finished_at: String::new(),
            revision: rev(202, 202_000, "dev_a", false),
        }],
    };

    // Real TCP encrypted sync A -> B
    let id_a = DeviceIdentity::generate("dev_a".into());
    let id_b = DeviceIdentity::generate("dev_b".into());
    let code = PairingCode::generate(6);
    let now = chrono::Utc::now().timestamp_millis();
    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let code_c = code.clone();

    let media_root = tmp.path().join("media_b");
    let server = tokio::spawn(async move {
        let (mut sock, peer) = listener.accept().await.unwrap();
        let (_, mut ch) = pair_as_responder(&mut sock, &id_b, "B", "linux", &dev_b, &code_c, &peer.ip().to_string(), peer.port(), now).await.unwrap();
        let (_bid, applied, is_final, rx_data) = recv_and_apply_delta_batch(&mut sock, &mut ch, &dev_b).await.unwrap();
        assert!(applied > 0 && is_final);
        assert_eq!(rx_data.profile.as_ref().map(|p| p.nickname.as_str()), Some("NoxReader"));
        assert_eq!(rx_data.work_trackers.len(), 1);
        // Simulate retransmission — MUST be 100% idempotent (0 duplicates, XP still 1200)
        let (_bid2, applied2, _, _) = recv_and_apply_delta_batch(&mut sock, &mut ch, &dev_b).await.unwrap();
        assert_eq!(applied2, 0);
        // Resumable media transfer starting at byte 300_000
        std::fs::create_dir_all(&media_root).unwrap();
        let saved = recv_media_resumable(&mut sock, &mut ch, &dev_b, &media_root).await.unwrap();
        (dev_b, saved)
    });

    let media_src = tmp.path().join("chapter.cbz");
    let big_bytes: Vec<u8> = (0..(600 * 1024)).map(|i| (i % 251) as u8).collect();
    std::fs::write(&media_src, &big_bytes).unwrap();

    let mut client = TcpStream::connect(addr).await.unwrap();
    let (_, mut ch_a) = pair_as_initiator(&mut client, &id_a, "A", "android", &dev_a, &code.code, "127.0.0.1", addr.port(), now).await.unwrap();
    send_delta_batch(&mut client, &mut ch_a, "batch_1", "dev_a", 250, delta.clone(), true).await.unwrap();
    send_delta_batch(&mut client, &mut ch_a, "batch_1", "dev_a", 250, delta.clone(), true).await.unwrap();
    send_media_resumable(&mut client, &mut ch_a, "tx_cbz_1", "manga/one/ch1.cbz", &media_src).await.unwrap();

    let (dev_b, saved_cbz) = server.await.unwrap();
    assert_eq!(dev_b.list_works(false).unwrap().len(), 3);
    assert_eq!(dev_b.list_progress(false).unwrap().len(), 120);
    assert_eq!(dev_b.total_xp().unwrap(), 1200);
    assert!(!dev_b.list_repos(false).unwrap()[0].url.contains("TOPSECRET"));
    assert_eq!(dev_b.get_shared_prefs_map().unwrap().len(), 1);
    assert_eq!(std::fs::read(saved_cbz).unwrap(), big_bytes);

    // Explicit mark-unread reset wins over earlier read state
    let unread_reset = ChapterOrEpisodeProgress {
        read_or_watched: false,
        last_page_or_ms: 0,
        change_kind: ReadStateChange::ExplicitMarkUnreadReset,
        revision: rev(500, 500_000, "dev_b", false),
        ..progress_list[0].clone()
    };
    dev_b.put_progress(&unread_reset, true).unwrap();
    let delta_b_to_c = DeltaPayloadData {
        works: dev_b.list_works(true).unwrap(),
        categories: dev_b.list_categories(true).unwrap(),
        progress: dev_b.list_progress(true).unwrap(),
        history: vec![],
        xp_events: dev_b.list_xp_events().unwrap(),
        repos: dev_b.list_repos(true).unwrap(),
        extensions: vec![],
        prefs: None,
        selection: None,
        profile: None,
        source_prefs: vec![],
        work_trackers: vec![],
    };
    // 3rd device converges identically without duplicating XP
    apply_delta_batch(&dev_c, 600, &delta_b_to_c).unwrap();
    apply_delta_batch(&dev_c, 600, &delta_b_to_c).unwrap();
    assert_eq!(dev_c.list_works(false).unwrap().len(), 3);
    assert_eq!(dev_c.list_progress(false).unwrap().len(), 120);
    assert_eq!(dev_c.total_xp().unwrap(), 1200);
    let ch1_c = dev_c
        .list_progress(false)
        .unwrap()
        .into_iter()
        .find(|p| p.item_url == "/ep/1")
        .unwrap();
    assert!(!ch1_c.read_or_watched);

    // ZIP Slip, Windows drive, and case-collision guards
    assert!(safe_join_media_path(tmp.path(), "../evil.cbz").is_err());
    assert!(safe_join_media_path(tmp.path(), "C:\\Windows\\evil.cbz").is_err());
    assert!(safe_join_media_path(tmp.path(), "/etc/passwd").is_err());
    assert!(detect_case_collision(&["Manga/Ch1.cbz".into()], "manga/ch1.cbz"));
}

#[tokio::test]
async fn resume_session_exchanges_encrypted_delta_without_pairing_code() {
    let tmp = TempDir::new().unwrap();
    let store_a = make_store(&tmp, "res_a");
    let store_b = make_store(&tmp, "res_b");
    let id_a = DeviceIdentity::generate("dev_a".into());
    let id_b = DeviceIdentity::generate("dev_b".into());
    let code = PairingCode::generate(6);
    let now = chrono::Utc::now().timestamp_millis();

    let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let code_c = code.clone();
    let id_b_pub = id_b.public_key_b64();
    let server = tokio::spawn(async move {
        let (mut s1, p1) = listener.accept().await.unwrap();
        let _ = pair_as_responder(&mut s1, &id_b, "B", "linux", &store_b, &code_c, &p1.ip().to_string(), p1.port(), now).await.unwrap();
        drop(s1);
        let (mut s2, _) = listener.accept().await.unwrap();
        let raw = nox_core_sync::protocol::read_frame(&mut s2).await.unwrap();
        let hs: PlainHandshakeMsg = serde_json::from_slice(&raw).unwrap();
        let (_, mut ch) = resume_as_responder(&mut s2, &id_b, &store_b, hs).await.unwrap();
        let (_, applied, _, rx) = recv_and_apply_delta_batch(&mut s2, &mut ch, &store_b).await.unwrap();
        let stored_nick = store_b.get_profile().unwrap().map(|p| p.nickname).unwrap_or_default();
        (applied, rx.profile.unwrap().nickname, stored_nick)
    });

    let mut c1 = TcpStream::connect(addr).await.unwrap();
    let _ = pair_as_initiator(&mut c1, &id_a, "A", "android", &store_a, &code.code, "127.0.0.1", addr.port(), now).await.unwrap();
    drop(c1);
    assert!(!id_b_pub.is_empty());

    let mut c2 = TcpStream::connect(addr).await.unwrap();
    let (_, mut ch2) = resume_as_initiator(&mut c2, &id_a, &store_a, "dev_b").await.unwrap();
    let delta = DeltaPayloadData {
        works: vec![sample_work(ContentType::Manga, 99, "/m/99", "Frieren", 10, "dev_a")],
        profile: Some(ProfileSyncPayload { nickname: "LO".into(), ..Default::default() }),
        ..Default::default()
    };
    send_delta_batch(&mut c2, &mut ch2, "res_batch_1", "dev_a", 10, delta, true).await.unwrap();
    let (applied, nick, stored_nick) = server.await.unwrap();
    // 1 work + 1 profile persisted and counted
    assert_eq!(applied, 2);
    assert_eq!(nick, "LO");
    assert_eq!(stored_nick, "LO");
}
