package com.lagradost.cloudstream3

import android.content.Context

/**
 * Clean-room CloudStream 3 runtime contract shim (Issue #92) for Project Nox Desktop.
 * Implements minimal compatible API surface without copying GPL-3.0 implementation code.
 */
enum class TvType {
    Movie, Anime, TvSeries, Cartoon, AnimeMovie, OVA, AsianDrama, Documentary, Others
}

class ErrorLoadingException(message: String? = null) : RuntimeException(message)

interface SearchResponse {
    val name: String
    val url: String
    val apiName: String
    val type: TvType?
    val posterUrl: String?
}

data class BasicSearchResponse(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override val type: TvType? = TvType.Anime,
    override val posterUrl: String? = null,
) : SearchResponse

data class Episode(
    var data: String,
    var name: String? = null,
    var season: Int? = null,
    var episode: Int? = null,
    var posterUrl: String? = null,
    var description: String? = null,
)

interface LoadResponse {
    val name: String
    val url: String
    val apiName: String
    val type: TvType
    val posterUrl: String?
    val plot: String?
}

data class TvSeriesLoadResponse(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override val type: TvType = TvType.Anime,
    val episodes: List<Episode> = emptyList(),
    override val posterUrl: String? = null,
    override val plot: String? = null,
) : LoadResponse

data class MovieLoadResponse(
    override val name: String,
    override val url: String,
    override val apiName: String,
    override val type: TvType = TvType.Movie,
    val dataUrl: String,
    override val posterUrl: String? = null,
    override val plot: String? = null,
) : LoadResponse

data class SubtitleFile(
    val lang: String,
    val url: String,
)

data class ExtractorLink(
    val source: String,
    val name: String,
    val url: String,
    val referer: String = "",
    val quality: Int = 0,
    val isM3u8: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
)

abstract class MainAPI {
    open var mainUrl: String = ""
    open var name: String = ""
    open var lang: String = "pt-br"
    open var hasMainPage: Boolean = false
    open var supportedTypes: Set<TvType> = setOf(TvType.Anime)

    open suspend fun search(query: String): List<SearchResponse> = emptyList()

    open suspend fun load(url: String): LoadResponse? = null

    open suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean = false
}

object APIHolder {
    val allProviders: MutableList<MainAPI> = mutableListOf()
    fun registerProvider(api: MainAPI) {
        allProviders.removeAll { it.name == api.name && it.lang == api.lang }
        allProviders.add(api)
    }
}
