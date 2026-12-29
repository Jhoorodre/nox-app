package eu.kanade.tachiyomi.ui.browse.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.feed.FeedPreferences
import eu.kanade.domain.feed.FeedSection
import eu.kanade.domain.feed.FeedSectionKind
import eu.kanade.domain.feed.SavedSearch
import eu.kanade.domain.feed.SavedSearchPreferences
import eu.kanade.domain.feed.SourceFilterSerializer
import eu.kanade.domain.source.interactor.GetEnabledAnimeSources
import eu.kanade.domain.source.interactor.GetEnabledNovelSources
import eu.kanade.domain.source.interactor.GetEnabledSources
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.extension.novel.NovelExtensionManager
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.browse.source.SourceSearchMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.domain.manga.model.toDomainManga
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.Pin
import tachiyomi.domain.source.model.Source
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Paginated, source-scalable Komikku-style discovery feed with optional pinned custom sections.
 * Uses bounded batching (`BATCH_SIZE = 16`) & concurrency (`MAX_CONCURRENCY = 4`) by default,
 * and allows the user to pin custom Popular / Latest / Search rows via [FeedPreferences].
 */
class FeedViewModel(
    private val getEnabledSources: GetEnabledSources = Injekt.get(),
    private val getLibraryManga: GetLibraryManga = Injekt.get(),
    private val getEnabledAnimeSources: GetEnabledAnimeSources = Injekt.get(),
    private val getEnabledNovelSources: GetEnabledNovelSources = Injekt.get(),
    private val novelExtensionManager: NovelExtensionManager = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    private val feedPreferences: FeedPreferences = Injekt.get(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val sourceTimeoutMs: Long? = null,
    private val batchTimeoutMs: Long? = null,
    private val savedSearchPreferences: SavedSearchPreferences? = null,
) : ViewModel() {

    enum class RowStatus {
        LOADING,
        LOADED,
        EMPTY,
        ERROR,
    }

    private fun resolveSavedSearchPreferences(): SavedSearchPreferences? =
        savedSearchPreferences ?: runCatching { Injekt.get<SavedSearchPreferences>() }.getOrNull()

    private fun effectiveRowTimeoutMs(): Long =
        sourceTimeoutMs ?: (feedPreferences.effectiveTimeoutSeconds().toLong() * 1_000L)

    data class Row(
        val source: Source,
        val entries: List<Manga>,
        val section: FeedSection? = null,
        val status: RowStatus = RowStatus.LOADED,
        val errorMessage: String? = null,
        val isTimeout: Boolean = false,
        val missingSource: Boolean = false,
    ) {
        constructor(
            sourceId: Long,
            sourceName: String,
            sourceLang: String,
            entries: List<Manga>,
        ) : this(
            source = Source(
                id = sourceId,
                lang = sourceLang,
                name = sourceName,
                supportsLatest = true,
                isStub = false,
            ),
            entries = entries,
            section = null,
            status = RowStatus.LOADED,
        )

        constructor(
            section: FeedSection,
            entries: List<Manga>,
            status: RowStatus = RowStatus.LOADED,
            errorMessage: String? = null,
            isTimeout: Boolean = false,
            missingSource: Boolean = false,
        ) : this(
            source = Source(
                id = section.sourceId,
                lang = "",
                name = section.sourceName,
                supportsLatest = section.kind != FeedSectionKind.POPULAR,
                isStub = false,
                isNovel = section.media == "Novel",
            ),
            entries = entries,
            section = section,
            status = status,
            errorMessage = errorMessage,
            isTimeout = isTimeout,
            missingSource = missingSource,
        )

        val sourceId: Long get() = section?.sourceId ?: source.id
        val sourceName: String get() = section?.sourceName ?: source.name
        val sourceLang: String get() = source.lang
        val rowKey: String get() = section?.id ?: "${source.id}_${source.lang}"
    }

    data class AvailableSource(
        val id: Long,
        val name: String,
        val media: String,
        val supportsLatest: Boolean,
        /** Source metadata when available, so the manager can show its icon and language flag. */
        val source: tachiyomi.domain.source.model.Source? = null,
    )

    sealed interface State {
        data object Loading : State
        data class Success(
            val rows: List<Row>,
            val isConfigured: Boolean = false,
            val isRefreshing: Boolean = false,
            val isLoadingMore: Boolean = false,
            val hasMore: Boolean = false,
            val loadedSourcesCount: Int = 0,
            val totalSourcesCount: Int = 0,
            val failedSources: Int = 0,
            val searchQuery: String? = null,
            /** `source|url` of every entry already in the library, so the cards can be marked. */
            val libraryKeys: Set<String> = emptySet(),
        ) : State
    }

    private data class CachedFeed(
        val allSources: List<SourceCandidate>,
        val rows: List<Row>,
        val nextOffset: Int,
        val failedSources: Int,
        val isConfigured: Boolean = false,
    )

    private sealed interface SourceCandidate {
        data class Standard(val source: Source) : SourceCandidate
        data class Novel(val catalogue: CatalogueSource) : SourceCandidate
    }

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _searchQuery = MutableStateFlow<String?>(null)
    val searchQuery: StateFlow<String?> = _searchQuery.asStateFlow()

    private val _availableSources = MutableStateFlow<List<AvailableSource>>(emptyList())
    val availableSources: StateFlow<List<AvailableSource>> = _availableSources.asStateFlow()

    private var libraryKeys: Set<String> = emptySet()
    private var job: Job? = null
    private val rowRetryJobs = ConcurrentHashMap<String, Job>()
    private val rowRetryingKeys = ConcurrentHashMap.newKeySet<String>()
    private var lastKey: Pair<String, Boolean>? = null
    private val cache = mutableMapOf<Pair<String, Boolean>, CachedFeed>()
    private val loadedSectionsSignature = mutableMapOf<Pair<String, Boolean>, List<FeedSection>>()

    override fun onCleared() {
        cancelAllRowRetries()
        super.onCleared()
    }

    private fun cancelAllRowRetries() {
        val jobs = rowRetryJobs.values.toList()
        rowRetryJobs.clear()
        rowRetryingKeys.clear()
        jobs.forEach { it.cancel() }
    }

    private val _configVisible = MutableStateFlow(false)
    val configVisible: StateFlow<Boolean> = _configVisible.asStateFlow()

    private val _addVisible = MutableStateFlow(false)
    val addVisible: StateFlow<Boolean> = _addVisible.asStateFlow()

    /** Media whose feed must be reloaded once the configuration sheet closes. */
    private var pendingReloadMedia: String? = null

    fun setConfigVisible(visible: Boolean) {
        _configVisible.value = visible
        if (!visible) {
            _addVisible.value = false
            // Editing the sheet changes many sections in a row; reloading once on close keeps the
            // switches responsive instead of refetching every source on each tap.
            pendingReloadMedia?.let { media ->
                pendingReloadMedia = null
                load(media, forceRefresh = true)
            }
        }
    }

    private fun markConfigChanged(media: String) {
        invalidateMediaCache(media)
        pendingReloadMedia = media
    }

    fun setAddVisible(visible: Boolean) {
        _addVisible.value = visible
        if (visible) _configVisible.value = true
    }

    fun search(query: String?) {
        _searchQuery.value = query
        val key = lastKey ?: return
        val cached = cache[key] ?: return
        emitSuccess(cached, isRefreshing = false, isLoadingMore = false)
    }

    fun load(media: String, popular: Boolean = false, forceRefresh: Boolean = false) {
        val key = media to popular
        val showSaved = feedPreferences.showSavedSearches.get()
        val configured = feedPreferences.sections()
            .filter { it.media == media }
            .filter { showSaved || it.kind != FeedSectionKind.SAVED_SEARCH }
        val signatureMatches = loadedSectionsSignature[key] == configured
        if (!forceRefresh && signatureMatches && lastKey == key && _state.value is State.Success) {
            val cached = cache[key]
            if (cached != null && cached.isConfigured == configured.isNotEmpty()) return
        }
        if (!forceRefresh && signatureMatches) {
            cache[key]?.let { cached ->
                if (cached.isConfigured == configured.isNotEmpty()) {
                    lastKey = key
                    emitSuccess(cached, isRefreshing = false, isLoadingMore = false)
                    viewModelScope.launch(ioDispatcher) { refreshAvailableSources(media) }
                    return
                }
            }
        }

        lastKey = key
        loadedSectionsSignature[key] = configured
        job?.cancel()
        cancelAllRowRetries()
        job = viewModelScope.launch(ioDispatcher) {
            val rowTimeoutMs = effectiveRowTimeoutMs()
            libraryKeys = withTimeoutOrNull(METADATA_TIMEOUT_MS) {
                runCatching {
                    getLibraryManga.await().mapTo(HashSet()) { "${it.manga.source}|${it.manga.url}" }
                }.getOrDefault(emptySet())
            } ?: emptySet()
            val previous = cache[key]
            if (forceRefresh && previous != null && previous.rows.isNotEmpty()) {
                emitSuccess(previous, isRefreshing = true, isLoadingMore = false)
            } else {
                _state.value = State.Loading
            }

            if (configured.isNotEmpty()) {
                // Keep one slot per configured FeedSection so failed/slow rows remain visible
                // in-place with an individual Retry button instead of vanishing.
                val rowsByIndex = Array(configured.size) { idx ->
                    Row(section = configured[idx], entries = emptyList(), status = RowStatus.LOADING)
                }
                var completed = 0

                fun publish(isRefreshing: Boolean) {
                    val orderedRows = rowsByIndex.toList().distinctBy { it.rowKey }
                    val failed = orderedRows.count { it.status == RowStatus.ERROR }
                    val snapshot = CachedFeed(
                        allSources = emptyList(),
                        rows = orderedRows,
                        nextOffset = orderedRows.size,
                        failedSources = failed,
                        isConfigured = true,
                    )
                    cache[key] = snapshot
                    emitSuccess(snapshot, isRefreshing = isRefreshing, isLoadingMore = false)
                }

                publish(isRefreshing = true)

                val batchScope = CoroutineScope(SupervisorJob(kotlin.coroutines.coroutineContext[Job]) + ioDispatcher)
                val semaphore = Semaphore(MAX_CONCURRENCY)
                val results = Channel<Pair<Int, Row>>(configured.size)
                try {
                    configured.forEachIndexed { index, section ->
                        batchScope.launch {
                            val row = semaphore.withPermit {
                                loadSectionRow(section, rowTimeoutMs)
                            }
                            results.trySend(index to row)
                        }
                    }

                    val collectBlock: suspend () -> Unit = {
                        repeat(configured.size) {
                            val (idx, row) = results.receive()
                            completed++
                            rowsByIndex[idx] = row
                            publish(isRefreshing = completed < configured.size)
                        }
                    }
                    if (batchTimeoutMs != null) {
                        withTimeoutOrNull(batchTimeoutMs) { collectBlock() }
                        if (completed < configured.size) {
                            for (i in rowsByIndex.indices) {
                                if (rowsByIndex[i].status == RowStatus.LOADING) {
                                    val sec = configured[i]
                                    rowsByIndex[i] = Row(
                                        section = sec,
                                        entries = emptyList(),
                                        status = RowStatus.ERROR,
                                        isTimeout = true,
                                        errorMessage = timeoutMessage(rowTimeoutMs, sec.sourceName),
                                    )
                                }
                            }
                        }
                    } else {
                        collectBlock()
                    }
                } finally {
                    results.close()
                    batchScope.cancel()
                }
                publish(isRefreshing = false)
                refreshAvailableSources(media)
                return@launch
            }

            val allCandidates: List<SourceCandidate> = if (media == "Novel") {
                novelExtensionManager.installedExtensions.value
                    .flatMap { it.sources }
                    .distinctBy { it.id }
                    .map { SourceCandidate.Novel(it) }
            } else {
                val sources = withTimeoutOrNull(METADATA_TIMEOUT_MS) {
                    runCatching {
                        when (media) {
                            "Anime" -> getEnabledAnimeSources.subscribe().first()
                            else -> getEnabledSources.subscribe().first()
                        }
                    }.getOrDefault(emptyList())
                }.orEmpty()
                    .distinctBy { it.id }
                    .sortedWith(
                        compareByDescending<Source> { it.isUsedLast }
                            .thenByDescending { Pin.Actual in it.pin }
                            .thenBy { it.name.lowercase() },
                    )
                sources.map { SourceCandidate.Standard(it) }
            }

            val firstSlice = allCandidates.take(BATCH_SIZE)
            if (firstSlice.isEmpty()) {
                val emptyFeed = CachedFeed(
                    allSources = emptyList(),
                    rows = emptyList(),
                    nextOffset = 0,
                    failedSources = 0,
                    isConfigured = false,
                )
                cache[key] = emptyFeed
                emitSuccess(emptyFeed, isRefreshing = false, isLoadingMore = false)
                refreshAvailableSources(media)
                return@launch
            }

            val initialPlaceholders = firstSlice.map { candidateToLoadingRow(it) }
            val initialSnapshot = CachedFeed(
                allSources = allCandidates,
                rows = initialPlaceholders.distinctBy { it.rowKey },
                nextOffset = firstSlice.size,
                failedSources = 0,
                isConfigured = false,
            )
            cache[key] = initialSnapshot
            emitSuccess(initialSnapshot, isRefreshing = true, isLoadingMore = false)

            val firstRows = fetchBatch(firstSlice, popular, rowTimeoutMs) { updatedList ->
                val failedCount = updatedList.count { it.status == RowStatus.ERROR }
                val snapshot = CachedFeed(
                    allSources = allCandidates,
                    rows = updatedList.distinctBy { it.rowKey },
                    nextOffset = firstSlice.size,
                    failedSources = failedCount,
                    isConfigured = false,
                )
                cache[key] = snapshot
                emitSuccess(snapshot, isRefreshing = true, isLoadingMore = false)
            }
            val initialFeed = CachedFeed(
                allSources = allCandidates,
                rows = firstRows.distinctBy { it.rowKey },
                nextOffset = firstSlice.size,
                failedSources = firstRows.count { it.status == RowStatus.ERROR },
                isConfigured = false,
            )
            cache[key] = initialFeed
            emitSuccess(initialFeed, isRefreshing = false, isLoadingMore = false)
            refreshAvailableSources(media)
        }
    }

    fun loadMore() {
        val key = lastKey ?: return
        val cached = cache[key] ?: return
        if (cached.nextOffset >= cached.allSources.size) return

        job?.cancel()
        job = viewModelScope.launch(ioDispatcher) {
            val rowTimeoutMs = effectiveRowTimeoutMs()
            emitSuccess(cached, isRefreshing = false, isLoadingMore = true)
            val nextSlice = cached.allSources.drop(cached.nextOffset).take(BATCH_SIZE)
            val moreRows = fetchBatch(nextSlice, key.second, rowTimeoutMs)
            val merged = (cached.rows + moreRows).distinctBy { it.rowKey }
            val updated = cached.copy(
                rows = merged,
                nextOffset = cached.nextOffset + nextSlice.size,
                failedSources = merged.count { it.status == RowStatus.ERROR },
            )
            cache[key] = updated
            emitSuccess(updated, isRefreshing = false, isLoadingMore = false)
        }
    }

    /**
     * Reloads ONLY the specified [rowKey] in-place while leaving all sibling rows, their entries,
     * order, and horizontal/vertical scroll positions untouched. Guards against rapid double taps.
     */
    fun retryRow(rowKey: String, media: String, popular: Boolean = false) {
        val key = media to popular
        val cached = cache[key] ?: return
        val targetIndex = cached.rows.indexOfFirst { it.rowKey == rowKey }
        if (targetIndex < 0) return
        val targetRow = cached.rows[targetIndex]
        if (targetRow.missingSource) return
        // Double-click guard: ignore concurrent retries for the same row.
        if (!rowRetryingKeys.add(rowKey)) return

        rowRetryJobs.remove(rowKey)?.cancel()
        val rowTimeoutMs = effectiveRowTimeoutMs()
        val siblingsCount = (cached.rows.size - 1).coerceAtLeast(0)
        logcat(LogPriority.INFO) {
            "[NoxFeedRetry] start rowKey=$rowKey media=$media siblingsUntouched=$siblingsCount timeoutSec=${rowTimeoutMs / 1000}"
        }

        val loadingRow = targetRow.copy(
            status = RowStatus.LOADING,
            errorMessage = null,
            isTimeout = false,
        )
        val loadingRows = cached.rows.toMutableList().apply { set(targetIndex, loadingRow) }
        val loadingSnap = cached.copy(
            rows = loadingRows,
            failedSources = loadingRows.count { it.status == RowStatus.ERROR },
        )
        cache[key] = loadingSnap
        if (lastKey == key) {
            emitSuccess(loadingSnap, isRefreshing = false, isLoadingMore = false)
        }

        val retryJob = viewModelScope.launch(ioDispatcher) {
            try {
                val updatedRow = if (targetRow.section != null) {
                    loadSectionRow(targetRow.section, rowTimeoutMs)
                } else if (targetRow.source.isNovel) {
                    val novelCat = novelExtensionManager.installedExtensions.value
                        .flatMap { it.sources }
                        .firstOrNull { it.id == targetRow.sourceId }
                    if (novelCat == null) {
                        targetRow.copy(
                            status = RowStatus.ERROR,
                            entries = emptyList(),
                            missingSource = true,
                            errorMessage = missingSourceMessage(targetRow.sourceName),
                        )
                    } else {
                        loadNovelCandidateRow(novelCat, popular, rowTimeoutMs)
                    }
                } else {
                    loadStandardCandidateRow(targetRow.source, popular, rowTimeoutMs)
                }

                val currentSnap = cache[key] ?: return@launch
                val idxNow = currentSnap.rows.indexOfFirst { it.rowKey == rowKey }
                if (idxNow < 0) return@launch
                val nextRows = currentSnap.rows.toMutableList().apply { set(idxNow, updatedRow) }
                val nextSnap = currentSnap.copy(
                    rows = nextRows,
                    failedSources = nextRows.count { it.status == RowStatus.ERROR },
                )
                cache[key] = nextSnap
                if (lastKey == key) {
                    emitSuccess(nextSnap, isRefreshing = false, isLoadingMore = false)
                }
                logcat(LogPriority.INFO) {
                    "[NoxFeedRetry] done rowKey=$rowKey status=${updatedRow.status} entries=${updatedRow.entries.size} isTimeout=${updatedRow.isTimeout}"
                }
            } finally {
                rowRetryingKeys.remove(rowKey)
                rowRetryJobs.remove(rowKey)
            }
        }
        rowRetryJobs[rowKey] = retryJob
    }

    private fun candidateToLoadingRow(candidate: SourceCandidate): Row = when (candidate) {
        is SourceCandidate.Standard -> Row(
            source = candidate.source,
            entries = emptyList(),
            status = RowStatus.LOADING,
        )
        is SourceCandidate.Novel -> Row(
            source = Source(
                id = candidate.catalogue.id,
                lang = candidate.catalogue.lang,
                name = candidate.catalogue.name,
                supportsLatest = candidate.catalogue.supportsLatest,
                isStub = false,
                isNovel = true,
            ),
            entries = emptyList(),
            status = RowStatus.LOADING,
        )
    }

    private suspend fun fetchBatch(
        candidates: List<SourceCandidate>,
        popular: Boolean,
        rowTimeoutMs: Long,
        onProgress: (List<Row>) -> Unit = {},
    ): List<Row> {
        if (candidates.isEmpty()) return emptyList()
        val semaphore = Semaphore(MAX_CONCURRENCY)
        val rowsByIndex = Array(candidates.size) { idx -> candidateToLoadingRow(candidates[idx]) }
        var completed = 0
        val batchScope = CoroutineScope(SupervisorJob(kotlin.coroutines.coroutineContext[Job]) + ioDispatcher)
        val results = Channel<Pair<Int, Row>>(candidates.size)
        try {
            candidates.forEachIndexed { index, candidate ->
                batchScope.launch {
                    val row = semaphore.withPermit {
                        when (candidate) {
                            is SourceCandidate.Standard -> loadStandardCandidateRow(candidate.source, popular, rowTimeoutMs)
                            is SourceCandidate.Novel -> loadNovelCandidateRow(candidate.catalogue, popular, rowTimeoutMs)
                        }
                    }
                    results.trySend(index to row)
                }
            }
            val collectBlock: suspend () -> Unit = {
                repeat(candidates.size) {
                    val (idx, row) = results.receive()
                    completed++
                    rowsByIndex[idx] = row
                    onProgress(rowsByIndex.toList())
                }
            }
            if (batchTimeoutMs != null) {
                withTimeoutOrNull(batchTimeoutMs) { collectBlock() }
                if (completed < candidates.size) {
                    for (i in rowsByIndex.indices) {
                        if (rowsByIndex[i].status == RowStatus.LOADING) {
                            rowsByIndex[i] = rowsByIndex[i].copy(
                                status = RowStatus.ERROR,
                                isTimeout = true,
                                errorMessage = timeoutMessage(rowTimeoutMs, rowsByIndex[i].sourceName),
                            )
                        }
                    }
                }
            } else {
                collectBlock()
            }
        } finally {
            results.close()
            batchScope.cancel()
        }
        return rowsByIndex.toList()
    }

    private fun emitSuccess(
        cached: CachedFeed,
        isRefreshing: Boolean,
        isLoadingMore: Boolean,
    ) {
        val query = _searchQuery.value
        val showSaved = feedPreferences.showSavedSearches.get()
        val visibleRows = if (showSaved) {
            cached.rows
        } else {
            cached.rows.filterNot { it.section?.kind == FeedSectionKind.SAVED_SEARCH }
        }
        val filteredRows = if (query.isNullOrBlank()) {
            visibleRows
        } else {
            visibleRows.filter { row ->
                SourceSearchMatcher.matches(query, row.sourceName, row.sourceLang) ||
                    row.entries.any { SourceSearchMatcher.matches(query, it.title) }
            }
        }
        _state.value = State.Success(
            rows = filteredRows,
            isConfigured = cached.isConfigured,
            isRefreshing = isRefreshing,
            isLoadingMore = isLoadingMore,
            hasMore = !cached.isConfigured && cached.nextOffset < cached.allSources.size,
            loadedSourcesCount = cached.nextOffset,
            totalSourcesCount = cached.allSources.size,
            failedSources = cached.failedSources,
            searchQuery = query,
            libraryKeys = libraryKeys,
        )
    }

    private suspend fun refreshAvailableSources(media: String) {
        if (media == "Novel") {
            val novelSources = novelExtensionManager.installedExtensions.value
                .flatMap { it.sources }
                .distinctBy { it.id }
                .map { source ->
                    AvailableSource(
                        id = source.id,
                        name = source.name,
                        media = media,
                        supportsLatest = source.supportsLatest,
                        source = null,
                    )
                }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            _availableSources.value = novelSources
            return
        }
        val sources = runCatching {
            when (media) {
                "Anime" -> getEnabledAnimeSources.subscribe().first()
                else -> getEnabledSources.subscribe().first()
            }
        }.getOrDefault(emptyList())

        _availableSources.value = sources
            .distinctBy { it.id }
            .mapNotNull { source -> source.toAvailable(media) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    private fun timeoutMessage(timeoutMs: Long, sourceName: String): String {
        val sec = (timeoutMs / 1000L).coerceAtLeast(1L)
        return "Tempo limite (${sec}s) excedido ao carregar $sourceName."
    }

    private fun missingSourceMessage(sourceName: String): String =
        "A fonte \"$sourceName\" não está instalada ou está desativada."

    private fun friendlyRowError(sourceName: String, err: Throwable): String {
        val raw = err.message?.trim().orEmpty()
        return if (raw.isNotEmpty()) {
            "Falha ao carregar $sourceName: $raw"
        } else {
            "Não foi possível carregar $sourceName (${err::class.simpleName ?: "erro"})."
        }
    }

    private suspend fun loadStandardCandidateRow(source: Source, popular: Boolean, rowTimeoutMs: Long): Row {
        val extension = sourceManager.get(source.id)
            ?: return Row(
                source = source,
                entries = emptyList(),
                status = RowStatus.ERROR,
                missingSource = true,
                errorMessage = missingSourceMessage(source.name),
            )
        return try {
            val result = withTimeoutOrNull(rowTimeoutMs) {
                loadRow(source, popular)
            }
            result ?: Row(
                source = source,
                entries = emptyList(),
                status = RowStatus.ERROR,
                isTimeout = true,
                errorMessage = timeoutMessage(rowTimeoutMs, source.name),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            logcat(LogPriority.ERROR, e) {
                "[Issue95] LinkageError in FeedViewModel.loadStandardCandidateRow source=${source.name}: ${e::class.simpleName}: ${e.message}"
            }
            Row(
                source = source,
                entries = emptyList(),
                status = RowStatus.ERROR,
                errorMessage = friendlyRowError(source.name, e),
            )
        } catch (e: Throwable) {
            Row(
                source = source,
                entries = emptyList(),
                status = RowStatus.ERROR,
                errorMessage = friendlyRowError(source.name, e),
            )
        }
    }

    private suspend fun loadNovelCandidateRow(catalogue: CatalogueSource, popular: Boolean, rowTimeoutMs: Long): Row {
        val domainSource = Source(
            id = catalogue.id,
            lang = catalogue.lang,
            name = catalogue.name,
            supportsLatest = catalogue.supportsLatest,
            isStub = false,
            isNovel = true,
        )
        return try {
            val result = withTimeoutOrNull(rowTimeoutMs) {
                loadNovelRow(catalogue, popular)
            }
            result ?: Row(
                source = domainSource,
                entries = emptyList(),
                status = RowStatus.ERROR,
                isTimeout = true,
                errorMessage = timeoutMessage(rowTimeoutMs, catalogue.name),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Row(
                source = domainSource,
                entries = emptyList(),
                status = RowStatus.ERROR,
                errorMessage = friendlyRowError(catalogue.name, e),
            )
        }
    }

    private suspend fun loadSectionRow(section: FeedSection, rowTimeoutMs: Long): Row {
        val extension = if (section.media == "Novel") {
            novelExtensionManager.installedExtensions.value
                .flatMap { it.sources }
                .firstOrNull { it.id == section.sourceId }
                ?: sourceManager.get(section.sourceId)
        } else {
            sourceManager.get(section.sourceId)
        }
        if (extension == null) {
            return Row(
                section = section,
                entries = emptyList(),
                status = RowStatus.ERROR,
                missingSource = true,
                errorMessage = missingSourceMessage(section.sourceName),
            )
        }
        return try {
            val loaded = withTimeoutOrNull(rowTimeoutMs) {
                val entries = when (extension) {
                    is AnimeCatalogueSource -> loadAnime(extension, section)
                    is CatalogueSource -> loadManga(extension, section)
                    else -> null
                }?.take(ENTRIES_PER_ROW) ?: return@withTimeoutOrNull Row(
                    section = section,
                    entries = emptyList(),
                    status = RowStatus.ERROR,
                    missingSource = true,
                    errorMessage = missingSourceMessage(section.sourceName),
                )
                if (entries.isEmpty()) {
                    Row(
                        section = section,
                        entries = emptyList(),
                        status = RowStatus.EMPTY,
                    )
                } else {
                    val local = networkToLocalManga(
                        entries.map { it.toDomainManga(section.sourceId) }.filter { it.url.isNotBlank() },
                    ).distinctBy { it.id }
                    Row(
                        section = section,
                        entries = local,
                        status = if (local.isEmpty()) RowStatus.EMPTY else RowStatus.LOADED,
                    )
                }
            }
            loaded ?: Row(
                section = section,
                entries = emptyList(),
                status = RowStatus.ERROR,
                isTimeout = true,
                errorMessage = timeoutMessage(rowTimeoutMs, section.sourceName),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            logcat(LogPriority.ERROR, e) {
                "[Issue95] LinkageError in FeedViewModel.loadSectionRow source=${section.sourceName}: ${e::class.simpleName}: ${e.message}"
            }
            Row(
                section = section,
                entries = emptyList(),
                status = RowStatus.ERROR,
                errorMessage = friendlyRowError(section.sourceName, e),
            )
        } catch (e: Throwable) {
            Row(
                section = section,
                entries = emptyList(),
                status = RowStatus.ERROR,
                errorMessage = friendlyRowError(section.sourceName, e),
            )
        }
    }

    private suspend fun loadRow(source: Source, popular: Boolean): Row? {
        val extension = sourceManager.get(source.id) ?: return null
        val items = when (extension) {
            is AnimeCatalogueSource -> if (popular) {
                extension.getPopularAnime(1).animes
            } else {
                extension.getLatestUpdates(1).animes
            }
            is CatalogueSource -> if (popular) {
                extension.getPopularManga(1).mangas
            } else {
                extension.getLatestUpdates(1).mangas
            }
            else -> return null
        }.take(ENTRIES_PER_ROW)
        if (items.isEmpty()) {
            return Row(
                source = source,
                entries = emptyList(),
                status = RowStatus.EMPTY,
            )
        }

        val local = networkToLocalManga(
            items.map { it.toDomainManga(source.id) }.filter { it.url.isNotBlank() },
        ).distinctBy { it.id }
        return Row(
            source = source,
            entries = local,
            status = if (local.isEmpty()) RowStatus.EMPTY else RowStatus.LOADED,
        )
    }

    private suspend fun loadNovelRow(source: CatalogueSource, popular: Boolean): Row? {
        val items = if (popular) {
            source.getPopularManga(1).mangas
        } else {
            source.getLatestUpdates(1).mangas
        }.take(ENTRIES_PER_ROW)
        val domainSource = Source(
            id = source.id,
            lang = source.lang,
            name = source.name,
            supportsLatest = source.supportsLatest,
            isStub = false,
            isNovel = true,
        )
        if (items.isEmpty()) {
            return Row(
                source = domainSource,
                entries = emptyList(),
                status = RowStatus.EMPTY,
            )
        }

        val local = networkToLocalManga(
            items.map { it.toDomainManga(source.id) }.filter { it.url.isNotBlank() },
        ).distinctBy { it.id }
        return Row(
            source = domainSource,
            entries = local,
            status = if (local.isEmpty()) RowStatus.EMPTY else RowStatus.LOADED,
        )
    }

    private fun Source.toAvailable(media: String): AvailableSource? {
        val extension = sourceManager.get(id) ?: return null
        val supportsLatest = when (extension) {
            is AnimeCatalogueSource -> extension.supportsLatest
            is CatalogueSource -> extension.supportsLatest
            else -> false
        }
        return AvailableSource(
            id = id,
            name = name,
            media = media,
            supportsLatest = supportsLatest,
            source = this,
        )
    }

    private suspend fun loadSection(section: FeedSection): Row? {
        val extension = if (section.media == "Novel") {
            novelExtensionManager.installedExtensions.value
                .flatMap { it.sources }
                .firstOrNull { it.id == section.sourceId }
                ?: sourceManager.get(section.sourceId)
        } else {
            sourceManager.get(section.sourceId)
        } ?: return null
        val entries = when (extension) {
            is AnimeCatalogueSource -> loadAnime(extension, section)
            is CatalogueSource -> loadManga(extension, section)
            else -> return null
        }.take(ENTRIES_PER_ROW)

        if (entries.isEmpty()) return null
        val local = networkToLocalManga(
            entries.map { it.toDomainManga(section.sourceId) }.filter { it.url.isNotBlank() },
        ).distinctBy { it.id }
        return Row(section, local)
    }

    private suspend fun loadAnime(source: AnimeCatalogueSource, section: FeedSection): List<SAnime> =
        when (section.kind) {
            FeedSectionKind.POPULAR -> source.getPopularAnime(1).animes
            FeedSectionKind.LATEST -> source.getLatestUpdates(1).animes
            FeedSectionKind.SEARCH, FeedSectionKind.SAVED_SEARCH -> {
                val (query, filters) = resolveSearchParams(section) { source.getFilterList() }
                source.getSearchAnime(1, query, filters).animes
            }
        }

    private suspend fun loadManga(source: CatalogueSource, section: FeedSection): List<SManga> =
        when (section.kind) {
            FeedSectionKind.POPULAR -> source.getPopularManga(1).mangas
            FeedSectionKind.LATEST -> source.getLatestUpdates(1).mangas
            FeedSectionKind.SEARCH, FeedSectionKind.SAVED_SEARCH -> {
                val (query, filters) = resolveSearchParams(section) { source.getFilterList() }
                source.getSearchManga(1, query, filters).mangas
            }
        }

    private suspend fun <T : eu.kanade.tachiyomi.source.model.FilterList> resolveSearchParams(
        section: FeedSection,
        createFilterList: () -> T,
    ): Pair<String, T> {
        val latestSaved = section.savedSearchId?.let { resolveSavedSearchPreferences()?.getById(it) }
        val effectiveQuery = (latestSaved?.query ?: section.query).trim()
        val effectiveFiltersJson = (latestSaved?.filtersJson ?: section.filtersJson).trim()
        var bestFilters = createFilterList()
        if (effectiveFiltersJson.isNotBlank() && effectiveFiltersJson != "[]") {
            var bestReport = SourceFilterSerializer.applyTo(bestFilters, effectiveFiltersJson)
            var attempt = 0
            // Lazy extensions (e.g. Animes Digital / Animes Drive) return a Header placeholder on first
            // getFilterList() while populating real filters asynchronously over the network.
            while (attempt < 6 && (bestReport.appliedCount == 0 || bestReport.missingFilters.isNotEmpty())) {
                attempt++
                kotlinx.coroutines.delay(300L)
                val candidateFilters = createFilterList()
                val candidateReport = SourceFilterSerializer.applyTo(candidateFilters, effectiveFiltersJson)
                if (candidateReport.appliedCount > bestReport.appliedCount ||
                    (candidateReport.appliedCount == bestReport.appliedCount &&
                        candidateReport.missingFilters.size < bestReport.missingFilters.size)
                ) {
                    bestFilters = candidateFilters
                    bestReport = candidateReport
                }
            }
        }
        return effectiveQuery to bestFilters
    }

    fun savedSearchesForSource(sourceId: Long): List<SavedSearch> =
        resolveSavedSearchPreferences()?.forSource(sourceId).orEmpty()

    fun getSourceFilters(sourceId: Long): eu.kanade.tachiyomi.source.model.FilterList {
        return when (val src = sourceManager.get(sourceId)) {
            is AnimeCatalogueSource -> runCatching { src.getFilterList() }.getOrDefault(eu.kanade.tachiyomi.source.model.FilterList(emptyList()))
            is CatalogueSource -> runCatching { src.getFilterList() }.getOrDefault(eu.kanade.tachiyomi.source.model.FilterList(emptyList()))
            else -> eu.kanade.tachiyomi.source.model.FilterList(emptyList())
        }
    }

    fun addCustomFilteredSection(
        source: AvailableSource,
        customName: String,
        query: String,
        filters: eu.kanade.tachiyomi.source.model.FilterList,
        saveAsReusable: Boolean,
    ) {
        val defaults = getSourceFilters(source.id)
        val filtersJson = SourceFilterSerializer.serialize(filters, defaults)
        val summary = SourceFilterSerializer.summarize(filtersJson)
        val effectiveName = customName.trim().ifBlank {
            summary.ifBlank { query.trim().ifBlank { source.name } }
        }
        val savedEntry = if (saveAsReusable) {
            resolveSavedSearchPreferences()?.add(
                sourceId = source.id,
                name = effectiveName,
                query = query.trim(),
                filtersJson = filtersJson,
            )
        } else null
        feedPreferences.add(
            FeedSection(
                id = UUID.randomUUID().toString(),
                sourceId = source.id,
                sourceName = source.name,
                media = source.media,
                kind = FeedSectionKind.SAVED_SEARCH,
                query = query.trim(),
                savedSearchId = savedEntry?.id,
                savedSearchName = effectiveName,
                filtersJson = filtersJson,
            ),
        )
        markConfigChanged(source.media)
    }

    fun addSection(source: AvailableSource, kind: FeedSectionKind, query: String = "") {
        feedPreferences.add(
            FeedSection(
                id = UUID.randomUUID().toString(),
                sourceId = source.id,
                sourceName = source.name,
                media = source.media,
                kind = kind,
                query = query,
            ),
        )
        markConfigChanged(source.media)
    }

    fun addSavedSearchSection(source: AvailableSource, savedSearch: SavedSearch) {
        feedPreferences.add(
            FeedSection(
                id = UUID.randomUUID().toString(),
                sourceId = source.id,
                sourceName = source.name,
                media = source.media,
                kind = FeedSectionKind.SAVED_SEARCH,
                query = savedSearch.query,
                savedSearchId = savedSearch.id,
                savedSearchName = savedSearch.name,
                filtersJson = savedSearch.filtersJson,
            ),
        )
        markConfigChanged(source.media)
    }

    fun removeSection(sectionId: String, media: String) {
        feedPreferences.remove(sectionId)
        markConfigChanged(media)
    }

    fun updateSection(section: FeedSection) {
        feedPreferences.replace(section)
        markConfigChanged(section.media)
    }

    fun setFeedTimeoutSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            FeedPreferences.ALLOWED_TIMEOUT_SECONDS.first(),
            FeedPreferences.ALLOWED_TIMEOUT_SECONDS.last(),
        )
        feedPreferences.feedTimeoutSeconds.set(clamped)
    }

    val feedTimeoutSeconds get() = feedPreferences.feedTimeoutSeconds

    fun moveSection(sectionId: String, delta: Int, media: String) {
        feedPreferences.move(sectionId, delta, media)
        markConfigChanged(media)
    }

    /** Seeds one "Latest" row per enabled source, capped so the first setup stays fast. */
    fun useEnabledSources(media: String) {
        viewModelScope.launchIO {
            if (_availableSources.value.isEmpty()) {
                refreshAvailableSources(media)
            }
            val existing = feedPreferences.sections()
            val additions = _availableSources.value.map { source ->
                FeedSection(
                    id = UUID.randomUUID().toString(),
                    sourceId = source.id,
                    sourceName = source.name,
                    media = media,
                    kind = if (source.supportsLatest) FeedSectionKind.LATEST else FeedSectionKind.POPULAR,
                    query = "",
                )
            }
            if (additions.isNotEmpty()) {
                feedPreferences.save(existing + additions)
            }
            invalidateMediaCache(media)
            load(media, forceRefresh = true)
        }
    }

    private fun invalidateMediaCache(media: String) {
        cache.remove(media to false)
        cache.remove(media to true)
        loadedSectionsSignature.remove(media to false)
        loadedSectionsSignature.remove(media to true)
        if (lastKey?.first == media) lastKey = null
    }

    fun sectionsFor(media: String): List<FeedSection> = feedPreferences.sections().filter { it.media == media }

    /** Raw stored sections, observed by the manager sheet so edits show up immediately. */
    val rawSections get() = feedPreferences.rawSections

    /** Controls whether saved-search sections appear in the Feed tab (non-destructive). */
    val showSavedSearches get() = feedPreferences.showSavedSearches

    fun refreshVisibility(media: String, popular: Boolean) {
        val key = media to popular
        val cached = cache[key]
        if (cached != null) {
            emitSuccess(cached, isRefreshing = false, isLoadingMore = false)
        }
        load(media, popular, forceRefresh = false)
    }

    /** Loads the source list shown by the feed manager, for the given media. */
    fun refreshSources(media: String) {
        viewModelScope.launchIO { refreshAvailableSources(media) }
    }

    /**
     * Adds or removes a source from the feed. Enabling keeps any existing section for that source
     * (its kind and query) and only creates a "Latest" one when there is none.
     */
    fun toggleSource(media: String, source: AvailableSource, enabled: Boolean) {
        val existing = feedPreferences.sections().filter { it.media == media && it.sourceId == source.id }
        if (enabled) {
            if (existing.isEmpty()) {
                feedPreferences.add(
                    FeedSection(
                        id = UUID.randomUUID().toString(),
                        sourceId = source.id,
                        sourceName = source.name,
                        media = media,
                        kind = if (source.supportsLatest) FeedSectionKind.LATEST else FeedSectionKind.POPULAR,
                    ),
                )
            }
        } else {
            existing.forEach { feedPreferences.remove(it.id) }
        }
        markConfigChanged(media)
    }

    private companion object {
        const val BATCH_SIZE = 8
        const val ENTRIES_PER_ROW = 12
        const val MAX_CONCURRENCY = 6
        const val METADATA_TIMEOUT_MS = 5_000L
    }
}
