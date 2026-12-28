package eu.kanade.domain.source.interactor

import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import tachiyomi.domain.source.model.Pin
import tachiyomi.domain.source.model.Pins
import tachiyomi.domain.source.model.Source
import tachiyomi.domain.source.repository.SourceRepository
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class GetEnabledAnimeSources(
    private val repository: SourceRepository = Injekt.get(),
    private val preferences: SourcePreferences = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
) {

    fun subscribe(): Flow<List<Source>> {
        val langPref = preferences.installedSourceLanguages(SourceFilterCategory.ANIME)
        val disabledPref = preferences.disabledSourcesFor(SourceFilterCategory.ANIME)
        val sortPref = preferences.sourceSortMode(SourceFilterCategory.ANIME)
        return combine(
            preferences.pinnedSources.changes(),
            langPref.changes(),
            disabledPref.changes(),
            sortPref.changes(),
            preferences.lastUsedSource.changes(),
            repository.getSources(),
        ) { values ->
            @Suppress("UNCHECKED_CAST")
            val pinnedSourceIds = values[0] as Set<String>
            @Suppress("UNCHECKED_CAST")
            val enabledLanguages = values[1] as Set<String>
            @Suppress("UNCHECKED_CAST")
            val disabledSources = values[2] as Set<String>
            val sortMode = values[3] as String
            val lastUsedSource = values[4] as Long
            @Suppress("UNCHECKED_CAST")
            val sources = values[5] as List<Source>
            formatEnabledAnimeSources(
                sources = sources,
                pinnedSourceIds = pinnedSourceIds,
                enabledLanguages = enabledLanguages,
                disabledSources = disabledSources,
                sortMode = sortMode,
                lastUsedSource = lastUsedSource,
            )
        }
            .distinctUntilChanged()
    }

    fun snapshot(): List<Source> {
        val domainSources = sourceManager.getAll().map { src ->
            val clazz = src.javaClass
            val isAnime = src is eu.kanade.tachiyomi.animesource.AnimeSource ||
                clazz.name.contains("anime", ignoreCase = true)
            Source(
                id = src.id,
                lang = src.lang,
                name = src.name,
                supportsLatest = false,
                isStub = false,
                isNovel = false,
                isAnime = isAnime,
            )
        }
        return formatEnabledAnimeSources(
            sources = domainSources,
            pinnedSourceIds = preferences.pinnedSources.get(),
            enabledLanguages = preferences.installedSourceLanguages(SourceFilterCategory.ANIME).get(),
            disabledSources = preferences.disabledSourcesFor(SourceFilterCategory.ANIME).get(),
            sortMode = preferences.sourceSortMode(SourceFilterCategory.ANIME).get(),
            lastUsedSource = preferences.lastUsedSource.get(),
        )
    }

    private fun formatEnabledAnimeSources(
        sources: List<Source>,
        pinnedSourceIds: Set<String>,
        enabledLanguages: Set<String>,
        disabledSources: Set<String>,
        sortMode: String,
        lastUsedSource: Long,
    ): List<Source> {
        val comparator = when (sortMode) {
            "name_desc" -> compareByDescending<Source, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            "lang_asc" -> compareBy<Source, String>(LocaleHelper.comparator) { LocaleHelper.canonicalizeLanguageCode(it.lang) }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            else -> compareBy<Source, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        return sources
            .filter { it.isAnime }
            .filter { SourceLanguageMatcher.matchesInstalledSource(it.lang, enabledLanguages) }
            .filterNot { it.id.toString() in disabledSources }
            .distinctBy { it.id }
            .sortedWith(comparator)
            .flatMap {
                val flag = if ("${it.id}" in pinnedSourceIds) Pins.pinned else Pins.unpinned
                val source = it.copy(pin = flag)
                val toFlatten = mutableListOf(source)
                if (source.id == lastUsedSource) {
                    toFlatten.add(source.copy(isUsedLast = true, pin = source.pin - Pin.Actual))
                }
                toFlatten
            }
    }
}
