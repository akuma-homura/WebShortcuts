package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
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

    @Test fun explicitTargetReusesLocalNameAndIdWithoutChangingTheSourceOrLosingOtherGroups() {
        val target = BookmarkTag("local-work", "WORK")
        val local = listOf(target)
        val selected = source.selectedImport(local, true, "  work  ")
        val docs = source.parsed.tags.single { it.name == "Docs" }
        assertEquals(listOf(target, docs), selected.tags)
        assertTrue(selected.items.all { it.tagIds == setOf(target.id, docs.id) })
        assertEquals(1, selected.duplicateCount)
        BookmarkCodec.validate(LibrarySnapshot(selected.items, selected.tags))

        val onlyTarget = source.selectedImport(local, false, "work")
        assertEquals(listOf(target), onlyTarget.tags)
        assertTrue(onlyTarget.items.all { it.tagIds == setOf(target.id) })
        assertSame(source.parsed, source.selectedImport(local, true, null))
        assertEquals(setOf(docs.id), source.parsed.items.last().tagIds)
        assertTrue(source.selectedImport(local, false, null).items.all { it.tagIds.isEmpty() })
    }

    @Test fun explicitTargetUpdatesAllMatchingAccountsOnceAndLeavesUnrelatedBookmarksAlone() {
        val one = BookmarkItem(title = "Local", url = "https://one.test/", browserPackage = "com.android.chrome")
        val two = one.copy(id = "second", browserPackage = "org.mozilla.firefox")
        val other = one.copy(id = "other", url = "https://other.test/")
        val local = LibrarySnapshot(listOf(one, two, other))
        val selected = source.selectedImport(local.tags, false, "  阅读  ")
        assertEquals("阅读", selected.tags.single().name)
        assertEquals(selected, source.selectedImport(local.tags, false, "阅读"))
        val merged = TagImport.merge(local, selected, source.format)
        assertEquals(1, merged.addedTags)
        assertEquals(1, merged.incoming.size)
        assertEquals(2, merged.updatedBookmarks)
        assertEquals(1, merged.updatedIncomingItems)
        assertTrue(merged.library.bookmarks.take(3).all { it.tagIds == setOf(selected.tags.single().id) })
        assertEquals(other, merged.retained.last())
        val repeated = source.copy(token = "other-session").selectedImport(merged.library.tags, false, "阅读")
        assertEquals(merged.library, TagImport.merge(merged.library, repeated, source.format).library)
    }

    @Test fun renamedAutomaticGroupCannotRedirectTheDestinationOrCreateDuplicateIds() {
        val renamed = source.parsed.tags.first().copy(name = "Private")
        val local = LibrarySnapshot(tags = listOf(renamed))
        val workTarget = source.selectedImport(local.tags, true, "Work")
        val merged = TagImport.merge(local, workTarget, source.format).library
        val work = merged.tags.single { it.name == "Work" }
        assertNotEquals(renamed.id, work.id)
        assertTrue(merged.bookmarks.all { work.id in it.tagIds && renamed.id !in it.tagIds })

        val privateTarget = source.selectedImport(local.tags, true, "Private")
        val replacement = LibrarySnapshot(privateTarget.items, privateTarget.tags)
        BookmarkCodec.validate(replacement)
        assertEquals(listOf("Private", "Work", "Docs"), replacement.tags.map { it.name })
        assertTrue(replacement.bookmarks.all { renamed.id in it.tagIds })
        val automatic = replacement.tags.single { it.name == "Work" }
        assertTrue(automatic.id in replacement.bookmarks.first().tagIds)
        assertFalse(automatic.id in replacement.bookmarks.last().tagIds)
    }

    @Test fun invalidNamesFailBeforeCommitAndZipOrEmptyHtmlNeverGainADestination() {
        listOf(" ", "a\nb", "x".repeat(41)).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { source.selectedImport(emptyList(), true, invalid) }
        }
        val zip = source.copy(format = TransferFormat.BACKUP_ZIP)
        assertSame(zip.parsed, zip.selectedImport(emptyList(), false, "Extra"))
        val empty = source.copy(parsed = ParsedImport(emptyList(), invalidCount = 1))
        assertSame(empty.parsed, empty.selectedImport(emptyList(), false, "Extra"))
    }

    @Test fun repeatedUrlPreflightCountsChangedAccountsWithoutExpandingAnOversizedCatalog() {
        val groups = List(2001) { BookmarkTag(name = "Group $it") }
        val item = source.parsed.items.first().copy(tagIds = groups.mapTo(mutableSetOf()) { it.id })
        val parsed = ParsedImport(listOf(item), tags = groups)
        val accounts = List(2000) { item.copy(id = "account-$it", tagIds = emptySet()) }
        val plan = TagImport.merge(LibrarySnapshot(accounts), parsed, source.format)
        assertEquals(2001, plan.addedTags)
        assertEquals(2000, plan.updatedBookmarks)
        assertEquals(1, plan.updatedIncomingItems)
        assertTrue(plan.mergeTooLarge)
        assertThrows(IllegalArgumentException::class.java) { plan.retained }
    }

    @Test fun preflightDoesNotDoubleCountTagsAlreadyPresentOnEachAccount() {
        val groups = List(1000) { BookmarkTag(name = "Group $it") }
        val item = source.parsed.items.first().copy(tagIds = groups.mapTo(mutableSetOf()) { it.id })
        val local = LibrarySnapshot(List(65) { item.copy(id = "account-$it") }, groups)
        assertTrue(BookmarkCodec.encode(local).toByteArray().size < BookmarkCodec.MAX_JSON_BYTES)
        val plan = TagImport.merge(local, ParsedImport(listOf(item), tags = groups), source.format)
        assertFalse(plan.mergeTooLarge)
        assertEquals(0, plan.updatedBookmarks)
        assertEquals(local, plan.library)
    }
}
