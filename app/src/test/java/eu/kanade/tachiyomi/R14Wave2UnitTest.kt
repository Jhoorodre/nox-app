package eu.kanade.tachiyomi

import eu.kanade.tachiyomi.data.sync.formatSyncPeerLabel
import eu.kanade.tachiyomi.data.sync.isRemoteRevisionNewer
import eu.kanade.tachiyomi.data.sync.normalizeEpochMs
import eu.kanade.tachiyomi.data.sync.resolveSyncChapterUpdatedAtMs
import eu.kanade.tachiyomi.data.sync.resolveSyncWorkUpdatedAtMs
import eu.kanade.tachiyomi.network.PREF_DOH_LIBREDNS
import eu.kanade.translation.model.TranslationBlock
import eu.kanade.translation.model.TranslationRegion
import eu.kanade.translation.model.resolvedCleanupPatches
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class R14Wave2UnitTest {

    @Test
    fun `normalizeEpochMs converts SQLDelight seconds to ms without shifting ms`() {
        assertEquals(0L, normalizeEpochMs(0L))
        assertEquals(0L, normalizeEpochMs(-5L))
        assertEquals(1_735_000_000_000L, normalizeEpochMs(1_735_000_000L))
        assertEquals(1_735_000_000_123L, normalizeEpochMs(1_735_000_000_123L))
    }

    @Test
    fun `isRemoteRevisionNewer resolves seconds vs ms and deterministic tie-breaks`() {
        // SQLite stored seconds (1735000000s), Desktop sent ms (1735000001000ms) -> remote is newer!
        assertTrue(isRemoteRevisionNewer(1_735_000_001_000L, "desk_a", 1_735_000_000L, "and_b"))
        // Older remote ms vs newer local seconds -> local wins
        assertFalse(isRemoteRevisionNewer(1_734_999_999_000L, "desk_a", 1_735_000_000L, "and_b"))
        // Exact same ms -> lamport tie-break
        assertTrue(isRemoteRevisionNewer(1_735_000_000_000L, "and_a", 1_735_000_000L, "desk_z", remoteLamport = 10, localLamport = 9))
        // Exact same ms & lamport -> deterministic deviceId tie-break
        assertTrue(isRemoteRevisionNewer(1_735_000_000_000L, "desk_z", 1_735_000_000L, "and_a", remoteLamport = 5, localLamport = 5))
        assertFalse(isRemoteRevisionNewer(1_735_000_000_000L, "and_a", 1_735_000_000L, "desk_z", remoteLamport = 5, localLamport = 5))
    }

    @Test
    fun `formatSyncPeerLabel appends short deviceId suffix without duplicating`() {
        val label = formatSyncPeerLabel("Desktop Linux", "desk_e0921fc219ee")
        assertEquals("Desktop Linux (c219ee)", label)
        assertEquals("Desktop Linux (c219ee)", formatSyncPeerLabel(label, "desk_e0921fc219ee"))
    }

    @Test
    fun `resolvedCleanupPatches strictly covers undersized measured top edge`() {
        val block = TranslationBlock(
            text = "GOOD MORNING!",
            translation = "BOM DIA!",
            x = 100f,
            y = 100f,
            width = 160f,
            height = 40f,
            symWidth = 12f,
            symHeight = 20f,
            angle = 0f,
            sourceRegions = listOf(TranslationRegion(100f, 100f, 160f, 40f)),
            // Undersized measured region clips top ascenders at y=106!
            sourceCleanupRegions = listOf(TranslationRegion(104f, 106f, 152f, 30f)),
        )
        val patch = block.resolvedCleanupPatches(1000f, 1600f).single()
        assertTrue(patch.region.y <= 100f - 7f, "Expected top padding <= 93, got ${patch.region.y}")
        assertTrue(patch.region.y + patch.region.height >= 140f + 7f, "Expected bottom padding >= 147, got ${patch.region.y + patch.region.height}")
        assertTrue(patch.region.x <= 100f - 4.2f, "Expected left padding <= 95.8, got ${patch.region.x}")
        assertTrue(patch.region.x + patch.region.width >= 260f + 4.2f, "Expected right padding >= 264.2, got ${patch.region.x + patch.region.width}")
    }

    @Test
    fun `resolveSyncWorkUpdatedAtMs avoids fabricating nowMs when favoriteModifiedAt is null`() {
        // Newly-synced manga with null favoriteModifiedAt and SQLDelight seconds lastModifiedAt
        assertEquals(
            1_735_000_000_000L,
            resolveSyncWorkUpdatedAtMs(
                favoriteModifiedAt = null,
                lastModifiedAt = 1_735_000_000L,
                dateAdded = 1_734_000_000_000L,
            ),
        )
        // Explicit favoriteModifiedAt newer than lastModifiedAt wins
        assertEquals(
            1_735_000_500_000L,
            resolveSyncWorkUpdatedAtMs(
                favoriteModifiedAt = 1_735_000_500_000L,
                lastModifiedAt = 1_735_000_000L,
                dateAdded = 1_734_000_000_000L,
            ),
        )
        // Both missing falls back to dateAdded, then 1L (never wall-clock nowMs)
        assertEquals(
            1_734_000_000_000L,
            resolveSyncWorkUpdatedAtMs(favoriteModifiedAt = null, lastModifiedAt = 0L, dateAdded = 1_734_000_000_000L),
        )
        assertEquals(1L, resolveSyncWorkUpdatedAtMs(favoriteModifiedAt = null, lastModifiedAt = 0L, dateAdded = 0L))
        assertEquals(1_735_000_002_000L, resolveSyncChapterUpdatedAtMs(lastModifiedAt = 0L, dateFetch = 1_735_000_002_000L))
        assertEquals(1L, resolveSyncChapterUpdatedAtMs(lastModifiedAt = 0L, dateFetch = 0L))
    }

    @Test
    fun `libredns doh provider constant is 13`() {
        assertEquals(13, PREF_DOH_LIBREDNS)
    }
}
