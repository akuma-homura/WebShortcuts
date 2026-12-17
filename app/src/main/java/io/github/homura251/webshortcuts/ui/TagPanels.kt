package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSymbols
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryTags
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.ui.components.ConnectedCustomItem
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveIconButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveModalSheet
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextField
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.components.SheetHeader
import io.github.homura251.webshortcuts.ui.theme.AppSpacing

data class TagActions(
    val filter: (TagFilter) -> Unit = {},
    val toggleFilter: (String) -> Unit = {},
    val select: (BookmarkItem) -> Unit = {},
    val selectAll: () -> Unit = {},
    val cancelSelection: () -> Unit = {},
    val edit: (BookmarkItem) -> Unit = {},
    val editEditor: () -> Unit = {},
    val editBatch: (Boolean) -> Unit = {},
    val toggle: (String) -> Unit = {},
    val removeSelected: (String) -> Unit = {},
    val toggleNew: (String) -> Unit = {},
    val createDraft: (String) -> Unit = {},
    val pendingNameChange: (String) -> Unit = {},
    val catalogNameChange: (String) -> Unit = {},
    val apply: () -> Unit = {},
    val dismiss: () -> Unit = {},
    val create: (String) -> Unit = {},
    val rename: (String, String) -> Unit = { _, _ -> },
    val delete: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TagPanel(
    title: String,
    onDismiss: () -> Unit,
    canDismiss: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dismissAllowed by rememberUpdatedState(canDismiss)
    val availableHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    ExpressiveModalSheet(
        onDismissRequest = { if (dismissAllowed) onDismiss() },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { dismissAllowed || it != SheetValue.Hidden },
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = availableHeight * 0.85f)
                .navigationBarsPadding()
                .padding(start = AppSpacing.page, end = AppSpacing.page, bottom = AppSpacing.content),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.related),
        ) {
            SheetHeader(title, onDismiss, icon = AppSymbols.Label, dismissEnabled = canDismiss)
            content()
        }
    }
}

@Composable
internal fun ColumnScope.TagFilterContent(state: HomeUiState, onChange: (TagFilter) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val locale = LocalConfiguration.current.locales[0]
    val ordered = remember(state.bookmarks, state.tags, state.sorting, locale) {
        LibraryOrdering.tags(LibrarySnapshot(state.bookmarks, state.tags), state.sorting, locale)
    }
    val folder = state.activeFolder
    val scoped = folder != null || state.query.isNotBlank() || state.sourceFilter != SourceFilter.ALL
    // Show the choices available before applying tags. The panel's own query searches tag names only.
    val candidates = remember(state.bookmarks, state.entries, state.tags, state.query, state.sourceFilter, folder) {
        val scopedItems = if (folder == null) state.bookmarks else {
            val byId = state.bookmarks.associateBy { it.id }
            state.entries.filter { it.folderId == folder.id }.mapNotNull { byId[it.bookmarkId] }
        }
        if (!scoped) scopedItems
        else LibraryTags.filter(scopedItems, state.tags, state.query, TagFilter()).filter { item ->
            when (state.sourceFilter) {
                SourceFilter.ALL -> true
                SourceFilter.WEB -> !item.isLocal
                SourceFilter.LOCAL -> item.isLocal
            }
        }
    }
    val counts = remember(candidates) { LibraryOrdering.tagCounts(candidates) }
    val untagged = remember(candidates) { candidates.count { it.tagIds.isEmpty() } }
    TagSearch(query, { query = it }, "filter_tag_search")
    Text(
        stringResource(R.string.tag_filter_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LazyVerticalGrid(
        tagColumns(),
        Modifier.fillMaxWidth().weight(1f, fill = false).testTag("filter_tag_list"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            CompactTagChoice(
                stringResource(if (scoped) R.string.tag_current_scope else R.string.all_bookmarks),
                !state.tagFilter.active,
                candidates.size,
                "filter_all",
            ) { onChange(TagFilter()) }
        }
        item {
            CompactTagChoice(
                stringResource(R.string.untagged),
                state.tagFilter.untagged,
                untagged,
                "filter_untagged",
            ) { onChange(TagFilter(untagged = true)) }
        }
        gridItems(ordered.filter { it.name.contains(query.trim(), true) }, key = { it.id }) { tag ->
            CompactTagChoice(
                tag.name,
                tag.id in state.tagFilter.ids,
                counts[tag.id] ?: 0,
                "filter_tag_${tag.id}",
            ) { onChange(state.tagFilter.toggle(tag.id)) }
        }
        if (state.tags.none { it.name.contains(query.trim(), true) }) {
            item {
                Text(
                    stringResource(R.string.no_matching_tags),
                    Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun tagColumns(): GridCells = if (LocalDensity.current.fontScale >= 1.5f) GridCells.Fixed(1) else GridCells.Adaptive(120.dp)

@Composable
private fun TagSearch(query: String, onChange: (String) -> Unit, key: String, enabled: Boolean = true, modifier: Modifier = Modifier) {
    TagSearchInput(query, onChange, modifier.fillMaxWidth().testTag(key), busy = !enabled)
}

@Composable
internal fun ColumnScope.TagEditorContent(
    tags: List<BookmarkTag>,
    state: TagEditorUiState,
    onToggle: (String) -> Unit,
    onToggleNew: (String) -> Unit,
    onCreate: (String) -> Unit,
    onApply: () -> Unit,
    onPendingChange: (String) -> Unit = {},
    onRemoveSelected: (String) -> Unit = {},
) {
    val query = state.pendingName
    var composing by remember(state.targetIds, state.mode, state.forEditor) { mutableStateOf(false) }
    val removing = state.mode == TagEditMode.REMOVE
    TagSearchInput(
        query,
        onPendingChange,
        Modifier.fillMaxWidth().testTag("edit_tag_search"),
        busy = state.saving,
        error = state.error != null,
        onAdd = if (removing) null else onCreate,
        addKey = "create_draft_tag",
        onComposingChange = { composing = it },
    )
    val grid = rememberLazyGridState()
    // Hints scroll with the choices so a short sheet can still show a complete touch target.
    LaunchedEffect(query, state.error) {
        if (query.isNotBlank() || state.error != null) grid.scrollToItem(0)
    }
    LazyVerticalGrid(
        tagColumns(),
        Modifier.fillMaxWidth().weight(1f, fill = false).testTag("edit_tag_list"),
        state = grid,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            when {
                state.error != null -> Text(
                    state.error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("tag_error"),
                )
                !removing && query.isNotBlank() -> {
                    val existing = tags.any { LibraryTags.key(it.name) == LibraryTags.key(query.trim()) } ||
                        state.newNames.any { LibraryTags.key(it) == LibraryTags.key(query.trim()) }
                    Text(
                        stringResource(if (existing) R.string.tag_select_on_save else R.string.tag_add_on_save, query.trim()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("tag_pending_save_hint"),
                    )
                }
                else -> Text(
                    stringResource(when {
                        removing -> R.string.remove_tags_hint
                        state.forEditor -> R.string.edit_editor_tags_hint
                        else -> R.string.edit_tags_hint
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        gridItems(tags.filter { it.id in state.selectedIds || it.name.contains(query.trim(), true) }, key = { it.id }) { tag ->
            CompactTagChoice(
                tag.name,
                tag.id in state.selectedIds,
                null,
                "edit_tag_${tag.id}",
                !state.saving,
                onRemove = if (tag.id in state.selectedIds) ({ onRemoveSelected(tag.id) }) else null,
            ) { onToggle(tag.id) }
        }
        // Pending names remain visible even while filtering the catalog.
        gridItems(state.newNames, key = { "new:$it" }) { name ->
            CompactTagChoice(
                stringResource(R.string.draft_tag_name, name),
                true,
                null,
                "draft_tag_$name",
                !state.saving,
                onRemove = { onToggleNew(name) },
            ) { onToggleNew(name) }
        }
        if (tags.isEmpty() && state.newNames.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.no_tags_yet),
                    Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (state.newNames.isEmpty() && tags.none { it.id in state.selectedIds || it.name.contains(query.trim(), true) }) {
            item {
                Text(
                    stringResource(R.string.no_matching_tags),
                    Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    ExpressiveButton(
        onClick = onApply,
        enabled = !state.saving && !composing,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("apply_tags"),
    ) {
        Text(
            stringResource(
                when {
                    state.saving -> R.string.saving_tags
                    state.forEditor -> R.string.apply_editor_tags
                    else -> R.string.apply_tags
                }
            )
        )
    }
}

@Composable
internal fun ColumnScope.TagManagerContent(
    state: HomeUiState,
    onCreate: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onShowSorting: (String) -> Unit = {},
    onNewNameChange: (String) -> Unit = {},
) {
    val query = state.newTagName
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameName by rememberSaveable { mutableStateOf("") }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val ordered = remember(state.bookmarks, state.tags, state.sorting, locale) {
        LibraryOrdering.tags(LibrarySnapshot(state.bookmarks, state.tags), state.sorting, locale)
    }
    val counts = remember(state.bookmarks) { LibraryOrdering.tagCounts(state.bookmarks) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
    ) {
        TagSearchInput(
            query,
            onNewNameChange,
            Modifier.weight(1f).testTag("manage_tag_search"),
            busy = state.tagSaving || state.transferBusy || state.reorder != null,
            error = state.tagError != null,
            onAdd = onCreate,
            addKey = "create_tag",
        )
        ExpressiveTonalIconButton(
            onClick = { onShowSorting(query) },
            enabled = !state.tagSaving && !state.transferBusy && state.reorder == null,
            modifier = Modifier.testTag("open_tag_sort"),
        ) {
            Icon(AppSymbols.Sort, stringResource(R.string.sort_current, sortLabel(state.sorting, OrderTarget.TAGS)))
        }
    }
    (validationError ?: state.tagError)?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    val filteredTags = ordered.filter { it.name.contains(query.trim(), true) }
    LazyColumn(
        Modifier.fillMaxWidth().weight(1f, fill = false).testTag("manage_tag_list"),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        itemsIndexed(filteredTags, key = { _, tag -> tag.id }) { index, tag ->
            ConnectedCustomItem(
                index = index,
                count = filteredTags.size,
                title = tag.name,
                supporting = stringResource(R.string.tag_bookmark_count, counts[tag.id] ?: 0),
                icon = AppSymbols.Label,
                trailingContent = {
                    Row {
                        ExpressiveIconButton(onClick = { renameId = tag.id; renameName = tag.name }, enabled = !state.tagSaving) {
                            Icon(AppSymbols.Edit, stringResource(R.string.rename_tag_name, tag.name))
                        }
                        ExpressiveIconButton(onClick = { deleteId = tag.id }, enabled = !state.tagSaving) {
                            Icon(AppSymbols.DeleteOutline, stringResource(R.string.delete_tag_name, tag.name))
                        }
                    }
                },
            )
        }
        if (state.tags.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.no_tags_yet),
                    Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (ordered.none { it.name.contains(query.trim(), true) }) {
            item {
                Text(
                    stringResource(R.string.no_matching_tags),
                    Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (renameId != null) {
        ExpressiveAlertDialog(
            onDismissRequest = { renameId = null },
            title = { Text(stringResource(R.string.rename_tag)) },
            text = {
                ExpressiveTextField(
                    value = renameName,
                    onValueChange = { renameName = it },
                    label = stringResource(R.string.tag_name),
                    singleLine = true,
                )
            },
            confirmButton = {
                ExpressiveTextButton(
                    onClick = {
                        val result = runCatching { LibraryTags.name(renameName) }
                        validationError = result.exceptionOrNull()?.message
                        if (result.isSuccess) {
                            onRename(renameId!!, result.getOrThrow())
                            renameId = null
                        }
                    },
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                ExpressiveTextButton(onClick = { renameId = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    state.tags.firstOrNull { it.id == deleteId }?.let { tag ->
        ExpressiveAlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text(stringResource(R.string.delete_tag_name, tag.name)) },
            text = { Text(stringResource(R.string.delete_tag_body)) },
            confirmButton = {
                ExpressiveTextButton(onClick = { deleteId = null; onDelete(tag.id) }, destructive = true) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                ExpressiveTextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
internal fun BookmarkTagRow(
    tags: List<BookmarkTag>,
    selected: Set<String>,
    onClick: (String) -> Unit,
    enabled: Boolean = true,
    onMoreClick: (() -> Unit)? = null,
    onCardSurface: Boolean = false,
    dragState: BookmarkDragState? = null,
    hostId: String? = null,
    onDropTag: (String, String) -> Unit = { _, _ -> },
) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.labelMedium
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 4.dp
        fun labelWidth(text: String) = with(density) { measurer.measure(AnnotatedString(text), style).size.width.toDp() }
        val widths = mutableListOf<androidx.compose.ui.unit.Dp>()
        var used = 0.dp
        for (tag in tags) {
            val width = (labelWidth(tag.name) + 18.dp).coerceAtLeast(48.dp).coerceAtMost(maxWidth)
            if (widths.isNotEmpty() && used + gap + width > maxWidth) break
            used += if (widths.isEmpty()) width else gap + width
            widths += width
        }
        var overflowWidth = 0.dp
        if (widths.size < tags.size) {
            while (true) {
                overflowWidth = (labelWidth("+${tags.size - widths.size}") + 24.dp).coerceAtLeast(48.dp).coerceAtMost(maxWidth)
                if (used + (if (widths.isEmpty()) 0.dp else gap) + overflowWidth <= maxWidth) break
                if (widths.size == 1 && maxWidth - gap - overflowWidth >= 48.dp) {
                    widths[0] = maxWidth - gap - overflowWidth
                    break
                }
                if (widths.isEmpty()) break
                widths.removeAt(widths.lastIndex)
                used = widths.fold(0.dp) { total, width -> if (total == 0.dp) width else total + gap + width }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            tags.take(widths.size).forEachIndexed { index, tag ->
                // IDs may contain separators and several cards may display the same tag.
                val key = "card-tag:${hostId?.length}:$hostId:${tag.id}"
                Box(Modifier.width(widths[index])
                    .excludeFromBookmarkDrag(dragState, key)
                    .libraryDropTarget(dragState, key, hostId) { source -> onDropTag(source, tag.id) }) {
                    CompactTagChoice(
                        name = tag.name,
                        selected = tag.id in selected || dragState?.hoveredKey == key,
                        count = null,
                        key = "card_tag_${tag.id}",
                        enabled = enabled,
                        fill = false,
                        onCardSurface = onCardSurface,
                    ) { onClick(tag.id) }
                }
            }
            if (tags.size > widths.size) {
                ExpressiveTextButton(
                    onClick = { if (onMoreClick != null) onMoreClick() else showAll = true },
                    enabled = enabled,
                    modifier = Modifier.width(overflowWidth).heightIn(min = AppSpacing.minimumTouchTarget)
                        .excludeFromBookmarkDrag(dragState, "more-tags:$hostId").testTag("more_tags"),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("+${tags.size - widths.size}", style = style, maxLines = 1)
                }
            }
        }
    }
    if (showAll) TagPanel(stringResource(R.string.bookmark_tags), { showAll = false }) {
        LazyColumn {
            items(tags, key = { it.id }) { tag ->
                CompactTagChoice(tag.name, tag.id in selected, null, "all_card_tag_${tag.id}") {
                    onClick(tag.id)
                    showAll = false
                }
            }
        }
    }
}
