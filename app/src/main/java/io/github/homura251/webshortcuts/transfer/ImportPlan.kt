package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.FolderEntry
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryTags
import java.util.UUID

/** Preview and commit project the same immutable source against the latest library. */
internal data class ImportPlan(
    val incoming: List<BookmarkItem>,
    val retained: List<BookmarkItem>,
    val tags: List<BookmarkTag>,
    val folders: List<BookmarkFolder>,
    val entries: List<FolderEntry>,
    val addedEntries: Int = entries.size,
    val updatedBookmarks: Int = 0,
) {
    val library get() = LibrarySnapshot(incoming + retained, tags, folders, entries)

    fun exceedsSizeLimit(): Boolean {
        // Counts have their own error messages and may still be corrected without re-reading the file.
        if (incoming.size + retained.size > BookmarkCodec.MAX_BOOKMARKS ||
            tags.size > LibraryTags.MAX_TAGS || folders.size > LibraryFolders.MAX_FOLDERS) return false
        return exceedsMetadataBudget() || BookmarkCodec.encode(library).toByteArray(Charsets.UTF_8).size > BookmarkCodec.MAX_JSON_BYTES
    }

    // A ZIP may map many short tag identifiers to much longer local ones. Bound the expansion
    // before building the JSON tree. Each ID needs at least its length plus two quotation marks.
    fun exceedsMetadataBudget(): Boolean = (incoming.asSequence() + retained.asSequence())
        .sumOf { item -> item.tagIds.sumOf { it.length + 2L } } +
        entries.sumOf { 65L + it.entryId.length + it.folderId.length + it.bookmarkId.length } > BookmarkCodec.MAX_JSON_BYTES

    fun previewNames(): List<String> {
        if (folders.size > LibraryFolders.MAX_FOLDERS || addedEntries == 0) return emptyList()
        val paths = LibraryFolders.displayPaths(folders)
        return entries.asSequence().drop(entries.size - addedEntries).map { it.folderId }.distinct().take(7).map(paths::getValue).toList()
    }
}

internal fun PreparedImport.plan(
    local: LibrarySnapshot,
    mode: ImportMode,
    autoGroup: Boolean,
    destinationFolder: FolderDestination?,
): ImportPlan {
    if (format == TransferFormat.BACKUP_ZIP) {
        return if (mode == ImportMode.REPLACE) ImportPlan(parsed.items, emptyList(), parsed.tags, parsed.folders, parsed.entries)
        else mergeBackup(local, parsed)
    }
    val merge = mode == ImportMode.MERGE
    val existing = local.bookmarks.filterNot(BookmarkItem::isLocal).groupBy { it.url }
    val retained = if (merge) local.bookmarks else emptyList()
    val prior = if (merge) local.entries else emptyList()
    if (parsed.items.isEmpty()) return ImportPlan(emptyList(), retained, local.tags, local.folders, prior, 0)

    val ids = mutableMapOf<String, String>()
    val incoming = parsed.items.mapNotNull { item ->
        val matches = existing[item.url].orEmpty()
        // Multiple browser accounts can intentionally share a URL. Reuse the first in manual
        // order without merging accounts, changing their settings or republishing their pins.
        val original = matches.firstOrNull().takeIf { merge }
        ids[item.id] = original?.id ?: item.id
        if (original != null) null else item.copy(tagIds = matches.flatMapTo(linkedSetOf()) { it.tagIds })
    }
    val catalog = FolderImport(local.folders, if (autoGroup) parsed.folders else emptyList(), matchIds = false)
    val targetId = catalog.destination(destinationFolder)
    if (autoGroup) parsed.folders.forEach { catalog.resolve(it.id, targetId) }

    // Consume one local occurrence for each matching source occurrence. Only the deficit is
    // appended, in source order, so a second merge does not even rewrite the metadata file.
    val available = prior.groupingBy { it.folderId to it.bookmarkId }.eachCount().toMutableMap()
    val result = EntryImport(prior)
    fun accept(source: FolderEntry, folderId: String) {
        val bookmarkId = ids.getValue(source.bookmarkId)
        val key = folderId to bookmarkId
        val remaining = available[key] ?: 0
        if (remaining > 0) available[key] = remaining - 1
        else result.append(source.copy(bookmarkId = bookmarkId, folderId = folderId))
    }
    if (targetId != null) {
        // Our own HTML export places unfiled sites at the root, outside any H3.
        val filed = parsed.entries.mapTo(hashSetOf()) { it.bookmarkId }
        parsed.items.filterNot { it.id in filed }.forEach {
            accept(FolderEntry(bookmarkId = it.id, folderId = targetId, position = 0, createdAt = it.createdAt), targetId)
        }
    }
    parsed.entries.forEach { entry ->
        val folderId = if (autoGroup) catalog.resolve(entry.folderId, targetId) else targetId
        if (folderId != null) accept(entry, folderId)
    }
    return ImportPlan(incoming, retained, local.tags, catalog.folders, result.entries, result.entries.size - prior.size)
}

private fun mergeBackup(local: LibrarySnapshot, parsed: ParsedImport): ImportPlan {
    val folders = FolderImport(local.folders, parsed.folders, matchIds = true)
    // Resolving a child first may allocate its parent early. Append new folders in the ZIP's
    // manual order, even when the first item is a descendant of the last root folder.
    val destinations = parsed.folders.associate { it.id to folders.resolve(it.id) }
    val added = folders.folders.drop(local.folders.size).associateBy { it.id }
    val mergedFolders = local.folders + destinations.values.distinct().mapNotNull(added::get)

    val tags = local.tags.toMutableList()
    val byId = tags.associateBy { it.id }
    val byName = tags.associateBy { LibraryTags.key(it.name) }
    val mapping = parsed.tags.associate { incoming ->
        val match = byId[incoming.id] ?: byName[LibraryTags.key(incoming.name)] ?: incoming.also { tags += it }
        incoming.id to match.id
    }
    val existing = local.bookmarks.associateBy { it.id }
    val updates = mutableMapOf<String, Set<String>>()
    val incoming = parsed.items.mapNotNull { item ->
        val ids = item.tagIds.mapTo(linkedSetOf(), mapping::getValue)
        val original = existing[item.id]
        if (original != null) {
            if (!original.tagIds.containsAll(ids)) updates[item.id] = ids
            null
        } else {
            item.copy(tagIds = ids)
        }
    }
    val updatedAt = System.currentTimeMillis()
    val retained = local.bookmarks.map { item ->
        val additions = updates[item.id] ?: return@map item
        item.copy(tagIds = item.tagIds + additions, updatedAt = updatedAt)
    }
    // A ZIP carries stable occurrence IDs. Keep subsequent local moves when merging it again.
    val known = local.entries.mapTo(hashSetOf()) { it.entryId }
    val result = EntryImport(local.entries)
    parsed.entries.sortedBy { it.position }.forEach { entry ->
        if (entry.entryId !in known) result.append(entry.copy(folderId = destinations.getValue(entry.folderId)))
    }
    return ImportPlan(incoming, retained, tags, mergedFolders, result.entries,
        result.entries.size - local.entries.size, updates.size)
}

private class EntryImport(local: List<FolderEntry>) {
    val entries = local.toMutableList()
    private val next = local.groupBy { it.folderId }
        .mapValues { (_, rows) -> rows.maxOf { it.position }.toLong() + 1 }.toMutableMap()

    fun append(entry: FolderEntry) {
        val position = next[entry.folderId] ?: 0L
        require(position <= Int.MAX_VALUE) { "目录位置超出范围" }
        entries += entry.copy(position = position.toInt())
        next[entry.folderId] = position + 1
    }
}

/** Resolve siblings by name, never by a flattened path. Only ZIP IDs identify existing folders. */
private class FolderImport(
    local: List<BookmarkFolder>,
    source: List<BookmarkFolder>,
    private val matchIds: Boolean,
) {
    val folders = local.toMutableList()
    private val byId = local.associateBy { it.id }
    private val byName = local.associateBy { it.parentId to LibraryFolders.key(it.name) }.toMutableMap()
    private val sourceById = source.associateBy { it.id }
    private val mapped = mutableMapOf<String, String>()
    private val used = byId.keys.toMutableSet()

    fun destination(choice: FolderDestination?): String? = when (choice) {
        null -> null
        is FolderDestination.Existing -> {
            require(choice.id in byId) { "所选文件夹已不可用，请重新选择" }
            choice.id
        }
        is FolderDestination.New -> {
            require(choice.parentId == null || choice.parentId in byId) { "所选上级文件夹已不可用，请重新选择" }
            child(choice.parentId, LibraryFolders.name(choice.name))
        }
    }

    fun resolve(sourceId: String, rootId: String? = null): String {
        val missing = mutableListOf<BookmarkFolder>()
        var cursor: String? = sourceId
        while (cursor != null && cursor !in mapped) {
            val folder = sourceById.getValue(cursor)
            missing += folder
            cursor = folder.parentId
        }
        var parent = cursor?.let(mapped::getValue) ?: rootId
        missing.asReversed().forEach { folder ->
            val existing = if (matchIds) byId[folder.id] else null
            val keepId = matchIds || (parent == null && HtmlImportGrouping.isToolbar(folder))
            val id = existing?.id ?: child(parent, folder.name, if (keepId) folder.id else null)
            mapped[folder.id] = id
            parent = id
        }
        return mapped.getValue(sourceId)
    }

    private fun child(parentId: String?, name: String, preferredId: String? = null): String {
        val key = parentId to LibraryFolders.key(name)
        return byName.getOrPut(key) {
            var attempt = 0
            var id = preferredId
            while (id == null || id in used) {
                val seed = "WebShortcuts import\u0000${parentId.orEmpty()}\u0000${key.second}\u0000${attempt++}"
                id = UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
            }
            used += id
            BookmarkFolder(id, name, parentId).also { folders += it }
        }.id
    }
}
