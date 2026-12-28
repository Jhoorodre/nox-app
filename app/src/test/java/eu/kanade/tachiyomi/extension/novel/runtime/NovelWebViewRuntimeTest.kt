package eu.kanade.tachiyomi.extension.novel.runtime

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NovelWebViewRuntimeTest {

    private lateinit var server: HttpServer
    private var port: Int = 0
    private val capturedHeaders = CopyOnWriteArrayList<String>()

    @BeforeEach
    fun setUp() {
        capturedHeaders.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port
        server.createContext("/html") { ex ->
            capturedHeaders.add("html:${ex.requestHeaders.getFirst("X-Custom")}:${ex.requestHeaders.getFirst("Referer")}")
            val body = "<html><body><h1>Ok HTML</h1></body></html>".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.responseHeaders.add("X-Test-Resp", "direct-okhttp")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/json") { ex ->
            val body = """{"data":{"ok":true,"mode":"okhttp"}}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/redirect-start") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$port/html")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/unauth") { ex ->
            val body = "expired".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(401, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/slow") { ex ->
            Thread.sleep(2500L)
            val body = "late".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.executor = Executors.newCachedThreadPool()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.stop(0)
    }

    private fun testClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Test
    fun `fetch routes useWebview true to webViewFetcher and preserves method headers referer body redirect`() {
        val wvCalls = CopyOnWriteArrayList<NovelNativeApi.WebViewFetchRequest>()
        val api = NovelNativeApi(
            pluginId = "test-wv-true",
            client = testClient(),
            webViewFetcher = { req ->
                wvCalls.add(req)
                """{"status":200,"statusText":"OK","url":"${req.url}","headers":{"content-type":"application/json","x-via":"webview"},"body":"{\"ok\":true,\"via\":\"webview\"}"}"""
            },
        )
        val raw = api.fetch(
            "http://127.0.0.1:$port/api/file/1/download",
            """{"method":"POST","headers":{"Accept":"application/json","User-Agent":"TestUA/1.0","X-Extra":"42"},"referrer":"https://drivedepobre.com/livros/abc","bodyType":"text","body":"{\"k\":1}","redirect":"manual","timeout":8000,"useWebview":true}""",
        )
        val obj = Json.parseToJsonElement(raw).jsonObject
        assertEquals("200", obj["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("webview", obj["headers"]?.jsonObject?.get("x-via")?.jsonPrimitive?.contentOrNull)
        assertEquals(1, wvCalls.size)
        val captured = wvCalls[0]
        assertEquals("POST", captured.method)
        assertEquals("https://drivedepobre.com/livros/abc", captured.referer)
        assertEquals("application/json", captured.acceptHeader)
        assertEquals("{\"k\":1}", captured.body)
        assertEquals("42", captured.headers["X-Extra"])
        assertFalse(captured.followRedirects)
        assertEquals(8000L, captured.timeoutMs)
    }

    @Test
    fun `fetch routes useWebview false and absent to OkHttp directly`() {
        val wvCount = AtomicInteger(0)
        val api = NovelNativeApi(
            pluginId = "test-okhttp",
            client = testClient(),
            webViewFetcher = {
                wvCount.incrementAndGet()
                """{"status":500,"statusText":"ShouldNotRun","url":"","headers":{},"body":""}"""
            },
        )
        val rFalse = Json.parseToJsonElement(
            api.fetch(
                "http://127.0.0.1:$port/html",
                """{"method":"GET","headers":{"X-Custom":"v1","Referer":"https://ex.test/"},"useWebview":false}""",
            ),
        ).jsonObject
        assertEquals("200", rFalse["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("direct-okhttp", rFalse["headers"]?.jsonObject?.entries?.firstOrNull { it.key.equals("x-test-resp", ignoreCase = true) }?.value?.jsonPrimitive?.contentOrNull)
        assertTrue(rFalse["body"]?.jsonPrimitive?.contentOrNull?.contains("Ok HTML") == true)

        val rAbsent = Json.parseToJsonElement(api.fetch("http://127.0.0.1:$port/json", null)).jsonObject
        assertEquals("200", rAbsent["status"]?.jsonPrimitive?.contentOrNull)
        assertTrue(rAbsent["body"]?.jsonPrimitive?.contentOrNull?.contains("okhttp") == true)
        assertEquals(0, wvCount.get())
    }

    @Test
    fun `fetch supports camelCase useWebView and manual redirect and 401 and connection failure`() {
        val wvCount = AtomicInteger(0)
        val api = NovelNativeApi(
            pluginId = "test-edge",
            client = testClient(),
            webViewFetcher = { req ->
                wvCount.incrementAndGet()
                """{"status":403,"statusText":"Challenge","url":"${req.url}","headers":{"x-antibot":"challenge"},"body":"challenge"}"""
            },
        )
        val rCamel = Json.parseToJsonElement(
            api.fetch("http://127.0.0.1:$port/html", """{"useWebView":true}"""),
        ).jsonObject
        assertEquals("403", rCamel["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("challenge", rCamel["headers"]?.jsonObject?.get("x-antibot")?.jsonPrimitive?.contentOrNull)
        assertEquals(1, wvCount.get())

        val rManual = Json.parseToJsonElement(
            api.fetch("http://127.0.0.1:$port/redirect-start", """{"redirect":"manual"}"""),
        ).jsonObject
        assertEquals("302", rManual["status"]?.jsonPrimitive?.contentOrNull)

        val rFollow = Json.parseToJsonElement(
            api.fetch("http://127.0.0.1:$port/redirect-start", """{"redirect":"follow"}"""),
        ).jsonObject
        assertEquals("200", rFollow["status"]?.jsonPrimitive?.contentOrNull)

        val r401 = Json.parseToJsonElement(api.fetch("http://127.0.0.1:$port/unauth", null)).jsonObject
        assertEquals("401", r401["status"]?.jsonPrimitive?.contentOrNull)

        val rFail = Json.parseToJsonElement(api.fetch("http://127.0.0.1:1/unreachable", """{"timeout":1500}""")).jsonObject
        assertEquals("0", rFail["status"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `fetchModule JS source preserves useWebview redirect timeout and headers`() {
        val modules = NovelJsModuleRegistry().modules()
        val fetchSrc = modules.first { it.name == "fetch.js" }.script
        assertTrue(fetchSrc.contains("useWebview"))
        assertTrue(fetchSrc.contains("useWebView"))
        assertTrue(fetchSrc.contains("redirect"))
        assertTrue(fetchSrc.contains("timeout"))
        assertTrue(fetchSrc.contains("fetchViaWebview"))
        assertTrue(fetchSrc.contains("normalizeHeaders"))
    }

    @Test
    fun `storage isolates entries per pluginId and supports concurrent calls`() {
        val apiA = NovelNativeApi(pluginId = "pluginA", client = testClient(), webViewFetcher = { """{"status":200,"headers":{},"body":"A"}""" })
        val apiB = NovelNativeApi(pluginId = "pluginB", client = testClient(), webViewFetcher = { """{"status":200,"headers":{},"body":"B"}""" })
        apiA.storageSet("token", "alpha")
        apiB.storageSet("token", "beta")
        assertEquals("alpha", apiA.storageGet("token"))
        assertEquals("beta", apiB.storageGet("token"))

        val pool = Executors.newFixedThreadPool(4)
        val futs = (1..8).map { i ->
            pool.submit<Boolean> {
                val r = Json.parseToJsonElement(
                    apiA.fetch("http://127.0.0.1:$port/html", """{"useWebview":${i % 2 == 0}}"""),
                ).jsonObject
                r["status"]?.jsonPrimitive?.contentOrNull == "200"
            }
        }
        assertTrue(futs.all { it.get(10, TimeUnit.SECONDS) })
        pool.shutdownNow()
    }
}
