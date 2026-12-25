package eu.kanade.tachiyomi.data.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

class NoxSyncInteropTest {

    @Test
    fun `rfc9382 spake2 p256 ed25519 chacha20poly1305 and qr roundtrip`() {
        val a = NoxSyncCrypto.Spake2P256Side.startInitiator("234567", "nox-initiator", "nox-responder")
        val b = NoxSyncCrypto.Spake2P256Side.startResponder("234567", "nox-initiator", "nox-responder")
        val ka = a.finish(b.outboundMsg)
        val kb = b.finish(a.outboundMsg)
        assertTrue(ka.contentEquals(kb))

        val chA = NoxSyncCrypto.CipherChannel.fromRootKey(ka, true, a.outboundMsg + b.outboundMsg)
        val chB = NoxSyncCrypto.CipherChannel.fromRootKey(kb, false, a.outboundMsg + b.outboundMsg)
        val env = chA.encrypt("hello-nox".toByteArray())
        assertEquals("hello-nox", chB.decrypt(env).toString(Charsets.UTF_8))
        assertThrows(SecurityException::class.java) { chB.decrypt(env) }

        val id = NoxSyncCrypto.DeviceIdentity.generate("and_test")
        val sig = id.signBytes(chA.transcriptHash)
        assertTrue(NoxSyncCrypto.DeviceIdentity.verifyBytes(id.publicKeyB64, chA.transcriptHash, sig))
        assertFalse(NoxSyncCrypto.DeviceIdentity.verifyBytes(id.publicKeyB64, byteArrayOf(1, 2, 3), sig))

        val now = System.currentTimeMillis()
        val qr = QrPairingPayload(deviceId = "pc1", displayName = "PC", host = "192.168.1.20", port = 49210, code = "234567", expiresAtMs = now + 60_000L)
        assertEquals(qr, QrPairingPayload.fromUri(qr.toUri(), now))
        assertThrows(IllegalStateException::class.java) { QrPairingPayload.fromUri(qr.toUri(), now + 120_000L) }
    }

    private fun resolveRustCli(): File {
        val candidates = listOf(
            File("../desktop/target/debug/nox_sync_cli"),
            File("desktop/target/debug/nox_sync_cli"),
        )
        return candidates.firstOrNull { it.isFile && it.canExecute() }
            ?: error("nox_sync_cli binary not found; checked ${candidates.map { it.absolutePath }}")
    }

    private fun pickFreePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun `real kotlin to rust tcp pairing blocks divergence then converges 3 works and 120 offline chapters`(@TempDir tmp: File) {
        val cli = resolveRustCli()
        val id = NoxSyncCrypto.DeviceIdentity.generate("and_e2e_1")
        val client = NoxSyncClient(id, "Moto Test Android", "android")

        // 1. Divergent First Sync choices MUST block on both Kotlin and Rust!
        val divPort = pickFreePort()
        val divProc = ProcessBuilder(
            cli.absolutePath, "--port", "$divPort", "--code", "ABCDEF",
            "--data-dir", File(tmp, "rust_div").absolutePath,
            "--first-sync", "--choice", "prefer_b", "--once",
        ).redirectErrorStream(true).start()
        try {
            val divReader = BufferedReader(InputStreamReader(divProc.inputStream))
            val readyLine = divReader.readLine() ?: error("nox_sync_cli exited before ready")
            assertTrue(readyLine.startsWith("NOX_SYNC_READY"), "Unexpected ready line: $readyLine")

            client.pairAndConnect("127.0.0.1", divPort, "ABCDEF").use { session ->
                assertEquals("desktop_nox_linux", session.peer.deviceId)
                val dec = FirstSyncDecisionDto(
                    sessionId = "sess_e2e_1",
                    peerAId = id.deviceId,
                    peerBId = session.peer.deviceId,
                    revA = "rev_a_0",
                    revB = "rev_b_0",
                    scope = FirstSyncScope.FULL_LIBRARY,
                    choice = FirstSyncChoice.PREFER_DEVICE_A,
                    decidedByDevice = id.deviceId,
                )
                val outcome = client.negotiateFirstSync(session, dec)
                assertTrue(outcome is BilateralSyncOutcome.BlockedDivergence, "Expected BlockedDivergence, got $outcome")
            }
            val divLog = divReader.readText()
            assertTrue(divLog.contains("FIRST_SYNC_BLOCKED"), "Rust server did not block divergence: $divLog")
        } finally {
            divProc.waitFor(5, TimeUnit.SECONDS)
            divProc.destroyForcibly()
        }

        // 2. Converged Unify First Sync + 3 works + 120 offline chapters + 120 XP events + idempotent retransmit!
        val okPort = pickFreePort()
        val okProc = ProcessBuilder(
            cli.absolutePath, "--port", "$okPort", "--code", "234567",
            "--data-dir", File(tmp, "rust_ok").absolutePath,
            "--first-sync", "--choice", "unify", "--once",
        ).redirectErrorStream(true).start()
        try {
            val okReader = BufferedReader(InputStreamReader(okProc.inputStream))
            val readyLine = okReader.readLine() ?: error("nox_sync_cli exited before ready")
            assertTrue(readyLine.startsWith("NOX_SYNC_READY"), "Unexpected ready line: $readyLine")

            val mangaKey = WorkKeyDto(SyncContentType.MANGA, 100L, "/manga/shared")
            val animeKey = WorkKeyDto(SyncContentType.ANIME, -100L, "/anime/shared")
            val novelKey = WorkKeyDto(SyncContentType.NOVEL, 200L, "/novel/shared")
            val works = listOf(
                WorkRecordDto(mangaKey, "Shared Title", favorite = true, revision = RevisionMetaDto(1, 1000, id.deviceId)),
                WorkRecordDto(animeKey, "Shared Title", favorite = true, revision = RevisionMetaDto(2, 2000, id.deviceId)),
                WorkRecordDto(novelKey, "Shared Title", favorite = true, revision = RevisionMetaDto(3, 3000, id.deviceId)),
            )
            val progress = (1..120).map { i ->
                val wk = when (i % 3) { 0 -> mangaKey; 1 -> animeKey; else -> novelKey }
                ChapterProgressDto(
                    workKey = wk,
                    itemUrl = "/ep/$i",
                    name = "Item $i",
                    number = i.toFloat(),
                    readOrWatched = true,
                    lastPageOrMs = i * 10L,
                    totalPagesOrMs = 200L,
                    novelPos = if (wk.contentType == SyncContentType.NOVEL) NovelSemanticPositionDto("ch_$i", 4, 21) else null,
                    changeKind = ReadStateChangeDto.EXPLICIT_MARK_READ,
                    lastReadAtMs = 10_000L + i,
                    revision = RevisionMetaDto(10L + i, 10_000L + i, id.deviceId),
                )
            }
            val xps = (1..120).map { i ->
                XpEventDto("xp_and_$i", "chapter_read", 10, 20_000L + i, id.deviceId)
            }
            val batch = DeltaBatchPayload(
                batchId = "batch_offline_120",
                senderDeviceId = id.deviceId,
                lamport = 200L,
                works = works,
                progress = progress,
                xpEvents = xps,
                selection = SyncCategorySelectionDto(),
                profile = ProfileSyncPayloadDto(nickname = "NoxAndroid", bio = "E2E", privacyHideNsfw = true, updatedAtMs = 20_000L),
                workTrackers = listOf(
                    WorkTrackerRecordDto(
                        workKey = mangaKey,
                        serviceId = "anilist",
                        remoteId = "30013",
                        remoteTitle = "Shared Title",
                        status = "reading",
                        progress = 10L,
                        totalUnits = 100L,
                        score = 9.0,
                        revision = RevisionMetaDto(201L, 20_000L, id.deviceId),
                    ),
                ),
                isFinal = false,
            )

            client.pairAndConnect("127.0.0.1", okPort, "234567").use { session ->
                val dec = FirstSyncDecisionDto(
                    sessionId = "sess_e2e_1",
                    peerAId = id.deviceId,
                    peerBId = session.peer.deviceId,
                    revA = "rev_a_0",
                    revB = "rev_b_0",
                    scope = FirstSyncScope.FULL_LIBRARY,
                    choice = FirstSyncChoice.UNIFY,
                    decidedByDevice = id.deviceId,
                )
                val outcome = client.negotiateFirstSync(session, dec)
                assertTrue(outcome is BilateralSyncOutcome.Converged)
                // First send: applies 3 works + 120 progress + 120 XP + 1 profile + 1 workTracker = 245
                val applied1 = client.sendDeltaBatch(session, batch)
                assertEquals(245L, applied1)
                // Retransmit same batch: MUST apply 0 (100% idempotent!)
                val applied2 = client.sendDeltaBatch(session, batch.copy(isFinal = true))
                assertEquals(0L, applied2)
                // Receive Rust's echoed snapshot back
                val echoed = client.recvDeltaBatchAndAck(session)
                assertEquals(3, echoed.works.size)
                assertEquals(120, echoed.progress.size)
                assertEquals(120, echoed.xpEvents.size)
            }
            val okLog = okReader.readText()
            assertTrue(okLog.contains("FIRST_SYNC_CONVERGED"), okLog)
            assertTrue(okLog.contains("total_works=3 total_progress=120 total_xp=1200"), okLog)
        } finally {
            okProc.waitFor(5, TimeUnit.SECONDS)
            okProc.destroyForcibly()
        }
    }
}
