@file:JvmName("ParCollectionsKt")
package com.lagradost.cloudstream3

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Clean-room parallel collection mapping helpers matching CloudStream 3 binary ABI.
 */
suspend fun <A, B> List<A>.amap(f: suspend (A) -> B): List<B> = coroutineScope {
    map { item -> async { f(item) } }.awaitAll()
}

suspend fun <A, B> List<A>.apmap(f: suspend (A) -> B): List<B> = coroutineScope {
    map { item -> async { f(item) } }.awaitAll()
}

suspend fun <A, B> Iterable<A>.amap(f: suspend (A) -> B): List<B> = coroutineScope {
    map { item -> async { f(item) } }.awaitAll()
}

suspend fun <A, B> Iterable<A>.apmap(f: suspend (A) -> B): List<B> = coroutineScope {
    map { item -> async { f(item) } }.awaitAll()
}

suspend fun <A, B> Iterable<A>.amapIndexed(f: suspend (Int, A) -> B): List<B> = coroutineScope {
    mapIndexed { index, item -> async { f(index, item) } }.awaitAll()
}

suspend fun <A, B> Iterable<A>.apmapIndexed(f: suspend (Int, A) -> B): List<B> = coroutineScope {
    mapIndexed { index, item -> async { f(index, item) } }.awaitAll()
}

suspend fun <A, B> Iterable<A>.apmapIndexedNotNull(f: suspend (Int, A) -> B?): List<B> = coroutineScope {
    mapIndexed { index, item -> async { f(index, item) } }.awaitAll().filterNotNull()
}
