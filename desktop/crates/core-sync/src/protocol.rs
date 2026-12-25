use nox_core_domain::{
    CategoryRecord, ChapterOrEpisodeProgress, ExtensionRef, HistoryRecord, LibrarySummary,
    ProfileSyncPayload, RepoRef, SharedPreferencesPatch, SourcePrefRecord,
    SyncCategorySelection, WorkRecord, WorkTrackerRecord, XpEvent,
};
use serde::{Deserialize, Serialize};
use thiserror::Error;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

pub const PROTOCOL_VERSION: u16 = 1;
pub const MDNS_SERVICE_TYPE: &str = "_projectnox._tcp.local.";
pub const MAX_FRAME_BYTES: usize = 16 * 1024 * 1024;
pub const MEDIA_CHUNK_BYTES: usize = 256 * 1024;
pub const PAIRING_CODE_TTL_SECS: i64 = 120;

#[derive(Debug, Error)]
pub enum SyncError {
    #[error("IO error: {0}")]
    Io(#[from] std::io::Error),
    #[error("Serialization error: {0}")]
    Json(#[from] serde_json::Error),
    #[error("SQLite error: {0}")]
    Db(#[from] rusqlite::Error),
    #[error("Protocol error: {0}")]
    Protocol(String),
    #[error("Cryptographic error: {0}")]
    Crypto(String),
    #[error("Pairing rate limited; retry in {0}s")]
    RateLimited(i64),
    #[error("Pairing code expired")]
    PairingExpired,
    #[error("Peer is revoked")]
    PeerRevoked,
    #[error("Replay attack detected (seq={0})")]
    ReplayDetected(u64),
    #[error("First sync blocked due to divergent choices")]
    DivergentChoices,
    #[error("Pre-sync safety snapshot failed: {0}")]
    SnapshotFailed(String),
    #[error("Unsafe media path rejected: {0}")]
    UnsafePath(String),
    #[error("Checksum mismatch for media transfer")]
    ChecksumMismatch,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DiscoveryPeer {
    pub device_id: String,
    pub display_name: String,
    pub platform: String,
    pub protocol_version: u16,
    pub host: String,
    pub port: u16,
    pub capabilities: Vec<String>,
    pub fingerprint_short: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum FirstSyncChoice {
    PreferDeviceA,
    PreferDeviceB,
    Unify,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum FirstSyncScope {
    FullLibrary,
    LibraryAndProgress,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FirstSyncDecision {
    pub session_id: String,
    pub peer_a_id: String,
    pub peer_b_id: String,
    pub rev_a: String,
    pub rev_b: String,
    pub scope: FirstSyncScope,
    pub choice: FirstSyncChoice,
    pub decided_by_device: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncStatus {
    Disabled,
    Searching,
    Paired,
    Syncing,
    UpToDate,
    OfflinePending { pending_count: u64 },
    Paused,
    BlockedDivergence,
    Error { message: String },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum PlainHandshakeMsg {
    PairStart {
        protocol_version: u16,
        sender_device_id: String,
        sender_display_name: String,
        sender_platform: String,
        spake_msg_b64: String,
    },
    PairReply {
        protocol_version: u16,
        responder_device_id: String,
        responder_display_name: String,
        responder_platform: String,
        spake_msg_b64: String,
    },
    ResumeStart {
        protocol_version: u16,
        sender_device_id: String,
        client_nonce_b64: String,
        signature_b64: String,
    },
    ResumeReply {
        protocol_version: u16,
        responder_device_id: String,
        server_nonce_b64: String,
        signature_b64: String,
    },
    Error {
        code: String,
        message: String,
    },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EncryptedEnvelope {
    pub seq: u64,
    pub nonce_b64: String,
    pub ciphertext_b64: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum SyncPayload {
    IdentityProof {
        device_id: String,
        display_name: String,
        platform: String,
        ed25519_pubkey_b64: String,
        signature_b64: String,
    },
    IdentityOk {
        device_id: String,
        paired_at_ms: i64,
    },
    Summary {
        summary: LibrarySummary,
    },
    FirstSyncDecision {
        decision: FirstSyncDecision,
    },
    FirstSyncBlocked {
        session_id: String,
        peer_a_choice: FirstSyncChoice,
        peer_b_choice: FirstSyncChoice,
        message: String,
    },
    FirstSyncReady {
        session_id: String,
        effective_choice: FirstSyncChoice,
    },
    DeltaBatch {
        batch_id: String,
        sender_device_id: String,
        lamport: u64,
        works: Vec<WorkRecord>,
        categories: Vec<CategoryRecord>,
        progress: Vec<ChapterOrEpisodeProgress>,
        history: Vec<HistoryRecord>,
        xp_events: Vec<XpEvent>,
        repos: Vec<RepoRef>,
        extensions: Vec<ExtensionRef>,
        prefs: Option<SharedPreferencesPatch>,
        #[serde(default)]
        selection: Option<SyncCategorySelection>,
        #[serde(default)]
        profile: Option<ProfileSyncPayload>,
        #[serde(default)]
        source_prefs: Vec<SourcePrefRecord>,
        #[serde(default)]
        work_trackers: Vec<WorkTrackerRecord>,
        is_final: bool,
    },
    DeltaAck {
        batch_id: String,
        applied_count: u64,
        new_lamport: u64,
    },
    MediaManifest {
        transfer_id: String,
        relative_path: String,
        total_size: u64,
        sha256_hex: String,
    },
    MediaResumeRequest {
        transfer_id: String,
        offset: u64,
    },
    MediaChunk {
        transfer_id: String,
        offset: u64,
        data_b64: String,
        is_last: bool,
    },
    MediaComplete {
        transfer_id: String,
        verified_sha256: bool,
    },
    Ping {
        ts_ms: i64,
    },
    Pong {
        ts_ms: i64,
    },
}

pub async fn write_frame<W: AsyncWrite + Unpin>(writer: &mut W, bytes: &[u8]) -> Result<(), SyncError> {
    if bytes.len() > MAX_FRAME_BYTES {
        return Err(SyncError::Protocol(format!(
            "Frame size {} exceeds max {MAX_FRAME_BYTES}",
            bytes.len()
        )));
    }
    let len = (bytes.len() as u32).to_be_bytes();
    writer.write_all(&len).await?;
    writer.write_all(bytes).await?;
    writer.flush().await?;
    Ok(())
}

pub async fn read_frame<R: AsyncRead + Unpin>(reader: &mut R) -> Result<Vec<u8>, SyncError> {
    let mut len_buf = [0u8; 4];
    reader.read_exact(&mut len_buf).await?;
    let len = u32::from_be_bytes(len_buf) as usize;
    if len == 0 || len > MAX_FRAME_BYTES {
        return Err(SyncError::Protocol(format!("Invalid frame length: {len}")));
    }
    let mut buf = vec![0u8; len];
    reader.read_exact(&mut buf).await?;
    Ok(buf)
}
