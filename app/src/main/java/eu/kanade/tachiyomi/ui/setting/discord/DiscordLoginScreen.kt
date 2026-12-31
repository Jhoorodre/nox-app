// Adapted from Komikku (commit 4ad29ead),
// originally derived from KizzyRPC (https://github.com/dead8309/KizzyRPC) and Saikou.
package eu.kanade.tachiyomi.ui.setting.discord

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.kevinnzou.web.AccompanistWebViewClient
import com.kevinnzou.web.LoadingState
import com.kevinnzou.web.WebView
import com.kevinnzou.web.rememberWebViewNavigator
import com.kevinnzou.web.rememberWebViewState
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.discord.DiscordAccountStore
import eu.kanade.tachiyomi.data.discord.DiscordRpcService
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.discord.DiscordPreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_webview_refresh
import tachiyomi.i18n.at.ATMR
import tachiyomi.i18n.at.pref_discord_connect_btn
import tachiyomi.i18n.at.pref_discord_login_failed
import tachiyomi.i18n.login_success
import tachiyomi.i18n.pref_clear_cookies
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

private const val DISCORD_DOMAIN = "https://discord.com"
private const val DISCORD_LOGIN_URL = "$DISCORD_DOMAIN/login"
private const val DISCORD_USER_API_URL = "$DISCORD_DOMAIN/api/v10/users/@me"
private const val TOKEN_READ_ATTEMPTS = 10

/**
 * Evaluates to the Discord account token strictly when the page origin is `https://discord.com`.
 * Adapted from Komikku `4ad29ead`: never exposes a JavascriptInterface or JS alert bridge that
 * foreign frames/redirects could abuse to inject a token.
 */
private const val JS_READ_TOKEN = """
(function() {
    if (window.location.origin !== "$DISCORD_DOMAIN") return null;
    try {
        var direct = window.localStorage && window.localStorage.getItem("token");
        if (direct) {
            var parsedDirect = JSON.parse(direct);
            if (typeof parsedDirect === "string" && parsedDirect.length > 0) return parsedDirect;
        }
    } catch (e) {}
    var frame = null;
    try {
        frame = document.createElement("iframe");
        frame.style.display = "none";
        document.body.appendChild(frame);
        var alt = frame.contentWindow && frame.contentWindow.localStorage
            ? frame.contentWindow.localStorage.getItem("token")
            : null;
        if (alt) {
            var parsedAlt = JSON.parse(alt);
            return typeof parsedAlt === "string" && parsedAlt.length > 0 ? parsedAlt : null;
        }
        return null;
    } catch (e) {
        return null;
    } finally {
        if (frame) frame.remove();
    }
})();
"""

/**
 * Integrated Discord login page matching Komikku's hardened origin-checked flow.
 * Tokens are stored encrypted via [DiscordAccountStore] and never logged.
 */
@SuppressLint("SetJavaScriptEnabled")
class DiscordLoginScreen : Screen() {

    @Composable
    override fun Content() {
        val state = rememberWebViewState(url = DISCORD_LOGIN_URL)
        val navigator = LocalNavigator.currentOrThrow
        val webViewNavigator = rememberWebViewNavigator()
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        val handledLogin = remember { AtomicBoolean(false) }

        var currentUrl by remember { mutableStateOf(DISCORD_LOGIN_URL) }
        var isActive by remember { mutableStateOf(true) }
        var isRendererGone by remember { mutableStateOf(false) }

        DisposableEffect(Unit) {
            onDispose { isActive = false }
        }

        val webViewClient = remember {
            object : AccompanistWebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (!isActive || isRendererGone) return true
                    isRendererGone = true
                    logcat(LogPriority.ERROR) {
                        "Discord login renderer exited: crashed=${detail.didCrash()}"
                    }
                    context.toast(ATMR.strings.pref_discord_login_failed, Toast.LENGTH_LONG)
                    if (navigator.lastItem === this@DiscordLoginScreen) {
                        navigator.pop()
                    }
                    return true
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    url?.let {
                        currentUrl = it
                        if (it.startsWith(DISCORD_LOGIN_URL)) {
                            runCatching { view.evaluateJavascript("localStorage.clear()", null) }
                        }
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    val loaded = url ?: return
                    if (!handledLogin.get() &&
                        loaded.startsWith(DISCORD_DOMAIN) &&
                        (loaded.contains("/channels/@me") || loaded.contains("/app"))
                    ) {
                        scope.launch {
                            val token = view.awaitDiscordToken()
                            if (!token.isNullOrBlank() && handledLogin.compareAndSet(false, true)) {
                                completeLogin(token, context)
                                withContext(Dispatchers.Main) {
                                    runCatching { view.loadUrl("about:blank") }
                                    if (isActive && navigator.lastItem === this@DiscordLoginScreen) {
                                        navigator.pop()
                                    }
                                }
                            }
                        }
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = false

                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    url?.let { currentUrl = it }
                }
            }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                Box {
                    AppBar(
                        title = stringResource(ATMR.strings.pref_discord_connect_btn),
                        subtitle = currentUrl.substringBefore('?'),
                        navigateUp = { navigator.pop() },
                        scrollBehavior = scrollBehavior,
                        actions = {
                            AppBarActions(
                                persistentListOf(
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.action_webview_refresh),
                                        onClick = { webViewNavigator.reload() },
                                    ),
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.pref_clear_cookies),
                                        onClick = { clearCookies(currentUrl) },
                                    ),
                                ),
                            )
                        },
                    )
                    when (val loadingState = state.loadingState) {
                        is LoadingState.Initializing -> LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter),
                        )
                        is LoadingState.Loading -> LinearProgressIndicator(
                            progress = { loadingState.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter),
                        )
                        else -> Unit
                    }
                }
            },
        ) { contentPadding ->
            WebView(
                state = state,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                navigator = webViewNavigator,
                onCreated = { webView ->
                    webView.setDefaultSettings()
                    clearCookies(DISCORD_LOGIN_URL)
                    runCatching { WebStorage.getInstance().deleteOrigin(DISCORD_DOMAIN) }
                },
                client = webViewClient,
            )
        }
    }

    private suspend fun WebView.awaitDiscordToken(): String? {
        repeat(TOKEN_READ_ATTEMPTS) {
            val result = suspendCancellableCoroutine { continuation ->
                evaluateJavascript(JS_READ_TOKEN) { continuation.resume(it) }
            }
            val parsed = runCatching { Json.decodeFromString<String?>(result) }.getOrNull()
            if (!parsed.isNullOrBlank()) return parsed
            delay(1.seconds)
        }
        return null
    }

    private fun completeLogin(token: String, context: Context) {
        val preferences = Injekt.get<DiscordPreferences>()
        val networkHelper = Injekt.get<NetworkHelper>()

        launchIO {
            try {
                val req = Request.Builder()
                    .url(DISCORD_USER_API_URL)
                    .addHeader("Authorization", token.trim())
                    .build()
                networkHelper.client.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        logcat(LogPriority.WARN) { "[DiscordLogin] Profile request returned HTTP ${response.code}" }
                        withContext(Dispatchers.Main) {
                            context.toast(ATMR.strings.pref_discord_login_failed)
                        }
                        return@use
                    }
                    val json = JSONObject(response.body.string())
                    val id = json.optString("id")
                    val username = json.optString("username")
                    if (id.isBlank() || username.isBlank()) {
                        withContext(Dispatchers.Main) {
                            context.toast(ATMR.strings.pref_discord_login_failed)
                        }
                        return@use
                    }
                    val globalName = json.optString("global_name").ifBlank { username }
                    val avatarId = json.optString("avatar").takeIf { it.isNotBlank() && it != "null" }

                    DiscordAccountStore.upsertAccount(
                        preferences = preferences,
                        id = id,
                        username = username,
                        globalName = globalName,
                        avatarId = avatarId,
                        plainToken = token,
                        makeActive = true,
                    )
                    preferences.enabled().set(true)

                    withContext(Dispatchers.Main) {
                        DiscordRpcService.restart(context, preferences)
                        runCatching {
                            Injekt.get<eu.kanade.tachiyomi.data.discord.DiscordRichPresenceManager>()
                                .restoreActiveOrNavigationPresence()
                        }
                        context.toast(MR.strings.login_success)
                    }
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR) { "[DiscordLogin] Login failed: ${e::class.simpleName}" }
                withContext(Dispatchers.Main) {
                    context.toast(ATMR.strings.pref_discord_login_failed)
                }
            }
        }
    }

    private fun clearCookies(url: String) {
        val networkHelper = Injekt.get<NetworkHelper>()
        url.toHttpUrlOrNull()?.let {
            networkHelper.cookieJar.remove(it)
        }
    }
}