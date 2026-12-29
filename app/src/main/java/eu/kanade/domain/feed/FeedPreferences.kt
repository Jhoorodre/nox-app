package eu.kanade.domain.feed

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import java.util.UUID

@Serializable
enum class FeedSectionKind {
    LATEST,
    POPULAR,
    SEARCH,
    SAVED_SEARCH,
}

/**
 * One configurable row of the discovery feed. The row is bound to a single source, mirroring
 * Komikku's feed management: the user picks the source, the kind of listing and, for saved
 * searches, the query.
 */
@Serializable
data class FeedSection(
    val id: String,
    val sourceId: Long,
    val sourceName: String,
    val media: String,
    val kind: FeedSectionKind,
    val query: String = "",
    val savedSearchId: String? = null,
    val savedSearchName: String? = null,
    val filtersJson: String = "",
)

/**
 * Persists the feed dashboard as a small JSON document. Keeping it in a single preference makes
 * add/remove/reorder atomic and avoids a schema migration for a purely user-interface feature.
 */
class FeedPreferences(
    private val preferenceStore: PreferenceStore,
) {

    val rawSections: Preference<String> = preferenceStore.getString(KEY, "")

    /**
     * Controls whether saved-search rows are displayed in the Feed tab.
     * Turning this off hides them visually without deleting stored searches.
     */
    val showSavedSearches: Preference<Boolean> = preferenceStore.getBoolean(KEY_SHOW_SAVED_SEARCHES, true)

    /**
     * Per-row Feed loading timeout in seconds (15..120, default 45s).
     */
    val feedTimeoutSeconds: Preference<Int> = preferenceStore.getInt(KEY_TIMEOUT_SECONDS, DEFAULT_TIMEOUT_SECONDS)

    fun effectiveTimeoutSeconds(): Int =
        feedTimeoutSeconds.get().coerceIn(ALLOWED_TIMEOUT_SECONDS.first(), ALLOWED_TIMEOUT_SECONDS.last())

    fun sections(): List<FeedSection> {
        val raw = rawSections.get()
        if (raw.isBlank()) return emptyList()
        val decoded = runCatching { json.decodeFromString<List<FeedSection>>(raw) }
            .getOrDefault(emptyList())
        var migrated = false
        val normalized = decoded.map { section ->
            if (section.id.isBlank()) {
                migrated = true
                section.copy(id = "migrated-${UUID.randomUUID()}")
            } else {
                section
            }
        }.distinctBy { it.id }
        if (migrated) {
            save(normalized)
        }
        return normalized
    }

    fun save(sections: List<FeedSection>) {
        val normalized = sections.map { section ->
            if (section.id.isBlank()) section.copy(id = UUID.randomUUID().toString()) else section
        }.distinctBy { it.id }
        rawSections.set(json.encodeToString(normalized))
    }

    fun add(section: FeedSection) {
        save(sections() + section)
    }

    fun remove(sectionId: String) {
        save(sections().filterNot { it.id == sectionId })
    }

    fun move(sectionId: String, delta: Int) = move(sectionId, delta, null)

    /**
     * Reorders a row by [delta] within [media] (when specified) so interleaved sections from
     * other media types never swallow a visible ↑/↓ tap.
     */
    fun move(sectionId: String, delta: Int, media: String?) {
        val current = sections().toMutableList()
        if (delta == 0 || current.isEmpty()) return
        if (media == null) {
            val index = current.indexOfFirst { it.id == sectionId }
            if (index < 0) return
            // Skip rows belonging to other media tabs even on the 2-arg overload (PR #107).
            val sameMedia = current.indices.filter { current[it].media == current[index].media }
            val target = sameMedia[(sameMedia.indexOf(index) + delta).coerceIn(0, sameMedia.lastIndex)]
            if (target == index) return
            val item = current[index]
            current[index] = current[target]
            current[target] = item
            save(current)
            return
        }
        val mediaIndices = current.indices.filter { current[it].media == media }
        val subIndex = mediaIndices.indexOfFirst { current[it].id == sectionId }
        if (subIndex < 0) return
        val subTarget = (subIndex + delta).coerceIn(0, mediaIndices.lastIndex)
        if (subTarget == subIndex) return
        val sourceGlobalIdx = mediaIndices[subIndex]
        val targetGlobalIdx = mediaIndices[subTarget]
        val item = current[sourceGlobalIdx]
        current[sourceGlobalIdx] = current[targetGlobalIdx]
        current[targetGlobalIdx] = item
        save(current)
    }

    fun replace(section: FeedSection) {
        save(sections().map { if (it.id == section.id) section else it })
    }

    companion object {
        const val KEY = "pref_feed_sections"
        const val KEY_SHOW_SAVED_SEARCHES = "pref_feed_show_saved_searches"
        const val KEY_TIMEOUT_SECONDS = "pref_feed_timeout_seconds"
        const val DEFAULT_TIMEOUT_SECONDS = 45
        val ALLOWED_TIMEOUT_SECONDS = listOf(15, 30, 45, 60, 90, 120)

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
