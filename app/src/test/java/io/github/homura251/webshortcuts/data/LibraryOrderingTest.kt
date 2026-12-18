package io.github.homura251.webshortcuts.data

import java.util.Locale
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryOrderingTest {
    private val a = BookmarkItem(id = "a", title = "alpha", url = "https://a.test/", createdAt = 10, updatedAt = 30)
    private val b = a.copy(id = "b", title = "ALPHA", createdAt = 20, updatedAt = 10)
    private val c = a.copy(id = "c", title = "Beta", createdAt = 20, updatedAt = 20)
    private val library = LibrarySnapshot(listOf(a, b, c))
    private fun sorted(value: LibrarySortPreferences) = LibraryOrdering.bookmarks(library, "", TagFilter(), value, Locale.US).map { it.id }

    @Test fun drawerStartsAlphabeticallyAndTimeSortKeepsManualOrderForTies() {
        assertEquals(BookmarkSortField.TITLE, LibrarySortPreferences().bookmarks)
        assertEquals(listOf("a", "b", "c"), sorted(LibrarySortPreferences()))
        val byTime = LibrarySortPreferences(bookmarks = BookmarkSortField.CREATED_AT)
        assertEquals(listOf("b", "c", "a"), sorted(byTime))
        assertEquals(listOf("a", "b", "c"), sorted(byTime.copy(bookmarkDirection = SortDirection.ASCENDING)))
        assertEquals(listOf(a, b, c), library.bookmarks)
    }

    @Test fun namesIgnoreCaseAndUpdatedTimeHasItsOwnOrder() {
        assertEquals(listOf("c", "a", "b"), sorted(LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE,
            bookmarkDirection = SortDirection.DESCENDING)))
        assertEquals(listOf("a", "b", "c"), sorted(LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE,
            bookmarkDirection = SortDirection.ASCENDING)))
        assertEquals(listOf("a", "c", "b"), sorted(LibrarySortPreferences(bookmarks = BookmarkSortField.UPDATED_AT)))
        assertEquals(listOf("b", "c", "a"), sorted(LibrarySortPreferences(bookmarks = BookmarkSortField.UPDATED_AT,
            bookmarkDirection = SortDirection.ASCENDING)))
    }

    @Test fun chineseNamesUseLocaleCollationAndManualSortStillAppliesSearchAndIntersection() {
        val tags = listOf(BookmarkTag("work", "Work"), BookmarkTag("docs", "Docs"))
        val items = listOf(a.copy(title = "中", tagIds = setOf("work")), b.copy(title = "阿", tagIds = setOf("work", "docs")),
            c.copy(title = "波", tagIds = setOf("work", "docs")))
        val snapshot = LibrarySnapshot(items, tags)
        assertEquals(listOf("b", "c", "a"), LibraryOrdering.bookmarks(snapshot, "", TagFilter(),
            LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE, bookmarkDirection = SortDirection.ASCENDING), Locale.CHINA).map { it.id })
        assertEquals(listOf("b", "c"), LibraryOrdering.bookmarks(snapshot, "Docs", TagFilter(setOf("work", "docs")),
            LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL)).map { it.id })
    }

    @Test fun tagCountsUseTheWholeLibraryAndEmptyTagsRemainSortable() {
        val tags = listOf(BookmarkTag("one", "Zulu"), BookmarkTag("two", "alpha"), BookmarkTag("empty", "Empty"))
        val snapshot = LibrarySnapshot(listOf(a.copy(tagIds = setOf("two")), b.copy(tagIds = setOf("one", "two"))), tags)
        assertEquals(listOf("two", "empty", "one"), LibraryOrdering.tags(snapshot, LibrarySortPreferences(), Locale.US).map { it.id })
        assertEquals(listOf("two", "one", "empty"), LibraryOrdering.tags(snapshot,
            LibrarySortPreferences(tags = TagSortField.COUNT, tagDirection = SortDirection.DESCENDING)).map { it.id })
        assertEquals(listOf("empty", "one", "two"), LibraryOrdering.tags(snapshot,
            LibrarySortPreferences(tags = TagSortField.COUNT)).map { it.id })
        assertEquals(tags, LibraryOrdering.tags(snapshot, LibrarySortPreferences(tags = TagSortField.MANUAL)))
    }

    @Test fun filteredReorderOnlyReplacesMatchingSlots() {
        val ids = listOf("hidden-0", "a", "hidden-1", "b", "c", "hidden-2")
        assertEquals(listOf("hidden-0", "c", "hidden-1", "a", "b", "hidden-2"),
            LibraryOrdering.reorder(ids, { it }, ids, listOf("c", "a", "b")))
    }

    @Test fun duplicateUnknownAndStaleOrdersAreRejected() {
        val ids = listOf("a", "b", "c")
        assertTrue(runCatching { LibraryOrdering.reorder(ids, { it }, ids, listOf("a", "a")) }.isFailure)
        assertTrue(runCatching { LibraryOrdering.reorder(ids, { it }, ids, listOf("missing")) }.isFailure)
        assertTrue(runCatching { LibraryOrdering.reorder(ids, { it }, ids, emptyList()) }.isFailure)
        assertTrue(runCatching { LibraryOrdering.reorder(ids, { it }, ids.reversed(), ids) }.exceptionOrNull() is OrderConflictException)
    }

    @Test fun mixedInitialsAreContiguousOnAnEnglishDeviceAndTargetsTrackTheDisplayedOrder() {
        val titles = listOf("中国", "apple", " 搜索", "10 Docs", "Beta", "百度", "阿里", "2 Docs", "⭐", "éclair")
        val data = LibrarySnapshot(titles.mapIndexed { i, title -> a.copy(id = "site-$i", title = title) })
        val sort = LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE, bookmarkDirection = SortDirection.ASCENDING)
        val ascending = LibraryOrdering.rows(data, "", TagFilter(), sort, Locale.US)
        val sections = LauncherIndex.sections(ascending, sort.bookmarks)
        assertEquals(listOf("0–9", "A", "B", "E", "S", "Z", "#"), sections.map { it.label })
        assertEquals(listOf(0, 2, 4, 6, 7, 8, 9), sections.map { it.start })
        assertEquals(listOf("2 Docs", "10 Docs"), ascending.take(2).map { it.bookmark.title })
        assertEquals(listOf("B", "B"), ascending.slice(4..5).map { LauncherIndex.initial(it.bookmark.title) })
        val descending = LibraryOrdering.rows(data, "", TagFilter(), sort.copy(bookmarkDirection = SortDirection.DESCENDING))
        assertEquals(sections.map { it.label }.reversed(), LauncherIndex.sections(descending, sort.bookmarks).map { it.label })
        val filtered = LibraryOrdering.rows(data, "中", TagFilter(), sort)
        assertEquals(listOf(LauncherSection("Z", "Z", 0)), LauncherIndex.sections(filtered, sort.bookmarks))
        assertEquals(titles, data.bookmarks.map { it.title })
    }

    @Test fun shortcutRowsKeepIndependentOrderAndAddedTimeWhileHomeUsesCanonicalIds() {
        val data = library.copy(
            folders = listOf(BookmarkFolder("x", "X"), BookmarkFolder("y", "Y")),
            entries = listOf(
                BookmarkEntry("ax1", "a", "x", 2, 900),
                BookmarkEntry("ax2", "a", "x", 1, 100),
                BookmarkEntry("cx", "c", "x", 0, 200),
                BookmarkEntry("ay", "a", "y", 0, 300),
            ),
        )
        fun directory(field: BookmarkSortField, id: String) = LibraryOrdering.rows(
            data, "", TagFilter(), LibrarySortPreferences(bookmarks = field), folderView = true, folderId = id,
        ).map { it.id }
        val manual = listOf("cx", "ax2", "ax1")
        assertEquals(manual, directory(BookmarkSortField.MANUAL, "x"))
        assertEquals(listOf("ax1", "cx", "ax2"), directory(BookmarkSortField.CREATED_AT, "x"))
        assertEquals(listOf("ax2", "ax1", "cx"), directory(BookmarkSortField.UPDATED_AT, "x"))
        assertEquals(listOf("ax2", "ax1", "cx"), directory(BookmarkSortField.TITLE, "x"))
        assertEquals(manual, directory(BookmarkSortField.MANUAL, "x"))
        assertEquals(listOf("ay"), directory(BookmarkSortField.MANUAL, "y"))
        assertEquals(mapOf("x" to 3, "y" to 1), LibraryOrdering.entryCounts(data.entries))
        assertEquals(listOf("a", "b", "c"), LibraryOrdering.rows(
            data, "", TagFilter(), LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL),
        ).map { it.id })
    }

    @Test fun timeIndexUsesLocalCalendarAndManualOrderHasNoRail() {
        val day = 86_400_000L
        val rows = listOf(BookmarkRow(a.id, a.copy(createdAt = day)), BookmarkRow(b.id, b.copy(createdAt = day - 1)))
        assertEquals(listOf("1970-01-02", "1970-01-01"), LauncherIndex.sections(
            rows, BookmarkSortField.CREATED_AT, ZoneOffset.UTC,
        ).map { it.preview })
        assertTrue(LauncherIndex.sections(rows, BookmarkSortField.CREATED_AT, ZoneOffset.ofHours(8)).isEmpty())
        assertTrue(LauncherIndex.sections(rows, BookmarkSortField.UPDATED_AT, ZoneOffset.UTC).isEmpty())
        assertTrue(LauncherIndex.sections(rows, BookmarkSortField.MANUAL).isEmpty())
    }

    @Test fun shortRailPreservesEverySectionAndClampsDragOvershoot() {
        assertEquals(0, LauncherIndex.sectionAt(-0.3f, 28, 8))
        assertEquals(0, LauncherIndex.sectionAt(0.5f / 8, 28, 8))
        assertEquals(27, LauncherIndex.sectionAt(7.5f / 8, 28, 8))
        assertEquals(27, LauncherIndex.sectionAt(1.3f, 28, 8))
        assertEquals((0..27).toList(), (0..1000).map { LauncherIndex.sectionAt(it / 1000f, 28, 8) }.distinct())
        (0..27).forEach { assertEquals(it, LauncherIndex.sectionAt((it + 0.5f) / 28, 28, 28)) }
    }
}
