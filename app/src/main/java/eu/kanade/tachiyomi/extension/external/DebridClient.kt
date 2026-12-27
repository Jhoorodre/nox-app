package eu.kanade.tachiyomi.extension.external

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Clean-room native Debrid client strictly aligned with current official API docs
 * (Adendo 12 Sec. 8, verified in `r8-work/adendo12/debrid_api_specs.json`).
 *
 * Security rules:
 * - Zero API keys/tokens in logs, exceptions, or `toString()`.
 * - Instant-cache checks ONLY run on TorBox and Premiumize. Deprecated/removed endpoints on
 *   Real-Debrid (`error_code 37`), AllDebrid (`/v4/magnet/instant`), and Debrid-Link
 *   (`/seedbox/cached`) are NOT called.
 */
enum class DebridProviderId(
    val id: String,
    val displayName: String,
    val officialDocsUrl: String,
    val defaultBaseUrl: String,
    val supportsInstantCache: Boolean,
    val instantCacheNote: String,
) {
    TORBOX(
        id = "torbox",
        displayName = "TorBox",
        officialDocsUrl = "https://api-docs.torbox.app/",
        defaultBaseUrl = "https://api.torbox.app",
        supportsInstantCache = true,
        instantCacheNote = "Suportado oficialmente via GET/POST /v1/api/torrents/checkcached.",
    ),
    REAL_DEBRID(
        id = "real_debrid",
        displayName = "Real-Debrid",
        officialDocsUrl = "https://api.real-debrid.com/",
        defaultBaseUrl = "https://api.real-debrid.com/rest/1.0",
        supportsInstantCache = false,
        instantCacheNote = "Endpoint /torrents/instantAvailability descontinuado pelo Real-Debrid (error_code 37).",
    ),
    ALLDEBRID(
        id = "alldebrid",
        displayName = "AllDebrid",
        officialDocsUrl = "https://docs.alldebrid.com/",
        defaultBaseUrl = "https://api.alldebrid.com",
        supportsInstantCache = false,
        instantCacheNote = "Endpoint /v4/magnet/instant removido da API oficial do AllDebrid (HTTP 404).",
    ),
    PREMIUMIZE(
        id = "premiumize",
        displayName = "Premiumize",
        officialDocsUrl = "https://www.premiumize.me/api",
        defaultBaseUrl = "https://www.premiumize.me/api",
        supportsInstantCache = true,
        instantCacheNote = "Suportado oficialmente via POST /api/cache/check.",
    ),
    DEBRID_LINK(
        id = "debrid_link",
        displayName = "Debrid-Link",
        officialDocsUrl = "https://debrid-link.com/api_doc/v2/introduction",
        defaultBaseUrl = "https://debrid-link.com/api/v2",
        supportsInstantCache = false,
        instantCacheNote = "Endpoint /seedbox/cached removido da API pública v2 do Debrid-Link.",
    ),
    ;

    companion object {
        fun fromId(id: String): DebridProviderId? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

sealed class DebridException(message: String) : Exception(message) {
    class Unauthorized(message: String) : DebridException(message)
    class Forbidden(message: String) : DebridException(message)
    class NotFound(message: String) : DebridException(message)
    class NotCached(message: String) : DebridException(message)
    class RateLimited(message: String) : DebridException(message)
    class BadRequest(message: String) : DebridException(message)
    class ServerError(message: String) : DebridException(message)
    class Timeout(message: String) : DebridException(message)
    class InvalidResponse(message: String) : DebridException(message)
    class UnsupportedOperation(message: String) : DebridException(message)
    class Network(message: String) : DebridException(message)
}

data class DebridAccountInfo(
    val provider: DebridProviderId,
    val connected: Boolean,
    val username: String,
    val isPremium: Boolean,
    val expiresAt: String? = null,
    val detail: String = "",
)

data class DebridFileEntry(
    val id: String,
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val downloadUrl: String? = null,
)

data class DebridTorrentSession(
    val provider: DebridProviderId,
    val torrentId: String,
    val status: String,
    val files: List<DebridFileEntry>,
)

data class DebridResolvedStream(
    val provider: DebridProviderId,
    val url: String,
    val filename: String,
    val sizeBytes: Long,
    val cached: Boolean? = null,
    val selectedFileId: String? = null,
)

class DebridClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val baseOverrides: Map<DebridProviderId, String> = emptyMap(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    override fun toString(): String = "DebridClient(overrides=${baseOverrides.size})"

    private fun baseUrl(provider: DebridProviderId): String =
        (baseOverrides[provider] ?: provider.defaultBaseUrl).trimEnd('/')

    private fun requireKey(apiKey: String): String {
        val clean = apiKey.trim()
        if (clean.isEmpty()) throw DebridException.Unauthorized("Chave de API vazia.")
        return clean
    }

    private fun sendJson(provider: DebridProviderId, req: Request, secret: String): Pair<Int, JsonObject?> {
        val resp = try {
            httpClient.newCall(req).execute()
        } catch (e: SocketTimeoutException) {
            throw DebridException.Timeout(redactSecret(e.message ?: "timeout", secret))
        } catch (e: InterruptedIOException) {
            throw DebridException.Timeout(redactSecret(e.message ?: "timeout", secret))
        } catch (e: Exception) {
            throw DebridException.Network(redactSecret(e.message ?: e.javaClass.simpleName, secret))
        }
        return resp.use { r ->
            val code = r.code
            val body = r.body.string()
            if (code == 204) return@use code to null
            val parsedObj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            if (code !in 200..299) {
                if (parsedObj != null) checkEnvelopeError(provider, parsedObj, secret)
                throw mapHttpStatus(code, body, secret)
            }
            val obj = parsedObj ?: throw DebridException.InvalidResponse(redactSecret("Resposta JSON inválida", secret))
            checkEnvelopeError(provider, obj, secret)
            code to obj
        }
    }

    fun checkAccount(provider: DebridProviderId, apiKey: String): DebridAccountInfo {
        val key = requireKey(apiKey)
        val base = baseUrl(provider)
        val url = when (provider) {
            DebridProviderId.TORBOX -> "$base/v1/api/user/me"
            DebridProviderId.REAL_DEBRID -> "$base/user"
            DebridProviderId.ALLDEBRID -> "$base/v4/user"
            DebridProviderId.PREMIUMIZE -> "$base/account/info"
            DebridProviderId.DEBRID_LINK -> "$base/account/infos"
        }
        val req = Request.Builder().url(url).header("Authorization", "Bearer $key").get().build()
        val (_, obj) = sendJson(provider, req, key)
        val root = obj ?: throw DebridException.InvalidResponse("Resposta vazia.")
        return when (provider) {
            DebridProviderId.TORBOX -> {
                val data = root["data"] as? JsonObject
                val email = data?.str("email") ?: "conta"
                val plan = data?.lng("plan") ?: 0L
                DebridAccountInfo(provider, true, email, plan > 0L, data?.str("premium_expires_at"), "plan=$plan")
            }
            DebridProviderId.REAL_DEBRID -> {
                val type = root.str("type") ?: "free"
                DebridAccountInfo(
                    provider = provider,
                    connected = true,
                    username = root.str("username") ?: "conta",
                    isPremium = type.equals("premium", ignoreCase = true),
                    expiresAt = root.str("expiration"),
                    detail = type,
                )
            }
            DebridProviderId.ALLDEBRID -> {
                val user = (root["data"] as? JsonObject)?.get("user") as? JsonObject
                val prem = user?.bool("isPremium") ?: false
                DebridAccountInfo(
                    provider = provider,
                    connected = true,
                    username = user?.str("username") ?: "conta",
                    isPremium = prem,
                    expiresAt = user?.lng("premiumUntil")?.toString(),
                    detail = if (prem) "premium" else "free",
                )
            }
            DebridProviderId.PREMIUMIZE -> {
                val exp = root.lng("premium_until")
                DebridAccountInfo(
                    provider = provider,
                    connected = true,
                    username = root.str("customer_id") ?: "conta",
                    isPremium = (exp ?: 0L) > 0L,
                    expiresAt = exp?.toString(),
                    detail = "premiumize",
                )
            }
            DebridProviderId.DEBRID_LINK -> {
                val value = root["value"] as? JsonObject
                val accType = value?.lng("accountType") ?: 0L
                DebridAccountInfo(
                    provider = provider,
                    connected = true,
                    username = value?.str("username") ?: "conta",
                    isPremium = accType > 0L,
                    expiresAt = value?.lng("premiumLeft")?.toString(),
                    detail = "accountType=$accType",
                )
            }
        }
    }

    fun checkCached(provider: DebridProviderId, apiKey: String, hashes: List<String>): Map<String, Boolean> {
        if (!provider.supportsInstantCache) {
            throw DebridException.UnsupportedOperation(provider.instantCacheNote)
        }
        val key = requireKey(apiKey)
        if (hashes.isEmpty()) return emptyMap()
        val base = baseUrl(provider)
        val out = LinkedHashMap<String, Boolean>()
        return when (provider) {
            DebridProviderId.TORBOX -> {
                val joined = hashes.joinToString(",") { it.lowercase() }
                val req = Request.Builder()
                    .url("$base/v1/api/torrents/checkcached?hash=$joined&format=object")
                    .header("Authorization", "Bearer $key")
                    .get()
                    .build()
                val (_, obj) = sendJson(provider, req, key)
                val data = obj?.get("data") as? JsonObject
                for (h in hashes) {
                    val low = h.lowercase()
                    val v = data?.get(low)
                    out[low] = v != null && v.toString() != "null"
                }
                out
            }
            DebridProviderId.PREMIUMIZE -> {
                val fb = FormBody.Builder()
                hashes.forEach { fb.add("items[]", it) }
                val req = Request.Builder()
                    .url("$base/cache/check")
                    .header("Authorization", "Bearer $key")
                    .post(fb.build())
                    .build()
                val (_, obj) = sendJson(provider, req, key)
                val arr = obj?.get("response") as? JsonArray
                hashes.forEachIndexed { idx, h ->
                    val hit = (arr?.getOrNull(idx) as? JsonPrimitive)?.booleanOrNull ?: false
                    out[h.lowercase()] = hit
                }
                out
            }
            else -> throw DebridException.UnsupportedOperation(provider.instantCacheNote)
        }
    }

    fun addMagnetAndListFiles(provider: DebridProviderId, apiKey: String, magnet: String): DebridTorrentSession {
        val key = requireKey(apiKey)
        val base = baseUrl(provider)
        return when (provider) {
            DebridProviderId.TORBOX -> {
                val mp = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("magnet", magnet)
                    .addFormDataPart("add_only_if_cached", "true")
                    .addFormDataPart("allow_zip", "false")
                    .build()
                val createReq = Request.Builder()
                    .url("$base/v1/api/torrents/createtorrent")
                    .header("Authorization", "Bearer $key")
                    .post(mp)
                    .build()
                val (_, created) = sendJson(provider, createReq, key)
                val tid = (created?.get("data") as? JsonObject)?.str("torrent_id")
                    ?: throw DebridException.InvalidResponse("TorBox sem torrent_id")
                val infoReq = Request.Builder()
                    .url("$base/v1/api/torrents/myitem?id=$tid&files=true")
                    .header("Authorization", "Bearer $key")
                    .get()
                    .build()
                val (_, info) = sendJson(provider, infoReq, key)
                val item = info?.get("data") as? JsonObject
                val files = (item?.get("files") as? JsonArray).orEmpty().mapNotNull { el ->
                    val f = el as? JsonObject ?: return@mapNotNull null
                    val id = f.str("id") ?: return@mapNotNull null
                    val path = f.str("name").orEmpty()
                    val name = f.str("short_name") ?: path.substringAfterLast('/')
                    DebridFileEntry(id, name, path, f.lng("size") ?: 0L)
                }
                DebridTorrentSession(provider, tid, item?.str("download_state") ?: "ready", files)
            }
            DebridProviderId.REAL_DEBRID -> {
                val addReq = Request.Builder()
                    .url("$base/torrents/addMagnet")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("magnet", magnet).build())
                    .build()
                val (_, added) = sendJson(provider, addReq, key)
                val tid = added?.str("id") ?: throw DebridException.InvalidResponse("Real-Debrid sem id")
                val infoReq = Request.Builder()
                    .url("$base/torrents/info/$tid")
                    .header("Authorization", "Bearer $key")
                    .get()
                    .build()
                val (_, info) = sendJson(provider, infoReq, key)
                val files = (info?.get("files") as? JsonArray).orEmpty().mapNotNull { el ->
                    val f = el as? JsonObject ?: return@mapNotNull null
                    val id = f.str("id") ?: return@mapNotNull null
                    val path = f.str("path").orEmpty()
                    DebridFileEntry(id, path.substringAfterLast('/'), path, f.lng("bytes") ?: 0L)
                }
                DebridTorrentSession(provider, tid, info?.str("status") ?: "unknown", files)
            }
            DebridProviderId.ALLDEBRID -> {
                val upReq = Request.Builder()
                    .url("$base/v4/magnet/upload")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("magnets[]", magnet).build())
                    .build()
                val (_, up) = sendJson(provider, upReq, key)
                val magId = (((up?.get("data") as? JsonObject)?.get("magnets") as? JsonArray)
                    ?.firstOrNull() as? JsonObject)?.str("id")
                    ?: throw DebridException.InvalidResponse("AllDebrid sem magnet id")
                val filesReq = Request.Builder()
                    .url("$base/v4.1/magnet/files")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("id[]", magId).build())
                    .build()
                val (_, fres) = sendJson(provider, filesReq, key)
                val files = mutableListOf<DebridFileEntry>()
                fun walk(nodes: JsonArray, prefix: String) {
                    for (el in nodes) {
                        val o = el as? JsonObject ?: continue
                        val n = o.str("n").orEmpty()
                        val path = if (prefix.isEmpty()) n else "$prefix/$n"
                        val children = o["e"] as? JsonArray
                        val link = o.str("l")
                        when {
                            children != null -> walk(children, path)
                            !link.isNullOrBlank() -> files += DebridFileEntry(
                                id = files.size.toString(),
                                name = n,
                                path = path,
                                sizeBytes = o.lng("s") ?: 0L,
                                downloadUrl = link,
                            )
                        }
                    }
                }
                val tree = (((fres?.get("data") as? JsonObject)?.get("magnets") as? JsonArray)
                    ?.firstOrNull() as? JsonObject)?.get("files") as? JsonArray
                if (tree != null) walk(tree, "")
                DebridTorrentSession(provider, magId, "ready", files)
            }
            DebridProviderId.PREMIUMIZE -> {
                val req = Request.Builder()
                    .url("$base/transfer/directdl")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("src", magnet).build())
                    .build()
                val (_, obj) = sendJson(provider, req, key)
                val files = (obj?.get("content") as? JsonArray).orEmpty().mapIndexedNotNull { idx, el ->
                    val f = el as? JsonObject ?: return@mapIndexedNotNull null
                    val path = f.str("path").orEmpty()
                    val link = f.str("link") ?: return@mapIndexedNotNull null
                    DebridFileEntry(idx.toString(), path.substringAfterLast('/'), path, f.lng("size") ?: 0L, link)
                }
                DebridTorrentSession(provider, "directdl", "ready", files)
            }
            DebridProviderId.DEBRID_LINK -> {
                val req = Request.Builder()
                    .url("$base/seedbox/add")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("url", magnet).build())
                    .build()
                val (_, obj) = sendJson(provider, req, key)
                val value = obj?.get("value") as? JsonObject
                val tid = value?.str("id") ?: throw DebridException.InvalidResponse("Debrid-Link sem id")
                val files = (value["files"] as? JsonArray).orEmpty().mapNotNull { el ->
                    val f = el as? JsonObject ?: return@mapNotNull null
                    val id = f.str("id") ?: return@mapNotNull null
                    val name = f.str("name").orEmpty()
                    DebridFileEntry(id, name, name, f.lng("size") ?: 0L, f.str("downloadUrl"))
                }
                DebridTorrentSession(provider, tid, "ready", files)
            }
        }
    }

    fun resolveFileDownload(
        provider: DebridProviderId,
        apiKey: String,
        torrentId: String,
        file: DebridFileEntry,
    ): DebridResolvedStream {
        val key = requireKey(apiKey)
        val base = baseUrl(provider)
        return when (provider) {
            DebridProviderId.TORBOX -> {
                val enc = URLEncoder.encode(key, StandardCharsets.UTF_8.name())
                val req = Request.Builder()
                    .url("$base/v1/api/torrents/requestdl?token=$enc&torrent_id=$torrentId&file_id=${file.id}")
                    .header("Authorization", "Bearer $key")
                    .get()
                    .build()
                val (_, obj) = sendJson(provider, req, key)
                val dl = obj?.str("data") ?: throw DebridException.InvalidResponse("TorBox requestdl sem URL")
                DebridResolvedStream(provider, dl, file.name, file.sizeBytes, cached = true, selectedFileId = file.id)
            }
            DebridProviderId.REAL_DEBRID -> {
                val selReq = Request.Builder()
                    .url("$base/torrents/selectFiles/$torrentId")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("files", file.id).build())
                    .build()
                sendJson(provider, selReq, key)
                val infoReq = Request.Builder()
                    .url("$base/torrents/info/$torrentId")
                    .header("Authorization", "Bearer $key")
                    .get()
                    .build()
                val (_, info) = sendJson(provider, infoReq, key)
                val link = ((info?.get("links") as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull
                    ?: throw DebridException.NotCached("Real-Debrid sem link após selectFiles")
                val unReq = Request.Builder()
                    .url("$base/unrestrict/link")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("link", link).build())
                    .build()
                val (_, un) = sendJson(provider, unReq, key)
                val dl = un?.str("download") ?: throw DebridException.InvalidResponse("Real-Debrid unrestrict sem download")
                DebridResolvedStream(
                    provider = provider,
                    url = dl,
                    filename = un.str("filename") ?: file.name,
                    sizeBytes = un.lng("filesize") ?: file.sizeBytes,
                    selectedFileId = file.id,
                )
            }
            DebridProviderId.ALLDEBRID -> {
                val rawLink = file.downloadUrl ?: throw DebridException.InvalidResponse("AllDebrid arquivo sem link")
                val req = Request.Builder()
                    .url("$base/v4/link/unlock")
                    .header("Authorization", "Bearer $key")
                    .post(FormBody.Builder().add("link", rawLink).build())
                    .build()
                val (_, obj) = sendJson(provider, req, key)
                val data = obj?.get("data") as? JsonObject
                val dl = data?.str("link") ?: throw DebridException.InvalidResponse("AllDebrid unlock sem link")
                DebridResolvedStream(
                    provider = provider,
                    url = dl,
                    filename = data.str("filename") ?: file.name,
                    sizeBytes = data.lng("filesize") ?: file.sizeBytes,
                    selectedFileId = file.id,
                )
            }
            DebridProviderId.PREMIUMIZE -> {
                val dl = file.downloadUrl ?: throw DebridException.InvalidResponse("Premiumize arquivo sem link direto")
                DebridResolvedStream(provider, dl, file.name, file.sizeBytes, cached = true, selectedFileId = file.id)
            }
            DebridProviderId.DEBRID_LINK -> {
                val dl = file.downloadUrl?.takeIf { it.isNotBlank() }
                    ?: throw DebridException.InvalidResponse("Debrid-Link arquivo sem downloadUrl")
                DebridResolvedStream(provider, dl, file.name, file.sizeBytes, selectedFileId = file.id)
            }
        }
    }

    fun cleanupRealDebridTorrent(apiKey: String, torrentId: String) {
        val key = requireKey(apiKey)
        val base = baseUrl(DebridProviderId.REAL_DEBRID)
        val req = Request.Builder()
            .url("$base/torrents/delete/$torrentId")
            .header("Authorization", "Bearer $key")
            .delete()
            .build()
        sendJson(DebridProviderId.REAL_DEBRID, req, key)
    }

    companion object {
        private val VIDEO_EXTS = listOf(".mkv", ".mp4", ".avi", ".webm", ".mov", ".m4v", ".ts")

        fun redactSecret(text: String, secret: String): String {
            val trimmed = secret.trim()
            if (trimmed.isEmpty()) return text
            var out = text.replace(trimmed, "[REDACTED]")
            val enc = runCatching { URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name()) }.getOrNull()
            if (!enc.isNullOrEmpty() && enc != trimmed) {
                out = out.replace(enc, "[REDACTED]")
            }
            return out
        }

        private fun isVideoFile(name: String): Boolean {
            val low = name.lowercase()
            if ("sample" in low && "sampler" !in low) return false
            return VIDEO_EXTS.any { low.endsWith(it) }
        }

        private fun matchesEpisode(name: String, season: Int, episode: Int): Boolean {
            val low = name.lowercase()
            val s2 = "s%02de%02d".format(season, episode)
            val s1 = "s%de%02d".format(season, episode)
            val x2 = "%dx%02d".format(season, episode)
            val x22 = "%02dx%02d".format(season, episode)
            val epW = "ep %02d".format(episode)
            if (s2 in low || s1 in low || x2 in low || x22 in low || epW in low) return true
            if (season <= 1) {
                val re = Regex("(^|[^a-z0-9])e%02d([^0-9]|$)".format(episode))
                if (re.containsMatchIn(low)) return true
            }
            return false
        }

        fun selectEpisodeFile(
            files: List<DebridFileEntry>,
            season: Int? = null,
            episode: Int? = null,
            preferredFileId: String? = null,
        ): DebridFileEntry? {
            if (files.isEmpty()) return null
            preferredFileId?.let { pid -> files.firstOrNull { it.id == pid }?.let { return it } }
            val pool = files.filter { isVideoFile(it.name) || isVideoFile(it.path) }.ifEmpty { files }
            if (season != null && episode != null) {
                pool.filter { matchesEpisode(it.name, season, episode) || matchesEpisode(it.path, season, episode) }
                    .maxByOrNull { it.sizeBytes }
                    ?.let { return it }
            }
            return pool.maxByOrNull { it.sizeBytes }
        }

        private fun mapHttpStatus(status: Int, body: String, secret: String): DebridException {
            val snippet = redactSecret(body, secret).take(240)
            return when (status) {
                400, 422 -> DebridException.BadRequest("HTTP $status: $snippet")
                401 -> DebridException.Unauthorized("HTTP 401: $snippet")
                403 -> DebridException.Forbidden("HTTP 403: $snippet")
                404 -> DebridException.NotFound("HTTP 404: $snippet")
                409 -> DebridException.NotCached("HTTP 409: $snippet")
                429 -> DebridException.RateLimited("HTTP 429: $snippet")
                in 500..599 -> DebridException.ServerError("HTTP $status: $snippet")
                else -> DebridException.InvalidResponse("HTTP $status: $snippet")
            }
        }

        private fun checkEnvelopeError(provider: DebridProviderId, root: JsonObject, secret: String) {
            when (provider) {
                DebridProviderId.TORBOX -> if (root.bool("success") == false) {
                    val code = root.str("error") ?: "UNKNOWN"
                    val detail = redactSecret(root.str("detail") ?: code, secret)
                    throw when (code) {
                        "NO_AUTH", "BAD_TOKEN" -> DebridException.Unauthorized("$code: $detail")
                        "OVERSIZED" -> DebridException.Forbidden("$code: $detail")
                        else -> DebridException.BadRequest("$code: $detail")
                    }
                }
                DebridProviderId.REAL_DEBRID -> {
                    val err = root.str("error") ?: return
                    val code = root.int("error_code") ?: 0
                    val msg = redactSecret(err, secret)
                    throw when (code) {
                        8 -> DebridException.Unauthorized("code $code: $msg")
                        9, 14, 20 -> DebridException.Forbidden("code $code: $msg")
                        34 -> DebridException.RateLimited("code $code: $msg")
                        37 -> DebridException.UnsupportedOperation("code 37 (endpoint descontinuado): $msg")
                        else -> DebridException.BadRequest("code $code: $msg")
                    }
                }
                DebridProviderId.ALLDEBRID -> if (root.str("status") == "error") {
                    val err = root["error"] as? JsonObject
                    val code = err?.str("code") ?: "ERROR"
                    val msg = redactSecret(err?.str("message") ?: code, secret)
                    throw when (code) {
                        "AUTH_MISSING_APIKEY", "AUTH_BAD_APIKEY" -> DebridException.Unauthorized("$code: $msg")
                        "AUTH_BLOCKED", "AUTH_USER_BANNED" -> DebridException.Forbidden("$code: $msg")
                        else -> DebridException.BadRequest("$code: $msg")
                    }
                }
                DebridProviderId.PREMIUMIZE -> if (root.str("status") == "error") {
                    val msg = redactSecret(root.str("message") ?: "error", secret)
                    val low = msg.lowercase()
                    if ("auth" in low || "token" in low || "not logged" in low) {
                        throw DebridException.Unauthorized(msg)
                    }
                    throw DebridException.BadRequest(msg)
                }
                DebridProviderId.DEBRID_LINK -> if (root.bool("success") == false) {
                    val err = root.str("error") ?: "unknown"
                    val clean = redactSecret(err, secret)
                    throw when (err) {
                        "badToken", "badSign" -> DebridException.Unauthorized(clean)
                        "floodDetected" -> DebridException.RateLimited(clean)
                        "maxTorrent", "maxData", "maxLink" -> DebridException.Forbidden(clean)
                        "badId" -> DebridException.NotFound(clean)
                        else -> DebridException.BadRequest(clean)
                    }
                }
            }
        }
    }
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.lng(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
