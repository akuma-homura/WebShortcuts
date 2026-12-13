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
        assertTrue(htmlText.indexOf("Zebra") < htmlText.indexOf("Local"))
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
        val original = LibrarySnapshot(listOf(item), listOf(localTag, BookmarkTag("empty", "Empty")))
        repo.replaceAll(original)
        val export = manager.prepareExport(TransferFormat.BACKUP_ZIP, token()) {}
        val backup = File(context.cacheDir, "transfers/${export.token}/export.zip")
        repo.replaceAll(LibrarySnapshot())
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(backup), t) {}
        assertEquals(2, preview.tagCount)
        assertTrue(preview.availableFolders.isEmpty())
        assertEquals(preview, manager.previewImport(t, autoGroup = false, destinationFolder = "Ignored"))
        manager.commitImport(t, ImportMode.REPLACE, false, autoGroup = false, destinationFolder = "Ignored") {}
        assertEquals(original.tags, repo.library.value.tags)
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

    @Test fun htmlMergeAddsFolderTagsAndKeepsLocalContentAndExistingAssociations() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val html = File(context.cacheDir, "browser.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><H3>Folder</H3><DL>" +
                "<DT><A HREF='https://local.test/' TAGS='Remote'>Duplicate</A>" +
                "<DT><A HREF='https://new.test/' TAGS='Remote'>New</A></DL></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(1, preview.tagCount)
        assertEquals(1, preview.newTagCount)
        assertEquals(1, preview.tagUpdatedCount)
        val result = manager.commitImport(t, ImportMode.MERGE, false) {}
        assertEquals(1, result.imported)
        assertEquals(1, result.tagUpdatedBookmarks)
        assertEquals(0, result.skippedDuplicates)
        val folder = repo.library.value.tags.single { it.name == "Folder" }
        val retained = repo.find(item.id)!!
        assertEquals(item.copy(tagIds = item.tagIds + folder.id, updatedAt = retained.updatedAt), retained)
        assertEquals(listOf(localTag, folder), repo.library.value.tags)
        assertEquals(setOf(folder.id), repo.library.value.bookmarks.first().tagIds)
        val exported = manager.prepareExport(TransferFormat.BOOKMARKS_HTML, token()) {}
        val text = File(context.cacheDir, "transfers/${exported.token}/export.html").readText()
        assertFalse(text.contains("TAGS="))
        assertFalse(text.contains(">Work<"))
    }

    @Test fun htmlDestinationSurvivesRegroupingAndReplaceDropsOnlyUnselectedFolders() = runBlocking {
        val original = LibrarySnapshot(listOf(item), listOf(localTag, BookmarkTag("old", "Old")))
        repo.replaceAll(original)
        val html = File(context.cacheDir, "folders.html").apply {
            writeText("<DL><DT><A HREF='https://one.test/'>One</A><DT><A HREF='https://two.test/'>Two</A></DL>")
        }
        val t = token()
        val grouped = manager.prepareImport(Uri.fromFile(html), t, destinationFolder = " work ") {}
        assertEquals(original.tags, grouped.availableFolders)
        assertEquals(listOf("Work", "one.test", "two.test"), grouped.groupNames)
        assertEquals(2, grouped.newTagCount)
        val onlyTarget = manager.previewImport(t, autoGroup = false, destinationFolder = "Work")
        assertEquals(listOf("Work"), onlyTarget.groupNames)
        assertEquals(0, onlyTarget.newTagCount)
        assertEquals(1, onlyTarget.tagCount)
        assertEquals(original, repo.library.value)
        manager.commitImport(t, ImportMode.REPLACE, false, autoGroup = false, destinationFolder = "Work") {}
        val persisted = BookmarkRepository(context).librarySnapshot()
        assertEquals(listOf(localTag), persisted.tags)
        assertEquals(listOf("One", "Two"), persisted.bookmarks.map { it.title })
        assertTrue(persisted.bookmarks.all { it.tagIds == setOf(localTag.id) })
    }

    @Test fun htmlDestinationIsResolvedAgainstLatestCatalogAtCommit() = runBlocking {
        val html = File(context.cacheDir, "new-folder.html").apply {
            writeText("<DL><DT><A HREF='https://new.test/'>New</A></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t, autoGroup = false, destinationFolder = "Work") {}
        assertEquals(1, preview.newTagCount)
        assertTrue(repo.library.value.tags.isEmpty())
        val existing = repo.createTag("WORK")
        val result = manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false, destinationFolder = "Work") {}
        assertEquals(0, result.addedTags)
        assertEquals(listOf(existing), repo.library.value.tags)
        assertEquals(setOf(existing.id), repo.snapshot().single().tagIds)
    }

    @Test fun htmlReplaceWithGroupingDisabledClearsCatalogAndPreviewReportsLocalTags() = runBlocking {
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
        assertTrue(repo.library.value.tags.isEmpty())
        assertTrue(repo.library.value.bookmarks.single().tagIds.isEmpty())
    }

    @Test fun htmlMergeUpdatesAllAccountsForOneUrlAndRepeatedImportDoesNotWriteAgain() = runBlocking {
        val first = item.copy(browserPackage = "com.android.chrome")
        val second = item.copy(id = "second-account", title = "Personal", browserPackage = "org.mozilla.firefox", imageVersion = 9)
        val projects = BookmarkTag("existing-projects", "PROJECTS")
        repo.replaceAll(LibrarySnapshot(listOf(first, second), listOf(localTag, projects)))
        val html = File(context.cacheDir, "accounts.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><H3>Projects</H3><DL>" +
                "<DT><A HREF='https://local.test/'>Remote title</A></DL>" +
                "<DT><H3>Reference</H3><DL><DT><A HREF='https://local.test/'>Duplicate</A></DL></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(0, preview.newCount)
        assertEquals(2, preview.duplicateCount)
        assertEquals(1, preview.newTagCount)
        assertEquals(2, preview.tagUpdatedCount)
        val result = manager.commitImport(t, ImportMode.MERGE, false) {}
        assertEquals(0, result.imported)
        assertEquals(1, result.addedTags)
        assertEquals(2, result.tagUpdatedBookmarks)
        assertEquals(1, result.skippedDuplicates)
        val reference = repo.library.value.tags.single { it.name == "Reference" }
        assertEquals(listOf(localTag, projects, reference), repo.library.value.tags)
        assertEquals(listOf(first.id, second.id), repo.library.value.bookmarks.map { it.id })
        listOf(first, second).forEach { original ->
            val actual = repo.find(original.id)!!
            assertEquals(original.copy(tagIds = setOf(localTag.id, projects.id, reference.id),
                updatedAt = actual.updatedAt), actual)
        }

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
        assertEquals(1, grouped.tagCount)
        assertEquals(1, grouped.tagUpdatedCount)
        val flat = manager.previewImport(t, autoGroup = false)
        assertEquals(0, flat.tagCount)
        assertEquals(0, flat.newTagCount)
        assertEquals(0, flat.tagUpdatedCount)
        val result = manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false) {}
        assertEquals(1, result.imported)
        assertEquals(1, result.skippedDuplicates)
        assertEquals(0, result.addedTags)
        assertEquals(0, result.tagUpdatedBookmarks)
        assertEquals(item, repo.find(item.id))
        assertEquals(listOf(localTag), repo.library.value.tags)
        assertTrue(repo.library.value.bookmarks.first().tagIds.isEmpty())
    }

    @Test fun htmlReplaceKeepsAutomaticGroupsAndDropsOldCatalog() = runBlocking {
        repo.replaceAll(LibrarySnapshot(listOf(item), listOf(localTag)))
        val html = File(context.cacheDir, "replacement.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL>" +
                "<DT><A HREF='https://new.test/one'>One</A>" +
                "<DT><A HREF='https://new.test/two'>Two</A></DL>")
        }
        val t = token()
        val preview = manager.prepareImport(Uri.fromFile(html), t) {}
        assertEquals(1, preview.tagCount)
        assertEquals(1, preview.localTagCount)
        val result = manager.commitImport(t, ImportMode.REPLACE, false) {}
        assertEquals(2, result.imported)
        assertEquals(1, result.addedTags)
        val group = repo.library.value.tags.single()
        assertEquals("new.test", group.name)
        assertTrue(repo.library.value.bookmarks.all { it.tagIds == setOf(group.id) })
        assertNull(repo.find(item.id))
    }

    @Test fun disablingHtmlGroupingAllowsMergeWhenCatalogIsFull() = runBlocking {
        repo.replaceAll(LibrarySnapshot(tags = (0 until 2000).map { BookmarkTag("local-$it", "Local $it") }))
        val html = File(context.cacheDir, "limit.html").apply {
            writeText("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><A HREF='https://new.test/'>New</A></DL>")
        }
        val t = token()
        val grouped = manager.prepareImport(Uri.fromFile(html), t) {}
        assertFalse(grouped.canMerge)
        assertTrue(grouped.canReplace)
        assertTrue(runCatching { manager.commitImport(t, ImportMode.MERGE, false) {} }.isFailure)
        assertEquals(2000, repo.library.value.tags.size)
        assertTrue(repo.library.value.bookmarks.isEmpty())
        val extra = manager.previewImport(t, autoGroup = false, destinationFolder = "Extra")
        assertFalse(extra.canMerge)
        assertTrue(extra.canReplace)
        assertTrue(runCatching {
            manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false, destinationFolder = "Extra") {}
        }.isFailure)
        val existing = manager.previewImport(t, autoGroup = false, destinationFolder = "local 0")
        assertTrue(existing.canMerge)
        assertEquals(0, existing.newTagCount)
        val flat = manager.previewImport(t, autoGroup = false)
        assertTrue(flat.canMerge)
        manager.commitImport(t, ImportMode.MERGE, false, autoGroup = false) {}
        assertEquals(2000, repo.library.value.tags.size)
        assertTrue(repo.library.value.bookmarks.single().tagIds.isEmpty())
    }

    @Test fun tooManyAccountAssociationsDisableOnlyMergeUntilGroupingIsReduced() = runBlocking {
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
        val grouped = manager.prepareImport(Uri.fromFile(html), t, destinationFolder = "Work") {}
        assertEquals(601, grouped.mergedTagCount)
        assertEquals(600, grouped.duplicateCount)
        assertEquals(200, grouped.tagUpdatedCount)
        assertTrue(grouped.mergeTooLarge)
        assertFalse(grouped.canMerge)
        assertTrue(grouped.canReplace)
        assertTrue(runCatching {
            manager.commitImport(t, ImportMode.MERGE, false, destinationFolder = "Work") {}
        }.isFailure)
        assertEquals(original, repo.library.value)
        val reduced = manager.previewImport(t, autoGroup = false, destinationFolder = "Work")
        assertTrue(reduced.canMerge)
        assertFalse(reduced.mergeTooLarge)
        assertEquals(0, reduced.tagUpdatedCount)
        assertEquals(grouped, manager.previewImport(t, autoGroup = true, destinationFolder = "Work"))
        manager.commitImport(t, ImportMode.REPLACE, false, destinationFolder = "Work") {}
        assertEquals(601, repo.library.value.tags.size)
        assertEquals(601, repo.snapshot().single().tagIds.size)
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
        manager.prepareImport(Uri.fromFile(html), t, destinationFolder = "Staged") {}
        val file = File(context.filesDir, "bookmarks.json")
        val bytes = file.readBytes()
        val block = File(file.path + ".new").apply { mkdirs() }
        try {
            assertTrue(runCatching { manager.commitImport(t, ImportMode.MERGE, false, destinationFolder = "Staged") {} }.isFailure)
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
        BackupArchive.write(this, library.bookmarks, AppearancePreferences(), emptyMap(), "1.3.0", 0, library.tags)
    }
    private fun token() = UUID.randomUUID().toString()
}
