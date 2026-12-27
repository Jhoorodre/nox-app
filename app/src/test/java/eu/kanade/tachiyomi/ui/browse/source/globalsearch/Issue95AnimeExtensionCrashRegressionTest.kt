package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import com.sun.net.httpserver.HttpServer
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.ExtensionCompatibilityException
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.ProgressListener
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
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
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.episode.model.Episode
import java.io.File
import java.net.InetSocketAddress
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.tools.ToolProvider
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

/**
 * Permanent binary-compatibility and fault-isolation regression suite for Issue #95:
 * NoSuchMethodError: RequestsKt.get$default(OkHttpClient, String, Headers, CacheControl, Continuation, int, Object)
 *
 * Also validates full extensions-lib 16 RequestsKt/OkHttpExtensionsKt/RateLimitInterceptorKt ABI,
 * optional-parameter bitmasks against a live loopback HTTP server, external-classloader invocation,
 * ProGuard keep rules, and LinkageError isolation without swallowing CancellationException.
 */
class Issue95AnimeExtensionCrashRegressionTest {

    @Test
    fun `RequestsKt exposes full extensions-lib 16 sync and suspend JVM descriptors`() {
        val clazz = Class.forName("eu.kanade.tachiyomi.network.RequestsKt")

        // Sync builders (String & HttpUrl + $default)
        listOf("GET", "HEAD").forEach { name ->
            listOf(String::class.java, HttpUrl::class.java).forEach { urlType ->
                assertNotNull(clazz.getMethod(name, urlType, Headers::class.java, CacheControl::class.java))
                assertNotNull(
                    clazz.getMethod(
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
                assertNotNull(
                    clazz.getMethod(name, urlType, Headers::class.java, RequestBody::class.java, CacheControl::class.java),
                )
                assertNotNull(
                    clazz.getMethod(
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

        // Suspend OkHttpClient extensions (String & HttpUrl + $default)
        listOf("get", "head").forEach { name ->
            listOf(String::class.java, HttpUrl::class.java).forEach { urlType ->
                assertNotNull(
                    clazz.getMethod(
                        name,
                        OkHttpClient::class.java,
                        urlType,
                        Headers::class.java,
                        CacheControl::class.java,
                        Continuation::class.java,
                    ),
                )
                assertNotNull(
                    clazz.getMethod(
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
                    clazz.getMethod(
                        name,
                        OkHttpClient::class.java,
                        urlType,
                        Headers::class.java,
                        RequestBody::class.java,
                        CacheControl::class.java,
                        Continuation::class.java,
                    ),
                )
                assertNotNull(
                    clazz.getMethod(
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
    }

    @Test
    fun `OkHttpExtensionsKt RateLimitInterceptorKt and HttpException expose required extension ABI`() {
        val extKt = Class.forName("eu.kanade.tachiyomi.network.OkHttpExtensionsKt")
        assertNotNull(extKt.getMethod("await", okhttp3.Call::class.java, Continuation::class.java))
        assertNotNull(extKt.getMethod("awaitSuccess", okhttp3.Call::class.java, Continuation::class.java))
        assertNotNull(extKt.getMethod("asObservable", okhttp3.Call::class.java))
        assertNotNull(extKt.getMethod("asObservableSuccess", okhttp3.Call::class.java))
        assertNotNull(
            extKt.getMethod(
                "newCachelessCallWithProgress",
                OkHttpClient::class.java,
                Request::class.java,
                ProgressListener::class.java,
                Long::class.javaPrimitiveType,
            ),
        )
        assertNotNull(
            extKt.getMethod(
                "newCachelessCallWithProgress\$default",
                OkHttpClient::class.java,
                Request::class.java,
                ProgressListener::class.java,
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Any::class.java,
            ),
        )

        val rateLimitKt = Class.forName("eu.kanade.tachiyomi.network.interceptor.RateLimitInterceptorKt")
        assertTrue(rateLimitKt.methods.any { it.name == "rateLimit-SxA4cEA" })
        assertTrue(rateLimitKt.methods.any { it.name == "rateLimit-SxA4cEA\$default" })

        val httpEx = HttpException(404)
        assertEquals(404, httpEx.code)
        assertNotNull(HttpException::class.java.getMethod("getCode"))
    }

    @Test
    fun `get$default executes real HTTP calls across all optional parameter masks`() {
        val lastHeader = AtomicReference<String?>()
        val lastCache = AtomicReference<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/issue95") { ex ->
            lastHeader.set(ex.requestHeaders.getFirst("X-Issue95"))
            lastCache.set(ex.requestHeaders.getFirst("Cache-Control"))
            val body = "ok-issue95".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port
            val urlStr = "http://127.0.0.1:$port/issue95"
            val urlObj = urlStr.toHttpUrl()
            val client = OkHttpClient()
            val requestsKt = Class.forName("eu.kanade.tachiyomi.network.RequestsKt")
            val getStrDefault = requestsKt.getMethod(
                "get\$default",
                OkHttpClient::class.java,
                String::class.java,
                Headers::class.java,
                CacheControl::class.java,
                Continuation::class.java,
                Int::class.javaPrimitiveType,
                Any::class.java,
            )
            val getUrlDefault = requestsKt.getMethod(
                "get\$default",
                OkHttpClient::class.java,
                HttpUrl::class.java,
                Headers::class.java,
                CacheControl::class.java,
                Continuation::class.java,
                Int::class.javaPrimitiveType,
                Any::class.java,
            )

            fun invokeSuspend(method: java.lang.reflect.Method, url: Any, headers: Headers?, cache: CacheControl?, mask: Int): Response {
                val latch = java.util.concurrent.CountDownLatch(1)
                var outcome: Result<Any?>? = null
                val cont = object : Continuation<Any?> {
                    override val context: CoroutineContext = EmptyCoroutineContext
                    override fun resumeWith(result: Result<Any?>) {
                        outcome = result
                        latch.countDown()
                    }
                }
                val ret = method.invoke(null, client, url, headers, cache, cont, mask, null)
                if (ret !== COROUTINE_SUSPENDED) {
                    return ret as Response
                }
                assertTrue(latch.await(10, TimeUnit.SECONDS), "Timed out waiting for RequestsKt.get\$default")
                return outcome!!.getOrThrow() as Response
            }

            // mask = 6 (headers=default, cache=default)
            invokeSuspend(getStrDefault, urlStr, null, null, 6).use { r ->
                assertEquals(200, r.code)
                assertEquals("ok-issue95", r.body.string())
            }
            assertEquals("max-age=600", lastCache.get())

            // mask = 4 (custom headers, cache=default)
            val customHeaders = Headers.Builder().add("X-Issue95", "from-ext-16").build()
            invokeSuspend(getStrDefault, urlStr, customHeaders, null, 4).use { r ->
                assertEquals(200, r.code)
            }
            assertEquals("from-ext-16", lastHeader.get())

            // mask = 2 (headers=default, custom cache)
            val noCache = CacheControl.Builder().noCache().build()
            invokeSuspend(getUrlDefault, urlObj, null, noCache, 2).use { r ->
                assertEquals(200, r.code)
            }
            assertEquals("no-cache", lastCache.get())

            // mask = 0 (custom headers + custom cache)
            val customHeaders2 = Headers.Builder().add("X-Issue95", "both-explicit").build()
            invokeSuspend(getUrlDefault, urlObj, customHeaders2, noCache, 0).use { r ->
                assertEquals(200, r.code)
            }
            assertEquals("both-explicit", lastHeader.get())
            assertEquals("no-cache", lastCache.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `externally compiled caller class invokes RequestsKt get$default through binary linkage`() {
        val javac = ToolProvider.getSystemJavaCompiler() ?: return
        val tmpDir = Files.createTempDirectory("issue95-ext-caller").toFile()
        try {
            // 1. Compile against a separate compile-only ABI stub (mimicking extensions-lib 16),
            // because javac hides ACC_SYNTHETIC Kotlin $default methods while Kotlin/DEX callers emit
            // direct INVOKESTATIC instructions to RequestsKt.get$default and GET$default.
            val stubDir = File(tmpDir, "stub").apply { mkdirs() }
            val callerDir = File(tmpDir, "caller").apply { mkdirs() }
            val stubPkg = File(stubDir, "eu/kanade/tachiyomi/network").apply { mkdirs() }
            val stubFile = File(stubPkg, "RequestsKt.java")
            stubFile.writeText(
                """
                package eu.kanade.tachiyomi.network;
                import kotlin.coroutines.Continuation;
                import okhttp3.CacheControl;
                import okhttp3.Headers;
                import okhttp3.OkHttpClient;
                import okhttp3.Request;
                public final class RequestsKt {
                    public static Object get${'$'}default(
                        OkHttpClient client, String url, Headers headers, CacheControl cache,
                        Continuation<?> cont, int mask, Object marker
                    ) { throw new AssertionError("stub must not be loaded at runtime"); }
                    public static Request GET${'$'}default(
                        String url, Headers headers, CacheControl cache, int mask, Object marker
                    ) { throw new AssertionError("stub must not be loaded at runtime"); }
                }
                """.trimIndent(),
            )
            val srcFile = File(callerDir, "ExternalCaller.java")
            srcFile.writeText(
                """
                import eu.kanade.tachiyomi.network.RequestsKt;
                import kotlin.coroutines.Continuation;
                import kotlin.coroutines.CoroutineContext;
                import kotlin.coroutines.EmptyCoroutineContext;
                import okhttp3.OkHttpClient;
                public class ExternalCaller {
                    public static Object callGetDefault(OkHttpClient client, String url) {
                        Continuation<Object> cont = new Continuation<Object>() {
                            public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
                            public void resumeWith(Object result) {}
                        };
                        return RequestsKt.get${'$'}default(client, url, null, null, cont, 6, null);
                    }
                    public static okhttp3.Request callSyncGetDefault(String url) {
                        return RequestsKt.GET${'$'}default(url, null, null, 6, null);
                    }
                }
                """.trimIndent(),
            )
            val runtimeCp = System.getProperty("java.class.path")
            val rcStub = javac.run(null, null, null, "-cp", runtimeCp, "-d", stubDir.absolutePath, stubFile.absolutePath)
            assertEquals(0, rcStub, "Compile-only extensions-lib 16 stub failed to compile")
            val compileCp = stubDir.absolutePath + File.pathSeparator + runtimeCp
            val rcCaller = javac.run(null, null, null, "-cp", compileCp, "-d", callerDir.absolutePath, srcFile.absolutePath)
            assertEquals(0, rcCaller, "External Java caller failed to compile against stub ABI")

            // 2. Delete stubDir completely and load ONLY callerDir against the REAL runtime RequestsKt!
            stubDir.deleteRecursively()
            val cl = URLClassLoader(arrayOf(callerDir.toURI().toURL()), this::class.java.classLoader)
            val extCls = cl.loadClass("ExternalCaller")
            val req = extCls.getMethod("callSyncGetDefault", String::class.java).invoke(null, "https://example.com/anime") as Request
            assertEquals("https://example.com/anime", req.url.toString())

            // Verify static binary INVOKESTATIC resolves real RequestsKt.get$default without NoSuchMethodError
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/ext") { ex ->
                val b = "ext".toByteArray()
                ex.sendResponseHeaders(200, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            }
            server.start()
            try {
                val res = extCls.getMethod("callGetDefault", OkHttpClient::class.java, String::class.java)
                    .invoke(null, OkHttpClient(), "http://127.0.0.1:${server.address.port}/ext")
                assertNotNull(res)
            } finally {
                server.stop(0)
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `proguard rules keep RequestsKt and extension network ABI without allowoptimization`() {
        val candidates = listOf(File("proguard-rules.pro"), File("app/proguard-rules.pro"))
        val file = candidates.firstOrNull { it.exists() }
        assertNotNull(file, "Could not locate app/proguard-rules.pro")
        val content = file!!.readText()
        listOf(
            "-keep class eu.kanade.tachiyomi.network.RequestsKt { *; }",
            "-keep class eu.kanade.tachiyomi.network.OkHttpExtensionsKt { *; }",
            "-keep class eu.kanade.tachiyomi.network.interceptor.RateLimitInterceptorKt { *; }",
            "-keep class eu.kanade.tachiyomi.network.interceptor.SpecificHostRateLimitInterceptorKt { *; }",
            "-keep class eu.kanade.tachiyomi.network.NetworkHelper { *; }",
            "-keep class eu.kanade.tachiyomi.network.HttpException { *; }",
            "-keep class eu.kanade.tachiyomi.animesource.** { *; }",
            "-keep class eu.kanade.tachiyomi.source.** { *; }",
        ).forEach { rule ->
            content shouldContain rule
        }
    }

    @Test
    fun `EpisodeLoader converts LinkageError to ExtensionCompatibilityException and rethrows CancellationException`() {
        val brokenSource = object : AnimeHttpSource() {
            override val name = "BrokenIssue95Source"
            override val baseUrl = "https://example.invalid"
            override val lang = "es"
            override val supportsLatest = false
            override fun popularAnimeRequest(page: Int) = throw UnsupportedOperationException()
            override fun popularAnimeParse(response: Response) = throw UnsupportedOperationException()
            override fun latestUpdatesRequest(page: Int) = throw UnsupportedOperationException()
            override fun latestUpdatesParse(response: Response) = throw UnsupportedOperationException()
            override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList) = throw UnsupportedOperationException()
            override fun searchAnimeParse(response: Response) = throw UnsupportedOperationException()
            override fun animeDetailsParse(response: Response) = throw UnsupportedOperationException()
            override fun episodeListParse(response: Response) = throw UnsupportedOperationException()
            override fun episodeVideoParse(response: Response): SEpisode = throw UnsupportedOperationException()
            override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()
            override fun hosterListParse(response: Response): List<eu.kanade.tachiyomi.animesource.model.Hoster> = throw UnsupportedOperationException()
            override fun videoListParse(response: Response, hoster: eu.kanade.tachiyomi.animesource.model.Hoster): List<Video> = throw UnsupportedOperationException()
            override fun videoListParse(response: Response) = throw UnsupportedOperationException()
            override fun videoUrlParse(response: Response): String = throw UnsupportedOperationException()
            override suspend fun getVideoList(episode: SEpisode): List<Video> {
                throw NoSuchMethodError("No static method get\$default in RequestsKt")
            }
        }
        val cancelledSource = object : AnimeHttpSource() {
            override val name = "CancelledSource"
            override val baseUrl = "https://example.invalid"
            override val lang = "es"
            override val supportsLatest = false
            override fun popularAnimeRequest(page: Int) = throw UnsupportedOperationException()
            override fun popularAnimeParse(response: Response) = throw UnsupportedOperationException()
            override fun latestUpdatesRequest(page: Int) = throw UnsupportedOperationException()
            override fun latestUpdatesParse(response: Response) = throw UnsupportedOperationException()
            override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList) = throw UnsupportedOperationException()
            override fun searchAnimeParse(response: Response) = throw UnsupportedOperationException()
            override fun animeDetailsParse(response: Response) = throw UnsupportedOperationException()
            override fun episodeListParse(response: Response) = throw UnsupportedOperationException()
            override fun episodeVideoParse(response: Response): SEpisode = throw UnsupportedOperationException()
            override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()
            override fun hosterListParse(response: Response): List<eu.kanade.tachiyomi.animesource.model.Hoster> = throw UnsupportedOperationException()
            override fun videoListParse(response: Response, hoster: eu.kanade.tachiyomi.animesource.model.Hoster): List<Video> = throw UnsupportedOperationException()
            override fun videoListParse(response: Response) = throw UnsupportedOperationException()
            override fun videoUrlParse(response: Response): String = throw UnsupportedOperationException()
            override suspend fun getVideoList(episode: SEpisode): List<Video> {
                throw CancellationException("user cancelled")
            }
        }
        val dummyEp = Episode.create().copy(id = 1L, mangaId = 1L, url = "/ep/1", name = "Ep 1")
        val dummyAnime = Anime.create().copy(id = 1L, source = 1L, url = "/a/1", title = "A")

        val method = EpisodeLoader.Companion::class.java.getDeclaredMethod(
            "getHostersOnHttp",
            Episode::class.java,
            AnimeHttpSource::class.java,
            Continuation::class.java,
        )
        method.isAccessible = true

        val compatEx = assertThrows(ExtensionCompatibilityException::class.java) {
            runBlocking {
                kotlinx.coroutines.suspendCancellableCoroutine<Any?> { cont ->
                    try {
                        val r = method.invoke(EpisodeLoader.Companion, dummyEp, brokenSource, cont)
                        if (r !== COROUTINE_SUSPENDED) cont.resumeWith(Result.success(r))
                    } catch (ite: java.lang.reflect.InvocationTargetException) {
                        cont.resumeWith(Result.failure(ite.targetException ?: ite))
                    }
                }
            }
        }
        compatEx.sourceName shouldBe "BrokenIssue95Source"
        compatEx.technicalDetail shouldContain "NoSuchMethodError"

        assertThrows(CancellationException::class.java) {
            runBlocking {
                kotlinx.coroutines.suspendCancellableCoroutine<Any?> { cont ->
                    try {
                        val r = method.invoke(EpisodeLoader.Companion, dummyEp, cancelledSource, cont)
                        if (r !== COROUTINE_SUSPENDED) cont.resumeWith(Result.success(r))
                    } catch (ite: java.lang.reflect.InvocationTargetException) {
                        cont.resumeWith(Result.failure(ite.targetException ?: ite))
                    }
                }
            }
        }
        assertNotNull(dummyAnime)
    }
}
