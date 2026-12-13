package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryTags

/** Preview and commit share the same deterministic ID/name mapping. */
internal data class TagImport(
    val library: LibrarySnapshot,
    val incoming: List<BookmarkItem>,
    val retained: List<BookmarkItem>,
    val addedTags: Int,
    val updatedBookmarks: Int,
    /** One HTML URL can update several local account-specific bookmarks. */
    val updatedIncomingItems: Int,
) {
    companion object {
        fun merge(local: LibrarySnapshot, parsed: ParsedImport, format: TransferFormat): TagImport {
            val tags = local.tags.toMutableList()
            val byId = tags.associateBy { it.id }.toMutableMap()
            val byName = tags.associateBy { LibraryTags.key(it.name) }.toMutableMap()
            val mapping = mutableMapOf<String, String>()
            parsed.tags.forEach { incoming ->
                val match = byId[incoming.id] ?: byName[LibraryTags.key(incoming.name)] ?: incoming.also {
                    tags += it; byId[it.id] = it; byName[LibraryTags.key(it.name)] = it
                }
                mapping[incoming.id] = match.id
            }
            fun importKey(item: BookmarkItem) = if (format == TransferFormat.BACKUP_ZIP) item.id else item.url
            val existing = local.bookmarks.mapTo(mutableSetOf(), ::importKey)
            val mapped = parsed.items.map { it.copy(tagIds = it.tagIds.mapTo(linkedSetOf(), mapping::getValue)) }
            val incoming = mapped.filter { importKey(it) !in existing }
            val additions = mapped.associate { importKey(it) to it.tagIds }
            var updated = 0
            val updatedKeys = mutableSetOf<String>()
            val updatedAt = System.currentTimeMillis()
            val retained = local.bookmarks.map { item ->
                val key = importKey(item)
                val union = item.tagIds + additions[key].orEmpty()
                if (union == item.tagIds) item else {
                    updated++
                    updatedKeys += key
                    item.copy(tagIds = union, updatedAt = updatedAt)
                }
            }
            return TagImport(LibrarySnapshot(incoming + retained, tags), incoming, retained,
                tags.size - local.tags.size, updated, updatedKeys.size)
        }
    }
}
