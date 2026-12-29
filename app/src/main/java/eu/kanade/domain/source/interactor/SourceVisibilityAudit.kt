package eu.kanade.domain.source.interactor

import androidx.compose.runtime.Immutable
import eu.kanade.domain.source.model.ContentRating
import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.novel.model.NovelExtension
import eu.kanade.tachiyomi.source.TelegramSource
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.model.Source
import tachiyomi.source.local.LocalAnimeSource
import tachiyomi.source.local.LocalSource
import eu.kanade.tachiyomi.source.Source as CatalogSource

@Immutable
data class HiddenSourcesSummary(
    val byLanguage: Int = 0,
    val byDisabled: Int = 0,
    val byContentRating: Int = 0,
) {
    val totalHidden: Int get() = byLanguage + byDisabled + byContentRating
    val byFilters: Int get() = byLanguage + byDisabled
    val hasFilterHidden: Boolean get() = byFilters > 0
}

enum class SourceVisibilityReason {
    VISIBLE,
    HIDDEN_BY_CONTENT_RATING,
    HIDDEN_BY_DISABLED,
    HIDDEN_BY_LANGUAGE,
    MISSING_FROM_SOURCE_MANAGER,
}

data class SourceAuditEntry(
    val pkgName: String,
    val sourceId: Long,
    val name: String,
    val lang: String,
    val category: SourceFilterCategory,
    val isNsfw: Boolean,
    val reason: SourceVisibilityReason,
)

data class SourceVisibilityReport(
    val entries: List<SourceAuditEntry>,
    val missingFromSourceManagerCount: Int,
    val hiddenByCategory: Map<SourceFilterCategory, HiddenSourcesSummary>,
)

internal fun isBuiltInSourceId(id: Long): Boolean =
    id == LocalSource.ID || id == LocalAnimeSource.ID || id == TelegramSource.ID

internal fun computeHiddenSourcesSummary(
    categorySources: List<Source>,
    enabledLanguages: Set<String>,
    disabledSources: Set<String>,
    allowsNsfw: Boolean,
    nsfwSourceIds: Set<Long>,
): HiddenSourcesSummary {
    var byRating = 0
    var byDisabled = 0
    var byLanguage = 0
    for (src in categorySources.distinctBy { it.id }) {
        if (isBuiltInSourceId(src.id)) continue
        when {
            !allowsNsfw && src.id in nsfwSourceIds -> byRating++
            src.id.toString() in disabledSources -> byDisabled++
            !SourceLanguageMatcher.matchesInstalledSource(src.lang, enabledLanguages) -> byLanguage++
        }
    }
    return HiddenSourcesSummary(
        byLanguage = byLanguage,
        byDisabled = byDisabled,
        byContentRating = byRating,
    )
}

internal fun resolveAllowsNsfw(ratingOrdinal: Int, preferences: SourcePreferences): Boolean {
    return ContentRating.entries.getOrElse(ratingOrdinal) {
        preferences.contentRatingValue()
    }.allowsNsfw
}

private object NoxSourceAuditLogger

internal fun auditInstalledVsRegistered(
    installedExtensions: List<Extension.Installed>,
    installedNovelExtensions: List<NovelExtension.Installed>,
    registeredSources: List<CatalogSource>,
    preferences: SourcePreferences,
): SourceVisibilityReport {
    val registeredIds = registeredSources.mapTo(HashSet()) { it.id }
    val allowsNsfw = preferences.contentRatingValue().allowsNsfw
    val entries = ArrayList<SourceAuditEntry>()

    for (ext in installedExtensions) {
        val cat = if (ext.isAnime) SourceFilterCategory.ANIME else SourceFilterCategory.MANGA
        val langs = preferences.installedSourceLanguages(cat).get()
        val disabled = preferences.disabledSourcesFor(cat).get()
        for (src in ext.sources) {
            val effectiveId = if (ext.isAnime && src.id >= 0L) {
                AnimeHttpSource.toAnimeSourceId(src.id)
            } else {
                src.id
            }
            val reason = when {
                effectiveId !in registeredIds && src.id !in registeredIds ->
                    SourceVisibilityReason.MISSING_FROM_SOURCE_MANAGER
                !allowsNsfw && ext.isNsfw ->
                    SourceVisibilityReason.HIDDEN_BY_CONTENT_RATING
                effectiveId.toString() in disabled || src.id.toString() in disabled ->
                    SourceVisibilityReason.HIDDEN_BY_DISABLED
                !SourceLanguageMatcher.matchesInstalledSource(src.lang, langs) ->
                    SourceVisibilityReason.HIDDEN_BY_LANGUAGE
                else -> SourceVisibilityReason.VISIBLE
            }
            entries += SourceAuditEntry(
                pkgName = ext.pkgName,
                sourceId = effectiveId,
                name = src.name,
                lang = src.lang,
                category = cat,
                isNsfw = ext.isNsfw,
                reason = reason,
            )
        }
    }

    for (ext in installedNovelExtensions) {
        val langs = preferences.installedSourceLanguages(SourceFilterCategory.NOVEL).get()
        val disabled = preferences.disabledSourcesFor(SourceFilterCategory.NOVEL).get()
        for (src in ext.sources) {
            val reason = when {
                src.id !in registeredIds -> SourceVisibilityReason.MISSING_FROM_SOURCE_MANAGER
                src.id.toString() in disabled -> SourceVisibilityReason.HIDDEN_BY_DISABLED
                !SourceLanguageMatcher.matchesInstalledSource(src.lang, langs) ->
                    SourceVisibilityReason.HIDDEN_BY_LANGUAGE
                else -> SourceVisibilityReason.VISIBLE
            }
            entries += SourceAuditEntry(
                pkgName = ext.plugin.id,
                sourceId = src.id,
                name = src.name,
                lang = src.lang,
                category = SourceFilterCategory.NOVEL,
                isNsfw = false,
                reason = reason,
            )
        }
    }

    val missingCount = entries.count { it.reason == SourceVisibilityReason.MISSING_FROM_SOURCE_MANAGER }
    if (missingCount > 0) {
        val missingNames = entries
            .filter { it.reason == SourceVisibilityReason.MISSING_FROM_SOURCE_MANAGER }
            .joinToString { "${it.pkgName}#${it.sourceId}(${it.name})" }
        NoxSourceAuditLogger.logcat(LogPriority.WARN) {
            "[NoxSourceAudit] MISSING_FROM_SOURCE_MANAGER=$missingCount: $missingNames"
        }
    } else {
        NoxSourceAuditLogger.logcat(LogPriority.INFO) {
            "[NoxSourceAudit] AUDIT_OK installedSources=${entries.size} missing=0 " +
                "hiddenRating=${entries.count { it.reason == SourceVisibilityReason.HIDDEN_BY_CONTENT_RATING }} " +
                "hiddenDisabled=${entries.count { it.reason == SourceVisibilityReason.HIDDEN_BY_DISABLED }} " +
                "hiddenLang=${entries.count { it.reason == SourceVisibilityReason.HIDDEN_BY_LANGUAGE }}"
        }
    }

    val hiddenByCategory = listOf(
        SourceFilterCategory.MANGA,
        SourceFilterCategory.ANIME,
        SourceFilterCategory.NOVEL,
    ).associateWith { cat ->
        val catEntries = entries.filter { it.category == cat }
        HiddenSourcesSummary(
            byLanguage = catEntries.count { it.reason == SourceVisibilityReason.HIDDEN_BY_LANGUAGE },
            byDisabled = catEntries.count { it.reason == SourceVisibilityReason.HIDDEN_BY_DISABLED },
            byContentRating = catEntries.count { it.reason == SourceVisibilityReason.HIDDEN_BY_CONTENT_RATING },
        )
    }

    return SourceVisibilityReport(
        entries = entries,
        missingFromSourceManagerCount = missingCount,
        hiddenByCategory = hiddenByCategory,
    )
}
