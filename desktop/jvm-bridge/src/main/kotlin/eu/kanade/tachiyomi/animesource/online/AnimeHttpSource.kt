package eu.kanade.tachiyomi.animesource.online

import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.asJsoup
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import rx.Observable
import uy.kohesive.injekt.InjektRegistry
import java.net.URI
import java.security.MessageDigest

abstract class AnimeHttpSource : AnimeCatalogueSource {
    protected val network: NetworkHelper by lazy { InjektRegistry.get(NetworkHelper::class.java) }

    abstract val baseUrl: String
    open val versionId: Int = 1

    override val id: Long by lazy { generateId(name, lang, versionId) }

    open val headers: Headers by lazy { headersBuilder().build() }
    open val client: OkHttpClient get() = network.client

    protected fun joinBaseUrl(rel: String): String {
        val trimmed = rel.trim()
        if (trimmed.isEmpty()) return baseUrl
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        val base = baseUrl.trimEnd('/')
        return if (trimmed.startsWith("/")) "$base$trimmed" else "$base/$trimmed"
    }

    protected fun generateId(name: String, lang: String, versionId: Int): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xffL shl (8 * (7 - it)) }.reduce(Long::or) and Long.MAX_VALUE
    }

    protected open fun headersBuilder(): Headers.Builder =
        Headers.Builder().add("User-Agent", network.defaultUserAgentProvider())

    override fun toString(): String = "$name (${lang.uppercase()})"

    override fun fetchPopularAnime(page: Int): Observable<AnimesPage> =
        Observable.fromCallable {
            client.newCall(popularAnimeRequest(page)).execute().use { popularAnimeParse(it) }
        }

    protected abstract fun popularAnimeRequest(page: Int): Request
    protected abstract fun popularAnimeParse(response: Response): AnimesPage

    override fun fetchSearchAnime(page: Int, query: String, filters: AnimeFilterList): Observable<AnimesPage> =
        Observable.fromCallable {
            client.newCall(searchAnimeRequest(page, query, filters)).execute().use { searchAnimeParse(it) }
        }

    protected abstract fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request
    protected abstract fun searchAnimeParse(response: Response): AnimesPage

    override fun fetchLatestUpdates(page: Int): Observable<AnimesPage> =
        Observable.fromCallable {
            client.newCall(latestUpdatesRequest(page)).execute().use { latestUpdatesParse(it) }
        }

    protected abstract fun latestUpdatesRequest(page: Int): Request
    protected abstract fun latestUpdatesParse(response: Response): AnimesPage

    override suspend fun getAnimeDetails(anime: SAnime): SAnime =
        client.newCall(animeDetailsRequest(anime)).awaitSuccess().use {
            animeDetailsParse(it).apply { initialized = true }
        }

    @Deprecated("Use suspend getAnimeDetails")
    override fun fetchAnimeDetails(anime: SAnime): Observable<SAnime> =
        Observable.fromCallable {
            client.newCall(animeDetailsRequest(anime)).execute().use {
                animeDetailsParse(it).apply { initialized = true }
            }
        }

    protected open fun animeDetailsRequest(anime: SAnime): Request = GET(joinBaseUrl(anime.url), headers)
    protected abstract fun animeDetailsParse(response: Response): SAnime

    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> =
        client.newCall(episodeListRequest(anime)).awaitSuccess().use { episodeListParse(it) }

    @Deprecated("Use suspend getEpisodeList")
    override fun fetchEpisodeList(anime: SAnime): Observable<List<SEpisode>> =
        Observable.fromCallable {
            client.newCall(episodeListRequest(anime)).execute().use { episodeListParse(it) }
        }

    protected open fun episodeListRequest(anime: SAnime): Request = GET(joinBaseUrl(anime.url), headers)
    protected abstract fun episodeListParse(response: Response): List<SEpisode>

    override suspend fun getSeasonList(anime: SAnime): List<SAnime> =
        client.newCall(seasonListRequest(anime)).awaitSuccess().use { seasonListParse(it) }

    protected open fun seasonListRequest(anime: SAnime): Request = GET(joinBaseUrl(anime.url), headers)
    protected open fun seasonListParse(response: Response): List<SAnime> = emptyList()

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> =
        client.newCall(hosterListRequest(episode)).awaitSuccess().use { hosterListParse(it) }

    protected open fun hosterListRequest(episode: SEpisode): Request = GET(joinBaseUrl(episode.url), headers)
    protected open fun hosterListParse(response: Response): List<Hoster> =
        throw IllegalStateException("Not used")

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        val url = joinBaseUrl(hoster.hosterUrl)
        val req = runCatching { videoListRequest(hoster) }.getOrElse { GET(url, headers) }
        return client.newCall(req).awaitSuccess().use { response ->
            runCatching { videoListParse(response, hoster) }
                .getOrElse { videoListParse(response) }
        }
    }

    protected open fun videoListRequest(hoster: Hoster): Request = GET(joinBaseUrl(hoster.hosterUrl), headers)
    protected open fun videoListParse(response: Response, hoster: Hoster): List<Video> = videoListParse(response)

    open suspend fun resolveVideo(video: Video): Video? = video
    open suspend fun getVideoUrl(video: Video): String? = video.videoUrl ?: video.url

    override suspend fun getVideoList(episode: SEpisode): List<Video> =
        client.newCall(videoListRequest(episode)).awaitSuccess().use { videoListParse(it) }

    @Deprecated("Use suspend getVideoList")
    override fun fetchVideoList(episode: SEpisode): Observable<List<Video>> =
        Observable.fromCallable {
            client.newCall(videoListRequest(episode)).execute().use { videoListParse(it) }
        }

    protected open fun videoListRequest(episode: SEpisode): Request = GET(joinBaseUrl(episode.url), headers)
    protected open fun videoListParse(response: Response): List<Video> = emptyList()

    open fun getAnimeUrl(anime: SAnime): String = joinBaseUrl(anime.url)
    open fun getEpisodeUrl(episode: SEpisode): String = joinBaseUrl(episode.url)
    open fun createHttpServer(): eu.kanade.tachiyomi.animesource.model.HttpServer? = null

    open fun List<Video>.sort(): List<Video> = this

    fun SAnime.setUrlWithoutDomain(url: String) { this.url = getUrlWithoutDomain(url) }
    fun SEpisode.setUrlWithoutDomain(url: String) { this.url = getUrlWithoutDomain(url) }

    private fun getUrlWithoutDomain(orig: String): String {
        return try {
            val uri = URI(orig.replace(" ", "%20"))
            var out = uri.rawPath ?: orig
            if (uri.rawQuery != null) out += "?${uri.rawQuery}"
            if (uri.rawFragment != null) out += "#${uri.rawFragment}"
            if (out.isNotEmpty() && !out.startsWith("/") && !out.startsWith("?") && !out.startsWith("#") && !out.startsWith("http")) {
                out = "/$out"
            }
            out
        } catch (_: Exception) {
            if (orig.isNotEmpty() && !orig.startsWith("/") && !orig.startsWith("?") && !orig.startsWith("#") && !orig.startsWith("http")) "/$orig" else orig
        }
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList()
}

abstract class ParsedAnimeHttpSource : AnimeHttpSource() {
    override fun popularAnimeParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select(popularAnimeSelector()).map { popularAnimeFromElement(it) }
        val hasNextPage = popularAnimeNextPageSelector()?.let { document.select(it).first() != null } ?: false
        return AnimesPage(animes, hasNextPage)
    }

    protected abstract fun popularAnimeSelector(): String
    protected abstract fun popularAnimeFromElement(element: Element): SAnime
    protected abstract fun popularAnimeNextPageSelector(): String?

    override fun searchAnimeParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select(searchAnimeSelector()).map { searchAnimeFromElement(it) }
        val hasNextPage = searchAnimeNextPageSelector()?.let { document.select(it).first() != null } ?: false
        return AnimesPage(animes, hasNextPage)
    }

    protected abstract fun searchAnimeSelector(): String
    protected abstract fun searchAnimeFromElement(element: Element): SAnime
    protected abstract fun searchAnimeNextPageSelector(): String?

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val animes = document.select(latestUpdatesSelector()).map { latestUpdatesFromElement(it) }
        val hasNextPage = latestUpdatesNextPageSelector()?.let { document.select(it).first() != null } ?: false
        return AnimesPage(animes, hasNextPage)
    }

    protected abstract fun latestUpdatesSelector(): String
    protected abstract fun latestUpdatesFromElement(element: Element): SAnime
    protected abstract fun latestUpdatesNextPageSelector(): String?

    override fun animeDetailsParse(response: Response): SAnime = animeDetailsParse(response.asJsoup())
    protected abstract fun animeDetailsParse(document: Document): SAnime

    override fun episodeListParse(response: Response): List<SEpisode> =
        response.asJsoup().select(episodeListSelector()).map { episodeFromElement(it) }

    protected abstract fun episodeListSelector(): String
    protected abstract fun episodeFromElement(element: Element): SEpisode

    override fun videoListParse(response: Response): List<Video> =
        response.asJsoup().select(videoListSelector()).map { videoFromElement(it) }

    protected open fun videoListSelector(): String = throw NotImplementedError("videoListSelector")
    protected open fun videoFromElement(element: Element): Video = throw NotImplementedError("videoFromElement")
}
