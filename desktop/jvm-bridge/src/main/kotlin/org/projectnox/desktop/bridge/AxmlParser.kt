package org.projectnox.desktop.bridge

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class AxmlMetadata(
    val packageName: String = "",
    val versionCode: Long = 0L,
    val versionName: String = "",
    val appLabel: String = "",
    val extensionClass: String = "",
    val nsfw: Int = 0,
    val contentWarning: Int = 0,
    val extensionLib: String = "",
    val iconResId: Int = 0,
    val isDebuggable: Boolean = false,
)

/**
 * Minimal binary AndroidManifest.xml (AXML) parser — extracts package, version, and
 * tachiyomi/tachiyomix meta-data without requiring aapt2 at runtime.
 */
object AxmlParser {
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12
    private const val TYPE_FLOAT = 0x04

    fun parse(data: ByteArray): AxmlMetadata {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 8) return AxmlMetadata()
        val fileType = buf.short.toInt() and 0xFFFF
        if (fileType != 0x0003) return AxmlMetadata() // RES_XML_TYPE
        buf.short // headerSize
        val totalSize = buf.int

        var strings: List<String> = emptyList()
        var packageName = ""
        var versionCode = 0L
        var versionName = ""
        var appLabel = ""
        var iconResId = 0
        var isDebuggable = false
        var extClass = ""
        var nsfw = 0
        var contentWarning = 0
        var extLib = ""

        while (buf.position() + 8 <= minOf(totalSize, data.size)) {
            val chunkStart = buf.position()
            val chunkType = buf.short.toInt() and 0xFFFF
            val headerSize = buf.short.toInt() and 0xFFFF
            val chunkSize = buf.int
            if (chunkSize < 8 || chunkStart + chunkSize > data.size) break

            when (chunkType) {
                RES_STRING_POOL_TYPE -> {
                    strings = parseStringPool(data, chunkStart)
                }
                RES_XML_START_ELEMENT_TYPE -> {
                    val elemPos = chunkStart + headerSize
                    if (elemPos + 20 <= chunkStart + chunkSize) {
                        buf.position(elemPos)
                        buf.int // namespace idx
                        val nameIdx = buf.int
                        val attrStart = buf.short.toInt() and 0xFFFF
                        val attrSize = buf.short.toInt() and 0xFFFF
                        val attrCount = buf.short.toInt() and 0xFFFF
                        val elemName = strings.getOrElse(nameIdx) { "" }

                        val attrs = mutableMapOf<String, Any>()
                        var aPos = elemPos + attrStart
                        for (i in 0 until attrCount) {
                            if (aPos + 20 > chunkStart + chunkSize) break
                            buf.position(aPos)
                            buf.int // ns
                            val aNameIdx = buf.int
                            val rawValueIdx = buf.int
                            buf.short // valueSize
                            buf.get() // res0
                            val dataType = buf.get().toInt() and 0xFF
                            val dataVal = buf.int
                            val aName = strings.getOrElse(aNameIdx) { "" }
                            val value: Any = when {
                                rawValueIdx >= 0 && rawValueIdx < strings.size -> strings[rawValueIdx]
                                dataType == TYPE_STRING && dataVal >= 0 && dataVal < strings.size -> strings[dataVal]
                                dataType == TYPE_INT_DEC || dataType == TYPE_INT_HEX -> dataVal
                                dataType == TYPE_INT_BOOLEAN -> dataVal != 0
                                dataType == TYPE_FLOAT -> java.lang.Float.intBitsToFloat(dataVal).toString()
                                else -> dataVal.toString()
                            }
                            attrs[aName] = value
                            aPos += maxOf(attrSize, 20)
                        }

                        when (elemName) {
                            "manifest" -> {
                                packageName = attrs["package"]?.toString() ?: packageName
                                versionName = attrs["versionName"]?.toString() ?: versionName
                                val vc = attrs["versionCode"]
                                if (vc is Number) versionCode = vc.toLong()
                                else if (vc is String) versionCode = vc.toLongOrNull() ?: versionCode
                            }
                            "application" -> {
                                appLabel = attrs["label"]?.toString() ?: appLabel
                                val iconVal = attrs["icon"]
                                if (iconVal is Number) iconResId = iconVal.toInt()
                                else if (iconVal is String && iconVal.startsWith("@")) {
                                    iconVal.removePrefix("@").toIntOrNull()?.let { iconResId = it }
                                }
                                val dbg = attrs["debuggable"]
                                if (dbg is Boolean) isDebuggable = dbg
                                else if (dbg is Number) isDebuggable = dbg.toInt() != 0
                                else if (dbg is String) isDebuggable = dbg.equals("true", ignoreCase = true) || dbg == "-1" || dbg == "1"
                            }
                            "meta-data" -> {
                                val k = attrs["name"]?.toString() ?: ""
                                val v = attrs["value"]
                                when (k) {
                                    "tachiyomi.extension.class", "tachiyomi.animeextension.class" -> extClass = v?.toString() ?: extClass
                                    "tachiyomi.extension.nsfw", "tachiyomi.animeextension.nsfw" -> nsfw = (v as? Number)?.toInt() ?: v?.toString()?.toIntOrNull() ?: nsfw
                                    "tachiyomix.contentWarning" -> contentWarning = (v as? Number)?.toInt() ?: v?.toString()?.toIntOrNull() ?: contentWarning
                                    "tachiyomix.extensionLib" -> extLib = v?.toString() ?: extLib
                                }
                            }
                        }
                    }
                }
            }
            buf.position(chunkStart + chunkSize)
        }

        return AxmlMetadata(
            packageName = packageName,
            versionCode = versionCode,
            versionName = versionName,
            appLabel = appLabel,
            iconResId = iconResId,
            extensionClass = extClass,
            nsfw = nsfw,
            contentWarning = contentWarning,
            extensionLib = extLib,
            isDebuggable = isDebuggable,
        )
    }

    private fun parseStringPool(data: ByteArray, start: Int): List<String> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(start + 8)
        val stringCount = buf.int
        buf.int // styleCount
        val flags = buf.int
        val stringsStart = buf.int
        buf.int // stylesStart
        val isUtf8 = (flags and (1 shl 8)) != 0
        val offsetsPos = start + 28
        val poolBase = start + stringsStart

        val result = ArrayList<String>(stringCount)
        for (i in 0 until stringCount) {
            if (offsetsPos + i * 4 + 4 > data.size) break
            buf.position(offsetsPos + i * 4)
            val strOffset = buf.int
            val p = poolBase + strOffset
            if (p < 0 || p >= data.size) {
                result.add("")
                continue
            }
            val s = if (isUtf8) readUtf8(data, p) else readUtf16(data, p)
            result.add(s)
        }
        return result
    }

    private fun readUtf8(data: ByteArray, offset: Int): String {
        var pos = offset
        // Skip char length
        val c1 = data[pos++].toInt() and 0xFF
        if ((c1 and 0x80) != 0) pos++
        // Read byte length
        var bLen = data[pos++].toInt() and 0xFF
        if ((bLen and 0x80) != 0) {
            val b2 = data[pos++].toInt() and 0xFF
            bLen = ((bLen and 0x7F) shl 8) or b2
        }
        val end = minOf(pos + bLen, data.size)
        return String(data, pos, maxOf(0, end - pos), Charsets.UTF_8)
    }

    private fun readUtf16(data: ByteArray, offset: Int): String {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(offset)
        if (buf.remaining() < 2) return ""
        var cLen = buf.short.toInt() and 0xFFFF
        if ((cLen and 0x8000) != 0) {
            val c2 = buf.short.toInt() and 0xFFFF
            cLen = ((cLen and 0x7FFF) shl 16) or c2
        }
        val byteLen = minOf(cLen * 2, buf.remaining())
        val bytes = ByteArray(maxOf(0, byteLen))
        buf.get(bytes)
        return String(bytes, Charsets.UTF_16LE)
    }
}
