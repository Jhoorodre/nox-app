package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * Two devices sharing one remote object, an unreadable remote object and secrets in backups.
 * The server is an OkHttp interceptor honouring ETag, If-Match and If-None-Match.
 */
class SyncBackendRegressionTest {

    private val proto = ProtoBuf

    @Test
    fun `webdav syncs after another device published`() = twoDevices("webdav")

    @Test
    fun `syncyomi syncs after another device published`() = twoDevices("syncyomi")

    @Test
    fun `webdav never overwrites an unreadable remote file`() = unreadableRemote("webdav")

    @Test
    fun `s3 never overwrites an unreadable remote object`() = unreadableRemote("s3")

    @Test
    fun `syncyomi never overwrites an unreadable remote payload`() = unreadableRemote("syncyomi")

    @Test
    fun `credentials are private preferences`() {
        val preferences = SyncPreferences(MapStore())
        val keys = listOf(
            preferences.webDavPassword(),
            preferences.syncYomiToken(),
            preferences.s3AccessKey(),
            preferences.s3SecretKey(),
        ).map { it.key() } + listOf(
            "nox_discord_oauth_token", "nox_discord_accounts_v1", "translation_grok_api_key",
            "ocr_pc_server_password", "ocr_space_api_key", "deepseek_api_key", "azure_translator_api_key",
            "custom_openai_api_key", "libretranslate_api_key", "ocr_gemini_api_key",
        )
        assertEquals(emptyList<String>(), keys.filterNot { Preference.isPrivate(it) })
    }

    private fun twoDevices(kind: String) {
        val remote = Remote()
        val a = preferences()
        val b = preferences()
        runBlocking {
            service(kind, a, remote).doSync(backup("x"))
            service(kind, b, remote).doSync(backup("y"))
            service(kind, a, remote).doSync(backup("x", "z"))
        }
        val urls = proto.decodeFromByteArray(Backup.serializer(), remote.bytes!!).backupManga.map { it.url }
        assertEquals(setOf("x", "y", "z"), urls.toSet())
    }

    private fun unreadableRemote(kind: String) {
        val original = byteArrayOf(0x0A, 0x7F, 1, 2, 3) // truncated protobuf
        val remote = Remote().apply {
            bytes = original
            version = 1
        }
        runCatching { runBlocking { service(kind, preferences(), remote).doSync(backup("local")) } }
        assertArrayEquals(original, remote.bytes)
    }

    private fun backup(vararg urls: String) =
        Backup(backupManga = urls.map { BackupManga(source = 1L, url = it) })

    private fun preferences() = SyncPreferences(MapStore()).also {
        it.webDavUrl().set(URL)
        it.webDavUsername().set("u")
        it.webDavPassword().set("p")
        it.syncYomiHost().set(URL)
        it.syncYomiToken().set("t")
        it.s3Endpoint().set(URL)
        it.s3Bucket().set("b")
        it.s3AccessKey().set("a")
        it.s3SecretKey().set("s")
    }

    private fun service(kind: String, preferences: SyncPreferences, remote: Remote): SyncService {
        val client = OkHttpClient.Builder().addInterceptor { chain -> remote.answer(chain.request()) }.build()
        return when (kind) {
            "webdav" -> WebDavSyncService(preferences, client, proto)
            "syncyomi" -> SyncYomiSyncService(preferences, client, proto)
            else -> S3SyncService(preferences, client, proto)
        }
    }

    private class Remote {
        var bytes: ByteArray? = null
        var version = 0

        fun answer(request: okhttp3.Request): Response {
            var code = 201
            var body = ByteArray(0)
            val current = "v$version"
            when (request.method) {
                "GET" -> when {
                    bytes == null -> code = 404
                    request.header("If-None-Match")?.trim('"') == current -> code = 304
                    else -> {
                        code = 200
                        body = bytes!!
                    }
                }
                "PUT" -> {
                    val match = request.header("If-Match")
                    if (match != null && match.trim('"') != current) {
                        code = 412
                    } else {
                        bytes = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
                        version++
                        code = 200
                    }
                }
            }
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .header("ETag", "\"v$version\"")
                .body(body.toResponseBody())
                .build()
        }
    }

    /** [InMemoryPreferenceStore] does not keep values between lookups, so this one does. */
    private class MapStore(
        private val base: PreferenceStore = InMemoryPreferenceStore(),
    ) : PreferenceStore by base {
        private val data = mutableMapOf<String, Any>()

        private fun <T : Any> preference(key: String, default: T) = object : Preference<T> {
            override fun key() = key

            @Suppress("UNCHECKED_CAST")
            override fun get(): T = data[key] as T? ?: default
            override fun set(value: T) {
                data[key] = value
            }
            override fun isSet() = data.containsKey(key)
            override fun delete() {
                data.remove(key)
            }
            override fun defaultValue() = default
            override fun changes() = kotlinx.coroutines.flow.flowOf(get())
            override fun stateIn(scope: kotlinx.coroutines.CoroutineScope) =
                kotlinx.coroutines.flow.MutableStateFlow(get())
        }

        override fun getString(key: String, defaultValue: String) = preference(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int) = preference(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long) = preference(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean) = preference(key, defaultValue)
    }

    private companion object {
        const val URL = "http://localhost:9"
    }
}
