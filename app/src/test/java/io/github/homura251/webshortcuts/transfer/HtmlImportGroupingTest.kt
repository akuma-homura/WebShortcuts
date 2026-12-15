package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.LibraryFolders
import org.junit.Assert.*
import org.junit.Test

class HtmlImportGroupingTest {
    @Test fun longNamesWithTheSamePrefixRemainDistinctAndStableIgnoringCase() {
        val first = "A".repeat(80) + " first"
        val second = "A".repeat(80) + " second"
        val grouping = HtmlImportGrouping()
        val firstId = grouping.folderId(grouping.child(null, first), "https://one.test/")
        val secondId = grouping.folderId(grouping.child(null, second), "https://two.test/")
        assertNotEquals(firstId, secondId)
        assertEquals(firstId, grouping.folderId(grouping.child(null, first.lowercase()), "https://other.test/"))
        val folders = grouping.folders()
        assertEquals(2, folders.map { it.name }.distinct().size)
        folders.forEach { assertEquals(it.name, LibraryFolders.name(it.name)); assertTrue(it.name.length <= 40) }
        val repeated = HtmlImportGrouping()
        assertEquals(firstId, repeated.folderId(repeated.child(null, first), "https://one.test/"))
        assertEquals(folders.first(), repeated.folders().single())
    }

    @Test fun naturalNamesCannotCollideWithShortenedNamesRegardlessOfInputOrder() {
        val longName = "Folder".repeat(20)
        val initial = HtmlImportGrouping()
        val longId = initial.folderId(initial.child(null, longName), "https://long.test/")
        val literalName = initial.folders().single().name
        fun grouped(reverse: Boolean): Map<String, String> {
            val grouping = HtmlImportGrouping()
            (if (reverse) listOf(literalName, longName) else listOf(longName, literalName)).forEach { name ->
                grouping.folderId(grouping.child(null, name), "https://site.test/")
            }
            return grouping.folders().associate { it.id to it.name }
        }
        val first = grouped(false)
        assertEquals(2, first.values.toSet().size)
        assertTrue(literalName in first.values)
        assertEquals(literalName, first.getValue(longId))
        assertEquals(first, grouped(true))
    }

    @Test fun fullPathsDisambiguateSameNamedFoldersAndKeepUnicodeNamesWellFormed() {
        val grouping = HtmlImportGrouping()
        val work = grouping.child(null, "工作")
        val personal = grouping.child(null, "个人")
        val workId = grouping.folderId(grouping.child(work, "文档"), "https://work.test/")
        val personalId = grouping.folderId(grouping.child(personal, "文档"), "https://personal.test/")
        assertNotEquals(workId, personalId)
        assertEquals("工作 / 文档", LibraryFolders.path(grouping.folders(), workId))
        assertEquals("个人 / 文档", LibraryFolders.path(grouping.folders(), personalId))
        grouping.folderId(grouping.child(null, "😀".repeat(30)), "https://emoji.test/")
        val name = grouping.folders().last().name
        assertTrue(name.length <= 40)
        assertEquals(name, name.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8))
    }

    @Test fun namesSanitizeControlsAndDeepPathsKeepBoundedState() {
        val grouping = HtmlImportGrouping()
        val clean = grouping.child(null, "  Work\n \t\u0001 Docs  ")
        grouping.folderId(clean, "https://docs.test/")
        assertEquals("Work Docs", grouping.folders().single().name)
        var path: HtmlImportGrouping.FolderPath? = null
        repeat(1000) { path = grouping.child(path, "Folder $it") }
        assertTrue(path!!.name.length <= 40)
        assertEquals(36, path!!.id.length)
        grouping.folderId(path, "https://deep.test/")
        assertTrue(grouping.folders().last().name.length <= 40)
    }

    @Test fun longHostnamesAreNotTruncatedIntoTheSameGroup() {
        val grouping = HtmlImportGrouping()
        val prefix = "a".repeat(50)
        grouping.folderId(null, "https://$prefix.one.example/")
        grouping.folderId(null, "https://$prefix.two.example/")
        assertEquals(2, grouping.folders().map { it.name }.toSet().size)
        assertTrue(grouping.folders().all { it.name.length <= 40 })
    }
}
