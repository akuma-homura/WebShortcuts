package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.TagSearchInput
import io.github.homura251.webshortcuts.ui.components.ConnectedActionItem
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveIconButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveModalSheet
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.components.SheetHeader

private val FolderManagerTextSaver = Saver<String, String>(
    save = { it.takeIf { value -> value.length <= 256 } }, restore = { it },
)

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

/** Directory operations are separate from label editing; deleting a tree never deletes its contents. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppFolderManager(
    folders: List<BookmarkFolder>,
    counts: Map<String, Int>,
    busy: Boolean,
    error: String?,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onMoveFolder: (String, String?) -> Unit = { _, _ -> },
) {
    var query by rememberSaveable(stateSaver = FolderManagerTextSaver) { mutableStateOf("") }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameName by rememberSaveable(stateSaver = FolderManagerTextSaver) { mutableStateOf("") }
    var renameSubmitted by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveSubmitted by rememberSaveable { mutableStateOf(false) }
    var requestedParent by rememberSaveable { mutableStateOf<String?>(null) }
    val moving = moveId?.let { id -> folders.firstOrNull { it.id == id } }
    val listState = rememberLazyListState()
    val paths = remember(folders) { LibraryFolders.displayPaths(folders) }
    val matching = remember(folders, paths, query) { LibraryFolders.matchingIds(folders, query).let { ids -> folders.filter { it.id in ids } } }
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    LaunchedEffect(folders, busy, error, renameSubmitted, moveId, moveSubmitted) {
        if (!busy && error == null && renameSubmitted && folders.any { it.id == renameId && it.name == renameName.trim() }) {
            renameId = null
            renameSubmitted = false
        }
        if (!busy && deleteId != null && folders.none { it.id == deleteId }) deleteId = null
        // The repository may publish the new tree before the write completes or vice versa.
        if (!busy && moveId != null) {
            when {
                moving == null -> moveId = null
                error != null -> moveSubmitted = false
                moveSubmitted && moving.parentId == requestedParent -> {
                    // The undo action lives on the library's scaffold behind the sheet.
                    moveId = null
                    onDismiss()
                }
            }
        }
    }
    // Keep the manager's search and list position, with only one modal sheet at a time.
    if (moving != null) {
        AppFolderPicker(
            title = stringResource(R.string.folder_move_title, moving.name),
            folders = folders,
            movingFolderId = moving.id,
            selected = moving.parentId?.let { FolderDestination.Existing(it) },
            counts = counts,
            error = error,
            busy = busy,
            onSelect = { destination ->
                val parentId = (destination as? FolderDestination.Existing)?.id
                requestedParent = parentId
                moveSubmitted = true
                onMoveFolder(moving.id, parentId)
            },
            onDismiss = { moveId = null; onClearError() },
        )
        return
    }
    val canDismiss by rememberUpdatedState(!busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss },
    )
    val dismiss = { if (canDismiss) onDismiss() }
    ExpressiveModalSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = height * 0.9f).navigationBarsPadding().testTag("folder_manager_list"),
            state = listState,
            contentPadding = PaddingValues(horizontal = AppSpacing.page, vertical = AppSpacing.related),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item {
                SheetHeader(stringResource(R.string.folder_manage_title), dismiss, icon = AppSymbols.Folder,
                    dismissEnabled = !busy, dismissTag = "folder_manager_close")
            }
            item {
                TagSearchInput(query, { query = it }, label = stringResource(R.string.folder_search), busy = busy,
                    modifier = Modifier.fillMaxWidth().padding(vertical = AppSpacing.related).testTag("folder_manager_query"))
            }
            if (error != null && renameId == null && deleteId == null) item {
                Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("folder_manager_error"))
            }
            itemsIndexed(matching, key = { _, folder -> folder.id }) { index, folder ->
                var menu by remember(folder.id) { mutableStateOf(false) }
                fun rename() {
                    onClearError()
                    renameName = folder.name
                    renameSubmitted = false
                    renameId = folder.id
                }
                ConnectedActionItem(
                    index, matching.size, paths[folder.id].orEmpty(), onClick = ::rename,
                    supporting = stringResource(R.string.tag_bookmark_count, counts[folder.id] ?: 0),
                    icon = AppSymbols.Folder, enabled = !busy,
                    modifier = Modifier.testTag("folder_manager_${folder.id}"),
                    trailingContent = {
                        Box {
                            ExpressiveIconButton({ menu = true }, enabled = !busy,
                                modifier = Modifier.testTag("folder_actions_${folder.id}")) {
                                Icon(AppSymbols.MoreVert, stringResource(R.string.folder_actions, paths[folder.id].orEmpty()))
                            }
                            DropdownMenu(menu, { menu = false }, shape = MaterialTheme.shapes.large) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.folder_move_action)) },
                                    enabled = !busy,
                                    onClick = {
                                        menu = false
                                        onClearError()
                                        moveSubmitted = false
                                        moveId = folder.id
                                    },
                                    modifier = Modifier.testTag("folder_move_${folder.id}"),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.folder_rename)) },
                                    onClick = { menu = false; rename() },
                                    modifier = Modifier.testTag("folder_rename_${folder.id}"),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.delete)) },
                                    onClick = { menu = false; onClearError(); deleteId = folder.id },
                                    modifier = Modifier.testTag("folder_delete_${folder.id}"),
                                )
                            }
                        }
                    },
                )
            }
            if (matching.isEmpty()) item {
                Text(stringResource(if (folders.isEmpty()) R.string.folder_index_empty else R.string.folder_no_match),
                    modifier = Modifier.padding(vertical = AppSpacing.related))
            }
            item {
                Text(stringResource(R.string.folder_manage_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = AppSpacing.related))
            }
        }
    }
    renameId?.let { id ->
        AppCreateFolderDialog(
            name = renameName, onNameChange = { renameName = it; renameSubmitted = false; onClearError() },
            error = error, busy = busy, onConfirm = { renameSubmitted = true; onRename(id, renameName) },
            onDismiss = { if (!busy) renameId = null }, title = stringResource(R.string.folder_rename),
            confirmLabel = stringResource(R.string.save),
        )
    }
    deleteId?.let { id -> folders.firstOrNull { it.id == id }?.let { folder ->
        ExpressiveAlertDialog(
            onDismissRequest = { if (!busy) deleteId = null },
            title = { Text(stringResource(R.string.folder_delete_title, folder.name), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.related)) {
                    Text(paths[folder.id].orEmpty(), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.folder_delete_body))
                    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                ExpressiveTextButton({ onDelete(id) }, enabled = !busy, destructive = true,
                    modifier = Modifier.testTag("folder_delete_confirm")) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                ExpressiveTextButton({ deleteId = null }, enabled = !busy) { Text(stringResource(R.string.cancel)) }
            },
        )
    } }
}
