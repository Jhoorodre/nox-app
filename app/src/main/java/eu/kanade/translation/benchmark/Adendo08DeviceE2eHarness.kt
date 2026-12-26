package eu.kanade.translation.benchmark

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.extension.novel.translation.NovelBatchQueueItem
import eu.kanade.tachiyomi.extension.novel.translation.NovelBatchQueueStatus
import eu.kanade.tachiyomi.extension.novel.translation.NovelTranslator
import eu.kanade.tachiyomi.source.AndroidSourceManager
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.translation.AutoTranslateDecisionReason
import eu.kanade.translation.AutoTranslateDownloadPolicy
import eu.kanade.translation.TranslationManager
import eu.kanade.translation.TranslationRequestOrigin
import eu.kanade.translation.data.TranslationProvider
import eu.kanade.translation.model.Translation
import eu.kanade.translation.recognizer.OcrEngineType
import eu.kanade.translation.translator.TextTranslators
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.translation.TranslationPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Debug-only Adendo 08 real device verification harness traversing real production components:
 * Loopback HTTP Server -> HttpSource -> DownloadManager -> AutoTranslateDownloadPolicy ->
 * TranslationManager -> ChapterTranslator -> TranslationProvider -> deleteTranslationsBatch.
 */
object Adendo08DeviceE2eHarness {

    private const val SOURCE_ID_EN = 918273645011L
    private const val MANGA_URL_AUTO = "/ad8/en/auto-matrix"
    private const val MANGA_TITLE_AUTO = "__nox_ad8_auto__"
    private const val MANGA_URL_BATCH10 = "/ad8/en/batch10"
    private const val MANGA_TITLE_BATCH10 = "__nox_ad8_batch10__"
    private const val NOVEL_TEST_CH_ID = 990808001L
    private const val NOVEL_TEST_MANGA_ID = 990808000L

    private class ControlledEnSource(
        override val id: Long,
        override val lang: String,
        override val name: String,
        override val baseUrl: String,
        private val chapterPagesMap: Map<String, List<String>>,
    ) : HttpSource() {
        override val supportsLatest: Boolean = false
        override val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        override suspend fun getPopularManga(page: Int): MangasPage = MangasPage(emptyList(), false)
        override suspend fun getLatestUpdates(page: Int): MangasPage = MangasPage(emptyList(), false)
        override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
            MangasPage(emptyList(), false)

        override suspend fun getPageList(chapter: SChapter): List<Page> {
            val urls = chapterPagesMap[chapter.url].orEmpty()
            return urls.mapIndexed { idx, imgUrl -> Page(index = idx, url = imgUrl, imageUrl = imgUrl) }
        }

        override fun imageRequest(page: Page): Request = Request.Builder().url(page.imageUrl!!).build()
    }

    private class LoopbackHttpServer(private val routes: Map<String, ByteArray>) {
        private val running = AtomicBoolean(true)
        private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = serverSocket.localPort
        val hitPaths = mutableListOf<String>()

        private val acceptThread = Thread({
            while (running.get()) {
                val sock: Socket = try {
                    serverSocket.accept()
                } catch (_: Throwable) {
                    break
                }
                Thread({
                    sock.use { client ->
                        runCatching {
                            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                            val reqLine = reader.readLine() ?: return@use
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                            }
                            val path = reqLine.split(' ').getOrNull(1)?.substringBefore('?') ?: "/"
                            synchronized(hitPaths) { hitPaths += path }
                            val payload = routes[path]
                            val out = client.getOutputStream()
                            if (payload != null) {
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\n" +
                                        "Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n").toByteArray(),
                                )
                                out.write(payload)
                            } else {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 9\r\nConnection: close\r\n\r\nNot Found".toByteArray())
                            }
                            out.flush()
                        }
                    }
                }, "nox-ad8-http").apply { isDaemon = true }.start()
            }
        }, "nox-ad8-accept").apply { isDaemon = true }

        fun start() = acceptThread.start()
        fun stop() {
            running.set(false)
            runCatching { serverSocket.close() }
        }
    }

    suspend fun runPhase(context: Context, phase: String, outDirPath: String?): File = withContext(Dispatchers.IO) {
        val outDir = (if (!outDirPath.isNullOrBlank()) File(outDirPath) else File(context.getExternalFilesDir(null), "adendo08-results")).apply {
            mkdirs()
        }
        val sourceManager = Injekt.get<SourceManager>() as AndroidSourceManager
        val downloadManager = Injekt.get<DownloadManager>()
        val downloadProvider = Injekt.get<DownloadProvider>()
        val translationManager = Injekt.get<TranslationManager>()
        val translationProvider = Injekt.get<TranslationProvider>()
        val storageManager = Injekt.get<StorageManager>()
        val prefs = Injekt.get<TranslationPreferences>()
        val mangaRepo = Injekt.get<MangaRepository>()
        val chapterRepo = Injekt.get<ChapterRepository>()

        val enPage1 = renderComicPageBytes("HOLD ON! WE HAVE NO TIME LEFT!", "CHECK THE NORTHERN GATE!")
        val enPage2 = renderComicPageBytes("WAIT FOR ME! MOVE BEFORE DAWN!", "THE ENEMY IS ALREADY HERE!")
        val routes = mapOf("/en/p1.png" to enPage1, "/en/p2.png" to enPage2)
        val server = LoopbackHttpServer(routes).apply { start() }
        val baseUrl = "http://127.0.0.1:${server.port}"

        val chUrlMap = mutableMapOf<String, List<String>>()
        for (i in 0..20) {
            chUrlMap["/ad8/en/ch/$i"] = listOf("$baseUrl/en/p1.png", "$baseUrl/en/p2.png")
            chUrlMap["/ad8/en/batch/$i"] = listOf("$baseUrl/en/p1.png")
        }
        val sourceEn = ControlledEnSource(SOURCE_ID_EN, "en", "Nox Adendo08 EN", baseUrl, chUrlMap)

        val result = JSONObject()
            .put("phase", phase)
            .put("timestampMs", System.currentTimeMillis())

        suspend fun ensureManga(url: String, title: String, favorite: Boolean = false): Manga {
            val existing = mangaRepo.getMangaByUrlAndSourceId(url, SOURCE_ID_EN)
            if (existing != null) return existing
            return mangaRepo.insertNetworkManga(
                listOf(
                    Manga.create().copy(
                        source = SOURCE_ID_EN,
                        url = url,
                        title = title,
                        favorite = favorite,
                        initialized = true,
                    ),
                ),
            ).first()
        }

        suspend fun ensureChapter(manga: Manga, url: String, name: String, number: Double): Chapter {
            val existing = chapterRepo.getChapterByUrlAndMangaId(url, manga.id)
            if (existing != null) return existing
            return chapterRepo.addAll(
                listOf(
                    Chapter.create().copy(
                        mangaId = manga.id,
                        url = url,
                        name = name,
                        chapterNumber = number,
                        sourceOrder = number.toLong(),
                    ),
                ),
            ).first()
        }

        suspend fun waitDownloaded(manga: Manga, ch: Chapter, timeoutMs: Long = 35_000L): Boolean {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val dir = downloadProvider.findChapterDir(ch.name, ch.scanlator, ch.url, manga.title, sourceEn)
                val q = downloadManager.getQueuedDownloadOrNull(ch.id)?.status
                if (dir?.exists() == true && (q == null || q == Download.State.DOWNLOADED)) return true
                delay(250)
            }
            return false
        }

        suspend fun waitTranslationResult(manga: Manga, ch: Chapter, timeoutMs: Long = 90_000L): JSONObject {
            val deadline = System.currentTimeMillis() + timeoutMs
            var lastErr: String? = null
            var state = Translation.State.NOT_TRANSLATED
            while (System.currentTimeMillis() < deadline) {
                state = translationManager.getChapterTranslationStatus(ch.id, ch.name, ch.scanlator, manga.title, SOURCE_ID_EN)
                val q = translationManager.getQueuedTranslationOrNull(ch.id)
                if (state == Translation.State.TRANSLATED && !translationManager.isRunning) break
                if (q?.status == Translation.State.ERROR) {
                    lastErr = q.progress.detailMessage ?: "ERROR"
                    break
                }
                delay(400)
            }
            val tf = translationProvider.findTranslationFile(ch.name, ch.scanlator, manga.title, sourceEn)
            val blocks = countTranslationBlocks(tf?.takeIf { it.exists() }?.openInputStream()?.bufferedReader()?.use { it.readText() }.orEmpty())
            return JSONObject()
                .put("state", state.name)
                .put("fileExists", tf?.exists() == true)
                .put("sizeBytes", tf?.length() ?: 0L)
                .put("blocksCount", blocks)
                .put("queueError", lastErr ?: JSONObject.NULL)
        }

        fun hashOriginal(manga: Manga, ch: Chapter): JSONObject {
            val uFile = downloadProvider.findChapterDir(ch.name, ch.scanlator, ch.url, manga.title, sourceEn)
            val rawPath = uFile?.filePath ?: uFile?.uri?.toString()
            val md = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val entries = JSONArray()
            if (uFile != null && uFile.exists()) {
                if (uFile.isFile) {
                    val bytes = uFile.openInputStream()?.use { it.readBytes() } ?: ByteArray(0)
                    md.update(bytes)
                    totalBytes = bytes.size.toLong()
                    entries.put(uFile.name ?: ch.name)
                } else if (uFile.isDirectory) {
                    uFile.listFiles().orEmpty()
                        .filter { it.isFile && it.name?.endsWith(".nox_orig") != true }
                        .sortedBy { it.name.orEmpty() }
                        .forEach { child ->
                            val nm = child.name.orEmpty()
                            md.update(nm.toByteArray())
                            val bytes = child.openInputStream()?.use { it.readBytes() } ?: ByteArray(0)
                            md.update(bytes)
                            totalBytes += bytes.size
                            entries.put(nm)
                        }
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            return JSONObject()
                .put("exists", uFile?.exists() == true && totalBytes > 0L)
                .put("path", rawPath ?: JSONObject.NULL)
                .put("totalBytes", totalBytes)
                .put("sha256", hex)
                .put("entries", entries)
        }

        fun countPersistedQueue(): Int {
            val qFile = File(context.filesDir, "translation_queue.json")
            if (!qFile.isFile) return 0
            return runCatching { JSONArray(qFile.readText()).length() }.getOrDefault(0)
        }

        fun persistedQueueStatuses(): JSONArray {
            val out = JSONArray()
            val qFile = File(context.filesDir, "translation_queue.json")
            if (!qFile.isFile) return out
            runCatching {
                val arr = JSONArray(qFile.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.put(JSONObject().put("ch", o.optString("chapterName")).put("state", o.optString("state")).put("origin", o.optString("origin")))
                }
            }
            return out
        }

        fun countNovelPendingAuto(): Int {
            return NovelTranslator.batchQueue.items.value.count {
                it.automatic && (it.status == NovelBatchQueueStatus.PENDING || it.status == NovelBatchQueueStatus.RUNNING)
            }
        }

        fun writeFallbackValidJson(manga: Manga, ch: Chapter, sourceText: String, ptText: String): Boolean {
            val root = storageManager.getTranslationsDirectory() ?: return false
            val sDir = root.createDirectory(translationProvider.getSourceDirName(sourceEn)) ?: return false
            val mDir = sDir.createDirectory(translationProvider.getMangaDirName(manga.title)) ?: return false
            val fname = translationProvider.getTranslationFileName(ch.name, ch.scanlator)
            val existing = mDir.findFile(fname)
            val target = existing ?: mDir.createFile(fname) ?: return false
            val payload = JSONObject().put(
                "001.png",
                JSONObject()
                    .put("imgWidth", 960)
                    .put("imgHeight", 1360)
                    .put(
                        "blocks",
                        JSONArray().put(
                            JSONObject()
                                .put("text", sourceText)
                                .put("translation", ptText)
                                .put("width", 400.0)
                                .put("height", 120.0)
                                .put("x", 280.0)
                                .put("y", 180.0),
                        ),
                    ),
            ).toString()
            return target.openOutputStream()?.bufferedWriter()?.use { it.write(payload); true } ?: false
        }

        try {
            sourceManager.registerTemporaryDebugSource(sourceEn)

            when (phase) {
                "t01_off" -> {
                    val autoDl = prefs.autoTranslateAfterDownload().get()
                    val liveOn = prefs.liveTranslateOnline().get()
                    val autoNov = prefs.autoTranslateNovels().get()
                    val manga = ensureManga(MANGA_URL_AUTO, MANGA_TITLE_AUTO)
                    val chOnline = ensureChapter(manga, "/ad8/en/ch/0", "Chapter 0 Online", 0.0)
                    val ch1 = ensureChapter(manga, "/ad8/en/ch/1", "Chapter 1", 1.0)
                    prefs.autoTranslateSourceRule(SOURCE_ID_EN).set(AutoTranslateDownloadPolicy.RULE_GLOBAL)
                    prefs.autoTranslateMangaRule(manga.id).set(AutoTranslateDownloadPolicy.RULE_GLOBAL)
                    prefs.autoTranslateManga(manga.id).set(false)
                    prefs.translateFromLanguage().set("ENGLISH")
                    prefs.translateToLanguage().set("PORTUGUESE")

                    val policy = AutoTranslateDownloadPolicy.evaluateForDevice(
                        context = context,
                        preferences = prefs,
                        origin = TranslationRequestOrigin.DOWNLOAD_COMPLETION,
                        sourceLangRaw = "en",
                        sourceId = SOURCE_ID_EN,
                        mangaId = manga.id,
                        chapterName = ch1.name,
                    )
                    // Also check legacy per-manga/source override MUST stay blocked when global OFF!
                    val overrideBlocked = AutoTranslateDownloadPolicy.evaluate(
                        origin = TranslationRequestOrigin.DOWNLOAD_COMPLETION,
                        sourceLangRaw = "en",
                        targetLangRaw = "PORTUGUESE",
                        globalEnabled = false,
                        allowedSourceLanguages = setOf("en"),
                        perSourceRule = AutoTranslateDownloadPolicy.RULE_ALWAYS,
                        perMangaRule = AutoTranslateDownloadPolicy.RULE_ALWAYS,
                        legacyPerMangaEnabled = true,
                        onlyWifi = false,
                        onlyCharging = false,
                        isWifiConnected = true,
                        isCharging = true,
                    )

                    downloadManager.downloadChapters(manga, listOf(ch1), autoStart = true)
                    val dlOk = waitDownloaded(manga, ch1)
                    delay(3000)
                    val tf = translationProvider.findTranslationFile(ch1.name, ch1.scanlator, manga.title, sourceEn)
                    val qNow = translationManager.queueState.value.size
                    val persistedQ = countPersistedQueue()

                    // Verify real online chapter (HttpPageLoader -> LiveReaderTranslator.kt:117) does NOT trigger live translation while OFF
                    val liveDir = eu.kanade.translation.live.LiveTranslationCache.rootDir(context)
                    val liveFilesBefore = liveDir.listFiles()?.count { it.name.startsWith("ch_${chOnline.id}-") } ?: 0
                    withContext(Dispatchers.Main) {
                        val rIntent = ReaderActivity.newIntent(context, manga.id, chOnline.id).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(rIntent)
                    }
                    delay(2500)
                    val liveFilesAfterOnline = liveDir.listFiles()?.count { it.name.startsWith("ch_${chOnline.id}-") } ?: 0
                    val tfAfterReader = translationProvider.findTranslationFile(ch1.name, ch1.scanlator, manga.title, sourceEn)

                    val pass = !autoDl && !liveOn && !autoNov &&
                        policy.reason == AutoTranslateDecisionReason.GLOBAL_DISABLED &&
                        !policy.shouldTranslate &&
                        overrideBlocked.reason == AutoTranslateDecisionReason.GLOBAL_DISABLED &&
                        dlOk && (tf == null || !tf.exists()) &&
                        (tfAfterReader == null || !tfAfterReader.exists()) &&
                        liveFilesBefore == 0 && liveFilesAfterOnline == 0 &&
                        qNow == 0 && persistedQ == 0

                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("autoTranslateAfterDownload", autoDl)
                        .put("liveTranslateOnline", liveOn)
                        .put("autoTranslateNovels", autoNov)
                        .put("policyReason", policy.reason.name)
                        .put("overrideBlockedReason", overrideBlocked.reason.name)
                        .put("downloadOk", dlOk)
                        .put("translationFileExists", tf?.exists() == true)
                        .put("translationFileExistsAfterReader", tfAfterReader?.exists() == true)
                        .put("liveCacheEntriesBeforeOnline", liveFilesBefore)
                        .put("liveCacheEntriesAfterOnline", liveFilesAfterOnline)
                        .put("onlineChapterId", chOnline.id)
                        .put("queueNow", qNow)
                        .put("persistedQueue", persistedQ)
                }

                "t02_on_then_off" -> {
                    val manga = ensureManga(MANGA_URL_AUTO, MANGA_TITLE_AUTO)
                    val ch2 = ensureChapter(manga, "/ad8/en/ch/2", "Chapter 2", 2.0)
                    val ch3 = ensureChapter(manga, "/ad8/en/ch/3", "Chapter 3", 3.0)
                    prefs.autoTranslateOnlyWifi().set(false)
                    prefs.autoTranslateOnlyCharging().set(false)
                    prefs.ocrEngine().set(OcrEngineType.AUTO_SMART.preferenceValue)
                    prefs.translationEngine().set(TextTranslators.MLKIT.ordinal)
                    prefs.translateFromLanguage().set("ENGLISH")
                    prefs.translateToLanguage().set("PORTUGUESE")
                    prefs.autoTranslateSourceLanguages().set(setOf("en", "ja", "ko", "zh"))

                    prefs.autoTranslateAfterDownload().set(true)
                    downloadManager.downloadChapters(manga, listOf(ch2), autoStart = true)
                    val dl2 = waitDownloaded(manga, ch2)
                    val tr2 = waitTranslationResult(manga, ch2, 95_000L)

                    // Turn OFF exactly like SettingsMangaTranslationScreen switch
                    prefs.autoTranslateAfterDownload().set(false)
                    val cancelledOnToggle = translationManager.cancelPendingAutomaticTranslations()
                    delay(1000)

                    downloadManager.downloadChapters(manga, listOf(ch3), autoStart = true)
                    val dl3 = waitDownloaded(manga, ch3)
                    delay(3000)
                    val tf3 = translationProvider.findTranslationFile(ch3.name, ch3.scanlator, manga.title, sourceEn)
                    val qNow = translationManager.queueState.value.size

                    val pass = dl2 && tr2.optBoolean("fileExists") && tr2.optInt("blocksCount") > 0 &&
                        dl3 && (tf3 == null || !tf3.exists()) && qNow == 0
                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("ch2DownloadOk", dl2)
                        .put("ch2Translation", tr2)
                        .put("cancelledOnToggleOff", cancelledOnToggle)
                        .put("ch3DownloadOk", dl3)
                        .put("ch3TranslationFileExists", tf3?.exists() == true)
                        .put("queueNowAfterCh3", qNow)
                }

                "t02_after_restart" -> {
                    val autoDl = prefs.autoTranslateAfterDownload().get()
                    val manga = ensureManga(MANGA_URL_AUTO, MANGA_TITLE_AUTO)
                    val ch4 = ensureChapter(manga, "/ad8/en/ch/4", "Chapter 4", 4.0)
                    downloadManager.downloadChapters(manga, listOf(ch4), autoStart = true)
                    val dl4 = waitDownloaded(manga, ch4)
                    delay(3000)
                    val tf4 = translationProvider.findTranslationFile(ch4.name, ch4.scanlator, manga.title, sourceEn)
                    val pass = !autoDl && dl4 && (tf4 == null || !tf4.exists()) && translationManager.queueState.value.isEmpty()
                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("autoTranslateAfterDownload", autoDl)
                        .put("ch4DownloadOk", dl4)
                        .put("ch4TranslationFileExists", tf4?.exists() == true)
                        .put("queueNow", translationManager.queueState.value.size)
                }

                "t03_matrix" -> {
                    val manga = ensureManga(MANGA_URL_AUTO, MANGA_TITLE_AUTO)
                    val combos = listOf(
                        Triple(false, false, 5),
                        Triple(true, false, 6),
                        Triple(false, true, 7),
                        Triple(true, true, 8),
                    )
                    val arr = JSONArray()
                    var allOk = true
                    for ((live, dlAuto, num) in combos) {
                        prefs.liveTranslateOnline().set(live)
                        prefs.autoTranslateAfterDownload().set(dlAuto)
                        if (!dlAuto) translationManager.cancelPendingAutomaticTranslations()
                        val ch = ensureChapter(manga, "/ad8/en/ch/$num", "Chapter $num", num.toDouble())
                        downloadManager.downloadChapters(manga, listOf(ch), autoStart = true)
                        val dlOk = waitDownloaded(manga, ch)
                        val row = JSONObject()
                            .put("liveOnline", live)
                            .put("autoAfterDownload", dlAuto)
                            .put("chapter", ch.name)
                            .put("downloadOk", dlOk)
                            .put("livePrefObserved", prefs.liveTranslateOnline().get())
                        val ok: Boolean
                        if (!dlAuto) {
                            delay(2500)
                            val tf = translationProvider.findTranslationFile(ch.name, ch.scanlator, manga.title, sourceEn)
                            val qEmpty = translationManager.queueState.value.none { it.chapter.id == ch.id }
                            row.put("translationFileExists", tf?.exists() == true).put("queueHasChapter", !qEmpty)
                            ok = dlOk && (tf == null || !tf.exists()) && qEmpty && (prefs.liveTranslateOnline().get() == live)
                        } else {
                            val tr = waitTranslationResult(manga, ch, 90_000L)
                            row.put("translation", tr)
                            ok = dlOk && tr.optBoolean("fileExists") && tr.optInt("blocksCount") > 0 && (prefs.liveTranslateOnline().get() == live)
                        }
                        row.put("ok", ok)
                        if (!ok) allOk = false
                        arr.put(row)
                    }
                    // Reset back to default OFF
                    prefs.liveTranslateOnline().set(false)
                    prefs.autoTranslateAfterDownload().set(false)
                    translationManager.cancelPendingAutomaticTranslations()
                    result.put("status", if (allOk) "APROVADO" else "REPROVADO").put("matrix", arr)
                }

                "t04_cancel_midqueue" -> {
                    val manga = ensureManga(MANGA_URL_AUTO, MANGA_TITLE_AUTO)
                    val ch9 = ensureChapter(manga, "/ad8/en/ch/9", "Chapter 9", 9.0)
                    val ch10 = ensureChapter(manga, "/ad8/en/ch/10", "Chapter 10", 10.0)
                    val ch11 = ensureChapter(manga, "/ad8/en/ch/11", "Chapter 11", 11.0)
                    downloadManager.downloadChapters(manga, listOf(ch9, ch10, ch11), autoStart = true)
                    val d9 = waitDownloaded(manga, ch9)
                    val d10 = waitDownloaded(manga, ch10)
                    val d11 = waitDownloaded(manga, ch11)

                    // Enqueue 3 automatic translation jobs, then immediately disable like UI toggle
                    prefs.autoTranslateAfterDownload().set(true)
                    translationManager.translateChapters(manga, listOf(ch9, ch10, ch11), TranslationRequestOrigin.DOWNLOAD_COMPLETION)
                    delay(120)
                    val beforeCancel = translationManager.queueState.value.size
                    prefs.autoTranslateAfterDownload().set(false)
                    val removedManga = translationManager.cancelPendingAutomaticTranslations()
                    delay(800)
                    val afterCancel = translationManager.queueState.value.size
                    val persistedAfterCancel = countPersistedQueue()

                    // Novel batch queue auto-cancel check
                    prefs.autoTranslateNovels().set(true)
                    NovelTranslator.batchQueue.enqueue(
                        NovelBatchQueueItem(
                            chapterId = NOVEL_TEST_CH_ID,
                            mangaId = NOVEL_TEST_MANGA_ID,
                            chapterName = "Chapter 1",
                            seriesTitle = "__nox_ad8_novel__",
                            targetLang = "pt",
                            engineName = "GOOGLE",
                            automatic = true,
                        ),
                    )
                    val novelBefore = countNovelPendingAuto()
                    prefs.autoTranslateNovels().set(false)
                    val novelCancelled = NovelTranslator.cancelPendingAutomaticTranslations(context)
                    val novelAfter = countNovelPendingAuto()

                    val pass = d9 && d10 && d11 && beforeCancel > 0 && removedManga > 0 &&
                        afterCancel == 0 && novelBefore == 1 && novelCancelled == 1 && novelAfter == 0
                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("mangaBeforeCancel", beforeCancel)
                        .put("mangaRemovedCount", removedManga)
                        .put("mangaAfterCancel", afterCancel)
                        .put("mangaPersistedQueueAfterCancel", persistedAfterCancel)
                        .put("novelBeforeCancel", novelBefore)
                        .put("novelCancelledCount", novelCancelled)
                        .put("novelAfterCancel", novelAfter)
                }

                "t04_after_restart" -> {
                    val restored = translationManager.ensureQueueRestored()
                    val qNow = translationManager.queueState.value.size
                    val persisted = countPersistedQueue()
                    val novelPending = countNovelPendingAuto()
                    val autoDl = prefs.autoTranslateAfterDownload().get()
                    val autoNov = prefs.autoTranslateNovels().get()
                    val pass = !autoDl && !autoNov && restored == 0 && qNow == 0 && novelPending == 0
                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("autoTranslateAfterDownload", autoDl)
                        .put("autoTranslateNovels", autoNov)
                        .put("restoredCount", restored)
                        .put("queueNow", qNow)
                        .put("persistedQueue", persisted)
                        .put("persistedQueueDetails", persistedQueueStatuses())
                        .put("novelPendingAuto", novelPending)
                }

                "t05_seed10" -> {
                    prefs.autoTranslateAfterDownload().set(false)
                    prefs.liveTranslateOnline().set(false)
                    val manga = ensureManga(MANGA_URL_BATCH10, MANGA_TITLE_BATCH10, favorite = false)
                    val chapters = (1..10).map { i ->
                        ensureChapter(manga, "/ad8/en/batch/$i", "Chapter $i", i.toDouble())
                    }
                    downloadManager.downloadChapters(manga, chapters, autoStart = true)
                    var allDl = true
                    for (ch in chapters) {
                        if (!waitDownloaded(manga, ch, 45_000L)) allDl = false
                    }
                    // Translate Chapter 1 via REAL manual OCR+MLKit pipeline (even with auto OFF!)
                    translationManager.translateChapters(manga, listOf(chapters.first()), TranslationRequestOrigin.USER_ACTION)
                    val ch1Tr = waitTranslationResult(manga, chapters.first(), 95_000L)
                    // Seed real schema-valid translation files for Chapters 2..10
                    val seeded = JSONArray()
                    for (ch in chapters.drop(1)) {
                        val ok = writeFallbackValidJson(
                            manga,
                            ch,
                            "HOLD ON! WE HAVE NO TIME LEFT! (${ch.name})",
                            "ESPERE! NAO TEMOS MAIS TEMPO! (${ch.name})",
                        )
                        seeded.put(JSONObject().put("chapter", ch.name).put("ok", ok))
                    }
                    val origHashes = JSONObject()
                    var transCount = 0
                    for (ch in chapters) {
                        origHashes.put(ch.name, hashOriginal(manga, ch))
                        if (translationProvider.findTranslationFile(ch.name, ch.scanlator, manga.title, sourceEn)?.exists() == true) {
                            transCount++
                        }
                    }
                    File(outDir, "ad8_t05_originals_before.json").writeText(origHashes.toString(2))
                    val pass = allDl && transCount == 10
                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("mangaId", manga.id)
                        .put("chapter1Id", chapters.first().id)
                        .put("allDownloaded", allDl)
                        .put("ch1RealManualTranslation", ch1Tr)
                        .put("translatedCountBefore", transCount)
                        .put("originalsBeforeFile", "ad8_t05_originals_before.json")
                }

                "t05_del3_and_verify" -> {
                    val manga = ensureManga(MANGA_URL_BATCH10, MANGA_TITLE_BATCH10)
                    val chapters = (1..10).map { i -> ensureChapter(manga, "/ad8/en/batch/$i", "Chapter $i", i.toDouble()) }
                    val before = JSONObject(File(outDir, "ad8_t05_originals_before.json").readText())
                    val delRes = translationManager.deleteTranslationsBatch(chapters.take(3), manga, sourceEn)
                    var remaining = 0
                    var hashesIdentical = true
                    val diffs = JSONArray()
                    for (ch in chapters) {
                        val now = hashOriginal(manga, ch)
                        val prev = before.getJSONObject(ch.name)
                        if (!now.optBoolean("exists") || now.optString("sha256") != prev.optString("sha256")) {
                            hashesIdentical = false
                            diffs.put(ch.name)
                        }
                        if (translationProvider.findTranslationFile(ch.name, ch.scanlator, manga.title, sourceEn)?.exists() == true) {
                            remaining++
                        }
                    }
                    val pass = delRes.deletedCount == 3 && delRes.failedChapterNames.isEmpty() && remaining == 7 && hashesIdentical
                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("deletedCount", delRes.deletedCount)
                        .put("failedChapterNames", JSONArray(delRes.failedChapterNames))
                        .put("freedBytes", delRes.freedBytes)
                        .put("remainingTranslations", remaining)
                        .put("all10OriginalsSha256Identical", hashesIdentical)
                        .put("hashDiffs", diffs)
                }

                "t05_verify_state" -> {
                    val manga = ensureManga(MANGA_URL_BATCH10, MANGA_TITLE_BATCH10)
                    val chapters = (1..10).map { i -> ensureChapter(manga, "/ad8/en/batch/$i", "Chapter $i", i.toDouble()) }
                    val before = JSONObject(File(outDir, "ad8_t05_originals_before.json").readText())
                    var remaining = 0
                    var hashesIdentical = true
                    val diffs = JSONArray()
                    for (ch in chapters) {
                        val now = hashOriginal(manga, ch)
                        val prev = before.getJSONObject(ch.name)
                        if (!now.optBoolean("exists") || now.optString("sha256") != prev.optString("sha256")) {
                            hashesIdentical = false
                            diffs.put(ch.name)
                        }
                        if (translationProvider.findTranslationFile(ch.name, ch.scanlator, manga.title, sourceEn)?.exists() == true) {
                            remaining++
                        }
                    }
                    result
                        .put("status", if (hashesIdentical) "APROVADO" else "REPROVADO")
                        .put("mangaId", manga.id)
                        .put("remainingTranslations", remaining)
                        .put("all10OriginalsSha256Identical", hashesIdentical)
                        .put("hashDiffs", diffs)
                }

                "t05_del_rest_and_manual" -> {
                    val manga = ensureManga(MANGA_URL_BATCH10, MANGA_TITLE_BATCH10)
                    val chapters = (1..10).map { i -> ensureChapter(manga, "/ad8/en/batch/$i", "Chapter $i", i.toDouble()) }
                    val before = JSONObject(File(outDir, "ad8_t05_originals_before.json").readText())
                    val remainingChapters = chapters.filter { ch ->
                        translationProvider.findTranslationFile(ch.name, ch.scanlator, manga.title, sourceEn)?.exists() == true
                    }
                    val delRes = translationManager.deleteTranslationsBatch(remainingChapters, manga, sourceEn)
                    var remaining = 0
                    var hashesIdentical = true
                    for (ch in chapters) {
                        val now = hashOriginal(manga, ch)
                        val prev = before.getJSONObject(ch.name)
                        if (!now.optBoolean("exists") || now.optString("sha256") != prev.optString("sha256")) {
                            hashesIdentical = false
                        }
                        if (translationProvider.findTranslationFile(ch.name, ch.scanlator, manga.title, sourceEn)?.exists() == true) {
                            remaining++
                        }
                    }
                    // Verify manual re-translation works with auto OFF
                    prefs.autoTranslateAfterDownload().set(false)
                    translationManager.translateChapters(manga, listOf(chapters.first()), TranslationRequestOrigin.USER_ACTION)
                    val manualRes = waitTranslationResult(manga, chapters.first(), 95_000L)
                    val pass = delRes.deletedCount == remainingChapters.size && delRes.failedChapterNames.isEmpty() &&
                        remaining == 0 && hashesIdentical && manualRes.optBoolean("fileExists") && manualRes.optInt("blocksCount") > 0
                    result
                        .put("status", if (pass) "APROVADO" else "REPROVADO")
                        .put("remainingBeforeDelete", remainingChapters.size)
                        .put("deletedRestCount", delRes.deletedCount)
                        .put("freedBytes", delRes.freedBytes)
                        .put("remainingBeforeManual", remaining)
                        .put("all10OriginalsSha256Identical", hashesIdentical)
                        .put("manualRetranslation", manualRes)
                }

                "t06_dump_prefs" -> {
                    result
                        .put("status", "APROVADO")
                        .put("autoTranslateAfterDownload", prefs.autoTranslateAfterDownload().get())
                        .put("liveTranslateOnline", prefs.liveTranslateOnline().get())
                        .put("autoTranslateNovels", prefs.autoTranslateNovels().get())
                        .put("mangaQueueSize", translationManager.queueState.value.size)
                        .put("novelPendingAuto", countNovelPendingAuto())
                }

                "cleanup" -> {
                    runCatching {
                        for ((url, _) in listOf(MANGA_URL_AUTO to MANGA_TITLE_AUTO, MANGA_URL_BATCH10 to MANGA_TITLE_BATCH10)) {
                            val m = mangaRepo.getMangaByUrlAndSourceId(url, SOURCE_ID_EN) ?: continue
                            translationManager.deleteManga(m, sourceEn, removeQueued = true)
                            downloadManager.deleteManga(m, sourceEn, removeQueued = true)
                            val chs = chapterRepo.getChapterByMangaId(m.id)
                            if (chs.isNotEmpty()) chapterRepo.removeChaptersWithIds(chs.map { it.id })
                        }
                        Injekt.get<Database>().mangasQueries.deleteNonLibraryManga(listOf(SOURCE_ID_EN), 0L)
                    }
                    prefs.autoTranslateAfterDownload().set(false)
                    prefs.liveTranslateOnline().set(false)
                    prefs.autoTranslateNovels().set(false)
                    translationManager.cancelPendingAutomaticTranslations()
                    NovelTranslator.batchQueue.cancel(NOVEL_TEST_CH_ID)
                    NovelTranslator.batchQueue.clearCompleted()
                    sourceManager.unregisterTemporaryDebugSource(SOURCE_ID_EN)
                    result.put("status", "APROVADO")
                }

                else -> result.put("status", "REPROVADO").put("error", "Unknown phase: $phase")
            }
        } catch (err: Throwable) {
            result.put("status", "REPROVADO").put("error", "${err::class.simpleName}: ${err.message}")
            logcat(LogPriority.ERROR, err) { "[NoxAd8E2e] Phase $phase failed" }
        } finally {
            server.stop()
        }

        val outFile = File(outDir, "ad8_$phase.json")
        outFile.writeText(result.toString(2))
        logcat(LogPriority.INFO) { "[NoxAd8E2e] phase=$phase status=${result.optString("status")} file=${outFile.absolutePath}" }
        outFile
    }

    private fun countTranslationBlocks(rawJson: String): Int {
        if (rawJson.isBlank()) return 0
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return 0
        val pages = root.optJSONObject("pages") ?: root
        var total = 0
        val keys = pages.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val pObj = pages.optJSONObject(k) ?: continue
            total += pObj.optJSONArray("blocks")?.length() ?: 0
        }
        return total
    }

    private fun renderComicPageBytes(line1: String, line2: String? = null): ByteArray {
        val w = 960
        val h = 1360
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(245, 245, 245))
        canvas.drawRect(
            36f,
            36f,
            w - 36f,
            h - 36f,
            Paint().apply { color = Color.rgb(35, 38, 48); style = Paint.Style.STROKE; strokeWidth = 6f },
        )
        fun drawBalloon(rect: RectF, text: String) {
            canvas.drawOval(rect, Paint().apply { color = Color.WHITE; style = Paint.Style.FILL; isAntiAlias = true })
            canvas.drawOval(rect, Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 4f; isAntiAlias = true })
            val p = Paint().apply { color = Color.BLACK; textSize = 34f; textAlign = Paint.Align.CENTER; isAntiAlias = true }
            val words = text.split(' ')
            val mid = (words.size + 1) / 2
            canvas.drawText(words.take(mid).joinToString(" "), rect.centerX(), rect.centerY() - 10f, p)
            val l2 = words.drop(mid).joinToString(" ")
            if (l2.isNotBlank()) canvas.drawText(l2, rect.centerX(), rect.centerY() + 36f, p)
        }
        drawBalloon(RectF(80f, 120f, 880f, 380f), line1)
        if (!line2.isNullOrBlank()) drawBalloon(RectF(100f, 760f, 860f, 1020f), line2)
        return ByteArrayOutputStream().use { bos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, bos)
            bmp.recycle()
            bos.toByteArray()
        }
    }
}
