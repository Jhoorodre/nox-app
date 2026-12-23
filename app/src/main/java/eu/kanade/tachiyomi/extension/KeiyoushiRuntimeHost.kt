package eu.kanade.tachiyomi.extension

import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Embedded transparent Keiyoushi Runtime v1 registration (Apache-2.0 contract compatible with
 * https://github.com/keiyoushi/runtime commit fb99f1a20c929420fafa512671674a277cbd3c72).
 *
 * Ensures extensions depending on Keiyoushi Runtime resolve cleanly inside Project Nox
 * without requiring the user to install a separate APK or add another repository.
 * Respects the official `current >= versionCode` guard so any newer standalone Keiyoushi
 * Runtime APK installed by the user seamlessly takes precedence without conflicts.
 */
object KeiyoushiRuntimeHost {
    private const val REG_KEY = "keiyoushi.runtime.v1"
    private const val STATE_KEY = "keiyoushi.runtime.state"

    // Intentionally lower than newer upstream standalone builds so a newer official APK wins.
    const val VERSION_CODE = 100
    const val VERSION_NAME = "1.0.0-embedded-nox"
    const val UPSTREAM_COMMIT = "fb99f1a20c929420fafa512671674a277cbd3c72"

    /**
     * Compatible entry implementing `webviewpatch` api 1 (`apply`) and api 2 (`applyAll`).
     * Project Nox already controls its own WebView headers without adding third-party patches
     * or violating platform security constraints.
     */
    object WebViewPatchEntry {
        private const val CATALOG_VERSION_REQUESTED_WITH = 1

        @Throws(Exception::class)
        suspend fun apply(id: String, context: android.content.Context, runJob: kotlinx.coroutines.Job?): String {
            return when (id) {
                "requested-with" -> "unsupported" // honest: does not patch Chromium native .so in-memory
                else -> "unknown"
            }
        }

        @Throws(Exception::class)
        suspend fun applyAll(request: android.os.Bundle, context: android.content.Context, runJob: kotlinx.coroutines.Job?): android.os.Bundle {
            val result = android.os.Bundle()
            result.putInt("schema", 1)
            for (id in request.keySet()) {
                if (id == "schema") continue
                val reqEntry = request.getBundle(id)
                val minVer = reqEntry?.getInt("minVersion", 1) ?: 1
                val out = android.os.Bundle()
                if (id == "requested-with") {
                    out.putString("state", if (CATALOG_VERSION_REQUESTED_WITH >= minVer) "unsupported" else "outdated")
                    out.putInt("version", CATALOG_VERSION_REQUESTED_WITH)
                    out.putString("detail", "android-embedded-safe-mode")
                } else {
                    out.putString("state", "unknown")
                    out.putInt("version", 0)
                }
                result.putBundle(id, out)
            }
            return result
        }
    }

    fun registerIfNeeded(): Boolean {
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

    fun statusSummary(): String {
        val current = System.getProperties()[REG_KEY] as? Map<*, *>
        val ver = current?.get("versionName")?.toString() ?: VERSION_NAME
        val code = current?.get("versionCode")?.toString() ?: VERSION_CODE.toString()
        val isEmbedded = ver == VERSION_NAME
        return if (isEmbedded) {
            "Integrado ao Project Nox (v$ver / code $code) • módulo webviewpatch api 1–2"
        } else {
            "Runtime externo mais recente ativo (v$ver / code $code)"
        }
    }
}
