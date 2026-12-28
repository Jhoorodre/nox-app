package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.kanade.tachiyomi.source.Source
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class GlobalAnimeSearchViewModel(
    initialQuery: String,
    sourceManager: SourceManager = Injekt.get(),
) : SearchViewModel(
    initialState = State(searchQuery = initialQuery, category = SearchCategory.ANIME),
    category = SearchCategory.ANIME,
    perSourceTimeoutMs = ANIME_PER_SOURCE_TIMEOUT_MS,
    sourceManager = sourceManager,
) {

    companion object {
        val INITIAL_QUERY_KEY = CreationExtras.Key<String>()

        val Factory = viewModelFactory {
            initializer {
                GlobalAnimeSearchViewModel(
                    initialQuery = get(INITIAL_QUERY_KEY) ?: "",
                )
            }
        }
    }

    init {
        initializeDefaultSourceFilter()
        if (initialQuery.isNotBlank()) {
            search()
        }
    }

    override fun getAllCategorySources(): List<Source> {
        return sourceManager.getAll()
            .distinctBy { it.id }
            .filter {
                it is eu.kanade.tachiyomi.animesource.AnimeSource ||
                    it.javaClass.name.contains("anime", ignoreCase = true)
            }
    }
}
