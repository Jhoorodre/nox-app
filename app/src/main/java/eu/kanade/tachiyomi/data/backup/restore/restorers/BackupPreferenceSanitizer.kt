package eu.kanade.tachiyomi.data.backup.restore.restorers

import eu.kanade.domain.feed.FeedSection
import eu.kanade.domain.feed.SavedSearch
import eu.kanade.domain.ui.model.AppBackgroundStyle
import eu.kanade.domain.ui.model.AppLayoutStyle
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.translation.data.TranslationFont
import eu.kanade.translation.recognizer.OcrEngineType
import eu.kanade.translation.recognizer.TextRecognizerLanguage
import eu.kanade.translation.translator.TextTranslatorLanguage
import eu.kanade.translation.translator.TextTranslators
import eu.kanade.translation.translator.TranslationFallbackEngine
import kotlinx.serialization.json.Json
import tachiyomi.domain.translation.TranslationPreferences

/**
 * Validates and isolates restored backup preferences so foreign-fork `.tachibk` exports
 * (TachiyomiAT, Yomotsu, Komikku, Mihon, Tadami, etc.) never overwrite Project Nox's
 * internal translation/OCR ordinals, layout preferences, or existing API secrets.
 */
object BackupPreferenceSanitizer {

    const val SCHEMA_ORIGIN_KEY = "nox_backup_schema_origin"
    const val SCHEMA_ORIGIN_VALUE = "project-nox"
    const val SCHEMA_VERSION_KEY = "nox_backup_schema_version"
    const val CURRENT_SCHEMA_VERSION = 1

    enum class Origin {
        PROJECT_NOX,
        FOREIGN_OR_LEGACY,
    }

    sealed interface Decision {
        data class Accept(val overrideValue: Any? = null) : Decision
        data class Reject(val reason: String) : Decision
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val deprecatedThemes = setOf(
        AppTheme.DARK_BLUE.name,
        AppTheme.HOT_PINK.name,
        AppTheme.BLUE.name,
    )

    private val apiSecretKeys = setOf(
        "translation_gemini_api_key",
        "translation_groq_api_key",
        "translation_engine_api_key",
        "deepl_api_key",
        "ocr_space_api_key",
        "ocr_gemini_api_key",
        "ocr_google_vision_api_key",
        "ocr_azure_vision_api_key",
        "ocr_custom_api_key",
        "ocr_pc_server_password",
        "ocr_pc_server_key",
        "azure_translator_api_key",
        "deepseek_api_key",
        "libretranslate_api_key",
        "custom_openai_api_key",
        "nox_api_credential_profiles_v1",
        "mymemory_contact_email",
        "pref_telegram_bot_token",
        "__PRIVATE_nox_app_site_vault_v1",
    )

    private val foreignQuarantinedKeys = setOf(
        "ocr_engine",
        "translation_engine",
        "translation_fallback_engine",
        "translation_font",
        "novel_translation_engine",
        "novel_translation_fallback_engine",
        "dbnet_experimental",
        "inpainter_aot",
        "nox_balloon_contour_fitting",
        "nox_hybrid_inpainting",
        "nox_ocr_performance_profile",
        "nox_ocr_reading_order_mode",
        "nox_translation_strict_offline",
        "novel_translation_strict_offline",
        "nox_allow_paid_key_fallback",
        "nox_online_translation_consent_v1",
        "nox_online_translation_consent_prompted_v1",
        "translation_defaults_migrated_034",
        "novel_translation_prefs_migrated_v1",
        "translation_engine_model",
        "translation_engine_temperature",
        "translation_engine_output_tokens",
        "auto_translate_after_download",
        "auto_translate_novels",
        "auto_translate_source_languages",
        "auto_translate_only_wifi",
        "auto_translate_only_charging",
        "auto_translate_max_parallel_pages",
        "translate_sound_effects",
        "novel_translation_concurrency",
        "novel_translation_preserve_html",
        "novel_translation_auto_glossary",
        "deepl_api_key",
        "azure_translator_api_key",
        "azure_translator_region",
        "deepseek_api_key",
        "deepseek_model",
        "libretranslate_api_key",
        "libretranslate_url",
        "custom_openai_api_key",
        "custom_openai_endpoint",
        "custom_openai_model",
        "mymemory_contact_email",
        "cronos_live_translate_whole_chapter",
        "tracker_chapter_sync_watermarks",
        "__APP_STATE_tracker_chapter_sync_watermarks",
        "pref_image_scale_type_key",
        "pref_zoom_start_key",
        "pref_reading_mode_type_key",
        "pref_default_reading_mode_key",
        "pref_default_home_tab",
        "pref_app_layout_style",
        "pref_app_background_style",
        "pref_background_animation_mode",
        "pref_performance_profile",
        "pref_custom_background_gif_path",
        "pref_custom_background_png_path",
        "pref_custom_accent_hex",
        "nox_showcase_profile_v1",
        "nox_gamification_state_v1",
        "last_version_code",
        "sync_service",
        "extension_installer",
        "discord_accounts",
        "disabled_repos",
        "show_translations",
    )

    private val foreignQuarantinedPrefixes = listOf(
        "translation_",
        "translate_",
        "novel_translation_",
        "novel_translate_",
        "auto_translate_",
        "ocr_",
        "nox_",
        "cronos_",
        "discord_",
        "telegram_",
        "pref_telegram_",
        "pref_connections_",
        "pref_discord_rpc_",
        "pref_mangasync_",
        "track_token_",
        "eh_",
        "__APP_STATE_",
    )

    fun detectOrigin(rawPreferences: Map<String, Any?>): Origin {
        val origin = rawPreferences[SCHEMA_ORIGIN_KEY] as? String
        val version = (rawPreferences[SCHEMA_VERSION_KEY] as? Number)?.toInt() ?: 0
        return if (origin == SCHEMA_ORIGIN_VALUE && version >= 1) {
            Origin.PROJECT_NOX
        } else {
            Origin.FOREIGN_OR_LEGACY
        }
    }

    fun evaluate(
        key: String,
        value: Any?,
        origin: Origin,
        existingLocalValue: Any?,
        context: android.content.Context? = null,
    ): Decision {
        if (key == SCHEMA_ORIGIN_KEY || key == SCHEMA_VERSION_KEY || key.startsWith("__APP_STATE_")) {
            return Decision.Reject("internal schema or app-state marker")
        }
        if (key == "__PRIVATE_nox_app_site_vault_v1") {
            return Decision.Reject("hardware-bound site account vault")
        }
        if (key.startsWith("translation_cache_y7_") || key == "translation_cache_scopes_y12") {
            return Decision.Reject("obsolete translation cache bloat")
        }
        if (key == "base_storage_directory" || key == "storage_dir") {
            val raw = (value as? String)?.trim().orEmpty()
            if (raw.isNotEmpty()) {
                if (raw.startsWith("content://")) {
                    val hasPerm = context?.contentResolver?.persistedUriPermissions
                        ?.any { it.uri.toString() == raw && it.isReadPermission } == true
                    if (!hasPerm) {
                        return Decision.Reject("inaccessible SAF storage URI from another device")
                    }
                } else if (raw.startsWith("/") && !java.io.File(raw).exists()) {
                    return Decision.Reject("nonexistent local storage path from backup")
                }
            }
        }
        if (key == "pref_custom_background_gif_path" || key == "pref_custom_background_png_path") {
            val raw = (value as? String)?.trim().orEmpty()
            if (raw.isNotEmpty() && !java.io.File(raw).isFile) {
                return Decision.Reject("nonexistent custom background file from backup")
            }
        }

        // Never overwrite non-blank local credentials/secrets with empty values from a backup.
        if (key in apiSecretKeys || key.startsWith("__PRIVATE_")) {
            if (origin == Origin.FOREIGN_OR_LEGACY && key != "source_languages") {
                return Decision.Reject("quarantined credential/secret key from foreign backup")
            }
            val incomingStr = value as? String
            val localStr = existingLocalValue as? String
            if (incomingStr != null && incomingStr.isBlank() && !localStr.isNullOrBlank()) {
                return Decision.Reject("preserve existing non-blank local credential")
            }
        }

        if (origin == Origin.FOREIGN_OR_LEGACY) {
            // Foreign forks reuse keys like ocr_engine / translation_engine / translation_font
            // with incompatible enum ordinals, layouts, or scale semantics. Quarantine them so a
            // migration restore never corrupts Project Nox translation or layout state.
            if (key in foreignQuarantinedKeys ||
                foreignQuarantinedPrefixes.any { key.startsWith(it) }
            ) {
                return Decision.Reject("quarantined foreign-fork key")
            }
        }

        return when (key) {
            "ocr_engine" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric ocr_engine")
                if (OcrEngineType.entries.any { it.preferenceValue == intVal }) {
                    Decision.Accept(intVal)
                } else {
                    Decision.Reject("out-of-range ocr_engine=$intVal")
                }
            }
            "translation_engine", "novel_translation_engine" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric translation_engine")
                if (intVal in TextTranslators.entries.indices) {
                    Decision.Accept(intVal)
                } else {
                    Decision.Reject("out-of-range translation_engine=$intVal")
                }
            }
            "translation_fallback_engine", "novel_translation_fallback_engine" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric fallback engine")
                if (TranslationFallbackEngine.entries.any { it.preferenceValue == intVal }) {
                    Decision.Accept(intVal)
                } else {
                    Decision.Reject("out-of-range fallback engine=$intVal")
                }
            }
            "translation_font" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric translation_font")
                if (TranslationFont.entries.any { it.preferenceValue == intVal }) {
                    Decision.Accept(intVal)
                } else {
                    Decision.Reject("out-of-range translation_font=$intVal")
                }
            }
            "nox_ocr_performance_profile", "nox_ocr_reading_order_mode" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric ocr mode")
                if (intVal in 0..2) {
                    Decision.Accept(intVal)
                } else {
                    Decision.Reject("out-of-range ocr mode=$intVal")
                }
            }
            "translate_language_from", "novel_translate_language_from" -> {
                val raw = (value as? String)?.trim().orEmpty()
                if (raw.equals(TranslationPreferences.AUTO_SOURCE_LANGUAGE, ignoreCase = true)) {
                    Decision.Accept(TranslationPreferences.AUTO_SOURCE_LANGUAGE)
                } else {
                    val matched = TextRecognizerLanguage.entries.firstOrNull {
                        it.name.equals(raw, ignoreCase = true) || it.code.equals(raw, ignoreCase = true)
                    }
                    if (matched != null) Decision.Accept(matched.name) else Decision.Reject("invalid source lang=$raw")
                }
            }
            "translate_language_to", "novel_translate_language_to" -> {
                val raw = (value as? String)?.trim().orEmpty()
                if (raw.equals(TranslationPreferences.AUTO_TARGET_LANGUAGE, ignoreCase = true)) {
                    Decision.Accept(TranslationPreferences.AUTO_TARGET_LANGUAGE)
                } else {
                    val matched = TextTranslatorLanguage.entries.firstOrNull {
                        it.name.equals(raw, ignoreCase = true) || it.code.equals(raw, ignoreCase = true)
                    }
                    if (matched != null) Decision.Accept(matched.name) else Decision.Reject("invalid target lang=$raw")
                }
            }
            "pref_app_theme" -> {
                val raw = (value as? String)?.trim().orEmpty()
                val valid = AppTheme.entries.any { it.name == raw && it.name !in deprecatedThemes }
                if (valid) Decision.Accept(raw) else Decision.Reject("unknown theme=$raw")
            }
            "pref_app_layout_style" -> {
                val raw = (value as? String)?.trim().orEmpty()
                if (AppLayoutStyle.entries.any { it.name == raw }) {
                    Decision.Accept(raw)
                } else {
                    Decision.Reject("unknown layout=$raw")
                }
            }
            "pref_app_background_style" -> {
                val raw = (value as? String)?.trim().orEmpty()
                if (AppBackgroundStyle.entries.any { it.name == raw }) {
                    Decision.Accept(raw)
                } else {
                    Decision.Reject("unknown background=$raw")
                }
            }
            "pref_feed_sections" -> {
                val raw = (value as? String)?.trim().orEmpty()
                if (raw.isEmpty()) {
                    Decision.Accept("")
                } else {
                    val decoded = runCatching { json.decodeFromString<List<FeedSection>>(raw) }.getOrNull()
                    if (decoded != null) Decision.Accept(raw) else Decision.Reject("malformed pref_feed_sections")
                }
            }
            "pref_feed_timeout_seconds" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric pref_feed_timeout_seconds")
                if (intVal in 15..120) Decision.Accept(intVal) else Decision.Reject("out-of-range pref_feed_timeout_seconds=$intVal")
            }
            "pref_feed_show_saved_searches" -> {
                if (value is Boolean) Decision.Accept(value) else Decision.Reject("non-boolean pref_feed_show_saved_searches")
            }
            "pref_saved_searches" -> {
                val raw = (value as? String)?.trim().orEmpty()
                if (raw.isEmpty()) {
                    Decision.Accept("")
                } else {
                    val decoded = runCatching { json.decodeFromString<List<SavedSearch>>(raw) }.getOrNull()
                    if (decoded != null) Decision.Accept(raw) else Decision.Reject("malformed pref_saved_searches")
                }
            }
            "source_languages", "anime_source_languages", "novel_source_languages" -> {
                val incoming = (value as? Set<*>)?.filterIsInstance<String>()
                    ?.map(::normalizeLangCode)?.filter { it.isNotEmpty() }?.toSet()
                    ?: return Decision.Reject("non-set $key")
                val existing = (existingLocalValue as? Set<*>)?.filterIsInstance<String>().orEmpty()
                if (incoming.isEmpty() && existing.isNotEmpty()) {
                    Decision.Reject("prevent wiping $key with empty set")
                } else {
                    Decision.Accept(incoming)
                }
            }
            "pref_image_scale_type_key" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric image scale type")
                if (intVal in 1..6) Decision.Accept(intVal) else Decision.Reject("out-of-range image scale=$intVal")
            }
            "pref_zoom_start_key" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric zoom start")
                if (intVal in 1..4) Decision.Accept(intVal) else Decision.Reject("out-of-range zoom start=$intVal")
            }
            "pref_reader_theme_key" -> {
                val intVal = (value as? Number)?.toInt()
                    ?: return Decision.Reject("non-numeric reader theme")
                if (intVal in 0..3) Decision.Accept(intVal) else Decision.Reject("out-of-range reader theme=$intVal")
            }
            else -> Decision.Accept()
        }
    }

    /**
     * Post-restore invariant repair for [TranslationPreferences] so any out-of-range, missing-key
     * online engine, or corrupted state in preferences is healed cleanly without touching valid user choices.
     */
    fun repairTranslationPreferences(
        prefs: TranslationPreferences,
        context: android.content.Context? = null,
    ) {
        val modelManager = context?.let {
            runCatching { eu.kanade.translation.recognizer.OcrModelManager.getInstance(it) }.getOrNull()
        }
        modelManager?.verifyAndCleanCorruptedModels()

        val ocrType = OcrEngineType.fromPref(prefs.ocrEngine())
        val ocrMissingPrereq = when (ocrType) {
            OcrEngineType.OCR_SPACE -> prefs.ocrSpaceApiKey().get().isBlank()
            OcrEngineType.GEMINI_VISION ->
                prefs.ocrGeminiApiKey().get().isBlank() &&
                    prefs.llmApiKey(tachiyomi.domain.translation.TranslationLlmProvider.GEMINI).get().isBlank()
            OcrEngineType.GOOGLE_CLOUD_VISION -> prefs.ocrGoogleVisionApiKey().get().isBlank()
            OcrEngineType.AZURE_AI_VISION -> prefs.ocrAzureVisionApiKey().get().isBlank()
            OcrEngineType.CUSTOM_VISION_API -> prefs.ocrCustomApiKey().get().isBlank()
            OcrEngineType.OPENROUTER_VISION -> prefs.openRouterApiKey().get().isBlank()
            OcrEngineType.OPENAI_VISION -> prefs.openAiApiKey().get().isBlank()
            OcrEngineType.PC_SERVER -> prefs.ocrPcServerUrl().get().isBlank()
            OcrEngineType.DBNET_HYBRID -> modelManager != null && (
                !eu.kanade.translation.recognizer.SmartOcrEngine.isArm64Device() ||
                    !modelManager.isPackInstalled(eu.kanade.translation.recognizer.OcrModelManager.PACK_DBNET_V3)
                )
            else -> false
        }
        if (ocrMissingPrereq) {
            prefs.ocrEngine().set(OcrEngineType.MEGA_OCR.preferenceValue)
        }

        TranslationFont.fromPref(prefs.translationFont())
        val engIdx = prefs.translationEngine().get()
        if (engIdx !in TextTranslators.entries.indices || isTranslatorMissingPrereq(TextTranslators.entries[engIdx], prefs)) {
            prefs.translationEngine().set(TextTranslators.MEGA.ordinal)
        }
        val novelEngIdx = prefs.novelTranslationEngine().get()
        if (novelEngIdx !in TextTranslators.entries.indices || isTranslatorMissingPrereq(TextTranslators.entries[novelEngIdx], prefs)) {
            prefs.novelTranslationEngine().set(TextTranslators.MEGA.ordinal)
        }
        val fbVal = prefs.translationFallbackEngine().get()
        if (TranslationFallbackEngine.entries.none { it.preferenceValue == fbVal }) {
            prefs.translationFallbackEngine().set(TranslationFallbackEngine.ML_KIT.preferenceValue)
        }
        val novelFbVal = prefs.novelTranslationFallbackEngine().get()
        if (TranslationFallbackEngine.entries.none { it.preferenceValue == novelFbVal }) {
            prefs.novelTranslationFallbackEngine().set(TranslationFallbackEngine.ML_KIT.preferenceValue)
        }
        if (prefs.noxOcrPerformanceProfileSafe() !in 0..2) {
            prefs.ocrPerformanceProfile().set(0)
        }
        if (prefs.ocrReadingOrderMode().get() !in 0..2) {
            prefs.ocrReadingOrderMode().set(0)
        }
        val fromLang = prefs.translateFromLanguage().get().trim()
        if (fromLang.isNotEmpty() &&
            !fromLang.equals(TranslationPreferences.AUTO_SOURCE_LANGUAGE, ignoreCase = true) &&
            TextRecognizerLanguage.entries.none { it.name.equals(fromLang, ignoreCase = true) }
        ) {
            prefs.translateFromLanguage().set(TranslationPreferences.AUTO_SOURCE_LANGUAGE)
        }
        val toLang = prefs.translateToLanguage().get().trim()
        if (toLang.isNotEmpty() &&
            !toLang.equals(TranslationPreferences.AUTO_TARGET_LANGUAGE, ignoreCase = true) &&
            TextTranslatorLanguage.entries.none { it.name.equals(toLang, ignoreCase = true) }
        ) {
            prefs.translateToLanguage().set(TranslationPreferences.defaultTargetLanguageFromLocale())
        }
        if (modelManager != null && !modelManager.areEssentialLocalModelsInstalled()) {
            prefs.localModelsPrompted().set(false)
        }
        prefs.ensureNovelPreferencesMigrated()
        prefs.ensureRodada034DefaultsMigrated()
        prefs.ensureRodada050DefaultsMigrated()
    }

    private fun isTranslatorMissingPrereq(engine: TextTranslators, prefs: TranslationPreferences): Boolean =
        when (engine) {
            TextTranslators.GEMINI -> prefs.llmApiKey(tachiyomi.domain.translation.TranslationLlmProvider.GEMINI).get().isBlank()
            TextTranslators.GROQ -> prefs.llmApiKey(tachiyomi.domain.translation.TranslationLlmProvider.GROQ).get().isBlank()
            TextTranslators.GROK -> prefs.llmApiKey(tachiyomi.domain.translation.TranslationLlmProvider.GROK).get().isBlank()
            TextTranslators.DEEPL -> prefs.deepLApiKey().get().isBlank()
            TextTranslators.AZURE_TRANSLATOR -> prefs.azureTranslatorApiKey().get().isBlank()
            TextTranslators.DEEPSEEK -> prefs.deepSeekApiKey().get().isBlank()
            TextTranslators.OPENROUTER -> prefs.openRouterApiKey().get().isBlank()
            TextTranslators.OPENAI -> prefs.openAiApiKey().get().isBlank()
            TextTranslators.ANTHROPIC -> prefs.anthropicApiKey().get().isBlank()
            TextTranslators.CUSTOM_OPENAI -> prefs.customOpenAiEndpoint().get().isBlank()
            TextTranslators.LIBRE_TRANSLATE -> prefs.libreTranslateUrl().get().isBlank()
            else -> false
        }

    private fun normalizeLangCode(raw: String): String {
        val trimmed = raw.trim()
        return when (trimmed.lowercase()) {
            "pt-br", "pt_br" -> "pt-BR"
            "zh-cn", "zh_cn", "zh-hans" -> "zh-CN"
            "zh-tw", "zh_tw", "zh-hant" -> "zh-TW"
            "es-419", "es_419" -> "es-419"
            else -> trimmed
        }
    }

    private fun TranslationPreferences.noxOcrPerformanceProfileSafe(): Int = ocrPerformanceProfile().get()
}
