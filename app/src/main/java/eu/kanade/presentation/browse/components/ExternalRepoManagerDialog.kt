package eu.kanade.presentation.browse.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.theme.LocalNoxSecondaryAccent
import eu.kanade.presentation.theme.pickReadableForeground
import eu.kanade.tachiyomi.extension.external.ExternalEcosystemsBridge
import eu.kanade.tachiyomi.extension.external.ExternalRepoAddResult
import eu.kanade.tachiyomi.extension.external.ExternalRepoFormat
import eu.kanade.tachiyomi.extension.external.RegisteredExternalRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_cancel
import tachiyomi.i18n.ext_external_add_action
import tachiyomi.i18n.ext_external_auto_detect
import tachiyomi.i18n.ext_external_empty
import tachiyomi.i18n.ext_external_format_label
import tachiyomi.i18n.ext_external_menu
import tachiyomi.i18n.ext_external_subtitle
import tachiyomi.i18n.ext_external_title
import tachiyomi.i18n.ext_external_url_hint
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Option C minimalist unified external repository & add-on manager dialog
 * (Aniyomi redirect, Stremio / Nuvio HTTP, Nuvio JS, CloudStream `.cs3`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExternalRepoManagerDialog(
    onOpenAniyomiStores: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repos by ExternalEcosystemsBridge.repos.collectAsState()
    val secondaryAccent = LocalNoxSecondaryAccent.current
    val onSecondaryAccent = pickReadableForeground(secondaryAccent)

    var urlText by remember { mutableStateOf("") }
    var selectedFormat by remember { mutableStateOf<ExternalRepoFormat?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(MR.strings.ext_external_title),
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(MR.strings.ext_external_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = urlText,
                    onValueChange = {
                        urlText = it
                        statusMessage = null
                        isError = false
                    },
                    label = { Text(stringResource(MR.strings.ext_external_url_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(MR.strings.ext_external_format_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FilterChip(
                        selected = selectedFormat == null,
                        onClick = { selectedFormat = null },
                        label = { Text(stringResource(MR.strings.ext_external_auto_detect)) },
                    )
                    ExternalRepoFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = selectedFormat == fmt,
                            onClick = { selectedFormat = fmt },
                            label = { Text(fmt.badgeLabel) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = {
                        val trimmed = urlText.trim()
                        if (trimmed.isEmpty()) return@Button
                        isLoading = true
                        statusMessage = null
                        isError = false
                        scope.launch {
                            val res = runCatching {
                                withContext(Dispatchers.IO) {
                                    ExternalEcosystemsBridge.addOrAutoDetect(context, trimmed, selectedFormat)
                                }
                            }
                            isLoading = false
                            res.onSuccess { added ->
                                when (added) {
                                    is ExternalRepoAddResult.AniyomiRedirect -> {
                                        onDismiss()
                                        onOpenAniyomiStores(added.url)
                                    }
                                    is ExternalRepoAddResult.Stremio -> {
                                        urlText = ""
                                        statusMessage = "Stremio: ${added.record.name} (${added.record.itemCount})"
                                    }
                                    is ExternalRepoAddResult.Nuvio -> {
                                        urlText = ""
                                        statusMessage = "Nuvio JS: ${added.record.name} (${added.record.itemCount})"
                                    }
                                    is ExternalRepoAddResult.CloudStream -> {
                                        urlText = ""
                                        statusMessage = "CloudStream: ${added.record.name} (${added.record.itemCount})"
                                    }
                                }
                            }.onFailure { err ->
                                isError = true
                                statusMessage = err.message ?: "Failed to add repository"
                            }
                        }
                    },
                    enabled = !isLoading && urlText.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = secondaryAccent,
                        contentColor = onSecondaryAccent,
                    ),
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = onSecondaryAccent,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(stringResource(MR.strings.ext_external_add_action))
                }
                statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) MaterialTheme.colorScheme.error else secondaryAccent,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(6.dp))
                if (repos.isEmpty()) {
                    Text(
                        text = stringResource(MR.strings.ext_external_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(repos, key = { it.id }) { repo ->
                            ExternalRepoRow(
                                repo = repo,
                                onToggle = { enabled ->
                                    scope.launch(Dispatchers.IO) {
                                        ExternalEcosystemsBridge.setEnabled(context, repo.id, enabled)
                                    }
                                },
                                onDelete = {
                                    scope.launch(Dispatchers.IO) {
                                        ExternalEcosystemsBridge.removeRepo(context, repo.id)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}

@Composable
private fun ExternalRepoRow(
    repo: RegisteredExternalRepo,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val secondaryAccent = LocalNoxSecondaryAccent.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = repo.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = secondaryAccent.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = repo.format.badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = secondaryAccent,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        text = "${repo.itemCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = repo.enabled,
                onCheckedChange = onToggle,
            )
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = "Remove",
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
