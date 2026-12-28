package eu.kanade.domain.source.interactor

import eu.kanade.domain.source.model.SourceFilterCategory
import eu.kanade.domain.source.service.SourcePreferences
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.source.model.Source

class ToggleSource(
    private val preferences: SourcePreferences,
) {

    fun await(
        source: Source,
        enable: Boolean = isEnabled(source.id, inferCategory(source)),
        category: SourceFilterCategory = inferCategory(source),
    ) {
        await(source.id, enable, category)
    }

    fun await(
        sourceId: Long,
        enable: Boolean = isEnabled(sourceId, SourceFilterCategory.MANGA),
        category: SourceFilterCategory = SourceFilterCategory.MANGA,
    ) {
        preferences.disabledSourcesFor(category).getAndSet { disabled ->
            if (enable) disabled.minus("$sourceId") else disabled.plus("$sourceId")
        }
    }

    fun await(
        sourceIds: List<Long>,
        enable: Boolean,
        category: SourceFilterCategory = SourceFilterCategory.MANGA,
    ) {
        val transformedSourceIds = sourceIds.map { it.toString() }
        preferences.disabledSourcesFor(category).getAndSet { disabled ->
            if (enable) disabled.minus(transformedSourceIds) else disabled.plus(transformedSourceIds)
        }
    }

    private fun isEnabled(sourceId: Long, category: SourceFilterCategory): Boolean {
        return sourceId.toString() in preferences.disabledSourcesFor(category).get()
    }

    private fun inferCategory(source: Source): SourceFilterCategory = when {
        source.isAnime -> SourceFilterCategory.ANIME
        source.isNovel -> SourceFilterCategory.NOVEL
        else -> SourceFilterCategory.MANGA
    }
}
