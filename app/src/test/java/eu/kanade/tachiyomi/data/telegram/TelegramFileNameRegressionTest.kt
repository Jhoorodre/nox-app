package eu.kanade.tachiyomi.data.telegram

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Collaborator regression tests from PR #109. */
class TelegramFileNameRegressionTest {
    private fun cap(
        nome: String,
    ) = TelegramDocumentClassifier.extractDocInfo(nome).let { Triple(it.seriesTitle, it.chapterStart, it.isRange) }

    @Test fun tituloTerminadoEmNumero() = assertEquals(
        Triple("Mob Psycho 100", 5f, false),
        cap("Mob Psycho 100 - 05.cbz"),
    )

    @Test fun tituloComNo8() = assertEquals(Triple("Kaiju No. 8", 12f, false), cap("Kaiju No. 8 - 12.cbz"))

    @Test fun controleSemNumeroNoTitulo() = assertEquals(
        Triple("Solo Leveling", 12f, false),
        cap("Solo Leveling - 12.cbz"),
    )

    @Test fun controleFaixa() = assertEquals(
        Triple("Sequestrando Dragões", 1f, true),
        cap("Sequestrando Dragões01-61.cbz"),
    )

    /** ZIP with UTF-8 entry names without flag bit 11. */
    @Test fun nomeAcentuadoSemBitUtf8() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("Capítulo 1/001.jpg"))
            z.write(1)
            z.closeEntry()
        }
        val bytes = bos.toByteArray()
        for (i in 0 until bytes.size - 10) {
            if (bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte()) {
                val off = when {
                    bytes[i + 2].toInt() == 3 && bytes[i + 3].toInt() == 4 -> i + 7
                    bytes[i + 2].toInt() == 1 && bytes[i + 3].toInt() == 2 -> i + 9
                    else -> -1
                }
                if (off > 0) bytes[off] = (bytes[off].toInt() and 0x08.inv()).toByte()
            }
        }
        val f = File.createTempFile("nox-zip", ".cbz").apply {
            writeBytes(bytes)
            deleteOnExit()
        }
        val real = ZipFile(f).use { z -> z.entries().toList().map { it.name } }
        assertEquals(real, ZipCentralDirectoryReader.readEntriesFromFile(f)!!.map { it.name })
    }
}
