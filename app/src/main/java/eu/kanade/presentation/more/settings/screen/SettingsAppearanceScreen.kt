package eu.kanade.presentation.more.settings.screen

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import coil3.gif.MovieDrawable
import coil3.gif.repeatCount
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.AppBackgroundStyle
import eu.kanade.domain.ui.model.BackgroundAnimationMode
import eu.kanade.domain.ui.model.DevicePerformanceTier
import eu.kanade.domain.ui.model.PerformanceProfile
import eu.kanade.domain.ui.model.TabletUiMode
import eu.kanade.domain.ui.model.ThemeMode
import eu.kanade.domain.ui.model.TimeFormat
import eu.kanade.domain.ui.model.setAppCompatDelegateThemeMode
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.appearance.AppLanguageScreen
import eu.kanade.presentation.more.settings.widget.AccentColorPreferenceWidget
import eu.kanade.presentation.more.settings.widget.AppBackgroundPreferenceWidget
import eu.kanade.presentation.more.settings.widget.AppLayoutStylePreferenceWidget
import eu.kanade.presentation.more.settings.widget.AppThemeModePreferenceWidget
import eu.kanade.presentation.more.settings.widget.AppThemePreferenceWidget
import eu.kanade.presentation.theme.EffectPicker
import eu.kanade.presentation.util.rememberIs24HourSystem
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toLocalDateTime
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_cancel
import tachiyomi.i18n.action_ok
import tachiyomi.i18n.ambient_title
import tachiyomi.i18n.glass_enabled
import tachiyomi.i18n.glass_summary
import tachiyomi.i18n.label_default
import tachiyomi.i18n.profile_motion_enabled
import tachiyomi.i18n.profile_motion_summary
import tachiyomi.i18n.pref_animations_paused_profile
import tachiyomi.i18n.pref_animations_paused_system
import tachiyomi.i18n.pref_app_background
import tachiyomi.i18n.pref_app_background_animations
import tachiyomi.i18n.pref_app_background_animations_summary
import tachiyomi.i18n.pref_app_language
import tachiyomi.i18n.pref_app_theme
import tachiyomi.i18n.pref_category_appearance
import tachiyomi.i18n.pref_category_display
import tachiyomi.i18n.pref_category_theme
import tachiyomi.i18n.pref_color_primary
import tachiyomi.i18n.pref_color_secondary
import tachiyomi.i18n.pref_colors_restore_default
import tachiyomi.i18n.pref_custom_bg_apply
import tachiyomi.i18n.pref_custom_bg_blur
import tachiyomi.i18n.pref_custom_bg_blur_api31
import tachiyomi.i18n.pref_custom_bg_blur_summary
import tachiyomi.i18n.pref_custom_bg_overlay_opacity
import tachiyomi.i18n.pref_custom_bg_overlay_opacity_summary
import tachiyomi.i18n.pref_custom_bg_preview_title
import tachiyomi.i18n.pref_custom_bg_remove
import tachiyomi.i18n.pref_custom_bg_restore
import tachiyomi.i18n.pref_custom_gif_invalid
import tachiyomi.i18n.pref_custom_gif_pick
import tachiyomi.i18n.pref_custom_gif_pick_summary
import tachiyomi.i18n.pref_custom_gif_selected
import tachiyomi.i18n.pref_custom_png_invalid
import tachiyomi.i18n.pref_custom_png_pick
import tachiyomi.i18n.pref_custom_png_pick_summary
import tachiyomi.i18n.pref_custom_png_selected
import tachiyomi.i18n.pref_dark_theme_pure_black
import tachiyomi.i18n.pref_date_format
import tachiyomi.i18n.pref_display_images_description
import tachiyomi.i18n.pref_group_background_and_effects
import tachiyomi.i18n.pref_group_work_detail_and_nox_defaults
import tachiyomi.i18n.pref_group_updates
import tachiyomi.i18n.pref_group_updates_summary
import tachiyomi.i18n.pref_hide_animes
import tachiyomi.i18n.pref_hide_animes_summary
import tachiyomi.i18n.pref_hide_category_min_one
import tachiyomi.i18n.pref_hide_mangas
import tachiyomi.i18n.pref_hide_mangas_summary
import tachiyomi.i18n.pref_hide_streaming
import tachiyomi.i18n.pref_hide_streaming_summary
import tachiyomi.i18n.pref_nox_ambient
import tachiyomi.i18n.pref_nox_ambient_intensity
import tachiyomi.i18n.pref_nox_ambient_summary
import tachiyomi.i18n.pref_work_detail_style
import tachiyomi.i18n.pref_work_detail_style_summary
import tachiyomi.i18n.ambient_level_high
import tachiyomi.i18n.ambient_level_low
import tachiyomi.i18n.ambient_level_medium
import tachiyomi.i18n.work_detail_style_centered
import tachiyomi.i18n.work_detail_style_cinematic
import tachiyomi.i18n.work_detail_style_compact
import tachiyomi.i18n.work_detail_style_nox
import tachiyomi.i18n.pref_layout_style
import tachiyomi.i18n.pref_panorama_cover
import tachiyomi.i18n.pref_relative_format
import tachiyomi.i18n.pref_relative_format_summary
import tachiyomi.i18n.pref_restore_nox_defaults
import tachiyomi.i18n.pref_restore_nox_defaults_confirm
import tachiyomi.i18n.pref_restore_nox_defaults_summary
import tachiyomi.i18n.pref_tablet_ui_mode
import tachiyomi.i18n.pref_theme_cover_based
import tachiyomi.i18n.pref_theme_cover_based_summary
import tachiyomi.i18n.pref_time_format
import tachiyomi.i18n.relative_time_today
import tachiyomi.i18n.requires_app_restart
import tachiyomi.i18n.restored_nox_defaults
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import kotlin.time.Clock
import eu.kanade.domain.feed.FeedPreferences
import tachiyomi.i18n.pref_category_navigation_visibility
import tachiyomi.i18n.pref_feed_show_saved_searches
import tachiyomi.i18n.pref_feed_show_saved_searches_summary
import tachiyomi.i18n.pref_feed_timeout
import tachiyomi.i18n.pref_feed_timeout_summary
import tachiyomi.i18n.feed_timeout_seconds
import tachiyomi.i18n.feed_timeout_seconds_default
import tachiyomi.i18n.pref_hide_feed_tab
import tachiyomi.i18n.pref_hide_feed_tab_summary
import tachiyomi.i18n.pref_hide_novels
import tachiyomi.i18n.pref_hide_novels_summary
import tachiyomi.i18n.pref_move_history_to_more
import tachiyomi.i18n.pref_move_history_to_more_summary

object SettingsAppearanceScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_appearance

    @Composable
    override fun getPreferences(): List<Preference> {
        val uiPreferences = remember { Injekt.get<UiPreferences>() }

        return listOf(
            getThemeGroup(uiPreferences = uiPreferences),
            getBackgroundAndEffectsGroup(uiPreferences = uiPreferences),
            getWorkDetailGroup(uiPreferences = uiPreferences),
            getNavigationVisibilityGroup(uiPreferences = uiPreferences),
            getDisplayGroup(uiPreferences = uiPreferences),
        )
    }

    @Composable
    private fun getNavigationVisibilityGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val feedPreferences = remember { Injekt.get<FeedPreferences>() }
        val hideMangas by uiPreferences.hideMangas.collectAsState()
        val hideAnimes by uiPreferences.hideAnimes.collectAsState()
        val hideNovels by uiPreferences.hideNovels.collectAsState()
        val hideStreaming by uiPreferences.hideStreaming.collectAsState()
        val feedTimeoutSeconds by feedPreferences.feedTimeoutSeconds.collectAsState()
        val visibleCount = listOf(!hideMangas, !hideAnimes, !hideNovels, !hideStreaming).count { it }
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_navigation_visibility),
            preferenceItems = listOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.hideMangas,
                    title = stringResource(MR.strings.pref_hide_mangas),
                    subtitle = if (!hideMangas && visibleCount <= 1) {
                        stringResource(MR.strings.pref_hide_category_min_one)
                    } else {
                        stringResource(MR.strings.pref_hide_mangas_summary)
                    },
                    switchEnabled = hideMangas || visibleCount > 1,
                    onValueChanged = { newHide -> !(newHide && visibleCount <= 1) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.hideAnimes,
                    title = stringResource(MR.strings.pref_hide_animes),
                    subtitle = if (!hideAnimes && visibleCount <= 1) {
                        stringResource(MR.strings.pref_hide_category_min_one)
                    } else {
                        stringResource(MR.strings.pref_hide_animes_summary)
                    },
                    switchEnabled = hideAnimes || visibleCount > 1,
                    onValueChanged = { newHide -> !(newHide && visibleCount <= 1) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.hideNovels,
                    title = stringResource(MR.strings.pref_hide_novels),
                    subtitle = if (!hideNovels && visibleCount <= 1) {
                        stringResource(MR.strings.pref_hide_category_min_one)
                    } else {
                        stringResource(MR.strings.pref_hide_novels_summary)
                    },
                    switchEnabled = hideNovels || visibleCount > 1,
                    onValueChanged = { newHide -> !(newHide && visibleCount <= 1) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.hideStreaming,
                    title = stringResource(MR.strings.pref_hide_streaming),
                    subtitle = if (!hideStreaming && visibleCount <= 1) {
                        stringResource(MR.strings.pref_hide_category_min_one)
                    } else {
                        stringResource(MR.strings.pref_hide_streaming_summary)
                    },
                    switchEnabled = hideStreaming || visibleCount > 1,
                    onValueChanged = { newHide -> !(newHide && visibleCount <= 1) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.hideFeedTab,
                    title = stringResource(MR.strings.pref_hide_feed_tab),
                    subtitle = stringResource(MR.strings.pref_hide_feed_tab_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = feedPreferences.showSavedSearches,
                    title = stringResource(MR.strings.pref_feed_show_saved_searches),
                    subtitle = stringResource(MR.strings.pref_feed_show_saved_searches_summary),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = feedPreferences.feedTimeoutSeconds,
                    entries = persistentMapOf(
                        15 to stringResource(MR.strings.feed_timeout_seconds, 15),
                        30 to stringResource(MR.strings.feed_timeout_seconds, 30),
                        45 to stringResource(MR.strings.feed_timeout_seconds_default, 45),
                        60 to stringResource(MR.strings.feed_timeout_seconds, 60),
                        90 to stringResource(MR.strings.feed_timeout_seconds, 90),
                        120 to stringResource(MR.strings.feed_timeout_seconds, 120),
                    ),
                    title = stringResource(MR.strings.pref_feed_timeout),
                    subtitle = stringResource(
                        MR.strings.pref_feed_timeout_summary,
                    ) + " (${feedTimeoutSeconds.coerceIn(15, 120)}s)",
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.moveHistoryToMore,
                    title = stringResource(MR.strings.pref_move_history_to_more),
                    subtitle = stringResource(MR.strings.pref_move_history_to_more_summary),
                ),
            ),
        )
    }

    @Composable
    private fun getThemeGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current

        val themeModePref = uiPreferences.themeMode
        val themeMode by themeModePref.collectAsState()

        val appThemePref = uiPreferences.appTheme
        val appTheme by appThemePref.collectAsState()

        val amoledPref = uiPreferences.themeDarkAmoled
        val amoled by amoledPref.collectAsState()

        val customAccentPref = uiPreferences.customAccentHex
        val customAccentHex by customAccentPref.collectAsState()

        val customSecondaryAccentPref = uiPreferences.customSecondaryAccentHex
        val customSecondaryAccentHex by customSecondaryAccentPref.collectAsState()

        val layoutStylePref = uiPreferences.layoutStyle
        val layoutStyle by layoutStylePref.collectAsState()

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_theme),
            preferenceItems = listOf(
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(MR.strings.pref_layout_style),
                ) {
                    AppLayoutStylePreferenceWidget(
                        value = layoutStyle,
                        onItemClick = { layoutStylePref.set(it) },
                    )
                },
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(MR.strings.pref_app_theme),
                ) {
                    Column {
                        AppThemeModePreferenceWidget(
                            value = themeMode,
                            onItemClick = {
                                themeModePref.set(it)
                                setAppCompatDelegateThemeMode(it)
                            },
                        )

                        AppThemePreferenceWidget(
                            value = appTheme,
                            amoled = amoled,
                            onItemClick = {
                                appThemePref.set(it)
                                runCatching {
                                    Injekt.get<eu.kanade.domain.gamification.NoxGamificationManager>()
                                        .onThemeOrBackgroundChanged()
                                }
                            },
                        )

                        AccentColorPreferenceWidget(
                            valueHex = customAccentHex,
                            onSelectHex = { hex ->
                                customAccentPref.set(hex)
                                runCatching {
                                    Injekt.get<eu.kanade.domain.gamification.NoxGamificationManager>()
                                        .onThemeOrBackgroundChanged()
                                }
                            },
                            titleOverride = stringResource(MR.strings.pref_color_primary),
                            defaultFallbackHex = "#9333EA",
                        )

                        AccentColorPreferenceWidget(
                            valueHex = customSecondaryAccentHex,
                            onSelectHex = { hex ->
                                customSecondaryAccentPref.set(hex)
                                runCatching {
                                    Injekt.get<eu.kanade.domain.gamification.NoxGamificationManager>()
                                        .onThemeOrBackgroundChanged()
                                }
                            },
                            titleOverride = stringResource(MR.strings.pref_color_secondary),
                            defaultFallbackHex = "#FBBF24",
                        )

                        if (customAccentHex.isNotBlank() || customSecondaryAccentHex.isNotBlank()) {
                            TextButton(
                                onClick = {
                                    customAccentPref.set("")
                                    customSecondaryAccentPref.set("")
                                },
                            ) {
                                Text(stringResource(MR.strings.pref_colors_restore_default))
                            }
                        }
                    }
                },
                Preference.PreferenceItem.SwitchPreference(
                    preference = amoledPref,
                    title = stringResource(MR.strings.pref_dark_theme_pure_black),
                    enabled = themeMode != ThemeMode.LIGHT,
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.themeCoverBased,
                    title = stringResource(MR.strings.pref_theme_cover_based),
                    subtitle = stringResource(MR.strings.pref_theme_cover_based_summary),
                ),
                // Yōmotsu v0.24.0 (Apache-2.0): Liquid Glass and profile animations.
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.glassEnabled,
                    title = stringResource(MR.strings.glass_enabled),
                    subtitle = stringResource(MR.strings.glass_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.profileEffects,
                    title = stringResource(MR.strings.profile_motion_enabled),
                    subtitle = stringResource(MR.strings.profile_motion_summary),
                ),
            ),
        )
    }

    @Composable
    private fun getBackgroundAndEffectsGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val backgroundStylePref = uiPreferences.appBackgroundStyle
        val backgroundStyle by backgroundStylePref.collectAsState()
        val backgroundAnimationsPref = uiPreferences.backgroundAnimationsEnabled
        val backgroundAnimationsEnabled by backgroundAnimationsPref.collectAsState()
        val performanceProfilePref = uiPreferences.performanceProfile
        val performanceProfile by performanceProfilePref.collectAsState()
        val backgroundAnimModePref = uiPreferences.backgroundAnimationMode
        val backgroundAnimMode by backgroundAnimModePref.collectAsState()
        val customGifPathPref = uiPreferences.customBackgroundGifPath
        val customGifPath by customGifPathPref.collectAsState()
        val customPngPathPref = uiPreferences.customBackgroundPngPath
        val customPngPath by customPngPathPref.collectAsState()
        val customDimAlpha by uiPreferences.customBackgroundDimAlpha.collectAsState()
        val customBlurRadius by uiPreferences.customBackgroundBlurRadius.collectAsState()
        val scope = rememberCoroutineScope()
        val invalidGifMsg = stringResource(MR.strings.pref_custom_gif_invalid)
        val invalidPngMsg = stringResource(MR.strings.pref_custom_png_invalid)

        var pendingPreviewPath by remember { mutableStateOf<String?>(null) }
        var pendingPreviewIsGif by remember { mutableStateOf(false) }

        val gifPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val previewPath = withContext(Dispatchers.IO) {
                    runCatching {
                        val maxBytes = 24L * 1024L * 1024L
                        val destDir = File(context.filesDir, "backgrounds").apply { mkdirs() }
                        val previewFile = File(destDir, "preview_${System.currentTimeMillis()}.gif")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val header = ByteArray(6)
                            val hRead = input.read(header)
                            val headerStr = if (hRead == 6) String(header, Charsets.US_ASCII) else ""
                            if (headerStr != "GIF87a" && headerStr != "GIF89a") {
                                return@runCatching null
                            }
                            previewFile.outputStream().use { out ->
                                out.write(header, 0, hRead)
                                val buf = ByteArray(16 * 1024)
                                var total = hRead.toLong()
                                while (true) {
                                    val n = input.read(buf)
                                    if (n == -1) break
                                    total += n
                                    if (total > maxBytes) {
                                        previewFile.delete()
                                        return@runCatching null
                                    }
                                    out.write(buf, 0, n)
                                }
                            }
                            val decodedValid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                runCatching {
                                    val source = ImageDecoder.createSource(previewFile)
                                    val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                                        if (info.size.width <= 0 || info.size.height <= 0) {
                                            error("Empty GIF dimensions")
                                        }
                                        decoder.setTargetSize(
                                            info.size.width.coerceAtMost(256),
                                            info.size.height.coerceAtMost(256),
                                        )
                                    }
                                    drawable is AnimatedImageDrawable || drawable != null
                                }.getOrDefault(false)
                            } else {
                                @Suppress("DEPRECATION")
                                runCatching {
                                    val m = android.graphics.Movie.decodeFile(previewFile.absolutePath)
                                    m != null && m.width() > 0 && m.height() > 0
                                }.getOrDefault(false)
                            }
                            if (!decodedValid) {
                                previewFile.delete()
                                return@runCatching null
                            }
                            previewFile.absolutePath
                        }
                    }.getOrNull()
                }
                if (previewPath != null) {
                    pendingPreviewPath?.let { old -> runCatching { File(old).delete() } }
                    pendingPreviewIsGif = true
                    pendingPreviewPath = previewPath
                } else {
                    context.toast(invalidGifMsg)
                }
            }
        }

        val pngPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val previewPath = withContext(Dispatchers.IO) {
                    runCatching {
                        val maxBytes = 24L * 1024L * 1024L
                        val destDir = File(context.filesDir, "backgrounds").apply { mkdirs() }
                        val previewFile = File(destDir, "preview_${System.currentTimeMillis()}.png")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            previewFile.outputStream().use { out ->
                                val buf = ByteArray(16 * 1024)
                                var total = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n == -1) break
                                    total += n
                                    if (total > maxBytes) {
                                        previewFile.delete()
                                        return@runCatching null
                                    }
                                    out.write(buf, 0, n)
                                }
                            }
                        } ?: return@runCatching null
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(previewFile.absolutePath, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                            previewFile.delete()
                            return@runCatching null
                        }
                        previewFile.absolutePath
                    }.getOrNull()
                }
                if (previewPath != null) {
                    pendingPreviewPath?.let { old -> runCatching { File(old).delete() } }
                    pendingPreviewIsGif = false
                    pendingPreviewPath = previewPath
                } else {
                    context.toast(invalidPngMsg)
                }
            }
        }

        val activePreviewPath = pendingPreviewPath
        if (activePreviewPath != null) {
            val previewFile = remember(activePreviewPath) { File(activePreviewPath) }
            val isGifPreview = pendingPreviewIsGif
            AlertDialog(
                onDismissRequest = {
                    runCatching { previewFile.delete() }
                    pendingPreviewPath = null
                },
                title = { Text(text = stringResource(MR.strings.pref_custom_bg_preview_title)) },
                text = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(9f / 14f)
                            .clip(RoundedCornerShape(12.dp)),
                    ) {
                        val req = remember(activePreviewPath, isGifPreview, context) {
                            ImageRequest.Builder(context)
                                .data(previewFile)
                                .crossfade(false)
                                .allowHardware(!isGifPreview)
                                .apply {
                                    if (isGifPreview) {
                                        repeatCount(MovieDrawable.REPEAT_INFINITE)
                                    }
                                }
                                .memoryCacheKey("bg_preview_${previewFile.name}")
                                .build()
                        }
                        AsyncImage(
                            model = req,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val srcPath = activePreviewPath
                            val gif = isGifPreview
                            pendingPreviewPath = null
                            scope.launch {
                                val finalPath = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val destDir = File(context.filesDir, "backgrounds").apply { mkdirs() }
                                        val ext = if (gif) "gif" else "png"
                                        val destFile = File(destDir, "custom_bg_${System.currentTimeMillis()}.$ext")
                                        val srcFile = File(srcPath)
                                        if (!srcFile.renameTo(destFile)) {
                                            srcFile.copyTo(destFile, overwrite = true)
                                            srcFile.delete()
                                        }
                                        destFile.absolutePath
                                    }.getOrNull()
                                }
                                if (finalPath != null) {
                                    if (gif) {
                                        customGifPath.takeIf { it.isNotBlank() && it != finalPath }
                                            ?.let { runCatching { File(it).delete() } }
                                        customGifPathPref.set(finalPath)
                                        backgroundAnimationsPref.set(true)
                                        if (performanceProfile == PerformanceProfile.MAX_PERFORMANCE) {
                                            performanceProfilePref.set(PerformanceProfile.BALANCED)
                                        } else if (
                                            performanceProfile == PerformanceProfile.CUSTOM &&
                                            backgroundAnimMode == BackgroundAnimationMode.DISABLED
                                        ) {
                                            backgroundAnimModePref.set(BackgroundAnimationMode.REDUCED)
                                        }
                                        backgroundStylePref.set(AppBackgroundStyle.CUSTOM_GIF)
                                    } else {
                                        customPngPath.takeIf { it.isNotBlank() && it != finalPath }
                                            ?.let { runCatching { File(it).delete() } }
                                        customPngPathPref.set(finalPath)
                                        backgroundStylePref.set(AppBackgroundStyle.CUSTOM_PNG)
                                    }
                                } else {
                                    context.toast(if (gif) invalidGifMsg else invalidPngMsg)
                                }
                            }
                        },
                    ) {
                        Text(text = stringResource(MR.strings.pref_custom_bg_apply))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            runCatching { previewFile.delete() }
                            pendingPreviewPath = null
                        },
                    ) {
                        Text(text = stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }

        val powerManager = remember(context) {
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }
        val isCustomGifSelected = backgroundStyle == AppBackgroundStyle.CUSTOM_GIF
        val pausedBySystem = backgroundAnimationsEnabled && !isCustomGifSelected &&
            (powerManager?.isPowerSaveMode == true || !ValueAnimator.areAnimatorsEnabled())
        val pausedByProfile = backgroundAnimationsEnabled && !pausedBySystem && !isCustomGifSelected &&
            DevicePerformanceTier.resolveAnimationMode(
                profile = performanceProfile,
                customMode = backgroundAnimMode,
                animationsEnabled = true,
                context = context,
            ) == BackgroundAnimationMode.DISABLED

        val hasCustomBg = (customGifPath.isNotBlank() && File(customGifPath).exists()) ||
            (customPngPath.isNotBlank() && File(customPngPath).exists())

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_group_background_and_effects),
            preferenceItems = listOf(
                // 1. Fundo do aplicativo
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(MR.strings.pref_app_background),
                ) {
                    AppBackgroundPreferenceWidget(
                        value = backgroundStyle,
                        customPngPath = customPngPath,
                        customGifPath = customGifPath,
                        onItemClick = {
                            backgroundStylePref.set(it)
                            runCatching {
                                Injekt.get<eu.kanade.domain.gamification.NoxGamificationManager>()
                                    .onThemeOrBackgroundChanged(it.name)
                            }
                        },
                        onCustomPickRequest = { requested ->
                            if (requested == AppBackgroundStyle.CUSTOM_PNG) {
                                pngPicker.launch(arrayOf("image/png", "image/jpeg", "image/webp"))
                            } else if (requested == AppBackgroundStyle.CUSTOM_GIF) {
                                gifPicker.launch(arrayOf("image/gif"))
                            }
                        },
                    )
                },
                // 2. Fundo personalizado
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_custom_png_pick),
                    subtitle = if (customPngPath.isNotBlank() && File(customPngPath).exists()) {
                        stringResource(MR.strings.pref_custom_png_selected)
                    } else {
                        stringResource(MR.strings.pref_custom_png_pick_summary)
                    },
                    onClick = { pngPicker.launch(arrayOf("image/png", "image/jpeg", "image/webp")) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_custom_gif_pick),
                    subtitle = if (customGifPath.isNotBlank() && File(customGifPath).exists()) {
                        stringResource(MR.strings.pref_custom_gif_selected)
                    } else {
                        stringResource(MR.strings.pref_custom_gif_pick_summary)
                    },
                    onClick = { gifPicker.launch(arrayOf("image/gif")) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_custom_bg_remove),
                    enabled = hasCustomBg,
                    onClick = {
                        customGifPath.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
                        customPngPath.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
                        customGifPathPref.set("")
                        customPngPathPref.set("")
                        if (backgroundStyle == AppBackgroundStyle.CUSTOM_GIF ||
                            backgroundStyle == AppBackgroundStyle.CUSTOM_PNG
                        ) {
                            backgroundStylePref.set(AppBackgroundStyle.NOX_COSMIC)
                        }
                    },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_custom_bg_restore),
                    onClick = {
                        backgroundStylePref.set(AppBackgroundStyle.NOX_COSMIC)
                        backgroundAnimationsPref.set(true)
                        uiPreferences.customBackgroundDimAlpha.set(45)
                        uiPreferences.customBackgroundBlurRadius.set(0)
                    },
                ),
                // 3. Configurações da imagem e do fundo
                Preference.PreferenceItem.SliderPreference(
                    value = customDimAlpha.coerceIn(0, 85),
                    valueRange = 0..85,
                    steps = 16,
                    title = stringResource(MR.strings.pref_custom_bg_overlay_opacity),
                    subtitle = stringResource(MR.strings.pref_custom_bg_overlay_opacity_summary),
                    valueString = "${customDimAlpha.coerceIn(0, 85)}%",
                    enabled = backgroundStyle == AppBackgroundStyle.CUSTOM_PNG || backgroundStyle == AppBackgroundStyle.CUSTOM_GIF,
                    onValueChanged = { uiPreferences.customBackgroundDimAlpha.set(it.coerceIn(0, 85)) },
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = customBlurRadius.coerceIn(0, 16),
                    valueRange = 0..16,
                    steps = 15,
                    title = stringResource(MR.strings.pref_custom_bg_blur),
                    subtitle = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        stringResource(MR.strings.pref_custom_bg_blur_summary)
                    } else {
                        stringResource(MR.strings.pref_custom_bg_blur_api31)
                    },
                    valueString = "${customBlurRadius.coerceIn(0, 16)} dp",
                    enabled = (backgroundStyle == AppBackgroundStyle.CUSTOM_PNG || backgroundStyle == AppBackgroundStyle.CUSTOM_GIF) &&
                        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S,
                    onValueChanged = { uiPreferences.customBackgroundBlurRadius.set(it.coerceIn(0, 16)) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = backgroundAnimationsPref,
                    title = stringResource(MR.strings.pref_app_background_animations),
                    subtitle = when {
                        pausedBySystem -> stringResource(MR.strings.pref_animations_paused_system)
                        pausedByProfile -> stringResource(MR.strings.pref_animations_paused_profile)
                        else -> stringResource(MR.strings.pref_app_background_animations_summary)
                    },
                    enabled = backgroundStyle.supportsAnimation || uiPreferences.ambientEffect.collectAsState().value in 1..8,
                    onValueChanged = { enabled ->
                        if (enabled) {
                            if (performanceProfile == PerformanceProfile.MAX_PERFORMANCE) {
                                performanceProfilePref.set(PerformanceProfile.BALANCED)
                            } else if (
                                performanceProfile == PerformanceProfile.CUSTOM &&
                                backgroundAnimMode == BackgroundAnimationMode.DISABLED
                            ) {
                                backgroundAnimModePref.set(BackgroundAnimationMode.REDUCED)
                            }
                        }
                        true
                    },
                ),
                // 4. Efeitos de fundo + 5. Configurações dos efeitos disponíveis
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(MR.strings.ambient_title),
                ) {
                    EffectPicker(uiPreferences)
                },
            ),
        )
    }

    @Composable
    private fun getWorkDetailGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val customGifPath by uiPreferences.customBackgroundGifPath.collectAsState()
        val customPngPath by uiPreferences.customBackgroundPngPath.collectAsState()
        var showRestoreConfirmDialog by remember { mutableStateOf(false) }

        if (showRestoreConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showRestoreConfirmDialog = false },
                title = { Text(text = stringResource(MR.strings.pref_restore_nox_defaults)) },
                text = { Text(text = stringResource(MR.strings.pref_restore_nox_defaults_confirm)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showRestoreConfirmDialog = false
                            customGifPath.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
                            customPngPath.takeIf { it.isNotBlank() }?.let { runCatching { File(it).delete() } }
                            uiPreferences.customBackgroundGifPath.set("")
                            uiPreferences.customBackgroundPngPath.set("")
                            uiPreferences.restoreNoxDefaults()
                            setAppCompatDelegateThemeMode(ThemeMode.DARK)
                            context.toast(MR.strings.restored_nox_defaults)
                        },
                    ) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showRestoreConfirmDialog = false }) {
                        Text(text = stringResource(MR.strings.action_cancel))
                    }
                },
            )
        }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_group_work_detail_and_nox_defaults),
            preferenceItems = listOf(
                Preference.PreferenceItem.ListPreference(
                    preference = uiPreferences.workDetailStyle,
                    entries = persistentMapOf(
                        "nox" to stringResource(MR.strings.work_detail_style_nox),
                        "cinematic" to stringResource(MR.strings.work_detail_style_cinematic),
                        "centered" to stringResource(MR.strings.work_detail_style_centered),
                        "compact" to stringResource(MR.strings.work_detail_style_compact),
                    ),
                    title = stringResource(MR.strings.pref_work_detail_style),
                    subtitle = stringResource(MR.strings.pref_work_detail_style_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.noxAmbientEnabled,
                    title = stringResource(MR.strings.pref_nox_ambient),
                    subtitle = stringResource(MR.strings.pref_nox_ambient_summary),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = uiPreferences.noxAmbientIntensity,
                    entries = persistentMapOf(
                        "low" to stringResource(MR.strings.ambient_level_low),
                        "medium" to stringResource(MR.strings.ambient_level_medium),
                        "high" to stringResource(MR.strings.ambient_level_high),
                    ),
                    title = stringResource(MR.strings.pref_nox_ambient_intensity),
                    enabled = uiPreferences.noxAmbientEnabled.collectAsState().value,
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_restore_nox_defaults),
                    subtitle = stringResource(MR.strings.pref_restore_nox_defaults_summary),
                    onClick = { showRestoreConfirmDialog = true },
                ),
            ),
        )
    }

    @Composable
    private fun getDisplayGroup(
        uiPreferences: UiPreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val locale = LocalLocale.current
        val is24HourSystem = rememberIs24HourSystem()

        val now = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).toJavaLocalDateTime() }

        val dateFormat by uiPreferences.dateFormat.collectAsState()
        val formattedDateNow = remember(dateFormat) {
            UiPreferences.dateFormat(dateFormat, locale.platformLocale).format(now)
        }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_display),
            preferenceItems = listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_app_language),
                    onClick = { navigator.push(AppLanguageScreen()) },
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = uiPreferences.tabletUiMode,
                    entries = TabletUiMode.entries
                        .associateWith { stringResource(it.titleRes) },
                    title = stringResource(MR.strings.pref_tablet_ui_mode),
                    onValueChanged = {
                        context.toast(MR.strings.requires_app_restart)
                        true
                    },
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = uiPreferences.dateFormat,
                    entries = DateFormats
                        .associateWith {
                            val formattedDate = UiPreferences.dateFormat(it, locale.platformLocale).format(now)
                            "${it.ifEmpty { stringResource(MR.strings.label_default) }} ($formattedDate)"
                        },
                    title = stringResource(MR.strings.pref_date_format),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = uiPreferences.timeFormat,
                    entries = TimeFormat.entries
                        .associateWith {
                            val formattedTime = UiPreferences.timeFormat(
                                it,
                                locale.platformLocale,
                                is24HourSystem,
                            ).format(now)
                            "${stringResource(it.titleRes)} ($formattedTime)"
                        },
                    title = stringResource(MR.strings.pref_time_format),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.relativeTime,
                    title = stringResource(MR.strings.pref_relative_format),
                    subtitle = stringResource(
                        MR.strings.pref_relative_format_summary,
                        stringResource(MR.strings.relative_time_today),
                        formattedDateNow,
                    ),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.imagesInDescription,
                    title = stringResource(MR.strings.pref_display_images_description),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.panoramaCover,
                    title = stringResource(MR.strings.pref_panorama_cover),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.groupUpdatesByTitle,
                    title = stringResource(MR.strings.pref_group_updates),
                    subtitle = stringResource(MR.strings.pref_group_updates_summary),
                ),
            ),
        )
    }
}

private val DateFormats = listOf(
    "", // Default
    "MM/dd/yy",
    "dd/MM/yy",
    "yyyy-MM-dd",
    "dd MMM yyyy",
    "MMM dd, yyyy",
)
