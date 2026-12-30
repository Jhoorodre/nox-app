package eu.kanade.tachiyomi.data.backup

import android.content.Context
import android.net.Uri
import eu.kanade.tachiyomi.data.backup.models.Backup
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import okio.gzip
import okio.source
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.invalid_backup_file_json
import tachiyomi.i18n.invalid_backup_file_missing_manga
import tachiyomi.i18n.invalid_backup_file_unknown
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

class BackupDecoder(
    private val context: Context,
    private val parser: ProtoBuf = Injekt.get(),
) {
    /**
     * Fast streaming inspection for validation UI: reads aggregate counts, sources and tracker IDs
     * without allocating chapters, history entries or embedded private extension APKs in RAM.
     */
    fun inspect(
        uri: Uri,
        onProgress: ((stage: String, fraction: Float?) -> Unit)? = null,
    ): BackupInspectionSummary {
        onProgress?.invoke("Abrindo arquivo de backup…", null)
        val totalSize = queryUriSize(uri)
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.stringResource(MR.strings.invalid_backup_file_unknown))

        return inputStream.use { stream ->
            val rawBytesRead = AtomicLong(0L)
            val countingSource = object : ForwardingSource(stream.source()) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val r = super.read(sink, byteCount)
                    if (r > 0L) rawBytesRead.addAndGet(r)
                    return r
                }
            }
            val rawBuffered = countingSource.buffer()
            val isGzip = runCatching {
                rawBuffered.peek().apply { require(2) }.readShort().toInt() == 0x1f8b
            }.getOrDefault(false)
            val payloadSource = (if (isGzip) rawBuffered.gzip() else rawBuffered).buffer()

            val isJson = runCatching {
                val peek = payloadSource.peek()
                if (!peek.request(1)) return@runCatching false
                val probe = peek.readByteArray(minOf(peek.buffer.size, 64L).coerceAtLeast(1L))
                val start = stripUtf8BomAndLeadingWhitespace(probe)
                start < probe.size && probe[start] == '{'.code.toByte()
            }.getOrDefault(false)

            if (isJson) {
                onProgress?.invoke("Lendo estrutura do backup JSON…", null)
                val bytes = readBoundedPayloadBytes(payloadSource)
                val start = stripUtf8BomAndLeadingWhitespace(bytes)
                val backup = try {
                    requireKnownBackup(json.decodeFromString(Backup.serializer(), bytes.decodeToString(start)))
                } catch (_: SerializationException) {
                    if (bytes.firstOrNull() != 0x0a.toByte()) {
                        throw IOException(context.stringResource(MR.strings.invalid_backup_file_json))
                    }
                    // Protobuf record beginning with tag 0x0a and length 123 ('{')
                    val summary = TachibkWireDecoder(parser).inspectStream(
                        Buffer().write(bytes),
                        compressedBytes = totalSize,
                    )
                    if (!summary.hasAnyKnownData) {
                        throw IOException(context.stringResource(MR.strings.invalid_backup_file_missing_manga))
                    }
                    return@use summary
                }
                return@use BackupInspectionSummary(
                    totalEntries = backup.backupManga.size,
                    categoriesCount = backup.backupCategories.size,
                    sources = backup.backupSources,
                    trackerIds = backup.backupManga.flatMap { it.tracking }.map { it.syncId }.distinct(),
                    preferencesCount = backup.backupPreferences.size,
                    sourcePreferencesCount = backup.backupSourcePreferences.size,
                    extensionStoresCount = backup.backupExtensionStores.size,
                    privateExtensionsCount = backup.backupPrivateExtensions.size,
                    novelPluginsCount = backup.backupNovelPlugins.size,
                    mergeGroupsCount = backup.backupMergeGroups.size,
                    compressedBytes = totalSize,
                )
            }

            onProgress?.invoke("Verificando integridade do backup…", if (totalSize > 0L) 0f else null)
            val summary = try {
                TachibkWireDecoder(parser).inspectStream(
                    source = payloadSource,
                    compressedBytes = totalSize,
                    onBytesConsumed = {
                        if (totalSize > 0L) {
                            val frac = (rawBytesRead.get().toFloat() / totalSize.toFloat()).coerceIn(0f, 1f)
                            onProgress?.invoke("Verificando integridade do backup…", frac)
                        }
                    },
                )
            } catch (e: IOException) {
                throw e
            } catch (_: Exception) {
                throw IOException(context.stringResource(MR.strings.invalid_backup_file_unknown))
            }
            if (!summary.hasAnyKnownData) {
                throw IOException(context.stringResource(MR.strings.invalid_backup_file_missing_manga))
            }
            onProgress?.invoke("Resumo pronto", 1f)
            summary
        }
    }

    private fun queryUriSize(uri: Uri): Long {
        return runCatching {
            if (uri.scheme == "file") {
                uri.path?.let { java.io.File(it).takeIf { f -> f.isFile }?.length() } ?: -1L
            } else {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }
        }.getOrDefault(-1L)
    }

    /**
     * Decode a potentially-gzipped backup.
     */
    fun decode(uri: Uri): Backup {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException(context.stringResource(MR.strings.invalid_backup_file_unknown))

        return inputStream.use { stream ->
            val bytes = readBoundedBackupBytes(stream)

            val start = stripUtf8BomAndLeadingWhitespace(bytes)
            val jsonLike = start < bytes.size && bytes[start] == '{'.code.toByte()

            // JSON backups use the same model shape (supports UTF-8 BOM & lenient parsing).
            if (jsonLike) {
                try {
                    return@use requireKnownBackup(
                        json.decodeFromString(Backup.serializer(), bytes.decodeToString(start)),
                    )
                } catch (_: SerializationException) {
                    // A protobuf record may begin with field tag 0x0a and length 123 ('{').
                    if (bytes.firstOrNull() != 0x0a.toByte()) {
                        throw IOException(context.stringResource(MR.strings.invalid_backup_file_json))
                    }
                }
            }

            val wireDecoder = TachibkWireDecoder(parser)
            val backup = try {
                val requiresExtended = runCatching { wireDecoder.needsExtendedDecode(bytes) }.getOrDefault(false)
                if (requiresExtended) {
                    wireDecoder.decode(bytes)
                } else {
                    try {
                        parser.decodeFromByteArray(Backup.serializer(), bytes)
                    } catch (_: SerializationException) {
                        wireDecoder.decode(bytes)
                    }
                }
            } catch (_: Exception) {
                if (jsonLike) {
                    throw IOException(context.stringResource(MR.strings.invalid_backup_file_json))
                }
                throw IOException(context.stringResource(MR.strings.invalid_backup_file_unknown))
            }
            return@use requireKnownBackup(backup)
        }
    }

    private fun readBoundedBackupBytes(inputStream: java.io.InputStream): ByteArray {
        val source = inputStream.source().buffer()
        val isGzip = runCatching {
            source.peek().apply { require(2) }.readShort().toInt() == 0x1f8b
        }.getOrDefault(false)
        val payloadSource = (if (isGzip) source.gzip() else source).buffer()
        return readBoundedPayloadBytes(payloadSource)
    }

    private fun readBoundedPayloadBytes(payloadSource: okio.BufferedSource): ByteArray {
        val out = java.io.ByteArrayOutputStream(256 * 1024)
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = payloadSource.read(chunk)
            if (read <= 0) break
            total += read
            if (total > MAX_DECOMPRESSED_BACKUP_BYTES) {
                throw IOException(
                    "Backup exceeds maximum allowed decompressed size ($MAX_DECOMPRESSED_BACKUP_BYTES bytes)",
                )
            }
            out.write(chunk, 0, read)
        }
        return out.toByteArray()
    }

    private fun stripUtf8BomAndLeadingWhitespace(bytes: ByteArray): Int {
        val bom = bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()
        var start = if (bom) 3 else 0
        while (start < bytes.size && bytes[start].toInt().toChar().isWhitespace()) start++
        return start
    }

    /**
     * Guards against payloads from an unparseable (future) version: protobuf silently drops fields
     * it does not know, so such a backup decodes to an empty shell instead of failing. An old
     * backup without the newer optional fields still decodes with its library intact.
     */
    private fun requireKnownBackup(backup: Backup): Backup {
        val empty = backup.backupManga.isEmpty() &&
            backup.backupCategories.isEmpty() &&
            backup.backupSources.isEmpty() &&
            backup.backupPreferences.isEmpty() &&
            backup.backupSourcePreferences.isEmpty() &&
            backup.backupExtensionStores.isEmpty() &&
            backup.backupPrivateExtensions.isEmpty() &&
            backup.backupMergeGroups.isEmpty()
        if (empty) {
            throw IOException(context.stringResource(MR.strings.invalid_backup_file_missing_manga))
        }
        return backup
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
        coerceInputValues = true
    }

    companion object {
        private const val MAX_DECOMPRESSED_BACKUP_BYTES = 256L * 1024L * 1024L
        private const val MAGIC_JSON_SIGNATURE1 = 0x7b7d // `{}`
        private const val MAGIC_JSON_SIGNATURE2 = 0x7b22 // `{"`
        private const val MAGIC_JSON_SIGNATURE3 = 0x7b0a // `{\n`
    }
}
