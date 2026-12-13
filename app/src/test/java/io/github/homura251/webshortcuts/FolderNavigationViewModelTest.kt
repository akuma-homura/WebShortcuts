package io.github.homura251.webshortcuts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.ui.HomePage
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
    private val work = TagFilter(setOf("work"))
    private val docs = TagFilter(setOf("docs"))
    private val both = TagFilter(setOf("work", "docs"))
    private val ungrouped = TagFilter(untagged = true)
    private val items = listOf(both, ungrouped, docs).mapIndexed { i, filter ->
        BookmarkItem(id = "item-$i", title = "Item $i", url = "https://item$i.test/",
            selectedIconSource = IconSourceMode.GENERATED, tagIds = filter.ids)
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        runBlocking {
            app.container.repository.replaceAll(LibrarySnapshot(items, listOf(
                BookmarkTag("work", "Work"), BookmarkTag("docs", "Docs"),
            )))
        }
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
        assertEquals(docs, vm.state.value.tagFilter)

        vm = launch(saved)
        assertTrue(vm.state.value.inFolder)
        assertEquals(docs, vm.state.value.folder)
        assertEquals("file", vm.state.value.query)
        assertEquals(SourceFilter.LOCAL, vm.state.value.sourceFilter)
        vm.setPage(HomePage.BOOKMARKS)
        assertEquals(both, vm.state.value.tagFilter)
        assertEquals("Item 0", vm.state.value.query)
        assertEquals(SourceFilter.WEB, vm.state.value.sourceFilter)
        vm = launch(saved)
        assertEquals(HomePage.BOOKMARKS, vm.state.value.page)
        vm.setPage(HomePage.FOLDERS)
        assertEquals("file", vm.state.value.query)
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

    @Test fun folderIdentitySurvivesRenameAndDeletionPrunesBothTabsWithoutDeletingBookmarks() = runBlocking {
        val vm = launch()
        vm.setTagFilter(both)
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(docs)
        vm.renameTag("docs", "Reading")
        withTimeout(5000) { vm.state.first { !it.tagSaving && it.tags.any { tag -> tag.name == "Reading" } } }
        assertEquals(docs, vm.state.value.folder)
        vm.deleteTag("docs")
        withTimeout(5000) { vm.state.first { !it.tagSaving && it.folderIndex } }
        assertEquals(items.map { it.id }, vm.state.value.bookmarks.map { it.id })
        vm.openFolder(docs)
        assertTrue(vm.state.value.folderIndex)
        vm.setPage(HomePage.BOOKMARKS)
        assertEquals(work, vm.state.value.tagFilter)
    }

    @Test fun deletedFolderCannotRestoreAnOrphanedSelectionOrBroadenTheScope() = runBlocking {
        val saved = SavedStateHandle()
        val original = launch(saved)
        original.setPage(HomePage.FOLDERS)
        original.openFolder(work)
        original.select(items.first())
        store.clear()
        app.container.repository.deleteTag("work")
        val vm = launch(saved)
        assertTrue(vm.state.value.folderIndex)
        assertFalse(vm.state.value.selectionMode)
        assertTrue(vm.state.value.selectedIds.isEmpty())
        assertNull(vm.state.value.folder)
        vm.openFolder(ungrouped)
        vm.add()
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
        val moved = items.first().copy(tagIds = work.ids)
        app.container.repository.save(moved)
        val vm = launch(saved)
        assertEquals(docs, vm.state.value.folder)
        assertEquals(setOf("item-2"), vm.state.value.selectedIds)
        assertEquals(setOf("item-2"), vm.state.value.tagEditor!!.targetIds)
    }

    @Test fun selectionEditingDragAndTransferFreezeTheVisibleFolder() = runBlocking {
        val vm = launch()
        vm.setPage(HomePage.FOLDERS)
        vm.openFolder(both)
        assertTrue(vm.state.value.folderIndex)
        vm.openFolder(docs)
        fun assertLocked() {
            assertFalse(vm.state.value.canNavigate)
            vm.setPage(HomePage.BOOKMARKS)
            vm.navigateBack()
            vm.openFolder(work)
            assertTrue(vm.state.value.inFolder)
            assertEquals(docs, vm.state.value.tagFilter)
        }
        vm.select(items.first())
        vm.selectAll()
        assertEquals(setOf("item-0", "item-2"), vm.state.value.selectedIds)
        assertLocked()
        vm.cancelSelection()
        vm.add()
        assertEquals(docs.ids, vm.state.value.editor!!.tagIds)
        assertLocked()
        vm.dismissEditor()
        vm.editTags(items.first())
        assertLocked()
        vm.dismissTagEditor()
        assertFalse(vm.beginBookmarkDrag(items.map { it.id }))
        assertTrue(vm.beginBookmarkDrag(listOf("item-0", "item-2")))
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
