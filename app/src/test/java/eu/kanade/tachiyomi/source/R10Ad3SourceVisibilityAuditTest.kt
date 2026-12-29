package eu.kanade.tachiyomi.source

import eu.kanade.domain.extension.interactor.GetExtensionSources
import eu.kanade.domain.source.interactor.SourceVisibilityReason
import eu.kanade.domain.source.interactor.ToggleSource
import eu.kanade.domain.source.interactor.auditInstalledVsRegistered
import eu.kanade.domain.source.interactor.computeHiddenSourcesSummary
import eu.kanade.domain.source.model.ContentRating
import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import tachiyomi.core.common.preference.Preference
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.wrapAnimeSourceIfNeeded
import eu.kanade.tachiyomi.extension.collectNsfwSourceIds
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.source.model.Source as DomainSource

/**
 * Permanent regression suite for R10-AD3-01:
 * - Coexistence of Anime Fire 16.16, Animes Online CC 16.14 (+18), Muito Hentai 16.8 (+18),
 *   Rede Canais 16.7 alongside Muito Hentai Manga 1.6.2 (shared id 1062606379654091909L) and Tomato.
 * - Category-scoped disabled sources in GetExtensionSources & ToggleSource.
 * - NSFW source id isolation (never pollutes Manga positive id space).
 * - Disjoint HiddenSourcesSummary and auditInstalledVsRegistered reporting missing == 0.
 */
class R10Ad3SourceVisibilityAuditTest {

    private class FakeManga(
        override val id: Long,
        override val name: String,
        override val lang: String = "pt-BR",
    ) : Source {
        override val supportsLatest = true
        override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getLatestUpdates(page: Int) = MangasPage(emptyList(), false)
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList) = MangasPage(emptyList(), false)
        override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean) =
            throw UnsupportedOperationException()
        override suspend fun getPageList(chapter: SChapter): List<Page> = emptyList()
    }

    private class FakeAnime(
        override val id: Long,
        override val name: String,
        override val lang: String = "pt-BR",
    ) : AnimeHttpSource() {
        override val baseUrl = "https://example.invalid"
        override val supportsLatest = true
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

    private fun installedExt(
        name: String,
        pkg: String,
        versionName: String,
        versionCode: Long,
        isAnime: Boolean,
        isNsfw: Boolean,
        source: Source,
    ) = Extension.Installed(
        name = name,
        pkgName = pkg,
        versionName = versionName,
        versionCode = versionCode,
        libVersion = 16.0,
        lang = source.lang,
        isNsfw = isNsfw,
        isAnime = isAnime,
        sources = listOf(source),
        pkgFactory = null,
        icon = null,
        isShared = true,
    )

    @Test
    fun `all 4 reported anime extensions coexist with Muito Hentai Manga and Tomato`() {
        val mhId = 1_062_606_379_654_091_909L
        val tomatoId = 3_298_973_071_492_789_784L

        val animeFire = wrapAnimeSourceIfNeeded(FakeAnime(2_914_332_399_101_546_717L, "Anime Fire"))
        val animesOnline = wrapAnimeSourceIfNeeded(FakeAnime(7_386_550_303_236_826_765L, "Animes Online CC"))
        val muitoHentaiAnime = wrapAnimeSourceIfNeeded(FakeAnime(mhId, "Muito Hentai"))
        val redeCanais = wrapAnimeSourceIfNeeded(FakeAnime(8_004_061_694_306_867_646L, "Rede Canais"))
        val tomatoAnime = wrapAnimeSourceIfNeeded(FakeAnime(tomatoId, "Tomato"))

        val muitoHentaiManga = FakeManga(mhId, "Muito Hentai")
        val tomatoManga = FakeManga(tomatoId, "Tomato")

        val exts = listOf(
            installedExt("Anime Fire", "eu.kanade.tachiyomi.animeextension.pt.animefire", "16.16", 16, isAnime = true, isNsfw = false, animeFire),
            installedExt("Animes Online CC", "eu.kanade.tachiyomi.animeextension.pt.animesonlinecc", "16.14", 14, isAnime = true, isNsfw = true, animesOnline),
            installedExt("Muito Hentai", "eu.kanade.tachiyomi.animeextension.pt.muitohentai", "16.8", 8, isAnime = true, isNsfw = true, muitoHentaiAnime),
            installedExt("Rede Canais", "eu.kanade.tachiyomi.animeextension.pt.redecanais", "16.7", 7, isAnime = true, isNsfw = false, redeCanais),
            installedExt("Tomato", "eu.kanade.tachiyomi.animeextension.pt.tomato", "16.19", 19, isAnime = true, isNsfw = false, tomatoAnime),
            installedExt("Muito Hentai", "eu.kanade.tachiyomi.extension.pt.muitohentai", "1.6.2", 2, isAnime = false, isNsfw = true, muitoHentaiManga),
            installedExt("Tomato", "eu.kanade.tachiyomi.extension.pt.tomato", "1.6.2", 2, isAnime = false, isNsfw = false, tomatoManga),
        )

        val resolved = resolveRegisteredSources(exts.flatMap { it.sources })
        assertEquals(7, resolved.sources.size)
        assertTrue(resolved.sources[AnimeHttpSource.toAnimeSourceId(mhId)] is AnimeSource)
        assertFalse(resolved.sources[mhId] is AnimeSource)
        assertTrue(resolved.sources[AnimeHttpSource.toAnimeSourceId(tomatoId)] is AnimeSource)
        assertFalse(resolved.sources[tomatoId] is AnimeSource)

        val prefs = SourcePreferences(InMemoryPreferenceStore())
        prefs.contentRating.set(ContentRating.MIXED.ordinal)
        val reportMixed = auditInstalledVsRegistered(exts, emptyList(), resolved.sources.values.toList(), prefs)
        assertEquals(0, reportMixed.missingFromSourceManagerCount)
        assertTrue(reportMixed.entries.all { it.reason == SourceVisibilityReason.VISIBLE })

        // Switching to SAFE dynamically hides adult extensions without removing them from SourceManager.
        prefs.contentRating.set(ContentRating.SAFE.ordinal)
        val reportSafe = auditInstalledVsRegistered(exts, emptyList(), resolved.sources.values.toList(), prefs)
        assertEquals(0, reportSafe.missingFromSourceManagerCount)
        assertEquals(2, reportSafe.hiddenByCategory[SourceFilterCategory.ANIME]?.byContentRating)
        assertEquals(1, reportSafe.hiddenByCategory[SourceFilterCategory.MANGA]?.byContentRating)
    }

    @Test
    fun `nsfwSourceIds does not leak anime NSFW flag onto positive homonymous manga id`() {
        val sharedId = 5_555_666_777_888L
        val anime = wrapAnimeSourceIfNeeded(FakeAnime(sharedId, "Homonym"))
        val manga = FakeManga(sharedId, "Homonym")
        val nsfwIds = collectNsfwSourceIds(
            listOf(
                installedExt("Homonym", "eu.kanade.tachiyomi.animeextension.pt.homonym", "16.1", 1, isAnime = true, isNsfw = true, anime),
                installedExt("Homonym", "eu.kanade.tachiyomi.extension.pt.homonym", "1.1", 1, isAnime = false, isNsfw = false, manga),
            ),
        )
        assertTrue(AnimeHttpSource.toAnimeSourceId(sharedId) in nsfwIds)
        assertFalse(sharedId in nsfwIds)
    }

    @Test
    fun `GetExtensionSources and ToggleSource stay synchronized for anime category`() = runBlocking {
        val disabledMangaFlow = MutableStateFlow(emptySet<String>())
        val disabledAnimeFlow = MutableStateFlow(emptySet<String>())
        fun setPref(flow: MutableStateFlow<Set<String>>): Preference<Set<String>> = mockk {
            every { get() } answers { flow.value }
            every { set(any()) } answers { flow.value = firstArg() }
            every { changes() } returns flow
        }
        val disabledMangaPref = setPref(disabledMangaFlow)
        val disabledAnimePref = setPref(disabledAnimeFlow)
        val prefs = mockk<SourcePreferences> {
            every { disabledSources } returns disabledMangaPref
            every { disabledAnimeSources } returns disabledAnimePref
            every { disabledSourcesFor(SourceFilterCategory.MANGA) } returns disabledMangaPref
            every { disabledSourcesFor(SourceFilterCategory.ANIME) } returns disabledAnimePref
        }

        val mhAnime = wrapAnimeSourceIfNeeded(FakeAnime(1_062_606_379_654_091_909L, "Muito Hentai"))
        val mhManga = FakeManga(1_062_606_379_654_091_909L, "Muito Hentai")

        val extAnime = installedExt("Muito Hentai", "eu.kanade.tachiyomi.animeextension.pt.muitohentai", "16.8", 8, isAnime = true, isNsfw = true, mhAnime)
        val extManga = installedExt("Muito Hentai", "eu.kanade.tachiyomi.extension.pt.muitohentai", "1.6.2", 2, isAnime = false, isNsfw = true, mhManga)

        val getExtSources = GetExtensionSources(prefs)
        val toggle = ToggleSource(prefs)

        // Calling await WITHOUT explicit enable must invert against the target category (ANIME), not MANGA.
        toggle.await(mhAnime.id, category = SourceFilterCategory.ANIME)
        assertFalse(getExtSources.subscribe(extAnime).first().single().enabled)
        assertTrue(getExtSources.subscribe(extManga).first().single().enabled)
        assertTrue(mhAnime.id.toString() in disabledAnimeFlow.value)
        assertFalse(mhAnime.id.toString() in disabledMangaFlow.value)

        // Calling await again WITHOUT explicit enable must re-enable inside ANIME immediately.
        toggle.await(mhAnime.id, category = SourceFilterCategory.ANIME)
        assertTrue(getExtSources.subscribe(extAnime).first().single().enabled)
        assertTrue(getExtSources.subscribe(extManga).first().single().enabled)
        assertFalse(mhAnime.id.toString() in disabledAnimeFlow.value)
        assertFalse(mhAnime.id.toString() in disabledMangaFlow.value)
    }

    @Test
    fun `computeHiddenSourcesSummary keeps reasons disjoint and honors aniymox content warning`() {
        assertTrue(ExtensionLoader.isContentWarningNsfw(contentWarning = 2, legacyNsfw = 0))
        assertFalse(ExtensionLoader.isContentWarningNsfw(contentWarning = 1, legacyNsfw = 0))

        val sources = listOf(
            DomainSource(id = -10L, lang = "pt-BR", name = "Anime Safe Visible", supportsLatest = true, isStub = false, isAnime = true),
            DomainSource(id = -20L, lang = "pt-BR", name = "Anime Adult", supportsLatest = true, isStub = false, isAnime = true),
            DomainSource(id = -30L, lang = "pt-BR", name = "Anime Disabled", supportsLatest = true, isStub = false, isAnime = true),
            DomainSource(id = -40L, lang = "ja", name = "Anime Wrong Lang", supportsLatest = true, isStub = false, isAnime = true),
        )
        val summary = computeHiddenSourcesSummary(
            categorySources = sources,
            enabledLanguages = setOf("pt-BR"),
            disabledSources = setOf("-20", "-30"),
            allowsNsfw = false,
            nsfwSourceIds = setOf(-20L),
        )
        assertEquals(1, summary.byContentRating)
        assertEquals(1, summary.byDisabled)
        assertEquals(1, summary.byLanguage)
        assertEquals(3, summary.totalHidden)
    }
}
