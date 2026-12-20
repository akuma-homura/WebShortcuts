package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppConfirmRemovalDialog
import io.github.homura251.webshortcuts.core.designsystem.widget.AppCreateFolderDialog
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderPicker
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination

internal enum class SelectionDialog { MOVE, ADD, RENAME, REMOVE, DELETE }

@Composable
internal fun SelectionDialogs(
    dialog: SelectionDialog,
    state: HomeUiState,
    selected: LibrarySelection,
    orderedFolders: List<BookmarkFolder>,
    counts: Map<String, Int>,
    folders: FolderActions,
    actions: SelectionActions,
    onDismiss: () -> Unit,
) {
    val busy = state.folderSaving || state.transferBusy
    val single = state.folders.firstOrNull { it.id == selected.folders.singleOrNull() }
    when (dialog) {
        SelectionDialog.ADD, SelectionDialog.MOVE -> {
            val adding = dialog == SelectionDialog.ADD
            val parents = state.folders.filter { it.id in selected.folders }.map { it.parentId }.toSet()
            val current = if (selected.entries.isNotEmpty()) state.activeFolder?.id else parents.singleOrNull()
            AppFolderPicker(
                title = stringResource(if (adding) R.string.folder_add_count else R.string.folder_move_count, state.selection.size),
                folders = orderedFolders, counts = counts, busy = busy, error = state.folderError,
                forSelection = true, movingFolderIds = selected.folders,
                selected = current?.takeUnless { adding }?.let { FolderDestination.Existing(it) },
                mixedSelection = adding || parents.size > 1,
                allowRoot = selected.folders.isNotEmpty() && selected.entries.isEmpty(),
                allowCreate = true,
                onSelect = { if (adding) it?.let(actions.add) else actions.move(it) },
                onDismiss = onDismiss,
            )
        }
        SelectionDialog.RENAME -> if (single != null) AppCreateFolderDialog(
            title = stringResource(R.string.folder_rename), name = state.newFolderName,
            onNameChange = folders.nameChange, busy = busy, error = state.folderError,
            confirmLabel = stringResource(R.string.save),
            onConfirm = { folders.rename(single.id, state.newFolderName) },
            onDismiss = onDismiss,
        )
        SelectionDialog.REMOVE -> AppConfirmRemovalDialog(
            title = if (single != null && selected.entries.isEmpty()) stringResource(R.string.folder_delete_title, single.name)
                else stringResource(R.string.library_remove_title),
            message = if (selected.entries.isEmpty()) stringResource(R.string.folder_delete_only_body, selected.folders.size)
                else stringResource(R.string.folder_delete_body, selected.folders.size, selected.entries.size),
            confirmLabel = stringResource(if (selected.entries.isEmpty()) R.string.delete else R.string.library_remove),
            busy = busy, onConfirm = actions.remove, onDismiss = onDismiss,
        )
        SelectionDialog.DELETE -> AppConfirmRemovalDialog(
            title = stringResource(R.string.library_delete_count, selected.bookmarks.size),
            message = stringResource(R.string.delete_body, selected.placementCount),
            confirmLabel = stringResource(R.string.delete_permanently),
            busy = busy, onConfirm = actions.deletePermanently, onDismiss = onDismiss,
        )
    }
}
