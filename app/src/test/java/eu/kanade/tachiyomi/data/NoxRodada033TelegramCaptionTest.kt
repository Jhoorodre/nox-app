package eu.kanade.tachiyomi.data

import eu.kanade.tachiyomi.data.telegram.TelegramCloudManager
import eu.kanade.tachiyomi.data.telegram.TelegramCloudMediaType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NoxRodada033TelegramCaptionTest {

    @Test
    fun `upload captions are minimalist with bold work title and zero hashtags emojis or labels`() {
        val formatted = TelegramCloudManager.buildFormattedUploadCaption(
            mangaTitle = "  Yaergnacht da Lua Negra  ",
            chapterName = "  Vol. 8 — Cap. 69 ",
            mediaType = TelegramCloudMediaType.MANGA,
            isTranslated = false,
        )
        assertEquals(
            "Yaergnacht da Lua Negra\nVolume 08 — Capítulo 69",
            formatted.text,
        )
        assertEquals("Yaergnacht da Lua Negra".length, formatted.boldLengthUtf16)
        assertFalse(formatted.text.contains("#Yomotsu", ignoreCase = true))
        assertFalse(formatted.text.contains("#Nox", ignoreCase = true))
        assertFalse(formatted.text.contains("#ProjectNox", ignoreCase = true))
        assertFalse(formatted.text.contains("Obra:", ignoreCase = true))
        assertFalse(formatted.text.contains("Capítulo:", ignoreCase = true))
        assertFalse(formatted.text.contains("📖"))
        assertFalse(formatted.text.contains("📄"))
    }

    @Test
    fun `legacy yomotsu hashtags remain compatible for remote recovery and indexing`() {
        // Legacy tagged novel & index snapshots
        assertTrue(TelegramCloudManager.isLegacyOrCurrentNovelMessage("#YomotsuNovel\n📖 Obra: Teste", "Cap 1.cbz"))
        assertTrue(TelegramCloudManager.isIndexSnapshotMessage("#YomotsuIndex", "backup.json"))

        // Hashtag-free new uploads identified by extension or index filename
        assertTrue(TelegramCloudManager.isLegacyOrCurrentNovelMessage("Teste\nCapítulo 01", "Novel - Capítulo 01.txt"))
        assertTrue(TelegramCloudManager.isLegacyOrCurrentNovelMessage("Teste\nCapítulo 01", "Novel - Capítulo 01.epub"))
        assertTrue(TelegramCloudManager.isLegacyOrCurrentNovelMessage("Teste\nCapítulo 01", "Novel - Capítulo 01.html"))
        assertFalse(TelegramCloudManager.isLegacyOrCurrentNovelMessage("Teste\nCapítulo 01", "Manga - Capítulo 01.cbz"))
        assertTrue(TelegramCloudManager.isIndexSnapshotMessage("", "telegram_cloud_index.json"))
    }
}
