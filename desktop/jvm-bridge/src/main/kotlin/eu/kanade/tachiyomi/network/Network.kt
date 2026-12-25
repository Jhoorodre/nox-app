package eu.kanade.tachiyomi.network

import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

class HttpException(val code: Int) : IllegalStateException("HTTP error $code") {
    fun code(): Int = code
}

interface ProgressListener {
    fun update(bytesRead: Long, contentLength: Long, done: Boolean)
}

class UncaughtExceptionInterceptor : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): Response = chain.proceed(chain.request())
}

class UserAgentInterceptor(private val defaultUserAgentProvider: () -> String) : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
        val req = chain.request()
        return if (req.header("User-Agent") == null) {
            chain.proceed(req.newBuilder().header("User-Agent", defaultUserAgentProvider()).build())
        } else {
            chain.proceed(req)
        }
    }
}

class CloudflareInterceptor : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): Response = chain.proceed(chain.request())
}

open class NetworkHelper(
    val defaultUserAgent: String = "Mozilla/5.0 (Linux; Android 16; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Mobile Safari/537.36",
) {
    open val client: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 12
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .dns(NoxDns)
            .cookieJar(DesktopCookieJar)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor(UncaughtExceptionInterceptor())
            .addInterceptor(UserAgentInterceptor(::defaultUserAgentProvider))
            .addInterceptor(CloudflareInterceptor())
            .build()
    }

    open val cloudflareClient: OkHttpClient
        get() = client

    open fun defaultUserAgentProvider(): String = defaultUserAgent
}
