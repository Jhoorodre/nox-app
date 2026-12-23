//! Native Auto-Update verifier compatible with GitHub Releases `latest.json`
//! and Tauri v2 updater contracts.
//!
//! Enforces:
//! - SemVer comparison (strictly blocks downgrades & same-version loops).
//! - Platform/architecture targeting (ignores Android-only, wrong OS/arch, drafts, prereleases).
//! - Mandatory Ed25519 cryptographic signature verification (public key embedded/configured;
//!   private signing key NEVER bundled).
//! - Mandatory SHA-256 verification before atomic staging/replacement.
//! - Truncated download rejection & safe rollback preserving user data.

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use ed25519_dalek::{Signature, Verifier, VerifyingKey};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::path::Path;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdatePlatformAsset {
    pub url: String,
    pub signature: String,
    pub sha256: String,
    pub size_bytes: Option<u64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateManifest {
    pub version: String,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub pub_date: String,
    #[serde(default)]
    pub draft: bool,
    #[serde(default)]
    pub prerelease: bool,
    pub platforms: HashMap<String, UpdatePlatformAsset>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCheckResult {
    pub update_available: bool,
    pub current_version: String,
    pub latest_version: Option<String>,
    pub target_key: String,
    pub status: String,
    pub notes: String,
    pub asset: Option<UpdatePlatformAsset>,
}

#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
struct SemVer {
    major: u64,
    minor: u64,
    patch: u64,
}

fn parse_semver(raw: &str) -> Result<SemVer, String> {
    let clean = raw.trim().trim_start_matches('v').split('-').next().unwrap_or("");
    let parts: Vec<&str> = clean.split('.').collect();
    if parts.len() != 3 {
        return Err(format!("SemVer inválido: {raw}"));
    }
    Ok(SemVer {
        major: parts[0].parse().map_err(|_| format!("SemVer inválido: {raw}"))?,
        minor: parts[1].parse().map_err(|_| format!("SemVer inválido: {raw}"))?,
        patch: parts[2].parse().map_err(|_| format!("SemVer inválido: {raw}"))?,
    })
}

pub fn current_target_key() -> String {
    format!("{}-{}", std::env::consts::OS, std::env::consts::ARCH)
}

pub fn evaluate_manifest(
    current_version: &str,
    target_key: &str,
    manifest: &UpdateManifest,
    allow_prerelease: bool,
) -> Result<UpdateCheckResult, String> {
    if manifest.draft {
        return Ok(UpdateCheckResult {
            update_available: false,
            current_version: current_version.into(),
            latest_version: Some(manifest.version.clone()),
            target_key: target_key.into(),
            status: "Ignorado: rascunho (draft)".into(),
            notes: String::new(),
            asset: None,
        });
    }
    if manifest.prerelease && !allow_prerelease {
        return Ok(UpdateCheckResult {
            update_available: false,
            current_version: current_version.into(),
            latest_version: Some(manifest.version.clone()),
            target_key: target_key.into(),
            status: "Ignorado: prévia (prerelease) no canal estável".into(),
            notes: String::new(),
            asset: None,
        });
    }
    let cur = parse_semver(current_version)?;
    let latest = parse_semver(&manifest.version)?;
    if latest <= cur {
        return Ok(UpdateCheckResult {
            update_available: false,
            current_version: current_version.into(),
            latest_version: Some(manifest.version.clone()),
            target_key: target_key.into(),
            status: if latest < cur {
                "Rejeitado: downgrade não permitido".into()
            } else {
                "Atualizado".into()
            },
            notes: String::new(),
            asset: None,
        });
    }
    let Some(asset) = manifest.platforms.get(target_key).cloned() else {
        return Ok(UpdateCheckResult {
            update_available: false,
            current_version: current_version.into(),
            latest_version: Some(manifest.version.clone()),
            target_key: target_key.into(),
            status: format!("Sem pacote compatível para {target_key}"),
            notes: manifest.notes.clone(),
            asset: None,
        });
    };
    Ok(UpdateCheckResult {
        update_available: true,
        current_version: current_version.into(),
        latest_version: Some(manifest.version.clone()),
        target_key: target_key.into(),
        status: format!("Atualização disponível: v{}", manifest.version),
        notes: manifest.notes.clone(),
        asset: Some(asset),
    })
}

/// Verifies downloaded update bytes against expected size, SHA-256, and Ed25519 signature.
/// Only returns `Ok(())` when ALL checks pass.
pub fn verify_update_bytes(
    bytes: &[u8],
    asset: &UpdatePlatformAsset,
    pubkey_b64: &str,
) -> Result<String, String> {
    if let Some(expected_size) = asset.size_bytes {
        if (bytes.len() as u64) != expected_size {
            return Err(format!(
                "Download truncado/tamanho inválido: esperado {expected_size} B, obtido {} B",
                bytes.len()
            ));
        }
    }
    let got_sha = hex::encode(Sha256::digest(bytes));
    if !got_sha.eq_ignore_ascii_case(asset.sha256.trim()) {
        return Err(format!(
            "Falha na verificação SHA-256: esperado {}, obtido {got_sha}",
            asset.sha256
        ));
    }
    let pk_raw = B64.decode(pubkey_b64.trim()).map_err(|e| format!("Chave pública inválida: {e}"))?;
    let pk_arr: [u8; 32] = pk_raw
        .try_into()
        .map_err(|_| "Tamanho inválido da chave pública Ed25519".to_string())?;
    let vk = VerifyingKey::from_bytes(&pk_arr).map_err(|e| format!("Ed25519 pubkey error: {e}"))?;

    let sig_raw = B64
        .decode(asset.signature.trim())
        .map_err(|e| format!("Assinatura base64 inválida: {e}"))?;
    let sig_arr: [u8; 64] = sig_raw
        .try_into()
        .map_err(|_| "Tamanho inválido da assinatura Ed25519".to_string())?;
    let sig = Signature::from_bytes(&sig_arr);

    // Signature covers the raw binary SHA-256 hex (ASCII lowercase).
    vk.verify(got_sha.as_bytes(), &sig)
        .map_err(|_| "Assinatura criptográfica Ed25519 INVÁLIDA — atualização abortada!".to_string())?;
    Ok(got_sha)
}

/// Atomically stages verified update bytes and swaps into `target_path` keeping a `.bak` rollback copy.
pub fn apply_verified_update_atomic(
    target_path: &Path,
    bytes: &[u8],
    asset: &UpdatePlatformAsset,
    pubkey_b64: &str,
) -> Result<String, String> {
    let sha = verify_update_bytes(bytes, asset, pubkey_b64)?;
    let tmp = target_path.with_extension("update.tmp");
    let bak = target_path.with_extension("update.bak");
    std::fs::write(&tmp, bytes).map_err(|e| format!("Falha escrevendo staging: {e}"))?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&tmp, std::fs::Permissions::from_mode(0o755))
            .map_err(|e| format!("Falha ajustando permissão executável: {e}"))?;
    }
    if target_path.exists() {
        let _ = std::fs::copy(target_path, &bak);
    }
    if let Err(e) = std::fs::rename(&tmp, target_path) {
        let _ = std::fs::remove_file(&tmp);
        if bak.exists() {
            let _ = std::fs::rename(&bak, target_path);
        }
        return Err(format!("Falha no swap atômico (rollback restaurado): {e}"));
    }
    Ok(sha)
}

#[cfg(test)]
mod tests {
    use super::*;
    use ed25519_dalek::{Signer, SigningKey};
    use rand::rngs::OsRng;
    use tempfile::TempDir;

    #[test]
    fn auto_update_positive_and_all_five_negative_cases() {
        let sk = SigningKey::generate(&mut OsRng);
        let pub_b64 = B64.encode(sk.verifying_key().to_bytes());
        let payload = b"FAKE_APPIMAGE_V042";
        let sha = hex::encode(Sha256::digest(payload));
        let sig = B64.encode(sk.sign(sha.as_bytes()).to_bytes());

        let mut platforms = HashMap::new();
        platforms.insert(
            "linux-x86_64".into(),
            UpdatePlatformAsset {
                url: "http://127.0.0.1/app.AppImage".into(),
                signature: sig.clone(),
                sha256: sha.clone(),
                size_bytes: Some(payload.len() as u64),
            },
        );
        let manifest = UpdateManifest {
            version: "0.4.2".into(),
            notes: "Test update".into(),
            pub_date: "2026-12-23T00:00:00Z".into(),
            draft: false,
            prerelease: false,
            platforms: platforms.clone(),
        };

        // Positive path
        let check = evaluate_manifest("0.4.1", "linux-x86_64", &manifest, false).unwrap();
        assert!(check.update_available);
        let tmp = TempDir::new().unwrap();
        let target = tmp.path().join("ProjectNox.AppImage");
        std::fs::write(&target, b"OLD_V041").unwrap();
        apply_verified_update_atomic(&target, payload, check.asset.as_ref().unwrap(), &pub_b64).unwrap();
        assert_eq!(std::fs::read(&target).unwrap(), payload);

        // Negative 1: Wrong signature
        let bad_sig_asset = UpdatePlatformAsset { signature: B64.encode([0u8; 64]), ..check.asset.clone().unwrap() };
        assert!(verify_update_bytes(payload, &bad_sig_asset, &pub_b64).is_err());

        // Negative 2: Wrong SHA-256
        let bad_sha_asset = UpdatePlatformAsset { sha256: "0".repeat(64), ..check.asset.clone().unwrap() };
        assert!(verify_update_bytes(payload, &bad_sha_asset, &pub_b64).is_err());

        // Negative 3: Truncated download
        assert!(verify_update_bytes(&payload[..5], check.asset.as_ref().unwrap(), &pub_b64).is_err());

        // Negative 4: Downgrade blocked
        let down = UpdateManifest { version: "0.4.0".into(), ..manifest.clone() };
        assert!(!evaluate_manifest("0.4.1", "linux-x86_64", &down, false).unwrap().update_available);

        // Negative 5: Wrong target / Android-only release
        assert!(!evaluate_manifest("0.4.1", "windows-x86_64", &manifest, false).unwrap().update_available);
    }

    #[tokio::test]
    async fn auto_update_http_loopback_full_negative_matrix() {
        use tokio::io::{AsyncReadExt, AsyncWriteExt};
        use tokio::net::TcpListener;

        let sk = SigningKey::generate(&mut OsRng);
        let pub_b64 = B64.encode(sk.verifying_key().to_bytes());
        let payload = b"REAL_HTTP_APPIMAGE_V042_PAYLOAD";
        let sha = hex::encode(Sha256::digest(payload));
        let sig = B64.encode(sk.sign(sha.as_bytes()).to_bytes());

        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        let base = format!("http://127.0.0.1:{port}");

        let ok_manifest = serde_json::json!({
            "version": "0.4.2",
            "notes": "Loopback E2E",
            "pub_date": "2026-12-23T00:00:00Z",
            "draft": false,
            "prerelease": false,
            "platforms": {
                "linux-x86_64": {
                    "url": format!("{base}/bin_ok"),
                    "signature": sig,
                    "sha256": sha,
                    "size_bytes": payload.len()
                }
            }
        }).to_string();

        let bad_sha_manifest = serde_json::json!({
            "version": "0.4.2",
            "platforms": {
                "linux-x86_64": {
                    "url": format!("{base}/bin_ok"),
                    "signature": sig,
                    "sha256": "0".repeat(64),
                    "size_bytes": payload.len()
                }
            }
        }).to_string();

        let bad_sig_manifest = serde_json::json!({
            "version": "0.4.2",
            "platforms": {
                "linux-x86_64": {
                    "url": format!("{base}/bin_ok"),
                    "signature": B64.encode([7u8; 64]),
                    "sha256": sha,
                    "size_bytes": payload.len()
                }
            }
        }).to_string();

        let trunc_manifest = serde_json::json!({
            "version": "0.4.2",
            "platforms": {
                "linux-x86_64": {
                    "url": format!("{base}/bin_trunc"),
                    "signature": sig,
                    "sha256": sha,
                    "size_bytes": payload.len()
                }
            }
        }).to_string();

        let downgrade_manifest = serde_json::json!({
            "version": "0.4.0",
            "platforms": {
                "linux-x86_64": {
                    "url": format!("{base}/bin_ok"),
                    "signature": sig,
                    "sha256": sha,
                    "size_bytes": payload.len()
                }
            }
        }).to_string();

        let server = tokio::spawn(async move {
            for _ in 0..16 {
                let Ok((mut sock, _)) = listener.accept().await else { break; };
                let mut buf = [0u8; 2048];
                let n = sock.read(&mut buf).await.unwrap_or(0);
                let req = String::from_utf8_lossy(&buf[..n]);
                let path = req.split_whitespace().nth(1).unwrap_or("/");
                let (status, body): (&str, Vec<u8>) = match path {
                    "/404" => ("404 Not Found", b"not found".to_vec()),
                    "/invalid_json" => ("200 OK", b"{broken".to_vec()),
                    "/ok" => ("200 OK", ok_manifest.as_bytes().to_vec()),
                    "/bad_sha" => ("200 OK", bad_sha_manifest.as_bytes().to_vec()),
                    "/bad_sig" => ("200 OK", bad_sig_manifest.as_bytes().to_vec()),
                    "/trunc" => ("200 OK", trunc_manifest.as_bytes().to_vec()),
                    "/downgrade" => ("200 OK", downgrade_manifest.as_bytes().to_vec()),
                    "/bin_ok" => ("200 OK", payload.to_vec()),
                    "/bin_trunc" => ("200 OK", payload[..7].to_vec()),
                    _ => ("404 Not Found", b"unknown".to_vec()),
                };
                let hdr = format!("HTTP/1.1 {status}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len());
                let _ = sock.write_all(hdr.as_bytes()).await;
                let _ = sock.write_all(&body).await;
            }
        });

        let client = reqwest::Client::new();
        let tmp = TempDir::new().unwrap();
        let target = tmp.path().join("Project-Nox.AppImage");
        std::fs::write(&target, b"ORIGINAL_041").unwrap();

        // 1. HTTP 404
        let r404 = client.get(format!("{base}/404")).send().await.unwrap();
        assert_eq!(r404.status().as_u16(), 404);
        println!("CASE_HTTP_404=REJECTED");

        // 2. Invalid JSON
        let rinv = client.get(format!("{base}/invalid_json")).send().await.unwrap();
        assert!(rinv.json::<UpdateManifest>().await.is_err());
        println!("CASE_INVALID_JSON=REJECTED");

        // 3. Downgrade 0.4.1 -> 0.4.0
        let rdow: UpdateManifest = client.get(format!("{base}/downgrade")).send().await.unwrap().json().await.unwrap();
        assert!(!evaluate_manifest("0.4.1", "linux-x86_64", &rdow, false).unwrap().update_available);
        println!("CASE_DOWNGRADE=REJECTED");

        // 4. Bad SHA-256 (file untouched)
        let rsha: UpdateManifest = client.get(format!("{base}/bad_sha")).send().await.unwrap().json().await.unwrap();
        let asha = evaluate_manifest("0.4.1", "linux-x86_64", &rsha, false).unwrap().asset.unwrap();
        let bsha = client.get(&asha.url).send().await.unwrap().bytes().await.unwrap();
        assert!(apply_verified_update_atomic(&target, &bsha, &asha, &pub_b64).is_err());
        assert_eq!(std::fs::read(&target).unwrap(), b"ORIGINAL_041");
        println!("CASE_BAD_SHA256=REJECTED_ORIGINAL_INTACT");

        // 5. Bad Ed25519 signature (file untouched)
        let rsig: UpdateManifest = client.get(format!("{base}/bad_sig")).send().await.unwrap().json().await.unwrap();
        let asig = evaluate_manifest("0.4.1", "linux-x86_64", &rsig, false).unwrap().asset.unwrap();
        let bsig = client.get(&asig.url).send().await.unwrap().bytes().await.unwrap();
        assert!(apply_verified_update_atomic(&target, &bsig, &asig, &pub_b64).is_err());
        assert_eq!(std::fs::read(&target).unwrap(), b"ORIGINAL_041");
        println!("CASE_BAD_ED25519_SIG=REJECTED_ORIGINAL_INTACT");

        // 6. Truncated download (file untouched)
        let rtrn: UpdateManifest = client.get(format!("{base}/trunc")).send().await.unwrap().json().await.unwrap();
        let atrn = evaluate_manifest("0.4.1", "linux-x86_64", &rtrn, false).unwrap().asset.unwrap();
        let btrn = client.get(&atrn.url).send().await.unwrap().bytes().await.unwrap();
        assert!(apply_verified_update_atomic(&target, &btrn, &atrn, &pub_b64).is_err());
        assert_eq!(std::fs::read(&target).unwrap(), b"ORIGINAL_041");
        println!("CASE_TRUNCATED_DOWNLOAD=REJECTED_ORIGINAL_INTACT");

        // 7. Positive full HTTP download + verify + atomic swap + .bak kept
        let rok: UpdateManifest = client.get(format!("{base}/ok")).send().await.unwrap().json().await.unwrap();
        let aok = evaluate_manifest("0.4.1", "linux-x86_64", &rok, false).unwrap().asset.unwrap();
        let bok = client.get(&aok.url).send().await.unwrap().bytes().await.unwrap();
        let applied_sha = apply_verified_update_atomic(&target, &bok, &aok, &pub_b64).unwrap();
        assert_eq!(applied_sha, sha);
        assert_eq!(std::fs::read(&target).unwrap(), payload);
        assert_eq!(std::fs::read(target.with_extension("update.bak")).unwrap(), b"ORIGINAL_041");
        println!("CASE_VALID_SWAP=APPLIED_WITH_BACKUP_INTACT");

        server.abort();
    }
}
