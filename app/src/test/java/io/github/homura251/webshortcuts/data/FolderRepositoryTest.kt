package io.github.homura251.webshortcuts.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FolderRepositoryTest {
    private lateinit var context: Context
    private lateinit var repo: BookmarkRepository
    private lateinit var metadata: File
    private val root = BookmarkFolder("work", "Work")
    private val child = BookmarkFolder("child", "Docs", root.id)
    private val other = BookmarkFolder("other", "Other")
    private val tag = BookmarkTag(root.id, root.name)
    private val first = BookmarkItem(id = "one", title = "Site", url = "https://site.test/",
        imageVersion = 8, updatedAt = 12, folderId = child.id, tagIds = setOf(tag.id))
    private val second = first.copy(id = "two", folderId = root.id, tagIds = emptySet())
    private val third = first.copy(id = "three", folderId = other.id)
    private val original = LibrarySnapshot(listOf(first, second, third), listOf(tag), listOf(root, child, other))

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        metadata = File(context.filesDir, "bookmarks.json")
        repo = BookmarkRepository(context)
    }

    @Test fun upgradingSchemaFiveIsLazyAndDoesNotPromoteOrConsumeExistingTags() = runBlocking {
        val legacy = """{"schemaVersion":5,"tags":[{"id":"work","name":"Work"}],
            "bookmarks":[{"id":"one","title":"Site","url":"https://site.test/","tagIds":["work"]}]}"""
        metadata.writeText(legacy)
        repo.load()
        assertEquals(legacy, metadata.readText())
        assertTrue(repo.library.value.folders.isEmpty())
        val folder = repo.createFolder(" Work ")
        assertEquals("Work", folder.name)
        val reloaded = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(tag), reloaded.tags)
        assertEquals(listOf(folder), reloaded.folders)
        assertEquals(setOf(tag.id), reloaded.bookmarks.single().tagIds)
        assertNull(reloaded.bookmarks.single().folderId)
    }

    @Test fun savingMovingAndTaggingDoNotOverwriteTheOtherCatalogOrUnrelatedFields() = runBlocking {
        repo.replaceAll(original)
        val folder = repo.createFolder("Docs", other.id)
        repo.save(first.copy(title = "Edited"))
        repo.applyTags(setOf(first.id), TagChanges(newNames = listOf("Two")))
        val before = repo.find(first.id)!!
        assertEquals(child.id, before.folderId)
        assertEquals(2, before.tagIds.size)
        assertEquals(2, repo.moveBookmarks(setOf(first.id, second.id), folder.id))
        val moved = repo.find(first.id)!!
        assertEquals(before.copy(folderId = folder.id, updatedAt = moved.updatedAt), moved)
        assertEquals(folder.id, repo.find(second.id)!!.folderId)
        val bytes = metadata.readBytes()
        assertEquals(0, repo.moveBookmarks(setOf(first.id, second.id), folder.id))
        assertArrayEquals(bytes, metadata.readBytes())
        assertEquals(1, repo.moveBookmarks(setOf(second.id), null))
        repo.deleteTag(tag.id)
        assertEquals(folder.id, repo.find(first.id)!!.folderId)
        assertNull(repo.find(second.id)!!.folderId)
        assertEquals(original.folders + folder, repo.library.value.folders)
        assertEquals(repo.library.value, BookmarkRepository(context).librarySnapshot())
    }

    @Test fun deleteTreeUnfilesOnlyItsContentsAndPreservesAllTagsAndOrder() = runBlocking {
        repo.replaceAll(original)
        repo.renameFolder(root.id, " Renamed ")
        assertEquals("Renamed / Docs", LibraryFolders.path(repo.library.value.folders, child.id))
        assertEquals(original.bookmarks, repo.library.value.bookmarks)
        repo.deleteFolder(root.id)
        val reloaded = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(other), reloaded.folders)
        assertEquals(original.tags, reloaded.tags)
        assertEquals(listOf(first.copy(folderId = null, updatedAt = reloaded.bookmarks[0].updatedAt),
            second.copy(folderId = null, updatedAt = reloaded.bookmarks[1].updatedAt), third), reloaded.bookmarks)
    }

    @Test fun concurrentTagAndLocationChangesReadTheLatestCommittedRecord() = runBlocking {
        repo.replaceAll(original)
        val ids = setOf(first.id)
        coroutineScope {
            launch { repo.moveBookmarks(ids, other.id) }
            launch { repo.applyTags(ids, TagChanges(newNames = listOf(other.name))) }
        }
        val reloaded = BookmarkRepository(context).librarySnapshot()
        val updated = reloaded.bookmarks.first()
        assertEquals(other.id, updated.folderId)
        assertEquals(setOf(tag.id, reloaded.tags.single { it.name == other.name }.id), updated.tagIds)
        assertEquals(original.folders, reloaded.folders)
    }

    @Test fun staleTargetsDuplicateSiblingsAndFailedWritesCannotLeavePartialState() = runBlocking {
        repo.replaceAll(original)
        val bytes = metadata.readBytes()
        assertTrue(runCatching { repo.createFolder("work") }.isFailure)
        assertTrue(runCatching { repo.createFolder(" docs ", root.id) }.isFailure)
        assertTrue(runCatching { repo.createFolder("Docs", "missing") }.isFailure)
        assertTrue(runCatching { repo.renameFolder(other.id, "Work") }.isFailure)
        assertTrue(runCatching { repo.save(first.copy(folderId = "missing")) }.isFailure)
        assertTrue(runCatching { repo.moveBookmarks(setOf(first.id), "missing") }.isFailure)
        val stale = setOf(first.id, "missing")
        assertTrue(runCatching { repo.moveBookmarks(stale, null) }.isFailure)
        assertTrue(runCatching { repo.applyTags(stale, TagChanges(newNames = listOf("New"))) }.isFailure)
        assertTrue(runCatching { repo.addTagWithUndo(first.id, "missing") }.isFailure)
        assertTrue(runCatching { repo.createFolderAndMoveBookmarks("New", null, stale) }.isFailure)
        assertTrue(runCatching { repo.createFolderAndMoveBookmarks("docs", root.id, setOf(first.id)) }.isFailure)
        val blocker = File(metadata.path + ".new").apply { mkdirs() }
        try {
            assertTrue(runCatching { repo.moveBookmarks(setOf(first.id), null) }.isFailure)
            assertTrue(runCatching { repo.deleteFolder(root.id) }.isFailure)
            assertTrue(runCatching { repo.createFolderAndMoveBookmarks("New", null, setOf(first.id)) }.isFailure)
        } finally { blocker.deleteRecursively() }
        assertEquals(original, repo.library.value)
        assertArrayEquals(bytes, metadata.readBytes())
    }

    @Test fun batchDropUndoRestoresDistinctLocationsWithoutOverwritingNewEditsOrMovingUnchangedItems() = runBlocking {
        // Construct the legacy fixture with its new placements instead of retaining the old entries.
        repo.replaceAll(LibrarySnapshot(listOf(first, second.copy(folderId = null), third), original.tags, original.folders))
        val ids = setOf(first.id, second.id, third.id)
        val change = checkNotNull(repo.moveBookmarksWithUndo(ids, other.id))
        assertEquals(2, change.count)
        assertNull(repo.moveBookmarksWithUndo(ids, other.id))
        val edited = repo.find(first.id)!!.copy(title = "Edited", imageVersion = 9, tagIds = emptySet(), updatedAt = 99)
        repo.save(edited)
        repo.moveBookmarks(setOf(third.id), root.id)
        assertTrue(repo.undo(change))
        val items = BookmarkRepository(context).snapshot()
        assertEquals(listOf(first.id, second.id, third.id), items.map { it.id })
        assertEquals(edited.copy(folderId = child.id), items.first())
        assertEquals(second.copy(folderId = null), items[1])
        assertEquals(root.id, items.last().folderId)
        assertFalse(repo.undo(change))
    }

    @Test fun newFolderDropAndUndoProtectContentsAddedLater() = runBlocking {
        repo.replaceAll(original)
        val ids = setOf(first.id, second.id)
        val change = repo.createFolderAndMoveBookmarks("  New  ", other.id, ids)
        val created = BookmarkRepository(context).librarySnapshot().folders.last()
        assertEquals("New", created.name)
        assertEquals(other.id, created.parentId)
        assertEquals(listOf(created.id, created.id, other.id), repo.snapshot().map { it.folderId })
        assertTrue(repo.undo(change))
        assertEquals(original, BookmarkRepository(context).librarySnapshot())

        val next = repo.createFolderAndMoveBookmarks("New", other.id, ids)
        val target = repo.library.value.folders.last()
        repo.moveBookmarks(setOf(third.id), target.id)
        assertTrue(repo.undo(next))
        assertEquals(target.id, repo.find(third.id)!!.folderId)
        assertTrue(target in repo.library.value.folders)
    }

    @Test fun staleBatchUndoNeverRestoresOnlyPartOfASelection() = runBlocking {
        repo.replaceAll(original)
        val change = checkNotNull(repo.moveBookmarksWithUndo(setOf(first.id, second.id), other.id))
        repo.moveBookmarks(setOf(second.id), null)
        val latest = repo.library.value
        val bytes = metadata.readBytes()
        assertFalse(repo.undo(change))
        assertEquals(latest, repo.library.value)
        assertArrayEquals(bytes, metadata.readBytes())
    }

    @Test fun undoTagDropKeepsNewLocationAndRejectsLaterTagChanges() = runBlocking {
        repo.replaceAll(original)
        val change = checkNotNull(repo.addTagWithUndo(second.id, tag.id))
        assertNull(repo.addTagWithUndo(second.id, tag.id))
        repo.moveBookmarks(setOf(second.id), other.id)
        assertTrue(repo.undo(change))
        val restored = repo.find(second.id)!!
        assertEquals(second.copy(folderId = other.id, updatedAt = restored.updatedAt), restored)
        val next = checkNotNull(repo.addTagWithUndo(second.id, tag.id))
        repo.applyTags(setOf(second.id), TagChanges(newNames = listOf("Extra")))
        assertFalse(repo.undo(next))
        assertEquals(2, BookmarkRepository(context).find(second.id)!!.tagIds.size)
    }

    @Test fun folderDropAndUndoRejectCyclesEvenWhenThePreviousParentHasMoved() = runBlocking {
        repo.replaceAll(original)
        assertTrue(runCatching { repo.moveFolder(root.id, root.id) }.isFailure)
        assertTrue(runCatching { repo.moveFolder(root.id, child.id) }.isFailure)
        assertNull(repo.moveFolder(child.id, root.id))
        val change = checkNotNull(repo.moveFolder(child.id, other.id))
        repo.renameFolder(child.id, "Renamed")
        assertTrue(repo.undo(change))
        assertEquals(child.copy(name = "Renamed"), repo.library.value.folders[1])
        val next = checkNotNull(repo.moveFolder(child.id, other.id))
        repo.moveFolder(root.id, child.id)
        assertFalse(repo.undo(next))
        val current = BookmarkRepository(context).librarySnapshot()
        assertEquals("Other / Renamed / Work", LibraryFolders.path(current.folders, root.id))
        assertEquals(original.bookmarks, current.bookmarks)
        assertEquals(original.tags, current.tags)
    }

    @Test fun manualFolderReorderPreservesParentLinksTagAndBookmarkOrder() = runBlocking {
        repo.replaceAll(original)
        val ids = original.folders.map { it.id }
        repo.reorderFolders(ids, listOf(other.id, root.id))
        assertTrue(runCatching { repo.reorderFolders(ids, ids) }.exceptionOrNull() is OrderConflictException)
        assertEquals(original.copy(folders = listOf(other, child, root)), BookmarkRepository(context).librarySnapshot())
    }
}
