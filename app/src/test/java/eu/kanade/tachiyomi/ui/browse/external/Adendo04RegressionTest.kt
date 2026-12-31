package eu.kanade.tachiyomi.ui.browse.external

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class Adendo04RegressionTest {

    private fun findRepoFile(relPath: String): File? {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return listOf(
            File(cwd, relPath),
            File(cwd, relPath.removePrefix("app/")),
            File(cwd.parentFile ?: cwd, relPath),
        ).firstOrNull { it.exists() }
    }

    @Test
    fun `playerControlsLayout preference defaults to bottom_centered with center_overlay option`() {
        val prefsFile = findRepoFile("app/src/main/java/eu/kanade/tachiyomi/ui/player/settings/PlayerPreferences.kt")
        val settingsFile = findRepoFile("app/src/main/java/eu/kanade/presentation/more/settings/screen/player/PlayerSettingsPlayerScreen.kt")
        if (prefsFile != null) {
            val txt = prefsFile.readText()
            assertTrue(txt.contains("fun playerControlsLayout()"), "playerControlsLayout pref must exist")
            assertTrue(txt.contains("\"bottom_centered\""), "default must be bottom_centered")
        }
        if (settingsFile != null) {
            val txt = settingsFile.readText()
            assertTrue(txt.contains("\"bottom_centered\""), "bottom_centered option must be exposed")
            assertTrue(txt.contains("\"center_overlay\""), "center_overlay option must be exposed")
        }
    }

    @Test
    fun `MangaInfoHeader separates cinematic centered and compact layouts`() {
        val header = findRepoFile("app/src/main/java/eu/kanade/presentation/manga/components/MangaInfoHeader.kt")
        if (header != null) {
            val txt = header.readText()
            assertFalse(
                txt.contains("workDetailStyle == \"centered\" || workDetailStyle == \"cinematic\""),
                "cinematic layout must NOT collapse into centered layout",
            )
            assertTrue(txt.contains("val isCinematic = workDetailStyle == \"cinematic\""), "isCinematic must be independent")
            assertTrue(txt.contains("val isCompact = workDetailStyle == \"compact\""), "isCompact must be independent")
            assertTrue(txt.contains("val isNoxOriginal ="), "isNoxOriginal must exist as default layout")
        }
    }

    @Test
    fun `ExternalStreamPlayerActivity handles CA bundle, aid auto, surface vo restore, and auto landscape`() {
        val file = findRepoFile("app/src/main/java/eu/kanade/tachiyomi/ui/browse/external/ExternalStreamPlayerActivity.kt")
        if (file != null) {
            val txt = file.readText()
            assertTrue(txt.contains("ensureMpvCaBundle()"), "Must extract cacert.pem before MPV init")
            assertTrue(txt.contains("\"aid\", \"auto\""), "Must override aid=auto")
            assertTrue(txt.contains("\"sid\", \"auto\""), "Must override sid=auto")
            assertTrue(txt.contains("mpv.setPropertyString(\"vo\", activeVo)"), "Must restore vo on surfaceCreated")
            assertTrue(txt.contains("MPV.mpvEvent.MPV_EVENT_FILE_LOADED"), "Must use MPV.mpvEvent enum")
        }
    }

    @Test
    fun `AddonsStoreTab supports 3 streaming detail layouts and StreamingLibraryStore`() {
        val file = findRepoFile("app/src/main/java/eu/kanade/tachiyomi/ui/browse/external/AddonsStoreTab.kt")
        if (file != null) {
            val txt = file.readText()
            assertTrue(txt.contains("uiPreferences.workDetailStyle"), "Must observe UiPreferences.workDetailStyle")
            assertTrue(txt.contains("val isCinematic = workDetailStyle == \"cinematic\""), "Must support cinematic layout")
            assertTrue(txt.contains("val isCentered = workDetailStyle == \"centered\""), "Must support centered layout")
            assertTrue(txt.contains("val isCompact = workDetailStyle == \"compact\""), "Must support compact layout")
            assertTrue(txt.contains("val isNoxOriginal ="), "Must support Nox Original default layout")
            assertTrue(txt.contains("sourcePrefs.sourceDisplayMode"), "Must observe SourcePreferences.sourceDisplayMode")
            assertTrue(txt.contains("StreamingCatalogCard("), "Must reuse StreamingCatalogCard across Stremio & CloudStream")
            assertTrue(txt.contains("StreamingLibraryStore.save("), "Must persist Streaming items for Migrate tab")
        }
    }
}
