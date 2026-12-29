@file:JvmName("ArchComponentExtKt")
package com.lagradost.cloudstream3.mvvm

fun logError(throwable: Throwable) {
    System.err.println("[CS3] ${throwable::class.simpleName}: ${throwable.message}")
}

suspend fun <T> safeApiCall(apiCall: suspend () -> T): Resource<T> =
    try {
        Resource.Success(apiCall())
    } catch (t: Throwable) {
        logError(t)
        Resource.Failure(t.message ?: t::class.simpleName.orEmpty())
    }

sealed class Resource<out T> {
    data class Success<out T>(val value: T) : Resource<T>()
    data class Failure(val errorString: String) : Resource<Nothing>()
}
