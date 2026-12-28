package eu.kanade.tachiyomi.extension.novel.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelDocumentBridgeTest {

    @Test
    fun `parses valid epub marker with html-escaped signed query params`() {
        val html = """
            <div data-nox-document="epub"
                 data-url="https://drivedepobre.download/download/abc?sig=123&amp;exp=99999&amp;uid=anon%3A1"
                 data-filename="Harry Potter e a Pedra Filosofal.epub"
                 data-referer="https://drivedepobre.com/">
              <p>Este capítulo é um arquivo EPUB. Atualize o Project Nox para abrir diretamente no leitor de documentos.</p>
            </div>
        """.trimIndent()

        val marker = NovelDocumentBridge.parseMarker(html)
        assertNotNull(marker)
        assertEquals(NovelDocumentKind.EPUB, marker!!.kind)
        assertEquals(
            "https://drivedepobre.download/download/abc?sig=123&exp=99999&uid=anon%3A1",
            marker.url,
        )
        assertEquals("Harry Potter e a Pedra Filosofal.epub", marker.filename)
        assertEquals("https://drivedepobre.com/", marker.referer)
    }

    @Test
    fun `parses valid pdf marker with single quotes and sanitizes path traversal`() {
        val html = """
            <div data-nox-document='pdf' data-url='https://example.com/files/book.pdf' data-filename='../../evil/name:test?.pdf'>
              <p>Fallback</p>
            </div>
        """.trimIndent()

        val marker = NovelDocumentBridge.parseMarker(html)
        assertNotNull(marker)
        assertEquals(NovelDocumentKind.PDF, marker!!.kind)
        assertEquals("name_test_.pdf", marker.filename)
        assertNull(marker.referer)
    }

    @Test
    fun `returns null for regular novel HTML chapters`() {
        val html = "<h1>Capítulo 1</h1><p>Era uma vez em uma galáxia muito distante...</p>"
        assertNull(NovelDocumentBridge.parseMarker(html))
    }

    @Test
    fun `rejects unsupported kinds and unsafe URL schemes`() {
        assertNull(
            NovelDocumentBridge.parseMarker(
                """<div data-nox-document="mobi" data-url="https://example.com/a.mobi"></div>""",
            ),
        )
        assertNull(
            NovelDocumentBridge.parseMarker(
                """<div data-nox-document="epub" data-url="file:///etc/passwd"></div>""",
            ),
        )
        assertNull(
            NovelDocumentBridge.parseMarker(
                """<div data-nox-document="pdf" data-url="javascript:alert(1)"></div>""",
            ),
        )
    }

    @Test
    fun `ignores invalid referer schemes while keeping valid document marker`() {
        val html = """<div data-nox-document="epub" data-url="https://example.com/book.epub" data-referer="file:///foo"></div>"""
        val marker = NovelDocumentBridge.parseMarker(html)
        assertNotNull(marker)
        assertNull(marker!!.referer)
    }

    @Test
    fun `validates magic bytes for epub and pdf`() {
        assertTrue(NovelDocumentBridge.isValidMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14), NovelDocumentKind.EPUB))
        assertFalse(NovelDocumentBridge.isValidMagic("<!DOCTYPE html>".toByteArray(), NovelDocumentKind.EPUB))
        assertTrue(NovelDocumentBridge.isValidMagic("%PDF-1.7\n".toByteArray(), NovelDocumentKind.PDF))
        assertFalse(NovelDocumentBridge.isValidMagic(byteArrayOf(0x50, 0x4B, 0x03, 0x04), NovelDocumentKind.PDF))
    }

    @Test
    fun `appends missing extension during filename sanitization`() {
        assertEquals("Meu Livro.epub", NovelDocumentBridge.sanitizeFilename("Meu Livro", NovelDocumentKind.EPUB))
        assertEquals("Meu Livro.pdf", NovelDocumentBridge.sanitizeFilename("Meu Livro.txt", NovelDocumentKind.PDF))
    }
}
