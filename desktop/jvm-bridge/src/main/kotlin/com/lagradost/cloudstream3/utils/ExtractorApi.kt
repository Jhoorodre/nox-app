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
    val match = APIHolder.allExtractors.firstOrNull { ext ->
        ext.mainUrl.isNotBlank() && url.contains(
            ext.mainUrl.removePrefix("https://").removePrefix("http://").trimEnd('/'),
            ignoreCase = true,
        )
    } ?: return false
    var emitted = false
    match.getUrl(url, referer, subtitleCallback) { link ->
        emitted = true
        callback(link)
    }
    if (!emitted) {
        match.getUrl(url, referer).orEmpty().forEach { link ->
            emitted = true
            callback(link)
        }
    }
    return emitted
}
