package mihon.core.archive

import android.content.Context
import com.hippo.unifile.UniFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MobiDrmProtectedException(
    message: String = DRM_MESSAGE,
) : IOException(message) {
    companion object {
        const val DRM_MESSAGE =
            "Este arquivo está protegido por DRM e não pode ser aberto. O Project Nox não remove nem contorna proteções DRM."
    }
}

class MobiCorruptedException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Clean-room Kotlin wrapper around vendored libmobi v0.12 (LGPL-3.0, compiled WITHOUT `encryption.c` / DRM bypass).
 * Transparently converts DRM-free `.mobi`, `.azw`, and `.azw3` (KF8) books into a cached sanitized EPUB 2
 * inside app cache so the existing `EpubBookParser` + `NovelReaderActivity` pipeline handles metadata, covers,
 * TOC, images, pagination, search, bookmarks, progress, offline reading, and Nox Sync with 100% parity.
 *
 * Original `.mobi`/`.azw`/`.azw3` files are NEVER modified.
 */
object MobiEpubConverter {

    private const val CACHE_DIR_NAME = "mobi_epub_cache"
    private const val MAX_CACHE_BOOKS = 30
    private const val MAX_CHAPTERS = 2000

    private val MOBI_EXTENSIONS = setOf("mobi", "azw", "azw3", "prc")

    @Volatile
    private var nativeLoaded = false

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    private fun ensureNativeLoaded() {
        if (nativeLoaded) return
        val overridePath = System.getProperty("nox.mobi.native.path")?.takeIf { it.isNotBlank() }
        if (overridePath != null && File(overridePath).isFile) {
            System.load(overridePath)
            nativeLoaded = true
            return
        }
        System.loadLibrary("noxmobi")
        nativeLoaded = true
    }

    @JvmStatic
    private external fun nativeUnpackMobi(inputPath: String, outputDir: String): Int

    fun isMobiExtension(ext: String?): Boolean {
        if (ext.isNullOrBlank()) return false
        return ext.trim().trimStart('.').lowercase(Locale.ROOT) in MOBI_EXTENSIONS
    }

    fun isMobiHeader(header: ByteArray): Boolean {
        if (header.size < 68) return false
        val ident = String(header, 60, 8, Charsets.US_ASCII)
        return ident == "BOOKMOBI" || ident == "TEXtREAd"
    }

    fun detectFormatName(filename: String?, header: ByteArray?): String? {
        val ext = filename?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        if (header != null && isMobiHeader(header)) {
            return when (ext) {
                "azw" -> "azw"
                "azw3" -> "azw3"
                else -> "mobi"
            }
        }
        return if (ext in MOBI_EXTENSIONS) ext else null
    }

    /**
     * Converts a local `.mobi`/`.azw`/`.azw3` [File] into a cached sanitized `.epub` [File].
     * Cache key hashes canonical path + size + lastModified so reopening hits cache in < 10 ms.
     */
    fun convertFileToCachedEpub(
        inputFile: File,
        cacheRootDir: File,
        fallbackTitle: String? = null,
    ): File {
        if (!inputFile.isFile || inputFile.length() <= 0L) {
            throw MobiCorruptedException("Arquivo MOBI/AZW/AZW3 inválido ou vazio.")
        }
        val key = sha256Hex("${inputFile.canonicalPath}|${inputFile.length()}|${inputFile.lastModified()}|v3").take(24)
        val root = File(cacheRootDir, CACHE_DIR_NAME).apply { mkdirs() }
        val entryDir = File(root, key)
        val cachedEpub = File(entryDir, "book.epub")
        if (cachedEpub.isFile && cachedEpub.length() > 128L) {
            cachedEpub.setLastModified(System.currentTimeMillis())
            return cachedEpub
        }

        ensureNativeLoaded()
        entryDir.deleteRecursively()
        entryDir.mkdirs()
        val unpackDir = File(entryDir, "unpack").apply { mkdirs() }
        try {
            val rc = nativeUnpackMobi(inputFile.absolutePath, unpackDir.absolutePath)
            when (rc) {
                0 -> Unit
                -2 -> throw MobiDrmProtectedException()
                -4 -> throw MobiCorruptedException("Arquivo excede o limite de segurança (200 MB).")
                -3, -6 -> throw MobiCorruptedException("Arquivo MOBI/AZW/AZW3 inválido, corrompido ou sem texto legível.")
                else -> throw MobiCorruptedException("Não foi possível processar o arquivo (código $rc).")
            }

            val metaFile = File(unpackDir, "meta.json")
            val metaObj = runCatching { json.parseToJsonElement(metaFile.readText(Charsets.UTF_8)) as? JsonObject }.getOrNull()
            val title = metaObj?.get("title")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: fallbackTitle?.takeIf { it.isNotBlank() }
                ?: inputFile.nameWithoutExtension
            val author = metaObj?.get("author")?.jsonPrimitive?.contentOrNull.orEmpty()
            val desc = metaObj?.get("description")?.jsonPrimitive?.contentOrNull.orEmpty()
            val lang = metaObj?.get("language")?.jsonPrimitive?.contentOrNull?.ifBlank { "pt-BR" } ?: "pt-BR"
            val publisher = metaObj?.get("publisher")?.jsonPrimitive?.contentOrNull.orEmpty()
            val coverFileName = metaObj?.get("coverFile")?.jsonPrimitive?.contentOrNull.orEmpty()
            val isKf8 = metaObj?.get("isKf8")?.jsonPrimitive?.contentOrNull.equals("true", ignoreCase = true)

            val resArr = runCatching {
                json.parseToJsonElement(File(unpackDir, "resources.json").readText(Charsets.UTF_8)) as? JsonArray
            }.getOrNull()
            val resByUid = LinkedHashMap<Int, File>()
            val resByIndex = LinkedHashMap<Int, File>()
            resArr?.forEachIndexed { idx, el ->
                val o = el as? JsonObject ?: return@forEachIndexed
                val uid = o["uid"]?.jsonPrimitive?.intOrNull ?: return@forEachIndexed
                val fname = o["file"]?.jsonPrimitive?.contentOrNull ?: return@forEachIndexed
                val f = File(unpackDir, fname)
                if (f.isFile) {
                    resByUid[uid] = f
                    resByIndex[idx] = f
                    resByIndex[uid] = f
                }
            }

            val ncxArr = runCatching {
                json.parseToJsonElement(File(unpackDir, "ncx.json").readText(Charsets.UTF_8)) as? JsonArray
            }.getOrNull()
            val ncxLabels = mutableListOf<String>()
            ncxArr?.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val lbl = o["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (lbl.isNotEmpty()) ncxLabels.add(lbl)
            }

            val partsArr = runCatching {
                json.parseToJsonElement(File(unpackDir, "parts.json").readText(Charsets.UTF_8)) as? JsonArray
            }.getOrNull()
            val rawParts = partsArr?.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val fname = o["file"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                File(unpackDir, fname).takeIf { it.isFile }
            }.orEmpty()

            if (rawParts.isEmpty()) {
                throw MobiCorruptedException("Nenhum conteúdo HTML extraído do livro.")
            }

            val resolvedImgRegex = Regex("""<img\b[^>]*\bsrc\s*=\s*["']images/""", RegexOption.IGNORE_CASE)
            val zeroPaddedIdxRegex = Regex("""^\d{2,}$""")
            val chapters = mutableListOf<Pair<String, String>>()
            if (isKf8 && rawParts.size > 1) {
                rawParts.forEachIndexed { _, pf ->
                    if (chapters.size >= MAX_CHAPTERS) return@forEachIndexed
                    val raw = pf.readText(Charsets.UTF_8)
                    val safeHtml = sanitizeAndRewriteHtml(raw, resByUid, resByIndex)
                    val plain = Jsoup.parseBodyFragment(safeHtml).text().trim()
                    val hasResolvedImg = resolvedImgRegex.containsMatchIn(safeHtml)
                    if (plain.length >= 10 || hasResolvedImg) {
                        val rawDoc = Jsoup.parse(raw, "", Parser.htmlParser())
                        val htmlHeading = rawDoc.selectFirst("h1, h2, h3, title")?.text()?.trim()
                            ?.takeIf { it.isNotBlank() && !it.equals("\"Cover\"", ignoreCase = true) && !it.equals("Cover", ignoreCase = true) }
                        val ncxLabel = ncxLabels.getOrNull(chapters.size)?.trim().orEmpty()
                        val useNcx = ncxLabel.isNotBlank() && !(zeroPaddedIdxRegex.matches(ncxLabel) && htmlHeading != null)
                        val heading = (if (useNcx) ncxLabel else null)
                            ?: htmlHeading
                            ?: "Capítulo ${chapters.size + 1}"
                        chapters.add(heading to safeHtml)
                    }
                }
            } else {
                val combined = rawParts.joinToString("\n") { it.readText(Charsets.UTF_8) }
                val rewritten = sanitizeAndRewriteHtml(combined, resByUid, resByIndex)
                val segments = rewritten.split(Regex("""(?i)<mbp:pagebreak\s*/?>|<hr[^>]*mbp_pagebreak[^>]*>"""))
                segments.forEachIndexed { idx, seg ->
                    if (chapters.size >= MAX_CHAPTERS) return@forEachIndexed
                    val plain = Jsoup.parseBodyFragment(seg).text().trim()
                    if (plain.length < 20 && !seg.contains("<img", ignoreCase = true)) return@forEachIndexed
                    val heading = ncxLabels.getOrNull(chapters.size)?.takeIf { it.isNotBlank() }
                        ?: Jsoup.parseBodyFragment(seg).selectFirst("h1, h2, h3")?.text()?.trim()?.takeIf { it.isNotBlank() }
                        ?: "Capítulo ${idx + 1}"
                    chapters.add(heading to seg)
                }
                if (chapters.isEmpty()) {
                    chapters.add((ncxLabels.firstOrNull() ?: "Capítulo 1") to rewritten)
                }
            }

            val coverFile = coverFileName.takeIf { it.isNotBlank() }?.let { File(unpackDir, it) }?.takeIf { it.isFile }
                ?: resByUid.values.firstOrNull { isImageExt(it.extension) }

            val tmpEpub = File(entryDir, "book.epub.tmp")
            writeEpubArchive(
                outFile = tmpEpub,
                title = title,
                author = author,
                description = desc,
                language = lang,
                publisher = publisher,
                coverFile = coverFile,
                images = resByUid.values.distinctBy { it.name }.filter { isImageExt(it.extension) },
                chapters = chapters,
            )
            if (cachedEpub.exists()) cachedEpub.delete()
            if (!tmpEpub.renameTo(cachedEpub)) {
                tmpEpub.copyTo(cachedEpub, overwrite = true)
                tmpEpub.delete()
            }
            pruneOldCache(root, keep = entryDir)
            return cachedEpub
        } finally {
            runCatching { unpackDir.deleteRecursively() }
        }
    }

    /**
     * Copies a SAF/content [UniFile] into cache (without altering original) and converts it via libmobi.
     */
    fun convertUniFileToCachedEpub(context: Context, file: UniFile): File {
        val tempRoot = File(context.cacheDir, "mobi_input_tmp").apply { mkdirs() }
        val ext = file.name?.substringAfterLast('.', "mobi")?.lowercase(Locale.ROOT)?.ifBlank { "mobi" } ?: "mobi"
        val key = sha256Hex("${file.uri}|${file.length()}|${file.lastModified()}").take(20)
        val localIn = File(tempRoot, "$key.$ext")
        if (!localIn.isFile || localIn.length() != file.length()) {
            file.openInputStream().use { input ->
                localIn.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return convertFileToCachedEpub(localIn, context.cacheDir, file.name?.substringBeforeLast('.'))
    }

    fun convertStreamToCachedEpub(
        input: InputStream,
        cacheKeySeed: String,
        extHint: String,
        cacheRootDir: File,
        fallbackTitle: String? = null,
    ): File {
        val tempRoot = File(cacheRootDir, "mobi_input_tmp").apply { mkdirs() }
        val ext = extHint.trimStart('.').lowercase(Locale.ROOT).ifBlank { "mobi" }
        val localIn = File(tempRoot, "${sha256Hex(cacheKeySeed).take(20)}.$ext")
        if (!localIn.isFile || localIn.length() <= 0L) {
            localIn.outputStream().use { out -> input.copyTo(out) }
        }
        return convertFileToCachedEpub(localIn, cacheRootDir, fallbackTitle)
    }

    private fun isImageExt(ext: String): Boolean =
        ext.lowercase(Locale.ROOT) in setOf("jpg", "jpeg", "png", "gif", "bmp", "svg")

    private fun mimeForExt(ext: String): String = when (ext.lowercase(Locale.ROOT)) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "svg" -> "image/svg+xml"
        else -> "image/jpeg"
    }

    private fun sanitizeAndRewriteHtml(
        rawHtml: String,
        resByUid: Map<Int, File>,
        resByIndex: Map<Int, File>,
    ): String {
        val doc = Jsoup.parse(rawHtml, "", Parser.htmlParser())
        doc.select("script, iframe, object, embed, style, applet, link").remove()
        for (el in doc.allElements) {
            val toRemove = el.attributes().mapNotNull { attr ->
                val k = attr.key.lowercase(Locale.ROOT)
                val v = attr.value.trim().lowercase(Locale.ROOT)
                when {
                    k.startsWith("on") -> attr.key
                    (k == "href" || k == "src") && (v.startsWith("javascript:") || v.startsWith("vbscript:") || v.startsWith("data:text/html")) -> attr.key
                    else -> null
                }
            }
            toRemove.forEach { el.removeAttr(it) }

            if (el.tagName().equals("img", ignoreCase = true)) {
                val recStr = el.attr("recindex").trim()
                if (recStr.isNotEmpty()) {
                    val rIdx = recStr.toIntOrNull()
                    val target = if (rIdx != null) resByIndex[rIdx] ?: resByIndex[rIdx - 1] else null
                    if (target != null) {
                        el.attr("src", "images/${target.name}")
                        el.removeAttr("recindex")
                    }
                } else {
                    val src = el.attr("src").trim()
                    val uidMatch = Regex("""resource(\d+)""").find(src)?.groupValues?.get(1)?.toIntOrNull()
                    val target = if (uidMatch != null) resByUid[uidMatch] else null
                    if (target != null) {
                        el.attr("src", "images/${target.name}")
                    }
                }
            }
        }
        return doc.body()?.html().orEmpty()
    }

    private fun writeEpubArchive(
        outFile: File,
        title: String,
        author: String,
        description: String,
        language: String,
        publisher: String,
        coverFile: File?,
        images: List<File>,
        chapters: List<Pair<String, String>>,
    ) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
            // mimetype MUST be first and STORED uncompressed per EPUB spec.
            val mimeBytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimeBytes.size.toLong()
                compressedSize = mimeBytes.size.toLong()
                crc = CRC32().apply { update(mimeBytes) }.value
            }
            zos.putNextEntry(mimeEntry)
            zos.write(mimeBytes)
            zos.closeEntry()

            fun writeText(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }

            fun writeFile(name: String, file: File) {
                zos.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }

            writeText(
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>""",
            )

            val manifest = StringBuilder()
            val spine = StringBuilder()
            val navPoints = StringBuilder()
            manifest.append("""<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""").append('\n')

            if (coverFile != null) {
                val cName = "cover.${coverFile.extension.ifBlank { "jpg" }}"
                manifest.append("""<item id="cover-image" href="images/$cName" media-type="${mimeForExt(coverFile.extension)}" properties="cover-image"/>""").append('\n')
                writeFile("OEBPS/images/$cName", coverFile)
            }
            images.forEachIndexed { idx, img ->
                manifest.append("""<item id="img$idx" href="images/${img.name}" media-type="${mimeForExt(img.extension)}"/>""").append('\n')
                writeFile("OEBPS/images/${img.name}", img)
            }

            chapters.forEachIndexed { idx, (chTitle, chBody) ->
                val fname = "ch_%04d.xhtml".format(Locale.ROOT, idx)
                manifest.append("""<item id="ch$idx" href="$fname" media-type="application/xhtml+xml"/>""").append('\n')
                spine.append("""<itemref idref="ch$idx"/>""").append('\n')
                navPoints.append(
                    """<navPoint id="np${idx + 1}" playOrder="${idx + 1}"><navLabel><text>${xmlEscape(chTitle)}</text></navLabel><content src="$fname"/></navPoint>""",
                ).append('\n')
                val xhtml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="${xmlEscape(language)}">
<head><meta charset="utf-8"/><title>${xmlEscape(chTitle)}</title></head>
<body>$chBody</body>
</html>"""
                writeText("OEBPS/$fname", xhtml)
            }

            writeText(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="bookid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">
    <dc:identifier id="bookid">nox-mobi</dc:identifier>
    <dc:title>${xmlEscape(title)}</dc:title>
    <dc:creator>${xmlEscape(author)}</dc:creator>
    <dc:description>${xmlEscape(description)}</dc:description>
    <dc:language>${xmlEscape(language)}</dc:language>
    <dc:publisher>${xmlEscape(publisher)}</dc:publisher>
    <meta name="cover" content="cover-image"/>
  </metadata>
  <manifest>$manifest</manifest>
  <spine toc="ncx">$spine</spine>
</package>""",
            )

            writeText(
                "OEBPS/toc.ncx",
                """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
  <head><meta name="dtb:uid" content="nox-mobi"/></head>
  <docTitle><text>${xmlEscape(title)}</text></docTitle>
  <navMap>$navPoints</navMap>
</ncx>""",
            )
        }
    }

    private fun xmlEscape(s: String): String =
        s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    private fun pruneOldCache(root: File, keep: File) {
        runCatching {
            val dirs = root.listFiles()?.filter { it.isDirectory && it != keep } ?: return
            if (dirs.size < MAX_CACHE_BOOKS) return
            dirs.sortedBy { it.lastModified() }
                .take(dirs.size - (MAX_CACHE_BOOKS - 1))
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
}
