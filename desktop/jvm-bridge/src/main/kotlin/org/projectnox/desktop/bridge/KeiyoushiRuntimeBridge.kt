package org.projectnox.desktop.bridge

import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.Job
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Native embedded Keiyoushi Runtime v1 host (Apache-2.0 contract compatible with
 * https://github.com/keiyoushi/runtime commit fb99f1a20c929420fafa512671674a277cbd3c72).
 *
 * Publishes `keiyoushi.runtime.v1` in System properties so extensions that depend on
 * Keiyoushi Runtime (e.g. Sakura Mangás, webviewpatch consumers) resolve and bind
 * seamlessly without requiring any external APK or manual repository setup.
 *
 * Coexistence rule: follows the official `current >= versionCode` guard — if a newer
 * runtime is already registered in this JVM process, it is never overwritten.
 */
object KeiyoushiRuntimeBridge {
    private const val REG_KEY = "keiyoushi.runtime.v1"
    private const val STATE_KEY = "keiyoushi.runtime.state"
    const val VERSION_CODE = 1000
    const val VERSION_NAME = "1.0.0-embedded-nox"
    const val UPSTREAM_COMMIT = "fb99f1a20c929420fafa512671674a277cbd3c72"

    /**
     * Implements both `WebViewPatches` (api 1: `apply`) and `WebViewPatchesV2` (api 2: `applyAll`)
     * method signatures via reflection compatibility as dispatched by `RuntimeModule.bind()`.
     * On Desktop (OkHttp / WebKitGTK / WebView2), Android WebView's `X-Requested-With` header
     * is never sent, so `"requested-with"` is natively satisfied and reported as `"applied"`.
     */
    object WebViewPatchEntry {
        const val CATALOG_VERSION_REQUESTED_WITH = 1

        @Throws(Exception::class)
        suspend fun apply(id: String, context: Context, runJob: Job?): String {
            return when (id) {
                "requested-with" -> "applied"
                else -> "unknown"
            }
        }

        // Non-suspend overload safe for extensions compiled against Java/reflective dispatch
        @Throws(Exception::class)
        fun apply(id: String, context: Context): String = when (id) {
            "requested-with" -> "applied"
            else -> "unknown"
        }

        @Throws(Exception::class)
        suspend fun applyAll(request: Bundle, context: Context, runJob: Job?): Bundle {
            val result = Bundle()
            result.putInt("schema", 1)
            for (id in request.keySet()) {
                if (id == "schema") continue
                val reqEntry = request.getBundle(id)
                val minVer = reqEntry?.getInt("minVersion", 1) ?: 1
                val out = Bundle()
                if (id == "requested-with") {
                    if (CATALOG_VERSION_REQUESTED_WITH >= minVer) {
                        out.putString("state", "applied")
                        out.putInt("version", CATALOG_VERSION_REQUESTED_WITH)
                    } else {
                        out.putString("state", "outdated")
                        out.putInt("version", CATALOG_VERSION_REQUESTED_WITH)
                    }
                } else {
                    out.putString("state", "unknown")
                    out.putInt("version", 0)
                    out.putString("detail", "desktop-embedded-runtime")
                }
                result.putBundle(id, out)
            }
            return result
        }
    }

    @JvmStatic
    fun register(): Boolean {
        val props = System.getProperties()
        synchronized(props) {
            props.getOrPut(STATE_KEY) { ConcurrentHashMap<String, Any>() }
            val current = props[REG_KEY] as? Map<*, *>
            val currentCode = current?.get("versionCode") as? Int
            if (currentCode != null && currentCode >= VERSION_CODE) {
                return false
            }
            val reg = mapOf<String, Any>(
                "versionCode" to VERSION_CODE,
                "versionName" to VERSION_NAME,
                "apis" to mapOf("webviewpatch" to 2),
                "minApis" to mapOf("webviewpatch" to 1),
                "entries" to mapOf("webviewpatch" to WebViewPatchEntry),
            )
            props[REG_KEY] = Collections.unmodifiableMap(reg)
            return true
        }
    }

    @JvmStatic
    fun statusMap(): Map<String, Any> {
        val current = System.getProperties()[REG_KEY] as? Map<*, *>
        return mapOf(
            "installed" to (current != null),
            "embedded" to true,
            "versionCode" to (current?.get("versionCode") ?: VERSION_CODE),
            "versionName" to (current?.get("versionName") ?: VERSION_NAME),
            "upstreamCommit" to UPSTREAM_COMMIT,
            "license" to "Apache-2.0",
            "modules" to mapOf(
                "webviewpatch" to mapOf(
                    "api" to 2,
                    "minApi" to 1,
                    "patches" to listOf("requested-with"),
                    "state" to "applied",
                ),
            ),
        )
    }
}
