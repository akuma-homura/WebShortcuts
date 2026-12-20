package io.github.homura251.webshortcuts.ui

import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibrarySnapshot

data class SelectionActions(
    val begin: () -> Unit = {},
    val toggle: (SelectionKey) -> Unit = {},
    val selectAll: () -> Unit = {},
    val cancel: () -> Unit = {},
    val move: (FolderDestination?) -> Unit = {},
    val add: (FolderDestination) -> Unit = {},
    val remove: () -> Unit = {},
    val deletePermanently: () -> Unit = {},
    val editEntry: (String) -> Unit = {},
)

/** Copies preserve multiplicity. Shared metadata edits and permanent deletion act once per ID. */
internal class LibrarySelection(keys: Set<SelectionKey>, library: LibrarySnapshot) {
    val folders = keys.filterIsInstance<SelectionKey.Folder>().mapTo(linkedSetOf()) { it.folderId }
    val entries = keys.filterIsInstance<SelectionKey.Entry>().mapTo(linkedSetOf()) { it.entryId }
    val occurrences: List<String>
    val bookmarks: Set<String>
    val placementCount: Int

    init {
        val byId = if (entries.isEmpty()) emptyMap() else library.entries.associateBy { it.entryId }
        occurrences = keys.mapNotNull {
            when (it) {
                is SelectionKey.Bookmark -> it.bookmarkId
                is SelectionKey.Entry -> byId[it.entryId]?.bookmarkId
                is SelectionKey.Folder -> null
            }
        }
        bookmarks = occurrences.toSet()
        placementCount = library.entries.count { it.bookmarkId in bookmarks }
    }
}
