package eu.kanade.presentation.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.domain.ui.MediaVisibility
import tachiyomi.i18n.MR
import tachiyomi.i18n.all
import tachiyomi.i18n.browse_media_anime
import tachiyomi.i18n.browse_media_manga
import tachiyomi.i18n.browse_media_novel
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun MediaFilterChips(
    selectedMedia: String,
    onSelectMedia: (String) -> Unit,
    modifier: Modifier = Modifier,
    visibility: MediaVisibility = MediaVisibility.ALL_VISIBLE,
) {
    // Hide the redundant filter bar when only one media category is visible (no orphaned selector).
    if (visibility.visibleFilterKeys.size <= 1) return

    val allLabel = stringResource(MR.strings.all)
    val mangaLabel = stringResource(MR.strings.browse_media_manga)
    val animeLabel = stringResource(MR.strings.browse_media_anime)
    val novelLabel = stringResource(MR.strings.browse_media_novel)
    val fontScale = LocalDensity.current.fontScale

    val filters = buildList {
        add("ALL" to allLabel)
        if (visibility.showMangas) add("MANGA" to mangaLabel)
        if (visibility.showAnimes) add("ANIME" to animeLabel)
        if (visibility.showNovels) add("NOVEL" to novelLabel)
        if (visibility.showStreaming) add("STREAMING" to "Streaming")
    }

    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val activeContentColor = if (isDark) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    // Use horizontally scrollable FilterChips when there are 5 segments or elevated font scale
    // so "Light Novels" and "Streaming" never clip or truncate at 115%-200% accessibility scales.
    if (filters.size >= 5 || fontScale >= 1.15f) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            filters.forEach { (key, label) ->
                val isSelected = selectedMedia == key
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectMedia(key) },
                    modifier = Modifier.defaultMinSize(minHeight = 36.dp),
                    shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = activeContentColor,
                    ),
                    label = {
                        Text(
                            text = if (key == "NOVEL" && fontScale >= 1.5f) "Novels" else label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        return
    }

    SingleChoiceSegmentedButtonRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        filters.forEachIndexed { index, (key, label) ->
            val isSelected = selectedMedia == key
            SegmentedButton(
                selected = isSelected,
                onClick = { onSelectMedia(key) },
                modifier = Modifier.defaultMinSize(minHeight = 36.dp),
                shape = SegmentedButtonDefaults.itemShape(
                    index,
                    filters.size,
                ),
                icon = {},
                contentPadding = PaddingValues(horizontal = 6.dp),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    activeContentColor = activeContentColor,
                ),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
