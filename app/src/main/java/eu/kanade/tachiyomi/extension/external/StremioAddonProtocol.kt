package eu.kanade.tachiyomi.extension.external

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

@Serializable
data class StremioResourceSpec(
    val name: String,
    val types: List<String> = emptyList(),
    val idPrefixes: List<String> = emptyList(),
)

@Serializable
data class StremioCatalogSpec(
    val type: String,
    val id: String,
    val name: String = "",
    val supportsSearch: Boolean = false,
)

@Serializable
data class StremioManifest(
    val id: String,
    val version: String,
    val name: String,
    val description: String = "",
    val logo: String = "",
    val types: List<String> = emptyList(),
    val resources: List<StremioResourceSpec> = emptyList(),
    val catalogs: List<StremioCatalogSpec> = emptyList(),
    val idPrefixes: List<String> = emptyList(),
    val baseUrl: String,
    val manifestUrl: String,
    val sourceId: Long,
) {
    fun supportsResource(name: String): Boolean =
        resources.any { it.name.equals(name, ignoreCase = true) }
}

@Serializable
data class StremioMetaPreview(
    val id: String,
    val type: String,
    val name: String,
    val poster: String = "",
    val description: String = "",
)

@Serializable
data class StremioVideoItem(
    val id: String,
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
    val released: String = "",
)

@Serializable
data class StremioMetaDetail(
    val id: String,
    val type: String,
    val name: String,
    val poster: String = "",
    val background: String = "",
    val description: String = "",
    val genres: List<String> = emptyList(),
    val videos: List<StremioVideoItem> = emptyList(),
)

@Serializable
data class StremioStreamItem(
    val title: String,
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val isTorrentInfoHash: Boolean = false,
    val infoHash: String = "",
    val unsupportedReason: String? = null,
)

@Serializable
data class StremioSubtitleItem(
    val id: String,
    val url: String,
    val lang: String,
)

/**
 * Clean-room HTTP client for the open Stremio Addon Protocol (`manifest.json`, `/catalog`,
 * `/meta`, `/stream`, `/subtitles`). Shared by Stremio add-ons and Nuvio HTTP add-ons.
 */
class StremioAddonClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun canonicalizeManifestUrl(rawUrl: String): String {
        val valid = ExternalUrlGuard.normalizeAndValidate(rawUrl).trimEnd('/')
        return if (valid.endsWith("/manifest.json", ignoreCase = true)) valid else "$valid/manifest.json"
    }

    fun fetchManifest(rawUrl: String): StremioManifest {
        val manifestUrl = canonicalizeManifestUrl(rawUrl)
        val body = getBounded(manifestUrl)
        return parseManifest(manifestUrl, body)
    }

    fun parseManifest(manifestUrl: String, body: String): StremioManifest {
        val obj = json.parseToJsonElement(body).jsonObject
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val version = obj["version"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(id.isNotBlank() && name.isNotBlank() && version.isNotBlank()) {
            "Stremio manifest missing required id/name/version"
        }
        val baseUrl = manifestUrl.substringBeforeLast("/manifest.json", missingDelimiterValue = manifestUrl).trimEnd('/')
        val types = (obj["types"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val idPrefixes = (obj["idPrefixes"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val resources = (obj["resources"] as? JsonArray)?.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.let { StremioResourceSpec(name = it, types = types, idPrefixes = idPrefixes) }
                is JsonObject -> {
                    val rName = el["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val rTypes = (el["types"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty().ifEmpty { types }
                    val rPref = (el["idPrefixes"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty().ifEmpty { idPrefixes }
                    StremioResourceSpec(name = rName, types = rTypes, idPrefixes = rPref)
                }
                else -> null
            }
        }.orEmpty()
        val catalogs = (obj["catalogs"] as? JsonArray)?.mapNotNull { el ->
            val co = el as? JsonObject ?: return@mapNotNull null
            val cType = co["type"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val cId = co["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val cName = co["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val supportsSearch = (co["extra"] as? JsonArray)?.any { extra ->
                (extra as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.equals("search", ignoreCase = true)
            } ?: false
            StremioCatalogSpec(type = cType, id = cId, name = cName, supportsSearch = supportsSearch)
        }.orEmpty()

        return StremioManifest(
            id = id,
            version = version,
            name = name,
            description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            logo = obj["logo"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            types = types,
            resources = resources,
            catalogs = catalogs,
            idPrefixes = idPrefixes,
            baseUrl = baseUrl,
            manifestUrl = manifestUrl,
            sourceId = ExternalSourceId.compute(ExternalRepoFormat.STREMIO, id),
        )
    }

    fun fetchCatalog(
        manifest: StremioManifest,
        type: String,
        catalogId: String,
        search: String? = null,
        skip: Int = 0,
    ): List<StremioMetaPreview> {
        val extras = buildList {
            if (!search.isNullOrBlank()) add("search=${encodeSegment(search)}")
            if (skip > 0) add("skip=$skip")
        }
        val url = if (extras.isEmpty()) {
            "${manifest.baseUrl}/catalog/${encodeSegment(type)}/${encodeSegment(catalogId)}.json"
        } else {
            "${manifest.baseUrl}/catalog/${encodeSegment(type)}/${encodeSegment(catalogId)}/${extras.joinToString("&")}.json"
        }
        val obj = json.parseToJsonElement(getBounded(url)).jsonObject
        return (obj["metas"] as? JsonArray)?.mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null
            val id = m["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = m["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            StremioMetaPreview(
                id = id,
                type = m["type"]?.jsonPrimitive?.contentOrNull ?: type,
                name = name,
                poster = m["poster"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                description = m["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }.orEmpty()
    }

    fun fetchMeta(manifest: StremioManifest, type: String, id: String): StremioMetaDetail {
        val url = "${manifest.baseUrl}/meta/${encodeSegment(type)}/${encodeSegment(id)}.json"
        val obj = json.parseToJsonElement(getBounded(url)).jsonObject
        val m = obj["meta"]?.jsonObject ?: throw IllegalStateException("Stremio meta response missing 'meta' object")
        val videos = (m["videos"] as? JsonArray)?.mapNotNull { el ->
            val vo = el as? JsonObject ?: return@mapNotNull null
            val vid = vo["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            StremioVideoItem(
                id = vid,
                title = vo["title"]?.jsonPrimitive?.contentOrNull ?: vo["name"]?.jsonPrimitive?.contentOrNull ?: vid,
                season = vo["season"]?.jsonPrimitive?.intOrNull,
                episode = vo["episode"]?.jsonPrimitive?.intOrNull,
                released = vo["released"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }.orEmpty()
        return StremioMetaDetail(
            id = m["id"]?.jsonPrimitive?.contentOrNull ?: id,
            type = m["type"]?.jsonPrimitive?.contentOrNull ?: type,
            name = m["name"]?.jsonPrimitive?.contentOrNull ?: id,
            poster = m["poster"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            background = m["background"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            description = m["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            genres = (m["genres"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
            videos = videos,
        )
    }

    fun fetchStreams(manifest: StremioManifest, type: String, videoId: String): List<StremioStreamItem> {
        val url = "${manifest.baseUrl}/stream/${encodeSegment(type)}/${encodeSegment(videoId)}.json"
        val obj = json.parseToJsonElement(getBounded(url)).jsonObject
        return (obj["streams"] as? JsonArray)?.mapNotNull { el ->
            val so = el as? JsonObject ?: return@mapNotNull null
            val title = so["title"]?.jsonPrimitive?.contentOrNull
                ?: so["name"]?.jsonPrimitive?.contentOrNull
                ?: "Stream"
            val streamUrl = so["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val infoHash = so["infoHash"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val headers = (so["behaviorHints"] as? JsonObject)
                ?.get("proxyHeaders")?.let { it as? JsonObject }
                ?.get("request")?.let { it as? JsonObject }
                ?.entries
                ?.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }
                ?.toMap()
                .orEmpty()

            when {
                streamUrl.startsWith("https://") || streamUrl.startsWith("http://") -> StremioStreamItem(
                    title = title,
                    url = streamUrl,
                    headers = headers,
                )
                infoHash.isNotBlank() -> StremioStreamItem(
                    title = title,
                    isTorrentInfoHash = true,
                    infoHash = infoHash,
                    unsupportedReason = "Torrent infoHash requires an external/P2P engine not enabled in this build",
                )
                else -> null
            }
        }.orEmpty()
    }

    fun fetchSubtitles(manifest: StremioManifest, type: String, videoId: String): List<StremioSubtitleItem> {
        val url = "${manifest.baseUrl}/subtitles/${encodeSegment(type)}/${encodeSegment(videoId)}.json"
        val obj = json.parseToJsonElement(getBounded(url)).jsonObject
        return (obj["subtitles"] as? JsonArray)?.mapNotNull { el ->
            val so = el as? JsonObject ?: return@mapNotNull null
            val id = so["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val subUrl = so["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val lang = so["lang"]?.jsonPrimitive?.contentOrNull ?: "und"
            StremioSubtitleItem(id = id, url = subUrl, lang = lang)
        }.orEmpty()
    }

    private fun getBounded(url: String): String {
        val safeUrl = ExternalUrlGuard.normalizeAndValidate(url)
        val req = Request.Builder().url(safeUrl).header("Accept", "application/json").get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} fetching $safeUrl")
            }
            val bytes = resp.body.bytes()
            require(bytes.size <= ExternalUrlGuard.MAX_MANIFEST_BYTES) {
                "Response exceeds ${ExternalUrlGuard.MAX_MANIFEST_BYTES / (1024 * 1024)} MiB safety limit"
            }
            require(!ExternalUrlGuard.isHtmlOrXmlPayload(bytes)) {
                "Received HTML/XML instead of JSON from $safeUrl"
            }
            return bytes.toString(StandardCharsets.UTF_8)
        }
    }

    private fun encodeSegment(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
}
