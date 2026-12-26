package eu.kanade.translation

import eu.kanade.tachiyomi.extension.novel.translation.NovelBatchQueueItem
import eu.kanade.tachiyomi.extension.novel.translation.NovelBatchQueueStatus
import eu.kanade.tachiyomi.extension.novel.translation.NovelTranslationBatchQueue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.translation.TranslationPreferences
import java.io.File

class Adendo08AutoTranslateAndBatchDeleteTest {

    private fun mutableStore(): PreferenceStore {
        val data = mutableMapOf<String, Any>()
        return object : PreferenceStore {
            override fun getString(key: String, defaultValue: String): Preference<String> = pref(key, defaultValue)
            override fun getLong(key: String, defaultValue: Long): Preference<Long> = pref(key, defaultValue)
            override fun getInt(key: String, defaultValue: Int): Preference<Int> = pref(key, defaultValue)
            override fun getFloat(key: String, defaultValue: Float): Preference<Float> = pref(key, defaultValue)
            override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> = pref(key, defaultValue)
            override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> = pref(key, defaultValue)
            override fun <T> getObjectFromString(key: String, defaultValue: T, serializer: (T) -> String, deserializer: (String) -> T): Preference<T> = pref(key, defaultValue)
            override fun <T> getObjectFromInt(key: String, defaultValue: T, serializer: (T) -> Int, deserializer: (Int) -> T): Preference<T> = pref(key, defaultValue)
            override fun <T> getObjectSetFromStringSet(key: String, defaultValue: Set<T>, serializer: (T) -> String, deserializer: (String) -> T?): Preference<Set<T>> = pref(key, defaultValue)
            override fun getAll(): Map<String, *> = data.toMap()
            @Suppress("UNCHECKED_CAST")
            private fun <T> pref(key: String, defaultValue: T): Preference<T> = object : Preference<T> {
                override fun key(): String = key
                override fun get(): T = (data[key] as? T) ?: defaultValue
                override fun isSet(): Boolean = data.containsKey(key)
                override fun delete() { data.remove(key) }
                override fun defaultValue(): T = defaultValue
                override fun changes(): kotlinx.coroutines.flow.Flow<T> = kotlinx.coroutines.flow.flowOf(get())
                override fun stateIn(scope: kotlinx.coroutines.CoroutineScope): kotlinx.coroutines.flow.StateFlow<T> =
                    kotlinx.coroutines.flow.MutableStateFlow(get())
                override fun set(value: T) { data[key] = value as Any }
            }
        }
    }

    @Test
    fun `defaults are disabled on clean install and preserve explicit user choices`() {
        val cleanPrefs = TranslationPreferences(InMemoryPreferenceStore())
        cleanPrefs.ensureAdendo08AutoTranslateDefaultsMigrated()
        assertFalse(cleanPrefs.autoTranslateAfterDownload().get())
        assertFalse(cleanPrefs.liveTranslateOnline().get())
        assertFalse(cleanPrefs.autoTranslateNovels().get())

        val explicitPrefs = TranslationPreferences(mutableStore())
        explicitPrefs.autoTranslateAfterDownload().set(true)
        explicitPrefs.liveTranslateOnline().set(true)
        explicitPrefs.autoTranslateNovels().set(true)
        explicitPrefs.ensureAdendo08AutoTranslateDefaultsMigrated()
        assertTrue(explicitPrefs.autoTranslateAfterDownload().get())
        assertTrue(explicitPrefs.liveTranslateOnline().get())
        assertTrue(explicitPrefs.autoTranslateNovels().get())
    }

    @Test
    fun `all four live and download combinations remain independent and manual stays allowed`() {
        for (live in listOf(false, true)) {
            for (dl in listOf(false, true)) {
                val prefs = TranslationPreferences(mutableStore())
                prefs.liveTranslateOnline().set(live)
                prefs.autoTranslateAfterDownload().set(dl)
                assertEquals(live, prefs.liveTranslateOnline().get())
                assertEquals(dl, prefs.autoTranslateAfterDownload().get())

                val autoDecision = AutoTranslateDownloadPolicy.evaluate(
                    origin = TranslationRequestOrigin.DOWNLOAD_COMPLETION,
                    sourceLangRaw = "en",
                    targetLangRaw = "PORTUGUESE",
                    globalEnabled = prefs.autoTranslateAfterDownload().get(),
                    allowedSourceLanguages = emptySet(),
                    perSourceRule = AutoTranslateDownloadPolicy.RULE_GLOBAL,
                    perMangaRule = AutoTranslateDownloadPolicy.RULE_ALWAYS,
                    legacyPerMangaEnabled = true,
                    onlyWifi = false,
                    onlyCharging = false,
                    isWifiConnected = true,
                    isCharging = true,
                )
                assertEquals(dl, autoDecision.shouldTranslate)

                val manualDecision = AutoTranslateDownloadPolicy.evaluate(
                    origin = TranslationRequestOrigin.USER_ACTION,
                    sourceLangRaw = "en",
                    targetLangRaw = "PORTUGUESE",
                    globalEnabled = prefs.autoTranslateAfterDownload().get(),
                    allowedSourceLanguages = emptySet(),
                    perSourceRule = AutoTranslateDownloadPolicy.RULE_NEVER,
                    perMangaRule = AutoTranslateDownloadPolicy.RULE_NEVER,
                    legacyPerMangaEnabled = false,
                    onlyWifi = false,
                    onlyCharging = false,
                    isWifiConnected = false,
                    isCharging = false,
                )
                assertTrue(manualDecision.shouldTranslate)
            }
        }
    }

    @Test
    fun `novel batch queue cancels pending automatic jobs while preserving manual ones`() {
        val tmp = File.createTempFile("nox_ad8_nq_", ".json")
        try {
            val q = NovelTranslationBatchQueue(tmp)
            q.enqueue(
                NovelBatchQueueItem(
                    chapterId = 101L,
                    mangaId = 1L,
                    chapterName = "Ch 1",
                    seriesTitle = "LN",
                    targetLang = "pt",
                    engineName = "GOOGLE",
                    automatic = true,
                ),
            )
            q.enqueue(
                NovelBatchQueueItem(
                    chapterId = 102L,
                    mangaId = 1L,
                    chapterName = "Ch 2",
                    seriesTitle = "LN",
                    targetLang = "pt",
                    engineName = "GOOGLE",
                    automatic = false,
                ),
            )
            val cancelled = q.cancelPendingAutomatic()
            assertEquals(1, cancelled)
            assertEquals(NovelBatchQueueStatus.CANCELLED, q.items.value.first { it.chapterId == 101L }.status)
            assertEquals(NovelBatchQueueStatus.PENDING, q.items.value.first { it.chapterId == 102L }.status)
        } finally {
            tmp.delete()
        }
    }
}
