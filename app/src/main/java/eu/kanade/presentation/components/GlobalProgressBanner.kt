package eu.kanade.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.GlobalProgressBus
import tachiyomi.presentation.core.components.material.padding

/**
 * Adapted from Animetail #820 (81405e2a30, Apache-2.0): allow callers to pass a state lambda so
 * frequent library-job progress ticks only recompose this banner instead of the entire screen.
 */
@Composable
fun GlobalProgressBanner(
    stateProvider: () -> GlobalProgressBus.State?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val state = stateProvider() ?: return
    GlobalProgressBanner(state = state, modifier = modifier, compact = compact)
}

@Composable
fun GlobalProgressBanner(
    state: GlobalProgressBus.State,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = if (compact) 2.dp else 3.dp,
    ) {
        if (compact) {
            Column(
                modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                    val completed = state.completed
                    val total = state.total
                    if (completed != null && total != null) {
                        Text(
                            text = "$completed/$total",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (state.completed != null && state.total != null) {
                    LinearProgressIndicator(
                        progress = { state.completed.toFloat() / state.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            return@Surface
        }
        Column(
            modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.label,
                    style = MaterialTheme.typography.labelLarge,
                )
                val completed = state.completed
                val total = state.total
                if (completed != null && total != null) {
                    Text(
                        text = "$completed/$total",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.completed != null && state.total != null) {
                LinearProgressIndicator(
                    progress = { state.completed.toFloat() / state.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
