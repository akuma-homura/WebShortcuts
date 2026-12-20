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
        tagIds = setOf(tag.id))
    private val entry = FolderEntry("entry", item.id, docs.id, 0)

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
            assertEquals(library.bookmarks, library.unfiled())
            assertEquals(library, BookmarkCodec.decodeLibrary(BookmarkCodec.encode(library)))
        }
    }

    @Test fun roundTripSeparatesIdenticalFolderAndTagIdsAndPreservesOutOfOrderAndEmptyFolders() {
        val unfiled = item.copy(id = "two")
        val untagged = item.copy(id = "three", tagIds = emptySet())
        val original = LibrarySnapshot(listOf(item, unfiled, untagged), listOf(tag), folders,
            listOf(entry, FolderEntry("entry2", untagged.id, docs.id, 1), entry.copy(entryId = "copy", position = 2)))
        val encoded = BookmarkCodec.encode(original)
        assertEquals(7, JSONObject(encoded).getInt("schemaVersion"))
        assertFalse(JSONObject(encoded).getJSONArray("bookmarks").getJSONObject(0).has("folderId"))
        assertEquals(listOf(unfiled), original.unfiled())
        assertEquals(original, BookmarkCodec.decodeLibrary(encoded))
        assertEquals(listOf(untagged), LibraryTags.filter(original.bookmarks, original.tags, "", TagFilter(untagged = true)))
        assertEquals(mapOf(docs.id to 3), LibraryOrdering.folderCounts(original.entries))
        assertEquals(mapOf(tag.id to 2), LibraryOrdering.tagCounts(original.bookmarks))
    }

    @Test fun schemaSixUpgradeIsDeterministicAndRetainsIndependentPerFolderOrder() {
        val old = """{"schemaVersion":6,"tags":[{"id":"t","name":"Keep"}],
            "folders":[{"id":"x","name":"Work"},{"id":"y","name":"Docs","parentId":"x"}],
            "bookmarks":[
            {"id":"b","url":"https://same.test/","tagIds":["t"],"folderId":"y","createdAt":34},
            {"id":"a","url":"https://same.test/","tagIds":[],"folderId":"x"},
            {"id":"d","url":"https://four.test/","tagIds":["t"],"folderId":null},
            {"id":"c","url":"https://three.test/","tagIds":[],"folderId":"y"}]}"""
        val library = BookmarkCodec.decodeLibrary(old)
        assertEquals(library, BookmarkCodec.decodeLibrary(old))
        assertEquals(library, BookmarkCodec.decodeLibrary(BookmarkCodec.encode(library)))
        assertEquals(listOf("b", "a", "d", "c"), library.bookmarks.map { it.id })
        assertEquals(listOf("b", "c"), library.entriesIn("y").map { it.bookmarkId })
        assertEquals(listOf(0, 0, 1), library.entries.map { it.position })
        assertEquals(34L, library.entries.first().createdAt)
        assertEquals(3, library.entries.map { java.util.UUID.fromString(it.entryId) }.toSet().size)
        assertEquals("d", library.unfiled().single().id)
        assertEquals(setOf("t"), library.bookmarks.first().tagIds)
        assertEquals(listOf("x", "y"), LibraryFolders.ancestors(library.folders, "y").map { it.id })
    }

    @Test fun invalidAndAmbiguousPlacementsFailClosed() {
        val library = LibrarySnapshot(listOf(item), listOf(tag), folders, listOf(entry))
        listOf(entry.copy(entryId = " "), entry.copy(position = -1), entry.copy(createdAt = -1L),
            entry.copy(folderId = "gone"), entry.copy(bookmarkId = "gone")).forEach { broken ->
            assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.encode(library.copy(entries = listOf(broken))) }
        }
        listOf(entry.copy(position = 1), entry.copy(entryId = "copy")).forEach {
            assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.encode(library.copy(entries = listOf(entry, it))) }
        }
        listOf("position" to 1.5, "position" to 4294967296L, "position" to "1", "createdAt" to false,
            "bookmarkId" to JSONObject.NULL, "entryId" to 56).forEach { (key, value) ->
            val json = JSONObject(BookmarkCodec.encode(library))
            json.getJSONArray("entries").getJSONObject(0).put(key, value)
            assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.decodeLibrary(json.toString()) }
        }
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
        val library = LibrarySnapshot(listOf(item), listOf(tag), folders, listOf(entry))
        assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.encode(library.copy(folders = listOf(work))) }
        listOf("missing", " ", 42, true).forEach { value ->
            val json = JSONObject(BookmarkCodec.encode(library))
            json.getJSONArray("entries").getJSONObject(0).put("folderId", value)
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
        val library = LibrarySnapshot(listOf(item, item.copy(id = "two")), listOf(tag), folders,
            listOf(entry, FolderEntry("second", "two", personal.id, 0)))
        val prefs = LibrarySortPreferences(tags = TagSortField.MANUAL, folders = FolderSortField.COUNT,
            folderDirection = SortDirection.DESCENDING)
        assertEquals(listOf(docs, personal, work, otherDocs), LibraryOrdering.folders(library, prefs))
        assertEquals(listOf(docs, otherDocs, personal, work), LibraryOrdering.folders(library, LibrarySortPreferences(), Locale.US))
        assertEquals(folders, LibraryOrdering.folders(library, prefs.copy(folders = FolderSortField.MANUAL)))
    }
}
