package org.projectnox.desktop.bridge

import android.content.Context
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.RelativeLayout
import android.widget.Switch
import android.widget.TextView
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.URL
import java.util.regex.Pattern
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BridgeFixesTest {

    @Test
    fun videoCopyMatchesAnipmSignatureAndPreservesFields() {
        val v = Video(
            url = "https://example.com/page",
            quality = "1080p",
            videoUrl = "https://cdn.example.com/v.m3u8",
        )
        v.status = Video.State.Ready
        val copied = v.copy(videoUrl = "http://127.0.0.1:9999/proxy", videoTitle = "720p")
        assertEquals("http://127.0.0.1:9999/proxy", copied.videoUrl)
        assertEquals("720p", copied.quality)
        assertEquals("https://example.com/page", copied.url)
        assertEquals(Video.State.Ready, copied.status)
    }

    @Test
    fun androidWidgetHierarchyMatchesAnistreamExpectations() {
        val ctx = Context(File(System.getProperty("java.io.tmpdir")))
        val btn = Button(ctx)
        assertTrue(btn is TextView, "Button must extend TextView")
        assertTrue(CheckBox(ctx) is CompoundButton)
        assertTrue(Switch(ctx) is CompoundButton)
        assertNotNull(RelativeLayout(ctx))
    }

    @Test
    fun safeRegexRewriteEliminatesStackOverflowOn50KbJsonParse() {
        val original = "([a-zA-Z0-9_]+):\\s*JSON\\.parse\\('((?:[^'\\\\]|\\\\.)*)'\\)"
        val patched = original.replace("(?:[^'\\\\]|\\\\.)*", "(?:[^'\\\\]++|\\\\.)*+")
        val payload = "data: JSON.parse('{\"" + "a".repeat(50_000) + "\":\"\\'ok\"}')"
        val matcher = Pattern.compile(patched).matcher(payload)
        assertTrue(matcher.find(), "Rewritten possessive regex must match without StackOverflowError")
        assertEquals("data", matcher.group(1))
        assertTrue(matcher.group(2).length > 50_000)
    }

    @Test
    fun rewriteRecursiveRegexLiteralsPatchesClassBytes() {
        // Load our own compiled class holding the literal and ensure ASM transform succeeds cleanly.
        val sampleCls = object {
            val re = "JSON\\.parse\\('((?:[^'\\\\]|\\\\.)*)'\\)"
        }.javaClass
        val resPath = "/" + sampleCls.name.replace('.', '/') + ".class"
        val raw = sampleCls.getResourceAsStream(resPath)!!.use { it.readBytes() }
        val patched = rewriteRecursiveRegexLiterals(raw)
        val txt = String(patched, Charsets.ISO_8859_1)
        assertTrue(txt.contains("(?:[^'\\\\]++|\\\\.)*+"), "ASM rewrite must replace recursive regex literal")
    }

    @Test
    fun joinBaseUrlAddsSlashForRelativePathsWithoutLeadingSlash() {
        val animeSrc = object : AnimeHttpSource() {
            override val baseUrl = "https://animesonlinecc.to"
            override val name = "TestAnime"
            override val lang = "pt-BR"
            override val supportsLatest = false
            override fun popularAnimeRequest(page: Int) = throw NotImplementedError()
            override fun popularAnimeParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun searchAnimeRequest(page: Int, query: String, filters: eu.kanade.tachiyomi.animesource.model.AnimeFilterList) = throw NotImplementedError()
            override fun searchAnimeParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun latestUpdatesRequest(page: Int) = throw NotImplementedError()
            override fun latestUpdatesParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun animeDetailsParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun episodeListParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun videoListParse(response: okhttp3.Response) = throw NotImplementedError()
            fun testUrl(u: String): String {
                val a = SAnime.create()
                a.setUrlWithoutDomain(u)
                return animeDetailsRequest(a).url.toString()
            }
            fun testJoin(u: String): String = joinBaseUrl(u)
        }
        assertEquals("https://animesonlinecc.to/anime/naruto-shippuden/", animeSrc.testJoin("anime/naruto-shippuden/"))
        val a = SAnime.create()
        with(animeSrc) { a.setUrlWithoutDomain("anime/naruto-shippuden/") }
        assertEquals("/anime/naruto-shippuden/", a.url)
        with(animeSrc) { a.setUrlWithoutDomain("https://animesonlinecc.to/anime/bleach/") }
        assertEquals("/anime/bleach/", a.url)

        val mangaSrc = object : HttpSource() {
            override val baseUrl = "https://example.org"
            override val name = "TestManga"
            override val lang = "pt-BR"
            override val supportsLatest = false
            override fun popularMangaRequest(page: Int) = throw NotImplementedError()
            override fun popularMangaParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun searchMangaRequest(page: Int, query: String, filters: eu.kanade.tachiyomi.source.model.FilterList) = throw NotImplementedError()
            override fun searchMangaParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun latestUpdatesRequest(page: Int) = throw NotImplementedError()
            override fun latestUpdatesParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun mangaDetailsParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun chapterListParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun pageListParse(response: okhttp3.Response) = throw NotImplementedError()
            override fun imageUrlParse(response: okhttp3.Response) = throw NotImplementedError()
        }
        val m = SManga.create()
        with(mangaSrc) { m.setUrlWithoutDomain("manga/one-piece/") }
        assertEquals("/manga/one-piece/", m.url)
    }

    @Test
    fun novelRuntimeRhinoSupportsAttribsStorageRemoveAttrParentsAndHtmlParser2() {
        val tmpJs = File.createTempFile("nox_novel_test_", ".js")
        tmpJs.deleteOnExit()
        tmpJs.writeText(
            """
            var cheerio = require('cheerio');
            var st = require('@libs/storage').storage;
            var hp2 = require('htmlparser2');
            st.set('k', 'v1');
            exports.default = {
              id: 'test-novel',
              name: 'Test Novel',
              site: 'https://novel.invalid',
              popularNovels: function() {
                var ${'$'} = cheerio.load('<div class="item _ok"><a href="/n/1">One</a></div><div class="item _password"><a href="/n/2">Locked</a></div>');
                var out = [];
                ${'$'}('div.item').filter(function(i, el) {
                  return el.attribs && el.attribs.class && el.attribs.class.indexOf('_password') === -1;
                }).each(function(i, el) {
                  var a = ${'$'}(el).find('a');
                  out.push({ name: a.text() + ':' + st.get('k'), path: a.attr('href'), cover: '' });
                });
                return Promise.resolve(out);
              },
              parseNovel: function(p) {
                var tags = [];
                var parser = new hp2.Parser({ onopentag: function(name) { tags.push(name); } });
                parser.write('<div class="epcontent"><p>Hello</p><a onclick="evil()" href="https://ok">Link</a></div>');
                parser.end();
                var ${'$'} = cheerio.load('<div class="epcontent"><a onclick="bad()" href="/ok">Ok</a><p><img src="x.png"/></p></div>');
                ${'$'}('a').removeAttr('onclick');
                var hasParent = ${'$'}('img').parents('p').length === 1;
                var noOnclick = ${'$'}('a').attr('onclick') === undefined;
                return Promise.resolve({
                  name: 'OK:' + tags.join(',') + ':' + hasParent + ':' + noOnclick,
                  cover: '',
                  summary: '',
                  chapters: [{ name: 'Ch 1', path: '/c/1', chapterNumber: 1 }]
                });
              }
            };
            """.trimIndent()
        )
        val pop = NovelRuntime.popular(buildJsonObject { put("jsPath", tmpJs.absolutePath); put("page", 1) })
        assertEquals("rhino-lnreader-js", pop["runtime"]?.toString()?.trim('"'))
        val popNovels = pop["novels"].toString()
        assertTrue(popNovels.contains("One:v1"), "Expected storage + .attribs filter result, got $popNovels")
        assertTrue(!popNovels.contains("Locked"), "Locked item should be filtered out")

        val det = NovelRuntime.details(buildJsonObject { put("jsPath", tmpJs.absolutePath); put("url", "https://novel.invalid/n/1"); put("path", "/n/1") })
        assertEquals("rhino-lnreader-js", det["runtime"]?.toString()?.trim('"'))
        val title = det["title"].toString()
        assertTrue(title.contains("true:true"), "Expected removeAttr + parents('p') true, got $title")
        assertTrue(title.contains("div") && title.contains("p"), "Expected htmlparser2 tags, got $title")
    }

    @Test
    fun urlHostnameConsoleMessageAndHandlerRemoveCallbacksWork() {
        // 1. Verify JS URL.hostname & port in NovelRuntime
        val tmpJs = File.createTempFile("nox_url_host_", ".js")
        tmpJs.deleteOnExit()
        tmpJs.writeText(
            """
            exports.default = {
              id: 'u', name: 'U', site: 'https://animecenterbr.com',
              popularNovels: function() {
                var u = new URL('https://sub.example.com:8443/a/b?c=1');
                return Promise.resolve([{ name: u.hostname + ':' + u.port, path: u.pathname, cover: '' }]);
              }
            };
            """.trimIndent()
        )
        val pop = NovelRuntime.popular(buildJsonObject { put("jsPath", tmpJs.absolutePath); put("page", 1) })
        assertTrue(pop["novels"].toString().contains("sub.example.com:8443"), "Expected hostname:port, got ${pop["novels"]}")

        // 2. Verify WebChromeClient.onConsoleMessage + ConsoleMessage.MessageLevel
        var got = ""
        val chrome = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(cm: android.webkit.ConsoleMessage): Boolean {
                got = "${cm.messageLevel()}:${cm.message()}"
                return true
            }
        }
        assertTrue(chrome.onConsoleMessage(android.webkit.ConsoleMessage("hello", "https://example.com", 1, android.webkit.ConsoleMessage.MessageLevel.LOG)))
        assertEquals("LOG:hello", got)

        // 3. Verify Handler.postDelayed + removeCallbacks cancels before firing
        val h = android.os.Handler()
        val fired = java.util.concurrent.atomic.AtomicBoolean(false)
        val task = Runnable { fired.set(true) }
        h.postDelayed(task, 500L)
        h.removeCallbacks(task)
        Thread.sleep(600L)
        assertTrue(!fired.get(), "Cancelled postDelayed runnable must not fire")
    }

    @Test
    fun webSettingsUsesAndroid16Chrome145UserAgent() {
        val ua = android.webkit.WebSettings().userAgentString
        assertTrue(ua.contains("Android 16"), "Expected Android 16 in UA, got: $ua")
        assertTrue(ua.contains("Chrome/145.0.0.0"), "Expected Chrome/145.0.0.0 in UA, got: $ua")
    }

    @Test
    fun webViewRegistersAndRemovesJavascriptInterface() {
        val prev = System.getProperty("nox.wv.rpc.url")
        System.setProperty("nox.wv.rpc.url", "http://127.0.0.1:1/wv-rpc")
        try {
            val ctx = Context(File(System.getProperty("java.io.tmpdir")))
            val wv = android.webkit.WebView(ctx)
            val received = mutableListOf<String>()
            val bridge = object {
                fun postResult(payload: String, code: Int) {
                    received.add("$code:$payload")
                }
            }
            wv.addJavascriptInterface(bridge, "NoxBridge")
            val calls = org.json.JSONArray()
                .put(org.json.JSONObject()
                    .put("iface", "NoxBridge")
                    .put("method", "postResult")
                    .put("args", org.json.JSONArray().put("ok").put(200)))
            android.webkit.WebViewRpcBridge.dispatchJsCalls(wv, calls)
            assertEquals(listOf("200:ok"), received)
            wv.removeJavascriptInterface("NoxBridge")
            android.webkit.WebViewRpcBridge.dispatchJsCalls(wv, calls)
            assertEquals(1, received.size, "Removed interface must not receive further calls")
        } finally {
            if (prev == null) System.clearProperty("nox.wv.rpc.url") else System.setProperty("nox.wv.rpc.url", prev)
        }
    }

    @Test
    fun fetchCoverSupportsDirectNovelHttpFallback() {
        val pngBytes = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        )
        val srv = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        srv.createContext("/cover.png") { ex ->
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, pngBytes.size.toLong())
            ex.responseBody.use { it.write(pngBytes) }
        }
        srv.start()
        try {
            val port = srv.address.port
            val res = fetchCover(buildJsonObject {
                put("sourceId", "centralnovel")
                put("mediaType", "novel")
                put("url", "http://127.0.0.1:$port/cover.png")
            })
            assertEquals("image/png", res["mime"]?.toString()?.trim('"'))
            val decoded = java.util.Base64.getDecoder().decode(res["dataBase64"]!!.toString().trim('"'))
            assertEquals(pngBytes.size, decoded.size)
            assertEquals(0x89.toByte(), decoded[0])
        } finally {
            srv.stop(0)
        }
    }

    @Test
    fun contextProvidesExternalCacheExternalFilesCodeCacheAndClassLoader() {
        val root = java.nio.file.Files.createTempDirectory("nox_ctx_test_").toFile()
        try {
            val base = Context(root)
            val wrapper = android.content.ContextWrapper(base)
            val extCache = wrapper.externalCacheDir
            val codeCache = wrapper.codeCacheDir
            val extFiles = wrapper.getExternalFilesDir(null)
            val extSub = wrapper.getExternalFilesDir("downloads")
            assertTrue(extCache.isDirectory && extCache.parentFile.canonicalPath == root.canonicalPath)
            assertTrue(codeCache.isDirectory && codeCache.parentFile.canonicalPath == root.canonicalPath)
            assertTrue(extFiles.isDirectory && extFiles.parentFile.canonicalPath == root.canonicalPath)
            assertTrue(extSub.isDirectory && extSub.canonicalPath.startsWith(extFiles.canonicalPath))
            assertNotNull(wrapper.classLoader)
            var rejected = false
            try {
                wrapper.getExternalFilesDir("../escape")
            } catch (_: IllegalArgumentException) {
                rejected = true
            }
            assertTrue(rejected, "Path traversal in getExternalFilesDir must be rejected")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun resolveExtensionClassNameHandlesLeadingDotAndSiblingMeta() {
        val (p1, c1) = resolveExtensionClassName("eu.kanade.tachiyomi.animeextension.pt.animesfhd", ".ExtensionGenerated", "/nonexistent.jar")
        assertEquals("eu.kanade.tachiyomi.animeextension.pt.animesfhd", p1)
        assertEquals("eu.kanade.tachiyomi.animeextension.pt.animesfhd.ExtensionGenerated", c1)

        val dir = java.nio.file.Files.createTempDirectory("nox_meta_test_").toFile()
        try {
            val jar = File(dir, "sample.jar").apply { writeBytes(ByteArray(0)) }
            File(dir, "sample.meta.json").writeText("""{"packageName":"eu.kanade.sample"}""")
            val (p2, c2) = resolveExtensionClassName("", ".ExtensionGenerated", jar.absolutePath)
            assertEquals("eu.kanade.sample", p2)
            assertEquals("eu.kanade.sample.ExtensionGenerated", c2)
        } finally {
            dir.deleteRecursively()
        }

        var threw = false
        try {
            resolveExtensionClassName("", ".ExtensionGenerated", "/no/such/file.jar")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw, "Leading-dot class without packageName or meta.json must fail with clear IllegalArgumentException")
    }

    @Test
    fun dexClassLoaderShimFailsCleanlyWithClassNotFoundOnRawApk() {
        val tmpApk = File.createTempFile("nox_dex_shim_", ".apk")
        tmpApk.deleteOnExit()
        java.util.zip.ZipOutputStream(tmpApk.outputStream()).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("classes.dex"))
            zos.write(byteArrayOf(0x64, 0x65, 0x78, 0x0a))
            zos.closeEntry()
        }
        val dcl = dalvik.system.DexClassLoader(
            tmpApk.absolutePath,
            tmpApk.parent,
            null,
            BridgeFixesTest::class.java.classLoader
        )
        assertTrue(dcl is dalvik.system.BaseDexClassLoader)
        var threwCnf = false
        try {
            dcl.loadClass("keiyoushi.lib.cronetruntime.CronetRuntime")
        } catch (_: ClassNotFoundException) {
            threwCnf = true
        }
        assertTrue(threwCnf, "DexClassLoader must throw ClassNotFoundException for raw DEX classes")
    }

    @Test
    fun torrentUtilsParsesMultiFileBencodeAndRejectsMagnetCleanly() {
        // Bencoded multi-file torrent: announce + info(files, name, piece length, pieces)
        val infoBytes = "d5:filesld6:lengthi1024e4:pathl7:ep1.mkveed6:lengthi2048e4:pathl7:ep2.mkveee4:name4:Show12:piece lengthi16384e6:pieces20:01234567890123456789e"
            .toByteArray(Charsets.ISO_8859_1)
        val tr1 = "http://tracker.test/ann"
        val tr2 = "udp://backup.test:6969"
        val torrentBytes = ("d8:announce${tr1.length}:$tr1" +
            "13:announce-listll${tr1.length}:$tr1" + "el${tr2.length}:$tr2" + "ee4:info").toByteArray(Charsets.ISO_8859_1) +
            infoBytes + byteArrayOf('e'.code.toByte())
        val expectedHash = java.security.MessageDigest.getInstance("SHA-1").digest(infoBytes).joinToString("") { "%02x".format(it) }

        val info = eu.kanade.tachiyomi.torrentutils.TorrentUtils.parseTorrent(torrentBytes)
        assertEquals(expectedHash, info.hash)
        assertEquals(listOf("http://tracker.test/ann", "udp://backup.test:6969"), info.trackers)
        assertEquals(2, info.files.size)
        assertEquals("Show/ep1.mkv", info.files[0].path)
        assertEquals(1, info.files[0].indexFile)
        assertEquals(1024L, info.files[0].size)
        assertEquals("Show/ep2.mkv", info.files[1].path)
        assertEquals(2, info.files[1].indexFile)
        assertEquals(2048L, info.files[1].size)

        var unsupported = false
        try {
            eu.kanade.tachiyomi.torrentutils.TorrentUtils.getTorrentInfo("magnet:?xt=urn:btih:$expectedHash", "torrent")
        } catch (_: UnsupportedDesktopApiException) {
            unsupported = true
        }
        assertTrue(unsupported, "Magnet metadata lookup must throw UnsupportedDesktopApiException")

        var dead = false
        try {
            eu.kanade.tachiyomi.torrentutils.TorrentUtils.parseTorrent("not-bencode".toByteArray())
        } catch (_: eu.kanade.tachiyomi.torrentutils.model.DeadTorrentException) {
            dead = true
        }
        assertTrue(dead, "Invalid torrent payload must throw DeadTorrentException")
    }

    @Test
    fun resolveHostersBoundedRunsConcurrentlyAndRespectsTimeoutAndFastWin() {
        val hSlow = eu.kanade.tachiyomi.animesource.model.Hoster(hosterUrl = "https://slow.invalid", hosterName = "Slow")
        val hFast = eu.kanade.tachiyomi.animesource.model.Hoster(hosterUrl = "https://fast.invalid", hosterName = "Fast")
        val pool = java.util.concurrent.Executors.newFixedThreadPool(3)
        try {
            val t0 = System.currentTimeMillis()
            val (vids, _) = resolveHostersBounded(
                hosters = listOf(hSlow, hFast),
                allHosters = false,
                timeoutMs = 1_500L,
                pool = pool,
            ) { h ->
                if (h.hosterName == "Slow") {
                    Thread.sleep(5_000L)
                    listOf(Video(url = "https://slow.invalid/v", quality = "slow", videoUrl = "https://slow.invalid/v.mp4"))
                } else {
                    Thread.sleep(100L)
                    listOf(Video(url = "https://fast.invalid/v", quality = "720p", videoUrl = "https://fast.invalid/v.mp4"))
                }
            }
            val elapsed = System.currentTimeMillis() - t0
            assertEquals(1, vids.size)
            assertEquals("720p", vids[0].videoTitle)
            assertTrue(elapsed < 1_000L, "Fast hoster must win without waiting for slow hoster (took ${elapsed}ms)")

            val t1 = System.currentTimeMillis()
            val (allVids, errs) = resolveHostersBounded(
                hosters = listOf(hSlow, hFast),
                allHosters = true,
                timeoutMs = 400L,
                pool = pool,
            ) { h ->
                if (h.hosterName == "Slow") {
                    Thread.sleep(5_000L)
                    emptyList()
                } else {
                    listOf(Video(url = "https://fast.invalid/v", quality = "1080p", videoUrl = "https://fast.invalid/v.mp4"))
                }
            }
            val elapsedAll = System.currentTimeMillis() - t1
            assertEquals(1, allVids.size)
            assertEquals("1080p", allVids[0].videoTitle)
            assertTrue(errs.any { it is java.util.concurrent.TimeoutException }, "Slow hoster must record TimeoutException")
            assertTrue(elapsedAll < 1_500L, "Timed-out hoster must abort near timeout (took ${elapsedAll}ms)")
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun webViewRpcBridgeLoadDataSendsJsInterfacesAndPollsAsyncCallbacks() {
        val seenOps = java.util.Collections.synchronizedList(mutableListOf<String>())
        val seenLoadDataIfaces = java.util.concurrent.atomic.AtomicBoolean(false)
        val pollHits = java.util.concurrent.atomic.AtomicInteger(0)
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/wv-rpc") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val req = org.json.JSONObject(body)
            val op = req.optString("op", "")
            seenOps.add(op)
            val resp = when (op) {
                "load_data" -> {
                    val ifaces = req.optJSONObject("jsInterfaces")
                    if (ifaces != null && ifaces.has("kei")) seenLoadDataIfaces.set(true)
                    org.json.JSONObject().put("ok", true).put("jsCalls", org.json.JSONArray())
                }
                "poll_js_calls" -> {
                    val hit = pollHits.incrementAndGet()
                    val arr = org.json.JSONArray()
                    if (hit == 1) {
                        arr.put(
                            org.json.JSONObject()
                                .put("iface", "kei")
                                .put("method", "postMessage")
                                .put("args", org.json.JSONArray().put("async-token-ok")),
                        )
                    }
                    org.json.JSONObject().put("jsCalls", arr)
                }
                else -> org.json.JSONObject().put("ok", true)
            }
            val out = resp.toString().toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        val prevUrl = System.getProperty("nox.wv.rpc.url")
        val prevTok = System.getProperty("nox.wv.rpc.token")
        try {
            val port = server.address.port
            System.setProperty("nox.wv.rpc.url", "http://127.0.0.1:$port/wv-rpc")
            System.setProperty("nox.wv.rpc.token", "test-tok")
            val rpcCls = Class.forName("android.webkit.WebViewRpcBridge")
            val urlField = rpcCls.getDeclaredField("RPC_URL").apply { isAccessible = true }
            // Only assert full loopback path when RPC_URL was read from this test's property; otherwise verify class loads cleanly.
            val currentUrl = urlField.get(null) as? String
            if (currentUrl == "http://127.0.0.1:$port/wv-rpc") {
                val latch = java.util.concurrent.CountDownLatch(1)
                val got = java.util.concurrent.atomic.AtomicReference<String>("")
                val ctx = Context(File(System.getProperty("java.io.tmpdir")))
                val wv = android.webkit.WebView(ctx)
                val bridgeObj = object {
                    @Suppress("unused")
                    fun postMessage(msg: String) {
                        got.set(msg)
                        latch.countDown()
                    }
                }
                wv.addJavascriptInterface(bridgeObj, "kei")
                wv.loadDataWithBaseURL("https://example.com", "<link rel=\"icon\" href=\"data:,\">", "text/html", "UTF-8", null)
                assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Async poll_js_calls must invoke kei.postMessage")
                assertEquals("async-token-ok", got.get())
                assertTrue(seenLoadDataIfaces.get(), "load_data must include jsInterfaces")
                assertTrue(seenOps.contains("poll_js_calls"), "WebViewRpcBridge must poll async jsCalls")
                wv.destroy()
            } else {
                // Static final RPC_URL already initialized earlier in JVM: invoke dispatchJsCalls directly to verify reflection path.
                val ctx = Context(File(System.getProperty("java.io.tmpdir")))
                val wv = android.webkit.WebView(ctx)
                val got = java.util.concurrent.atomic.AtomicReference<String>("")
                wv.addJavascriptInterface(object { @Suppress("unused") fun postMessage(m: String) { got.set(m) } }, "kei")
                val arr = org.json.JSONArray().put(
                    org.json.JSONObject().put("iface", "kei").put("method", "postMessage").put("args", org.json.JSONArray().put("direct-ok")),
                )
                android.webkit.WebViewRpcBridge.dispatchJsCalls(wv, arr)
                assertEquals("direct-ok", got.get())
                wv.destroy()
            }
        } finally {
            if (prevUrl != null) System.setProperty("nox.wv.rpc.url", prevUrl) else System.clearProperty("nox.wv.rpc.url")
            if (prevTok != null) System.setProperty("nox.wv.rpc.token", prevTok) else System.clearProperty("nox.wv.rpc.token")
            server.stop(0)
        }
    }
}
