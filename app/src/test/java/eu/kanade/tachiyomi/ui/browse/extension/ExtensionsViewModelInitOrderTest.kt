package eu.kanade.tachiyomi.ui.browse.extension

import android.app.Application
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.extension.interactor.GetAnimeExtensionsByType
import eu.kanade.domain.extension.interactor.GetExtensionsByType
import eu.kanade.domain.extension.model.Extensions
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.novel.NovelExtensionManager
import eu.kanade.tachiyomi.extension.novel.model.NovelExtension
import eu.kanade.tachiyomi.extension.novel.model.NovelPlugin
import eu.kanade.tachiyomi.ui.browse.anime.AnimeExtensionsViewModel
import eu.kanade.tachiyomi.ui.browse.novel.NovelsViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton

@OptIn(ExperimentalCoroutinesApi::class)
class ExtensionsViewModelInitOrderTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val mockApp = mockk<Application>(relaxed = true)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        Injekt.addSingleton<Application>(mockApp)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun awaitCount(timeoutMs: Long = 2000L, predicate: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            delay(20L)
        }
        return predicate()
    }

    @Test
    fun `ExtensionsViewModel initializes category flows before init block emits`() = runBlocking {
        val uncaught = mutableListOf<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            val prefs = mockk<SourcePreferences>(relaxed = true)
            val basePrefs = mockk<BasePreferences>(relaxed = true)
            every { basePrefs.extensionInstaller.changes() } returns emptyFlow()
            val extManager = mockk<ExtensionManager>(relaxed = true)
            every { extManager.installedExtensionsFlow } returns MutableStateFlow(emptyList())
            every { extManager.availableExtensionsFlow } returns MutableStateFlow(emptyList())
            every { extManager.untrustedExtensionsFlow } returns MutableStateFlow(emptyList())
            every { extManager.isRefreshingAvailableFlow } returns MutableStateFlow(false)

            val fakeInstalled = mockk<Extension.Installed>(relaxed = true)
            every { fakeInstalled.pkgName } returns "eu.kanade.tachiyomi.extension.pt.fake"
            every { fakeInstalled.name } returns "Fake Manga"
            every { fakeInstalled.lang } returns "pt-BR"
            every { fakeInstalled.hasUpdate } returns false
            every { fakeInstalled.isObsolete } returns false
            val getExt = mockk<GetExtensionsByType>()
            every { getExt.subscribe() } returns MutableStateFlow(
                Extensions(emptyList(), listOf(fakeInstalled), emptyList(), emptyList()),
            )

            val vm = ExtensionsViewModel(
                preferences = prefs,
                basePreferences = basePrefs,
                extensionManager = extManager,
                getExtensions = getExt,
            )
            assertTrue(awaitCount { vm.installedCategoryCount.value == 1 })
            assertEquals(1, vm.installedCategoryCount.value)
            assertTrue(uncaught.isEmpty(), "Unexpected uncaught errors: $uncaught")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
        }
    }

    @Test
    fun `AnimeExtensionsViewModel initializes category flows before init block emits`() = runBlocking {
        val uncaught = mutableListOf<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            val prefs = mockk<SourcePreferences>(relaxed = true)
            val basePrefs = mockk<BasePreferences>(relaxed = true)
            every { basePrefs.extensionInstaller.changes() } returns emptyFlow()
            val extManager = mockk<ExtensionManager>(relaxed = true)
            every { extManager.installedExtensionsFlow } returns MutableStateFlow(emptyList())
            every { extManager.availableExtensionsFlow } returns MutableStateFlow(emptyList())
            every { extManager.untrustedExtensionsFlow } returns MutableStateFlow(emptyList())
            every { extManager.isRefreshingAvailableFlow } returns MutableStateFlow(false)

            val fakeInstalled = mockk<Extension.Installed>(relaxed = true)
            every { fakeInstalled.pkgName } returns "eu.kanade.tachiyomi.animeextension.pt.fake"
            every { fakeInstalled.name } returns "Fake Anime"
            every { fakeInstalled.lang } returns "pt-BR"
            every { fakeInstalled.hasUpdate } returns false
            every { fakeInstalled.isObsolete } returns false
            val getExt = mockk<GetAnimeExtensionsByType>()
            every { getExt.subscribe() } returns MutableStateFlow(
                Extensions(emptyList(), listOf(fakeInstalled), emptyList(), emptyList()),
            )

            val vm = AnimeExtensionsViewModel(
                preferences = prefs,
                basePreferences = basePrefs,
                extensionManager = extManager,
                getExtensions = getExt,
            )
            assertTrue(awaitCount { vm.installedCategoryCount.value == 1 })
            assertEquals(1, vm.installedCategoryCount.value)
            assertTrue(uncaught.isEmpty(), "Unexpected uncaught errors: $uncaught")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
        }
    }

    @Test
    fun `NovelsViewModel initializes category flows before init block emits`() = runBlocking {
        val uncaught = mutableListOf<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }
        try {
            val prefs = mockk<SourcePreferences>(relaxed = true)
            every { prefs.enabledNovelLanguages.changes() } returns flowOf(setOf("pt-BR"))
            val manager = mockk<NovelExtensionManager>(relaxed = true)
            every { manager.loadPendingBatchQueue() } returns null
            val plugin = NovelPlugin(
                id = "pt.fake.novel",
                name = "Fake Novel",
                lang = "pt-BR",
                url = "https://example.invalid/plugin.js",
            )
            val installed = NovelExtension.Installed(
                plugin = plugin,
                localPath = "/tmp/fake.js",
                sources = emptyList(),
            )
            every { manager.installedExtensions } returns MutableStateFlow(listOf(installed))
            every { manager.availableExtensions } returns MutableStateFlow(emptyList())
            every { manager.isRefreshing } returns MutableStateFlow(false)
            every { manager.lastSyncError } returns MutableStateFlow(null)

            val vm = NovelsViewModel(
                manager = manager,
                preferences = prefs,
                appContext = mockApp,
            )
            assertTrue(awaitCount { vm.installedCategoryCount.value == 1 })
            assertEquals(1, vm.installedCategoryCount.value)
            assertTrue(uncaught.isEmpty(), "Unexpected uncaught errors: $uncaught")
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
        }
    }
}
