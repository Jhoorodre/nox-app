package eu.kanade.tachiyomi.network

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** Extensions built against extensions-lib 16 link to these functions at runtime (PR #105 / Issue #95). */
class SuspendRequestsTest {

    private fun client(code: Int = 200) = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body("${request.method} ${request.url.encodedPath}".toResponseBody())
                .build()
        }
        .build()

    @Test
    fun `get and post send the expected request`() = runBlocking {
        assertEquals("GET /a", client().get("https://example.org/a").body.string())
        assertEquals("GET /b", client().get("https://example.org/b".toHttpUrl()).body.string())
        assertEquals("POST /c", client().post("https://example.org/c").body.string())
    }

    @Test
    fun `unsuccessful status throws HttpException`() {
        val error = assertThrows(HttpException::class.java) {
            runBlocking { client(404).get("https://example.org/missing") }
        }
        assertEquals(404, error.code)
    }

    @Test
    fun `default argument bridges used by published extensions exist`() {
        val bridges = Class.forName("eu.kanade.tachiyomi.network.RequestsKt")
            .declaredMethods
            .filter { it.name == "get\$default" }

        assertEquals(2, bridges.size)
    }
}
