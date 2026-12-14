package io.github.homura251.webshortcuts.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryFoldersTest {
    private val folder = BookmarkFolder("a", "Work")
    private val child = BookmarkFolder("b", "Docs", "a")
    private val entry = BookmarkItem("id", "Test", "https://example.test/", folderId = "b")

    @Test fun schemaFiveAndSixReadTheSameIdentityAndDowngradeWhenFlat() {
        val old = LibrarySnapshot(listOf(entry.copy(folderId = null)))
        val flattened = BookmarkCodec.encode(old)
        assertEquals(5, JSONObject(flattened).getInt("schemaVersion"))
        assertEquals(old, BookmarkCodec.decodeLibrary(flattened))
        val stored = LibrarySnapshot(listOf(entry), folders = listOf(child, folder))
        val encoded = BookmarkCodec.encode(stored)
        assertEquals(6, JSONObject(encoded).getInt("schemaVersion"))
        assertEquals(stored, BookmarkCodec.decodeLibrary(encoded))
        val damaged = JSONObject(encoded).apply {
            getJSONArray("folders").getJSONObject(1).put("parentId", "b")
        }
        assertThrows(IllegalArgumentException::class.java) { BookmarkCodec.decodeLibrary(damaged.toString()) }
    }

    @Test fun rejectOrphansCyclesDuplicateSiblingsAndExcessiveDepth() {
        fun invalid(folders: List<BookmarkFolder>) {
            assertThrows(IllegalArgumentException::class.java) {
                BookmarkCodec.encode(LibrarySnapshot(listOf(entry), folders = folders))
            }
        }
        invalid(listOf(folder))
        invalid(listOf(child))
        invalid(listOf(folder.copy(parentId = "b"), child))
        invalid(listOf(folder, child, folder.copy(id = "c", name = "WORK")))
        invalid(listOf(folder, child) + (1..LibraryFolders.MAX_DEPTH).map {
            BookmarkFolder("f$it", "nested", if (it == 1) "b" else "f${it - 1}")
        })
    }
}
