package com.lagradost.cloudstream3.plugins

import android.content.Context
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.utils.ExtractorApi

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class CloudstreamPlugin

abstract class Plugin {
    var openSettings: ((Context) -> Unit)? = null
    open fun load(context: Context) {}
    fun registerMainAPI(api: MainAPI) {
        APIHolder.registerProvider(api)
    }
    fun registerExtractorAPI(api: ExtractorApi) {
        APIHolder.registerExtractor(api)
    }

    companion object {
        // Compose stability field referenced by plugins compiled with newer CloudStream APIs.
        @JvmField
        val `$stable`: Int = 0
    }
}

abstract class BasePlugin : Plugin() {
    open fun load() {}
    override fun load(context: Context) {
        load()
    }
}
