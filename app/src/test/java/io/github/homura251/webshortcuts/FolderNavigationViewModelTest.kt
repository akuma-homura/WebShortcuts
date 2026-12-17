package io.github.homura251.webshortcuts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.FolderSortField
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.ui.FolderRoute
import io.github.homura251.webshortcuts.ui.HomePage
import io.github.homura251.webshortcuts.ui.OrderTarget
import io.github.homura251.webshortcuts.ui.SourceFilter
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
    private fun entry(id: String) = repo.library.value.entries.single { it.bookmarkId == id }.entryId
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
    private val items = listOf(
        docs to both.ids, unfiled to workTag.ids, docs to emptySet(),
        child to setOf("docs"), work to setOf("docs"), unfiled to both.ids,
    ).mapIndexed { i, (folder, tagIds) ->
        BookmarkItem(id = "item-$i", title = "Item $i", url = "https://item$i.test/",
            selectedIconSource = IconSourceMode.GENERATED, tagIds = tagIds, folderId = folder.id)
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        app.container.sortPreferences.update(LibrarySortPreferences())
        runBlocking { repo.replaceAll(LibrarySnapshot(items, tags, folders)) }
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
        assertEquals(work.id, changed.folderId)
        assertEquals(setOf("work"), changed.tagIds)
        assertEquals(item.imageVersion, changed.imageVersion)
        assertEquals(item.url, changed.url)
        assertEquals(items.size, repo.library.value.bookmarks.size)
    }

    @Test fun aDirectMoveCanBeUndoneWithoutChangingTagsOrIdentity() = runBlocking {
        val vm = launch()
        val item = items.first()
        vm.moveBookmarkToFolder(item.id, work.id)
        val message = withTimeout(5000) { vm.organizationMessages.first() }
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        assertEquals(work.id, repo.find(item.id)!!.folderId)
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
        assertEquals(library.folders.single().id, committed.folderId)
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
        repo.deleteFolder("work")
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
        assertEquals(latest.copy(folderId = created.id, updatedAt = committed.updatedAt), committed)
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
        assertEquals(work.id, repo.find(item.id)!!.folderId)
    }

    @Test fun creatingAFolderFromADropMovesTheOriginalAndUndoRemovesOnlyTheUnusedFolder() = runBlocking {
        val vm = launch()
        val item = items.first()
        vm.createFolderWithBookmark("Reading", work.id, item.id)
        val message = withTimeout(5000) { vm.organizationMessages.first() }
        withTimeout(5000) { vm.state.first { !it.folderSaving } }
        val created = repo.library.value.folders.first { it.name == "Reading" }
        assertEquals(work.id, created.parentId)
        assertEquals(created.id, repo.find(item.id)!!.folderId)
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
        vm.deleteFolder("docs")
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folderIndex } }
        assertEquals(items.map { it.id }, vm.state.value.bookmarks.map { it.id })
        assertEquals(items.map { it.tagIds }, vm.state.value.bookmarks.map { it.tagIds })
        assertEquals(tags, vm.state.value.tags)
        assertEquals(listOf(folders.first()), vm.state.value.folders)
        assertNull(repo.find("item-3")!!.folderId)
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
        assertEquals(items.map { it.folderId }, vm.state.value.bookmarks.map { it.folderId })
        vm.setPage(HomePage.BOOKMARKS)
        assertEquals(workTag, vm.state.value.tagFilter)
    }

    @Test fun deletedFolderCannotRestoreAnOrphanedSelectionOrBroadenTheScope() = runBlocking {
        val saved = SavedStateHandle()
        val original = launch(saved)
        original.setPage(HomePage.FOLDERS)
        original.openFolder(docs)
        original.select(items.first())
        store.clear()
        repo.deleteFolder("docs")
        val vm = launch(saved)
        assertTrue(vm.state.value.folderIndex)
        assertFalse(vm.state.value.selectionMode)
        assertTrue(vm.state.value.selectedIds.isEmpty())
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
        original.select(items.first())
        original.selectAll()
        original.editBatchTags(remove = true)
        store.clear()
        repo.moveBookmarks(setOf(items.first().id), work.id)
        val vm = launch(saved)
        assertEquals(docs, vm.state.value.folder)
        assertEquals(setOf(entry("item-2")), vm.state.value.selectedIds)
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
            vm.navigateBack()
            vm.openFolder(work)
            assertTrue(vm.state.value.inFolder)
            assertEquals(docs, vm.state.value.activeFolder)
        }
        vm.select(items.first())
        vm.selectAll()
        assertEquals(setOf(entry("item-0"), entry("item-2")), vm.state.value.selectedIds)
        assertLocked()
        vm.cancelSelection()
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
        assertFalse(vm.beginBookmarkDrag(listOf("item-0", "item-2")))
        assertTrue(vm.beginBookmarkDrag(listOf(entry("item-0"), entry("item-2"))))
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
        vm.select(items[2]) // Untagged but filed.
        assertFalse(vm.state.value.selectionMode)
        vm.select(items[1])
        vm.selectAll()
        assertEquals(setOf(entry("item-1"), entry("item-5")), vm.state.value.selectedIds)
        vm.cancelSelection()
        vm.setTagFilter(both)
        vm.select(items[5])
        vm.selectAll()
        assertEquals(setOf(entry("item-5")), vm.state.value.selectedIds)
        vm.cancelSelection()
        vm.setPage(HomePage.BOOKMARKS)
        vm.setTagFilter(TagFilter(untagged = true))
        vm.select(items[2])
        vm.selectAll()
        assertEquals(setOf("item-2"), vm.state.value.selectedIds)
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
        vm.select(items.first())
        vm.selectAll()
        vm.moveSelectedBookmarks("gone")
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folderError != null } }
        assertTrue(vm.state.value.selectionMode)
        assertEquals(setOf(entry("item-0")), vm.state.value.selectedIds)
        assertEquals(items, repo.library.value.bookmarks)
        vm.moveSelectedBookmarks(work.id)
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode } }
        assertNull(vm.state.value.folderError)
        assertTrue(vm.state.value.selectedIds.isEmpty())
        assertEquals(docs, vm.state.value.activeFolder)
        assertEquals(both, vm.state.value.tagFilter)
        assertEquals(work.id, repo.find("item-0")!!.folderId)
        assertEquals(both.ids, repo.find("item-0")!!.tagIds)
        assertEquals(items.drop(1), repo.library.value.bookmarks.drop(1))
        vm.setPage(HomePage.BOOKMARKS)
        vm.select(items.first())
        vm.moveSelectedBookmarks(null)
        withTimeout(5000) { vm.state.first { !it.folderSaving && !it.selectionMode } }
        assertNull(repo.find("item-0")!!.folderId)
        assertEquals(both.ids, repo.find("item-0")!!.tagIds)
    }

    @Test fun queuedMovesFreezeNavigationAndCannotCrossATransfer() = runBlocking {
        val vm = launch()
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.select(items.first())
        app.container.mutationMutex.lock()
        try {
            vm.moveSelectedBookmarks(work.id)
            vm.cancelSelection()
            vm.selectAll()
            vm.navigateBack()
            assertTrue(vm.state.value.folderSaving)
            assertEquals(setOf(entry("item-0")), vm.state.value.selectedIds)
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
        assertEquals(child.id, repo.find(editor.id)!!.folderId)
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
        assertNull(result.folderId)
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
        repo.moveBookmarks(setOf(item.id), work.id)
        vm = launch(saved)
        assertEquals(work.id, vm.state.value.editor!!.folderId)
        repo.moveBookmarks(setOf(item.id), child.id)
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        val updated = repo.find(item.id)!!
        assertEquals("Changed", updated.title)
        assertEquals(child.id, updated.folderId)
        vm.edit(updated)
        vm.setEditorFolder(work.id)
        repo.deleteFolder("work")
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
        assertEquals(listOf(entry("item-0"), entry("item-2")), vm.state.value.reorder!!.orderedIds)
        vm.moveReorder(entry("item-2"), 0)
        store.clear()
        repo.moveBookmarks(setOf("item-2"), work.id)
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
