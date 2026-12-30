package eu.kanade.translation

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

@Serializable
enum class TranslationHistoryResult {
    COMPLETED,
    PARTIAL,
    FAILED,
    CANCELLED,
    SKIPPED,
    ;

    fun labelPtBr(): String = when (this) {
        COMPLETED -> "Concluído"
        PARTIAL -> "Parcial"
        FAILED -> "Falhou"
        CANCELLED -> "Cancelado"
        SKIPPED -> "Ignorado"
    }
}

@Serializable
data class TranslationHistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val mangaId: Long,
    val mangaTitle: String,
    val chapterId: Long,
    val chapterName: String,
    val fromLang: String,
    val toLang: String,
    val engineName: String = "",
    val pagesCompleted: Int = 0,
    val totalPages: Int = 0,
    val result: TranslationHistoryResult = TranslationHistoryResult.COMPLETED,
    val errorMessage: String? = null,
    val durationMs: Long = 0L,
    val finishedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Atomic JSON-backed history for completed/failed/cancelled translation runs (Issue #111 §22.7).
 * Removing or clearing history entries NEVER deletes translated chapter files from disk.
 */
class TranslationHistoryStore(private val historyFile: File) {

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val _entries = MutableStateFlow<List<TranslationHistoryEntry>>(emptyList())
    val entriesFlow: StateFlow<List<TranslationHistoryEntry>> = _entries.asStateFlow()
    private var loaded = false

    private fun ensureLoadedLocked(): MutableList<TranslationHistoryEntry> {
        if (!loaded) {
            val list = if (!historyFile.isFile) {
                mutableListOf()
            } else {
                runCatching {
                    val raw = historyFile.readText()
                    if (raw.isBlank()) mutableListOf() else json.decodeFromString<List<TranslationHistoryEntry>>(raw).toMutableList()
                }.getOrDefault(mutableListOf())
            }
            _entries.value = list.sortedByDescending { it.finishedAtMs }
            loaded = true
            return list
        }
        return _entries.value.toMutableList()
    }

    fun loadAll(): List<TranslationHistoryEntry> = synchronized(lock) {
        ensureLoadedLocked().sortedByDescending { it.finishedAtMs }
    }

    fun record(entry: TranslationHistoryEntry) = synchronized(lock) {
        val list = ensureLoadedLocked()
        list.add(0, entry)
        val trimmed = list.sortedByDescending { it.finishedAtMs }.take(MAX_ENTRIES)
        _entries.value = trimmed
        writeAtomic(trimmed)
    }

    fun remove(id: String) = synchronized(lock) {
        val list = ensureLoadedLocked()
        if (list.removeAll { it.id == id }) {
            _entries.value = list.sortedByDescending { it.finishedAtMs }
            writeAtomic(_entries.value)
        }
    }

    fun clearAll() = synchronized(lock) {
        _entries.value = emptyList()
        loaded = true
        writeAtomic(emptyList())
    }

    private fun writeAtomic(list: List<TranslationHistoryEntry>) {
        historyFile.parentFile?.mkdirs()
        val tmp = File(historyFile.parentFile, "${historyFile.name}.tmp")
        tmp.writeText(json.encodeToString(list))
        try {
            Files.move(
                tmp.toPath(),
                historyFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Throwable) {
            tmp.copyTo(historyFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private const val MAX_ENTRIES = 1000

        @Volatile
        private var instance: TranslationHistoryStore? = null

        fun defaultInstance(context: Context): TranslationHistoryStore {
            return instance ?: synchronized(this) {
                instance ?: TranslationHistoryStore(
                    File(context.applicationContext.filesDir, "translation_history.json"),
                ).also { instance = it }
            }
        }
    }
}
