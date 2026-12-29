package eu.kanade.tachiyomi.data.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NoxSyncPeerDeduplicationTest {

    @Test
    fun `reconcileSyncPeerLists prevents duplicate desk_e0921fc219ee across paired and lan lists`() {
        val paired = listOf(
            TrustedSyncPeer(
                deviceId = "desk_e0921fc219ee",
                displayName = "Desktop 1",
                platform = "linux",
                ed25519PubkeyB64 = "AA==",
                lastHost = "192.168.1.10",
                lastPort = 49210,
                firstSyncDone = true,
            ),
            TrustedSyncPeer(
                deviceId = "desk_e0921fc219ee",
                displayName = "Desktop 1 Dup",
                platform = "linux",
                ed25519PubkeyB64 = "AA==",
                lastHost = "192.168.1.11",
                lastPort = 49210,
                firstSyncDone = true,
            ),
        )
        val lan = listOf(
            DiscoveredLanPeer(
                deviceId = "desk_e0921fc219ee",
                displayName = "Desktop 1",
                platform = "linux",
                host = "192.168.1.12",
                port = 49210,
            ),
            DiscoveredLanPeer(
                deviceId = "win_112233445566",
                displayName = "Win11",
                platform = "windows",
                host = "192.168.1.20",
                port = 49211,
            ),
            DiscoveredLanPeer(
                deviceId = "win_112233445566",
                displayName = "Win11 Dup",
                platform = "windows",
                host = "192.168.1.21",
                port = 49211,
            ),
        )

        val (dedupPaired, visibleLan) = reconcileSyncPeerLists(paired, lan)
        assertEquals(listOf("desk_e0921fc219ee"), dedupPaired.map { it.deviceId })
        assertEquals(listOf("win_112233445566"), visibleLan.map { it.deviceId })
        val allKeys = dedupPaired.map { "paired_${it.deviceId}" } + visibleLan.map { "lan_${it.deviceId}" }
        assertEquals(allKeys.size, allKeys.toSet().size)
        assertTrue(allKeys.contains("paired_desk_e0921fc219ee"))
    }
}
