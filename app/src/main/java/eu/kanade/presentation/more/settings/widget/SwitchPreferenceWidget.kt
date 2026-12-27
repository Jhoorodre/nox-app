package eu.kanade.presentation.more.settings.widget

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.PreviewLightDark
import eu.kanade.presentation.theme.TachiyomiPreviewTheme

@Composable
fun SwitchPreferenceWidget(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    checked: Boolean = false,
    enabled: Boolean = true,
    onCheckedChanged: (Boolean) -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val isDarkSurface = palette.surface.luminance() < 0.5f
    TextPreferenceWidget(
        modifier = modifier.alpha(if (enabled) 1f else 0.58f),
        title = title,
        subtitle = subtitle,
        icon = icon,
        widget = {
            // Adapted from Yōmotsu v0.24.0 (Apache-2.0): animated track color and thumb checkmark.
            val track = animateColorAsState(
                if (checked) palette.primary else palette.onSurface.copy(alpha = 0.12f),
                tween(180),
                label = "switchTrack",
            )
            val progress = animateFloatAsState(
                if (checked) 1f else 0f,
                tween(180),
                label = "switchMark",
            )
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = track.value,
                    uncheckedTrackColor = track.value,
                    checkedThumbColor = if (isDarkSurface) palette.tertiary else palette.onPrimary,
                    uncheckedThumbColor = palette.outline,
                    uncheckedBorderColor = palette.outline.copy(alpha = 0.6f),
                ),
                thumbContent = {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = if (isDarkSurface) palette.onTertiary else palette.primary,
                        modifier = Modifier.graphicsLayer {
                            alpha = progress.value
                            scaleX = 0.65f + 0.35f * progress.value
                            scaleY = scaleX
                            rotationZ = (progress.value - 1f) * 30f
                        },
                    )
                },
                modifier = Modifier.padding(start = TrailingWidgetBuffer),
            )
        },
        onPreferenceClick = if (enabled) ({ onCheckedChanged(!checked) }) else null,
    )
}

@PreviewLightDark
@Composable
private fun SwitchPreferenceWidgetPreview() {
    TachiyomiPreviewTheme {
        Surface {
            Column {
                SwitchPreferenceWidget(
                    title = "Text preference with icon",
                    subtitle = "Text preference summary",
                    icon = Icons.Filled.Preview,
                    checked = true,
                    onCheckedChanged = {},
                )
                SwitchPreferenceWidget(
                    title = "Text preference",
                    subtitle = "Text preference summary",
                    checked = false,
                    onCheckedChanged = {},
                )
                SwitchPreferenceWidget(
                    title = "Text preference no summary",
                    checked = false,
                    onCheckedChanged = {},
                )
                SwitchPreferenceWidget(
                    title = "Another text preference no summary",
                    checked = false,
                    onCheckedChanged = {},
                )
            }
        }
    }
}
