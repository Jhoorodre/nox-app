@file:JvmName("ArchComponentExtKt")
package com.lagradost.cloudstream3.mvvm

fun logError(throwable: Throwable) {
    System.err.println("[CS3] ${throwable::class.simpleName}: ${throwable.message}")
}
