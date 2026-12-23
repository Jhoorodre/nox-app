package eu.kanade.translation.api

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import tachiyomi.domain.translation.TranslationPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

data class OpenRouterPkceSession(
    val codeVerifier: String,
    val codeChallenge: String,
    val callbackUrl: String,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class OpenRouterExchangeResult(
    val apiKey: String,
    val userId: String = "",
)

data class OpenRouterModelInfo(
    val id: String,
    val name: String,
    val supportsVision: Boolean,
)

sealed class OpenRouterConnectionTestResult {
    data class Success(val label: String = "", val limitRemaining: String? = null) : OpenRouterConnectionTestResult()
    data class Failure(val reason: String) : OpenRouterConnectionTestResult()
}

/**
 * Official OpenRouter OAuth 2.0 PKCE (`S256`) manager and shared credential session helper.
 *
 * - Never asks for or stores the user's OpenRouter password or browser cookies.
 * - Uses PKCE `S256` with the custom callback `nox://openrouter-callback`.
 * - Stores the minted user-owned `sk-or-v1-...` API key locally (encrypted via [ApiSecretCipher])
 *   and shares it across Ultra OCR, Ultra Translation, and Novel translation.
 */
object OpenRouterOAuthManager {

    const val AUTH_METHOD_NONE = "none"
    const val AUTH_METHOD_OAUTH_PKCE = "oauth_pkce"
    const val AUTH_METHOD_API_KEY = "api_key"
    const val CALLBACK_URL = "nox://openrouter-callback"
    const val DEFAULT_BASE_URL = "https://openrouter.ai"
    const val DEFAULT_TRANSLATION_MODEL = "google/gemini-2.5-flash"
    const val DEFAULT_VISION_MODEL = "google/gemini-2.5-flash"
    private const val SESSION_TTL_MS = 10L * 60L * 1000L
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    var pendingSession: OpenRouterPkceSession? = null
        private set

    private val _authStateVersion = MutableStateFlow(0)
    val authStateVersion: StateFlow<Int> = _authStateVersion.asStateFlow()

    fun generateCodeVerifier(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun computeCodeChallengeS256(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun beginSession(callbackUrl: String = CALLBACK_URL): OpenRouterPkceSession {
        val verifier = generateCodeVerifier()
        val challenge = computeCodeChallengeS256(verifier)
        return OpenRouterPkceSession(
            codeVerifier = verifier,
            codeChallenge = challenge,
            callbackUrl = callbackUrl,
        ).also { pendingSession = it }
    }

    fun clearPendingSession() {
        pendingSession = null
    }

    fun buildAuthorizationUrl(
        session: OpenRouterPkceSession,
        baseUrl: String = DEFAULT_BASE_URL,
    ): String {
        val cleanBase = baseUrl.trimEnd('/')
        return "$cleanBase/auth" +
            "?callback_url=${java.net.URLEncoder.encode(session.callbackUrl, "UTF-8")}" +
            "&code_challenge=${java.net.URLEncoder.encode(session.codeChallenge, "UTF-8")}" +
            "&code_challenge_method=S256"
    }

    fun launchAuthorizationInBrowser(context: Context): OpenRouterPkceSession {
        val session = beginSession(CALLBACK_URL)
        val url = buildAuthorizationUrl(session)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return session
    }

    fun extractAuthorizationCode(rawUri: String?): String? {
        if (rawUri.isNullOrBlank()) return null
        val uri = runCatching { java.net.URI(rawUri) }.getOrNull() ?: return null
        if (!"nox".equals(uri.scheme, ignoreCase = true)) return null
        if (!"openrouter-callback".equals(uri.host, ignoreCase = true)) return null
        val query = uri.rawQuery ?: return null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = java.net.URLDecoder.decode(pair.substring(0, eq), "UTF-8")
            val v = java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
            if (k == "code" && v.isNotBlank()) return v.trim()
        }
        return null
    }

    fun isSessionValid(session: OpenRouterPkceSession?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (session == null) return false
        return (nowMs - session.createdAtMs) in 0L..SESSION_TTL_MS
    }

    suspend fun exchangeAuthCodeForApiKey(
        code: String,
        codeVerifier: String,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = defaultHttpClient,
    ): OpenRouterExchangeResult = withContext(Dispatchers.IO) {
        require(code.isNotBlank() && codeVerifier.isNotBlank()) { "Código PKCE ou verifier ausente." }
        val cleanBase = baseUrl.trimEnd('/')
        val bodyJson = JSONObject()
            .put("code", code.trim())
            .put("code_verifier", codeVerifier.trim())
            .put("code_challenge_method", "S256")
        val req = Request.Builder()
            .url("$cleanBase/api/v1/auth/keys")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA))
            .header("Content-Type", "application/json")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("OpenRouter OAuth HTTP ${resp.code}")
            }
            val obj = JSONObject(raw)
            val key = obj.optString("key", "").trim()
            check(key.isNotBlank()) { "Resposta OAuth da OpenRouter não retornou chave." }
            OpenRouterExchangeResult(
                apiKey = key,
                userId = obj.optString("user_id", "").trim(),
            )
        }
    }

    fun storeSharedApiKey(
        preferences: TranslationPreferences,
        apiKey: String,
        authMethod: String,
        userId: String = "",
    ) {
        val cleanKey = ApiCredentialsStore.sanitizeSecret(apiKey)
        if (cleanKey.isBlank()) {
            disconnect(preferences)
            return
        }
        val encrypted = runCatching { ApiSecretCipher.encrypt(cleanKey) }.getOrDefault(cleanKey)
        preferences.openRouterApiKey().set(encrypted)
        preferences.openRouterAuthMethod().set(authMethod)
        preferences.openRouterAccountLabel().set(userId.trim())
        _authStateVersion.value++
    }

    fun resolveSharedApiKey(preferences: TranslationPreferences): String {
        val raw = preferences.openRouterApiKey().get().trim()
        if (raw.isEmpty()) return ""
        val decrypted = runCatching { ApiSecretCipher.decrypt(raw) }.getOrDefault(raw)
        return ApiCredentialsStore.sanitizeSecret(decrypted)
    }

    fun disconnect(preferences: TranslationPreferences) {
        preferences.openRouterApiKey().set("")
        preferences.openRouterAuthMethod().set(AUTH_METHOD_NONE)
        preferences.openRouterAccountLabel().set("")
        clearPendingSession()
        _authStateVersion.value++
    }

    suspend fun handleCallbackAndConnect(
        rawUri: String?,
        preferences: TranslationPreferences,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = defaultHttpClient,
    ): Result<OpenRouterExchangeResult> = runCatching {
        val session = pendingSession
        check(isSessionValid(session)) { "Sessão OAuth OpenRouter expirada ou ausente." }
        val code = extractAuthorizationCode(rawUri)
            ?: error("Código de autorização OpenRouter inválido.")
        val result = exchangeAuthCodeForApiKey(
            code = code,
            codeVerifier = session!!.codeVerifier,
            baseUrl = baseUrl,
            httpClient = httpClient,
        )
        storeSharedApiKey(
            preferences = preferences,
            apiKey = result.apiKey,
            authMethod = AUTH_METHOD_OAUTH_PKCE,
            userId = result.userId,
        )
        clearPendingSession()
        result
    }

    suspend fun testConnection(
        apiKey: String,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = defaultHttpClient,
    ): OpenRouterConnectionTestResult = withContext(Dispatchers.IO) {
        val cleanKey = ApiCredentialsStore.sanitizeSecret(apiKey)
        if (cleanKey.isBlank()) {
            return@withContext OpenRouterConnectionTestResult.Failure("Chave OpenRouter não configurada.")
        }
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/auth/key")
                .header("Authorization", "Bearer $cleanKey")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext OpenRouterConnectionTestResult.Failure("HTTP ${resp.code}")
                }
                val data = JSONObject(raw).optJSONObject("data")
                val label = data?.optString("label", "").orEmpty()
                val remaining = if (data != null && !data.isNull("limit_remaining")) {
                    data.optDouble("limit_remaining").toString()
                } else {
                    null
                }
                OpenRouterConnectionTestResult.Success(label = label, limitRemaining = remaining)
            }
        }.getOrElse { err ->
            OpenRouterConnectionTestResult.Failure(err.message ?: err::class.simpleName.orEmpty())
        }
    }

    suspend fun fetchAvailableModels(
        apiKey: String,
        visionOnly: Boolean = false,
        baseUrl: String = DEFAULT_BASE_URL,
        httpClient: OkHttpClient = defaultHttpClient,
    ): List<OpenRouterModelInfo> = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/v1/models")
            .get()
        val cleanKey = ApiCredentialsStore.sanitizeSecret(apiKey)
        if (cleanKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $cleanKey")
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) return@withContext emptyList()
            val arr = JSONObject(raw).optJSONArray("data") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    if (id.isEmpty()) continue
                    val name = obj.optString("name", id).ifBlank { id }
                    val modality = obj.optJSONObject("architecture")?.optString("modality", "").orEmpty().lowercase()
                    val inputMods = obj.optJSONObject("architecture")?.optJSONArray("input_modalities")
                    val hasImageMod = modality.contains("image") || (
                        inputMods != null && (0 until inputMods.length()).any {
                            inputMods.optString(it).equals("image", ignoreCase = true)
                        }
                        )
                    if (!visionOnly || hasImageMod) {
                        add(OpenRouterModelInfo(id = id, name = name, supportsVision = hasImageMod))
                    }
                }
            }
        }
    }
}
