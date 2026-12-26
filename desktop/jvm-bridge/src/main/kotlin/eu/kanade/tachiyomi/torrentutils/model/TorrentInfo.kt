package eu.kanade.tachiyomi.torrentutils.model

/**
 * Parsed `.torrent` metadata summary matching Aniyomi's `torrentutils` API.
 */
data class TorrentInfo(
    val title: String = "",
    val about: String = "",
    val hash: String = "",
    val trackers: List<String> = emptyList(),
    val files: List<TorrentFile> = emptyList(),
)
