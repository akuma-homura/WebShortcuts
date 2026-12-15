package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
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
    val updatedBookmarks: Int = 0,
) {
    val library get() = LibrarySnapshot(incoming + retained, tags, folders)

    fun exceedsSizeLimit(): Boolean {
        // Counts have their own error messages and may still be corrected without re-reading the file.
        if (incoming.size + retained.size > BookmarkCodec.MAX_BOOKMARKS ||
            tags.size > LibraryTags.MAX_TAGS || folders.size > LibraryFolders.MAX_FOLDERS) return false
        return exceedsTagBudget() || BookmarkCodec.encode(library).toByteArray(Charsets.UTF_8).size > BookmarkCodec.MAX_JSON_BYTES
    }

    // A ZIP may map many short tag identifiers to much longer local ones. Bound the expansion
    // before building the JSON tree. Each ID needs at least its length plus two quotation marks.
    fun exceedsTagBudget(): Boolean = (incoming.asSequence() + retained.asSequence())
        .sumOf { item -> item.tagIds.sumOf { it.length + 2L } } > BookmarkCodec.MAX_JSON_BYTES

    fun previewNames(): List<String> {
        if (folders.size > LibraryFolders.MAX_FOLDERS || incoming.isEmpty()) return emptyList()
        val paths = LibraryFolders.displayPaths(folders)
        return incoming.asSequence().mapNotNull { it.folderId }.distinct().take(7).map(paths::getValue).toList()
    }
}

internal fun PreparedImport.plan(
    local: LibrarySnapshot,
    mode: ImportMode,
    autoGroup: Boolean,
    destinationFolder: FolderDestination?,
): ImportPlan {
    if (format == TransferFormat.BACKUP_ZIP) {
        return if (mode == ImportMode.REPLACE) ImportPlan(parsed.items, emptyList(), parsed.tags, parsed.folders)
        else mergeBackup(local, parsed)
    }
    val merge = mode == ImportMode.MERGE
    val existing = local.bookmarks.filterNot(BookmarkItem::isLocal).groupBy { it.url }
    // Filter first. A skipped URL must not move any of its local accounts, or create empty paths.
    val items = if (merge) parsed.items.filterNot { it.url in existing } else parsed.items
    val retained = if (merge) local.bookmarks else emptyList()
    if (items.isEmpty()) return ImportPlan(items, retained, local.tags, local.folders)
    val catalog = FolderImport(local.folders, if (autoGroup) parsed.folders else emptyList(), matchIds = false)
    val targetId = catalog.destination(destinationFolder)
    val incoming = items.map { item ->
        // HTML carries no tags. In replacement mode keep the local tags of matching URLs.
        val tags = existing[item.url].orEmpty().flatMapTo(linkedSetOf()) { it.tagIds }
        val folderId = if (autoGroup && item.folderId != null) catalog.resolve(item.folderId, targetId)
            else targetId
        item.copy(folderId = folderId, tagIds = tags)
    }
    return ImportPlan(incoming, retained, local.tags, catalog.folders)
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
            val folderId = item.folderId?.let(destinations::getValue)
            item.copy(tagIds = ids, folderId = folderId)
        }
    }
    val updatedAt = System.currentTimeMillis()
    val retained = local.bookmarks.map { item ->
        val additions = updates[item.id] ?: return@map item
        item.copy(tagIds = item.tagIds + additions, updatedAt = updatedAt)
    }
    return ImportPlan(incoming, retained, tags, mergedFolders, updates.size)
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
            val id = existing?.id ?: child(parent, folder.name, if (matchIds) folder.id else null)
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
