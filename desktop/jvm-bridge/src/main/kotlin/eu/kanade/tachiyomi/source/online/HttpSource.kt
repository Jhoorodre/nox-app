package eu.kanade.tachiyomi.source.online

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.asObservableSuccess
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import rx.Observable
import uy.kohesive.injekt.InjektRegistry
import java.security.MessageDigest

abstract class HttpSource : CatalogueSource {

    protected val network: NetworkHelper by lazy { InjektRegistry.get(NetworkHelper::class.java) }

    abstract val baseUrl: String

    open val versionId: Int = 1

    // Exact Project Nox v0.4.0 MD5 64-bit algorithm (HttpSource.kt:99-101)
    override val id: Long by lazy { generateId(name, lang, versionId) }

    // Kept as Kotlin `by lazy` so `headers$delegate` exists for reflective Keiyoushi 1.6 extensions (e.g. MangaDex)
    val headers: Headers by lazy { headersBuilder().build() }

    open val client: OkHttpClient
        get() = network.client

    protected fun generateId(name: String, lang: String, versionId: Int): Long {
        val key = "${name.lowercase()}/$lang/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return (0..7).map { (bytes[it].toLong() and 0xff) shl (8 * (7 - it)) }.reduce(Long::or) and Long.MAX_VALUE
    }

    protected open fun headersBuilder(): Headers.Builder = Headers.Builder().apply {
        add("User-Agent", network.defaultUserAgentProvider())
    }

    override fun toString(): String = "$name (${lang.uppercase()})"

    override fun fetchPopularManga(page: Int): Observable<MangasPage> =
        client.newCall(popularMangaRequest(page))
            .asObservableSuccess()
            .map { response -> popularMangaParse(response) }

    protected open fun popularMangaRequest(page: Int): Request = throw UnsupportedOperationException("Not implemented")
    protected open fun popularMangaParse(response: Response): MangasPage = throw UnsupportedOperationException("Not implemented")

    override fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage> =
        Observable.defer {
            client.newCall(searchMangaRequest(page, query, filters))
                .asObservableSuccess()
                .map { response -> searchMangaParse(response) }
        }

    protected open fun searchMangaRequest(page: Int, query: String, filters: FilterList): Request =
        throw UnsupportedOperationException("Not implemented")
    protected open fun searchMangaParse(response: Response): MangasPage =
        throw UnsupportedOperationException("Not implemented")

    override fun fetchLatestUpdates(page: Int): Observable<MangasPage> =
        client.newCall(latestUpdatesRequest(page))
            .asObservableSuccess()
            .map { response -> latestUpdatesParse(response) }

    protected open fun latestUpdatesRequest(page: Int): Request = throw UnsupportedOperationException("Not implemented")
    protected open fun latestUpdatesParse(response: Response): MangasPage = throw UnsupportedOperationException("Not implemented")

    override fun fetchMangaDetails(manga: SManga): Observable<SManga> =
        client.newCall(mangaDetailsRequest(manga))
            .asObservableSuccess()
            .map { response -> mangaDetailsParse(response).apply { initialized = true } }

    protected fun joinBaseUrl(rel: String): String {
        val trimmed = rel.trim()
        if (trimmed.isEmpty()) return baseUrl
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        val base = baseUrl.trimEnd('/')
        return if (trimmed.startsWith("/")) "$base$trimmed" else "$base/$trimmed"
    }

    open fun mangaDetailsRequest(manga: SManga): Request = GET(joinBaseUrl(manga.url), headers)
    protected open fun mangaDetailsParse(response: Response): SManga = throw UnsupportedOperationException("Not implemented")

    override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> =
        client.newCall(chapterListRequest(manga))
            .asObservableSuccess()
            .map { response -> chapterListParse(response) }

    open fun chapterListRequest(manga: SManga): Request = GET(joinBaseUrl(manga.url), headers)
    protected open fun chapterListParse(response: Response): List<SChapter> = throw UnsupportedOperationException("Not implemented")

    override fun fetchPageList(chapter: SChapter): Observable<List<Page>> =
        client.newCall(pageListRequest(chapter))
            .asObservableSuccess()
            .map { response -> pageListParse(response) }

    open fun pageListRequest(chapter: SChapter): Request = GET(joinBaseUrl(chapter.url), headers)
    protected open fun pageListParse(response: Response): List<Page> = throw UnsupportedOperationException("Not implemented")

    open suspend fun getImageUrl(page: Page): String = fetchImageUrl(page).let { obs ->
        var result: String? = null
        var error: Throwable? = null
        obs.take(1).toBlocking().subscribe({ result = it }, { error = it })
        error?.let { throw it }
        result ?: ""
    }

    open fun fetchImageUrl(page: Page): Observable<String> =
        client.newCall(imageUrlRequest(page))
            .asObservableSuccess()
            .map { response -> imageUrlParse(response) }

    open fun imageUrlRequest(page: Page): Request = GET(page.url, headers)
    protected open fun imageUrlParse(response: Response): String = throw UnsupportedOperationException("Not implemented")

    open suspend fun getImage(page: Page): Response =
        client.newCall(imageRequest(page)).awaitSuccess()

    open fun fetchImage(page: Page): Observable<Response> =
        client.newCall(imageRequest(page)).asObservableSuccess()

    open fun imageRequest(page: Page): Request {
        val url = page.imageUrl?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("URL da imagem ausente para página ${page.index + 1}")
        return GET(url, headers)
    }

    open fun getMangaUrl(manga: SManga): String = mangaDetailsRequest(manga).url.toString()
    open fun getChapterUrl(chapter: SChapter): String = pageListRequest(chapter).url.toString()

    open fun SManga.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    open fun SChapter.setUrlWithoutDomain(url: String) {
        this.url = getUrlWithoutDomain(url)
    }

    private fun getUrlWithoutDomain(orig: String): String {
        return try {
            val uri = java.net.URI(orig.replace(" ", "%20"))
            var out = uri.path ?: ""
            if (!uri.query.isNullOrEmpty()) out += "?${uri.query}"
            if (!uri.fragment.isNullOrEmpty()) out += "#${uri.fragment}"
            if (out.isNotEmpty() && !out.startsWith("/") && !out.startsWith("?") && !out.startsWith("#") && !out.startsWith("http")) {
                out = "/$out"
            }
            out
        } catch (_: Exception) {
            if (orig.isNotEmpty() && !orig.startsWith("/") && !orig.startsWith("?") && !orig.startsWith("#") && !orig.startsWith("http")) "/$orig" else orig
        }
    }

    open suspend fun fetchRelatedMangaList(manga: SManga): List<SManga> = emptyList()
    open fun relatedMangaListRequest(manga: SManga): Request = throw UnsupportedOperationException()
    open fun relatedMangaListParse(response: Response): List<SManga> = emptyList()

    // Ensure Kotlin subclass bridges resolve getNetwork() cleanly
    @JvmName("getNetworkPublic")
    fun getNetwork(): NetworkHelper = network
}

abstract class ParsedHttpSource : HttpSource() {
    override fun popularMangaParse(response: Response): MangasPage {
        val doc = response.asJsoup()
        val mangas = doc.select(popularMangaSelector()).map { popularMangaFromElement(it) }
        val hasNextPage = popularMangaNextPageSelector()?.let { doc.select(it).first() != null } ?: false
        return MangasPage(mangas, hasNextPage)
    }
    protected abstract fun popularMangaSelector(): String
    protected abstract fun popularMangaFromElement(element: Element): SManga
    protected abstract fun popularMangaNextPageSelector(): String?

    override fun searchMangaParse(response: Response): MangasPage {
        val doc = response.asJsoup()
        val mangas = doc.select(searchMangaSelector()).map { searchMangaFromElement(it) }
        val hasNextPage = searchMangaNextPageSelector()?.let { doc.select(it).first() != null } ?: false
        return MangasPage(mangas, hasNextPage)
    }
    protected abstract fun searchMangaSelector(): String
    protected abstract fun searchMangaFromElement(element: Element): SManga
    protected abstract fun searchMangaNextPageSelector(): String?

    override fun latestUpdatesParse(response: Response): MangasPage {
        val doc = response.asJsoup()
        val mangas = doc.select(latestUpdatesSelector()).map { latestUpdatesFromElement(it) }
        val hasNextPage = latestUpdatesNextPageSelector()?.let { doc.select(it).first() != null } ?: false
        return MangasPage(mangas, hasNextPage)
    }
    protected abstract fun latestUpdatesSelector(): String
    protected abstract fun latestUpdatesFromElement(element: Element): SManga
    protected abstract fun latestUpdatesNextPageSelector(): String?

    override fun mangaDetailsParse(response: Response): SManga = mangaDetailsParse(response.asJsoup())
    protected abstract fun mangaDetailsParse(document: Document): SManga

    override fun chapterListParse(response: Response): List<SChapter> {
        val doc = response.asJsoup()
        return doc.select(chapterListSelector()).map { chapterFromElement(it) }
    }
    protected abstract fun chapterListSelector(): String
    protected abstract fun chapterFromElement(element: Element): SChapter

    override fun pageListParse(response: Response): List<Page> = pageListParse(response.asJsoup())
    protected abstract fun pageListParse(document: Document): List<Page>

    override fun imageUrlParse(response: Response): String = imageUrlParse(response.asJsoup())
    protected abstract fun imageUrlParse(document: Document): String

    private fun Response.asJsoup(): Document = use {
        Jsoup.parse(it.body.string(), it.request.url.toString())
    }
}
