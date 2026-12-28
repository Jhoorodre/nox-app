package mihon.core.archive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class MobiEpubConverterTest {

    private fun resolveFixturesDir(): File {
        val env = System.getenv("NOX_AD7_FIXTURES")?.takeIf { it.isNotBlank() }
        return File(env ?: "/home/awerkori/.local/share/opencode/nox-workspace/laboratorios/nox-desktop/r9-work/ad7/fixtures")
    }

    private fun resolveNativePath(): File {
        val prop = System.getProperty("nox.mobi.native.path")?.takeIf { it.isNotBlank() }
        return File(prop ?: "/home/awerkori/.local/share/opencode/nox-workspace/laboratorios/nox-desktop/r9-work/ad7/libnoxmobi_host.so")
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(file.readBytes())
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun convertsCorpusValidatesSecurityAndPreservesOriginals() {
        val fixturesDir = resolveFixturesDir()
        val nativeLib = resolveNativePath()
        assumeTrue(fixturesDir.isDirectory, "Fixtures dir missing: ${fixturesDir.absolutePath}")
        assumeTrue(nativeLib.isFile, "Host libnoxmobi_host.so missing: ${nativeLib.absolutePath}")
        System.setProperty("nox.mobi.native.path", nativeLib.absolutePath)

        val cacheDir = Files.createTempDirectory("nox_mobi_test_cache").toFile()
        try {
            val expectedHashes = File(fixturesDir, "SHA256SUMS.txt")
                .readLines()
                .mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"), limit = 2)
                    if (parts.size == 2) parts[1] to parts[0] else null
                }
                .toMap()

            var mobiCount = 0
            var azwCount = 0
            var azw3Count = 0
            var drmRejected = 0
            var corruptRejected = 0

            val files = fixturesDir.listFiles()?.sortedBy { it.name }.orEmpty()
            for (file in files) {
                val ext = file.extension.lowercase()
                val name = file.name
                if (name.startsWith("drm_")) {
                    assertThrows(MobiDrmProtectedException::class.java) {
                        MobiEpubConverter.convertFileToCachedEpub(file, cacheDir)
                    }
                    drmRejected++
                    continue
                }
                if (name.startsWith("corrupt_")) {
                    assertThrows(MobiCorruptedException::class.java) {
                        MobiEpubConverter.convertFileToCachedEpub(file, cacheDir)
                    }
                    corruptRejected++
                    continue
                }
                if (ext !in setOf("mobi", "azw", "azw3")) continue

                val t0 = System.nanoTime()
                val epub = MobiEpubConverter.convertFileToCachedEpub(file, cacheDir, file.nameWithoutExtension)
                val firstMs = (System.nanoTime() - t0) / 1_000_000L
                assertTrue(epub.isFile && epub.length() > 128L, "$name produced empty EPUB")

                val t1 = System.nanoTime()
                val epubCached = MobiEpubConverter.convertFileToCachedEpub(file, cacheDir, file.nameWithoutExtension)
                val secondMs = (System.nanoTime() - t1) / 1_000_000L
                assertEquals(epub.canonicalPath, epubCached.canonicalPath, "$name must reuse cached EPUB")
                assertTrue(secondMs < 50L, "$name cache hit too slow: ${secondMs}ms")

                val book = epub.inputStream().use { stream ->
                    ZipBytesEpubEntrySource.fromStream(stream).use { entrySource ->
                        EpubBookParser.parse(entrySource, file.nameWithoutExtension)
                    }
                }
                assertTrue(book.chapters.isNotEmpty(), "$name must have >=1 parsed chapter")
                val combinedText = book.chapters.joinToString("\n") { it.text }
                assertTrue(combinedText.isNotBlank(), "$name must produce readable text")

                val lowAll = combinedText.lowercase()
                assertFalse(lowAll.contains("<script"), "$name must strip <script>")
                assertFalse(lowAll.contains("javascript:"), "$name must strip javascript:")
                if (name.startsWith("ja_cjk_ptbr")) {
                    assertTrue(combinedText.contains("吾輩は猫である"), "$name must preserve Japanese UTF-8")
                    assertTrue(combinedText.contains("coração") && combinedText.contains("capítulo"), "$name must preserve PT-BR accents")
                }
                if (name.startsWith("xss_")) {
                    assertFalse(combinedText.contains("window.__xss"), "$name must strip XSS script body")
                    assertFalse(lowAll.contains("onerror="), "$name must strip onerror=")
                    assertFalse(lowAll.contains("onclick="), "$name must strip onclick=")
                }

                when (ext) {
                    "mobi" -> mobiCount++
                    "azw" -> azwCount++
                    "azw3" -> azw3Count++
                }
                println("ANDROID_MOBI_OK file=$name firstMs=$firstMs cacheMs=$secondMs ch=${book.chapters.size} cover=${book.metadata.coverEntryPath != null} title=${book.metadata.title}")
            }

            assertTrue(mobiCount >= 5, "Expected >=5 mobi fixtures, got $mobiCount")
            assertTrue(azwCount >= 5, "Expected >=5 azw fixtures, got $azwCount")
            assertTrue(azw3Count >= 5, "Expected >=5 azw3 fixtures, got $azw3Count")
            assertTrue(drmRejected >= 2, "Expected >=2 DRM fixtures, got $drmRejected")
            assertTrue(corruptRejected >= 1, "Expected >=1 corrupt fixture, got $corruptRejected")

            // Prove zero original fixture mutation
            for ((fname, expHash) in expectedHashes) {
                val f = File(fixturesDir, fname)
                assertEquals(expHash, sha256(f), "Original fixture mutated: $fname")
            }
            println("ANDROID_CORPUS_PASS mobi=$mobiCount azw=$azwCount azw3=$azw3Count drm=$drmRejected corrupt=$corruptRejected")
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
