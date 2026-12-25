//! Desktop integrations:
//! - Discord Rich Presence via native local Unix IPC socket with strict NSFW shield.
//! - Universal `.tachibk` backup inspection/export with ZIP Slip protection.
//! - Encrypted local credential vault (Windows Credential Manager via `keyring` when on Windows,
//!   AES-256-GCM authenticated encryption with mode-`0600` master key on Linux — ZERO plaintext on disk!).

use aes_gcm::{
    aead::{Aead, KeyInit},
    Aes256Gcm, Nonce,
};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::io::Write;
use std::path::Path;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DiscordPresencePayload {
    pub state: String,
    pub details: String,
    pub is_nsfw: bool,
    pub shield_nsfw: bool,
    pub media_verb: String, // "Lendo" | "Assistindo" | "Navegando"
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SanitizedDiscordActivity {
    pub details: String,
    pub state: String,
    pub redacted: bool,
}

/// Applies the strict NSFW shield before sending ANY data to Discord IPC.
/// When `shield_nsfw` is true and `is_nsfw` is true, work title, cover, and link
/// are unconditionally replaced with generic Project Nox text.
pub fn apply_discord_nsfw_shield(p: &DiscordPresencePayload) -> SanitizedDiscordActivity {
    if p.shield_nsfw && p.is_nsfw {
        SanitizedDiscordActivity {
            details: "Project Nox".to_string(),
            state: format!("{} conteúdo privado", p.media_verb),
            redacted: true,
        }
    } else {
        SanitizedDiscordActivity {
            details: p.details.clone(),
            state: p.state.clone(),
            redacted: false,
        }
    }
}

/// Writes a framed Discord IPC activity message (`op=1`) if a local socket is present.
pub fn send_discord_ipc_if_available(
    app_id: &str,
    payload: &DiscordPresencePayload,
) -> Result<SanitizedDiscordActivity, String> {
    #[cfg(unix)]
    {
        let runtime = std::env::var("XDG_RUNTIME_DIR").unwrap_or_else(|_| "/tmp".into());
        let sock_path = Path::new(&runtime).join("discord-ipc-0");
        return send_discord_ipc_to_path(&sock_path, app_id, payload);
    }
    #[cfg(not(unix))]
    {
        Ok(apply_discord_nsfw_shield(payload))
    }
}

#[cfg(unix)]
pub fn send_discord_ipc_to_path(
    sock_path: &Path,
    app_id: &str,
    payload: &DiscordPresencePayload,
) -> Result<SanitizedDiscordActivity, String> {
    let safe = apply_discord_nsfw_shield(payload);
    if app_id.trim().is_empty() || !sock_path.exists() {
        return Ok(safe);
    }
    use std::os::unix::net::UnixStream;
    if let Ok(mut stream) = UnixStream::connect(sock_path) {
        let hs = serde_json::json!({ "v": 1, "client_id": app_id }).to_string();
        let _ = write_discord_frame(&mut stream, 0, hs.as_bytes());
        let act = serde_json::json!({
            "cmd": "SET_ACTIVITY",
            "args": {
                "pid": std::process::id(),
                "activity": {
                    "details": safe.details,
                    "state": safe.state,
                }
            },
            "nonce": format!("nox_{}", chrono::Utc::now().timestamp_millis())
        })
        .to_string();
        let _ = write_discord_frame(&mut stream, 1, act.as_bytes());
    }
    Ok(safe)
}

fn write_discord_frame<W: Write>(w: &mut W, opcode: u32, payload: &[u8]) -> std::io::Result<()> {
    w.write_all(&opcode.to_le_bytes())?;
    w.write_all(&(payload.len() as u32).to_le_bytes())?;
    w.write_all(payload)?;
    w.flush()
}

fn validate_secret_key(key: &str) -> Result<(), String> {
    if key.contains('/') || key.contains('\\') || key.contains("..") || key.trim().is_empty() {
        return Err("Chave de segredo inválida".into());
    }
    Ok(())
}

fn load_or_create_master_key(vault_dir: &Path) -> Result<[u8; 32], String> {
    std::fs::create_dir_all(vault_dir).map_err(|e| e.to_string())?;
    let key_path = vault_dir.join(".vault.key");
    if key_path.is_file() {
        let bytes = std::fs::read(&key_path).map_err(|e| e.to_string())?;
        if bytes.len() == 32 {
            let mut arr = [0u8; 32];
            arr.copy_from_slice(&bytes);
            return Ok(arr);
        }
    }
    let mut master = [0u8; 32];
    rand::rngs::OsRng.fill_bytes(&mut master);
    let tmp = vault_dir.join(".vault.key.tmp");
    std::fs::write(&tmp, &master).map_err(|e| e.to_string())?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600))
            .map_err(|e| e.to_string())?;
    }
    std::fs::rename(&tmp, &key_path).map_err(|e| e.to_string())?;
    Ok(master)
}

fn derive_entry_key(master: &[u8; 32], key_name: &str) -> [u8; 32] {
    let mut h = Sha256::new();
    h.update(b"nox-vault-v1:");
    h.update(master);
    h.update(b":");
    h.update(key_name.as_bytes());
    h.finalize().into()
}

fn save_encrypted_file_secret(vault_dir: &Path, key: &str, value: &str) -> Result<(), String> {
    let master = load_or_create_master_key(vault_dir)?;
    let entry_key = derive_entry_key(&master, key);
    let cipher = Aes256Gcm::new_from_slice(&entry_key).map_err(|e| e.to_string())?;
    let mut nonce_bytes = [0u8; 12];
    rand::rngs::OsRng.fill_bytes(&mut nonce_bytes);
    let nonce = Nonce::from_slice(&nonce_bytes);
    let ct = cipher
        .encrypt(nonce, value.as_bytes())
        .map_err(|e| format!("Erro cifrando segredo: {e}"))?;

    let mut blob = Vec::with_capacity(4 + 12 + ct.len());
    blob.extend_from_slice(b"NXV1");
    blob.extend_from_slice(&nonce_bytes);
    blob.extend_from_slice(&ct);

    let target = vault_dir.join(format!("{key}.secret.enc"));
    let tmp = vault_dir.join(format!("{key}.secret.enc.tmp"));
    std::fs::write(&tmp, &blob).map_err(|e| e.to_string())?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600))
            .map_err(|e| e.to_string())?;
    }
    std::fs::rename(&tmp, &target).map_err(|e| e.to_string())?;
    // Remove legacy plaintext file if one existed from an older preview
    let legacy = vault_dir.join(format!("{key}.secret"));
    if legacy.is_file() {
        let _ = std::fs::remove_file(legacy);
    }
    Ok(())
}

fn load_encrypted_file_secret(vault_dir: &Path, key: &str) -> Result<Option<String>, String> {
    let target = vault_dir.join(format!("{key}.secret.enc"));
    if !target.is_file() {
        return Ok(None);
    }
    let blob = std::fs::read(&target).map_err(|e| e.to_string())?;
    if blob.len() < 16 || &blob[..4] != b"NXV1" {
        return Err("Formato inválido no cofre de segredos".into());
    }
    let master = load_or_create_master_key(vault_dir)?;
    let entry_key = derive_entry_key(&master, key);
    let cipher = Aes256Gcm::new_from_slice(&entry_key).map_err(|e| e.to_string())?;
    let nonce = Nonce::from_slice(&blob[4..16]);
    let pt = cipher
        .decrypt(nonce, &blob[16..])
        .map_err(|_| "Falha autenticando segredo cifrado (AEAD)".to_string())?;
    String::from_utf8(pt)
        .map(Some)
        .map_err(|e| format!("Segredo UTF-8 inválido: {e}"))
}

/// Saves local-only API credentials securely (Windows Credential Manager on Windows;
/// AES-256-GCM authenticated encryption with mode-`0600` master key on Linux).
/// Never logged, never synced by Nox Sync, never embedded in backups, ZERO plaintext on disk.
pub fn save_local_secret(vault_dir: &Path, key: &str, value: &str) -> Result<(), String> {
    validate_secret_key(key)?;
    #[cfg(target_os = "windows")]
    {
        if let Ok(entry) = keyring::Entry::new("org.projectnox.desktop", key) {
            if entry.set_password(value).is_ok() {
                return Ok(());
            }
        }
    }
    save_encrypted_file_secret(vault_dir, key, value)
}

pub fn load_local_secret(vault_dir: &Path, key: &str) -> Result<Option<String>, String> {
    validate_secret_key(key)?;
    #[cfg(target_os = "windows")]
    {
        if let Ok(entry) = keyring::Entry::new("org.projectnox.desktop", key) {
            if let Ok(pw) = entry.get_password() {
                return Ok(Some(pw));
            }
        }
    }
    load_encrypted_file_secret(vault_dir, key)
}

/// Validates a `.tachibk` (gzip protobuf) or ZIP backup archive against path traversal.
pub fn validate_backup_archive(path: &Path) -> Result<u64, String> {
    let meta = std::fs::metadata(path).map_err(|e| format!("Backup não encontrado: {e}"))?;
    if meta.len() == 0 || meta.len() > 256 * 1024 * 1024 {
        return Err("Tamanho de backup fora do intervalo seguro".into());
    }
    let mut head = [0u8; 4];
    let mut f = std::fs::File::open(path).map_err(|e| e.to_string())?;
    use std::io::Read;
    let n = f.read(&mut head).map_err(|e| e.to_string())?;
    if n >= 2 && head[0] == 0x1F && head[1] == 0x8B {
        return Ok(meta.len()); // valid gzip `.tachibk`
    }
    if n >= 4 && head[0] == b'P' && head[1] == b'K' {
        let _ = crate::local_source::list_archive_entries_safe(path)?;
        return Ok(meta.len());
    }
    Err("Formato de backup inválido (esperado .tachibk gzip ou ZIP seguro)".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn nsfw_shield_never_leaks_private_title() {
        let p = DiscordPresencePayload {
            state: "Cap. 42".into(),
            details: "Secret Adult Title".into(),
            is_nsfw: true,
            shield_nsfw: true,
            media_verb: "Lendo".into(),
        };
        let safe = apply_discord_nsfw_shield(&p);
        assert!(safe.redacted);
        assert!(!safe.details.contains("Secret Adult"));
        assert!(!safe.state.contains("42"));
    }

    #[test]
    fn secret_vault_encrypts_with_aes_gcm_never_plaintext() {
        let tmp = tempfile::tempdir().unwrap();
        let secret = "super_secret_api_key_998877";
        save_local_secret(tmp.path(), "openai_test", secret).unwrap();
        let enc_path = tmp.path().join("openai_test.secret.enc");
        assert!(enc_path.is_file());
        let raw = std::fs::read(&enc_path).unwrap();
        assert!(raw.starts_with(b"NXV1"));
        assert!(!String::from_utf8_lossy(&raw).contains(secret));
        let loaded = load_local_secret(tmp.path(), "openai_test").unwrap();
        assert_eq!(loaded.as_deref(), Some(secret));
    }

    #[cfg(unix)]
    #[test]
    fn discord_ipc_mock_socket_receives_handshake_and_shielded_activity() {
        use std::io::Read;
        use std::os::unix::net::UnixListener;
        let tmp = tempfile::tempdir().unwrap();
        let sock_path = tmp.path().join("discord-ipc-0");
        let listener = UnixListener::bind(&sock_path).unwrap();
        let srv = std::thread::spawn(move || {
            let (mut conn, _) = listener.accept().unwrap();
            let mut frames = Vec::new();
            for _ in 0..2 {
                let mut hdr = [0u8; 8];
                conn.read_exact(&mut hdr).unwrap();
                let op = u32::from_le_bytes(hdr[0..4].try_into().unwrap());
                let len = u32::from_le_bytes(hdr[4..8].try_into().unwrap()) as usize;
                let mut body = vec![0u8; len];
                conn.read_exact(&mut body).unwrap();
                frames.push((op, String::from_utf8(body).unwrap()));
            }
            frames
        });
        let p = DiscordPresencePayload {
            state: "Episódio 1".into(),
            details: "Private Work".into(),
            is_nsfw: true,
            shield_nsfw: true,
            media_verb: "Assistindo".into(),
        };
        let safe = send_discord_ipc_to_path(&sock_path, "1234567890", &p).unwrap();
        assert!(safe.redacted);
        let frames = srv.join().unwrap();
        assert_eq!(frames[0].0, 0);
        assert!(frames[0].1.contains("1234567890"));
        assert_eq!(frames[1].0, 1);
        assert!(frames[1].1.contains("SET_ACTIVITY"));
        assert!(!frames[1].1.contains("Private Work"));
    }
}
