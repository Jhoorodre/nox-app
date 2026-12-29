package com.lagradost.cloudstream3.extractors

import com.lagradost.cloudstream3.utils.ExtractorApi

/**
 * Clean-room base extractor ABI stubs referenced by third-party CloudStream 3 plugins.
 */
open class VidStack : ExtractorApi() {
    override val name: String = "VidStack"
    override val mainUrl: String = "https://vidstack.io"
    override val requiresReferer: Boolean = true
}

open class Vidmoly : ExtractorApi() {
    override val name: String = "Vidmoly"
    override val mainUrl: String = "https://vidmoly.to"
    override val requiresReferer: Boolean = true
}

open class FileMoon : ExtractorApi() {
    override val name: String = "FileMoon"
    override val mainUrl: String = "https://filemoon.sx"
    override val requiresReferer: Boolean = true
}

open class StreamWishExtractor : ExtractorApi() {
    override val name: String = "StreamWish"
    override val mainUrl: String = "https://streamwish.to"
    override val requiresReferer: Boolean = true
}

open class VidHidePro : ExtractorApi() {
    override val name: String = "VidHidePro"
    override val mainUrl: String = "https://vidhidepro.com"
    override val requiresReferer: Boolean = true
}

open class StreamSB : ExtractorApi() {
    override val name: String = "StreamSB"
    override val mainUrl: String = "https://streamsb.net"
    override val requiresReferer: Boolean = true
}

open class Filesim : ExtractorApi() {
    override val name: String = "Filesim"
    override val mainUrl: String = "https://files.im"
    override val requiresReferer: Boolean = true
}

open class PixelDrain : ExtractorApi() {
    override val name: String = "PixelDrain"
    override val mainUrl: String = "https://pixeldrain.com"
    override val requiresReferer: Boolean = false
}

open class ByseSX : ExtractorApi() {
    override val name: String = "ByseSX"
    override val mainUrl: String = "https://bysesx.com"
    override val requiresReferer: Boolean = true
}

open class Krakenfiles : ExtractorApi() {
    override val name: String = "Krakenfiles"
    override val mainUrl: String = "https://krakenfiles.com"
    override val requiresReferer: Boolean = false
}

open class VidhideExtractor : ExtractorApi() {
    override val name: String = "Vidhide"
    override val mainUrl: String = "https://vidhidevip.com"
    override val requiresReferer: Boolean = true
}
