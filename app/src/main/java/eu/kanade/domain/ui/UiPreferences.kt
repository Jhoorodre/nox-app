package eu.kanade.domain.ui

import android.text.format.DateFormat
import eu.kanade.domain.ui.model.AppBackgroundStyle
import eu.kanade.domain.ui.model.AppLayoutStyle
import eu.kanade.domain.ui.model.AppTheme
import eu.kanade.domain.ui.model.BackgroundAnimationMode
import eu.kanade.domain.ui.model.PerformanceProfile
import eu.kanade.domain.ui.model.TabletUiMode
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.domain.ui.model.TimeFormat
import logcat.LogPriority
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.util.system.logcat
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

class UiPreferences(
    preferenceStore: PreferenceStore,
) {

    val themeMode: Preference<ThemeMode> = preferenceStore.getEnum("pref_theme_mode_key", ThemeMode.DARK)

    val appTheme: Preference<AppTheme> = preferenceStore.getEnum(
        "pref_app_theme",
        AppTheme.NOX_OBSIDIAN_PURPLE,
    )

    val layoutStyle: Preference<AppLayoutStyle> = preferenceStore.getEnum(
        "pref_app_layout_style",
        AppLayoutStyle.NOX,
    )

    val appBackgroundStyle: Preference<AppBackgroundStyle> = preferenceStore.getEnum(
        "pref_app_background_style",
        AppBackgroundStyle.NOX_COSMIC,
    )

    val backgroundAnimationsEnabled: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_app_background_animations",
        true,
    )

    val performanceProfile: Preference<PerformanceProfile> = preferenceStore.getEnum(
        "pref_performance_profile",
        PerformanceProfile.AUTO,
    )

    val backgroundAnimationMode: Preference<BackgroundAnimationMode> = preferenceStore.getEnum(
        "pref_background_animation_mode",
        BackgroundAnimationMode.REDUCED,
    )

    val reducedImageCache: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_reduced_image_cache",
        false,
    )

    val lowConcurrencyMode: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_low_concurrency_mode",
        false,
    )

    val customBackgroundGifPath: Preference<String> = preferenceStore.getString(
        "pref_custom_background_gif_path",
        "",
    )

    val customBackgroundPngPath: Preference<String> = preferenceStore.getString(
        "pref_custom_background_png_path",
        "",
    )

    val customBackgroundDimAlpha: Preference<Int> = preferenceStore.getInt(
        "pref_custom_background_dim_alpha",
        45,
    )

    val customBackgroundBlurRadius: Preference<Int> = preferenceStore.getInt(
        "pref_custom_background_blur_radius",
        0,
    )

    val themeDarkAmoled: Preference<Boolean> = preferenceStore.getBoolean("pref_theme_dark_amoled_key", true)

    val customAccentHex: Preference<String> = preferenceStore.getString("pref_custom_accent_hex", "")

    val customSecondaryAccentHex: Preference<String> = preferenceStore.getString("pref_custom_secondary_accent_hex", "")

    // Adapted selectively from upstream Yomotsu v0.24.0 (Apache-2.0)
    // Default false so clean installs faithfully match v0.4.0; Liquid Glass stays opt-in in Appearance.
    val glassEnabled: Preference<Boolean> = preferenceStore.getBoolean("pref_glass_enabled", false)
    val profileEffects: Preference<Boolean> = preferenceStore.getBoolean("pref_profile_effects", true)
    val ambientEffect: Preference<Int> = preferenceStore.getInt("pref_ambient_effect", 0)
    val ambientIntensity: Preference<Int> = preferenceStore.getInt("pref_ambient_intensity", 2)

    // ADENDO 01/02: selectable work detail style & dual-tone Nox Ambient stage (independent of global theme)
    val workDetailStyle: Preference<String> = preferenceStore.getString("pref_work_detail_style", "nox")
    val noxAmbientEnabled: Preference<Boolean> = preferenceStore.getBoolean("pref_nox_ambient_enabled", true)
    val noxAmbientIntensity: Preference<String> = preferenceStore.getString("pref_nox_ambient_intensity", "medium")

    fun restoreNoxDefaults() {
        themeMode.set(ThemeMode.DARK)
        layoutStyle.set(AppLayoutStyle.NOX)
        appTheme.set(AppTheme.NOX_OBSIDIAN_PURPLE)
        appBackgroundStyle.set(AppBackgroundStyle.NOX_COSMIC)
        backgroundAnimationsEnabled.set(true)
        performanceProfile.set(PerformanceProfile.AUTO)
        backgroundAnimationMode.set(BackgroundAnimationMode.REDUCED)
        reducedImageCache.set(false)
        lowConcurrencyMode.set(false)
        customBackgroundDimAlpha.set(45)
        customBackgroundBlurRadius.set(0)
        themeDarkAmoled.set(true)
        customAccentHex.set("")
        customSecondaryAccentHex.set("")
        glassEnabled.set(false)
        profileEffects.set(true)
        ambientEffect.set(0)
        ambientIntensity.set(2)
        workDetailStyle.set("nox")
        noxAmbientEnabled.set(true)
        noxAmbientIntensity.set("medium")
        hideNovels.set(false)
        hideMangas.set(false)
        hideAnimes.set(false)
        hideStreaming.set(false)
        hideFeedTab.set(false)
        moveHistoryToMore.set(false)
    }

    val relativeTime: Preference<Boolean> = preferenceStore.getBoolean("relative_time_v2", true)

    val dateFormat: Preference<String> = preferenceStore.getString("app_date_format", "")

    val timeFormat: Preference<TimeFormat> = preferenceStore.getEnum("app_time_format", TimeFormat.FOLLOW_LANGUAGE)

    val tabletUiMode: Preference<TabletUiMode> = preferenceStore.getEnum("tablet_ui_mode", TabletUiMode.AUTOMATIC)

    val imagesInDescription: Preference<Boolean> = preferenceStore.getBoolean("pref_render_images_description", true)

    val panoramaCover: Preference<Boolean> = preferenceStore.getBoolean("pref_panorama_cover", false)

    val themeCoverBased: Preference<Boolean> = preferenceStore.getBoolean("pref_theme_cover_based", false)

    val groupUpdatesByTitle: Preference<Boolean> = preferenceStore.getBoolean("pref_group_updates_by_title", true)

    val lastUsedLibraryMedia: Preference<String> = preferenceStore.getString("last_used_library_media", "Manga")

    val lastUsedBrowseMedia: Preference<String> = preferenceStore.getString("last_used_browse_media", "Manga")

    // Adendo 12: all 4 primary categories visible by default (1. Mangás, 2. Animes, 3. Light Novels, 4. Streaming)
    val hideMangas: Preference<Boolean> = preferenceStore.getBoolean("pref_hide_mangas", false)

    val hideAnimes: Preference<Boolean> = preferenceStore.getBoolean("pref_hide_animes", false)

    val hideNovels: Preference<Boolean> = preferenceStore.getBoolean("pref_hide_novels", false)

    val hideStreaming: Preference<Boolean> = preferenceStore.getBoolean("pref_hide_streaming", false)

    // Adendo 12 Sec. 5: one-time first-launch popup ("Personalize sua experiência"), marked shown immediately on display
    val categoryCustomizationPopupShown: Preference<Boolean> =
        preferenceStore.getBoolean("pref_category_customization_popup_shown", false)

    val hideFeedTab: Preference<Boolean> = preferenceStore.getBoolean("pref_hide_feed_tab", false)

    val moveHistoryToMore: Preference<Boolean> = preferenceStore.getBoolean("pref_move_history_to_more", false)

    companion object {
        fun dateFormat(format: String, locale: Locale = Locale.getDefault()): DateTimeFormatter = when (format) {
            "" -> DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale)
            else -> DateTimeFormatter.ofPattern(format, locale)
        }

        fun timeFormat(timeFormat: TimeFormat, locale: Locale = Locale.getDefault(), is24HourSystem: Boolean = false): DateTimeFormatter {
            val use24Hours = when (timeFormat) {
                TimeFormat.FOLLOW_LANGUAGE -> {
                    return DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
                }

                TimeFormat.FOLLOW_SYSTEM -> is24HourSystem
                TimeFormat.HOURS_24 -> true
                TimeFormat.HOURS_12 -> false
            }

            val skeleton = if (use24Hours) "Hm" else "hm"
            val pattern = DateFormat.getBestDateTimePattern(locale, skeleton)
            return try {
                DateTimeFormatter.ofPattern(pattern, locale)
            } catch (e: IllegalArgumentException) {
                val fallbackPattern = if (use24Hours) "HH:mm" else "h:mm a"
                logcat(LogPriority.ERROR, e) {
                    "Failed to apply best pattern ('$pattern'), falling back to '$fallbackPattern'"
                }
                DateTimeFormatter.ofPattern(fallbackPattern, locale)
            }
        }

        fun dateTimeFormat(
            dateFormat: String,
            timeFormat: TimeFormat,
            locale: Locale = Locale.getDefault(),
            is24HourSystem: Boolean = false,
        ): DateTimeFormatter {
            return DateTimeFormatterBuilder()
                .append(dateFormat(dateFormat, locale))
                .appendLiteral(' ')
                .append(timeFormat(timeFormat, locale, is24HourSystem))
                .toFormatter(locale)
        }
    }
}
