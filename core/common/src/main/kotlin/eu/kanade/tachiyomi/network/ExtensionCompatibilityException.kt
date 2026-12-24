package eu.kanade.tachiyomi.network

/**
 * Raised or wrapped when a third-party extension fails with a JVM [LinkageError]
 * (e.g. [NoSuchMethodError], [NoClassDefFoundError]) due to binary API mismatch.
 *
 * Isolates the failing source so global search, browsing, and other extensions keep working.
 */
class ExtensionCompatibilityException(
    val sourceName: String,
    override val cause: LinkageError,
    val friendlyMessage: String = "Extensão incompatível com esta versão ($sourceName). Atualize a extensão ou verifique se ela é suportada.",
) : RuntimeException(friendlyMessage, cause) {
    val technicalDetail: String
        get() = buildString {
            append(cause::class.simpleName ?: "LinkageError")
            val msg = cause.message
            if (!msg.isNullOrBlank()) {
                append(": ")
                append(msg)
            }
        }
}
