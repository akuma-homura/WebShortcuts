package io.github.homura251.webshortcuts.transfer

import android.app.Application
import android.content.Context
import android.content.pm.ShortcutManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.AppContainer
import io.github.homura251.webshortcuts.data.*
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowShortcutManager
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TagTransferTest {
    private lateinit var context: Context
    private lateinit var container: AppContainer
    private val repo get() = container.repository
    private val manager get() = container.transferManager
    private val localTag = BookmarkTag("local", "Work")
    private val item = BookmarkItem(id = "same", title = "Local", url = "https://local.test/", imageVersion = 7,
        selectedIconSource = IconSourceMode.GENERATED, tagIds = setOf(localTag.id), updatedAt = 12)

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        container = AppContainer(context)
    }

    @Test fun backupsKeepManualOrderWhileSortPreferencesRemainLocalEvenWhenRestoringAppearance() = runBlocking {
        val second = item.copy(id = "second", title = "Zebra", url = "https://zebra.test/")
        val empty = BookmarkTag("empty", "Empty")
        repo.replaceAll(LibrarySnapshot(listOf(item, second), listOf(localTag, empty)))
        repo.reorderBookmarks(listOf(item.id, second.id), listOf(second.id, item.id))
        repo.reorderTags(listOf(localTag.id, empty.id), listOf(empty.id, localTag.id))
        val stored = repo.library.value
        container.sortPreferences.update(LibrarySortPreferences(bookmarks = BookmarkSortField.TITLE))
        val zip = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        val backup = File(context.cacheDir, "transfers/${zip.token}/export.zip")
        val html = manager.prepareExport(TransferFormat.BOOKMARKS_HTML, token()) {}
        val htmlText = File(context.cacheDir, "transfers/${html.token}/export.html").readText()
        // The unfiled directory and homepage have different manual order.
        assertTrue(htmlText.indexOf("Local") < htmlText.indexOf("Zebra"))
        val parsed = BookmarkHtmlCodec.decode(htmlText.toByteArray())
        assertEquals(listOf("Zebra", "Local"), parsed.items.map { it.title })
        assertEquals(listOf(item.id, second.id), parsed.entries.map { it.bookmarkId })
        repo.replaceAll(LibrarySnapshot())
        val localPreference = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL, tags = TagSortField.MANUAL)
        container.sortPreferences.update(localPreference)
        val t = token()
        manager.prepareImport(Uri.fromFile(backup), t) {}
        manager.commitImport(t, ImportMode.REPLACE, true) {}
        assertEquals(stored.bookmarks.map { it.id }, repo.library.value.bookmarks.map { it.id })
        assertEquals(stored.tags, repo.library.value.tags)
        assertEquals(localPreference, container.sortPreferences.state.value)
        java.util.zip.ZipFile(backup).use { archive ->
            assertEquals(setOf("manifest.json", "bookmarks.json", "appearance.json"), archive.entries().asSequence().map { it.name }.toSet())
        }
        val htmlToken = token()
        manager.prepareImport(Uri.fromFile(File(context.cacheDir, "transfers/${html.token}/export.html")), htmlToken) {}
        manager.commitImport(htmlToken, ImportMode.REPLACE, true) {}
        assertEquals(listOf("Zebra", "Local"), repo.library.value.bookmarks.map { it.title })
        assertEquals(localPreference, container.sortPreferences.state.value)
    }

    @Test fun zipRoundTripRestoresEmptyTagsAndAssociations() = runBlocking {
        val parent = BookmarkFolder("parent", "Work")
        val child = BookmarkFolder("child", "Docs", parent.id)
        val original = LibrarySnapshot(listOf(item.copy(folderId = child.id)), listOf(localTag, BookmarkTag("empty", "Empty")),
            listOf(child, parent, BookmarkFolder("empty", "Empty", parent.id)))
        repo.replaceAll(original)
        val export = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        val backup = File(context.cacheDir, "transfers/${export.token}/export.zip")
        repo.replaceAll(LibrarySnapshot())
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(backup), t) {}
        assertEquals(2, preview.tagCount)
        assertEquals(3, preview.folderCount)
        assertTrue(preview.availableFolders.isEmpty())
        assertEquals(preview, manager.previewImport(t, autoGroup = false, destinationFolder = FolderDestination.New("Ignored")))
        manager.commitImport(t, ImportMode.REPLACE, false, autoGroup = false, destinationFolder = FolderDestination.New("Ignored")) {}
        assertEquals(original.tags, repo.library.value.tags)
        assertEquals(original.folders, repo.library.value.folders)
        assertEquals(child.id, repo.find(item.id)!!.folderId)
        assertEquals(original.bookmarks.single().tagIds, repo.find(item.id)!!.tagIds)
    }

    @Test fun zipMergeMapsIdsThenNamesAndOnlyUnionsDuplicateTags() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val sameId = localTag.copy(name = "Remote rename")
        val sameName = BookmarkTag("remote-work", "work")
        val newTag = BookmarkTag("new", "Reference")
        val backupItem = item.copy(title = "Remote title", url = "https://remote.test/", imageVersion = 90,
            tagIds = setOf(sameId.id, sameName.id, newTag.id))
        val other = backupItem.copy(id = "other", tagIds = setOf(sameName.id))
        val backup = archive(LibrarySnapshot(listOf(backupItem, other), listOf(sameId, sameName, newTag)))
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(backup), t) {}
        assertEquals(1, preview.newTagCount)
        assertEquals(1, preview.tagUpdatedCount)
        val result = manager.commitImport(t, ImportMode.MERGE, false) {}
        assertEquals(1, result.addedTags)
        assertEquals(1, result.tagUpdatedBookmarks)
        assertEquals(0, result.skippedDuplicates)
        val actual = repo.find(item.id)!!
        assertEquals(item.copy(tagIds = setOf(localTag.id, newTag.id), updatedAt = actual.updatedAt), actual)
        assertEquals(setOf(localTag.id), repo.find(other.id)!!.tagIds)
        assertEquals(listOf(localTag, newTag), repo.library.value.tags)
        val committed = repo.library.value
        val disk = File(context.filesDir, "bookmarks.json").readBytes()
        val again = token()
        val nextPreview = manager.prepareImport(Uri.fromFile(backup), again) {}
        assertEquals(0, nextPreview.tagUpdatedCount)
        assertEquals(0, nextPreview.newTagCount)
        val next = manager.commitImport(again, ImportMode.MERGE, false) {}
        assertEquals(0, next.tagUpdatedBookmarks)
        assertEquals(committed, repo.library.value)
        assertArrayEquals(disk, File(context.filesDir, "bookmarks.json").readBytes())
    }

    @Test fun tagOnlyMergeDoesNotReenableOrUpdatePinnedShortcut() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        Shadows.shadowOf(context.getSystemService(ShortcutManager::class.java)).setIsRequestPinShortcutSupported(true)
        assertTrue(container.shortcutPublisher.pin(item))
        container.shortcutPublisher.disable(item.id)
        val added = BookmarkTag("new", "Extra")
        val backup = archive(LibrarySnapshot(listOf(item.copy(tagIds = setOf(added.id))), listOf(added)))
        val t = token()
        manager.prepareImport(Uri.fromFile(backup), t) {}
        manager.commitImport(t, ImportMode.MERGE, false) {}
        val disabled = ReflectionHelpers.getStaticField<Map<String, android.content.pm.ShortcutInfo>>(
            ShadowShortcutManager::class.java, "disabledPinnedShortcuts")
        assertTrue(item.id in disabled)
        assertEquals(7, repo.find(item.id)!!.imageVersion)
    }

    @Test fun firstDirectoryPlacementDoesNotReactivateADisabledDesktopShortcut() = runBlocking {
        val folder = BookmarkFolder("new", "Reference")
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag), entries = emptyList()))
        Shadows.shadowOf(context.getSystemService(ShortcutManager::class.java)).setIsRequestPinShortcutSupported(true)
        assertTrue(container.shortcutPublisher.pin(item))
        container.shortcutPublisher.disable(item.id)
        val source = LibrarySnapshot(listOf(item.copy(folderId = folder.id)), listOf(localTag), listOf(folder))
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(archive(source)), t) {}
        assertEquals(0, preview.newCount)
        assertEquals(1, preview.newEntryCount)
        manager.commitImport(t, ImportMode.MERGE, false) {}
        assertEquals(source, BookmarkRepository(context).librarySnapshot())
        val disabled = ReflectionHelpers.getStaticField<Map<String, android.content.pm.ShortcutInfo>>(
            ShadowShortcutManager::class.java, "disabledPinnedShortcuts")
        assertTrue(item.id in disabled)
    }

    @Test fun htmlMergeCreatesRealFoldersAndKeepsLocalContentAndExistingAssociations() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val html = File(context.cacheDir, "browser.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><H3>Folder</H3><DL>" +
                "<DT><A HREF='https://local.test/' TAGS='Remote'>Duplicate</A>" +
                "<DT><A HREF='https://new.test/' TAGS='Remote'>New</A></DL></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(0, preview.tagCount)
        assertEquals(0, preview.newTagCount)
        assertEquals(0, preview.tagUpdatedCount)
        assertEquals(1, preview.newFolderCount)
        val result = manager.commitImport(t, ImportMode.MERGE, false) {}
        assertEquals(2, result.imported)
        assertEquals(2, result.addedEntries)
        assertEquals(0, result.tagUpdatedBookmarks)
        assertEquals(0, result.skippedDuplicates)
        val folder = repo.library.value.folders.single { it.name == "Folder" }
        assertEquals(item, repo.find(item.id))
        assertEquals(listOf(localTag), repo.library.value.tags)
        assertEquals(folder.id, repo.library.value.bookmarks.first().folderId)
        assertTrue(repo.library.value.bookmarks.first().tagIds.isEmpty())
        val exported = manager.prepareExport(TransferFormat.BOOKMARKS_HTML, token()) {}
        val text = File(context.cacheDir, "transfers/${exported.token}/export.html").readText()
        assertFalse(text.contains("TAGS="))
        assertFalse(text.contains(">Work<"))
        assertTrue(text.contains("<H3>Folder</H3>"))
    }

    @Test fun htmlDestinationSurvivesRegroupingAndReplacePreservesBothCatalogs() = runBlocking {
        val work = BookmarkFolder("folder-work", "Work")
        val original = LibrarySnapshot(listOf(item), listOf(localTag, BookmarkTag("old", "Old")),
            listOf(work, BookmarkFolder("other", "Other")))
        repo.replaceAll(original)
        val html = File(context.cacheDir, "folders.html").apply {
            writeText("<DL><DT><A HREF='https://one.test/'>One</A><DT><A HREF='https://two.test/'>Two</A></DL>")
        }
        val t = token()
        val selected = FolderDestination.Existing(work.id)
        val grouped = manager.prepareImport(Uri.fromFile(html), t, destinationFolder = selected) {}
        assertEquals(original.folders, grouped.availableFolders)
        assertEquals(listOf("Work / one.test", "Work / two.test"), grouped.groupNames)
        assertEquals(2, grouped.newFolderCount)
        val onlyTarget = manager.previewImport(t, autoGroup = false, destinationFolder = selected)
        assertEquals(listOf("Work"), onlyTarget.groupNames)
        assertEquals(0, onlyTarget.newFolderCount)
        assertEquals(0, onlyTarget.tagCount)
        assertEquals(original, repo.library.value)
        manager.commitImport(t, ImportMode.REPLACE, false, autoGroup = false, destinationFolder = selected) {}
        val persisted = BookmarkRepository(context).librarySnapshot()
        assertEquals(original.tags, persisted.tags)
        assertEquals(original.folders, persisted.folders)
        assertEquals(listOf("One", "Two"), persisted.bookmarks.map { it.title })
        assertTrue(persisted.bookmarks.all { it.tagIds.isEmpty() && it.folderId == work.id })
    }

    @Test fun htmlDestinationIsResolvedAgainstLatestCatalogAtCommit() = runBlocking {
        val html = File(context.cacheDir, "new-folder.html").apply {
            writeText("<DL><DT><A HREF='https://new.test/'>New</A></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t, autoGroup = false, destinationFolder = FolderDestination.New("Work")) {}
        assertEquals(1, preview.newFolderCount)
        assertTrue(repo.library.value.folders.isEmpty())
        val existing = repo.createFolder("WORK")
        val result = manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false, destinationFolder = FolderDestination.New("Work")) {}
        assertEquals(0, result.addedFolders)
        assertEquals(listOf(existing), repo.library.value.folders)
        assertEquals(existing.id, repo.snapshot().single().folderId)
    }

    @Test fun htmlReplaceWithGroupingDisabledRetainsCatalogAndPreviewReportsLocalTags() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val html = File(context.cacheDir, "browser.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><A HREF='https://new.test/'>New</A></DL>")
        }
        val t = token()
        manager.prepareImport(Uri.fromFile(html), t) {}
        val preview = manager.previewImport(t, autoGroup = false)
        assertEquals(0, preview.tagCount)
        assertEquals(1, preview.localTagCount)
        manager.commitImport(t, ImportMode.REPLACE, false, autoGroup = false) {}
        assertEquals(listOf(localTag), repo.library.value.tags)
        assertTrue(repo.library.value.bookmarks.single().tagIds.isEmpty())
        assertNull(repo.library.value.bookmarks.single().folderId)
    }

    @Test fun htmlMergePreservesAllAccountsAndRepeatedImportDoesNotWriteAgain() = runBlocking {
        val folder = BookmarkFolder("existing-folder", "Personal")
        val first = item.copy(browserPackage = "com.android.chrome", folderId = folder.id)
        val second = item.copy(id = "second-account", title = "Personal", browserPackage = "org.mozilla.firefox", imageVersion = 9)
        val projects = BookmarkTag("existing-projects", "PROJECTS")
        repo.replaceAll(LibrarySnapshot(listOf(first, second), listOf(localTag, projects), listOf(folder)))
        val html = File(context.cacheDir, "accounts.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><H3>Projects</H3><DL>" +
                "<DT><A HREF='https://local.test/'>Remote title</A></DL>" +
                "<DT><H3>Reference</H3><DL><DT><A HREF='https://local.test/'>Duplicate</A></DL></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(2, preview.newCount)
        assertEquals(0, preview.duplicateCount)
        assertEquals(0, preview.newTagCount)
        assertEquals(0, preview.tagUpdatedCount)
        assertEquals(2, preview.newFolderCount)
        assertEquals(listOf("Projects", "Reference"), preview.groupNames)
        val result = manager.commitImport(t, ImportMode.MERGE, false) {}
        assertEquals(2, result.imported)
        assertEquals(0, result.addedTags)
        assertEquals(0, result.tagUpdatedBookmarks)
        assertEquals(0, result.skippedDuplicates)
        assertEquals(listOf(localTag, projects), repo.library.value.tags)
        assertEquals(listOf("Personal", "Projects", "Reference"), repo.library.value.folders.map { it.name })
        assertEquals(listOf(first, second), repo.library.value.bookmarks.takeLast(2))
        assertTrue(repo.library.value.bookmarks.take(2).all { it.browserPackage == null && it.tagIds.isEmpty() })

        val committed = repo.library.value
        val file = File(context.filesDir, "bookmarks.json")
        val disk = file.readBytes()
        val again = token()
        val nextPreview = manager.prepareImport(Uri.fromFile(html), again) {}
        assertEquals(0, nextPreview.tagUpdatedCount)
        assertEquals(0, nextPreview.newTagCount)
        // Any unnecessary repository write would fail against this AtomicFile staging directory.
        val block = File(file.path + ".new").apply { mkdirs() }
        try {
            val next = manager.commitImport(again, ImportMode.MERGE, false) {}
            assertEquals(0, next.imported)
            assertEquals(0, next.tagUpdatedBookmarks)
            assertEquals(2, next.skippedDuplicates)
            assertEquals(committed, repo.library.value)
            assertArrayEquals(disk, file.readBytes())
        } finally { block.deleteRecursively() }
    }

    @Test fun htmlGroupingCanBeDisabledWithoutChangingExistingTagsOrCreatingNewOnes() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val html = File(context.cacheDir, "optional-groups.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><H3>Folder</H3><DL>" +
                "<DT><A HREF='https://local.test/'>Duplicate</A>" +
                "<DT><A HREF='https://new.test/'>New</A></DL></DL>")
        }
        val t = token()
        val grouped = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(1, grouped.newFolderCount)
        assertEquals(0, grouped.tagUpdatedCount)
        val flat = manager.previewImport(t, autoGroup = false)
        assertEquals(0, flat.tagCount)
        assertEquals(0, flat.newTagCount)
        assertEquals(0, flat.tagUpdatedCount)
        val result = manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false) {}
        assertEquals(2, result.imported)
        assertEquals(0, result.skippedDuplicates)
        assertEquals(0, result.addedTags)
        assertEquals(0, result.tagUpdatedBookmarks)
        assertEquals(item, repo.find(item.id))
        assertEquals(listOf(localTag), repo.library.value.tags)
        assertTrue(repo.library.value.bookmarks.first().tagIds.isEmpty())
    }

    @Test fun htmlReplaceKeepsAutomaticFoldersAndDoesNotDropLabels() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val html = File(context.cacheDir, "replacement.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL>" +
                "<DT><A HREF='https://new.test/one'>One</A>" +
                "<DT><A HREF='https://new.test/two'>Two</A></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(1, preview.folderCount)
        assertEquals(1, preview.localTagCount)
        val result = manager.commitImport(t, ImportMode.REPLACE, false) {}
        assertEquals(2, result.imported)
        assertEquals(1, result.addedFolders)
        assertEquals(0, result.addedTags)
        val group = repo.library.value.folders.single()
        assertEquals("new.test", group.name)
        assertEquals(listOf(localTag), repo.library.value.tags)
        assertTrue(repo.library.value.bookmarks.all { it.tagIds.isEmpty() && it.folderId == group.id })
        assertNull(repo.find(item.id))
    }

    @Test fun disablingHtmlGroupingAllowsMergeWhenCatalogIsFull() = runBlocking {
        repo.replaceAll(LibrarySnapshot(folders = (0 until 2000).map { BookmarkFolder("local-$it", "Local $it") }))
        val html = File(context.cacheDir, "limit.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><A HREF='https://new.test/'>New</A></DL>")
        }
        val t = token()
        val grouped = manager.prepareImport(Uri.fromFile(html), t) {}
        assertFalse(grouped.canMerge)
        assertFalse(grouped.canReplace)
        assertTrue(runCatching { manager.commitImport(t, ImportMode.MERGE, false) {} }.isFailure)
        assertEquals(2000, repo.library.value.folders.size)
        assertTrue(repo.library.value.bookmarks.isEmpty())
        val extra = manager.previewImport(t, autoGroup = false, destinationFolder = FolderDestination.New("Extra"))
        assertFalse(extra.canMerge)
        assertFalse(extra.canReplace)
        assertTrue(runCatching {
            manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false, destinationFolder = FolderDestination.New("Extra")) {}
        }.isFailure)
        val existing = manager.previewImport(t, autoGroup = false, destinationFolder = FolderDestination.New("local 0"))
        assertTrue(existing.canMerge)
        assertEquals(0, existing.newFolderCount)
        val flat = manager.previewImport(t, autoGroup = false)
        assertTrue(flat.canMerge)
        manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false) {}
        assertEquals(2000, repo.library.value.folders.size)
        assertTrue(repo.library.value.bookmarks.single().tagIds.isEmpty())
    }

    @Test fun duplicateUrlsAcrossManyFoldersAndAccountsNeverExpandIntoTagsOrMoveAccounts() = runBlocking {
        val original = LibrarySnapshot(List(200) { item.copy(id = "account-$it") }, listOf(localTag))
        repo.replaceAll(original)
        val html = File(context.cacheDir, "many-groups.html").apply {
            writeText(buildString {
                append("<DL>")
                repeat(600) { append("<DT><H3>Group $it</H3><DL><DT><A HREF='https://local.test/'>Same</A></DL>") }
                append("</DL>")
            })
        }
        val t = token()
        val grouped = manager.prepareImport(Uri.fromFile(html), t, destinationFolder = FolderDestination.New("Work")) {}
        assertEquals(1, grouped.mergedTagCount)
        assertEquals(0, grouped.duplicateCount)
        assertEquals(600, grouped.newEntryCount)
        assertEquals(1, grouped.newCount)
        assertEquals(0, grouped.sourceDuplicates)
        assertEquals(0, grouped.tagUpdatedCount)
        assertEquals(601, grouped.mergedFolderCount)
        assertTrue(grouped.canMerge)
        assertTrue(grouped.canReplace)
        manager.commitImport(t, ImportMode.MERGE, false, destinationFolder = FolderDestination.New("Work")) {}
        assertEquals(original.bookmarks, repo.library.value.bookmarks.drop(1))
        assertEquals(original.entries, repo.library.value.entries.take(200))
        assertTrue(repo.library.value.bookmarks.first().tagIds.isEmpty())
        assertEquals(600, repo.library.value.entries.count { it.bookmarkId == repo.library.value.bookmarks.first().id })
        assertEquals((0..6).map { "Work / Group $it" }, grouped.replacementGroupNames)
        manager.commitImport(t, ImportMode.REPLACE, false, destinationFolder = FolderDestination.New("Work")) {}
        assertEquals(listOf("Work") + (0 until 600).map { "Group $it" }, repo.library.value.folders.map { it.name })
        // This is now a known ID. Its tags must not be copied from the 200 other accounts.
        assertTrue(repo.snapshot().single().tagIds.isEmpty())
        assertEquals(listOf(localTag), repo.library.value.tags)
        assertEquals(600, repo.library.value.entries.size)
        assertEquals(repo.library.value.folders[1].id, repo.snapshot().single().folderId)
    }

    @Test fun failedHtmlMergeRollsBackAutomaticGroupsAndExistingBookmarkAssociations() = runBlocking {
        val original = LibrarySnapshot(listOf(item), listOf(localTag))
        repo.replaceAll(original)
        val html = File(context.cacheDir, "rollback.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><H3>Folder</H3><DL>" +
                "<DT><A HREF='https://local.test/'>Duplicate</A>" +
                "<DT><A HREF='https://new.test/'>New</A></DL></DL>")
        }
        val t = token()
        manager.prepareImport(Uri.fromFile(html), t, destinationFolder = FolderDestination.New("Staged")) {}
        val file = File(context.filesDir, "bookmarks.json")
        val bytes = file.readBytes()
        val block = File(file.path + ".new").apply { mkdirs() }
        try {
            assertTrue(runCatching { manager.commitImport(t, ImportMode.MERGE, false, destinationFolder = FolderDestination.New("Staged")) {} }.isFailure)
            assertEquals(original, repo.library.value)
            assertArrayEquals(bytes, file.readBytes())
        } finally { block.deleteRecursively() }
    }

    @Test fun oldZipMergeKeepsTagsAndOldZipReplaceClearsTags() = runBlocking {
        val legacy = File(context.cacheDir, "old.zip")
        ZipOutputStream(legacy.outputStream()).use { zip ->
            mapOf("manifest.json" to """{"format":"WebShortcutsBackup","formatVersion":1}""",
                "bookmarks.json" to """{"schemaVersion":3,"bookmarks":[{"id":"same","title":"Old","url":"https://old.test/"}]}""").forEach { (path, data) ->
                zip.putNextEntry(ZipEntry(path)); zip.write(data.toByteArray()); zip.closeEntry()
            }
        }
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val merge = token()
        manager.prepareImport(Uri.fromFile(legacy), merge) {}
        manager.commitImport(merge, ImportMode.MERGE, false) {}
        assertEquals(item, repo.find(item.id))
        val replace = token()
        manager.prepareImport(Uri.fromFile(legacy), replace) {}
        manager.commitImport(replace, ImportMode.REPLACE, false) {}
        assertTrue(repo.library.value.tags.isEmpty())
        assertTrue(repo.find(item.id)!!.tagIds.isEmpty())
    }

    @Test fun tagsNeverReprocessStoredIconBytesIncludingDuringZipRoundTrip() = runBlocking {
        val bitmap = android.graphics.Bitmap.createBitmap(512, 512, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.BLUE)
        }
        val path = try { container.iconStore.save(item.id, 7, IconSourceMode.CUSTOM, bitmap) } finally { bitmap.recycle() }
        val custom = item.copy(selectedIconSource = IconSourceMode.CUSTOM, customImagePath = path)
        repo.replaceAll(LibrarySnapshot(listOf(custom), listOf(localTag)))
        val bytes = container.iconStore.exportBytes(path)!!
        repo.applyTags(setOf(item.id), TagChanges(newNames = listOf("Extra")))
        assertArrayEquals(bytes, container.iconStore.exportBytes(path)!!)
        assertEquals(7, repo.find(item.id)!!.imageVersion)
        val expected = repo.library.value
        val exported = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        val backup = File(context.cacheDir, "transfers/${exported.token}/export.zip")
        val t = token()
        manager.prepareImport(Uri.fromFile(backup), t) {}
        manager.commitImport(t, ImportMode.REPLACE, false) {}
        val restored = repo.find(item.id)!!
        assertEquals(expected.tags, repo.library.value.tags)
        assertEquals(expected.bookmarks.single().tagIds, restored.tagIds)
        assertArrayEquals(bytes, container.iconStore.exportBytes(restored.customImagePath!!)!!)
    }

    @Test fun failedZipMergeRollsBackBothNewTagsAndDuplicateAssociations() = runBlocking {
        val original = LibrarySnapshot(listOf(item), listOf(localTag))
        repo.replaceAll(original)
        val added = BookmarkTag("new", "Extra")
        val backup = archive(LibrarySnapshot(listOf(item.copy(tagIds = setOf(added.id))), listOf(added)))
        val t = token()
        manager.prepareImport(Uri.fromFile(backup), t) {}
        val file = File(context.filesDir, "bookmarks.json")
        val bytes = file.readBytes()
        val block = File(file.path + ".new").apply { mkdirs() }
        try {
            assertTrue(runCatching { manager.commitImport(t, ImportMode.MERGE, false) {} }.isFailure)
            assertEquals(original, repo.library.value)
            assertArrayEquals(bytes, file.readBytes())
        } finally { block.deleteRecursively() }
    }

    @Test fun catalogLimitBlocksMergeButAllowsReplacement() = runBlocking {
        repo.replaceAll(LibrarySnapshot(tags = (0 until 2000).map { BookmarkTag("local-$it", "Local $it") }))
        val file = archive(LibrarySnapshot(tags = listOf(BookmarkTag("remote", "Remote"))))
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(file), t) {}
        assertFalse(preview.canMerge)
        assertTrue(preview.canReplace)
        assertTrue(runCatching { manager.commitImport(t, ImportMode.MERGE, false) {} }.isFailure)
        assertEquals(2000, repo.library.value.tags.size)
        manager.commitImport(t, ImportMode.REPLACE, false) {}
        assertEquals(1, repo.library.value.tags.size)
    }

    private fun archive(library: LibrarySnapshot) = File(context.cacheDir, "${token()}.zip").apply {
        BackupArchive.write(this, library.bookmarks, AppearancePreferences(), emptyMap(), "1.3.0", 0, library.tags, library.folders)
    }
    private fun token() = UUID.randomUUID().toString()
}
