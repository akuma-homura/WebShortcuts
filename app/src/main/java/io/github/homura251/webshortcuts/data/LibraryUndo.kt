package io.github.homura251.webshortcuts.data

/** Short-lived inverse of a drop. Keep only the fields it changed, never a copy of the library. */
sealed class LibraryUndo(val count: Int) {
    internal abstract fun restore(current: LibrarySnapshot): LibrarySnapshot?

    internal class PreviousLocation(val folderId: String?, val updatedAt: Long)

    internal class MoveBookmarks(
        private val previous: Map<String, PreviousLocation>,
        private val destination: String?,
        private val created: BookmarkFolder?,
        private val movedAt: Long,
    ) : LibraryUndo(previous.size) {
        override fun restore(current: LibrarySnapshot): LibrarySnapshot? {
            var restored = 0
            val items = current.bookmarks.map { item ->
                val original = previous[item.id] ?: return@map item
                if (item.folderId != destination) return null
                restored++
                // Restore the sort position unless a later edit supplied a different timestamp.
                item.copy(folderId = original.folderId,
                    updatedAt = if (item.updatedAt == movedAt) original.updatedAt else item.updatedAt)
            }
            if (restored != count) return null
            // Remove a freshly created directory only if nobody has edited it or added contents.
            val folders = if (created != null && items.none { it.folderId == created.id } &&
                current.folders.none { it.parentId == created.id }) current.folders - created else current.folders
            return current.copy(bookmarks = items, folders = folders)
        }
    }

    internal class AddTag(
        before: BookmarkItem,
        private val tagId: String,
        private val taggedAt: Long,
    ) : LibraryUndo(1) {
        private val bookmarkId = before.id
        private val previousTime = before.updatedAt
        private val expected = before.tagIds + tagId

        override fun restore(current: LibrarySnapshot): LibrarySnapshot? {
            val item = current.bookmarks.firstOrNull { it.id == bookmarkId } ?: return null
            if (item.tagIds != expected) return null
            val restored = item.copy(tagIds = item.tagIds - tagId,
                updatedAt = if (item.updatedAt == taggedAt) previousTime else item.updatedAt)
            return current.copy(bookmarks = current.bookmarks.map { if (it.id == bookmarkId) restored else it })
        }
    }

    internal class MoveFolder(
        private val id: String,
        private val previousParent: String?,
        private val destination: String?,
    ) : LibraryUndo(1) {
        override fun restore(current: LibrarySnapshot): LibrarySnapshot? {
            val folder = current.folders.firstOrNull { it.id == id } ?: return null
            if (folder.parentId != destination) return null
            return current.copy(folders = current.folders.map {
                if (it.id == id) it.copy(parentId = previousParent) else it
            })
        }
    }
}
