package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkEntry
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.LibraryEntries
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EntryTransferTest {
    @get:Rule val temporary = TemporaryFolder()
    private val work = BookmarkItem("work", "同名", "https://example.test/", browserPackage = "com.android.chrome",
        folderId = "docs", tagIds = setOf("private-tag"))
    private val other = work.copy(id = "personal", browserPackage = "org.mozilla.firefox", tagIds = emptySet())
    private val bare = work.copy(id = "home-only", folderId = null, tagIds = emptySet())
    private val library = LibrarySnapshot(
        listOf(bare, work, other), listOf(BookmarkTag("private-tag", "Private tag")),
        listOf(BookmarkFolder("root", "Office"), BookmarkFolder("docs", "Docs", "root"), BookmarkFolder("empty", "Empty")),
        listOf(BookmarkEntry("w2", work.id, "docs", 2, 7), BookmarkEntry("w1", work.id, "docs", 0, 8),
            BookmarkEntry("p1", other.id, "docs", 1, 9), BookmarkEntry("w3", work.id, "root", 0, 10),
            BookmarkEntry("p2", other.id, null, 0, 11)),
    )

    private fun zip(): PreparedImport {
        val archive = temporary.newFile()
        BackupArchive.write(archive, library.bookmarks, AppearancePreferences(), emptyMap(),
            "test", 0, library.tags, library.folders, library.entries)
        val (parsed, assets) = BackupArchive.read(archive, temporary.newFolder())
        return PreparedImport("zip", TransferFormat.BACKUP_ZIP, parsed, assets)
    }

    @Test fun zipRoundTripPreservesEveryBodyAndPlacementIncludingAnUnplacedBookmark() {
        val source = zip()
        val plan = source.plan(LibrarySnapshot(), ImportMode.REPLACE, false, null)
        assertEquals(library, plan.library)
        assertEquals(library, BookmarkCodec.decodeLibrary(BookmarkCodec.encode(plan.library)))
        assertEquals(library, source.plan(LibrarySnapshot(), ImportMode.MERGE, true, null).library)
        assertEquals(listOf("w1", "p1", "w2"), LibraryEntries.inFolder(plan.library, "docs").map { it.entryId })
        assertEquals(library, source.plan(library, ImportMode.MERGE, true, null).library)
    }

    @Test fun zipMergeRemapsFoldersAppendsInManualOrderAndKeepsMovedAndCollidingIds() {
        val local = LibrarySnapshot(listOf(work.copy(folderId = null), bare.copy(folderId = "local-docs")),
            library.tags, listOf(BookmarkFolder("local-root", "OFFICE"), BookmarkFolder("local-docs", "docs", "local-root")),
            listOf(BookmarkEntry("w3", "work", null, 0), BookmarkEntry("p1", "home-only", "local-docs", 0)))
        val source = zip()
        val merged = source.plan(local, ImportMode.MERGE, false, null)
        val after = merged.library
        assertEquals(local.entries, after.entries.take(local.entries.size))
        assertEquals(4, merged.addedEntries)
        assertEquals(listOf(bare.id, work.id, other.id, work.id), LibraryEntries.inFolder(after, "local-docs").map { it.bookmarkId })
        assertEquals(listOf("w1", "w2"), LibraryEntries.inFolder(after, "local-docs")
            .filter { it.bookmarkId == work.id }.map { it.entryId })
        assertEquals(6, after.entries.map { it.entryId }.toSet().size)
        assertEquals(after, BookmarkCodec.decodeLibrary(BookmarkCodec.encode(after)))
        assertEquals(after, source.plan(after, ImportMode.MERGE, false, null).library)
    }

    @Test fun v6ZipGetsStableEntryIdsAndDoesNotResurrectAnOldPositionOnMerge() {
        val archive = temporary.newFile()
        val json = """{"schemaVersion":6,"folders":[{"id":"old","name":"Old","parentId":null}],"tags":[],
            "bookmarks":[{"id":"pinned","url":"https://example.test/","title":"Site","tagIds":[],"folderId":"old"}]}"""
        ZipOutputStream(archive.outputStream()).use { zip ->
            mapOf("bookmarks.json" to json, "manifest.json" to """{"format":"WebShortcutsBackup","formatVersion":2}""")
                .forEach { (name, value) ->
                    zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry()
                }
        }
        val parsed = BackupArchive.read(archive, temporary.newFolder()).first
        assertEquals(parsed.entries, BackupArchive.read(archive, temporary.newFolder()).first.entries)
        val shortcut = parsed.entries.single()
        assertEquals("pinned", shortcut.bookmarkId)
        assertEquals("old", shortcut.folderId)
        val moved = LibrarySnapshot(listOf(parsed.items.single().copy(folderId = null)), folders = parsed.folders,
            entries = listOf(shortcut.copy(folderId = null)))
        val prepared = PreparedImport("zip", TransferFormat.BACKUP_ZIP, parsed, emptyMap())
        assertEquals(moved, prepared.plan(moved, ImportMode.MERGE, true, null).library)
    }

    @Test fun htmlRoundTripKeepsIndependentIdenticalBookmarksAndOrderedRepeatedLinksButNoProfileOrTagSecrets() {
        val bytes = BookmarkHtmlCodec.encode(library.bookmarks, library.folders, library.entries)
        val html = bytes.toString(Charsets.UTF_8)
        assertFalse(html.contains("private-tag"))
        assertFalse(html.contains("com.android.chrome"))
        assertFalse(html.contains("org.mozilla.firefox"))
        assertEquals(6, Regex("<A HREF=").findAll(html).count())
        val parsed = BookmarkHtmlCodec.decode(bytes)
        val source = PreparedImport("html", TransferFormat.BOOKMARKS_HTML, parsed, emptyMap())
        val restored = source.plan(LibrarySnapshot(), ImportMode.REPLACE, true, null).library
        assertEquals(library.bookmarks.map { it.id }, restored.bookmarks.map { it.id })
        assertEquals(listOf("Office", "Docs", "Empty"), restored.folders.map { it.name })
        assertTrue(restored.entries.none { it.bookmarkId == bare.id })
        assertEquals("p2", restored.entries.single { it.folderId == null }.entryId)
        library.entries.forEach { expected ->
            val actual = restored.entries.single { it.entryId == expected.entryId }
            assertEquals(expected.copy(folderId = actual.folderId), actual)
            assertEquals(expected.folderId?.let { LibraryFolders.path(library.folders, it) },
                actual.folderId?.let { LibraryFolders.path(restored.folders, it) })
        }
        assertEquals(restored, source.plan(restored, ImportMode.MERGE, true, null).library)
        assertEquals(library, source.plan(library, ImportMode.MERGE, true, null).library)
        val replaced = source.plan(library, ImportMode.REPLACE, true, null).library
        assertEquals(library.bookmarks.map { it.browserPackage }, replaced.bookmarks.map { it.browserPackage })
        assertEquals(library.bookmarks.map { it.tagIds }, replaced.bookmarks.map { it.tagIds })
        val oneAccount = LibrarySnapshot(listOf(work), library.tags, library.folders)
        val restoredProfiles = source.plan(oneAccount, ImportMode.REPLACE, true, null).library.bookmarks
        assertEquals(work.tagIds, restoredProfiles.single { it.id == work.id }.tagIds)
        assertTrue(restoredProfiles.filterNot { it.id == work.id }.all { it.tagIds.isEmpty() })
    }

    @Test fun nativeHtmlRetainsPreviouslyAbbreviatedAndWhitespaceDistinctDirectoryNames() {
        val names = listOf("Home  office", "Home office", "Very long…aa88bb99cc00")
        val folders = names.mapIndexed { index, name -> BookmarkFolder("d$index", name) }
        val links = folders.map { BookmarkEntry(bookmarkId = work.id, folderId = it.id) }
        val item = work.copy(title = "One  two", folderId = folders.first().id)
        val restored = BookmarkHtmlCodec.decode(BookmarkHtmlCodec.encode(listOf(item), folders, links))
        assertEquals(names, restored.folders.map { it.name })
        assertEquals(3, restored.entries.map { it.folderId }.toSet().size)
        assertEquals(item.title, restored.items.single().title)
    }

    @Test fun repeatedPlainBrowserFileKeepsAllLinksAndDoesNotMultiplyThemOnAnotherMerge() {
        val link = "<DT><A HREF='https://example.test/'>Same</A>"
        val bytes = "<DL><DT><H3>One</H3><DL>$link$link</DL><DT><H3>Two</H3><DL>$link</DL></DL>".toByteArray()
        fun prepare(now: Long) = PreparedImport("html", TransferFormat.BOOKMARKS_HTML,
            BookmarkHtmlCodec.decode(bytes, now), emptyMap())
        val first = prepare(111).plan(LibrarySnapshot(), ImportMode.MERGE, true, null)
        assertEquals(1, first.incoming.size)
        assertEquals(3, first.addedEntries)
        assertEquals(listOf("One", "Two"), first.previewNames())
        val stored = BookmarkCodec.decodeLibrary(BookmarkCodec.encode(first.library))
        assertEquals(stored, prepare(222).plan(stored, ImportMode.MERGE, true, null).library)
    }

    @Test fun htmlIdsAreUntrustedAndCannotRetargetPinnedLinksOrDropRepeatedAnchors() {
        val link = "<DT><A HREF='https://other.test/' DATA-WS-ID='work' DATA-WS-ENTRY='w1'>Another</A>"
        val parsed = BookmarkHtmlCodec.decode("<DL>$link$link</DL>".toByteArray())
        val source = PreparedImport("html", TransferFormat.BOOKMARKS_HTML, parsed, emptyMap())
        val merged = source.plan(library, ImportMode.MERGE, true, null)
        val created = merged.incoming.single()
        assertNotEquals(work.id, created.id)
        assertNull(created.browserPackage)
        assertEquals(work, merged.library.bookmarks.single { it.id == work.id })
        assertEquals(2, merged.entries.filter { it.bookmarkId == created.id }.map { it.entryId }.toSet().size)
        assertEquals(merged.library, source.plan(merged.library, ImportMode.MERGE, true, null).library)
        assertNotEquals(work.id, source.plan(library, ImportMode.REPLACE, true, null).incoming.single().id)
    }

    @Test fun aV7BackupLargerThanTheLegacyLimitCanStillRestoreIntoAnEmptyOrExistingLibrary() {
        val tags = List(1000) { BookmarkTag(name = "Tag $it") }
        val ids = tags.mapTo(linkedSetOf()) { it.id }
        val items = List(112) { bare.copy(id = "web$it", tagIds = ids) }
        val source = LibrarySnapshot(items, tags)
        val size = BookmarkCodec.encode(source).toByteArray().size
        assertTrue(size > BookmarkCodec.MAX_JSON_BYTES && size < BookmarkCodec.MAX_LIBRARY_BYTES)
        val archive = temporary.newFile()
        BackupArchive.write(archive, items, AppearancePreferences(), emptyMap(), "test", 0, tags)
        val parsed = BackupArchive.read(archive, temporary.newFolder()).first
        val zip = PreparedImport("zip", TransferFormat.BACKUP_ZIP, parsed, emptyMap())
        val replacement = zip.plan(library, ImportMode.REPLACE, false, null)
        assertFalse(replacement.exceedsSizeLimit())
        assertEquals(source, replacement.library)
        assertFalse(zip.plan(LibrarySnapshot(), ImportMode.MERGE, false, null).exceedsSizeLimit())
    }

    @Test fun placementBudgetAndExpansionAreCheckedEvenForASingleBody() {
        val link = "<DT><A HREF='https://example.test/'>Same</A>"
        assertThrows(IllegalArgumentException::class.java) {
            BookmarkHtmlCodec.decode(("<DL>" + link.repeat(LibraryEntries.MAX_ENTRIES + 1) + "</DL>").toByteArray())
        }
        val item = bare.copy(url = "https://example.test/" + "a".repeat(8000))
        val placements = List(600) { BookmarkEntry("id$it", item.id, sortOrder = it) }
        assertThrows(IllegalArgumentException::class.java) {
            BookmarkHtmlCodec.encode(listOf(item), entries = placements)
        }
        assertFalse(ImportPreview(TransferFormat.BACKUP_ZIP, 1, 0, 1, 0, 1, false,
            mergedEntryCount = LibraryEntries.MAX_ENTRIES + 1).canMerge)
    }
}
