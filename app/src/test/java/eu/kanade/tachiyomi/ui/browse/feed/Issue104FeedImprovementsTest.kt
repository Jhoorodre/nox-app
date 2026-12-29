package eu.kanade.tachiyomi.ui.browse.feed

import eu.kanade.domain.feed.FeedPreferences
import eu.kanade.domain.feed.FeedSection
import eu.kanade.domain.feed.FeedSectionKind
import eu.kanade.domain.source.interactor.GetEnabledAnimeSources
import eu.kanade.domain.source.interactor.GetEnabledNovelSources
import eu.kanade.domain.source.interactor.GetEnabledSources
import eu.kanade.tachiyomi.data.backup.restore.restorers.BackupPreferenceSanitizer
import eu.kanade.tachiyomi.data.sync.SyncCategorySelectionDto
import eu.kanade.tachiyomi.data.sync.prefMatchesSelection
import eu.kanade.tachiyomi.extension.novel.NovelExtensionManager
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class Issue104FeedImprovementsTest {

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildVm(
        feedPrefs: FeedPreferences,
        sourceMap: Map<Long, CatalogueSource>,
        sourceTimeoutMs: Long? = null,
        batchTimeoutMs: Long? = null,
    ): FeedViewModel {
        val getEnabledSources = mockk<GetEnabledSources> { every { subscribe() } returns flowOf(emptyList()) }
        val getEnabledAnimeSources = mockk<GetEnabledAnimeSources> { every { subscribe() } returns flowOf(emptyList()) }
        val getEnabledNovelSources = mockk<GetEnabledNovelSources> { every { subscribe() } returns flowOf(emptyList()) }
        val getLibraryManga = mockk<GetLibraryManga> { coEvery { await() } returns emptyList() }
        val novelExtManager = mockk<NovelExtensionManager> {
            every { installedExtensions } returns MutableStateFlow(emptyList())
        }
        val sourceManager = mockk<SourceManager> {
            every { get(ofType<Long>()) } answers { sourceMap[firstArg<Long>()] }
        }
        val networkToLocalManga = mockk<NetworkToLocalManga> {
            coEvery { this@mockk.invoke(ofType<List<Manga>>()) } answers {
                firstArg<List<Manga>>().mapIndexed { idx, m -> m.copy(id = idx + 1L) }
            }
        }
        return FeedViewModel(
            getEnabledSources = getEnabledSources,
            getLibraryManga = getLibraryManga,
            getEnabledAnimeSources = getEnabledAnimeSources,
            getEnabledNovelSources = getEnabledNovelSources,
            novelExtensionManager = novelExtManager,
            sourceManager = sourceManager,
            networkToLocalManga = networkToLocalManga,
            feedPreferences = feedPrefs,
            ioDispatcher = Dispatchers.Default,
            sourceTimeoutMs = sourceTimeoutMs,
            batchTimeoutMs = batchTimeoutMs,
        )
    }

    @Test
    fun `default timeout is 45s and allowed options cover 15s to 120s`() {
        val prefs = FeedPreferences(InMemoryPreferenceStore())
        assertEquals(45, prefs.effectiveTimeoutSeconds())
        assertEquals(listOf(15, 30, 45, 60, 90, 120), FeedPreferences.ALLOWED_TIMEOUT_SECONDS)

        prefs.feedTimeoutSeconds.set(90)
        assertEquals(90, prefs.effectiveTimeoutSeconds())
        prefs.feedTimeoutSeconds.set(5)
        assertEquals(15, prefs.effectiveTimeoutSeconds())
        prefs.feedTimeoutSeconds.set(999)
        assertEquals(120, prefs.effectiveTimeoutSeconds())
    }

    @Test
    fun `retryRow reloads ONLY the failed row without calling sibling sources and guards double clicks`() = runBlocking {
        Dispatchers.setMain(Dispatchers.Default)
        val prefs = FeedPreferences(InMemoryPreferenceStore())
        prefs.save(
            listOf(
                FeedSection("rA", 1L, "Fonte A", "Manga", FeedSectionKind.LATEST),
                FeedSection("rB", 2L, "Fonte B", "Manga", FeedSectionKind.POPULAR),
                FeedSection("rC", 3L, "Fonte C", "Manga", FeedSectionKind.SEARCH, query = "fantasy"),
            ),
        )
        val callsA = AtomicInteger(0)
        val callsB = AtomicInteger(0)
        val callsC = AtomicInteger(0)
        val failC = AtomicBoolean(true)

        val srcA = fakeSource(1L, "Fonte A") {
            callsA.incrementAndGet()
            MangasPage(listOf(SManga.create().apply { url = "/a"; title = "Work A" }), false)
        }
        val srcB = fakeSource(2L, "Fonte B") {
            callsB.incrementAndGet()
            MangasPage(listOf(SManga.create().apply { url = "/b"; title = "Work B" }), false)
        }
        val srcC = fakeSource(3L, "Fonte C") {
            val n = callsC.incrementAndGet()
            if (failC.get()) {
                delay(400L)
                MangasPage(emptyList(), false)
            } else {
                delay(80L)
                MangasPage(listOf(SManga.create().apply { url = "/c$n"; title = "Work C Recovered" }), false)
            }
        }

        val vm = buildVm(prefs, mapOf(1L to srcA, 2L to srcB, 3L to srcC), sourceTimeoutMs = 150L)
        vm.load("Manga")

        val initial = withTimeout(3_000L) {
            vm.state.first { it is FeedViewModel.State.Success && !it.isRefreshing } as FeedViewModel.State.Success
        }
        assertEquals(listOf("rA", "rB", "rC"), initial.rows.map { it.rowKey })
        assertEquals(FeedViewModel.RowStatus.LOADED, initial.rows[0].status)
        assertEquals(FeedViewModel.RowStatus.LOADED, initial.rows[1].status)
        assertEquals(FeedViewModel.RowStatus.ERROR, initial.rows[2].status)
        assertTrue(initial.rows[2].isTimeout)
        assertEquals(1, initial.failedSources)

        // Now recover Fonte C and fire double-click retryRow twice rapidly
        failC.set(false)
        vm.retryRow("rC", "Manga")
        vm.retryRow("rC", "Manga") // Must be ignored by double-click guard

        val recovered = withTimeout(3_000L) {
            vm.state.first {
                it is FeedViewModel.State.Success &&
                    it.rows.firstOrNull { r -> r.rowKey == "rC" }?.status == FeedViewModel.RowStatus.LOADED
            } as FeedViewModel.State.Success
        }
        assertEquals(listOf("rA", "rB", "rC"), recovered.rows.map { it.rowKey })
        assertEquals(0, recovered.failedSources)
        assertEquals("Work A", recovered.rows[0].entries.single().title)
        assertEquals("Work B", recovered.rows[1].entries.single().title)
        assertEquals("Work C Recovered", recovered.rows[2].entries.single().title)
        // Siblings MUST NOT be reloaded!
        assertEquals(1, callsA.get())
        assertEquals(1, callsB.get())
        // Double click guard ensured only 1 retry call ran for C (total = initial 1 + retry 1 = 2)
        assertEquals(2, callsC.get())
        disposeVm(vm)
    }

    @Test
    fun `multiple rows from same extension keep unique identities and reorder inside active media`() {
        val prefs = FeedPreferences(InMemoryPreferenceStore())
        prefs.save(
            listOf(
                FeedSection("km-latest", 10L, "KuroMangas", "Manga", FeedSectionKind.LATEST),
                FeedSection("anime-interleaved", 99L, "Anime Interleaved", "Anime", FeedSectionKind.LATEST),
                FeedSection("km-popular", 10L, "KuroMangas", "Manga", FeedSectionKind.POPULAR),
                FeedSection("km-search", 10L, "KuroMangas", "Manga", FeedSectionKind.SEARCH, query = "Fantasia"),
                FeedSection("km-filter", 10L, "KuroMangas", "Manga", FeedSectionKind.SAVED_SEARCH, savedSearchName = "Aventura", filtersJson = "[{\"type\":\"Select\"}]"),
                FeedSection("other-latest", 20L, "Outra", "Manga", FeedSectionKind.LATEST),
            ),
        )
        assertEquals(5, prefs.sections().count { it.media == "Manga" })

        // Move km-popular UP across the interleaved Anime section -> swaps with km-latest!
        prefs.move("km-popular", -1, media = "Manga")
        val mangaOrder = prefs.sections().filter { it.media == "Manga" }.map { it.id }
        assertEquals(
            listOf("km-popular", "km-latest", "km-search", "km-filter", "other-latest"),
            mangaOrder,
        )

        // Update only km-search without touching siblings
        val updatedSearch = prefs.sections().first { it.id == "km-search" }.copy(query = "Isekai")
        prefs.replace(updatedSearch)
        assertEquals("Isekai", prefs.sections().first { it.id == "km-search" }.query)
        assertEquals(5, prefs.sections().count { it.media == "Manga" })

        // Remove only km-filter without affecting other KuroMangas rows
        prefs.remove("km-filter")
        assertEquals(
            listOf("km-popular", "km-latest", "km-search", "other-latest"),
            prefs.sections().filter { it.media == "Manga" }.map { it.id },
        )
        // Interleaved Anime section preserved untouched
        assertEquals(1, prefs.sections().count { it.media == "Anime" })
    }

    @Test
    fun `backup sanitizer validates pref_feed_timeout_seconds and sync maps all feed keys`() {
        assertTrue(BackupPreferenceSanitizer.evaluate("pref_feed_timeout_seconds", 45, BackupPreferenceSanitizer.Origin.PROJECT_NOX, null) is BackupPreferenceSanitizer.Decision.Accept)
        assertTrue(BackupPreferenceSanitizer.evaluate("pref_feed_timeout_seconds", 120, BackupPreferenceSanitizer.Origin.PROJECT_NOX, null) is BackupPreferenceSanitizer.Decision.Accept)
        assertTrue(BackupPreferenceSanitizer.evaluate("pref_feed_timeout_seconds", 0, BackupPreferenceSanitizer.Origin.PROJECT_NOX, null) is BackupPreferenceSanitizer.Decision.Reject)
        assertTrue(BackupPreferenceSanitizer.evaluate("pref_feed_timeout_seconds", 300, BackupPreferenceSanitizer.Origin.PROJECT_NOX, null) is BackupPreferenceSanitizer.Decision.Reject)
        assertTrue(BackupPreferenceSanitizer.evaluate("pref_feed_timeout_seconds", "bad", BackupPreferenceSanitizer.Origin.PROJECT_NOX, null) is BackupPreferenceSanitizer.Decision.Reject)
        assertTrue(BackupPreferenceSanitizer.evaluate("pref_feed_show_saved_searches", false, BackupPreferenceSanitizer.Origin.PROJECT_NOX, null) is BackupPreferenceSanitizer.Decision.Accept)

        val feedOnly = SyncCategorySelectionDto(
            appearanceTheme = false,
            accentColors = false,
            readerPrefs = false,
            playerPrefs = false,
            feedSavedSearches = true,
        )
        assertTrue(prefMatchesSelection("pref_hide_feed_tab", feedOnly))
        assertTrue(prefMatchesSelection("pref_feed_sections", feedOnly))
        assertTrue(prefMatchesSelection("pref_feed_show_saved_searches", feedOnly))
        assertTrue(prefMatchesSelection("pref_feed_timeout_seconds", feedOnly))
        assertTrue(prefMatchesSelection("pref_saved_searches", feedOnly))
        assertFalse(prefMatchesSelection("pref_app_theme", feedOnly))
    }

    private fun disposeVm(vm: FeedViewModel) {
        runCatching {
            val m = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("clear\$lifecycle_viewmodel")
            m.isAccessible = true
            m.invoke(vm)
        }
    }

    private fun fakeSource(
        id: Long,
        name: String,
        onFetch: suspend () -> MangasPage,
    ): CatalogueSource = object : CatalogueSource {
        override val id: Long = id
        override val name: String = name
        override val lang: String = "pt-BR"
        override val supportsLatest: Boolean = true
        override suspend fun getPopularManga(page: Int): MangasPage = onFetch()
        override suspend fun getLatestUpdates(page: Int): MangasPage = onFetch()
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage = onFetch()
        override fun getFilterList(): FilterList = FilterList()
        override suspend fun getMangaUpdate(manga: SManga, chapters: List<SChapter>, fetchDetails: Boolean, fetchChapters: Boolean): SMangaUpdate =
            throw UnsupportedOperationException()
        override suspend fun getPageList(chapter: SChapter): List<Page> = emptyList()
        @Deprecated("Deprecated")
        override fun fetchPopularManga(page: Int) = throw UnsupportedOperationException()
        @Deprecated("Deprecated")
        override fun fetchLatestUpdates(page: Int) = throw UnsupportedOperationException()
        @Deprecated("Deprecated")
        override fun fetchSearchManga(page: Int, query: String, filters: FilterList) = throw UnsupportedOperationException()
        @Deprecated("Deprecated")
        override fun fetchMangaDetails(manga: SManga) = throw UnsupportedOperationException()
        @Deprecated("Deprecated")
        override fun fetchChapterList(manga: SManga) = throw UnsupportedOperationException()
        @Deprecated("Deprecated")
        override fun fetchPageList(chapter: SChapter) = throw UnsupportedOperationException()
    }
}
