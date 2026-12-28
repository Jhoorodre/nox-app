package eu.kanade.presentation.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.browse.components.GlobalSearchCardRow
import eu.kanade.presentation.browse.components.GlobalSearchErrorResultItem
import eu.kanade.presentation.browse.components.GlobalSearchLoadingResultItem
import eu.kanade.presentation.browse.components.GlobalSearchResultItem
import eu.kanade.presentation.browse.components.GlobalSearchToolbar
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchItemResult
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchViewModel
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SourceFilter
import eu.kanade.tachiyomi.util.system.LocaleHelper
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.components.material.Scaffold

@Composable
fun GlobalSearchScreen(
    state: SearchViewModel.State,
    navigateUp: () -> Unit,
    onChangeSearchQuery: (String?) -> Unit,
    onSearch: (String) -> Unit,
    onChangeSearchFilter: (SourceFilter) -> Unit,
    onToggleResults: () -> Unit,
    getManga: @Composable (Manga) -> State<Manga>,
    onClickSource: (Source) -> Unit,
    onClickItem: (Manga) -> Unit,
    onLongClickItem: (Manga) -> Unit,
    onRetrySource: ((Source) -> Unit)? = null,
    onOpenExtensions: (() -> Unit)? = null,
    onOpenFilters: (() -> Unit)? = null,
    onSwitchToAllSources: (() -> Unit)? = null,
    onRetryAllFailed: (() -> Unit)? = null,
    onRetrySearch: (() -> Unit)? = null,
) {
    Scaffold(
        topBar = { scrollBehavior ->
            GlobalSearchToolbar(
                searchQuery = state.searchQuery,
                progress = state.progress,
                total = state.total,
                navigateUp = navigateUp,
                onChangeSearchQuery = onChangeSearchQuery,
                onSearch = onSearch,
                hideSourceFilter = false,
                sourceFilter = state.sourceFilter,
                onChangeSearchFilter = onChangeSearchFilter,
                onlyShowHasResults = state.onlyShowHasResults,
                onToggleResults = onToggleResults,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        val showOfflineEmpty = state.isOffline && state.items.isEmpty()
        val showNoInstalled = !showOfflineEmpty && state.totalInstalledCategorySources == 0
        val showNoEnabled = !showOfflineEmpty && !showNoInstalled && state.totalEnabledCategorySources == 0
        val showNoPinned = !showOfflineEmpty &&
            !showNoInstalled &&
            !showNoEnabled &&
            state.sourceFilter == SourceFilter.PinnedOnly &&
            state.pinnedCategorySourcesCount == 0 &&
            state.items.isEmpty()
        val showAllFailed = state.hasSearched &&
            !state.isSearching &&
            state.total > 0 &&
            state.failedCount == state.total
        val showNoResults = state.hasSearched &&
            !state.isSearching &&
            state.total > 0 &&
            state.failedCount == 0 &&
            state.successWithResultsCount == 0
        val showFilteredEmpty = state.hasSearched &&
            !state.isSearching &&
            state.onlyShowHasResults &&
            state.filteredItems.isEmpty() &&
            state.items.isNotEmpty() &&
            !showAllFailed &&
            !showNoResults

        when {
            showOfflineEmpty -> {
                GlobalSearchStateCard(
                    contentPadding = paddingValues,
                    icon = Icons.Outlined.CloudOff,
                    title = "Sem conexão com a internet.",
                    message = "Verifique sua conexão e tente novamente.",
                    primaryLabel = if (onRetrySearch != null) "Tentar novamente" else null,
                    onPrimary = onRetrySearch,
                )
            }
            showNoInstalled -> {
                GlobalSearchStateCard(
                    contentPadding = paddingValues,
                    icon = Icons.Outlined.Extension,
                    title = "Nenhuma fonte instalada nesta categoria.",
                    message = "Instale extensões para pesquisar nesta categoria.",
                    primaryLabel = if (onOpenExtensions != null) "Abrir Extensões" else null,
                    onPrimary = onOpenExtensions,
                )
            }
            showNoEnabled -> {
                GlobalSearchStateCard(
                    contentPadding = paddingValues,
                    icon = Icons.Outlined.FilterList,
                    title = "Nenhuma fonte habilitada com os filtros atuais.",
                    message = "Ajuste os idiomas ou ative fontes nos filtros da categoria.",
                    primaryLabel = if (onOpenFilters != null) "Abrir filtros" else null,
                    onPrimary = onOpenFilters,
                )
            }
            showNoPinned -> {
                GlobalSearchStateCard(
                    contentPadding = paddingValues,
                    icon = Icons.Outlined.PushPin,
                    title = "Nenhuma fonte fixada nesta categoria.",
                    message = "Fixe fontes ou altere o filtro para pesquisar em todas as fontes habilitadas.",
                    primaryLabel = if (onSwitchToAllSources != null) "Pesquisar em Todas" else null,
                    onPrimary = onSwitchToAllSources,
                    secondaryLabel = if (onOpenFilters != null) "Abrir filtros" else null,
                    onSecondary = onOpenFilters,
                )
            }
            showNoResults -> {
                GlobalSearchStateCard(
                    contentPadding = paddingValues,
                    icon = Icons.Outlined.SearchOff,
                    title = "Nenhum resultado encontrado.",
                    message = buildString {
                        append("Pesquisado em ${state.total} fonte(s)")
                        val q = state.searchQuery?.trim().orEmpty()
                        if (q.isNotEmpty()) append(" para \"$q\"")
                        append(".")
                    },
                    primaryLabel = if (state.sourceFilter == SourceFilter.PinnedOnly && onSwitchToAllSources != null) {
                        "Pesquisar em Todas"
                    } else if (onRetrySearch != null) {
                        "Tentar novamente"
                    } else {
                        null
                    },
                    onPrimary = if (state.sourceFilter == SourceFilter.PinnedOnly && onSwitchToAllSources != null) {
                        onSwitchToAllSources
                    } else {
                        onRetrySearch
                    },
                    secondaryLabel = if (onOpenFilters != null) "Abrir filtros" else null,
                    onSecondary = onOpenFilters,
                )
            }
            showFilteredEmpty -> {
                GlobalSearchStateCard(
                    contentPadding = paddingValues,
                    icon = Icons.Outlined.SearchOff,
                    title = if (state.failedCount > 0) {
                        "Nenhum resultado nas fontes que responderam."
                    } else {
                        "Nenhum resultado encontrado."
                    },
                    message = if (state.failedCount > 0) {
                        "${state.failedCount} de ${state.total} fonte(s) falharam. Desative \"Há resultados\" para ver os detalhes."
                    } else {
                        "Nenhuma obra retornada com o filtro \"Há resultados\" ativo."
                    },
                    primaryLabel = if (state.failedCount > 0 && onRetryAllFailed != null) "Repetir falhas" else "Mostrar todas",
                    onPrimary = if (state.failedCount > 0 && onRetryAllFailed != null) onRetryAllFailed else onToggleResults,
                )
            }
            else -> {
                GlobalSearchContent(
                    items = state.filteredItems,
                    contentPadding = paddingValues,
                    getManga = getManga,
                    onClickSource = onClickSource,
                    onClickItem = onClickItem,
                    onLongClickItem = onLongClickItem,
                    onRetrySource = onRetrySource,
                    isOfflineBanner = state.isOffline && state.items.isNotEmpty(),
                    isSearchingBanner = state.isSearching,
                    progress = state.progress,
                    total = state.total,
                    failedCount = state.failedCount,
                    successWithResultsCount = state.successWithResultsCount,
                    showAllFailedHeader = showAllFailed,
                    onRetryAllFailed = onRetryAllFailed,
                    onRetrySearch = onRetrySearch,
                )
            }
        }
    }
}

@Composable
internal fun GlobalSearchStateCard(
    contentPadding: PaddingValues,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    message: String,
    primaryLabel: String? = null,
    onPrimary: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (primaryLabel != null && onPrimary != null) {
                Spacer(Modifier.height(4.dp))
                Button(onClick = onPrimary) {
                    Text(primaryLabel)
                }
            }
            if (secondaryLabel != null && onSecondary != null) {
                OutlinedButton(onClick = onSecondary) {
                    Text(secondaryLabel)
                }
            }
        }
    }
}

@Composable
internal fun GlobalSearchContent(
    items: Map<Source, SearchItemResult>,
    contentPadding: PaddingValues,
    getManga: @Composable (Manga) -> State<Manga>,
    onClickSource: (Source) -> Unit,
    onClickItem: (Manga) -> Unit,
    onLongClickItem: (Manga) -> Unit,
    fromSourceId: Long? = null,
    onRetrySource: ((Source) -> Unit)? = null,
    isOfflineBanner: Boolean = false,
    isSearchingBanner: Boolean = false,
    progress: Int = 0,
    total: Int = 0,
    failedCount: Int = 0,
    successWithResultsCount: Int = 0,
    showAllFailedHeader: Boolean = false,
    onRetryAllFailed: (() -> Unit)? = null,
    onRetrySearch: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
    ) {
        if (isOfflineBanner) {
            item(key = "gs_banner_offline") {
                GlobalSearchInlineBanner(
                    icon = Icons.Outlined.CloudOff,
                    text = "Sem conexão com a internet. Exibindo resultados já carregados.",
                    actionLabel = if (onRetrySearch != null) "Tentar novamente" else null,
                    onAction = onRetrySearch,
                    isError = true,
                )
            }
        }
        if (isSearchingBanner) {
            item(key = "gs_banner_searching") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Pesquisando fontes ($progress/$total)...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (showAllFailedHeader) {
            item(key = "gs_banner_all_failed") {
                GlobalSearchInlineBanner(
                    icon = Icons.Outlined.ErrorOutline,
                    text = "Todas as $total fonte(s) falharam ao responder. Verifique sua conexão ou tente novamente.",
                    actionLabel = if (onRetryAllFailed != null) "Tentar novamente" else null,
                    onAction = onRetryAllFailed,
                    isError = true,
                )
            }
        } else if (failedCount > 0 && successWithResultsCount > 0) {
            item(key = "gs_banner_partial_failed") {
                GlobalSearchInlineBanner(
                    icon = Icons.Outlined.ErrorOutline,
                    text = "$failedCount de $total fonte(s) falharam — exibindo resultados disponíveis.",
                    actionLabel = if (onRetryAllFailed != null) "Repetir falhas" else null,
                    onAction = onRetryAllFailed,
                    isError = false,
                )
            }
        }
        // The same source id can reach the map as two instances (installed and stub), which used to
        // crash the list with a duplicate key while scrolling.
        items.entries.distinctBy { it.key.id }.forEach { (source, result) ->
            item(key = source.id) {
                GlobalSearchResultItem(
                    title = fromSourceId?.let {
                        "▶ ${source.name}".takeIf { source.id == fromSourceId }
                    } ?: source.name,
                    subtitle = LocaleHelper.getLocalizedDisplayName(source.lang),
                    onClick = { onClickSource(source) },
                    modifier = Modifier.animateItem(),
                ) {
                    when (result) {
                        SearchItemResult.Loading -> {
                            GlobalSearchLoadingResultItem()
                        }
                        is SearchItemResult.Success -> {
                            GlobalSearchCardRow(
                                titles = result.result,
                                getManga = getManga,
                                onClick = onClickItem,
                                onLongClick = onLongClickItem,
                            )
                        }
                        is SearchItemResult.Error -> {
                            val err = result.throwable
                            val compat = err as? eu.kanade.tachiyomi.network.ExtensionCompatibilityException
                            GlobalSearchErrorResultItem(
                                message = compat?.friendlyMessage ?: err.message,
                                technicalDetail = compat?.technicalDetail,
                                onRetry = onRetrySource?.let { { it(source) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlobalSearchInlineBanner(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    isError: Boolean,
) {
    val bg = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = fg)
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = fg,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}
