package eu.kanade.domain.source.interactor

import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import tachiyomi.domain.source.model.Source
import tachiyomi.domain.source.repository.SourceRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.SortedMap

class GetLanguagesWithSources(
    private val repository: SourceRepository,
    private val preferences: SourcePreferences,
    private val extensionManager: ExtensionManager = Injekt.get(),
) {

    fun subscribe(
        category: SourceFilterCategory = SourceFilterCategory.MANGA,
    ): Flow<SortedMap<String, List<Source>>> {
        preferences.contentRatingValue()
        val langPref = preferences.installedSourceLanguages(category)
        val disabledPref = preferences.disabledSourcesFor(category)
        val sortPref = preferences.sourceSortMode(category)
        return combine(
            langPref.changes(),
            disabledPref.changes(),
            sortPref.changes(),
            preferences.contentRating.changes(),
            extensionManager.nsfwSourceIdsFlow,
            repository.getOnlineSources(),
        ) { values ->
            @Suppress("UNCHECKED_CAST")
            val enabledLanguage = values[0] as Set<String>
            @Suppress("UNCHECKED_CAST")
            val disabledSource = values[1] as Set<String>
            val sortMode = values[2] as String
            val ratingOrdinal = values[3] as Int
            @Suppress("UNCHECKED_CAST")
            val nsfwSourceIds = values[4] as Set<Long>
            @Suppress("UNCHECKED_CAST")
            val onlineSources = values[5] as List<Source>
            val allowsNsfw = resolveAllowsNsfw(ratingOrdinal, preferences)
            val categorySources = onlineSources.filter { src ->
                val catMatch = when (category) {
                    SourceFilterCategory.MANGA -> !src.isAnime && !src.isNovel
                    SourceFilterCategory.ANIME -> src.isAnime
                    SourceFilterCategory.NOVEL -> src.isNovel
                    SourceFilterCategory.STREAMING -> false
                }
                catMatch && (allowsNsfw || src.id !in nsfwSourceIds)
            }
            val enabledCanonical = enabledLanguage
                .filter { it != SourceLanguageMatcher.MULTI_OFF_SENTINEL }
                .map { LocaleHelper.canonicalizeLanguageCode(it) }
                .toSet()
            val multiOff = SourceLanguageMatcher.MULTI_OFF_SENTINEL in enabledLanguage

            val comparator = when (sortMode) {
                "name_desc" -> compareBy<Source> { it.id.toString() in disabledSource }
                    .thenByDescending(String.CASE_INSENSITIVE_ORDER) { it.name }
                else -> compareBy<Source> { it.id.toString() in disabledSource }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            }
            val sortedSources = categorySources.sortedWith(comparator)

            sortedSources
                .groupBy { LocaleHelper.canonicalizeLanguageCode(it.lang) }
                .toSortedMap(
                    compareBy<String> { lang ->
                        val active = (lang in enabledCanonical && !(lang == "all" && multiOff)) ||
                            SourceLanguageMatcher.ALL_WILDCARD in enabledLanguage
                        !active
                    }.then(LocaleHelper.comparator),
                )
        }
    }
}
