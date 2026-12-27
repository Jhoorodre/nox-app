package eu.kanade.tachiyomi.ui.manga

import eu.kanade.translation.PersistedTranslationJob
import eu.kanade.translation.PersistedTranslationState
import eu.kanade.translation.TranslationQueueStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class Adendo12Bug1And2UnitTest {

    @Test
    fun `TranslationQueueStore O(1) index stays consistent across upsert update remove and clear`(@TempDir dir: Path) {
        val store = TranslationQueueStore(dir.resolve("queue.json").toFile())
        assertNull(store.findJob(1L))
        for (id in 1L..500L) {
            store.upsert(
                PersistedTranslationJob(
                    chapterId = id,
                    mangaId = 10L,
                    mangaTitle = "Bench_500",
                    chapterName = "Cap $id",
                    scanlator = null,
                    sourceId = 99L,
                    fromLangName = "EN",
                    toLangName = "PT",
                    state = if (id % 2L == 0L) PersistedTranslationState.COMPLETED else PersistedTranslationState.PENDING,
                ),
            )
        }
        val t0 = System.nanoTime()
        for (id in 1L..500L) {
            assertEquals("Cap $id", store.findJob(id)?.chapterName)
        }
        val lookupMs = (System.nanoTime() - t0) / 1_000_000.0
        assert(lookupMs < 200.0) { "Expected fast O(1) lookup, took ${lookupMs}ms" }

        store.updateProgress(1L, PersistedTranslationState.TRANSLATING, completedStagePages = 3, totalPages = 10)
        assertEquals(PersistedTranslationState.TRANSLATING, store.findJob(1L)?.state)
        assertEquals(3, store.findJob(1L)?.completedStagePages)

        store.remove(1L)
        assertNull(store.findJob(1L))

        val snap = store.snapshotByChapterId()
        assertEquals(499, snap.size)

        store.clearPendingAndPaused()
        assertEquals(250, store.snapshotByChapterId().size)
        assertNull(store.findJob(3L))
        assertEquals(PersistedTranslationState.COMPLETED, store.findJob(2L)?.state)
    }
}
