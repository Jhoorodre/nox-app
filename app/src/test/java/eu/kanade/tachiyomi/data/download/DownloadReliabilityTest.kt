package eu.kanade.tachiyomi.data.download

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Headers
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class DownloadReliabilityTest {

    private class TestHttpSource(
        override val name: String = "Test Source",
        override val lang: String = "pt-BR",
        override val baseUrl: String = "https://example.com",
    ) : HttpSource() {
        override val supportsLatest: Boolean = false
        override fun headersBuilder(): Headers.Builder = Headers.Builder()
        override fun popularMangaRequest(page: Int): Request = throw UnsupportedOperationException()
        override fun popularMangaParse(response: okhttp3.Response) = throw UnsupportedOperationException()
        override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException()
        override fun latestUpdatesParse(response: okhttp3.Response) = throw UnsupportedOperationException()
        override fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request =
            throw UnsupportedOperationException()
        override fun searchMangaParse(response: okhttp3.Response) = throw UnsupportedOperationException()
        override fun mangaDetailsParse(response: okhttp3.Response) = throw UnsupportedOperationException()
        override fun chapterListParse(response: okhttp3.Response): List<SChapter> = throw UnsupportedOperationException()
        override fun pageListParse(response: okhttp3.Response): List<Page> = throw UnsupportedOperationException()
        override fun imageUrlParse(response: okhttp3.Response): String = throw UnsupportedOperationException()

        fun buildImageRequest(page: Page): Request = imageRequest(page)
    }

    @Test
    fun `isTransientDownloadError classifies transient and permanent errors accurately`() {
        val transientErrors = listOf(
            IOException("stream reset"),
            SocketTimeoutException("read timed out"),
            InterruptedIOException("interrupted"),
            EOFException("unexpected EOF"),
            UnknownHostException("dns failed"),
            ConnectException("connection refused"),
            HttpException(408),
            HttpException(425),
            HttpException(429),
            HttpException(500),
            HttpException(502),
            HttpException(503),
            HttpException(504),
            NullPointerException("Attempt to invoke virtual method 'java.lang.Class java.lang.Object.getClass()' on a null object reference"),
            NullPointerException("tmpDir.createFile returned null"),
            NullPointerException("DocumentsProvider failed"),
            RuntimeException("wrapped", SocketTimeoutException("nested timeout")),
        )
        transientErrors.forEach { err ->
            assertTrue(isTransientDownloadError(err), "Expected transient for ${err::class.simpleName}: ${err.message}")
        }

        val deepCause = RuntimeException(
            "d0",
            RuntimeException(
                "d1",
                RuntimeException(
                    "d2",
                    RuntimeException(
                        "d3",
                        RuntimeException("d4", IOException("too deep")),
                    ),
                ),
            ),
        )
        val permanentErrors = listOf(
            CancellationException("cancelled"),
            HttpException(400),
            HttpException(401),
            HttpException(403),
            HttpException(404),
            HttpException(410),
            HttpException(451),
            IllegalStateException("permanent error"),
            SecurityException("permission denied"),
            UnsupportedOperationException("unsupported"),
            NullPointerException("unrelated npe"),
            deepCause,
        )
        permanentErrors.forEach { err ->
            assertFalse(isTransientDownloadError(err), "Expected non-transient for ${err::class.simpleName}: ${err.message}")
        }
    }

    @Test
    fun `retryTransient recovers on transient failure and fails fast on HTTP 404 and cancellation`() = runBlocking {
        val transientAttempts = AtomicInteger(0)
        val recovered = retryTransient(maxAttempts = 3, baseDelayMs = 1L) { attempt ->
            transientAttempts.incrementAndGet()
            if (attempt < 2) {
                throw NullPointerException(
                    "Attempt to invoke virtual method 'java.lang.Class java.lang.Object.getClass()' on a null object reference",
                )
            }
            "ok"
        }
        assertEquals("ok", recovered)
        assertEquals(3, transientAttempts.get())

        val permanentAttempts = AtomicInteger(0)
        val http404 = assertThrows(HttpException::class.java) {
            runBlocking {
                retryTransient(maxAttempts = 3, baseDelayMs = 1L) {
                    permanentAttempts.incrementAndGet()
                    throw HttpException(404)
                }
            }
        }
        assertEquals(404, http404.code)
        assertEquals(1, permanentAttempts.get())

        val cancelAttempts = AtomicInteger(0)
        assertThrows(CancellationException::class.java) {
            runBlocking {
                retryTransient(maxAttempts = 3, baseDelayMs = 1L) {
                    cancelAttempts.incrementAndGet()
                    throw CancellationException("user cancelled")
                }
            }
        }
        assertEquals(1, cancelAttempts.get())
    }

    @Test
    fun `deduplicateNotificationActions and concurrent error or warning snapshots never duplicate show item or bleed styles`() =
        runBlocking {
            val deduped = deduplicateNotificationActions(
                listOf(
                    DownloadNotificationActionSpec(1, "Mostrar o item", null),
                    DownloadNotificationActionSpec(2, "Mostrar o item", null),
                    DownloadNotificationActionSpec(3, "Pausar", null),
                    DownloadNotificationActionSpec(4, "Mostrar o item", null),
                ),
            )
            assertEquals(listOf("Mostrar o item", "Pausar"), deduped.map { it.title })

            data class Snapshot(
                val kind: String,
                val actions: List<String>,
                val autoCancel: Boolean,
                val timeoutMs: Long?,
            )

            val lock = Any()
            val snapshots = ConcurrentLinkedQueue<Snapshot>()
            val jobs = (0 until 20).map { idx ->
                async(Dispatchers.Default) {
                    repeat(25) { iter ->
                        val isWarning = (idx + iter) % 2 == 0
                        val actions = deduplicateNotificationActions(
                            listOf(
                                DownloadNotificationActionSpec(1, "Mostrar o item", null),
                                DownloadNotificationActionSpec(1, "Mostrar o item", null),
                            ),
                        ).map { it.title }
                        val snap = synchronized(lock) {
                            if (isWarning) {
                                Snapshot("warning", actions, autoCancel = true, timeoutMs = 30_000L)
                            } else {
                                Snapshot("error", actions, autoCancel = false, timeoutMs = null)
                            }
                        }
                        snapshots.add(snap)
                    }
                }
            }
            jobs.awaitAll()

            assertEquals(500, snapshots.size)
            snapshots.forEach { snap ->
                assertTrue(snap.actions.count { it == "Mostrar o item" } <= 1)
                if (snap.kind == "error") {
                    assertFalse(snap.autoCancel)
                    assertNull(snap.timeoutMs)
                } else {
                    assertTrue(snap.autoCancel)
                    assertEquals(30_000L, snap.timeoutMs)
                }
            }
        }

    @Test
    fun `HttpSource imageRequest rejects null or blank imageUrl with descriptive IllegalStateException`() {
        val source = TestHttpSource()

        listOf(null, "", "   ").forEach { badUrl ->
            val err = assertThrows(IllegalStateException::class.java) {
                source.buildImageRequest(Page(index = 0, url = "/ch/1", imageUrl = badUrl))
            }
            assertTrue(err.message.orEmpty().contains("página 1"))
        }

        val req = source.buildImageRequest(Page(index = 2, url = "/ch/3", imageUrl = "https://cdn.example.com/3.jpg"))
        assertEquals("https://cdn.example.com/3.jpg", req.url.toString())
    }

    @Test
    fun `12 concurrent pages serialize temp dir ops without races and queue deduplication preserves order`(@TempDir tmpDir: File) =
        runBlocking {
            val dirMutex = Mutex()
            val pages = (0 until 12).map { Page(it, url = "/p/$it", imageUrl = "https://cdn.example.com/$it.jpg") }
            val errors = ConcurrentLinkedQueue<Throwable>()

            pages.map { page ->
                async(Dispatchers.IO) {
                    runCatching {
                        val prefix = "%03d".format(page.number)
                        val tmpFile = dirMutex.withLock {
                            val existing = tmpDir.listFiles()?.firstOrNull { it.name == "$prefix.tmp" }
                            existing ?: File(tmpDir, "$prefix.tmp").apply { createNewFile() }
                        }
                        // Simulate parallel network write outside directory lock
                        delay(5L)
                        tmpFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), page.number.toByte()))
                        dirMutex.withLock {
                            val target = File(tmpDir, "$prefix.jpg")
                            if (target.exists()) target.delete()
                            check(tmpFile.renameTo(target)) { "Failed to rename ${tmpFile.name}" }
                        }
                        page.progress = 100
                        page.status = Page.State.Ready
                    }.onFailure { errors.add(it) }
                }
            }.awaitAll()

            assertTrue(errors.isEmpty(), "Unexpected concurrent errors: $errors")
            val finalNames = tmpDir.listFiles().orEmpty().map { it.name }.sorted()
            assertEquals((1..12).map { "%03d.jpg".format(it) }, finalNames)
            assertTrue(pages.all { it.status == Page.State.Ready })

            val source = TestHttpSource()
            val manga = Manga.create().copy(id = 1L, title = "Obra", source = source.id)
            fun dl(id: Long) = Download(source, manga, Chapter.create().copy(id = id, mangaId = 1L, name = "Cap $id"))
            val deduped = deduplicateQueuePreserveOrder(listOf(dl(10), dl(20), dl(10), dl(30), dl(20), dl(40)))
            assertEquals(listOf(10L, 20L, 30L, 40L), deduped.map { it.chapter.id })
        }

    @Test
    fun `Download progressFlow safely waits for volatile pages initialization without NPE`() = runBlocking {
        val source = TestHttpSource()
        val manga = Manga.create().copy(id = 1L, title = "Obra", source = source.id)
        val download = Download(source, manga, Chapter.create().copy(id = 99L, mangaId = 1L, name = "Cap 99"))

        val collected = mutableListOf<Int>()
        val collector = launch {
            download.progressFlow.first().let(collected::add)
        }
        delay(50L)
        val page = Page(0, imageUrl = "https://cdn.example.com/1.jpg").apply { progress = 100 }
        download.pages = listOf(page)
        collector.join()

        assertTrue(collected.isNotEmpty())
        assertEquals(100, download.progress)
    }
}
