package eu.kanade.translation.language

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
enum class ChapterLanguageCacheDecision {
    SKIPPED_SAME_LANGUAGE,
    NEEDS_TRANSLATION,
    INCONCLUSIVE,
}

@Serializable
data class ChapterLanguageCacheEntry(
    val chapterId: Long,
    val contentFingerprint: String,
    val targetLangCode: String,
    val detectorVersion: Int = ChapterLanguageDetector.DETECTOR_VERSION,
    val detectedLangCode: String = "",
    val confidence: Float = 0f,
    val decision: ChapterLanguageCacheDecision = ChapterLanguageCacheDecision.INCONCLUSIVE,
    val forcedOverride: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Atomic JSON-backed cache for chapter language detection results, keyed by
 * `(chapterId, contentFingerprint, targetLangCode, detectorVersion)` so unchanged chapters are
 * never re-sampled or re-OCR'd unnecessarily, while allowing explicit per-chapter reset/override.
 */
class ChapterLanguageCacheStore(private val cacheFile: File) {

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private var entriesByKey: LinkedHashMap<String, ChapterLanguageCacheEntry>? = null

    private fun entryKey(chapterId: Long, targetLangCode: String): String {
        val normTarget = ChapterLanguageDetector.normalizeCode(targetLangCode)
        return "$chapterId::$normTarget"
    }

    private fun ensureLoadedLocked(): LinkedHashMap<String, ChapterLanguageCacheEntry> {
        entriesByKey?.let { return it }
        val loaded = LinkedHashMap<String, ChapterLanguageCacheEntry>()
        if (cacheFile.isFile) {
            runCatching {
                val raw = cacheFile.readText()
                if (raw.isNotBlank()) {
                    json.decodeFromString<List<ChapterLanguageCacheEntry>>(raw).forEach { e ->
                        loaded[entryKey(e.chapterId, e.targetLangCode)] = e
                    }
                }
            }
        }
        entriesByKey = loaded
        return loaded
    }

    fun get(
        chapterId: Long,
        contentFingerprint: String,
        targetLangCode: String,
    ): ChapterLanguageCacheEntry? = synchronized(lock) {
        val map = ensureLoadedLocked()
        val entry = map[entryKey(chapterId, targetLangCode)] ?: return null
        if (entry.detectorVersion != ChapterLanguageDetector.DETECTOR_VERSION) return null
        if (entry.contentFingerprint.isNotEmpty() &&
            contentFingerprint.isNotEmpty() &&
            entry.contentFingerprint != contentFingerprint
        ) {
            return null
        }
        return entry
    }

    fun getLatestForChapter(chapterId: Long, targetLangCode: String): ChapterLanguageCacheEntry? = synchronized(lock) {
        ensureLoadedLocked()[entryKey(chapterId, targetLangCode)]
            ?.takeIf { it.detectorVersion == ChapterLanguageDetector.DETECTOR_VERSION }
    }

    fun isSkippedSameLanguage(chapterId: Long, targetLangCode: String): Boolean {
        val entry = getLatestForChapter(chapterId, targetLangCode) ?: return false
        return !entry.forcedOverride && entry.decision == ChapterLanguageCacheDecision.SKIPPED_SAME_LANGUAGE
    }

    fun isForcedOverride(chapterId: Long, targetLangCode: String): Boolean {
        return getLatestForChapter(chapterId, targetLangCode)?.forcedOverride == true
    }

    fun put(entry: ChapterLanguageCacheEntry) = synchronized(lock) {
        val map = ensureLoadedLocked()
        val normTarget = ChapterLanguageDetector.normalizeCode(entry.targetLangCode)
        val stamped = entry.copy(
            targetLangCode = normTarget,
            detectorVersion = ChapterLanguageDetector.DETECTOR_VERSION,
            updatedAtMs = System.currentTimeMillis(),
        )
        val k = entryKey(stamped.chapterId, normTarget)
        map.remove(k)
        map[k] = stamped
        while (map.size > MAX_ENTRIES) {
            val eldest = map.entries.firstOrNull()?.key ?: break
            map.remove(eldest)
        }
        writeAtomic(map.values.toList())
    }

    fun markForceTranslate(chapterId: Long, targetLangCode: String, contentFingerprint: String = "") {
        val existing = getLatestForChapter(chapterId, targetLangCode)
        put(
            ChapterLanguageCacheEntry(
                chapterId = chapterId,
                contentFingerprint = contentFingerprint.ifBlank { existing?.contentFingerprint.orEmpty() },
                targetLangCode = targetLangCode,
                detectedLangCode = existing?.detectedLangCode.orEmpty(),
                confidence = existing?.confidence ?: 0f,
                decision = existing?.decision ?: ChapterLanguageCacheDecision.INCONCLUSIVE,
                forcedOverride = true,
            ),
        )
    }

    fun resetChapter(chapterId: Long) = synchronized(lock) {
        val map = ensureLoadedLocked()
        val removed = map.entries.removeAll { it.value.chapterId == chapterId }
        if (removed) writeAtomic(map.values.toList())
    }

    private fun writeAtomic(list: List<ChapterLanguageCacheEntry>) {
        cacheFile.parentFile?.mkdirs()
        val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
        tmp.writeText(json.encodeToString(list))
        try {
            Files.move(
                tmp.toPath(),
                cacheFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Throwable) {
            tmp.copyTo(cacheFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private const val MAX_ENTRIES = 2_000
        private const val FILE_NAME = "chapter_language_cache_v1.json"

        @Volatile
        private var sharedInstance: ChapterLanguageCacheStore? = null

        fun defaultInstance(context: Context): ChapterLanguageCacheStore {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: ChapterLanguageCacheStore(
                    File(context.filesDir, FILE_NAME),
                ).also { sharedInstance = it }
            }
        }
    }
}
