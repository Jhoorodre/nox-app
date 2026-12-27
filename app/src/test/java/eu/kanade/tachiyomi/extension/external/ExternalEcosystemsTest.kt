package eu.kanade.tachiyomi.extension.external

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExternalEcosystemsTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        baseUrl = "http://127.0.0.1:$port"

        // Stremio addon mock
        server.createContext("/stremio/manifest.json") { ex ->
            respondJson(
                ex,
                """
                {
                  "id": "org.projectnox.testaddon",
                  "version": "1.0.0",
                  "name": "Nox Test Addon",
                  "types": ["series", "movie"],
                  "resources": ["catalog", "meta", "stream", "subtitles"],
                  "catalogs": [{ "type": "series", "id": "top", "name": "Top Series", "extra": [{ "name": "search" }] }]
                }
                """.trimIndent(),
            )
        }
        server.createContext("/stremio/catalog/series/top.json") { ex ->
            respondJson(ex, """{"metas":[{"id":"nox:1","type":"series","name":"Sample Show","poster":"$baseUrl/p.jpg"}]}""")
        }
        server.createContext("/stremio/meta/series/nox:1.json") { ex ->
            respondJson(ex, """{"meta":{"id":"nox:1","type":"series","name":"Sample Show","videos":[{"id":"nox:1:1","title":"Episode 1","season":1,"episode":1}]}}""")
        }
        server.createContext("/stremio/stream/series/nox:1:1.json") { ex ->
            respondJson(
                ex,
                """
                {"streams":[
                  {"title":"1080p MP4","url":"$baseUrl/video.mp4","behaviorHints":{"proxyHeaders":{"request":{"Referer":"$baseUrl"}}}},
                  {"title":"P2P Torrent","infoHash":"deadbeef0123456789"}
                ]}
                """.trimIndent(),
            )
        }
        server.createContext("/stremio/subtitles/series/nox:1:1.json") { ex ->
            respondJson(ex, """{"subtitles":[{"id":"pt","url":"$baseUrl/pt.srt","lang":"por"}]}""")
        }

        // Nuvio JS repo mock
        server.createContext("/nuvio/manifest.json") { ex ->
            respondJson(
                ex,
                """
                {
                  "name": "Nuvio Sample Repo",
                  "providers": [
                    { "id": "sample_js", "name": "Sample JS", "version": "1.2.0", "lang": "pt-BR", "scriptUrl": "sample.js" }
                  ]
                }
                """.trimIndent(),
            )
        }

        // CloudStream repo.json + plugins.json mock
        server.createContext("/cs/repo.json") { ex ->
            respondJson(ex, """{"name":"CS Test Repo","manifestVersion":1,"pluginLists":["$baseUrl/cs/plugins.json"]}""")
        }
        server.createContext("/cs/plugins.json") { ex ->
            respondJson(
                ex,
                """[{"internalName":"TestProvider","name":"Test Provider","version":3,"url":"$baseUrl/cs/TestProvider.cs3","language":"pt-br","tvTypes":["Anime"]}]""",
            )
        }

        // HTML error mock
        server.createContext("/bad.html") { ex ->
            val b = "<html><body>Captive portal</body></html>".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html")
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun `auto detects stremio nuvio cloudstream and persists without collisions`(@TempDir tmp: File) {
        val mgr = ExternalEcosystemManager(File(tmp, "external_repos.json"))
        assertTrue(mgr.listRepos().isEmpty())

        val sRes = mgr.addOrAutoDetect("$baseUrl/stremio/manifest.json")
        assertTrue(sRes is ExternalRepoAddResult.Stremio)

        val nRes = mgr.addOrAutoDetect("$baseUrl/nuvio/manifest.json")
        assertTrue(nRes is ExternalRepoAddResult.Nuvio)

        val cRes = mgr.addOrAutoDetect("$baseUrl/cs/repo.json")
        assertTrue(cRes is ExternalRepoAddResult.CloudStream)

        assertEquals(3, mgr.listRepos().size)

        // Ensure namespace separation prevents sourceId collisions even for identical names
        val idS = ExternalSourceId.compute(ExternalRepoFormat.STREMIO, "same_name")
        val idN = ExternalSourceId.compute(ExternalRepoFormat.NUVIO_JS, "same_name")
        val idC = ExternalSourceId.compute(ExternalRepoFormat.CLOUDSTREAM, "same_name")
        assertTrue(idS < 0L && idN < 0L && idC < 0L) // Anime namespace bit set
        assertEquals(3, setOf(idS, idN, idC).size)

        // Disable and remove
        val stremioId = (sRes as ExternalRepoAddResult.Stremio).record.id
        mgr.setEnabled(stremioId, false)
        assertFalse(mgr.listRepos().first { it.id == stremioId }.enabled)
        mgr.removeRepo(stremioId)
        assertEquals(2, mgr.listRepos().size)
    }

    @Test
    fun `stremio client fetches catalog meta streams subtitles and flags torrent infoHash`() {
        val client = StremioAddonClient()
        val manifest = client.fetchManifest("$baseUrl/stremio/manifest.json")
        assertEquals("org.projectnox.testaddon", manifest.id)
        assertTrue(manifest.supportsResource("stream"))

        val catalog = client.fetchCatalog(manifest, "series", "top")
        assertEquals(1, catalog.size)
        assertEquals("Sample Show", catalog[0].name)

        val meta = client.fetchMeta(manifest, "series", catalog[0].id)
        assertEquals(1, meta.videos.size)
        assertEquals(1, meta.videos[0].episode)

        val streams = client.fetchStreams(manifest, "series", meta.videos[0].id)
        assertEquals(2, streams.size)
        assertEquals("$baseUrl/video.mp4", streams[0].url)
        assertEquals(baseUrl, streams[0].headers["Referer"])
        assertTrue(streams[1].isTorrentInfoHash)
        assertTrue(!streams[1].unsupportedReason.isNullOrBlank())

        val subs = client.fetchSubtitles(manifest, "series", meta.videos[0].id)
        assertEquals("por", subs[0].lang)
    }

    @Test
    fun `nuvio safety rejects node fs and child_process imports`() {
        NuvioPluginSafety.validateScriptSource("function getStreams(id) { return []; }")
        assertThrows(IllegalArgumentException::class.java) {
            NuvioPluginSafety.validateScriptSource("const fs = require('fs'); fs.readFileSync('/etc/passwd');")
        }
        assertThrows(IllegalArgumentException::class.java) {
            NuvioPluginSafety.validateScriptSource("import cp from 'node:child_process';")
        }
    }

    @Test
    fun `cs3 validator accepts clean archive and blocks zip slip`(@TempDir tmp: File) {
        val validCs3 = File(tmp, "ok.cs3")
        ZipOutputStream(FileOutputStream(validCs3)).use { z ->
            z.putNextEntry(ZipEntry("manifest.json"))
            z.write("""{"pluginClassName":"com.example.TestPlugin","version":2}""".toByteArray(StandardCharsets.UTF_8))
            z.closeEntry()
            z.putNextEntry(ZipEntry("classes.dex"))
            z.write(byteArrayOf(0x64, 0x65, 0x78, 0x0A))
            z.closeEntry()
        }
        val info = Cs3ArchiveValidator.validate(validCs3)
        assertEquals("com.example.TestPlugin", info.pluginClassName)
        assertEquals(2, info.version)
        assertTrue(info.hasDex)
        assertFalse(info.hasNativeLibs)

        val evilCs3 = File(tmp, "evil.cs3")
        ZipOutputStream(FileOutputStream(evilCs3)).use { z ->
            z.putNextEntry(ZipEntry("../evil.sh"))
            z.write("boom".toByteArray())
            z.closeEntry()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Cs3ArchiveValidator.validate(evilCs3)
        }

        // Clean-room runtime shim returns metadata-only status for valid archive
        val shimRes = CloudStreamRuntimeShim.inspectAndGate(validCs3)
        assertEquals(CloudStreamLoadResult.CompatibilityStatus.VALIDATED_METADATA_ONLY, shimRes.status)
    }

    @Test
    fun `stremio anime source maps catalog episodes and rejects torrent-only streams`() = kotlinx.coroutines.runBlocking {
        val client = StremioAddonClient()
        val manifest = client.fetchManifest("$baseUrl/stremio/manifest.json")
        val source = StremioAnimeSource(manifest, client)
        assertTrue(source.id < 0L)
        val page = source.getPopularAnime(1)
        assertEquals(1, page.animes.size)
        val eps = source.getEpisodeList(page.animes[0])
        assertEquals(1, eps.size)
        val videos = source.getVideoList(eps[0])
        assertEquals(1, videos.size)
        assertEquals("$baseUrl/video.mp4", videos[0].videoUrl)
        assertEquals(1, videos[0].subtitleTracks.size)
    }

    @Test
    fun `rejects html payloads and insecure remote http urls`(@TempDir tmp: File) {
        val mgr = ExternalEcosystemManager(File(tmp, "ext.json"))
        assertThrows(IllegalArgumentException::class.java) {
            mgr.addOrAutoDetect("$baseUrl/bad.html")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExternalUrlGuard.normalizeAndValidate("http://example.com/manifest.json")
        }
    }

    @Test
    fun `nuvio async wrapper handles sync values promises and rejections`() {
        val script = NuvioJsRuntime.buildAsyncWrapperScript("""getStreams("ep-1")""")
        assertTrue(script.contains("__nox_done"))
        assertTrue(script.contains("__nox_ok"))
        assertTrue(script.contains("__nox_val"))
        assertTrue(script.contains("__nox_err"))
        assertTrue(script.contains("typeof __r.then === 'function'"))
        assertTrue(script.contains("""getStreams("ep-1")"""))
    }

    private fun respondJson(ex: com.sun.net.httpserver.HttpExchange, json: String) {
        val b = json.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(200, b.size.toLong())
        ex.responseBody.use { it.write(b) }
    }
}
