package eu.kanade.tachiyomi.torrentutils.model

/**
 * Exception matching Aniyomi's `torrentutils` API contract, thrown when a torrent file
 * is missing, unreachable (404/410), or cannot be parsed as valid bencode metadata.
 */
class DeadTorrentException : Exception {
    constructor() : super("Dead or unreachable torrent")
    constructor(message: String?) : super(message)
    constructor(message: String?, cause: Throwable?) : super(message, cause)
}
