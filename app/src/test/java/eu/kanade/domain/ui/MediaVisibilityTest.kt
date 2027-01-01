package eu.kanade.domain.ui

import eu.kanade.presentation.more.settings.screen.normalizeSettingsSearch
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.merge.model.ContentType

class MediaVisibilityTest {

    @Test
    fun `all 16 combinations keep at least one visible category`() {
        for (mask in 0..15) {
            val hideM = (mask and 1) != 0
            val hideA = (mask and 2) != 0
            val hideN = (mask and 4) != 0
            val hideS = (mask and 8) != 0
            val vis = MediaVisibility.fromHiddenFlags(hideM, hideA, hideN, hideS)

            assertTrue(vis.visibleCount >= 1, "mask=$mask must leave >=1 visible")
            assertEquals(vis.visibleCount, vis.visibleMediaKeys.size)
            assertEquals(vis.visibleCount, vis.visibleFilterKeys.size)

            if (mask == 15) {
                assertTrue(vis.showMangas, "All hidden must fall back to Manga")
                assertEquals(listOf("Manga"), vis.visibleMediaKeys)
                assertEquals(listOf("MANGA"), vis.visibleFilterKeys)
            } else {
                assertEquals(!hideM, vis.showMangas)
                assertEquals(!hideA, vis.showAnimes)
                assertEquals(!hideN, vis.showNovels)
                assertEquals(!hideS, vis.showStreaming)
            }
        }
    }

    @Test
    fun `hiding light novels removes NOVEL and coerces active filter`() {
        val vis = MediaVisibility.fromHiddenFlags(
            hideMangas = false,
            hideAnimes = false,
            hideNovels = true,
            hideStreaming = false,
        )
        assertFalse(vis.isVisible(ContentType.NOVEL))
        assertFalse(vis.isVisibleKey("NOVEL"))
        assertFalse(vis.isVisibleKey("Novel"))
        assertTrue(vis.isVisible(ContentType.MANGA))
        assertTrue(vis.isVisible(ContentType.ANIME))
        assertTrue(vis.isVisible(ContentType.STREAMING))
        assertEquals("ALL", vis.coerceFilterKey("NOVEL"))
        assertEquals("Manga", vis.coerceMediaKey("Novel"))
    }

    @Test
    fun `single visible category coerces ALL filter directly to that category`() {
        val vis = MediaVisibility.fromHiddenFlags(
            hideMangas = true,
            hideAnimes = true,
            hideNovels = false,
            hideStreaming = true,
        )
        assertEquals(listOf("NOVEL"), vis.visibleFilterKeys)
        assertEquals("NOVEL", vis.coerceFilterKey("ALL"))
        assertEquals("NOVEL", vis.coerceFilterKey("MANGA"))
        assertEquals("Novel", vis.coerceMediaKey("Manga"))
    }

    @Test
    fun `settings search normalization strips diacritics and lowercases`() {
        assertEquals("aparencia", normalizeSettingsSearch("Aparência"))
        assertEquals("traducoes e ocr", normalizeSettingsSearch("Traduções e OCR"))
        assertEquals("avancado", normalizeSettingsSearch("Avançado"))
        assertEquals("sincronizacao", normalizeSettingsSearch("  Sincronização  "))
        assertEquals("armazenamento", normalizeSettingsSearch("ARMAZENAMENTO"))
    }
}
