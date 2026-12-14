package io.github.homura251.webshortcuts.ui

import android.net.Uri

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppChildFolderHeader
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderEntry
import io.github.homura251.webshortcuts.core.designsystem.widget.AppEmptyFolder
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSymbols
import io.github.homura251.webshortcuts.core.designsystem.widget.appBookmarkPlacement
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.ui.components.ExpressiveChoiceOption
import io.github.homura251.webshortcuts.ui.components.ExpressiveConnectedChoices
import io.github.homura251.webshortcuts.ui.components.ExpressiveFilterChip
import io.github.homura251.webshortcuts.ui.components.ExpressiveIconButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveLoading
import io.github.homura251.webshortcuts.ui.components.ExpressiveProgressBar
import io.github.homura251.webshortcuts.ui.components.ExpressiveSearchBar
import io.github.homura251.webshortcuts.ui.components.ExpressiveStatusPill
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveVisibility
import io.github.homura251.webshortcuts.ui.components.TonalCard
import io.github.homura251.webshortcuts.ui.components.TonalEmphasis
import io.github.homura251.webshortcuts.ui.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.theme.LayoutMode

// Parcelable keys cannot collide with arbitrary string bookmark IDs from a backup.
private fun collectionSectionKey(name: String): Uri = Uri.Builder()
    .scheme("webshortcuts-ui").authority("collection").appendPath(name).build()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookmarkCollection(
    state: HomeUiState,
    iconResolver: IconResolver,
    layoutMode: LayoutMode,
    onQueryChange: (String) -> Unit,
    onAdd: () -> Unit,
    onLayoutChange: (LayoutMode) -> Unit,
    onOpen: (BookmarkItem) -> Unit,
    onPin: (BookmarkItem) -> Unit,
    onEdit: (BookmarkItem) -> Unit,
    onRefresh: (BookmarkItem) -> Unit,
    onUpdateShortcut: (BookmarkItem) -> Unit,
    onDelete: (BookmarkItem) -> Unit,
    onClearRefreshSummary: () -> Unit,
    tagActions: TagActions = TagActions(),
    onShowTagFilter: () -> Unit = {},
    onShowSorting: () -> Unit = {},
    onImportLocal: () -> Unit = {},
    onSourceFilterChange: (SourceFilter) -> Unit = {},
    sortActions: SortActions = SortActions(),
    onOpenFolder: (FolderRoute) -> Unit = {},
    onCreateChildFolder: () -> Unit = {},
    onSortFolders: () -> Unit = {},
    onMoveBookmarks: () -> Unit = {},
    onMoveBookmarkToFolder: (String, String) -> Unit = { _, _ -> },
    onAddTagToBookmark: (String, String) -> Unit = { _, _ -> },
) {
    val locale = LocalConfiguration.current.locales[0]
    val filtered = remember(state.bookmarks, state.tags, state.query, state.tagFilter, state.sorting, state.sourceFilter, state.activeFolder, locale) {
        LibraryOrdering.bookmarks(LibrarySnapshot(state.bookmarks, state.tags), state.query, state.tagFilter, state.sorting, locale)
            .filter { state.activeFolder == null || it.folderId == state.activeFolder?.id }
            .filter {
                when (state.sourceFilter) {
                    SourceFilter.ALL -> true
                    SourceFilter.WEB -> !it.isLocal
                    SourceFilter.LOCAL -> it.isLocal
                }
            }
    }
    val orderedTags = remember(state.bookmarks, state.tags, state.sorting, locale) {
        LibraryOrdering.tags(LibrarySnapshot(state.bookmarks, state.tags), state.sorting, locale)
    }
    val grid = layoutMode == LayoutMode.GRID
    // Two narrow cells cannot accommodate enlarged text and both 48dp action targets.
    val columns = if (grid && LocalDensity.current.fontScale < 1.5f) 2 else 1
    val inlineOrder = state.reorder?.takeIf { it.inline && it.target == OrderTarget.BOOKMARKS }
    val displayed = remember(filtered, inlineOrder?.orderedIds) {
        if (inlineOrder == null) filtered else {
            val byId = filtered.associateBy { it.id }
            inlineOrder.orderedIds.mapNotNull(byId::get)
        }
    }
    val displayedIds = remember(displayed) { displayed.map { it.id } }
    val canDrag = displayed.isNotEmpty() && state.canNavigate
    val gridState = rememberLazyGridState()
    val drag = rememberBookmarkDragState(gridState, displayedIds, canDrag, inlineOrder, sortActions)
    val ungrouped = state.inFolder && state.activeFolder?.id == null
    val folderName = if (ungrouped) stringResource(R.string.folder_ungrouped)
        else state.activeFolder?.id?.let { id -> state.folders.firstOrNull { it.id == id }?.name }
    val scopedSearch = folderName != null && (state.query.isNotBlank() || state.tagFilter.active || state.sourceFilter != SourceFilter.ALL)
    val children = remember(state.folders, state.activeFolder, state.sorting, state.bookmarks, locale) {
        if (state.activeFolder?.id == null) emptyList()
        else LibraryOrdering.folders(LibrarySnapshot(state.bookmarks, state.tags, state.folders), state.sorting, locale)
            .filter { it.parentId == state.activeFolder?.id }
    }
    val folderCounts = remember(state.bookmarks) { LibraryOrdering.folderCounts(state.bookmarks) }
    val folderPaths = remember(state.folders) { LibraryFolders.displayPaths(state.folders) }
    val childCounts = remember(state.folders) { state.folders.groupingBy { it.parentId }.eachCount() }
    val scopeBookmarks = remember(state.bookmarks, state.activeFolder) {
        state.bookmarks.filter { state.activeFolder == null || it.folderId == state.activeFolder?.id }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        userScrollEnabled = inlineOrder == null,
        modifier = Modifier
            .widthIn(max = AppSpacing.contentMaxWidth)
            .fillMaxSize()
            .testTag("bookmark_collection")
            .bookmarkDragGestures(drag),
        contentPadding = PaddingValues(start = AppSpacing.page, end = AppSpacing.page, top = AppSpacing.micro, bottom = AppSpacing.content),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.related),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.related),
    ) {
        if (state.error != null) {
            item(key = collectionSectionKey("load_error"), span = { GridItemSpan(maxLineSpan) }) {
                ErrorNotice(state.error, title = stringResource(R.string.read_error_title))
            }
        }
        if (state.importingLocal) {
            item(key = collectionSectionKey("local_import"), span = { GridItemSpan(maxLineSpan) }) {
                TonalCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                    ExpressiveLoading(label = stringResource(R.string.local_document_importing))
                }
            }
        }
        if (!state.loading && state.error == null && state.activeFolder?.id != null) {
            item(key = collectionSectionKey("folder:children"), span = { GridItemSpan(maxLineSpan) }) {
                AppChildFolderHeader(enabled = state.canNavigate, onCreate = onCreateChildFolder, onSort = onSortFolders)
            }
            children.forEachIndexed { index, child ->
                item(key = collectionSectionKey("child-folder:${child.id}"), span = { GridItemSpan(maxLineSpan) }) {
                    AppFolderEntry(
                        title = child.name, count = folderCounts[child.id] ?: 0,
                        childCount = childCounts[child.id] ?: 0,
                        index = index, size = children.size, enabled = state.canNavigate,
                        onOpen = { onOpenFolder(FolderRoute(child.id)) },
                        modifier = Modifier.testTag("folder_open_${child.id}").libraryDropTarget(drag, "bookmark-folder-row:${child.id}") { bookmarkId -> onMoveBookmarkToFolder(bookmarkId, child.id) },
                    )
                }
            }
        }
        when {
            state.loading -> item(key = collectionSectionKey("loading"), span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 72.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ExpressiveLoading()
                    Text(stringResource(R.string.loading_bookmarks), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            state.bookmarks.isEmpty() && children.isEmpty() && state.error == null -> item(key = collectionSectionKey("empty"), span = { GridItemSpan(maxLineSpan) }) {
                if (folderName == null) EmptyBookmarks(onAdd, onImportLocal)
                else Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.related)) {
                    AppEmptyFolder(folderName, ungrouped)
                    ExpressiveTonalButton(onClick = onAdd, enabled = state.canNavigate) {
                        Text(stringResource(R.string.add_first_site))
                    }
                }
            }
            state.bookmarks.isNotEmpty() || children.isNotEmpty() -> {
                item(key = collectionSectionKey("search"), span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                    ) {
                        Box(Modifier.weight(1f)) {
                            ExpressiveSearchBar(
                                query = state.query,
                                onQueryChange = onQueryChange,
                                placeholder = stringResource(R.string.search_hint),
                                clearDescription = stringResource(R.string.clear_search),
                                enabled = !state.selectionMode && state.reorder == null,
                            )
                        }
                        run {
                            ExpressiveTonalIconButton(
                                onClick = onShowTagFilter,
                                enabled = !state.selectionMode && state.reorder == null,
                                highlighted = state.tagFilter.active,
                                modifier = Modifier.size(52.dp).testTag("open_tag_filter"),
                            ) {
                                Icon(AppSymbols.Label, stringResource(R.string.filter_tags))
                            }
                        }
                    }
                }
                item(key = collectionSectionKey("quick_organize"), span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.compact)) {
                        Text("长按网页，拖到文件夹或标签即可整理", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            state.folders.forEach { folder ->
                                ExpressiveFilterChip(
                                    selected = false,
                                    onClick = { onOpenFolder(FolderRoute(folder.id)) },
                                    label = { Text(folderPaths[folder.id].orEmpty(), maxLines = 1) },
                                    leadingIcon = { Icon(AppSymbols.Folder, null) },
                                    enabled = !state.selectionMode && state.reorder == null,
                                    modifier = Modifier.libraryDropTarget(drag, "quick-folder:${folder.id}", priority = 10) { bookmarkId ->
                                        onMoveBookmarkToFolder(bookmarkId, folder.id)
                                    }.testTag("quick_drop_folder_${folder.id}"),
                                )
                            }
                            orderedTags.forEach { tag ->
                                ExpressiveFilterChip(
                                    selected = tag.id in state.tagFilter.ids,
                                    onClick = { tagActions.toggleFilter(tag.id) },
                                    label = { Text(tag.name, maxLines = 1) },
                                    leadingIcon = { Icon(AppSymbols.Label, null) },
                                    enabled = !state.selectionMode && state.reorder == null,
                                    modifier = Modifier.libraryDropTarget(drag, "quick-tag:${tag.id}", priority = 10) { bookmarkId ->
                                        onAddTagToBookmark(bookmarkId, tag.id)
                                    }.testTag("quick_drop_tag_${tag.id}"),
                                )
                            }
                        }
                    }
                }
                item(key = collectionSectionKey("source_filters"), span = { GridItemSpan(maxLineSpan) }) {
                    val options = listOf(
                        ExpressiveChoiceOption(SourceFilter.ALL, stringResource(R.string.source_all), testTag = "source_filter_ALL"),
                        ExpressiveChoiceOption(SourceFilter.WEB, stringResource(R.string.source_web), testTag = "source_filter_WEB"),
                        ExpressiveChoiceOption(SourceFilter.LOCAL, stringResource(R.string.source_local), testTag = "source_filter_LOCAL"),
                    )
                    ExpressiveConnectedChoices(
                        options = options,
                        selected = state.sourceFilter,
                        onSelect = onSourceFilterChange,
                        enabled = !state.selectionMode && state.reorder == null,
                        fillWidth = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item(key = collectionSectionKey("intro"), span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (state.query.isNotBlank() || state.tagFilter.active || state.sourceFilter != SourceFilter.ALL) {
                                ExpressiveStatusPill(
                                    text = stringResource(R.string.filtered_count, filtered.size),
                                    icon = AppSymbols.Search,
                                    emphasis = TonalEmphasis.PRIMARY,
                                )
                            } else {
                                ExpressiveStatusPill(
                                    text = stringResource(R.string.bookmark_count, scopeBookmarks.count { !it.isLocal }),
                                    icon = AppSymbols.Language,
                                    emphasis = TonalEmphasis.SECONDARY,
                                )
                                val localCount = scopeBookmarks.count { it.isLocal }
                                if (localCount > 0) {
                                    ExpressiveStatusPill(
                                        text = stringResource(R.string.home_local_count, localCount),
                                        icon = AppSymbols.FolderOpen,
                                        emphasis = TonalEmphasis.TERTIARY,
                                    )
                                }
                            }
                        }
                        ExpressiveTonalIconButton(
                            onClick = onShowSorting,
                            enabled = !state.selectionMode && !state.transferBusy && !state.tagSaving && state.reorder == null,
                            modifier = Modifier.testTag("open_bookmark_sort"),
                        ) {
                            Icon(
                                AppSymbols.Sort,
                                stringResource(R.string.sort_current, sortLabel(state.sorting, OrderTarget.BOOKMARKS)),
                            )
                        }
                        ExpressiveTonalIconButton(
                            onClick = { onLayoutChange(if (grid) LayoutMode.LIST else LayoutMode.GRID) },
                            enabled = state.reorder == null,
                            highlighted = grid,
                            modifier = Modifier.testTag("layout_toggle"),
                        ) {
                            Icon(
                                if (grid) AppSymbols.ViewList else AppSymbols.GridView,
                                contentDescription = stringResource(if (grid) R.string.show_list else R.string.show_grid),
                            )
                        }
                    }
                }
                if (filtered.size >= 2 && !state.selectionMode) {
                    item(key = collectionSectionKey("drag_hint"), span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            stringResource(if (state.query.isNotBlank() || state.tagFilter.active || state.sourceFilter != SourceFilter.ALL)
                                R.string.long_press_sort_filtered_hint else R.string.long_press_sort_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (state.tagFilter.active) {
                    item(key = collectionSectionKey("tag_filters"), span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (state.tagFilter.untagged) {
                                ExpressiveFilterChip(
                                    selected = true,
                                    onClick = { tagActions.filter(TagFilter()) },
                                    label = { Text(stringResource(R.string.untagged), style = MaterialTheme.typography.labelMedium) },
                                    trailingIcon = { Icon(AppSymbols.Close, null, Modifier.size(16.dp)) },
                                    enabled = !state.selectionMode && state.reorder == null,
                                    modifier = Modifier.testTag("selected_untagged"),
                                )
                            }
                            orderedTags.filter { it.id in state.tagFilter.ids }.forEach { tag ->
                                ExpressiveFilterChip(
                                    selected = true,
                                    onClick = { tagActions.toggleFilter(tag.id) },
                                    label = { Text(tag.name, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                                    trailingIcon = { Icon(AppSymbols.Close, null, Modifier.size(16.dp)) },
                                    enabled = !state.selectionMode && state.reorder == null,
                                    modifier = Modifier.testTag("selected_filter_${tag.id}"),
                                )
                            }
                            ExpressiveTextButton(
                                onClick = { tagActions.filter(TagFilter()) },
                                enabled = !state.selectionMode && state.reorder == null,
                                modifier = Modifier.testTag("clear_tag_filters"),
                            ) {
                                Text(stringResource(R.string.clear_tag_filters))
                            }
                        }
                    }
                }
                if (state.selectionMode) {
                    item(key = collectionSectionKey("batch_tags"), span = { GridItemSpan(maxLineSpan) }) {
                        TonalCard(
                            emphasis = TonalEmphasis.SECONDARY,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                                verticalArrangement = Arrangement.spacedBy(AppSpacing.micro),
                            ) {
                                ExpressiveTonalButton(
                                    onClick = onMoveBookmarks,
                                    enabled = state.selectedIds.isNotEmpty() && !state.tagSaving && !state.folderSaving,
                                    modifier = Modifier.testTag("batch_move_folder"),
                                ) { Text(stringResource(R.string.folder_move)) }
                                ExpressiveTonalButton(
                                    onClick = { tagActions.editBatch(false) },
                                    enabled = state.selectedIds.isNotEmpty() && !state.tagSaving && !state.folderSaving,
                                    modifier = Modifier.testTag("batch_add_tags"),
                                ) {
                                    Icon(AppSymbols.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.add_tags))
                                }
                                ExpressiveTonalButton(
                                    onClick = { tagActions.editBatch(true) },
                                    enabled = state.selectedIds.isNotEmpty() && !state.tagSaving && !state.folderSaving,
                                    modifier = Modifier.testTag("batch_remove_tags"),
                                ) {
                                    Icon(AppSymbols.Remove, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.remove_tags))
                                }
                            }
                        }
                    }
                }
                if (state.refreshing || state.refreshSummary != null) {
                    item(key = collectionSectionKey("refresh_feedback"), span = { GridItemSpan(maxLineSpan) }) {
                        RefreshFeedback(state, onClearRefreshSummary)
                    }
                }
                if (filtered.isEmpty() && children.isEmpty() && folderName != null && !scopedSearch) {
                    item(key = collectionSectionKey("empty_folder"), span = { GridItemSpan(maxLineSpan) }) {
                        AppEmptyFolder(folderName, ungrouped)
                    }
                } else if (filtered.isEmpty() && (scopedSearch || children.isEmpty())) {
                    item(key = collectionSectionKey("no_results"), span = { GridItemSpan(maxLineSpan) }) {
                        TonalCard(
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 32.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    AppSymbols.SearchOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(36.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    stringResource(if (scopedSearch) R.string.folder_no_results else R.string.no_results_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    stringResource(R.string.no_results_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                ExpressiveTonalButton(
                                    onClick = {
                                        onQueryChange("")
                                        onSourceFilterChange(SourceFilter.ALL)
                                        tagActions.filter(TagFilter())
                                    },
                                    enabled = !state.selectionMode,
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    Text(stringResource(if (scopedSearch) R.string.folder_clear_search else R.string.clear_search))
                                }
                            }
                        }
                    }
                }
                items(displayed, key = { it.id }, contentType = { "bookmark" }) { bookmark ->
                    val moving = drag.draggedId == bookmark.id
                    val index = displayedIds.indexOf(bookmark.id)
                    val upLabel = stringResource(R.string.organize_up)
                    val downLabel = stringResource(R.string.organize_down)
                    val position = stringResource(R.string.organize_position, index + 1, displayed.size)
                    val placement = appBookmarkPlacement(moving) { drag.translation(bookmark.id) }

                    fun moveAccessibly(toIndex: Int): Boolean {
                        if (!sortActions.beginDrag(displayedIds)) return false
                        sortActions.move(bookmark.id, toIndex)
                        sortActions.save()
                        return true
                    }
                    BookmarkCard(
                        bookmark = bookmark,
                        iconResolver = iconResolver,
                        refreshing = bookmark.id in state.refreshingIds,
                        refreshMessage = state.refreshMessages[bookmark.id],
                        onOpen = { onOpen(bookmark) },
                        onPin = { onPin(bookmark) },
                        onEdit = { onEdit(bookmark) },
                        onRefresh = { onRefresh(bookmark) },
                        onUpdateShortcut = { onUpdateShortcut(bookmark) },
                        onDelete = { onDelete(bookmark) },
                        compact = columns > 1,
                        tags = orderedTags.filter {
                            it.id in bookmark.tagIds
                        },
                        selectedTags = state.tagFilter.ids,
                        onTagClick = { id ->
                            tagActions.toggleFilter(id)
                        },
                        onEditTags = { tagActions.edit(bookmark) },
                        onDropTag = { tagId -> onAddTagToBookmark(bookmark.id, tagId) },
                        onLongClick = if (state.selectionMode) ({ tagActions.select(bookmark) }) else null,
                        selectionMode = state.selectionMode,
                        selected = bookmark.id in state.selectedIds,
                        onSelect = { tagActions.select(bookmark) },
                        interactionBlocked = state.transferBusy || state.tagSaving || state.folderSaving || state.reorder != null,
                        browserName = browserLabel(bookmark.browserPackage, state.browsers),
                        dragging = moving,
                        dragState = drag,
                        modifier = placement.semantics {
                            stateDescription = position
                            customActions = if (!canDrag) emptyList() else buildList {
                                if (index > 0) add(CustomAccessibilityAction(upLabel) { moveAccessibly(index - 1) })
                                if (index < displayed.lastIndex) add(CustomAccessibilityAction(downLabel) { moveAccessibly(index + 1) })
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RefreshFeedback(state: HomeUiState, onClear: () -> Unit) {
    var lastSummary by remember { mutableStateOf(state.refreshSummary.orEmpty()) }
    LaunchedEffect(state.refreshSummary) { state.refreshSummary?.let { lastSummary = it } }
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.compact)) {
        ExpressiveVisibility(state.refreshing) {
            TonalCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalSpacing = 8.dp) {
                ExpressiveProgressBar(
                    progress = {
                        if (state.refreshTotal > 0) (state.refreshCompleted.toFloat() / state.refreshTotal).coerceIn(0f, 1f) else 0f
                    },
                )
                Text(
                    stringResource(R.string.refresh_progress_count, state.refreshCompleted, state.refreshTotal),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        ExpressiveVisibility(state.refreshSummary != null) {
            TonalCard(
                emphasis = TonalEmphasis.SECONDARY,
                contentPadding = PaddingValues(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(lastSummary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    ExpressiveIconButton(onClick = onClear) {
                        Icon(AppSymbols.Close, contentDescription = stringResource(R.string.dismiss_refresh_summary))
                    }
                }
            }
        }
    }
}
