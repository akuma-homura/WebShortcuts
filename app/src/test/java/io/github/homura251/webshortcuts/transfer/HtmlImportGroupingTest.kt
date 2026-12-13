package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.LibraryTags
import org.junit.Assert.*
import org.junit.Test

class HtmlImportGroupingTest {
    @Test fun longNamesWithTheSamePrefixRemainDistinctAndStableIgnoringCase() {
        val first = "A".repeat(80) + " first"
        val second = "A".repeat(80) + " second"
        val grouping = HtmlImportGrouping()
        val firstId = grouping.tagId(grouping.child(null, first), "https://one.test/")
        val secondId = grouping.tagId(grouping.child(null, second), "https://two.test/")
        assertNotEquals(firstId, secondId)
        assertEquals(firstId, grouping.tagId(grouping.child(null, first.lowercase()), "https://other.test/"))
        val tags = grouping.tags()
        assertEquals(2, tags.map { it.name }.distinct().size)
        tags.forEach { assertEquals(it.name, LibraryTags.name(it.name)); assertTrue(it.name.length <= 40) }
        val repeated = HtmlImportGrouping()
        assertEquals(firstId, repeated.tagId(repeated.child(null, first), "https://one.test/"))
        assertEquals(tags.first(), repeated.tags().single())
    }

    @Test fun naturalNamesCannotCollideWithShortenedNamesRegardlessOfInputOrder() {
        val longName = "Folder".repeat(20)
        val initial = HtmlImportGrouping()
        val longId = initial.tagId(initial.child(null, longName), "https://long.test/")
        val literalName = initial.tags().single().name
        fun grouped(reverse: Boolean): Map<String, String> {
            val grouping = HtmlImportGrouping()
            (if (reverse) listOf(literalName, longName) else listOf(longName, literalName)).forEach { name ->
                grouping.tagId(grouping.child(null, name), "https://site.test/")
            }
            return grouping.tags().associate { it.id to it.name }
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
        val workId = grouping.tagId(grouping.child(work, "文档"), "https://work.test/")
        val personalId = grouping.tagId(grouping.child(personal, "文档"), "https://personal.test/")
        assertNotEquals(workId, personalId)
        assertEquals(listOf("工作 / 文档", "个人 / 文档"), grouping.tags().map { it.name })
        grouping.tagId(grouping.child(null, "😀".repeat(30)), "https://emoji.test/")
        val name = grouping.tags().last().name
        assertTrue(name.length <= 40)
        assertEquals(name, name.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8))
    }

    @Test fun namesSanitizeControlsAndDeepPathsKeepBoundedState() {
        val grouping = HtmlImportGrouping()
        val clean = grouping.child(null, "  Work\n \t\u0001 Docs  ")
        grouping.tagId(clean, "https://docs.test/")
        assertEquals("Work Docs", grouping.tags().single().name)
        var path: HtmlImportGrouping.FolderPath? = null
        repeat(1000) { path = grouping.child(path, "Folder $it") }
        assertTrue(path!!.prefix.length <= 40)
        assertEquals(64, path!!.fingerprint.length)
        grouping.tagId(path, "https://deep.test/")
        assertTrue(grouping.tags().last().name.length <= 40)
    }

    @Test fun longHostnamesAreNotTruncatedIntoTheSameGroup() {
        val grouping = HtmlImportGrouping()
        val prefix = "a".repeat(50)
        grouping.tagId(null, "https://$prefix.one.example/")
        grouping.tagId(null, "https://$prefix.two.example/")
        assertEquals(2, grouping.tags().map { it.name }.toSet().size)
        assertTrue(grouping.tags().all { it.name.length <= 40 })
    }
}
