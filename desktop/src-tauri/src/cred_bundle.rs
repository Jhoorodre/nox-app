//! Strictly opt-in encrypted credential bundle export/import.
//!
//! Credentials are NEVER included in normal backups or Nox Sync. This module lets the user
//! explicitly export selected vault entries into a password-protected AEAD envelope:
//! - KDF: RFC 2898 PBKDF2-HMAC-SHA256 (310,000 iterations, random 16-byte salt)
//! - Cipher: AES-256-GCM (reuses `aes-gcm` already in `desktop/src-tauri/Cargo.toml`;
//!   zero new external dependencies), random 12-byte nonce, envelope header bound as AAD.
//! - Decryption, AEAD tag verification, JSON parsing, and key validation all succeed
//!   BEFORE a single secret is written to the vault.

use crate::integrations::{load_local_secret, save_local_secret};
use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::path::Path;
use std::sync::atomic::{compiler_fence, Ordering};

pub const CRED_BUNDLE_FORMAT: &str = "project-nox-cred-bundle";
pub const CRED_BUNDLE_VERSION: u32 = 1;
pub const CRED_BUNDLE_KDF: &str = "pbkdf2-hmac-sha256";
pub const CRED_BUNDLE_ITERATIONS: u32 = 310_000;
pub const CRED_BUNDLE_CIPHER: &str = "aes-256-gcm";

const MIN_PASSPHRASE_CHARS: usize = 8;
const MIN_ACCEPTED_ITERATIONS: u32 = 10_000;
const MAX_ACCEPTED_ITERATIONS: u32 = 2_000_000;
const SALT_LEN: usize = 16;
const NONCE_LEN: usize = 12;

#[derive(Debug, Clone, Serialize, Deserialize)]
struct CredBundleEnvelope {
    format: String,
    version: u32,
    kdf: String,
    iterations: u32,
    salt_b64: String,
    nonce_b64: String,
    cipher: String,
    ciphertext_b64: String,
}

fn wipe_bytes(buf: &mut [u8]) {
    for b in buf.iter_mut() {
        unsafe {
            std::ptr::write_volatile(b, 0);
        }
    }
    compiler_fence(Ordering::SeqCst);
}

fn validate_passphrase(passphrase: &str) -> Result<(), String> {
    if passphrase.chars().count() < MIN_PASSPHRASE_CHARS {
        return Err(format!(
            "A senha do pacote de credenciais deve ter pelo menos {MIN_PASSPHRASE_CHARS} caracteres."
        ));
    }
    Ok(())
}

fn validate_bundle_secret_key(key: &str) -> Result<(), String> {
    if key.trim().is_empty()
        || key.contains('/')
        || key.contains('\\')
        || key.contains("..")
        || key.chars().any(|c| c.is_control())
    {
        return Err(format!("Chave de credencial inválida no pacote: {key}"));
    }
    Ok(())
}

fn build_aad(env: &CredBundleEnvelope) -> Vec<u8> {
    format!(
        "{}|{}|{}|{}|{}|{}|{}",
        env.format,
        env.version,
        env.kdf,
        env.iterations,
        env.cipher,
        env.salt_b64,
        env.nonce_b64
    )
    .into_bytes()
}

/// RFC 2104 HMAC-SHA256 implemented on top of `sha2::Sha256` (zero extra crates).
fn hmac_sha256(key: &[u8], msg: &[u8]) -> [u8; 32] {
    const BLOCK_SIZE: usize = 64;
    let mut k_block = [0u8; BLOCK_SIZE];
    if key.len() > BLOCK_SIZE {
        let hashed = Sha256::digest(key);
        k_block[..32].copy_from_slice(&hashed);
    } else {
        k_block[..key.len()].copy_from_slice(key);
    }
    let mut ipad = [0x36u8; BLOCK_SIZE];
    let mut opad = [0x5cu8; BLOCK_SIZE];
    for i in 0..BLOCK_SIZE {
        ipad[i] ^= k_block[i];
        opad[i] ^= k_block[i];
    }
    let mut inner = Sha256::new();
    inner.update(ipad);
    inner.update(msg);
    let inner_hash = inner.finalize();

    let mut outer = Sha256::new();
    outer.update(opad);
    outer.update(inner_hash);
    let out: [u8; 32] = outer.finalize().into();

    wipe_bytes(&mut k_block);
    wipe_bytes(&mut ipad);
    wipe_bytes(&mut opad);
    out
}

/// RFC 2898 PBKDF2-HMAC-SHA256 key derivation.
fn pbkdf2_hmac_sha256(password: &[u8], salt: &[u8], iterations: u32, out: &mut [u8]) {
    let mut block_idx: u32 = 1;
    let mut offset = 0usize;
    while offset < out.len() {
        let mut first_msg = Vec::with_capacity(salt.len() + 4);
        first_msg.extend_from_slice(salt);
        first_msg.extend_from_slice(&block_idx.to_be_bytes());
        let mut u = hmac_sha256(password, &first_msg);
        let mut t = u;
        for _ in 1..iterations {
            u = hmac_sha256(password, &u);
            for i in 0..32 {
                t[i] ^= u[i];
            }
        }
        let take = (out.len() - offset).min(32);
        out[offset..offset + take].copy_from_slice(&t[..take]);
        wipe_bytes(&mut u);
        wipe_bytes(&mut t);
        offset += take;
        block_idx = block_idx.wrapping_add(1);
    }
}

/// Exports selected vault secrets into a versioned, passphrase-encrypted JSON envelope.
/// Never writes plaintext secrets to disk.
pub fn export_encrypted_cred_bundle(
    vault_dir: &Path,
    secret_keys: &[&str],
    passphrase: &str,
) -> Result<String, String> {
    validate_passphrase(passphrase)?;
    let mut map: BTreeMap<String, String> = BTreeMap::new();
    for key in secret_keys {
        validate_bundle_secret_key(key)?;
        if let Some(val) = load_local_secret(vault_dir, key)? {
            map.insert((*key).to_string(), val);
        }
    }

    let mut plaintext = serde_json::to_vec(&map)
        .map_err(|e| format!("Falha serializando pacote de credenciais: {e}"))?;
    let mut salt = [0u8; SALT_LEN];
    let mut nonce_bytes = [0u8; NONCE_LEN];
    OsRng.fill_bytes(&mut salt);
    OsRng.fill_bytes(&mut nonce_bytes);

    let mut key = [0u8; 32];
    pbkdf2_hmac_sha256(passphrase.as_bytes(), &salt, CRED_BUNDLE_ITERATIONS, &mut key);

    let mut envelope = CredBundleEnvelope {
        format: CRED_BUNDLE_FORMAT.to_string(),
        version: CRED_BUNDLE_VERSION,
        kdf: CRED_BUNDLE_KDF.to_string(),
        iterations: CRED_BUNDLE_ITERATIONS,
        salt_b64: B64.encode(salt),
        nonce_b64: B64.encode(nonce_bytes),
        cipher: CRED_BUNDLE_CIPHER.to_string(),
        ciphertext_b64: String::new(),
    };
    let aad = build_aad(&envelope);
    let cipher = Aes256Gcm::new_from_slice(&key)
        .map_err(|e| format!("Falha inicializando cifra AEAD: {e}"))?;
    let nonce = Nonce::from_slice(&nonce_bytes);
    let ct_res = cipher.encrypt(
        nonce,
        Payload {
            msg: &plaintext,
            aad: &aad,
        },
    );
    wipe_bytes(&mut key);
    wipe_bytes(&mut plaintext);

    let ct = ct_res.map_err(|e| format!("Falha cifrando pacote de credenciais: {e}"))?;
    envelope.ciphertext_b64 = B64.encode(ct);
    serde_json::to_string_pretty(&envelope)
        .map_err(|e| format!("Falha gerando JSON do pacote de credenciais: {e}"))
}

/// Verifies AEAD tag, schema, and every secret key BEFORE writing any entry to `vault_dir`.
pub fn import_encrypted_cred_bundle(
    vault_dir: &Path,
    bundle_json: &str,
    passphrase: &str,
) -> Result<usize, String> {
    validate_passphrase(passphrase)?;
    let env: CredBundleEnvelope = serde_json::from_str(bundle_json)
        .map_err(|_| "Formato JSON do pacote de credenciais inválido.".to_string())?;
    if env.format != CRED_BUNDLE_FORMAT || env.version != CRED_BUNDLE_VERSION {
        return Err("Formato ou versão do pacote de credenciais não suportado.".into());
    }
    if env.kdf != CRED_BUNDLE_KDF {
        return Err("Algoritmo KDF do pacote de credenciais não suportado.".into());
    }
    if env.cipher != CRED_BUNDLE_CIPHER {
        return Err("Cifra do pacote de credenciais não suportada.".into());
    }
    if !(MIN_ACCEPTED_ITERATIONS..=MAX_ACCEPTED_ITERATIONS).contains(&env.iterations) {
        return Err("Número de iterações KDF fora do intervalo seguro.".into());
    }
    let salt = B64
        .decode(env.salt_b64.trim())
        .map_err(|_| "Salt inválido no pacote de credenciais.".to_string())?;
    if salt.len() != SALT_LEN {
        return Err("Tamanho de salt inválido no pacote de credenciais.".into());
    }
    let nonce_bytes = B64
        .decode(env.nonce_b64.trim())
        .map_err(|_| "Nonce inválido no pacote de credenciais.".to_string())?;
    if nonce_bytes.len() != NONCE_LEN {
        return Err("Tamanho de nonce inválido no pacote de credenciais.".into());
    }
    let ciphertext = B64
        .decode(env.ciphertext_b64.trim())
        .map_err(|_| "Ciphertext inválido no pacote de credenciais.".to_string())?;

    let mut key = [0u8; 32];
    pbkdf2_hmac_sha256(passphrase.as_bytes(), &salt, env.iterations, &mut key);
    let aad = build_aad(&env);
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|e| {
        wipe_bytes(&mut key);
        format!("Falha inicializando cifra AEAD: {e}")
    })?;
    let nonce = Nonce::from_slice(&nonce_bytes);
    let dec_res = cipher.decrypt(
        nonce,
        Payload {
            msg: &ciphertext,
            aad: &aad,
        },
    );
    wipe_bytes(&mut key);

    let mut plaintext = dec_res
        .map_err(|_| "Senha incorreta ou pacote de credenciais corrompido/adulterado.".to_string())?;
    let parsed_res = serde_json::from_slice::<BTreeMap<String, String>>(&plaintext)
        .map_err(|_| "Conteúdo decifrado do pacote de credenciais é inválido.".to_string());
    wipe_bytes(&mut plaintext);
    let map = parsed_res?;

    // Validate ALL keys before writing a single secret to disk.
    for k in map.keys() {
        validate_bundle_secret_key(k)?;
    }

    let mut written = 0usize;
    for (k, v) in &map {
        save_local_secret(vault_dir, k, v)?;
        written += 1;
    }
    Ok(written)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tempfile::TempDir;

    #[test]
    fn hmac_and_pbkdf2_match_standard_vectors() {
        // RFC 4231 Test Case 2 (key = "Jefe", data = "what do ya want for nothing?")
        let mac = hmac_sha256(b"Jefe", b"what do ya want for nothing?");
        assert_eq!(
            hex::encode(mac),
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        );
        // PBKDF2-HMAC-SHA256("password", "salt", 1, 32)
        let mut dk = [0u8; 32];
        pbkdf2_hmac_sha256(b"password", b"salt", 1, &mut dk);
        assert_eq!(
            hex::encode(dk),
            "120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b"
        );
    }

    #[test]
    fn roundtrip_and_zero_plaintext_leak() {
        let src = TempDir::new().unwrap();
        let dst = TempDir::new().unwrap();
        save_local_secret(src.path(), "anilist_token", "super-secret-anilist").unwrap();
        save_local_secret(src.path(), "openai_api_key", "sk-test-123456").unwrap();

        let bundle = export_encrypted_cred_bundle(
            src.path(),
            &["anilist_token", "openai_api_key", "missing_key"],
            "correct-horse-battery",
        )
        .unwrap();
        assert!(!bundle.contains("super-secret-anilist"));
        assert!(!bundle.contains("sk-test-123456"));

        let env: serde_json::Value = serde_json::from_str(&bundle).unwrap();
        assert_eq!(env["format"], CRED_BUNDLE_FORMAT);
        assert_eq!(env["version"], 1);
        assert_eq!(env["kdf"], CRED_BUNDLE_KDF);
        assert_eq!(env["iterations"], CRED_BUNDLE_ITERATIONS);
        assert_eq!(env["cipher"], CRED_BUNDLE_CIPHER);

        let count =
            import_encrypted_cred_bundle(dst.path(), &bundle, "correct-horse-battery").unwrap();
        assert_eq!(count, 2);
        assert_eq!(
            load_local_secret(dst.path(), "anilist_token").unwrap().as_deref(),
            Some("super-secret-anilist")
        );
        assert_eq!(
            load_local_secret(dst.path(), "openai_api_key").unwrap().as_deref(),
            Some("sk-test-123456")
        );
        assert_eq!(load_local_secret(dst.path(), "missing_key").unwrap(), None);
    }

    #[test]
    fn wrong_passphrase_causes_error_and_zero_writes() {
        let src = TempDir::new().unwrap();
        let dst = TempDir::new().unwrap();
        save_local_secret(src.path(), "tg_token", "top-secret").unwrap();
        let bundle =
            export_encrypted_cred_bundle(src.path(), &["tg_token"], "valid-pass-123").unwrap();

        let err = import_encrypted_cred_bundle(dst.path(), &bundle, "wrong-pass-456");
        assert!(err.is_err());
        assert_eq!(load_local_secret(dst.path(), "tg_token").unwrap(), None);
        assert!(std::fs::read_dir(dst.path()).unwrap().next().is_none());
    }

    #[test]
    fn tampered_ciphertext_and_metadata_fail_with_zero_writes() {
        let src = TempDir::new().unwrap();
        let dst = TempDir::new().unwrap();
        save_local_secret(src.path(), "k1", "v1").unwrap();
        let bundle = export_encrypted_cred_bundle(src.path(), &["k1"], "strong-pass-1").unwrap();

        let mut env: serde_json::Value = serde_json::from_str(&bundle).unwrap();
        let mut ct = B64.decode(env["ciphertext_b64"].as_str().unwrap()).unwrap();
        ct[0] ^= 0x55;
        env["ciphertext_b64"] = serde_json::json!(B64.encode(ct));
        assert!(import_encrypted_cred_bundle(
            dst.path(),
            &serde_json::to_string(&env).unwrap(),
            "strong-pass-1"
        )
        .is_err());
        assert!(std::fs::read_dir(dst.path()).unwrap().next().is_none());

        // Tampering with AAD-bound iterations field must also fail
        let mut env2: serde_json::Value = serde_json::from_str(&bundle).unwrap();
        env2["iterations"] = serde_json::json!(CRED_BUNDLE_ITERATIONS + 1);
        assert!(import_encrypted_cred_bundle(
            dst.path(),
            &serde_json::to_string(&env2).unwrap(),
            "strong-pass-1"
        )
        .is_err());
        assert!(std::fs::read_dir(dst.path()).unwrap().next().is_none());
    }

    #[test]
    fn short_passphrase_rejected_and_empty_map_roundtrips() {
        let src = TempDir::new().unwrap();
        let dst = TempDir::new().unwrap();
        assert!(export_encrypted_cred_bundle(src.path(), &["k1"], "short").is_err());
        assert!(import_encrypted_cred_bundle(dst.path(), "{}", "1234567").is_err());

        let bundle = export_encrypted_cred_bundle(src.path(), &[], "valid-pass-99").unwrap();
        let count = import_encrypted_cred_bundle(dst.path(), &bundle, "valid-pass-99").unwrap();
        assert_eq!(count, 0);
    }
}
