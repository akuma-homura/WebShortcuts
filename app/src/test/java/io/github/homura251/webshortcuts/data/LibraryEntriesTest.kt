package io.github.homura251.webshortcuts.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryEntriesTest {
    private val a = BookmarkFolder("A", "A")
    private val b = BookmarkFolder("B", "B", a.id)
    private val other = BookmarkFolder("C", "C")
    private val item = BookmarkItem(id = "web", title = "Site", url = "https://example.com/",
        folderId = a.id, createdAt = 20, updatedAt = 30, browserPackage = "com.android.chrome")
    private val second = item.copy(id = "personal", browserPackage = "org.mozilla.firefox")
    private val third = item.copy(id = "third", folderId = b.id)
    private val initial = LibrarySnapshot(listOf(item, second, third), folders = listOf(a, b, other))

    @Test fun schemaSixMigrationIsStableAndPreservesBrowserProfilesTagsLocalSourcesAndOrder() {
        val json = """{"schemaVersion":6,"tags":[{"id":"A","name":"Work"}],"folders":[
            {"id":"A","name":"A"},{"id":"B","name":"B","parentId":"A"}],"bookmarks":[
            {"id":"web","title":"Site","url":"https://example.com/","folderId":"B","tagIds":["A"],
             "customImagePath":"icons/custom/site.png","browserPackage":"com.android.chrome","createdAt":20},
            {"id":"local","title":"Page","sourceType":"MHTML","folderId":"A","localFileName":"data.mhtml",
             "localDisplayName":"网页.mht","tagIds":[]},
            {"id":"personal","title":"Site","url":"https://example.com/","folderId":"B","tagIds":[],
             "browserPackage":"org.mozilla.firefox"},
            {"id":"free","title":"Page","sourceType":"HTML","localFileName":"data.html",
             "localDisplayName":"网页.html","tagIds":[]}
        ]}"""
        val migrated = BookmarkCodec.decodeLibrary(json)
        assertEquals(migrated, BookmarkCodec.decodeLibrary(json))
        assertEquals(listOf("web", "local", "personal", "free"), migrated.bookmarks.map { it.id })
        assertEquals(4, migrated.entries.map { it.entryId }.distinct().size)
        assertTrue(migrated.entries.none { it.entryId == it.bookmarkId })
        assertEquals(listOf("B", "A", "B", null), migrated.entries.map { it.folderId })
        assertEquals(listOf(0, 0, 1, 0), migrated.entries.map { it.sortOrder })
        assertEquals(20L, migrated.entries.first().createdAt)
        assertEquals(setOf("A"), migrated.bookmarks.first().tagIds)
        assertEquals("icons/custom/site.png", migrated.bookmarks.first().customImagePath)
        assertEquals(listOf("com.android.chrome", null, "org.mozilla.firefox", null), migrated.bookmarks.map { it.browserPackage })
        assertEquals(listOf(null, "data.mhtml", null, "data.html"), migrated.bookmarks.map { it.localFileName })
        val encoded = BookmarkCodec.encode(migrated)
        assertFalse(JSONObject(encoded).getJSONArray("bookmarks").getJSONObject(0).has("folderId"))
        assertEquals(migrated, BookmarkCodec.decodeLibrary(encoded))
    }

    @Test fun copiesHaveDistinctEntryIdsButOneLiveTargetAndPersistAfterReload() {
        val copy = EntryOperations.copy(initial, listOf(item.id, item.id), b.id)
        assertEquals(2, copy.undo.count)
        val restored = reload(copy.result)
        val rows = LibraryEntries.inFolder(restored, b.id)
        assertEquals(listOf(third.id, item.id, item.id), rows.map { it.bookmarkId })
        assertEquals(listOf(0, 1, 2), rows.map { it.sortOrder })
        assertEquals(5, restored.entries.map { it.entryId }.distinct().size)
        assertEquals(initial.bookmarks, restored.bookmarks)
        val updated = restored.copy(bookmarks = restored.bookmarks.map {
            if (it.id == item.id) it.copy(title = "Edited") else it
        })
        val manual = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL)
        val directory = LibraryOrdering.rows(updated, "", TagFilter(), manual, folderView = true, folderId = b.id)
        assertEquals(rows.map { it.entryId }, directory.map { it.id })
        assertEquals(listOf("Site", "Edited", "Edited"), directory.map { it.bookmark.title })
        assertEquals(listOf("Edited", "Site", "Site"), LibraryOrdering.rows(updated, "", TagFilter(), manual).map { it.bookmark.title })
        assertEquals(initial.copy(bookmarks = updated.bookmarks), copy.undo.restore(updated))
    }

    @Test fun movingOneDuplicateNeverChangesOtherLocationsOrTheHomeList() {
        val start = EntryOperations.copy(initial, listOf(item.id, item.id), b.id).result
        val selected = start.entries.last()
        val changed = checkNotNull(EntryOperations.move(start, setOf(selected.entryId), other.id))
        val moved = reload(changed.result)
        assertEquals(start.bookmarks, moved.bookmarks)
        assertEquals(start.entries.dropLast(1), moved.entries.dropLast(1))
        assertEquals(selected.copy(folderId = other.id, sortOrder = 0), moved.entries.last())
        assertNull(EntryOperations.move(moved, setOf(selected.entryId), other.id))
        assertEquals(start, changed.undo.restore(moved))
        val movedAgain = checkNotNull(EntryOperations.move(moved, setOf(selected.entryId), a.id))
        assertNull(changed.undo.restore(movedAgain.result))
    }

    @Test fun removingLastShortcutDoesNotRecreateOneOnReloadOrMetadataSave() {
        val removal = EntryOperations.remove(initial, initial.entries.mapTo(mutableSetOf()) { it.entryId })
        val detached = reload(removal.result)
        assertTrue(detached.entries.isEmpty())
        assertEquals(initial.bookmarks.map { it.copy(folderId = null) }, detached.bookmarks)
        val edit = detached.bookmarks.first().copy(title = "Edited")
        assertTrue(EntryOperations.onSave(detached, edit, isNew = false, entryId = null).isEmpty())
        assertEquals(initial, removal.undo.restore(detached))
        assertNull(removal.undo.restore(initial))
        val newCopy = EntryOperations.copy(detached, listOf(item.id), null)
        assertNotEquals(initial.entries.first().entryId, newCopy.result.entries.single().entryId)
        assertEquals(detached, newCopy.undo.restore(newCopy.result))
    }

    @Test fun filteredManualReorderIsLocalAndAStaleBaselineIsRejected() {
        val start = EntryOperations.copy(initial, listOf(item.id, second.id, item.id), b.id).result
        val ids = LibraryEntries.inFolder(start, b.id).map { it.entryId }
        val reordered = checkNotNull(EntryOperations.reorder(start, b.id, ids, listOf(ids[3], ids[1])))
        val next = reload(reordered.result)
        assertEquals(listOf(ids[0], ids[3], ids[2], ids[1]), LibraryEntries.inFolder(next, b.id).map { it.entryId })
        assertEquals(LibraryEntries.inFolder(start, a.id), LibraryEntries.inFolder(next, a.id))
        assertEquals(start.bookmarks, next.bookmarks)
        assertEquals(start, reordered.undo.restore(next))
        assertThrows(OrderConflictException::class.java) { EntryOperations.reorder(next, b.id, ids, ids) }
        assertNull(reordered.undo.restore(start))
    }

    @Test fun mixedDirectoryBatchUndoReconstructsStorageAndManualSlotsExactly() {
        val start = EntryOperations.copy(initial, List(8) { item.id }, b.id).result
        val ids = LibraryEntries.inFolder(start, b.id).map { it.entryId }
        val manual = checkNotNull(EntryOperations.reorder(start, b.id, ids, ids.reversed())).result
        val selected = listOf(0, 2, 3, 5, 9).mapTo(linkedSetOf()) { manual.entries[it].entryId }
        val remove = EntryOperations.remove(manual, selected)
        assertEquals(manual, remove.undo.restore(reload(remove.result)))
        val move = checkNotNull(EntryOperations.move(manual, selected, other.id))
        assertEquals(manual, move.undo.restore(reload(move.result)))
        assertThrows(IllegalStateException::class.java) { EntryOperations.move(manual, selected + "stale", other.id) }
        assertThrows(IllegalStateException::class.java) { EntryOperations.move(manual, selected, "stale") }
    }

    @Test fun dissolvingSubtreeKeepsExternalCopiesAndOnlyUnfilesNewOrphansOnce() {
        val withExternal = EntryOperations.copy(initial, listOf(item.id), other.id).result
        val start = EntryOperations.copy(withExternal, listOf(second.id, second.id), b.id).result
        val entries = LibraryEntries.dissolve(start, setOf(a.id, b.id))
        val dissolved = reload(LibraryEntries.project(start.copy(folders = listOf(other), entries = entries)))
        assertEquals(listOf(item.id), LibraryEntries.inFolder(dissolved, other.id).map { it.bookmarkId })
        assertEquals(listOf(second.id, third.id), LibraryEntries.inFolder(dissolved, null).map { it.bookmarkId })
        assertEquals(start.bookmarks.map { it.id }, dissolved.bookmarks.map { it.id })
    }

    @Test fun invalidOrAmbiguousEntryDataFailsClosed() {
        val encoded = BookmarkCodec.encode(initial)
        val bad = listOf("entryId" to "", "bookmarkId" to "missing", "folderId" to "gone", "folderId" to 7,
            "createdAt" to -1L, "sortOrder" to 0.5, "sortOrder" to "0", "sortOrder" to Int.MAX_VALUE,
            "entryId" to initial.entries[1].entryId, "sortOrder" to 1)
        bad.forEach { (key, value) ->
            val root = JSONObject(encoded)
            root.getJSONArray("entries").getJSONObject(0).put(key, value)
            assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.decodeLibrary(root.toString()) }
        }
        val missing = JSONObject(encoded).apply { remove("entries") }
        assertThrows(Exception::class.java) { BookmarkCodec.decodeLibrary(missing.toString()) }
        val downgraded = JSONObject(encoded).put("schemaVersion", 6)
        assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.decodeLibrary(downgraded.toString()) }
    }

    private fun reload(snapshot: LibrarySnapshot) = BookmarkCodec.decodeLibrary(BookmarkCodec.encode(snapshot))
}
