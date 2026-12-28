package eu.kanade.domain.source.interactor

import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import tachiyomi.core.common.preference.getAndSet

class ToggleLanguage(
    val preferences: SourcePreferences,
) {

    fun await(
        language: String,
        category: SourceFilterCategory = SourceFilterCategory.MANGA,
        availableLanguages: Set<String> = emptySet(),
    ) {
        preferences.installedSourceLanguages(category).getAndSet { enabled ->
            SourceLanguageMatcher.toggleLanguage(
                current = enabled,
                language = language,
                availableLanguages = availableLanguages,
            )
        }
    }
}
