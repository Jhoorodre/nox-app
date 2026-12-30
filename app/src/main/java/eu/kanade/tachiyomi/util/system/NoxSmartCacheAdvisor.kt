package eu.kanade.tachiyomi.util.system

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.PowerManager

/**
 * Nox Smart Cache adaptive resource advisor for Android.
 * Computes bounded prefetch and concurrency budgets from real RAM, battery saver,
 * and metered network state without sacrificing original image quality.
 */
data class NoxSmartCacheBudget(
    val tier: String,
    val prefetchPages: Int,
    val parallelDownloads: Int,
    val reducedEffects: Boolean,
    val isMetered: Boolean,
    val isPowerSave: Boolean,
    val isLowRam: Boolean,
)

object NoxSmartCacheAdvisor {

    fun computeBudget(
        isLowRam: Boolean,
        availRamMb: Long,
        isPowerSave: Boolean,
        isMetered: Boolean,
    ): NoxSmartCacheBudget {
        val eco = isLowRam || isPowerSave || availRamMb in 1..1100
        val tier = when {
            eco -> "eco"
            isMetered -> "data_saver"
            availRamMb >= 3200 -> "performance"
            else -> "balanced"
        }
        val prefetch = when (tier) {
            "eco" -> 2
            "data_saver" -> 3
            "performance" -> 6
            else -> 4
        }
        val parallel = when (tier) {
            "eco" -> 2
            "data_saver" -> 2
            "performance" -> 5
            else -> 3
        }
        return NoxSmartCacheBudget(
            tier = tier,
            prefetchPages = prefetch,
            parallelDownloads = parallel,
            reducedEffects = eco,
            isMetered = isMetered,
            isPowerSave = isPowerSave,
            isLowRam = isLowRam,
        )
    }

    fun inspect(context: Context): NoxSmartCacheBudget {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val isLowRam = am?.isLowRamDevice == true
        val availMb = mi.availMem / (1024L * 1024L)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = pm?.isPowerSaveMode == true
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val metered = cm?.isActiveNetworkMetered == true
        return computeBudget(isLowRam, availMb, powerSave, metered)
    }
}
