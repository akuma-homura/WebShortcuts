package io.github.homura251.webshortcuts.data

/** Pure plans evaluated under the repository lock. No operation mutates or stages a cut in storage. */
internal data class EntryChange(val result: LibrarySnapshot, val undo: LibraryUndo)

internal object EntryOperations {
    fun onSave(
        library: LibrarySnapshot, item: BookmarkItem, isNew: Boolean, entryId: String?,
        changePlacement: Boolean = entryId != null,
    ): List<BookmarkEntry> {
        check(item.folderId == null || library.folders.any { it.id == item.folderId }) { "目标文件夹已被删除" }
        // Even a stale background refresh must not move a shortcut or revive a detached bookmark.
        if (!isNew && !changePlacement) return library.entries
        val locations = library.entries.filter { it.bookmarkId == item.id }
        val target = if (entryId == null) {
            check(locations.size <= 1) { "此收藏有多个快捷方式，请在相应目录中移动" }
            locations.singleOrNull()
        } else locations.firstOrNull { it.entryId == entryId }
            ?: error("正在编辑的快捷方式已被移除，请重新选择")
        return when {
            target != null -> LibraryEntries.move(library, setOf(target.entryId), item.folderId)
            else -> library.entries + LibraryEntries.additions(library, listOf(item.id), item.folderId)
        }
    }

    fun move(
        before: LibrarySnapshot, entryIds: Set<String>, folderId: String?, created: BookmarkFolder? = null,
    ): EntryChange? {
        val target = before.withFolder(created)
        val entries = LibraryEntries.move(target, entryIds, folderId)
        val touched = before.entries.filter { it.entryId in entryIds && it.folderId != folderId }
            .mapTo(mutableSetOf(), BookmarkEntry::entryId)
        if (touched.isEmpty()) return null
        return changed(before, target.copy(entries = entries), touched, created)
    }

    fun copy(
        before: LibrarySnapshot, bookmarkIds: List<String>, folderId: String?, created: BookmarkFolder? = null,
    ): EntryChange {
        val target = before.withFolder(created)
        val added = LibraryEntries.additions(target, bookmarkIds, folderId)
        return changed(before, target.copy(entries = target.entries + added),
            added.mapTo(mutableSetOf(), BookmarkEntry::entryId), created)
    }

    fun remove(before: LibrarySnapshot, entryIds: Set<String>): EntryChange {
        LibraryEntries.selected(before, entryIds)
        val remaining = LibraryEntries.normalize(before.entries.filterNot { it.entryId in entryIds })
        return changed(before, before.copy(entries = remaining), entryIds.toSet())
    }

    fun reorder(
        before: LibrarySnapshot, folderId: String?, baseOrder: List<String>, orderedScope: List<String>,
    ): EntryChange? {
        val entries = LibraryEntries.reorder(before, folderId, baseOrder, orderedScope)
        if (entries == before.entries) return null
        val result = before.copy(entries = entries)
        val expected = LibraryEntries.inFolder(result, folderId).map { it.entryId }
        return EntryChange(result, LibraryUndo.ReorderEntries(folderId, baseOrder.toList(), expected))
    }

    /** Compatibility with bookmark-based moves. Never move every reference of a shared object. */
    fun moveBookmarks(
        before: LibrarySnapshot, bookmarkIds: Set<String>, folderId: String?, created: BookmarkFolder? = null,
    ): EntryChange? {
        val target = before.withFolder(created)
        check(folderId == null || target.folders.any { it.id == folderId }) { "目标文件夹已被删除" }
        val selected = target.bookmarks.filter { it.id in bookmarkIds }
        check(selected.isNotEmpty() && selected.size == bookmarkIds.size) { "所选收藏已被删除，请重新选择" }
        val primary = target.entries.asReversed().associateBy(BookmarkEntry::bookmarkId)
        val ids = selected.filter { it.folderId != folderId }.mapTo(linkedSetOf(), BookmarkItem::id)
        if (ids.isEmpty()) return null
        val moving = ids.mapNotNullTo(linkedSetOf()) { primary[it]?.entryId }
        val moved = if (moving.isEmpty()) target else target.copy(entries = LibraryEntries.move(target, moving, folderId))
        val detached = ids.filterNot { it in primary }
        val added = if (detached.isEmpty()) emptyList() else LibraryEntries.additions(moved, detached, folderId)
        val time = System.currentTimeMillis()
        val items = moved.bookmarks.map { if (it.id in ids) it.copy(updatedAt = time) else it }
        return changed(before, moved.copy(entries = moved.entries + added, bookmarks = items),
            moving + added.map { it.entryId }, created, time)
    }

    private fun LibrarySnapshot.withFolder(created: BookmarkFolder?) =
        if (created == null) this else copy(folders = folders + created)

    private fun changed(
        before: LibrarySnapshot, after: LibrarySnapshot, touched: Set<String>,
        created: BookmarkFolder? = null, movedAt: Long? = null,
    ): EntryChange {
        val result = LibraryEntries.project(after)
        return EntryChange(result, LibraryUndo.Entries(before, result, touched, created, movedAt))
    }
}
