package eu.kanade.tachiyomi.ui.browse.extension

import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.novel.NovelExtensionManager
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.viewmodel.StateViewModel
import mihon.data.extension.service.NovelCatalogParser
import mihon.domain.extension.repository.ExtensionStoreRepository
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.atomic.AtomicBoolean

enum class ExtensionFilterType {
    MANGA,
    ANIME,
    NOVEL,
    STREAMING,
}

class ExtensionFilterViewModel(
    val type: ExtensionFilterType = ExtensionFilterType.MANGA,
    private val preferences: SourcePreferences = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val novelExtensionManager: NovelExtensionManager = Injekt.get(),
    private val extensionStoreRepository: ExtensionStoreRepository = Injekt.get(),
) : StateViewModel<ExtensionFilterState>(ExtensionFilterState.Loading) {

    companion object {
        val TYPE_KEY = CreationExtras.Key<ExtensionFilterType>()

        val Factory = viewModelFactory {
            initializer {
                ExtensionFilterViewModel(
                    type = get(TYPE_KEY) ?: ExtensionFilterType.MANGA,
                )
            }
        }
    }

    private val _events: Channel<ExtensionFilterEvent> = Channel()
    val events: Flow<ExtensionFilterEvent> = _events.receiveAsFlow()

    init {
        val (langPref, availableLanguagesFlow) = when (type) {
            ExtensionFilterType.MANGA -> {
                preferences.enabledLanguages to extensionManager.availableExtensionsFlow.map { list ->
                    list.filter { !it.isAnime && !it.pkgName.contains("animeextension") }
                        .flatMap { it.sources.map { s -> LocaleHelper.canonicalizeLanguageCode(s.lang) } }
                        .filter { it.isNotBlank() }
                        .distinct()
                }
            }
            ExtensionFilterType.ANIME -> {
                preferences.enabledAnimeLanguages to extensionManager.availableExtensionsFlow.map { list ->
                    list.filter {
                        it.isAnime || it.pkgName.contains("animeextension") ||
                            it.pkgName.startsWith("eu.kanade.tachiyomi.animeextension")
                    }
                        .flatMap { ext ->
                            val srcLangs = ext.sources.map { s -> s.lang }
                            if (srcLangs.isEmpty() && !ext.lang.isNullOrBlank()) listOf(ext.lang!!) else srcLangs
                        }
                        .map { LocaleHelper.canonicalizeLanguageCode(it) }
                        .filter { it.isNotBlank() }
                        .distinct()
                }
            }
            ExtensionFilterType.NOVEL -> {
                preferences.enabledNovelLanguages.getAndSet { current ->
                    current.map { LocaleHelper.canonicalizeLanguageCode(it) }.filter { it.isNotBlank() }.toSet()
                }
                preferences.enabledNovelLanguages to combine(
                    novelExtensionManager.availableExtensions,
                    novelExtensionManager.installedExtensions,
                ) { available, installed ->
                    (available.map { it.plugin.lang } + installed.map { it.plugin.lang })
                        .map { LocaleHelper.canonicalizeLanguageCode(it) }
                        .filter { it.isNotBlank() }
                        .distinct()
                }
            }
            ExtensionFilterType.STREAMING -> {
                preferences.enabledAnimeLanguages to kotlinx.coroutines.flow.flowOf(emptyList())
            }
        }

        val triggeredRefresh = AtomicBoolean(false)
        viewModelScope.launch {
            val isRefreshingFlow = when (type) {
                ExtensionFilterType.MANGA, ExtensionFilterType.ANIME -> extensionManager.isRefreshingAvailableFlow
                ExtensionFilterType.NOVEL -> novelExtensionManager.isRefreshing
                ExtensionFilterType.STREAMING -> kotlinx.coroutines.flow.flowOf(false)
            }
            val storeCountFlow = when (type) {
                ExtensionFilterType.MANGA, ExtensionFilterType.ANIME -> extensionStoreRepository.getAllAsFlow().map { stores ->
                    stores.count { !NovelCatalogParser.isNovelExtensionStore(it) }.toLong()
                }
                ExtensionFilterType.NOVEL -> extensionStoreRepository.getAllAsFlow().map { stores ->
                    stores.count { NovelCatalogParser.isNovelExtensionStore(it) }.toLong()
                }
                ExtensionFilterType.STREAMING -> kotlinx.coroutines.flow.flowOf(0L)
            }
            combine(
                availableLanguagesFlow,
                langPref.changes(),
                isRefreshingFlow,
                storeCountFlow,
            ) { availableLangs, enabledLanguages, isRefreshing, storeCount ->
                val enabledCanonical = enabledLanguages.map { LocaleHelper.canonicalizeLanguageCode(it) }.toSet()
                val sortedLangs = availableLangs
                    .map { LocaleHelper.canonicalizeLanguageCode(it) }
                    .distinct()
                    .sortedWith(
                        compareBy<String> { it !in enabledCanonical }.then(LocaleHelper.comparator),
                    )
                FilterSnapshot(sortedLangs, enabledLanguages, isRefreshing, storeCount)
            }
                .catch { throwable ->
                    logcat(LogPriority.ERROR, throwable)
                    mutableState.value = ExtensionFilterState.Error(
                        type = type,
                        message = throwable.message ?: "Falha ao carregar idiomas disponíveis.",
                    )
                    _events.send(ExtensionFilterEvent.FailedFetchingLanguages)
                }
                .collectLatest { snap ->
                    if (snap.languages.isEmpty()) {
                        if (snap.storeCount > 0L) {
                            if (triggeredRefresh.compareAndSet(false, true)) {
                                mutableState.value = ExtensionFilterState.Loading
                                viewModelScope.launch {
                                    runCatching {
                                        if (type == ExtensionFilterType.NOVEL) {
                                            novelExtensionManager.refreshAvailablePlugins()
                                        } else if (type != ExtensionFilterType.STREAMING) {
                                            extensionManager.findAvailableExtensions()
                                        }
                                    }
                                }
                                return@collectLatest
                            }
                            if (snap.isRefreshing) {
                                mutableState.value = ExtensionFilterState.Loading
                                return@collectLatest
                            }
                            mutableState.value = ExtensionFilterState.EmptyCatalog(type = type)
                            return@collectLatest
                        }
                        mutableState.value = ExtensionFilterState.NoRepositories(type = type)
                        return@collectLatest
                    }
                    mutableState.update {
                        ExtensionFilterState.Success(
                            languages = snap.languages,
                            enabledLanguages = snap.enabledLanguages,
                        )
                    }
                }
        }
    }

    fun refresh() {
        mutableState.value = ExtensionFilterState.Loading
        viewModelScope.launch {
            runCatching {
                when (type) {
                    ExtensionFilterType.NOVEL -> novelExtensionManager.refreshAvailablePlugins()
                    ExtensionFilterType.MANGA, ExtensionFilterType.ANIME -> extensionManager.findAvailableExtensions()
                    ExtensionFilterType.STREAMING -> Unit
                }
            }.onFailure { err ->
                mutableState.value = ExtensionFilterState.Error(
                    type = type,
                    message = err.message ?: "Falha ao atualizar catálogo.",
                )
            }
        }
    }

    private data class FilterSnapshot(
        val languages: List<String>,
        val enabledLanguages: Set<String>,
        val isRefreshing: Boolean,
        val storeCount: Long,
    )

    fun toggle(language: String) {
        val pref = when (type) {
            ExtensionFilterType.MANGA -> preferences.enabledLanguages
            ExtensionFilterType.ANIME, ExtensionFilterType.STREAMING -> preferences.enabledAnimeLanguages
            ExtensionFilterType.NOVEL -> preferences.enabledNovelLanguages
        }
        val canonical = LocaleHelper.canonicalizeLanguageCode(language)
        val isEnabled = pref.get().any { LocaleHelper.canonicalizeLanguageCode(it).equals(canonical, ignoreCase = true) }
        pref.getAndSet { enabled ->
            val cleaned = enabled.filterNot { LocaleHelper.canonicalizeLanguageCode(it).equals(canonical, ignoreCase = true) }.toSet()
            if (isEnabled) cleaned else cleaned.plus(canonical)
        }
    }
}

sealed interface ExtensionFilterEvent {
    data object FailedFetchingLanguages : ExtensionFilterEvent
}

sealed interface ExtensionFilterState {

    @Immutable
    data object Loading : ExtensionFilterState

    @Immutable
    data class NoRepositories(
        val type: ExtensionFilterType,
    ) : ExtensionFilterState

    @Immutable
    data class EmptyCatalog(
        val type: ExtensionFilterType,
    ) : ExtensionFilterState

    @Immutable
    data class Error(
        val type: ExtensionFilterType,
        val message: String,
    ) : ExtensionFilterState

    @Immutable
    data class Success(
        val languages: List<String>,
        val enabledLanguages: Set<String> = setOf(),
    ) : ExtensionFilterState {

        val isEmpty: Boolean
            get() = languages.isEmpty()
    }
}
