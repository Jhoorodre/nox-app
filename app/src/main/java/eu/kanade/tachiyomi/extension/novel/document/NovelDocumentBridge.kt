package eu.kanade.tachiyomi.extension.novel.document

import android.content.Context
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

enum class NovelDocumentKind(
    val markerValue: String,
    val extension: String,
    val mimeType: String,
) {
    EPUB("epub", "epub", "application/epub+zip"),
    PDF("pdf", "pdf", "application/pdf"),
    ;

    companion object {
        fun fromMarkerValue(raw: String?): NovelDocumentKind? {
            return when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "epub" -> EPUB
                "pdf" -> PDF
                else -> null
            }
        }
    }
}

data class NovelDocumentMarker(
    val kind: NovelDocumentKind,
    val url: String,
    val filename: String,
    val referer: String? = null,
)

class NovelDocumentException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Bridge allowing LNReader/QuickJS novel plugins to return a remote `.epub` or `.pdf`
 * document marker from `parseChapter()` so the app can stream it safely via OkHttp
 * (sharing WebView cookies) and hand it off to `LocalDocumentActivity`.
 *
 * Expected marker format (retrocompatible with older app versions via fallback `<p>`):
 * ```html
 * <div data-nox-document="epub" data-url="https://..." data-filename="book.epub" data-referer="https://...">
 *   <p>Fallback message...</p>
 * </div>
 * ```
 */
object NovelDocumentBridge {

    private const val CACHE_DIR_NAME = "novel_documents"
    private const val MAX_DOCUMENT_BYTES = 150L * 1024L * 1024L // 150 MB safety cap
    private const val MAX_CACHE_DIRS = 20

    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04) // PK\x03\x04
    private val PDF_MAGIC = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // %PDF-

    private val MARKER_OPEN_TAG_RE = Regex(
        pattern = """<div\b[^>]*\bdata-nox-document\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>""",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val ATTR_RE = Regex(
        pattern = """\b([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
        options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val INVALID_FILENAME_CHARS_RE = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    fun parseMarker(rawHtml: String?): NovelDocumentMarker? {
        if (rawHtml.isNullOrBlank()) return null
        if (!rawHtml.contains("data-nox-document", ignoreCase = true)) return null

        val match = MARKER_OPEN_TAG_RE.find(rawHtml) ?: return null
        val tag = match.value
        val attrs = mutableMapOf<String, String>()
        for (attr in ATTR_RE.findAll(tag)) {
            val name = attr.groupValues[1].lowercase(Locale.ROOT)
            val rawVal = attr.groupValues[2].ifEmpty { attr.groupValues[3] }.ifEmpty { attr.groupValues[4] }
            attrs[name] = decodeHtmlEntities(rawVal).trim()
        }

        val kind = NovelDocumentKind.fromMarkerValue(attrs["data-nox-document"]) ?: return null
        val url = attrs["data-url"].orEmpty()
        val parsedUrl = url.toHttpUrlOrNull() ?: return null
        if (parsedUrl.scheme != "https" && parsedUrl.scheme != "http") return null

        val rawName = attrs["data-filename"].orEmpty()
            .ifBlank { parsedUrl.pathSegments.lastOrNull { it.isNotBlank() }.orEmpty() }
            .ifBlank { "document.${kind.extension}" }
        val cleanName = sanitizeFilename(rawName, kind)

        val refererRaw = attrs["data-referer"]?.takeIf { it.isNotBlank() }
        val referer = refererRaw?.toHttpUrlOrNull()?.let {
            if (it.scheme == "https" || it.scheme == "http") it.toString() else null
        }

        return NovelDocumentMarker(
            kind = kind,
            url = parsedUrl.toString(),
            filename = cleanName,
            referer = referer,
        )
    }

    fun sanitizeFilename(rawName: String, kind: NovelDocumentKind): String {
        val base = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "")
            .replace(INVALID_FILENAME_CHARS_RE, "_")
            .trim()
            .trim('.')
            .ifBlank { "document" }
            .take(120)

        val targetExt = ".${kind.extension}"
        return if (base.endsWith(targetExt, ignoreCase = true)) {
            base
        } else {
            val stripped = base.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: base
            "$stripped$targetExt"
        }
    }

    fun isValidMagic(header: ByteArray, kind: NovelDocumentKind): Boolean {
        return when (kind) {
            NovelDocumentKind.EPUB ->
                header.size >= ZIP_MAGIC.size && ZIP_MAGIC.indices.all { header[it] == ZIP_MAGIC[it] }
            NovelDocumentKind.PDF ->
                header.size >= PDF_MAGIC.size && PDF_MAGIC.indices.all { header[it] == PDF_MAGIC[it] }
        }
    }

    suspend fun downloadAndCache(
        context: Context,
        mangaId: Long,
        chapterId: Long,
        marker: NovelDocumentMarker,
        client: OkHttpClient = Injekt.get<NetworkHelper>().cloudflareClient,
    ): File = withContext(Dispatchers.IO) {
        val rootDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val keyHash = sha256Hex("${mangaId}_${chapterId}_${marker.kind.extension}").take(24)
        val entryDir = File(rootDir, keyHash).apply { mkdirs() }
        val targetFile = File(entryDir, marker.filename)

        if (isValidCachedFile(targetFile, marker.kind)) {
            targetFile.setLastModified(System.currentTimeMillis())
            return@withContext targetFile
        }

        entryDir.listFiles()?.forEach { it.delete() }
        val tmpFile = File(entryDir, "${marker.filename}.part")

        val requestBuilder = Request.Builder()
            .url(marker.url)
            .header("Accept", "${marker.kind.mimeType},application/octet-stream;q=0.9,*/*;q=0.5")
        marker.referer?.let { requestBuilder.header("Referer", it) }

        try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val antibot = response.header("x-antibot").orEmpty()
                val cfMitigated = response.header("cf-mitigated").orEmpty()
                if (response.code == 403 && (antibot.isNotBlank() || cfMitigated.isNotBlank())) {
                    throw NovelDocumentException(
                        "Verificação anti-bot/Cloudflare necessária. Abra a fonte no WebView, conclua a verificação e tente novamente.",
                    )
                }
                if (response.code == 401 || response.code == 403 || response.code == 410) {
                    throw NovelDocumentException(
                        "Link temporário expirado ou bloqueado (HTTP ${response.code}). Tente abrir novamente ou conclua a verificação no WebView.",
                    )
                }
                if (response.code == 202) {
                    throw NovelDocumentException(
                        "O arquivo ainda está sendo processado pelo servidor. Tente novamente em alguns minutos.",
                    )
                }
                if (!response.isSuccessful) {
                    throw NovelDocumentException("Falha ao baixar documento (HTTP ${response.code}).")
                }

                val declaredLength = response.body.contentLength()
                if (declaredLength > MAX_DOCUMENT_BYTES) {
                    throw NovelDocumentException("Documento excede o limite máximo permitido (150 MB).")
                }

                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                if (contentType.contains("text/html")) {
                    throw NovelDocumentException(
                        "O servidor retornou uma página HTML em vez do arquivo ${marker.kind.extension.uppercase(Locale.ROOT)}. Abra a fonte no WebView e tente novamente.",
                    )
                }

                var totalRead = 0L
                val header = ByteArray(8)
                var headerLen = 0

                response.body.byteStream().use { input ->
                    tmpFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (headerLen < header.size) {
                                val toCopy = minOf(read, header.size - headerLen)
                                System.arraycopy(buffer, 0, header, headerLen, toCopy)
                                headerLen += toCopy
                            }
                            totalRead += read
                            if (totalRead > MAX_DOCUMENT_BYTES) {
                                throw NovelDocumentException("Documento excede o limite máximo permitido (150 MB).")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }

                val actualHeader = if (headerLen < header.size) header.copyOf(headerLen) else header
                if (totalRead <= 0L || !isValidMagic(actualHeader, marker.kind)) {
                    throw NovelDocumentException(
                        "O arquivo baixado não é um ${marker.kind.extension.uppercase(Locale.ROOT)} válido.",
                    )
                }

                if (targetFile.exists()) targetFile.delete()
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
            }
        } catch (e: NovelDocumentException) {
            tmpFile.delete()
            throw e
        } catch (e: Throwable) {
            tmpFile.delete()
            throw NovelDocumentException(e.message ?: "Erro ao baixar documento.", e)
        }

        pruneOldEntries(rootDir, keepDir = entryDir)
        targetFile
    }

    private fun isValidCachedFile(file: File, kind: NovelDocumentKind): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 8L) return false
        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(8)
                val read = input.read(buf)
                read > 0 && isValidMagic(buf.copyOf(read), kind)
            }
        }.getOrDefault(false)
    }

    private fun pruneOldEntries(rootDir: File, keepDir: File) {
        runCatching {
            val dirs = rootDir.listFiles()?.filter { it.isDirectory && it != keepDir } ?: return
            if (dirs.size < MAX_CACHE_DIRS) return
            dirs.sortedBy { it.lastModified() }
                .take(dirs.size - (MAX_CACHE_DIRS - 1))
                .forEach { it.deleteRecursively() }
        }
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(((b.toInt() shr 4) and 0xF).toString(16))
                append((b.toInt() and 0xF).toString(16))
            }
        }
    }

    internal fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}
