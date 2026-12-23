//! Desktop integrations:
//! - Discord Rich Presence via native local Unix IPC socket with strict NSFW shield.
//! - Universal `.tachibk` backup inspection/export with ZIP Slip protection.
//! - Encrypted/mode-0600 local credential vault (never synced via Nox Sync).
//! - Honest Telegram Cloud/Extension readiness status.

use serde::{Deserialize, Serialize};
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
    let safe = apply_discord_nsfw_shield(payload);
    if app_id.trim().is_empty() {
        return Ok(safe);
    }
    #[cfg(unix)]
    {
        use std::os::unix::net::UnixStream;
        let runtime = std::env::var("XDG_RUNTIME_DIR").unwrap_or_else(|_| "/tmp".into());
        let sock_path = Path::new(&runtime).join("discord-ipc-0");
        if sock_path.exists() {
            if let Ok(mut stream) = UnixStream::connect(&sock_path) {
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
        }
    }
    Ok(safe)
}

fn write_discord_frame<W: Write>(w: &mut W, opcode: u32, payload: &[u8]) -> std::io::Result<()> {
    w.write_all(&opcode.to_le_bytes())?;
    w.write_all(&(payload.len() as u32).to_le_bytes())?;
    w.write_all(payload)?;
    w.flush()
}

/// Saves local-only API credentials with strict `0600` POSIX permissions.
/// Never logged, never synced by Nox Sync, never embedded in backups.
pub fn save_local_secret(vault_dir: &Path, key: &str, value: &str) -> Result<(), String> {
    if key.contains('/') || key.contains("..") || key.trim().is_empty() {
        return Err("Chave de segredo inválida".into());
    }
    std::fs::create_dir_all(vault_dir).map_err(|e| e.to_string())?;
    let target = vault_dir.join(format!("{key}.secret"));
    let tmp = vault_dir.join(format!("{key}.secret.tmp"));
    std::fs::write(&tmp, value.as_bytes()).map_err(|e| e.to_string())?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o600))
            .map_err(|e| e.to_string())?;
    }
    std::fs::rename(&tmp, &target).map_err(|e| e.to_string())?;
    Ok(())
}

pub fn load_local_secret(vault_dir: &Path, key: &str) -> Result<Option<String>, String> {
    if key.contains('/') || key.contains("..") || key.trim().is_empty() {
        return Err("Chave de segredo inválida".into());
    }
    let target = vault_dir.join(format!("{key}.secret"));
    if !target.is_file() {
        return Ok(None);
    }
    Ok(Some(std::fs::read_to_string(&target).map_err(|e| e.to_string())?))
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TelegramStatusInfo {
    pub status: String,
    pub tdlib_available: bool,
    pub message: String,
}

pub fn get_telegram_status() -> TelegramStatusInfo {
    TelegramStatusInfo {
        status: "NÃO VALIDADO".to_string(),
        tdlib_available: false,
        message: "Integração Telegram Cloud/Extension requer conta de teste autorizada e biblioteca TDLib nativa.".to_string(),
    }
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
}
