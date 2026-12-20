package io.github.homura251.webshortcuts.transfer

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.MainViewModel
import io.github.homura251.webshortcuts.WebShortcutsApplication
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.FolderDestination
import java.io.File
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
class TransferViewModelTest {
    private lateinit var application: WebShortcutsApplication
    private val stores = mutableListOf<ViewModelStore>()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        application = ApplicationProvider.getApplicationContext()
        application.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        application.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    @After fun tearDown() { stores.forEach(ViewModelStore::clear); Dispatchers.resetMain() }

    @Test fun destinationRegroupingRejectsStaleActionsAndRestoresPendingNewFolder() = runBlocking {
        val saved = SavedStateHandle()
        val (first, owner) = vm(saved)
        first.open(); await(first, TransferPhase.IDLE)
        first.onImportPicked(Uri.fromFile(html())); await(first, TransferPhase.PREVIEW)
        first.setAutoGroup(false); await(first, TransferPhase.PREVIEW)
        val mutex = application.container.mutationMutex
        mutex.lock()
        val snapshot = try {
            first.setDestinationFolder(FolderDestination.New("  阅读  "))
            assertEquals(TransferPhase.GROUPING, first.state.value.phase)
            first.setDestinationFolder(FolderDestination.New("Ignored"))
            first.commitImport()
            assertEquals(TransferPhase.GROUPING, first.state.value.phase)
            assertEquals(FolderDestination.New("阅读"), first.state.value.destinationFolder)
            SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        } finally { mutex.unlock() }
        owner.clear()
        withTimeout(5000) { application.container.transferGate.busy.first { !it } }

        val (restored, _) = vm(snapshot)
        await(restored, TransferPhase.PREVIEW)
        val selected = restored.state.value
        assertFalse(selected.autoGroup)
        assertEquals(FolderDestination.New("阅读"), selected.destinationFolder)
        assertEquals(listOf("阅读"), selected.preview!!.groupNames)
        restored.setDestinationFolder(FolderDestination.New("a\nb"))
        restored.setDestinationFolder(FolderDestination.New("  "))
        restored.setDestinationFolder(FolderDestination.New("a".repeat(41)))
        assertEquals(selected, restored.state.value)
        restored.setAutoGroup(true); await(restored, TransferPhase.PREVIEW)
        assertEquals(listOf("阅读 / example.test"), restored.state.value.preview!!.groupNames)
        assertTrue(application.container.repository.library.value.tags.isEmpty())
        restored.commitImport(); await(restored, TransferPhase.RESULT)
        val library = application.container.repository.library.value
        assertEquals(listOf("阅读", "example.test"), library.folders.map { it.name })
        assertEquals(library.folders.first().id, library.folders.last().parentId)
        assertEquals(library.folders.last().id, library.entries.single().folderId)
        assertTrue(library.tags.isEmpty())
        assertTrue(library.bookmarks.single().tagIds.isEmpty())
        restored.restart(); await(restored, TransferPhase.IDLE)
        assertNull(restored.state.value.destinationFolder)
        assertNull(snapshot.get<String>("transfer.destinationFolder"))
    }

    @Test fun replacedFolderAfterProcessDeathRequiresReselectionWithoutLosingPreparedSource() = runBlocking {
        val repo = application.container.repository
        val target = repo.createFolder("Work")
        val saved = SavedStateHandle()
        val (first, owner) = vm(saved)
        first.open(); await(first, TransferPhase.IDLE)
        first.onImportPicked(Uri.fromFile(html())); await(first, TransferPhase.PREVIEW)
        first.setDestinationFolder(FolderDestination.New("  work ")); await(first, TransferPhase.PREVIEW)
        assertEquals(FolderDestination.Existing(target.id), first.state.value.destinationFolder)
        assertEquals(target.id, saved.get<String>("transfer.destinationId"))
        val snapshot = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        owner.clear()
        withTimeout(5000) { application.container.transferGate.busy.first { !it } }
        repo.remove(setOf(target.id), emptySet())
        val replacement = repo.createFolder("Work")

        val (restored, _) = vm(snapshot)
        await(restored, TransferPhase.PREVIEW)
        assertNull(restored.state.value.destinationFolder)
        val preview = restored.state.value.preview!!
        assertEquals(listOf(replacement), preview.availableFolders)
        assertTrue(preview.warnings.any { it.contains("重新选择") })
        assertEquals(listOf("example.test"), preview.groupNames)
        restored.setDestinationFolder(FolderDestination.Existing(replacement.id)); await(restored, TransferPhase.PREVIEW)
        assertEquals(replacement.id, snapshot.get<String>("transfer.destinationId"))
        restored.setDestinationFolder(null); await(restored, TransferPhase.PREVIEW)
        assertNull(snapshot.get<String>("transfer.destinationId"))
        assertTrue(restored.state.value.preview!!.warnings.isEmpty())
        assertTrue(repo.snapshot().isEmpty())
    }

    @Test fun preparedImportAndUserChoicesSurviveViewModelRecreation() = runBlocking {
        val saved = SavedStateHandle()
        val (first, owner) = vm(saved)
        assertTrue(first.open())
        await(first, TransferPhase.IDLE)
        first.onImportPicked(Uri.fromFile(html()))
        await(first, TransferPhase.PREVIEW)
        first.setMode(ImportMode.REPLACE)
        first.setAutoGroup(false)
        await(first, TransferPhase.PREVIEW)
        val snapshot = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        owner.clear()
        // A real process restart has no old coroutine/lease. Let the simulated owner finish
        // cancellation before constructing the replacement in the same application instance.
        withTimeout(5000) { application.container.transferGate.busy.first { !it } }
        val (restored, _) = vm(snapshot)
        await(restored, TransferPhase.PREVIEW)
        assertEquals(ImportMode.REPLACE, restored.state.value.mode)
        assertFalse(restored.state.value.restoreAppearance)
        assertFalse(restored.state.value.autoGroup)
        assertEquals(1, restored.state.value.preview!!.itemCount)
        assertEquals(0, restored.state.value.preview!!.tagCount)
        restored.commitImport()
        await(restored, TransferPhase.RESULT)
        assertEquals("Imported", application.container.repository.snapshot().single().title)
        assertTrue(application.container.repository.library.value.tags.isEmpty())
        assertNull(snapshot.get<String>("transfer.token"))
        assertEquals(TransferPhase.RESULT.name, snapshot.get<String>("transfer.phase"))
    }

    @Test fun defaultGroupingCanBeToggledWithoutChangingTheCollectionOrCommittingAStalePreview() = runBlocking {
        val (vm, _) = vm()
        vm.open(); await(vm, TransferPhase.IDLE)
        vm.onImportPicked(Uri.fromFile(html()))
        await(vm, TransferPhase.PREVIEW)
        assertTrue(vm.state.value.autoGroup)
        assertEquals(listOf("example.test"), vm.state.value.preview!!.groupNames)
        assertEquals(1, vm.state.value.preview!!.newFolderCount)
        assertEquals(0, vm.state.value.preview!!.newTagCount)
        assertTrue(application.container.repository.snapshot().isEmpty())

        val mutex = application.container.mutationMutex
        mutex.lock()
        try {
            vm.setAutoGroup(false)
            assertEquals(TransferPhase.GROUPING, vm.state.value.phase)
            vm.commitImport()
            assertEquals(TransferPhase.GROUPING, vm.state.value.phase)
            assertTrue(application.container.repository.snapshot().isEmpty())
        } finally { mutex.unlock() }
        await(vm, TransferPhase.PREVIEW)
        assertEquals(0, vm.state.value.preview!!.tagCount)
        assertTrue(vm.state.value.preview!!.groupNames.isEmpty())

        vm.setAutoGroup(true)
        await(vm, TransferPhase.PREVIEW)
        assertEquals(listOf("example.test"), vm.state.value.preview!!.groupNames)
        vm.commitImport(); await(vm, TransferPhase.RESULT)
        val library = application.container.repository.library.value
        assertEquals("example.test", library.folders.single().name)
        assertEquals(library.folders.single().id, library.entries.single().folderId)
        assertTrue(library.tags.isEmpty())
        assertTrue(library.bookmarks.single().tagIds.isEmpty())
    }

    @Test fun interruptedGroupingRestoresTheNewChoiceFromThePreparedSource() = runBlocking {
        val saved = SavedStateHandle()
        val (first, owner) = vm(saved)
        first.open(); await(first, TransferPhase.IDLE)
        first.onImportPicked(Uri.fromFile(html()))
        await(first, TransferPhase.PREVIEW)
        // Process death after persisting the choice but before completing the new preview.
        val snapshot = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        snapshot["transfer.autoGroup"] = false
        snapshot["transfer.phase"] = TransferPhase.GROUPING.name
        owner.clear()
        withTimeout(5000) { application.container.transferGate.busy.first { !it } }
        val (restored, _) = vm(snapshot)
        await(restored, TransferPhase.PREVIEW)
        assertFalse(restored.state.value.autoGroup)
        assertEquals(0, restored.state.value.preview!!.tagCount)
        restored.commitImport(); await(restored, TransferPhase.RESULT)
        assertTrue(application.container.repository.library.value.tags.isEmpty())
        assertTrue(application.container.repository.snapshot().single().tagIds.isEmpty())
        assertTrue(application.container.repository.library.value.entries.isEmpty())
    }

    @Test fun cancellingFilePickersMakesNoChangesAndClosingReleasesTheCollectionLease() = runBlocking {
        val (vm, _) = vm()
        vm.open(); await(vm, TransferPhase.IDLE)
        vm.importPickerLaunched()
        vm.onImportPicked(null)
        await(vm, TransferPhase.IDLE)
        vm.prepareExport(TransferFormat.BACKUP_ZIP)
        await(vm, TransferPhase.EXPORT_READY)
        vm.exportPickerLaunched()
        vm.onExportPicked(null)
        await(vm, TransferPhase.IDLE)
        assertTrue(application.container.repository.snapshot().isEmpty())
        vm.close()
        withTimeout(5000) { vm.state.first { !it.visible } }
        assertFalse(application.container.transferGate.busy.value)
        assertTrue(File(application.cacheDir, "transfers").listFiles().orEmpty().isEmpty())
    }

    @Test fun collectionEditsAreBlockedWhileTheTransferSessionOwnsTheLease() = runBlocking {
        val main = MainViewModel(application, SavedStateHandle())
        ViewModelStore().also { it.put("main", main); stores += it }
        withTimeout(5000) { main.state.first { !it.loading } }
        val (vm, _) = vm()
        vm.open(); await(vm, TransferPhase.IDLE)
        main.add("https://example.com/", "Blocked")
        assertNull(main.state.value.editor)
        vm.close()
        withTimeout(5000) { vm.state.first { !it.visible } }
        main.add()
        assertNotNull(main.state.value.editor)
        main.dismissEditor()
    }

    @Test fun expiredPreparedFilesFailWithoutPretendingAnImportSucceeded() = runBlocking {
        val saved = SavedStateHandle(mapOf("transfer.visible" to true, "transfer.phase" to TransferPhase.PREVIEW.name,
            "transfer.token" to "a1c686c2-ac87-412f-a9de-33cb4fe966db"))
        val (vm, _) = vm(saved)
        await(vm, TransferPhase.ERROR)
        assertTrue(application.container.repository.snapshot().isEmpty())
        vm.restart(); await(vm, TransferPhase.IDLE)
    }

    @Test fun queuedDeletionCannotRunAfterAnImportSessionHasAlreadyFinished() = runBlocking {
        val main = MainViewModel(application, SavedStateHandle())
        ViewModelStore().also { it.put("main", main); stores += it }
        withTimeout(5000) { main.state.first { !it.loading } }
        val item = BookmarkItem(title = "Restored entry", url = "https://example.test/")
        application.container.repository.save(item)
        val mutex = application.container.mutationMutex
        mutex.lock()
        try {
            main.delete(item)
            val owner = application.container.transferGate.begin()!!
            application.container.transferGate.end(owner)
        } finally { mutex.unlock() }
        withTimeout(5000) { main.messages.first { it.contains("删除失败") } }
        assertEquals(item, application.container.repository.find(item.id))
    }

    @Test fun systemContractsUseScopedDocumentsAndCancellationReturnsNoUri() {
        val open = TransferOpenDocument()
        val choose = open.createIntent(application, arrayOf("*/*"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, choose.action)
        assertTrue(choose.hasCategory(Intent.CATEGORY_OPENABLE))
        assertNull(open.parseResult(Activity.RESULT_CANCELED, Intent().setData(Uri.parse("content://ignored/backup"))))
        for (format in TransferFormat.entries) {
            val create = ActivityResultContracts.CreateDocument(format.mimeType)
            val intent = create.createIntent(application, "backup.${format.extension}")
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
            assertEquals(format.mimeType, intent.type)
            assertEquals("backup.${format.extension}", intent.getStringExtra(Intent.EXTRA_TITLE))
            assertNull(create.parseResult(Activity.RESULT_CANCELED, null))
        }
    }

    private fun vm(handle: SavedStateHandle = SavedStateHandle()): Pair<TransferViewModel, ViewModelStore> {
        val store = ViewModelStore().also(stores::add)
        val provider = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = TransferViewModel(application, handle) as T
        })
        return provider[TransferViewModel::class.java] to store
    }

    private suspend fun await(vm: TransferViewModel, phase: TransferPhase) {
        withTimeout(5000) { vm.state.first { it.phase == phase } }
    }

    private fun html() = File(application.cacheDir, "input.html").apply {
        writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><A HREF='https://example.test/'>Imported</A></DL>")
    }
}
