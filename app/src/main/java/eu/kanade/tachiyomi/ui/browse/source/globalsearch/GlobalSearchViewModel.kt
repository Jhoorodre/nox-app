package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.kanade.tachiyomi.source.Source

class GlobalSearchViewModel(
    initialQuery: String,
    initialExtensionFilter: String?,
) : SearchViewModel(
    initialState = State(searchQuery = initialQuery, category = SearchCategory.MANGA),
    category = SearchCategory.MANGA,
) {

    companion object {
        val INITIAL_QUERY_KEY = CreationExtras.Key<String>()
        val INITIAL_EXTENSION_FILTER_KEY = CreationExtras.Key<String?>()

        val Factory = viewModelFactory {
            initializer {
                GlobalSearchViewModel(
                    initialQuery = get(INITIAL_QUERY_KEY)!!,
                    initialExtensionFilter = get(INITIAL_EXTENSION_FILTER_KEY),
                )
            }
        }
    }

    init {
        extensionFilter = initialExtensionFilter
        if (!initialExtensionFilter.isNullOrBlank()) {
            setSourceFilter(SourceFilter.All, persist = false)
        } else {
            initializeDefaultSourceFilter()
        }
        if (initialQuery.isNotBlank() || !initialExtensionFilter.isNullOrBlank()) {
            search()
        }
    }
}
