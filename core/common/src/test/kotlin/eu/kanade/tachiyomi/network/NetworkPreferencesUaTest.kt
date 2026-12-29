package eu.kanade.tachiyomi.network

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Regression test adapted from Mihon #4224 / Komikku 3ec545b9b5 (Apache-2.0). */
class NetworkPreferencesUaTest {
    @Test
    fun sanitizesWebViewChromeUaWithoutLeakingWvToken() {
        val raw = "Mozilla/5.0 (Linux; Android 15; Pixel 9 Build/AP4A.250105.002; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/133.0.6943.49 Mobile Safari/537.36"
        val out = NetworkPreferences.buildChromeUserAgentFromWebView(raw, "fallback")
        assertEquals(
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.6943.49 Mobile Safari/537.36",
            out,
        )
    }

    @Test
    fun returnsFallbackWhenRawUaHasNoChromeToken() {
        assertEquals("fallback", NetworkPreferences.buildChromeUserAgentFromWebView("", "fallback"))
        assertEquals("fallback", NetworkPreferences.buildChromeUserAgentFromWebView("CustomBot/1.0", "fallback"))
    }
}
