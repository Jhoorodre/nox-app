package eu.kanade.tachiyomi.ui.browse.feed

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.feed.FeedPreferences
import eu.kanade.domain.feed.FeedSection
import eu.kanade.domain.feed.FeedSectionKind
import eu.kanade.domain.feed.SavedSearch
import eu.kanade.domain.feed.SourceFilterSerializer
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.ui.browse.source.browse.SourceFilterDialog
import eu.kanade.presentation.browse.FeedScreen
import eu.kanade.presentation.browse.components.SourceIcon
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import tachiyomi.domain.source.interactor.GetRemoteManga
import tachiyomi.i18n.MR
import tachiyomi.i18n.action_add
import tachiyomi.i18n.action_cancel
import tachiyomi.i18n.action_close
import tachiyomi.i18n.action_move_down
import tachiyomi.i18n.action_move_up
import tachiyomi.i18n.feed
import tachiyomi.i18n.feed_add_advanced
import tachiyomi.i18n.feed_add_section
import tachiyomi.i18n.feed_customize_hint
import tachiyomi.i18n.feed_empty_sources
import tachiyomi.i18n.feed_manage_title
import tachiyomi.i18n.feed_media_hint
import tachiyomi.i18n.feed_saved_search_hint
import tachiyomi.i18n.feed_sources_hint
import tachiyomi.i18n.feed_sources_title
import tachiyomi.i18n.feed_use_sources
import tachiyomi.i18n.latest
import tachiyomi.i18n.popular
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.icons.FlagEmoji
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.i18n.action_delete
import tachiyomi.i18n.action_edit
import tachiyomi.i18n.action_save
import tachiyomi.i18n.feed_add_row
import tachiyomi.i18n.feed_configure_filters
import tachiyomi.i18n.feed_custom_filter_active
import tachiyomi.i18n.feed_custom_sections_header
import tachiyomi.i18n.feed_edit_row
import tachiyomi.i18n.feed_kind_latest
import tachiyomi.i18n.feed_kind_popular
import tachiyomi.i18n.feed_kind_saved
import tachiyomi.i18n.feed_kind_search
import tachiyomi.i18n.feed_no_saved_searches_hint
import tachiyomi.i18n.feed_quick_sources_title
import tachiyomi.i18n.feed_rows_order_hint
import tachiyomi.i18n.feed_rows_order_title
import tachiyomi.i18n.feed_save_filter_toggle
import tachiyomi.i18n.feed_saved_custom_fallback
import tachiyomi.i18n.feed_section_saved_prefix
import tachiyomi.i18n.feed_section_saved_search_prefix
import tachiyomi.i18n.pref_feed_timeout
import tachiyomi.i18n.saved_search_name

@Composable
fun feedTab(
    media: String,
    isActive: Boolean = true,
    feedViewModel: FeedViewModel? = null,
): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val viewModel = feedViewModel ?: viewModel<FeedViewModel>()
    val state by viewModel.state.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val availableSources by viewModel.availableSources.collectAsState()
    var popular by rememberSaveable { mutableStateOf(false) }
    // Held by the ViewModel: the tab content can be recomposed or recreated right after the click,
    // which used to drop a local `remember` state before the sheet was ever composed.
    val showConfig by viewModel.configVisible.collectAsState()
    val showAdd by viewModel.addVisible.collectAsState()

    // Observed, not derived from the feed state: editing a switch must update the sheet even
    // though the feed itself is only reloaded when the sheet closes.
    val rawSections by viewModel.rawSections.collectAsState()
    val showSavedSearches by viewModel.showSavedSearches.collectAsState()
    val timeoutSeconds by viewModel.feedTimeoutSeconds.collectAsState()
    val sections = remember(rawSections, media, showSavedSearches) { viewModel.sectionsFor(media) }

    LaunchedEffect(media, popular, isActive) {
        if (isActive) {
            viewModel.load(media, popular)
        }
    }

    LaunchedEffect(showSavedSearches) {
        if (isActive) {
            viewModel.refreshVisibility(media, popular)
        }
    }

    val layoutDirection = LocalLayoutDirection.current
    val tab = TabContent(
        titleRes = MR.strings.feed,
        searchEnabled = true,
        content = { contentPadding, _ ->
            val isBrowseTabActive = cafe.adriel.voyager.navigator.tab.LocalTabNavigator.current.current.key ==
                eu.kanade.tachiyomi.ui.browse.BrowseTab.key
            BackHandler(enabled = isBrowseTabActive && searchQuery != null) {
                viewModel.search(null)
            }

            Column(
                modifier = Modifier.padding(
                    top = contentPadding.calculateTopPadding(),
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                ),
            ) {
                val isConfigured = (state as? FeedViewModel.State.Success)?.isConfigured == true
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!isConfigured) {
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                            SegmentedButton(
                                selected = !popular,
                                onClick = { popular = false },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            ) {
                                Text(stringResource(MR.strings.latest))
                            }
                            SegmentedButton(
                                selected = popular,
                                onClick = { popular = true },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            ) {
                                Text(stringResource(MR.strings.popular))
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(MR.strings.feed_customize_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    IconButton(onClick = {
                        viewModel.setConfigVisible(true)
                        viewModel.refreshSources(media)
                    }) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = stringResource(MR.strings.feed_manage_title),
                        )
                    }
                }
                FeedScreen(
                    state = state,
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()),
                    onRefresh = { viewModel.load(media, popular, forceRefresh = true) },
                    onLoadMore = { viewModel.loadMore() },
                    onOpenSource = { sourceId -> navigator.push(BrowseSourceScreen(sourceId, null)) },
                    onOpenManga = { navigator.push(MangaScreen(it.id, true)) },
                    onOpenSection = { section ->
                        navigator.push(
                            BrowseSourceScreen(
                                sourceId = section.sourceId,
                                listingQuery = section.listingQuery(),
                                savedSearchId = section.savedSearchId,
                            ),
                        )
                    },
                    onConfigure = {
                        viewModel.setConfigVisible(true)
                        viewModel.refreshSources(media)
                    },
                    onUseEnabledSources = { viewModel.useEnabledSources(media) },
                    onRetryRow = { rowKey -> viewModel.retryRow(rowKey, media, popular) },
                )
            }
        },
    )

    if (showConfig) {
        FeedConfigSheet(
            media = media,
            sources = availableSources,
            sections = sections,
            timeoutSeconds = timeoutSeconds.coerceIn(
                FeedPreferences.ALLOWED_TIMEOUT_SECONDS.first(),
                FeedPreferences.ALLOWED_TIMEOUT_SECONDS.last(),
            ),
            onTimeoutChange = { viewModel.setFeedTimeoutSeconds(it) },
            onDismiss = { viewModel.setConfigVisible(false) },
            onAddQuickSource = { source, kind -> viewModel.addSection(source, kind) },
            onUpdateSection = { updated -> viewModel.updateSection(updated) },
            onRemoveSection = { sectionId -> viewModel.removeSection(sectionId, media) },
            onAddAdvanced = { viewModel.setAddVisible(true) },
            onMove = { sectionId, delta ->
                viewModel.moveSection(sectionId, delta, media)
            },
        )
    }

    if (showAdd) {
        AddFeedSectionDialog(
            sources = availableSources,
            savedSearchesForSource = { sourceId -> viewModel.savedSearchesForSource(sourceId) },
            getSourceFilters = viewModel::getSourceFilters,
            onDismiss = { viewModel.setAddVisible(false) },
            onConfirmCustomFilter = { source, name, query, filters, saveReusable ->
                viewModel.addCustomFilteredSection(source, name, query, filters, saveReusable)
                viewModel.setAddVisible(false)
            },
            onConfirm = { source, kind, query, savedSearch ->
                if (kind == FeedSectionKind.SAVED_SEARCH && savedSearch != null) {
                    viewModel.addSavedSearchSection(source, savedSearch)
                } else {
                    viewModel.addSection(source, kind, query)
                }
                viewModel.setAddVisible(false)
            },
        )
    }

    return tab
}

@Composable
private fun FeedHeader(
    onConfigure: () -> Unit,
    onUseEnabledSources: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(MR.strings.feed_customize_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onConfigure) {
            Icon(imageVector = Icons.Outlined.Tune, contentDescription = stringResource(MR.strings.feed_manage_title))
        }
        TextButton(onClick = onUseEnabledSources) {
            Text(text = stringResource(MR.strings.feed_use_sources))
        }
    }
}

@Composable
private fun FeedConfigSheet(
    media: String,
    sources: List<FeedViewModel.AvailableSource>,
    sections: List<FeedSection>,
    timeoutSeconds: Int,
    onTimeoutChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onAddQuickSource: (FeedViewModel.AvailableSource, FeedSectionKind) -> Unit,
    onUpdateSection: (FeedSection) -> Unit,
    onRemoveSection: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onAddAdvanced: () -> Unit,
) {
    val sourcesById = remember(sources) { sources.associateBy { it.id } }
    var editingSection by remember { mutableStateOf<FeedSection?>(null) }

    editingSection?.let { target ->
        EditFeedSectionDialog(
            section = target,
            onDismiss = { editingSection = null },
            onSave = { updated ->
                onUpdateSection(updated)
                editingSection = null
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            Text(
                text = stringResource(MR.strings.feed_rows_order_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = 12.dp),
            )
            Text(
                text = stringResource(MR.strings.feed_rows_order_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
            )
            Spacer(modifier = Modifier.height(8.dp))

            // Timeout selector (Issue #104 - 01.1)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.padding.medium, vertical = 4.dp),
            ) {
                Text(
                    text = "${stringResource(MR.strings.pref_feed_timeout)}: ${timeoutSeconds}s",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    items(FeedPreferences.ALLOWED_TIMEOUT_SECONDS, key = { it }) { sec ->
                        FilterChip(
                            selected = timeoutSeconds == sec,
                            onClick = { onTimeoutChange(sec) },
                            label = { Text("${sec}s") },
                        )
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(top = 6.dp))

            LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                // Every FeedSection is keyed by its own unique persistent `section.id` so
                // multiple rows from the same extension (Latest, Popular, Saved search, Filter)
                // stay visible and independently reorderable/editable/deletable.
                if (sections.isNotEmpty()) {
                    itemsIndexed(sections, key = { _, section -> "row_${section.id}" }) { index, section ->
                        val available = sourcesById[section.sourceId]
                        val flag = FlagEmoji.getEmojiLangFlag(available?.source?.lang.orEmpty())
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = if (flag.isNotBlank()) "$flag ${section.sourceName}" else section.sourceName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = section.label(),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingContent = {
                                val liveSource = available?.source
                                if (liveSource != null) {
                                    SourceIcon(source = liveSource, modifier = Modifier.size(32.dp))
                                } else {
                                    Text(
                                        text = FlagEmoji.getEmojiLangFlag(""),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onMove(section.id, -1) },
                                        enabled = index > 0,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.KeyboardArrowUp,
                                            contentDescription = stringResource(MR.strings.action_move_up),
                                        )
                                    }
                                    IconButton(
                                        onClick = { onMove(section.id, 1) },
                                        enabled = index < sections.lastIndex,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.KeyboardArrowDown,
                                            contentDescription = stringResource(MR.strings.action_move_down),
                                        )
                                    }
                                    IconButton(
                                        onClick = { editingSection = section },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = stringResource(MR.strings.action_edit),
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRemoveSection(section.id) },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = stringResource(MR.strings.action_delete),
                                        )
                                    }
                                }
                            },
                        )
                        HorizontalDivider()
                    }
                }

                item(key = "quick_sources_header") {
                    Text(
                        text = stringResource(MR.strings.feed_quick_sources_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = 10.dp),
                    )
                }

                if (sources.isEmpty()) {
                    item(key = "no_sources_hint") {
                        Text(
                            text = stringResource(MR.strings.feed_empty_sources),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(MaterialTheme.padding.medium),
                        )
                    }
                } else {
                    items(sources, key = { "src_${it.id}" }) { source ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = "${FlagEmoji.getEmojiLangFlag(source.source?.lang.orEmpty())} ${source.name}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                val count = sections.count { it.sourceId == source.id }
                                Text(if (count > 0) "${source.media} · $count linha(s) no Feed" else source.media)
                            },
                            leadingContent = {
                                val liveSource = source.source
                                if (liveSource != null) {
                                    SourceIcon(source = liveSource, modifier = Modifier.size(28.dp))
                                } else {
                                    Text(
                                        text = FlagEmoji.getEmojiLangFlag(""),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (source.supportsLatest) {
                                        TextButton(
                                            onClick = { onAddQuickSource(source, FeedSectionKind.LATEST) },
                                        ) {
                                            Text("+ ${stringResource(MR.strings.feed_kind_latest)}")
                                        }
                                    }
                                    TextButton(
                                        onClick = { onAddQuickSource(source, FeedSectionKind.POPULAR) },
                                    ) {
                                        Text("+ ${stringResource(MR.strings.feed_kind_popular)}")
                                    }
                                }
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.padding.medium, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                TextButton(onClick = onAddAdvanced) {
                    Icon(imageVector = Icons.Outlined.Add, contentDescription = null)
                    Text(text = stringResource(MR.strings.feed_add_row))
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text(text = stringResource(MR.strings.action_close))
                }
            }
            Text(
                text = stringResource(MR.strings.feed_media_hint, media),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
            )
        }
    }
}

@Composable
private fun EditFeedSectionDialog(
    section: FeedSection,
    onDismiss: () -> Unit,
    onSave: (FeedSection) -> Unit,
) {
    var kind by remember(section.id) { mutableStateOf(section.kind) }
    var displayName by remember(section.id) { mutableStateOf(section.savedSearchName.orEmpty()) }
    var query by remember(section.id) { mutableStateOf(section.query) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(MR.strings.feed_edit_row)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = section.sourceName, style = MaterialTheme.typography.titleMedium)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    FeedSectionKind.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = kind == option,
                            onClick = { kind = option },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = FeedSectionKind.entries.size,
                            ),
                        ) {
                            Text(
                                text = option.label(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (kind == FeedSectionKind.SAVED_SEARCH || kind == FeedSectionKind.SEARCH) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text(stringResource(MR.strings.saved_search_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(stringResource(MR.strings.feed_saved_search_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            val canSave = when (kind) {
                FeedSectionKind.SEARCH -> query.isNotBlank() || section.filtersJson.isNotBlank()
                else -> true
            }
            Button(
                onClick = {
                    onSave(
                        section.copy(
                            kind = kind,
                            query = if (kind == FeedSectionKind.SEARCH || kind == FeedSectionKind.SAVED_SEARCH) query.trim() else "",
                            savedSearchName = if (kind == FeedSectionKind.SAVED_SEARCH) displayName.trim().ifBlank { null } else section.savedSearchName,
                        ),
                    )
                },
                enabled = canSave,
            ) {
                Text(text = stringResource(MR.strings.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}

@Composable
private fun AddFeedSectionDialog(
    sources: List<FeedViewModel.AvailableSource>,
    savedSearchesForSource: (Long) -> List<SavedSearch>,
    getSourceFilters: (Long) -> FilterList,
    onDismiss: () -> Unit,
    onConfirmCustomFilter: (FeedViewModel.AvailableSource, String, String, FilterList, Boolean) -> Unit,
    onConfirm: (FeedViewModel.AvailableSource, FeedSectionKind, String, SavedSearch?) -> Unit,
) {
    var selected by remember { mutableStateOf<FeedViewModel.AvailableSource?>(null) }
    var kind by remember { mutableStateOf(FeedSectionKind.LATEST) }
    var query by remember { mutableStateOf("") }
    var customFilterName by remember { mutableStateOf("") }
    var selectedSaved by remember { mutableStateOf<SavedSearch?>(null) }
    var configureCustomFilter by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var sourceFilters by remember(selected?.id) {
        mutableStateOf(selected?.let { getSourceFilters(it.id) } ?: FilterList(emptyList()))
    }
    var saveCustomAsReusable by remember { mutableStateOf(true) }
    val customFilterSummary = remember(sourceFilters, selected?.id) {
        val s = selected ?: return@remember ""
        val json = SourceFilterSerializer.serialize(sourceFilters, getSourceFilters(s.id))
        SourceFilterSerializer.summarize(json)
    }

    if (showFilterSheet && selected != null) {
        SourceFilterDialog(
            onDismissRequest = { showFilterSheet = false },
            filters = sourceFilters,
            onReset = {
                val fresh = getSourceFilters(selected!!.id)
                sourceFilters = fresh
            },
            onFilter = {
                configureCustomFilter = true
                showFilterSheet = false
            },
            onUpdate = { updated -> sourceFilters = FilterList(updated.toList()) },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(MR.strings.feed_add_section)) },
        text = {
            if (selected == null) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                ) {
                    items(sources, key = { it.id }) { source ->
                        ListItem(
                            headlineContent = { Text(source.name) },
                            supportingContent = { Text(source.media) },
                            modifier = Modifier.clickable {
                                selected = source
                                selectedSaved = null
                                configureCustomFilter = false
                            },
                        )
                    }
                }
            } else {
                val savedList = remember(selected?.id) { savedSearchesForSource(selected!!.id) }
                val hasFilters = remember(selected?.id) { getSourceFilters(selected!!.id).isNotEmpty() }
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                    Text(text = selected!!.name, style = MaterialTheme.typography.titleMedium)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        FeedSectionKind.entries.forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = kind == option,
                                onClick = {
                                    kind = option
                                    configureCustomFilter = false
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = FeedSectionKind.entries.size,
                                ),
                            ) {
                                Text(
                                    text = option.label(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (kind == FeedSectionKind.SEARCH) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text(stringResource(MR.strings.feed_saved_search_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (hasFilters) {
                            TextButton(onClick = { showFilterSheet = true }) {
                                Icon(imageVector = Icons.Outlined.Tune, contentDescription = null)
                                Text(text = stringResource(MR.strings.feed_configure_filters))
                            }
                            if (customFilterSummary.isNotBlank()) {
                                Text(
                                    text = stringResource(MR.strings.feed_custom_filter_active, customFilterSummary),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    } else if (kind == FeedSectionKind.SAVED_SEARCH) {
                        if (hasFilters) {
                            Button(
                                onClick = {
                                    configureCustomFilter = true
                                    selectedSaved = null
                                    showFilterSheet = true
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(imageVector = Icons.Outlined.Tune, contentDescription = null)
                                Text(text = stringResource(MR.strings.feed_configure_filters))
                            }
                            if (configureCustomFilter || customFilterSummary.isNotBlank()) {
                                OutlinedTextField(
                                    value = customFilterName,
                                    onValueChange = { customFilterName = it },
                                    label = { Text(stringResource(MR.strings.saved_search_name)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    label = { Text(stringResource(MR.strings.feed_saved_search_hint)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (customFilterSummary.isNotBlank()) {
                                    Text(
                                        text = stringResource(MR.strings.feed_custom_filter_active, customFilterSummary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(MR.strings.feed_save_filter_toggle),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Switch(
                                        checked = saveCustomAsReusable,
                                        onCheckedChange = { saveCustomAsReusable = it },
                                    )
                                }
                            }
                        }
                        if (savedList.isEmpty() && !hasFilters) {
                            Text(
                                text = stringResource(MR.strings.feed_no_saved_searches_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (savedList.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp),
                            ) {
                                items(savedList, key = { it.id }) { saved ->
                                    val filterSummary = remember(saved.filtersJson) {
                                        SourceFilterSerializer.summarize(saved.filtersJson)
                                    }
                                    val isChosen = !configureCustomFilter && selectedSaved?.id == saved.id
                                    ListItem(
                                        headlineContent = { Text(saved.name) },
                                        supportingContent = {
                                            val desc = buildString {
                                                if (saved.query.isNotBlank()) append("\"${saved.query}\"")
                                                if (filterSummary.isNotBlank()) {
                                                    if (isNotEmpty()) append(" · ")
                                                    append(filterSummary)
                                                }
                                            }
                                            if (desc.isNotBlank()) Text(desc)
                                        },
                                        leadingContent = {
                                            androidx.compose.material3.RadioButton(
                                                selected = isChosen,
                                                onClick = {
                                                    configureCustomFilter = false
                                                    selectedSaved = saved
                                                },
                                            )
                                        },
                                        modifier = Modifier.clickable {
                                            configureCustomFilter = false
                                            selectedSaved = saved
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val usesCustom = (kind == FeedSectionKind.SAVED_SEARCH && configureCustomFilter && selectedSaved == null) ||
                (kind == FeedSectionKind.SEARCH && customFilterSummary.isNotBlank())
            val canConfirm = selected != null && when (kind) {
                FeedSectionKind.SEARCH -> query.isNotBlank() || customFilterSummary.isNotBlank()
                FeedSectionKind.SAVED_SEARCH -> selectedSaved != null ||
                    (configureCustomFilter && (customFilterSummary.isNotBlank() || query.isNotBlank()))
                else -> true
            }
            Button(
                onClick = {
                    val source = selected ?: return@Button
                    if (usesCustom) {
                        onConfirmCustomFilter(source, customFilterName, query, sourceFilters, saveCustomAsReusable)
                    } else {
                        onConfirm(source, kind, query.trim(), selectedSaved)
                    }
                },
                enabled = canConfirm,
            ) {
                Text(text = stringResource(MR.strings.action_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}

@Composable
private fun FeedSectionKind.label(): String = when (this) {
    FeedSectionKind.LATEST -> stringResource(MR.strings.feed_kind_latest)
    FeedSectionKind.POPULAR -> stringResource(MR.strings.feed_kind_popular)
    FeedSectionKind.SEARCH -> stringResource(MR.strings.feed_kind_search)
    FeedSectionKind.SAVED_SEARCH -> stringResource(MR.strings.feed_kind_saved)
}

@Composable
private fun FeedSection.label(): String = when (kind) {
    FeedSectionKind.LATEST -> stringResource(MR.strings.feed_kind_latest)
    FeedSectionKind.POPULAR -> stringResource(MR.strings.feed_kind_popular)
    FeedSectionKind.SEARCH -> "${stringResource(MR.strings.feed_kind_search)}: $query"
    FeedSectionKind.SAVED_SEARCH -> {
        val targetName = savedSearchName?.takeIf { it.isNotBlank() }
            ?: query.ifBlank { stringResource(MR.strings.feed_saved_custom_fallback) }
        if (filtersJson.isNotBlank() && filtersJson != "[]") {
            stringResource(MR.strings.feed_section_saved_prefix, targetName)
        } else {
            stringResource(MR.strings.feed_section_saved_search_prefix, targetName)
        }
    }
}

private fun FeedSection.listingQuery(): String? = when (kind) {
    FeedSectionKind.LATEST -> GetRemoteManga.QUERY_LATEST
    FeedSectionKind.POPULAR -> GetRemoteManga.QUERY_POPULAR
    FeedSectionKind.SEARCH -> query
    FeedSectionKind.SAVED_SEARCH -> query.takeIf { it.isNotBlank() }
}
