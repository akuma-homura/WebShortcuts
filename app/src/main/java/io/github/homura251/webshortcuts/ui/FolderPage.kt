package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderIndex
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryOrdering

data class FolderActions(
    val nameChange: (String) -> Unit = {},
    val create: (String, String?) -> Unit = { _, _ -> },
    val rename: (String, String) -> Unit = { _, _ -> },
    val editorFolder: (FolderDestination?) -> Unit = {},
    val moveFolder: (String, String?) -> Unit = { _, _ -> },
)

@Composable
internal fun EditorUiState.folderLabel(paths: Map<String, String>): String {
    if (placementCount > 1 && entryId == null && folderDestination == null) {
        return stringResource(R.string.editor_multiple_locations, placementCount)
    }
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
    onSelect: (SelectionKey) -> Unit,
    onShowSorting: (String) -> Unit,
    onCreate: () -> Unit,
    sortActions: SortActions = SortActions(),
    onMoveFolder: (String, String?) -> Unit = { _, _ -> },
) {
    AppFolderIndex(
        folders = orderedFolders,
        counts = remember(state.entries) { LibraryOrdering.folderCounts(state.entries) },
        ungroupedCount = remember(state.bookmarks, state.entries) { state.library.unfiled().size },
        query = state.folderQuery,
        onQueryChange = onFolderQueryChange,
        onOpen = { id -> onOpenFolder(FolderRoute(id)) },
        onUngrouped = { onOpenFolder(FolderRoute()) },
        enabled = state.canNavigate,
        selecting = state.selectionMode,
        canSelect = state.canSelect,
        selectedIds = remember(state.selection) {
            state.selection.filterIsInstance<SelectionKey.Folder>().mapTo(hashSetOf()) { it.folderId }
        },
        onSelect = { onSelect(SelectionKey.Folder(it)) },
        onSort = { onShowSorting(state.folderQuery) },
        onCreate = onCreate,
        inlineOrder = state.reorder?.takeIf { it.inline && it.target == OrderTarget.FOLDERS },
        sortActions = sortActions,
        onMoveFolder = onMoveFolder,
        error = state.folderError,
    )
}
