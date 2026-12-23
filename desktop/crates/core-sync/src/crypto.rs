use crate::protocol::{EncryptedEnvelope, SyncError, PAIRING_CODE_TTL_SECS};
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use chacha20poly1305::{
    aead::{Aead, KeyInit},
    ChaCha20Poly1305, Nonce,
};
use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};
use hkdf::Hkdf;
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use spake2::{Ed25519Group, Identity, Password, Spake2};
use zeroize::Zeroize;

/// Crockford-like alphabet without ambiguous characters (0/O/1/I/L).
const CODE_ALPHABET: &[u8] = b"23456789ABCDEFGHJKMNPQRSTUVWXYZ";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PairingCode {
    pub code: String,
    pub created_at_ms: i64,
    pub expires_at_ms: i64,
}

impl PairingCode {
    pub fn generate(len: usize) -> Self {
        let actual_len = len.clamp(6, 8);
        let mut raw = vec![0u8; actual_len];
        OsRng.fill_bytes(&mut raw);
        let code: String = raw
            .into_iter()
            .map(|b| CODE_ALPHABET[(b as usize) % CODE_ALPHABET.len()] as char)
            .collect();
        let now = chrono::Utc::now().timestamp_millis();
        Self {
            code,
            created_at_ms: now,
            expires_at_ms: now + (PAIRING_CODE_TTL_SECS * 1000),
        }
    }

    pub fn is_expired(&self, now_ms: i64) -> bool {
        now_ms >= self.expires_at_ms
    }

    pub fn normalized(&self) -> String {
        self.code
            .trim()
            .replace(['-', ' '], "")
            .to_uppercase()
    }
}

pub struct DeviceIdentity {
    pub device_id: String,
    signing_key: SigningKey,
}

impl DeviceIdentity {
    pub fn generate(device_id: String) -> Self {
        let signing_key = SigningKey::generate(&mut OsRng);
        Self {
            device_id,
            signing_key,
        }
    }

    pub fn from_secret_bytes(device_id: String, mut secret: [u8; 32]) -> Self {
        let signing_key = SigningKey::from_bytes(&secret);
        secret.zeroize();
        Self {
            device_id,
            signing_key,
        }
    }

    pub fn secret_bytes(&self) -> [u8; 32] {
        self.signing_key.to_bytes()
    }

    pub fn verifying_key(&self) -> VerifyingKey {
        self.signing_key.verifying_key()
    }

    pub fn public_key_b64(&self) -> String {
        B64.encode(self.verifying_key().to_bytes())
    }

    pub fn fingerprint_short(&self) -> String {
        let hash = Sha256::digest(self.verifying_key().to_bytes());
        hex::encode(&hash[..4]).to_uppercase()
    }

    pub fn sign_bytes(&self, msg: &[u8]) -> String {
        let sig = self.signing_key.sign(msg);
        B64.encode(sig.to_bytes())
    }

    pub fn verify_bytes(pubkey_b64: &str, msg: &[u8], sig_b64: &str) -> Result<(), SyncError> {
        let pk_raw = B64
            .decode(pubkey_b64)
            .map_err(|e| SyncError::Crypto(format!("Invalid pubkey b64: {e}")))?;
        let pk_arr: [u8; 32] = pk_raw
            .try_into()
            .map_err(|_| SyncError::Crypto("Invalid Ed25519 pubkey length".to_string()))?;
        let vk = VerifyingKey::from_bytes(&pk_arr)
            .map_err(|e| SyncError::Crypto(format!("Invalid Ed25519 pubkey: {e}")))?;

        let sig_raw = B64
            .decode(sig_b64)
            .map_err(|e| SyncError::Crypto(format!("Invalid signature b64: {e}")))?;
        let sig_arr: [u8; 64] = sig_raw
            .try_into()
            .map_err(|_| SyncError::Crypto("Invalid Ed25519 signature length".to_string()))?;
        let sig = Signature::from_bytes(&sig_arr);
        vk.verify(msg, &sig)
            .map_err(|_| SyncError::Crypto("Ed25519 signature verification failed".to_string()))
    }
}

pub struct Spake2PairingSide {
    state: Spake2<Ed25519Group>,
    pub outbound_msg: Vec<u8>,
}

impl Spake2PairingSide {
    pub fn start_initiator(code: &str, initiator_id: &str, responder_id: &str) -> Self {
        let norm = code.trim().replace(['-', ' '], "").to_uppercase();
        let (state, outbound_msg) = Spake2::<Ed25519Group>::start_a(
            &Password::new(norm.as_bytes()),
            &Identity::new(initiator_id.as_bytes()),
            &Identity::new(responder_id.as_bytes()),
        );
        Self { state, outbound_msg }
    }

    pub fn start_responder(code: &str, initiator_id: &str, responder_id: &str) -> Self {
        let norm = code.trim().replace(['-', ' '], "").to_uppercase();
        let (state, outbound_msg) = Spake2::<Ed25519Group>::start_b(
            &Password::new(norm.as_bytes()),
            &Identity::new(initiator_id.as_bytes()),
            &Identity::new(responder_id.as_bytes()),
        );
        Self { state, outbound_msg }
    }

    pub fn finish(self, peer_msg: &[u8]) -> Result<[u8; 32], SyncError> {
        let shared = self
            .state
            .finish(peer_msg)
            .map_err(|_| SyncError::Crypto("SPAKE2 key agreement failed".to_string()))?;
        let hk = Hkdf::<Sha256>::new(Some(b"project-nox-sync-v1"), &shared);
        let mut key = [0u8; 32];
        hk.expand(b"session-root-key", &mut key)
            .map_err(|_| SyncError::Crypto("HKDF expansion failed".to_string()))?;
        Ok(key)
    }
}

/// Authenticated directional ChaCha20-Poly1305 channel with strict monotonic
/// sequence numbers (replay protection).
pub struct CipherChannel {
    send_key: [u8; 32],
    recv_key: [u8; 32],
    send_seq: u64,
    last_recv_seq: u64,
    pub transcript_hash: [u8; 32],
}

impl Drop for CipherChannel {
    fn drop(&mut self) {
        self.send_key.zeroize();
        self.recv_key.zeroize();
    }
}

impl CipherChannel {
    pub fn from_root_key(root_key: [u8; 32], is_initiator: bool, transcript_material: &[u8]) -> Result<Self, SyncError> {
        let hk = Hkdf::<Sha256>::new(Some(b"nox-sync-directional-v1"), &root_key);
        let mut a_to_b = [0u8; 32];
        let mut b_to_a = [0u8; 32];
        hk.expand(b"a-to-b", &mut a_to_b)
            .map_err(|_| SyncError::Crypto("HKDF a-to-b failed".to_string()))?;
        hk.expand(b"b-to-a", &mut b_to_a)
            .map_err(|_| SyncError::Crypto("HKDF b-to-a failed".to_string()))?;
        let transcript_hash: [u8; 32] = Sha256::digest(transcript_material).into();
        let (send_key, recv_key) = if is_initiator {
            (a_to_b, b_to_a)
        } else {
            (b_to_a, a_to_b)
        };
        Ok(Self {
            send_key,
            recv_key,
            send_seq: 0,
            last_recv_seq: 0,
            transcript_hash,
        })
    }

    pub fn encrypt(&mut self, plaintext: &[u8]) -> Result<EncryptedEnvelope, SyncError> {
        self.send_seq = self.send_seq.checked_add(1).ok_or_else(|| SyncError::Crypto("seq overflow".into()))?;
        let mut nonce_bytes = [0u8; 12];
        nonce_bytes[4..12].copy_from_slice(&self.send_seq.to_be_bytes());
        let cipher = ChaCha20Poly1305::new((&self.send_key).into());
        let ct = cipher
            .encrypt(Nonce::from_slice(&nonce_bytes), plaintext)
            .map_err(|_| SyncError::Crypto("AEAD encrypt failed".to_string()))?;
        Ok(EncryptedEnvelope {
            seq: self.send_seq,
            nonce_b64: B64.encode(nonce_bytes),
            ciphertext_b64: B64.encode(ct),
        })
    }

    pub fn decrypt(&mut self, env: &EncryptedEnvelope) -> Result<Vec<u8>, SyncError> {
        if env.seq <= self.last_recv_seq {
            return Err(SyncError::ReplayDetected(env.seq));
        }
        let nonce_raw = B64
            .decode(&env.nonce_b64)
            .map_err(|e| SyncError::Crypto(format!("Bad nonce b64: {e}")))?;
        if nonce_raw.len() != 12 {
            return Err(SyncError::Crypto("Bad nonce length".to_string()));
        }
        let ct = B64
            .decode(&env.ciphertext_b64)
            .map_err(|e| SyncError::Crypto(format!("Bad ciphertext b64: {e}")))?;
        let cipher = ChaCha20Poly1305::new((&self.recv_key).into());
        let pt = cipher
            .decrypt(Nonce::from_slice(&nonce_raw), ct.as_slice())
            .map_err(|_| SyncError::Crypto("AEAD decrypt failed (wrong pairing code or tampered frame)".to_string()))?;
        self.last_recv_seq = env.seq;
        Ok(pt)
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct QrPairingPayload {
    pub version: u16,
    pub device_id: String,
    pub display_name: String,
    pub host: String,
    pub port: u16,
    pub code: String,
    pub expires_at_ms: i64,
}

impl QrPairingPayload {
    pub fn to_uri(&self) -> String {
        let json = serde_json::to_vec(self).unwrap_or_default();
        format!("projectnox://pair?v={}&p={}", self.version, B64.encode(json))
    }

    pub fn from_uri(uri: &str, now_ms: i64) -> Result<Self, SyncError> {
        let trimmed = uri.trim();
        let rest = trimmed
            .strip_prefix("projectnox://pair?")
            .ok_or_else(|| SyncError::Protocol("Invalid QR pairing URI scheme".into()))?;
        let p = rest
            .split('&')
            .find_map(|kv| kv.strip_prefix("p="))
            .ok_or_else(|| SyncError::Protocol("QR pairing URI missing payload".into()))?;
        let raw = B64
            .decode(p)
            .map_err(|e| SyncError::Protocol(format!("Invalid QR base64: {e}")))?;
        let payload: Self = serde_json::from_slice(&raw)?;
        if payload.expires_at_ms <= now_ms {
            return Err(SyncError::PairingExpired);
        }
        Ok(payload)
    }
}
