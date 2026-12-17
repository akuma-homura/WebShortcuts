package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import org.junit.Assert.*
import org.junit.Test

class ImportDestinationTest {
    private val source = PreparedImport(
        "session", TransferFormat.BOOKMARKS_HTML,
        BookmarkHtmlCodec.decode("""
            <DL><DT><H3>Work</H3><DL><DT><A HREF='https://one.test/'>One</A></DL>
            <DT><H3>Docs</H3><DL><DT><A HREF='https://one.test/'>Again</A>
            <DT><A HREF='https://two.test/'>Two</A></DL></DL>
        """.toByteArray()), emptyMap(),
    )

    @Test fun explicitTargetIsAParentOrDirectDestinationWithoutChangingTheSource() {
        val root = BookmarkFolder("root", "Existing")
        val target = BookmarkFolder("local-work", "WORK", root.id)
        val docs = BookmarkFolder("docs", "DOCS", target.id)
        val local = LibrarySnapshot(folders = listOf(root, target, docs))
        val selected = source.plan(local, ImportMode.MERGE, true, FolderDestination.Existing(target.id))
        assertEquals(listOf("Existing / WORK / Work", "Existing / WORK / DOCS"), selected.previewNames())
        assertEquals(docs.id, selected.incoming.last().folderId)
        assertEquals(4, selected.folders.size)
        assertEquals(0, source.parsed.duplicateCount)
        assertEquals(3, selected.entries.size)
        assertTrue(selected.incoming.all { it.tagIds.isEmpty() })
        BookmarkCodec.validate(selected.library)

        val onlyTarget = source.plan(local, ImportMode.MERGE, false, FolderDestination.New("  work  ", root.id))
        assertEquals(local.folders, onlyTarget.folders)
        assertTrue(onlyTarget.incoming.all { it.folderId == target.id })
        assertTrue(source.plan(local, ImportMode.REPLACE, false, null).incoming.all { it.folderId == null })
        assertEquals(listOf("Work", "Docs"), source.parsed.folders.map { it.name })
    }

    @Test fun existingAccountsKeepDistinctPositionsAndTagsEvenIfTargetIsNew() {
        val first = BookmarkItem(title = "Local", url = "https://one.test/", browserPackage = "com.android.chrome",
            folderId = "original", tagIds = setOf("a"))
        val second = first.copy(id = "second", browserPackage = "org.mozilla.firefox", folderId = null, tagIds = setOf("b"))
        val local = LibrarySnapshot(listOf(first, second), listOf(BookmarkTag("a", "阅读"), BookmarkTag("b", "Docs")),
            listOf(BookmarkFolder("original", "Work")))
        val target = FolderDestination.New("  阅读  ")
        val merged = source.plan(local, ImportMode.MERGE, true, target)
        assertEquals(local.tags, merged.tags)
        assertEquals(listOf(first, second), merged.retained)
        assertEquals(listOf("阅读 / Work", "阅读 / Docs"), merged.previewNames())
        assertEquals(4, merged.folders.size)
        assertEquals(listOf("One", "Again", "Two"), merged.incoming.map { it.title })
        assertTrue(merged.incoming.all { it.tagIds.isEmpty() })
        assertEquals(local.entries, merged.entries.take(local.entries.size))
        val again = source.plan(merged.library, ImportMode.MERGE, true, target)
        assertEquals(merged.library, again.library)
        val flat = source.plan(merged.library, ImportMode.MERGE, false, FolderDestination.New("Archive"))
        assertEquals(3, flat.addedEntries)
        assertEquals(merged.library.bookmarks, flat.library.bookmarks)
        assertEquals(listOf("Archive"), flat.previewNames())
        assertEquals(flat.library, source.plan(flat.library, ImportMode.MERGE, false, FolderDestination.New("Archive")).library)
        val replacement = source.plan(local, ImportMode.REPLACE, false, null)
        assertEquals(local.tags, replacement.tags)
        assertEquals(local.folders, replacement.folders)
        assertEquals(setOf("a", "b"), replacement.incoming.first().tagIds)
        assertNull(replacement.incoming.first().folderId)
        assertTrue(replacement.incoming.last().tagIds.isEmpty())
        BookmarkCodec.validate(replacement.library)
    }

    @Test fun renamedAutomaticGroupCannotRedirectTheDestinationOrCreateDuplicateIds() {
        val first = source.plan(LibrarySnapshot(), ImportMode.MERGE, true, null)
        val renamed = first.folders.first().copy(name = "Private")
        val local = LibrarySnapshot(folders = listOf(renamed))
        val automatic = source.plan(local, ImportMode.MERGE, true, null)
        assertNotEquals(renamed.id, automatic.incoming.first().folderId)
        assertEquals(listOf("Work", "Docs"), automatic.previewNames())
        val replacement = source.plan(local, ImportMode.REPLACE, true, FolderDestination.Existing(renamed.id))
        BookmarkCodec.validate(replacement.library)
        assertEquals(listOf("Private / Work", "Private / Docs"), replacement.previewNames())
    }

    @Test fun invalidNamesOrMissingTargetsFailAndZipOrEmptyHtmlNeverGainADestination() {
        val local = LibrarySnapshot()
        listOf(" ", "a\nb", "x".repeat(41)).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                source.plan(local, ImportMode.MERGE, true, FolderDestination.New(invalid))
            }
        }
        val stale = FolderDestination.Existing("missing")
        assertThrows(IllegalArgumentException::class.java) { source.plan(local, ImportMode.MERGE, true, stale) }
        val zip = source.copy(format = TransferFormat.BACKUP_ZIP)
        assertEquals(zip.parsed.folders, zip.plan(local, ImportMode.REPLACE, false, stale).folders)
        val empty = source.copy(parsed = ParsedImport(emptyList(), invalidCount = 1))
        assertEquals(local, empty.plan(local, ImportMode.MERGE, true, stale).library)
    }

    @Test fun zipMergeResolvesArbitrarilyOrderedParentsAndSeparatesLabelsFromFolderIds() {
        val tags = listOf(BookmarkTag("root", "Work"))
        val home = BookmarkFolder("root", "Old name")
        val staff = BookmarkFolder("local-staff", "Staff", home.id)
        val staffElsewhere = BookmarkFolder("other", "Staff")
        val item = BookmarkItem(id = "same", title = "Existing", url = "https://one.test/", folderId = staffElsewhere.id)
        val local = LibrarySnapshot(listOf(item), tags, listOf(home, staff, staffElsewhere))
        val parent = home.copy(name = "Different")
        val child = BookmarkFolder("staff", "STAFF", parent.id)
        val leaf = BookmarkFolder("leaf", "Docs", child.id)
        val empty = BookmarkFolder("empty", "Staff", leaf.id)
        val incoming = item.copy(id = "new", folderId = leaf.id)
        val duplicate = item.copy(folderId = child.id, tagIds = setOf("root"))
        val source = PreparedImport("zip", TransferFormat.BACKUP_ZIP,
            ParsedImport(listOf(incoming, duplicate), tags = tags, folders = listOf(empty, leaf, child, parent)), emptyMap())
        val merged = source.plan(local, ImportMode.MERGE, false, null)
        assertEquals(1, merged.updatedBookmarks)
        assertEquals(setOf("root"), merged.retained.single().tagIds)
        assertEquals(staffElsewhere.id, merged.retained.single().folderId)
        assertEquals("Old name / Staff / Docs", LibraryFolders.path(merged.folders, merged.incoming.single().folderId!!))
        assertEquals(5, merged.folders.size)
        assertTrue(empty in merged.folders)
        BookmarkCodec.validate(merged.library)
        assertEquals(merged.library, source.plan(merged.library, ImportMode.MERGE, false, null).library)
        assertEquals(source.parsed.folders, source.plan(local, ImportMode.REPLACE, true, null).folders)
    }

    @Test fun zipMergePreservesManualOrderWhenADescendantPrecedesItsRoot() {
        val parent = BookmarkFolder("parent", "Last")
        val child = BookmarkFolder("child", "Child", parent.id)
        val first = BookmarkFolder("first", "First")
        val folders = listOf(child, first, parent)
        val item = BookmarkItem(id = "same", title = "Site", url = "https://one.test/", folderId = child.id)
        val zip = PreparedImport("zip", TransferFormat.BACKUP_ZIP,
            ParsedImport(listOf(item), folders = folders), emptyMap())
        val local = LibrarySnapshot(folders = listOf(BookmarkFolder("local", "Existing")))
        val merged = zip.plan(local, ImportMode.MERGE, false, null).library
        assertEquals(local.folders + folders, merged.folders)
        assertEquals(listOf(item), merged.bookmarks)
        assertEquals(merged, zip.plan(merged, ImportMode.MERGE, false, null).library)
    }

    @Test fun folderLimitCanBeRecoveredByTurningOffGroupingWithoutReparsing() {
        val folders = List(LibraryFolders.MAX_FOLDERS + 1) { index ->
            BookmarkFolder("f$index", "Folder $index", if (index == 0) null else "f${index - 1}")
        }
        val item = source.parsed.items.first().copy(folderId = folders.last().id)
        val prepared = source.copy(parsed = ParsedImport(listOf(item), folders = folders))
        val grouped = prepared.plan(LibrarySnapshot(), ImportMode.MERGE, true, null)
        assertEquals(folders.size, grouped.folders.size)
        assertTrue(grouped.previewNames().isEmpty())
        assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.validate(grouped.library) }
        val flat = prepared.plan(LibrarySnapshot(), ImportMode.MERGE, false, FolderDestination.New("Archive"))
        assertEquals("Archive", flat.folders.single().name)
        assertEquals(flat.folders.single().id, flat.incoming.single().folderId)
        BookmarkCodec.validate(flat.library)
    }

    @Test fun exactSizeCheckRejectsOversizedMetadataAndDoesNotCountExistingTagsTwice() {
        val groups = List(1000) { BookmarkTag(name = "Group $it") }
        val item = source.parsed.items.first().copy(folderId = null, tagIds = groups.mapTo(mutableSetOf()) { it.id })
        val local = LibrarySnapshot(List(65) { item.copy(id = "account-$it") }, groups)
        val backup = PreparedImport("zip", TransferFormat.BACKUP_ZIP, ParsedImport(local.bookmarks, tags = groups), emptyMap())
        val plan = backup.plan(local, ImportMode.MERGE, false, null)
        assertFalse(plan.exceedsSizeLimit())
        assertEquals(0, plan.updatedBookmarks)
        assertEquals(local, plan.library)
        val extras = local.bookmarks.map { it.copy(id = "extra-${it.id}") }
        val larger = backup.copy(parsed = ParsedImport(extras, tags = groups))
        assertTrue(larger.plan(local, ImportMode.MERGE, false, null).exceedsSizeLimit())
        assertFalse(larger.plan(local, ImportMode.REPLACE, false, null).exceedsSizeLimit())
    }
}
