package eu.kanade.tachiyomi.source

import androidx.preference.PreferenceScreen
import android.content.SharedPreferences
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import rx.Observable
import rx.Single
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

interface Source {
    val id: Long
    val name: String
    val lang: String get() = ""
    val supportsLatest: Boolean get() = false

    suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage
    suspend fun getMangaDetails(manga: SManga): SManga = getMangaUpdate(manga, emptyList(), true, false).manga
    suspend fun getChapterList(manga: SManga): List<SChapter> = getMangaUpdate(manga, emptyList(), false, true).chapters
    suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate
    suspend fun getPageList(chapter: SChapter): List<Page>
}

interface CatalogueSource : Source {
    override val lang: String
    override val supportsLatest: Boolean

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
        fetchSearchManga(page, query, filters).awaitSingle()

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = coroutineScope {
        val d = if (fetchDetails) async { fetchMangaDetails(manga).awaitSingle() } else null
        val c = if (fetchChapters) async { fetchChapterList(manga).awaitSingle() } else null
        SMangaUpdate(d?.await() ?: manga, c?.await() ?: chapters)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = fetchPageList(chapter).awaitSingle()

    suspend fun getPopularManga(page: Int): MangasPage = fetchPopularManga(page).awaitSingle()
    suspend fun getLatestUpdates(page: Int): MangasPage = fetchLatestUpdates(page).awaitSingle()

    fun fetchPopularManga(page: Int): Observable<MangasPage>
    fun fetchSearchManga(page: Int, query: String, filters: FilterList): Observable<MangasPage>
    fun fetchLatestUpdates(page: Int): Observable<MangasPage>
    fun fetchMangaDetails(manga: SManga): Observable<SManga>
    fun fetchChapterList(manga: SManga): Observable<List<SChapter>>
    fun fetchPageList(chapter: SChapter): Observable<List<Page>>
    fun getFilterList(): FilterList = FilterList()
}

interface SourceFactory {
    fun createSources(): List<Source>
}

interface ConfigurableSource : Source {
    fun setupPreferenceScreen(screen: PreferenceScreen)
}

interface UnmeteredSource : Source

suspend fun <T> Observable<T>.awaitSingle(): T = suspendCancellableCoroutine { cont ->
    val sub = take(1).single().subscribe(
        { value -> if (cont.isActive) cont.resume(value) },
        { err -> if (cont.isActive) cont.resumeWithException(err) },
    )
    cont.invokeOnCancellation { sub.unsubscribe() }
}

suspend fun <T> Single<T>.await(): T = suspendCancellableCoroutine { cont ->
    val sub = subscribe(
        { value -> if (cont.isActive) cont.resume(value) },
        { err -> if (cont.isActive) cont.resumeWithException(err) },
    )
    cont.invokeOnCancellation { sub.unsubscribe() }
}

fun ConfigurableSource.getSourcePreferences(): SharedPreferences =
    android.preference.PreferenceManager.getSharedPreferences(
        uy.kohesive.injekt.InjektRegistry.get(android.app.Application::class.java),
        "source_$id",
    )
