package eu.kanade.tachiyomi.extension.external

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

@Serializable
data class CloudStreamPluginEntry(
    val internalName: String,
    val name: String,
    val version: Int,
    val url: String,
    val language: String = "en",
    val tvTypes: List<String> = emptyList(),
    val authors: List<String> = emptyList(),
    val status: Int = 1,
    val isNsfw: Boolean = false,
    val sourceId: Long,
)

@Serializable
data class CloudStreamRepoManifest(
    val name: String,
    val description: String = "",
    val repoUrl: String,
    val pluginLists: List<String>,
    val plugins: List<CloudStreamPluginEntry>,
)

@Serializable
data class ValidatedCs3Archive(
    val pluginClassName: String,
    val version: Int,
    val hasDex: Boolean,
    val hasNativeLibs: Boolean,
    val sha256: String,
)

/**
 * Clean-room repository parser and `.cs3` archive validator for CloudStream repositories
 * (Issue #92). Contains zero GPL-3.0 code from CloudStream.
 */
object Cs3ArchiveValidator {
    private const val MAX_ENTRIES = 2_000
    private const val MAX_MANIFEST_BYTES = 2 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }

    fun validate(cs3File: File): ValidatedCs3Archive {
        require(cs3File.isFile) { "CS3 archive not found: ${cs3File.name}" }
        require(cs3File.length() in 1..ExternalUrlGuard.MAX_PLUGIN_ARCHIVE_BYTES) {
            "CS3 archive size out of bounds: ${cs3File.length()}"
        }
        val sha256 = sha256(cs3File)
        var hasDex = false
        var hasNativeLibs = false
        var manifestJson: String? = null

        ZipFile(cs3File).use { zip ->
            var count = 0
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                count++
                require(count <= MAX_ENTRIES) { "CS3 archive exceeds max entry count ($MAX_ENTRIES)" }
                val name = entry.name
                require(!name.startsWith("/") && !name.contains("..")) {
                    "Unsafe ZIP entry path (ZIP Slip blocked): $name"
                }
                if (entry.isDirectory) continue
                when {
                    name.equals("classes.dex", ignoreCase = true) || name.matches(Regex("^classes\\d+\\.dex$")) -> hasDex = true
                    name.startsWith("lib/") && name.endsWith(".so") -> hasNativeLibs = true
                    name.equals("manifest.json", ignoreCase = true) -> {
                        val bytes = zip.getInputStream(entry).use { it.readBytes() }
                        require(bytes.size <= MAX_MANIFEST_BYTES) { "CS3 manifest.json exceeds limit" }
                        manifestJson = bytes.toString(StandardCharsets.UTF_8)
                    }
                }
            }
        }

        require(hasDex) { "CS3 archive missing classes.dex" }
        val mStr = requireNotNull(manifestJson) { "CS3 archive missing manifest.json" }
        val obj = json.parseToJsonElement(mStr).jsonObject
        val pluginClassName = obj["pluginClassName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val version = obj["version"]?.jsonPrimitive?.intOrNull ?: 1
        require(pluginClassName.isNotBlank()) { "CS3 manifest.json missing pluginClassName" }

        return ValidatedCs3Archive(
            pluginClassName = pluginClassName,
            version = version,
            hasDex = hasDex,
            hasNativeLibs = hasNativeLibs,
            sha256 = sha256,
        )
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

class CloudStreamRepoParser(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun fetchRepository(rawUrl: String): CloudStreamRepoManifest {
        val safeUrl = ExternalUrlGuard.normalizeAndValidate(rawUrl)
        val body = getBounded(safeUrl)
        val trimmed = body.trimStart()
        return if (trimmed.startsWith("{")) {
            val obj = json.parseToJsonElement(trimmed).jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "CloudStream Repo" }
            val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val pluginLists = (obj["pluginLists"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
                .orEmpty()
            require(pluginLists.isNotEmpty()) { "CloudStream repo.json missing pluginLists" }
            val plugins = pluginLists.flatMap { listUrl ->
                val safeListUrl = ExternalUrlGuard.normalizeAndValidate(listUrl)
                parsePluginsArray(safeUrl, getBounded(safeListUrl))
            }
            CloudStreamRepoManifest(name = name, description = desc, repoUrl = safeUrl, pluginLists = pluginLists, plugins = plugins)
        } else {
            val plugins = parsePluginsArray(safeUrl, trimmed)
            CloudStreamRepoManifest(
                name = "CloudStream Plugins",
                repoUrl = safeUrl,
                pluginLists = listOf(safeUrl),
                plugins = plugins,
            )
        }
    }

    fun parsePluginsArray(repoUrl: String, body: String): List<CloudStreamPluginEntry> {
        val arr = json.parseToJsonElement(body).jsonArray
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val internalName = obj["internalName"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim() ?: internalName
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@mapNotNull null
            val version = obj["version"]?.jsonPrimitive?.intOrNull ?: 1
            val language = obj["language"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "en" }
            val tvTypes = (obj["tvTypes"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val authors = (obj["authors"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val status = obj["status"]?.jsonPrimitive?.intOrNull ?: 1
            val isNsfw = tvTypes.any { it.equals("NSFW", ignoreCase = true) }
            val safePluginUrl = ExternalUrlGuard.normalizeAndValidate(url)
            CloudStreamPluginEntry(
                internalName = internalName,
                name = name,
                version = version,
                url = safePluginUrl,
                language = language,
                tvTypes = tvTypes,
                authors = authors,
                status = status,
                isNsfw = isNsfw,
                sourceId = ExternalSourceId.compute(ExternalRepoFormat.CLOUDSTREAM, "${repoUrl.lowercase()}:$internalName"),
            )
        }
    }

    private fun getBounded(url: String): String {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} fetching CloudStream $url")
            val bytes = resp.body.bytes()
            require(bytes.size <= ExternalUrlGuard.MAX_MANIFEST_BYTES) { "CloudStream manifest exceeds size limit" }
            require(!ExternalUrlGuard.isHtmlOrXmlPayload(bytes)) { "Received HTML/XML instead of CloudStream JSON" }
            return bytes.toString(StandardCharsets.UTF_8)
        }
    }
}
