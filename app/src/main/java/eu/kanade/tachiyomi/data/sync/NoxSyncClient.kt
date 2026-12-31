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
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest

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

    fun recvDeltaBatchAndAck(
        session: ConnectedSession,
        appliedCountOverride: Long? = null,
    ): DeltaBatchPayload = recvDeltaBatchAndAck(session) { batch ->
        appliedCountOverride ?: (batch.works.size + batch.progress.size).toLong()
    }

    fun recvDeltaBatchAndAck(
        session: ConnectedSession,
        applyFn: (DeltaBatchPayload) -> Long,
    ): DeltaBatchPayload {
        val raw = recvEncrypted(session.input, session.channel)
        val batch = noxSyncJson.decodeFromString<DeltaBatchPayload>(raw)
        val applied = applyFn(batch).coerceAtLeast(0L)
        val ack = DeltaAckPayload(
            batchId = batch.batchId,
            appliedCount = applied,
            newLamport = batch.lamport + 1L,
        )
        sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(ack))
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
            val start = ResumeStartMsg(
                senderDeviceId = identity.deviceId,
                clientNonceB64 = NoxSyncCrypto.b64Encode(clientNonce),
                signatureB64 = sigC,
            )
            NoxSyncFraming.writeFrame(output, noxSyncJson.encodeToString(start).toByteArray(StandardCharsets.UTF_8))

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
        val manifest = MediaManifestPayload(
            transferId = transferId,
            relativePath = relativePath,
            totalSize = bytes.size.toLong(),
            sha256Hex = shaHex,
        )
        sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(manifest))
        val reqRaw = recvEncrypted(session.input, session.channel)
        val req = noxSyncJson.decodeFromString<MediaResumeRequestPayload>(reqRaw)
        var offset = req.offset.coerceIn(0L, bytes.size.toLong()).toInt()
        val chunkSize = 256 * 1024
        while (offset < bytes.size || bytes.isEmpty()) {
            if (bytes.isNotEmpty() && offset >= bytes.size) break
            val end = (offset + chunkSize).coerceAtMost(bytes.size)
            val slice = if (bytes.isEmpty()) ByteArray(0) else bytes.copyOfRange(offset, end)
            val isLast = end >= bytes.size
            val chunk = MediaChunkPayload(
                transferId = transferId,
                offset = offset.toLong(),
                dataB64 = NoxSyncCrypto.b64Encode(slice),
                isLast = isLast,
            )
            sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(chunk))
            offset = end
            if (isLast) break
        }
        val doneRaw = recvEncrypted(session.input, session.channel)
        val done = noxSyncJson.decodeFromString<MediaCompletePayload>(doneRaw)
        require(done.verifiedSha256) { "Media SHA-256 verification failed" }
    }

    /**
     * Mirrors Rust `recv_media_resumable`: receives one media transfer into [destDir],
     * blocking traversal, absolute/drive-prefixed paths, and symlink escapes, verifies SHA-256
     * before atomic rename, and returns `false` on clean EOF when the peer has no media.
     */
    fun recvMediaResumable(session: ConnectedSession, destDir: File): Boolean {
        val manifestRaw = try {
            recvEncrypted(session.input, session.channel)
        } catch (_: EOFException) {
            return false
        }
        val manifestObj = noxSyncJson.parseToJsonElement(manifestRaw).jsonObject
        val kind = manifestObj["kind"]?.jsonPrimitive?.content.orEmpty()
        if (kind != "media_manifest") {
            throw IllegalStateException("Expected media_manifest, got $kind")
        }
        val manifest = noxSyncJson.decodeFromString<MediaManifestPayload>(manifestRaw)
        require(manifest.totalSize >= 0L) { "Negative media total_size" }
        require(manifest.totalSize <= 16L * 1024L * 1024L) { "Media asset exceeds 16 MiB safety limit" }

        val target = safeJoinMediaPath(destDir, manifest.relativePath)
        val parentDir = target.parentFile ?: throw SecurityException("Unsafe media target parent")
        parentDir.mkdirs()
        // ADENDO 02 §03.1: Content deduplication — skip transfer if identical SHA-256 already exists locally.
        if (target.isFile && target.length() == manifest.totalSize) {
            val existingSha = NoxSyncCrypto.bytesToHex(NoxSyncCrypto.sha256(target.readBytes()))
            if (existingSha.equals(manifest.sha256Hex, ignoreCase = true)) {
                sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(MediaResumeRequestPayload(transferId = manifest.transferId, offset = manifest.totalSize)))
                sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(MediaCompletePayload(transferId = manifest.transferId, verifiedSha256 = true)))
                return true
            }
        }
        val partFile = File(parentDir, "${target.name}.noxpart")
        if (Files.isSymbolicLink(partFile.toPath())) {
            throw SecurityException("Symlink rejected for media part file: ${manifest.relativePath}")
        }

        val resumeReq = MediaResumeRequestPayload(
            transferId = manifest.transferId,
            offset = 0L,
        )
        sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(resumeReq))

        val digest = MessageDigest.getInstance("SHA-256")
        FileOutputStream(partFile, false).use { fos ->
            while (true) {
                val frameRaw = recvEncrypted(session.input, session.channel)
                val frameObj = noxSyncJson.parseToJsonElement(frameRaw).jsonObject
                val frameKind = frameObj["kind"]?.jsonPrimitive?.content.orEmpty()
                if (frameKind != "media_chunk") {
                    partFile.delete()
                    throw IllegalStateException("Expected media_chunk, got $frameKind")
                }
                val chunk = noxSyncJson.decodeFromString<MediaChunkPayload>(frameRaw)
                require(chunk.transferId == manifest.transferId) { "Media chunk transfer_id mismatch" }
                val data = NoxSyncCrypto.b64Decode(chunk.dataB64)
                fos.write(data)
                digest.update(data)
                if (chunk.isLast) break
            }
            fos.flush()
        }

        val gotSha = NoxSyncCrypto.bytesToHex(digest.digest())
        val ok = gotSha.equals(manifest.sha256Hex, ignoreCase = true)
        val complete = MediaCompletePayload(
            transferId = manifest.transferId,
            verifiedSha256 = ok,
        )
        sendEncrypted(session.output, session.channel, noxSyncJson.encodeToString(complete))
        if (!ok) {
            partFile.delete()
            throw SecurityException("Media SHA-256 verification failed for ${manifest.relativePath}")
        }
        if (Files.isSymbolicLink(target.toPath())) {
            partFile.delete()
            throw SecurityException("Symlink rejected for media target: ${manifest.relativePath}")
        }
        if (!partFile.renameTo(target)) {
            if (target.exists() && !target.delete()) {
                partFile.delete()
                throw IllegalStateException("Failed to replace existing media file: ${target.name}")
            }
            if (!partFile.renameTo(target)) {
                partFile.copyTo(target, overwrite = true)
                partFile.delete()
            }
        }
        return true
    }

    suspend fun pairAndTestAsync(host: String, port: Int, code: String): Result<TrustedSyncPeer> =
        withContext(Dispatchers.IO) {
            runCatching {
                pairAndConnect(host, port, code).use { it.peer }
            }
        }

    companion object {
        /**
         * Safely joins an untrusted relative media path onto [baseDir], blocking ZIP Slip,
         * absolute paths, Windows drive letters, NUL bytes, and symlinks along the path.
         */
        fun safeJoinMediaPath(baseDir: File, relativePath: String): File {
            if (relativePath.isEmpty() || relativePath.indexOf('\u0000') >= 0) {
                throw SecurityException("Unsafe media path (empty or NUL)")
            }
            val normalized = relativePath.replace('\\', '/')
            if (normalized.startsWith('/') || normalized.contains(':')) {
                throw SecurityException("Absolute or drive-prefixed media path rejected: $relativePath")
            }
            val segments = normalized.split('/').filter { it.isNotEmpty() }
            if (segments.isEmpty()) {
                throw SecurityException("Empty normalized media path")
            }
            for (seg in segments) {
                if (seg == "." || seg == "..") {
                    throw SecurityException("Traversal blocked in media path: $relativePath")
                }
            }
            baseDir.mkdirs()
            val baseCanon = baseDir.canonicalFile
            var cur = baseDir
            for (seg in segments) {
                cur = File(cur, seg)
                if (Files.isSymbolicLink(cur.toPath())) {
                    throw SecurityException("Symlink rejected in media path: $relativePath")
                }
            }
            val targetCanon = cur.canonicalFile
            val basePrefix = baseCanon.path.trimEnd(File.separatorChar) + File.separator
            if (!targetCanon.path.startsWith(basePrefix)) {
                throw SecurityException("Media path escaped destination directory: $relativePath")
            }
            return cur
        }
    }
}

/**
 * Android NSD/mDNS + UDP broadcast (49211) discovery helper for `_projectnox._tcp.` LAN peers.
 * Acquires a MulticastLock on real Wi-Fi hardware so multicast packets are not dropped silently.
 */
class NoxSyncNsdDiscovery(
    context: Context,
    private val selfDeviceId: String = "",
) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
    private val _peers = MutableStateFlow<List<DiscoveredLanPeer>>(emptyList())
    val peers: StateFlow<List<DiscoveredLanPeer>> = _peers.asStateFlow()
    private var listener: NsdManager.DiscoveryListener? = null
    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null
    @Volatile private var udpRunning = false
    private var udpThread: Thread? = null
    private val serviceNameToDeviceId = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun upsertPeer(entry: DiscoveredLanPeer) {
        if (entry.deviceId.isBlank() || entry.deviceId == selfDeviceId) return
        if (entry.host.isBlank() || entry.host == "127.0.0.1") return
        _peers.value = (_peers.value.filterNot { it.deviceId == entry.deviceId } + entry)
    }

    private fun startUdpProbeLoop() {
        udpRunning = true
        val t = Thread({
            val magic = "NOX_DISCOVER_V1".toByteArray(StandardCharsets.UTF_8)
            val udpPort = 49211
            while (udpRunning) {
                var sock: java.net.DatagramSocket? = null
                try {
                    sock = java.net.DatagramSocket().apply {
                        broadcast = true
                        soTimeout = 1000
                    }
                    val targets = linkedSetOf("255.255.255.255")
                    runCatching {
                        val ifaces = java.net.NetworkInterface.getNetworkInterfaces()
                        while (ifaces != null && ifaces.hasMoreElements()) {
                            val ni = ifaces.nextElement()
                            if (!ni.isUp || ni.isLoopback) continue
                            for (ia in ni.interfaceAddresses) {
                                ia.broadcast?.hostAddress?.let { targets.add(it) }
                            }
                        }
                    }
                    for (host in targets) {
                        runCatching {
                            val addr = java.net.InetAddress.getByName(host)
                            sock.send(java.net.DatagramPacket(magic, magic.size, addr, udpPort))
                        }
                    }
                    val deadline = System.currentTimeMillis() + 1800L
                    val buf = ByteArray(2048)
                    while (udpRunning && System.currentTimeMillis() < deadline) {
                        try {
                            val pkt = java.net.DatagramPacket(buf, buf.size)
                            sock.receive(pkt)
                            val body = String(pkt.data, pkt.offset, pkt.length, StandardCharsets.UTF_8)
                            val obj = noxSyncJson.parseToJsonElement(body).jsonObject
                            val id = obj["device_id"]?.jsonPrimitive?.content.orEmpty()
                            if (id.isBlank() || id == selfDeviceId) continue
                            val name = obj["display_name"]?.jsonPrimitive?.content.orEmpty().ifBlank { "Project Nox" }
                            val plat = obj["platform"]?.jsonPrimitive?.content.orEmpty().ifBlank { "desktop" }
                            val port = obj["port"]?.jsonPrimitive?.content?.toIntOrNull() ?: 49210
                            var host = obj["host"]?.jsonPrimitive?.content.orEmpty()
                            if (host.isBlank() || host == "127.0.0.1") {
                                host = pkt.address?.hostAddress.orEmpty()
                            }
                            upsertPeer(DiscoveredLanPeer(id, name, plat, host, port))
                        } catch (_: java.net.SocketTimeoutException) {
                            break
                        } catch (_: Exception) {
                            // Ignore malformed foreign packets on LAN
                        }
                    }
                } catch (_: Exception) {
                    // Best-effort UDP fallback
                } finally {
                    runCatching { sock?.close() }
                }
                if (!udpRunning) break
                try {
                    Thread.sleep(3500L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "nox-sync-udp-discover").apply { isDaemon = true }
        udpThread = t
        t.start()
    }

    fun start() {
        stop()
        runCatching {
            val lock = wifiManager?.createMulticastLock("nox_sync_mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }
        startUdpProbeLoop()
        val mgr = nsd ?: return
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
                                serviceNameToDeviceId[info.serviceName] = id
                                upsertPeer(DiscoveredLanPeer(id, name, plat, host, info.port))
                            }
                        },
                    )
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                val lostId = serviceNameToDeviceId.remove(service.serviceName)
                if (lostId != null) {
                    _peers.value = _peers.value.filterNot { it.deviceId == lostId }
                } else {
                    _peers.value = _peers.value.filterNot { it.displayName == service.serviceName }
                }
            }
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) { listener = null }
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }
        listener = dl
        runCatching { mgr.discoverServices(NOX_SYNC_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, dl) }
    }

    fun stop() {
        udpRunning = false
        udpThread?.interrupt()
        udpThread = null
        val dl = listener
        listener = null
        if (dl != null) {
            runCatching { nsd?.stopServiceDiscovery(dl) }
        }
        serviceNameToDeviceId.clear()
        val lock = multicastLock
        multicastLock = null
        if (lock != null && lock.isHeld) {
            runCatching { lock.release() }
        }
    }
}
