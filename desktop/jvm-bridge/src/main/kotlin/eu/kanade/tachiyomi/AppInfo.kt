package eu.kanade.tachiyomi

object AppInfo {
    fun getVersionCode(): Int = 29

    fun getVersionName(): String = "0.4.0"

    fun getSupportedImageMimeTypes(): List<String> = listOf(
        "image/jpeg",
        "image/png",
        "image/gif",
        "image/webp",
        "image/avif",
        "image/jxl",
    )
}
