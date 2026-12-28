package eu.kanade.domain.source.interactor

import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import tachiyomi.domain.source.model.Source
import tachiyomi.domain.source.repository.SourceRepository
import java.util.SortedMap

class GetLanguagesWithSources(
    private val repository: SourceRepository,
    private val preferences: SourcePreferences,
) {

    fun subscribe(
        category: SourceFilterCategory = SourceFilterCategory.MANGA,
    ): Flow<SortedMap<String, List<Source>>> {
        val langPref = preferences.installedSourceLanguages(category)
        val disabledPref = preferences.disabledSourcesFor(category)
        val sortPref = preferences.sourceSortMode(category)
        return combine(
            langPref.changes(),
            disabledPref.changes(),
            sortPref.changes(),
            repository.getOnlineSources(),
        ) { enabledLanguage, disabledSource, sortMode, onlineSources ->
            val categorySources = onlineSources.filter { src ->
                when (category) {
                    SourceFilterCategory.MANGA -> !src.isAnime && !src.isNovel
                    SourceFilterCategory.ANIME -> src.isAnime
                    SourceFilterCategory.NOVEL -> src.isNovel
                    SourceFilterCategory.STREAMING -> false
                }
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
