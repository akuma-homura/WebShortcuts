package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryTags

/** Plan a merge without expanding every imported folder into every matching local account. */
internal class TagImport private constructor(
    private val local: LibrarySnapshot,
    val tags: List<BookmarkTag>,
    val incoming: List<BookmarkItem>,
    private val updates: Map<String, Set<String>>,
    /** One HTML URL can update several local account-specific bookmarks. */
    val updatedIncomingItems: Int,
    val mergeTooLarge: Boolean,
) {
    val addedTags get() = tags.size - local.tags.size
    val updatedBookmarks get() = updates.size

    /** Only the commit needs the actual unions. All accounts share the source set until this point. */
    val retained: List<BookmarkItem> by lazy {
        require(tags.size <= LibraryTags.MAX_TAGS) { "标签数量超过支持的上限" }
        require(!mergeTooLarge) { "导入后收藏数据超过 4 MiB" }
        val updatedAt = System.currentTimeMillis()
        local.bookmarks.map { item ->
            val additions = updates[item.id] ?: return@map item
            item.copy(tagIds = item.tagIds + additions, updatedAt = updatedAt)
        }
    }
    val library get() = LibrarySnapshot(incoming + retained, tags)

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
            val existing = local.bookmarks.groupingBy(::importKey).eachCount()
            val mapped = parsed.items.map { it.copy(tagIds = it.tagIds.mapTo(linkedSetOf(), mapping::getValue)) }
            val incoming = mapped.filter { importKey(it) !in existing }
            val additions = mapped.associate { importKey(it) to it.tagIds }
            // Every resulting account must contain each distinct mapped ID at least once. Each
            // quoted JSON string takes at least length + 2 UTF-8 bytes. Count neither the existing
            // associations nor any other fields here; the final exact encode remains authoritative.
            val minimumBytes = additions.entries.sumOf { (key, ids) ->
                (existing[key] ?: 1).toLong() * ids.sumOf { it.length + 2 }
            }
            val updates = mutableMapOf<String, Set<String>>()
            val updatedKeys = mutableSetOf<String>()
            local.bookmarks.forEach { item ->
                val key = importKey(item)
                val ids = additions[key] ?: return@forEach
                if (!item.tagIds.containsAll(ids)) {
                    updates[item.id] = ids
                    updatedKeys += key
                }
            }
            return TagImport(local, tags, incoming, updates, updatedKeys.size, minimumBytes > BookmarkCodec.MAX_JSON_BYTES)
        }
    }
}
