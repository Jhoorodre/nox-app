package eu.kanade.tachiyomi.network

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rx.Observable
import rx.Producer
import rx.Subscription
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val jsonMime: MediaType = "application/json; charset=utf-8".toMediaType()

fun Call.asObservable(): Observable<Response> = Observable.unsafeCreate { subscriber ->
    val call = clone()
    val requestArbiter = object : AtomicBoolean(false), Producer, Subscription {
        override fun request(n: Long) {
            if (n == 0L || !compareAndSet(false, true)) return
            try {
                val response = call.execute()
                if (!subscriber.isUnsubscribed) {
                    subscriber.onNext(response)
                    subscriber.onCompleted()
                } else {
                    response.close()
                }
            } catch (t: Throwable) {
                if (!subscriber.isUnsubscribed) {
                    subscriber.onError(t)
                }
            }
        }

        override fun unsubscribe() {
            call.cancel()
        }

        override fun isUnsubscribed(): Boolean = call.isCanceled()
    }
    subscriber.add(requestArbiter)
    subscriber.setProducer(requestArbiter)
}

fun Call.asObservableSuccess(): Observable<Response> = asObservable().doOnNext { response ->
    if (!response.isSuccessful) {
        val code = response.code
        response.close()
        throw HttpException(code)
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) {
                cont.resume(response)
            } else {
                response.close()
            }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation {
        try {
            cancel()
        } catch (_: Throwable) {
        }
    }
}

suspend fun Call.awaitSuccess(): Response {
    val response = await()
    if (!response.isSuccessful) {
        val code = response.code
        response.close()
        throw HttpException(code)
    }
    return response
}

@JvmOverloads
fun OkHttpClient.newCachelessCallWithProgress(
    request: Request,
    listener: ProgressListener,
    existingSize: Long = 0L,
): Call {
    val progressClient = newBuilder()
        .cache(null)
        .addNetworkInterceptor { chain ->
            val req = chain.request()
                .newBuilder()
                .apply {
                    if (existingSize > 0 && chain.request().header("Range") == null) {
                        header("Range", "bytes=$existingSize-")
                    }
                }
                .build()
            chain.proceed(req)
        }
        .build()
    return progressClient.newCall(request)
}

fun <T> decodeFromJsonResponse(
    json: Json,
    deserializer: DeserializationStrategy<T>,
    response: Response,
): T = response.body.source().use {
    json.decodeFromBufferedSource(deserializer, it)
}

inline fun <reified T> Response.parseAs(json: Json = Json { ignoreUnknownKeys = true }): T = use {
    json.decodeFromBufferedSource(serializer<T>(), body.source())
}

fun <T> Response.parseAs(strategy: DeserializationStrategy<T>, json: Json = Json { ignoreUnknownKeys = true }): T = use {
    json.decodeFromBufferedSource(strategy, body.source())
}
