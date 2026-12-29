package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import androidx.paging.PagingSource
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.network.ExtensionCompatibilityException
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.CacheControl
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.data.source.BaseSourcePagingSource
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.source.service.SourceManager
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.Continuation

@OptIn(ExperimentalCoroutinesApi::class)
class Issue93AnimeSearchRegressionTest {

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `RequestsKt exposes extensions-lib 16 suspend get and post methods with exact JVM descriptors`() {
        val clazz = Class.forName("eu.kanade.tachiyomi.network.RequestsKt")

        val getStringDefault = clazz.getMethod(
            "get\$default",
            OkHttpClient::class.java,
            String::class.java,
            Headers::class.java,
            CacheControl::class.java,
            Continuation::class.java,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )
        assertNotNull(getStringDefault)

        val getHttpUrlDefault = clazz.getMethod(
            "get\$default",
            OkHttpClient::class.java,
            HttpUrl::class.java,
            Headers::class.java,
            CacheControl::class.java,
            Continuation::class.java,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )
        assertNotNull(getHttpUrlDefault)

        val postStringDefault = clazz.getMethod(
            "post\$default",
            OkHttpClient::class.java,
            String::class.java,
            Headers::class.java,
            RequestBody::class.java,
            CacheControl::class.java,
            Continuation::class.java,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )
        assertNotNull(postStringDefault)

        val postHttpUrlDefault = clazz.getMethod(
            "post\$default",
            OkHttpClient::class.java,
            HttpUrl::class.java,
            Headers::class.java,
            RequestBody::class.java,
            CacheControl::class.java,
            Continuation::class.java,
            Int::class.javaPrimitiveType,
            Any::class.java,
        )
        assertNotNull(postHttpUrlDefault)
    }

    @Test
    fun `global search isolates NoSuchMethodError without retrying or breaking sibling sources`(): Unit = runBlocking {
        Dispatchers.setMain(Dispatchers.Default)

        val incompatibleCalls = AtomicInteger(0)
        val healthySource = FakeSource(
            id = 1L,
            name = "HealthyAnime",
            lang = "pt-BR",
            onSearch = { _, query, _ ->
                MangasPage(
                    listOf(
                        SManga.create().apply {
                            url = "/anime/$query"
                            title = "Result $query"
                        },
                    ),
                    hasNextPage = false,
                )
            },
        )
        val incompatibleSource = FakeSource(
            id = 2L,
            name = "BrokenExt16",
            lang = "pt-BR",
            onSearch = { _, _, _ ->
                incompatibleCalls.incrementAndGet()
                throw NoSuchMethodError("No static method get\$default in RequestsKt")
            },
        )
        val ioErrorSource = FakeSource(
            id = 3L,
            name = "OfflineSource",
            lang = "pt-BR",
            onSearch = { _, _, _ ->
                throw IOException("Network unreachable")
            },
        )

        val viewModel = createViewModel(
            sources = listOf(healthySource, incompatibleSource, ioErrorSource),
            ioDispatcher = Dispatchers.Default,
        )
        viewModel.updateSearchQuery("bleach")
        viewModel.search()

        withTimeout(15_000L) {
            viewModel.state.first { it.total == 3 && it.progress == 3 }
        }

        val items = viewModel.state.value.items
        val healthyResult = items[healthySource].shouldBeInstanceOf<SearchItemResult.Success>()
        healthyResult.result.size shouldBe 1

        val compatResult = items[incompatibleSource].shouldBeInstanceOf<SearchItemResult.Error>()
        val compatErr = compatResult.throwable.shouldBeInstanceOf<ExtensionCompatibilityException>()
        compatErr.sourceName shouldBe "BrokenExt16"
        compatErr.technicalDetail.contains("NoSuchMethodError") shouldBe true
        incompatibleCalls.get() shouldBe 1

        items[ioErrorSource].shouldBeInstanceOf<SearchItemResult.Error>()
    }

    @Test
    fun `BaseSourcePagingSource isolates LinkageError and rethrows CancellationException`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val networkToLocal = mockk<NetworkToLocalManga>()
        coEvery { networkToLocal.invoke(any<List<tachiyomi.domain.manga.model.Manga>>()) } answers {
            firstArg<List<tachiyomi.domain.manga.model.Manga>>()
        }

        val badSource = FakeSource(
            id = 10L,
            name = "LinkageFailSource",
            lang = "pt-BR",
            onSearch = { _, _, _ -> MangasPage(emptyList(), false) },
        )
        val linkagePaging = object : BaseSourcePagingSource(badSource, networkToLocal) {
            override suspend fun requestNextPage(currentPage: Int): MangasPage {
                throw NoSuchMethodError("Missing method in RequestsKt")
            }
        }
        val errResult = linkagePaging.load(PagingSource.LoadParams.Refresh(1L, 20, false))
        val loadErr = errResult.shouldBeInstanceOf<PagingSource.LoadResult.Error<Long, tachiyomi.domain.manga.model.Manga>>()
        loadErr.throwable.shouldBeInstanceOf<ExtensionCompatibilityException>()

        val cancelPaging = object : BaseSourcePagingSource(badSource, networkToLocal) {
            override suspend fun requestNextPage(currentPage: Int): MangasPage {
                throw CancellationException("Cancelled by user")
            }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking {
                cancelPaging.load(PagingSource.LoadParams.Refresh(1L, 20, false))
            }
        }
    }

    private fun createViewModel(
        sources: List<Source>,
        ioDispatcher: CoroutineDispatcher,
    ): SearchViewModel {
        val enabledLangsPref = mockPref(setOf("pt-BR"))
        val emptySetPref = mockPref(emptySet<String>())
        val filterStatePref = mockPref(false)

        val sourcePreferences = mockk<SourcePreferences> {
            every { enabledLanguages } returns enabledLangsPref
            every { installedSourceLanguages(any()) } returns enabledLangsPref
            every { disabledSources } returns emptySetPref
            every { disabledSourcesFor(any()) } returns emptySetPref
            every { pinnedSources } returns emptySetPref
            every { globalSearchFilterState } returns filterStatePref
            every { contentRatingValue() } returns eu.kanade.domain.source.model.ContentRating.MIXED
        }
        val sourceManager = mockk<SourceManager> {
            every { getAll() } returns sources
            every { this@mockk.sources } returns flowOf(sources)
        }
        val extensionManager = mockk<ExtensionManager> {
            every { installedExtensionsFlow } returns MutableStateFlow(emptyList())
            every { isSourceNsfw(any()) } returns false
        }
        val networkToLocalManga = mockk<NetworkToLocalManga>()
        coEvery {
            networkToLocalManga.invoke(any<List<tachiyomi.domain.manga.model.Manga>>())
        } answers { firstArg<List<tachiyomi.domain.manga.model.Manga>>() }
        val getManga = mockk<GetManga> {
            every { subscribe(any(), any()) } returns flowOf(null)
        }

        return object : SearchViewModel(
            initialState = State(),
            sourcePreferences = sourcePreferences,
            sourceManager = sourceManager,
            extensionManager = extensionManager,
            networkToLocalManga = networkToLocalManga,
            getManga = getManga,
            preferences = sourcePreferences,
            ioDispatcher = ioDispatcher,
        ) {}
    }

    private fun <T> mockPref(value: T): Preference<T> {
        return mockk {
            every { get() } returns value
            every { changes() } returns flowOf(value)
        }
    }

    private class FakeSource(
        override val id: Long,
        override val name: String,
        override val lang: String,
        private val onSearch: suspend (Int, String, FilterList) -> MangasPage,
    ) : Source {
        override val supportsLatest: Boolean = true
        override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(emptyList(), false)
        override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(emptyList(), false)
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
            onSearch(page, query, filters)
        override suspend fun getMangaUpdate(
            manga: SManga,
            chapters: List<SChapter>,
            fetchDetails: Boolean,
            fetchChapters: Boolean,
        ): SMangaUpdate = SMangaUpdate(manga, chapters)
        override suspend fun getPageList(chapter: SChapter): List<Page> = emptyList()
    }
}
