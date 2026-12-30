package eu.kanade.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
enum class PersistedTranslationState {
    PENDING,
    PREPARING,
    EXTRACTING_OCR,
    TRANSLATING,
    RENDERING,
    FINALIZING,
    WAITING_NETWORK,
    WAITING_TRANSLATOR,
    WAITING_MODELS,
    PAUSED,
    PARTIALLY_COMPLETED,
    COMPLETED,
    SKIPPED_SAME_LANGUAGE,
    FAILED,
    CANCELLED,
    ;

    fun displayLabelPtBr(): String = when (this) {
        PENDING -> "Aguardando"
        PREPARING -> "Preparando"
        EXTRACTING_OCR -> "Reconhecendo texto"
        TRANSLATING -> "Traduzindo"
        RENDERING, FINALIZING -> "Renderizando"
        PAUSED -> "Pausado"
        WAITING_NETWORK -> "Aguardando conexão"
        WAITING_TRANSLATOR, WAITING_MODELS -> "Aguardando modelos"
        PARTIALLY_COMPLETED -> "Parcialmente concluído"
        COMPLETED, SKIPPED_SAME_LANGUAGE -> "Concluído"
        FAILED -> "Falhou"
        CANCELLED -> "Cancelado"
    }
}

@Serializable
data class PersistedTranslationJob(
    val chapterId: Long,
    val mangaId: Long,
    val mangaTitle: String,
    val chapterName: String,
    val scanlator: String?,
    val sourceId: Long,
    val fromLangName: String,
    val toLangName: String,
    val origin: String = "USER_ACTION",
    val state: PersistedTranslationState = PersistedTranslationState.PENDING,
    val completedPages: Set<Int> = emptySet(),
    val totalPages: Int = 0,
    val progressPercent: Int? = null,
    val resumeAtMs: Long? = null,
    val completedStagePages: Int = 0,
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val engineName: String = "",
    val priority: Int = 0,
    val orderIndex: Int = 0,
    val startedAtMs: Long? = null,
    val coverUrl: String? = null,
    val mangaUrl: String = "",
    val chapterNumber: Float = -1f,
)

/**
 * Atomic JSON-backed persistent translation queue storing granular chapter job states and per-page
 * checkpoints so restarts can resume without redoing already-finished pages.
 */
class TranslationQueueStore(private val queueFile: File) {

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private var cachedJobs: MutableList<PersistedTranslationJob>? = null
    private var cachedJobsById: HashMap<Long, PersistedTranslationJob>? = null

    private fun ensureLoadedLocked(): MutableList<PersistedTranslationJob> {
        cachedJobs?.let { return it }
        val loaded = if (!queueFile.isFile) {
            mutableListOf()
        } else {
            runCatching {
                val raw = queueFile.readText()
                if (raw.isBlank()) mutableListOf() else json.decodeFromString<List<PersistedTranslationJob>>(raw).toMutableList()
            }.getOrDefault(mutableListOf())
        }
        val byId = HashMap<Long, PersistedTranslationJob>(loaded.size.coerceAtLeast(16))
        loaded.forEach { byId[it.chapterId] = it }
        cachedJobs = loaded
        cachedJobsById = byId
        return loaded
    }

    fun loadAll(): List<PersistedTranslationJob> = synchronized(lock) {
        ensureLoadedLocked().toList()
    }

    fun findJob(chapterId: Long): PersistedTranslationJob? = synchronized(lock) {
        ensureLoadedLocked()
        cachedJobsById?.get(chapterId)
    }

    fun snapshotByChapterId(): Map<Long, PersistedTranslationJob> = synchronized(lock) {
        ensureLoadedLocked()
        cachedJobsById?.toMap().orEmpty()
    }

    fun upsert(job: PersistedTranslationJob) = synchronized(lock) {
        val list = ensureLoadedLocked()
        val idx = list.indexOfFirst { it.chapterId == job.chapterId }
        val stamped = job.copy(updatedAtMs = System.currentTimeMillis())
        if (idx >= 0) list[idx] = stamped else list.add(stamped)
        cachedJobsById?.put(stamped.chapterId, stamped)
        writeAtomic(list)
    }

    fun updateState(
        chapterId: Long,
        state: PersistedTranslationState,
        errorMessage: String? = null,
    ) = updateProgress(
        chapterId = chapterId,
        state = state,
        errorMessage = errorMessage,
        forceFlush = true,
    )

    fun updateProgress(
        chapterId: Long,
        state: PersistedTranslationState,
        completedStagePages: Int? = null,
        totalPages: Int? = null,
        progressPercent: Int? = null,
        resumeAtMs: Long? = null,
        errorMessage: String? = null,
        forceFlush: Boolean = true,
    ) = synchronized(lock) {
        val list = ensureLoadedLocked()
        val idx = list.indexOfFirst { it.chapterId == chapterId }
        if (idx >= 0) {
            val current = list[idx]
            val resolvedTotal = totalPages?.let { maxOf(current.totalPages, it) } ?: current.totalPages
            val resolvedStagePages = completedStagePages ?: current.completedStagePages
            val resolvedPercent = progressPercent ?: current.progressPercent
            if (current.state == state &&
                current.totalPages == resolvedTotal &&
                current.completedStagePages == resolvedStagePages &&
                current.progressPercent == resolvedPercent &&
                current.resumeAtMs == resumeAtMs &&
                current.errorMessage == errorMessage
            ) {
                return@synchronized
            }
            val updated = current.copy(
                state = state,
                totalPages = resolvedTotal,
                completedStagePages = resolvedStagePages,
                progressPercent = resolvedPercent,
                resumeAtMs = resumeAtMs,
                errorMessage = errorMessage,
                updatedAtMs = System.currentTimeMillis(),
            )
            list[idx] = updated
            cachedJobsById?.put(chapterId, updated)
            if (forceFlush || current.state != state || (resolvedStagePages % PAGE_CHECKPOINT_BATCH_SIZE == 0)) {
                writeAtomic(list)
            }
        }
    }

    fun markPageCompleted(chapterId: Long, pageIndex: Int, totalPages: Int) = synchronized(lock) {
        val list = ensureLoadedLocked()
        val idx = list.indexOfFirst { it.chapterId == chapterId }
        if (idx >= 0) {
            val existing = list[idx]
            val updatedTotal = maxOf(existing.totalPages, totalPages)
            val updated = existing.copy(
                completedPages = existing.completedPages + pageIndex,
                totalPages = updatedTotal,
                updatedAtMs = System.currentTimeMillis(),
            )
            list[idx] = updated
            cachedJobsById?.put(chapterId, updated)
            val shouldFlush = pageIndex == 0 ||
                (updatedTotal > 0 && pageIndex + 1 >= updatedTotal) ||
                ((pageIndex + 1) % PAGE_CHECKPOINT_BATCH_SIZE == 0)
            if (shouldFlush) {
                writeAtomic(list)
            }
        }
    }

    fun remove(chapterId: Long) = synchronized(lock) {
        val list = ensureLoadedLocked()
        if (list.removeAll { it.chapterId == chapterId }) {
            cachedJobsById?.remove(chapterId)
            writeAtomic(list)
        }
    }

    fun clearPendingAndPaused() = synchronized(lock) {
        val list = ensureLoadedLocked()
        if (list.removeAll { it.state != PersistedTranslationState.COMPLETED }) {
            val byId = HashMap<Long, PersistedTranslationJob>(list.size.coerceAtLeast(16))
            list.forEach { byId[it.chapterId] = it }
            cachedJobsById = byId
            writeAtomic(list)
        }
    }

    private companion object {
        const val PAGE_CHECKPOINT_BATCH_SIZE = 4
    }

    fun clearCompleted() = synchronized(lock) {
        val list = ensureLoadedLocked()
        if (list.removeAll { it.state == PersistedTranslationState.COMPLETED || it.state == PersistedTranslationState.SKIPPED_SAME_LANGUAGE }) {
            val byId = HashMap<Long, PersistedTranslationJob>(list.size.coerceAtLeast(16))
            list.forEach { byId[it.chapterId] = it }
            cachedJobsById = byId
            writeAtomic(list)
        }
    }

    fun moveJob(chapterId: Long, delta: Int) = synchronized(lock) {
        val list = ensureLoadedLocked()
        val idx = list.indexOfFirst { it.chapterId == chapterId }
        if (idx < 0) return@synchronized
        val target = (idx + delta).coerceIn(0, list.lastIndex)
        if (target == idx) return@synchronized
        val item = list.removeAt(idx)
        list.add(target, item)
        list.forEachIndexed { i, job -> list[i] = job.copy(orderIndex = i) }
        val byId = HashMap<Long, PersistedTranslationJob>(list.size.coerceAtLeast(16))
        list.forEach { byId[it.chapterId] = it }
        cachedJobsById = byId
        writeAtomic(list)
    }

    fun moveToTop(chapterId: Long) = synchronized(lock) {
        val list = ensureLoadedLocked()
        val idx = list.indexOfFirst { it.chapterId == chapterId }
        if (idx <= 0) return@synchronized
        val item = list.removeAt(idx).copy(priority = (list.maxOfOrNull { it.priority } ?: 0) + 1)
        list.add(0, item)
        list.forEachIndexed { i, job -> list[i] = job.copy(orderIndex = i) }
        val byId = HashMap<Long, PersistedTranslationJob>(list.size.coerceAtLeast(16))
        list.forEach { byId[it.chapterId] = it }
        cachedJobsById = byId
        writeAtomic(list)
    }

    fun reorderBy(comparator: Comparator<PersistedTranslationJob>) = synchronized(lock) {
        val list = ensureLoadedLocked()
        list.sortWith(comparator)
        list.forEachIndexed { i, job -> list[i] = job.copy(orderIndex = i) }
        val byId = HashMap<Long, PersistedTranslationJob>(list.size.coerceAtLeast(16))
        list.forEach { byId[it.chapterId] = it }
        cachedJobsById = byId
        writeAtomic(list)
    }

    fun retryFailed(): Int = synchronized(lock) {
        val list = ensureLoadedLocked()
        var count = 0
        for (i in list.indices) {
            if (list[i].state == PersistedTranslationState.FAILED || list[i].state == PersistedTranslationState.CANCELLED) {
                val updated = list[i].copy(
                    state = PersistedTranslationState.PENDING,
                    errorMessage = null,
                    resumeAtMs = null,
                    updatedAtMs = System.currentTimeMillis(),
                )
                list[i] = updated
                cachedJobsById?.put(updated.chapterId, updated)
                count++
            }
        }
        if (count > 0) writeAtomic(list)
        count
    }

    fun resumeIncomplete(): Int = synchronized(lock) {
        val list = ensureLoadedLocked()
        var count = 0
        for (i in list.indices) {
            if (list[i].state == PersistedTranslationState.PARTIALLY_COMPLETED ||
                list[i].state == PersistedTranslationState.PAUSED ||
                list[i].state == PersistedTranslationState.WAITING_MODELS
            ) {
                val updated = list[i].copy(
                    state = PersistedTranslationState.PENDING,
                    resumeAtMs = null,
                    updatedAtMs = System.currentTimeMillis(),
                )
                list[i] = updated
                cachedJobsById?.put(updated.chapterId, updated)
                count++
            }
        }
        if (count > 0) writeAtomic(list)
        count
    }

    fun pauseAll(): Int = synchronized(lock) {
        val list = ensureLoadedLocked()
        var count = 0
        for (i in list.indices) {
            val st = list[i].state
            if (st == PersistedTranslationState.PENDING ||
                st == PersistedTranslationState.PREPARING ||
                st == PersistedTranslationState.EXTRACTING_OCR ||
                st == PersistedTranslationState.TRANSLATING ||
                st == PersistedTranslationState.RENDERING ||
                st == PersistedTranslationState.WAITING_NETWORK
            ) {
                val updated = list[i].copy(state = PersistedTranslationState.PAUSED, updatedAtMs = System.currentTimeMillis())
                list[i] = updated
                cachedJobsById?.put(updated.chapterId, updated)
                count++
            }
        }
        if (count > 0) writeAtomic(list)
        count
    }

    fun cancelAllActive(): Int = synchronized(lock) {
        val list = ensureLoadedLocked()
        var count = 0
        for (i in list.indices) {
            if (list[i].state != PersistedTranslationState.COMPLETED &&
                list[i].state != PersistedTranslationState.SKIPPED_SAME_LANGUAGE &&
                list[i].state != PersistedTranslationState.CANCELLED
            ) {
                val updated = list[i].copy(state = PersistedTranslationState.CANCELLED, updatedAtMs = System.currentTimeMillis())
                list[i] = updated
                cachedJobsById?.put(updated.chapterId, updated)
                count++
            }
        }
        if (count > 0) writeAtomic(list)
        count
    }

    fun resumableJobs(): List<PersistedTranslationJob> = loadAll().filter {
        it.state == PersistedTranslationState.PENDING ||
            it.state == PersistedTranslationState.PREPARING ||
            it.state == PersistedTranslationState.EXTRACTING_OCR ||
            it.state == PersistedTranslationState.TRANSLATING ||
            it.state == PersistedTranslationState.RENDERING ||
            it.state == PersistedTranslationState.FINALIZING ||
            it.state == PersistedTranslationState.WAITING_NETWORK ||
            it.state == PersistedTranslationState.WAITING_TRANSLATOR ||
            it.state == PersistedTranslationState.WAITING_MODELS ||
            it.state == PersistedTranslationState.PARTIALLY_COMPLETED ||
            it.state == PersistedTranslationState.PAUSED
    }

    private fun writeAtomic(list: List<PersistedTranslationJob>) {
        queueFile.parentFile?.mkdirs()
        val tmp = File(queueFile.parentFile, "${queueFile.name}.tmp")
        tmp.writeText(json.encodeToString(list))
        try {
            Files.move(
                tmp.toPath(),
                queueFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Throwable) {
            tmp.copyTo(queueFile, overwrite = true)
            tmp.delete()
        }
    }
}
