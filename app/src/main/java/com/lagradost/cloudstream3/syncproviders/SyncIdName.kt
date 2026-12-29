package com.lagradost.cloudstream3.syncproviders

enum class SyncIdName {
    MyAnimeList,
    AniList,
    Simkl,
    Trakt,
    Imdb,
    Tmdb,
    Kitsu,
    LocalList,
    ;
    companion object {
        @JvmField
        val Anilist: SyncIdName = AniList
    }
}
