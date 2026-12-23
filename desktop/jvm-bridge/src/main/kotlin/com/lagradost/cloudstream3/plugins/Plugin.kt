package com.lagradost.cloudstream3.plugins

import android.content.Context
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class CloudstreamPlugin

abstract class Plugin {
    var openSettings: ((Context) -> Unit)? = null
    open fun load(context: Context) {}
    fun registerMainAPI(api: MainAPI) {
        APIHolder.registerProvider(api)
    }
}
