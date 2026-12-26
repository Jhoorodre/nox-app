package eu.kanade.tachiyomi.torrentutils.model

/**
 * File entry inside a parsed `.torrent` metadata dictionary, matching Aniyomi's `torrentutils` API.
 */
data class TorrentFile(
    val path: String,
    val indexFile: Int,
    val size: Long,
)
