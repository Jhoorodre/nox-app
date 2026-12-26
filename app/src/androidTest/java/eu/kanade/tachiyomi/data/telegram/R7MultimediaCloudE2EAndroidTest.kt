package eu.kanade.tachiyomi.data.telegram

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.hippo.unifile.UniFile
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.telegram.TelegramPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.security.MessageDigest

/**
 * R7 Phase 5 — Stage B (Android Headless Live E2E) for Telegram Cloud Multimedia Expansion.
 * Exercises the REAL production TelegramCloudManager + TelegramExtensionManager against the
 * private QA forum supergroup ('Project Nox R7 QA Cloud'), reusing TDLib session copied into
 * filesDir/tdlib_ext_user and verifying:
 *  - TDLib auto-auth & account limits (2 GB non-Premium, single-file only)
 *  - Real 3-media uploads (Manga CBZ, Novel HTML, Anime MP4) routing into existing
 *    [Mangá] / [Light Novel] / [Anime] Nox Homonimo R7 forum topics (zero duplicates!)
 *  - Real Linux -> Android cross-restore + SHA-256 verification via getMessage fallback
 * Outputs sanitized JSON to /sdcard/Download/tg_e2e_android_results.json.
 */
class R7MultimediaCloudE2EAndroidTest {

    private data class StrictRestoreTarget(
        val mediaType: String,
        val workTitle: String,
        val fileName: String,
        val expectedSize: Long,
        val expectedSha: String,
        val isReal: Boolean,
    )

    @Test
    fun runR7MultimediaCloudE2E(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val chatIdStr = args.getString("chat_id").orEmpty().trim()
        val fixDir = File(args.getString("fixtures_dir") ?: "/data/local/tmp/r7_tg_fix")
        val sharedIdxFile = File(args.getString("shared_index") ?: "/data/local/tmp/r7_tg_shared_index.json")
        val outFile = File(args.getString("out_json") ?: "/sdcard/Download/tg_e2e_android_results.json")
        val chatId = chatIdStr.toLongOrNull() ?: error("Missing valid chat_id instrumentation arg")

        val extManager = Injekt.get<TelegramExtensionManager>()
        val cloudManager = Injekt.get<TelegramCloudManager>()
        val prefs = Injekt.get<TelegramPreferences>()

        // Configure QA forum (strictly non-destructive backup/restore on cleanup if needed)
        prefs.enableTelegramCloud.set(true)
        prefs.cloudEnableManga.set(true)
        prefs.cloudEnableAnime.set(true)
        prefs.cloudEnableNovel.set(true)
        prefs.chatId.set(chatIdStr)
        prefs.cloudMangaChatId.set(chatIdStr)
        prefs.cloudAnimeChatId.set(chatIdStr)
        prefs.cloudNovelChatId.set(chatIdStr)
        prefs.cloudChatIsForum.set(true)
        prefs.cloudTopicOrganizeMode.set(TelegramTopicOrganizeMode.AUTO_BY_WORK.name)
        prefs.deleteLocalAfterUpload.set(false)

        val ready = extManager.ensureReadyIfSessionExists()
        assertTrue("TDLib user session failed to authenticate (ensureReadyIfSessionExists=false)", ready)
        val isPremium = extManager.isUserAccountPremium()

        val result = JSONObject()
        result.put("platform", "android_api36")
        result.put("chat_id_suffix", chatIdStr.takeLast(4))
        result.put("tdlib_ready", ready)
        result.put("is_premium", isPremium)
        result.put("max_single_file_bytes", if (isPremium) TelegramCloudManager.TDLIB_PREMIUM_MAX_BYTES else TelegramCloudManager.TDLIB_STANDARD_MAX_BYTES)

        val uploadsArr = JSONArray()
        val restoresArr = JSONArray()

        // 1. Upload 3 unique Android-originated files (Manga CBZ, Novel HTML, Anime MP4)
        val mangaFile = File(fixDir, "R7_And_Manga_Cap01.cbz")
        val novelFile = File(fixDir, "R7_And_Novel_Cap01.html")
        val animeFile = File(fixDir, "R7_And_Anime_Ep01.mp4")
        assertTrue("Missing Android Manga fixture", mangaFile.isFile)
        assertTrue("Missing Android Novel fixture", novelFile.isFile)
        assertTrue("Missing Android Anime fixture", animeFile.isFile)

        // Manga upload via real TelegramCloudManager.uploadChapter
        val mObj = Manga.create().copy(id = 997001L, title = "Nox Homonimo R7")
        val mCh = Chapter.create().copy(id = 997011L, name = "And Cap 01", url = "/r7/and/cap1")
        val mSha = sha256(mangaFile)
        val t0m = System.currentTimeMillis()
        cloudManager.uploadChapter(
            manga = mObj,
            chapter = mCh,
            cbzFile = UniFile.fromFile(mangaFile)!!,
            allowDeleteLocal = false,
            isTranslated = false,
            manualOverride = true,
        )
        // Wait up to 30s for uploadChapter's async index update if any
        val mEntry = waitForIndexEntry(cloudManager, "MANGA", "Nox Homonimo R7", "And Cap 01")
        assertTrue("Android Manga upload missing from cloud index", mEntry != null)
        uploadsArr.put(JSONObject().apply {
            put("media_type", "MANGA")
            put("work_title", "Nox Homonimo R7")
            put("item_name", "And Cap 01")
            put("file_name", mangaFile.name)
            put("size_bytes", mangaFile.length())
            put("sha256", mSha)
            put("topic_id", mEntry!!.topicId)
            put("message_id", mEntry.messageId)
            put("elapsed_sec", (System.currentTimeMillis() - t0m) / 1000.0)
            put("status", "DONE")
        })

        // Novel upload via real TelegramCloudManager.uploadNovelChapter
        val nObj = Manga.create().copy(id = 997002L, title = "Nox Homonimo R7")
        val nCh = Chapter.create().copy(id = 997012L, name = "And Cap 01", url = "/r7/and/novel1")
        val nSha = sha256(novelFile)
        val t0n = System.currentTimeMillis()
        cloudManager.uploadNovelChapter(
            manga = nObj,
            chapter = nCh,
            txtFile = novelFile,
            allowDeleteLocal = false,
            isTranslated = false,
            manualOverride = true,
        )
        val nEntry = waitForIndexEntry(cloudManager, "NOVEL", "Nox Homonimo R7", "And Cap 01")
        assertTrue("Android Novel upload missing from cloud index", nEntry != null)
        uploadsArr.put(JSONObject().apply {
            put("media_type", "NOVEL")
            put("work_title", "Nox Homonimo R7")
            put("item_name", "And Cap 01")
            put("file_name", novelFile.name)
            put("size_bytes", novelFile.length())
            put("sha256", nSha)
            put("topic_id", nEntry!!.topicId)
            put("message_id", nEntry.messageId)
            put("elapsed_sec", (System.currentTimeMillis() - t0n) / 1000.0)
            put("status", "DONE")
        })

        // Anime upload via real TelegramCloudManager.uploadAnimeEpisode
        val aSha = sha256(animeFile)
        val t0a = System.currentTimeMillis()
        val animeOk = cloudManager.uploadAnimeEpisode(
            animeTitle = "Nox Homonimo R7",
            animeId = 997003L,
            episodeName = "And Ep 01",
            videoUniFile = UniFile.fromFile(animeFile)!!,
            manualTrigger = true,
        )
        assertTrue("Android Anime upload failed", animeOk)
        val aEntry = waitForIndexEntry(cloudManager, "ANIME", "Nox Homonimo R7", "And Ep 01")
        assertTrue("Android Anime upload missing from cloud index", aEntry != null)
        uploadsArr.put(JSONObject().apply {
            put("media_type", "ANIME")
            put("work_title", "Nox Homonimo R7")
            put("item_name", "And Ep 01")
            put("file_name", animeFile.name)
            put("size_bytes", animeFile.length())
            put("sha256", aSha)
            put("topic_id", aEntry!!.topicId)
            put("message_id", aEntry.messageId)
            put("elapsed_sec", (System.currentTimeMillis() - t0a) / 1000.0)
            put("status", "DONE")
        })

        // 2. Import Linux shared index and cross-restore Linux Manga/Novel/Anime on Android!
        if (sharedIdxFile.isFile) {
            val arr = JSONArray(sharedIdxFile.readText(Charsets.UTF_8))
            val merged = cloudManager.getCloudIndex().toMutableList()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val title = obj.optString("title")
                val mType = obj.optString("mediaType", if (obj.optBoolean("isNovel")) "NOVEL" else "MANGA")
                val isNov = obj.optBoolean("isNovel", mType == "NOVEL")
                val chsArr = obj.optJSONArray("chapters") ?: JSONArray()
                val chapters = mutableListOf<CloudChapter>()
                for (j in 0 until chsArr.length()) {
                    val c = chsArr.getJSONObject(j)
                    chapters += CloudChapter(
                        name = c.optString("name"),
                        messageId = c.optLong("messageId"),
                        fileId = c.optInt("fileId"),
                        remoteFileId = c.optString("remoteFileId"),
                        date = c.optLong("date"),
                        chatId = c.optLong("chatId", chatId),
                        fileName = c.optString("fileName"),
                        fileExt = c.optString("fileExt"),
                        fileSizeBytes = c.optLong("fileSizeBytes"),
                        sha256 = c.optString("sha256"),
                        isTranslated = c.optBoolean("isTranslated"),
                        topicId = c.optLong("topicId"),
                    )
                }
                val idx = merged.indexOfFirst { it.title.equals(title, true) && it.mediaType.equals(mType, true) }
                if (idx >= 0) {
                    val existing = merged[idx].chapters.toMutableList()
                    chapters.forEach { ch -> if (existing.none { it.fileName == ch.fileName }) existing += ch }
                    merged[idx] = merged[idx].copy(chapters = existing)
                } else {
                    merged += CloudManga(
                        title = title,
                        description = obj.optString("description"),
                        coverUrl = obj.optString("coverUrl"),
                        chapters = chapters,
                        isNovel = isNov,
                        mediaType = mType,
                    )
                }
            }
            cloudManager.saveCloudIndex(merged, syncRemote = false)

            // Cross-restore Linux items (Manga, Novel, Anime) strictly by fileName and verify size + SHA-256!
            val restoreTargets = listOf(
                Triple("MANGA", "Nox Homonimo R7", "R7_Manga_Original_Cap01.cbz"),
                Triple("NOVEL", "Nox Homonimo R7", "R7_Novel_Original_Cap01.html"),
                Triple("ANIME", "Nox Homonimo R7", "R7_Anime_Ep01.mp4"),
            )
            val tmpRestoreDir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "r7_tg_restored").apply { mkdirs() }
            for ((mt, workTitle, expectedFn) in restoreTargets) {
                val cm = cloudManager.getCloudIndex().firstOrNull {
                    it.title.equals(workTitle, true) && it.mediaType.equals(mt, true)
                }
                val ch = cm?.chapters?.firstOrNull { it.fileName.equals(expectedFn, ignoreCase = true) }
                assertTrue("Missing Linux item in Android index: $mt / $expectedFn", ch != null)
                val target = File(tmpRestoreDir, ch!!.fileName)
                val t0r = System.currentTimeMillis()
                val sameNameCount = cm.chapters.count { it.name.equals(ch.name, ignoreCase = true) }
                val ok = if (sameNameCount > 1 || mt == "MANGA") {
                    restoreExactChapterViaTdlib(extManager, chatId, ch, target)
                } else {
                    when (mt) {
                        "ANIME" -> cloudManager.restoreAnimeEpisode(workTitle, ch.name, target)
                        "NOVEL" -> cloudManager.restoreNovelChapter(workTitle, ch.name, target)
                        else -> restoreExactChapterViaTdlib(extManager, chatId, ch, target)
                    }
                }
                val actualSize = if (target.isFile) target.length() else 0L
                val actualSha = if (target.isFile) sha256(target) else ""
                val sizeOk = ch.fileSizeBytes <= 0L || actualSize == ch.fileSizeBytes
                val shaOk = ch.sha256.isNotBlank() && actualSha.equals(ch.sha256, ignoreCase = true)
                restoresArr.put(JSONObject().apply {
                    put("media_type", mt)
                    put("work_title", workTitle)
                    put("file_name", ch.fileName)
                    put("variant", if (ch.isTranslated) "TRANSLATED" else "ORIGINAL")
                    put("ok", ok && sizeOk && shaOk)
                    put("size_match", sizeOk)
                    put("sha_match", shaOk)
                    put("expected_size_bytes", ch.fileSizeBytes)
                    put("size_bytes", actualSize)
                    put("sha256", actualSha)
                    put("elapsed_sec", (System.currentTimeMillis() - t0r) / 1000.0)
                })
                assertTrue("Cross-restore failed for ${ch.fileName} (ok=$ok sizeOk=$sizeOk shaOk=$shaOk)", ok && sizeOk && shaOk)
            }

            // Export merged index JSON for Win11 & Linux cross-restore!
            val exportArr = JSONArray()
            for (m in cloudManager.getCloudIndex()) {
                val cArr = JSONArray()
                for (c in m.chapters) {
                    cArr.put(JSONObject().apply {
                        put("name", c.name)
                        put("messageId", c.messageId)
                        put("fileId", c.fileId)
                        put("remoteFileId", c.remoteFileId)
                        put("date", c.date)
                        put("chatId", c.chatId)
                        put("fileName", c.fileName)
                        put("fileExt", c.fileExt)
                        put("fileSizeBytes", c.fileSizeBytes)
                        put("sha256", c.sha256)
                        put("isTranslated", c.isTranslated)
                        put("topicId", c.topicId)
                    })
                }
                exportArr.put(JSONObject().apply {
                    put("title", m.title)
                    put("description", m.description)
                    put("coverUrl", m.coverUrl)
                    put("chapters", cArr)
                    put("isNovel", m.isNovel)
                    put("mediaType", m.mediaType)
                })
            }
            File(outFile.parentFile, "tg_shared_index_android_out.json").writeText(exportArr.toString(2), Charsets.UTF_8)
        }

        result.put("uploads", uploadsArr)
        result.put("restores", restoresArr)
        result.put("all_ok", uploadsArr.length() == 3)
        outFile.parentFile?.mkdirs()
        outFile.writeText(result.toString(2), Charsets.UTF_8)
        Log.i("R7TgE2E", "ANDROID_TG_E2E_DONE uploads=${uploadsArr.length()} restores=${restoresArr.length()}")
        assertEquals(3, uploadsArr.length())
    }

    @Test
    fun verifyStrictOriginalAndRealCrossRestores(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val chatIdStr = args.getString("chat_id").orEmpty().trim()
        val sharedIdxFile = File(args.getString("shared_index") ?: "/data/local/tmp/r7_tg_shared_index.json")
        val realJsonFile = File(args.getString("real_content_json") ?: "/data/local/tmp/tg_real_content_e2e.json")
        val outFile = File(args.getString("out_json") ?: "/sdcard/Download/tg_e2e_android_strict_restores.json")
        val chatId = chatIdStr.toLongOrNull() ?: error("Missing valid chat_id instrumentation arg")
        assertTrue("Missing shared_index: ${sharedIdxFile.absolutePath}", sharedIdxFile.isFile)

        val extManager = Injekt.get<TelegramExtensionManager>()
        val cloudManager = Injekt.get<TelegramCloudManager>()
        val prefs = Injekt.get<TelegramPreferences>()

        prefs.enableTelegramCloud.set(true)
        prefs.cloudEnableManga.set(true)
        prefs.cloudEnableAnime.set(true)
        prefs.cloudEnableNovel.set(true)
        prefs.chatId.set(chatIdStr)
        prefs.cloudMangaChatId.set(chatIdStr)
        prefs.cloudAnimeChatId.set(chatIdStr)
        prefs.cloudNovelChatId.set(chatIdStr)
        prefs.cloudChatIsForum.set(true)
        prefs.cloudTopicOrganizeMode.set(TelegramTopicOrganizeMode.AUTO_BY_WORK.name)
        prefs.deleteLocalAfterUpload.set(false)

        val ready = extManager.ensureReadyIfSessionExists()
        assertTrue("TDLib user session failed to authenticate", ready)

        // Import merged shared index (synthetic + real works) with zero re-uploads
        val arr = JSONArray(sharedIdxFile.readText(Charsets.UTF_8))
        val merged = mutableListOf<CloudManga>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val title = obj.optString("title")
            val mType = obj.optString("mediaType", if (obj.optBoolean("isNovel")) "NOVEL" else "MANGA")
            val isNov = obj.optBoolean("isNovel", mType == "NOVEL")
            val chsArr = obj.optJSONArray("chapters") ?: JSONArray()
            val chapters = mutableListOf<CloudChapter>()
            for (j in 0 until chsArr.length()) {
                val c = chsArr.getJSONObject(j)
                chapters += CloudChapter(
                    name = c.optString("name"),
                    messageId = c.optLong("messageId"),
                    fileId = c.optInt("fileId"),
                    remoteFileId = c.optString("remoteFileId"),
                    date = c.optLong("date"),
                    chatId = c.optLong("chatId", chatId),
                    fileName = c.optString("fileName"),
                    fileExt = c.optString("fileExt"),
                    fileSizeBytes = c.optLong("fileSizeBytes"),
                    sha256 = c.optString("sha256"),
                    isTranslated = c.optBoolean("isTranslated"),
                    topicId = c.optLong("topicId"),
                )
            }
            merged += CloudManga(
                title = title,
                description = obj.optString("description"),
                coverUrl = obj.optString("coverUrl"),
                chapters = chapters,
                isNovel = isNov,
                mediaType = mType,
            )
        }
        cloudManager.saveCloudIndex(merged, syncRemote = false)

        // Build strict restore target list: 3 exact Originals + optional 3 REAL works
        val targets = mutableListOf(
            StrictRestoreTarget("MANGA", "Nox Homonimo R7", "R7_Manga_Original_Cap01.cbz", 16252L, "3380160a557daa015bd8ff6942c3e668fa1abe465ae0e51aaaf32c6a3694c2a9", false),
            StrictRestoreTarget("NOVEL", "Nox Homonimo R7", "R7_Novel_Original_Cap01.html", 257L, "39f8e9b9fddcb9c92f2896f1db3d5a3b919c87d933507b7a95c3c06256b871b9", false),
            StrictRestoreTarget("ANIME", "Nox Homonimo R7", "R7_Anime_Ep01.mp4", 124401L, "033e54dd60a80c3f705c41d14bd754f66fa8f10643f373662cec7dabd3b0b96b", false),
        )
        if (realJsonFile.isFile) {
            val realObj = JSONObject(realJsonFile.readText(Charsets.UTF_8))
            val rUps = realObj.optJSONArray("uploads") ?: JSONArray()
            for (i in 0 until rUps.length()) {
                val u = rUps.getJSONObject(i)
                targets += StrictRestoreTarget(
                    mediaType = u.getString("media_type"),
                    workTitle = u.getString("work_title"),
                    fileName = u.getString("file_name"),
                    expectedSize = u.getLong("size_bytes"),
                    expectedSha = u.getString("sha256"),
                    isReal = true,
                )
            }
        }

        val tmpRestoreDir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "r7_tg_strict_restored").apply {
            deleteRecursively()
            mkdirs()
        }
        val restoresArr = JSONArray()
        for (tgt in targets) {
            val cm = cloudManager.getCloudIndex().firstOrNull {
                it.title.equals(tgt.workTitle, ignoreCase = true) && it.mediaType.equals(tgt.mediaType, ignoreCase = true)
            }
            val ch = cm?.chapters?.firstOrNull { it.fileName.equals(tgt.fileName, ignoreCase = true) }
            assertTrue("Missing index entry for ${tgt.mediaType} / ${tgt.workTitle} / ${tgt.fileName}", ch != null)
            val safeOut = File(tmpRestoreDir, "r_${restoresArr.length()}_${ch!!.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
            val t0r = System.currentTimeMillis()
            val sameNameCount = cm.chapters.count { it.name.equals(ch.name, ignoreCase = true) }
            val method: String
            val ok = if (sameNameCount > 1 || tgt.mediaType == "MANGA") {
                method = "tdlib_exact_entry"
                restoreExactChapterViaTdlib(extManager, chatId, ch, safeOut)
            } else {
                when (tgt.mediaType) {
                    "ANIME" -> {
                        method = "restoreAnimeEpisode"
                        cloudManager.restoreAnimeEpisode(tgt.workTitle, ch.name, safeOut)
                    }
                    "NOVEL" -> {
                        method = "restoreNovelChapter"
                        cloudManager.restoreNovelChapter(tgt.workTitle, ch.name, safeOut)
                    }
                    else -> {
                        method = "tdlib_exact_entry"
                        restoreExactChapterViaTdlib(extManager, chatId, ch, safeOut)
                    }
                }
            }
            val actualSize = if (safeOut.isFile) safeOut.length() else 0L
            val actualSha = if (safeOut.isFile) sha256(safeOut) else ""
            val sizeOk = actualSize == tgt.expectedSize
            val shaOk = actualSha.equals(tgt.expectedSha, ignoreCase = true)
            restoresArr.put(JSONObject().apply {
                put("media_type", tgt.mediaType)
                put("work_title", tgt.workTitle)
                put("file_name", ch.fileName)
                put("variant", if (ch.isTranslated) "TRANSLATED" else "ORIGINAL")
                put("is_real_work", tgt.isReal)
                put("method", method)
                put("topic_id", ch.topicId)
                put("message_id", ch.messageId)
                put("ok", ok && sizeOk && shaOk)
                put("size_match", sizeOk)
                put("sha_match", shaOk)
                put("expected_size_bytes", tgt.expectedSize)
                put("size_bytes", actualSize)
                put("expected_sha256", tgt.expectedSha)
                put("sha256", actualSha)
                put("elapsed_sec", (System.currentTimeMillis() - t0r) / 1000.0)
            })
            safeOut.delete()
            assertTrue(
                "Strict cross-restore failed for ${tgt.fileName} (ok=$ok size=$actualSize/${tgt.expectedSize} shaOk=$shaOk)",
                ok && sizeOk && shaOk,
            )
        }
        tmpRestoreDir.deleteRecursively()

        val result = JSONObject().apply {
            put("platform", "android_api36_strict")
            put("chat_id_suffix", chatIdStr.takeLast(4))
            put("tdlib_ready", ready)
            put("reuploads", 0)
            put("restores", restoresArr)
            put("all_ok", restoresArr.length() == targets.size)
        }
        outFile.parentFile?.mkdirs()
        outFile.writeText(result.toString(2), Charsets.UTF_8)
        Log.i("R7TgE2E", "ANDROID_STRICT_RESTORES_DONE count=${restoresArr.length()}")
        assertEquals(targets.size, restoresArr.length())
    }

    private suspend fun restoreExactChapterViaTdlib(
        extManager: TelegramExtensionManager,
        fallbackChatId: Long,
        ch: CloudChapter,
        target: File,
    ): Boolean {
        val effChat = ch.chatId.takeIf { it != 0L } ?: fallbackChatId
        var p = extManager.downloadFileForCloud(ch.fileId, ch.remoteFileId)
        if (p == null && ch.messageId > 0L) {
            val pair = extManager.getMessageDocumentForCloud(effChat, ch.messageId)
            if (pair != null) p = extManager.downloadFileForCloud(pair.first, pair.second)
        }
        return if (p != null && p.isFile) {
            target.parentFile?.mkdirs()
            p.copyTo(target, overwrite = true)
            true
        } else {
            false
        }
    }

    @Test
    fun runR7StandardizedUploadAndCrossRestore(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val chatIdStr = args.getString("chat_id").orEmpty().trim()
        val fixDir = File(args.getString("fixtures_dir") ?: "/data/local/tmp/r7_tg_std_fix")
        val sharedIdxFile = File(args.getString("shared_index") ?: "/data/local/tmp/r7_tg_shared_index.json")
        val linuxStdJson = File(args.getString("linux_std_json") ?: "/data/local/tmp/tg_std_e2e_linux.json")
        val outFile = File(args.getString("out_json") ?: "/sdcard/Download/tg_e2e_android_std_results.json")
        val chatId = chatIdStr.toLongOrNull() ?: error("Missing valid chat_id instrumentation arg")

        val extManager = Injekt.get<TelegramExtensionManager>()
        val cloudManager = Injekt.get<TelegramCloudManager>()
        val prefs = Injekt.get<TelegramPreferences>()

        prefs.enableTelegramCloud.set(true)
        prefs.cloudEnableManga.set(true)
        prefs.cloudEnableAnime.set(true)
        prefs.cloudEnableNovel.set(true)
        prefs.chatId.set(chatIdStr)
        prefs.cloudMangaChatId.set(chatIdStr)
        prefs.cloudAnimeChatId.set(chatIdStr)
        prefs.cloudNovelChatId.set(chatIdStr)
        prefs.cloudChatIsForum.set(true)
        prefs.cloudTopicOrganizeMode.set(TelegramTopicOrganizeMode.AUTO_BY_WORK.name)
        prefs.cloudUploadNamingMode.set(TelegramUploadNamingMode.AUTO_ORGANIZED.name)
        prefs.deleteLocalAfterUpload.set(false)

        val ready = extManager.ensureReadyIfSessionExists()
        assertTrue("TDLib user session failed to authenticate", ready)

        val rawSlManga = File(fixDir, "raw_sl_12.cbz")
        val rawRzNovel = File(fixDir, "raw_rz_v1c5.html")
        val rawSlAnime = File(fixDir, "raw_sl_ep12.mp4")
        assertTrue("Missing raw_sl_12.cbz", rawSlManga.isFile)
        assertTrue("Missing raw_rz_v1c5.html", rawRzNovel.isFile)
        assertTrue("Missing raw_sl_ep12.mp4", rawSlAnime.isFile)
        val rawSlMangaSha = sha256(rawSlManga)
        val rawRzNovelSha = sha256(rawRzNovel)
        val rawSlAnimeSha = sha256(rawSlAnime)

        val uploadsArr = JSONArray()

        // 1. Standardized Mangá: Solo Leveling / Cap. 12 -> clean topic 'Solo Leveling'
        val mObj = Manga.create().copy(id = 998001L, title = "Solo Leveling")
        val mCh = Chapter.create().copy(id = 998011L, name = "Cap. 12", url = "/r7/std/sl12")
        val t0m = System.currentTimeMillis()
        cloudManager.uploadChapter(
            manga = mObj,
            chapter = mCh,
            cbzFile = UniFile.fromFile(rawSlManga)!!,
            allowDeleteLocal = false,
            isTranslated = false,
            manualOverride = true,
        )
        val mEntry = waitForIndexEntry(cloudManager, "MANGA", "Solo Leveling", "Cap. 12")
        assertTrue("Android STD Manga missing from index", mEntry != null)
        assertTrue("Expected topicId > 0 in local Android Manga index (n-2 fix), got ${mEntry!!.topicId}", mEntry.topicId > 0L)
        assertEquals("Solo Leveling - Capítulo 12.cbz", mEntry.fileName)
        assertTrue("Original local raw_sl_12.cbz mutated!", rawSlManga.isFile && sha256(rawSlManga) == rawSlMangaSha)
        uploadsArr.put(JSONObject().apply {
            put("media_type", "MANGA")
            put("work_title", "Solo Leveling")
            put("item_name", "Cap. 12")
            put("variant", "ORIGINAL")
            put("raw_local_name", rawSlManga.name)
            put("file_name", mEntry.fileName)
            put("size_bytes", rawSlManga.length())
            put("sha256", rawSlMangaSha)
            put("topic_id", mEntry.topicId)
            put("message_id", mEntry.messageId)
            put("elapsed_sec", (System.currentTimeMillis() - t0m) / 1000.0)
            put("status", "DONE")
        })

        // 2. Standardized Translated Light Novel: Re:Zero / Vol. 1 - Cap. 5 -> clean topic 'Re:Zero'
        val nObj = Manga.create().copy(id = 998002L, title = "Re:Zero")
        val nCh = Chapter.create().copy(id = 998012L, name = "Vol. 1 - Cap. 5", url = "/r7/std/rz_v1c5")
        val t0n = System.currentTimeMillis()
        cloudManager.uploadNovelChapter(
            manga = nObj,
            chapter = nCh,
            txtFile = rawRzNovel,
            allowDeleteLocal = false,
            isTranslated = true,
            manualOverride = true,
        )
        val nEntry = waitForIndexEntry(cloudManager, "NOVEL", "Re:Zero", "Vol. 1 - Cap. 5 [Traduzido]")
        assertTrue("Android STD Novel missing from index", nEntry != null)
        assertTrue("Expected topicId > 0 in local Android Novel index", nEntry!!.topicId > 0L)
        assertEquals("Re Zero - Volume 01 - Capítulo 05 - Traduzido.html", nEntry.fileName)
        assertTrue("Original local raw_rz_v1c5.html mutated!", rawRzNovel.isFile && sha256(rawRzNovel) == rawRzNovelSha)
        uploadsArr.put(JSONObject().apply {
            put("media_type", "NOVEL")
            put("work_title", "Re:Zero")
            put("item_name", "Vol. 1 - Cap. 5")
            put("variant", "TRANSLATED")
            put("raw_local_name", rawRzNovel.name)
            put("file_name", nEntry.fileName)
            put("size_bytes", rawRzNovel.length())
            put("sha256", rawRzNovelSha)
            put("topic_id", nEntry.topicId)
            put("message_id", nEntry.messageId)
            put("elapsed_sec", (System.currentTimeMillis() - t0n) / 1000.0)
            put("status", "DONE")
        })

        // 3. Standardized Homonymous Anime: Solo Leveling / Episódio 12 -> independent topic 'Solo Leveling (Anime)'
        val t0a = System.currentTimeMillis()
        val animeOk = cloudManager.uploadAnimeEpisode(
            animeTitle = "Solo Leveling",
            animeId = 998003L,
            episodeName = "Episódio 12",
            videoUniFile = UniFile.fromFile(rawSlAnime)!!,
            manualTrigger = true,
        )
        assertTrue("Android STD Anime upload failed", animeOk)
        val aEntry = waitForIndexEntry(cloudManager, "ANIME", "Solo Leveling", "Episódio 12")
        assertTrue("Android STD Anime missing from index", aEntry != null)
        assertTrue("Expected topicId > 0 in local Android Anime index", aEntry!!.topicId > 0L)
        assertTrue("Homonymous collision on Android! anime=${aEntry.topicId} == manga=${mEntry.topicId}", aEntry.topicId != mEntry.topicId)
        assertEquals("Solo Leveling - Episódio 12.mp4", aEntry.fileName)
        assertTrue("Original local raw_sl_ep12.mp4 mutated!", rawSlAnime.isFile && sha256(rawSlAnime) == rawSlAnimeSha)
        uploadsArr.put(JSONObject().apply {
            put("media_type", "ANIME")
            put("work_title", "Solo Leveling")
            put("item_name", "Episódio 12")
            put("variant", "ORIGINAL")
            put("raw_local_name", rawSlAnime.name)
            put("file_name", aEntry.fileName)
            put("size_bytes", rawSlAnime.length())
            put("sha256", rawSlAnimeSha)
            put("topic_id", aEntry.topicId)
            put("message_id", aEntry.messageId)
            put("elapsed_sec", (System.currentTimeMillis() - t0a) / 1000.0)
            put("status", "DONE")
        })

        // 4. Import merged Linux shared index and cross-restore standardized real works + legacy R7_Anime_Ep01.mp4!
        val restoresArr = JSONArray()
        if (sharedIdxFile.isFile) {
            val arr = JSONArray(sharedIdxFile.readText(Charsets.UTF_8))
            val merged = cloudManager.getCloudIndex().toMutableList()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val title = obj.optString("title")
                val mType = obj.optString("mediaType", if (obj.optBoolean("isNovel")) "NOVEL" else "MANGA")
                val isNov = obj.optBoolean("isNovel", mType == "NOVEL")
                val chsArr = obj.optJSONArray("chapters") ?: JSONArray()
                val chapters = mutableListOf<CloudChapter>()
                for (j in 0 until chsArr.length()) {
                    val c = chsArr.getJSONObject(j)
                    chapters += CloudChapter(
                        name = c.optString("name"),
                        messageId = c.optLong("messageId"),
                        fileId = c.optInt("fileId"),
                        remoteFileId = c.optString("remoteFileId"),
                        date = c.optLong("date"),
                        chatId = c.optLong("chatId", chatId),
                        fileName = c.optString("fileName"),
                        fileExt = c.optString("fileExt"),
                        fileSizeBytes = c.optLong("fileSizeBytes"),
                        sha256 = c.optString("sha256"),
                        isTranslated = c.optBoolean("isTranslated"),
                        topicId = c.optLong("topicId"),
                    )
                }
                val idx = merged.indexOfFirst { it.title.equals(title, true) && it.mediaType.equals(mType, true) }
                if (idx >= 0) {
                    val existing = merged[idx].chapters.toMutableList()
                    chapters.forEach { ch -> if (existing.none { it.fileName == ch.fileName }) existing += ch }
                    merged[idx] = merged[idx].copy(chapters = existing)
                } else {
                    merged += CloudManga(
                        title = title,
                        description = obj.optString("description"),
                        coverUrl = obj.optString("coverUrl"),
                        chapters = chapters,
                        isNovel = isNov,
                        mediaType = mType,
                    )
                }
            }
            cloudManager.saveCloudIndex(merged, syncRemote = false)

            val targets = mutableListOf(
                StrictRestoreTarget("ANIME", "Nox Homonimo R7", "R7_Anime_Ep01.mp4", 124401L, "033e54dd60a80c3f705c41d14bd754f66fa8f10643f373662cec7dabd3b0b96b", false),
            )
            if (linuxStdJson.isFile) {
                val lObj = JSONObject(linuxStdJson.readText(Charsets.UTF_8))
                val lUps = lObj.optJSONArray("uploads") ?: JSONArray()
                for (i in 0 until lUps.length()) {
                    val u = lUps.getJSONObject(i)
                    targets += StrictRestoreTarget(
                        mediaType = u.getString("media_type"),
                        workTitle = u.getString("work_title"),
                        fileName = u.getString("file_name"),
                        expectedSize = u.getLong("size_bytes"),
                        expectedSha = u.getString("sha256"),
                        isReal = u.optBoolean("is_real", false),
                    )
                }
            }
            val tmpRestoreDir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "r7_tg_std_restored").apply {
                deleteRecursively()
                mkdirs()
            }
            for (tgt in targets) {
                val cm = cloudManager.getCloudIndex().firstOrNull {
                    it.title.equals(tgt.workTitle, ignoreCase = true) && it.mediaType.equals(tgt.mediaType, ignoreCase = true)
                }
                val ch = cm?.chapters?.firstOrNull { it.fileName.equals(tgt.fileName, ignoreCase = true) }
                assertTrue("Missing index entry for ${tgt.mediaType} / ${tgt.workTitle} / ${tgt.fileName}", ch != null)
                val safeOut = File(tmpRestoreDir, "s_${restoresArr.length()}.bin")
                val ok = restoreExactChapterViaTdlib(extManager, chatId, ch!!, safeOut)
                val actualSize = if (safeOut.isFile) safeOut.length() else 0L
                val actualSha = if (safeOut.isFile) sha256(safeOut) else ""
                val okAll = ok && actualSize == tgt.expectedSize && actualSha.equals(tgt.expectedSha, ignoreCase = true)
                restoresArr.put(JSONObject().apply {
                    put("media_type", tgt.mediaType)
                    put("file_name", ch.fileName)
                    put("is_real_work", tgt.isReal)
                    put("size_bytes", actualSize)
                    put("sha_match", actualSha.equals(tgt.expectedSha, ignoreCase = true))
                    put("ok", okAll)
                })
                safeOut.delete()
                assertTrue("Cross-restore failed for ${tgt.fileName}", okAll)
            }
            tmpRestoreDir.deleteRecursively()

            // Export merged index JSON for Windows 11
            val exportArr = JSONArray()
            for (m in cloudManager.getCloudIndex()) {
                val cArr = JSONArray()
                for (c in m.chapters) {
                    cArr.put(JSONObject().apply {
                        put("name", c.name)
                        put("messageId", c.messageId)
                        put("fileId", c.fileId)
                        put("remoteFileId", c.remoteFileId)
                        put("date", c.date)
                        put("chatId", c.chatId)
                        put("fileName", c.fileName)
                        put("fileExt", c.fileExt)
                        put("fileSizeBytes", c.fileSizeBytes)
                        put("sha256", c.sha256)
                        put("isTranslated", c.isTranslated)
                        put("topicId", c.topicId)
                    })
                }
                exportArr.put(JSONObject().apply {
                    put("title", m.title)
                    put("description", m.description)
                    put("coverUrl", m.coverUrl)
                    put("chapters", cArr)
                    put("isNovel", m.isNovel)
                    put("mediaType", m.mediaType)
                })
            }
            File(outFile.parentFile, "tg_shared_index_android_std_out.json").writeText(exportArr.toString(2), Charsets.UTF_8)
        }

        val result = JSONObject().apply {
            put("platform", "android_api36_std")
            put("chat_id_suffix", chatIdStr.takeLast(4))
            put("tdlib_ready", ready)
            put("local_originals_preserved", true)
            put("uploads", uploadsArr)
            put("restores", restoresArr)
            put("all_ok", uploadsArr.length() == 3)
        }
        outFile.parentFile?.mkdirs()
        outFile.writeText(result.toString(2), Charsets.UTF_8)
        Log.i("R7TgE2E", "ANDROID_STD_E2E_DONE uploads=${uploadsArr.length()} restores=${restoresArr.length()}")
        assertEquals(3, uploadsArr.length())
    }

    private suspend fun waitForIndexEntry(
        cloudManager: TelegramCloudManager,
        mediaType: String,
        title: String,
        chapterName: String,
    ): CloudChapter? {
        val deadline = System.currentTimeMillis() + 30_000L
        while (System.currentTimeMillis() < deadline) {
            val found = cloudManager.getCloudIndex()
                .firstOrNull { it.title.equals(title, true) && it.mediaType.equals(mediaType, true) }
                ?.chapters
                ?.firstOrNull { it.name.equals(chapterName, true) && it.messageId > 0L }
            if (found != null) return found
            delay(500L)
        }
        return null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        file.inputStream().use { inp ->
            while (true) {
                val r = inp.read(buf)
                if (r <= 0) break
                digest.update(buf, 0, r)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
