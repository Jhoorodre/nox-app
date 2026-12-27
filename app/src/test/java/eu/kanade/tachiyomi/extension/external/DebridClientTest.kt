package eu.kanade.tachiyomi.extension.external

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class DebridClientTest {

    private fun startMock(handler: (method: String, path: String) -> Triple<Int, String, Long>): Pair<HttpServer, List<String>> {
        val log = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.rawPath + (ex.requestURI.rawQuery?.let { "?$it" } ?: "")
            log += "${ex.requestMethod} $path"
            val (status, body, delayMs) = handler(ex.requestMethod, path)
            if (delayMs > 0) Thread.sleep(delayMs)
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            if (status == 204) {
                ex.sendResponseHeaders(204, -1)
            } else {
                ex.sendResponseHeaders(status, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            ex.close()
        }
        server.start()
        return server to log
    }

    private fun base(server: HttpServer) = "http://127.0.0.1:${server.address.port}"

    @Test
    fun `instant cache is strictly limited to TorBox and Premiumize`() {
        val client = DebridClient()
        assertTrue(DebridProviderId.TORBOX.supportsInstantCache)
        assertTrue(DebridProviderId.PREMIUMIZE.supportsInstantCache)
        assertFalse(DebridProviderId.REAL_DEBRID.supportsInstantCache)
        assertFalse(DebridProviderId.ALLDEBRID.supportsInstantCache)
        assertFalse(DebridProviderId.DEBRID_LINK.supportsInstantCache)
        listOf(DebridProviderId.REAL_DEBRID, DebridProviderId.ALLDEBRID, DebridProviderId.DEBRID_LINK).forEach { p ->
            assertThrows(DebridException.UnsupportedOperation::class.java) {
                client.checkCached(p, "tok-secret-1", listOf("deadbeef"))
            }
        }
    }

    @Test
    fun `in-memory vault stores retrieves and wipes cleanly`() {
        val vault = InMemoryDebridSecretVault()
        assertFalse(vault.hasKey(DebridProviderId.TORBOX))
        vault.saveKey(DebridProviderId.TORBOX, "  tb_key_123  ")
        assertTrue(vault.hasKey(DebridProviderId.TORBOX))
        assertEquals("tb_key_123", vault.loadKey(DebridProviderId.TORBOX))
        vault.deleteKey(DebridProviderId.TORBOX)
        assertNull(vault.loadKey(DebridProviderId.TORBOX))
    }

    @Test
    fun `all 5 providers fulfill official contract including multi-file episode match`() {
        val (srv, log) = startMock { method, path ->
            when {
                method == "GET" && path == "/v1/api/user/me" ->
                    Triple(200, """{"success":true,"data":{"email":"u@test.local","plan":1,"premium_expires_at":"2027-01-01"}}""", 0)
                method == "GET" && path.startsWith("/v1/api/torrents/checkcached") ->
                    Triple(200, """{"success":true,"data":{"deadbeef":{"name":"Show"}}}""", 0)
                method == "POST" && path == "/v1/api/torrents/createtorrent" ->
                    Triple(200, """{"success":true,"data":{"torrent_id":42}}""", 0)
                method == "GET" && path == "/v1/api/torrents/myitem?id=42&files=true" ->
                    Triple(200, """{"success":true,"data":{"download_state":"cached","files":[{"id":1,"short_name":"Show.S01E01.mkv","name":"Show/Show.S01E01.mkv","size":500},{"id":2,"short_name":"Show.S01E02.mkv","name":"Show/Show.S01E02.mkv","size":700},{"id":3,"short_name":"readme.nfo","name":"Show/readme.nfo","size":10}]}}""", 0)
                method == "GET" && path.startsWith("/v1/api/torrents/requestdl") && "file_id=2" in path ->
                    Triple(200, """{"success":true,"data":"https://cdn.example/ep2.mkv"}""", 0)
                method == "GET" && path == "/user" ->
                    Triple(200, """{"username":"rd_user","type":"premium","expiration":"2027-02-01"}""", 0)
                method == "POST" && path == "/torrents/addMagnet" ->
                    Triple(200, """{"id":"RD42"}""", 0)
                method == "GET" && path == "/torrents/info/RD42" ->
                    Triple(200, """{"status":"downloaded","files":[{"id":1,"path":"/S01E01.mkv","bytes":100},{"id":2,"path":"/S01E02.mkv","bytes":200}],"links":["https://real-debrid.com/d/abc"]}""", 0)
                method == "POST" && path == "/torrents/selectFiles/RD42" ->
                    Triple(204, "", 0)
                method == "POST" && path == "/unrestrict/link" ->
                    Triple(200, """{"download":"https://rd-cdn.example/ep2.mkv","filename":"S01E02.mkv","filesize":200}""", 0)
                method == "DELETE" && path == "/torrents/delete/RD42" ->
                    Triple(204, "", 0)
                method == "GET" && path == "/v4/user" ->
                    Triple(200, """{"status":"success","data":{"user":{"username":"ad_user","isPremium":true,"premiumUntil":1900000000}}}""", 0)
                method == "POST" && path == "/v4/magnet/upload" ->
                    Triple(200, """{"status":"success","data":{"magnets":[{"id":77}]}}""", 0)
                method == "POST" && path == "/v4.1/magnet/files" ->
                    Triple(200, """{"status":"success","data":{"magnets":[{"files":[{"n":"Pack","e":[{"n":"Show.S01E01.mp4","s":10,"l":"https://ad/1"},{"n":"Show.S01E03.mp4","s":30,"l":"https://ad/3"}]}]}]}}""", 0)
                method == "POST" && path == "/v4/link/unlock" ->
                    Triple(200, """{"status":"success","data":{"link":"https://ad-cdn.example/ep3.mp4","filename":"Show.S01E03.mp4","filesize":30}}""", 0)
                method == "GET" && path == "/account/info" ->
                    Triple(200, """{"status":"success","customer_id":"pm_1","premium_until":1900000000}""", 0)
                method == "POST" && path == "/cache/check" ->
                    Triple(200, """{"status":"success","response":[true,false]}""", 0)
                method == "POST" && path == "/transfer/directdl" ->
                    Triple(200, """{"status":"success","content":[{"path":"pack/S01E01.mkv","size":50,"link":"https://pm-cdn.example/1"},{"path":"pack/S01E02.mkv","size":90,"link":"https://pm-cdn.example/2"}]}""", 0)
                method == "GET" && path == "/account/infos" ->
                    Triple(200, """{"success":true,"value":{"username":"dl_user","accountType":1,"premiumLeft":86400}}""", 0)
                method == "POST" && path == "/seedbox/add" ->
                    Triple(200, """{"success":true,"value":{"id":"dl-9","files":[{"id":"f1","name":"Show.S01E01.mkv","size":100,"downloadUrl":"https://dl-cdn.example/1"},{"id":"f2","name":"sample.mkv","size":9999,"downloadUrl":"https://dl-cdn.example/s"}]}}""", 0)
                else -> Triple(404, """{"error":"not_found"}""", 0)
            }
        }
        try {
            val client = DebridClient(baseOverrides = DebridProviderId.entries.associateWith { base(srv) })
            assertTrue(client.checkAccount(DebridProviderId.TORBOX, "tb_tok").isPremium)
            val tbCache = client.checkCached(DebridProviderId.TORBOX, "tb_tok", listOf("deadbeef", "0000"))
            assertEquals(true, tbCache["deadbeef"])
            assertEquals(false, tbCache["0000"])
            val tbSess = client.addMagnetAndListFiles(DebridProviderId.TORBOX, "tb_tok", "magnet:?xt=urn:btih:deadbeef")
            val tbFile = DebridClient.selectEpisodeFile(tbSess.files, season = 1, episode = 2)!!
            assertEquals("2", tbFile.id)
            assertEquals("https://cdn.example/ep2.mkv", client.resolveFileDownload(DebridProviderId.TORBOX, "tb_tok", tbSess.torrentId, tbFile).url)

            assertTrue(client.checkAccount(DebridProviderId.REAL_DEBRID, "rd_tok").isPremium)
            val rdSess = client.addMagnetAndListFiles(DebridProviderId.REAL_DEBRID, "rd_tok", "magnet:?xt=urn:btih:1")
            val rdFile = DebridClient.selectEpisodeFile(rdSess.files, season = 1, episode = 2)!!
            assertEquals("https://rd-cdn.example/ep2.mkv", client.resolveFileDownload(DebridProviderId.REAL_DEBRID, "rd_tok", rdSess.torrentId, rdFile).url)
            client.cleanupRealDebridTorrent("rd_tok", rdSess.torrentId)

            assertTrue(client.checkAccount(DebridProviderId.ALLDEBRID, "ad_tok").isPremium)
            val adSess = client.addMagnetAndListFiles(DebridProviderId.ALLDEBRID, "ad_tok", "magnet:?xt=urn:btih:2")
            val adFile = DebridClient.selectEpisodeFile(adSess.files, season = 1, episode = 3)!!
            assertEquals("https://ad-cdn.example/ep3.mp4", client.resolveFileDownload(DebridProviderId.ALLDEBRID, "ad_tok", adSess.torrentId, adFile).url)

            assertTrue(client.checkAccount(DebridProviderId.PREMIUMIZE, "pm_tok").isPremium)
            val pmCache = client.checkCached(DebridProviderId.PREMIUMIZE, "pm_tok", listOf("aa", "bb"))
            assertEquals(true, pmCache["aa"])
            assertEquals(false, pmCache["bb"])
            val pmSess = client.addMagnetAndListFiles(DebridProviderId.PREMIUMIZE, "pm_tok", "magnet:?xt=urn:btih:3")
            val pmFile = DebridClient.selectEpisodeFile(pmSess.files, season = 1, episode = 2)!!
            assertEquals("https://pm-cdn.example/2", client.resolveFileDownload(DebridProviderId.PREMIUMIZE, "pm_tok", pmSess.torrentId, pmFile).url)

            assertTrue(client.checkAccount(DebridProviderId.DEBRID_LINK, "dl_tok").isPremium)
            val dlSess = client.addMagnetAndListFiles(DebridProviderId.DEBRID_LINK, "dl_tok", "magnet:?xt=urn:btih:4")
            val dlFile = DebridClient.selectEpisodeFile(dlSess.files, season = 1, episode = 1)!!
            assertEquals("Show.S01E01.mkv", dlFile.name)
            assertEquals("https://dl-cdn.example/1", client.resolveFileDownload(DebridProviderId.DEBRID_LINK, "dl_tok", dlSess.torrentId, dlFile).url)
            assertTrue(log.contains("GET /account/infos"))
            assertFalse(log.any { "/v2/user" in it })
        } finally {
            srv.stop(0)
        }
    }

    @Test
    fun `maps http statuses rd code 37 dl badToken timeout and redacts secret`() {
        val secret = "tok_leak_guard_xyz"
        val cases = listOf(
            400 to DebridException.BadRequest::class.java,
            401 to DebridException.Unauthorized::class.java,
            403 to DebridException.Forbidden::class.java,
            404 to DebridException.NotFound::class.java,
            409 to DebridException.NotCached::class.java,
            429 to DebridException.RateLimited::class.java,
            500 to DebridException.ServerError::class.java,
            503 to DebridException.ServerError::class.java,
        )
        for ((code, expected) in cases) {
            val (srv, _) = startMock { _, _ -> Triple(code, """{"error":"err_$code $secret"}""", 0) }
            try {
                val c = DebridClient(baseOverrides = mapOf(DebridProviderId.TORBOX to base(srv)))
                val ex = assertThrows(expected) { c.checkAccount(DebridProviderId.TORBOX, secret) }
                assertFalse(ex.message.orEmpty().contains(secret))
            } finally {
                srv.stop(0)
            }
        }
        val (rdSrv, _) = startMock { _, _ -> Triple(403, """{"error":"disabled_endpoint","error_code":37}""", 0) }
        val (dlSrv, _) = startMock { _, _ -> Triple(200, """{"success":false,"error":"badToken"}""", 0) }
        val (toSrv, _) = startMock { _, _ -> Triple(200, "{}", 700) }
        try {
            val rd = DebridClient(baseOverrides = mapOf(DebridProviderId.REAL_DEBRID to base(rdSrv)))
            assertThrows(DebridException.UnsupportedOperation::class.java) { rd.checkAccount(DebridProviderId.REAL_DEBRID, secret) }
            val dl = DebridClient(baseOverrides = mapOf(DebridProviderId.DEBRID_LINK to base(dlSrv)))
            assertThrows(DebridException.Unauthorized::class.java) { dl.checkAccount(DebridProviderId.DEBRID_LINK, secret) }
            val toClient = DebridClient(
                httpClient = OkHttpClient.Builder().readTimeout(150, TimeUnit.MILLISECONDS).build(),
                baseOverrides = mapOf(DebridProviderId.TORBOX to base(toSrv)),
            )
            assertThrows(DebridException.Timeout::class.java) { toClient.checkAccount(DebridProviderId.TORBOX, secret) }
        } finally {
            rdSrv.stop(0)
            dlSrv.stop(0)
            toSrv.stop(0)
        }
    }
}
