package io.github.homura251.webshortcuts.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EntryRepositoryTest {
    private lateinit var context: Context
    private lateinit var repo: BookmarkRepository
    private lateinit var metadata: File
    private val a = BookmarkFolder("A", "A")
    private val b = BookmarkFolder("B", "B", a.id)
    private val item = BookmarkItem(id = "one", title = "One", url = "https://example.com/", folderId = a.id)
    private val initial = LibrarySnapshot(listOf(item), folders = listOf(a, b))
    private val first = initial.entries.single().entryId

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        metadata = File(context.filesDir, "bookmarks.json")
        repo = BookmarkRepository(context)
    }

    @Test fun migrationIsLazyAndTheFirstWriteCommitsLegacyAndNewEntriesTogether() = runBlocking {
        val legacy = """{"schemaVersion":6,"tags":[],"folders":[{"id":"A","name":"A"}],"bookmarks":[
            {"id":"one","title":"One","url":"https://example.com/","folderId":"A","tagIds":[]}]}"""
        metadata.writeText(legacy)
        repo.load()
        assertEquals(legacy, metadata.readText())
        assertEquals(first, repo.library.value.entries.single().entryId)
        repo.copyEntriesWithUndo(setOf(first), a.id)
        val reloaded = BookmarkRepository(context).librarySnapshot()
        assertEquals(repo.library.value, reloaded)
        assertEquals(2, reloaded.entries.size)
        assertEquals(1, reloaded.bookmarks.size)
        assertEquals(first, reloaded.entries.first().entryId)
        assertNotEquals(first, reloaded.entries.last().entryId)
    }

    @Test fun editorLocatesSpecificDuplicateButEditsOnlyOneBookmarkAndDeletionRemovesAllOfItsEntries() = runBlocking {
        repo.replaceAll(initial)
        repo.copyBookmarksWithUndo(setOf(item.id), a.id)
        val extra = repo.library.value.entries.last().entryId
        repo.save(item.copy(title = "Changed", folderId = b.id), entryId = extra)
        val after = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(a.id, b.id), after.entries.map { it.folderId })
        assertEquals(item.copy(title = "Changed"), after.bookmarks.single())
        assertTrue(runCatching { repo.save(item, entryId = "stale") }.isFailure)
        assertEquals(after, repo.library.value)
        val independent = repo.save(item.copy(id = "two"))
        repo.delete(item.id)
        val remaining = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(independent), remaining.bookmarks)
        assertEquals(independent.id, remaining.entries.single().bookmarkId)
        assertEquals(0, remaining.entries.single().sortOrder)
    }

    @Test fun detachSurvivesRefreshRestartAndReattachmentUndo() = runBlocking {
        repo.replaceAll(initial)
        val removed = repo.removeEntriesWithUndo(setOf(first))
        val detached = checkNotNull(repo.find(item.id))
        assertNull(detached.folderId)
        repo.save(detached.copy(title = "New"))
        val reopened = BookmarkRepository(context)
        assertTrue(reopened.librarySnapshot().entries.isEmpty())
        val reattached = reopened.createFolderAndCopyBookmarks("New", b.id, setOf(item.id))
        assertEquals(3, reopened.library.value.folders.size)
        assertTrue(reopened.undo(reattached))
        assertTrue(reopened.library.value.entries.isEmpty())
        assertTrue(reopened.undo(removed))
        assertEquals(initial.copy(bookmarks = listOf(item.copy(title = "New"))), BookmarkRepository(context).librarySnapshot())
    }

    @Test fun staleBookmarkSaveCannotMoveAReferenceOrReviveItAfterRemoval() = runBlocking {
        repo.replaceAll(initial)
        repo.moveEntriesWithUndo(setOf(first), b.id)
        val stale = item.copy(title = "Refreshed")
        assertEquals(b.id, repo.save(stale).folderId)
        repo.removeEntriesWithUndo(setOf(first))
        assertNull(repo.save(stale).folderId)
        assertTrue(repo.library.value.entries.isEmpty())
        // An explicit choice in the editor is different from saving a stale location projection.
        assertEquals(a.id, repo.save(stale, changePlacement = true).folderId)
        val actual = BookmarkRepository(context).librarySnapshot()
        assertNotEquals(first, actual.entries.single().entryId)
        assertEquals(stale, actual.bookmarks.single())
    }

    @Test fun undoDuplicateDoesNotDiscardLaterEditsOrNewShortcuts() = runBlocking {
        repo.replaceAll(initial)
        val copy = repo.save(item.copy(id = "copy"))
        val duplicate = LibraryUndo.Duplicate(repo.library.value, copy.id)
        val extra = repo.copyBookmarksWithUndo(setOf(copy.id), b.id)
        assertFalse(repo.undo(duplicate))
        assertTrue(repo.undo(extra))
        val unrelated = item.copy(title = "Edited")
        repo.save(unrelated)
        assertTrue(repo.undo(duplicate))
        assertFalse(repo.undo(duplicate))
        assertEquals(initial.copy(bookmarks = listOf(unrelated)), repo.library.value)

        val second = repo.save(item.copy(id = "copy2"))
        val unsafe = LibraryUndo.Duplicate(repo.library.value, second.id)
        val edit = second.copy(title = "Keep me")
        repo.save(edit)
        assertFalse(repo.undo(unsafe))
        assertEquals(edit, BookmarkRepository(context).find(edit.id))
    }

    @Test fun obsoleteUndoNeverResurrectsDeletedBookmarkOrVanishedSourceDirectory() = runBlocking {
        repo.replaceAll(initial)
        val removed = repo.removeEntriesWithUndo(setOf(first))
        repo.delete(item.id)
        assertFalse(repo.undo(removed))
        assertTrue(repo.library.value.bookmarks.isEmpty())
        repo.replaceAll(initial)
        val move = checkNotNull(repo.moveEntriesWithUndo(setOf(first), null))
        repo.deleteFolder(a.id)
        val current = metadata.readBytes()
        assertFalse(repo.undo(move))
        assertArrayEquals(current, metadata.readBytes())
        assertNull(repo.library.value.entries.single().folderId)
    }

    @Test fun staleBatchDestinationAndWriteFailureCannotPartiallyPasteOrCreateDirectory() = runBlocking {
        repo.replaceAll(initial)
        val original = metadata.readBytes()
        val ids = setOf(first, "missing")
        assertTrue(runCatching { repo.copyEntriesWithUndo(ids, b.id) }.isFailure)
        assertTrue(runCatching { repo.moveEntriesWithUndo(ids, b.id) }.isFailure)
        assertTrue(runCatching { repo.removeEntriesWithUndo(ids) }.isFailure)
        assertTrue(runCatching { repo.createFolderAndMoveEntries("New", b.id, ids) }.isFailure)
        assertTrue(runCatching { repo.createFolderAndCopyBookmarks("B", a.id, setOf(item.id)) }.isFailure)
        assertTrue(runCatching { repo.copyEntriesWithUndo(setOf(first), "missing") }.isFailure)
        val blocker = File(metadata.path + ".new").apply { mkdirs() }
        try {
            assertTrue(runCatching { repo.createFolderAndMoveEntries("New", b.id, setOf(first)) }.isFailure)
            assertTrue(runCatching { repo.copyEntriesWithUndo(setOf(first), b.id) }.isFailure)
            assertTrue(runCatching { repo.removeEntriesWithUndo(setOf(first)) }.isFailure)
        } finally { blocker.deleteRecursively() }
        assertArrayEquals(original, metadata.readBytes())
        assertEquals(initial, repo.library.value)
        val move = repo.createFolderAndMoveEntries("New", b.id, setOf(first))
        assertTrue(repo.undo(move))
        assertEquals(initial, BookmarkRepository(context).librarySnapshot())
    }

    @Test fun concurrentCopiesReceiveUniqueIdsAndEachManualSlotSurvivesRestart() = runBlocking {
        repo.replaceAll(initial)
        (1..8).map { async { repo.copyEntriesWithUndo(setOf(first), b.id) } }.awaitAll()
        val original = LibraryEntries.inFolder(repo.library.value, b.id)
        assertEquals((0 until 8).toList(), original.map { it.sortOrder })
        val base = original.map { it.entryId }
        assertEquals(8, base.toSet().size)
        val undo = checkNotNull(repo.reorderEntries(b.id, base, base.reversed()))
        val reloaded = BookmarkRepository(context).librarySnapshot()
        assertEquals(base.reversed(), LibraryEntries.inFolder(reloaded, b.id).map { it.entryId })
        assertEquals(initial.bookmarks, reloaded.bookmarks)
        assertEquals(initial.entries, LibraryEntries.inFolder(reloaded, a.id))
        assertTrue(repo.undo(undo))
        assertEquals(original, LibraryEntries.inFolder(repo.library.value, b.id))
        val move = checkNotNull(repo.moveEntriesWithUndo(base.toSet(), null))
        assertEquals(8, move.count)
        assertEquals(8, LibraryEntries.inFolder(repo.library.value, null).size)
        assertTrue(repo.undo(move))
        assertEquals(original, LibraryEntries.inFolder(BookmarkRepository(context).librarySnapshot(), b.id))
    }
}
