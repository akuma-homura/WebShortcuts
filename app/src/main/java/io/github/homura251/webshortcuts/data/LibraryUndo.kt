package io.github.homura251.webshortcuts.data

/** Short-lived inverse of a drop. Keep only the fields it changed, never a copy of the library. */
sealed class LibraryUndo(val count: Int) {
    internal abstract fun restore(current: LibrarySnapshot): LibrarySnapshot?

    /** This inverse can delete a bookmark, so reject even a single later edit or additional link. */
    internal class Duplicate(snapshot: LibrarySnapshot, val copiedId: String) : LibraryUndo(1) {
        val copied = snapshot.bookmarks.single { it.id == copiedId }
        private val entries = snapshot.entries.filter { it.bookmarkId == copiedId }

        override fun restore(current: LibrarySnapshot): LibrarySnapshot? {
            if (current.bookmarks.firstOrNull { it.id == copiedId } != copied ||
                current.entries.filter { it.bookmarkId == copiedId } != entries) return null
            return current.copy(
                bookmarks = current.bookmarks.filterNot { it.id == copiedId },
                entries = LibraryEntries.normalize(current.entries.filterNot { it.bookmarkId == copiedId }),
            )
        }
    }

    /** Keep just the touched rows and their original slots. Other entries and edited content survive. */
    internal class Entries(
        before: LibrarySnapshot,
        after: LibrarySnapshot,
        private val touched: Set<String>,
        private val created: BookmarkFolder? = null,
        private val movedAt: Long? = null,
    ) : LibraryUndo(touched.size) {
        private val previous = before.entries.withIndex().filter { it.value.entryId in touched }
        private val expected = after.entries.filter { it.entryId in touched }.associateBy { it.entryId }
        private val timestamps = if (movedAt == null) emptyMap() else {
            val ids = expected.values.mapTo(mutableSetOf(), BookmarkEntry::bookmarkId)
            before.bookmarks.filter { it.id in ids }.associate { it.id to it.updatedAt }
        }

        override fun restore(current: LibrarySnapshot): LibrarySnapshot? {
            // Other items may have been added or removed, changing only the numeric sort index.
            val live = current.entries.filter { it.entryId in touched }
            if (live.size != expected.size || live.any {
                expected[it.entryId]?.copy(sortOrder = it.sortOrder) != it
            }) return null
            val untouched = current.entries.filterNot { it.entryId in touched }
            val remaining = untouched.groupBy { it.folderId }
            val original = previous.map { it.value }.groupBy { it.folderId }
            val positions = mutableMapOf<String, Int>()
            for (folder in remaining.keys + original.keys) {
                val kept = remaining[folder].orEmpty().sortedBy { it.sortOrder }
                val slots = original[folder].orEmpty().sortedBy { it.sortOrder }.map { IndexedValue(it.sortOrder, it) }
                insertAtSlots(kept, slots).forEachIndexed { index, entry -> positions[entry.entryId] = index }
            }
            val entries = insertAtSlots(untouched, previous).map { it.copy(sortOrder = positions.getValue(it.entryId)) }
            val items = current.bookmarks.map { item ->
                val time = timestamps[item.id]
                if (time != null && item.updatedAt == movedAt) item.copy(updatedAt = time) else item
            }
            val folders = if (created != null && entries.none { it.folderId == created.id } &&
                current.folders.none { it.parentId == created.id }) current.folders - created else current.folders
            return LibraryEntries.project(current.copy(bookmarks = items, folders = folders, entries = entries))
        }

        private fun insertAtSlots(
            base: List<BookmarkEntry>, slots: List<IndexedValue<BookmarkEntry>>,
        ): List<BookmarkEntry> = buildList(base.size + slots.size) {
            val kept = base.iterator()
            for ((index, entry) in slots) {
                while (size < index && kept.hasNext()) add(kept.next())
                add(entry)
            }
            while (kept.hasNext()) add(kept.next())
        }
    }

    internal class ReorderEntries(
        private val folderId: String?,
        private val previous: List<String>,
        private val expected: List<String>,
    ) : LibraryUndo(previous.size) {
        override fun restore(current: LibrarySnapshot): LibrarySnapshot? {
            if (LibraryEntries.inFolder(current, folderId).map { it.entryId } != expected) return null
            return current.copy(entries = LibraryEntries.reorder(current, folderId, expected, previous))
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
