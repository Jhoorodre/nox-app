package eu.kanade.tachiyomi.extension.novel.translation

import eu.kanade.translation.language.ChapterLanguageDetector
import java.util.Collections

/**
 * Fast, zero-network local language detector for novel chapters delegating classification to the
 * shared [ChapterLanguageDetector] engine and caching detected ISO codes by `(chapterId, contentHash)`.
 */
internal object NovelLanguageDetector {

    private const val MAX_CACHE_ENTRIES = 128

    private val detectedByKey: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(MAX_CACHE_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
                return size > MAX_CACHE_ENTRIES
            }
        },
    )

    fun detectChapterLanguage(
        chapterId: Long,
        rawText: String,
        sourceHint: String? = null,
    ): String {
        val contentKey = "$chapterId::${rawText.length}::${rawText.take(256).hashCode()}"
        if (chapterId > 0L) {
            detectedByKey[contentKey]?.let { return it }
        }
        val detected = detectFromText(rawText, sourceHint)
        if (chapterId > 0L && detected.isNotBlank()) {
            detectedByKey[contentKey] = detected
        }
        return detected
    }

    fun clearCache(chapterId: Long? = null) {
        if (chapterId == null) {
            detectedByKey.clear()
        } else {
            val prefix = "$chapterId::"
            synchronized(detectedByKey) {
                detectedByKey.keys.removeAll { it.startsWith(prefix) }
            }
        }
    }

    fun normalizeCode(code: String?): String = ChapterLanguageDetector.normalizeCode(code)

    fun isSameLanguage(sourceCode: String?, targetCode: String?): Boolean {
        return ChapterLanguageDetector.isSameLanguage(sourceCode, targetCode)
    }

    fun detectFromText(rawText: String, sourceHint: String? = null): String {
        val res = ChapterLanguageDetector.detectFromText(rawText, sourceHint)
        if (!res.isInconclusive && res.langCode.isNotEmpty()) {
            return res.langCode
        }
        return normalizeCode(sourceHint).ifEmpty { "en" }
    }
}
