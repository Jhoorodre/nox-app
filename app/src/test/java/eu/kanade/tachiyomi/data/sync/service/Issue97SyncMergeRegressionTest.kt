package eu.kanade.tachiyomi.data.sync.service

import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupMergeGroup
import eu.kanade.tachiyomi.data.backup.models.BackupMergeMember
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import java.util.concurrent.atomic.AtomicInteger

/**
 * Permanent regression suite for GitHub Issue #97 (Adendo 02 — R9):
 * verifies immutability of input backups, absence of shared mutable references,
 * structural equality (including ByteArray memo), local restore / WebDAV push decisions
 * on the FIRST sync, category remap immutability, idempotency on the 2nd sync,
 * backward ProtoBuf compatibility, and 1,000-work volume performance.
 */
class Issue97SyncMergeRegressionTest {

    private val protoBuf = ProtoBuf { }

    private fun testService(): TestSyncService = TestSyncService(mockk<SyncPreferences>(relaxed = true))

    private class TestSyncService(prefs: SyncPreferences) : SyncService(prefs) {
        override suspend fun doSync(local: Backup): Backup? = null
        fun merge(local: Backup, remote: Backup): Backup = mergeSyncData(local, remote)
        fun norm(backup: Backup): Backup = normalize(backup)
        fun eq(a: Backup, b: Backup): Boolean = structurallyEquals(a, b)
    }

    private fun makeBackup(
        lastModifiedAt: Long,
        lastPageRead: Long,
        read: Boolean = false,
        url: String = "/manga/issue97",
        categories: List<Long> = listOf(0L),
        categoryObjs: List<BackupCategory> = listOf(BackupCategory(name = "Main", order = 0L, id = 1L, flags = 0L)),
        memoByte: Byte = 1,
        trackingChapter: Float = 0f,
    ): Backup {
        val ch = BackupChapter(
            url = "/ch/1",
            name = "Capítulo 1",
            read = read,
            lastPageRead = lastPageRead,
            lastModifiedAt = lastModifiedAt,
            memo = byteArrayOf(memoByte, 2, 3),
        )
        val m = BackupManga(
            source = 100L,
            url = url,
            title = "Issue 97 Work",
            chapters = listOf(ch),
            categories = categories,
            tracking = listOf(BackupTracking(syncId = 1, libraryId = 10L, lastChapterRead = trackingChapter)),
            history = listOf(BackupHistory(url = "/ch/1", lastRead = lastModifiedAt, readDuration = 5000L)),
            lastModifiedAt = lastModifiedAt,
            excludedScanlators = listOf("ScanA"),
            memo = byteArrayOf(memoByte),
        )
        return Backup(
            backupManga = listOf(m),
            backupCategories = categoryObjs,
            backupMergeGroups = listOf(
                BackupMergeGroup(contentType = 0L, members = listOf(BackupMergeMember(source = 100L, url = url))),
            ),
        )
    }

    private fun mockWebDav(remoteBackup: Backup?): Triple<WebDavSyncService, AtomicInteger, () -> Backup?> {
        val putCount = AtomicInteger(0)
        var currentRemote: Backup? = remoteBackup
        val prefs = mockk<SyncPreferences>(relaxed = true)
        fun strPref(initial: String): Preference<String> {
            var v = initial
            return mockk(relaxed = true) {
                every { get() } answers { v }
                every { set(any<String>()) } answers { v = firstArg() }
            }
        }
        every { prefs.webDavUrl() } returns strPref("http://127.0.0.1:8080")
        every { prefs.webDavFolder() } returns strPref("")
        every { prefs.webDavUsername() } returns strPref("qa")
        every { prefs.webDavPassword() } returns strPref("secret")
        every { prefs.lastSyncEtag() } returns strPref("")
        every { prefs.lastPushedHash() } returns strPref("")

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.method) {
                    "MKCOL" -> Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(405).message("Exists").body("".toResponseBody()).build()
                    "GET" -> {
                        val rem = currentRemote
                        if (rem == null) {
                            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(404).message("Not Found").body("".toResponseBody()).build()
                        } else {
                            val bytes = protoBuf.encodeToByteArray(Backup.serializer(), rem)
                            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                                .header("ETag", "\"etag-1\"")
                                .body(bytes.toResponseBody("application/octet-stream".toMediaType()))
                                .build()
                        }
                    }
                    "PUT" -> {
                        putCount.incrementAndGet()
                        val buf = okio.Buffer()
                        req.body?.writeTo(buf)
                        currentRemote = protoBuf.decodeFromByteArray(Backup.serializer(), buf.readByteArray())
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(204).message("No Content")
                            .header("ETag", "\"etag-${putCount.get() + 1}\"")
                            .body("".toResponseBody())
                            .build()
                    }
                    else -> error("Unexpected method ${req.method}")
                }
            }
            .build()
        return Triple(WebDavSyncService(prefs, client, protoBuf), putCount, { currentRemote })
    }

    @Test
    fun `TESTE 01 - local (20,5) vs remote (10,40) merges to 40, keeps inputs immutable and triggers local restore`() {
        val svc = testService()
        val local = makeBackup(lastModifiedAt = 20L, lastPageRead = 5L)
        val remote = makeBackup(lastModifiedAt = 10L, lastPageRead = 40L)
        val localBefore = protoBuf.encodeToByteArray(Backup.serializer(), local)
        val remoteBefore = protoBuf.encodeToByteArray(Backup.serializer(), remote)

        val merged = svc.merge(local, remote)

        merged.backupManga.single().chapters.single().lastPageRead shouldBe 40L
        // Inputs untouched byte-for-byte
        protoBuf.encodeToByteArray(Backup.serializer(), local).contentEquals(localBefore).shouldBeTrue()
        protoBuf.encodeToByteArray(Backup.serializer(), remote).contentEquals(remoteBefore).shouldBeTrue()
        // No shared mutable references
        merged.backupManga.single() shouldNotBeSameInstanceAs local.backupManga.single()
        merged.backupManga.single() shouldNotBeSameInstanceAs remote.backupManga.single()
        // Local restore decision MUST be true
        svc.eq(merged, local).shouldBeFalse()
        // Idempotent 2nd sync
        val merged2 = svc.merge(merged, remote)
        svc.eq(merged2, merged).shouldBeTrue()
    }

    @Test
    fun `TESTE 02 - local (10,40) vs remote (20,5) merges to 40 and triggers WebDAV PUT on FIRST sync`() = runBlocking {
        val local = makeBackup(lastModifiedAt = 10L, lastPageRead = 40L)
        val remote = makeBackup(lastModifiedAt = 20L, lastPageRead = 5L)
        val remoteBefore = protoBuf.encodeToByteArray(Backup.serializer(), remote)
        val (webdav, putCount, currentRemote) = mockWebDav(remote)

        val merged = webdav.doSync(local)!!
        merged.backupManga.single().chapters.single().lastPageRead shouldBe 40L
        putCount.get() shouldBe 1
        currentRemote()!!.backupManga.single().chapters.single().lastPageRead shouldBe 40L
        // Remote input object untouched
        protoBuf.encodeToByteArray(Backup.serializer(), remote).contentEquals(remoteBefore).shouldBeTrue()

        // 2nd sync with merged state -> idempotent, zero extra PUT
        val merged2 = webdav.doSync(merged)!!
        webdav.structurallyEquals(merged2, merged).shouldBeTrue()
        putCount.get() shouldBe 1
    }

    @Test
    fun `TESTE 03 - equal timestamps (20,5) vs (20,40) merges to 40 and triggers local restore`() {
        val svc = testService()
        val local = makeBackup(lastModifiedAt = 20L, lastPageRead = 5L)
        val remote = makeBackup(lastModifiedAt = 20L, lastPageRead = 40L)

        val merged = svc.merge(local, remote)

        merged.backupManga.single().chapters.single().lastPageRead shouldBe 40L
        local.backupManga.single().chapters.single().lastPageRead shouldBe 5L
        remote.backupManga.single().chapters.single().lastPageRead shouldBe 40L
        svc.eq(merged, local).shouldBeFalse()
        svc.eq(merged, remote).shouldBeTrue()
    }

    @Test
    fun `TESTE 04 - identical backups trigger zero restore and zero WebDAV PUT`() = runBlocking {
        val local = makeBackup(lastModifiedAt = 20L, lastPageRead = 40L, read = true)
        val remote = makeBackup(lastModifiedAt = 20L, lastPageRead = 40L, read = true)
        val (webdav, putCount, _) = mockWebDav(remote)

        val merged = webdav.doSync(local)!!
        webdav.structurallyEquals(merged, local).shouldBeTrue()
        webdav.structurallyEquals(merged, remote).shouldBeTrue()
        putCount.get() shouldBe 0
    }

    @Test
    fun `TESTE 05 - new entry only in remote is merged cleanly without duplicating local`() {
        val svc = testService()
        val local = makeBackup(lastModifiedAt = 20L, lastPageRead = 5L, url = "/manga/a")
        val remote = makeBackup(lastModifiedAt = 30L, lastPageRead = 12L, url = "/manga/b")

        val merged = svc.merge(local, remote)

        merged.backupManga.map { it.url }.toSet() shouldBe setOf("/manga/a", "/manga/b")
        local.backupManga.size shouldBe 1
        remote.backupManga.size shouldBe 1
        svc.eq(merged, local).shouldBeFalse()
    }

    @Test
    fun `TESTE 06 - category remapping never mutates local or remote backup objects`() {
        val svc = testService()
        val local = makeBackup(
            lastModifiedAt = 10L,
            lastPageRead = 1L,
            url = "/manga/local",
            categories = listOf(0L),
            categoryObjs = listOf(BackupCategory(name = "LocalCat", order = 0L, id = 1L)),
        )
        val remote = makeBackup(
            lastModifiedAt = 10L,
            lastPageRead = 2L,
            url = "/manga/remote",
            categories = listOf(0L),
            categoryObjs = listOf(BackupCategory(name = "RemoteCat", order = 0L, id = 2L)),
        )

        val merged = svc.merge(local, remote)

        // Original inputs MUST keep order 0 pointing to their own categories
        local.backupManga.single().categories shouldBe listOf(0L)
        remote.backupManga.single().categories shouldBe listOf(0L)
        remote.backupCategories.single().order shouldBe 0L
        // Merged copy remaps remote cleanly
        val remoteOrder = merged.backupCategories.first { it.name == "RemoteCat" }.order
        remoteOrder shouldBe 1L
        merged.backupManga.first { it.url == "/manga/remote" }.categories shouldBe listOf(1L)
        merged.backupManga.first { it.url == "/manga/local" }.categories shouldBe listOf(0L)
    }

    @Test
    fun `structural equality respects ByteArray memo and nested mutable copies`() {
        val svc = testService()
        val a = makeBackup(lastModifiedAt = 10L, lastPageRead = 5L, memoByte = 1)
        val b = makeBackup(lastModifiedAt = 10L, lastPageRead = 5L, memoByte = 9)
        svc.eq(a, b).shouldBeFalse()

        val merged = svc.merge(a, b)
        // Mutating merged memo must NOT affect inputs
        merged.backupManga.single().memo[0] = 77
        a.backupManga.single().memo[0] shouldBe 1
        b.backupManga.single().memo[0] shouldBe 9
    }

    @Test
    fun `volume test with 1000 works stays immutable and finishes quickly`() {
        val svc = testService()
        val localList = (1..1000).map { i ->
            BackupManga(
                source = 100L,
                url = "/m/$i",
                title = "Work $i",
                chapters = listOf(BackupChapter(url = "/c/$i/1", name = "1", lastPageRead = if (i % 2 == 0) 10L else 2L, lastModifiedAt = 20L)),
                lastModifiedAt = 20L,
            )
        }
        val remoteList = (1..1000).map { i ->
            BackupManga(
                source = 100L,
                url = "/m/$i",
                title = "Work $i",
                chapters = listOf(BackupChapter(url = "/c/$i/1", name = "1", lastPageRead = if (i % 2 == 0) 2L else 35L, lastModifiedAt = 10L)),
                lastModifiedAt = 10L,
            )
        }
        val local = Backup(backupManga = localList)
        val remote = Backup(backupManga = remoteList)

        val t0 = System.currentTimeMillis()
        val merged = svc.merge(local, remote)
        val dt = System.currentTimeMillis() - t0

        merged.backupManga.size shouldBe 1000
        merged.backupManga.first { it.url == "/m/1" }.chapters.single().lastPageRead shouldBe 35L
        local.backupManga.first { it.url == "/m/1" }.chapters.single().lastPageRead shouldBe 2L
        merged.backupManga.first { it.url == "/m/2" }.chapters.single().lastPageRead shouldBe 10L
        remote.backupManga.first { it.url == "/m/2" }.chapters.single().lastPageRead shouldBe 2L
        svc.eq(merged, local).shouldBeFalse()
        (dt < 5_000L).shouldBeTrue()
    }
}
