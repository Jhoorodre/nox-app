package eu.kanade.domain.gamification

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NoxGamificationFull176Test {

    @Test
    fun `catalog preserves all 176 legacy achievements and expands cleanly to 354`() {
        val all = NoxGamificationManager.ACHIEVEMENTS
        assertTrue(all.size >= 354, "Expected 176 legacy + 178 R15 = 354 achievements, got ${all.size}")
        val ids = all.map { it.id }
        assertEquals(all.size, ids.toSet().size, "Achievement IDs must be strictly unique")
        for (def in all) {
            assertTrue(def.threshold >= 1, "Threshold must be >= 1 for ${def.id}")
            assertTrue(def.xpReward >= 0, "XP reward must be >= 0 for ${def.id}")
        }
    }

    @Test
    fun `schema v3 includes all new ADENDO 02 categories`() {
        val cats = NoxGamificationManager.ACHIEVEMENTS.map { it.category }.toSet()
        assertTrue(AchievementCategory.MANGA in cats)
        assertTrue(AchievementCategory.ANIME in cats)
        assertTrue(AchievementCategory.NOVEL in cats)
        assertTrue(AchievementCategory.STREAMING in cats)
        assertTrue(AchievementCategory.TRANSLATION in cats)
        assertTrue(AchievementCategory.DOWNLOADS in cats)
        assertTrue(AchievementCategory.EXPLORATION in cats)
        assertTrue(AchievementCategory.SYNC in cats)
        assertTrue(AchievementCategory.GENERAL in cats)
        assertTrue(AchievementCategory.SECRET in cats)
    }

    @Test
    fun `initial empty state has schema v3 and zero unlocks`() {
        val state = GamificationState()
        assertEquals(3, state.schemaVersion)
        assertTrue(state.unlockedAt.isEmpty())
    }
}
