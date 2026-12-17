package io.github.homura251.webshortcuts.transfer

import android.app.Application
import android.content.Context
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.AppContainer
import io.github.homura251.webshortcuts.data.BookmarkEntry
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkRepository
import io.github.homura251.webshortcuts.data.BookmarkSourceType
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.icons.CropRect
import io.github.homura251.webshortcuts.local.LocalPageStore
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences
import io.github.homura251.webshortcuts.ui.theme.LayoutMode
import io.github.homura251.webshortcuts.ui.theme.ThemeMode
import io.github.homura251.webshortcuts.ui.theme.ThemePalette
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowShortcutManager
import org.robolectric.util.ReflectionHelpers
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransferManagerTest {
    private lateinit var context: Context
    private lateinit var container: AppContainer
    private val manager get() = container.transferManager

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit()
        container = AppContainer(context)
    }

    @Test fun maximumRevisionBackupRestoresWithFreshAssets() = runBlocking {
        val original = seed().copy(imageVersion = Int.MAX_VALUE)
        container.repository.save(original)
        val file = backup()
        val token = token()
        manager.prepareImport(Uri.fromFile(file), token) {}
        manager.commitImport(token, ImportMode.REPLACE, false) {}
        val restored = container.repository.find(original.id)!!
        assertEquals(1, restored.imageVersion)
        assertNotEquals(original.customImagePath, restored.customImagePath)
        assertEquals(Color.BLUE, container.iconStore.read(restored.customImagePath)!!.getPixel(0, 0))
    }

    @Test fun zipRoundTripPreservesBothModesOriginalCropSourceTimesAndRawPixels() = runBlocking {
        val custom = seed()
        val generated = BookmarkItem(title = "字母", url = "https://letters.test/", selectedIconSource = IconSourceMode.GENERATED)
        val automatic = BookmarkItem(title = "自动", url = "https://auto.test/")
        container.repository.replaceAll(listOf(custom, generated, automatic))
        val originalBytes = container.iconStore.exportBytes(custom.customOriginalPath!!)!!
        val customBytes = container.iconStore.exportBytes(custom.customImagePath!!)!!
        val autoBytes = container.iconStore.exportBytes(custom.autoImagePath!!)!!
        val appearance = AppearancePreferences(ThemeMode.DARK, false, ThemePalette.OCEAN, LayoutMode.GRID)
        container.themePreferences.update(appearance)
        val backup = backup()
        container.repository.replaceAll(emptyList())
        container.iconStore.cleanup(emptyList())
        container.themePreferences.update(AppearancePreferences())
        val token = token()
        val preview = manager.prepareImport(Uri.fromFile(backup), token) {}
        assertEquals(3, preview.itemCount)
        assertTrue(preview.hasAppearance)
        val result = manager.commitImport(token, ImportMode.REPLACE, true) {}
        assertEquals(3, result.imported)
        val restored = container.repository.snapshot()
        assertEquals(listOf(custom.id, generated.id, automatic.id), restored.map { it.id })
        val actual = restored.first()
        assertEquals(custom.selectedIconSource, actual.selectedIconSource)
        assertEquals(custom.customCrop, actual.customCrop)
        assertEquals(custom.sourceUrl, actual.sourceUrl)
        assertEquals(custom.lastFetchedAt, actual.lastFetchedAt)
        assertEquals(custom.createdAt, actual.createdAt)
        assertEquals(custom.updatedAt, actual.updatedAt)
        assertNotEquals(custom.customImagePath, actual.customImagePath)
        assertArrayEquals(originalBytes, container.iconStore.exportBytes(actual.customOriginalPath!!)!!)
        assertArrayEquals(customBytes, container.iconStore.exportBytes(actual.customImagePath!!)!!)
        assertArrayEquals(autoBytes, container.iconStore.exportBytes(actual.autoImagePath!!)!!)
        assertEquals(appearance, container.themePreferences.state.value)
    }

    @Test fun zipMergeKeepsLocalVersionsAndDistinctCustomizationsAndIsIdempotent() = runBlocking {
        val first = seed()
        val variant = first.copy(id = UUID.randomUUID().toString(), title = "同址另一套图标")
        container.repository.replaceAll(listOf(first, variant))
        val backup = backup()
        val local = first.copy(title = "保留本机名称", imageVersion = 9)
        val localOnly = BookmarkItem(title = "Local", url = "https://local.test/")
        container.repository.replaceAll(listOf(local, localOnly))
        repeat(2) { iteration ->
            val token = token()
            val preview = manager.prepareImport(Uri.fromFile(backup), token) {}
            assertEquals(if (iteration == 0) 1 else 0, preview.newCount)
            val result = manager.commitImport(token, ImportMode.MERGE, false) {}
            assertEquals(if (iteration == 0) 1 else 0, result.imported)
            assertEquals(local, container.repository.find(first.id))
            assertEquals(3, container.repository.snapshot().size)
            assertEquals(variant.id, container.repository.snapshot().first().id)
        }
    }

    @Test fun htmlMergeKeepsDistinctTitlesForOneNormalizedUrlWithoutTouchingExistingIcons() = runBlocking {
        val original = seed()
        val html = html("<DT><A HREF='https://EXAMPLE.com:443/'>Other title</A>" +
            "<DT><H3>Folder</H3><DL><DT><A HREF='https://example.com/path'>新页面</A></DL>" +
            "<DT><A HREF='javascript:bad()'>Bad</A>")
        val token = token()
        val preview = manager.prepareImport(Uri.fromFile(html), token) {}
        assertEquals(2, preview.newCount)
        assertEquals(0, preview.duplicateCount)
        assertEquals(1, preview.skippedCount)
        assertEquals(0, preview.tagUpdatedCount)
        assertEquals(2, preview.newFolderCount)
        manager.commitImport(token, ImportMode.MERGE, false) {}
        val retained = container.repository.find(original.id)!!
        assertEquals(original, retained)
        val imported = container.repository.snapshot()
        assertEquals(2, imported.count { it.url == original.url })
        assertNotEquals(retained.id, imported.single { it.title == "Other title" }.id)
        val added = imported.single { it.title == "新页面" }
        assertTrue(container.repository.library.value.tags.isEmpty())
        assertEquals("Folder", container.repository.library.value.folders.single { it.id == added.folderId }.name)
        assertEquals("新页面", added.title)
        assertEquals(IconSourceMode.AUTO, added.selectedIconSource)
        assertNull(added.lastFetchedAt)
        assertNull(added.autoImagePath)
    }

    @Test fun invalidOrEmptyHtmlCannotReplaceTheCurrentCollection() = runBlocking {
        val original = seed()
        val token = token()
        val preview = manager.prepareImport(Uri.fromFile(html("<DT><A HREF='about:blank'>Blank</A>")), token) {}
        assertFalse(preview.canReplace)
        assertTrue(runCatching { manager.commitImport(token, ImportMode.REPLACE, false) {} }.isFailure)
        assertEquals(listOf(original), container.repository.snapshot())
    }

    @Test fun metadataFailureRollsBackCollectionAndRemovesOnlyNewUnreferencedImages() = runBlocking {
        val original = seed()
        val backup = backup()
        val local = original.copy(title = "Must survive")
        container.repository.replaceAll(listOf(local))
        val bytesBefore = File(context.filesDir, "bookmarks.json").readBytes()
        val filesBefore = File(context.filesDir, "icons").walkTopDown().filter { it.isFile }.map { it.relativeTo(context.filesDir).path }.toSet()
        val token = token()
        manager.prepareImport(Uri.fromFile(backup), token) {}
        val blocked = File(context.filesDir, "bookmarks.json.new").apply { mkdir() }
        try { assertTrue(runCatching { manager.commitImport(token, ImportMode.REPLACE, false) {} }.isFailure) }
        finally { blocked.deleteRecursively() }
        assertEquals(listOf(local), container.repository.snapshot())
        assertArrayEquals(bytesBefore, File(context.filesDir, "bookmarks.json").readBytes())
        assertEquals(filesBefore, File(context.filesDir, "icons").walkTopDown().filter { it.isFile }.map { it.relativeTo(context.filesDir).path }.toSet())
        assertNotNull(container.iconStore.readOriginal(original.customOriginalPath))
    }

    @Test fun incompleteCacheOrRevokedUriCannotChangeSavedData() = runBlocking {
        val original = seed()
        assertTrue(runCatching { manager.prepareImport(Uri.parse("content://missing.provider/backup"), token()) {} }.isFailure)
        assertTrue(runCatching { manager.restoreImport(token()) {} }.isFailure)
        assertEquals(listOf(original), container.repository.snapshot())
    }

    @Test fun missingSourceImagesAreReportedAndExportedWithoutDanglingReferences() = runBlocking {
        val original = seed()
        File(context.filesDir, original.customImagePath!!).delete()
        val export = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        assertEquals(1, export.missingImages)
        val archive = File(context.cacheDir, "transfers/${export.token}/export.zip")
        val token = token()
        val preview = manager.prepareImport(Uri.fromFile(archive), token) {}
        assertTrue(preview.warnings.isNotEmpty())
        manager.commitImport(token, ImportMode.REPLACE, false) {}
        val restored = container.repository.snapshot().single()
        assertNull(restored.customImagePath)
        assertEquals(IconSourceMode.CUSTOM, restored.selectedIconSource)
        assertNotNull(container.iconStore.readOriginal(restored.customOriginalPath))
    }

    @Test fun defaultImportLeavesAppearanceUntouchedAndPreparedCacheCanBeReopened() = runBlocking {
        seed()
        container.themePreferences.update(AppearancePreferences(palette = ThemePalette.ROSE))
        val archive = backup()
        val current = AppearancePreferences(themeMode = ThemeMode.DARK, palette = ThemePalette.AMBER)
        container.themePreferences.update(current)
        val token = token()
        manager.prepareImport(Uri.fromFile(archive), token) {}
        val newManager = TransferManager(context, container.repository, container.iconStore, container.themePreferences,
            container.shortcutPublisher, container.mutationMutex)
        newManager.restoreImport(token) {}
        newManager.commitImport(token, ImportMode.REPLACE, false) {}
        assertEquals(current, container.themePreferences.state.value)
    }

    @Test fun exportCancellationDoesNotMutateTheSourceCollection() = runBlocking {
        val original = seed()
        assertTrue(runCatching { manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) { progress ->
            if (progress.total > 0) throw CancellationException("cancel")
        } }.exceptionOrNull() is CancellationException)
        assertEquals(listOf(original), container.repository.snapshot())
        assertNotNull(container.iconStore.read(original.customImagePath))
    }

    @Test fun documentOutputIsClosedBeforeExportIsReportedAsComplete() = runBlocking {
        val original = seed()
        val export = manager.prepareExport(TransferFormat.BOOKMARKS_HTML, token()) {}
        val uri = Uri.parse("content://transfer.test/created-document")
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true; super.close() }
        }
        Shadows.shadowOf(context.contentResolver).registerOutputStream(uri, output)
        val result = manager.writeExport(export.token, uri) {}
        assertTrue(closed)
        assertEquals(1, result.itemCount)
        assertEquals(original.title, BookmarkHtmlCodec.decode(output.toByteArray()).items.single().title)
        assertEquals(original, container.repository.snapshot().single())
    }

    @Test fun providerFailureOnCloseIsAnExportFailureAndLeavesCollectionUntouched() = runBlocking {
        val original = seed()
        val export = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        val uri = Uri.parse("content://transfer.test/failing-document")
        val output = object : ByteArrayOutputStream() {
            override fun close() { throw IOException("Provider failed to commit") }
        }
        Shadows.shadowOf(context.contentResolver).registerOutputStream(uri, output)
        assertTrue(runCatching { manager.writeExport(export.token, uri) {} }.exceptionOrNull() is IOException)
        assertEquals(original, container.repository.snapshot().single())
        assertNotNull(container.iconStore.read(original.customImagePath))
    }

    @Test fun emptyZipCanRestoreAnEmptyCollectionAfterExplicitReplace() = runBlocking {
        val empty = backup()
        seed()
        val token = token()
        val preview = manager.prepareImport(Uri.fromFile(empty), token) {}
        assertTrue(preview.canReplace)
        manager.commitImport(token, ImportMode.REPLACE, false) {}
        assertTrue(container.repository.snapshot().isEmpty())
    }

    @Test fun replacementReenablesRetainedDesktopIdsAndDisablesRemovedIds() = runBlocking {
        val original = seed()
        val backup = backup()
        val removed = BookmarkItem(title = "Removed", url = "https://removed.test/", selectedIconSource = IconSourceMode.GENERATED)
        container.repository.save(removed)
        val platform = context.getSystemService(ShortcutManager::class.java)
        Shadows.shadowOf(platform).setIsRequestPinShortcutSupported(true)
        assertTrue(container.shortcutPublisher.pin(original))
        assertTrue(container.shortcutPublisher.pin(removed))
        container.shortcutPublisher.disable(original.id)
        val token = token()
        manager.prepareImport(Uri.fromFile(backup), token) {}
        manager.commitImport(token, ImportMode.REPLACE, false) {}
        val pinned = platform.pinnedShortcuts.associateBy { it.id }
        // Robolectric 4.15 tracks disabled IDs separately; ShortcutInfo.isEnabled is not updated.
        val disabled = disabledPinnedIds()
        assertFalse(original.id in disabled)
        assertTrue(removed.id in disabled)
        assertEquals(original.title, pinned.getValue(original.id).shortLabel.toString())
    }

    @Test fun unchangedMergeDoesNotReenableOrRewriteExistingDesktopEntries() = runBlocking {
        val original = seed()
        val backup = backup()
        Shadows.shadowOf(context.getSystemService(ShortcutManager::class.java)).setIsRequestPinShortcutSupported(true)
        assertTrue(container.shortcutPublisher.pin(original))
        container.shortcutPublisher.disable(original.id)
        val token = token()
        manager.prepareImport(Uri.fromFile(backup), token) {}
        val result = manager.commitImport(token, ImportMode.MERGE, false) {}
        assertEquals(0, result.imported)
        assertEquals(original, container.repository.find(original.id))
        assertTrue(original.id in disabledPinnedIds())
    }

    @Test fun aLegacyWebpFilenameWithValidPngContentStillSurvivesBackup() = runBlocking {
        val original = seed()
        val source = File(context.filesDir, original.customImagePath!!)
        val bytes = source.readBytes()
        val legacy = source.path.removeSuffix("png") + "webp"
        source.copyTo(File(legacy))
        val old = original.copy(customImagePath = File(legacy).relativeTo(context.filesDir).path)
        container.repository.save(old)
        val export = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        assertEquals(0, export.missingImages)
        val token = token()
        manager.prepareImport(Uri.fromFile(File(context.cacheDir, "transfers/${export.token}/export.zip")), token) {}
        manager.commitImport(token, ImportMode.REPLACE, false) {}
        assertArrayEquals(bytes, container.iconStore.exportBytes(container.repository.snapshot().single().customImagePath!!)!!)
    }

    @Test fun fullBackupRestoresBrowserAccountsAndFreshPrivateCopiesOfBothLocalFormats() = runBlocking {
        val pages = LocalPageStore(context)
        val htmlBytes = "<!doctype html><html><body>离线页面</body></html>".toByteArray()
        val archiveBytes = ("MIME-Version: 1.0\r\nContent-Type: multipart/related; boundary=\"saved\"\r\n\r\n" +
            "--saved\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Location: https://example.com/\r\n\r\n" +
            "<!doctype html><html><body>Archived</body></html>\r\n--saved--\r\n").toByteArray()
        val html = BookmarkItem(title = "离线资料", url = "", sourceType = BookmarkSourceType.HTML,
            localFileName = pages.restoreBytes("source.html", htmlBytes), localDisplayName = "资料.htm", selectedIconSource = IconSourceMode.GENERATED)
        val mhtml = html.copy(id = token(), sourceType = BookmarkSourceType.MHTML,
            localFileName = pages.restoreBytes("archive.mhtml", archiveBytes), localDisplayName = "归档.mht")
        val web = BookmarkItem(title = "Work", url = "https://example.com/", browserPackage = "com.chrome.beta")
        val otherAccount = web.copy(id = token(), browserPackage = "org.mozilla.firefox")
        val originals = listOf(web, otherAccount, html, mhtml)
        val folders = listOf(BookmarkFolder("saved", "Saved"), BookmarkFolder("archive", "Archive", "saved"))
        val entries = listOf(
            BookmarkEntry("web", web.id, null, 0), BookmarkEntry("web2", web.id, "saved", 1),
            BookmarkEntry("web3", web.id, "saved", 0), BookmarkEntry("html", html.id, "saved", 2),
            BookmarkEntry("html2", html.id, "archive", 0), BookmarkEntry("mhtml", mhtml.id, "archive", 1),
        )
        container.repository.replaceAll(LibrarySnapshot(originals, folders = folders, entries = entries))
        val backup = backup()
        container.repository.replaceAll(emptyList())
        pages.delete(html.localFileName!!); pages.delete(mhtml.localFileName!!)
        val token = token()
        val preview = manager.prepareImport(Uri.fromFile(backup), token) {}
        assertEquals(4, preview.itemCount)
        assertEquals(6, preview.entryCount)
        manager.commitImport(token, ImportMode.REPLACE, false) {}
        val resumed = BookmarkRepository(context).librarySnapshot()
        assertEquals(entries, resumed.entries)
        assertEquals(folders, resumed.folders)
        assertEquals(container.repository.librarySnapshot(), resumed)
        val restored = resumed.bookmarks
        assertEquals(originals.map { it.id }, restored.map { it.id })
        assertEquals(listOf("com.chrome.beta", "org.mozilla.firefox"), restored.filterNot { it.isLocal }.map { it.browserPackage })
        val restoredHtml = restored.first { it.id == html.id }
        val restoredArchive = restored.first { it.id == mhtml.id }
        assertNotEquals(html.localFileName, restoredHtml.localFileName)
        assertNotEquals(mhtml.localFileName, restoredArchive.localFileName)
        assertArrayEquals(htmlBytes, pages.resolve(restoredHtml.localFileName!!)!!.readBytes())
        assertArrayEquals(archiveBytes, pages.resolve(restoredArchive.localFileName!!)!!.readBytes())
        assertEquals("资料.htm", restoredHtml.localDisplayName)
        assertEquals("", restoredArchive.url)
    }

    @Test fun htmlRestoresRepeatedReferencesAfterReopeningPreviewWithoutReplacingLocalAssets() = runBlocking {
        val item = seed().copy(browserPackage = "org.mozilla.firefox", folderId = "folder")
        val folder = BookmarkFolder("folder", "Source")
        val first = BookmarkEntry("one", item.id, "folder", 0)
        val second = BookmarkEntry("two", item.id, "folder", 1)
        val original = LibrarySnapshot(listOf(item), folders = listOf(folder), entries = listOf(first, second))
        container.repository.replaceAll(original)
        val bytes = container.iconStore.exportBytes(item.customImagePath!!)!!
        val export = manager.prepareExport(TransferFormat.BOOKMARKS_HTML, token()) {}
        val html = File(context.cacheDir, "transfers/${export.token}/export.html")
        container.repository.replaceAll(original.copy(entries = listOf(first)))
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(0, preview.newCount)
        assertEquals(1, preview.newEntryCount)
        assertEquals(listOf("Source"), preview.groupNames)
        val resumed = TransferManager(context, container.repository, container.iconStore, container.themePreferences,
            container.shortcutPublisher, container.mutationMutex)
        assertEquals(preview, resumed.restoreImport(t) {})
        assertEquals(1, resumed.commitImport(t, ImportMode.MERGE, false) {}.addedEntries)
        assertEquals(original, BookmarkRepository(context).librarySnapshot())
        resumed.commitImport(t, ImportMode.REPLACE, false) {}
        val replaced = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(first, second), replaced.entries)
        assertEquals(item.browserPackage, replaced.bookmarks.single().browserPackage)
        assertArrayEquals(bytes, container.iconStore.exportBytes(replaced.bookmarks.single().customImagePath!!)!!)
    }

    @Test fun missingLocalDocumentStopsFullBackupAndPreservesTheCollection() = runBlocking {
        val missing = BookmarkItem(title = "Lost file", url = "", sourceType = BookmarkSourceType.HTML,
            localFileName = "missing.html", localDisplayName = "source.html")
        container.repository.save(missing)
        val failure = runCatching { manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {} }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure!!.message!!.contains("本地网页文件缺失"))
        assertEquals(listOf(missing), container.repository.snapshot())
    }

    @Test fun zipMergeKeepsSameSiteAccountsDistinctAndNeverReassignsAnExistingBrowser() = runBlocking {
        val beta = BookmarkItem(id = "work-account", title = "Work", url = "https://same.example/", browserPackage = "com.chrome.beta")
        val firefox = beta.copy(id = "personal-account", title = "Personal", browserPackage = "org.mozilla.firefox")
        container.repository.replaceAll(listOf(beta, firefox))
        val backup = backup()
        // The same stable shortcut was deliberately changed on this device after the backup.
        val changedLocal = beta.copy(browserPackage = "com.android.chrome", title = "Keep local choice")
        container.repository.replaceAll(listOf(changedLocal))
        repeat(2) { pass ->
            val token = token()
            val preview = manager.prepareImport(Uri.fromFile(backup), token) {}
            assertEquals(if (pass == 0) 1 else 0, preview.newCount)
            manager.commitImport(token, ImportMode.MERGE, false) {}
            val current = container.repository.snapshot()
            assertEquals(2, current.size)
            assertEquals(changedLocal, current.first { it.id == beta.id })
            assertEquals("org.mozilla.firefox", current.first { it.id == firefox.id }.browserPackage)
            assertEquals(setOf("com.android.chrome", "org.mozilla.firefox"), current.map { it.browserPackage }.toSet())
        }
    }

    @Test fun htmlExportReportsOmittedLocalDocumentsAndPersistsAccurateCounts() = runBlocking {
        val pages = LocalPageStore(context)
        val fileName = pages.restoreBytes("source.html", "<html><body>Local</body></html>".toByteArray())
        val local = BookmarkItem(title = "Local", url = "", sourceType = BookmarkSourceType.HTML,
            localFileName = fileName, localDisplayName = "source.html")
        val web = BookmarkItem(title = "Web", url = "https://example.com/", browserPackage = "com.chrome.beta")
        container.repository.replaceAll(listOf(local, web))
        val preview = manager.prepareExport(TransferFormat.BOOKMARKS_HTML, token()) {}
        assertEquals(1, preview.itemCount)
        assertEquals(1, preview.skippedLocalFiles)
        assertEquals(preview, manager.restoreExport(preview.token))
        val exported = File(context.cacheDir, "transfers/${preview.token}/export.html").readBytes()
        assertEquals(listOf(web.url), BookmarkHtmlCodec.decode(exported).items.map { it.url })
        assertEquals(listOf(local, web), container.repository.snapshot())
    }

    @Test fun malformedLocalContentIsRejectedDuringPreflightWithoutMutatingExistingData() = runBlocking {
        val existing = BookmarkItem(title = "Existing", url = "https://example.com/")
        container.repository.save(existing)
        val local = BookmarkItem(title = "Invalid local", url = "", sourceType = BookmarkSourceType.HTML,
            localFileName = "invalid.html", localDisplayName = "invalid.html")
        val asset = File(context.cacheDir, "invalid-source").apply { writeText("not an HTML document") }
        val zip = File(context.cacheDir, "invalid-local.zip")
        BackupArchive.write(zip, listOf(local), AppearancePreferences(), mapOf("pages/invalid.html" to asset), "2.0.0", 0)
        assertTrue(runCatching { manager.prepareImport(Uri.fromFile(zip), token()) {} }.isFailure)
        assertEquals(listOf(existing), container.repository.snapshot())
        assertNull(LocalPageStore(context).resolve("invalid.html"))
    }

    @Test fun failedLocalRestoreRemovesOnlyItsNewFilesAndProtectsAnOldActiveDraft() = runBlocking {
        val pages = LocalPageStore(context)
        val bytes = "<html><body>Keep this document</body></html>".toByteArray()
        val originalName = pages.restoreBytes("source.html", bytes)
        val activeDraftName = pages.restoreBytes("draft.html", bytes)
        pages.resolve(activeDraftName)!!.setLastModified(System.currentTimeMillis() - 48L * 60 * 60 * 1000)
        val original = BookmarkItem(title = "Original", url = "", sourceType = BookmarkSourceType.HTML,
            localFileName = originalName, localDisplayName = "source.html")
        container.repository.save(original)
        val backup = backup()
        val token = token()
        manager.prepareImport(Uri.fromFile(backup), token) {}
        val blocked = File(context.filesDir, "bookmarks.json.new").apply { mkdir() }
        try { assertTrue(runCatching { manager.commitImport(token, ImportMode.REPLACE, false) {} }.isFailure) }
        finally { blocked.deleteRecursively() }
        assertEquals(listOf(original), container.repository.snapshot())
        assertArrayEquals(bytes, pages.resolve(originalName)!!.readBytes())
        assertArrayEquals(bytes, pages.resolve(activeDraftName)!!.readBytes())
        assertEquals(setOf(originalName, activeDraftName), File(context.filesDir, LocalPageStore.DIRECTORY)
            .listFiles()!!.map { it.name }.toSet())
    }

    private suspend fun seed(): BookmarkItem {
        val id = UUID.randomUUID().toString()
        val auto = bitmap(512, 512, Color.RED)
        val custom = bitmap(512, 512, Color.BLUE)
        val original = bitmap(1000, 600, Color.GREEN)
        try {
            val item = BookmarkItem(id = id, title = "自定义收藏", url = "https://example.com/", selectedIconSource = IconSourceMode.CUSTOM,
                autoImagePath = container.iconStore.save(id, 1, IconSourceMode.AUTO, auto),
                customImagePath = container.iconStore.save(id, 1, IconSourceMode.CUSTOM, custom),
                customOriginalPath = container.iconStore.saveOriginal(id, 1, original), customCrop = CropRect(0.1f, 0.2f, 0.8f, 0.9f),
                sourceUrl = "https://example.com/icon.png", lastFetchedAt = 1_700_000_000_000,
                createdAt = 1_600_000_000_000, updatedAt = 1_700_000_000_000)
            container.repository.save(item)
            return item
        } finally { auto.recycle(); custom.recycle(); original.recycle() }
    }

    private suspend fun backup(): File {
        val export = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        return File(context.cacheDir, "transfers/${export.token}/export.zip")
    }
    private fun token() = UUID.randomUUID().toString()
    private fun disabledPinnedIds(): Set<String> = ReflectionHelpers.getStaticField<Map<String, android.content.pm.ShortcutInfo>>(
        ShadowShortcutManager::class.java, "disabledPinnedShortcuts").keys
    private fun bitmap(width: Int, height: Int, color: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private fun html(body: String) = File(context.cacheDir, "browser-${token()}.html").apply {
        writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><p>$body</DL>")
    }
}
