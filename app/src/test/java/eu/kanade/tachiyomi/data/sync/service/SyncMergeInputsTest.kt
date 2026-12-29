package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The sync decisions compare the merge result with its inputs, so merging must not edit them (#97). */
class SyncMergeInputsTest {

    private val service = object : SyncService(mockk<SyncPreferences>(relaxed = true)) {
        override suspend fun doSync(local: Backup): Backup? = null

        fun merge(local: Backup, remote: Backup): Backup = mergeSyncData(local, remote)
    }

    private fun backup(modified: Long, page: Long) = Backup(
        backupManga = listOf(
            BackupManga(
                source = 1L,
                url = "manga",
                chapters = listOf(BackupChapter(url = "chapter", name = "1", lastPageRead = page)),
                lastModifiedAt = modified,
            ),
        ),
    )

    private fun Backup.page() = backupManga.single().chapters.single().lastPageRead

    @Test
    fun `newer local entry still detects remote progress`() {
        val local = backup(modified = 20, page = 5)
        val remote = backup(modified = 10, page = 40)

        val merged = service.merge(local, remote)

        assertEquals(5L, local.page())
        assertFalse(service.hasSameContent(merged, local))
    }

    @Test
    fun `newer remote entry still detects local progress`() {
        val local = backup(modified = 10, page = 40)
        val remote = backup(modified = 20, page = 5)

        val merged = service.merge(local, remote)

        assertEquals(5L, remote.page())
        assertFalse(service.hasSameContent(merged, remote))
    }

    @Test
    fun `identical sides need neither restore nor upload`() {
        val merged = service.merge(backup(10, 7), backup(10, 7))

        assertTrue(service.hasSameContent(merged, backup(10, 7)))
    }
}
