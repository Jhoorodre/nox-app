package eu.kanade.tachiyomi.util.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NoxSmartCacheAdvisorTest {

    @Test
    fun `eco mode triggers on low ram or power saver`() {
        val b = NoxSmartCacheAdvisor.computeBudget(
            isLowRam = false,
            availRamMb = 900,
            isPowerSave = false,
            isMetered = false,
        )
        assertEquals("eco", b.tier)
        assertEquals(2, b.prefetchPages)
        assertTrue(b.reducedEffects)
    }

    @Test
    fun `performance mode unlocks higher prefetch on roomy device`() {
        val b = NoxSmartCacheAdvisor.computeBudget(
            isLowRam = false,
            availRamMb = 4800,
            isPowerSave = false,
            isMetered = false,
        )
        assertEquals("performance", b.tier)
        assertEquals(6, b.prefetchPages)
        assertFalse(b.reducedEffects)
    }

    @Test
    fun `metered connection caps concurrency cleanly`() {
        val b = NoxSmartCacheAdvisor.computeBudget(
            isLowRam = false,
            availRamMb = 4800,
            isPowerSave = false,
            isMetered = true,
        )
        assertEquals("data_saver", b.tier)
        assertEquals(2, b.parallelDownloads)
    }
}
