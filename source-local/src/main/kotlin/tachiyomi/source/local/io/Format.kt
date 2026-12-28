package tachiyomi.source.local.io

import com.hippo.unifile.UniFile
import tachiyomi.core.common.storage.extension
import tachiyomi.source.local.io.Archive.isSupported as isArchiveSupported

sealed interface Format {
    data class Directory(val file: UniFile) : Format
    data class Archive(val file: UniFile) : Format
    data class Epub(val file: UniFile) : Format
    data class Mobi(val file: UniFile) : Format
    data class Pdf(val file: UniFile) : Format

    class UnknownFormatException : Exception()

    companion object {
        fun isMobiExtension(ext: String?): Boolean =
            ext?.trim()?.trimStart('.')?.lowercase(java.util.Locale.ROOT) in setOf("mobi", "azw", "azw3", "prc")

        fun valueOf(file: UniFile) = when {
            file.isDirectory -> Directory(file)
            file.extension.equals("epub", true) -> Epub(file)
            isMobiExtension(file.extension) -> Mobi(file)
            file.extension.equals("pdf", true) -> Pdf(file)
            isArchiveSupported(file) -> Archive(file)
            else -> throw UnknownFormatException()
        }
    }
}
