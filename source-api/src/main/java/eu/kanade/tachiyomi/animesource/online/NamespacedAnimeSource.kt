package eu.kanade.tachiyomi.animesource.online

import android.content.SharedPreferences
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rx.Observable

/**
 * Wraps an [AnimeHttpSource] whose extension bytecode hardcoded a positive `getId()`
 * (bypassing [AnimeHttpSource.generateId]'s [ANIME_ID_FLAG] bit 63 = 1 namespacing),
 * preventing cross-media `source.id` collisions with homonymous manga extensions
 * (e.g., Tomato `3298973071492789784`, Animy `4704251131541894836`, Muito Hentai `1062606379654091909`).
 *
 * Keeps `source is AnimeHttpSource == true` and forwards all network, parsing, and preference calls
 * directly to [delegate] so the extension continues using its original `source_<id>` SharedPreferences.
 */
open class NamespacedAnimeHttpSource(
    val delegate: AnimeHttpSource,
    private val namespacedId: Long,
) : AnimeHttpSource() {

    override val id: Long
        get() = namespacedId

    override val name: String
        get() = delegate.name

    override val lang: String
        get() = delegate.lang

    override val baseUrl: String
        get() = delegate.baseUrl

    override val versionId: Int
        get() = delegate.versionId

    override val supportsLatest: Boolean
        get() = delegate.supportsLatest

    override val headers: Headers
        get() = delegate.headers

    override val client: OkHttpClient
        get() = delegate.client

    override val supportsRelatedAnimes: Boolean
        get() = delegate.supportsRelatedAnimes

    override val supportsRelatedMangas: Boolean
        get() = delegate.supportsRelatedMangas

    override fun toString(): String = delegate.toString()

    override fun getFilterList(): AnimeFilterList = delegate.getFilterList()

    override fun getAnimeUrl(anime: SAnime): String = delegate.getAnimeUrl(anime)

    override fun getEpisodeUrl(episode: SEpisode): String = delegate.getEpisodeUrl(episode)

    override fun prepareNewEpisode(episode: SEpisode, anime: SAnime) {
        delegate.prepareNewEpisode(episode, anime)
    }

    override suspend fun getPopularAnime(page: Int): AnimesPage = delegate.getPopularAnime(page)

    override suspend fun getLatestUpdates(page: Int): AnimesPage = delegate.getLatestUpdates(page)

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
        delegate.getSearchAnime(page, query, filters)

    override suspend fun getAnimeDetails(anime: SAnime): SAnime = delegate.getAnimeDetails(anime)

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = delegate.getEpisodeList(anime)

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = delegate.getSeasonList(anime)

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> = delegate.getHosterList(episode)

    override suspend fun getVideoList(hoster: Hoster): List<Video> = delegate.getVideoList(hoster)

    override suspend fun getVideoList(episode: SEpisode): List<Video> = delegate.getVideoList(episode)

    override suspend fun resolveVideo(video: Video): Video? = delegate.resolveVideo(video)

    override suspend fun getVideoUrl(video: Video): String = delegate.getVideoUrl(video)

    override suspend fun fetchRelatedAnimeList(anime: SAnime): List<SAnime> =
        delegate.fetchRelatedAnimeList(anime)

    override suspend fun fetchRelatedMangaList(manga: SManga): List<SAnime> =
        delegate.fetchRelatedMangaList(manga)

    override suspend fun getRelatedAnimeList(
        anime: SAnime,
        exceptionHandler: (Throwable) -> Unit,
        pushResults: suspend (relatedAnime: Pair<String, List<SAnime>>, completed: Boolean) -> Unit,
    ) = delegate.getRelatedAnimeList(anime, exceptionHandler, pushResults)

    override fun List<Hoster>.sortHosters(): List<Hoster> = with(delegate) { this@sortHosters.sortHosters() }

    override fun List<Video>.sortVideos(): List<Video> = with(delegate) { this@sortVideos.sortVideos() }

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getPopularAnime"))
    override fun fetchPopularAnime(page: Int): Observable<AnimesPage> = delegate.fetchPopularAnime(page)

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getSearchAnime"))
    override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> =
        delegate.fetchSearchAnime(page, query, filters)

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getLatestUpdates"))
    override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> = delegate.fetchLatestUpdates(page)

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getAnimeDetails"))
    override fun fetchAnimeDetails(anime: SAnime): Observable<SAnime> = delegate.fetchAnimeDetails(anime)

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getEpisodeList"))
    override fun fetchEpisodeList(anime: SAnime): Observable<List<SEpisode>> = delegate.fetchEpisodeList(anime)

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getVideoList"))
    override fun fetchVideoList(episode: SEpisode): Observable<List<Video>> = delegate.fetchVideoList(episode)

    @Deprecated("Use the non-RxJava API instead", ReplaceWith("getVideoUrl"))
    override fun fetchVideoUrl(video: Video): Observable<String> = delegate.fetchVideoUrl(video)

    // Protected abstract hooks are never invoked directly because all public entry points delegate above.
    override fun popularAnimeRequest(page: Int): Request = throw UnsupportedOperationException("Delegated")
    override fun popularAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException("Delegated")
    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request =
        throw UnsupportedOperationException("Delegated")
    override fun searchAnimeParse(response: Response): AnimesPage = throw UnsupportedOperationException("Delegated")
    override fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException("Delegated")
    override fun latestUpdatesParse(response: Response): AnimesPage = throw UnsupportedOperationException("Delegated")
    override fun animeDetailsParse(response: Response): SAnime = throw UnsupportedOperationException("Delegated")
    override fun episodeListParse(response: Response): List<SEpisode> = throw UnsupportedOperationException("Delegated")
    override fun episodeVideoParse(response: Response): SEpisode = throw UnsupportedOperationException("Delegated")
    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException("Delegated")
    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException("Delegated")
    override fun videoListParse(response: Response, hoster: Hoster): List<Video> =
        throw UnsupportedOperationException("Delegated")
    override fun videoListParse(response: Response): List<Video> = throw UnsupportedOperationException("Delegated")
    override fun videoUrlParse(response: Response): String = throw UnsupportedOperationException("Delegated")
}

class ConfigurableNamespacedAnimeHttpSource(
    delegate: AnimeHttpSource,
    namespacedId: Long,
) : NamespacedAnimeHttpSource(delegate, namespacedId), ConfigurableAnimeSource {
    private val configurable: ConfigurableAnimeSource = delegate as ConfigurableAnimeSource

    override fun getSourcePreferences(): SharedPreferences = configurable.getSourcePreferences()

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        configurable.setupPreferenceScreen(screen)
    }
}

open class NamespacedAnimeCatalogueSource(
    val delegate: AnimeCatalogueSource,
    private val namespacedId: Long,
) : AnimeCatalogueSource {
    override val id: Long get() = namespacedId
    override val name: String get() = delegate.name
    override val lang: String get() = delegate.lang
    override val supportsLatest: Boolean get() = delegate.supportsLatest
    override fun toString(): String = delegate.toString()
    override fun getFilterList(): AnimeFilterList = delegate.getFilterList()
    override suspend fun getPopularAnime(page: Int): AnimesPage = delegate.getPopularAnime(page)
    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
        delegate.getSearchAnime(page, query, filters)
    override suspend fun getLatestUpdates(page: Int): AnimesPage = delegate.getLatestUpdates(page)
    override suspend fun getAnimeDetails(anime: SAnime): SAnime = delegate.getAnimeDetails(anime)
    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = delegate.getEpisodeList(anime)
    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = delegate.getSeasonList(anime)
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> = delegate.getHosterList(episode)
    override suspend fun getVideoList(hoster: Hoster): List<Video> = delegate.getVideoList(hoster)
    override suspend fun getVideoList(episode: SEpisode): List<Video> = delegate.getVideoList(episode)
    override fun fetchPopularAnime(page: Int): Observable<AnimesPage> = delegate.fetchPopularAnime(page)
    override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> =
        delegate.fetchSearchAnime(page, query, filters)
    override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> = delegate.fetchLatestUpdates(page)
    override fun fetchAnimeDetails(anime: SAnime): Observable<SAnime> = delegate.fetchAnimeDetails(anime)
    override fun fetchEpisodeList(anime: SAnime): Observable<List<SEpisode>> = delegate.fetchEpisodeList(anime)
    override fun fetchVideoList(episode: SEpisode): Observable<List<Video>> = delegate.fetchVideoList(episode)
}

class ConfigurableNamespacedAnimeCatalogueSource(
    delegate: AnimeCatalogueSource,
    namespacedId: Long,
) : NamespacedAnimeCatalogueSource(delegate, namespacedId), ConfigurableAnimeSource {
    private val configurable: ConfigurableAnimeSource = delegate as ConfigurableAnimeSource
    override fun getSourcePreferences(): SharedPreferences = configurable.getSourcePreferences()
    override fun setupPreferenceScreen(screen: PreferenceScreen) = configurable.setupPreferenceScreen(screen)
}

open class NamespacedAnimeSource(
    val delegate: AnimeSource,
    private val namespacedId: Long,
) : AnimeSource {
    override val id: Long get() = namespacedId
    override val name: String get() = delegate.name
    override val lang: String get() = delegate.lang
    override val supportsLatest: Boolean get() = delegate.supportsLatest
    override fun toString(): String = delegate.toString()
    override suspend fun getAnimeDetails(anime: SAnime): SAnime = delegate.getAnimeDetails(anime)
    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = delegate.getEpisodeList(anime)
    override suspend fun getSeasonList(anime: SAnime): List<SAnime> = delegate.getSeasonList(anime)
    override suspend fun getHosterList(episode: SEpisode): List<Hoster> = delegate.getHosterList(episode)
    override suspend fun getVideoList(hoster: Hoster): List<Video> = delegate.getVideoList(hoster)
    override suspend fun getVideoList(episode: SEpisode): List<Video> = delegate.getVideoList(episode)
    override fun fetchAnimeDetails(anime: SAnime): Observable<SAnime> = delegate.fetchAnimeDetails(anime)
    override fun fetchEpisodeList(anime: SAnime): Observable<List<SEpisode>> = delegate.fetchEpisodeList(anime)
    override fun fetchVideoList(episode: SEpisode): Observable<List<Video>> = delegate.fetchVideoList(episode)
}

class ConfigurableNamespacedAnimeSource(
    delegate: AnimeSource,
    namespacedId: Long,
) : NamespacedAnimeSource(delegate, namespacedId), ConfigurableAnimeSource {
    private val configurable: ConfigurableAnimeSource = delegate as ConfigurableAnimeSource
    override fun getSourcePreferences(): SharedPreferences = configurable.getSourcePreferences()
    override fun setupPreferenceScreen(screen: PreferenceScreen) = configurable.setupPreferenceScreen(screen)
}

/**
 * Ensures every [AnimeSource] carries [AnimeHttpSource.ANIME_ID_FLAG] (bit 63 = 1)
 * even when an extension overrides `getId()` with a hardcoded positive Long.
 */
fun wrapAnimeSourceIfNeeded(source: Source): Source {
    if (source !is AnimeSource) return source
    val rawId = runCatching { source.id }.getOrDefault(0L)
    if (rawId < 0L) return source
    val namespacedId = AnimeHttpSource.toAnimeSourceId(rawId)
    return when {
        source is AnimeHttpSource && source is ConfigurableAnimeSource ->
            ConfigurableNamespacedAnimeHttpSource(source, namespacedId)
        source is AnimeHttpSource ->
            NamespacedAnimeHttpSource(source, namespacedId)
        source is AnimeCatalogueSource && source is ConfigurableAnimeSource ->
            ConfigurableNamespacedAnimeCatalogueSource(source, namespacedId)
        source is AnimeCatalogueSource ->
            NamespacedAnimeCatalogueSource(source, namespacedId)
        source is ConfigurableAnimeSource ->
            ConfigurableNamespacedAnimeSource(source, namespacedId)
        else ->
            NamespacedAnimeSource(source, namespacedId)
    }
}
