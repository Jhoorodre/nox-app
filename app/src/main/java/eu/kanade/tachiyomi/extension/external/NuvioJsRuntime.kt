package eu.kanade.tachiyomi.extension.external

import android.content.Context
import androidx.annotation.Keep
import app.cash.quickjs.QuickJs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Isolated QuickJS sandbox for Nuvio JavaScript plugins.
 *
 * Reuses the `app.cash.quickjs.QuickJs` binary already bundled in Project Nox (for Light Novels)
 * with zero shared global state, zero filesystem access, zero access to app secrets/tokens/DB,
 * hard execution timeouts, and a strictly bounded HTTPS/loopback `fetchText` bridge.
 */
class NuvioJsRuntime(
    private val pluginId: String,
    private val context: Context? = null,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
) : Closeable {

    @Keep
    interface SandboxHostBridge {
        fun fetchText(url: String, headersJson: String): String
    }

    @Volatile
    private var closed = false

    @Volatile
    private var wedged = false

    private val json = Json { ignoreUnknownKeys = true }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NuvioJsSandbox-$pluginId").apply { isDaemon = true }
    }

    private fun loadPolyfillSource(): String {
        val assetText = context?.let { ctx ->
            runCatching {
                ctx.assets.open("nuvio_polyfill.js").bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            }.getOrNull()
        }
        return assetText ?: MINIMAL_POLYFILL_FALLBACK
    }

    private var handle: QuickJs? = runOnSandboxThread(timeoutMs = 10_000L) {
        val qjs = QuickJs.create()
        try {
            val bridge = object : SandboxHostBridge {
                override fun fetchText(url: String, headersJson: String): String {
                    val safeUrl = ExternalUrlGuard.normalizeAndValidate(url)
                    val reqBuilder = Request.Builder().url(safeUrl).get()
                    if (headersJson.isNotBlank()) {
                        val hdrObj: JsonObject? = runCatching {
                            json.parseToJsonElement(headersJson).jsonObject
                        }.getOrNull()
                        hdrObj?.forEach { (k, v) ->
                            val low = k.trim().lowercase()
                            if (low in ALLOWED_HEADERS) {
                                val value = v.jsonPrimitive.contentOrNull
                                if (!value.isNullOrBlank()) {
                                    reqBuilder.header(k.trim(), value)
                                }
                            }
                        }
                    }
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("HTTP ${resp.code} fetching $safeUrl")
                        }
                        val bytes = resp.body.bytes()
                        require(bytes.size <= MAX_FETCH_BYTES) {
                            "Response exceeds ${MAX_FETCH_BYTES / (1024 * 1024)} MiB sandbox limit"
                        }
                        return bytes.toString(StandardCharsets.UTF_8)
                    }
                }
            }
            qjs.set(HOST_BRIDGE_NAME, SandboxHostBridge::class.java, bridge)
            qjs.evaluate(
                """
                globalThis.__noxHostFetchText = function(url, headersJson) {
                    return $HOST_BRIDGE_NAME.fetchText(String(url), headersJson ? String(headersJson) : '{}');
                };
                """.trimIndent(),
                "nuvio-sandbox-bootstrap.js",
            )
            qjs.evaluate(loadPolyfillSource(), "nuvio_polyfill.js")
            qjs
        } catch (t: Throwable) {
            runCatching { qjs.close() }
            throw t
        }
    }

    fun loadPlugin(scriptSource: String) {
        NuvioPluginSafety.validateScriptSource(scriptSource)
        evaluate(scriptSource, fileName = "$pluginId.js")
    }

    fun evaluate(script: String, fileName: String = "nuvio-eval.js", timeoutMs: Long = defaultTimeoutMs): Any? {
        check(!closed) { "NuvioJsRuntime for '$pluginId' is closed" }
        return runOnSandboxThread(timeoutMs) {
            val qjs = handle ?: throw IllegalStateException("QuickJS handle unavailable for '$pluginId'")
            qjs.evaluate(script, fileName)
        }
    }

    /**
     * Evaluates a sync or Promise-returning JS expression (e.g. `getStreams(...)`),
     * drains QuickJS pending microtasks/jobs (matching `NovelJsRuntime`), and returns
     * the JSON-encoded result string.
     */
    fun evaluateAsync(callExpr: String, timeoutMs: Long = defaultTimeoutMs): String {
        check(!closed) { "NuvioJsRuntime for '$pluginId' is closed" }
        return runOnSandboxThread(timeoutMs) {
            val qjs = handle ?: throw IllegalStateException("QuickJS handle unavailable for '$pluginId'")
            qjs.evaluate(buildAsyncWrapperScript(callExpr), "nuvio-async-eval.js")
            drainNativePendingJobs(qjs)
            val done = (qjs.evaluate("Boolean(globalThis.__nox_done)", "nuvio-async-done.js") as? Boolean) ?: false
            if (!done) {
                throw IllegalStateException("Nuvio JS Promise did not settle within sandbox job queue")
            }
            val ok = (qjs.evaluate("Boolean(globalThis.__nox_ok)", "nuvio-async-ok.js") as? Boolean) ?: false
            if (!ok) {
                val err = qjs.evaluate("String(globalThis.__nox_err || 'unknown JS rejection')", "nuvio-async-err.js")?.toString()
                    ?: "unknown JS rejection"
                throw IllegalStateException("Nuvio JS rejected: $err")
            }
            qjs.evaluate("String(globalThis.__nox_val || 'null')", "nuvio-async-val.js")?.toString() ?: "null"
        }
    }

    private fun drainNativePendingJobs(qjs: QuickJs): Int {
        val method = executePendingJobMethod ?: return 0
        var count = 0
        while (count < 10_000) {
            val res = runCatching { method.invoke(qjs) }.getOrNull() ?: break
            val ran = when (res) {
                is Boolean -> res
                is Number -> res.toInt() > 0
                else -> false
            }
            if (!ran) break
            count++
        }
        return count
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        if (wedged) {
            // Abandon handle rather than closing native QuickJS state across threads.
            handle = null
            executor.shutdownNow()
            return
        }
        runCatching {
            runOnSandboxThread(timeoutMs = 2_000L) {
                handle?.close()
                handle = null
            }
        }
        executor.shutdownNow()
    }

    private fun <T> runOnSandboxThread(timeoutMs: Long, block: () -> T): T {
        val future = executor.submit(block)
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            wedged = true
            closed = true
            future.cancel(true)
            executor.shutdownNow()
            throw IllegalStateException("Nuvio JS plugin '$pluginId' timed out after ${timeoutMs}ms", e)
        } catch (e: ExecutionException) {
            throw (e.cause ?: e)
        }
    }

    companion object {
        private const val HOST_BRIDGE_NAME = "__noxNuvioHost"
        private const val MAX_FETCH_BYTES = 4 * 1024 * 1024
        const val DEFAULT_TIMEOUT_MS = 15_000L

        private val executePendingJobMethod = runCatching {
            QuickJs::class.java.methods.firstOrNull {
                (it.name == "executePendingJob" || it.name == "executePendingJobs") && it.parameterCount == 0
            }
        }.getOrNull()

        internal fun buildAsyncWrapperScript(callExpr: String): String =
            """
            (function() {
              globalThis.__nox_done = false;
              globalThis.__nox_ok = false;
              globalThis.__nox_val = 'null';
              globalThis.__nox_err = '';
              try {
                var __r = ($callExpr);
                if (__r && typeof __r.then === 'function') {
                  __r.then(
                    function(v) {
                      globalThis.__nox_val = JSON.stringify(v === undefined ? null : v);
                      globalThis.__nox_ok = true;
                      globalThis.__nox_done = true;
                    },
                    function(e) {
                      globalThis.__nox_err = String(e && e.stack ? e.stack : e);
                      globalThis.__nox_done = true;
                    }
                  );
                } else {
                  globalThis.__nox_val = JSON.stringify(__r === undefined ? null : __r);
                  globalThis.__nox_ok = true;
                  globalThis.__nox_done = true;
                }
              } catch (e) {
                globalThis.__nox_err = String(e && e.stack ? e.stack : e);
                globalThis.__nox_done = true;
              }
            })()
            """.trimIndent()

        private val ALLOWED_HEADERS = setOf("accept", "accept-language", "referer", "origin", "user-agent", "x-requested-with")
        private val MINIMAL_POLYFILL_FALLBACK = """
            if (typeof globalThis.module === 'undefined') { globalThis.module = { exports: {} }; }
            if (typeof globalThis.exports === 'undefined') { globalThis.exports = globalThis.module.exports; }
            if (typeof globalThis.fetch === 'undefined') {
                globalThis.fetch = function(url, opts) {
                    var hdrs = (opts && opts.headers) ? opts.headers : {};
                    var txt = globalThis.fetchText(String(url), JSON.stringify(hdrs));
                    return Promise.resolve({
                        ok: true, status: 200,
                        text: function() { return Promise.resolve(txt); },
                        json: function() { return Promise.resolve(JSON.parse(txt)); }
                    });
                };
            }
        """.trimIndent()
    }
}
