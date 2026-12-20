package io.github.homura251.webshortcuts.data

/** Short-lived inverse of a drop. Keep only the fields it changed, never a copy of the library. */
sealed class LibraryUndo(val count: Int) {
    internal abstract fun restore(current: LibrarySnapshot): LibrarySnapshot?

    /** Deltas never restore old bookmark metadata, tags, browser choices or files. */
    internal class Organization(before: LibrarySnapshot, after: LibrarySnapshot, count: Int) : LibraryUndo(count) {
        private val folders = Delta(before.folders, after.folders, BookmarkFolder::id)
        private val entries = Delta(before.entries, after.entries, FolderEntry::entryId)

        override fun restore(current: LibrarySnapshot): LibrarySnapshot? {
            val restored = entries.restore(current.entries) ?: return null
            val catalog = folders.restore(current.folders, keepAdded = { folder ->
                // A new destination can acquire contents or be renamed before Undo is pressed.
                restored.any { it.folderId == folder.id } ||
                    current.folders.any { it.parentId == folder.id && !folders.wasChanged(it.id) }
            }, revert = { old, expected, latest ->
                // Moving a folder only owns its parent. Preserve a subsequent rename.
                if (latest.parentId == expected.parentId) latest.copy(parentId = old.parentId) else null
            }) ?: return null
            return current.copy(folders = catalog, entries = restored)
        }
    }

    /** Preserve list slots on undo of a subtree deletion. A stale batch fails as a whole. */
    private class Delta<T : Any>(before: List<T>, after: List<T>, private val id: (T) -> String) {
        private val previous: Map<String, T>
        private val expected: Map<String, T>
        private val deleted: List<IndexedValue<T>>

        init {
            val old = before.associateBy(id)
            val next = after.associateBy(id)
            previous = old.filter { (key, value) -> key in next && next[key] != value }
            expected = next.filter { (key, value) -> old[key] != value }
            deleted = before.withIndex().filter { id(it.value) !in next }
        }

        fun wasChanged(key: String): Boolean = key in previous

        fun restore(
            current: List<T>,
            keepAdded: ((T) -> Boolean)? = null,
            revert: (T, T, T) -> T? = { old, target, latest -> old.takeIf { target == latest } },
        ): List<T>? {
            val keys = current.mapTo(hashSetOf(), id)
            if (!keys.containsAll(expected.keys) || deleted.any { id(it.value) in keys }) return null
            val result = mutableListOf<T>()
            current.forEach { item ->
                val key = id(item)
                val target = expected[key]
                val old = previous[key]
                when {
                    target == null -> result += item
                    old != null -> result += revert(old, target, item) ?: return null
                    keepAdded != null -> if (item != target || keepAdded(item)) result += item
                    target != item -> return null
                }
            }
            if (deleted.isEmpty()) return result
            // Reinsert deleted slots in one pass, including a whole subtree with many placements.
            return buildList(result.size + deleted.size) {
                var index = 0
                deleted.forEach { (slot, value) ->
                    while (index < result.size && size < slot) add(result[index++])
                    add(value)
                }
                while (index < result.size) add(result[index++])
            }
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
}
