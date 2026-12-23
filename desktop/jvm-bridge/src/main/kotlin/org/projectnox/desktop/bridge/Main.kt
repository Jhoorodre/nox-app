package org.projectnox.desktop.bridge

import android.app.Application
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import uy.kohesive.injekt.InjektRegistry
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.URLClassLoader
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.system.exitProcess

private val json = Json { ignoreUnknownKeys = true }
private val MAX_LINE_BYTES = 4 * 1024 * 1024
private val MAX_IMAGE_BYTES = 20 * 1024 * 1024
private val lastActivity = AtomicLong(System.currentTimeMillis())
private val loadedSources = ConcurrentHashMap<Long, Source>()
private val classLoaders = mutableListOf<URLClassLoader>()

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println("Usage: --convert <apk> <outJar> <outMetaJson> | --serve [--data-dir <dir>] [--idle-sec <sec>]")
        exitProcess(2)
    }
    when (args[0]) {
        "--convert" -> {
            if (args.size < 4) {
                System.err.println("Usage: --convert <apk> <outJar> <outMetaJson>")
                exitProcess(2)
            }
            val meta = ApkConverter.convert(File(args[1]), File(args[2]), File(args[3]))
            println("OK converted ${meta.packageName} v${meta.versionName} (${meta.dexCount} dex)")
        }
        "--serve" -> {
            var dataDir = File(System.getProperty("java.io.tmpdir"), "nox-ext-data")
            var idleSec = 120L
            var i = 1
            while (i < args.size) {
                when (args[i]) {
                    "--data-dir" -> if (i + 1 < args.size) { dataDir = File(args[++i]) }
                    "--idle-sec" -> if (i + 1 < args.size) { idleSec = args[++i].toLongOrNull() ?: 120L }
                }
                i++
            }
            serve(dataDir, idleSec)
        }
        else -> {
            System.err.println("Unknown flag: ${args[0]}")
            exitProcess(2)
        }
    }
}

private fun serve(dataDir: File, idleSec: Long) {
    dataDir.mkdirs()
    val app = Application(dataDir)
    val network = NetworkHelper()
    val extJson = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }
    InjektRegistry.registerSingleton(Application::class.java, app)
    InjektRegistry.registerSingleton(android.content.Context::class.java, app)
    InjektRegistry.registerSingleton(NetworkHelper::class.java, network)
    InjektRegistry.registerSingleton(Json::class.java, extJson)
    InjektRegistry.registerSingleton(
        kotlinx.serialization.protobuf.ProtoBuf::class.java,
        kotlinx.serialization.protobuf.ProtoBuf.Default,
    )

    // Idle watchdog so the JVM helper never lingers indefinitely
    val watchdog = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "nox-idle-watchdog").apply { isDaemon = true }
    }
    if (idleSec > 0) {
        watchdog.scheduleAtFixedRate({
            val idleMs = System.currentTimeMillis() - lastActivity.get()
            if (idleMs > idleSec * 1000L) {
                System.err.println("[BRIDGE] Idle timeout (${idleSec}s) reached, shutting down.")
                exitProcess(0)
            }
        }, 10, 10, TimeUnit.SECONDS)
    }

    val out = java.io.PrintStream(System.out, true, Charsets.UTF_8)
    val reader = BufferedReader(InputStreamReader(System.`in`, Charsets.UTF_8))
    while (true) {
        val line = reader.readLine() ?: break
        lastActivity.set(System.currentTimeMillis())
        if (line.isBlank()) continue
        if (line.length > MAX_LINE_BYTES) {
            writeJson(out, errorJson(null, "REQUEST_TOO_LARGE", "IPC message exceeds max size"))
            continue
        }

        val req = try {
            json.parseToJsonElement(line).jsonObject
        } catch (e: Exception) {
            writeJson(out, errorJson(null, "INVALID_JSON", e.message ?: "Bad JSON"))
            continue
        }
        val id = req["id"]
        val method = req["method"]?.jsonPrimitive?.content ?: ""
        val params = req["params"] as? JsonObject ?: JsonObject(emptyMap())

        if (method == "shutdown") {
            writeJson(out, okJson(id, buildJsonObject { put("bye", true) }))
            out.flush()
            watchdog.shutdownNow()
            exitProcess(0)
        }

        val resp = try {
            val result = handleCommand(method, params)
            okJson(id, result)
        } catch (e: UnsupportedDesktopApiException) {
            errorJson(id, "UNSUPPORTED_API", e.message ?: "Unsupported desktop API")
        } catch (t: Throwable) {
            val cause = t.cause?.let { c -> " | cause=${c::class.simpleName}: ${c.message ?: ""}" } ?: ""
            val msg = ("${t::class.simpleName}: ${t.message ?: ""}$cause").take(512)
            val trace = (t.cause ?: t).stackTrace.take(6).joinToString(" <- ") { "${it.className}.${it.methodName}:${it.lineNumber}" }
            System.err.println("[BRIDGE-ERR] $method -> $msg | $trace")
            errorJson(id, "BRIDGE_ERROR", msg)
        }
        writeJson(out, resp)
    }
    watchdog.shutdownNow()
}

private fun handleCommand(method: String, params: JsonObject): JsonElement = when (method) {
    "ping" -> buildJsonObject {
        put("ok", true)
        put("pid", ProcessHandle.current().pid())
        put("javaVersion", System.getProperty("java.version") ?: "unknown")
        put("loadedSources", loadedSources.size)
    }
    "load_extension" -> loadExtension(params)
    "search_manga" -> searchManga(params)
    "manga_details" -> mangaDetails(params)
    "chapter_list" -> chapterList(params)
    "page_list" -> pageList(params)
    "fetch_image" -> fetchImage(params)
    "fetch_cover" -> fetchCover(params)
    "probe_read_file" -> probeReadFile(params)
    else -> throw IllegalArgumentException("Unknown method: $method")
}

private fun loadExtension(params: JsonObject): JsonObject {
    val jarPath = params["jarPath"]?.jsonPrimitive?.content
        ?: throw IllegalArgumentException("Missing jarPath")
    val pkgName = params["packageName"]?.jsonPrimitive?.content ?: ""
    val extClassRaw = params["extensionClass"]?.jsonPrimitive?.content
        ?: throw IllegalArgumentException("Missing extensionClass")
    val extClass = if (extClassRaw.startsWith(".")) "$pkgName$extClassRaw" else extClassRaw

    val jarFile = File(jarPath)
    require(jarFile.isFile) { "Extension JAR not found: $jarPath" }

    val cl = URLClassLoader(arrayOf(jarFile.toURI().toURL()), HttpSource::class.java.classLoader)
    classLoaders.add(cl)

    val cls = Class.forName(extClass, true, cl)
    val instance = cls.getDeclaredConstructor().newInstance()
    val sources: List<Source> = when (instance) {
        is SourceFactory -> instance.createSources()
        is Source -> listOf(instance)
        else -> throw IllegalArgumentException("Class $extClass does not implement Source or SourceFactory")
    }

    val arr = buildJsonArray {
        for (s in sources) {
            loadedSources[s.id] = s
            add(buildJsonObject {
                put("id", s.id.toString())
                put("name", s.name)
                put("lang", s.lang)
                put("baseUrl", if (s is HttpSource) s.baseUrl else "")
            })
        }
    }
    return buildJsonObject {
        put("packageName", pkgName)
        put("extensionClass", extClass)
        put("sources", arr)
    }
}

private fun requireSource(params: JsonObject): Source {
    val raw = params["sourceId"]?.jsonPrimitive?.content ?: throw IllegalArgumentException("Missing sourceId")
    val id = raw.toLongOrNull() ?: throw IllegalArgumentException("Invalid sourceId: $raw")
    return loadedSources[id] ?: throw IllegalStateException("Source $id not loaded")
}

private fun searchManga(params: JsonObject): JsonObject {
    val source = requireSource(params)
    val query = params["query"]?.jsonPrimitive?.content ?: ""
    val page = params["page"]?.jsonPrimitive?.intOrNull ?: 1
    val mp = runBlocking {
        if (query.isBlank() && source is CatalogueSource) {
            source.getPopularManga(page)
        } else {
            source.getSearchManga(page, query, FilterList())
        }
    }
    return buildJsonObject {
        put("hasNextPage", mp.hasNextPage)
        put("mangas", buildJsonArray {
            for (m in mp.mangas) add(mangaToJson(m))
        })
    }
}

private fun mangaDetails(params: JsonObject): JsonObject {
    val source = requireSource(params)
    val manga = jsonToManga(params)
    val updated = runBlocking { source.getMangaDetails(manga) }
    return mangaToJson(updated)
}

private fun chapterList(params: JsonObject): JsonObject {
    val source = requireSource(params)
    val manga = jsonToManga(params)
    val chapters = runBlocking { source.getChapterList(manga) }
    return buildJsonObject {
        put("chapters", buildJsonArray {
            for (c in chapters) {
                add(buildJsonObject {
                    put("url", safeGet { c.url } ?: "")
                    put("name", safeGet { c.name } ?: "")
                    put("chapterNumber", c.chapter_number.toDouble())
                    put("dateUpload", c.date_upload)
                    put("scanlator", c.scanlator ?: "")
                })
            }
        })
    }
}

private fun pageList(params: JsonObject): JsonObject {
    val source = requireSource(params)
    val ch = SChapter.create().apply {
        url = params["chapterUrl"]?.jsonPrimitive?.content ?: throw IllegalArgumentException("Missing chapterUrl")
        name = params["chapterName"]?.jsonPrimitive?.content ?: ""
    }
    val pages = runBlocking { source.getPageList(ch) }
    return buildJsonObject {
        put("pages", buildJsonArray {
            for ((idx, p) in pages.withIndex()) {
                add(buildJsonObject {
                    put("index", idx)
                    put("url", p.url)
                    put("imageUrl", p.imageUrl ?: "")
                })
            }
        })
    }
}

private fun fetchImage(params: JsonObject): JsonObject {
    val source = requireSource(params)
    val index = params["index"]?.jsonPrimitive?.intOrNull ?: 0
    val url = params["url"]?.jsonPrimitive?.content ?: ""
    val imageUrl = params["imageUrl"]?.jsonPrimitive?.content?.ifBlank { null }
    val page = Page(index, url, imageUrl)

    if (source !is HttpSource) {
        throw UnsupportedDesktopApiException("Non-HttpSource image fetching")
    }
    if (page.imageUrl.isNullOrBlank()) {
        val resolved = runBlocking { source.getImageUrl(page) }
        page.imageUrl = resolved
    }
    val response = runBlocking { source.getImage(page) }
    response.use { resp ->
        val mime = resp.header("Content-Type")?.substringBefore(';')?.trim() ?: "application/octet-stream"
        val body = resp.body
        val len = body.contentLength()
        if (len > MAX_IMAGE_BYTES) {
            throw IllegalArgumentException("Image exceeds ${MAX_IMAGE_BYTES / (1024 * 1024)} MB safety limit")
        }
        val bytes = body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_IMAGE_BYTES) throw IllegalArgumentException("Image stream exceeds safety limit")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        return buildJsonObject {
            put("mime", mime)
            put("size", bytes.size)
            put("imageUrl", page.imageUrl ?: "")
            put("dataBase64", Base64.getEncoder().encodeToString(bytes))
        }
    }
}

private fun fetchCover(params: JsonObject): JsonObject {
    val source = requireSource(params)
    val coverUrl = params["url"]?.jsonPrimitive?.content?.trim().orEmpty()
    require(coverUrl.startsWith("https://") || coverUrl.startsWith("http://")) { "Invalid cover URL" }
    val maxCoverBytes = 5 * 1024 * 1024
    val client = if (source is HttpSource) source.client else okhttp3.OkHttpClient()
    val reqBuilder = okhttp3.Request.Builder().url(coverUrl)
    if (source is HttpSource) {
        reqBuilder.headers(source.headers)
    }
    client.newCall(reqBuilder.build()).execute().use { resp ->
        if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} fetching cover")
        val mime = resp.header("Content-Type")?.substringBefore(';')?.trim() ?: "image/jpeg"
        val body = resp.body
        val len = body.contentLength()
        if (len > maxCoverBytes) throw IllegalArgumentException("Cover exceeds 5 MB safety limit")
        val bytes = body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxCoverBytes) throw IllegalArgumentException("Cover stream exceeds 5 MB safety limit")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        return buildJsonObject {
            put("mime", mime)
            put("size", bytes.size)
            put("imageUrl", coverUrl)
            put("dataBase64", Base64.getEncoder().encodeToString(bytes))
        }
    }
}

private fun probeReadFile(params: JsonObject): JsonObject {
    val path = params["path"]?.jsonPrimitive?.content ?: throw IllegalArgumentException("Missing path")
    return try {
        val text = Files.readString(File(path).toPath())
        buildJsonObject {
            put("readable", true)
            put("bytes", text.length)
        }
    } catch (e: Exception) {
        buildJsonObject {
            put("readable", false)
            put("errorType", e::class.java.simpleName)
            put("message", e.message ?: "Access denied")
        }
    }
}

private fun jsonToManga(params: JsonObject): SManga = SManga.create().apply {
    url = params["mangaUrl"]?.jsonPrimitive?.content ?: throw IllegalArgumentException("Missing mangaUrl")
    title = params["title"]?.jsonPrimitive?.content ?: ""
}

private fun mangaToJson(m: SManga): JsonObject = buildJsonObject {
    put("url", safeGet { m.url } ?: "")
    put("title", safeGet { m.title } ?: "")
    put("thumbnailUrl", m.thumbnail_url ?: "")
    put("author", m.author ?: "")
    put("artist", m.artist ?: "")
    put("description", m.description ?: "")
    put("genre", m.genre ?: "")
    put("status", m.status)
    put("initialized", m.initialized)
}

private inline fun <T> safeGet(block: () -> T): T? = try { block() } catch (_: UninitializedPropertyAccessException) { null }

private fun okJson(id: JsonElement?, result: JsonElement): String = buildJsonObject {
    put("id", id ?: JsonNull)
    put("ok", true)
    put("result", result)
}.toString()

private fun errorJson(id: JsonElement?, code: String, message: String): String = buildJsonObject {
    put("id", id ?: JsonNull)
    put("ok", false)
    put("error", buildJsonObject {
        put("code", code)
        put("message", message)
    })
}.toString()

private fun writeJson(out: java.io.PrintStream, line: String) {
    synchronized(out) {
        out.println(line)
        out.flush()
    }
}
