package eu.kanade.tachiyomi.ui.browse.source

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.kanade.domain.source.interactor.GetLanguagesWithSources
import eu.kanade.domain.source.interactor.ToggleLanguage
import eu.kanade.domain.source.interactor.ToggleSource
import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mihon.core.viewmodel.StateViewModel
import tachiyomi.domain.source.model.Source
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.SortedMap

class SourcesFilterViewModel(
    val category: SourceFilterCategory = SourceFilterCategory.MANGA,
    private val preferences: SourcePreferences = Injekt.get(),
    private val getLanguagesWithSources: GetLanguagesWithSources = Injekt.get(),
    private val toggleSource: ToggleSource = Injekt.get(),
    private val toggleLanguage: ToggleLanguage = Injekt.get(),
) : StateViewModel<SourcesFilterViewModel.State>(State.Loading) {

    init {
        val langPref = preferences.installedSourceLanguages(category)
        val disabledPref = preferences.disabledSourcesFor(category)
        val sortPref = preferences.sourceSortMode(category)
        viewModelScope.launch {
            combine(
                getLanguagesWithSources.subscribe(category),
                langPref.changes(),
                disabledPref.changes(),
                sortPref.changes(),
            ) { items, enabled, disabled, sortMode ->
                State.Success(
                    category = category,
                    items = items,
                    enabledLanguages = enabled,
                    disabledSources = disabled,
                    sortMode = sortMode,
                )
            }
                .catch { throwable ->
                    mutableState.update {
                        State.Error(throwable = throwable)
                    }
                }
                .collectLatest { next ->
                    mutableState.update { next }
                }
        }
    }

    fun toggleSource(source: Source) {
        toggleSource.await(source, category = category)
    }

    fun toggleLanguage(language: String) {
        val available = (mutableState.value as? State.Success)?.items?.keys ?: emptySet()
        toggleLanguage.await(language, category = category, availableLanguages = available)
    }

    fun cycleSortMode() {
        val pref = preferences.sourceSortMode(category)
        val next = when (pref.get()) {
            "name_asc" -> "name_desc"
            "name_desc" -> "lang_asc"
            else -> "name_asc"
        }
        pref.set(next)
    }

    fun resetDefaults() {
        preferences.resetInstalledSourceFilters(category)
    }

    sealed interface State {

        @Immutable
        data object Loading : State

        @Immutable
        data class Error(
            val throwable: Throwable,
        ) : State

        @Immutable
        data class Success(
            val category: SourceFilterCategory,
            val items: SortedMap<String, List<Source>>,
            val enabledLanguages: Set<String>,
            val disabledSources: Set<String>,
            val sortMode: String = "name_asc",
        ) : State {

            val isEmpty: Boolean
                get() = items.isEmpty()
        }
    }

    companion object {
        fun factory(category: SourceFilterCategory): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SourcesFilterViewModel(category = category)
            }
        }
    }
}
