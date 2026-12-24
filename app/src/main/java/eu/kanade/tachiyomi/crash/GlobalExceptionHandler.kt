package eu.kanade.tachiyomi.crash

import android.content.Context
import android.content.Intent
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

data class IsolatedExtensionError(
    val timestampMs: Long,
    val threadName: String,
    val frameClass: String,
    val errorSummary: String,
)

class GlobalExceptionHandler private constructor(
    private val applicationContext: Context,
    private val defaultHandler: Thread.UncaughtExceptionHandler,
    private val activityToBeLaunched: Class<*>,
) : Thread.UncaughtExceptionHandler {

    object ThrowableSerializer : KSerializer<Throwable> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor("Throwable", PrimitiveKind.STRING)

        override fun deserialize(decoder: Decoder): Throwable =
            Throwable(message = decoder.decodeString())

        override fun serialize(encoder: Encoder, value: Throwable) =
            encoder.encodeString(value.stackTraceToString())
    }

    override fun uncaughtException(thread: Thread, exception: Throwable) {
        if (shouldIsolateExtensionLinkageError(thread, exception)) {
            val frameClass = findTopExternalFrameClass(exception) ?: "unknown"
            logcat(priority = LogPriority.ERROR, throwable = exception) {
                "[Issue93] Isolated background LinkageError from external extension class=$frameClass thread=${thread.name}"
            }
            recordIsolatedExtensionError(
                IsolatedExtensionError(
                    timestampMs = System.currentTimeMillis(),
                    threadName = thread.name,
                    frameClass = frameClass,
                    errorSummary = "${exception::class.simpleName}: ${exception.message ?: ""}",
                ),
            )
            return
        }
        logcat(priority = LogPriority.ERROR, throwable = exception)
        launchActivity(applicationContext, activityToBeLaunched, exception)
        defaultHandler.uncaughtException(thread, exception)
    }

    /**
     * Narrow defense-in-depth for rogue extension-spawned background coroutines
     * (e.g. AniPM filterScope.launch catching Exception but not LinkageError).
     * Never suppresses main-thread crashes, core app errors, or VirtualMachineError.
     */
    private fun shouldIsolateExtensionLinkageError(thread: Thread, exception: Throwable): Boolean {
        if (exception !is LinkageError) return false
        if (thread === Looper.getMainLooper().thread) return false
        val frameClass = findTopExternalFrameClass(exception) ?: return false
        // Only isolate when the originating class is NOT present in the app's own ClassLoader
        // (i.e. it came from an isolated extension DexClassLoader/PathClassLoader).
        return runCatching {
            Class.forName(frameClass, false, applicationContext.classLoader)
        }.isFailure
    }

    private fun findTopExternalFrameClass(exception: Throwable): String? {
        for (el in exception.stackTrace) {
            val name = el.className
            if (name.startsWith("java.") ||
                name.startsWith("javax.") ||
                name.startsWith("jdk.") ||
                name.startsWith("android.") ||
                name.startsWith("androidx.") ||
                name.startsWith("kotlin.") ||
                name.startsWith("kotlinx.") ||
                name.startsWith("okhttp3.") ||
                name.startsWith("okio.")
            ) {
                continue
            }
            return name
        }
        return null
    }

    private fun launchActivity(
        applicationContext: Context,
        activity: Class<*>,
        exception: Throwable,
    ) {
        val intent = Intent(applicationContext, activity).apply {
            putExtra(INTENT_EXTRA, Json.encodeToString(ThrowableSerializer, exception))
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        applicationContext.startActivity(intent)
    }

    companion object {
        private const val INTENT_EXTRA = "Throwable"
        private const val MAX_ISOLATED_ERRORS = 32
        private val isolatedErrorsBuffer = ArrayDeque<IsolatedExtensionError>(MAX_ISOLATED_ERRORS)
        private val _isolatedExtensionErrors = MutableStateFlow<List<IsolatedExtensionError>>(emptyList())
        val isolatedExtensionErrors: StateFlow<List<IsolatedExtensionError>> =
            _isolatedExtensionErrors.asStateFlow()

        private fun recordIsolatedExtensionError(entry: IsolatedExtensionError) {
            synchronized(isolatedErrorsBuffer) {
                if (isolatedErrorsBuffer.size >= MAX_ISOLATED_ERRORS) {
                    isolatedErrorsBuffer.removeFirst()
                }
                isolatedErrorsBuffer.addLast(entry)
                _isolatedExtensionErrors.value = isolatedErrorsBuffer.toList()
            }
        }

        fun initialize(
            applicationContext: Context,
            activityToBeLaunched: Class<*>,
        ) {
            val handler = GlobalExceptionHandler(
                applicationContext,
                Thread.getDefaultUncaughtExceptionHandler() as Thread.UncaughtExceptionHandler,
                activityToBeLaunched,
            )
            Thread.setDefaultUncaughtExceptionHandler(handler)
        }

        fun getThrowableFromIntent(intent: Intent): Throwable? {
            return try {
                Json.decodeFromString(ThrowableSerializer, intent.getStringExtra(INTENT_EXTRA)!!)
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Wasn't able to retrieve throwable from intent" }
                null
            }
        }
    }
}
