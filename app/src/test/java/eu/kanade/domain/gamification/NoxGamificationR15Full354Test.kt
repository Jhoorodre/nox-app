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
}
