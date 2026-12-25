//! Desktop Nox Sync service wrapping `nox-core-sync`.
//! Automatically starts TCP listener (port 49210, fallback ephemeral) and mDNS advertiser.

use nox_core_sync::{
    discover_lan_peers, evaluate_bilateral_decision, list_lan_ipv4_candidates, pair_as_initiator,
    pair_as_responder, BilateralResolution, DeviceIdentity, DiscoveryPeer, FirstSyncChoice,
    FirstSyncDecision, FirstSyncScope, MdnsAdvertiser, PairingCode, QrPairingPayload, SyncStore,
};
use serde::Serialize;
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

pub struct DesktopSyncService {
    pub store: Arc<SyncStore>,
    pub identity: Arc<DeviceIdentity>,
    pub active_code: Arc<Mutex<PairingCode>>,
    pub listen_port: Arc<Mutex<u16>>,
    pub snapshot_dir: PathBuf,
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
        let identity = Arc::new(DeviceIdentity::generate(device_id));
        let active_code = Arc::new(Mutex::new(PairingCode::generate(6)));
        Ok(Self {
            store,
            identity,
            active_code,
            listen_port: Arc::new(Mutex::new(49210)),
            snapshot_dir,
            mdns: Mutex::new(None),
            server_task: Mutex::new(None),
        })
    }

    /// Starts TCP listener (49210 or ephemeral fallback) and mDNS advertiser automatically.
    pub fn start_background(&self) {
        let store = self.store.clone();
        let identity = self.identity.clone();
        let active_code = self.active_code.clone();
        let port_slot = self.listen_port.clone();
        let display = desktop_display_name();
        let plat = desktop_platform_id().to_string();

        // Bind synchronously via std listener -> hand to tokio so port is known immediately.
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
            capabilities: vec!["delta".into(), "media".into(), "bilateral".into()],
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
                tokio::spawn(async move {
                    let Some(code) = code_c.lock().ok().map(|c| c.clone()) else { return; };
                    let now_ms = chrono::Utc::now().timestamp_millis();
                    let _ = pair_as_responder(
                        &mut stream,
                        &id_c,
                        &disp_c,
                        &plat_c,
                        &store_c,
                        &code,
                        &peer_addr.ip().to_string(),
                        peer_addr.port(),
                        now_ms,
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

    pub fn evaluate_first_choice(
        &self,
        local_choice: &str,
        remote_choice: &str,
        remote_peer_id: Option<&str>,
        remote_platform: Option<&str>,
    ) -> Result<serde_json::Value, String> {
        // Resolve which peer represents the Android phone vs this desktop PC
        // regardless of whether desktop or phone initiated the pairing session!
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
    fn first_sync_prioritizes_android_phone_and_supports_all_3_modes() {
        let tmp = TempDir::new().unwrap();
        let svc = DesktopSyncService::open(tmp.path()).unwrap();

        // Mode 1: Priorizar o celular (remote Android peer)
        let r_phone = svc
            .evaluate_first_choice("phone", "phone", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_phone["agreed"], true);
        assert_eq!(r_phone["preferredPeerId"], "phone_1");
        assert_eq!(r_phone["androidPeerId"], "phone_1");

        // Mode 2: Priorizar o computador (desktop peer)
        let r_pc = svc
            .evaluate_first_choice("pc", "pc", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_pc["agreed"], true);
        assert_eq!(r_pc["preferredPeerId"], svc.identity.device_id);

        // Mode 3: Unificar os dispositivos
        let r_merge = svc
            .evaluate_first_choice("merge", "merge", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_merge["agreed"], true);
        assert!(r_merge["preferredPeerId"].is_null());

        // Divergent choices must block!
        let r_div = svc
            .evaluate_first_choice("phone", "pc", Some("phone_1"), Some("android"))
            .unwrap();
        assert_eq!(r_div["agreed"], false);
        assert_eq!(r_div["lockedOnDivergence"], true);

        // When Android happens to be peer A (non-android remote desktop peer B), "phone" STILL selects android!
        let r_swap = svc
            .evaluate_first_choice("phone", "phone", Some("desk_2"), Some("windows"))
            .unwrap();
        assert_eq!(r_swap["agreed"], true);
        assert_eq!(r_swap["preferredPeerId"], svc.identity.device_id);
    }
}
