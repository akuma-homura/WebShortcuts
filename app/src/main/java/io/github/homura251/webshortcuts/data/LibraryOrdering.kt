package io.github.homura251.webshortcuts.data

import java.text.Collator
import java.util.Locale

/** Keep a metric's comparator and index source together. A future last-used metric can
 * opt in to a calendar rail; a frequency metric can be numeric without pretending to be a date. */
enum class BookmarkSortField(
    internal val metric: ((BookmarkRow) -> Long)? = null,
    internal val calendar: Boolean = false,
) {
    CREATED_AT({ it.addedAt }, calendar = true),
    UPDATED_AT({ it.bookmark.updatedAt }, calendar = true),
    TITLE,
    MANUAL,
}

enum class TagSortField { NAME, COUNT, MANUAL }
enum class FolderSortField { NAME, COUNT, MANUAL }
enum class SortDirection { ASCENDING, DESCENDING }

data class LibrarySortPreferences(
    val bookmarks: BookmarkSortField = BookmarkSortField.TITLE,
    val bookmarkDirection: SortDirection = if (bookmarks.calendar) SortDirection.DESCENDING else SortDirection.ASCENDING,
    val tags: TagSortField = TagSortField.NAME,
    val tagDirection: SortDirection = SortDirection.ASCENDING,
    val folders: FolderSortField = FolderSortField.NAME,
    val folderDirection: SortDirection = SortDirection.ASCENDING,
)

class OrderConflictException : IllegalStateException("收藏、文件夹或标签已发生变化，请重新进入整理")

/** Home rows have bookmark IDs. Directory rows carry a specific shortcut, never an altered bookmark. */
data class BookmarkRow(val id: String, val bookmark: BookmarkItem, val entry: BookmarkEntry? = null) {
    val addedAt: Long get() = entry?.createdAt ?: bookmark.createdAt
}

/** Display sorting never mutates the stored home or directory order. */
object LibraryOrdering {
    fun bookmarks(library: LibrarySnapshot, query: String, filter: TagFilter,
                  preferences: LibrarySortPreferences, locale: Locale = Locale.getDefault()): List<BookmarkItem> =
        rows(library, query, filter, preferences, locale).map { it.bookmark }

    fun rows(
        library: LibrarySnapshot,
        query: String,
        filter: TagFilter,
        preferences: LibrarySortPreferences,
        locale: Locale = Locale.getDefault(),
        folderView: Boolean = false,
        folderId: String? = null,
    ): List<BookmarkRow> {
        val items = LibraryTags.filter(library.bookmarks, library.tags, query, filter)
        val rows = if (folderView) {
            val byId = items.associateBy(BookmarkItem::id)
            LibraryEntries.inFolder(library, folderId).mapNotNull { entry ->
                byId[entry.bookmarkId]?.let { BookmarkRow(entry.entryId, it, entry) }
            }
        } else {
            items.map { BookmarkRow(it.id, it) }
        }
        if (rows.size < 2) return rows
        // A stable sort keeps *this directory's* manual order for ties, even descending.
        val comparator = when (val field = preferences.bookmarks) {
            BookmarkSortField.MANUAL -> return rows
            BookmarkSortField.TITLE -> LauncherIndex.nameComparator(rows, locale)
            else -> compareBy(checkNotNull(field.metric))
        }
        return rows.sortedWith(if (preferences.bookmarkDirection == SortDirection.ASCENDING) comparator else comparator.reversed())
    }

    fun tags(library: LibrarySnapshot, preferences: LibrarySortPreferences,
             locale: Locale = Locale.getDefault()): List<BookmarkTag> {
        if (preferences.tags == TagSortField.MANUAL) return library.tags
        val counts = tagCounts(library.bookmarks)
        val names = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        return library.tags.sortedWith { a, b ->
            directed(if (preferences.tags == TagSortField.COUNT) (counts[a.id] ?: 0).compareTo(counts[b.id] ?: 0)
                else names.compare(a.name, b.name), preferences.tagDirection)
        }
    }

    fun tagCounts(items: List<BookmarkItem>): Map<String, Int> = buildMap {
        items.forEach { item -> item.tagIds.forEach { id -> put(id, (get(id) ?: 0) + 1) } }
    }

    fun folders(library: LibrarySnapshot, preferences: LibrarySortPreferences,
                locale: Locale = Locale.getDefault()): List<BookmarkFolder> {
        if (preferences.folders == FolderSortField.MANUAL) return library.folders
        val counts = entryCounts(library.entries)
        val names = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        return library.folders.sortedWith { a, b ->
            directed(if (preferences.folders == FolderSortField.COUNT) (counts[a.id] ?: 0).compareTo(counts[b.id] ?: 0)
                else names.compare(a.name, b.name), preferences.folderDirection)
        }
    }

    /** A folder may hold two shortcuts to one bookmark. Neither descendants nor tags count. */
    fun entryCounts(entries: List<BookmarkEntry>): Map<String, Int> =
        entries.mapNotNull { it.folderId }.groupingBy { it }.eachCount()

    /** Replace only the visible slots, resolving IDs against the latest records under the repo lock. */
    fun <T> reorder(items: List<T>, id: (T) -> String, baseOrder: List<String>, orderedScope: List<String>): List<T> {
        if (items.map(id) != baseOrder) throw OrderConflictException()
        require(orderedScope.isNotEmpty() && orderedScope.distinct().size == orderedScope.size &&
            baseOrder.toSet().containsAll(orderedScope)) { "整理顺序无效，请重新操作" }
        val byId = items.associateBy(id)
        val scope = orderedScope.toSet()
        val replacement = orderedScope.iterator()
        return items.map { if (id(it) in scope) byId.getValue(replacement.next()) else it }
    }

    private fun directed(value: Int, direction: SortDirection): Int =
        if (direction == SortDirection.ASCENDING) value.compareTo(0) else 0.compareTo(value)
}
