package io.github.homura251.webshortcuts.data

import java.util.UUID

/** Stable placement IDs and per-directory order. The flat storage order is not the display order. */
object LibraryEntries {
    const val MAX_ENTRIES = 10_000

    /** A read-only upgrade must produce the same IDs on every launch, even before the next write. */
    fun migrate(bookmarks: List<BookmarkItem>): List<BookmarkEntry> {
        val positions = mutableMapOf<String?, Int>()
        return bookmarks.map { item ->
            val order = positions[item.folderId] ?: 0
            positions[item.folderId] = order + 1
            BookmarkEntry(
                entryId = UUID.nameUUIDFromBytes("webshortcuts:entry:${item.id}".toByteArray(Charsets.UTF_8)).toString(),
                bookmarkId = item.id,
                folderId = item.folderId,
                sortOrder = order,
                createdAt = item.createdAt,
            )
        }
    }

    fun inFolder(library: LibrarySnapshot, folderId: String?): List<BookmarkEntry> =
        library.entries.filter { it.folderId == folderId }.sortedBy { it.sortOrder }

    /** The editor's legacy location is a projection only. Never infer a missing v7 entry from it. */
    fun project(library: LibrarySnapshot): LibrarySnapshot {
        val first = mutableMapOf<String, BookmarkEntry>()
        library.entries.forEach { first.putIfAbsent(it.bookmarkId, it) }
        return library.copy(bookmarks = library.bookmarks.map { item ->
            val folderId = first[item.id]?.folderId
            if (item.folderId == folderId) item else item.copy(folderId = folderId)
        })
    }

    /** Fill holes after a removal or import, preserving storage order and stable ties. */
    fun normalize(entries: List<BookmarkEntry>): List<BookmarkEntry> {
        val positions = mutableMapOf<String?, Int>()
        val result = entries.toMutableList()
        for (index in entries.indices.sortedBy { entries[it].sortOrder }) {
            val entry = entries[index]
            val order = positions[entry.folderId] ?: 0
            positions[entry.folderId] = order + 1
            if (entry.sortOrder != order) result[index] = entry.copy(sortOrder = order)
        }
        return result
    }

    internal fun validate(library: LibrarySnapshot) {
        require(library.entries.size <= MAX_ENTRIES) { "快捷方式数量超过支持的上限（$MAX_ENTRIES）" }
        val bookmarks = library.bookmarks.mapTo(mutableSetOf(), BookmarkItem::id)
        val folders = library.folders.mapTo(mutableSetOf(), BookmarkFolder::id)
        val seen = mutableSetOf<String>()
        val orders = mutableMapOf<String?, MutableSet<Int>>()
        library.entries.forEach { entry ->
            BookmarkCodec.validateId(entry.entryId)
            require(seen.add(entry.entryId)) { "目录快捷方式 ID 重复" }
            require(entry.bookmarkId in bookmarks) { "快捷方式引用了不存在的收藏" }
            require(entry.folderId == null || entry.folderId in folders) { "快捷方式引用了不存在的文件夹" }
            require(entry.createdAt >= 0) { "快捷方式创建时间无效" }
            val used = orders.getOrPut(entry.folderId) { mutableSetOf() }
            require(entry.sortOrder >= 0 && used.add(entry.sortOrder)) { "快捷方式手动排序无效" }
        }
        require(orders.values.all { it.maxOrNull() == it.size - 1 }) { "快捷方式手动排序不连续" }
    }

    internal fun selected(library: LibrarySnapshot, ids: Set<String>): List<BookmarkEntry> {
        val byId = library.entries.associateBy(BookmarkEntry::entryId)
        require(ids.isNotEmpty()) { "请先选择快捷方式" }
        return ids.map { byId[it] ?: error("所选快捷方式已被移除，请重新选择") }
    }

    /** Duplicates in bookmarkIds are intentional when two selected entries share one bookmark. */
    internal fun additions(library: LibrarySnapshot, bookmarkIds: List<String>, folderId: String?): List<BookmarkEntry> {
        require(bookmarkIds.isNotEmpty()) { "请先选择收藏" }
        require(library.entries.size + bookmarkIds.size <= MAX_ENTRIES) { "快捷方式数量已达到上限" }
        checkTarget(library, folderId)
        val known = library.bookmarks.mapTo(mutableSetOf(), BookmarkItem::id)
        check(known.containsAll(bookmarkIds)) { "所选收藏已被删除，请重新选择" }
        val next = library.entries.count { it.folderId == folderId }
        val now = System.currentTimeMillis()
        return bookmarkIds.mapIndexed { index, bookmarkId ->
            BookmarkEntry(bookmarkId = bookmarkId, folderId = folderId, sortOrder = next + index, createdAt = now)
        }
    }

    /** Preserve the identity and creation time of each shortcut. Never move its siblings by URL. */
    internal fun move(library: LibrarySnapshot, ids: Set<String>, folderId: String?): List<BookmarkEntry> {
        checkTarget(library, folderId)
        val moving = selected(library, ids).filterNot { it.folderId == folderId }
        if (moving.isEmpty()) return library.entries
        var next = library.entries.count { it.folderId == folderId }
        val changes = moving.associate { it.entryId to it.copy(folderId = folderId, sortOrder = next++) }
        return normalize(library.entries.map { changes[it.entryId] ?: it })
    }

    internal fun reorder(
        library: LibrarySnapshot, folderId: String?, baseOrder: List<String>, orderedScope: List<String>,
    ): List<BookmarkEntry> {
        checkTarget(library, folderId)
        val order = LibraryOrdering.reorder(inFolder(library, folderId), BookmarkEntry::entryId, baseOrder, orderedScope)
        val positions = order.mapIndexed { index, entry -> entry.entryId to index }.toMap()
        return library.entries.map { entry ->
            if (entry.folderId != folderId) entry else entry.copy(sortOrder = positions.getValue(entry.entryId))
        }
    }

    /** Dissolve a tree without moving other references. As in v6, newly orphaned items become unfiled. */
    internal fun dissolve(library: LibrarySnapshot, removed: Set<String>): List<BookmarkEntry> {
        val remaining = library.entries.filterNot { it.folderId in removed }
        val filed = remaining.mapTo(mutableSetOf(), BookmarkEntry::bookmarkId)
        var next = remaining.count { it.folderId == null }
        return library.entries.mapNotNull { entry ->
            when {
                entry.folderId !in removed -> entry
                filed.add(entry.bookmarkId) -> entry.copy(folderId = null, sortOrder = next++)
                else -> null
            }
        }
    }

    private fun checkTarget(library: LibrarySnapshot, id: String?) {
        check(id == null || library.folders.any { it.id == id }) { "目标文件夹已被删除" }
    }
}
