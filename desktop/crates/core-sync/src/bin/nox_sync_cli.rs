//! Lightweight local Nox Sync daemon/CLI used for Desktop↔Android E2E testing
//! and headless verification over TCP/LAN (`adb reverse` or virtual bridge).

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use nox_core_sync::{
    negotiate_first_sync, pair_as_responder, pair_as_responder_with_start,
    recv_and_apply_delta_batch, resume_as_responder, send_delta_batch, DeltaPayloadData,
    DeviceIdentity, FirstSyncChoice, FirstSyncDecision, FirstSyncScope, PairingCode,
    PlainHandshakeMsg, SyncStore,
};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use tokio::net::TcpListener;

#[derive(Debug, Serialize, Deserialize)]
struct PersistedIdentity {
    device_id: String,
    secret_key_b64: String,
}

fn default_device_id() -> &'static str {
    #[cfg(target_os = "windows")]
    {
        "desktop_nox_windows"
    }
    #[cfg(target_os = "macos")]
    {
        "desktop_nox_macos"
    }
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        "desktop_nox_linux"
    }
}

fn default_display_name() -> &'static str {
    #[cfg(target_os = "windows")]
    {
        "Project Nox Windows"
    }
    #[cfg(target_os = "macos")]
    {
        "Project Nox macOS"
    }
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        "Project Nox Linux"
    }
}

fn default_platform() -> &'static str {
    #[cfg(target_os = "windows")]
    {
        "windows"
    }
    #[cfg(target_os = "macos")]
    {
        "macos"
    }
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    {
        "linux"
    }
}

fn load_or_create_persisted_identity(
    db_dir: &Path,
    explicit_device_id: Option<String>,
) -> Result<DeviceIdentity, Box<dyn std::error::Error>> {
    let path = db_dir.join("identity.json");
    if path.exists() {
        let raw = std::fs::read_to_string(&path)?;
        let saved: PersistedIdentity = serde_json::from_str(&raw)?;
        let bytes = B64.decode(saved.secret_key_b64.trim())?;
        let secret: [u8; 32] = bytes
            .try_into()
            .map_err(|_| "identity.json secret_key_b64 must decode to 32 bytes")?;
        let device_id = explicit_device_id.unwrap_or(saved.device_id);
        return Ok(DeviceIdentity::from_secret_bytes(device_id, secret));
    }

    let device_id = explicit_device_id.unwrap_or_else(|| default_device_id().to_string());
    let identity = DeviceIdentity::generate(device_id.clone());
    let payload = PersistedIdentity {
        device_id,
        secret_key_b64: B64.encode(identity.secret_bytes()),
    };
    let tmp = db_dir.join("identity.json.tmp");
    std::fs::write(&tmp, serde_json::to_vec_pretty(&payload)?)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600));
    }
    std::fs::rename(&tmp, &path)?;
    Ok(identity)
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    let port: u16 = arg_val(&args, "--port").and_then(|s| s.parse().ok()).unwrap_or(49210);
    let code_str = arg_val(&args, "--code").unwrap_or_else(|| "234567".to_string());
    let db_dir = PathBuf::from(arg_val(&args, "--data-dir").unwrap_or_else(|| "/tmp/nox-sync-cli".into()));
    let explicit_device_id = arg_val(&args, "--device-id");
    let platform = arg_val(&args, "--platform").unwrap_or_else(|| default_platform().to_string());
    let display_name = arg_val(&args, "--name").unwrap_or_else(|| default_display_name().to_string());
    let persist_identity = args.iter().any(|a| a == "--persist-identity");
    let allow_resume = args.iter().any(|a| a == "--resume");
    let mode_choice = match arg_val(&args, "--choice").as_deref() {
        Some("prefer_a") => FirstSyncChoice::PreferDeviceA,
        Some("prefer_b") => FirstSyncChoice::PreferDeviceB,
        _ => FirstSyncChoice::Unify,
    };
    let once = args.iter().any(|a| a == "--once");

    std::fs::create_dir_all(&db_dir)?;
    let store = SyncStore::open(&db_dir.join("sync.db"), &db_dir.join("snapshots"))?;
    let identity = if persist_identity {
        load_or_create_persisted_identity(&db_dir, explicit_device_id)?
    } else {
        DeviceIdentity::generate(
            explicit_device_id.unwrap_or_else(|| default_device_id().to_string()),
        )
    };
    let now = chrono::Utc::now().timestamp_millis();
    let pairing_code = PairingCode {
        code: code_str.clone(),
        created_at_ms: now,
        expires_at_ms: now + 3_600_000,
    };

    let listener = TcpListener::bind(("127.0.0.1", port)).await?;
    println!(
        "NOX_SYNC_READY port={port} device_id={} fp={} code={} platform={platform}",
        identity.device_id,
        identity.fingerprint_short(),
        code_str,
    );

    loop {
        let (mut sock, peer) = listener.accept().await?;
        let now_ms = chrono::Utc::now().timestamp_millis();
        let handshake_res = if allow_resume {
            let start_raw = match nox_core_sync::protocol::read_frame(&mut sock).await {
                Ok(raw) => raw,
                Err(e) => {
                    println!("PAIR_FAILED err={e}");
                    if once { break; }
                    continue;
                }
            };
            let start_msg: PlainHandshakeMsg = match serde_json::from_slice(&start_raw) {
                Ok(m) => m,
                Err(e) => {
                    println!("PAIR_FAILED err={e}");
                    if once { break; }
                    continue;
                }
            };
            match &start_msg {
                PlainHandshakeMsg::PairStart { .. } => pair_as_responder_with_start(
                    &mut sock,
                    &identity,
                    &display_name,
                    &platform,
                    &store,
                    &pairing_code,
                    &peer.ip().to_string(),
                    peer.port(),
                    now_ms,
                    start_msg,
                )
                .await
                .map(|v| (v, false)),
                PlainHandshakeMsg::ResumeStart { .. } => {
                    resume_as_responder(&mut sock, &identity, &store, start_msg)
                        .await
                        .map(|v| (v, true))
                }
                _ => {
                    println!("PAIR_FAILED err=unexpected handshake message");
                    if once { break; }
                    continue;
                }
            }
        } else {
            pair_as_responder(
                &mut sock,
                &identity,
                &display_name,
                &platform,
                &store,
                &pairing_code,
                &peer.ip().to_string(),
                peer.port(),
                now_ms,
            )
            .await
            .map(|v| (v, false))
        };
        match handshake_res {
            Ok(((trusted, mut ch), resumed)) => {
                if resumed {
                    println!("RESUMED peer={} platform={}", trusted.device_id, trusted.platform);
                } else {
                    println!("PAIRED peer={} platform={}", trusted.device_id, trusted.platform);
                }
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
