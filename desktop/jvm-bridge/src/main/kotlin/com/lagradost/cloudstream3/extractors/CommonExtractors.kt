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

open class FilemoonV2 : FileMoon()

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

open class Voe : ExtractorApi() {
    override val name: String = "Voe"
    override val mainUrl: String = "https://voe.sx"
    override val requiresReferer: Boolean = false
}

open class EmturbovidExtractor : ExtractorApi() {
    override val name: String = "Emturbovid"
    override val mainUrl: String = "https://emturbovid.com"
    override val requiresReferer: Boolean = true
}

open class DoodLaExtractor : ExtractorApi() {
    override val name: String = "DoodStream"
    override val mainUrl: String = "https://dood.la"
    override val requiresReferer: Boolean = true
}

open class DoodStream : DoodLaExtractor()

open class MixDrop : ExtractorApi() {
    override val name: String = "MixDrop"
    override val mainUrl: String = "https://mixdrop.co"
    override val requiresReferer: Boolean = true
}

open class StreamTape : ExtractorApi() {
    override val name: String = "StreamTape"
    override val mainUrl: String = "https://streamtape.com"
    override val requiresReferer: Boolean = true
}

open class Upstream : ExtractorApi() {
    override val name: String = "Upstream"
    override val mainUrl: String = "https://upstream.to"
    override val requiresReferer: Boolean = true
}

open class Mp4Upload : ExtractorApi() {
    override val name: String = "Mp4Upload"
    override val mainUrl: String = "https://www.mp4upload.com"
    override val requiresReferer: Boolean = true
}

open class Gofile : ExtractorApi() {
    override val name: String = "Gofile"
    override val mainUrl: String = "https://gofile.io"
    override val requiresReferer: Boolean = false
}

open class Sendvid : ExtractorApi() {
    override val name: String = "Sendvid"
    override val mainUrl: String = "https://sendvid.com"
    override val requiresReferer: Boolean = true
}

open class Uqload : ExtractorApi() {
    override val name: String = "Uqload"
    override val mainUrl: String = "https://uqload.to"
    override val requiresReferer: Boolean = true
}

open class Filelions : ExtractorApi() {
    override val name: String = "Filelions"
    override val mainUrl: String = "https://filelions.to"
    override val requiresReferer: Boolean = true
}

open class LuluStream : ExtractorApi() {
    override val name: String = "LuluStream"
    override val mainUrl: String = "https://lulustream.com"
    override val requiresReferer: Boolean = true
}

open class Wishonly : StreamWishExtractor() {
    override val name: String = "Wishonly"
    override val mainUrl: String = "https://wishonly.site"
}

open class Streamhg : StreamWishExtractor() {
    override val name: String = "Streamhg"
    override val mainUrl: String = "https://streamhg.com"
}

open class HGLink : StreamWishExtractor() {
    override val name: String = "HGLink"
    override val mainUrl: String = "https://hglink.to"
}

open class EarnVids : ExtractorApi() {
    override val name: String = "EarnVids"
    override val mainUrl: String = "https://earnvids.com"
    override val requiresReferer: Boolean = true
}

open class VixCloud : ExtractorApi() {
    override val name: String = "VixCloud"
    override val mainUrl: String = "https://vixcloud.co"
    override val requiresReferer: Boolean = true
}
