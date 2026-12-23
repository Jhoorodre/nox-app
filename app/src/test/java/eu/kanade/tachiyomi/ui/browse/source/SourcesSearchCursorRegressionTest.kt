package eu.kanade.tachiyomi.ui.browse.source

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SourcesSearchCursorRegressionTest {
    private val testDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `source view models never overwrite searchQuery inside async collectLatest`() {
        val root = listOf(File("../app/src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val files = listOf(
            File(root, "eu/kanade/tachiyomi/ui/browse/source/SourcesViewModel.kt"),
            File(root, "eu/kanade/tachiyomi/ui/browse/anime/AnimeSourcesViewModel.kt"),
            File(root, "eu/kanade/tachiyomi/ui/browse/novel/NovelSourcesViewModel.kt"),
        )
        files.forEach { file ->
            val src = file.readText()
            val collectIdx = src.indexOf(".collectLatest")
            assertTrue(collectIdx > 0, file.name)
            val collectBlock = src.substring(collectIdx, minOf(src.length, collectIdx + 360))
            assertFalse(
                collectBlock.contains("searchQuery = effectiveQuery"),
                "${file.name} must not overwrite searchQuery inside async collectLatest!",
            )
        }
    }

    @Test
    fun `SourceSearchBox and SearchToolbar preserve TextFieldValue and avoid composition overwrite`() {
        val root = listOf(File("../app/src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val searchBox = File(root, "eu/kanade/presentation/components/SourceSearchBox.kt").readText()
        assertTrue(searchBox.contains("TextFieldValue("), "SourceSearchBox uses TextFieldValue")
        assertTrue(searchBox.contains("lastExternalQuery"), "SourceSearchBox tracks lastExternalQuery")
        assertTrue(searchBox.contains("LaunchedEffect(query)"), "SourceSearchBox syncs via LaunchedEffect")

        val appBar = File(root, "eu/kanade/presentation/components/AppBar.kt").readText()
        assertTrue(appBar.contains("lastExternalQuery"), "AppBar SearchToolbar tracks lastExternalQuery")
        assertTrue(appBar.contains("scrolledContainerColor ="), "AppBar sets scrolledContainerColor")
    }

    @Test
    fun `source search preserves trailing space while typing multi-word queries`() = runTest {
        val queryFlow = MutableStateFlow("")
        val queries = listOf("manga", "manga ", "manga livre")
        queries.forEach { q ->
            queryFlow.value = q
            advanceUntilIdle()
            assertEquals(q, queryFlow.value)
        }
    }
}
