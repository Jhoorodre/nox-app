package eu.kanade.translation.benchmark

import android.content.Context
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import logcat.LogPriority
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * Debug-only Android extension parity and AnimesFHD 3x5 timing harness.
 * Guarded by MainActivity BuildConfig.DEBUG check on org.projectnox.nox.RUN_* intents.
 */
object ExtensionParityDeviceHarness {

    suspend fun runMode(
        context: Context,
        mode: String,
        outDirPath: String?,
    ): File = withContext(Dispatchers.IO) {
        val outDir = (if (!outDirPath.isNullOrBlank()) File(outDirPath) else File(context.getExternalFilesDir(null), "r8-ext-parity")).apply {
            mkdirs()
        }
        val extManager = Injekt.get<ExtensionManager>()
        // Wait for ExtensionManager initialization instead of a blind 2.2s delay so batch-installed APKs are discovered.
        runCatching {
            withTimeout(30_000L) {
                extManager.isInitialized.first { it }
            }
        }
        // Note: ExtensionManager uses SharingStarted.Lazily on installedExtensionsFlow & untrustedExtensionsFlow!
        // Reading .value before any collector subscribes returns an empty snapshot.
        // Always subscribe via .first() / explicit polling AFTER triggering collection with a brief collector.
        val collectedUntrusted = mutableListOf<eu.kanade.tachiyomi.extension.model.Extension.Untrusted>()
        val untrustedSubJob = kotlinx.coroutines.coroutineScope {
            var snap: List<eu.kanade.tachiyomi.extension.model.Extension.Untrusted> = emptyList()
            val expectedPkgCount = runCatching {
                context.packageManager.getInstalledPackages(android.content.pm.PackageManager.GET_CONFIGURATIONS)
                    .count { pi ->
                        pi.reqFeatures?.any { f ->
                            f.name == "tachiyomi.extension" || f.name == "tachiyomi.animeextension"
                        } == true
                    }
            }.getOrDefault(0)
            logcat(LogPriority.INFO) { "[NoxExtParity] PackageManager ext count=$expectedPkgCount" }
            for (attempt in 0 until 24) {
                val instList = runCatching { withTimeout(3_000L) { extManager.installedExtensionsFlow.first() } }.getOrDefault(emptyList())
                val untList = runCatching { withTimeout(3_000L) { extManager.untrustedExtensionsFlow.first() } }.getOrDefault(emptyList())
                snap = untList
                val total = instList.size + untList.size
                logcat(LogPriority.INFO) { "[NoxExtParity] wait attempt=$attempt installed=${instList.size} untrusted=${untList.size} pm=$expectedPkgCount" }
                if (expectedPkgCount > 0 && total >= expectedPkgCount) break
                if (attempt >= 6 && total > 0 && untList.isNotEmpty()) break
                delay(500)
            }
            snap
        }
        collectedUntrusted.addAll(untrustedSubJob)
        val untrusted = collectedUntrusted.toList()
        logcat(LogPriority.INFO) { "[NoxExtParity] trusting ${untrusted.size} untrusted extensions" }
        val beforeTrustSize = runCatching { withTimeout(3_000L) { extManager.installedExtensionsFlow.first().size } }.getOrDefault(0)
        for (u in untrusted) {
            runCatching { extManager.trust(u) }
                .onFailure { err -> logcat(LogPriority.WARN, err) { "[NoxExtParity] trust failed ${u.pkgName}" } }
        }
        if (untrusted.isNotEmpty()) {
            val expectedMin = beforeTrustSize + untrusted.size
            runCatching {
                withTimeout(20_000L) {
                    extManager.installedExtensionsFlow.first { it.size >= expectedMin }
                }
            }
            delay(600)
        }

        when (mode) {
            "animesfhd_3x5" -> runAnimesFhd3x5(extManager, outDir)
            else -> runTrustAndAudit(extManager, outDir, untrusted.size)
        }
    }

    private suspend fun runTrustAndAudit(
        extManager: ExtensionManager,
        outDir: File,
        trustedNow: Int,
    ): File {
        val outFile = File(outDir, "android_ext_parity.json")
        val results = JSONArray()
        val installed = extManager.installedExtensionsFlow.value.sortedBy { it.pkgName }

        for (ext in installed) {
            val t0 = System.currentTimeMillis()
            val sources = ext.sources
            val targetSrc = sources.firstOrNull { it.lang.startsWith("pt", ignoreCase = true) }
                ?: sources.firstOrNull()
            val rec = JSONObject()
                .put("pkg", ext.pkgName)
                .put("name", ext.name)
                .put("version", ext.versionName)
                .put("sources_n", sources.size)
                .put("trusted_now_batch", trustedNow)

            if (targetSrc == null) {
                rec.put("android_state", "BROKEN_ON_ANDROID_CONFIRMED")
                    .put("error_class", "ZeroSources")
                    .put("error_msg", "0 sources loaded")
                    .put("elapsed_ms", System.currentTimeMillis() - t0)
                results.put(rec)
                writeSnapshot(outFile, results, installed.size, complete = false)
                continue
            }

            rec.put("tested_source_id", targetSrc.id.toString())
                .put("tested_source_name", targetSrc.name)
                .put("tested_source_lang", targetSrc.lang)

            try {
                withTimeout(32_000L) {
                    if (targetSrc is AnimeCatalogueSource) {
                        rec.put("media", "anime")
                        auditAnimeSource(targetSrc, rec)
                    } else if (targetSrc is CatalogueSource) {
                        rec.put("media", "manga")
                        auditMangaSource(targetSrc, rec)
                    } else {
                        rec.put("media", "other")
                            .put("android_state", "BROKEN_ON_ANDROID_CONFIRMED")
                            .put("error_class", "UnsupportedType")
                            .put("error_msg", targetSrc::class.java.name)
                    }
                }
            } catch (t: Throwable) {
                val msg = "${t.message ?: ""}${t.cause?.let { " | cause=${it::class.simpleName}: ${it.message}" } ?: ""}"
                rec.put("error_class", t::class.simpleName ?: "Throwable")
                    .put("error_msg", msg.take(320))
                    .put("android_state", classifyAndroidError(t::class.simpleName.orEmpty(), msg))
            }
            rec.put("elapsed_ms", System.currentTimeMillis() - t0)
            results.put(rec)
            writeSnapshot(outFile, results, installed.size, complete = false)
            logcat(LogPriority.INFO) { "[NoxExtParity] ${ext.pkgName} => ${rec.optString("android_state")} (${rec.optLong("elapsed_ms")}ms)" }
        }

        writeSnapshot(outFile, results, installed.size, complete = true)
        return outFile
    }

    private suspend fun auditAnimeSource(src: AnimeCatalogueSource, rec: JSONObject) {
        val page = runCatching { src.getPopularAnime(1) }
            .recoverCatching { src.getSearchAnime(1, "a", AnimeFilterList()) }
            .getOrThrow()
        val items = page.animes
        rec.put("items_n", items.size)
        if (items.isEmpty()) {
            rec.put("android_state", "EMPTY_CATALOG")
            return
        }
        val first = items.first()
        rec.put("first_title", first.title.take(80))
        val titleLow = first.title.lowercase()
        val isAuthGate = items.size == 1 && (
            "login" in titleLow || "faça login" in titleLow || "faca login" in titleLow ||
                "sign in" in titleLow || "log in" in titleLow || "🔐" in titleLow
            )
        var eps = runCatching { src.getEpisodeList(first) }.getOrElse { err ->
            if (isAuthGate) {
                rec.put("android_state", "AUTH_REQUIRED_CONFIRMED").put("error_msg", first.title)
                return
            }
            throw err
        }
        if (eps.isEmpty()) {
            val seasons = runCatching { src.getSeasonList(first) }.getOrDefault(emptyList())
            if (seasons.isNotEmpty()) {
                eps = runCatching { src.getEpisodeList(seasons.first()) }.getOrDefault(emptyList())
            }
        }
        rec.put("ep_n", eps.size)
        if (eps.isEmpty()) {
            rec.put("android_state", if (isAuthGate) "AUTH_REQUIRED_CONFIRMED" else "EMPTY_EPISODES")
            return
        }
        val cands = if (eps.size > 1) listOf(eps.first(), eps.last()) else listOf(eps.first())
        var vids: List<Video> = emptyList()
        var lastErr: Throwable? = null
        for (ep in cands) {
            try {
                vids = fetchVideosSafe(src, ep)
                if (vids.isNotEmpty()) break
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        rec.put("vid_n", vids.size)
        when {
            vids.isNotEmpty() -> rec.put("android_state", "PASS_ANDROID")
            lastErr != null -> throw lastErr
            else -> rec.put("android_state", "EMPTY_VIDEOS")
        }
    }

    private suspend fun fetchVideosSafe(src: AnimeCatalogueSource, ep: SEpisode): List<Video> {
        val direct = runCatching { src.getVideoList(ep) }
        if (direct.isSuccess && direct.getOrNull().orEmpty().isNotEmpty()) {
            return direct.getOrNull().orEmpty()
        }
        val hosters = runCatching { src.getHosterList(ep) }.getOrDefault(emptyList())
        for (h in hosters.take(4)) {
            val hv = runCatching { src.getVideoList(h) }.getOrDefault(emptyList())
            if (hv.isNotEmpty()) {
                val resolved = hv.map { v ->
                    if (v.videoUrl.isNotBlank()) {
                        v
                    } else if (src is AnimeHttpSource) {
                        runCatching { src.resolveVideo(v) }.getOrNull() ?: v
                    } else {
                        v
                    }
                }
                if (resolved.any { it.videoUrl.isNotBlank() }) return resolved
            }
        }
        direct.exceptionOrNull()?.let {
            if (it.message?.contains("Not used", ignoreCase = true) != true) throw it
        }
        return emptyList()
    }

    private suspend fun auditMangaSource(src: CatalogueSource, rec: JSONObject) {
        val page = runCatching { src.getPopularManga(1) }
            .recoverCatching { src.getSearchManga(1, "a", FilterList()) }
            .getOrThrow()
        val items = page.mangas
        rec.put("items_n", items.size)
        if (items.isEmpty()) {
            rec.put("android_state", "EMPTY_CATALOG")
            return
        }
        val first = items.first()
        rec.put("first_title", first.title.take(80))
        val titleLow = first.title.lowercase()
        val isAuthGate = items.size == 1 && (
            "login" in titleLow || "faça login" in titleLow || "faca login" in titleLow ||
                "sign in" in titleLow || "log in" in titleLow || "🔐" in titleLow
            )
        val chs = runCatching {
            src.getMangaUpdate(first, emptyList(), fetchDetails = false, fetchChapters = true).chapters
        }.getOrElse { err ->
            if (isAuthGate) {
                rec.put("android_state", "AUTH_REQUIRED_CONFIRMED").put("error_msg", first.title)
                return
            }
            throw err
        }
        rec.put("ch_n", chs.size)
        if (chs.isEmpty()) {
            rec.put("android_state", if (isAuthGate) "AUTH_REQUIRED_CONFIRMED" else "EMPTY_CHAPTERS")
            return
        }
        val pgs = src.getPageList(chs.first())
        rec.put("pg_n", pgs.size)
        rec.put("android_state", if (pgs.isNotEmpty()) "PASS_ANDROID" else "EMPTY_PAGES")
    }

    private fun classifyAndroidError(cls: String, msg: String): String {
        val low = "$cls $msg".lowercase()
        return when {
            "configure e-mail" in low || "e-mail e senha" in low || "faça login" in low ||
                "faca login" in low || "login obrigatório" in low || "login necess" in low ||
                "log in" in low || "sign in" in low || "unauthorized" in low ||
                "http 401" in low || "http error 401" in low || "vip ativo" in low ||
                "acesso negado" in low || "discord" in low -> "AUTH_REQUIRED_CONFIRMED"
            "cloudflare" in low || "turnstile" in low || "captcha" in low ||
                "challenge" in low || "muitas tentativas" in low ||
                "bloqueia conexões" in low || "atualize o android system webview" in low ||
                "110200" in low -> "ANTIBOT_OR_CF_ANDROID"
            else -> "BROKEN_ON_ANDROID_CONFIRMED"
        }
    }

    private suspend fun runAnimesFhd3x5(extManager: ExtensionManager, outDir: File): File {
        val outFile = File(outDir, "android_animesfhd_3x5.json")
        val ext = extManager.installedExtensionsFlow.value.firstOrNull {
            it.pkgName == "eu.kanade.tachiyomi.animeextension.pt.animesfhd"
        }
        val src = ext?.sources?.firstOrNull() as? AnimeCatalogueSource
        if (src == null) {
            outFile.writeText(JSONObject().put("status", "REPROVADO").put("error", "AnimesFHD not loaded").toString(2))
            return outFile
        }
        val bleachRes = runCatching { src.getSearchAnime(1, "Bleach", AnimeFilterList()).animes }.getOrDefault(emptyList())
        val popRes = runCatching { src.getPopularAnime(1).animes }.getOrDefault(emptyList())
        val candidates = (bleachRes.take(2) + popRes.filter { p -> bleachRes.none { it.url == p.url } }).distinctBy { it.url }

        val worksArr = JSONArray()
        for (anime in candidates) {
            if (worksArr.length() >= 3) break
            val tEp0 = System.nanoTime()
            val eps = runCatching { src.getEpisodeList(anime) }.getOrDefault(emptyList())
            val epMs = (System.nanoTime() - tEp0) / 1_000_000.0
            if (eps.size < 5) continue
            val chosen = eps.reversed().take(5) // Ep 1..5 ascending order
            val epsArr = JSONArray()
            for (ep in chosen) {
                val tc0 = System.nanoTime()
                val coldVids = runCatching { fetchVideosSafe(src, ep) }.getOrDefault(emptyList())
                val coldMs = (System.nanoTime() - tc0) / 1_000_000.0
                val tw0 = System.nanoTime()
                val warmVids = runCatching { fetchVideosSafe(src, ep) }.getOrDefault(emptyList())
                val warmMs = (System.nanoTime() - tw0) / 1_000_000.0
                epsArr.put(
                    JSONObject()
                        .put("name", ep.name)
                        .put("url", ep.url)
                        .put("cold_ms", coldMs)
                        .put("cold_vids", coldVids.size)
                        .put("warm_ms", warmMs)
                        .put("warm_vids", warmVids.size),
                )
            }
            worksArr.put(
                JSONObject()
                    .put("title", anime.title)
                    .put("url", anime.url)
                    .put("episodes_total", eps.size)
                    .put("episodes_list_ms", epMs)
                    .put("sampled_5", epsArr),
            )
        }
        val payload = JSONObject()
            .put("status", if (worksArr.length() == 3) "APROVADO" else "INCOMPLETO")
            .put("works_tested", worksArr.length())
            .put("works", worksArr)
        outFile.writeText(payload.toString(2))
        logcat(LogPriority.INFO) { "[NoxExtParity] animesfhd_3x5 done works=${worksArr.length()}" }
        return outFile
    }

    private fun writeSnapshot(file: File, results: JSONArray, total: Int, complete: Boolean) {
        val payload = JSONObject()
            .put("complete", complete)
            .put("total_installed", total)
            .put("audited", results.length())
            .put("results", results)
        file.writeText(payload.toString(2))
    }
}
