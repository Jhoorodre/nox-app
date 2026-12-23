package eu.kanade.translation

enum class TranslationRequestOrigin {
    USER_ACTION,
    USER_ACTION_FORCE,
    DOWNLOAD_COMPLETION,
}

object TranslationLaunchPolicy {
    fun canStart(
        origin: TranslationRequestOrigin,
        autoTranslateEnabled: Boolean,
    ): Boolean = when (origin) {
        TranslationRequestOrigin.USER_ACTION,
        TranslationRequestOrigin.USER_ACTION_FORCE,
        -> true
        TranslationRequestOrigin.DOWNLOAD_COMPLETION -> autoTranslateEnabled
    }
}
