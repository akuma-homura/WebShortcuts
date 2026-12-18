package io.github.homura251.webshortcuts.data

import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryFoldersTest {
    private val work = BookmarkFolder("work", "Work")
    private val personal = BookmarkFolder("personal", "Personal")
    private val docs = BookmarkFolder("docs", "Docs", work.id)
    private val otherDocs = BookmarkFolder("other-docs", "Docs", personal.id)
    private val folders = listOf(docs, work, otherDocs, personal)
    private val tag = BookmarkTag("work", "Work")
    private val item = BookmarkItem(id = "one", title = "Site", url = "https://site.test/",
        folderId = docs.id, tagIds = setOf(tag.id))

    @Test fun legacyTagsAndBindingsNeverBecomeFolders() {
        for (version in 4..5) {
            val json = """{"schemaVersion":$version,"tags":[{"id":"work","name":"Work"},
                {"id":"docs","name":"Work / Docs"},{"id":"empty","name":"Empty"}],
                "bookmarks":[{"id":"one","title":"Site","url":"https://site.test/",
                "tagIds":["work","docs"],"folderId":"work"}]}"""
            val library = BookmarkCodec.decodeLibrary(json)
            assertEquals(listOf(tag, BookmarkTag("docs", "Work / Docs"), BookmarkTag("empty", "Empty")), library.tags)
            assertEquals(setOf("work", "docs"), library.bookmarks.single().tagIds)
            assertTrue(library.folders.isEmpty())
            assertNull(library.bookmarks.single().folderId)
            assertEquals(library, BookmarkCodec.decodeLibrary(BookmarkCodec.encode(library)))
        }
    }

    @Test fun roundTripSeparatesIdenticalFolderAndTagIdsAndPreservesOutOfOrderAndEmptyFolders() {
        val unfiled = item.copy(id = "two", folderId = null)
        val untagged = item.copy(id = "three", tagIds = emptySet())
        val original = LibrarySnapshot(listOf(item, unfiled, untagged), listOf(tag), folders)
        val encoded = BookmarkCodec.encode(original)
        assertEquals(6, JSONObject(encoded).getInt("schemaVersion"))
        assertEquals(original, BookmarkCodec.decodeLibrary(encoded))
        assertEquals(listOf(untagged), LibraryTags.filter(original.bookmarks, original.tags, "", TagFilter(untagged = true)))
        assertEquals(mapOf(docs.id to 2), LibraryOrdering.folderCounts(original.bookmarks))
        assertEquals(mapOf(tag.id to 2), LibraryOrdering.tagCounts(original.bookmarks))
    }

    @Test fun pathsAndMatchingUseTheFullHierarchyAndExcludeUnrelatedSiblings() {
        val nested = BookmarkFolder("nested", "财务", docs.id)
        val tree = folders + nested
        assertEquals("Work / Docs / 财务", LibraryFolders.path(tree, nested.id))
        assertEquals("Personal / Docs", LibraryFolders.displayPaths(tree)[otherDocs.id])
        assertEquals(listOf(work, personal), LibraryFolders.children(tree, null))
        assertEquals(setOf(docs.id, nested.id), LibraryFolders.descendantIds(tree, work.id))
        assertEquals(setOf(work.id, docs.id, nested.id), LibraryFolders.matchingIds(tree, " Work "))
        assertEquals(setOf(docs.id, nested.id), LibraryFolders.matchingIds(tree, "work / DOCS"))
        assertEquals(setOf(docs.id, nested.id, otherDocs.id), LibraryFolders.matchingIds(tree, "Docs"))
        assertEquals(tree.map { it.id }.toSet(), LibraryFolders.matchingIds(tree, ""))
    }

    @Test fun malformedCatalogCyclesAndDanglingReferencesAreRejected() {
        val invalid = listOf(
            listOf(work, work.copy(name = "Other")),
            listOf(work, personal.copy(name = "WORK")),
            listOf(work, docs, otherDocs.copy(parentId = work.id)),
            listOf(docs),
            listOf(work.copy(parentId = work.id)),
            listOf(personal, work.copy(parentId = docs.id), docs),
            listOf(work.copy(name = " ")),
            listOf(work.copy(name = " trailing ")),
            listOf(work.copy(name = "bad\nname")),
            listOf(work.copy(name = "x".repeat(LibraryFolders.MAX_NAME + 1))),
            listOf(work.copy(id = "bad\u0000id")),
        )
        invalid.forEach { folders ->
            assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.encode(LibrarySnapshot(folders = folders)) }
        }
        val library = LibrarySnapshot(listOf(item), listOf(tag), folders)
        assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.encode(library.copy(folders = listOf(work))) }
        listOf("missing", " ", 42, true).forEach { value ->
            val json = JSONObject(BookmarkCodec.encode(library))
            json.getJSONArray("bookmarks").getJSONObject(0).put("folderId", value)
            assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.decodeLibrary(json.toString()) }
        }
        val json = JSONObject(BookmarkCodec.encode(library))
        json.getJSONArray("folders").getJSONObject(1).put("parentId", docs.id)
        assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.decodeLibrary(json.toString()) }
    }

    @Test fun maximumDepthDoesNotRequireRecursionOrKeepingAllUnboundedPaths() {
        val tree = List(LibraryFolders.MAX_FOLDERS) { index ->
            BookmarkFolder("id-$index", "Folder-$index-".padEnd(38, 'x') + "📁", if (index == 0) null else "id-${index - 1}")
        }
        val library = LibrarySnapshot(folders = tree.reversed())
        assertEquals(library, BookmarkCodec.decodeLibrary(BookmarkCodec.encode(library)))
        val paths = LibraryFolders.displayPaths(library.folders)
        assertEquals(tree.size, paths.size)
        assertTrue(paths.values.all { it.length <= 320 })
        val leaf = paths.getValue(tree.last().id)
        assertTrue(leaf.startsWith(tree.first().name + " / … / "))
        assertTrue(leaf.endsWith(tree.last().name))
        assertFalse(leaf.contains(tree[1000].name))
        assertEquals(tree.size - 1000, LibraryFolders.matchingIds(library.folders, tree[1000].name).size)
        assertEquals(tree.size - 1, LibraryFolders.descendantIds(tree, tree.first().id).size)
        assertThrows(IllegalArgumentException::class.java) {
            BookmarkCodec.encode(library.copy(folders = tree + BookmarkFolder(name = "Too many")))
        }
    }

    @Test fun folderOrderUsesDirectCountsAndNeverTagSorting() {
        val library = LibrarySnapshot(listOf(item, item.copy(id = "two", folderId = personal.id)), listOf(tag), folders)
        val prefs = LibrarySortPreferences(tags = TagSortField.MANUAL, folders = FolderSortField.COUNT,
            folderDirection = SortDirection.DESCENDING)
        assertEquals(listOf(docs, personal, work, otherDocs), LibraryOrdering.folders(library, prefs))
        assertEquals(listOf(docs, otherDocs, personal, work), LibraryOrdering.folders(library, LibrarySortPreferences(), Locale.US))
        assertEquals(folders, LibraryOrdering.folders(library, prefs.copy(folders = FolderSortField.MANUAL)))
    }
}
