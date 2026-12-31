package eu.kanade.tachiyomi.ui.browse.external

import android.content.pm.ActivityInfo
import eu.kanade.tachiyomi.extension.external.StremioAddonClient
import eu.kanade.tachiyomi.extension.external.StremioMetaPreview
import eu.kanade.tachiyomi.ui.player.PlayerOrientation
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class Adendo03RegressionTest {

    private val fenixManifestSample = """
        {
          "id": "com.fenixflix",
          "version": "1.0.0",
          "name": "FenixFlix",
          "types": ["movie", "series"],
          "resources": ["catalog", "meta", "stream"],
          "catalogs": [
            {"type": "movie", "id": "populares_fenix", "name": "Filmes Populares", "extra": [{"name": "skip", "isRequired": false}]},
            {"type": "series", "id": "populares_fenix", "name": "Séries Populares", "extra": [{"name": "skip", "isRequired": false}]},
            {"type": "movie", "id": "recentes_servidor", "name": "Filmes Recentes", "extra": [{"name": "skip", "isRequired": false}]},
            {"type": "series", "id": "recentes_servidor", "name": "Séries Recentes", "extra": [{"name": "skip", "isRequired": false}]},
            {"type": "movie", "id": "sazonal_fenix", "name": "Datas Especiais", "extra": [{"name": "skip", "isRequired": false}]},
            {"type": "movie", "id": "busca_fenix", "name": "FenixFlix", "extra": [{"name": "search", "isRequired": true}]},
            {"type": "series", "id": "busca_fenix", "name": "FenixFlix", "extra": [{"name": "search", "isRequired": true}]}
          ]
        }
    """.trimIndent()

    private val fenixStreamsSample = """
        {
          "streams": [
            {
              "name": "FenixFlix 4K",
              "title": "A Odisseia\nDublado\nZeus",
              "url": "https://stream.fenixhub.online/ff/r/hf_demo_4k",
              "resolution": "2160p",
              "audioLanguages": ["pt-BR"],
              "behaviorHints": {"filename": "2160p", "notWebReady": true}
            },
            {
              "name": "FenixFlix 1080p",
              "title": "A Odisseia\nDublado\nMagix",
              "url": "https://stream.fenixhub.online/ff/r/hf_demo_1080",
              "resolution": "1080p",
              "audioLanguages": ["pt-BR"],
              "behaviorHints": {"filename": "1080p", "proxyHeaders": {"request": {"Referer": "https://fenixhub.online/"}}}
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `stremio parser separates browsable and search-required FenixFlix catalogs`() {
        val client = StremioAddonClient()
        val manifest = client.parseManifest("https://fenixflix.fenixhub.online/manifest.json", fenixManifestSample)
        assertEquals(7, manifest.catalogs.size)
        assertEquals(5, manifest.browsableCatalogs().size)
        assertEquals("populares_fenix", manifest.browsableCatalogs().first().id)
        assertTrue(manifest.browsableCatalogs().first().supportsSkip)
        assertFalse(manifest.browsableCatalogs().first().requiresSearch)
        assertEquals(2, manifest.searchCatalogs().size)
        assertTrue(manifest.searchCatalogs().all { it.requiresSearch })
    }

    @Test
    fun `stremio stream parser keeps quality, headers, and audio languages`() {
        val client = StremioAddonClient()
        val streams = client.parseStreamsBody(fenixStreamsSample)
        assertEquals(2, streams.size)
        assertEquals("FenixFlix 4K", streams[0].name)
        assertEquals("2160p", streams[0].qualityLabel)
        assertEquals(listOf("pt-BR"), streams[0].audioLanguages)
        assertEquals("https://fenixhub.online/", streams[1].headers["Referer"])
    }

    @Test
    fun `stremio preview bestPosterUrl falls back poster then background then logo`() {
        assertEquals("p", StremioMetaPreview("1", "movie", "A", poster = "p", background = "b", logo = "l").bestPosterUrl())
        assertEquals("b", StremioMetaPreview("1", "movie", "A", poster = "", background = "b", logo = "l").bestPosterUrl())
        assertEquals("l", StremioMetaPreview("1", "movie", "A", poster = "", background = "", logo = "l").bestPosterUrl())
    }

    @Test
    fun `external stream player orientation defaults to automatic landscape`() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            ExternalStreamPlayerPolicy.resolveRequestedOrientation(PlayerOrientation.SensorLandscape),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            ExternalStreamPlayerPolicy.resolveRequestedOrientation(PlayerOrientation.Free),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ExternalStreamPlayerPolicy.resolveRequestedOrientation(PlayerOrientation.Portrait),
        )
    }

    @Test
    fun `external stream player error classifier and resume position behave cleanly`() {
        assertTrue(ExternalStreamPlayerPolicy.classifyPlaybackError("HTTP 403 Forbidden").contains("403"))
        assertTrue(ExternalStreamPlayerPolicy.classifyPlaybackError("TLS certificate error").contains("TLS"))
        assertEquals(0.0, ExternalStreamPlayerPolicy.computeNextResumePosition(2.0, 600.0))
        assertEquals(120.0, ExternalStreamPlayerPolicy.computeNextResumePosition(120.0, 600.0))
        assertEquals(0.0, ExternalStreamPlayerPolicy.computeNextResumePosition(590.0, 600.0))
    }

    @Test
    fun `external stream player auto failover traverses candidates without infinite loop`() {
        val tried = mutableSetOf<Int>()
        var current = 0
        val visited = mutableListOf(current)
        while (true) {
            val next = ExternalStreamPlayerPolicy.nextUntriedCandidateIndex(
                candidatesCount = 3,
                currentIndex = current,
                triedIndices = tried,
            ) ?: break
            tried.add(current)
            current = next
            visited.add(current)
            assertTrue(visited.size <= 3, "Failover must never loop infinitely")
        }
        assertEquals(listOf(0, 1, 2), visited)
    }

    @Test
    fun `streaming migration is atomic and preserves user state on success and failure`() {
        val original = StreamingMigrationRecord(
            itemId = "old:movie:tt1",
            sourceId = "old",
            sourceName = "OfflineAddon",
            sourceFormat = "Stremio",
            title = "A Odisseia",
            posterUrl = "https://img/orig.jpg",
            favorite = true,
            categories = listOf("Filmes"),
            watchedEpisodes = 1,
            resumePositionSec = 420.0,
            notes = "Top!",
            trackers = mapOf("trakt" to "999"),
        )
        val candidate = StreamingMigrationCandidate(
            providerId = "fenix",
            providerName = "FenixFlix",
            providerFormat = "Stremio",
            targetId = "tt33764258",
            targetType = "movie",
            title = "A Odisseia",
            posterUrl = "https://img/new.jpg",
            score = StreamingMigrationEngine.computeMatchScore("A Odisseia", "A Odisseia"),
        )
        assertEquals(1.0, candidate.score)

        val failed = StreamingMigrationEngine.applyAtomicMigration(listOf(original), original, candidate, simulateFailure = true)
        assertTrue(failed.isFailure)

        val ok = StreamingMigrationEngine.applyAtomicMigration(listOf(original), original, candidate).getOrThrow()
        assertEquals(1, ok.size)
        assertEquals("fenix", ok[0].sourceId)
        assertEquals(true, ok[0].favorite)
        assertEquals(listOf("Filmes"), ok[0].categories)
        assertEquals(420.0, ok[0].resumePositionSec)
        assertEquals("Top!", ok[0].notes)
        assertEquals(mapOf("trakt" to "999"), ok[0].trackers)
    }

    @Test
    fun `streaming feed isolates failing addons without breaking healthy ones`() = runBlocking {
        val res = StreamingFeedLoader.fetchSectionsIsolated(
            sources = listOf(
                Triple("bad", "Quebrado") { error("HTTP 503") },
                Triple("good", "FenixFlix Populares") { listOf(StremioMetaPreview("tt1", "movie", "A Odisseia", poster = "https://img/1.jpg")) },
            ),
            timeoutMs = 2_000L,
        )
        assertEquals(2, res.size)
        assertTrue(res[0].error != null && res[0].items.isEmpty())
        assertTrue(res[1].error == null && res[1].items.size == 1)
    }

    @Test
    fun `duplicate top local and telegram shortcut rows removed from Android SourcesScreen and AddonsStoreTab`() {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val sourcesFile = listOf(
            File(cwd, "src/main/java/eu/kanade/presentation/browse/SourcesScreen.kt"),
            File(cwd, "app/src/main/java/eu/kanade/presentation/browse/SourcesScreen.kt"),
        ).firstOrNull { it.exists() }
        val addonsFile = listOf(
            File(cwd, "src/main/java/eu/kanade/tachiyomi/ui/browse/external/AddonsStoreTab.kt"),
            File(cwd, "app/src/main/java/eu/kanade/tachiyomi/ui/browse/external/AddonsStoreTab.kt"),
        ).firstOrNull { it.exists() }
        if (sourcesFile != null) {
            val txt = sourcesFile.readText()
            assertFalse(txt.contains("PermanentLocalAndTelegramRow(\n                localSubtitle"), "Duplicate top row must be removed")
        }
        if (addonsFile != null) {
            val txt = addonsFile.readText()
            assertFalse(txt.contains("streaming-permanent-local-tg"), "Duplicate Streaming top row must be removed")
            assertTrue(txt.contains("titleOverride = \"Fontes\""), "Streaming tab must be named Fontes")
            assertTrue(txt.contains("Text(\"Buscar\")"), "Streaming search button must be Buscar")
        }
    }

    @Test
    fun `external stream player deduplicates repeated movie titles`() {
        assertEquals("A Odisseia", ExternalStreamPlayerPolicy.dedupePlayerTitle("A Odisseia", "A Odisseia"))
        assertEquals("A Odisseia", ExternalStreamPlayerPolicy.dedupePlayerTitle("A Odisseia", "a odisseia"))
        assertEquals("A Odisseia", ExternalStreamPlayerPolicy.dedupePlayerTitle("A Odisseia — A Odisseia"))
        assertEquals("Frieren — Ep 01", ExternalStreamPlayerPolicy.dedupePlayerTitle("Frieren", "Ep 01"))
        assertEquals("Project Nox", ExternalStreamPlayerPolicy.dedupePlayerTitle("", ""))
    }
}
