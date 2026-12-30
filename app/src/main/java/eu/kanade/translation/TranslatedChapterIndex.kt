package eu.kanade.translation

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.translation.data.TranslationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class WorkTranslationStatus {
    NONE,
    PARTIAL,
    FULL,
    PENDING,
    FAILED,
}

data class VerifiedMangaTranslationInfo(
    val mangaId: Long,
    val translatedChapterCount: Int,
    val partialChapterCount: Int,
    val totalKnownChapters: Int,
    val availableLanguages: Set<String>,
    val bytesOnDisk: Long,
    val status: WorkTranslationStatus,
    val hasPendingJob: Boolean = false,
    val hasFailedJob: Boolean = false,
) {
    val hasAnyValidTranslation: Boolean
        get() = translatedChapterCount > 0 || partialChapterCount > 0
}

/**
 * Disk-verified offline translation index for Issue #111 §22.5.
 * Never trusts stale DB flags or orphan cache records: a work is only marked translated when
 * at least one non-empty valid translation archive/rendered chapter exists on disk.
 */
object TranslatedChapterIndex {

    private val byMangaId = ConcurrentHashMap<Long, VerifiedMangaTranslationInfo>()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()
    private val revCounter = AtomicLong(0L)

    fun invalidate(mangaId: Long? = null) {
        if (mangaId != null) {
            byMangaId.remove(mangaId)
        } else {
            byMangaId.clear()
        }
        _revision.value = revCounter.incrementAndGet()
    }

    fun getCached(mangaId: Long): VerifiedMangaTranslationInfo? = byMangaId[mangaId]

    fun hasValidTranslatedFile(context: Context, mangaTitle: String, sourceId: Long): Boolean {
        val provider = runCatching { Injekt.get<TranslationProvider>() }.getOrNull() ?: return false
        val sourceManager = runCatching { Injekt.get<SourceManager>() }.getOrNull() ?: return false
        val source = sourceManager.get(sourceId) ?: return false
        val dir = provider.findMangaDir(mangaTitle, source) ?: return false
        return dir.listFiles()?.any { child ->
            (child.isFile && child.length() > 0L) ||
                (child.isDirectory && child.listFiles()?.any { f -> f.isFile && f.length() > 0L } == true)
        } == true
    }

    fun scanManga(
        context: Context,
        mangaId: Long,
        mangaTitle: String,
        sourceId: Long,
        totalChapters: Int,
        fallbackTargetLang: String = "",
    ): VerifiedMangaTranslationInfo {
        val provider = runCatching { Injekt.get<TranslationProvider>() }.getOrNull()
        val sourceManager = runCatching { Injekt.get<SourceManager>() }.getOrNull()
        val queueJobs = runCatching {
            TranslationQueueStore(File(context.filesDir, "translation_queue.json")).loadAll()
                .filter { it.mangaId == mangaId }
        }.getOrDefault(emptyList())
        val hasPending = queueJobs.any {
            it.state == PersistedTranslationState.PENDING ||
                it.state == PersistedTranslationState.PREPARING ||
                it.state == PersistedTranslationState.EXTRACTING_OCR ||
                it.state == PersistedTranslationState.TRANSLATING ||
                it.state == PersistedTranslationState.RENDERING ||
                it.state == PersistedTranslationState.WAITING_NETWORK ||
                it.state == PersistedTranslationState.WAITING_MODELS ||
                it.state == PersistedTranslationState.PAUSED
        }
        val hasFailed = queueJobs.any { it.state == PersistedTranslationState.FAILED }
        val langs = mutableSetOf<String>()
        queueJobs.forEach {
            if (it.state == PersistedTranslationState.COMPLETED && it.toLangName.isNotBlank()) {
                langs.add(it.toLangName.lowercase())
            }
        }

        var fullCount = 0
        var partialCount = 0
        var bytes = 0L

        val source = sourceManager?.get(sourceId)
        val mangaDir: UniFile? = if (provider != null && source != null) {
            provider.findMangaDir(mangaTitle, source)
        } else {
            null
        }
        mangaDir?.listFiles()?.forEach { child ->
            if (child.isFile && child.length() > 0L && !child.name.orEmpty().endsWith(".tmp")) {
                fullCount++
                bytes += child.length()
                extractLangHintFromName(child.name.orEmpty())?.let { langs.add(it) }
            } else if (child.isDirectory) {
                val pages = child.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
                if (pages.isNotEmpty()) {
                    bytes += pages.sumOf { it.length() }
                    val matchingJob = queueJobs.find {
                        child.name.orEmpty().contains(it.chapterName, ignoreCase = true)
                    }
                    if (matchingJob != null && matchingJob.totalPages > 0 && pages.size < matchingJob.totalPages) {
                        partialCount++
                    } else {
                        fullCount++
                    }
                    extractLangHintFromName(child.name.orEmpty())?.let { langs.add(it) }
                }
            }
        }
        if (langs.isEmpty() && (fullCount > 0 || partialCount > 0) && fallbackTargetLang.isNotBlank()) {
            langs.add(fallbackTargetLang.lowercase())
        }
        val status = when {
            fullCount > 0 && totalChapters > 0 && fullCount >= totalChapters -> WorkTranslationStatus.FULL
            fullCount > 0 || partialCount > 0 -> WorkTranslationStatus.PARTIAL
            hasFailed -> WorkTranslationStatus.FAILED
            hasPending -> WorkTranslationStatus.PENDING
            else -> WorkTranslationStatus.NONE
        }
        val info = VerifiedMangaTranslationInfo(
            mangaId = mangaId,
            translatedChapterCount = fullCount,
            partialChapterCount = partialCount,
            totalKnownChapters = totalChapters,
            availableLanguages = langs,
            bytesOnDisk = bytes,
            status = status,
            hasPendingJob = hasPending,
            hasFailedJob = hasFailed,
        )
        byMangaId[mangaId] = info
        return info
    }

    private fun extractLangHintFromName(name: String): String? {
        val m = Regex("""\[([a-z]{2}(?:-[A-Za-z]{2})?)\]""").find(name) ?: return null
        return m.groupValues[1].lowercase()
    }
}
