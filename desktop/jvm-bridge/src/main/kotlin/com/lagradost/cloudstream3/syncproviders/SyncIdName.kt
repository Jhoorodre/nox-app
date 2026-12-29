package com.lagradost.cloudstream3.syncproviders

enum class SyncIdName {
    MyAnimeList,
    AniList,
    Simkl,
    Trakt,
    Imdb,
    Tmdb,
    LocalList,
    Kitsu,
    ;

    companion object {
        @JvmField
        val Anilist: SyncIdName = AniList
    }
}
