@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
package org.projectnox.desktop.bridge

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.internal.MainDispatcherFactory
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

private class DesktopMainDispatcher : MainCoroutineDispatcher() {
    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "nox-main-dispatcher").apply { isDaemon = true }
    }
    override val immediate: MainCoroutineDispatcher get() = this
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        exec.execute(block)
    }
}

class DesktopMainDispatcherFactory : MainDispatcherFactory {
    override val loadPriority: Int get() = 100
    override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher =
        DesktopMainDispatcher()
}
