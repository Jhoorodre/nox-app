package eu.kanade.tachiyomi.ui.browse.external

import eu.kanade.tachiyomi.extension.external.StremioCatalogSpec
import eu.kanade.tachiyomi.extension.external.StremioManifest
import eu.kanade.tachiyomi.extension.external.StremioResourceSpec
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StreamingGlobalSearchCapabilitiesTest {

    @Test
    fun `classifies catalog-searchable Stremio addon accurately`() {
        val m = StremioManifest(
            id = "org.example.cinemeta",
            version = "1.0.0",
            name = "Cinemeta",
            resources = listOf(StremioResourceSpec("catalog"), StremioResourceSpec("meta")),
            catalogs = listOf(StremioCatalogSpec(type = "movie", id = "top", supportsSearch = true)),
            baseUrl = "https://example.test",
            manifestUrl = "https://example.test/manifest.json",
            sourceId = 1L,
        )
        val caps = classifyStremioCapabilities(m)
        assertTrue(StreamingProviderCapability.CATALOG_SEARCHABLE in caps)
        assertTrue(StreamingProviderCapability.METADATA_ONLY in caps)
        assertFalse(StreamingProviderCapability.STREAM_RESOLVER_ONLY in caps)
    }

    @Test
    fun `classifies stream-only and subtitle-only addons without marking them searchable`() {
        val streamOnly = StremioManifest(
            id = "org.example.streamonly",
            version = "1.0.0",
            name = "StreamResolver",
            resources = listOf(StremioResourceSpec("stream")),
            catalogs = emptyList(),
            baseUrl = "https://example.test",
            manifestUrl = "https://example.test/manifest.json",
            sourceId = 2L,
        )
        val caps = classifyStremioCapabilities(streamOnly)
        assertFalse(StreamingProviderCapability.CATALOG_SEARCHABLE in caps)
        assertTrue(StreamingProviderCapability.STREAM_RESOLVER_ONLY in caps)

        val subsOnly = StremioManifest(
            id = "org.example.subs",
            version = "1.0.0",
            name = "OpenSubs",
            resources = listOf(StremioResourceSpec("subtitles")),
            catalogs = emptyList(),
            baseUrl = "https://example.test",
            manifestUrl = "https://example.test/manifest.json",
            sourceId = 3L,
        )
        val subCaps = classifyStremioCapabilities(subsOnly)
        assertFalse(StreamingProviderCapability.CATALOG_SEARCHABLE in subCaps)
        assertTrue(StreamingProviderCapability.SUBTITLES_ONLY in subCaps)
    }
}
