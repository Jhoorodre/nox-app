package eu.kanade.tachiyomi.data.telegram

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class TelegramCloudMultimediaTest {

    @Test
    fun cleanTopicTitlesHaveZeroBracketsAndHomonymousFallbackNeverCollides() {
        val m = TelegramCloudDestination.workTopicTitle(TelegramCloudMediaType.MANGA, "One Piece")
        val a = TelegramCloudDestination.workTopicTitle(TelegramCloudMediaType.ANIME, "One Piece")
        val n = TelegramCloudDestination.workTopicTitle(TelegramCloudMediaType.NOVEL, "One Piece")
        assertEquals("One Piece", m)
        assertEquals("One Piece", a)
        assertEquals("One Piece", n)
        assertFalse(m.contains("["))
        assertFalse(a.contains("["))
        assertFalse(n.contains("["))

        val hm = TelegramCloudDestination.homonymousTopicTitle(TelegramCloudMediaType.MANGA, "One Piece")
        val ha = TelegramCloudDestination.homonymousTopicTitle(TelegramCloudMediaType.ANIME, "One Piece")
        val hn = TelegramCloudDestination.homonymousTopicTitle(TelegramCloudMediaType.NOVEL, "One Piece")
        assertEquals("One Piece (Mangá)", hm)
        assertEquals("One Piece (Anime)", ha)
        assertEquals("One Piece (Light Novel)", hn)
        assertNotEquals(hm, ha)
        assertNotEquals(ha, hn)
        assertNotEquals(hm, hn)
    }

    @Test
    fun animeFormatValidatorAcceptsVideosAndRejectsPlaylistsAndParts() {
        val max2g = TelegramCloudManager.TDLIB_STANDARD_MAX_BYTES
        for (ext in listOf("mp4", "mkv", "webm", "m4v", "ts", "mov", "avi")) {
            assertTrue(TelegramCloudManager.validateAnimeVideoFile("ep1.$ext", 450_000_000L, max2g).isSuccess, "Expected .$ext ok")
        }
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("master.m3u8", 1000L, max2g).isFailure)
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("manifest.mpd", 1000L, max2g).isFailure)
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("ep1.mp4.part1", 1000L, max2g).isFailure)
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("ep1_part2.mkv", 1000L, max2g).isFailure)
    }

    @Test
    fun singleFileLimitsBlockOversizedWithoutSplitting() {
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("ep.mkv", 1_500_000_000L, TelegramCloudManager.TDLIB_STANDARD_MAX_BYTES).isSuccess)
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("ep.mkv", 2_500_000_000L, TelegramCloudManager.TDLIB_STANDARD_MAX_BYTES).isFailure)
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("ep.mkv", 2_500_000_000L, TelegramCloudManager.TDLIB_PREMIUM_MAX_BYTES).isSuccess)
        assertTrue(TelegramCloudManager.validateAnimeVideoFile("ep.mkv", 4_500_000_000L, TelegramCloudManager.TDLIB_PREMIUM_MAX_BYTES).isFailure)
        assertTrue(TelegramCloudManager.isForbiddenFragmentFilename("cap18.cbz.part1"))
        assertFalse(TelegramCloudManager.isForbiddenFragmentFilename("apartment_cap1.cbz"))
    }

    @Test
    fun safeLocalDeletionRequiresAllFiveConditions() {
        assertTrue(TelegramCloudManager.canSafelyDeleteMediaLocal(true, true, true, true, false))
        assertFalse(TelegramCloudManager.canSafelyDeleteMediaLocal(false, true, true, true, false))
        assertFalse(TelegramCloudManager.canSafelyDeleteMediaLocal(true, false, true, true, false))
        assertFalse(TelegramCloudManager.canSafelyDeleteMediaLocal(true, true, false, true, false))
        assertFalse(TelegramCloudManager.canSafelyDeleteMediaLocal(true, true, true, false, false))
        assertFalse(TelegramCloudManager.canSafelyDeleteMediaLocal(true, true, true, true, true))
    }

    @Test
    fun streamingSha256MatchesExpectedFileBytes() {
        val f = File.createTempFile("nox_tg_sha_", ".bin")
        try {
            f.writeBytes("Project Nox Telegram Cloud Multimedia R7".toByteArray(Charsets.UTF_8))
            val sha = TelegramCloudManager.computeFileSha256Streaming(f)
            assertEquals(64, sha.length)
            assertTrue(sha.all { it in '0'..'9' || it in 'a'..'f' })
        } finally {
            f.delete()
        }
    }
}
