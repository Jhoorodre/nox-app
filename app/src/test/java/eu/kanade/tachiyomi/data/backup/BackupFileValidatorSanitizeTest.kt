package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.source.Source
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * R15 §08 & §23: Permanent regression test ensuring missing source names
 * never emit blanks or orphan "-" strings in RestoreBackupScreen.
 */
class BackupFileValidatorSanitizeTest {

    @Test
    fun `missing source sanitizer eliminates blanks and orphan dashes`() {
        val raw = mapOf(
            1L to "MangaDex",
            2L to "-",
            3L to "—",
            4L to "",
            5L to "   ",
            6L to "12345",
            7L to "MangaDex",
        )
        val cleaned = BackupFileValidator.sanitizeMissingSources(raw) { id ->
            when (id) {
                2L -> "-"
                3L -> ""
                12345L -> "Fonte Stub"
                else -> ""
            }
        }

        assertEquals(
            listOf(
                "Fonte Stub",
                "Fonte desconhecida (2)",
                "Fonte desconhecida (3)",
                "Fonte desconhecida (4)",
                "Fonte desconhecida (5)",
                "MangaDex",
            ),
            cleaned,
        )
        assertFalse(cleaned.any { it.trim() == "-" || it.trim() == "—" || it.isBlank() })
        assertTrue(cleaned.contains("MangaDex"))
    }
}
