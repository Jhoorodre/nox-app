use crate::crypto::{CipherChannel, DeviceIdentity, PairingCode};
use crate::engine::{apply_delta_batch, evaluate_bilateral_decision, safe_join_media_path, BilateralResolution, DeltaPayloadData};
use crate::protocol::{
    read_frame, write_frame, EncryptedEnvelope, FirstSyncDecision, PlainHandshakeMsg,
    SyncError, SyncPayload, MEDIA_CHUNK_BYTES, PROTOCOL_VERSION,
};
use crate::spake2_p256::Spake2P256Side;
use crate::store::{SyncStore, TrustedPeer};
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use hkdf::Hkdf;
use rand::rngs::OsRng;
use rand::RngCore;
use sha2::{Digest, Sha256};
use std::io::SeekFrom;
use std::path::Path;
use tokio::io::{AsyncReadExt, AsyncSeekExt, AsyncWriteExt};
use tokio::net::TcpStream;

async fn send_encrypted(
    stream: &mut TcpStream,
    channel: &mut CipherChannel,
    payload: &SyncPayload,
) -> Result<(), SyncError> {
    let pt = serde_json::to_vec(payload)?;
    let env = channel.encrypt(&pt)?;
    let frame = serde_json::to_vec(&env)?;
    write_frame(stream, &frame).await
}

async fn recv_encrypted(
    stream: &mut TcpStream,
    channel: &mut CipherChannel,
) -> Result<SyncPayload, SyncError> {
    let raw = read_frame(stream).await?;
    let env: EncryptedEnvelope = serde_json::from_slice(&raw)?;
    let pt = channel.decrypt(&env)?;
    let payload: SyncPayload = serde_json::from_slice(&pt)?;
    Ok(payload)
}

/// Initiator side of SPAKE2 + Ed25519 authenticated pairing over TCP.
pub async fn pair_as_initiator(
    stream: &mut TcpStream,
    identity: &DeviceIdentity,
    display_name: &str,
    platform: &str,
    store: &SyncStore,
    pairing_code: &str,
    peer_addr: &str,
    peer_port: u16,
    now_ms: i64,
) -> Result<(TrustedPeer, CipherChannel), SyncError> {
    // Use temporary responder id placeholder in start_a? SPAKE2 binds both IDs identically,
    // so both sides bind the canonical role strings "nox-initiator" and "nox-responder"
    // and then authenticate actual Ed25519 device IDs inside the encrypted transcript!
    let spake = Spake2P256Side::start_initiator(pairing_code, "nox-initiator", "nox-responder")?;
    let start_msg = PlainHandshakeMsg::PairStart {
        protocol_version: PROTOCOL_VERSION,
        sender_device_id: identity.device_id.clone(),
        sender_display_name: display_name.to_string(),
        sender_platform: platform.to_string(),
        spake_msg_b64: B64.encode(&spake.outbound_msg),
    };
    write_frame(stream, &serde_json::to_vec(&start_msg)?).await?;

    let reply_raw = read_frame(stream).await?;
    let reply: PlainHandshakeMsg = serde_json::from_slice(&reply_raw)?;
    let (resp_id, resp_name, resp_plat, resp_spake_b64) = match reply {
        PlainHandshakeMsg::PairReply {
            protocol_version,
            responder_device_id,
            responder_display_name,
            responder_platform,
            spake_msg_b64,
        } => {
            if protocol_version != PROTOCOL_VERSION {
                return Err(SyncError::Protocol(format!("Unsupported protocol version {protocol_version}")));
            }
            (responder_device_id, responder_display_name, responder_platform, spake_msg_b64)
        }
        PlainHandshakeMsg::Error { message, .. } => {
            return Err(SyncError::Protocol(message));
        }
        _ => return Err(SyncError::Protocol("Unexpected handshake reply".into())),
    };

    let resp_spake = B64
        .decode(resp_spake_b64)
        .map_err(|e| SyncError::Crypto(format!("Invalid responder SPAKE b64: {e}")))?;
    let mut transcript = Vec::new();
    transcript.extend_from_slice(&spake.outbound_msg);
    transcript.extend_from_slice(&resp_spake);
    let root_key = spake.finish(&resp_spake)?;
    let mut channel = CipherChannel::from_root_key(root_key, true, &transcript)?;

    // Send encrypted Ed25519 identity proof bound to transcript hash
    let sig = identity.sign_bytes(&channel.transcript_hash);
    send_encrypted(
        stream,
        &mut channel,
        &SyncPayload::IdentityProof {
            device_id: identity.device_id.clone(),
            display_name: display_name.to_string(),
            platform: platform.to_string(),
            ed25519_pubkey_b64: identity.public_key_b64(),
            signature_b64: sig,
        },
    )
    .await?;

    let peer_proof = recv_encrypted(stream, &mut channel).await?;
    let (p_id, p_name, p_plat, p_pub, p_sig) = match peer_proof {
        SyncPayload::IdentityProof {
            device_id,
            display_name,
            platform,
            ed25519_pubkey_b64,
            signature_b64,
        } => (device_id, display_name, platform, ed25519_pubkey_b64, signature_b64),
        _ => return Err(SyncError::Protocol("Expected peer IdentityProof".into())),
    };
    if p_id != resp_id {
        return Err(SyncError::Protocol("Peer device_id mismatch".into()));
    }
    DeviceIdentity::verify_bytes(&p_pub, &channel.transcript_hash, &p_sig)?;

    let trusted = TrustedPeer {
        device_id: p_id,
        display_name: if p_name.is_empty() { resp_name } else { p_name },
        platform: if p_plat.is_empty() { resp_plat } else { p_plat },
        ed25519_pubkey_b64: p_pub,
        last_host: peer_addr.to_string(),
        last_port: peer_port,
        first_sync_done: false,
        revoked: false,
        last_seen_ms: now_ms,
    };
    store.upsert_trusted_peer(&trusted)?;
    store.clear_pairing_failures(peer_addr)?;
    Ok((trusted, channel))
}

/// Responder side of SPAKE2 + Ed25519 authenticated pairing over TCP (reads first frame).
pub async fn pair_as_responder(
    stream: &mut TcpStream,
    identity: &DeviceIdentity,
    display_name: &str,
    platform: &str,
    store: &SyncStore,
    active_code: &PairingCode,
    peer_addr: &str,
    peer_port: u16,
    now_ms: i64,
) -> Result<(TrustedPeer, CipherChannel), SyncError> {
    let start_raw = read_frame(stream).await?;
    let start: PlainHandshakeMsg = serde_json::from_slice(&start_raw)?;
    pair_as_responder_with_start(
        stream,
        identity,
        display_name,
        platform,
        store,
        active_code,
        peer_addr,
        peer_port,
        now_ms,
        start,
    )
    .await
}

/// Responder side of SPAKE2 + Ed25519 authenticated pairing given an already-peeked `PairStart`.
#[allow(clippy::too_many_arguments)]
pub async fn pair_as_responder_with_start(
    stream: &mut TcpStream,
    identity: &DeviceIdentity,
    display_name: &str,
    platform: &str,
    store: &SyncStore,
    active_code: &PairingCode,
    peer_addr: &str,
    peer_port: u16,
    now_ms: i64,
    start: PlainHandshakeMsg,
) -> Result<(TrustedPeer, CipherChannel), SyncError> {
    store.check_pairing_rate_limit(peer_addr, now_ms)?;
    if active_code.is_expired(now_ms) {
        let _ = write_frame(
            stream,
            &serde_json::to_vec(&PlainHandshakeMsg::Error {
                code: "expired".into(),
                message: "Pairing code expired".into(),
            })?,
        )
        .await;
        return Err(SyncError::PairingExpired);
    }

    let (init_id, init_name, init_plat, init_spake_b64) = match start {
        PlainHandshakeMsg::PairStart {
            protocol_version,
            sender_device_id,
            sender_display_name,
            sender_platform,
            spake_msg_b64,
        } => {
            if protocol_version != PROTOCOL_VERSION {
                return Err(SyncError::Protocol(format!("Unsupported protocol version {protocol_version}")));
            }
            (sender_device_id, sender_display_name, sender_platform, spake_msg_b64)
        }
        _ => return Err(SyncError::Protocol("Expected PairStart".into())),
    };

    let init_spake = B64
        .decode(init_spake_b64)
        .map_err(|e| SyncError::Crypto(format!("Invalid initiator SPAKE b64: {e}")))?;
    let spake = Spake2P256Side::start_responder(&active_code.normalized(), "nox-initiator", "nox-responder")?;
    let reply = PlainHandshakeMsg::PairReply {
        protocol_version: PROTOCOL_VERSION,
        responder_device_id: identity.device_id.clone(),
        responder_display_name: display_name.to_string(),
        responder_platform: platform.to_string(),
        spake_msg_b64: B64.encode(&spake.outbound_msg),
    };
    write_frame(stream, &serde_json::to_vec(&reply)?).await?;

    let mut transcript = Vec::new();
    transcript.extend_from_slice(&init_spake);
    transcript.extend_from_slice(&spake.outbound_msg);
    let root_key = spake.finish(&init_spake)?;
    let mut channel = CipherChannel::from_root_key(root_key, false, &transcript)?;

    let init_proof = match recv_encrypted(stream, &mut channel).await {
        Ok(p) => p,
        Err(e) => {
            store.record_pairing_failure(peer_addr, now_ms)?;
            let _ = write_frame(
                stream,
                &serde_json::to_vec(&PlainHandshakeMsg::Error {
                    code: "invalid_code".into(),
                    message: "Código de pareamento inválido ou já renovado. Confira o código de 6 caracteres exibido no computador.".into(),
                })?,
            )
            .await;
            return Err(e);
        }
    };
    let (p_id, p_name, p_plat, p_pub, p_sig) = match init_proof {
        SyncPayload::IdentityProof {
            device_id,
            display_name,
            platform,
            ed25519_pubkey_b64,
            signature_b64,
        } => (device_id, display_name, platform, ed25519_pubkey_b64, signature_b64),
        _ => {
            store.record_pairing_failure(peer_addr, now_ms)?;
            return Err(SyncError::Protocol("Expected initiator IdentityProof".into()));
        }
    };
    if p_id != init_id {
        store.record_pairing_failure(peer_addr, now_ms)?;
        return Err(SyncError::Protocol("Peer device_id mismatch".into()));
    }
    DeviceIdentity::verify_bytes(&p_pub, &channel.transcript_hash, &p_sig)?;

    let sig = identity.sign_bytes(&channel.transcript_hash);
    send_encrypted(
        stream,
        &mut channel,
        &SyncPayload::IdentityProof {
            device_id: identity.device_id.clone(),
            display_name: display_name.to_string(),
            platform: platform.to_string(),
            ed25519_pubkey_b64: identity.public_key_b64(),
            signature_b64: sig,
        },
    )
    .await?;

    let trusted = TrustedPeer {
        device_id: p_id,
        display_name: if p_name.is_empty() { init_name } else { p_name },
        platform: if p_plat.is_empty() { init_plat } else { p_plat },
        ed25519_pubkey_b64: p_pub,
        last_host: peer_addr.to_string(),
        last_port: peer_port,
        first_sync_done: false,
        revoked: false,
        last_seen_ms: now_ms,
    };
    store.upsert_trusted_peer(&trusted)?;
    store.clear_pairing_failures(peer_addr)?;
    Ok((trusted, channel))
}

/// Bilateral First Sync coordination over an encrypted channel.
/// Returns `Ok(effective_choice)` only when both peers explicitly agree.
/// Returns `Err(SyncError::DivergentChoices)` with zero destructive writes on mismatch.
pub async fn negotiate_first_sync(
    stream: &mut TcpStream,
    channel: &mut CipherChannel,
    store: &SyncStore,
    local_decision: &FirstSyncDecision,
) -> Result<crate::protocol::FirstSyncChoice, SyncError> {
    send_encrypted(
        stream,
        channel,
        &SyncPayload::FirstSyncDecision {
            decision: local_decision.clone(),
        },
    )
    .await?;
    let remote = match recv_encrypted(stream, channel).await? {
        SyncPayload::FirstSyncDecision { decision } => decision,
        _ => return Err(SyncError::Protocol("Expected FirstSyncDecision".into())),
    };
    match evaluate_bilateral_decision(local_decision, &remote)? {
        BilateralResolution::Converged(choice) => {
            store.record_decision_audit(local_decision, Some(choice))?;
            Ok(choice)
        }
        BilateralResolution::BlockedDivergence { peer_a_choice, peer_b_choice } => {
            store.record_decision_audit(local_decision, None)?;
            let _ = send_encrypted(
                stream,
                channel,
                &SyncPayload::FirstSyncBlocked {
                    session_id: local_decision.session_id.clone(),
                    peer_a_choice,
                    peer_b_choice,
                    message: "Bilateral First Sync choices diverged; sync aborted safely.".into(),
                },
            )
            .await;
            Err(SyncError::DivergentChoices)
        }
    }
}

/// Initiator side of resumed encrypted session for an already-paired peer (no pairing code needed).
pub async fn resume_as_initiator(
    stream: &mut TcpStream,
    identity: &DeviceIdentity,
    store: &SyncStore,
    peer_device_id: &str,
) -> Result<(TrustedPeer, CipherChannel), SyncError> {
    let peer = store
        .get_trusted_peer(peer_device_id)?
        .ok_or_else(|| SyncError::Protocol(format!("Unknown peer {peer_device_id}")))?;
    if peer.revoked {
        return Err(SyncError::PeerRevoked);
    }
    let mut client_nonce = [0u8; 32];
    OsRng.fill_bytes(&mut client_nonce);
    let sig_c = identity.sign_bytes(&client_nonce);
    let msg = PlainHandshakeMsg::ResumeStart {
        protocol_version: PROTOCOL_VERSION,
        sender_device_id: identity.device_id.clone(),
        client_nonce_b64: B64.encode(client_nonce),
        signature_b64: sig_c,
    };
    write_frame(stream, &serde_json::to_vec(&msg)?).await?;

    let reply_raw = read_frame(stream).await?;
    let reply: PlainHandshakeMsg = serde_json::from_slice(&reply_raw)?;
    let (resp_id, server_nonce_b64, sig_s) = match reply {
        PlainHandshakeMsg::ResumeReply {
            protocol_version,
            responder_device_id,
            server_nonce_b64,
            signature_b64,
        } => {
            if protocol_version != PROTOCOL_VERSION {
                return Err(SyncError::Protocol(format!("Unsupported protocol version {protocol_version}")));
            }
            (responder_device_id, server_nonce_b64, signature_b64)
        }
        PlainHandshakeMsg::Error { message, .. } => return Err(SyncError::Protocol(message)),
        _ => return Err(SyncError::Protocol("Expected ResumeReply".into())),
    };
    if resp_id != peer.device_id {
        return Err(SyncError::Protocol("Resume responder device_id mismatch".into()));
    }
    let server_nonce = B64
        .decode(server_nonce_b64)
        .map_err(|e| SyncError::Crypto(format!("Invalid server nonce: {e}")))?;
    let mut verify_buf = Vec::with_capacity(client_nonce.len() + server_nonce.len());
    verify_buf.extend_from_slice(&client_nonce);
    verify_buf.extend_from_slice(&server_nonce);
    DeviceIdentity::verify_bytes(&peer.ed25519_pubkey_b64, &verify_buf, &sig_s)?;

    let mut ikm = Vec::with_capacity(verify_buf.len() + 64);
    ikm.extend_from_slice(&verify_buf);
    ikm.extend_from_slice(&B64.decode(&peer.ed25519_pubkey_b64).unwrap_or_default());
    ikm.extend_from_slice(&identity.verifying_key().to_bytes());
    let hk = Hkdf::<Sha256>::new(Some(b"nox-sync-resume-v1"), &ikm);
    let mut root_key = [0u8; 32];
    hk.expand(b"session-root", &mut root_key)
        .map_err(|_| SyncError::Crypto("HKDF expand failed".into()))?;
    let chan = CipherChannel::from_root_key(root_key, true, &verify_buf)?;
    Ok((peer, chan))
}

/// Responder side of resumed encrypted session for an already-paired peer.
pub async fn resume_as_responder(
    stream: &mut TcpStream,
    identity: &DeviceIdentity,
    store: &SyncStore,
    start: PlainHandshakeMsg,
) -> Result<(TrustedPeer, CipherChannel), SyncError> {
    let (sender_id, client_nonce_b64, sig_c) = match start {
        PlainHandshakeMsg::ResumeStart {
            protocol_version,
            sender_device_id,
            client_nonce_b64,
            signature_b64,
        } => {
            if protocol_version != PROTOCOL_VERSION {
                return Err(SyncError::Protocol(format!("Unsupported protocol version {protocol_version}")));
            }
            (sender_device_id, client_nonce_b64, signature_b64)
        }
        _ => return Err(SyncError::Protocol("Expected ResumeStart".into())),
    };
    let peer = store
        .get_trusted_peer(&sender_id)?
        .ok_or_else(|| SyncError::Protocol("Unknown peer on resume".into()))?;
    if peer.revoked {
        return Err(SyncError::PeerRevoked);
    }
    let client_nonce = B64
        .decode(client_nonce_b64)
        .map_err(|e| SyncError::Crypto(format!("Invalid client nonce: {e}")))?;
    DeviceIdentity::verify_bytes(&peer.ed25519_pubkey_b64, &client_nonce, &sig_c)?;

    let mut server_nonce = [0u8; 32];
    OsRng.fill_bytes(&mut server_nonce);
    let mut verify_buf = Vec::with_capacity(client_nonce.len() + server_nonce.len());
    verify_buf.extend_from_slice(&client_nonce);
    verify_buf.extend_from_slice(&server_nonce);
    let sig_s = identity.sign_bytes(&verify_buf);
    let reply = PlainHandshakeMsg::ResumeReply {
        protocol_version: PROTOCOL_VERSION,
        responder_device_id: identity.device_id.clone(),
        server_nonce_b64: B64.encode(server_nonce),
        signature_b64: sig_s,
    };
    write_frame(stream, &serde_json::to_vec(&reply)?).await?;

    let mut ikm = Vec::with_capacity(verify_buf.len() + 64);
    ikm.extend_from_slice(&verify_buf);
    ikm.extend_from_slice(&identity.verifying_key().to_bytes());
    ikm.extend_from_slice(&B64.decode(&peer.ed25519_pubkey_b64).unwrap_or_default());
    let hk = Hkdf::<Sha256>::new(Some(b"nox-sync-resume-v1"), &ikm);
    let mut root_key = [0u8; 32];
    hk.expand(b"session-root", &mut root_key)
        .map_err(|_| SyncError::Crypto("HKDF expand failed".into()))?;
    let chan = CipherChannel::from_root_key(root_key, false, &verify_buf)?;
    Ok((peer, chan))
}

/// Sends a full incremental delta batch and waits for ACK.
pub async fn send_delta_batch(
    stream: &mut TcpStream,
    channel: &mut CipherChannel,
    batch_id: &str,
    sender_device_id: &str,
    lamport: u64,
    data: DeltaPayloadData,
    is_final: bool,
) -> Result<u64, SyncError> {
    send_encrypted(
        stream,
        channel,
        &SyncPayload::DeltaBatch {
            batch_id: batch_id.to_string(),
            sender_device_id: sender_device_id.to_string(),
            lamport,
            works: data.works,
            categories: data.categories,
            progress: data.progress,
            history: data.history,
            xp_events: data.xp_events,
            repos: data.repos,
            extensions: data.extensions,
            prefs: data.prefs,
            selection: data.selection,
            profile: data.profile,
            source_prefs: data.source_prefs,
            work_trackers: data.work_trackers,
            is_final,
        },
    )
    .await?;
    match recv_encrypted(stream, channel).await? {
        SyncPayload::DeltaAck { applied_count, .. } => Ok(applied_count),
        _ => Err(SyncError::Protocol("Expected DeltaAck".into())),
    }
}

/// Receives one delta batch, applies it idempotently, and sends ACK.
pub async fn recv_and_apply_delta_batch(
    stream: &mut TcpStream,
    channel: &mut CipherChannel,
    store: &SyncStore,
) -> Result<(String, u64, bool, DeltaPayloadData), SyncError> {
    match recv_encrypted(stream, channel).await? {
        SyncPayload::DeltaBatch {
            batch_id,
            lamport,
            works,
            categories,
            progress,
            history,
            xp_events,
            repos,
            extensions,
            prefs,
            selection,
            profile,
            source_prefs,
            work_trackers,
            is_final,
            ..
        } => {
            let data = DeltaPayloadData {
                works,
                categories,
                progress,
                history,
                xp_events,
                repos,
                extensions,
                prefs,
                selection,
                profile,
                source_prefs,
                work_trackers,
            };
            let (applied, new_lamport) = apply_delta_batch(store, lamport, &data)?;
            send_encrypted(
                stream,
                channel,
                &SyncPayload::DeltaAck {
                    batch_id: batch_id.clone(),
                    applied_count: applied,
                    new_lamport,
                },
            )
            .await?;
            Ok((batch_id, applied, is_final, data))
        }
        _ => Err(SyncError::Protocol("Expected DeltaBatch".into())),
    }
}

/// Resumable chunked media sender (reads from `offset` requested by peer).
pub async fn send_media_resumable(
    stream: &mut TcpStream,
    channel: &mut CipherChannel,
    transfer_id: &str,
    relative_path: &str,
    local_file: &Path,
) -> Result<(), SyncError> {
    let bytes = tokio::fs::read(local_file).await?;
    let total_size = bytes.len() as u64;
    let sha256_hex = hex::encode(Sha256::digest(&bytes));
    send_encrypted(
        stream,
        channel,
        &SyncPayload::MediaManifest {
            transfer_id: transfer_id.to_string(),
            relative_path: relative_path.to_string(),
            total_size,
            sha256_hex,
        },
    )
    .await?;

    let mut offset = match recv_encrypted(stream, channel).await? {
        SyncPayload::MediaResumeRequest { offset, .. } => offset.min(total_size),
        _ => return Err(SyncError::Protocol("Expected MediaResumeRequest".into())),
    };

    while offset < total_size || total_size == 0 {
        let start = offset as usize;
        let end = (start + MEDIA_CHUNK_BYTES).min(bytes.len());
        let is_last = end >= bytes.len();
        send_encrypted(
            stream,
            channel,
            &SyncPayload::MediaChunk {
                transfer_id: transfer_id.to_string(),
                offset,
                data_b64: B64.encode(&bytes[start..end]),
                is_last,
            },
        )
        .await?;
        offset = end as u64;
        if is_last {
            break;
        }
    }

    match recv_encrypted(stream, channel).await? {
        SyncPayload::MediaComplete { verified_sha256: true, .. } => Ok(()),
        SyncPayload::MediaComplete { verified_sha256: false, .. } => Err(SyncError::ChecksumMismatch),
        _ => Err(SyncError::Protocol("Expected MediaComplete".into())),
    }
}

/// Resumable chunked media receiver enforcing safe path joining + SHA-256 verification.
pub async fn recv_media_resumable(
    stream: &mut TcpStream,
    channel: &mut CipherChannel,
    store: &SyncStore,
    media_root: &Path,
) -> Result<std::path::PathBuf, SyncError> {
    let (transfer_id, relative_path, total_size, sha256_hex) = match recv_encrypted(stream, channel).await {
        Ok(SyncPayload::MediaManifest {
            transfer_id,
            relative_path,
            total_size,
            sha256_hex,
        }) => (transfer_id, relative_path, total_size, sha256_hex),
        Ok(_) => return Err(SyncError::Protocol("Expected MediaManifest".into())),
        Err(SyncError::Io(e)) if e.kind() == std::io::ErrorKind::UnexpectedEof => {
            return Err(SyncError::Io(e));
        }
        Err(e) => return Err(e),
    };
    let target = safe_join_media_path(media_root, &relative_path)?;
    if total_size > 16 * 1024 * 1024 {
        return Err(SyncError::Protocol("Media asset exceeds 16 MiB safety limit".into()));
    }
    if let Some(parent) = target.parent() {
        tokio::fs::create_dir_all(parent).await?;
    }
    // ADENDO 02 §03.1: Content deduplication — skip transfer if identical SHA-256 already exists on disk.
    if target.is_file() {
        if let Ok(existing_bytes) = tokio::fs::read(&target).await {
            if existing_bytes.len() as u64 == total_size {
                let got_hex = hex::encode(Sha256::digest(&existing_bytes));
                if got_hex.eq_ignore_ascii_case(&sha256_hex) {
                    send_encrypted(
                        stream,
                        channel,
                        &SyncPayload::MediaResumeRequest {
                            transfer_id: transfer_id.clone(),
                            offset: total_size,
                        },
                    )
                    .await?;
                    send_encrypted(
                        stream,
                        channel,
                        &SyncPayload::MediaComplete {
                            transfer_id,
                            verified_sha256: true,
                        },
                    )
                    .await?;
                    return Ok(target);
                }
            }
        }
    }
    let part_path = target.with_extension("noxpart");
    let existing_len = tokio::fs::metadata(&part_path).await.map(|m| m.len()).unwrap_or(0);
    let resume_offset = existing_len.min(store.media_received_offset(&transfer_id)?.max(existing_len)).min(total_size);

    send_encrypted(
        stream,
        channel,
        &SyncPayload::MediaResumeRequest {
            transfer_id: transfer_id.clone(),
            offset: resume_offset,
        },
    )
    .await?;

    let mut file = tokio::fs::OpenOptions::new()
        .create(true)
        .write(true)
        .open(&part_path)
        .await?;
    file.seek(SeekFrom::Start(resume_offset)).await?;
    let mut written = resume_offset;

    loop {
        match recv_encrypted(stream, channel).await {
            Ok(SyncPayload::MediaChunk { data_b64, is_last, .. }) => {
                let chunk = B64
                    .decode(data_b64)
                    .map_err(|e| SyncError::Protocol(format!("Bad chunk b64: {e}")))?;
                file.write_all(&chunk).await?;
                written += chunk.len() as u64;
                store.record_media_progress(&transfer_id, &relative_path, total_size, written, &sha256_hex, false)?;
                if is_last {
                    break;
                }
            }
            Ok(_) => {
                let _ = file.flush().await;
                return Err(SyncError::Protocol("Expected MediaChunk".into()));
            }
            Err(e) => {
                let _ = file.flush().await;
                return Err(e);
            }
        }
    }
    file.flush().await?;
    drop(file);

    // Verify full file SHA-256 before atomic rename into final destination.
    let mut f = tokio::fs::File::open(&part_path).await?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = f.read(&mut buf).await?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    let got_sha = hex::encode(hasher.finalize());
    let ok = got_sha.eq_ignore_ascii_case(&sha256_hex);
    send_encrypted(
        stream,
        channel,
        &SyncPayload::MediaComplete {
            transfer_id: transfer_id.clone(),
            verified_sha256: ok,
        },
    )
    .await?;
    if !ok {
        return Err(SyncError::ChecksumMismatch);
    }
    tokio::fs::rename(&part_path, &target).await?;
    store.record_media_progress(&transfer_id, &relative_path, total_size, written, &sha256_hex, true)?;
    Ok(target)
}
