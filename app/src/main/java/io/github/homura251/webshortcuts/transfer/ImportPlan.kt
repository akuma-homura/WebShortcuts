package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkEntry
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryEntries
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
    val entries: List<BookmarkEntry>,
    val addedEntries: Int,
    val updatedBookmarks: Int = 0,
    private val checkTagExpansion: Boolean = true,
) {
    val library get() = LibrarySnapshot(incoming + retained, tags, folders, entries)

    fun exceedsSizeLimit(): Boolean {
        // Counts have their own error messages and may still be corrected without re-reading the file.
        if (incoming.size + retained.size > BookmarkCodec.MAX_BOOKMARKS ||
            tags.size > LibraryTags.MAX_TAGS || folders.size > LibraryFolders.MAX_FOLDERS ||
            entries.size > LibraryEntries.MAX_ENTRIES) return false
        return exceedsTagBudget() || BookmarkCodec.encode(library).toByteArray(Charsets.UTF_8).size > BookmarkCodec.MAX_LIBRARY_BYTES
    }

    // A ZIP may map many short tag identifiers to much longer local ones. Bound the expansion
    // before building the JSON tree. Each ID needs at least its length plus two quotation marks.
    fun exceedsTagBudget(): Boolean = checkTagExpansion && (incoming.asSequence() + retained.asSequence())
        .sumOf { item -> item.tagIds.sumOf { it.length + 2L } } > BookmarkCodec.MAX_JSON_BYTES

    fun previewNames(): List<String> {
        if (folders.size > LibraryFolders.MAX_FOLDERS || addedEntries == 0) return emptyList()
        val paths = LibraryFolders.displayPaths(folders)
        return entries.asSequence().drop(entries.size - addedEntries)
            .mapNotNull { it.folderId }.distinct().take(7).map(paths::getValue).toList()
    }
}

internal fun PreparedImport.plan(
    local: LibrarySnapshot,
    mode: ImportMode,
    autoGroup: Boolean,
    destinationFolder: FolderDestination?,
): ImportPlan {
    if (format == TransferFormat.BACKUP_ZIP) {
        // An exact restore cannot expand any tag IDs. A valid v7 ZIP must still be restorable
        // if its metadata was above the old 4 MiB limit but within the current 6 MiB limit.
        return if (mode == ImportMode.REPLACE || local == LibrarySnapshot())
            ImportPlan(parsed.items, emptyList(), parsed.tags, parsed.folders,
                parsed.entries, parsed.entries.size, checkTagExpansion = false)
        else mergeBackup(local, parsed)
    }
    val merge = mode == ImportMode.MERGE
    val byId = local.bookmarks.associateBy { it.id }
    // Keep the existing browser-replacement fallback for tags, but never propagate one
    // account's settings to another known ID. Compute each shared URL's tag union only once.
    val tagsByUrl = if (merge) emptyMap() else local.bookmarks.filterNot(BookmarkItem::isLocal)
        .groupBy { it.url }.mapValues { (_, accounts) -> accounts.flatMapTo(linkedSetOf()) { it.tagIds } }
    val retained = if (merge) local.bookmarks else emptyList()
    val placements = PlacementImport(if (merge) local.entries else emptyList(), parsed.entries)
    val incoming = mutableListOf<BookmarkItem>()
    val mapped = mutableMapOf<String, String>()
    val reserved = parsed.items.mapTo(mutableSetOf()) { it.id }
    parsed.items.forEach { item ->
        // HTML is untrusted: an embedded ID must never retarget an existing launcher shortcut
        // to a different URL or turn a local document into a web link, even in replace mode.
        var id = item.id
        var attempt = 0
        while (byId[id]?.url?.let { it != item.url } == true || (id != item.id && id in reserved)) {
            id = importId("conflict", item.id, item.url, (attempt++).toString())
        }
        reserved += id
        mapped[item.id] = id
        val current = byId[id]
        if (merge && current != null) return@forEach
        // Browser HTML deliberately contains no icons, tags, browser packages or local files.
        // Keep known local settings on a same-ID round trip, without coalescing distinct accounts.
        val original = current ?: item.copy(id = id, tagIds = if (item.id in parsed.nativeHtmlIds) emptySet()
            else tagsByUrl[item.url].orEmpty())
        incoming += original.copy(title = item.title)
    }
    val catalog = FolderImport(local.folders, if (autoGroup) parsed.folders else emptyList(), matchIds = false)
    val targetId by lazy { catalog.destination(destinationFolder) }
    if (autoGroup && parsed.items.isNotEmpty() && retained.isEmpty()) {
        // Restore empty exported folders as well when rebuilding the collection.
        parsed.folders.forEach { catalog.resolve(it.id, targetId) }
    }
    parsed.entries.forEachIndexed { index, entry ->
        placements.add(entry.copy(bookmarkId = mapped.getValue(entry.bookmarkId), sortOrder = index),
            explicitTarget = destinationFolder != null || !autoGroup) {
            if (autoGroup && entry.folderId != null) catalog.resolve(entry.folderId, targetId) else targetId
        }
    }
    // A library-only bookmark remains unplaced on round trip. An explicit target requests a shortcut.
    if (destinationFolder != null) {
        val placed = parsed.entries.mapTo(mutableSetOf()) { it.bookmarkId }
        parsed.items.filterNot { it.id in placed }.forEach { item ->
            placements.add(BookmarkEntry(importId("home", item.id), mapped.getValue(item.id),
                sortOrder = parsed.entries.size, createdAt = item.createdAt), explicitTarget = true) { targetId }
        }
    }
    return placements.plan(incoming, retained, local.tags, catalog.folders)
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
    val placements = PlacementImport(local.entries, parsed.entries)
    parsed.entries.forEach { entry -> placements.add(entry) { entry.folderId?.let(destinations::getValue) } }
    return placements.plan(incoming, retained, tags, mergedFolders, updates.size)
}

/** The same shortcut imported again keeps its live position. An ID clash between different
 * bookmarks gets a stable alternative rather than losing one of the two references. */
private class PlacementImport(private val local: List<BookmarkEntry>, sourceEntries: List<BookmarkEntry>) {
    private val occupied = local.associateBy { it.entryId }.toMutableMap()
    private val reserved = sourceEntries.mapTo(mutableSetOf(), BookmarkEntry::entryId)
    private val additions = mutableListOf<BookmarkEntry>()

    fun add(source: BookmarkEntry, explicitTarget: Boolean = false, destination: () -> String?) {
        var id = source.entryId
        var attempt = 0
        while (true) {
            val other = occupied[id] ?: break
            if (other.bookmarkId == source.bookmarkId && (!explicitTarget || other.folderId == destination())) return
            do {
                id = importId("collision", source.entryId, source.bookmarkId, (attempt++).toString())
            } while (id in reserved)
        }
        val added = source.copy(entryId = id, folderId = destination(), sortOrder = local.size + source.sortOrder)
        additions += added
        occupied[id] = added
    }

    fun plan(incoming: List<BookmarkItem>, retained: List<BookmarkItem>, tags: List<BookmarkTag>,
             folders: List<BookmarkFolder>, updated: Int = 0): ImportPlan {
        // Append new references in their source manual order. Existing slots are never shuffled.
        val entries = LibraryEntries.normalize(local + additions)
        val library = LibraryEntries.project(LibrarySnapshot(incoming + retained, tags, folders, entries))
        return ImportPlan(library.bookmarks.take(incoming.size), library.bookmarks.drop(incoming.size),
            tags, folders, entries, additions.size, updated)
    }
}

internal fun importId(vararg fields: String): String = UUID.nameUUIDFromBytes(
    fields.joinToString("\u0000", prefix = "WebShortcuts import ID\u0000").toByteArray(Charsets.UTF_8)
).toString()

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
