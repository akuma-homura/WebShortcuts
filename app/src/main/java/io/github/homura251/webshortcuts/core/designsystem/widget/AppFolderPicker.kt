package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.FolderDestinations
import io.github.homura251.webshortcuts.ui.TagSearchInput
import io.github.homura251.webshortcuts.ui.components.ConnectedActionItem
import io.github.homura251.webshortcuts.ui.components.ConnectedChoiceItem
import io.github.homura251.webshortcuts.ui.components.ExpressiveModalSheet
import io.github.homura251.webshortcuts.ui.components.ExpressiveNoticeCard
import io.github.homura251.webshortcuts.ui.components.SheetHeader
import io.github.homura251.webshortcuts.ui.components.TonalEmphasis
import io.github.homura251.webshortcuts.ui.theme.AppSpacing

@Composable
internal fun AppFolderDestination(
    title: String,
    supporting: String,
    onClick: () -> Unit,
    index: Int = 0,
    count: Int = 1,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    ConnectedActionItem(
        index, count, title, onClick, modifier,
        supporting = supporting,
        icon = AppSymbols.Folder,
        enabled = enabled,
        trailingContent = { Icon(AppSymbols.KeyboardArrowRight, null) },
    )
}

@Composable
internal fun AppEmptyFolder(name: String, ungrouped: Boolean = false) {
    ExpressiveNoticeCard(
        title = stringResource(R.string.folder_empty, name),
        message = stringResource(if (ungrouped) R.string.folder_ungrouped_empty_hint else R.string.folder_empty_hint),
        icon = AppSymbols.Folder,
        emphasis = TonalEmphasis.SECONDARY,
        modifier = Modifier.testTag("empty_folder"),
    )
}

// Never turn a clipped draft into a valid name after recreation.
private val FolderInputSaver = Saver<String, String>(
    save = { it.takeIf { value -> value.length <= 256 } }, restore = { it },
)

/** Editor and import choices stay staged until their respective save or import commits. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppFolderPicker(
    title: String,
    folders: List<BookmarkFolder>,
    selected: FolderDestination?,
    onSelect: (FolderDestination?) -> Unit,
    onDismiss: () -> Unit,
    allowCreate: Boolean = false,
    error: String? = null,
    counts: Map<String, Int> = emptyMap(),
    totalCount: Int? = null,
    ungroupedCount: Int? = null,
    clearLabel: String? = null,
    clearCount: Int? = null,
    onManage: (() -> Unit)? = null,
    busy: Boolean = false,
    mixedSelection: Boolean = false,
    movingFolderId: String? = null,
    forEditor: Boolean = false,
) {
    var query by rememberSaveable(stateSaver = FolderInputSaver) { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    val pending = selected as? FolderDestination.New
    val selectedId = (selected as? FolderDestination.Existing)?.id
    // Only one sheet or dialog above the editor. Returning from parent selection keeps the name.
    if (forEditor && creating) {
        EditorFolderDraft(
            folders = folders, initialName = pending?.name ?: query,
            initialParentId = pending?.parentId ?: selectedId, busy = busy,
            onSelect = onSelect, onDismiss = { creating = false },
        )
        return
    }
    var composing by remember { mutableStateOf(false) }
    val availableHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val paths = remember(folders) { LibraryFolders.displayPaths(folders) }
    // Use the drag rules on the full tree, even when search hides a conflicting sibling.
    val moveOptions = remember(folders, movingFolderId) {
        movingFolderId?.let { id ->
            folders.firstOrNull { it.id == id }?.let { FolderDestinations(folders, it) }
        }
    }
    val matching = remember(folders, query, moveOptions) {
        val ids = LibraryFolders.matchingIds(folders, query)
        val excluded = moveOptions?.forbidden.orEmpty()
        folders.filter { it.id in ids && it.id !in excluded }
    }
    fun unavailableReason(parentId: String?): Int? = when {
        moveOptions == null -> null
        parentId == moveOptions.source.parentId -> R.string.folder_move_current
        moveOptions.hasNameConflict(parentId) -> R.string.folder_move_conflict
        else -> null
    }
    val staged = pending?.takeIf { allowCreate && it.name.contains(query.trim(), true) }
    val rootNames = remember(folders) { folders.filter { it.parentId == null }.mapTo(hashSetOf()) { LibraryFolders.key(it.name) } }
    val candidate = if (allowCreate && query.isNotBlank()) runCatching { LibraryFolders.name(query) }.getOrNull() else null
    val invalid = allowCreate && query.isNotBlank() && candidate == null
    val create = candidate?.takeUnless { LibraryFolders.key(it) in rootNames || it == staged?.name }
    val canDismiss by rememberUpdatedState(!busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss },
    )
    val dismiss = { if (canDismiss) onDismiss() }

    ExpressiveModalSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        // One scrolling viewport includes header, search, results and actions at large font sizes.
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = availableHeight * 0.9f)
                .navigationBarsPadding().testTag("folder_list"),
            contentPadding = PaddingValues(start = AppSpacing.page, end = AppSpacing.page, bottom = AppSpacing.section),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item {
                SheetHeader(title, dismiss, icon = AppSymbols.Folder, dismissTag = "folder_cancel", dismissEnabled = !busy,
                    modifier = Modifier.padding(bottom = AppSpacing.related))
            }
            if (!forEditor || folders.isNotEmpty()) item {
                TagSearchInput(
                    value = query, onChange = { query = it }, busy = busy,
                    label = stringResource(if (allowCreate) R.string.folder_search_create else R.string.folder_search),
                    modifier = Modifier.fillMaxWidth().padding(bottom = AppSpacing.related).testTag("folder_search"),
                    onComposingChange = { composing = it }, error = invalid,
                )
            }
            if (forEditor) item {
                ConnectedActionItem(
                    index = 0, count = 1,
                    title = stringResource(if (pending == null) R.string.folder_add else R.string.editor_folder_edit),
                    supporting = pending?.name ?: stringResource(R.string.editor_folder_create_hint),
                    icon = AppSymbols.CreateNewFolder,
                    onClick = { creating = true }, enabled = !busy && !composing,
                    modifier = Modifier.testTag("editor_create_folder").padding(bottom = AppSpacing.related),
                )
            }
            if (invalid || error != null) item {
                Text(
                    if (invalid) stringResource(R.string.folder_invalid_name) else error.orEmpty(),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = AppSpacing.compact).testTag("folder_error"),
                )
            }
            if (create != null) item {
                ConnectedActionItem(
                    index = 0, count = 1,
                    title = stringResource(R.string.folder_create, create),
                    supporting = stringResource(R.string.folder_pending), icon = AppSymbols.CreateNewFolder,
                    onClick = { onSelect(FolderDestination.New(create)) }, enabled = !composing && !busy,
                    modifier = Modifier.testTag("folder_create").padding(bottom = AppSpacing.related),
                )
            }
            if (query.isBlank()) {
                item {
                    val count = clearCount ?: ungroupedCount
                    val reason = unavailableReason(null)
                    ConnectedChoiceItem(
                        index = 0, count = 1,
                        title = clearLabel ?: stringResource(when {
                            movingFolderId != null -> R.string.folder_move_top
                            allowCreate -> R.string.folder_clear
                            else -> R.string.folder_ungrouped
                        }),
                        supporting = reason?.let { stringResource(it) } ?: count?.let { stringResource(R.string.tag_bookmark_count, it) },
                        selected = selected == null && !mixedSelection, enabled = !busy && reason == null,
                        onClick = { onSelect(null) }, modifier = Modifier.testTag("folder_clear"),
                    )
                }
                if (clearLabel == null) item {
                    Text(
                        stringResource(when {
                            movingFolderId != null -> R.string.folder_move_hint
                            allowCreate -> R.string.folder_import_hint
                            else -> R.string.folder_assignment_hint
                        }),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = AppSpacing.related),
                    )
                }
            }
            if (onManage != null) item {
                ConnectedActionItem(
                    index = 0, count = 1, title = stringResource(R.string.folder_manage),
                    icon = AppSymbols.Folder, onClick = onManage, enabled = !busy,
                    modifier = Modifier.testTag("folder_manage").padding(bottom = AppSpacing.related),
                )
            }
            if (staged != null) item {
                ConnectedChoiceItem(
                    index = 0, count = 1, title = staged.name,
                    supporting = stringResource(R.string.folder_pending), selected = true,
                    icon = AppSymbols.Folder, onClick = { onSelect(staged) }, enabled = !busy,
                    modifier = Modifier.testTag("folder_staged").padding(bottom = AppSpacing.related),
                )
            }
            itemsIndexed(matching, key = { _, folder -> folder.id }) { index, folder ->
                val reason = unavailableReason(folder.id)
                ConnectedChoiceItem(
                    index = index, count = matching.size, title = paths[folder.id].orEmpty(),
                    supporting = reason?.let { stringResource(it) } ?: counts[folder.id]?.let { stringResource(R.string.tag_bookmark_count, it) },
                    icon = AppSymbols.Folder, selected = folder.id == selectedId, enabled = !busy && reason == null,
                    onClick = { onSelect(FolderDestination.Existing(folder.id)) },
                    modifier = Modifier.testTag("folder_select_${folder.id}"),
                )
            }
            if (matching.isEmpty() && query.isNotBlank() && !allowCreate) item {
                Text(stringResource(R.string.folder_no_match), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun EditorFolderDraft(
    folders: List<BookmarkFolder>,
    initialName: String,
    initialParentId: String?,
    busy: Boolean,
    onSelect: (FolderDestination.New) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(stateSaver = FolderInputSaver) { mutableStateOf(initialName) }
    var parentId by rememberSaveable { mutableStateOf(initialParentId) }
    var choosingParent by rememberSaveable { mutableStateOf(false) }
    if (choosingParent) {
        AppFolderPicker(
            title = stringResource(R.string.editor_folder_parent), folders = folders,
            selected = parentId?.let { FolderDestination.Existing(it) },
            clearLabel = stringResource(R.string.folder_move_top), busy = busy,
            onSelect = {
                parentId = (it as? FolderDestination.Existing)?.id
                choosingParent = false
            },
            onDismiss = { choosingParent = false },
        )
        return
    }
    val paths = remember(folders) { LibraryFolders.displayPaths(folders) }
    val parent = parentId
    val siblingNames = remember(folders, parent) {
        LibraryFolders.children(folders, parent).mapTo(hashSetOf()) { LibraryFolders.key(it.name) }
    }
    val error = when {
        parent != null && parent !in paths -> stringResource(R.string.editor_folder_parent_required)
        LibraryFolders.key(name.trim()) in siblingNames -> stringResource(R.string.folder_move_conflict)
        else -> null
    }
    AppCreateFolderDialog(
        name = name, onNameChange = { name = it }, busy = busy, error = error,
        parentLabel = when {
            parent != null -> paths[parent] ?: stringResource(R.string.editor_folder_parent_deleted)
            folders.isNotEmpty() -> stringResource(R.string.folder_move_top)
            else -> null
        },
        onChooseParent = { choosingParent = true },
        confirmLabel = stringResource(R.string.editor_folder_select), confirmEnabled = error == null,
        onConfirm = { onSelect(FolderDestination.New(name.trim(), parent)) },
        onDismiss = onDismiss,
    )
}
