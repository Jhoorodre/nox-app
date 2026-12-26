package eu.kanade.translation

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import eu.kanade.translation.language.ChapterLanguageDetector
import tachiyomi.domain.translation.TranslationPreferences

enum class AutoTranslateDecisionReason {
    USER_REQUESTED,
    USER_FORCED,
    SAME_LANGUAGE_SKIPPED,
    MANGA_RULE_NEVER,
    SOURCE_RULE_NEVER,
    GLOBAL_DISABLED,
    SOURCE_LANGUAGE_FILTERED,
    WAITING_FOR_WIFI,
    WAITING_FOR_CHARGING,
    ALLOWED_BY_MANGA_RULE,
    ALLOWED_BY_SOURCE_RULE,
    ALLOWED_BY_GLOBAL_POLICY,
}

data class AutoTranslateDecision(
    val shouldTranslate: Boolean,
    val reason: AutoTranslateDecisionReason,
    val normalizedSourceLang: String,
    val normalizedTargetLang: String,
)

/**
 * Policy governing automatic chapter translation after downloads finish, reconciling
 * real chapter/source language metadata against target language (never auto-translating when equal
 * unless explicitly forced), per-manga and per-source overrides, global toggle, and Wi-Fi/charging
 * constraints. Multi/unknown sources proceed to content-based triage before full OCR.
 */
object AutoTranslateDownloadPolicy {

    const val RULE_GLOBAL = 0
    const val RULE_ALWAYS = 1
    const val RULE_NEVER = 2

    fun normalizeLanguageCode(raw: String?): String = ChapterLanguageDetector.normalizeCode(raw)

    fun isSameLanguage(sourceLang: String?, targetLang: String?): Boolean {
        return ChapterLanguageDetector.isSameLanguage(sourceLang, targetLang)
    }

    fun evaluate(
        origin: TranslationRequestOrigin,
        sourceLangRaw: String?,
        targetLangRaw: String?,
        globalEnabled: Boolean,
        allowedSourceLanguages: Set<String>,
        perSourceRule: Int,
        perMangaRule: Int,
        legacyPerMangaEnabled: Boolean,
        onlyWifi: Boolean,
        onlyCharging: Boolean,
        isWifiConnected: Boolean,
        isCharging: Boolean,
        explicitSourceLangRaw: String? = null,
        chapterName: String? = null,
        chapterScanlator: String? = null,
        forceTranslate: Boolean = false,
    ): AutoTranslateDecision {
        val normSrc = normalizeLanguageCode(sourceLangRaw)
        val normDst = normalizeLanguageCode(targetLangRaw)
        val chapterTagLang = ChapterLanguageDetector.extractMetadataLanguageHint(
            chapterName = chapterName,
            chapterScanlator = chapterScanlator,
            sourceLang = null,
        )
        val effectiveMetaLang = chapterTagLang ?: normSrc

        if (forceTranslate || origin == TranslationRequestOrigin.USER_ACTION_FORCE) {
            return AutoTranslateDecision(true, AutoTranslateDecisionReason.USER_FORCED, effectiveMetaLang, normDst)
        }

        // Skip immediately when reliable metadata (explicit chapter tag or monolingual source)
        // confirms the chapter is already in the configured target language — regardless of
        // whether `translateFromLanguage` was explicitly set to a different language (e.g., EN -> PT).
        if (effectiveMetaLang.isNotEmpty() && normDst.isNotEmpty() && effectiveMetaLang == normDst) {
            return AutoTranslateDecision(false, AutoTranslateDecisionReason.SAME_LANGUAGE_SKIPPED, effectiveMetaLang, normDst)
        }

        if (origin == TranslationRequestOrigin.USER_ACTION) {
            return AutoTranslateDecision(true, AutoTranslateDecisionReason.USER_REQUESTED, effectiveMetaLang, normDst)
        }

        if (origin == TranslationRequestOrigin.DOWNLOAD_COMPLETION && !globalEnabled) {
            return AutoTranslateDecision(false, AutoTranslateDecisionReason.GLOBAL_DISABLED, effectiveMetaLang, normDst)
        }
        if (perMangaRule == RULE_NEVER) {
            return AutoTranslateDecision(false, AutoTranslateDecisionReason.MANGA_RULE_NEVER, effectiveMetaLang, normDst)
        }
        val allowReason: AutoTranslateDecisionReason? = when {
            perMangaRule == RULE_ALWAYS || legacyPerMangaEnabled ->
                AutoTranslateDecisionReason.ALLOWED_BY_MANGA_RULE
            perSourceRule == RULE_NEVER ->
                return AutoTranslateDecision(false, AutoTranslateDecisionReason.SOURCE_RULE_NEVER, effectiveMetaLang, normDst)
            perSourceRule == RULE_ALWAYS ->
                AutoTranslateDecisionReason.ALLOWED_BY_SOURCE_RULE
            !globalEnabled ->
                return AutoTranslateDecision(false, AutoTranslateDecisionReason.GLOBAL_DISABLED, effectiveMetaLang, normDst)
            else -> {
                val normalizedAllowed = allowedSourceLanguages.map(::normalizeLanguageCode).filter { it.isNotEmpty() }.toSet()
                val matchesLang = normalizedAllowed.isEmpty() || effectiveMetaLang.isEmpty() || effectiveMetaLang in normalizedAllowed
                if (!matchesLang) {
                    return AutoTranslateDecision(
                        false,
                        AutoTranslateDecisionReason.SOURCE_LANGUAGE_FILTERED,
                        effectiveMetaLang,
                        normDst,
                    )
                }
                AutoTranslateDecisionReason.ALLOWED_BY_GLOBAL_POLICY
            }
        }

        if (onlyWifi && !isWifiConnected) {
            return AutoTranslateDecision(false, AutoTranslateDecisionReason.WAITING_FOR_WIFI, effectiveMetaLang, normDst)
        }
        if (onlyCharging && !isCharging) {
            return AutoTranslateDecision(false, AutoTranslateDecisionReason.WAITING_FOR_CHARGING, effectiveMetaLang, normDst)
        }

        return AutoTranslateDecision(true, allowReason!!, effectiveMetaLang, normDst)
    }

    fun evaluateForDevice(
        context: Context,
        preferences: TranslationPreferences,
        origin: TranslationRequestOrigin,
        sourceLangRaw: String?,
        sourceId: Long,
        mangaId: Long,
        chapterName: String? = null,
        chapterScanlator: String? = null,
        forceTranslate: Boolean = false,
    ): AutoTranslateDecision {
        return evaluate(
            origin = origin,
            sourceLangRaw = sourceLangRaw,
            targetLangRaw = preferences.translateToLanguage().get(),
            globalEnabled = preferences.autoTranslateAfterDownload().get(),
            allowedSourceLanguages = preferences.autoTranslateSourceLanguages().get(),
            perSourceRule = preferences.autoTranslateSourceRule(sourceId).get(),
            perMangaRule = preferences.autoTranslateMangaRule(mangaId).get(),
            legacyPerMangaEnabled = preferences.autoTranslateManga(mangaId).get(),
            onlyWifi = preferences.autoTranslateOnlyWifi().get(),
            onlyCharging = preferences.autoTranslateOnlyCharging().get(),
            isWifiConnected = isOnUnmeteredWifi(context),
            isCharging = isDeviceCharging(context),
            explicitSourceLangRaw = preferences.translateFromLanguage().get(),
            chapterName = chapterName,
            chapterScanlator = chapterScanlator,
            forceTranslate = forceTranslate,
        )
    }

    private fun isOnUnmeteredWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun isDeviceCharging(context: Context): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }
}
