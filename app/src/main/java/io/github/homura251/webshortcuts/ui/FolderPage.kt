package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppDirectoryMenu
import io.github.homura251.webshortcuts.core.designsystem.widget.AppDirectoryTrail
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderIndex
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderOperation
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryOrdering

data class FolderActions(
    val nameChange: (String) -> Unit = {},
    val create: (String, String?) -> Unit = { _, _ -> },
    val rename: (String, String) -> Unit = { _, _ -> },
    val delete: (String) -> Unit = {},
    val moveSelected: (String?) -> Unit = {},
    val editorFolder: (FolderDestination?) -> Unit = {},
    val moveFolder: (String, String?) -> Unit = { _, _ -> },
)

internal data class DirectoryActions(
    val showMenu: () -> Unit = {},
    val showFolderMenu: (String) -> Unit = {},
    val goRoot: () -> Unit = {},
)

internal enum class FolderOperation { DIRECTORY, ROW, RENAME, MOVE, DELETE }

/** One owner for both directory views. No modal ever renders another copy of the catalog. */
@Composable
internal fun rememberDirectoryActions(
    state: HomeUiState,
    orderedFolders: List<BookmarkFolder>,
    folderActions: FolderActions,
    onOpenFolder: (FolderRoute) -> Unit,
    onRoot: () -> Unit,
    onCreate: (String?) -> Unit,
    onAdd: () -> Unit,
    onSort: () -> Unit,
    onCut: (String) -> Unit,
    onPaste: ((FolderRoute?) -> Unit)?,
): DirectoryActions {
    var operation by rememberSaveable { mutableStateOf<FolderOperation?>(null) }
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun open(next: FolderOperation, id: String?) {
        focus.clearFocus()
        keyboard?.hide()
        folderActions.nameChange("")
        targetId = id
        operation = next
    }
    fun close() { operation = null; targetId = null }
    val actions = DirectoryActions(
        showMenu = { if (state.canNavigate) open(FolderOperation.DIRECTORY, state.activeFolder?.id) },
        // The drag controller cancels the transient reorder draft immediately before invoking this.
        // The previously composed state can still have reorder.inline == true for this frame.
        showFolderMenu = { id -> open(FolderOperation.ROW, id) },
        goRoot = onRoot,
    )
    val active = operation ?: return actions
    if (state.loading) return actions
    val folder = orderedFolders.firstOrNull { it.id == targetId }
    if (state.error != null || (targetId != null && folder == null)) {
        LaunchedEffect(targetId) { close() }
        return actions
    }
    val busy = state.folderSaving || state.transferBusy
    if (active == FolderOperation.ROW || active == FolderOperation.DIRECTORY) {
        val current = active == FolderOperation.DIRECTORY
        val unfiled = current && state.inFolder && state.activeFolder?.id == null
        val destination = if (current) state.activeFolder else FolderRoute(requireNotNull(folder).id)
        val canPaste = state.clipboard?.allowedIn(state, destination) == true
        AppDirectoryMenu(
            folder = folder,
            current = current,
            unfiled = unfiled,
            enabled = state.canNavigate,
            onOpen = { id -> close(); onOpenFolder(FolderRoute(id)) },
            onCreate = { close(); onCreate(folder?.id) },
            onAdd = { close(); onAdd() },
            onPaste = onPaste?.takeIf { canPaste }?.let { paste -> { close(); paste(destination) } },
            pasteToUnfiled = destination == null && state.clipboard !is LibraryClipboard.Folder,
            onSort = { close(); onSort() },
            onCut = { id -> close(); onCut(id) },
            onOperation = { operation = it },
            onDismiss = ::close,
        )
    } else if (folder != null) {
        val counts = remember(state.entries) { LibraryOrdering.entryCounts(state.entries) }
        AppFolderOperation(
            operation = active, folder = folder, folders = orderedFolders, counts = counts,
            busy = busy, error = state.folderError, onRename = folderActions.rename, onDelete = folderActions.delete,
            onMove = folderActions.moveFolder, onClearError = { folderActions.nameChange("") },
            onDismiss = { if (!busy) { close(); folderActions.nameChange("") } },
        )
    }
    return actions
}

/** IDs, not display text or path separators, identify ancestors. Bound malformed input as well. */
internal fun directoryTrail(folders: List<BookmarkFolder>, id: String?): List<BookmarkFolder> {
    val byId = folders.associateBy { it.id }
    val seen = hashSetOf<String>()
    val reversed = mutableListOf<BookmarkFolder>()
    var cursor = id?.let(byId::get)
    while (cursor != null && seen.add(cursor.id)) {
        reversed += cursor
        cursor = cursor.parentId?.let(byId::get)
    }
    return reversed.asReversed()
}

@Composable
internal fun DirectoryTrail(state: HomeUiState, directory: DirectoryActions, onOpenFolder: (FolderRoute) -> Unit) {
    val trail = remember(state.folders, state.activeFolder) { directoryTrail(state.folders, state.activeFolder?.id) }
    AppDirectoryTrail(
        trail, enabled = state.canNavigate, onRoot = directory.goRoot, onMenu = directory.showMenu,
        onOpen = { onOpenFolder(FolderRoute(it)) },
    )
}

@Composable
internal fun EditorUiState.folderLabel(paths: Map<String, String>): String {
    val pending = newFolder ?: return folderId?.let { paths[it] } ?: stringResource(R.string.folder_ungrouped)
    val parent = pending.parentId?.let { paths[it] ?: stringResource(R.string.editor_folder_parent_deleted) }
    return stringResource(R.string.editor_folder_pending, listOfNotNull(parent, pending.name).joinToString(" / "))
}

@Composable
internal fun FolderPage(
    state: HomeUiState,
    orderedFolders: List<BookmarkFolder>,
    onFolderQueryChange: (String) -> Unit,
    onOpenFolder: (FolderRoute) -> Unit,
    onShowSorting: (String) -> Unit,
    onCreate: () -> Unit,
    directory: DirectoryActions = DirectoryActions(),
    sortActions: SortActions = SortActions(),
    onMoveFolder: (String, String?) -> Unit = { _, _ -> },
) {
    AppFolderIndex(
        folders = orderedFolders,
        counts = remember(state.entries) { LibraryOrdering.entryCounts(state.entries) },
        ungroupedCount = remember(state.entries) { state.entries.count { it.folderId == null } },
        query = state.folderQuery,
        onQueryChange = onFolderQueryChange,
        onOpen = { id -> onOpenFolder(FolderRoute(id)) },
        onUngrouped = { onOpenFolder(FolderRoute()) },
        enabled = state.canNavigate,
        directory = directory,
        onSort = { onShowSorting(state.folderQuery) },
        onCreate = onCreate,
        inlineOrder = state.reorder?.takeIf { it.inline && it.target == OrderTarget.FOLDERS },
        sortActions = sortActions,
        onMoveFolder = onMoveFolder,
        error = state.folderError,
    )
}
