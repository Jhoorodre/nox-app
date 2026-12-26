package eu.kanade.tachiyomi.data.download

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import com.hippo.unifile.UniFile
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.manga.model.getComicInfo
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.library.LibraryUpdateNotifier
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.UnmeteredSource
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.DiskUtil.NOMEDIA_FILE
import eu.kanade.tachiyomi.util.storage.saveTo
import eu.kanade.translation.TranslationManager
import eu.kanade.translation.TranslationRequestOrigin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.archive.ZipWriter
import nl.adaptivity.xmlutil.serialization.XML
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import okhttp3.ResponseBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNow
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.core.metadata.comicinfo.COMIC_INFO_FILE
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.MR
import tachiyomi.i18n.app_name
import tachiyomi.i18n.download_insufficient_space
import tachiyomi.i18n.download_notifier_split_page_not_found
import tachiyomi.i18n.download_queue_size_warning
import tachiyomi.i18n.page_list_empty_error
import tachiyomi.i18n.storage_failed_to_create_directory
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

internal const val MAX_CHAPTER_RETRIES = 2

private val PERMANENT_HTTP_CODES = setOf(400, 401, 403, 404, 410, 451)
private val TRANSIENT_HTTP_CODES = setOf(408, 425, 429, 500, 502, 503, 504)

internal fun isTransientDownloadError(error: Throwable, depth: Int = 0): Boolean {
    if (depth > 4) return false
    if (error is CancellationException) return false
    if (error is HttpException) {
        if (error.code in PERMANENT_HTTP_CODES) return false
        return error.code in TRANSIENT_HTTP_CODES
    }
    if (error is IOException) return true
    if (error is NullPointerException) {
        val message = error.message.orEmpty()
        if (
            message.contains("getClass()", ignoreCase = true) ||
            message.contains("null object reference", ignoreCase = true) ||
            message.contains("createFile", ignoreCase = true) ||
            message.contains("DocumentsProvider", ignoreCase = true)
        ) {
            return true
        }
    }
    val cause = error.cause
    if (cause != null && cause !== error) {
        return isTransientDownloadError(cause, depth + 1)
    }
    return false
}

internal suspend fun <T> retryTransient(
    maxAttempts: Int = 3,
    baseDelayMs: Long = 1_000L,
    maxDelayMs: Long = 8_000L,
    block: suspend (attempt: Int) -> T,
): T {
    require(maxAttempts >= 1) { "maxAttempts must be >= 1" }
    var lastError: Throwable? = null
    for (attempt in 0 until maxAttempts) {
        try {
            return block(attempt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            lastError = e
            if (!isTransientDownloadError(e) || attempt >= maxAttempts - 1) {
                throw e
            }
            val shift = attempt.coerceAtMost(10)
            val waitMs = minOf(maxDelayMs, baseDelayMs * (1L shl shift))
            if (waitMs > 0L) {
                delay(waitMs)
            }
        }
    }
    throw lastError ?: IllegalStateException("Retry loop exited unexpectedly")
}

internal fun deduplicateQueuePreserveOrder(downloads: List<Download>): List<Download> {
    val seenChapterIds = HashSet<Long>(downloads.size)
    return downloads.filter { seenChapterIds.add(it.chapter.id) }
}

/**
 * This class is the one in charge of downloading chapters.
 *
 * Its queue contains the list of chapters to download.
 */
class Downloader(
    private val context: Context,
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val sourceManager: SourceManager = Injekt.get(),
    private val chapterCache: ChapterCache = Injekt.get(),
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
    private val xml: XML = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val getTracks: GetTracks = Injekt.get(),
) {

    /**
     * Store for persisting downloads across restarts.
     */
    private val store = DownloadStore(context)

    /**
     * Queue where active downloads are kept.
     */
    private val _queueState = MutableStateFlow<List<Download>>(emptyList())
    val queueState = _queueState.asStateFlow()

    /**
     * Notifier for the downloader state and progress.
     */
    private val notifier by lazy { DownloadNotifier(context) }
    private val storageManager: StorageManager by lazy { Injekt.get() }
    private val translationManager by lazy { Injekt.get<TranslationManager>() }
    private val telegramCloudManager: eu.kanade.tachiyomi.data.telegram.TelegramCloudManager by lazy { Injekt.get() }
    private val telegramPreferences: tachiyomi.domain.telegram.TelegramPreferences by lazy { Injekt.get() }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloaderJob: Job? = null
    private val hostCooldownUntilMs = ConcurrentHashMap<String, AtomicLong>()
    private val hostBackoffAttempts = ConcurrentHashMap<String, AtomicInteger>()

    private val isLowRamDevice: Boolean by lazy {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.isLowRamDevice == true
    }

    private fun effectiveParallelPageLimit(): Int =
        downloadPreferences.parallelPageLimit.get().coerceIn(1, if (isLowRamDevice) 4 else 12)

    /**
     * Whether the downloader is running.
     */
    val isRunning: Boolean
        get() = downloaderJob?.isActive ?: false

    /**
     * Whether the downloader is paused
     */
    @Volatile
    var isPaused: Boolean = false

    // store.restore() reads one row per queued download with runBlocking; running it on the
    // Main.immediate dispatcher stalled startup on big queues.
    private val restoreJob = scope.launch {
        val chapters = async(Dispatchers.IO) { store.restore() }
        addAllToQueue(chapters.await())
    }

    init {
        sweepStaleTempDirs()
    }

    suspend fun awaitRestore() {
        restoreJob.join()
    }

    /**
     * Deletes leftover temporary chapter directories from interrupted downloads, so a resumed
     * download never reuses a half-written chapter. Directories being written right now are kept.
     */
    private fun sweepStaleTempDirs() {
        launchIO {
            val downloadsDir = storageManager.getDownloadsDirectory() ?: return@launchIO
            val staleBefore = System.currentTimeMillis() - STALE_TEMP_AGE_MS
            runCatching {
                for (sourceDir in downloadsDir.listFiles().orEmpty()) {
                    if (!sourceDir.isDirectory) continue
                    for (mangaDir in sourceDir.listFiles().orEmpty()) {
                        if (!mangaDir.isDirectory) continue
                        for (entry in mangaDir.listFiles().orEmpty()) {
                            if (entry.name?.endsWith(TMP_DIR_SUFFIX) != true) continue
                            if (entry.lastModified() >= staleBefore) continue
                            logcat(LogPriority.WARN) { "Deleting stale temporary download: ${entry.name}" }
                            entry.delete()
                        }
                    }
                }
            }.onFailure { error ->
                logcat(LogPriority.ERROR, error) { "Failed to sweep stale temporary downloads" }
            }
        }
    }

    /**
     * Starts the downloader. It doesn't do anything if it's already running or there isn't anything
     * to download.
     *
     * @return true if the downloader is started, false otherwise.
     */
    fun start(): Boolean {
        if (isRunning || queueState.value.isEmpty()) {
            return false
        }

        val pending = queueState.value.filter { it.status != Download.State.DOWNLOADED }
        pending.forEach { if (it.status != Download.State.QUEUE) it.status = Download.State.QUEUE }

        isPaused = false

        launchDownloaderJob()

        return pending.isNotEmpty()
    }

    /**
     * Stops the downloader.
     */
    fun stop(reason: String? = null) {
        cancelDownloaderJob()
        queueState.value
            .filter { it.status == Download.State.DOWNLOADING }
            .forEach { it.status = Download.State.ERROR }

        if (reason != null) {
            notifier.onWarning(reason)
            return
        }

        if (isPaused && queueState.value.isNotEmpty()) {
            notifier.onPaused()
        } else {
            notifier.onComplete()
        }

        isPaused = false

        DownloadJob.stop(context)
    }

    /**
     * Pauses the downloader
     */
    fun pause() {
        cancelDownloaderJob()
        queueState.value
            .filter { it.status == Download.State.DOWNLOADING }
            .forEach { it.status = Download.State.QUEUE }
        isPaused = true
    }

    /**
     * Removes everything from the queue.
     */
    fun clearQueue() {
        cancelDownloaderJob()

        internalClearQueue()
        notifier.dismissProgress()
    }

    /**
     * Prepares the subscriptions to start downloading.
     */
    private fun launchDownloaderJob() {
        if (isRunning) return

        downloaderJob = scope.launch {
            val activeDownloadsFlow = combine(
                queueState,
                downloadPreferences.parallelSourceLimit.changes(),
            ) { a, b -> a to b }.transformLatest { (queue, parallelCount) ->
                while (true) {
                    val activeDownloads = queue.asSequence()
                        // Ignore completed downloads, leave them in the queue
                        .filter { it.status.value <= Download.State.DOWNLOADING.value }
                        .groupBy { it.source }
                        .toList()
                        .take(parallelCount)
                        .map { (_, downloads) -> downloads.first() }
                    emit(activeDownloads)

                    if (activeDownloads.isEmpty()) break
                    // Suspend until a download enters the ERROR state
                    val activeDownloadsErroredFlow =
                        combine(activeDownloads.map(Download::statusFlow)) { states ->
                            states.contains(Download.State.ERROR)
                        }.filter { it }
                    activeDownloadsErroredFlow.first()
                }
            }
                .distinctUntilChanged()

            // Use supervisorScope to cancel child jobs when the downloader job is cancelled
            supervisorScope {
                val downloadJobs = mutableMapOf<Download, Job>()

                activeDownloadsFlow.collectLatest { activeDownloads ->
                    val downloadJobsToStop = downloadJobs.filter { it.key !in activeDownloads }
                    downloadJobsToStop.forEach { (download, job) ->
                        job.cancel()
                        if (download.status == Download.State.DOWNLOADING) {
                            download.status = Download.State.QUEUE
                        }
                        downloadJobs.remove(download)
                    }

                    val downloadsToStart = activeDownloads.filter { it !in downloadJobs }
                    downloadsToStart.forEach { download ->
                        downloadJobs[download] = launchDownloadJob(download)
                    }
                }
            }
        }
    }

    private fun CoroutineScope.launchDownloadJob(download: Download) = launchIO {
        try {
            downloadChapter(download)

            // Remove successful download from queue
            if (download.status == Download.State.DOWNLOADED) {
                removeFromQueue(download)
            }
            if (areAllDownloadsFinished()) {
                stop()
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e)
            notifier.onError(e.message, download.chapter.name, download.manga.title, download.manga.id)
            stop()
        }
    }

    /**
     * Destroys the downloader subscriptions.
     */
    private fun cancelDownloaderJob() {
        downloaderJob?.cancel()
        downloaderJob = null
    }

    /**
     * Creates a download object for every chapter and adds them to the downloads queue.
     *
     * @param manga the manga of the chapters to download.
     * @param chapters the list of chapters to download.
     * @param autoStart whether to start the downloader after enqueing the chapters.
     */
    fun queueChapters(manga: Manga, chapters: List<Chapter>, autoStart: Boolean) {
        if (chapters.isEmpty()) return

        val source = sourceManager.get(manga.source) as? HttpSource ?: return
        val wasEmpty = queueState.value.isEmpty()
        scope.launch {
            val downloadedChapterIds = provider.findDownloadedChapterIds(chapters, manga, source)
            val queuedChapterIds = queueState.value.mapTo(HashSet()) { it.chapter.id }
            val chaptersToQueue = chapters
                // Filter out those already downloaded.
                .filter { it.id !in downloadedChapterIds }
                .asSequence()
                // Add chapters to queue from the start.
                .sortedByDescending { it.sourceOrder }
                // Filter out those already enqueued.
                .filter { it.id !in queuedChapterIds }
                // Create a download for each one.
                .map { Download(source, manga, it) }
                .toList()

            if (chaptersToQueue.isNotEmpty()) {
                addAllToQueue(chaptersToQueue)

                // Start downloader if needed
                if (autoStart && wasEmpty) {
                    val queuedDownloads = queueState.value.count { it.source !is UnmeteredSource }
                    val maxDownloadsFromSource = queueState.value
                        .groupBy { it.source }
                        .filterKeys { it !is UnmeteredSource }
                        .maxOfOrNull { it.value.size }
                        ?: 0
                    if (
                        queuedDownloads > DOWNLOADS_QUEUED_WARNING_THRESHOLD ||
                        maxDownloadsFromSource > CHAPTERS_PER_SOURCE_QUEUE_WARNING_THRESHOLD
                    ) {
                        notifier.onWarning(
                            context.stringResource(
                                MR.strings.download_queue_size_warning,
                                context.stringResource(MR.strings.app_name),
                            ),
                            WARNING_NOTIF_TIMEOUT_MS,
                            NotificationHandler.openUrl(context, LibraryUpdateNotifier.HELP_WARNING_URL),
                        )
                    }
                    DownloadJob.start(context)
                }
            }
        }
    }

    /**
     * Downloads a chapter.
     *
     * @param download the chapter to be downloaded.
     */
    private suspend fun downloadChapter(download: Download) {
        val mangaDir = provider.getMangaDir(download.manga.title, download.source).getOrElse { e ->
            download.status = Download.State.ERROR
            logcat(LogPriority.ERROR, e) { "Could not create the download directory for ${download.manga.title}" }
            notifier.onError(e.message, download.chapter.name, download.manga.title, download.manga.id)
            return
        }

        val chapterDirname = provider.getChapterDirName(
            download.chapter.name,
            download.chapter.scanlator,
            download.chapter.url,
        )

        // Tenta puxar da Nuvem Telegram ANTES de começar a baixar do site
        val restoredFromCloud = telegramCloudManager.restoreChapterFromTelegram(
            mangaTitle = download.manga.title,
            chapterName = download.chapter.name,
            chapterDirname = chapterDirname,
            localSourceMangaDir = mangaDir,
        )

        if (restoredFromCloud) {
            // Se puxou com sucesso da nuvem, finge que acabou de baixar e encerra o fluxo!
            cache.addChapter(chapterDirname, mangaDir, download.manga)
            download.status = Download.State.DOWNLOADED
            return
        }

        // Protect the parent before the temporary chapter directory or any
        // page image is created, so gallery scanners never see partial files.
        DiskUtil.createNoMediaFile(mangaDir, context)

        val availSpace = DiskUtil.getAvailableStorageSpace(mangaDir)
        if (availSpace != -1L && availSpace < MIN_DISK_SPACE) {
            download.status = Download.State.ERROR
            notifier.onError(
                context.stringResource(MR.strings.download_insufficient_space),
                download.chapter.name,
                download.manga.title,
                download.manga.id,
            )
            return
        }
        val tmpDir = mangaDir.createDirectory(chapterDirname + TMP_DIR_SUFFIX)
        if (tmpDir == null) {
            logcat(LogPriority.ERROR) { "Failed to create temporary directory for ${download.chapter.name}" }
            download.status = Download.State.ERROR
            notifier.onError(
                context.stringResource(MR.strings.storage_failed_to_create_directory, chapterDirname),
                download.chapter.name,
                download.manga.title,
                download.manga.id,
            )
            return
        }

        var completed = false
        val tmpDirMutex = Mutex()
        try {
            // If the page list already exists, reuse it; otherwise fetch with bounded transient retry
            val pageList = download.pages?.takeIf { it.isNotEmpty() } ?: run {
                val rawPages = retryTransient(maxAttempts = 3, baseDelayMs = 1_000L) {
                    download.source.getPageList(download.chapter.toSChapter())
                }
                @Suppress("UNCHECKED_CAST")
                val pages = (rawPages as List<Page?>).filterNotNull()

                if (pages.isEmpty()) {
                    throw IllegalStateException(context.stringResource(MR.strings.page_list_empty_error))
                }
                // Don't trust index from source
                val reIndexedPages = pages.mapIndexed { index, page -> Page(index, page.url, page.imageUrl, page.uri) }
                download.pages = reIndexedPages
                reIndexedPages
            }

            val digitCount = pageList.size.toString().length.coerceAtLeast(3)
            download.status = Download.State.DOWNLOADING

            val pageConcurrency = effectiveParallelPageLimit()
            for (chapterAttempt in 0..MAX_CHAPTER_RETRIES) {
                currentCoroutineContext().ensureActive()

                val pendingPages = pageList.filter { it.status != Page.State.Ready }
                val pageErrors = ConcurrentHashMap<Int, Throwable>()

                if (pendingPages.isNotEmpty()) {
                    pendingPages.asFlow().flatMapMerge(concurrency = pageConcurrency) { page ->
                        flow {
                            // Fetch image URL if necessary
                            if (page.imageUrl.isNullOrBlank()) {
                                page.status = Page.State.LoadPage
                                try {
                                    val resolvedUrl: String? = retryTransient(maxAttempts = 3, baseDelayMs = 1_000L) {
                                        download.source.getImageUrl(page)
                                    }
                                    if (resolvedUrl.isNullOrBlank()) {
                                        throw IOException("URL da imagem vazia para página ${page.number}")
                                    }
                                    page.imageUrl = resolvedUrl
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    page.progress = 0
                                    page.status = Page.State.Error(e)
                                    pageErrors[page.index] = e
                                    emit(page)
                                    return@flow
                                }
                            }

                            withIOContext { getOrDownloadImage(page, download, tmpDir, tmpDirMutex, digitCount) }
                            val status = page.status
                            if (status is Page.State.Error) {
                                pageErrors[page.index] = status.error
                            }
                            emit(page)
                        }
                            .flowOn(Dispatchers.IO)
                    }
                        .collect {
                            // Do when page is downloaded.
                            notifier.onProgressChange(download)
                        }
                }

                val failedPages = pageList.filter { it.status != Page.State.Ready }
                val downloadVerified = if (failedPages.isEmpty()) {
                    tmpDirMutex.withLock { isDownloadSuccessful(download, tmpDir) }
                } else {
                    false
                }

                if (failedPages.isEmpty() && downloadVerified) {
                    try {
                        createComicInfoFile(
                            tmpDir,
                            download.manga,
                            download.chapter,
                            download.source,
                            tmpDirMutex,
                        )

                        // Only rename/archive the directory once all pages are verified
                        val finalized = tmpDirMutex.withLock {
                            if (downloadPreferences.saveChaptersAsCBZ.get()) {
                                archiveChapter(mangaDir, chapterDirname, tmpDir)
                            } else {
                                val renamed = tmpDir.renameTo(chapterDirname)
                                if (!renamed) {
                                    logcat(LogPriority.ERROR) {
                                        "Failed to finalize chapter directory for ${download.chapter.name}"
                                    }
                                }
                                renamed
                            }
                        }
                        if (!finalized) {
                            throw IOException("Falha ao finalizar capítulo ${download.chapter.name}")
                        }
                        // The temporary directory no longer owns the chapter content from here on.
                        completed = true
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (finalizeError: Throwable) {
                        if (isTransientDownloadError(finalizeError) && chapterAttempt < MAX_CHAPTER_RETRIES) {
                            logcat(LogPriority.WARN, finalizeError) {
                                "Transient finalization error for ${download.chapter.name} " +
                                    "(attempt ${chapterAttempt + 1}/${MAX_CHAPTER_RETRIES + 1}); retrying"
                            }
                            delay(1_500L * (chapterAttempt + 1))
                            continue
                        }
                        throw finalizeError
                    }
                }

                val errors = failedPages.mapNotNull { (it.status as? Page.State.Error)?.error ?: pageErrors[it.index] }
                val primaryError = errors.firstOrNull()
                val allErrorsTransient = if (errors.isEmpty()) {
                    failedPages.isNotEmpty() || !downloadVerified
                } else {
                    errors.all { isTransientDownloadError(it) }
                }

                if (allErrorsTransient && chapterAttempt < MAX_CHAPTER_RETRIES) {
                    logcat(LogPriority.WARN, primaryError) {
                        "Transient download failure for ${download.chapter.name} " +
                            "(${failedPages.size} failed page(s), attempt ${chapterAttempt + 1}/${MAX_CHAPTER_RETRIES + 1}); retrying"
                    }
                    failedPages.forEach { page ->
                        val pageError = (page.status as? Page.State.Error)?.error ?: pageErrors[page.index]
                        if (
                            page.url.isNotBlank() &&
                            pageError is HttpException &&
                            pageError.code in setOf(403, 410)
                        ) {
                            page.imageUrl = null
                        }
                        page.progress = 0
                        page.status = Page.State.Queue
                    }
                    delay(1_500L * (chapterAttempt + 1))
                    continue
                }

                download.status = Download.State.ERROR
                val failedCount = failedPages.size.coerceAtLeast(if (!downloadVerified) 1 else 0)
                val detail = primaryError?.message?.takeIf { it.isNotBlank() }
                    ?: primaryError?.javaClass?.simpleName
                    ?: "Falha ao validar arquivos baixados (${download.downloadedImages}/${pageList.size})"
                val summary = if (failedCount > 1) {
                    "$failedCount páginas falharam: $detail"
                } else {
                    detail
                }
                notifier.onError(summary, download.chapter.name, download.manga.title, download.manga.id)
                return
            }

            if (!completed) {
                download.status = Download.State.ERROR
                notifier.onError(
                    "Falha ao concluir download após ${MAX_CHAPTER_RETRIES + 1} tentativas",
                    download.chapter.name,
                    download.manga.title,
                    download.manga.id,
                )
                return
            }

            cache.addChapter(chapterDirname, mangaDir, download.manga)

            // Keep downloaded page images out of gallery apps even after the
            // temporary chapter directory has been renamed.
            DiskUtil.createNoMediaFile(mangaDir, context)
            DiskUtil.createNoMediaFile(tmpDir, context)

            download.status = Download.State.DOWNLOADED

            val chapterFile = mangaDir.findFile("$chapterDirname.cbz") ?: mangaDir.findFile(chapterDirname)
            val autoUploadEnabled = telegramPreferences.isWorkAutoSyncEnabled(download.manga.id)
            val deferCloudUntilTranslated = chapterFile != null &&
                autoUploadEnabled &&
                translationManager.willAutoTranslateOnDownload(download.manga, download.chapter)

            if (deferCloudUntilTranslated && chapterFile != null) {
                telegramCloudManager.enqueueDeferredPostTranslationUpload(download.manga, download.chapter, chapterFile)
            } else if (chapterFile != null && autoUploadEnabled) {
                scope.launch {
                    telegramCloudManager.uploadChapter(download.manga, download.chapter, chapterFile)
                }
            }

            runCatching {
                translationManager.translateChapter(
                    manga = download.manga,
                    chapter = download.chapter,
                    origin = TranslationRequestOrigin.DOWNLOAD_COMPLETION,
                )
            }.onFailure { error ->
                if (deferCloudUntilTranslated) {
                    scope.launch {
                        telegramCloudManager.releaseDeferredOriginalUpload(download.manga, download.chapter)
                    }
                }
                logcat(LogPriority.ERROR, error) {
                    "Download concluído, mas não foi possível enfileirar a tradução automática."
                }
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            // If the page list or finalization threw, it will emit exactly one consolidated error here
            logcat(LogPriority.ERROR, error)
            download.status = Download.State.ERROR
            val message = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
            notifier.onError(message, download.chapter.name, download.manga.title, download.manga.id)
        } finally {
            // Do not leave partial `_tmp` directories behind after a failed/cancelled download.
            if (!completed) {
                withContext(NonCancellable) {
                    runCatching {
                        tmpDirMutex.withLock {
                            tmpDir.delete()
                        }
                    }
                }
            }
        }
    }

    /**
     * Gets the image from the filesystem if it exists or downloads it otherwise.
     *
     * @param page the page to download.
     * @param download the download of the page.
     * @param tmpDir the temporary directory of the download.
     * @param tmpDirMutex per-chapter mutex serializing SAF/UniFile directory operations.
     * @param digitCount filename zero-padding width for this chapter.
     */
    private suspend fun getOrDownloadImage(
        page: Page,
        download: Download,
        tmpDir: UniFile,
        tmpDirMutex: Mutex,
        digitCount: Int,
    ) {
        val imageUrl = page.imageUrl?.takeIf { it.isNotBlank() }
        if (imageUrl == null) {
            page.progress = 0
            page.status = Page.State.Error(IOException("URL da imagem ausente para página ${page.number}"))
            return
        }

        val filename = "%0${digitCount}d".format(Locale.ENGLISH, page.number)

        try {
            // Serialize directory listing under per-chapter mutex
            val imageFile = tmpDirMutex.withLock {
                tmpDir.listFiles()?.firstOrNull {
                    isDownloadedPageImage(it.name ?: return@firstOrNull false, filename)
                }
            }

            // If the image is already downloaded, do nothing. Otherwise copy from cache or download from network
            val file = when {
                imageFile != null -> imageFile
                chapterCache.isImageInCache(imageUrl) -> {
                    val cacheFile = chapterCache.getImageFile(imageUrl)
                    copyImageFromCache(imageUrl, cacheFile, tmpDir, filename, tmpDirMutex, page.number)
                        ?: run {
                            chapterCache.removeImageFromCache(imageUrl)
                            downloadImage(page, download.source, tmpDir, filename, tmpDirMutex)
                        }
                }
                else -> downloadImage(page, download.source, tmpDir, filename, tmpDirMutex)
            }

            // When the page is ready, set page path, progress (just in case) and status
            val resolvedFile = splitTallImageIfNeeded(page, file, tmpDir, tmpDirMutex, digitCount)

            page.uri = resolvedFile.uri
            page.progress = 100
            page.status = Page.State.Ready
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // Mark this page as error; chapter loop handles bounded retry and emits a single consolidated notification
            page.progress = 0
            page.status = Page.State.Error(e)
        }
    }

    /**
     * Downloads the image from network to a file in tmpDir.
     *
     * @param page the page to download.
     * @param source the source of the page.
     * @param tmpDir the temporary directory of the download.
     * @param filename the filename of the image.
     * @param tmpDirMutex per-chapter mutex serializing SAF/UniFile metadata operations.
     */
    private suspend fun downloadImage(
        page: Page,
        source: HttpSource,
        tmpDir: UniFile,
        filename: String,
        tmpDirMutex: Mutex,
    ): UniFile {
        page.status = Page.State.DownloadImage
        page.progress = 0
        val pageHost = page.imageUrl?.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT)
        return flow {
            val (file, existingOffset) = tmpDirMutex.withLock {
                val tmpFile = tmpDir.findFile("$filename.tmp")
                    ?: tmpDir.createFile("$filename.tmp")
                    ?: throw IOException("Falha ao criar arquivo temporário para página ${page.number}")
                tmpFile to tmpFile.length()
            }

            if (pageHost != null) {
                val cooldownUntil = hostCooldownUntilMs[pageHost]?.get() ?: 0L
                val waitMs = cooldownUntil - SystemClock.elapsedRealtime()
                if (waitMs > 0L) {
                    delay(waitMs.coerceAtMost(8_000L))
                }
            }

            val finalFile = try {
                source.getImage(page, existingOffset).use { response ->
                    if (pageHost != null && response.isSuccessful) {
                        hostBackoffAttempts.remove(pageHost)
                    }
                    val body: ResponseBody? = response.body
                    if (body == null) {
                        throw IOException("Resposta sem corpo para página ${page.number}")
                    }
                    val canResume = response.code == 206 &&
                        existingOffset > 0L &&
                        parsePageRange(response.header("Content-Range"), existingOffset) != null
                    body.source().saveTo(
                        // Only append when Content-Range continues exactly from existingOffset.
                        stream = file.openOutputStream(canResume),
                    )
                    val extension = getImageExtension(response, file)
                    val targetName = "$filename.$extension"
                    tmpDirMutex.withLock {
                        tmpDir.findFile(targetName)?.delete()
                        if (!file.renameTo(targetName)) {
                            throw IOException("Falha ao renomear página ${page.number}")
                        }
                        tmpDir.findFile(targetName) ?: file
                    }
                }
            } catch (e: HttpException) {
                if (e.code == 416) {
                    tmpDirMutex.withLock { file.delete() }
                }
                if (pageHost != null && (e.code == 429 || e.code == 503)) {
                    val attempts = hostBackoffAttempts.computeIfAbsent(pageHost) { AtomicInteger(0) }
                        .incrementAndGet()
                    val backoffMs = minOf(8_000L, 1_000L shl (attempts - 1).coerceAtMost(3))
                    hostCooldownUntilMs.computeIfAbsent(pageHost) { AtomicLong(0L) }
                        .updateAndGet { prev -> maxOf(prev, SystemClock.elapsedRealtime() + backoffMs) }
                }
                throw e
            }
            emit(finalFile)
        }
            // Retry up to 3 times on transient errors; honor adaptive per-host backoff on HTTP 429/503.
            .retryWhen { cause, attempt ->
                if (attempt < 3 && isTransientDownloadError(cause)) {
                    val waitMs = if (cause is HttpException && (cause.code == 429 || cause.code == 503)) {
                        minOf(8_000L, 1_000L shl attempt.toInt().coerceAtMost(3))
                    } else {
                        minOf(8_000L, 2_000L shl attempt.toInt().coerceAtMost(2))
                    }
                    delay(waitMs)
                    true
                } else {
                    false
                }
            }
            .first()
    }

    /**
     * Copies the image from cache to file in tmpDir.
     * Returns null when the cache file is missing/empty/unreadable so caller can fall back to network.
     */
    private suspend fun copyImageFromCache(
        imageUrl: String,
        cacheFile: File,
        tmpDir: UniFile,
        filename: String,
        tmpDirMutex: Mutex,
        pageNumber: Int,
    ): UniFile? {
        if (!cacheFile.isFile || cacheFile.length() == 0L) {
            return null
        }

        val extension = try {
            cacheFile.inputStream().use { input ->
                ImageUtil.findImageType(input)
            }
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "Failed to inspect cached image for page $pageNumber" }
            return null
        }

        val tmpFile = tmpDirMutex.withLock {
            tmpDir.findFile("$filename.tmp")?.delete()
            tmpDir.createFile("$filename.tmp")
                ?: throw IOException("Falha ao criar arquivo temporário para página $pageNumber")
        }

        try {
            cacheFile.inputStream().use { input ->
                tmpFile.openOutputStream().use { output ->
                    input.copyTo(output, bufferSize = 65_536)
                }
            }
        } catch (e: IOException) {
            logcat(LogPriority.WARN, e) { "Failed to read cached image for page $pageNumber" }
            tmpDirMutex.withLock { tmpFile.delete() }
            return null
        }

        val finalFile = if (extension != null) {
            val targetName = "$filename.${extension.extension}"
            tmpDirMutex.withLock {
                tmpDir.findFile(targetName)?.delete()
                if (!tmpFile.renameTo(targetName)) {
                    throw IOException("Falha ao renomear página $pageNumber")
                }
                tmpDir.findFile(targetName) ?: tmpFile
            }
        } else {
            tmpFile
        }

        chapterCache.removeImageFromCache(imageUrl)
        return finalFile
    }

    /**
     * Returns the extension of the downloaded image from the network response, or if it's null,
     * analyze the file. If everything fails, assume it's a jpg.
     *
     * @param response the network response of the image.
     * @param file the file where the image is already downloaded.
     */
    private fun getImageExtension(response: Response, file: UniFile): String {
        val mime = response.body.contentType()?.run { if (type == "image") "image/$subtype" else null }
        return ImageUtil.getExtensionFromMimeType(mime) { file.openInputStream() }
    }

    private suspend fun splitTallImageIfNeeded(
        page: Page,
        downloadedFile: UniFile,
        tmpDir: UniFile,
        tmpDirMutex: Mutex,
        digitCount: Int,
    ): UniFile {
        if (!downloadPreferences.splitTallImages.get()) return downloadedFile

        return try {
            val filenamePrefix = "%0${digitCount}d".format(Locale.ENGLISH, page.number)
            tmpDirMutex.withLock {
                // Prefer the already-resolved UniFile directly to avoid redundant SAF listFiles() IPC
                // (Android 16 ExternalStorageProvider can return empty/hidden cursors on queryChildDocuments).
                val imageFile = downloadedFile.takeIf { it.exists() }
                    ?: tmpDir.listFiles()?.firstOrNull { it.name.orEmpty().startsWith(filenamePrefix) }
                    ?: error(context.stringResource(MR.strings.download_notifier_split_page_not_found, page.number))

                // If the original page was previously split, then skip
                if (imageFile.name.orEmpty().startsWith("${filenamePrefix}__")) return@withLock imageFile

                ImageUtil.splitTallImage(tmpDir, imageFile, filenamePrefix)
                tmpDir.findFile("${filenamePrefix}__001.jpg")
                    ?: imageFile.takeIf { it.exists() }
                    ?: downloadedFile
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to split downloaded image" }
            downloadedFile
        }
    }

    /**
     * Checks if the download was successful.
     *
     * @param download the download to check.
     * @param tmpDir the directory where the download is currently stored.
     */
    private fun isDownloadSuccessful(
        download: Download,
        tmpDir: UniFile,
    ): Boolean {
        // Page list hasn't been initialized
        val downloadPageCount = download.pages?.size ?: return false

        // Ensure that all pages have been downloaded
        if (download.downloadedImages != downloadPageCount) {
            return false
        }

        // Ensure that the chapter folder has all the pages
        val files = tmpDir.listFiles().orEmpty()
        val downloadedImagesCount = files.count {
            val fileName = it.name.orEmpty()
            when {
                fileName in listOf(COMIC_INFO_FILE, NOMEDIA_FILE) -> false
                fileName.endsWith(".tmp") -> false
                // Only count the first split page and not the others
                fileName.contains("__") && !fileName.endsWith("__001.jpg") -> false
                else -> true
            }
        }
        if (downloadedImagesCount == downloadPageCount) {
            return true
        }
        // Fallback when SAF queryChildDocuments returns an empty/hidden cursor on Android 16:
        // verify every downloaded page URI directly.
        if (files.isEmpty() && downloadPageCount > 0) {
            return download.pages.orEmpty().all { p ->
                p.uri?.let { UniFile.fromUri(context, it)?.exists() == true } == true
            }
        }
        return false
    }

    /**
     * Checks if the file name matches a downloaded page image.
     *
     * @param fileName Name of the file to check
     * @param pagePrefix Expected page prefix (e.g., "001")
     */
    private fun isDownloadedPageImage(fileName: String, pagePrefix: String): Boolean =
        !fileName.endsWith(".tmp") && (
            fileName.startsWith("$pagePrefix.") ||
                fileName.startsWith("${pagePrefix}__001.")
            )

    /**
     * Archive the chapter pages as a CBZ.
     *
     * @return true if the archive was created.
     */
    private fun archiveChapter(
        mangaDir: UniFile,
        dirname: String,
        tmpDir: UniFile,
    ): Boolean {
        val zip = mangaDir.createFile("$dirname.cbz$TMP_DIR_SUFFIX")
        if (zip == null) {
            logcat(LogPriority.ERROR) { "Failed to create temporary archive for $dirname" }
            return false
        }
        ZipWriter(context, zip).use { writer ->
            tmpDir.listFiles()?.forEach { file ->
                writer.write(file)
            }
        }
        return if (zip.renameTo("$dirname.cbz")) {
            tmpDir.delete()
            true
        } else {
            logcat(LogPriority.ERROR) { "Failed to rename temporary archive for $dirname" }
            zip.delete()
            false
        }
    }

    /**
     * Creates a ComicInfo.xml file inside the given directory.
     */
    private suspend fun createComicInfoFile(
        dir: UniFile,
        manga: Manga,
        chapter: Chapter,
        source: HttpSource,
        tmpDirMutex: Mutex,
    ) {
        val categories = getCategories.await(manga.id).map { it.name.trim() }.takeUnless { it.isEmpty() }
        val urls = getTracks.await(manga.id)
            .mapNotNull { track ->
                track.remoteUrl.takeUnless { url -> url.isBlank() }?.trim()
            }
            .plus(source.getChapterUrl(chapter.toSChapter()).trim())
            .distinct()

        val comicInfo = getComicInfo(
            manga,
            chapter,
            urls,
            categories,
            source.name,
        )
        val comicInfoString = xml.encodeToString(ComicInfo.serializer(), comicInfo)

        tmpDirMutex.withLock {
            // Remove the old file
            dir.findFile(COMIC_INFO_FILE)?.delete()
            val comicInfoFile = dir.createFile(COMIC_INFO_FILE)
                ?: throw IOException("Falha ao criar ComicInfo.xml")
            comicInfoFile.openOutputStream().use {
                it.write(comicInfoString.toByteArray())
            }
        }
    }

    /**
     * Returns true if all the queued downloads are in DOWNLOADED or ERROR state.
     */
    private fun areAllDownloadsFinished(): Boolean {
        return queueState.value.none { it.status.value <= Download.State.DOWNLOADING.value }
    }

    private fun addAllToQueue(downloads: List<Download>) {
        _queueState.update { queue ->
            // Callers filter off the queue's thread, so a chapter may have been queued in the meantime
            val queuedChapterIds = queue.mapTo(HashSet()) { it.chapter.id }
            val toAdd = downloads.filter { it.chapter.id !in queuedChapterIds }
            toAdd.forEach { download ->
                download.status = Download.State.QUEUE
            }
            store.addAll(toAdd)
            queue + toAdd
        }
    }

    private fun removeFromQueue(download: Download) {
        _queueState.update {
            store.remove(download)
            if (download.status == Download.State.DOWNLOADING || download.status == Download.State.QUEUE) {
                download.status = Download.State.NOT_DOWNLOADED
            }
            it - download
        }
    }

    private inline fun removeFromQueueIf(predicate: (Download) -> Boolean) {
        _queueState.update { queue ->
            val downloads = queue.filter { predicate(it) }
            store.removeAll(downloads)
            downloads.forEach { download ->
                if (download.status == Download.State.DOWNLOADING || download.status == Download.State.QUEUE) {
                    download.status = Download.State.NOT_DOWNLOADED
                }
            }
            queue - downloads
        }
    }

    fun removeFromQueue(chapters: List<Chapter>) {
        val chapterIds = chapters.map { it.id }
        removeFromQueueIf { it.chapter.id in chapterIds }
    }

    fun removeFromQueue(manga: Manga) {
        removeFromQueueIf { it.manga.id == manga.id }
    }

    private fun internalClearQueue() {
        _queueState.update {
            it.forEach { download ->
                if (download.status == Download.State.DOWNLOADING || download.status == Download.State.QUEUE) {
                    download.status = Download.State.NOT_DOWNLOADED
                }
            }
            store.clear()
            emptyList()
        }
    }

    fun updateQueue(downloads: List<Download>) {
        val deduped = deduplicateQueuePreserveOrder(downloads)
        if (deduped.isEmpty()) {
            clearQueue()
            stop()
            return
        }

        if (!isRunning) {
            internalClearQueue()
            addAllToQueue(deduped)
            return
        }

        _queueState.update { currentQueue ->
            val dedupedIds = deduped.mapTo(HashSet()) { it.chapter.id }
            currentQueue.forEach { download ->
                if (
                    download.chapter.id !in dedupedIds &&
                    (download.status == Download.State.DOWNLOADING || download.status == Download.State.QUEUE)
                ) {
                    download.status = Download.State.NOT_DOWNLOADED
                }
            }
            deduped.forEach { download ->
                if (download.status == Download.State.NOT_DOWNLOADED) {
                    download.status = Download.State.QUEUE
                }
            }
            store.clear()
            store.addAll(deduped)
            deduped
        }
    }

    companion object {
        const val TMP_DIR_SUFFIX = "_tmp"
        const val WARNING_NOTIF_TIMEOUT_MS = 30_000L
        const val CHAPTERS_PER_SOURCE_QUEUE_WARNING_THRESHOLD = 15
        private const val DOWNLOADS_QUEUED_WARNING_THRESHOLD = 30

        /** Age after which a leftover temporary download is considered stale. */
        private const val STALE_TEMP_AGE_MS = 60 * 60 * 1000L
    }
}

// Arbitrary minimum required space to start a download: 200 MB
private const val MIN_DISK_SPACE = 200L * 1024 * 1024
