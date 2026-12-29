package eu.kanade.tachiyomi.network.interceptor

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.i18n.information_webview_outdated
import tachiyomi.i18n.information_cloudflare_bypass_failure
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    defaultUserAgentProvider: () -> String,
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)
    // Adapted from Komikku 532940ccef / 2b7804ad65 / 2de7b0be13 (Apache-2.0):
    // per-host read-write lock, redirect target solving, and preserving valid WebView clearance on timeout.
    private val hostLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()
    private val solveAttempts = ConcurrentHashMap<String, Int>()
    private val lastAttempts = ConcurrentHashMap<Pair<String, String>, Int>()

    private fun lockFor(host: String): ReentrantReadWriteLock =
        hostLocks.computeIfAbsent(host.lowercase()) { ReentrantReadWriteLock() }

    private fun clearanceFor(url: okhttp3.HttpUrl): Cookie? =
        cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }

    override fun shouldIntercept(response: Response): Boolean {
        // Check if Cloudflare anti-bot is on
        return if (response.code in ERROR_CODES && response.header("Server") in SERVER_CHECK) {
            val document = Jsoup.parse(
                response.peekBody(Long.MAX_VALUE).string(),
                response.request.url.toString(),
            )

            // solve with webview only on captcha, not on geo block
            document.getElementById("challenge-error-title") != null ||
                document.getElementById("challenge-error-text") != null
        } else {
            false
        }
    }

    override fun intercept(
        chain: Interceptor.Chain,
        request: Request,
        response: Response,
    ): Response {
        val originalHost = request.url.host.lowercase()
        val challengeUrl = response.request.url
        val challengeHost = challengeUrl.host.lowercase()
        val lock = lockFor(challengeHost)
        val challengeRequest = if (challengeUrl != request.url) {
            request.newBuilder().url(challengeUrl).build()
        } else {
            request
        }
        try {
            response.close()
            val (oldCookie, attemptBefore) = lock.read {
                clearanceFor(challengeUrl) to (solveAttempts[challengeHost] ?: 0)
            }
            lock.write {
                val currentCookie = clearanceFor(challengeUrl)
                val currentAttempt = solveAttempts[challengeHost] ?: 0
                if (currentCookie != null && currentCookie != oldCookie) {
                    return@write
                }
                if (currentAttempt > attemptBefore && lastAttempts[originalHost to challengeHost] == currentAttempt) {
                    return@write
                }
                val newAttempt = currentAttempt + 1
                solveAttempts[challengeHost] = newAttempt
                lastAttempts[originalHost to challengeHost] = newAttempt
                cookieManager.remove(challengeUrl, COOKIE_NAMES, 0)
                val solved = resolveWithWebView(challengeRequest, currentCookie)
                if (!solved) {
                    // Keep any clearance earned concurrently by the foreground WebView screen before failing.
                    val lateCookie = clearanceFor(challengeUrl)
                    if (lateCookie != null && lateCookie != currentCookie) {
                        return@write
                    }
                    throw CloudflareBypassException()
                }
            }

            return chain.proceed(request)
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure), e)
        } catch (e: Exception) {
            throw IOException(e)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveWithWebView(originalRequest: Request, oldCookie: Cookie?): Boolean {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null

        var challengeFound = false
        var cloudflareBypassed = false
        var isRenderProcessGone = false

        val origRequestUrl = originalRequest.url.toString()
        val headers = parseHeaders(originalRequest.headers)

        executor.execute {
            try {
                webview = createWebView(originalRequest)

                webview.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        fun isCloudFlareBypassed(): Boolean {
                            return cookieManager.get(origRequestUrl.toHttpUrl())
                                .firstOrNull { it.name == "cf_clearance" }
                                .let { it != null && it != oldCookie }
                        }

                        if (isCloudFlareBypassed()) {
                            cloudflareBypassed = true
                            latch.countDown()
                        }

                        if (url == origRequestUrl && !challengeFound) {
                            // The first request didn't return the challenge, abort.
                            latch.countDown()
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            if (errorResponse?.statusCode in ERROR_CODES) {
                                // Found the Cloudflare challenge page.
                                challengeFound = true
                            } else {
                                // Unlock thread, the challenge wasn't found.
                                latch.countDown()
                            }
                        }
                    }

                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        isRenderProcessGone = true
                        latch.countDown()
                        return true
                    }
                }

                webview.loadUrl(origRequestUrl, headers)
            } catch (e: Throwable) {
                latch.countDown()
            }
        }

        latch.awaitFor30Seconds()

        // Mihon #4418: prompt outdated WebView toast on the main executor thread (not OkHttp worker thread).
        executor.execute {
            try {
                if (!cloudflareBypassed && !isRenderProcessGone && webview?.isOutdated() == true) {
                    context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
                }

                webview?.run {
                    stopLoading()
                    destroy()
                }
            } catch (_: Throwable) {
            }
        }

        return cloudflareBypassed
    }
}

private val ERROR_CODES = listOf(403, 503)
private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

private class CloudflareBypassException : Exception()
