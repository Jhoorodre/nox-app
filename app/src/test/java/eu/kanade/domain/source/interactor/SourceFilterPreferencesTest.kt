package eu.kanade.domain.source.interactor

import eu.kanade.domain.source.model.SourceFilterCategory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SourceFilterPreferencesTest {

    @Test
    fun `pt-BR only matches pt-BR and multilingual advertising pt-BR, never plain en`() {
        val selected = setOf("pt-BR")
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("pt-BR", selected))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("pt-br", selected))
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("pt", selected))
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("en", selected))
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("all", selected))
        // Multilingual extension exposing PT-BR sub-language matches PT-BR even when `all` is off
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("all", selected, extraSupportedLangs = setOf("pt-BR", "en")))
    }

    @Test
    fun `multi language and wildcard rules match as expected`() {
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("ja", setOf(SourceLanguageMatcher.ALL_WILDCARD)))
        val multiSelected = setOf("pt-BR", "en", "all")
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("pt-BR", multiSelected))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("en", multiSelected))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("all", multiSelected))
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("es", multiSelected))
    }

    @Test
    fun `toggling multi off adds sentinel and hides generic all sources`() {
        val after = SourceLanguageMatcher.toggleLanguage(
            current = setOf("pt-BR", "all"),
            language = "all",
            availableLanguages = setOf("pt-BR", "en", "all"),
        )
        assertTrue("pt-BR" in after)
        assertTrue(SourceLanguageMatcher.MULTI_OFF_SENTINEL in after)
        assertFalse(SourceLanguageMatcher.matchesInstalledSource("all", after))
        assertTrue(SourceLanguageMatcher.matchesInstalledSource("all", after, extraSupportedLangs = setOf("pt-BR")))
    }

    @Test
    fun `wildcard expands available languages when one language is toggled off`() {
        val after = SourceLanguageMatcher.toggleLanguage(
            current = setOf(SourceLanguageMatcher.ALL_WILDCARD),
            language = "en",
            availableLanguages = setOf("pt-BR", "pt", "en", "es", "all"),
        )
        assertTrue("pt-BR" in after)
        assertTrue("pt" in after)
        assertTrue("es" in after)
        assertTrue("all" in after)
        assertFalse("en" in after)
        assertFalse(SourceLanguageMatcher.ALL_WILDCARD in after)
    }

    @Test
    fun `categories have distinct stable keys`() {
        val keys = SourceFilterCategory.entries.map { it.key }.toSet()
        assertEquals(setOf("manga", "anime", "novel", "streaming"), keys)
    }
}
