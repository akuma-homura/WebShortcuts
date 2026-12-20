package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.rules.appSegmentShapes
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.OrderTarget
import io.github.homura251.webshortcuts.ui.ReorderUiState
import io.github.homura251.webshortcuts.ui.SortActions
import io.github.homura251.webshortcuts.ui.TagSearchInput
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextField
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.components.TonalCard
import io.github.homura251.webshortcuts.ui.components.connectedListItemColors
import io.github.homura251.webshortcuts.ui.rememberFolderDragState

/** Search and actions scroll with the directory, leaving room for the results even with an IME. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppFolderIndex(
    folders: List<BookmarkFolder>,
    counts: Map<String, Int>,
    ungroupedCount: Int,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (String) -> Unit,
    onUngrouped: () -> Unit,
    enabled: Boolean,
    selecting: Boolean,
    selectedIds: Set<String>,
    canSelect: Boolean,
    onSelect: (String) -> Unit,
    onSort: () -> Unit,
    onCreate: () -> Unit,
    inlineOrder: ReorderUiState? = null,
    sortActions: SortActions = SortActions(),
    onMoveFolder: (String, String?) -> Unit = { _, _ -> },
    error: String? = null,
    listState: LazyListState = rememberLazyListState(),
) {
    val search = query.trim()
    val paths = remember(folders) { LibraryFolders.displayPaths(folders) }
    val children = remember(folders) { folders.groupingBy { it.parentId }.eachCount() }
    val matching = remember(folders, search) {
        if (search.isEmpty()) folders.filter { it.parentId == null }
        else LibraryFolders.matchingIds(folders, search).let { ids -> folders.filter { it.id in ids } }
    }
    val ungrouped = stringResource(R.string.folder_ungrouped)
    val showUngrouped = ungrouped.contains(search, ignoreCase = true)
    val resultCount = matching.size + if (showUngrouped) 1 else 0
    val folderById = remember(folders) { folders.associateBy { it.id } }
    val displayed = remember(matching, inlineOrder?.orderedIds) {
        if (inlineOrder?.target != OrderTarget.FOLDERS || !inlineOrder.inline) matching
        else inlineOrder.orderedIds.mapNotNull(folderById::get)
    }
    val drag = rememberFolderDragState(
        listState, folders, displayed, enabled, inlineOrder, sortActions, onMoveFolder, onSelect,
    )
    AppFolderDragViewport(drag) {
        LazyColumn(
            state = listState,
            userScrollEnabled = inlineOrder == null,
            modifier = Modifier.fillMaxSize().testTag("folder_index"),
            contentPadding = PaddingValues(
                start = AppSpacing.page, end = AppSpacing.page, top = AppSpacing.micro, bottom = AppSpacing.section,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item(key = "folder:query") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TagSearchInput(
                        value = query,
                        onChange = onQueryChange,
                        busy = !enabled,
                        label = stringResource(R.string.folder_search),
                        modifier = Modifier.weight(1f).testTag("folder_query"),
                    )
                    if (query.isNotEmpty()) {
                        ExpressiveTonalIconButton(
                            onClick = { onQueryChange("") },
                            enabled = enabled,
                            modifier = Modifier.testTag("folder_clear_query"),
                        ) { Icon(AppSymbols.Close, stringResource(R.string.clear_search)) }
                    }
                }
            }
            item(key = "folder:actions") {
                AppFolderDropHeader(drag) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (search.isEmpty()) stringResource(R.string.folder_count, matching.size)
                            else stringResource(R.string.folder_result_count, resultCount),
                            modifier = Modifier.testTag("folder_count"),
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ExpressiveTonalIconButton(
                                onClick = onCreate, enabled = enabled, modifier = Modifier.testTag("add_folder"),
                            ) { Icon(AppSymbols.CreateNewFolder, stringResource(R.string.folder_add)) }
                            ExpressiveTonalIconButton(
                                onClick = onSort, enabled = enabled, modifier = Modifier.testTag("folder_sort"),
                            ) { Icon(AppSymbols.Sort, stringResource(R.string.folder_sort)) }
                        }
                    }
                }
            }
            if (error != null) {
                item(key = "folder:drag-error") {
                    Text(error, modifier = Modifier.testTag("folder_move_error"),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (showUngrouped) {
                item(key = "folder:ungrouped") {
                    AppFolderEntry(
                        title = ungrouped,
                        count = ungroupedCount,
                        index = 0,
                        size = 1,
                        enabled = enabled,
                        onOpen = onUngrouped,
                        ungrouped = true,
                        modifier = Modifier.padding(bottom = AppSpacing.related).testTag("folder_ungrouped"),
                    )
                }
            }
            itemsIndexed(displayed, key = { _, folder -> "folder:id:${folder.id}" }) { index, folder ->
                AppFolderEntry(
                    title = if (search.isBlank()) folder.name else paths[folder.id].orEmpty(),
                    count = counts[folder.id] ?: 0,
                    childCount = children[folder.id] ?: 0,
                    index = index,
                    size = displayed.size,
                    enabled = canSelect && inlineOrder == null,
                    selecting = selecting,
                    selected = folder.id in selectedIds,
                    onSelect = { onSelect(folder.id) },
                    onOpen = { onOpen(folder.id) },
                    modifier = Modifier.appFolderDragRow(drag, folder.id),
                )
            }
            if (search.isEmpty() && folders.isEmpty()) {
                item {
                    TonalCard(Modifier.fillMaxWidth().testTag("empty_folder_index")) {
                        Text(stringResource(R.string.folder_index_empty), style = MaterialTheme.typography.titleMediumEmphasized)
                        Text(stringResource(R.string.folder_index_empty_hint), style = MaterialTheme.typography.bodyMedium)
                        ExpressiveTonalButton(
                            onClick = onCreate, enabled = enabled, modifier = Modifier.testTag("folder_empty_create"),
                        ) { Text(stringResource(R.string.folder_add)) }
                    }
                }
            } else if (resultCount == 0) {
                item {
                    Text(
                        stringResource(R.string.folder_no_match),
                        modifier = Modifier.padding(vertical = AppSpacing.related).testTag("folder_no_match"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else if (search.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.library_folder_drag_hint),
                        modifier = Modifier.padding(top = AppSpacing.related),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AppFolderEntry(
    title: String,
    count: Int,
    index: Int,
    size: Int,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    ungrouped: Boolean = false,
    childCount: Int = 0,
    selecting: Boolean = false,
    selected: Boolean = false,
    onSelect: () -> Unit = {},
) {
    val selectLabel = stringResource(R.string.library_select)
    SegmentedListItem(
        modifier = modifier.fillMaxWidth().semantics {
            if (!selecting && enabled && !ungrouped) {
                customActions = listOf(CustomAccessibilityAction(selectLabel) { onSelect(); true })
            }
        },
        selected = selected,
        onClick = if (selecting) onSelect else onOpen,
        enabled = enabled,
        colors = connectedListItemColors(),
        shapes = appSegmentShapes(index, size),
        leadingContent = {
            Icon(
                if (ungrouped) AppSymbols.FolderOpen else AppSymbols.Folder,
                contentDescription = null,
                modifier = Modifier.size(AppSpacing.minimumTouchTarget),
                tint = if (ungrouped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            )
        },
        supportingContent = {
            Text(
                if (childCount > 0) stringResource(R.string.folder_contents_count, count, childCount)
                else stringResource(if (ungrouped) R.string.folder_ungrouped_count else R.string.tag_bookmark_count, count),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        trailingContent = {
            if (selecting) Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
            else Icon(AppSymbols.KeyboardArrowRight, null)
        },
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMediumEmphasized,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AppCreateFolderDialog(
    name: String,
    onNameChange: (String) -> Unit,
    error: String?,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    confirmLabel: String? = null,
    parentLabel: String? = null,
    onChooseParent: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
) {
    val invalid = name.isNotBlank() && runCatching { LibraryFolders.name(name) }.isFailure
    val canConfirm = confirmEnabled && !busy && name.isNotBlank() && !invalid
    val message = if (invalid) stringResource(R.string.folder_invalid_name) else error
    ExpressiveAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title ?: stringResource(R.string.folder_add)) },
        text = {
            // The dialog has its own focus owner. Request once, without stealing focus on edits.
            val nameFocus = remember { FocusRequester() }
            val focusManager = LocalFocusManager.current
            LaunchedEffect(nameFocus) { if (!busy) nameFocus.requestFocus() }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.compact),
            ) {
                ExpressiveTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = stringResource(R.string.folder_name),
                    modifier = Modifier.focusRequester(nameFocus).testTag("folder_create_name"),
                    isError = message != null,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (canConfirm) {
                            focusManager.clearFocus()
                            onConfirm()
                        }
                    }),
                )
                if (message != null) {
                    Text(
                        message,
                        modifier = Modifier.testTag("folder_create_error"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (parentLabel != null && onChooseParent != null) {
                    AppFolderDestination(
                        title = parentLabel, supporting = stringResource(R.string.editor_folder_parent),
                        onClick = onChooseParent, enabled = !busy,
                        modifier = Modifier.testTag("folder_create_parent"),
                    )
                }
            }
        },
        confirmButton = {
            ExpressiveTextButton(
                onClick = onConfirm,
                enabled = canConfirm,
                modifier = Modifier.testTag("folder_create_confirm"),
            ) { Text(if (busy) stringResource(R.string.saving) else confirmLabel ?: stringResource(R.string.folder_add_confirm)) }
        },
        dismissButton = {
            ExpressiveTextButton(
                onClick = onDismiss, enabled = !busy, modifier = Modifier.testTag("folder_create_cancel"),
            ) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppChildFolderHeader(enabled: Boolean, onCreate: () -> Unit, onSort: () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.folder_children), style = MaterialTheme.typography.titleSmallEmphasized)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExpressiveTonalIconButton(onSort, enabled = enabled, modifier = Modifier.testTag("folder_sort")) {
                Icon(AppSymbols.Sort, stringResource(R.string.folder_sort))
            }
            ExpressiveTextButton(onCreate, enabled = enabled, modifier = Modifier.testTag("folder_add_child")) {
                Text(stringResource(R.string.folder_add_child))
            }
        }
    }
}
