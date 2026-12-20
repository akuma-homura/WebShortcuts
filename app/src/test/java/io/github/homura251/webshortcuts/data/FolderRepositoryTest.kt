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
        imageVersion = 8, updatedAt = 12, tagIds = setOf(tag.id))
    private val second = first.copy(id = "two", tagIds = emptySet())
    private val third = first.copy(id = "three")
    private val original = LibrarySnapshot(listOf(first, second, third), listOf(tag), listOf(root, child, other),
        listOf(FolderEntry("e1", first.id, child.id, 0), FolderEntry("e2", second.id, root.id, 0),
            FolderEntry("e3", third.id, other.id, 0)))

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
        assertTrue(reloaded.entries.isEmpty())
    }

    @Test fun savingMovingAndTaggingDoNotOverwriteTheOtherCatalogOrUnrelatedFields() = runBlocking {
        repo.replaceAll(original)
        val folder = repo.createFolder("Docs", other.id)
        repo.save(first.copy(title = "Edited"))
        repo.applyTags(setOf(first.id), TagChanges(newNames = listOf("Two")))
        val before = repo.find(first.id)!!
        assertEquals(child.id, repo.library.value.entries.first().folderId)
        assertEquals(2, before.tagIds.size)
        val destination = FolderDestination.Existing(folder.id)
        assertEquals(2, repo.move(emptySet(), setOf("e1", "e2"), destination)!!.count)
        assertEquals(before, repo.find(first.id))
        assertEquals(listOf("e1", "e2"), repo.library.value.entriesIn(folder.id).map { it.entryId })
        val bytes = metadata.readBytes()
        assertNull(repo.move(emptySet(), setOf("e1", "e2"), destination))
        assertArrayEquals(bytes, metadata.readBytes())
        assertEquals(1, repo.remove(emptySet(), setOf("e2")).count)
        repo.deleteTag(tag.id)
        assertEquals(folder.id, repo.library.value.entries.first().folderId)
        assertEquals(listOf(second), repo.library.value.unfiled())
        assertEquals(original.folders + folder, repo.library.value.folders)
        assertEquals(repo.library.value, BookmarkRepository(context).librarySnapshot())
    }

    @Test fun deleteTreeUnfilesOnlyItsExclusiveContentsAndRestoresTheWholeBatch() = runBlocking {
        repo.replaceAll(original)
        repo.renameFolder(root.id, " Renamed ")
        assertEquals("Renamed / Docs", LibraryFolders.path(repo.library.value.folders, child.id))
        repo.addToFolder(listOf(first.id, first.id), FolderDestination.Existing(other.id))
        val before = repo.library.value
        val undo = repo.remove(setOf(root.id), setOf("e3"))
        val reloaded = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(other), reloaded.folders)
        assertEquals(original.tags, reloaded.tags)
        assertEquals(original.bookmarks, reloaded.bookmarks)
        assertEquals(listOf(first.id, first.id), reloaded.entriesIn(other.id).map { it.bookmarkId })
        assertEquals(listOf(second, third), reloaded.unfiled())
        assertTrue(repo.undo(undo))
        assertEquals(before, BookmarkRepository(context).librarySnapshot())
        assertFalse(repo.undo(undo))
    }

    @Test fun concurrentTagAndLocationChangesReadTheLatestCommittedRecord() = runBlocking {
        repo.replaceAll(original)
        coroutineScope {
            launch { repo.move(emptySet(), setOf("e1"), FolderDestination.Existing(other.id)) }
            launch { repo.applyTags(setOf(first.id), TagChanges(newNames = listOf(other.name))) }
        }
        val reloaded = BookmarkRepository(context).librarySnapshot()
        assertEquals(other.id, reloaded.entries.first().folderId)
        assertEquals(setOf(tag.id, reloaded.tags.single { it.name == other.name }.id), reloaded.bookmarks.first().tagIds)
        assertEquals(original.folders, reloaded.folders)
    }

    @Test fun staleTargetsDuplicateSiblingsAndFailedWritesCannotLeavePartialState() = runBlocking {
        repo.replaceAll(original)
        val bytes = metadata.readBytes()
        val target = FolderDestination.Existing(other.id)
        assertTrue(runCatching { repo.createFolder("work") }.isFailure)
        assertTrue(runCatching { repo.createFolder(" docs ", root.id) }.isFailure)
        assertTrue(runCatching { repo.createFolder("Docs", "missing") }.isFailure)
        assertTrue(runCatching { repo.renameFolder(other.id, "Work") }.isFailure)
        assertTrue(runCatching { repo.save(first, destination = FolderDestination.Existing("missing")) }.isFailure)
        assertTrue(runCatching { repo.save(first, destination = target, replaceEntryId = "e2") }.isFailure)
        assertTrue(runCatching { repo.move(setOf(child.id), setOf("e1", "missing"), target) }.isFailure)
        assertTrue(runCatching { repo.remove(setOf("missing"), setOf("e1")) }.isFailure)
        val stale = setOf(first.id, "missing")
        assertTrue(runCatching { repo.applyTags(stale, TagChanges(newNames = listOf("New"))) }.isFailure)
        assertTrue(runCatching { repo.addTagWithUndo(first.id, "missing") }.isFailure)
        assertTrue(runCatching { repo.addToFolder(stale.toList(), FolderDestination.New("New")) }.isFailure)
        assertTrue(runCatching { repo.addToFolder(listOf(first.id), FolderDestination.New("docs", root.id)) }.isFailure)
        val blocker = File(metadata.path + ".new").apply { mkdirs() }
        try {
            assertTrue(runCatching { repo.move(setOf(child.id), setOf("e2"), target) }.isFailure)
            assertTrue(runCatching { repo.remove(setOf(root.id), setOf("e3")) }.isFailure)
            assertTrue(runCatching { repo.addToFolder(listOf(first.id), FolderDestination.New("New")) }.isFailure)
        } finally { blocker.deleteRecursively() }
        assertEquals(original, repo.library.value)
        assertArrayEquals(bytes, metadata.readBytes())
    }

    @Test fun conflictingMixedMovesRejectEverySelectedEntryAndAllDescendants() = runBlocking {
        val sibling = BookmarkFolder("sibling", "DOCS", other.id)
        val descendant = BookmarkFolder("below", "Deeper", sibling.id)
        val snapshot = original.copy(folders = original.folders + listOf(sibling, descendant))
        repo.replaceAll(snapshot)
        val bytes = metadata.readBytes()
        val forbidden = LibraryFolders.subtreeIds(snapshot.folders, setOf(root.id, sibling.id))
        assertEquals(setOf(root.id, child.id, sibling.id, descendant.id), forbidden)
        for (id in forbidden) {
            assertTrue(runCatching {
                repo.move(setOf(root.id, sibling.id), setOf("e3"), FolderDestination.Existing(id))
            }.isFailure)
        }
        assertTrue(runCatching { repo.move(setOf(child.id), setOf("e2"), FolderDestination.Existing(other.id)) }.isFailure)
        assertTrue(runCatching { repo.move(setOf(child.id, sibling.id), setOf("e2"), FolderDestination.New("X")) }.isFailure)
        assertEquals(snapshot, repo.library.value)
        assertArrayEquals(bytes, metadata.readBytes())
    }

    @Test fun mixedDropUndoRestoresOnlyAffectedLocationsAndPreservesNewEdits() = runBlocking {
        repo.replaceAll(original)
        val undo = repo.move(setOf(child.id), setOf("e2"), FolderDestination.Existing(other.id))!!
        assertEquals(2, undo.count)
        assertEquals(other.id, repo.library.value.folders[1].parentId)
        assertEquals(listOf("e3", "e2"), repo.library.value.entriesIn(other.id).map { it.entryId })
        val edited = second.copy(title = "Edited", imageVersion = 9, updatedAt = 99)
        repo.save(edited)
        repo.move(emptySet(), setOf("e3"), FolderDestination.Existing(child.id))
        assertTrue(repo.undo(undo))
        val reloaded = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(first, edited, third), reloaded.bookmarks)
        assertEquals(original.folders, reloaded.folders)
        assertEquals(listOf(child.id, root.id, child.id), reloaded.entries.map { it.folderId })
        assertFalse(repo.undo(undo))
    }

    @Test fun newFolderDropAndUndoProtectContentsAddedLater() = runBlocking {
        repo.replaceAll(original)
        val target = FolderDestination.New("  New  ", other.id)
        val change = repo.move(emptySet(), setOf("e1", "e2"), target)!!
        val created = BookmarkRepository(context).librarySnapshot().folders.last()
        assertEquals("New", created.name)
        assertEquals(other.id, created.parentId)
        assertEquals(listOf(created.id, created.id, other.id), repo.library.value.entries.map { it.folderId })
        assertTrue(repo.undo(change))
        assertEquals(original, BookmarkRepository(context).librarySnapshot())

        val next = repo.addToFolder(listOf(first.id, second.id), target)
        val destination = repo.library.value.folders.last()
        repo.addToFolder(listOf(third.id), FolderDestination.Existing(destination.id))
        assertTrue(repo.undo(next))
        assertEquals(third.id, repo.library.value.entriesIn(destination.id).single().bookmarkId)
        assertTrue(destination in repo.library.value.folders)
    }

    @Test fun undoOfMixedMoveDropsOnlyTheDestinationCreatedByThatMove() = runBlocking {
        repo.replaceAll(original)
        val target = FolderDestination.New("Archive")
        val change = repo.move(setOf(child.id), setOf("e2"), target)!!
        assertTrue(repo.undo(change))
        assertEquals(original, BookmarkRepository(context).librarySnapshot())

        val next = repo.move(setOf(child.id), setOf("e2"), target)!!
        val destination = repo.library.value.folders.last()
        repo.createFolder("Added later", destination.id)
        val added = repo.library.value.folders.last()
        assertTrue(repo.undo(next))
        assertEquals(original.copy(folders = original.folders + destination + added),
            BookmarkRepository(context).librarySnapshot())
    }

    @Test fun staleBatchUndoNeverRestoresOnlyPartOfASelection() = runBlocking {
        repo.replaceAll(original)
        val change = repo.move(emptySet(), setOf("e1", "e2"), FolderDestination.Existing(other.id))!!
        repo.remove(emptySet(), setOf("e2"))
        val latest = repo.library.value
        val bytes = metadata.readBytes()
        assertFalse(repo.undo(change))
        assertEquals(latest, repo.library.value)
        assertArrayEquals(bytes, metadata.readBytes())
    }

    @Test fun sameSiteOccurrencesReorderIndependentlyAndPermanentDeleteCascades() = runBlocking {
        repo.replaceAll(original)
        val target = FolderDestination.Existing(other.id)
        repo.addToFolder(listOf(first.id, second.id, first.id), target)
        val before = repo.library.value
        val ids = before.entriesIn(other.id).map { it.entryId }
        assertEquals(4, ids.toSet().size)
        repo.reorderEntries(other.id, ids, listOf(ids.last(), ids[1]))
        val after = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(ids[0], ids[3], ids[2], ids[1]), after.entriesIn(other.id).map { it.entryId })
        assertEquals(before.entriesIn(child.id), after.entriesIn(child.id))
        assertEquals(before.bookmarks, after.bookmarks)
        assertTrue(runCatching { repo.reorderEntries(other.id, ids, ids) }.exceptionOrNull() is OrderConflictException)
        val unlink = repo.remove(emptySet(), setOf(ids[1]))
        assertEquals(2, repo.library.value.entries.count { it.bookmarkId == first.id })
        assertEquals(listOf(first, second), repo.deleteBookmarks(setOf(first.id, second.id)))
        assertEquals(listOf(third), repo.snapshot())
        assertEquals(listOf(original.entries.last()), repo.library.value.entries)
        assertFalse(repo.undo(unlink))
    }

    @Test fun undoTagDropKeepsNewLocationAndRejectsLaterTagChanges() = runBlocking {
        repo.replaceAll(original)
        val change = checkNotNull(repo.addTagWithUndo(second.id, tag.id))
        assertNull(repo.addTagWithUndo(second.id, tag.id))
        repo.move(emptySet(), setOf("e2"), FolderDestination.Existing(other.id))
        assertTrue(repo.undo(change))
        val restored = repo.find(second.id)!!
        assertEquals(second, restored)
        assertEquals(other.id, repo.library.value.entries[1].folderId)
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
