package eu.kanade.presentation.browse.components

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.theme.LocalNoxSecondaryAccent
import eu.kanade.presentation.theme.pickReadableForeground
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_cancel
import tachiyomi.i18n.action_ok
import tachiyomi.i18n.ext_batch_install_all_languages
import tachiyomi.i18n.ext_batch_install_empty
import tachiyomi.i18n.ext_batch_install_lang_count
import tachiyomi.i18n.ext_batch_install_retry
import tachiyomi.i18n.ext_batch_install_selected_action
import tachiyomi.i18n.ext_batch_install_sheet_subtitle
import tachiyomi.i18n.ext_batch_install_sheet_title
import tachiyomi.i18n.ext_install_all_done_title
import tachiyomi.i18n.ext_install_all_progress
import tachiyomi.i18n.ext_install_all_summary
import tachiyomi.i18n.ext_uninstall_all_confirm
import tachiyomi.i18n.ext_uninstall_all_confirm_single
import tachiyomi.i18n.ext_uninstall_all_menu
import tachiyomi.i18n.ext_uninstall_all_title
import tachiyomi.presentation.core.i18n.stringResource

data class BatchInstallProgress(
    val total: Int,
    val completed: Int,
    val failed: Int,
    val currentName: String,
    val modeLabel: String = "Instalação",
    val skipped: Int = 0,
    val retryingName: String? = null,
) {
    val pending: Int get() = (total - completed - failed - skipped).coerceAtLeast(0)
}

data class BatchInstallSummary(
    val installed: Int,
    val failed: Int,
    val canRetry: Boolean = false,
    val modeLabel: String = "Instalação",
    val failedNames: List<String> = emptyList(),
    val skipped: Int = 0,
    val cancelled: Boolean = false,
    val skippedNames: List<String> = emptyList(),
)

data class BatchInstallLanguageGroup(
    val langCode: String,
    val displayName: String,
    val count: Int,
)

fun batchInstallConcurrencyLimit(context: Context): Int {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    return if (am?.isLowRamDevice == true) 2 else 3
}

/**
 * Groups available (not yet installed) extensions by language, ignoring duplicates by [idSelector]
 * and preserving the caller's media/repo/NSFW/enabled-language filtering.
 */
fun <T> buildBatchLanguageGroups(
    available: List<T>,
    idSelector: (T) -> String,
    langSelector: (T) -> String,
    displayNameProvider: (String) -> String,
): List<BatchInstallLanguageGroup> {
    return available
        .distinctBy(idSelector)
        .groupBy { langSelector(it).ifBlank { "all" } }
        .map { (lang, list) ->
            BatchInstallLanguageGroup(
                langCode = lang,
                displayName = displayNameProvider(lang),
                count = list.size,
            )
        }
        .sortedWith(compareByDescending<BatchInstallLanguageGroup> { it.count }.thenBy { it.displayName.lowercase() })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchInstallLanguageSheet(
    languageGroups: List<BatchInstallLanguageGroup>,
    onConfirmLanguages: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val secondaryAccent = LocalNoxSecondaryAccent.current
    val onSecondaryAccent = pickReadableForeground(secondaryAccent)
    var selectedLanguages by remember(languageGroups) {
        mutableStateOf(
            if (languageGroups.size == 1) {
                setOf(languageGroups.first().langCode)
            } else {
                emptySet()
            },
        )
    }

    val totalAvailable = remember(languageGroups) { languageGroups.sumOf { it.count } }
    val allSelected = languageGroups.isNotEmpty() && selectedLanguages.size == languageGroups.size
    val selectedCount = remember(languageGroups, selectedLanguages) {
        languageGroups.filter { it.langCode in selectedLanguages }.sumOf { it.count }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(MR.strings.ext_batch_install_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(MR.strings.ext_batch_install_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (languageGroups.isEmpty()) {
                Text(
                    text = stringResource(MR.strings.ext_batch_install_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                }
            } else {
                // Master "All enabled languages" toggle
                Surface(
                    onClick = {
                        selectedLanguages = if (allSelected) {
                            emptySet()
                        } else {
                            languageGroups.map { it.langCode }.toSet()
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = if (allSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
                    },
                    border = if (allSelected) {
                        BorderStroke(1.dp, secondaryAccent.copy(alpha = 0.6f))
                    } else {
                        null
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = allSelected,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = secondaryAccent,
                                checkmarkColor = onSecondaryAccent,
                            ),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(MR.strings.ext_batch_install_all_languages),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(MR.strings.ext_batch_install_lang_count, totalAvailable),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(languageGroups, key = { it.langCode }) { group ->
                        val checked = group.langCode in selectedLanguages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedLanguages = if (checked) {
                                        selectedLanguages - group.langCode
                                    } else {
                                        selectedLanguages + group.langCode
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = secondaryAccent,
                                    checkmarkColor = onSecondaryAccent,
                                ),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = group.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(MR.strings.ext_batch_install_lang_count, group.count),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (checked) secondaryAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(MR.strings.action_cancel))
                    }
                    Button(
                        onClick = {
                            if (selectedLanguages.isNotEmpty()) {
                                onConfirmLanguages(selectedLanguages)
                                onDismiss()
                            }
                        },
                        enabled = selectedCount > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = secondaryAccent,
                            contentColor = onSecondaryAccent,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = stringResource(MR.strings.ext_batch_install_selected_action, selectedCount),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BatchInstallProgressBanner(
    progress: BatchInstallProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val secondaryAccent = LocalNoxSecondaryAccent.current
    val fraction = (progress.completed + progress.failed + progress.skipped).toFloat() / progress.total.coerceAtLeast(1)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, secondaryAccent.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val skippedPart = if (progress.skipped > 0) " · ${progress.skipped} pulada(s)" else ""
                    Text(
                        text = "${progress.modeLabel} em lote · ${progress.completed}/${progress.total} ok · ${progress.failed} falha(s)$skippedPart · ${progress.pending} pendente(s)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = secondaryAccent,
                    )
                    val subtitle = progress.retryingName?.takeIf { it.isNotBlank() }?.let { "Tentando novamente: $it" }
                        ?: progress.currentName
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(
                    onClick = onCancel,
                    colors = ButtonDefaults.textButtonColors(contentColor = secondaryAccent),
                ) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
            }
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = secondaryAccent,
                trackColor = MaterialTheme.colorScheme.primaryContainer,
            )
        }
    }
}

@Composable
fun BatchInstallSummaryDialog(
    summary: BatchInstallSummary,
    onRetryFailed: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val secondaryAccent = LocalNoxSecondaryAccent.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (summary.cancelled) {
                    "${summary.modeLabel} em lote cancelada"
                } else {
                    "${summary.modeLabel} em lote concluída"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val skippedPart = if (summary.skipped > 0) " · ${summary.skipped} pulada(s)" else ""
                Text(
                    text = "${summary.installed} concluída(s) · ${summary.failed} falha(s)$skippedPart.",
                )
                if (summary.skippedNames.isNotEmpty()) {
                    Text(
                        text = "Puladas: ${summary.skippedNames.take(6).joinToString(", ")}${if (summary.skippedNames.size > 6) "…" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (summary.failedNames.isNotEmpty()) {
                    Text(
                        text = "Falhas: ${summary.failedNames.take(6).joinToString(", ")}${if (summary.failedNames.size > 6) "…" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = secondaryAccent),
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = if (summary.canRetry && summary.failed > 0 && onRetryFailed != null) {
            {
                TextButton(
                    onClick = {
                        onRetryFailed()
                        onDismiss()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = secondaryAccent),
                ) {
                    Text(text = stringResource(MR.strings.ext_batch_install_retry))
                }
            }
        } else {
            null
        },
    )
}

@Composable
fun BatchUninstallConfirmDialog(
    categoryLabel: String,
    count: Int,
    titleOverride: String? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = titleOverride ?: stringResource(MR.strings.ext_uninstall_all_title, categoryLabel))
        },
        text = {
            Text(
                text = if (count == 1) {
                    stringResource(MR.strings.ext_uninstall_all_confirm_single)
                } else {
                    stringResource(MR.strings.ext_uninstall_all_confirm, count)
                },
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(text = stringResource(MR.strings.ext_uninstall_all_menu), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}
