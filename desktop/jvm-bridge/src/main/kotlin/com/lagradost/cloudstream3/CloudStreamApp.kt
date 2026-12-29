package com.lagradost.cloudstream3

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Clean-room CloudStreamApp binary ABI shim for external CloudStream 3 plugins.
 * Stores key/value entries in memory only without reading host app private storage.
 */
open class CloudStreamApp {
    companion object {
        @JvmField
        val `$stable`: Int = 0

        private var appContext: Context? = null
        private val store = ConcurrentHashMap<String, Any>()

        fun getContext(): Context? = appContext

        @JvmStatic
        fun setContext(ctx: Context?) {
            appContext = ctx
        }

        fun setKey(path: String, value: Any?) {
            if (value == null) {
                store.remove(path)
            } else {
                store[path] = value
            }
        }

        fun removeKey(path: String) {
            store.remove(path)
        }

        @Suppress("UNCHECKED_CAST")
        fun <T> getKey(path: String): T? = store[path] as? T
    }
}
