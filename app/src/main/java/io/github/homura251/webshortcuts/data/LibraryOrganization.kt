package io.github.homura251.webshortcuts.data

/** All inputs refer to the same locked snapshot. Returning a new one keeps mixed moves atomic. */
internal fun LibrarySnapshot.place(
    destination: FolderDestination?,
    folderIds: Set<String> = emptySet(),
    entryIds: Set<String> = emptySet(),
    addBookmarkIds: List<String> = emptyList(),
): LibrarySnapshot {
    checkSelected(folderIds, entryIds)
    if (addBookmarkIds.isNotEmpty()) {
        val known = bookmarks.mapTo(hashSetOf()) { it.id }
        check(known.containsAll(addBookmarkIds)) { "所选收藏已被删除，请重新选择" }
    }
    val created = (destination as? FolderDestination.New)?.let {
        BookmarkFolder(name = LibraryFolders.name(it.name), parentId = it.parentId)
    }
    val targetId = created?.id ?: (destination as? FolderDestination.Existing)?.id
    check(created != null || targetId == null || folders.any { it.id == targetId }) { "目标文件夹已被删除" }
    val catalog = if (created != null) folders + created else folders
    val movedFolders = if (folderIds.isEmpty()) catalog else {
        val error = LibraryFolders.MoveTargets(catalog, folderIds).error(targetId)
        require(error == null) { error.orEmpty() }
        catalog.map { if (it.id in folderIds) it.copy(parentId = targetId) else it }
    }
    if (entryIds.isEmpty() && addBookmarkIds.isEmpty()) return copy(folders = movedFolders)

    requireNotNull(targetId) { "请选择目标文件夹" }
    // Preserve the order of the selection, including repeated occurrences of the same bookmark.
    val byId = entries.associateBy { it.entryId }
    var next = (entries.maxOfOrNull { if (it.folderId == targetId) it.position else -1 } ?: -1).toLong() + 1
    fun nextPosition(): Int {
        require(next <= Int.MAX_VALUE) { "目录位置超出范围" }
        return (next++).toInt()
    }
    val moved = entryIds.associateWith { id ->
        val entry = byId.getValue(id)
        if (entry.folderId == targetId) entry else entry.copy(folderId = targetId, position = nextPosition())
    }
    val result = entries.mapTo(mutableListOf()) { moved[it.entryId] ?: it }
    addBookmarkIds.forEach {
        result += FolderEntry(bookmarkId = it, folderId = targetId, position = nextPosition())
    }
    return copy(folders = movedFolders, entries = result)
}

/** Removing the last reference makes an item unfiled without touching its stable identity. */
internal fun LibrarySnapshot.removePlacements(folderIds: Set<String>, entryIds: Set<String>): LibrarySnapshot {
    checkSelected(folderIds, entryIds)
    val removed = LibraryFolders.subtreeIds(folders, folderIds)
    return copy(
        folders = folders.filterNot { it.id in removed },
        entries = entries.filterNot { it.folderId in removed || it.entryId in entryIds },
    )
}

private fun LibrarySnapshot.checkSelected(folderIds: Set<String>, entryIds: Set<String>) {
    check(folders.count { it.id in folderIds } == folderIds.size &&
        entries.count { it.entryId in entryIds } == entryIds.size) { "所选项目已变化，请重新选择" }
}
