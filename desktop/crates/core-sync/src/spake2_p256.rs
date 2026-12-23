//! RFC 9382 SPAKE2 over NIST P-256 (secp256r1) for exact cross-platform wire
//! interoperability between Rust Desktop (`nox-core-sync`) and Android Kotlin
//! (BouncyCastle `secp256r1`).
//!
//! Uses the official compressed SEC1 points `M` and `N` from RFC 9382 Section 4,
//! transcript `TT = len64le(A)||A || len64le(B)||B || len64le(pA)||pA || len64le(pB)||pB || len64le(K)||K || len64le(w)||w`,
//! and HKDF-SHA256 root key derivation.

use crate::protocol::SyncError;
use hkdf::Hkdf;
use p256::{
    elliptic_curve::{
        ops::Reduce,
        sec1::{FromEncodedPoint, ToEncodedPoint},
        Field,
    },
    EncodedPoint, ProjectivePoint, Scalar, U256,
};
use rand::rngs::OsRng;
use sha2::{Digest, Sha256};

/// RFC 9382 Section 4 — P-256 point M (compressed SEC1, 33 bytes).
pub const RFC9382_P256_M_HEX: &str =
    "02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f";

/// RFC 9382 Section 4 — P-256 point N (compressed SEC1, 33 bytes).
pub const RFC9382_P256_N_HEX: &str =
    "03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49";

fn decode_point(bytes: &[u8]) -> Result<ProjectivePoint, SyncError> {
    let ep = EncodedPoint::from_bytes(bytes)
        .map_err(|_| SyncError::Crypto("Invalid P-256 SEC1 point encoding".into()))?;
    let opt = ProjectivePoint::from_encoded_point(&ep);
    if opt.is_none().into() {
        return Err(SyncError::Crypto("Point is not on P-256 curve".into()));
    }
    let pt = opt.unwrap();
    if pt == ProjectivePoint::IDENTITY {
        return Err(SyncError::Crypto("Point at infinity rejected".into()));
    }
    Ok(pt)
}

fn point_m() -> Result<ProjectivePoint, SyncError> {
    decode_point(&hex::decode(RFC9382_P256_M_HEX).unwrap())
}

fn point_n() -> Result<ProjectivePoint, SyncError> {
    decode_point(&hex::decode(RFC9382_P256_N_HEX).unwrap())
}

fn encode_compressed(pt: &ProjectivePoint) -> Vec<u8> {
    pt.to_affine().to_encoded_point(true).as_bytes().to_vec()
}

/// Deterministic password-to-scalar `w = SHA-256(password) mod n` (simple cross-platform
/// binding compatible with short high-entropy expiring pairing codes + rate limiting).
fn password_to_scalar(normalized_code: &str) -> (Scalar, [u8; 32]) {
    let digest: [u8; 32] = Sha256::digest(normalized_code.as_bytes()).into();
    let u = U256::from_be_slice(&digest);
    let scalar = <Scalar as Reduce<U256>>::reduce(u);
    let w_bytes: [u8; 32] = scalar.to_bytes().into();
    (scalar, w_bytes)
}

fn append_len_prefixed(buf: &mut Vec<u8>, data: &[u8]) {
    buf.extend_from_slice(&(data.len() as u64).to_le_bytes());
    buf.extend_from_slice(data);
}

fn derive_root_key(
    id_a: &[u8],
    id_b: &[u8],
    p_a: &[u8],
    p_b: &[u8],
    k_bytes: &[u8],
    w_bytes: &[u8],
) -> Result<[u8; 32], SyncError> {
    let mut tt = Vec::with_capacity(256);
    append_len_prefixed(&mut tt, id_a);
    append_len_prefixed(&mut tt, id_b);
    append_len_prefixed(&mut tt, p_a);
    append_len_prefixed(&mut tt, p_b);
    append_len_prefixed(&mut tt, k_bytes);
    append_len_prefixed(&mut tt, w_bytes);
    let tt_hash = Sha256::digest(&tt);
    let hk = Hkdf::<Sha256>::new(Some(b"project-nox-sync-p256-v1"), &tt_hash);
    let mut key = [0u8; 32];
    hk.expand(b"session-root-key", &mut key)
        .map_err(|_| SyncError::Crypto("HKDF expansion failed".into()))?;
    Ok(key)
}

pub struct Spake2P256Side {
    is_initiator: bool,
    id_a: Vec<u8>,
    id_b: Vec<u8>,
    scalar_priv: Scalar,
    w_scalar: Scalar,
    w_bytes: [u8; 32],
    pub outbound_msg: Vec<u8>,
}

impl Spake2P256Side {
    pub fn start_initiator(code: &str, initiator_id: &str, responder_id: &str) -> Result<Self, SyncError> {
        let norm = code.trim().replace(['-', ' '], "").to_uppercase();
        let (w_scalar, w_bytes) = password_to_scalar(&norm);
        let x = Scalar::random(&mut OsRng);
        let p_a = ProjectivePoint::GENERATOR * x + point_m()? * w_scalar;
        Ok(Self {
            is_initiator: true,
            id_a: initiator_id.as_bytes().to_vec(),
            id_b: responder_id.as_bytes().to_vec(),
            scalar_priv: x,
            w_scalar,
            w_bytes,
            outbound_msg: encode_compressed(&p_a),
        })
    }

    pub fn start_responder(code: &str, initiator_id: &str, responder_id: &str) -> Result<Self, SyncError> {
        let norm = code.trim().replace(['-', ' '], "").to_uppercase();
        let (w_scalar, w_bytes) = password_to_scalar(&norm);
        let y = Scalar::random(&mut OsRng);
        let p_b = ProjectivePoint::GENERATOR * y + point_n()? * w_scalar;
        Ok(Self {
            is_initiator: false,
            id_a: initiator_id.as_bytes().to_vec(),
            id_b: responder_id.as_bytes().to_vec(),
            scalar_priv: y,
            w_scalar,
            w_bytes,
            outbound_msg: encode_compressed(&p_b),
        })
    }

    pub fn finish(self, peer_msg: &[u8]) -> Result<[u8; 32], SyncError> {
        let peer_pt = decode_point(peer_msg)?;
        let (p_a, p_b, k_pt) = if self.is_initiator {
            let unblinded = peer_pt - point_n()? * self.w_scalar;
            if unblinded == ProjectivePoint::IDENTITY {
                return Err(SyncError::Crypto("Unblinded peer point is identity".into()));
            }
            (self.outbound_msg.as_slice(), peer_msg, unblinded * self.scalar_priv)
        } else {
            let unblinded = peer_pt - point_m()? * self.w_scalar;
            if unblinded == ProjectivePoint::IDENTITY {
                return Err(SyncError::Crypto("Unblinded peer point is identity".into()));
            }
            (peer_msg, self.outbound_msg.as_slice(), unblinded * self.scalar_priv)
        };
        let k_bytes = encode_compressed(&k_pt);
        derive_root_key(&self.id_a, &self.id_b, p_a, p_b, &k_bytes, &self.w_bytes)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rfc9382_p256_points_valid_and_key_agreement_matches() {
        let _ = point_m().unwrap();
        let _ = point_n().unwrap();
        let a = Spake2P256Side::start_initiator("234567", "nox-initiator", "nox-responder").unwrap();
        let b = Spake2P256Side::start_responder("234567", "nox-initiator", "nox-responder").unwrap();
        let pa = a.outbound_msg.clone();
        let pb = b.outbound_msg.clone();
        assert_eq!(pa.len(), 33);
        assert_eq!(pb.len(), 33);
        assert_eq!(a.finish(&pb).unwrap(), b.finish(&pa).unwrap());

        // Mismatched codes derive different root keys
        let c = Spake2P256Side::start_initiator("234567", "nox-initiator", "nox-responder").unwrap();
        let d = Spake2P256Side::start_responder("999999", "nox-initiator", "nox-responder").unwrap();
        let pc = c.outbound_msg.clone();
        let pd = d.outbound_msg.clone();
        assert_ne!(c.finish(&pd).unwrap(), d.finish(&pc).unwrap());
    }
}
