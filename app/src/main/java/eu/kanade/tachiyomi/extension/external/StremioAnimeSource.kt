package eu.kanade.tachiyomi.extension.external

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import rx.Observable

/**
 * Clean-room [AnimeCatalogueSource] adapter for the open Stremio Addon Protocol.
 *
 * Shared between Stremio add-ons and Nuvio HTTP add-ons so there is a single
 * engine feeding Library, History, Global Search, Player, and Nox Sync.
 *
 * Torrent `infoHash` streams are rejected honestly with a clear error message because
 * no P2P engine is enabled in this build.
 */
class StremioAnimeSource(
    private val manifest: StremioManifest,
    private val client: StremioAddonClient = StremioAddonClient(),
    override val lang: String = "all",
) : AnimeCatalogueSource {

    override val id: Long = manifest.sourceId
    override val name: String = manifest.name
    override val supportsLatest: Boolean = false

    private val defaultCatalog: StremioCatalogSpec?
        get() = manifest.catalogs.firstOrNull { it.type.equals("series", ignoreCase = true) || it.type.equals("anime", ignoreCase = true) }
            ?: manifest.catalogs.firstOrNull()

    private val searchCatalog: StremioCatalogSpec?
        get() = manifest.catalogs.firstOrNull { it.supportsSearch } ?: defaultCatalog

    override fun getFilterList(): AnimeFilterList = AnimeFilterList()

    override suspend fun getPopularAnime(page: Int): AnimesPage = withContext(Dispatchers.IO) {
        val catalog = defaultCatalog ?: return@withContext AnimesPage(emptyList(), hasNextPage = false)
        val skip = ((page - 1).coerceAtLeast(0)) * PAGE_SIZE
        val items = client.fetchCatalog(manifest, catalog.type, catalog.id, search = null, skip = skip)
        AnimesPage(items.map(::toSAnime), hasNextPage = items.size >= PAGE_SIZE)
    }

    override suspend fun getLatestUpdates(page: Int): AnimesPage = getPopularAnime(page)

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext getPopularAnime(page)
            val catalog = searchCatalog ?: return@withContext AnimesPage(emptyList(), hasNextPage = false)
            val skip = ((page - 1).coerceAtLeast(0)) * PAGE_SIZE
            val items = client.fetchCatalog(manifest, catalog.type, catalog.id, search = query.trim(), skip = skip)
            AnimesPage(items.map(::toSAnime), hasNextPage = items.size >= PAGE_SIZE)
        }

    override suspend fun getAnimeDetails(anime: SAnime): SAnime = withContext(Dispatchers.IO) {
        if (!manifest.supportsResource("meta")) return@withContext anime.copy().apply { initialized = true }
        val (type, metaId) = decodeTypeAndId(anime.url)
        val detail = client.fetchMeta(manifest, type, metaId)
        SAnime.create().apply {
            url = encodeTypeAndId(detail.type, detail.id)
            title = detail.name
            description = detail.description.ifBlank { anime.description }
            thumbnail_url = detail.poster.ifBlank { anime.thumbnail_url }
            background_url = detail.background.ifBlank { anime.background_url }
            genre = detail.genres.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: anime.genre
            initialized = true
        }
    }

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = withContext(Dispatchers.IO) {
        val (type, metaId) = decodeTypeAndId(anime.url)
        if (!manifest.supportsResource("meta")) {
            return@withContext listOf(
                SEpisode.create().apply {
                    url = encodeTypeAndId(type, metaId)
                    name = anime.title.ifBlank { "Play" }
                    episode_number = 1f
                },
            )
        }
        val detail = client.fetchMeta(manifest, type, metaId)
        if (detail.videos.isEmpty() && type.equals("movie", ignoreCase = true)) {
            return@withContext listOf(
                SEpisode.create().apply {
                    url = encodeTypeAndId(type, metaId)
                    name = detail.name.ifBlank { "Movie" }
                    episode_number = 1f
                },
            )
        }
        detail.videos.mapIndexed { idx, video ->
            val epNum = when {
                video.episode != null -> video.episode.toFloat()
                else -> (idx + 1).toFloat()
            }
            val label = buildString {
                if (video.season != null && video.episode != null) {
                    append("S${video.season}E${video.episode}")
                    if (video.title.isNotBlank()) append(" - ${video.title}")
                } else {
                    append(video.title.ifBlank { "Episode ${idx + 1}" })
                }
            }
            SEpisode.create().apply {
                url = encodeTypeAndId(type, video.id)
                name = label
                episode_number = epNum
                scanlator = manifest.name
            }
        }
    }

    override suspend fun getVideoList(episode: SEpisode): List<Video> = withContext(Dispatchers.IO) {
        if (!manifest.supportsResource("stream")) {
            throw IllegalStateException("Add-on '${manifest.name}' does not provide video streams")
        }
        val (type, videoId) = decodeTypeAndId(episode.url)
        val streams = client.fetchStreams(manifest, type, videoId)
        val subtitles = if (manifest.supportsResource("subtitles")) {
            runCatching { client.fetchSubtitles(manifest, type, videoId) }
                .getOrDefault(emptyList())
                .map { Track(url = it.url, lang = it.lang) }
        } else {
            emptyList()
        }

        val httpStreams = streams.filter { !it.isTorrentInfoHash && it.url.isNotBlank() }
        if (httpStreams.isEmpty()) {
            val hasTorrent = streams.any { it.isTorrentInfoHash }
            if (hasTorrent) {
                throw IllegalStateException(
                    "Only P2P torrent (infoHash) streams were returned by '${manifest.name}'. Torrent playback is disabled in this build.",
                )
            }
            return@withContext emptyList()
        }

        httpStreams.map { stream ->
            val headers = if (stream.headers.isNotEmpty()) {
                Headers.Builder().apply {
                    stream.headers.forEach { (k, v) -> add(k, v) }
                }.build()
            } else {
                null
            }
            Video(
                url = stream.url,
                quality = stream.title,
                videoUrl = stream.url,
                headers = headers,
                subtitleTracks = subtitles,
            )
        }
    }

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getPopularAnime"))
    override fun fetchPopularAnime(page: Int): Observable<AnimesPage> =
        Observable.error(UnsupportedOperationException("Use suspend getPopularAnime"))

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getSearchAnime"))
    override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> =
        Observable.error(UnsupportedOperationException("Use suspend getSearchAnime"))

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getLatestUpdates"))
    override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> =
        Observable.error(UnsupportedOperationException("Use suspend getLatestUpdates"))

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getAnimeDetails"))
    override fun fetchAnimeDetails(anime: SAnime): Observable<SAnime> =
        Observable.error(UnsupportedOperationException("Use suspend getAnimeDetails"))

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getEpisodeList"))
    override fun fetchEpisodeList(anime: SAnime): Observable<List<SEpisode>> =
        Observable.error(UnsupportedOperationException("Use suspend getEpisodeList"))

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getVideoList"))
    override fun fetchVideoList(episode: SEpisode): Observable<List<Video>> =
        Observable.error(UnsupportedOperationException("Use suspend getVideoList"))

    private fun toSAnime(preview: StremioMetaPreview): SAnime = SAnime.create().apply {
        url = encodeTypeAndId(preview.type, preview.id)
        title = preview.name
        thumbnail_url = preview.poster.ifBlank { null }
        description = preview.description.ifBlank { null }
        initialized = false
    }

    companion object {
        private const val PAGE_SIZE = 20

        fun encodeTypeAndId(type: String, id: String): String = "$type::$id"

        fun decodeTypeAndId(encoded: String): Pair<String, String> {
            val idx = encoded.indexOf("::")
            return if (idx > 0) {
                encoded.substring(0, idx) to encoded.substring(idx + 2)
            } else {
                "series" to encoded
            }
        }
    }
}
