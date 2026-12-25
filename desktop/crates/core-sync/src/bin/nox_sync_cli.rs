//! Lightweight local Nox Sync daemon/CLI used for Desktop↔Android E2E testing
//! and headless verification over TCP/LAN (`adb reverse` or virtual bridge).

use nox_core_sync::{
    negotiate_first_sync, pair_as_responder, recv_and_apply_delta_batch, send_delta_batch,
    DeltaPayloadData, DeviceIdentity, FirstSyncChoice, FirstSyncDecision, FirstSyncScope,
    PairingCode, SyncStore,
};
use std::path::PathBuf;
use tokio::net::TcpListener;

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    let port: u16 = arg_val(&args, "--port").and_then(|s| s.parse().ok()).unwrap_or(49210);
    let code_str = arg_val(&args, "--code").unwrap_or_else(|| "234567".to_string());
    let db_dir = PathBuf::from(arg_val(&args, "--data-dir").unwrap_or_else(|| "/tmp/nox-sync-cli".into()));
    let mode_choice = match arg_val(&args, "--choice").as_deref() {
        Some("prefer_a") => FirstSyncChoice::PreferDeviceA,
        Some("prefer_b") => FirstSyncChoice::PreferDeviceB,
        _ => FirstSyncChoice::Unify,
    };
    let once = args.iter().any(|a| a == "--once");

    std::fs::create_dir_all(&db_dir)?;
    let store = SyncStore::open(&db_dir.join("sync.db"), &db_dir.join("snapshots"))?;
    let identity = DeviceIdentity::generate("desktop_nox_linux".into());
    let now = chrono::Utc::now().timestamp_millis();
    let pairing_code = PairingCode {
        code: code_str.clone(),
        created_at_ms: now,
        expires_at_ms: now + 3_600_000,
    };

    let listener = TcpListener::bind(("127.0.0.1", port)).await?;
    println!("NOX_SYNC_READY port={port} device_id={} fp={} code={}", identity.device_id, identity.fingerprint_short(), code_str);

    loop {
        let (mut sock, peer) = listener.accept().await?;
        let now_ms = chrono::Utc::now().timestamp_millis();
        match pair_as_responder(
            &mut sock,
            &identity,
            "Project Nox Linux",
            "linux",
            &store,
            &pairing_code,
            &peer.ip().to_string(),
            peer.port(),
            now_ms,
        )
        .await
        {
            Ok((trusted, mut ch)) => {
                println!("PAIRED peer={} platform={}", trusted.device_id, trusted.platform);
                if args.iter().any(|a| a == "--first-sync") {
                    let dec = FirstSyncDecision {
                        session_id: arg_val(&args, "--session-id").unwrap_or_else(|| "sess_e2e_1".into()),
                        peer_a_id: trusted.device_id.clone(),
                        peer_b_id: identity.device_id.clone(),
                        rev_a: arg_val(&args, "--rev-a").unwrap_or_else(|| "rev_a_0".into()),
                        rev_b: arg_val(&args, "--rev-b").unwrap_or_else(|| "rev_b_0".into()),
                        scope: FirstSyncScope::FullLibrary,
                        choice: mode_choice,
                        decided_by_device: identity.device_id.clone(),
                    };
                    match negotiate_first_sync(&mut sock, &mut ch, &store, &dec).await {
                        Ok(eff) => println!("FIRST_SYNC_CONVERGED choice={eff:?}"),
                        Err(e) => {
                            println!("FIRST_SYNC_BLOCKED err={e}");
                            if once { break; }
                            continue;
                        }
                    }
                }
                // Receive incremental delta batches until peer finishes
                loop {
                    match recv_and_apply_delta_batch(&mut sock, &mut ch, &store).await {
                        Ok((bid, applied, is_final, _data)) => {
                            println!(
                                "DELTA_APPLIED batch={bid} applied={applied} total_works={} total_progress={} total_xp={} final={is_final}",
                                store.list_works(false).map(|v| v.len()).unwrap_or(0),
                                store.list_progress(false).map(|v| v.len()).unwrap_or(0),
                                store.total_xp().unwrap_or(0),
                            );
                            if is_final {
                                let echo = DeltaPayloadData {
                                    works: store.list_works(false)?,
                                    categories: store.list_categories(false)?,
                                    progress: store.list_progress(false)?,
                                    history: store.list_history(false)?,
                                    xp_events: store.list_xp_events()?,
                                    repos: store.list_repos(false)?,
                                    extensions: store.list_extensions(false)?,
                                    prefs: store.export_all_prefs()?,
                                    selection: None,
                                    profile: None,
                                    source_prefs: vec![],
                                    work_trackers: vec![],
                                };
                                let l = store.next_lamport()?;
                                let _ = send_delta_batch(&mut sock, &mut ch, "echo_1", &identity.device_id, l, echo, true).await;
                                break;
                            }
                        }
                        Err(e) => {
                            println!("SYNC_LOOP_END err={e}");
                            break;
                        }
                    }
                }
            }
            Err(e) => println!("PAIR_FAILED err={e}"),
        }
        if once { break; }
    }
    Ok(())
}

fn arg_val(args: &[String], flag: &str) -> Option<String> {
    args.windows(2).find(|w| w[0] == flag).map(|w| w[1].clone())
}
