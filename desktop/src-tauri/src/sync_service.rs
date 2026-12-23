//! Desktop Nox Sync service wrapping `nox-core-sync`.

use nox_core_sync::{
    discover_lan_peers, list_lan_ipv4_candidates, DeviceIdentity, DiscoveryPeer, PairingCode,
    QrPairingPayload, SyncStore,
};
use serde::Serialize;
use std::path::Path;
use std::sync::Mutex;
use std::time::Duration;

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
pub struct NoxSyncOverviewDto {
    pub device_id: String,
    pub fingerprint_short: String,
    pub lan_ips: Vec<String>,
    pub pairing_code: String,
    pub pairing_expires_at_ms: i64,
    pub qr_uri: String,
    pub pending_outbox: u64,
    pub total_xp: i64,
    pub trusted_peers: Vec<NoxSyncPeerDto>,
    pub listen_port: u16,
}

pub struct DesktopSyncService {
    pub store: SyncStore,
    pub identity: DeviceIdentity,
    pub active_code: Mutex<PairingCode>,
    pub listen_port: u16,
}

impl DesktopSyncService {
    pub fn open(data_root: &Path) -> Result<Self, String> {
        let sync_dir = data_root.join("nox_sync");
        std::fs::create_dir_all(&sync_dir).map_err(|e| e.to_string())?;
        let store = SyncStore::open(&sync_dir.join("sync.db"), &sync_dir.join("snapshots"))
            .map_err(|e| e.to_string())?;
        let id_path = sync_dir.join("device_id.txt");
        let device_id = if id_path.is_file() {
            std::fs::read_to_string(&id_path).unwrap_or_else(|_| "desk_nox_linux".into()).trim().to_string()
        } else {
            let gen = format!("desk_{}", &uuid_hex_short());
            let _ = std::fs::write(&id_path, &gen);
            gen
        };
        let identity = DeviceIdentity::generate(device_id);
        let active_code = Mutex::new(PairingCode::generate(6));
        Ok(Self {
            store,
            identity,
            active_code,
            listen_port: 49210,
        })
    }

    pub fn overview(&self) -> Result<NoxSyncOverviewDto, String> {
        let code = self.active_code.lock().map_err(|_| "lock poisoned")?.clone();
        let lan_ips = list_lan_ipv4_candidates();
        let host = lan_ips.first().cloned().unwrap_or_else(|| "127.0.0.1".into());
        let qr = QrPairingPayload {
            version: 1,
            device_id: self.identity.device_id.clone(),
            display_name: "Project Nox Linux".into(),
            host,
            port: self.listen_port,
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
        Ok(NoxSyncOverviewDto {
            device_id: self.identity.device_id.clone(),
            fingerprint_short: self.identity.fingerprint_short(),
            lan_ips,
            pairing_code: code.code,
            pairing_expires_at_ms: code.expires_at_ms,
            qr_uri: qr.to_uri(),
            pending_outbox: self.store.pending_outbox_count().unwrap_or(0),
            total_xp: self.store.total_xp().unwrap_or(0),
            trusted_peers: peers,
            listen_port: self.listen_port,
        })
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
        self.store.mark_peer_revoked(device_id).map_err(|e| e.to_string())
    }
}

fn uuid_hex_short() -> String {
    use rand::RngCore;
    let mut b = [0u8; 6];
    rand::rngs::OsRng.fill_bytes(&mut b);
    hex::encode(b)
}
