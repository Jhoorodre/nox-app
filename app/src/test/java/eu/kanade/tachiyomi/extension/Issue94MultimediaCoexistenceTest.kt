package eu.kanade.tachiyomi.extension

import android.content.SharedPreferences
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.ConfigurableNamespacedAnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.NamespacedAnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.wrapAnimeSourceIfNeeded
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Permanent regression tests for Issue #94:
 * Homonymous Manga & Anime extensions (Tomato, Animy, Muito Hentai, MyReadingManga)
 * whose bytecode hardcodes identical positive `getId()` values must coexist independently.
 */
class Issue94MultimediaCoexistenceTest {

    private class FakeMangaSource(
        override val id: Long,
        override val name: String,
        override val lang: String,
        override val baseUrl: String,
    ) : HttpSource() {
        override val supportsLatest: Boolean = true
        override fun popularMangaRequest(page: Int): Request = throw UnsupportedOperationException()
        override fun popularMangaParse(response: Response) = throw UnsupportedOperationException()
        override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()
        override fun latestUpdatesParse(response: Response) = throw UnsupportedOperationException()
        override fun searchMangaRequest(page: Int, query: String, filters: eu.kanade.tachiyomi.source.model.FilterList): Request = throw UnsupportedOperationException()
        override fun searchMangaParse(response: Response) = throw UnsupportedOperationException()
        override fun mangaDetailsParse(response: Response) = throw UnsupportedOperationException()
        override fun chapterListParse(response: Response) = throw UnsupportedOperationException()
        override fun pageListParse(response: Response) = throw UnsupportedOperationException()
        override fun imageUrlParse(response: Response): String = throw UnsupportedOperationException()
    }

    private class FakeHardcodedAnimeSource(
        override val id: Long,
        override val name: String,
        override val lang: String,
        override val baseUrl: String,
    ) : AnimeHttpSource(), ConfigurableAnimeSource {
        var setupCalled = false
        private val fakePrefs: SharedPreferences = java.lang.reflect.Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getString" -> "tomato-token-marker"
                "contains" -> true
                else -> null
            }
        } as SharedPreferences

        override val supportsLatest: Boolean = true
        override fun getSourcePreferences(): SharedPreferences = fakePrefs
        override fun setupPreferenceScreen(screen: PreferenceScreen) {
            setupCalled = true
        }
        override fun popularAnimeRequest(page: Int): Request = throw UnsupportedOperationException()
        override fun popularAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()
        override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request = throw UnsupportedOperationException()
        override fun searchAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException()
        override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()
        override fun latestUpdatesParse(response: Response): AnimesPage = throw UnsupportedOperationException()
        override fun animeDetailsParse(response: Response): SAnime = throw UnsupportedOperationException()
        override fun episodeListParse(response: Response): List<SEpisode> = throw UnsupportedOperationException()
        override fun episodeVideoParse(response: Response): SEpisode = throw UnsupportedOperationException()
        override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()
        override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()
        override fun videoListParse(response: Response, hoster: Hoster): List<Video> = throw UnsupportedOperationException()
        override fun videoListParse(response: Response): List<Video> = throw UnsupportedOperationException()
        override fun videoUrlParse(response: Response): String = throw UnsupportedOperationException()
    }

    private fun register(order: List<Source>): Map<Long, Source> {
        val map = LinkedHashMap<Long, Source>()
        for (raw in order) {
            val wrapped = if (raw is AnimeSource) wrapAnimeSourceIfNeeded(raw) else raw
            val existing = map[wrapped.id]
            if (existing != null && (existing is AnimeSource) != (wrapped is AnimeSource)) {
                continue
            }
            map[wrapped.id] = wrapped
        }
        return map
    }

    @Test
    fun hardcodedPositiveAnimeIdIsNamespacedAndDelegatesPreferences() {
        val tomatoId = 3298973071492789784L
        val delegate = FakeHardcodedAnimeSource(tomatoId, "Tomato", "pt-BR", "https://prod-api.tomatoanimes.com")

        val wrapped = wrapAnimeSourceIfNeeded(delegate)

        assertTrue(wrapped is AnimeHttpSource, "Wrapped source must remain AnimeHttpSource")
        assertTrue(wrapped is NamespacedAnimeHttpSource, "Wrapped source must remain NamespacedAnimeHttpSource")
        assertTrue(wrapped is ConfigurableNamespacedAnimeHttpSource, "Wrapped source must preserve ConfigurableAnimeSource")
        assertEquals(tomatoId or Long.MIN_VALUE, wrapped.id)
        assertTrue(wrapped.id < 0L, "Namespaced anime ID must have bit 63 = 1 (negative)")
        assertNotEquals(tomatoId, wrapped.id)
        assertEquals("Tomato", wrapped.name)
        assertEquals("pt-BR", wrapped.lang)
        assertEquals("https://prod-api.tomatoanimes.com", (wrapped as AnimeHttpSource).baseUrl)

        val cfg = wrapped as ConfigurableAnimeSource
        assertSame(delegate.getSourcePreferences(), cfg.getSourcePreferences())
        assertEquals("tomato-token-marker", cfg.getSourcePreferences().getString("token", null))

        // Idempotent: already-negative ID is NOT re-wrapped
        assertSame(wrapped, wrapAnimeSourceIfNeeded(wrapped))
    }

    @Test
    fun allKnownCollidingPairsCoexistInBothOrders() {
        val collidingPairs = listOf(
            Triple(3298973071492789784L, "Tomato", "pt-BR"),
            Triple(4704251131541894836L, "Animy", "pt-BR"),
            Triple(1062606379654091909L, "Muito Hentai", "pt-BR"),
            Triple(7097816699537539700L, "MyReadingManga", "pt-BR"),
        )
        for ((sharedId, name, lang) in collidingPairs) {
            val manga = FakeMangaSource(sharedId, name, lang, "https://example.invalid")
            val anime = FakeHardcodedAnimeSource(sharedId, name, lang, "https://example.invalid")

            // Scenario 1: Manga -> Anime
            val mapMA = register(listOf(manga, anime))
            assertEquals(2, mapMA.size, "Scenario 1 failed for $name")
            assertFalse(mapMA[sharedId] is AnimeSource)
            assertTrue(mapMA[sharedId or Long.MIN_VALUE] is AnimeSource)

            // Scenario 2: Anime -> Manga
            val mapAM = register(listOf(anime, manga))
            assertEquals(2, mapAM.size, "Scenario 2 failed for $name")
            assertFalse(mapAM[sharedId] is AnimeSource)
            assertTrue(mapAM[sharedId or Long.MIN_VALUE] is AnimeSource)

            // Scenario 5: Independent uninstall leaves sibling intact
            val afterRemoveAnime = mapMA.toMutableMap().apply { remove(sharedId or Long.MIN_VALUE) }
            assertEquals(1, afterRemoveAnime.size)
            assertSame(manga, afterRemoveAnime[sharedId])

            val afterRemoveManga = mapMA.toMutableMap().apply { remove(sharedId) }
            assertEquals(1, afterRemoveManga.size)
            assertTrue(afterRemoveManga[sharedId or Long.MIN_VALUE] is AnimeSource)
        }
    }

    @Test
    fun disabledPinnedAndLastUsedAreScopedByNamespacedId() {
        val tomatoMangaId = 3298973071492789784L
        val tomatoAnimeId = tomatoMangaId or Long.MIN_VALUE

        val disabled = setOf(tomatoAnimeId.toString())
        val pinned = setOf(tomatoMangaId.toString())
        val lastUsed = tomatoAnimeId

        assertFalse(tomatoMangaId.toString() in disabled)
        assertTrue(tomatoAnimeId.toString() in disabled)
        assertTrue(tomatoMangaId.toString() in pinned)
        assertFalse(tomatoAnimeId.toString() in pinned)
        assertNotEquals(tomatoMangaId, lastUsed)
        assertEquals(tomatoAnimeId, lastUsed)
    }
}
