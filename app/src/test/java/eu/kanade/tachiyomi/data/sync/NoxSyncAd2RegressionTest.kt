package eu.kanade.tachiyomi.data.sync

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NoxSyncAd2RegressionTest {

    @Test
    fun reconcileSyncPeerLists_deduplicatesAndHidesAlreadyPairedLanPeers() {
        val paired = listOf(
            TrustedSyncPeer(
                deviceId = "desk_e0921fc219ee",
                displayName = "Project Nox Linux",
                platform = "linux",
                ed25519PubkeyB64 = "pk1",
                lastHost = "192.168.18.5",
                lastPort = 49210,
            ),
            TrustedSyncPeer(
                deviceId = "desk_e0921fc219ee",
                displayName = "Duplicate",
                platform = "linux",
                ed25519PubkeyB64 = "pk1",
                lastHost = "192.168.18.5",
                lastPort = 49210,
            ),
        )
        val lan = listOf(
            DiscoveredLanPeer("desk_e0921fc219ee", "Project Nox Linux", "linux", "192.168.18.9", 49210),
            DiscoveredLanPeer("desk_other123456", "Project Nox Win11", "windows", "192.168.18.12", 49210),
            DiscoveredLanPeer("desk_other123456", "Project Nox Win11", "windows", "192.168.18.12", 49210),
        )
        val (dedupPaired, visibleLan) = reconcileSyncPeerLists(paired, lan)
        assertEquals(1, dedupPaired.size)
        assertEquals(1, visibleLan.size)
        assertEquals("desk_other123456", visibleLan.single().deviceId)
    }

    @Test
    fun resolveLivePeerAddress_usesFreshLanIpWhenHostChanged() {
        val paired = TrustedSyncPeer(
            deviceId = "desk_e0921fc219ee",
            displayName = "PC",
            platform = "windows",
            ed25519PubkeyB64 = "pk",
            lastHost = "192.168.18.2",
            lastPort = 49210,
        )
        val lan = listOf(
            DiscoveredLanPeer("desk_e0921fc219ee", "PC", "windows", "192.168.18.42", 49215),
        )
        assertEquals("192.168.18.42" to 49215, resolveLivePeerAddress(paired, lan))
        assertEquals("192.168.18.2" to 49210, resolveLivePeerAddress(paired, emptyList()))
    }

    @Test
    fun parseNoxPairingInput_handlesQrUriAndShortcut() {
        val uri = parseNoxPairingInput("projectnox://pair?v=1&id=desk_123&host=192.168.1.50&port=49210&code=ab12cd")
        assertNotNull(uri)
        assertEquals("192.168.1.50", uri!!.host)
        assertEquals(49210, uri.port)
        assertEquals("AB12CD", uri.code)

        val short = parseNoxPairingInput("10.0.0.5:49212 zz99aa")
        assertNotNull(short)
        assertEquals("10.0.0.5", short!!.host)
        assertEquals(49212, short.port)
        assertEquals("ZZ99AA", short.code)

        assertNull(parseNoxPairingInput("not-a-valid-input"))
        assertNull(parseNoxPairingInput("projectnox://pair?host=192.168.1.1&code=12"))
    }

    @Test
    fun buildSelectionFromFlags_and_prefMatchesSelection_respectGranularCheckboxes() {
        val flags = MutableList(16) { false }
        flags[3] = true // anime progress only
        flags[9] = true // accent colors only
        val sel = buildSelectionFromFlags(flags)
        assertFalse(sel.library)
        assertTrue(sel.progress)
        assertFalse(sel.progressManga)
        assertTrue(sel.progressAnime)
        assertFalse(sel.progressNovel)
        assertTrue(sel.preferences)
        assertTrue(sel.accentColors)
        assertFalse(sel.appearanceTheme)
        assertFalse(sel.downloads)

        assertTrue(prefMatchesSelection("pref_custom_secondary_accent_hex", sel))
        assertFalse(prefMatchesSelection("pref_theme_dark_amoled_key", sel))
        assertFalse(prefMatchesSelection("pref_player_speed", sel))
    }
}
