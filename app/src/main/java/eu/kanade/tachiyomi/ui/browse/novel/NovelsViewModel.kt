package eu.kanade.tachiyomi.ui.browse.novel

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.novel.NovelExtensionManager
import eu.kanade.tachiyomi.extension.novel.model.NovelExtension
import eu.kanade.tachiyomi.extension.novel.model.NovelPlugin
import eu.kanade.tachiyomi.ui.browse.source.SourceSearchMatcher
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mihon.domain.extension.model.RepoFilterOption
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class NovelsViewModel(
    private val manager: NovelExtensionManager = Injekt.get(),
    private val preferences: SourcePreferences = Injekt.get(),
    private val appContext: Context = Injekt.get<Application>(),
) : ViewModel() {

    private val _searchQuery = MutableStateFlow<String?>(null)
    val searchQuery = _searchQuery.asStateFlow()

    private val selectedRepoUrlState = MutableStateFlow<String?>(null)
    private val localDevConflictState = MutableStateFlow<NovelPlugin?>(null)
    private val groupByRepoState = MutableStateFlow(false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _batchProgress = MutableStateFlow<eu.kanade.presentation.browse.components.BatchInstallProgress?>(null)
    val batchProgress: StateFlow<eu.kanade.presentation.browse.components.BatchInstallProgress?> = _batchProgress.asStateFlow()

    private val _batchSummary = MutableStateFlow<eu.kanade.presentation.browse.components.BatchInstallSummary?>(null)
    val batchSummary: StateFlow<eu.kanade.presentation.browse.components.BatchInstallSummary?> = _batchSummary.asStateFlow()

    private val _installedCategoryExtensions = MutableStateFlow<List<NovelExtension.Installed>>(emptyList())
    private val _installedCategoryCount = MutableStateFlow(0)
    val installedCategoryCount: StateFlow<Int> = _installedCategoryCount.asStateFlow()

    private var batchInstallJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var failedBatchTargets: List<NovelExtension.Available> = emptyList()
    @Volatile
    private var failedBatchUpdateTargets: List<NovelExtension.Installed> = emptyList()
    @Volatile
    private var lastBatchMode: String = "install"

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _selectedPluginIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedPluginIds: StateFlow<Set<String>> = _selectedPluginIds.asStateFlow()

    init {
        // Recover/clear any stale interrupted batch queue persisted from a prior process kill.
        if (manager.loadPendingBatchQueue() != null) {
            manager.clearPendingBatchQueue()
        }
        viewModelScope.launch {
            val installedIndexedFlow = manager.installedExtensions.map { list ->
                val removable = list.filter { it.plugin.id.isNotBlank() && !it.plugin.id.startsWith("local", ignoreCase = true) }
                _installedCategoryExtensions.value = removable
                _installedCategoryCount.value = removable.size
                list.map {
                    it to SourceSearchMatcher.buildNormalizedBlob(
                        it.plugin.name,
                        it.plugin.id,
                    )
                }
            }
            val availableIndexedFlow = manager.availableExtensions.map { list ->
                list.map {
                    it to SourceSearchMatcher.buildNormalizedBlob(
                        it.plugin.name,
                        it.plugin.id,
                    )
                }
            }
            val filterOptionsFlow = combine(selectedRepoUrlState, groupByRepoState) { repoUrl, groupByRepo ->
                repoUrl to groupByRepo
            }
            val baseFlow = combine(
                _searchQuery.map { SourceSearchMatcher.splitTerms(it) },
                installedIndexedFlow,
                availableIndexedFlow,
                preferences.enabledNovelLanguages.changes(),
                filterOptionsFlow,
            ) { terms, installedIndexed, availableIndexed, enabledLanguages, (selectedRepoUrl, groupByRepo) ->
                val repoOptions = collectNovelRepoOptions(
                    installed = installedIndexed.map { it.first },
                    available = availableIndexed.map { it.first },
                )
                val effectiveSelectedRepo = selectedRepoUrl?.takeIf { url ->
                    repoOptions.any { it.indexUrl == url }
                }

                val filteredInstalled = installedIndexed.mapNotNull { (ext, blob) ->
                    val repoMatches = effectiveSelectedRepo == null ||
                        ext.plugin.repoUrl == effectiveSelectedRepo ||
                        ext.updateRepoUrl == effectiveSelectedRepo
                    ext.takeIf { repoMatches && SourceSearchMatcher.matchesPreNormalized(blob, terms) }
                }
                val filteredAvailable = availableIndexed.mapNotNull { (ext, blob) ->
                    val repoMatches = effectiveSelectedRepo == null || ext.plugin.repoUrl == effectiveSelectedRepo
                    ext.takeIf {
                        repoMatches &&
                            SourceSearchMatcher.matchesPreNormalized(blob, terms) &&
                            matchesLanguage(ext.plugin.lang, enabledLanguages)
                    }
                }
                val updates = filteredInstalled.filter { it.hasUpdate }
                val nonUpdates = filteredInstalled.filter { !it.hasUpdate }
                val availableSections = buildNovelAvailableSections(
                    available = filteredAvailable,
                    groupByRepo = groupByRepo,
                    langDisplayName = { rawLang ->
                        val code = LocaleHelper.mapNovelLangToCode(rawLang)
                        if (code.isNotBlank()) {
                            LocaleHelper.getSourceDisplayName(code, appContext)
                        } else {
                            rawLang
                        }
                    },
                )
                State(
                    isLoading = false,
                    isEmpty = filteredInstalled.isEmpty() && filteredAvailable.isEmpty(),
                    updates = updates,
                    installed = nonUpdates,
                    available = filteredAvailable,
                    availableSections = availableSections,
                    availableRepos = repoOptions,
                    selectedRepoUrl = effectiveSelectedRepo,
                    groupByRepo = groupByRepo,
                )
            }
            combine(baseFlow, manager.isRefreshing, manager.lastSyncError, localDevConflictState) { base, isRefreshing, syncError, conflict ->
                base.copy(isRefreshing = isRefreshing, syncError = syncError, localDevConflict = conflict)
            }
                .flowOn(Dispatchers.Default)
                .collectLatest { newState ->
                    _state.value = newState
                }
        }
    }

    private fun matchesLanguage(pluginLang: String, enabledLanguages: Set<String>): Boolean {
        if (enabledLanguages.isEmpty()) return false

        val pluginCode = LocaleHelper.mapNovelLangToCode(pluginLang)
        val normalizedRaw = pluginLang.trim().removePrefix("\u200e").removePrefix("\u200f")

        return enabledLanguages.any { enabled ->
            val enabledCode = LocaleHelper.mapNovelLangToCode(enabled)
            enabledCode == pluginCode ||
                (pluginCode.startsWith("pt") && enabledCode.startsWith("pt")) ||
                (pluginCode.startsWith("zh") && enabledCode.startsWith("zh")) ||
                enabled.equals(pluginCode, ignoreCase = true) ||
                enabled.equals(normalizedRaw, ignoreCase = true) ||
                (pluginCode == "all" && (enabled == "all" || enabled.equals("multi", ignoreCase = true)))
        }
    }

    fun search(query: String?) {
        _searchQuery.value = query
    }

    fun selectRepo(indexUrl: String?) {
        selectedRepoUrlState.update { current ->
            if (indexUrl != null && current == indexUrl) null else indexUrl
        }
    }

    fun toggleGroupByRepo() {
        groupByRepoState.update { !it }
    }

    fun refresh() {
        manager.refreshAvailablePlugins()
    }

    fun toggleSelectionMode() {
        val next = !_selectionMode.value
        _selectionMode.value = next
        if (!next) _selectedPluginIds.value = emptySet()
    }

    fun togglePluginSelection(pluginId: String) {
        if (!_selectionMode.value) _selectionMode.value = true
        _selectedPluginIds.update { cur -> if (pluginId in cur) cur - pluginId else cur + pluginId }
    }

    fun selectAllFiltered() {
        val s = state.value
        val allIds = buildSet {
            s.updates.forEach { add(it.plugin.id) }
            s.installed.forEach { add(it.plugin.id) }
            s.available.forEach { add(it.plugin.id) }
        }
        _selectionMode.value = true
        _selectedPluginIds.value = allIds
    }

    fun clearSelection() {
        _selectedPluginIds.value = emptySet()
        _selectionMode.value = false
    }

    fun availableLanguageGroups(context: android.content.Context): List<eu.kanade.presentation.browse.components.BatchInstallLanguageGroup> =
        eu.kanade.presentation.browse.components.buildBatchLanguageGroups(
            available = state.value.available,
            idSelector = { it.plugin.id },
            langSelector = { LocaleHelper.mapNovelLangToCode(it.plugin.lang).ifBlank { "all" } },
            displayNameProvider = { lang ->
                LocaleHelper.getSourceDisplayName(lang, context)
            },
        )

    fun installExtensionsByLanguages(languages: Set<String>, concurrencyLimit: Int) {
        if (languages.isEmpty()) return
        val normalized = languages.map { LocaleHelper.mapNovelLangToCode(it).ifBlank { "all" } }.toSet()
        val targets = state.value.available.filter {
            LocaleHelper.mapNovelLangToCode(it.plugin.lang).ifBlank { "all" } in normalized
        }
        runBatchInstall(targets, concurrencyLimit)
    }

    fun installAllVisibleExtensions(concurrencyLimit: Int) {
        runBatchInstall(state.value.available, concurrencyLimit)
    }

    fun installSelectedExtensions(concurrencyLimit: Int) {
        val ids = _selectedPluginIds.value
        val targets = state.value.available.filter { it.plugin.id in ids }
        clearSelection()
        runBatchInstall(targets, concurrencyLimit)
    }

    fun updateAllExtensions(concurrencyLimit: Int = 3) {
        runBatchUpdate(state.value.updates, concurrencyLimit)
    }

    fun updateSelectedExtensions(concurrencyLimit: Int = 3) {
        val ids = _selectedPluginIds.value
        val targets = state.value.updates.filter { it.plugin.id in ids }
        clearSelection()
        runBatchUpdate(targets, concurrencyLimit)
    }

    fun uninstallSelectedExtensions() {
        val ids = _selectedPluginIds.value
        val targets = _installedCategoryExtensions.value.filter { it.plugin.id in ids }
        clearSelection()
        runBatchUninstall(targets)
    }

    fun uninstallAllExtensions() {
        runBatchUninstall(_installedCategoryExtensions.value)
    }

    private fun runBatchUninstall(targets: List<NovelExtension.Installed>) {
        if (batchInstallJob?.isActive == true) return
        val uniqueTargets = targets
            .filter { it.plugin.id.isNotBlank() && !it.plugin.id.startsWith("local", ignoreCase = true) }
            .distinctBy { it.plugin.id }
        if (uniqueTargets.isEmpty()) return
        lastBatchMode = "uninstall"
        val total = uniqueTargets.size
        var completed = 0
        var failed = 0
        val failedNames = mutableListOf<String>()
        failedBatchTargets = emptyList()
        failedBatchUpdateTargets = emptyList()
        _batchSummary.value = null
        _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(total, 0, 0, "", modeLabel = "Desinstalação")
        batchInstallJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                for (ext in uniqueTargets) {
                    _batchProgress.update { p -> p?.copy(currentName = ext.plugin.name, modeLabel = "Desinstalação") }
                    val res = manager.uninstallPluginSuspend(ext.plugin.id, deferReload = true)
                    if (res.isSuccess) {
                        completed++
                    } else {
                        failed++
                        val reason = res.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                        failedNames.add(if (reason != null) "${ext.plugin.name} ($reason)" else ext.plugin.name)
                    }
                    _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(
                        total = total,
                        completed = completed,
                        failed = failed,
                        currentName = ext.plugin.name,
                        modeLabel = "Desinstalação",
                    )
                }
                _batchSummary.value = eu.kanade.presentation.browse.components.BatchInstallSummary(
                    installed = completed,
                    failed = failed,
                    canRetry = false,
                    modeLabel = "Desinstalação",
                    failedNames = failedNames,
                )
            } finally {
                runCatching { manager.reloadAndReconcile() }
                _batchProgress.value = null
            }
        }
    }

    fun retryFailedBatchInstall(concurrencyLimit: Int) {
        if (lastBatchMode == "update") {
            val retryTargets = failedBatchUpdateTargets
            if (retryTargets.isEmpty()) return
            runBatchUpdate(retryTargets, concurrencyLimit)
        } else {
            val retryTargets = failedBatchTargets
            if (retryTargets.isEmpty()) return
            runBatchInstall(retryTargets, concurrencyLimit)
        }
    }

    private fun runBatchInstall(targets: List<NovelExtension.Available>, concurrencyLimit: Int) {
        if (batchInstallJob?.isActive == true) return
        val uniqueTargets = targets.distinctBy { it.plugin.id }
            .filter { manager.checkLocalDevConflict(it.plugin) == null }
        if (uniqueTargets.isEmpty()) return
        lastBatchMode = "install"
        val total = uniqueTargets.size
        val completed = java.util.concurrent.atomic.AtomicInteger(0)
        val failed = java.util.concurrent.atomic.AtomicInteger(0)
        val failedList = java.util.concurrent.ConcurrentLinkedQueue<NovelExtension.Available>()
        failedBatchTargets = emptyList()
        failedBatchUpdateTargets = emptyList()
        manager.savePendingBatchQueue("install", uniqueTargets.map { it.plugin.id })
        _batchSummary.value = null
        _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(total, 0, 0, "", modeLabel = "Instalação")
        batchInstallJob = viewModelScope.launch(Dispatchers.IO) {
            val semaphore = kotlinx.coroutines.sync.Semaphore(concurrencyLimit.coerceIn(1, 3))
            try {
                kotlinx.coroutines.coroutineScope {
                    uniqueTargets.map { ext ->
                        async {
                            semaphore.acquire()
                            try {
                                _batchProgress.update { p -> p?.copy(currentName = ext.plugin.name) }
                                var ok = false
                                var attempt = 0
                                while (!ok && attempt < 2) {
                                    if (attempt > 0) {
                                        _batchProgress.update { p -> p?.copy(retryingName = ext.plugin.name) }
                                        kotlinx.coroutines.delay(1_200L)
                                    }
                                    attempt++
                                    ok = runCatching {
                                        kotlinx.coroutines.withTimeout(45_000L) {
                                            manager.installPluginSuspend(ext.plugin, deferReload = true).isSuccess
                                        }
                                    }.getOrElse { err ->
                                        if (err is kotlinx.coroutines.CancellationException && err !is kotlinx.coroutines.TimeoutCancellationException) {
                                            throw err
                                        }
                                        false
                                    }
                                }
                                if (ok) {
                                    completed.incrementAndGet()
                                } else {
                                    failed.incrementAndGet()
                                    failedList.add(ext)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                failed.incrementAndGet()
                                failedList.add(ext)
                            } finally {
                                _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(
                                    total = total,
                                    completed = completed.get(),
                                    failed = failed.get(),
                                    currentName = ext.plugin.name,
                                    modeLabel = "Instalação",
                                )
                                semaphore.release()
                            }
                        }
                    }.forEach { it.await() }
                }
                failedBatchTargets = failedList.toList()
                manager.clearPendingBatchQueue()
                _batchSummary.value = eu.kanade.presentation.browse.components.BatchInstallSummary(
                    installed = completed.get(),
                    failed = failed.get(),
                    canRetry = failedBatchTargets.isNotEmpty(),
                    modeLabel = "Instalação",
                    failedNames = failedBatchTargets.map { it.plugin.name },
                )
            } finally {
                runCatching { manager.reloadAndReconcile() }
                _batchProgress.value = null
            }
        }
    }

    private fun runBatchUpdate(targets: List<NovelExtension.Installed>, concurrencyLimit: Int) {
        if (batchInstallJob?.isActive == true) return
        val uniqueTargets = targets.distinctBy { it.plugin.id }.filter { it.hasUpdate }
        if (uniqueTargets.isEmpty()) return
        lastBatchMode = "update"
        val total = uniqueTargets.size
        val completed = java.util.concurrent.atomic.AtomicInteger(0)
        val failed = java.util.concurrent.atomic.AtomicInteger(0)
        val failedList = java.util.concurrent.ConcurrentLinkedQueue<NovelExtension.Installed>()
        failedBatchTargets = emptyList()
        failedBatchUpdateTargets = emptyList()
        manager.savePendingBatchQueue("update", uniqueTargets.map { it.plugin.id })
        _batchSummary.value = null
        _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(total, 0, 0, "", modeLabel = "Atualização")
        batchInstallJob = viewModelScope.launch(Dispatchers.IO) {
            val semaphore = kotlinx.coroutines.sync.Semaphore(concurrencyLimit.coerceIn(1, 3))
            try {
                kotlinx.coroutines.coroutineScope {
                    uniqueTargets.map { ext ->
                        async {
                            semaphore.acquire()
                            try {
                                _batchProgress.update { p -> p?.copy(currentName = ext.plugin.name) }
                                val ok = manager.updatePluginSuspend(ext, deferReload = true).isSuccess
                                if (ok) {
                                    completed.incrementAndGet()
                                } else {
                                    failed.incrementAndGet()
                                    failedList.add(ext)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                failed.incrementAndGet()
                                failedList.add(ext)
                            } finally {
                                _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(
                                    total = total,
                                    completed = completed.get(),
                                    failed = failed.get(),
                                    currentName = ext.plugin.name,
                                    modeLabel = "Atualização",
                                )
                                semaphore.release()
                            }
                        }
                    }.forEach { it.await() }
                }
                failedBatchUpdateTargets = failedList.toList()
                manager.clearPendingBatchQueue()
                _batchSummary.value = eu.kanade.presentation.browse.components.BatchInstallSummary(
                    installed = completed.get(),
                    failed = failed.get(),
                    canRetry = failedBatchUpdateTargets.isNotEmpty(),
                    modeLabel = "Atualização",
                    failedNames = failedBatchUpdateTargets.map { it.plugin.name },
                )
            } finally {
                runCatching { manager.reloadAndReconcile() }
                _batchProgress.value = null
            }
        }
    }

    fun cancelBatchInstall() {
        batchInstallJob?.cancel()
        batchInstallJob = null
        manager.clearPendingBatchQueue()
        _batchProgress.value = null
    }

    fun dismissBatchSummary() {
        _batchSummary.value = null
    }

    fun installExtension(plugin: NovelPlugin) {
        if (manager.checkLocalDevConflict(plugin) != null) {
            localDevConflictState.value = plugin
            return
        }
        manager.installPlugin(plugin) {
            // Callback when install finishes
        }
    }

    fun dismissLocalDevConflict() {
        localDevConflictState.value = null
    }

    fun updateExtension(extension: NovelExtension.Installed) {
        manager.updatePlugin(extension) {
            // Callback when update finishes
        }
    }

    fun uninstallExtension(pluginId: String) {
        manager.uninstallPlugin(pluginId)
    }

    fun dismissSyncError() {
        manager.clearSyncError()
    }

    data class State(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val isEmpty: Boolean = true,
        val updates: List<NovelExtension.Installed> = emptyList(),
        val installed: List<NovelExtension.Installed> = emptyList(),
        val available: List<NovelExtension.Available> = emptyList(),
        val availableSections: List<Pair<String, List<NovelExtension.Available>>> = emptyList(),
        val availableRepos: List<RepoFilterOption> = emptyList(),
        val selectedRepoUrl: String? = null,
        val groupByRepo: Boolean = false,
        val syncError: String? = null,
        val localDevConflict: NovelPlugin? = null,
    )
}

internal fun collectNovelRepoOptions(
    installed: List<NovelExtension.Installed>,
    available: List<NovelExtension.Available>,
): List<RepoFilterOption> {
    val seen = LinkedHashMap<String, RepoFilterOption>()
    val allPlugins = installed.map { it.plugin } + available.map { it.plugin }
    for (plugin in allPlugins) {
        val url = plugin.repoUrl?.takeIf { it.isNotBlank() } ?: continue
        val label = plugin.resolvedRepoName?.takeIf { it.isNotBlank() } ?: url
        seen.putIfAbsent(url, RepoFilterOption(indexUrl = url, displayName = label))
    }
    return seen.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })
}

internal fun buildNovelAvailableSections(
    available: List<NovelExtension.Available>,
    groupByRepo: Boolean,
    langDisplayName: (String) -> String,
): List<Pair<String, List<NovelExtension.Available>>> {
    if (available.isEmpty()) return emptyList()
    return if (groupByRepo) {
        available
            .groupBy {
                val repoLabel = it.plugin.resolvedRepoName.orEmpty()
                val langCode = LocaleHelper.mapNovelLangToCode(it.plugin.lang).ifBlank { it.plugin.lang }
                repoLabel to langCode
            }
            .entries
            .sortedWith(
                compareBy<Map.Entry<Pair<String, String>, List<NovelExtension.Available>>, String>(
                    String.CASE_INSENSITIVE_ORDER,
                ) {
                    it.key.first
                }.thenBy(LocaleHelper.comparator) { it.key.second },
            )
            .map { (key, list) ->
                val (repoLabel, langCode) = key
                val langLabel = langDisplayName(langCode).ifBlank { langCode }
                val header = when {
                    repoLabel.isNotBlank() && langLabel.isNotBlank() -> "$repoLabel · $langLabel"
                    repoLabel.isNotBlank() -> repoLabel
                    else -> langLabel
                }
                header to list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.plugin.name })
            }
    } else {
        available
            .groupBy { LocaleHelper.mapNovelLangToCode(it.plugin.lang).ifBlank { it.plugin.lang } }
            .toSortedMap(LocaleHelper.comparator)
            .map { (langCode, list) ->
                langDisplayName(langCode).ifBlank { langCode } to
                    list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.plugin.name })
            }
    }
}
