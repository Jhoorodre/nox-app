package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupPrivateExtension
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.source.service.SourceManager

class BackupFastInspectAndIntegrityTest {

    private class MapPreferenceStore(initial: Map<String, Any?>) : PreferenceStore {
        private val backing = initial.toMutableMap()
        private val changes = MutableStateFlow(0)

        @Suppress("UNCHECKED_CAST")
        private fun <T> pref(key: String, defaultValue: T): Preference<T> = object : Preference<T> {
            override fun key(): String = key
            override fun get(): T = (backing[key] as? T) ?: defaultValue
            override fun set(value: T) {
                backing[key] = value
                changes.value += 1
            }
            override fun isSet(): Boolean = backing.containsKey(key)
            override fun delete() {
                backing.remove(key)
                changes.value += 1
            }
            override fun defaultValue(): T = defaultValue
            override fun changes(): Flow<T> = changes.map { get() }
            override fun stateIn(scope: CoroutineScope): StateFlow<T> =
                changes().stateIn(scope, SharingStarted.Eagerly, get())
        }

        override fun getString(key: String, defaultValue: String) = pref(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long) = pref(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int) = pref(key, defaultValue)
        override fun getFloat(key: String, defaultValue: Float) = pref(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean) = pref(key, defaultValue)
        override fun getStringSet(key: String, defaultValue: Set<String>) = pref(key, defaultValue)
        override fun <T> getObjectFromString(key: String, defaultValue: T, serializer: (T) -> String, deserializer: (String) -> T) = pref(key, defaultValue)
        override fun <T> getObjectFromInt(key: String, defaultValue: T, serializer: (T) -> Int, deserializer: (Int) -> T) = pref(key, defaultValue)
        override fun <T> getObjectSetFromStringSet(key: String, defaultValue: Set<T>, serializer: (T) -> String, deserializer: (String) -> T?) = pref(key, defaultValue)
        override fun getAll(): Map<String, *> = backing.toMap()
    }

    @Test
    fun `inspectStream counts entries sources trackers stores privateExts and skips heavy payloads`() {
        val proto = ProtoBuf
        val heavyBlob = ByteArray(128 * 1024) { 0x5A }
        val backup = Backup(
            backupManga = listOf(
                BackupManga(
                    source = 100L,
                    url = "/manga/1",
                    title = "Sample A",
                    chapters = List(50) { idx -> BackupChapter(url = "/ch/$idx", name = "Ch $idx") },
                    tracking = listOf(BackupTracking(syncId = 2, libraryId = 42L)),
                ),
                BackupManga(
                    source = 200L,
                    url = "/manga/2",
                    title = "Sample B",
                    tracking = listOf(BackupTracking(syncId = 1, libraryId = 99L)),
                ),
            ),
            backupCategories = listOf(BackupCategory(name = "Fav", order = 0L, id = 1L)),
            backupSources = listOf(
                BackupSource(name = "Src A", sourceId = 100L),
                BackupSource(name = "Src B", sourceId = 200L),
            ),
            backupPreferences = listOf(BackupPreference("pref_a", StringPreferenceValue("ok"))),
            backupExtensionStores = listOf(
                BackupExtensionStore(
                    indexUrl = "https://example.org/manga/index.pb",
                    name = "Manga Repo",
                    isLegacy = false,
                ),
            ),
            backupPrivateExtensions = listOf(
                BackupPrivateExtension(name = "sample.ext", data = heavyBlob),
            ),
        )
        val encoded = proto.encodeToByteArray(backup)
        val summary = TachibkWireDecoder(proto).inspectStream(
            source = Buffer().write(encoded),
            compressedBytes = encoded.size.toLong(),
        )
        assertTrue(summary.hasAnyKnownData)
        assertEquals(2, summary.totalEntries)
        assertEquals(1, summary.categoriesCount)
        assertEquals(2, summary.sources.size)
        assertEquals(listOf(2, 1), summary.trackerIds)
        assertEquals(1, summary.preferencesCount)
        assertEquals(1, summary.extensionStoresCount)
        assertEquals(1, summary.privateExtensionsCount)
        assertEquals(encoded.size.toLong(), summary.compressedBytes)
    }

    @Test
    fun `inspectStream rejects truncated protobuf payload`() {
        val proto = ProtoBuf
        val truncated = byteArrayOf(0x0A, 0x7F, 0x08, 0x01)
        assertThrows(Exception::class.java) {
            TachibkWireDecoder(proto).inspectStream(Buffer().write(truncated))
        }
    }

    @Test
    fun `PreferenceBackupCreator excludes ephemeral caches and hardware paths but keeps translation memory`() {
        val store = MapPreferenceStore(
            mapOf(
                "translation_cache_y7_abc" to setOf("old"),
                "translation_cache_y8_def" to setOf("cached"),
                "translation_cache_scopes_y12" to setOf("s1"),
                "translation_cache_scopes_y13" to setOf("s2"),
                "base_storage_directory" to "content://com.android.externalstorage/tree/old",
                "storage_dir" to "/storage/emulated/0/Nox",
                "pref_custom_background_gif_path" to "/data/user/0/old/bg.gif",
                "pref_custom_background_png_path" to "/data/user/0/old/bg.png",
                "nox_local_models_prompted_v1" to true,
                "translation_memory_abc" to setOf("gloss"),
                "translation_intelligence_scopes_y12" to setOf("scope"),
                "pref_library_columns_portrait_key" to 3,
            ),
        )
        val creator = PreferenceBackupCreator(
            sourceManager = mockk<SourceManager> {
                every { getAll() } returns emptyList()
                every { sources } returns flowOf(emptyList())
            },
            preferenceStore = store,
        )
        val keys = creator.createApp(includePrivatePreferences = false).map { it.key }.toSet()
        assertFalse(keys.contains("translation_cache_y7_abc"))
        assertFalse(keys.contains("translation_cache_y8_def"))
        assertFalse(keys.contains("translation_cache_scopes_y12"))
        assertFalse(keys.contains("translation_cache_scopes_y13"))
        assertFalse(keys.contains("base_storage_directory"))
        assertFalse(keys.contains("storage_dir"))
        assertFalse(keys.contains("pref_custom_background_gif_path"))
        assertFalse(keys.contains("pref_custom_background_png_path"))
        assertFalse(keys.contains("nox_local_models_prompted_v1"))
        assertTrue(keys.contains("translation_memory_abc"))
        assertTrue(keys.contains("translation_intelligence_scopes_y12"))
        assertTrue(keys.contains("pref_library_columns_portrait_key"))
    }
}
