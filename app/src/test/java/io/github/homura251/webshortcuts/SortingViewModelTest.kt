package io.github.homura251.webshortcuts

import androidx.lifecycle.*
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.*
import io.github.homura251.webshortcuts.ui.OrderTarget
import io.github.homura251.webshortcuts.ui.SourceFilter
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = WebShortcutsApplication::class)
class SortingViewModelTest {
    private lateinit var application: WebShortcutsApplication
    private val stores = mutableListOf<ViewModelStore>()
    private val repo get() = application.container.repository
    private val tags = listOf(BookmarkTag("work", "Work"), BookmarkTag("docs", "Docs"), BookmarkTag("extra", "Extra"))
    private val items = (0..4).map { BookmarkItem(id = "site-$it", title = "Site $it", url = "https://site$it.test/",
        selectedIconSource = IconSourceMode.GENERATED, tagIds = if (it % 2 == 0) setOf("work", "docs") else emptySet(),
        updatedAt = 10, imageVersion = 2) }
    private val manual = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL, tags = TagSortField.MANUAL)

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        application = ApplicationProvider.getApplicationContext()
        application.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        application.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        application.container.sortPreferences.update(LibrarySortPreferences())
    }
    @After fun teardown() { stores.forEach(ViewModelStore::clear); Dispatchers.resetMain() }

    @Test fun anUnsetDrawerStartsAtAZAndPreservesExistingTimeAndManualChoices() {
        application.getSharedPreferences("sorting", android.content.Context.MODE_PRIVATE).edit().clear().apply()
        val settings = SortPreferences(application)
        assertEquals(BookmarkSortField.TITLE, settings.state.value.bookmarks)
        assertEquals(SortDirection.ASCENDING, settings.state.value.bookmarkDirection)
        for (field in listOf(BookmarkSortField.CREATED_AT, BookmarkSortField.UPDATED_AT, BookmarkSortField.MANUAL)) {
            val choice = LibrarySortPreferences(bookmarks = field, bookmarkDirection = SortDirection.DESCENDING)
            settings.update(choice)
            assertEquals(choice, SortPreferences(application).state.value)
        }
    }

    @Test fun automaticSortCannotBeOrganizedAndManualModeBlocksCompetingActions() = runBlocking {
        seed()
        val vm = vm()
        vm.beginReorder(OrderTarget.BOOKMARKS)
        assertNull(vm.state.value.reorder)
        vm.setSorting(manual)
        vm.beginReorder(OrderTarget.BOOKMARKS)
        assertNotNull(vm.state.value.reorder)
        vm.setQuery("blocked"); vm.setTagFilter(TagFilter(untagged = true))
        vm.setSorting(LibrarySortPreferences()); vm.add(); vm.select(items[0]); vm.createTag("Blocked"); vm.refreshAll()
        assertEquals("", vm.state.value.query)
        assertEquals(TagFilter(), vm.state.value.tagFilter)
        assertEquals(manual, vm.state.value.sorting)
        assertNull(vm.state.value.editor)
        assertFalse(vm.state.value.selectionMode)
        assertFalse(vm.state.value.refreshing)
        assertEquals(tags, repo.library.value.tags)
        vm.cancelReorder()
        assertNull(vm.state.value.reorder)
    }

    @Test fun filteredReorderPreservesHiddenSlotsAndConcurrentImageMetadata() = runBlocking {
        seed()
        val vm = vm()
        vm.setSorting(manual)
        vm.setQuery("Site"); vm.setTagFilter(TagFilter(setOf("work", "docs")))
        vm.beginReorder(OrderTarget.BOOKMARKS)
        assertEquals(listOf("site-0", "site-2", "site-4"), vm.state.value.reorder!!.orderedIds)
        vm.moveReorder("site-4", 0)
        val latest = items[2].copy(updatedAt = 99, imageVersion = 3)
        repo.save(latest)
        vm.saveReorder()
        await { vm.state.value.reorder == null }
        assertEquals(listOf(items[4], items[1], items[0], items[3], latest), repo.library.value.bookmarks)
        assertEquals("Site", vm.state.value.query)
        assertEquals(setOf("work", "docs"), vm.state.value.tagFilter.ids)
    }

    @Test fun cancellationLeavesDiskUntouchedAndNewItemsKeepTheirExistingInsertionPolicy() = runBlocking {
        seed()
        val vm = vm()
        vm.setSorting(manual); vm.beginReorder(OrderTarget.TAGS)
        vm.moveReorder("extra", 0); vm.cancelReorder()
        assertEquals(tags, repo.library.value.tags)
        repo.save(items[0].copy(id = "new", title = "New"))
        repo.createTag("New tag")
        assertEquals("new", repo.library.value.bookmarks.first().id)
        assertEquals("New tag", repo.library.value.tags.last().name)
    }

    @Test fun processRecreationRestoresOnlyValidDraftIds() = runBlocking {
        seed()
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.setSorting(manual); first.beginReorder(OrderTarget.TAGS, "o")
        first.moveReorder("docs", 0)
        val expected = first.state.value.reorder!!.orderedIds
        stores.last().clear()
        val restored = vm(saved)
        assertEquals(expected, restored.state.value.reorder!!.orderedIds)
        restored.saveReorder()
        await { restored.state.value.reorder == null }
        assertEquals(listOf(tags[1], tags[0], tags[2]), repo.library.value.tags)
    }

    @Test fun structuralChangesAndTransfersInvalidateDrafts() = runBlocking {
        seed()
        val vm = vm()
        vm.setSorting(manual); vm.beginReorder(OrderTarget.BOOKMARKS)
        repo.delete(items[0].id)
        await { vm.state.value.reorder == null }
        vm.beginReorder(OrderTarget.BOOKMARKS)
        val lease = application.container.transferGate.begin()!!
        await { vm.state.value.reorder == null }
        application.container.transferGate.end(lease)
        assertEquals(items.drop(1), repo.library.value.bookmarks)
    }

    @Test fun failedCommitKeepsDraftForRetryAndSavingCannotBeCancelledOrDoubleSubmitted() = runBlocking {
        seed()
        val vm = vm()
        vm.setSorting(manual); vm.beginReorder(OrderTarget.BOOKMARKS); vm.moveReorder("site-4", 0)
        val blocker = File(application.filesDir, "bookmarks.json.new").apply { mkdirs() }
        try {
            vm.saveReorder()
            await { vm.state.value.reorder?.error != null }
            assertEquals(items, repo.library.value.bookmarks)
            assertEquals("site-4", vm.state.value.reorder!!.orderedIds.first())
        } finally { blocker.deleteRecursively() }
        application.container.mutationMutex.lock()
        vm.saveReorder(); vm.saveReorder(); vm.cancelReorder()
        assertTrue(vm.state.value.reorder!!.saving)
        application.container.mutationMutex.unlock()
        await { vm.state.value.reorder == null }
        assertEquals(listOf(items[4]) + items.take(4), repo.library.value.bookmarks)
    }

    @Test fun selectionLocksSortingAndQueuedSaveCannotCrossATransfer() = runBlocking {
        seed()
        val vm = vm()
        vm.select(items[0]); vm.setSorting(manual)
        assertEquals(LibrarySortPreferences(), vm.state.value.sorting)
        vm.cancelSelection(); vm.setSorting(manual); vm.beginReorder(OrderTarget.BOOKMARKS); vm.moveReorder("site-4", 0)
        application.container.mutationMutex.lock()
        try {
            vm.saveReorder()
            val lease = application.container.transferGate.begin()!!
            application.container.transferGate.end(lease)
        } finally { application.container.mutationMutex.unlock() }
        await { vm.state.value.reorder == null }
        assertEquals(items, repo.library.value.bookmarks)
    }

    @Test fun homeDragStartsFromDisplayedOrderAndPersistsManualSortingOnlyAfterDrop() = runBlocking {
        seed()
        val vm = vm()
        val automatic = LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE,
            bookmarkDirection = SortDirection.DESCENDING, tags = TagSortField.COUNT, tagDirection = SortDirection.DESCENDING)
        vm.setSorting(automatic)
        val visible = LibraryOrdering.bookmarks(repo.library.value, "", TagFilter(), automatic).map { it.id }
        assertEquals(items.asReversed().map { it.id }, visible)
        assertTrue(vm.beginBookmarkDrag(visible))
        assertTrue(vm.state.value.reorder!!.inline)
        assertEquals(visible, vm.state.value.reorder!!.initialOrder)
        assertEquals(visible, vm.state.value.reorder!!.orderedIds)
        assertEquals(automatic, vm.state.value.sorting)
        vm.moveReorder("site-4", 1)
        val expected = listOf(items[3], items[4], items[2], items[1], items[0])
        assertEquals(items, repo.library.value.bookmarks)
        vm.saveReorder()
        await { vm.state.value.reorder == null }
        assertEquals(expected, repo.library.value.bookmarks)
        val manualAfterDrop = automatic.copy(bookmarks = BookmarkSortField.MANUAL)
        assertEquals(manualAfterDrop, vm.state.value.sorting)
        assertEquals(manualAfterDrop, SortPreferences(application).state.value)
        val reopened = BookmarkRepository(application)
        reopened.load()
        assertEquals(expected, reopened.library.value.bookmarks)
        assertEquals("手动顺序已保存", withTimeout(1000) { vm.messages.first() })
    }

    @Test fun cancelledAndUnchangedHomeDragsKeepDiskAndAutomaticPreferenceUntouched() = runBlocking {
        seed()
        val vm = vm()
        val automatic = LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE, bookmarkDirection = SortDirection.DESCENDING)
        vm.setSorting(automatic)
        val visible = items.asReversed().map { it.id }
        val before = File(application.filesDir, "bookmarks.json").readText()
        assertTrue(vm.beginBookmarkDrag(visible))
        vm.moveReorder("site-4", 1)
        vm.cancelReorder()
        assertNull(vm.state.value.reorder)
        assertEquals(automatic, vm.state.value.sorting)

        // An unchanged drop must finish immediately even if the persistence mutex is occupied.
        repeat(2) { attempt ->
            assertTrue(vm.beginBookmarkDrag(visible))
            if (attempt == 1) {
                vm.moveReorder("site-4", 1)
                vm.moveReorder("site-4", 0)
            }
            application.container.mutationMutex.lock()
            try {
                vm.saveReorder()
                assertNull(vm.state.value.reorder)
            } finally { application.container.mutationMutex.unlock() }
        }
        assertEquals(items, repo.library.value.bookmarks)
        assertEquals(before, File(application.filesDir, "bookmarks.json").readText())
        assertEquals(automatic, SortPreferences(application).state.value)
    }

    @Test fun filteredHomeDragKeepsHiddenSlotsAndLatestMetadataIncludingSourceFiltering() = runBlocking {
        val file = application.container.localPageStore.restoreBytes("hidden.html", "<html>Hidden</html>".toByteArray())
        val local = items[2].copy(url = "", sourceType = BookmarkSourceType.HTML,
            localFileName = file, localDisplayName = "hidden.html")
        repo.replaceAll(LibrarySnapshot(items.map { if (it.id == local.id) local else it }, tags))
        val vm = vm()
        vm.setSorting(LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE, bookmarkDirection = SortDirection.ASCENDING))
        vm.setQuery("Site")
        vm.setTagFilter(TagFilter(setOf("work", "docs")))
        vm.setSourceFilter(SourceFilter.WEB)
        assertFalse(vm.beginBookmarkDrag(listOf("site-0", "site-2", "site-4")))
        assertTrue(vm.beginBookmarkDrag(listOf("site-0", "site-4")))
        vm.moveReorder("site-4", 0)
        val latest = items[0].copy(updatedAt = 99, imageVersion = 3)
        repo.save(latest)
        vm.saveReorder()
        await { vm.state.value.reorder == null }
        assertEquals(listOf(items[4], items[1], local, items[3], latest), repo.library.value.bookmarks)
        assertEquals("Site", vm.state.value.query)
        assertEquals(setOf("work", "docs"), vm.state.value.tagFilter.ids)
        assertEquals(SourceFilter.WEB, vm.state.value.sourceFilter)
    }

    @Test fun homeDragValidatesVisibleIdsAndLocksCompetingActions() = runBlocking {
        seed()
        val vm = vm()
        val ids = items.map { it.id }
        assertFalse(vm.beginBookmarkDrag(emptyList()))
        assertFalse(vm.beginBookmarkDrag(ids.take(1)))
        assertFalse(vm.beginBookmarkDrag(ids.dropLast(1)))
        assertFalse(vm.beginBookmarkDrag(ids + ids.first()))
        assertFalse(vm.beginBookmarkDrag(ids.dropLast(1) + "missing"))
        assertNull(vm.state.value.reorder)
        vm.select(items[0])
        assertFalse(vm.beginBookmarkDrag(ids))
        vm.cancelSelection()
        vm.add()
        assertFalse(vm.beginBookmarkDrag(ids))
        vm.dismissEditor()
        val lease = application.container.transferGate.begin()!!
        assertFalse(vm.beginBookmarkDrag(ids))
        application.container.transferGate.end(lease)

        assertTrue(vm.beginBookmarkDrag(ids))
        assertFalse(vm.beginBookmarkDrag(ids.asReversed()))
        vm.setQuery("blocked")
        vm.setTagFilter(TagFilter(untagged = true))
        vm.setSourceFilter(SourceFilter.LOCAL)
        vm.setSorting(manual)
        vm.add()
        vm.select(items[0])
        assertEquals(ids, vm.state.value.reorder!!.orderedIds)
        assertEquals("", vm.state.value.query)
        assertEquals(TagFilter(), vm.state.value.tagFilter)
        assertEquals(SourceFilter.ALL, vm.state.value.sourceFilter)
        assertEquals(LibrarySortPreferences(), vm.state.value.sorting)
        assertNull(vm.state.value.editor)
        assertFalse(vm.state.value.selectionMode)
        vm.cancelReorder()
    }

    @Test fun homeDragStructuralConflictAndTransferNeverSwitchSortingOrOverwriteChanges() = runBlocking {
        seed()
        val vm = vm()
        assertTrue(vm.beginBookmarkDrag(items.map { it.id }))
        vm.moveReorder("site-4", 0)
        repo.delete("site-0")
        await { vm.state.value.reorder == null }
        val remaining = items.drop(1)
        assertEquals(remaining, repo.library.value.bookmarks)
        assertEquals(LibrarySortPreferences(), vm.state.value.sorting)

        assertTrue(vm.beginBookmarkDrag(remaining.map { it.id }))
        vm.moveReorder("site-4", 0)
        application.container.mutationMutex.lock()
        try {
            vm.saveReorder()
            vm.saveReorder()
            vm.cancelReorder()
            assertTrue(vm.state.value.reorder!!.saving)
            val lease = application.container.transferGate.begin()!!
            application.container.transferGate.end(lease)
        } finally { application.container.mutationMutex.unlock() }
        await { vm.state.value.reorder == null }
        assertEquals(remaining, repo.library.value.bookmarks)
        assertEquals(LibrarySortPreferences(), SortPreferences(application).state.value)
    }

    @Test fun failedHomeDropRestoresTheCollectionAndAllowsAnotherGesture() = runBlocking {
        seed()
        val vm = vm()
        assertTrue(vm.beginBookmarkDrag(items.map { it.id }))
        vm.moveReorder("site-4", 0)
        val blocker = File(application.filesDir, "bookmarks.json.new").apply { mkdirs() }
        try {
            vm.saveReorder()
            await { vm.state.value.reorder == null }
            assertEquals(items, repo.library.value.bookmarks)
            assertEquals(LibrarySortPreferences(), SortPreferences(application).state.value)
            assertTrue(withTimeout(1000) { vm.messages.first() }.contains("已恢复原顺序"))
        } finally { blocker.deleteRecursively() }
        val reopened = BookmarkRepository(application)
        reopened.load()
        assertEquals(items, reopened.library.value.bookmarks)
        assertTrue(vm.beginBookmarkDrag(items.map { it.id }))
        vm.cancelReorder()
    }

    @Test fun interruptedHomeGestureIsNotRestoredAsAnOrganizer() = runBlocking {
        seed()
        val saved = SavedStateHandle()
        val first = vm(saved)
        assertTrue(first.beginBookmarkDrag(items.map { it.id }))
        first.moveReorder("site-4", 0)
        assertFalse(saved.keys().any { it.startsWith("order.") })
        stores.last().clear()
        val restored = vm(saved)
        assertNull(restored.state.value.reorder)
        assertEquals(items, restored.state.value.bookmarks)
        assertEquals(LibrarySortPreferences(), restored.state.value.sorting)
    }

    private suspend fun seed() = repo.replaceAll(LibrarySnapshot(items, tags))
    private suspend fun vm(saved: SavedStateHandle = SavedStateHandle()): MainViewModel {
        val store = ViewModelStore().also(stores::add)
        val vm = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(application, saved) as T
        })[MainViewModel::class.java]
        withTimeout(5000) { vm.state.first { !it.loading } }
        return vm
    }
    private suspend fun await(predicate: () -> Boolean) {
        withTimeout(5000) { while (!predicate()) yield() }
    }
}
