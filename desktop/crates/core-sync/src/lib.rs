pub mod crypto;
pub mod discovery;
pub mod engine;
pub mod protocol;
pub mod server;
pub mod spake2_p256;
pub mod store;

pub use crypto::{CipherChannel, DeviceIdentity, PairingCode, QrPairingPayload, Spake2PairingSide};
pub use spake2_p256::{Spake2P256Side, RFC9382_P256_M_HEX, RFC9382_P256_N_HEX};
pub use discovery::{
    discover_lan_peers, is_usable_lan_ip, list_lan_ipv4_candidates, MdnsAdvertiser,
    UdpBeaconResponder, UDP_DISCOVERY_PORT,
};
pub use engine::{
    apply_delta_batch, detect_case_collision, evaluate_bilateral_decision, safe_join_media_path,
    BilateralResolution, DeltaPayloadData,
};
pub use protocol::{
    DiscoveryPeer, EncryptedEnvelope, FirstSyncChoice, FirstSyncDecision, FirstSyncScope,
    PlainHandshakeMsg, SyncError, SyncPayload, SyncStatus, MDNS_SERVICE_TYPE, PROTOCOL_VERSION,
};
pub use server::{
    negotiate_first_sync, pair_as_initiator, pair_as_responder, pair_as_responder_with_start,
    recv_and_apply_delta_batch, recv_media_resumable, resume_as_initiator, resume_as_responder,
    send_delta_batch, send_media_resumable,
};
pub use store::{OutboxEntry, SnapshotRecord, SyncStore, TrustedPeer};
