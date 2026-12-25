package eu.kanade.tachiyomi.data.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

data class DiscoveredLanPeer(
    val deviceId: String,
    val displayName: String,
    val platform: String,
    val host: String,
    val port: Int,
)

sealed interface BilateralSyncOutcome {
    data class Converged(val effectiveChoice: FirstSyncChoice) : BilateralSyncOutcome
    data class BlockedDivergence(val localChoice: FirstSyncChoice, val remoteChoice: FirstSyncChoice, val message: String) : BilateralSyncOutcome
}

/**
 * Wire-compatible Nox Sync TCP client matching Rust `nox-core-sync/src/server.rs`.
 * Supports NSD/mDNS discovery, manual IP:port fallback, QR payload, RFC 9382 SPAKE2-P256
 * pairing, Ed25519 identity proof, ChaCha20-Poly1305 encrypted transport, bilateral
 * First Sync divergence lock, and idempotent delta exchange.
 */
class NoxSyncClient(
    private val identity: NoxSyncCrypto.DeviceIdentity,
    private val displayName: String,
    private val platform: String = "android",
) {

    class ConnectedSession(
        val socket: Socket,
        val input: DataInputStream,
        val output: DataOutputStream,
        val channel: NoxSyncCrypto.CipherChannel,
        val peer: TrustedSyncPeer,
    ) : AutoCloseable {
        override fun close() {
            runCatching { socket.close() }
        }
    }

    fun pairAndConnect(
        host: String,
        port: Int,
        pairingCode: String,
        timeoutMs: Int = 10_000,
    ): ConnectedSession {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), timeoutMs)
        sock.soTimeout = 20_000
        val input = DataInputStream(sock.getInputStream())
        val output = DataOutputStream(sock.getOutputStream())

        try {
            val spake = NoxSyncCrypto.Spake2P256Side.startInitiator(pairingCode, "nox-initiator", "nox-responder")
            val start = PairStartMsg(
                senderDeviceId = identity.deviceId,
                senderDisplayName = displayName,
                senderPlatform = platform,
                spakeMsgB64 = NoxSyncCrypto.b64Encode(spake.outboundMsg),
            )
            NoxSyncFraming.writeFrame(output, noxSyncJson.encodeToString(start).toByteArray(StandardCharsets.UTF_8))

            val replyRaw = NoxSyncFraming.readFrame(input).toString(StandardCharsets.UTF_8)
            val replyObj = noxSyncJson.parseToJsonElement(replyRaw).jsonObject
            val replyType = replyObj["type"]?.jsonPrimitive?.content.orEmpty()
            if (replyType == "error") {
                val msg = replyObj["message"]?.jsonPrimitive?.content ?: "Pairing error"
                throw IllegalStateException(msg)
            }
            val reply = noxSyncJson.decodeFromString<PairReplyMsg>(replyRaw)
            require(reply.protocolVersion == NOX_SYNC_PROTOCOL_VERSION) {
                "Unsupported Nox Sync protocol version ${reply.protocolVersion}"
            }

            val respSpake = NoxSyncCrypto.b64Decode(reply.spakeMsgB64)
            val transcript = spake.outboundMsg + respSpake
            val rootKey = spake.finish(respSpake)
            val channel = NoxSyncCrypto.CipherChannel.fromRootKey(rootKey, isInitiator = true, transcriptMaterial = transcript)

            // Send Ed25519 identity proof bound to transcript hash
            val proof = IdentityProofPayload(
                deviceId = identity.deviceId,
                displayName = displayName,
                platform = platform,
                ed25519PubkeyB64 = identity.publicKeyB64,
                signatureB64 = identity.signBytes(channel.transcriptHash),
            )
            sendEncrypted(output, channel, noxSyncJson.encodeToString(proof))

            val peerProofRaw = recvEncrypted(input, channel)
            val peerProof = noxSyncJson.decodeFromString<IdentityProofPayload>(peerProofRaw)
            require(peerProof.deviceId == reply.responderDeviceId) { "Peer device_id mismatch" }
            require(
                NoxSyncCrypto.DeviceIdentity.verifyBytes(
                    peerProof.ed25519PubkeyB64,
                    channel.transcriptHash,
                    peerProof.signatureB64,
                ),
            ) { "Peer Ed25519 identity signature verification failed" }

            val trusted = TrustedSyncPeer(
                deviceId = peerProof.deviceId,
                displayName = peerProof.displayName.ifBlank { reply.responderDisplayName },
                platform = peerProof.platform.ifBlank { reply.responderPlatform },
                ed25519PubkeyB64 = peerProof.ed25519PubkeyB64,
                lastHost = host,
                lastPort = port,
            )
            return ConnectedSession(sock, input, output, channel, trusted)
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    fun negotiateFirstSync(
        session: ConnectedSession,
        localDecision: FirstSyncDecisionDto,
    ): BilateralSyncOutcome {
        val payload = FirstSyncDecisionPayload(decision = localDecision)
        sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(payload))

        val remoteRaw = recvEncrypted(session.input, session.channel)
        val remoteObj = noxSyncJson.parseToJsonElement(remoteRaw).jsonObject
        val kind = remoteObj["kind"]?.jsonPrimitive?.content.orEmpty()
        if (kind == "first_sync_blocked") {
            return BilateralSyncOutcome.BlockedDivergence(
                localChoice = localDecision.choice,
                remoteChoice = localDecision.choice,
                message = remoteObj["message"]?.jsonPrimitive?.content ?: "First sync blocked due to divergent choices",
            )
        }
        val remote = noxSyncJson.decodeFromString<FirstSyncDecisionPayload>(remoteRaw).decision
        require(
            remote.sessionId == localDecision.sessionId &&
                remote.peerAId == localDecision.peerAId &&
                remote.peerBId == localDecision.peerBId &&
                remote.revA == localDecision.revA &&
                remote.revB == localDecision.revB &&
                remote.scope == localDecision.scope,
        ) { "First sync session binding mismatch" }

        return if (remote.choice == localDecision.choice) {
            BilateralSyncOutcome.Converged(localDecision.choice)
        } else {
            BilateralSyncOutcome.BlockedDivergence(
                localChoice = localDecision.choice,
                remoteChoice = remote.choice,
                message = "Bilateral First Sync choices diverged (${localDecision.choice} vs ${remote.choice}); aborted safely.",
            )
        }
    }

    fun sendDeltaBatch(session: ConnectedSession, batch: DeltaBatchPayload): Long {
        sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(batch))
        val ackRaw = recvEncrypted(session.input, session.channel)
        val ackObj = noxSyncJson.parseToJsonElement(ackRaw).jsonObject
        require(ackObj["kind"]?.jsonPrimitive?.content == "delta_ack") { "Expected delta_ack, got $ackRaw" }
        return ackObj["applied_count"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
    }

    fun recvDeltaBatchAndAck(session: ConnectedSession): DeltaBatchPayload {
        val raw = recvEncrypted(session.input, session.channel)
        val batch = noxSyncJson.decodeFromString<DeltaBatchPayload>(raw)
        val ack = """{"kind":"delta_ack","batch_id":"${batch.batchId}","applied_count":${batch.works.size + batch.progress.size},"new_lamport":${batch.lamport + 1}}"""
        sendEncrypted(session.output, session.channel, ack)
        return batch
    }

    private fun sendEncrypted(output: DataOutputStream, channel: NoxSyncCrypto.CipherChannel, jsonText: String) {
        val env = channel.encrypt(jsonText.toByteArray(StandardCharsets.UTF_8))
        NoxSyncFraming.writeFrame(output, noxSyncJson.encodeToString(env).toByteArray(StandardCharsets.UTF_8))
    }

    private fun recvEncrypted(input: DataInputStream, channel: NoxSyncCrypto.CipherChannel): String {
        val frame = NoxSyncFraming.readFrame(input).toString(StandardCharsets.UTF_8)
        val env = noxSyncJson.decodeFromString<EncryptedEnvelope>(frame)
        return channel.decrypt(env).toString(StandardCharsets.UTF_8)
    }

    fun resumeAndConnect(
        host: String,
        port: Int,
        peer: TrustedSyncPeer,
        timeoutMs: Int = 10_000,
    ): ConnectedSession {
        require(!peer.revoked) { "Peer is revoked" }
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), timeoutMs)
        sock.soTimeout = 20_000
        val input = DataInputStream(sock.getInputStream())
        val output = DataOutputStream(sock.getOutputStream())
        try {
            val clientNonce = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            val sigC = identity.signBytes(clientNonce)
            val startJson = """{"type":"resume_start","protocol_version":$NOX_SYNC_PROTOCOL_VERSION,"sender_device_id":"${identity.deviceId}","client_nonce_b64":"${NoxSyncCrypto.b64Encode(clientNonce)}","signature_b64":"$sigC"}"""
            NoxSyncFraming.writeFrame(output, startJson.toByteArray(StandardCharsets.UTF_8))

            val replyRaw = NoxSyncFraming.readFrame(input).toString(StandardCharsets.UTF_8)
            val replyObj = noxSyncJson.parseToJsonElement(replyRaw).jsonObject
            val rType = replyObj["type"]?.jsonPrimitive?.content.orEmpty()
            if (rType == "error") {
                throw IllegalStateException(replyObj["message"]?.jsonPrimitive?.content ?: "Resume rejected")
            }
            require(rType == "resume_reply") { "Expected resume_reply, got $rType" }
            val respId = replyObj["responder_device_id"]?.jsonPrimitive?.content.orEmpty()
            require(respId == peer.deviceId) { "Resume responder device_id mismatch" }
            val serverNonce = NoxSyncCrypto.b64Decode(replyObj["server_nonce_b64"]?.jsonPrimitive?.content.orEmpty())
            val sigS = replyObj["signature_b64"]?.jsonPrimitive?.content.orEmpty()
            val verifyBuf = clientNonce + serverNonce
            require(NoxSyncCrypto.DeviceIdentity.verifyBytes(peer.ed25519PubkeyB64, verifyBuf, sigS)) {
                "Resume Ed25519 signature failed"
            }
            val ikm = verifyBuf + NoxSyncCrypto.b64Decode(peer.ed25519PubkeyB64) + NoxSyncCrypto.b64Decode(identity.publicKeyB64)
            val rootKey = NoxSyncCrypto.hkdfSha256(
                salt = "nox-sync-resume-v1".toByteArray(StandardCharsets.UTF_8),
                ikm = ikm,
                info = "session-root".toByteArray(StandardCharsets.UTF_8),
                outLen = 32,
            )
            val channel = NoxSyncCrypto.CipherChannel.fromRootKey(rootKey, isInitiator = true, transcriptMaterial = verifyBuf)
            return ConnectedSession(sock, input, output, channel, peer)
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    fun sendMediaResumable(session: ConnectedSession, transferId: String, relativePath: String, bytes: ByteArray) {
        val shaHex = NoxSyncCrypto.bytesToHex(NoxSyncCrypto.sha256(bytes))
        val manifest = """{"kind":"media_manifest","transfer_id":"$transferId","relative_path":"$relativePath","total_size":${bytes.size},"sha256_hex":"$shaHex"}"""
        sendEncrypted(session.output, session.channel, manifest)
        val reqRaw = recvEncrypted(session.input, session.channel)
        val reqObj = noxSyncJson.parseToJsonElement(reqRaw).jsonObject
        var offset = (reqObj["offset"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L).coerceIn(0L, bytes.size.toLong()).toInt()
        val chunkSize = 256 * 1024
        while (offset < bytes.size || bytes.isEmpty()) {
            val end = (offset + chunkSize).coerceAtMost(bytes.size)
            val slice = if (bytes.isEmpty()) ByteArray(0) else bytes.copyOfRange(offset, end)
            val isLast = end >= bytes.size
            val msg = """{"kind":"media_chunk","transfer_id":"$transferId","offset":$offset,"data_b64":"${NoxSyncCrypto.b64Encode(slice)}","is_last":$isLast}"""
            sendEncrypted(session.output, session.channel, msg)
            offset = end
            if (isLast) break
        }
        val doneRaw = recvEncrypted(session.input, session.channel)
        val doneObj = noxSyncJson.parseToJsonElement(doneRaw).jsonObject
        require(doneObj["verified_sha256"]?.jsonPrimitive?.content == "true") { "Media SHA-256 verification failed" }
    }

    suspend fun pairAndTestAsync(host: String, port: Int, code: String): Result<TrustedSyncPeer> =
        withContext(Dispatchers.IO) {
            runCatching {
                pairAndConnect(host, port, code).use { it.peer }
            }
        }
}

/**
 * Android NSD/mDNS discovery helper for `_projectnox._tcp.` LAN peers.
 */
class NoxSyncNsdDiscovery(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _peers = MutableStateFlow<List<DiscoveredLanPeer>>(emptyList())
    val peers: StateFlow<List<DiscoveredLanPeer>> = _peers.asStateFlow()
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        val mgr = nsd ?: return
        stop()
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                runCatching {
                    mgr.resolveService(
                        service,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) {}
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                val attrs = info.attributes
                                val id = attrs["id"]?.toString(StandardCharsets.UTF_8).orEmpty().ifBlank { info.serviceName }
                                val name = attrs["name"]?.toString(StandardCharsets.UTF_8).orEmpty().ifBlank { info.serviceName }
                                val plat = attrs["plat"]?.toString(StandardCharsets.UTF_8).orEmpty().ifBlank { "desktop" }
                                val host = info.host?.hostAddress ?: return
                                val entry = DiscoveredLanPeer(id, name, plat, host, info.port)
                                _peers.value = (_peers.value.filterNot { it.deviceId == id } + entry)
                            }
                        },
                    )
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                _peers.value = _peers.value.filterNot { it.displayName == service.serviceName }
            }
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) { listener = null }
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }
        listener = dl
        runCatching { mgr.discoverServices(NOX_SYNC_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, dl) }
    }

    fun stop() {
        val dl = listener ?: return
        listener = null
        runCatching { nsd?.stopServiceDiscovery(dl) }
    }
}
