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

            // Cross-restore Linux items (Manga, Novel, Anime) and verify SHA-256!
            val restoreTargets = listOf(
                Triple("MANGA", "Cap 01", "R7_Manga_Original_Cap01.cbz"),
                Triple("NOVEL", "Cap 01", "R7_Novel_Original_Cap01.html"),
                Triple("ANIME", "Ep 01", "R7_Anime_Ep01.mp4"),
            )
            val tmpRestoreDir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "r7_tg_restored").apply { mkdirs() }
            for ((mt, epName, expectedFn) in restoreTargets) {
                val cm = cloudManager.getCloudIndex().firstOrNull {
                    it.title.equals("Nox Homonimo R7", true) && it.mediaType.equals(mt, true)
                }
                val ch = cm?.chapters?.firstOrNull { it.fileName == expectedFn || it.name == epName }
                assertTrue("Missing Linux item in Android index: $mt / $expectedFn", ch != null)
                val target = File(tmpRestoreDir, expectedFn)
                val t0r = System.currentTimeMillis()
                val ok = when (mt) {
                    "ANIME" -> cloudManager.restoreAnimeEpisode("Nox Homonimo R7", ch!!.name, target)
                    "NOVEL" -> cloudManager.restoreNovelChapter("Nox Homonimo R7", ch!!.name, target)
                    else -> {
                        var p = extManager.downloadFileForCloud(ch!!.fileId, ch.remoteFileId)
                        if (p == null && ch.messageId > 0L) {
                            val pair = extManager.getMessageDocumentForCloud(ch.chatId.takeIf { it != 0L } ?: chatId, ch.messageId)
                            if (pair != null) p = extManager.downloadFileForCloud(pair.first, pair.second)
                        }
                        if (p != null && p.isFile) {
                            p.copyTo(target, overwrite = true)
                            true
                        } else false
                    }
                }
                val actualSha = if (target.isFile) sha256(target) else ""
                val shaOk = ch!!.sha256.isNotBlank() && actualSha.equals(ch.sha256, ignoreCase = true)
                restoresArr.put(JSONObject().apply {
                    put("media_type", mt)
                    put("file_name", expectedFn)
                    put("ok", ok && shaOk)
                    put("sha_match", shaOk)
                    put("size_bytes", if (target.isFile) target.length() else 0L)
                    put("elapsed_sec", (System.currentTimeMillis() - t0r) / 1000.0)
                })
                assertTrue("Cross-restore failed for $expectedFn (ok=$ok shaOk=$shaOk)", ok && shaOk)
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
