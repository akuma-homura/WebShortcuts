package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.FolderOperation
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton

private val FolderRenameSaver = Saver<String, String>(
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

@Composable
internal fun AppDirectoryMenu(
    folder: BookmarkFolder?,
    current: Boolean,
    unfiled: Boolean,
    enabled: Boolean,
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    onAdd: () -> Unit,
    onPaste: (() -> Unit)?,
    pasteToUnfiled: Boolean,
    onSort: () -> Unit,
    onCut: (String) -> Unit,
    onOperation: (FolderOperation) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = folder?.name ?: stringResource(if (unfiled) R.string.folder_ungrouped else R.string.directory_root)
    val commands = buildList {
        if (onPaste != null) add(ContextCommand(
            if (pasteToUnfiled) R.string.shortcut_paste_unfiled else R.string.directory_paste,
            AppSymbols.ContentPaste, "directory_paste", enabled, run = onPaste))
        if (current) {
            add(ContextCommand(R.string.directory_new_bookmark, AppSymbols.BookmarkBorder, "directory_add", enabled, run = onAdd))
        } else if (folder != null) {
            add(ContextCommand(R.string.directory_open, AppSymbols.FolderOpen, "folder_enter_${folder.id}", enabled) {
                onOpen(folder.id)
            })
        }
        if (folder != null) {
            add(ContextCommand(R.string.folder_rename, AppSymbols.Edit, "folder_rename_${folder.id}", enabled) {
                onOperation(FolderOperation.RENAME)
            })
        }
        if (!unfiled) {
            add(ContextCommand(if (folder == null) R.string.folder_add else R.string.folder_add_child,
                AppSymbols.CreateNewFolder, "directory_create", enabled, run = onCreate))
        }
        if (current) {
            add(ContextCommand(if (unfiled) R.string.sort_bookmarks else R.string.folder_sort,
                AppSymbols.Sort, "directory_sort", enabled, run = onSort))
        }
        if (folder != null) {
            add(ContextCommand(R.string.directory_cut, AppSymbols.ContentCut, "folder_cut_${folder.id}", enabled) {
                onCut(folder.id)
            })
            add(ContextCommand(R.string.folder_move_action, AppSymbols.Folder, "folder_move_${folder.id}", enabled) {
                onOperation(FolderOperation.MOVE)
            })
            add(ContextCommand(R.string.directory_delete, AppSymbols.DeleteOutline, "folder_delete_${folder.id}",
                enabled, destructive = true) { onOperation(FolderOperation.DELETE) })
        }
    }
    AppContextMenu(title = title, actions = commands, onDismiss = onDismiss)
}

/** Keep one dialog active; failed saves retain the text, selected parent and search for a retry. */
@Composable
internal fun AppFolderOperation(
    operation: FolderOperation,
    folder: BookmarkFolder,
    folders: List<BookmarkFolder>,
    counts: Map<String, Int>,
    busy: Boolean,
    error: String?,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onMove: (String, String?) -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
) {
    var renameName by rememberSaveable(folder.id, stateSaver = FolderRenameSaver) { mutableStateOf(folder.name) }
    var submitted by rememberSaveable(folder.id) { mutableStateOf(false) }
    var requestedParent by rememberSaveable(folder.id) { mutableStateOf<String?>(null) }
    // The repository can publish the updated tree before the write callback clears busy or after.
    LaunchedEffect(folder, busy, error, submitted) {
        if (!submitted || busy) return@LaunchedEffect
        if (error != null) submitted = false
        else if ((operation == FolderOperation.RENAME && folder.name == renameName.trim()) ||
            (operation == FolderOperation.MOVE && folder.parentId == requestedParent)) onDismiss()
    }
    when (operation) {
        FolderOperation.RENAME -> {
            val conflict = remember(folders, folder, renameName) {
                folders.any { it.id != folder.id && it.parentId == folder.parentId &&
                    LibraryFolders.key(it.name) == LibraryFolders.key(renameName.trim()) }
            }
            AppCreateFolderDialog(
                name = renameName, onNameChange = { renameName = it; submitted = false; onClearError() },
                error = if (conflict) stringResource(R.string.folder_move_conflict) else error,
                confirmEnabled = !conflict && renameName.trim() != folder.name,
                busy = busy, onConfirm = { submitted = true; onRename(folder.id, renameName) },
                onDismiss = onDismiss, title = stringResource(R.string.folder_rename),
                confirmLabel = stringResource(R.string.save),
            )
        }
        FolderOperation.MOVE -> AppFolderPicker(
            title = stringResource(R.string.folder_move_title, folder.name), folders = folders,
            movingFolderId = folder.id, selected = folder.parentId?.let { FolderDestination.Existing(it) },
            counts = counts, error = error, busy = busy,
            onSelect = { destination ->
                val parent = (destination as? FolderDestination.Existing)?.id
                requestedParent = parent
                submitted = true
                onMove(folder.id, parent)
            },
            onDismiss = onDismiss,
        )
        FolderOperation.DELETE -> ExpressiveAlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.folder_delete_title, folder.name),
                maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.related)) {
                    Text(remember(folders, folder.id) { LibraryFolders.path(folders, folder.id) },
                        style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.folder_delete_body))
                    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                ExpressiveTextButton({ onDelete(folder.id) }, enabled = !busy, destructive = true,
                    modifier = Modifier.testTag("folder_delete_confirm")) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                ExpressiveTextButton(onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) }
            },
        )
        FolderOperation.DIRECTORY, FolderOperation.ROW -> Unit
    }
}
