package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderIndex
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.TagFilter

@Composable
internal fun FolderPage(
    state: HomeUiState,
    orderedTags: List<BookmarkTag>,
    onFolderQueryChange: (String) -> Unit,
    onOpenFolder: (TagFilter) -> Unit,
    onManage: () -> Unit,
    onShowSorting: (String) -> Unit,
    onCreate: () -> Unit = onManage,
) {
    AppFolderIndex(
        folders = orderedTags,
        counts = remember(state.bookmarks) { LibraryOrdering.tagCounts(state.bookmarks) },
        ungroupedCount = remember(state.bookmarks) { state.bookmarks.count { it.tagIds.isEmpty() } },
        query = state.folderQuery,
        onQueryChange = onFolderQueryChange,
        onOpen = { id -> onOpenFolder(TagFilter(setOf(id))) },
        onUngrouped = { onOpenFolder(TagFilter(untagged = true)) },
        enabled = state.canNavigate,
        onManage = onManage,
        onSort = { onShowSorting(state.folderQuery) },
        onCreate = onCreate,
    )
}
