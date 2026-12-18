package io.github.homura251.webshortcuts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.BookmarkSourceType
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibraryEntries
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.ui.FolderRoute
import io.github.homura251.webshortcuts.ui.HomePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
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
class ShortcutClipboardViewModelTest {
    private lateinit var app: WebShortcutsApplication
    private val store = ViewModelStore()
    private val repo get() = app.container.repository
    private val item = BookmarkItem(id = "page", title = "项目", url = "https://example.test/",
        selectedIconSource = IconSourceMode.GENERATED, browserPackage = "test.browser", folderId = "a")
    private val second = item.copy(id = "account", browserPackage = "test.other", title = "Another")
    private val folders = listOf(BookmarkFolder("a", "文档"), BookmarkFolder("b", "参考"),
        BookmarkFolder("ab", "课程", "a"), BookmarkFolder("abc", "作业", "ab"))
    private val base = LibrarySnapshot(listOf(item, second), listOf(BookmarkTag("work", "工作")), folders)
    private val firstKey = base.entries.first().entryId

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        runBlocking { repo.replaceAll(base) }
    }

    @After fun finish() {
        store.clear()
        Dispatchers.resetMain()
    }

    private suspend fun launch(handle: SavedStateHandle = SavedStateHandle()): MainViewModel {
        store.clear()
        val vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>) = MainViewModel(app, handle) as T
        })[MainViewModel::class.java]
        withTimeout(5000) { vm.state.first { !it.loading } }
        assertNull(vm.state.value.error)
        return vm
    }

    private suspend fun MainViewModel.idle() {
        withTimeout(5000) { state.first { !it.folderSaving && !it.tagSaving && it.reorder == null &&
            it.entries == repo.library.value.entries && it.bookmarks == repo.library.value.bookmarks } }
        assertNull(state.value.folderError)
    }

    private suspend fun MainViewModel.undo() {
        val prompt = withTimeout(5000) { organizationMessages.first() }
        undoOrganization(prompt.token)
        idle()
    }

    @Test fun pasteIntoChildKeepsTheParentOpenAndDoesNotMoveTheOtherShortcut() = runBlocking {
        val vm = launch()
        vm.openFolder(FolderRoute("a"))
        vm.stageShortcuts(setOf(firstKey), cut = false)
        vm.pasteHere()
        vm.idle()
        val before = repo.librarySnapshot()
        val copy = before.entries.single { it.bookmarkId == item.id && it.entryId != firstKey }
        vm.stageShortcuts(setOf(copy.entryId), cut = true)
        vm.pasteHere(FolderRoute("missing"))
        assertNotNull(vm.state.value.clipboard)
        assertEquals(before, repo.librarySnapshot())
        vm.pasteHere(FolderRoute("ab"))
        vm.idle()
        assertEquals(FolderRoute("a"), vm.state.value.activeFolder)
        assertNull(vm.state.value.clipboard)
        val after = repo.librarySnapshot()
        assertEquals("a", after.entries.single { it.entryId == firstKey }.folderId)
        assertEquals(copy.entryId, LibraryEntries.inFolder(after, "ab").single().entryId)
        assertEquals(before.bookmarks, after.bookmarks)
        vm.undo()
        assertEquals(before, repo.librarySnapshot())
    }

    @Test fun batchCopyAndCutKeepEveryEntryIdentityAndUndoTheirOwnTransaction() = runBlocking {
        val vm = launch()
        vm.openFolder(FolderRoute("a"))
        vm.stageShortcuts(setOf(firstKey), cut = false)
        vm.pasteHere()
        vm.idle()
        val before = repo.librarySnapshot()
        val keys = before.entries.filter { it.bookmarkId == item.id }.mapTo(linkedSetOf()) { it.entryId }
        assertEquals(2, keys.size)
        assertEquals(base.bookmarks, before.bookmarks)
        keys.forEach(vm::selectRow)
        assertEquals(keys, vm.state.value.selectedIds)
        vm.editBatchTags(false)
        assertEquals(setOf(item.id), vm.state.value.tagEditor!!.targetIds)
        vm.dismissTagEditor()
        vm.stageShortcuts(keys, cut = true)
        assertFalse(vm.state.value.selectionMode)
        vm.openFolder(FolderRoute("ab"))
        vm.openFolder(FolderRoute("abc"))
        assertEquals(before, repo.librarySnapshot())
        vm.cancelClipboard()
        assertEquals(before, repo.librarySnapshot())
        vm.openFolder(FolderRoute("a"))
        vm.stageShortcuts(keys, cut = true)
        vm.openFolder(FolderRoute("abc"))
        vm.pasteHere()
        vm.idle()
        assertNull(vm.state.value.clipboard)
        assertEquals(keys, LibraryEntries.inFolder(repo.library.value, "abc").map { it.entryId }.toSet())
        assertEquals(2, vm.state.value.bookmarks.size)
        vm.undo()
        assertEquals(before, repo.librarySnapshot())
        vm.openFolder(FolderRoute("a"))
        vm.stageShortcuts(keys, cut = false)
        vm.openFolder(FolderRoute("b"))
        vm.pasteHere()
        vm.idle()
        val copies = LibraryEntries.inFolder(repo.library.value, "b")
        assertEquals(listOf(item.id, item.id), copies.map { it.bookmarkId })
        assertTrue(copies.none { it.entryId in keys })
        vm.undo()
        assertEquals(before, repo.librarySnapshot())
    }

    @Test fun editorMovesOnlyTheChosenCopyAndRetainsTheOtherCopyAcrossProcessRestoration() = runBlocking {
        repo.copyEntriesWithUndo(setOf(firstKey), "b")
        val fromB = LibraryEntries.inFolder(repo.library.value, "b").single()
        val saved = SavedStateHandle()
        var vm = launch(saved)
        vm.openFolder(FolderRoute("b"))
        vm.editEntry(item, fromB.entryId)
        vm.setTitle("共享名称")
        vm.toggleBookmarkEditorTag("work")
        vm.setEditorFolder("abc")
        vm = launch(saved)
        assertEquals(fromB.entryId, vm.state.value.editor!!.entryId)
        vm.save()
        withTimeout(5000) { vm.state.first { it.editor == null } }
        val library = repo.librarySnapshot()
        assertEquals("abc", library.entries.single { it.entryId == fromB.entryId }.folderId)
        assertEquals("a", library.entries.single { it.entryId == firstKey }.folderId)
        for (id in listOf("a", "abc")) {
            val result = LibraryOrdering.rows(library, "共享", TagFilter(setOf("work")), LibrarySortPreferences(),
                folderView = true, folderId = id).single()
            assertEquals("共享名称", result.bookmark.title)
            assertEquals(item.browserPackage, result.bookmark.browserPackage)
        }
        assertEquals(second, repo.find(second.id))
        vm.openFolder(FolderRoute("abc"))
        vm.removeShortcuts(setOf(fromB.entryId))
        vm.idle()
        assertNotNull(repo.find(item.id))
        assertEquals(1, repo.library.value.entries.count { it.bookmarkId == item.id })
        vm.undo()
        assertEquals(library, repo.librarySnapshot())
    }

    @Test fun staleCutNeverPartiallyMovesTheSurvivingRowsAndCanBeCancelled() = runBlocking {
        val vm = launch()
        vm.openFolder(FolderRoute("a"))
        vm.stageShortcuts(base.entries.mapTo(linkedSetOf()) { it.entryId }, true)
        vm.openFolder(FolderRoute("b"))
        repo.removeEntriesWithUndo(setOf(firstKey))
        val snapshot = repo.librarySnapshot()
        vm.pasteHere()
        withTimeout(5000) { vm.state.first { !it.folderSaving && it.folderError != null } }
        assertNotNull(vm.state.value.clipboard)
        assertEquals(snapshot, repo.librarySnapshot())
        vm.cancelClipboard()
        vm.setPage(HomePage.BOOKMARKS)
        vm.stageShortcuts(setOf(item.id), false)
        vm.openFolder(FolderRoute("b"))
        vm.pasteHere()
        vm.idle()
        assertEquals(item.id, LibraryEntries.inFolder(repo.library.value, "b").single().bookmarkId)
        assertEquals(2, repo.library.value.bookmarks.size)
    }

    @Test fun folderCutBlocksDescendantsAndRestoresTheWholeTree() = runBlocking {
        val vm = launch()
        vm.setPage(HomePage.FOLDERS)
        vm.cutFolder("a")
        vm.openFolder(FolderRoute("abc"))
        assertFalse(vm.state.value.clipboard!!.allowedIn(vm.state.value))
        vm.pasteHere()
        assertEquals(base, repo.librarySnapshot())
        vm.openFolder(FolderRoute("b"))
        vm.pasteHere()
        vm.idle()
        assertEquals("b", repo.library.value.folders.first { it.id == "a" }.parentId)
        assertEquals("ab", repo.library.value.folders.first { it.id == "abc" }.parentId)
        vm.undo()
        assertEquals(base, repo.librarySnapshot())
    }

    @Test fun directoryOrderSurvivesAutomaticSortAndNewViewModelWithoutReorderingTheDrawer() = runBlocking {
        var vm = launch()
        vm.openFolder(FolderRoute("a"))
        val keys = base.entries.map { it.entryId }
        assertTrue(vm.beginBookmarkDrag(keys))
        vm.moveReorder(keys.first(), 1)
        vm.saveReorder()
        vm.idle()
        vm.setSorting(LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE))
        vm = launch()
        vm.setSorting(LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL))
        val persisted = repo.librarySnapshot()
        assertEquals(keys.reversed(), LibraryEntries.inFolder(persisted, "a").map { it.entryId })
        assertEquals(base.bookmarks, persisted.bookmarks)
        vm.openFolder(FolderRoute("a"))
        vm.selectRow(keys.first())
        vm.editBatchTags(false)
        vm.toggleEditorTag("work")
        vm.applyTagEditor()
        vm.idle()
        assertEquals(setOf("work"), repo.find(item.id)!!.tagIds)
    }

    @Test fun localIndependentCopyHasItsOwnArchiveAndCanBeUndoneWithoutLosingOriginal() = runBlocking {
        val pages = app.container.localPageStore
        val data = "<html><body>Independent copy</body></html>".toByteArray()
        val file = pages.restoreBytes("test.html", data)
        val local = item.copy(url = "", browserPackage = null, sourceType = BookmarkSourceType.HTML,
            localFileName = file, localDisplayName = "first.html")
        repo.replaceAll(LibrarySnapshot(listOf(local), folders = folders))
        val vm = launch()
        vm.openFolder(FolderRoute("a"))
        vm.duplicateBookmark(local.id)
        vm.idle()
        val duplicate = repo.library.value.bookmarks.single { it.id != local.id }
        assertNotEquals(file, duplicate.localFileName)
        val copy = requireNotNull(duplicate.localFileName)
        assertArrayEquals(data, pages.resolve(copy)!!.readBytes())
        vm.undo()
        assertEquals(listOf(local), repo.library.value.bookmarks)
        assertArrayEquals(data, pages.resolve(file)!!.readBytes())
        assertNull(pages.resolve(copy))
    }
}
