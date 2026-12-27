@file:JvmName("ExtractorApiKt")
package com.lagradost.cloudstream3.utils

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.SubtitleFile

suspend fun newExtractorLink(
    source: String,
    name: String,
    url: String,
    type: ExtractorLinkType = ExtractorLinkType.VIDEO,
    initializer: suspend ExtractorLink.() -> Unit = {},
): ExtractorLink {
    val link = ExtractorLink(
        source = source,
        name = name,
        url = url,
        type = type,
    )
    link.initializer()
    return link
}

suspend fun loadExtractor(
    url: String,
    subtitleCallback: (SubtitleFile) -> Unit,
    callback: (ExtractorLink) -> Unit,
): Boolean = loadExtractor(url, null, subtitleCallback, callback)

suspend fun loadExtractor(
    url: String,
    referer: String? = null,
    subtitleCallback: (SubtitleFile) -> Unit,
    callback: (ExtractorLink) -> Unit,
): Boolean {
    val cleanUrl = url.trim()
    val matchers = APIHolder.allExtractors.asReversed().filter { ext ->
        ext.mainUrl.isNotBlank() && cleanUrl.contains(
            ext.mainUrl.removePrefix("https://").removePrefix("http://").trimEnd('/'),
            ignoreCase = true,
        )
    }
    var emitted = false
    for (match in matchers) {
        val ok = runCatching {
            var localEmitted = false
            match.getUrl(cleanUrl, referer, subtitleCallback) { link ->
                localEmitted = true
                callback(link)
            }
            if (!localEmitted) {
                match.getUrl(cleanUrl, referer).orEmpty().forEach { link ->
                    localEmitted = true
                    callback(link)
                }
            }
            localEmitted
        }.getOrDefault(false)
        if (ok) {
            emitted = true
            break
        }
    }
    if (!emitted) {
        val lower = cleanUrl.lowercase()
        val isHls = lower.contains(".m3u8")
        val isDirect = isHls || lower.contains(".mp4") || lower.contains(".mkv") || lower.contains(".webm")
        if (isDirect && (lower.startsWith("https://") || lower.startsWith("http://"))) {
            callback(
                ExtractorLink(
                    source = "Direct",
                    name = if (isHls) "HLS Stream" else "Direct Video",
                    url = cleanUrl,
                    referer = referer ?: "",
                    type = if (isHls) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO,
                ),
            )
            emitted = true
        }
    }
    return emitted
}
