package eu.kanade.translation.api

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

class AiProvidersAuthAndClientTest {

    @Test
    fun `openrouter pkce generates valid S256 challenge and parses callback code`() {
        val session = OpenRouterOAuthManager.beginSession()
        assertTrue(session.codeVerifier.length >= 43)
        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256")
                .digest(session.codeVerifier.toByteArray(Charsets.US_ASCII)),
        )
        assertEquals(expected, session.codeChallenge)
        assertNotEquals(session.codeVerifier, session.codeChallenge)

        val authUrl = OpenRouterOAuthManager.buildAuthorizationUrl(session)
        assertTrue(authUrl.startsWith("https://openrouter.ai/auth?"))
        assertTrue(authUrl.contains("code_challenge_method=S256"))
        assertTrue(authUrl.contains("callback_url=nox%3A%2F%2Fopenrouter-callback"))

        val code = OpenRouterOAuthManager.extractAuthorizationCode("nox://openrouter-callback?code=auth_code_test_123")
        assertEquals("auth_code_test_123", code)
        assertEquals(null, OpenRouterOAuthManager.extractAuthorizationCode("https://evil.example/?code=hijack"))
        OpenRouterOAuthManager.clearPendingSession()
    }

    @Test
    fun `openrouter exchanges pkce code and tests connection against local mock server without leaking key`() = kotlinx.coroutines.runBlocking {
        var sawExchangeBody = ""
        var sawAuthHeader = ""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        server.createContext("/api/v1/auth/keys") { ex ->
            sawExchangeBody = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            val resp = """{"key":"sk-or-v1-mock-test-key","user_id":"user_test_1"}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/api/v1/auth/key") { ex ->
            sawAuthHeader = ex.requestHeaders.getFirst("Authorization").orEmpty()
            val resp = """{"data":{"label":"Test Key","limit_remaining":1.5}}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/api/v1/models") { ex ->
            val resp = """{"data":[{"id":"google/gemini-2.5-flash","name":"Gemini 2.5 Flash","architecture":{"modality":"text+image->text","input_modalities":["text","image"]}},{"id":"deepseek/deepseek-chat","name":"DeepSeek Chat","architecture":{"modality":"text->text","input_modalities":["text"]}}]}""".toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.start()
        try {
            val exchanged = OpenRouterOAuthManager.exchangeAuthCodeForApiKey(
                code = "code_abc",
                codeVerifier = "verifier_xyz",
                baseUrl = baseUrl,
            )
            assertEquals("sk-or-v1-mock-test-key", exchanged.apiKey)
            assertEquals("user_test_1", exchanged.userId)
            assertTrue(sawExchangeBody.contains("\"code_challenge_method\":\"S256\""))
            assertTrue(sawExchangeBody.contains("\"code_verifier\":\"verifier_xyz\""))

            val testOk = OpenRouterOAuthManager.testConnection(exchanged.apiKey, baseUrl = baseUrl)
            assertTrue(testOk is OpenRouterConnectionTestResult.Success)
            assertEquals("Bearer sk-or-v1-mock-test-key", sawAuthHeader)

            val allModels = OpenRouterOAuthManager.fetchAvailableModels(exchanged.apiKey, visionOnly = false, baseUrl = baseUrl)
            val visionModels = OpenRouterOAuthManager.fetchAvailableModels(exchanged.apiKey, visionOnly = true, baseUrl = baseUrl)
            assertEquals(2, allModels.size)
            assertEquals(1, visionModels.size)
            assertEquals("google/gemini-2.5-flash", visionModels.first().id)

            // Failure messages must never leak secret API key material
            val testEmpty = OpenRouterOAuthManager.testConnection("", baseUrl = baseUrl)
            assertTrue(testEmpty is OpenRouterConnectionTestResult.Failure)
            assertFalse((testEmpty as OpenRouterConnectionTestResult.Failure).reason.contains("sk-or-"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `provider metadata lists OpenRouter OpenAI and Anthropic honestly with separate auth notes`() {
        val openRouter = ApiProviderMetadata.get(ApiProviderMetadata.PROVIDER_TRANS_OPENROUTER)
        val openAi = ApiProviderMetadata.get(ApiProviderMetadata.PROVIDER_TRANS_OPENAI)
        val anthropic = ApiProviderMetadata.get(ApiProviderMetadata.PROVIDER_TRANS_ANTHROPIC)

        assertTrue(openRouter != null && openRouter.title.contains("OAuth PKCE"))
        assertTrue(openAi != null && openAi.privacyAndCostNote.contains("SIWC"))
        assertTrue(anthropic != null && anthropic.privacyAndCostNote.contains("api.anthropic.com"))
    }
}
