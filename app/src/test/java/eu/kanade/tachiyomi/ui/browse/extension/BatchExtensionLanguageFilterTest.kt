package eu.kanade.tachiyomi.ui.browse.extension

import eu.kanade.presentation.browse.components.buildBatchLanguageGroups
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BatchExtensionLanguageFilterTest {

    private data class FakeExt(val id: String, val lang: String, val nsfw: Boolean = false)

    @Test
    fun `groups extensions by language, deduplicates by id, and sorts by count descending`() {
        val available = listOf(
            FakeExt("ext.pt.1", "pt-BR"),
            FakeExt("ext.pt.2", "pt-BR"),
            FakeExt("ext.pt.1", "pt-BR"), // duplicate entry must be ignored
            FakeExt("ext.en.1", "en"),
            FakeExt("ext.en.2", "en"),
            FakeExt("ext.en.3", "en"),
            FakeExt("ext.multi.1", "all"),
            FakeExt("ext.empty.1", ""),
        )

        val groups = buildBatchLanguageGroups(
            available = available,
            idSelector = { it.id },
            langSelector = { it.lang },
            displayNameProvider = { lang ->
                when (lang) {
                    "pt-BR" -> "Português (Brasil)"
                    "en" -> "English"
                    "all" -> "Multi"
                    else -> lang
                }
            },
        )

        assertEquals(3, groups.size)
        assertEquals("en", groups[0].langCode)
        assertEquals(3, groups[0].count)
        assertEquals("all", groups[1].langCode) // "Multi" < "Português (Brasil)" on tie (count=2)
        assertEquals(2, groups[1].count) // "all" + "" normalized to "all"
        assertEquals("pt-BR", groups[2].langCode)
        assertEquals(2, groups[2].count)
    }

    @Test
    fun `empty available list produces no language groups`() {
        val groups = buildBatchLanguageGroups(
            available = emptyList<FakeExt>(),
            idSelector = { it.id },
            langSelector = { it.lang },
            displayNameProvider = { it },
        )
        assertTrue(groups.isEmpty())
    }
}
