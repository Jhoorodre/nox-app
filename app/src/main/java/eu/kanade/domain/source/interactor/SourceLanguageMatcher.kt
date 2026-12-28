package eu.kanade.domain.source.interactor

import eu.kanade.tachiyomi.util.system.LocaleHelper

object SourceLanguageMatcher {
    const val ALL_WILDCARD = "*"
    const val MULTI_OFF_SENTINEL = "__multi_off__"

    /**
     * Checks whether an installed source/addon matches the user's selected language filter.
     * Supports:
     * - `"*"` wildcard (matches everything — default for Streaming)
     * - Canonical BCP-47 matching (`pt-BR`, `pt` / `pt-PT`, `en`, `es`, etc.)
     * - Explicit `extraSupportedLangs` so multilingual extensions advertising PT-BR match PT-BR even when `all` is off
     * - Generic `all` (Multi) matching when `"all"` is enabled and not explicitly turned off via [MULTI_OFF_SENTINEL]
     */
    fun matchesInstalledSource(
        sourceLang: String,
        enabledLanguages: Set<String>,
        extraSupportedLangs: Set<String> = emptySet(),
    ): Boolean {
        if (ALL_WILDCARD in enabledLanguages) return true
        if (enabledLanguages.none { it != MULTI_OFF_SENTINEL }) return false

        val multiExplicitlyOff = MULTI_OFF_SENTINEL in enabledLanguages
        val enabledCanon = enabledLanguages
            .asSequence()
            .filter { it != MULTI_OFF_SENTINEL && it != ALL_WILDCARD }
            .map { LocaleHelper.canonicalizeLanguageCode(it) }
            .filter { it.isNotBlank() }
            .toSet()

        if (enabledCanon.isEmpty()) return false

        val canon = LocaleHelper.canonicalizeLanguageCode(sourceLang)
        if (canon in enabledCanon) {
            if (canon == "all" && multiExplicitlyOff) return false
            return true
        }

        // Multilingual extension exposing explicit sub-languages (e.g. "pt-BR" inside an "all" extension)
        if (extraSupportedLangs.any { LocaleHelper.canonicalizeLanguageCode(it) in enabledCanon }) {
            return true
        }

        return false
    }

    /**
     * Normalizes stored language selections into a clean canonical set (preserving sentinels).
     */
    fun canonicalizeSet(values: Set<String>): Set<String> {
        return values.mapNotNull { raw ->
            when (raw) {
                ALL_WILDCARD, MULTI_OFF_SENTINEL -> raw
                else -> LocaleHelper.canonicalizeLanguageCode(raw).takeIf { it.isNotBlank() }
            }
        }.toSet()
    }

    /**
     * Toggles a single language code cleanly while handling `"*"` expansion and explicit `"all"` disabling.
     */
    fun toggleLanguage(
        current: Set<String>,
        language: String,
        availableLanguages: Set<String> = emptySet(),
    ): Set<String> {
        val targetCanon = LocaleHelper.canonicalizeLanguageCode(language)
        if (targetCanon.isBlank()) return current

        val expanded = if (ALL_WILDCARD in current) {
            canonicalizeSet(availableLanguages).filterNot { it == ALL_WILDCARD || it == MULTI_OFF_SENTINEL }.toSet()
        } else {
            canonicalizeSet(current)
        }
        val wasEnabled = targetCanon in expanded && !(targetCanon == "all" && MULTI_OFF_SENTINEL in expanded)
        val cleaned = expanded.filterNot { it == targetCanon || it == ALL_WILDCARD }.toMutableSet()

        if (wasEnabled) {
            if (targetCanon == "all") cleaned.add(MULTI_OFF_SENTINEL)
        } else {
            cleaned.add(targetCanon)
            if (targetCanon == "all") cleaned.remove(MULTI_OFF_SENTINEL)
        }
        return cleaned
    }
}
