package org.projectnox.desktop.bridge

import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewRpcBridge
import org.json.JSONObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class WebViewStdioRpcTest {

    @AfterEach
    fun tearDown() {
        System.clearProperty("nox.wv.rpc.stdio")
        WebViewRpcBridge.registerStdioSender(null)
        WebViewRpcBridge.failAllStdio("test cleanup")
    }

    @Test
    fun `stdio reverse-RPC delivers response and triggers onPageFinished`() {
        System.setProperty("nox.wv.rpc.stdio", "true")
        val sentOp = AtomicReference("")
        WebViewRpcBridge.registerStdioSender { raw ->
            val env = JSONObject(raw)
            val reqId = env.getString("wvReqId")
            val rpc = env.getJSONObject("wvRpc")
            sentOp.set(rpc.optString("op"))
            Thread {
                val resp = JSONObject()
                    .put("ok", true)
                    .put("finalUrl", "https://toonlivre.example/ok")
                WebViewRpcBridge.deliverStdioResponse(reqId, resp.toString())
            }.start()
        }
        assertTrue(WebViewRpcBridge.isAvailable())
        val finished = CountDownLatch(1)
        val finishedUrl = AtomicReference("")
        val client = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                finishedUrl.set(url ?: "")
                finished.countDown()
            }
        }
        WebViewRpcBridge.loadUrl(null, client, null, "test-1", "toonlivre_example", "https://toonlivre.example/", "UA", emptyMap())
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertEquals("load_url", sentOp.get())
        assertEquals("https://toonlivre.example/ok", finishedUrl.get())
    }

    @Test
    fun `stdio error triggers both onReceivedError and onPageFinished without hanging`() {
        System.setProperty("nox.wv.rpc.stdio", "true")
        WebViewRpcBridge.registerStdioSender { raw ->
            val reqId = JSONObject(raw).getString("wvReqId")
            Thread {
                WebViewRpcBridge.deliverStdioResponse(reqId, JSONObject().put("ok", false).put("error", "boom").toString())
            }.start()
        }
        val errCalled = AtomicBoolean(false)
        val finLatch = CountDownLatch(1)
        val client = object : WebViewClient() {
            override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
                errCalled.set(true)
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                finLatch.countDown()
            }
        }
        WebViewRpcBridge.loadData(null, client, null, "test-2", "toonlivre_example", "https://toonlivre.example/", "<html></html>", "text/html", "UTF-8")
        assertTrue(finLatch.await(5, TimeUnit.SECONDS))
        assertTrue(errCalled.get())
    }
}
