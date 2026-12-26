package eu.kanade.tachiyomi.torrentutils

import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.torrentutils.model.DeadTorrentException
import eu.kanade.tachiyomi.torrentutils.model.TorrentFile
import eu.kanade.tachiyomi.torrentutils.model.TorrentInfo
import okhttp3.Request
import org.projectnox.desktop.bridge.UnsupportedDesktopApiException
import uy.kohesive.injekt.InjektRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM implementation of Aniyomi's `eu.kanade.tachiyomi.torrentutils.TorrentUtils`
 * metadata contract used by `nyaatorrent`, `ptorrent`, and `hentaitorrent`.
 *
 * - For HTTP(S) `.torrent` URLs (or local `.torrent` files), downloads and parses the
 *   bencode metadata directly on the JVM (no native TorrServer needed for episode listing),
 *   computing the real SHA-1 infohash, trackers, and file list.
 * - For `magnet:` links, DHT/peer metadata resolution requires a P2P torrent engine
 *   not bundled in the JVM bridge, so [UnsupportedDesktopApiException] is raised cleanly.
 */
object TorrentUtils {
    private const val MAX_TORRENT_BYTES = 8 * 1024 * 1024

    @JvmOverloads
    @Throws(Exception::class)
    fun getTorrentInfo(url: String, type: String = "torrent"): TorrentInfo {
        val target = url.trim()
        if (target.isEmpty()) {
            throw DeadTorrentException("Empty torrent URL or magnet link")
        }
        if (target.startsWith("magnet:", ignoreCase = true)) {
            throw UnsupportedDesktopApiException(
                "TORRENT_MAGNET_REQUIRES_ENGINE",
                "Resolving magnet metadata requires a P2P torrent engine (TorrServer/libtorrent) not available in desktop JVM bridge"
            )
        }
        val bytes = when {
            target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true) -> {
                fetchTorrentBytes(target)
            }
            else -> {
                val f = File(target)
                if (f.isFile) {
                    if (f.length() > MAX_TORRENT_BYTES) {
                        throw DeadTorrentException("Torrent file exceeds 8 MB limit: ${f.length()}")
                    }
                    f.readBytes()
                } else {
                    throw DeadTorrentException("Unsupported torrent source ($type): $target")
                }
            }
        }
        return parseTorrent(bytes)
    }

    private val fallbackClient: okhttp3.OkHttpClient by lazy { okhttp3.OkHttpClient() }

    private fun fetchTorrentBytes(url: String): ByteArray {
        val baseClient = runCatching { InjektRegistry.get<NetworkHelper>(NetworkHelper::class.java).client }
            .getOrElse { fallbackClient }
        val client = baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 404 || resp.code == 410) {
                throw DeadTorrentException("Torrent not found (HTTP ${resp.code}): $url")
            }
            if (!resp.isSuccessful) {
                throw IOException("Failed to fetch torrent (HTTP ${resp.code}): $url")
            }
            val body = resp.body
            val len = body.contentLength()
            if (len > MAX_TORRENT_BYTES) {
                throw DeadTorrentException("Torrent exceeds 8 MB safety limit ($len bytes)")
            }
            return body.byteStream().use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_TORRENT_BYTES) {
                        throw DeadTorrentException("Torrent stream exceeds 8 MB safety limit")
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }
    }

    @Throws(DeadTorrentException::class)
    internal fun parseTorrent(data: ByteArray): TorrentInfo {
        if (data.isEmpty() || data[0] != 'd'.code.toByte()) {
            throw DeadTorrentException("Invalid torrent payload: expected bencode dictionary")
        }
        val parser = BencodeParser(data)
        val root = parser.parseDict()
        val infoSlice = parser.infoSlice ?: throw DeadTorrentException("Torrent missing 'info' dictionary")
        @Suppress("UNCHECKED_CAST")
        val infoDict = root["info"] as? Map<String, Any>
            ?: throw DeadTorrentException("Torrent 'info' entry is not a dictionary")

        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(data, infoSlice.first, infoSlice.second - infoSlice.first)
        val hash = digest.digest().joinToString("") { "%02x".format(it) }

        val trackers = LinkedHashSet<String>()
        (root["announce"] as? ByteArray)?.let { bytes ->
            val u = String(bytes, Charsets.UTF_8).trim()
            if (u.isNotEmpty()) trackers.add(u)
        }
        (root["announce-list"] as? List<*>)?.forEach { tier ->
            if (tier is List<*>) {
                tier.forEach { entry ->
                    if (entry is ByteArray) {
                        val u = String(entry, Charsets.UTF_8).trim()
                        if (u.isNotEmpty()) trackers.add(u)
                    }
                }
            } else if (tier is ByteArray) {
                val u = String(tier, Charsets.UTF_8).trim()
                if (u.isNotEmpty()) trackers.add(u)
            }
        }

        val nameBytes = (infoDict["name.utf-8"] as? ByteArray) ?: (infoDict["name"] as? ByteArray)
        val baseName = nameBytes?.let { String(it, Charsets.UTF_8) }.orEmpty()
        val files = ArrayList<TorrentFile>()
        val rawFiles = infoDict["files"] as? List<*>
        if (rawFiles != null) {
            rawFiles.forEachIndexed { idx, rawFile ->
                val fd = rawFile as? Map<*, *> ?: return@forEachIndexed
                val size = (fd["length"] as? Long) ?: 0L
                val pathList = (fd["path.utf-8"] as? List<*>) ?: (fd["path"] as? List<*>)
                val parts = pathList.orEmpty().mapNotNull { part ->
                    (part as? ByteArray)?.let { String(it, Charsets.UTF_8) }
                }
                val relPath = if (parts.isNotEmpty()) parts.joinToString("/") else baseName.ifEmpty { "file_${idx + 1}" }
                val fullPath = if (baseName.isNotEmpty() && parts.isNotEmpty()) "$baseName/$relPath" else relPath
                files.add(TorrentFile(path = fullPath, indexFile = idx + 1, size = size))
            }
        } else {
            val size = (infoDict["length"] as? Long) ?: 0L
            if (baseName.isNotEmpty() || size > 0L) {
                files.add(TorrentFile(path = baseName.ifEmpty { hash }, indexFile = 1, size = size))
            }
        }

        return TorrentInfo(
            title = baseName,
            about = (root["comment.utf-8"] as? ByteArray)?.let { String(it, Charsets.UTF_8) }
                ?: (root["comment"] as? ByteArray)?.let { String(it, Charsets.UTF_8) }
                ?: "",
            hash = hash,
            trackers = trackers.toList(),
            files = files,
        )
    }

    private class BencodeParser(private val data: ByteArray) {
        private var pos = 0
        var infoSlice: Pair<Int, Int>? = null
            private set

        private fun requireRemaining() {
            if (pos >= data.size) {
                throw DeadTorrentException("Unexpected end of bencode payload at offset $pos")
            }
        }

        private fun parseAny(depth: Int): Any {
            if (depth > 32) throw DeadTorrentException("Bencode nesting too deep")
            requireRemaining()
            return when (data[pos].toInt().toChar()) {
                'i' -> parseInt()
                'l' -> parseList(depth + 1)
                'd' -> parseDict(depth + 1, isRoot = false)
                in '0'..'9' -> parseBytes()
                else -> throw DeadTorrentException("Unexpected bencode token '${data[pos].toInt().toChar()}' at offset $pos")
            }
        }

        fun parseDict(): Map<String, Any> = parseDict(depth = 0, isRoot = true)

        private fun parseDict(depth: Int, isRoot: Boolean): Map<String, Any> {
            requireRemaining()
            if (data[pos] != 'd'.code.toByte()) {
                throw DeadTorrentException("Expected 'd' at offset $pos")
            }
            pos++
            val map = LinkedHashMap<String, Any>()
            while (true) {
                requireRemaining()
                if (data[pos] == 'e'.code.toByte()) {
                    pos++
                    return map
                }
                val key = String(parseBytes(), Charsets.UTF_8)
                val valStart = pos
                val value = parseAny(depth + 1)
                val valEnd = pos
                if (isRoot && key == "info") {
                    infoSlice = valStart to valEnd
                }
                map[key] = value
            }
        }

        private fun parseList(depth: Int): List<Any> {
            pos++ // consume 'l'
            val list = ArrayList<Any>()
            while (true) {
                requireRemaining()
                if (data[pos] == 'e'.code.toByte()) {
                    pos++
                    return list
                }
                list.add(parseAny(depth + 1))
            }
        }

        private fun parseInt(): Long {
            pos++ // consume 'i'
            val start = pos
            while (pos < data.size && data[pos] != 'e'.code.toByte()) {
                pos++
            }
            if (pos >= data.size) throw DeadTorrentException("Unterminated bencode integer")
            val text = String(data, start, pos - start, Charsets.US_ASCII)
            pos++ // consume 'e'
            return text.toLongOrNull() ?: throw DeadTorrentException("Invalid bencode integer: $text")
        }

        private fun parseBytes(): ByteArray {
            val start = pos
            while (pos < data.size && data[pos] != ':'.code.toByte()) {
                val b = data[pos]
                if (b < '0'.code.toByte() || b > '9'.code.toByte()) {
                    throw DeadTorrentException("Invalid bencode byte length at offset $pos")
                }
                pos++
            }
            if (pos >= data.size) throw DeadTorrentException("Unterminated bencode length prefix")
            val lenText = String(data, start, pos - start, Charsets.US_ASCII)
            val len = lenText.toIntOrNull() ?: throw DeadTorrentException("Invalid bencode length: $lenText")
            if (len < 0 || pos + 1 + len > data.size) {
                throw DeadTorrentException("Bencode byte string out of bounds (len=$len)")
            }
            pos++ // consume ':'
            val slice = data.copyOfRange(pos, pos + len)
            pos += len
            return slice
        }
    }
}
