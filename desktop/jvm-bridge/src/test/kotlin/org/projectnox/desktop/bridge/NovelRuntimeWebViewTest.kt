package org.projectnox.desktop.bridge

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NovelRuntimeWebViewTest {

    private lateinit var contentServer: HttpServer
    private lateinit var mockWvServer: HttpServer
    private var contentPort = 0
    private var wvPort = 0
    private val wvOps = CopyOnWriteArrayList<String>()
    private var tempPluginFile: File? = null

    @BeforeAll
    fun setup() {
        contentServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        contentPort = contentServer.address.port
        contentServer.createContext("/html") { ex ->
            val b = "<html><body><p class='ok'>Conteudo OkHttp</p></body></html>".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.responseHeaders.add("X-Source", "okhttp-direct")
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        contentServer.createContext("/json") { ex ->
            val b = """{"data":{"downloadUrl":"https://cdn.example/book.epub"}}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        contentServer.createContext("/redirect") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$contentPort/html")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        contentServer.createContext("/unauth") { ex ->
            val b = "expired".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(401, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        contentServer.executor = Executors.newCachedThreadPool()
        contentServer.start()

        // Mock WebView RPC server (loopback) simulating WebKitGTK/WebView2 responses
        mockWvServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        wvPort = mockWvServer.address.port
        mockWvServer.createContext("/rpc") { ex ->
            val reqStr = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val req = Json.parseToJsonElement(reqStr).jsonObject
            val op = req["op"]?.jsonPrimitive?.content.orEmpty()
            wvOps.add("$op:${req["url"]?.jsonPrimitive?.content.orEmpty()}:${req["script"]?.jsonPrimitive?.content.orEmpty().take(40)}")
            val respJson = when (op) {
                "load_url" -> {
                    val u = req["url"]?.jsonPrimitive?.content.orEmpty()
                    buildJsonObject {
                        put("finalUrl", u)
                        put("userAgent", "MockWV/1.0")
                        put("cookies", "cf_mock=ok123")
                    }.toString()
                }
                "eval_js" -> {
                    val sc = req["script"]?.jsonPrimitive?.content.orEmpty()
                    val v = when {
                        sc.contains("document.documentElement.outerHTML") ->
                            """{"url":"http://127.0.0.1:$contentPort/wv-page","html":"<html><body><a class='book-grid__link' href='/livros/abc123'><span class='book-grid__title'>Livro WV</span></a></body></html>"}"""
                        sc.contains("window.__noxWvFetch=null") ->
                            "STARTED"
                        sc.contains("window.__noxWvFetch || ''") ->
                            """{"status":200,"url":"http://127.0.0.1:$contentPort/api/file/abc123/download","headers":{"content-type":"application/json","x-via":"mock-wv"},"body":"{\"data\":{\"downloadUrl\":\"https://cdn.example/livro.epub\"}}"}"""
                        else -> ""
                    }
                    buildJsonObject { put("value", Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(v))) }.toString()
                }
                else -> """{"ok":true}"""
            }
            val b = respJson.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        mockWvServer.executor = Executors.newCachedThreadPool()
        mockWvServer.start()

        System.setProperty("nox.wv.rpc.url", "http://127.0.0.1:$wvPort/rpc")

        tempPluginFile = File.createTempFile("nox-wv-plugin-", ".js").apply {
            writeText(
                """
                var fetchMod = require('@libs/fetch');
                var cheerio = require('cheerio');
                var storageMod = require('@libs/storage');
                exports.default = {
                  id: 'test-wv-novel',
                  name: 'Test WV Novel',
                  site: 'http://127.0.0.1:$contentPort',
                  lang: 'pt-BR',
                  version: '1.0.0',
                  popularNovels: function(page) {
                    storageMod.storage.set('seen_page', String(page));
                    return fetchMod.fetchApi('http://127.0.0.1:$contentPort/wv-page', {
                      useWebview: true,
                      referrer: 'http://127.0.0.1:$contentPort/'
                    }).then(function(res){ return res.text(); }).then(function(html){
                      var $ = cheerio.load(html);
                      var out = [];
                      $('a.book-grid__link').each(function(_, el){
                        out.push({ name: $(el).text().trim(), path: $(el).attr('href'), cover: '' });
                      });
                      return out;
                    });
                  },
                  searchNovels: function(q) {
                    return fetchMod.fetchApi('http://127.0.0.1:$contentPort/html', { useWebview: false })
                      .then(function(r){ return r.text(); })
                      .then(function(html){
                        var ok = html.indexOf('Conteudo OkHttp') !== -1;
                        return ok ? [{ name: 'Direct:' + q, path: '/livros/d1', cover: '' }] : [];
                      });
                  },
                  parseNovel: function(path) {
                    return fetchMod.fetchFile('http://127.0.0.1:$contentPort/json', {})
                      .then(function(txt){
                        var ok = txt.indexOf('downloadUrl') !== -1;
                        return { name: 'Book ' + ok, path: path, chapters: [{ name: 'EPUB 1', path: '/livros/ch1?type=epub&name=Book', chapterNumber: 1 }] };
                      });
                  },
                  parseChapter: function() {
                    return fetchMod.fetchApi('http://127.0.0.1:$contentPort/api/file/abc123/download', {
                      useWebview: true,
                      headers: { Accept: 'application/json' },
                      referrer: 'http://127.0.0.1:$contentPort/livros/abc123'
                    }).then(function(r){ return r.json(); }).then(function(j){
                      return '<div data-nox-document="epub" data-url="' + j.data.downloadUrl + '" data-filename="Book.epub"><p>Fallback</p></div>';
                    });
                  }
                };
                """.trimIndent(),
            )
        }
    }

    @AfterAll
    fun teardown() {
        System.clearProperty("nox.wv.rpc.url")
        tempPluginFile?.delete()
        contentServer.stop(0)
        mockWvServer.stop(0)
    }

    @Test
    fun `popular uses WebView RPC when useWebview true`() {
        wvOps.clear()
        val res = NovelRuntime.popular(buildJsonObject { put("jsPath", tempPluginFile!!.absolutePath); put("page", 1) })
        assertEquals("rhino-lnreader-js", res["runtime"]?.jsonPrimitive?.content)
        val novels = res["novels"]!!.jsonArray
        assertEquals(1, novels.size)
        assertEquals("Livro WV", novels[0].jsonObject["title"]?.jsonPrimitive?.content)
        assertTrue(wvOps.any { it.startsWith("load_url:") })
    }

    @Test
    fun `search uses OkHttp directly when useWebview false`() {
        wvOps.clear()
        val res = NovelRuntime.search(buildJsonObject { put("jsPath", tempPluginFile!!.absolutePath); put("query", "teste") })
        assertEquals("rhino-lnreader-js", res["runtime"]?.jsonPrimitive?.content)
        assertEquals("Direct:teste", res["novels"]!!.jsonArray[0].jsonObject["title"]?.jsonPrimitive?.content)
        assertTrue(wvOps.isEmpty(), "useWebview:false must NOT invoke WebView RPC")
    }

    @Test
    fun `details uses fetchFile real implementation and chapter returns document marker`() {
        val det = NovelRuntime.details(buildJsonObject { put("jsPath", tempPluginFile!!.absolutePath); put("url", "http://127.0.0.1:$contentPort/livros/abc123") })
        assertEquals("Book true", det["title"]?.jsonPrimitive?.content)
        assertEquals(1, det["chapters"]!!.jsonArray.size)

        wvOps.clear()
        val ch = NovelRuntime.chapterContent(buildJsonObject { put("jsPath", tempPluginFile!!.absolutePath); put("url", "http://127.0.0.1:$contentPort/livros/ch1") })
        assertEquals("rhino-lnreader-js", ch["runtime"]?.jsonPrimitive?.content)
        assertEquals("true", ch["hasDocumentMarker"]?.jsonPrimitive?.content)
        assertTrue(ch["html"]?.jsonPrimitive?.content?.contains("data-nox-document=\"epub\"") == true)
        assertTrue(wvOps.any { it.startsWith("eval_js:") && it.contains("window.__noxWvFetch") })
    }

    @Test
    fun `httpFetchWithOptions supports redirect manual 401 and storage isolation`() {
        val rManual = Json.parseToJsonElement(
            NovelRuntime.httpFetchWithOptions("http://127.0.0.1:$contentPort/redirect", """{"redirect":"manual"}"""),
        ).jsonObject
        assertEquals("302", rManual["status"]?.jsonPrimitive?.content)
        assertEquals("http://127.0.0.1:$contentPort/html", rManual["headers"]?.jsonObject?.get("location")?.jsonPrimitive?.content)

        val r401 = Json.parseToJsonElement(
            NovelRuntime.httpFetchWithOptions("http://127.0.0.1:$contentPort/unauth", null),
        ).jsonObject
        assertEquals("401", r401["status"]?.jsonPrimitive?.content)
        assertFalse(r401["ok"]?.jsonPrimitive?.content.toBoolean())

        NovelRuntime.storageSet("srcA", "k", "vA")
        NovelRuntime.storageSet("srcB", "k", "vB")
        assertEquals("vA", NovelRuntime.storageGet("srcA", "k"))
        assertEquals("vB", NovelRuntime.storageGet("srcB", "k"))
    }

    @Test
    fun `pluginError checkResponse and htmlparser2 pause isVoidElement work`() {
        val f = File.createTempFile("nox-hp2-pe-", ".js").apply {
            writeText(
                """
                var pe = require('@libs/pluginError');
                var cst = require('@/types/constants');
                var hp2 = require('htmlparser2');
                exports.default = {
                  id: 'test-hp2-pe',
                  name: 'Test HP2 PE',
                  site: 'http://127.0.0.1:$contentPort',
                  lang: 'en',
                  version: '1.0.0',
                  popularNovels: function() {
                    var ok404 = pe.checkResponse({ ok: false, status: 404, url: 'http://x/s' }, { search: true });
                    var threwNotFound = false;
                    try {
                      pe.checkResponse({ ok: false, status: 404, url: 'http://x/c' }, { notFoundCode: pe.PluginError.ChapterNotFound });
                    } catch (e) {
                      threwNotFound = pe.isPluginError(e) && e.code === pe.PluginError.ChapterNotFound;
                    }
                    var constantsOk = Boolean(cst.NovelStatus && cst.PluginError);
                    var seen = [];
                    var parser = new hp2.Parser({
                      onopentag: function(name) {
                        seen.push('open:' + name + ':' + parser.isVoidElement(name));
                        if (name === 'div') parser.pause();
                      },
                      onclosetag: function(name) {
                        seen.push('close:' + name);
                      }
                    });
                    parser.write('<br><div><span>blocked</span></div>');
                    parser.end();
                    var pausedOk = seen.indexOf('open:span:false') === -1 && seen.indexOf('open:br:true') !== -1;
                    return Promise.resolve([{ name: 'ok=' + (ok404.status === 404 && threwNotFound && constantsOk && pausedOk && hp2.isVoidElement('img')), path: '/p', cover: '' }]);
                  }
                };
                """.trimIndent(),
            )
        }
        try {
            val res = NovelRuntime.popular(buildJsonObject { put("jsPath", f.absolutePath); put("page", 1) })
            assertEquals("rhino-lnreader-js", res["runtime"]?.jsonPrimitive?.content)
            assertEquals("ok=true", res["novels"]!!.jsonArray[0].jsonObject["title"]?.jsonPrimitive?.content)
        } finally {
            f.delete()
        }
    }

    @Test
    fun `withWorkLock serializes concurrent operations for same source and url`() {
        val active = java.util.concurrent.atomic.AtomicInteger(0)
        val maxActive = java.util.concurrent.atomic.AtomicInteger(0)
        val started = java.util.concurrent.CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (1..4).map { idx ->
                pool.submit {
                    withWorkLock(42L, "https://toonlivre.example/obra") {
                        val cur = active.incrementAndGet()
                        maxActive.accumulateAndGet(cur, Math::max)
                        if (idx == 1) started.countDown()
                        Thread.sleep(40L)
                        active.decrementAndGet()
                    }
                }
            }
            futures.forEach { it.get() }
            assertEquals(1, maxActive.get(), "Concurrent work locks for same (sourceId,url) must never overlap")
        } finally {
            pool.shutdownNow()
        }
    }
}
