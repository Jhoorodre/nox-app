package eu.kanade.tachiyomi.ui.browse.novel

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import eu.kanade.presentation.browse.components.BatchInstallLanguageSheet
import eu.kanade.presentation.browse.components.BatchInstallProgressBanner
import eu.kanade.presentation.browse.components.BatchInstallSummaryDialog
import eu.kanade.presentation.browse.components.BatchUninstallConfirmDialog
import eu.kanade.presentation.browse.components.batchInstallConcurrencyLimit
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.more.settings.screen.browse.ExtensionStoresScreen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_cancel
import tachiyomi.i18n.action_filter
import tachiyomi.i18n.empty_screen
import tachiyomi.i18n.ext_install_all_menu
import tachiyomi.i18n.ext_uninstall_all_menu
import tachiyomi.i18n.extensionStores
import tachiyomi.i18n.label_extensions
import tachiyomi.i18n.no_results_found
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.i18n.action_search_for_extension

@Composable
fun novelsTab(
    viewModel: NovelsViewModel,
): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val batchProgress by viewModel.batchProgress.collectAsState()
    val batchSummary by viewModel.batchSummary.collectAsState()
    val selectionMode by viewModel.selectionMode.collectAsState()
    val selectedPluginIds by viewModel.selectedPluginIds.collectAsState()
    val installedCount by viewModel.installedCategoryCount.collectAsState()
    var showBatchSheet by remember { mutableStateOf(false) }
    var showUninstallAllConfirm by remember { mutableStateOf(false) }
    var showUninstallSelectedConfirm by remember { mutableStateOf(false) }
    var initialRefreshTriggered by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!initialRefreshTriggered && state.available.isEmpty() && !state.isRefreshing) {
            initialRefreshTriggered = true
            viewModel.refresh()
        }
    }

    return TabContent(
        titleRes = MR.strings.label_extensions,
        badgeNumber = state.updates.size.takeIf { it > 0 },
        searchEnabled = false,
        actions = listOf(
            AppBar.OverflowAction(
                title = stringResource(MR.strings.extensionStores),
                onClick = { navigator.push(ExtensionStoresScreen()) },
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.action_filter),
                onClick = {
                    navigator.push(
                        eu.kanade.tachiyomi.ui.browse.extension.ExtensionFilterScreen(
                            eu.kanade.tachiyomi.ui.browse.extension.ExtensionFilterType.NOVEL,
                        ),
                    )
                },
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.ext_install_all_menu),
                enabled = batchProgress == null,
                onClick = { showBatchSheet = true },
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.ext_uninstall_all_menu),
                enabled = installedCount > 0 && batchProgress == null,
                onClick = { showUninstallAllConfirm = true },
            ),
            AppBar.OverflowAction(
                title = if (selectionMode) "Sair da seleção múltipla" else "Selecionar várias",
                onClick = { viewModel.toggleSelectionMode() },
            ),
        ),
        content = { contentPadding, _ ->
            val layoutDirection = LocalLayoutDirection.current
            PullRefresh(
                refreshing = state.isRefreshing,
                onRefresh = { viewModel.refresh() },
                enabled = !state.isLoading,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val isBrowseTabActive = cafe.adriel.voyager.navigator.tab.LocalTabNavigator.current.current.key ==
                        eu.kanade.tachiyomi.ui.browse.BrowseTab.key
                    BackHandler(enabled = isBrowseTabActive && searchQuery != null) {
                        viewModel.search(null)
                    }

                    when {
                        state.isLoading -> LoadingScreen(Modifier.padding(contentPadding))
                        state.isEmpty && state.availableRepos.isEmpty() && searchQuery.isNullOrBlank() -> {
                            EmptyScreen(
                                stringRes = MR.strings.empty_screen,
                                modifier = Modifier.padding(contentPadding),
                                actions = listOf(
                                    EmptyScreenAction(
                                        stringRes = MR.strings.extensionStores,
                                        icon = Icons.Outlined.Settings,
                                        onClick = { navigator.push(ExtensionStoresScreen()) },
                                    ),
                                ),
                            )
                        }
                        else -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(
                                        start = contentPadding.calculateStartPadding(layoutDirection),
                                        top = contentPadding.calculateTopPadding(),
                                        end = contentPadding.calculateEndPadding(layoutDirection),
                                    ),
                            ) {
                                eu.kanade.presentation.components.SourcesSearchBox(
                                    searchQuery = searchQuery,
                                    onChangeSearchQuery = viewModel::search,
                                    placeholderText = stringResource(MR.strings.action_search_for_extension),
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp,
                                        vertical = 8.dp,
                                    ),
                                )
                                val activeProgress = batchProgress
                                if (activeProgress != null) {
                                    BatchInstallProgressBanner(
                                        progress = activeProgress,
                                        onCancel = viewModel::cancelBatchInstall,
                                    )
                                }
                                if (selectionMode) {
                                    val selectedUpdCount = state.updates.count { it.plugin.id in selectedPluginIds }
                                    val selectedInstCount = state.available.count { it.plugin.id in selectedPluginIds }
                                    val selectedRemCount = (state.updates + state.installed).count { it.plugin.id in selectedPluginIds }
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 4.dp),
                                        shape = MaterialTheme.shapes.medium,
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = "${selectedPluginIds.size} sel.",
                                                style = MaterialTheme.typography.labelLarge,
                                                modifier = Modifier.weight(1f),
                                            )
                                            androidx.compose.material3.TextButton(onClick = viewModel::selectAllFiltered) {
                                                Text("Todas")
                                            }
                                            if (selectedInstCount > 0) {
                                                androidx.compose.material3.Button(
                                                    onClick = { viewModel.installSelectedExtensions(batchInstallConcurrencyLimit(context)) },
                                                ) { Text("Instalar ($selectedInstCount)") }
                                            }
                                            if (selectedUpdCount > 0) {
                                                androidx.compose.material3.Button(
                                                    onClick = { viewModel.updateSelectedExtensions(batchInstallConcurrencyLimit(context)) },
                                                ) { Text("Atualizar ($selectedUpdCount)") }
                                            }
                                            if (selectedRemCount > 0) {
                                                androidx.compose.material3.TextButton(
                                                    onClick = { showUninstallSelectedConfirm = true },
                                                ) { Text("Desinstalar ($selectedRemCount)", color = MaterialTheme.colorScheme.error) }
                                            }
                                            androidx.compose.material3.TextButton(onClick = viewModel::clearSelection) {
                                                Text("Limpar")
                                            }
                                        }
                                    }
                                }
                                if (showBatchSheet) {
                                    val languageGroups = remember(state.available, context) {
                                        viewModel.availableLanguageGroups(context)
                                    }
                                    BatchInstallLanguageSheet(
                                        languageGroups = languageGroups,
                                        onConfirmLanguages = { langs ->
                                            viewModel.installExtensionsByLanguages(langs, batchInstallConcurrencyLimit(context))
                                        },
                                        onDismiss = { showBatchSheet = false },
                                    )
                                }
                                if (showUninstallAllConfirm) {
                                    BatchUninstallConfirmDialog(
                                        categoryLabel = "Light Novel",
                                        count = installedCount,
                                        onConfirm = viewModel::uninstallAllExtensions,
                                        onDismiss = { showUninstallAllConfirm = false },
                                    )
                                }
                                if (showUninstallSelectedConfirm) {
                                    BatchUninstallConfirmDialog(
                                        categoryLabel = "Light Novel",
                                        count = selectedPluginIds.size,
                                        titleOverride = "Desinstalar extensões selecionadas?",
                                        onConfirm = viewModel::uninstallSelectedExtensions,
                                        onDismiss = { showUninstallSelectedConfirm = false },
                                    )
                                }
                                batchSummary?.let { summary ->
                                    BatchInstallSummaryDialog(
                                        summary = summary,
                                        onRetryFailed = {
                                            viewModel.retryFailedBatchInstall(batchInstallConcurrencyLimit(context))
                                        },
                                        onDismiss = viewModel::dismissBatchSummary,
                                    )
                                }
                                state.localDevConflict?.let { conflictPlugin ->
                                    androidx.compose.material3.AlertDialog(
                                        onDismissRequest = viewModel::dismissLocalDevConflict,
                                        title = { Text(text = "Conflito de origem") },
                                        text = {
                                            Text(
                                                text = "Já existe uma versão local/de desenvolvimento instalada para \"${conflictPlugin.name}\". " +
                                                    "Remova manualmente a versão local primeiro antes de instalar a versão oficial do repositório.",
                                            )
                                        },
                                        confirmButton = {
                                            androidx.compose.material3.TextButton(onClick = viewModel::dismissLocalDevConflict) {
                                                Text(text = "Entendi")
                                            }
                                        },
                                    )
                                }
                                val listContentPadding = PaddingValues(
                                    bottom = contentPadding.calculateBottomPadding(),
                                )
                                if (state.isEmpty && state.availableRepos.isEmpty()) {
                                    EmptyScreen(
                                        stringRes = MR.strings.no_results_found,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(listContentPadding),
                                    )
                                } else {
                                    Box(modifier = Modifier.weight(1f)) {
                                        NovelsScreen(
                                            state = state,
                                            contentPadding = listContentPadding,
                                            searchQuery = searchQuery,
                                            selectionMode = selectionMode,
                                            selectedIds = selectedPluginIds,
                                            onToggleSelect = viewModel::togglePluginSelection,
                                            onInstallExtension = viewModel::installExtension,
                                            onUninstallExtension = viewModel::uninstallExtension,
                                            onUpdateExtension = viewModel::updateExtension,
                                            onUpdateAll = { viewModel.updateAllExtensions(batchInstallConcurrencyLimit(context)) },
                                            batchInProgress = batchProgress != null,
                                            onSelectRepo = viewModel::selectRepo,
                                            onToggleGroupByRepo = viewModel::toggleGroupByRepo,
                                            onOpenWebView = { plugin ->
                                                if (plugin.site.isNotBlank()) {
                                                    navigator.push(
                                                        WebViewScreen(
                                                            url = plugin.site,
                                                            initialTitle = plugin.name,
                                                        ),
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    state.syncError?.let { errorMsg ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            shape = MaterialTheme.shapes.medium,
                            tonalElevation = 4.dp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(contentPadding)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = errorMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = viewModel::dismissSyncError) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(MR.strings.action_cancel),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
