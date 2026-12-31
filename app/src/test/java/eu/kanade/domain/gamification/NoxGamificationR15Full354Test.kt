package eu.kanade.domain.gamification

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * R15 §18–§19: Permanent 20-point validation suite covering ALL 354 achievements
 * (176 legacy + 178 R15 expansion), 10 categories, 9 rarities (incl. CELESTIAL, DIVINE, IMPOSSIBLE),
 * strict uniqueness, threshold/XP invariants, secret flags, and event-path monotonicity.
 */
class NoxGamificationR15Full354Test {

    @Test
    fun `catalog has at least 354 unique valid achievements covering all reference buckets`() {
        val all = NoxGamificationManager.ACHIEVEMENTS
        assertTrue(all.size >= 354, "Expected >= 354 achievements, got ${all.size}")
        assertEquals(all.size, all.map { it.id }.toSet().size, "Achievement IDs must be strictly unique")

        val byCat = all.groupingBy { it.category }.eachCount()
        assertTrue((byCat[AchievementCategory.MANGA] ?: 0) >= 50)
        assertTrue((byCat[AchievementCategory.ANIME] ?: 0) >= 50)
        assertTrue((byCat[AchievementCategory.NOVEL] ?: 0) >= 40)
        assertTrue((byCat[AchievementCategory.STREAMING] ?: 0) >= 50)
        assertTrue((byCat[AchievementCategory.TRANSLATION] ?: 0) >= 20)
        assertTrue((byCat[AchievementCategory.EXPLORATION] ?: 0) >= 20)
        assertTrue((byCat[AchievementCategory.DOWNLOADS] ?: 0) >= 15)
        assertTrue((byCat[AchievementCategory.SYNC] ?: 0) >= 15)
        assertTrue((byCat[AchievementCategory.SECRET] ?: 0) >= 25)

        val rarities = all.map { it.rarity }.toSet()
        assertTrue(AchievementRarity.COMMON in rarities)
        assertTrue(AchievementRarity.UNCOMMON in rarities)
        assertTrue(AchievementRarity.RARE in rarities)
        assertTrue(AchievementRarity.EPIC in rarities)
        assertTrue(AchievementRarity.LEGENDARY in rarities)
        assertTrue(AchievementRarity.MYTHIC in rarities)
        assertTrue(AchievementRarity.CELESTIAL in rarities)
        assertTrue(AchievementRarity.DIVINE in rarities)
        assertTrue(AchievementRarity.IMPOSSIBLE in rarities)

        for (def in all) {
            assertTrue(def.id.isNotBlank(), "Blank ID")
            assertTrue(def.threshold >= 1, "Invalid threshold for ${def.id}")
            assertTrue(def.xpReward >= 0, "Negative XP for ${def.id}")
            assertTrue(def.badgeIcon.isNotBlank(), "Blank badgeIcon for ${def.id}")
        }
    }

    @Test
    fun `empty state yields zero unlocks across all 354 achievements`() {
        val empty = GamificationState()
        assertEquals(3, empty.schemaVersion)
        assertTrue(empty.unlockedAt.isEmpty())
        for (def in NoxGamificationManager.ACHIEVEMENTS) {
            val prog = NoxGamificationManager.computeProgressFor(def, empty)
            assertTrue(
                prog < def.threshold,
                "Achievement ${def.id} must be locked on empty state (prog=$prog < thr=${def.threshold})",
            )
        }
    }

    @Test
    fun `secret achievements stay marked secret and hidden until unlocked`() {
        val secrets = NoxGamificationManager.ACHIEVEMENTS.filter { it.isSecret }
        assertTrue(secrets.size >= 25)
        assertTrue(secrets.any { it.id == "secret_impossible_collector" && it.rarity == AchievementRarity.IMPOSSIBLE })
        assertTrue(secrets.any { it.id == "secret_omega_streak" && it.rarity == AchievementRarity.CELESTIAL })
        assertTrue(secrets.any { it.id == "secret_four_realms_100" && it.rarity == AchievementRarity.DIVINE })
        assertFalse(NoxGamificationManager.ACHIEVEMENTS.first { it.id == "first_chapter" }.isSecret)
    }

    private fun stateFor(id: String, value: Int): GamificationState {
        val base = GamificationState()
        val mkDistinct = { k: String, n: Int ->
            if (n <= 0) base else base.copy(distinctSets = mapOf(k to (1..n).map { "t$it" }.toSet()))
        }
        val mkCounter = { k: String, n: Int ->
            base.copy(counters = mapOf(k to n))
        }
        val unlockedMap = { n: Int -> (1..n).associate { "u$it" to 1000L } }
        return when (id) {
            "first_chapter", "read_10_chapters", "read_50_chapters", "read_100_chapters", "read_500_chapters", "read_1000_chapters",
            "manga_read_25", "manga_read_250", "manga_read_750", "manga_read_2000", "manga_read_5000", "manga_read_10000" -> base.copy(chaptersRead = value)
            "secret_chad" -> base.copy(chaptersRead = if (value >= 1) 1000 else 999)
            "complete_1_manga", "complete_10_manga", "complete_50_manga",
            "manga_complete_5", "manga_complete_25", "manga_complete_100", "manga_complete_250" -> base.copy(mangaCompleted = value)
            "read_long_manga" -> base.copy(longMangaReached = value >= 1)
            "manga_lib_10", "manga_lib_50", "manga_lib_150", "manga_lib_500" -> base.copy(mangaLibraryCount = value)
            "first_novel_chapter", "read_10_novel_chapters", "read_50_novel_chapters", "read_100_novel_chapters", "read_500_novel_chapters", "read_1000_novel_chapters",
            "novel_read_25", "novel_read_250", "novel_read_750", "novel_read_2000", "novel_read_5000" -> base.copy(novelChaptersRead = value)
            "complete_1_novel", "complete_10_novel", "complete_50_novel",
            "novel_complete_5", "novel_complete_25", "novel_complete_100" -> base.copy(novelCompleted = value)
            "read_long_novel" -> base.copy(longNovelReached = value >= 1)
            "save_5_quotes" -> base.copy(quotesSaved = value)
            "novel_lib_10", "novel_lib_50", "novel_lib_150" -> base.copy(novelLibraryCount = value)
            "first_episode", "watch_10_episodes", "watch_50_episodes", "watch_100_episodes", "watch_500_episodes", "watch_1000_episodes",
            "anime_watch_25", "anime_watch_250", "anime_watch_750", "anime_watch_2000", "anime_watch_5000", "anime_watch_10000" -> base.copy(episodesWatched = value)
            "complete_1_anime", "complete_10_anime", "complete_50_anime",
            "anime_complete_5", "anime_complete_25", "anime_complete_100", "anime_complete_250" -> base.copy(animeCompleted = value)
            "anime_lib_10", "anime_lib_50", "anime_lib_150", "anime_lib_500" -> base.copy(animeLibraryCount = value)
            "genre_explorer", "genre_explorer_complete", "genre_explorer_ultimate" -> base.copy(distinctGenresCount = value)
            "week_warrior", "month_master", "season_champion", "yearly_devotee",
            "manga_streak_5", "special_stellar_streak_14", "manga_streak_14", "manga_streak_30", "secret_omega_streak" -> base.copy(longestStreak = value)
            "library_collector", "library_hoarder", "library_titan", "library_god" -> base.copy(libraryCount = value)
            "content_master", "content_god", "content_overlord" -> base.copy(chaptersRead = value)
            "master_achiever", "achievement_hunter", "achievement_collector", "achievement_completionist", "secret_impossible_collector" -> base.copy(unlockedAt = unlockedMap(value))
            "balanced_fan", "hybrid_connoisseur", "perfect_balance" -> base.copy(chaptersRead = value, episodesWatched = value)
            "trinity_initiate", "trinity_master", "trinity_legend" -> base.copy(chaptersRead = value, episodesWatched = value, novelChaptersRead = value)
            "three_realms_collector" -> base.copy(mangaLibraryCount = value, animeLibraryCount = value, novelLibraryCount = value)
            "secret_weeb_awakening" -> base.copy(mangaLibraryCount = 1, animeLibraryCount = 1, novelLibraryCount = 1, libraryCount = value)
            "anime_novel_hybrid_bronze", "anime_novel_hybrid_silver", "anime_novel_hybrid_gold" -> base.copy(episodesWatched = value, novelChaptersRead = value)
            "cross_media_champion_bronze", "cross_media_champion_silver", "cross_media_champion_gold" -> base.copy(chaptersRead = if (value > 0) value - 1 else 0, episodesWatched = if (value > 0) 1 else 0)
            "event_horizon_cartographer" -> {
                val per = (value * 12) / 100
                base.copy(mangaLibraryCount = per, animeLibraryCount = per, novelLibraryCount = per, distinctSourcesCount = per)
            }
            "the_finisher" -> base.copy(libraryCount = 10, mangaCompleted = value / 10, animeCompleted = 0, novelCompleted = 0)
            "the_closer" -> base.copy(libraryCount = 25, mangaCompleted = (value * 25 + 99) / 100)
            "romance_devotee" -> base.copy(romanceCount = value)
            "horror_aficionado" -> base.copy(horrorCount = value)
            "isekai_addict", "secret_isekai_truck" -> base.copy(isekaiCount = value)
            "slice_of_life_zen" -> base.copy(sliceOfLifeCount = value)
            "night_owl" -> base.copy(nightOwlTriggered = value >= 1)
            "early_bird" -> base.copy(earlyBirdTriggered = value >= 1)
            "marathon_reader" -> base.copy(maxSessionMinutes = if (value >= 1) 120 else 119)
            "reading_immersion_bronze", "reading_immersion_silver", "reading_immersion_gold", "reading_immersion_platinum" -> base.copy(maxSessionMinutes = value)
            "download_starter", "chapter_collector", "trophy_hunter" -> base.copy(downloadsCount = value)
            "search_user" -> base.copy(searchCount = value)
            "advanced_explorer" -> base.copy(advancedSearchCount = value)
            "filter_master" -> base.copy(filterCount = value)
            "backup_master" -> base.copy(backupCount = value)
            "settings_explorer" -> base.copy(settingsVisits = value)
            "stats_viewer" -> base.copy(statsVisits = value)
            "theme_changer" -> base.copy(themeChanges = value)
            "persistent_clicker" -> base.copy(persistentClicks = value)
            "secret_hall_unlocked" -> base.copy(secretHallVisited = value >= 1)
            "secret_crybaby" -> base.copy(completedCrybaby = value >= 1)
            "secret_harem_king" -> base.copy(haremCount = value)
            "secret_shonen" -> base.copy(shonenCount = value)
            "secret_deku" -> base.copy(completedDeku = value >= 1)
            "secret_eren" -> base.copy(completedEren = value >= 1)
            "secret_lelouch" -> base.copy(completedLelouch = value >= 1)
            "secret_saitama" -> base.copy(mangaLibraryCount = if (value >= 1) 1 else 0, animeLibraryCount = if (value >= 1) 1 else 0, novelLibraryCount = if (value >= 1) 1 else 0)
            "secret_jojo" -> base.copy(hasJojoInLibrary = value >= 1)
            "secret_onepiece" -> base.copy(chaptersRead = value)
            "secret_goku", "rank_up_1", "rank_up_2", "rank_up_3", "rank_up_4", "rank_up_5",
            "rank_up_6", "rank_up_7", "rank_up_8", "rank_up_9", "rank_up_10" -> base.copy(totalXp = value)
            "secret_shadow_monarch" -> base.copy(darkFantasyUnlocked = value >= 1)
            "time_paradox" -> base.copy(timeParadoxTriggered = value >= 1)
            "void_broadcast_unlocked" -> base.copy(voidBroadcastTriggered = value >= 1)
            "aurora_heart" -> base.copy(auroraHeartTriggered = value >= 1)
            "lattice_resonance" -> base.copy(latticeResonanceTriggered = value >= 1)
            "crystal_memorial_v1" -> base.copy(crystalMemorialTriggered = value >= 1)
            "manga_multi_format", "manga_cbz_local" -> mkDistinct("manga_formats", value)
            "manga_source_explorer", "manga_source_master", "manga_source_30" -> mkDistinct("manga_sources", value)
            "manga_webtoon_reader", "manga_webtoon_50", "manga_webtoon_200" -> mkCounter("webtoon_chapters", value)
            "manga_bookmarks_10", "manga_bookmarks_50", "manga_bookmarks_200" -> mkCounter("chapter_bookmarks", value)
            "manga_midnight_marathon" -> mkCounter("marathon_manga", value)
            "manga_double_page" -> mkCounter("manga_double_page", value)
            "manga_crop_borders" -> mkCounter("manga_crop_borders", value)
            "manga_custom_cover" -> mkCounter("manga_custom_cover", value)
            "manga_rtl_reader" -> mkCounter("manga_rtl_read", value)
            "manga_ltr_reader" -> mkCounter("manga_ltr_read", value)
            "manga_zoom_master" -> mkCounter("manga_zoom_used", value)
            "manga_notes_5" -> mkCounter("work_notes_saved", value)
            "manga_migrate_1", "manga_migrate_10" -> mkCounter("manga_migrated", value)
            "manga_track_1", "manga_track_10" -> mkCounter("tracker_linked", value)
            "anime_marathon_5", "anime_marathon_10", "anime_marathon_24" -> mkCounter("anime_marathon", value)
            "anime_subtitle_user" -> mkCounter("player_sub_used", value)
            "anime_dual_sub" -> mkCounter("player_dual_sub", value)
            "anime_speed_control" -> mkCounter("player_speed_used", value)
            "anime_skip_intro", "anime_skip_intro_25" -> mkCounter("player_skip_used", value)
            "anime_hd_hwdec" -> mkCounter("player_hwdec_used", value)
            "anime_anime4k_user" -> mkCounter("player_anime4k_used", value)
            "anime_audio_switch" -> mkCounter("player_audio_switched", value)
            "anime_pip_mode" -> mkCounter("player_pip_used", value)
            "anime_fullscreen_10" -> mkCounter("player_fullscreen", value)
            "anime_marker_creator", "anime_marker_10" -> mkCounter("player_markers_added", value)
            "anime_sub_customizer" -> mkCounter("player_sub_customized", value)
            "anime_external_sub" -> mkCounter("player_external_sub", value)
            "anime_source_5", "anime_source_15" -> mkDistinct("anime_sources", value)
            "anime_hwdec_sw_recover" -> mkCounter("player_hwdec_fallback", value)
            "anime_layout_switch" -> mkCounter("player_layout_switched", value)
            "anime_stats_nerd" -> mkCounter("player_stats_opened", value)
            "anime_volume_boost" -> mkCounter("player_vol_boost", value)
            "anime_seek_chapters" -> mkCounter("player_chapter_seek", value)
            "anime_resume_10" -> mkCounter("player_resumed", value)
            "anime_watch_local" -> mkCounter("player_local_played", value)
            "anime_migrate_1" -> mkCounter("anime_migrated", value)
            "novel_first_started" -> mkCounter("novel_started", value)
            "novel_consecutive_5" -> mkCounter("novel_consecutive", value)
            "novel_format_epub" -> mkCounter("ebook_epub", value)
            "novel_format_kindle" -> mkCounter("ebook_kindle", value)
            "novel_format_multi" -> mkDistinct("ebook_formats", value)
            "novel_offline_reader" -> mkCounter("novel_offline", value)
            "novel_reader_customizer" -> mkCounter("novel_customizer", value)
            "novel_format_pdf" -> mkCounter("ebook_pdf", value)
            "novel_format_mobi" -> mkCounter("ebook_mobi", value)
            "novel_format_azw3" -> mkCounter("ebook_azw3", value)
            "novel_format_html_txt" -> mkCounter("ebook_txt_html", value)
            "novel_tts_first", "novel_tts_10" -> mkCounter("novel_tts_used", value)
            "novel_quotes_25" -> mkCounter("novel_quotes", value)
            "novel_search_book" -> mkCounter("novel_inbook_search", value)
            "novel_source_5" -> mkDistinct("novel_sources", value)
            "novel_night_chapter" -> mkCounter("novel_night_theme", value)
            "novel_migrate_1" -> mkCounter("novel_migrated", value)
            "stream_first_episode", "stream_ep_5", "stream_ep_10", "stream_ep_25", "stream_ep_50",
            "stream_ep_100", "stream_ep_250", "stream_ep_500", "stream_ep_1000", "stream_ep_5000" -> mkCounter("stream_ep_watched", value)
            "stream_first_movie", "stream_movie_5", "stream_movie_15", "stream_movie_50", "stream_movie_100", "stream_movie_250" -> mkCounter("stream_movie_watched", value)
            "stream_minutes_60", "stream_minutes_300", "stream_minutes_1000", "stream_minutes_5000" -> mkCounter("streaming_minutes_watched", value)
            "stream_cloudstream_user", "stream_cs3_5", "stream_cs3_25" -> mkCounter("stream_cloudstream", value)
            "stream_stremio_user", "stream_stremio_5", "stream_stremio_25" -> mkCounter("stream_stremio", value)
            "stream_nuvio_user", "stream_nuvio_5", "stream_nuvio_25" -> mkCounter("stream_nuvio", value)
            "stream_authorized_torrent" -> mkCounter("stream_torrent", value)
            "stream_multi_provider", "stream_multi_5", "stream_multi_10" -> mkDistinct("stream_providers", value)
            "stream_marathon_3", "stream_marathon_10" -> mkCounter("stream_marathon", value)
            "stream_season_complete", "stream_season_5" -> mkCounter("stream_season_done", value)
            "stream_server_switch" -> mkCounter("stream_server_switched", value)
            "stream_auto_failover" -> mkCounter("stream_auto_failover", value)
            "stream_debrid_user" -> mkCounter("stream_debrid_used", value)
            "stream_lib_add_1", "stream_lib_add_10", "stream_lib_add_50" -> mkCounter("stream_lib_added", value)
            "stream_migrate_1", "stream_migrate_5" -> mkCounter("stream_migrated", value)
            "stream_feed_builder" -> mkCounter("stream_feed_reordered", value)
            "stream_dub_filter" -> mkCounter("stream_dub_filtered", value)
            "stream_tg_backup" -> mkCounter("stream_tg_uploaded", value)
            "stream_hls_4k" -> mkCounter("stream_4k_played", value)
            "stream_all_ecosystems" -> mkDistinct("stream_ecosystems", value)
            "tr_first_page", "tr_pages_10", "tr_pages_100", "tr_pages_500", "tr_pages_2000" -> mkCounter("tr_pages", value)
            "tr_first_chapter", "tr_chapters_25", "tr_chapters_100" -> mkCounter("tr_chapters", value)
            "tr_offline_engine" -> mkCounter("tr_offline_chapters", value)
            "tr_multi_language", "tr_languages_5" -> mkDistinct("tr_languages", value)
            "tr_queue_user" -> mkCounter("tr_queue_jobs", value)
            "tr_batch_10" -> mkCounter("tr_batch_done", value)
            "tr_read_translated" -> mkCounter("tr_read", value)
            "tr_rtl_arabic" -> mkCounter("tr_rtl_used", value)
            "tr_ja_to_pt" -> mkCounter("tr_ja_pt", value)
            "tr_ko_to_pt" -> mkCounter("tr_ko_pt", value)
            "tr_zh_to_pt" -> mkCounter("tr_zh_pt", value)
            "tr_pause_resume" -> mkCounter("tr_resume_used", value)
            "tr_delete_batch" -> mkCounter("tr_batch_deleted", value)
            "dl_first_download", "dl_25_items", "dl_250_items", "dl_1000_items" -> mkCounter("dl_count", value)
            "dl_first_offline_read" -> mkCounter("dl_offline_read", value)
            "dl_first_offline_watch" -> mkCounter("dl_offline_watch", value)
            "dl_storage_organizer" -> mkCounter("dl_cleanup", value)
            "dl_first_restore" -> mkCounter("dl_restore", value)
            "dl_telegram_cloud", "dl_tg_verified_5" -> mkCounter("dl_telegram", value)
            "dl_tg_restore_1" -> mkCounter("dl_tg_restored", value)
            "dl_backup_roundtrip" -> mkCounter("dl_roundtrip", value)
            "dl_tachibk_preview" -> mkCounter("dl_preview_ok", value)
            "dl_autobackup" -> mkCounter("dl_autobackup", value)
            "dl_custom_dir" -> mkCounter("dl_custom_dir", value)
            "exp_profile_customized" -> mkCounter("exp_profile", value)
            "exp_custom_wallpaper" -> mkCounter("exp_wallpaper", value)
            "exp_ambient_explorer" -> mkDistinct("exp_ambient_effects", value)
            "exp_shooting_stars" -> mkCounter("exp_shooting_stars", value)
            "exp_big_picture" -> mkCounter("exp_big_picture", value)
            "exp_category_creator" -> mkCounter("exp_category", value)
            "exp_advanced_filters" -> mkCounter("exp_filters", value)
            "exp_feature_discoverer" -> mkDistinct("exp_areas", value)
            "exp_secondary_color" -> mkCounter("exp_secondary_color", value)
            "exp_primary_color" -> mkCounter("exp_primary_color", value)
            "exp_detail_layout_try" -> mkCounter("exp_layout_changed", value)
            "exp_feed_saved" -> mkCounter("exp_feed_pinned", value)
            "exp_saved_filter" -> mkCounter("exp_filter_saved", value)
            "exp_global_search_10" -> mkCounter("exp_global_searches", value)
            "exp_repo_added" -> mkCounter("exp_repos_added", value)
            "exp_ext_batch_install" -> mkCounter("exp_batch_installed", value)
            "exp_ext_uninstall_all" -> mkCounter("exp_batch_uninstalled", value)
            "exp_locale_switch" -> mkCounter("exp_locale_changed", value)
            "exp_nox_cosmic" -> mkCounter("exp_cosmic_bg", value)
            "sync_first_pair" -> mkCounter("sync_paired", value)
            "sync_first_complete", "sync_5_complete", "sync_25_complete", "sync_100_complete" -> mkCounter("sync_completed", value)
            "sync_continue_reading" -> mkCounter("sync_continue_read", value)
            "sync_continue_watching" -> mkCounter("sync_continue_watch", value)
            "sync_multiplatform", "sync_three_platforms" -> mkDistinct("sync_platforms", value)
            "sync_wallpaper_asset" -> mkCounter("sync_wallpaper_synced", value)
            "sync_avatar_asset" -> mkCounter("sync_avatar_synced", value)
            "sync_prefs_parity" -> mkCounter("sync_prefs_synced", value)
            "sync_ip_rediscovery" -> mkCounter("sync_ip_changed", value)
            "sync_conflict_safe" -> mkCounter("sync_conflict_resolved", value)
            "sync_webdav_s3" -> mkCounter("sync_external_cloud", value)
            "special_four_realms" -> base.copy(
                chaptersRead = if (value >= 1) 1 else 0,
                episodesWatched = if (value >= 2) 1 else 0,
                novelChaptersRead = if (value >= 3) 1 else 0,
                counters = if (value >= 4) mapOf("stream_ep_watched" to 1) else emptyMap(),
            )
            "special_cosmic_architect" -> mkCounter("cosmic_arch", value)
            "special_nebula_secret" -> mkCounter("nebula_secret", value)
            "secret_four_realms_100" -> base.copy(chaptersRead = value, episodesWatched = value, novelChaptersRead = value, counters = mapOf("stream_ep_watched" to value))
            "secret_midnight_stream" -> mkCounter("secret_midnight_stream", value)
            "secret_zero_bugs" -> base.copy(
                chaptersRead = if (value >= 3) 1 else 0,
                episodesWatched = if (value >= 3) 1 else 0,
                novelChaptersRead = if (value >= 3) 1 else 0,
                counters = buildMap {
                    if (value >= 1) put("dl_roundtrip", 1)
                    if (value >= 3) put("stream_ep_watched", 1)
                },
                distinctSets = if (value >= 2) mapOf("sync_platforms" to setOf("android", "linux")) else emptyMap(),
            )
            else -> error("Unmapped achievement id in 354/354 test: $id")
        }
    }

    @Test
    fun `all 354 achievements stay locked at N-1, unlock at N, and stay monotonic`() {
        val all = NoxGamificationManager.ACHIEVEMENTS
        assertEquals(354, all.size, "Expected exactly 354 achievements")
        for (def in all) {
            if (def.threshold > 1) {
                val n1 = if (def.id == "the_finisher") 40 else if (def.id == "the_closer") 88 else if (def.id == "event_horizon_cartographer") 75 else def.threshold - 1
                val progPre = NoxGamificationManager.computeProgressFor(def, stateFor(def.id, n1))
                assertTrue(progPre < def.threshold, "${def.id} must stay locked at N-1=$n1 (got $progPre/${def.threshold})")
            } else {
                val progZero = NoxGamificationManager.computeProgressFor(def, stateFor(def.id, 0))
                assertTrue(progZero < def.threshold, "${def.id} must stay locked at 0 (got $progZero/${def.threshold})")
            }
            val progAt = NoxGamificationManager.computeProgressFor(def, stateFor(def.id, def.threshold))
            assertTrue(progAt >= def.threshold, "${def.id} must unlock at exact N=${def.threshold} (got $progAt/${def.threshold})")
            val progPlus = NoxGamificationManager.computeProgressFor(def, stateFor(def.id, def.threshold + 1))
            assertTrue(progPlus >= def.threshold, "${def.id} must remain unlocked at N+1 (got $progPlus/${def.threshold})")
        }
    }
}
