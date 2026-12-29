package eu.kanade.tachiyomi.ui.browse.extension

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.extension.interactor.GetExtensionsByType
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.ui.browse.source.SourceSearchMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mihon.core.viewmodel.StateViewModel
import mihon.domain.extension.model.RepoFilterOption
import tachiyomi.core.common.util.lang.launchIO
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

class ExtensionsViewModel(
    preferences: SourcePreferences = Injekt.get(),
    basePreferences: BasePreferences = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val getExtensions: GetExtensionsByType = Injekt.get(),
) : StateViewModel<ExtensionsViewModel.State>(State()) {

    private val currentDownloads = MutableStateFlow<Map<String, InstallStep>>(hashMapOf())
    private val catalogLoadStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val _searchQuery = MutableStateFlow<String?>(null)
    val searchQuery: StateFlow<String?> = _searchQuery.asStateFlow()

    init {
        val context = Injekt.get<Application>()

        viewModelScope.launchIO {
            combine(
                _searchQuery.map { SourceSearchMatcher.splitTerms(it) },
                currentDownloads,
                getExtensions.subscribe().map { (_updates, _installed, _available, _untrusted) ->
                    val categoryRemovable = (_updates + _installed + _untrusted)
                        .filter { it.pkgName.isNotBlank() && !it.pkgName.equals("local", ignoreCase = true) && !it.pkgName.startsWith("local.", ignoreCase = true) }
                        .distinctBy { it.pkgName }
                    _installedCategoryExtensions.value = categoryRemovable
                    _installedCategoryCount.value = categoryRemovable.size
                    ExtensionSearchHelper.indexTuple(_updates, _installed, _available, _untrusted)
                },
                state.map { it.selectedRepoUrl to it.groupByRepo }.distinctUntilChanged(),
            ) { terms, downloads, indexed, (selectedRepoUrl, groupByRepo) ->
                ExtensionSearchHelper.buildGroupedItemsWithRepos(
                    context = context,
                    indexed = indexed,
                    terms = terms,
                    downloads = downloads,
                    selectedRepoUrl = selectedRepoUrl,
                    groupByRepo = groupByRepo,
                )
            }
                .flowOn(Dispatchers.Default)
                .collectLatest { grouped ->
                    mutableState.update { state ->
                        state.copy(
                            isLoading = false,
                            items = grouped.items,
                            updates = grouped.updatesCount,
                            availableRepos = grouped.availableRepos,
                            selectedRepoUrl = grouped.effectiveSelectedRepoUrl,
                        )
                    }
                }
        }

        basePreferences.extensionInstaller.changes()
            .onEach { mutableState.update { state -> state.copy(installer = it) } }
            .launchIn(viewModelScope)
    }

    fun ensureCatalogLoaded() {
        if (catalogLoadStarted.compareAndSet(false, true)) {
            findAvailableExtensions()
        }
    }

    fun searchQueryPredicate(query: String): (Extension) -> Boolean {
        val terms = SourceSearchMatcher.splitTerms(query)
        if (terms.isEmpty()) return { true }
        return { extension ->
            ExtensionSearchHelper.matches(extension, ExtensionSearchHelper.buildKey(extension), terms)
        }
    }

    fun search(query: String?) {
        _searchQuery.value = query
        mutableState.update {
            it.copy(searchQuery = query)
        }
    }

    fun selectRepo(indexUrl: String?) {
        mutableState.update { current ->
            val next = if (indexUrl != null && current.selectedRepoUrl == indexUrl) null else indexUrl
            current.copy(selectedRepoUrl = next)
        }
    }

    fun toggleGroupByRepo() {
        mutableState.update { it.copy(groupByRepo = !it.groupByRepo) }
    }

    private val _batchProgress = MutableStateFlow<eu.kanade.presentation.browse.components.BatchInstallProgress?>(null)
    val batchProgress: StateFlow<eu.kanade.presentation.browse.components.BatchInstallProgress?> = _batchProgress.asStateFlow()

    private val _batchSummary = MutableStateFlow<eu.kanade.presentation.browse.components.BatchInstallSummary?>(null)
    val batchSummary: StateFlow<eu.kanade.presentation.browse.components.BatchInstallSummary?> = _batchSummary.asStateFlow()

    private val _installedCategoryExtensions = MutableStateFlow<List<Extension>>(emptyList())
    private val _installedCategoryCount = MutableStateFlow(0)
    val installedCategoryCount: StateFlow<Int> = _installedCategoryCount.asStateFlow()

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _selectedPkgNames = MutableStateFlow<Set<String>>(emptySet())
    val selectedPkgNames: StateFlow<Set<String>> = _selectedPkgNames.asStateFlow()

    fun toggleSelectionMode() {
        val next = !_selectionMode.value
        _selectionMode.value = next
        if (!next) _selectedPkgNames.value = emptySet()
    }

    fun toggleSelect(extension: Extension) {
        if (!_selectionMode.value) _selectionMode.value = true
        val key = extension.pkgName
        _selectedPkgNames.update { cur -> if (key in cur) cur - key else cur + key }
    }

    fun selectAllVisible() {
        val keys = state.value.items.values.flatten().map { it.extension.pkgName }.toSet()
        _selectionMode.value = true
        _selectedPkgNames.value = keys
    }

    fun clearSelection() {
        _selectedPkgNames.value = emptySet()
        _selectionMode.value = false
    }

    fun installSelectedExtensions(concurrencyLimit: Int) {
        val sel = _selectedPkgNames.value
        val targets = visibleAvailableExtensions().filter { it.pkgName in sel }
        clearSelection()
        runBatchInstall(targets, concurrencyLimit)
    }

    fun updateSelectedExtensions(concurrencyLimit: Int = 2) {
        val sel = _selectedPkgNames.value
        val targets = state.value.items.values.flatten()
            .map { it.extension }
            .filterIsInstance<Extension.Installed>()
            .filter { it.hasUpdate && it.pkgName in sel }
            .distinctBy { it.pkgName }
        clearSelection()
        runBatchUpdate(targets, concurrencyLimit)
    }

    fun uninstallSelectedExtensions() {
        val sel = _selectedPkgNames.value
        val targets = _installedCategoryExtensions.value.filter { it.pkgName in sel }
        clearSelection()
        runBatchUninstall(targets)
    }

    fun uninstallAllCategoryExtensions() {
        runBatchUninstall(_installedCategoryExtensions.value)
    }

    private fun runBatchUninstall(targets: List<Extension>) {
        if (batchInstallJob?.isActive == true) return
        val uniqueTargets = targets
            .filter { it.pkgName.isNotBlank() && !it.pkgName.equals("local", ignoreCase = true) && !it.pkgName.startsWith("local.", ignoreCase = true) }
            .distinctBy { it.pkgName }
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
        batchInstallJob = viewModelScope.launchIO {
            try {
                for (ext in uniqueTargets) {
                    _batchProgress.update { p -> p?.copy(currentName = ext.name, modeLabel = "Desinstalação") }
                    val res = extensionManager.uninstallExtensionSuspend(ext)
                    if (res.isSuccess) {
                        completed++
                    } else {
                        failed++
                        val reason = res.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                        failedNames.add(if (reason != null) "${ext.name} ($reason)" else ext.name)
                    }
                    _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(
                        total = total,
                        completed = completed,
                        failed = failed,
                        currentName = ext.name,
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
                _batchProgress.value = null
            }
        }
    }

    private var batchInstallJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var failedBatchTargets: List<Extension.Available> = emptyList()
    @Volatile
    private var failedBatchUpdateTargets: List<Extension.Installed> = emptyList()
    @Volatile
    private var lastBatchMode: String = "install"

    fun updateAllExtensions(concurrencyLimit: Int = 2) {
        val targets = state.value.items.values.flatten()
            .map { it.extension }
            .filterIsInstance<Extension.Installed>()
            .filter { it.hasUpdate }
            .distinctBy { it.pkgName }
        runBatchUpdate(targets, concurrencyLimit)
    }

    private fun runBatchUpdate(targets: List<Extension.Installed>, concurrencyLimit: Int) {
        if (batchInstallJob?.isActive == true || targets.isEmpty()) return
        lastBatchMode = "update"
        val total = targets.size
        val completed = java.util.concurrent.atomic.AtomicInteger(0)
        val failed = java.util.concurrent.atomic.AtomicInteger(0)
        val failedList = java.util.concurrent.ConcurrentLinkedQueue<Extension.Installed>()
        failedBatchTargets = emptyList()
        failedBatchUpdateTargets = emptyList()
        _batchSummary.value = null
        _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(total, 0, 0, "", modeLabel = "Atualização")
        batchInstallJob = viewModelScope.launchIO {
            val semaphore = kotlinx.coroutines.sync.Semaphore(concurrencyLimit.coerceIn(1, 2))
            try {
                kotlinx.coroutines.coroutineScope {
                    targets.map { ext ->
                        async {
                            semaphore.acquire()
                            try {
                                _batchProgress.update { p -> p?.copy(currentName = ext.name) }
                                var lastStep: InstallStep = InstallStep.Pending
                                extensionManager.updateExtension(ext)
                                    .onEach { step ->
                                        lastStep = step
                                        addDownloadState(ext, step)
                                    }
                                    .takeWhile { step -> step != InstallStep.Installed && step != InstallStep.Error }
                                    .onCompletion { removeDownloadState(ext) }
                                    .collect()
                                if (lastStep == InstallStep.Installed) {
                                    completed.incrementAndGet()
                                } else {
                                    failed.incrementAndGet()
                                    failedList.add(ext)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                runCatching { extensionManager.cancelInstallUpdateExtension(ext) }
                                removeDownloadState(ext)
                                throw e
                            } catch (_: Throwable) {
                                failed.incrementAndGet()
                                failedList.add(ext)
                            } finally {
                                _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(
                                    total = total,
                                    completed = completed.get(),
                                    failed = failed.get(),
                                    currentName = ext.name,
                                    modeLabel = "Atualização",
                                )
                                semaphore.release()
                            }
                        }
                    }.forEach { it.await() }
                }
                failedBatchUpdateTargets = failedList.toList()
                _batchSummary.value = eu.kanade.presentation.browse.components.BatchInstallSummary(
                    installed = completed.get(),
                    failed = failed.get(),
                    canRetry = failedBatchUpdateTargets.isNotEmpty(),
                    modeLabel = "Atualização",
                    failedNames = failedBatchUpdateTargets.map { it.name },
                )
            } finally {
                _batchProgress.value = null
            }
        }
    }

    fun visibleAvailableExtensions(): List<Extension.Available> =
        state.value.items.values.flatten()
            .map { it.extension }
            .filterIsInstance<Extension.Available>()
            .distinctBy { it.pkgName }

    fun availableLanguageGroups(context: android.content.Context): List<eu.kanade.presentation.browse.components.BatchInstallLanguageGroup> =
        eu.kanade.presentation.browse.components.buildBatchLanguageGroups(
            available = visibleAvailableExtensions(),
            idSelector = { it.pkgName },
            langSelector = { it.lang },
            displayNameProvider = { lang ->
                eu.kanade.tachiyomi.util.system.LocaleHelper.getSourceDisplayName(lang, context)
            },
        )

    fun installExtensionsByLanguages(languages: Set<String>, concurrencyLimit: Int) {
        if (languages.isEmpty()) return
        val targets = visibleAvailableExtensions().filter { it.lang.ifBlank { "all" } in languages }
        runBatchInstall(targets, concurrencyLimit)
    }

    fun installAllVisibleExtensions(concurrencyLimit: Int) {
        runBatchInstall(visibleAvailableExtensions(), concurrencyLimit)
    }

    fun retryFailedBatchInstall(concurrencyLimit: Int) {
        if (lastBatchMode == "update") {
            val retryTargets = failedBatchUpdateTargets
            if (retryTargets.isEmpty()) return
            runBatchUpdate(retryTargets, concurrencyLimit)
            return
        }
        val retryTargets = failedBatchTargets
        if (retryTargets.isEmpty()) return
        runBatchInstall(retryTargets, concurrencyLimit)
    }

    private fun runBatchInstall(targets: List<Extension.Available>, concurrencyLimit: Int) {
        if (batchInstallJob?.isActive == true) return
        val uniqueTargets = targets.distinctBy { it.pkgName }
            .filter { extensionManager.checkSignatureConflictForInstall(it) == null }
        if (uniqueTargets.isEmpty()) return
        lastBatchMode = "install"
        val total = uniqueTargets.size
        val completed = java.util.concurrent.atomic.AtomicInteger(0)
        val failed = java.util.concurrent.atomic.AtomicInteger(0)
        val failedList = java.util.concurrent.ConcurrentLinkedQueue<Extension.Available>()
        failedBatchTargets = emptyList()
        failedBatchUpdateTargets = emptyList()
        _batchSummary.value = null
        _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(total, 0, 0, "")
        batchInstallJob = viewModelScope.launchIO {
            val semaphore = kotlinx.coroutines.sync.Semaphore(concurrencyLimit.coerceIn(1, 3))
            try {
                kotlinx.coroutines.coroutineScope {
                    uniqueTargets.map { ext ->
                        async {
                            semaphore.acquire()
                            try {
                                _batchProgress.update { p -> p?.copy(currentName = ext.name) }
                                var lastStep: InstallStep = InstallStep.Pending
                                extensionManager.installExtension(ext)
                                    .onEach { step ->
                                        lastStep = step
                                        addDownloadState(ext, step)
                                    }
                                    .takeWhile { step -> step != InstallStep.Installed && step != InstallStep.Error }
                                    .onCompletion { removeDownloadState(ext) }
                                    .collect()
                                if (lastStep == InstallStep.Installed) {
                                    completed.incrementAndGet()
                                } else {
                                    failed.incrementAndGet()
                                    failedList.add(ext)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                runCatching { extensionManager.cancelInstallUpdateExtension(ext) }
                                removeDownloadState(ext)
                                throw e
                            } catch (_: Throwable) {
                                failed.incrementAndGet()
                                failedList.add(ext)
                            } finally {
                                _batchProgress.value = eu.kanade.presentation.browse.components.BatchInstallProgress(
                                    total = total,
                                    completed = completed.get(),
                                    failed = failed.get(),
                                    currentName = ext.name,
                                )
                                semaphore.release()
                            }
                        }
                    }.forEach { it.await() }
                }
                failedBatchTargets = failedList.toList()
                _batchSummary.value = eu.kanade.presentation.browse.components.BatchInstallSummary(
                    installed = completed.get(),
                    failed = failed.get(),
                    canRetry = failedBatchTargets.isNotEmpty(),
                    modeLabel = "Instalação",
                    failedNames = failedBatchTargets.map { it.name },
                )
            } finally {
                _batchProgress.value = null
            }
        }
    }

    fun cancelBatchInstall() {
        batchInstallJob?.cancel()
        batchInstallJob = null
        _batchProgress.value = null
    }

    fun dismissBatchSummary() {
        _batchSummary.value = null
    }

    fun installExtension(extension: Extension.Available) {
        val conflict = extensionManager.checkSignatureConflictForInstall(extension)
        if (conflict != null) {
            mutableState.update { it.copy(signatureConflict = conflict) }
            return
        }
        viewModelScope.launchIO {
            extensionManager.installExtension(extension).collectToInstallUpdate(extension)
        }
    }

    fun dismissSignatureConflict() {
        mutableState.update { it.copy(signatureConflict = null) }
    }

    fun updateExtension(extension: Extension.Installed) {
        viewModelScope.launchIO {
            extensionManager.updateExtension(extension).collectToInstallUpdate(extension)
        }
    }

    fun cancelInstallUpdateExtension(extension: Extension) {
        extensionManager.cancelInstallUpdateExtension(extension)
        removeDownloadState(extension)
    }

    private fun addDownloadState(extension: Extension, installStep: InstallStep) {
        val key = ExtensionSearchHelper.downloadStateKey(extension)
        currentDownloads.update { it + Pair(key, installStep) }
    }

    private fun removeDownloadState(extension: Extension) {
        val key = ExtensionSearchHelper.downloadStateKey(extension)
        currentDownloads.update { it - key }
    }

    private suspend fun Flow<InstallStep>.collectToInstallUpdate(extension: Extension) =
        this
            .onEach { installStep -> addDownloadState(extension, installStep) }
            .takeWhile { installStep -> installStep != InstallStep.Installed }
            .onCompletion { removeDownloadState(extension) }
            .collect()

    fun uninstallExtension(extension: Extension) {
        extensionManager.uninstallExtension(extension)
    }

    fun findAvailableExtensions() {
        catalogLoadStarted.set(true)
        viewModelScope.launchIO {
            mutableState.update { it.copy(isRefreshing = true) }

            extensionManager.findAvailableExtensions()

            // Fake slower refresh so it doesn't seem like it's not doing anything
            delay(1.seconds)

            mutableState.update { it.copy(isRefreshing = false) }
        }
    }

    fun trustExtension(extension: Extension.Untrusted) {
        viewModelScope.launch {
            extensionManager.trust(extension)
        }
    }

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val items: ItemGroups = mutableMapOf(),
        val updates: Int = 0,
        val installer: BasePreferences.ExtensionInstaller? = null,
        val searchQuery: String? = null,
        val availableRepos: List<RepoFilterOption> = emptyList(),
        val selectedRepoUrl: String? = null,
        val groupByRepo: Boolean = false,
        val signatureConflict: ExtensionManager.SignatureConflictInfo? = null,
    ) {
        val isEmpty = items.isEmpty()
    }
}

typealias ItemGroups = Map<ExtensionUiModel.Header, List<ExtensionUiModel.Item>>

object ExtensionUiModel {
    sealed interface Header {
        data class Resource(val textRes: StringResource) : Header
        data class Text(val text: String) : Header
    }

    data class Item(
        val extension: Extension,
        val installStep: InstallStep,
    )
}
