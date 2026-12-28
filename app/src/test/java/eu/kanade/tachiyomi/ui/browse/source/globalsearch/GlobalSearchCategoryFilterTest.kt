package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import eu.kanade.domain.source.interactor.SourceLanguageMatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GlobalSearchCategoryFilterTest {

    @Test
    fun `normalizeGlobalSearchQuery trims and collapses whitespace while keeping punctuation`() {
        assertEquals("re zero", SearchViewModel.normalizeGlobalSearchQuery("  re   zero  "))
        assertEquals("Re:Zero", SearchViewModel.normalizeGlobalSearchQuery("  Re:Zero "))
        assertEquals("", SearchViewModel.normalizeGlobalSearchQuery("   \t  "))
        assertEquals("Lord of the Mysteries", SearchViewModel.normalizeGlobalSearchQuery("Lord  of   the Mysteries"))
    }

    @Test
    fun `human readable LNReader languages match ISO enabledLanguages via SourceLanguageMatcher`() {
        val enabledPtEn = setOf("pt-BR", "en")
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("Português", enabledPtEn))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("Português (Brasil)", enabledPtEn))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("English", enabledPtEn))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("pt-BR", enabledPtEn))
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("Español", enabledPtEn))
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("日本語", enabledPtEn))
    }

    @Test
    fun `multi all sentinel respects explicit opt-out`() {
        val allOff = setOf("pt-BR", SourceLanguageMatcher.MULTI_OFF_SENTINEL)
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("all", allOff))
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("Multi", allOff))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("Português", allOff))
    }

    @Test
    fun `search state exposes accurate searching and failure diagnostics`() {
        val s = SearchViewModel.State(
            searchQuery = "re zero",
            hasSearched = true,
            totalInstalledCategorySources = 5,
            totalEnabledCategorySources = 3,
            pinnedCategorySourcesCount = 0,
            isOffline = false,
        )
        assertFalse(s.isSearching)
        assertEquals(0, s.failedCount)
        assertEquals(0, s.successWithResultsCount)
        assertEquals(SearchCategory.MANGA, s.category)
    }
}
