package io.github.homura251.webshortcuts

import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderEntry
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.FolderSortField
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.ui.FolderRoute
import io.github.homura251.webshortcuts.ui.HomePage
import io.github.homura251.webshortcuts.ui.OrderTarget
import io.github.homura251.webshortcuts.ui.SelectionKey
import io.github.homura251.webshortcuts.ui.SourceFilter
import io.github.homura251.webshortcuts.ui.rowsIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = WebShortcutsApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FolderNavigationViewModelTest {
    private lateinit var app: WebShortcutsApplication
    private val store = ViewModelStore()
    private val repo get() = app.container.repository
    // Deliberately reuse the same IDs and names in the two independent catalogs.
    private val tags = listOf(BookmarkTag("work", "Work"), BookmarkTag("docs", "Docs"))
    private val folders = listOf(
        BookmarkFolder("work", "Work"), BookmarkFolder("docs", "Docs"),
        BookmarkFolder("child", "Child", "docs"), BookmarkFolder("deep", "Deep", "child"),
        BookmarkFolder("other", "Other", "docs"),
    )
    private val work = FolderRoute("work")
    private val docs = FolderRoute("docs")
    private val child = FolderRoute("child")
    private val unfiled = FolderRoute()
    private val workTag = TagFilter(setOf("work"))
    private val both = TagFilter(setOf("work", "docs"))
    private val locations = listOf(
        docs to both.ids, unfiled to workTag.ids, docs to emptySet(),
        child to setOf("docs"), work to setOf("docs"), unfiled to both.ids,
    )
    private val entries = locations.mapIndexedNotNull { i, (route, _) ->
        route.id?.let { FolderEntry("e$i", "item-$i", it, i) }
    }
    private val items = locations.mapIndexed { i, (_, tagIds) ->
        BookmarkItem(id = "item-$i", title = "Item $i", url = "https://item$i.test/",
            selectedIconSource = IconSourceMode.GENERATED, tagIds = tagIds)
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        app.container.sortPreferences.update(LibrarySortPreferences())
        runBlocking { repo.replaceAll(LibrarySnapshot(items, tags, folders, entries)) }
    }

    @After fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test fun bothTabsAndTheLastFolderRestoreWithIndependentFilters() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setQuery("Item 0")
        vm.setSourceFilter(SourceFilter.WEB)
        vm.setTagFilter(both)
        vm.setPage(HomePage.FOLDERS)
        vm.setFolderQuery("doc")
        vm.openFolder(docs)
        assertEquals("", vm.state.value.query)
        assertEquals(SourceFilter.ALL, vm.state.value.sourceFilter)
        vm.setQuery("file")
        vm.setSourceFilter(SourceFilter.LOCAL)
        vm.setTagFilter(TagFilter())
        vm.toggleTagFilter("work")
        assertEquals(workTag, vm.state.value.tagFilter)
        assertEquals(docs, vm.state.value.folder)

        vm = launch(saved)
        assertTrue(vm.state.value.inFolder)
        assertEquals(docs, vm.state.value.folder)
        assertEquals(workTag, vm.state.value.tagFilter)
        assertEquals("file", vm.state.value.query)
        assertEquals(SourceFilter.LOCAL, vm.state.value.sourceFilter)
        vm.setPage(HomePage.BOOKMARKS)
        assertNull(vm.state.value.activeFolder)
        assertEquals(both, vm.state.value.tagFilter)
        assertEquals("Item 0", vm.state.value.query)
        assertEquals(SourceFilter.WEB, vm.state.value.sourceFilter)
        vm = launch(saved)
        assertEquals(HomePage.BOOKMARKS, vm.state.value.page)
        vm.setPage(HomePage.FOLDERS)
        assertEquals("file", vm.state.value.query)
        assertEquals(workTag, vm.state.value.tagFilter)
        vm.navigateBack()
        assertTrue(vm.state.value.folderIndex)
        assertEquals("doc", vm.state.value.folderQuery)
        vm.openFolder(docs)
        assertEquals("file", vm.state.value.query)
        vm.openFolder(work)
        assertEquals("", vm.state.value.query)
        assertEquals(SourceFilter.ALL, vm.state.value.sourceFilter)
        vm.setPage(HomePage.FOLDERS)
        assertTrue(vm.state.value.folderIndex)
        vm.navigateBack()
        assertEquals(HomePage.BOOKMARKS, vm.state.value.page)
        assertEquals(both, vm.state.value.tagFilter)
    }

    @Test fun backUsesTheRealParentEvenAfterOpeningASearchHitAndRestoringTheProcess() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setPage(HomePage.FOLDERS)
        vm.setFolderQuery("deep")
        vm.openFolder(FolderRoute("deep"))
        vm = launch(saved)
        vm.navigateBack()
        assertEquals(child, vm.state.value.activeFolder)
        vm.navigateBack()
        assertEquals(docs, vm.state.value.activeFolder)
        vm.navigateBack()
        assertTrue(vm.state.value.folderIndex)
        assertEquals("deep", vm.state.value.folderQuery)
        vm.openFolder(child)
        vm.setPage(HomePage.FOLDERS)
        assertTrue(vm.state.value.folderIndex)
        vm.navigateBack()
        assertEquals(HomePage.BOOKMARKS, vm.state.value.page)
    }

    @Test fun aFolderShortcutCanOpenFromTheSharedCollectionAndPreservesItsFilters() = runBlocking {
        val vm = launch()
        vm.setQuery("Item")
        vm.setTagFilter(workTag)
        vm.openFolder(child)
        assertEquals(HomePage.FOLDERS, vm.state.value.page)
        assertEquals(child, vm.state.value.activeFolder)
        assertEquals("", vm.state.value.query)
        vm.setPage(HomePage.BOOKMARKS)
        assertEquals("Item", vm.state.value.query)
        assertEquals(workTag, vm.state.value.tagFilter)
        assertEquals(items.map { it.id }, repo.library.value.bookmarks.map { it.id })
    }

    @Test fun directEditorTagsAndFolderSaveOnTheOriginalBookmarkTogether() = runBlocking {
        val vm = launch()
        val item = items.first()
        vm.edit(item)
        vm.setEditorFolder(work.id)
        vm.toggleBookmarkEditorTag("docs")
        assertEquals(item, repo.find(item.id))
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        val changed = repo.find(item.id)!!
        assertEquals(work.id, repo.library.value.entries.single { it.bookmarkId == changed.id }.folderId)
        assertEquals(setOf("work"), changed.tagIds)
        assertEquals(item.imageVersion, changed.imageVersion)
        assertEquals(item.url, changed.url)
        assertEquals(items.size, repo.library.value.bookmarks.size)
    }

    @Test fun globalDropAddsALocationAndUndoPreservesExistingLocations() = runBlocking {
        val vm = launch()
        val item = items.first()
        vm.moveBookmarkToFolder(item.id, work.id)
        val message = withTimeout(5000) { vm.organizationMessages.first() }
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        assertEquals(listOf(docs.id, work.id), repo.library.value.entries.filter { it.bookmarkId == item.id }.map { it.folderId })
        vm.undoOrganization(message.token)
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        assertEquals(item, repo.find(item.id))
    }

    @Test fun newBookmarkFolderAndTagsRemainDraftsUntilTheSameSaveAcrossRecreation() = runBlocking {
        repo.replaceAll(LibrarySnapshot())
        val saved = SavedStateHandle()
        var vm = launch(saved)
        val target = FolderDestination.New("Reading")
        vm.add()
        vm.setEditorFolderDestination(target)
        vm.dismissEditor()
        assertFalse(saved.contains("draft.newFolder"))
        assertEquals(LibrarySnapshot(), repo.library.value)

        vm.add()
        vm.setMode(IconSourceMode.GENERATED)
        vm.setTitle("First")
        vm.setUrl("https://example.test/")
        vm.setEditorFolderDestination(target)
        vm.editEditorTags()
        vm.addDraftTag("Later")
        vm.applyTagEditor()
        val id = vm.state.value.editor!!.id
        vm = launch(saved)
        assertEquals(target, vm.state.value.editor!!.folderDestination)
        assertEquals(listOf("Later"), vm.state.value.editor!!.newTagNames)
        assertEquals(LibrarySnapshot(), repo.library.value)
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        val library = repo.library.value
        val committed = library.bookmarks.single()
        assertEquals(id, committed.id)
        assertEquals(library.folders.single().id, library.entries.single().folderId)
        assertEquals(setOf(library.tags.single().id), committed.tagIds)
        assertFalse(saved.contains("draft.newFolder"))
        assertFalse(saved.contains("draft.newFolderParent"))
    }

    @Test fun failedFolderDraftKeepsItsNameAndLabelsThroughConflictDeletionAndRetry() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        val item = items.first()
        val target = FolderDestination.New("Reading", work.id)
        vm.edit(item)
        vm.setEditorFolderDestination(target)
        // A sibling created while the save is queued must not absorb this draft.
        app.container.mutationMutex.lock()
        try {
            vm.save()
            repo.createFolder("reading", work.id)
        } finally { app.container.mutationMutex.unlock() }
        withTimeout(5000) { vm.state.first { it.editor?.error != null } }
        assertEquals(target, vm.state.value.editor!!.folderDestination)
        assertEquals(item, repo.find(item.id))
        store.clear()
        repo.remove(setOf("work"), emptySet())
        vm = launch(saved)
        assertEquals(target, vm.state.value.editor!!.folderDestination)
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor?.error != null } }
        assertEquals(item, repo.find(item.id))
        assertEquals(target, vm.state.value.editor!!.folderDestination)
        assertEquals(item.tagIds, vm.state.value.editor!!.tagIds)
        assertFalse(repo.library.value.folders.any { it.name == target.name })
        val latest = item.copy(title = "Concurrent edit", imageVersion = item.imageVersion + 1)
        repo.save(latest)
        vm.setEditorFolderDestination(target.copy(parentId = docs.id))
        assertNull(vm.state.value.editor!!.error)
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        val created = repo.library.value.folders.single { it.name == target.name }
        assertEquals(docs.id, created.parentId)
        val committed = repo.find(item.id)!!
        assertEquals(latest, committed)
        assertEquals(created.id, repo.library.value.entries.single { it.bookmarkId == item.id }.folderId)
        assertEquals(items.size, repo.library.value.bookmarks.size)
    }

    @Test fun anUndoPromptSurvivesCollectorRestartAndDismissalInvalidatesItsToken() = runBlocking {
        val vm = launch()
        val item = items.first()
        vm.moveBookmarkToFolder(item.id, work.id)
        val firstPrompt = withTimeout(5000) { vm.organizationMessages.first() }
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        val resumedPrompt = withTimeout(5000) { vm.organizationMessages.first() }
        assertEquals(firstPrompt, resumedPrompt)
        vm.dismissOrganizationMessage(resumedPrompt.token)
        vm.undoOrganization(resumedPrompt.token)
        assertEquals(listOf(docs.id, work.id), repo.library.value.entries.filter { it.bookmarkId == item.id }.map { it.folderId })
    }

    @Test fun globalDropCreatesAnAdditionalLocationAndUndoRemovesAnUnusedFolder() = runBlocking {
        val vm = launch()
        val item = items.first()
        vm.createFolderWithBookmark("Reading", work.id, item.id)
        val message = withTimeout(5000) { vm.organizationMessages.first() }
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        val created = repo.library.value.folders.first { it.name == "Reading" }
        assertEquals(work.id, created.parentId)
        assertEquals(created.id, repo.library.value.entries.last().folderId)
        assertEquals(HomePage.BOOKMARKS, vm.state.value.page)
        assertNull(vm.state.value.activeFolder)
        assertEquals(items.size, repo.library.value.bookmarks.size)
        vm.undoOrganization(message.token)
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        assertEquals(item, repo.find(item.id))
        assertFalse(repo.library.value.folders.any { it.id == created.id })
    }

    @Test fun folderIdentitySurvivesRenameAndDeletionLeavesAllTagsAndBookmarks() = runBlocking {
        val vm = launch()
        vm.setTagFilter(both)
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.renameFolder("docs", "Reading")
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folders.any { f -> f.name == "Reading" } } }
        assertEquals(docs, vm.state.value.folder)
        vm.openFolder(child)
        repo.remove(setOf("docs"), emptySet())
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folderIndex } }
        assertEquals(items.map { it.id }, vm.state.value.bookmarks.map { it.id })
        assertEquals(items.map { it.tagIds }, vm.state.value.bookmarks.map { it.tagIds })
        assertEquals(tags, vm.state.value.tags)
        assertEquals(listOf(folders.first()), vm.state.value.folders)
        assertTrue(items[3] in repo.library.value.unfiled())
        vm.openFolder(docs)
        assertTrue(vm.state.value.folderIndex)
        vm.setPage(HomePage.BOOKMARKS)
        assertEquals(both, vm.state.value.tagFilter)
    }

    @Test fun deletingATagPrunesFiltersOnBothTabsButCannotDeleteOrMoveAFolder() = runBlocking {
        val vm = launch()
        vm.setTagFilter(both)
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.setTagFilter(both)
        vm.deleteTag("docs")
        withTimeout(5000) { vm.state.first { !it.tagSaving && it.tagFilter == workTag } }
        assertEquals(docs, vm.state.value.activeFolder)
        assertEquals(folders, vm.state.value.folders)
        assertEquals(entries, vm.state.value.entries)
        vm.setPage(HomePage.BOOKMARKS)
        assertEquals(workTag, vm.state.value.tagFilter)
    }

    @Test fun deletedFolderCannotRestoreAnOrphanedSelectionOrBroadenTheScope() = runBlocking {
        val saved = SavedStateHandle()
        val original = launch(saved)
        original.setPage(HomePage.FOLDERS)
        original.openFolder(docs)
        original.select(SelectionKey.Entry("e0"))
        store.clear()
        repo.remove(setOf("docs"), emptySet())
        val vm = launch(saved)
        assertTrue(vm.state.value.folderIndex)
        assertFalse(vm.state.value.selectionMode)
        assertTrue(vm.state.value.selection.isEmpty())
        assertNull(vm.state.value.folder)
        vm.openFolder(unfiled)
        vm.add()
        assertNull(vm.state.value.editor!!.folderId)
        assertEquals(emptySet<String>(), vm.state.value.editor!!.tagIds)
    }

    @Test fun restoringBatchEditSkipsItemsMovedOutsideAnExistingFolder() = runBlocking {
        val saved = SavedStateHandle()
        val original = launch(saved)
        original.setPage(HomePage.FOLDERS)
        original.openFolder(docs)
        original.select(SelectionKey.Entry("e0"))
        original.select(SelectionKey.Entry("e2"))
        original.editBatchTags(remove = true)
        store.clear()
        repo.move(emptySet(), setOf("e0"), FolderDestination.Existing("work"))
        val vm = launch(saved)
        assertEquals(docs, vm.state.value.folder)
        assertEquals(setOf(SelectionKey.Entry("e2")), vm.state.value.selection)
        assertEquals(setOf("item-2"), vm.state.value.tagEditor!!.targetIds)
    }

    @Test fun selectionEditingDragAndTransferFreezeTheVisibleFolder() = runBlocking {
        val vm = launch()
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(FolderRoute("missing"))
        assertTrue(vm.state.value.folderIndex)
        vm.openFolder(docs)
        fun assertLocked() {
            assertFalse(vm.state.value.canNavigate)
            vm.setPage(HomePage.BOOKMARKS)
            vm.openFolder(work)
            assertTrue(vm.state.value.inFolder)
            assertEquals(docs, vm.state.value.activeFolder)
        }
        vm.select(SelectionKey.Entry("e0"))
        vm.selectAll()
        assertEquals(setOf(SelectionKey.Entry("e0"), SelectionKey.Entry("e2"),
            SelectionKey.Folder("child"), SelectionKey.Folder("other")), vm.state.value.selection)
        assertLocked()
        vm.navigateBack()
        assertFalse(vm.state.value.selectionMode)
        assertEquals(docs, vm.state.value.activeFolder)
        vm.setTagFilter(both)
        vm.add()
        assertEquals(docs.id, vm.state.value.editor!!.folderId)
        assertEquals(both.ids, vm.state.value.editor!!.tagIds)
        assertLocked()
        vm.dismissEditor()
        vm.setTagFilter(TagFilter())
        vm.editTags(items.first())
        assertLocked()
        vm.dismissTagEditor()
        assertFalse(vm.beginBookmarkDrag(items.map { it.id }))
        assertTrue(vm.beginBookmarkDrag(listOf("e0", "e2")))
        assertLocked()
        vm.cancelReorder()
        val lease = app.container.transferGate.begin()!!
        try {
            assertLocked()
        } finally {
            app.container.transferGate.end(lease)
        }
        vm.navigateBack()
        assertTrue(vm.state.value.folderIndex)
    }

    @Test fun unfiledIsIndependentOfUntaggedAndSurvivesRecreation() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(unfiled)
        vm = launch(saved)
        assertEquals(unfiled, vm.state.value.activeFolder)
        assertFalse(vm.state.value.tagFilter.active)
        vm.select(SelectionKey.Bookmark("item-2")) // Untagged but filed.
        assertFalse(vm.state.value.selectionMode)
        vm.select(SelectionKey.Bookmark("item-1"))
        vm.selectAll()
        assertEquals(setOf(SelectionKey.Bookmark("item-1"), SelectionKey.Bookmark("item-5")), vm.state.value.selection)
        vm.cancelSelection()
        vm.setTagFilter(both)
        vm.select(SelectionKey.Bookmark("item-5"))
        vm.selectAll()
        assertEquals(setOf(SelectionKey.Bookmark("item-5")), vm.state.value.selection)
        vm.cancelSelection()
        vm.setPage(HomePage.BOOKMARKS)
        vm.setTagFilter(TagFilter(untagged = true))
        vm.select(SelectionKey.Bookmark("item-2"))
        vm.selectAll()
        assertEquals(setOf(SelectionKey.Bookmark("item-2")), vm.state.value.selection)
    }

    @Test fun createChildKeepsFailedInputAndOpensOnlyTheCommittedFolder() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.setNewFolderName("child")
        vm.createFolder("child", docs.id)
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folderError != null } }
        assertEquals(docs, vm.state.value.activeFolder)
        vm = launch(saved)
        assertEquals("child", vm.state.value.newFolderName)
        vm.setNewFolderName("Work")
        vm.createFolder("Work", docs.id)
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.newFolderName.isEmpty() } }
        val created = vm.state.value.folders.single { it.parentId == docs.id && it.name == "Work" }
        assertEquals(FolderRoute(created.id), vm.state.value.activeFolder)
        assertEquals(tags, vm.state.value.tags)
        vm.navigateBack()
        assertEquals(docs, vm.state.value.activeFolder)
    }

    @Test fun movingOnlyTheFilteredSelectionKeepsTagsAndAllowsRetryAfterFailure() = runBlocking {
        val vm = launch()
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.setTagFilter(both)
        vm.select(SelectionKey.Entry("e0"))
        vm.moveSelection(FolderDestination.Existing("gone"))
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folderError != null } }
        assertTrue(vm.state.value.selectionMode)
        assertEquals(setOf(SelectionKey.Entry("e0")), vm.state.value.selection)
        assertEquals(items, repo.library.value.bookmarks)
        vm.moveSelection(FolderDestination.Existing("work"))
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode } }
        assertNull(vm.state.value.folderError)
        assertTrue(vm.state.value.selection.isEmpty())
        assertEquals(docs, vm.state.value.activeFolder)
        assertEquals(both, vm.state.value.tagFilter)
        assertEquals(work.id, repo.library.value.entries.first().folderId)
        assertEquals(both.ids, repo.find("item-0")!!.tagIds)
        assertEquals(items.drop(1), repo.library.value.bookmarks.drop(1))
        vm.openFolder(work)
        vm.select(SelectionKey.Entry("e0"))
        vm.removeSelection()
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode } }
        assertTrue(items.first() in repo.library.value.unfiled())
        assertEquals(both.ids, repo.find("item-0")!!.tagIds)
    }

    @Test fun selectAllIncludesVisibleFoldersAndEntriesAndBackExitsSelectionBeforeNavigating() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setPage(HomePage.FOLDERS)
        vm.beginSelection()
        vm.selectAll()
        assertEquals(setOf(SelectionKey.Folder("work"), SelectionKey.Folder("docs")), vm.state.value.selection)
        vm.navigateBack()
        assertTrue(vm.state.value.folderIndex)
        assertTrue(vm.state.value.selection.isEmpty())
        vm.openFolder(docs)
        vm.setTagFilter(both)
        vm.select(SelectionKey.Entry("e0"))
        vm.selectAll()
        val mixed = setOf(SelectionKey.Entry("e0"), SelectionKey.Folder("child"), SelectionKey.Folder("other"))
        assertEquals(mixed, vm.state.value.selection)
        vm = launch(saved)
        assertEquals(mixed, vm.state.value.selection)
        assertFalse(vm.state.value.canNavigate)
        vm.setPage(HomePage.BOOKMARKS)
        vm.openFolder(work)
        vm.editBatchTags(remove = false)
        assertNull(vm.state.value.tagEditor)
        assertEquals(docs, vm.state.value.activeFolder)
        vm.navigateBack()
        assertTrue(vm.state.value.canNavigate)
        assertTrue(vm.state.value.selection.isEmpty())
        assertEquals(docs, vm.state.value.activeFolder)
        vm.navigateBack()
        assertTrue(vm.state.value.folderIndex)
    }

    @Test fun mixedMoveAndSubtreeRemovalEachRestoreEverythingWithOneUndo() = runBlocking {
        val vm = launch()
        val original = repo.library.value
        vm.openFolder(docs)
        fun selectBoth() {
            vm.select(SelectionKey.Folder("child"))
            vm.select(SelectionKey.Entry("e0"))
        }
        suspend fun undo(): Long {
            val message = withTimeout(5000) { vm.organizationMessages.first() }
            vm.undoOrganization(message.token)
            withTimeout(5000) { vm.state.first { !it.folderSaving && it.library == original } }
            return message.token
        }
        selectBoth()
        vm.moveSelection(FolderDestination.Existing("deep"))
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folderError != null } }
        assertEquals(2, vm.state.value.selection.size)
        assertEquals(original, repo.library.value)
        vm.moveSelection(FolderDestination.Existing("work"))
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode } }
        assertEquals("work", repo.library.value.folders.single { it.id == "child" }.parentId)
        assertEquals(listOf("e4", "e0"), repo.library.value.entriesIn("work").map { it.entryId })
        assertEquals(items, repo.library.value.bookmarks)
        val firstToken = undo()

        selectBoth()
        vm.removeSelection()
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode } }
        assertTrue(repo.library.value.folders.none { it.id in setOf("child", "deep") })
        assertEquals(listOf(0, 1, 3, 5).map(items::get), repo.library.value.unfiled())
        vm.undoOrganization(firstToken)
        assertFalse(vm.state.value.folderSaving)
        assertTrue(firstToken != undo())
        assertEquals(original, repo.library.value)
    }

    @Test fun duplicateCopiesEditOnceShareTagsAndReorderByOccurrenceOnlyWithinOneFolder() = runBlocking {
        val vm = launch()
        vm.openFolder(docs)
        vm.select(SelectionKey.Entry("e0"))
        vm.addSelection(FolderDestination.Existing("docs"))
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode && it.entries.size == entries.size + 1 } }
        val copyId = repo.library.value.entriesIn("docs").last().entryId
        assertTrue("e0" != copyId)
        vm.select(SelectionKey.Entry(copyId))
        vm.select(SelectionKey.Entry("e0"))
        vm.addSelection(FolderDestination.Existing("work"))
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode && it.entries.size == entries.size + 3 } }
        val workRows = repo.library.value.entriesIn("work")
        assertEquals(listOf("item-4", "item-0", "item-0"), workRows.map { it.bookmarkId })
        vm.select(SelectionKey.Entry(copyId))
        vm.editEntry(copyId)
        assertFalse(vm.state.value.selectionMode)
        assertEquals(4, vm.state.value.editor!!.placementCount)
        assertEquals(copyId, vm.state.value.editor!!.entryId)
        vm.setTitle("Shared")
        vm.setBrowser("org.mozilla.firefox")
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null && it.bookmarks.first().title == "Shared" } }
        vm.select(SelectionKey.Entry("e0"))
        vm.select(SelectionKey.Entry(copyId))
        vm.editBatchTags(remove = true)
        assertEquals(setOf("item-0"), vm.state.value.tagEditor!!.targetIds)
        vm.toggleEditorTag("work")
        vm.applyTagEditor()
        withTimeout(5000) { vm.state.first { !it.tagSaving && !it.selectionMode && it.bookmarks.first().tagIds == setOf("docs") } }
        val updated = repo.find("item-0")!!
        assertEquals("org.mozilla.firefox", updated.browserPackage)
        assertEquals("Shared", updated.title)
        assertEquals(listOf(updated, updated), vm.state.value.scope.rowsIn(repo.library.value)
            .filter { it.item.id == updated.id }.map { it.item })

        vm.setSorting(LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL))
        assertTrue(vm.beginBookmarkDrag(listOf("e0", "e2", copyId)))
        vm.moveReorder(copyId, 0)
        vm.saveReorder()
        withTimeout(5000) { vm.state.first { it.reorder == null } }
        assertEquals(listOf(copyId, "e0", "e2"), repo.library.value.entriesIn("docs").map { it.entryId })
        assertEquals(workRows, repo.library.value.entriesIn("work"))
        assertEquals(items.map { it.id }, repo.library.value.bookmarks.map { it.id })
        vm.moveBookmarkToFolder(copyId, null)
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.entries.none { row -> row.entryId == copyId } } }
        assertFalse(updated in repo.library.value.unfiled())
        vm.openFolder(work)
        assertEquals(2, vm.state.value.scope.rowsIn(repo.library.value).count { it.item == updated })
        vm.setPage(HomePage.BOOKMARKS)
        assertEquals(1, vm.state.value.scope.rowsIn(repo.library.value).count { it.item == updated })
    }

    @Test fun queuedMovesFreezeNavigationAndCannotCrossATransfer() = runBlocking {
        val vm = launch()
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.select(SelectionKey.Entry("e0"))
        app.container.mutationMutex.lock()
        try {
            vm.moveSelection(FolderDestination.Existing("work"))
            vm.cancelSelection()
            vm.selectAll()
            vm.navigateBack()
            assertTrue(vm.state.value.folderSaving)
            assertEquals(setOf(SelectionKey.Entry("e0")), vm.state.value.selection)
            assertEquals(docs, vm.state.value.activeFolder)
            val lease = app.container.transferGate.begin()!!
            app.container.transferGate.end(lease)
        } finally { app.container.mutationMutex.unlock() }
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        assertNotNull(vm.state.value.folderError)
        assertTrue(vm.state.value.selectionMode)
        assertEquals(items, repo.library.value.bookmarks)
    }

    @Test fun newDraftSavesTheCurrentFolderAndTagsAfterRecreation() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(child)
        vm.setTagFilter(both)
        vm.add()
        vm.setMode(IconSourceMode.GENERATED)
        vm.setUrl("https://example.test/")
        vm.setTitle("Example")
        vm = launch(saved)
        val editor = vm.state.value.editor!!
        assertEquals(child.id, editor.folderId)
        assertEquals(both.ids, editor.tagIds)
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        assertEquals(child.id, repo.library.value.entries.single { it.bookmarkId == editor.id }.folderId)
        assertEquals(both.ids, repo.find(editor.id)!!.tagIds)
        assertFalse(saved.contains("draft.folder"))
        vm.setPage(HomePage.BOOKMARKS)
        vm.add()
        assertNull(vm.state.value.editor!!.folderId)
    }

    @Test fun editingFolderAndTagsTogetherPreservesIconAndAnExplicitUnfiledChoice() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        val item = items.first()
        vm.edit(item)
        vm.setEditorFolder(null)
        vm.editEditorTags()
        vm.toggleEditorTag("docs")
        vm.applyTagEditor()
        vm = launch(saved)
        assertNull(vm.state.value.editor!!.folderId)
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        val result = repo.find(item.id)!!
        assertTrue(result in repo.library.value.unfiled())
        assertEquals(workTag.ids, result.tagIds)
        assertEquals(item.imageVersion, result.imageVersion)
    }

    @Test fun staleAndLegacyEditorsPreserveTheLatestMoveUnlessTheDestinationWasExplicitlyChanged() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        val item = items.first()
        vm.edit(item)
        vm.setTitle("Changed")
        store.clear()
        saved.remove<String>("draft.folder")
        saved.remove<Boolean>("draft.folderChanged")
        repo.move(emptySet(), setOf("e0"), FolderDestination.Existing("work"))
        vm = launch(saved)
        assertEquals(work.id, vm.state.value.editor!!.folderId)
        repo.move(emptySet(), setOf("e0"), FolderDestination.Existing("child"))
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        val updated = repo.find(item.id)!!
        assertEquals("Changed", updated.title)
        assertEquals(child.id, repo.library.value.entries.single { it.bookmarkId == updated.id }.folderId)
        vm.edit(updated)
        vm.setEditorFolder(work.id)
        repo.remove(setOf("work"), emptySet())
        withTimeout(5000) { vm.state.first { it.editor?.folderId == child.id } }
        vm = launch(saved)
        assertEquals(child.id, vm.state.value.editor!!.folderId)
    }

    @Test fun siblingSortingAndFolderSearchNeverReorderTheTagCatalog() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setPage(HomePage.FOLDERS)
        vm.setSorting(LibrarySortPreferences(folders = FolderSortField.MANUAL))
        vm.beginReorder(OrderTarget.FOLDERS)
        assertEquals(listOf("work", "docs"), vm.state.value.reorder!!.orderedIds)
        vm.cancelReorder()
        vm.setFolderQuery("docs / child")
        vm.beginReorder(OrderTarget.FOLDERS)
        assertEquals(listOf("child", "deep"), vm.state.value.reorder!!.orderedIds)
        vm.cancelReorder()
        vm.openFolder(docs)
        vm.beginReorder(OrderTarget.FOLDERS)
        assertEquals(listOf("child", "other"), vm.state.value.reorder!!.orderedIds)
        vm.moveReorder("other", 0)
        vm = launch(saved)
        assertEquals(docs, vm.state.value.reorder!!.folder)
        vm.saveReorder()
        withTimeout(5000) { vm.state.first { it.reorder == null } }
        assertEquals(listOf("work", "docs", "other", "deep", "child"), repo.library.value.folders.map { it.id })
        assertEquals(tags, repo.library.value.tags)
        assertEquals(items, repo.library.value.bookmarks)
    }

    @Test fun bookmarkReorderCannotResumeAfterAnItemMovesOutOfItsFolder() = runBlocking {
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.setSorting(LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL))
        vm.beginReorder(OrderTarget.BOOKMARKS)
        assertEquals(listOf("e0", "e2"), vm.state.value.reorder!!.orderedIds)
        vm.moveReorder("e2", 0)
        store.clear()
        repo.move(emptySet(), setOf("e2"), FolderDestination.Existing("work"))
        vm = launch(saved)
        assertEquals(docs, vm.state.value.activeFolder)
        assertNull(vm.state.value.reorder)
        assertEquals(items.map { it.id }, repo.library.value.bookmarks.map { it.id })
    }

    @Test fun reorderingFolderSearchResultsPreservesOtherParentsAndTheirHiddenSiblings() = runBlocking {
        val mixed = listOf(
            BookmarkFolder("a", "Match A"), BookmarkFolder("hidden", "Hidden", "parent"),
            BookmarkFolder("c", "Match C", "parent"), BookmarkFolder("b", "Match B"),
            BookmarkFolder("parent", "Parent"),
        )
        repo.replaceAll(LibrarySnapshot(emptyList(), emptyList(), mixed))
        val vm = launch()
        vm.setPage(HomePage.FOLDERS)
        vm.setSorting(LibrarySortPreferences(folders = FolderSortField.MANUAL))
        vm.setFolderQuery("Match")
        assertTrue(vm.beginFolderDrag(listOf("a", "c", "b")))
        vm.moveReorder("a", 2)
        assertEquals(listOf("b", "c", "a"), vm.state.value.reorder!!.orderedIds)
        vm.saveReorder()
        withTimeout(5000) { vm.state.first { it.reorder == null } }
        assertEquals(listOf("b", "hidden", "c", "a", "parent"), repo.library.value.folders.map { it.id })
        assertEquals(mixed.associate { it.id to it.parentId }, repo.library.value.folders.associate { it.id to it.parentId })
    }

    @Test fun thousandsOfPlacementsRestoreSelectionAndOrderWithoutParcelingTheirUuids() = runBlocking {
        val rows = List(14_000) { FolderEntry(bookmarkId = items.first().id, folderId = "work", position = it) }
        repo.replaceAll(LibrarySnapshot(items, tags, folders, rows))
        val saved = SavedStateHandle()
        fun checkSize(key: String) {
            val parcel = Parcel.obtain()
            try {
                parcel.writeBundle(checkNotNull(saved.get<Bundle>(key)))
                assertTrue("State is ${parcel.dataSize()} bytes", parcel.dataSize() < 80 * 1024)
            } finally {
                parcel.recycle()
            }
        }
        var vm = launch(saved)
        vm.openFolder(work)
        vm.beginSelection()
        vm.selectAll()
        checkSize("home.selection")
        vm = launch(saved)
        assertEquals(rows.map { SelectionKey.Entry(it.entryId) }, vm.state.value.selection.toList())
        vm.cancelSelection()
        vm.setSorting(LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL))
        vm.beginReorder(OrderTarget.BOOKMARKS)
        vm.moveReorder(rows.last().entryId, 0)
        checkSize("order.positions")
        vm = launch(saved)
        assertEquals(rows.last().entryId, vm.state.value.reorder!!.orderedIds.first())
        store.clear()
        // The same number of rows is insufficient to reuse indices after a replacement.
        val changed = rows.toMutableList().apply { this[0] = first().copy(entryId = "different") }
        repo.replaceAll(LibrarySnapshot(items, tags, folders, changed))
        assertNull(launch(saved).state.value.reorder)
    }

    private suspend fun launch(saved: SavedStateHandle = SavedStateHandle()): MainViewModel {
        store.clear()
        val vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(app, saved) as T
        })[MainViewModel::class.java]
        withTimeout(5000) { vm.state.first { !it.loading } }
        assertNull(vm.state.value.error)
        return vm
    }
}
