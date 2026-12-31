// Adapted from Komikku (commit 1c5e2595).
package eu.kanade.tachiyomi.data.discord

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Resolves external cover URLs to Discord proxy assets (`mp:...`) with bounded in-memory caching,
 * in-flight coalescing (Komikku `DiscordThumbnailCache` pattern), and single-URL fallback when a
 * broken cover poisons a batch request. Safely skips private URLs and never leaks tokens.
 */
class DiscordExternalAssetResolver(
    private val applicationId: String,
    private val tokenProvider: () -> String,
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val endpointOverride: String? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    data class ExternalAssetResponse(
        val url: String? = null,
        @SerialName("external_asset_path")
        val externalAssetPath: String? = null,
    )

    private data class CachedEntry(
        val resolvedUri: String,
        val expiresAtMs: Long,
    )

    suspend fun resolveAssetUri(imageUrl: String?): String? {
        val cleanUrl = imageUrl?.trim().orEmpty()
        if (cleanUrl.isBlank()) return null
        if (cleanUrl.startsWith("mp:")) return cleanUrl
        val resolved = resolveAssetUris(listOf(cleanUrl))
        return resolved[cleanUrl]
    }

    suspend fun resolveSingleAssetUri(imageUrl: String?): String? = withContext(Dispatchers.IO) {
        val cleanUrl = imageUrl?.trim().orEmpty()
        if (cleanUrl.isBlank()) return@withContext null
        if (cleanUrl.startsWith("mp:")) return@withContext cleanUrl
        if (DiscordCoverFraming.isTelegramPrivateUrl(cleanUrl)) return@withContext null
        if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://", ignoreCase = true)) {
            return@withContext null
        }

        val now = clockMs()
        cache[cleanUrl]?.let { entry ->
            if (entry.expiresAtMs > now) return@withContext entry.resolvedUri
            cache.remove(cleanUrl)
        }

        val existing = inFlight[cleanUrl]
        if (existing != null) {
            return@withContext existing.await()
        }

        val deferred = CompletableDeferred<String?>()
        val winner = inFlight.putIfAbsent(cleanUrl, deferred)
        if (winner != null) {
            return@withContext winner.await()
        }
        try {
            val resolved = fetchBatch(listOf(cleanUrl))[cleanUrl]
            deferred.complete(resolved)
            resolved
        } catch (t: Throwable) {
            deferred.complete(null)
            null
        } finally {
            inFlight.remove(cleanUrl, deferred)
        }
    }

    suspend fun resolveAssetUris(imageUrls: List<String?>): Map<String, String> = withContext(Dispatchers.IO) {
        val cleanUrls = imageUrls
            .mapNotNull { it?.trim()?.takeIf(String::isNotBlank) }
            .distinct()
        if (cleanUrls.isEmpty()) return@withContext emptyMap()

        val result = LinkedHashMap<String, String>(cleanUrls.size)
        val pending = mutableListOf<String>()
        val now = clockMs()

        for (url in cleanUrls) {
            when {
                url.startsWith("mp:") -> result[url] = url
                DiscordCoverFraming.isTelegramPrivateUrl(url) -> Unit
                !url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true) -> Unit
                else -> {
                    val cached = cache[url]
                    if (cached != null && cached.expiresAtMs > now) {
                        result[url] = cached.resolvedUri
                    } else {
                        if (cached != null) cache.remove(url)
                        pending += url
                    }
                }
            }
        }

        if (pending.isEmpty()) return@withContext result

        val batchResult = fetchBatch(pending)
        if (batchResult.isNotEmpty()) {
            result.putAll(batchResult)
            if (batchResult.size < pending.size && pending.size > 1) {
                for (url in pending) {
                    if (!result.containsKey(url)) {
                        resolveSingleAssetUri(url)?.let { result[url] = it }
                    }
                }
            }
            return@withContext result
        }

        // If a multi-URL batch failed (e.g. one invalid cover poisoned the whole request),
        // retry each URL individually so valid assets like the Project Nox logo still resolve.
        if (pending.size > 1 && clockMs() >= rateLimitCooldownUntilMs.get()) {
            for (url in pending) {
                if (clockMs() < rateLimitCooldownUntilMs.get()) break
                resolveSingleAssetUri(url)?.let { result[url] = it }
            }
        }

        result
    }

    private fun fetchBatch(urls: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>(urls.size)
        val cleanAppId = applicationId.trim()
        if (!DiscordOAuthClient.isValidApplicationId(cleanAppId)) return out
        val token = tokenProvider().trim()
        if (token.isBlank()) return out
        if (clockMs() < rateLimitCooldownUntilMs.get()) return out

        val endpoint = endpointOverride ?: "https://discord.com/api/v9/applications/$cleanAppId/external-assets"
        val payload = JSONObject().put("urls", JSONArray(urls)).toString()
        val req = Request.Builder()
            .url(endpoint)
            .header("Authorization", token)
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        runCatching {
            client.newCall(req).execute().use { res ->
                if (res.code == 429) {
                    val retryAfterMs = (res.header("Retry-After")?.toDoubleOrNull()?.times(1000L)?.toLong() ?: 15_000L)
                        .coerceIn(5_000L, 60_000L)
                    rateLimitCooldownUntilMs.set(clockMs() + retryAfterMs)
                    logcat(LogPriority.WARN) { "[DiscordExternalAsset] HTTP 429 cooldown ${retryAfterMs}ms" }
                    return@use
                }
                if (!res.isSuccessful) {
                    logcat(LogPriority.WARN) { "[DiscordExternalAsset] HTTP ${res.code} for ${urls.size} url(s)" }
                    return@use
                }
                val body = res.body?.string().orEmpty()
                val items = json.decodeFromString<List<ExternalAssetResponse>>(body)
                val expiry = clockMs() + CACHE_TTL_MS
                items.forEachIndexed { index, item ->
                    val rawPath = item.externalAssetPath
                        ?.takeIf { it.isNotBlank() && !it.contains("external/Not Found", ignoreCase = true) }
                        ?: return@forEachIndexed
                    val normalized = if (rawPath.startsWith("mp:")) rawPath else "mp:$rawPath"
                    val keyUrl = item.url?.trim()?.takeIf { it.isNotBlank() } ?: urls.getOrNull(index) ?: return@forEachIndexed
                    cacheResolved(keyUrl, normalized, expiry)
                    out[keyUrl] = normalized
                    urls.getOrNull(index)?.let { requestedUrl ->
                        if (requestedUrl != keyUrl) {
                            cacheResolved(requestedUrl, normalized, expiry)
                            out[requestedUrl] = normalized
                        }
                    }
                }
            }
        }.onFailure {
            logcat(LogPriority.WARN) { "[DiscordExternalAsset] Failed: ${it::class.simpleName}" }
        }
        return out
    }

    private fun cacheResolved(url: String, resolvedUri: String, expiresAtMs: Long) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            val now = System.currentTimeMillis()
            val iterator = cache.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.value.expiresAtMs <= now) {
                    iterator.remove()
                }
            }
            if (cache.size >= MAX_CACHE_ENTRIES) {
                cache.entries.firstOrNull()?.key?.let { cache.remove(it) }
            }
        }
        cache[url] = CachedEntry(resolvedUri = resolvedUri, expiresAtMs = expiresAtMs)
    }

    companion object {
        private const val CACHE_TTL_MS = 30L * 60L * 1000L
        internal const val MAX_CACHE_ENTRIES = 256
        private val cache = ConcurrentHashMap<String, CachedEntry>()
        private val inFlight = ConcurrentHashMap<String, CompletableDeferred<String?>>()
        private val rateLimitCooldownUntilMs = AtomicLong(0L)

        fun clearCache() {
            cache.clear()
        }

        internal fun currentCacheSizeForTests(): Int = cache.size

        internal fun clearCacheForTests() {
            clearCache()
            inFlight.clear()
            rateLimitCooldownUntilMs.set(0L)
        }
    }
}