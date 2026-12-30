package eu.kanade.domain.source.service

import eu.kanade.domain.source.interactor.SetMigrateSorting
import eu.kanade.domain.source.interactor.SourceLanguageMatcher
import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.domain.migration.models.MigrationFlag
import eu.kanade.domain.source.model.ContentRating
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.preference.getLongArray
import tachiyomi.domain.library.model.LibraryDisplayMode

class SourcePreferences(
    preferenceStore: PreferenceStore,
) {

    val sourceDisplayMode: Preference<LibraryDisplayMode> = preferenceStore.getObjectFromString(
        "pref_display_mode_catalogue",
        LibraryDisplayMode.default,
        LibraryDisplayMode.Serializer::serialize,
        LibraryDisplayMode.Serializer::deserialize,
    )

    val enabledLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "source_languages",
        LocaleHelper.getDefaultEnabledLanguages(),
    )

    val enabledAnimeLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "anime_source_languages",
        LocaleHelper.getDefaultEnabledLanguages(),
    )

    val enabledNovelLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "novel_source_languages",
        LocaleHelper.getDefaultEnabledLanguages() - "all",
    )

    val solverrDisabledSources: Preference<Set<String>> = preferenceStore.getStringSet(
        "solverr_disabled_sources",
        emptySet(),
    )

    val disabledSources: Preference<Set<String>> = preferenceStore.getStringSet("hidden_catalogues", emptySet())

    val incognitoExtensions: Preference<Set<String>> = preferenceStore.getStringSet("incognito_extensions", emptySet())

    val pinnedSources: Preference<Set<String>> = preferenceStore.getStringSet("pinned_catalogues", emptySet())

    val lastUsedSource: Preference<Long> = preferenceStore.getLong(
        Preference.appStateKey("last_catalogue_source"),
        -1,
    )

    val showNsfwSource: Preference<Boolean> = preferenceStore.getBoolean("show_nsfw_source", true)

    /**
     * Tri-state replacement for [showNsfwSource]. The stored value starts at -1 so the first read
     * can migrate the legacy boolean instead of silently resetting the user's choice.
     */
    val contentRating: Preference<Int> = preferenceStore.getInt("pref_content_rating", -1)

    fun contentRatingValue(): ContentRating {
        val stored = contentRating.get()
        if (stored >= 0) {
            return ContentRating.entries.getOrElse(stored) { ContentRating.MIXED }
        }
        val migrated = if (showNsfwSource.get()) ContentRating.MIXED else ContentRating.SAFE
        contentRating.set(migrated.ordinal)
        return migrated
    }

    val migrationSortingMode: Preference<SetMigrateSorting.Mode> = preferenceStore.getEnum(
        "pref_migration_sorting",
        SetMigrateSorting.Mode.ALPHABETICAL,
    )

    val migrationSortingDirection: Preference<SetMigrateSorting.Direction> = preferenceStore.getEnum(
        "pref_migration_direction",
        SetMigrateSorting.Direction.ASCENDING,
    )

    val hideInLibraryItems: Preference<Boolean> = preferenceStore.getBoolean("browse_hide_in_library_items", false)

    val extensionRepos: Preference<Set<String>> = preferenceStore.getStringSet("extension_repos", emptySet())

    val extensionUpdatesCount: Preference<Int> = preferenceStore.getInt("ext_updates_count", 0)

    val trustedExtensions: Preference<Set<String>> = preferenceStore.getStringSet(
        Preference.appStateKey("trusted_extensions"),
        emptySet(),
    )

    val globalSearchFilterState: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("has_filters_toggle_state"),
        false,
    )

    val migrationSources: Preference<List<Long>> = preferenceStore.getLongArray("migration_sources", emptyList())

    val migrationFlags: Preference<Set<MigrationFlag>> = preferenceStore.getObjectFromInt(
        key = "migration_flags",
        defaultValue = MigrationFlag.entries.toSet(),
        serializer = { MigrationFlag.toBit(it) },
        deserializer = { value: Int -> MigrationFlag.fromBit(value) },
    )

    val migrationDeepSearchMode: Preference<Boolean> = preferenceStore.getBoolean("migration_deep_search", false)

    val migrationPrioritizeByChapters: Preference<Boolean> = preferenceStore.getBoolean(
        "migration_prioritize_by_chapters",
        false,
    )

    val migrationHideUnmatched: Preference<Boolean> = preferenceStore.getBoolean("migration_hide_unmatched", false)

    val migrationHideWithoutUpdates: Preference<Boolean> = preferenceStore.getBoolean(
        "migration_hide_without_updates",
        false,
    )

    // --- Adendo 05 (AD5-01): Preferências independentes de filtro de fontes instaladas por categoria ---
    // Separadas das preferências da loja de extensões (enabledLanguages / enabledAnimeLanguages / enabledNovelLanguages).
    private val mangaInstalledLanguagesMigrated: Preference<Boolean> = preferenceStore.getBoolean(
        "manga_installed_source_languages_v1",
        false,
    )

    val mangaInstalledSourceLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "manga_installed_source_languages",
        LocaleHelper.getDefaultEnabledLanguages(),
    )

    val animeInstalledSourceLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "anime_installed_source_languages",
        LocaleHelper.getDefaultEnabledLanguages(),
    )

    val novelInstalledSourceLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "novel_installed_source_languages",
        LocaleHelper.getDefaultEnabledLanguages(),
    )

    val streamingInstalledSourceLanguages: Preference<Set<String>> = preferenceStore.getStringSet(
        "streaming_installed_source_languages",
        setOf(SourceLanguageMatcher.ALL_WILDCARD),
    )

    val disabledAnimeSources: Preference<Set<String>> = preferenceStore.getStringSet(
        "hidden_anime_catalogues",
        emptySet(),
    )

    val disabledNovelSources: Preference<Set<String>> = preferenceStore.getStringSet(
        "hidden_novel_catalogues",
        emptySet(),
    )

    val disabledStreamingSources: Preference<Set<String>> = preferenceStore.getStringSet(
        "hidden_streaming_catalogues",
        emptySet(),
    )

    val streamingAllowedFormats: Preference<Set<String>> = preferenceStore.getStringSet(
        "streaming_filter_formats",
        setOf("Stremio", "Nuvio JS", "CloudStream"),
    )

    val mangaSourceSortMode: Preference<String> = preferenceStore.getString("manga_source_sort_mode", "name_asc")
    val animeSourceSortMode: Preference<String> = preferenceStore.getString("anime_source_sort_mode", "name_asc")
    val novelSourceSortMode: Preference<String> = preferenceStore.getString("novel_source_sort_mode", "name_asc")
    val streamingSourceSortMode: Preference<String> = preferenceStore.getString("streaming_source_sort_mode", "name_asc")

    // Sticky global search source filter ("all" | "pinned" | "" = auto) (Mihon PR #1345)
    val globalSearchSourceFilter: Preference<String> = preferenceStore.getString("global_search_source_filter", "")

    fun ensureMangaInstalledSourceMigration() {
        if (!mangaInstalledLanguagesMigrated.get()) {
            val legacy = SourceLanguageMatcher.canonicalizeSet(enabledLanguages.get())
            if (legacy.isNotEmpty()) {
                mangaInstalledSourceLanguages.set(legacy)
            }
            mangaInstalledLanguagesMigrated.set(true)
        }
    }

    fun installedSourceLanguages(category: SourceFilterCategory): Preference<Set<String>> = when (category) {
        SourceFilterCategory.MANGA -> {
            ensureMangaInstalledSourceMigration()
            mangaInstalledSourceLanguages
        }
        SourceFilterCategory.ANIME -> animeInstalledSourceLanguages
        SourceFilterCategory.NOVEL -> novelInstalledSourceLanguages
        SourceFilterCategory.STREAMING -> streamingInstalledSourceLanguages
    }

    fun disabledSourcesFor(category: SourceFilterCategory): Preference<Set<String>> = when (category) {
        SourceFilterCategory.MANGA -> disabledSources
        SourceFilterCategory.ANIME -> disabledAnimeSources
        SourceFilterCategory.NOVEL -> disabledNovelSources
        SourceFilterCategory.STREAMING -> disabledStreamingSources
    }

    fun sourceSortMode(category: SourceFilterCategory): Preference<String> = when (category) {
        SourceFilterCategory.MANGA -> mangaSourceSortMode
        SourceFilterCategory.ANIME -> animeSourceSortMode
        SourceFilterCategory.NOVEL -> novelSourceSortMode
        SourceFilterCategory.STREAMING -> streamingSourceSortMode
    }

    fun resetInstalledSourceFilters(category: SourceFilterCategory) {
        when (category) {
            SourceFilterCategory.MANGA -> {
                mangaInstalledSourceLanguages.set(LocaleHelper.getDefaultEnabledLanguages())
                disabledSources.set(emptySet())
                mangaSourceSortMode.set("name_asc")
                mangaInstalledLanguagesMigrated.set(true)
            }
            SourceFilterCategory.ANIME -> {
                animeInstalledSourceLanguages.set(LocaleHelper.getDefaultEnabledLanguages())
                disabledAnimeSources.set(emptySet())
                animeSourceSortMode.set("name_asc")
            }
            SourceFilterCategory.NOVEL -> {
                novelInstalledSourceLanguages.set(LocaleHelper.getDefaultEnabledLanguages())
                disabledNovelSources.set(emptySet())
                novelSourceSortMode.set("name_asc")
            }
            SourceFilterCategory.STREAMING -> {
                streamingInstalledSourceLanguages.set(setOf(SourceLanguageMatcher.ALL_WILDCARD))
                disabledStreamingSources.set(emptySet())
                streamingAllowedFormats.set(setOf("Stremio", "Nuvio JS", "CloudStream"))
                streamingSourceSortMode.set("name_asc")
            }
        }
    }
}
