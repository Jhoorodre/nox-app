package eu.kanade.tachiyomi.network

import com.sun.net.httpserver.HttpServer
import okhttp3.CacheControl
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

class Issue95RequestsKtBridgeParityTest {

    @Test
    fun `bridge RequestsKt and OkHttpExtensionsKt match Android extensions-lib 16 JVM descriptors`() {
        val req = Class.forName("eu.kanade.tachiyomi.network.RequestsKt")
        listOf("GET", "HEAD").forEach { name ->
            listOf(String::class.java, HttpUrl::class.java).forEach { urlType ->
                assertNotNull(req.getMethod(name, urlType, Headers::class.java, CacheControl::class.java))
                assertNotNull(
                    req.getMethod(
                        "$name\$default",
                        urlType,
                        Headers::class.java,
                        CacheControl::class.java,
                        Int::class.javaPrimitiveType,
                        Any::class.java,
                    ),
                )
            }
        }
        listOf("POST", "PUT", "DELETE", "PATCH").forEach { name ->
            listOf(String::class.java, HttpUrl::class.java).forEach { urlType ->
                assertNotNull(req.getMethod(name, urlType, Headers::class.java, RequestBody::class.java, CacheControl::class.java))
                assertNotNull(
                    req.getMethod(
                        "$name\$default",
                        urlType,
                        Headers::class.java,
                        RequestBody::class.java,
                        CacheControl::class.java,
                        Int::class.javaPrimitiveType,
                        Any::class.java,
                    ),
                )
            }
        }
        listOf("get", "head").forEach { name ->
            listOf(String::class.java, HttpUrl::class.java).forEach { urlType ->
                assertNotNull(
                    req.getMethod(
                        "$name\$default",
                        OkHttpClient::class.java,
                        urlType,
                        Headers::class.java,
                        CacheControl::class.java,
                        Continuation::class.java,
                        Int::class.javaPrimitiveType,
                        Any::class.java,
                    ),
                )
            }
        }
        listOf("post", "put", "patch", "delete").forEach { name ->
            listOf(String::class.java, HttpUrl::class.java).forEach { urlType ->
                assertNotNull(
                    req.getMethod(
                        "$name\$default",
                        OkHttpClient::class.java,
                        urlType,
                        Headers::class.java,
                        RequestBody::class.java,
                        CacheControl::class.java,
                        Continuation::class.java,
                        Int::class.javaPrimitiveType,
                        Any::class.java,
                    ),
                )
            }
        }

        val okExt = Class.forName("eu.kanade.tachiyomi.network.OkHttpExtensionsKt")
        assertNotNull(
            okExt.getMethod(
                "newCachelessCallWithProgress\$default",
                OkHttpClient::class.java,
                Request::class.java,
                ProgressListener::class.java,
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Any::class.java,
            ),
        )
        assertNotNull(
            okExt.getMethod(
                "newCachelessCallWithProgress",
                OkHttpClient::class.java,
                Request::class.java,
                ProgressListener::class.java,
            ),
        )
    }

    @Test
    fun `bridge get$default executes loopback HTTP call with optional headers and cache`() {
        val lastHeader = AtomicReference<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/bridge95") { ex ->
            lastHeader.set(ex.requestHeaders.getFirst("X-Bridge95"))
            val body = "bridge-ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val urlStr = "http://127.0.0.1:${server.address.port}/bridge95"
            val urlObj = urlStr.toHttpUrl()
            val req = Class.forName("eu.kanade.tachiyomi.network.RequestsKt")
            val m = req.getMethod(
                "get\$default",
                OkHttpClient::class.java,
                String::class.java,
                Headers::class.java,
                CacheControl::class.java,
                Continuation::class.java,
                Int::class.javaPrimitiveType,
                Any::class.java,
            )
            val mUrl = req.getMethod(
                "get\$default",
                OkHttpClient::class.java,
                HttpUrl::class.java,
                Headers::class.java,
                CacheControl::class.java,
                Continuation::class.java,
                Int::class.javaPrimitiveType,
                Any::class.java,
            )
            val client = OkHttpClient()
            fun call(method: java.lang.reflect.Method, target: Any, headers: Headers?, mask: Int): Response {
                val latch = CountDownLatch(1)
                var res: Result<Any?>? = null
                val cont = object : Continuation<Any?> {
                    override val context: CoroutineContext = EmptyCoroutineContext
                    override fun resumeWith(result: Result<Any?>) {
                        res = result
                        latch.countDown()
                    }
                }
                val r = method.invoke(null, client, target, headers, null, cont, mask, null)
                if (r !== COROUTINE_SUSPENDED) return r as Response
                assertEquals(true, latch.await(10, TimeUnit.SECONDS))
                return res!!.getOrThrow() as Response
            }
            call(m, urlStr, null, 6).use { assertEquals("bridge-ok", it.body.string()) }
            call(mUrl, urlObj, Headers.Builder().add("X-Bridge95", "ok").build(), 4).use { assertEquals(200, it.code) }
            assertEquals("ok", lastHeader.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `bridge extractSigningCertSha256 reads real signed APK certificate`() {
        val sampleApkPath = System.getenv("NOX_SAMPLE_ANIME_APK")?.takeIf { it.isNotBlank() } ?: return
        val sampleApk = java.io.File(sampleApkPath)
        if (!sampleApk.isFile) return
        val sha = org.projectnox.desktop.bridge.ApkConverter.extractSigningCertSha256(sampleApk)
        assertEquals(64, sha.length, "Expected 64-hex SHA-256 cert digest, got '$sha'")
        assertEquals(true, sha.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
