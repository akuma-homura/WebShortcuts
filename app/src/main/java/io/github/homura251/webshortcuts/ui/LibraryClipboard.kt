package io.github.homura251.webshortcuts.ui

import io.github.homura251.webshortcuts.data.BookmarkEntry
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkRepository
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryUndo

/** An in-memory intent, never a deletion. It survives navigation and configuration changes only. */
sealed class LibraryClipboard(val count: Int, val cut: Boolean, internal val epoch: Long) {
    internal class Shortcuts(
        val originals: List<BookmarkEntry>, cut: Boolean, epoch: Long,
    ) : LibraryClipboard(originals.size, cut, epoch)
    internal class Favorites(val ids: Set<String>, epoch: Long) : LibraryClipboard(ids.size, false, epoch)
    internal class Folder(val original: BookmarkFolder, epoch: Long) : LibraryClipboard(1, true, epoch)

    /** Root is the top level for folders. Root pastes of shortcuts go into 未归档. */
    internal fun allowedIn(home: HomeUiState, destination: FolderRoute? = home.activeFolder): Boolean {
        if (home.page != HomePage.FOLDERS || !home.canNavigate) return false
        if (destination?.existsIn(home.folders) == false) return false
        val target = destination?.id
        return when (this) {
            is Folder -> {
                if (destination != null && target == null) return false
                original.parentId != target && original.id != target &&
                    target !in LibraryFolders.descendantIds(home.folders, original.id) &&
                    home.folders.none { it.parentId == target && LibraryFolders.key(it.name) == LibraryFolders.key(original.name) }
            }
            is Shortcuts -> !cut || originals.any { it.folderId != target }
            is Favorites -> true
        }
    }

    /** Called inside the app mutation mutex; the repository revalidates again at commit. */
    internal suspend fun paste(repository: BookmarkRepository, target: String?): LibraryUndo? {
        val snapshot = repository.librarySnapshot()
        return when (this) {
            is Folder -> {
                check(snapshot.folders.any { it == original }) { "文件夹位置或名称已变，请重新剪切" }
                repository.moveFolder(original.id, target)
            }
            is Favorites -> repository.copyBookmarksWithUndo(ids, target)
            is Shortcuts -> {
                val current = snapshot.entries.associateBy { it.entryId }
                check(originals.all { before ->
                    current[before.entryId]?.let { it.copy(sortOrder = before.sortOrder) == before } == true
                }) { "原快捷方式已变化，请重新选择" }
                val ids = originals.mapTo(linkedSetOf()) { it.entryId }
                if (cut) repository.moveEntriesWithUndo(ids, target)
                else repository.copyEntriesWithUndo(ids, target)
            }
        }
    }
}

/** Never guess a placement for a drawer item shared by several directories. */
internal fun LibrarySnapshot.unambiguousEntries(bookmarkIds: Set<String>): Set<String>? {
    val grouped = entries.filter { it.bookmarkId in bookmarkIds }.groupBy { it.bookmarkId }
    return bookmarkIds.mapTo(linkedSetOf()) { grouped[it]?.singleOrNull()?.entryId ?: return null }
}

internal fun HomeUiState.stageClipboard(ids: Set<String>, cut: Boolean, epoch: Long): LibraryClipboard? {
    if (folderIndex || ids.isEmpty()) return null
    if (!inFolder && !cut) return LibraryClipboard.Favorites(ids.toSet(), epoch)
    val keys = if (inFolder) ids else library.unambiguousEntries(ids) ?: return null
    val selected = entries.filter { it.entryId in keys && (!inFolder || it.folderId == folder?.id) }
    if (selected.size != keys.size) return null
    return LibraryClipboard.Shortcuts(selected.sortedBy { it.sortOrder }, cut, epoch)
}

/** Explicitly distinguish a row key from a canonical bookmark in UI callbacks. */
data class ShortcutActions(
    val selectEntry: (String) -> Unit = {},
    val editEntry: (BookmarkItem, String) -> Unit = { _, _ -> },
    val stage: (Set<String>, Boolean) -> Unit = { _, _ -> },
    val cutFolder: (String) -> Unit = {},
    val paste: (FolderRoute?) -> Unit = {},
    val cancel: () -> Unit = {},
    val remove: (Set<String>) -> Unit = {},
    val duplicate: (String) -> Unit = {},
)
