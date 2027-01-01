package eu.kanade.domain.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.merge.model.ContentType
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Single source of truth for primary media category visibility across Android surfaces.
 * Invariant: at least one category is always visible (falls back to Manga if all flags are false).
 * Hiding a category never deletes underlying entries, chapters, progress, history, or downloads.
 */
data class MediaVisibility(
    val showMangas: Boolean = true,
    val showAnimes: Boolean = true,
    val showNovels: Boolean = true,
    val showStreaming: Boolean = true,
) {
    val visibleCount: Int
        get() = listOf(showMangas, showAnimes, showNovels, showStreaming).count { it }

    val visibleMediaKeys: List<String>
        get() = buildList {
            if (showMangas) add("Manga")
            if (showAnimes) add("Anime")
            if (showNovels) add("Novel")
            if (showStreaming) add("Streaming")
        }.ifEmpty { listOf("Manga") }

    val visibleFilterKeys: List<String>
        get() = buildList {
            if (showMangas) add("MANGA")
            if (showAnimes) add("ANIME")
            if (showNovels) add("NOVEL")
            if (showStreaming) add("STREAMING")
        }.ifEmpty { listOf("MANGA") }

    val visibleContentTypes: Set<ContentType>
        get() = buildSet {
            if (showMangas) add(ContentType.MANGA)
            if (showAnimes) add(ContentType.ANIME)
            if (showNovels) add(ContentType.NOVEL)
            if (showStreaming) add(ContentType.STREAMING)
        }.ifEmpty { setOf(ContentType.MANGA) }

    fun isVisible(contentType: ContentType): Boolean = when (contentType) {
        ContentType.MANGA -> showMangas
        ContentType.ANIME -> showAnimes
        ContentType.NOVEL -> showNovels
        ContentType.STREAMING -> showStreaming
        else -> true
    }

    fun isVisible(mediaType: Category.MediaType): Boolean = when (mediaType) {
        Category.MediaType.ALL -> true
        Category.MediaType.MANGA -> showMangas
        Category.MediaType.ANIME -> showAnimes
        Category.MediaType.NOVEL -> showNovels
        Category.MediaType.STREAMING -> showStreaming
    }

    fun isVisibleKey(key: String?): Boolean {
        if (key == null) return showMangas
        return when (key.trim().uppercase()) {
            "ALL", "TODOS" -> true
            "MANGA", "MANGAS", "MANGÁS" -> showMangas
            "ANIME", "ANIMES" -> showAnimes
            "NOVEL", "NOVELS", "LIGHT NOVEL", "LIGHT NOVELS" -> showNovels
            "STREAMING" -> showStreaming
            else -> showMangas
        }
    }

    /** Coerces a tab-level media key ("Manga" | "Anime" | "Novel" | "Streaming"). */
    fun coerceMediaKey(current: String?): String {
        val canonical = when (current?.trim()?.uppercase()) {
            "ANIME" -> "Anime"
            "NOVEL" -> "Novel"
            "STREAMING" -> "Streaming"
            else -> "Manga"
        }
        val visible = visibleMediaKeys
        return if (canonical in visible) canonical else visible.first()
    }

    /** Coerces a filter key ("ALL" | "MANGA" | "ANIME" | "NOVEL" | "STREAMING"). */
    fun coerceFilterKey(current: String?): String {
        val visible = visibleFilterKeys
        if (visible.size <= 1) return visible.first()
        val upper = current?.trim()?.uppercase() ?: "ALL"
        if (upper == "ALL") return "ALL"
        return if (upper in visible) upper else "ALL"
    }

    companion object {
        val ALL_VISIBLE = MediaVisibility(
            showMangas = true,
            showAnimes = true,
            showNovels = true,
            showStreaming = true,
        )

        fun fromHiddenFlags(
            hideMangas: Boolean,
            hideAnimes: Boolean,
            hideNovels: Boolean,
            hideStreaming: Boolean,
        ): MediaVisibility {
            val showM = !hideMangas
            val showA = !hideAnimes
            val showN = !hideNovels
            val showS = !hideStreaming
            return if (!showM && !showA && !showN && !showS) {
                MediaVisibility(showMangas = true, showAnimes = false, showNovels = false, showStreaming = false)
            } else {
                MediaVisibility(showMangas = showM, showAnimes = showA, showNovels = showN, showStreaming = showS)
            }
        }

        fun resolveContentTypeFilterKey(
            sourceId: Long,
            storedContentType: ContentType?,
            sourceManager: SourceManager,
        ): String {
            if (storedContentType == ContentType.STREAMING) return "STREAMING"
            if (storedContentType == ContentType.ANIME) return "ANIME"
            if (storedContentType == ContentType.NOVEL) return "NOVEL"
            val fastBucket = runCatching { sourceManager.getFastSourceBucket(sourceId) }.getOrNull()
            return when (fastBucket) {
                "Streaming" -> "STREAMING"
                "Anime" -> "ANIME"
                "Novel" -> "NOVEL"
                "Manga" -> "MANGA"
                else -> {
                    val source = runCatching { sourceManager.get(sourceId) }.getOrNull()
                    when {
                        source is eu.kanade.tachiyomi.animesource.AnimeSource ||
                            source?.javaClass?.name?.contains("anime", ignoreCase = true) == true -> "ANIME"
                        source is eu.kanade.tachiyomi.novelsource.NovelSource ||
                            source is eu.kanade.tachiyomi.source.INovelSource ||
                            source?.javaClass?.name?.contains("novel", ignoreCase = true) == true -> "NOVEL"
                        source?.javaClass?.name?.contains("streaming", ignoreCase = true) == true -> "STREAMING"
                        else -> storedContentType?.name ?: "MANGA"
                    }
                }
            }
        }

        fun contentTypeFromFilterKey(key: String): ContentType = when (key.trim().uppercase()) {
            "ANIME" -> ContentType.ANIME
            "NOVEL" -> ContentType.NOVEL
            "STREAMING" -> ContentType.STREAMING
            else -> ContentType.MANGA
        }
    }
}

fun UiPreferences.currentMediaVisibility(): MediaVisibility = MediaVisibility.fromHiddenFlags(
    hideMangas = hideMangas.get(),
    hideAnimes = hideAnimes.get(),
    hideNovels = hideNovels.get(),
    hideStreaming = hideStreaming.get(),
)

fun UiPreferences.mediaVisibilityFlow(): Flow<MediaVisibility> = combine(
    hideMangas.changes(),
    hideAnimes.changes(),
    hideNovels.changes(),
    hideStreaming.changes(),
) { hideM, hideA, hideN, hideS ->
    MediaVisibility.fromHiddenFlags(hideM, hideA, hideN, hideS)
}.distinctUntilChanged()

@Composable
fun rememberMediaVisibility(
    uiPreferences: UiPreferences = remember { Injekt.get<UiPreferences>() },
): State<MediaVisibility> {
    val flow = remember(uiPreferences) { uiPreferences.mediaVisibilityFlow() }
    val initial = remember(uiPreferences) { uiPreferences.currentMediaVisibility() }
    return flow.collectAsState(initial = initial)
}
