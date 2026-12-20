package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.FolderEntry
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class BookmarkHtmlCodecTest {
    @Test fun folderGroupsPreserveValidLinksWhileInvalidSchemesAndDuplicatesAreCounted() {
        val result = parse("""<DT><H3>Folder</H3><DL><p>
            <DT><A HREF="HTTPS://EXAMPLE.COM:443">First</A>
            <DT><A HREF="https://example.com/">Duplicate</A>
            <DT><A HREF="https://example.com/path?q=1#section">独立页面</A>
            <DT><A HREF="javascript:alert(1)">Script</A>
            <DT><A HREF="file:///private/file">File</A>
            <DT><A HREF="relative/path">Relative</A></DL>""")
        assertEquals(listOf("First", "独立页面"), result.items.map { it.title })
        assertEquals(1, result.duplicateCount)
        assertEquals(3, result.invalidCount)
        assertEquals("https://example.com/", result.items.first().url)
        assertEquals(2, result.items.map { it.id }.toSet().size)
        assertTrue(result.items.all { it.autoImagePath == null && it.lastFetchedAt == null })
        assertEquals(listOf("Folder"), result.folders.map { it.name })
        assertTrue(result.tags.isEmpty())
        assertTrue(result.items.all { it.tagIds.isEmpty() })
        assertEquals(listOf(0, 1, 2), result.entries.map { it.position })
        assertEquals(listOf(result.items[0].id, result.items[0].id, result.items[1].id), result.entries.map { it.bookmarkId })
        assertTrue(result.entries.all { it.folderId == result.folders.single().id })
    }

    @Test fun nestedFolderPathsSurviveOmittedDtClosingTagsWithoutLeakingToSiblings() {
        val result = parse("""
            <DT><H3>工作</H3><DL><p>
              <DT><A HREF='https://work.test/'>工作首页</A>
              <DT><H3><B>文档</B> &amp; 参考</H3><DL><p>
                <DT><A HREF='https://docs.test/'><EM>文档</EM> 首页</A>
              </DL><p>
              <DT><A HREF='https://after.test/'>目录之后</A>
            </DL><p>
            <DT><H3>阅读</H3><DL><p><DT><A HREF='https://reading.test/'>阅读</A></DL><p>
            <DT><A HREF='https://root.test/'>根目录</A>
        """)
        assertEquals(listOf("工作", "文档 & 参考", "阅读", "root.test"), result.folders.map { it.name })
        assertEquals("工作", folderPath(result, "工作首页"))
        assertEquals("工作 / 文档 & 参考", folderPath(result, "文档 首页"))
        assertEquals("工作", folderPath(result, "目录之后"))
        assertEquals("阅读", folderPath(result, "阅读"))
        assertEquals("root.test", folderPath(result, "根目录"))
    }

    @Test fun foldersAlsoWorkWhenDtClosesBeforeTheChildList() {
        val result = parse("""
            <DT><H3>Work</H3></DT><DL>
              <DT><H3>Docs</H3></DT><DL><DT><A HREF='https://docs.test/'>Docs</A></DT></DL>
              <DT><A HREF='https://work.test/'>Work</A></DT>
            </DL>
            <DT><A HREF='https://root.test/'>Root</A></DT>
        """)
        assertEquals("Work / Docs", folderPath(result, "Docs"))
        assertEquals("Work", folderPath(result, "Work"))
        assertEquals("root.test", folderPath(result, "Root"))
    }

    @Test fun duplicateUrlsPreserveTheFirstValidBookmarkAndEveryPlacement() {
        val result = parse("""
            <DT><H3>Work</H3><DL><DT><A HREF='https://example.com/' ADD_DATE='7'>First</A></DL>
            <DT><H3>Reference</H3><DL><DT><A HREF='HTTPS://EXAMPLE.COM:443'>Other title</A></DL>
            <DT><H3>work</H3><DL><DT><A HREF='https://example.com/'>Again</A></DL>
            <DT><A HREF='https://example.com/'>Root duplicate</A>
        """)
        assertEquals(1, result.items.size)
        assertEquals(3, result.duplicateCount)
        assertEquals("First", result.items.single().title)
        assertEquals(7000, result.items.single().createdAt)
        assertEquals("Work", folderPath(result, "First"))
        assertEquals(listOf("Work", "Reference", "example.com"), result.folders.map { it.name })
        assertEquals(listOf("Work", "Reference", "Work", "example.com"),
            result.entries.map { LibraryFolders.path(result.folders, it.folderId) })
        assertEquals(listOf(0, 0, 1, 0), result.entries.map { it.position })
        assertEquals(4, result.entries.map { it.entryId }.distinct().size)
    }

    @Test fun rootLinksUseNormalizedHostsWithSubdomainsAndPrivateAddressesPreserved() {
        val result = parse("""
            <DT><A HREF='HTTPS://WWW.EXAMPLE.COM.:443/one'>One</A>
            <DT><A HREF='http://example.com:8080/two'>Two</A>
            <DT><A HREF='https://docs.example.com/'>Docs</A>
            <DT><A HREF='https://例子.测试/'>Unicode</A>
            <DT><A HREF='http://localhost:8080/'>Local</A>
            <DT><A HREF='https://local.1:8443/'>Numeric local domain</A>
            <DT><A HREF='http://192.168.1.2/'>IPv4</A>
            <DT><A HREF='http://[::1]:8080/'>IPv6</A>
        """)
        assertEquals("example.com", folderPath(result, "One"))
        assertEquals("example.com", folderPath(result, "Two"))
        assertEquals("docs.example.com", folderPath(result, "Docs"))
        assertEquals("xn--fsqu00a.xn--0zwm56d", folderPath(result, "Unicode"))
        assertEquals("localhost", folderPath(result, "Local"))
        assertEquals("local.1", folderPath(result, "Numeric local domain"))
        assertEquals("192.168.1.2", folderPath(result, "IPv4"))
        assertEquals("[::1]", folderPath(result, "IPv6"))
        assertEquals(7, result.folders.size)
    }

    @Test fun emptyAndInvalidOnlyFoldersSurviveAndBlankFolderUsesItsParent() {
        val result = parse("""
            <DT><H3>Empty</H3><DL></DL>
            <DT><H3>Invalid</H3><DL><DT><A HREF='javascript:alert(1)'>Invalid</A></DL>
            <DT><H3> Parent </H3><DL><DT><H3>  </H3><DL>
              <DT><A HREF='https://good.test/'>Good</A></DL></DL>
        """)
        assertEquals(1, result.invalidCount)
        assertEquals(listOf("Empty", "Invalid", "Parent"), result.folders.map { it.name })
        assertEquals("Parent", folderPath(result, "Good"))
    }

    @Test fun duplicateUrlsKeepAllPathsForCapacityChecksWithoutDuplicatingMetadata() {
        val result = parse((0..2000).joinToString("") {
            "<DT><H3>Group $it</H3><DL><DT><A HREF='https://example.com/'>Site</A></DL>"
        })
        assertEquals(1, result.items.size)
        assertEquals(2000, result.duplicateCount)
        assertEquals(2001, result.folders.size)
        assertEquals(result.folders.map { it.id }, result.entries.map { it.folderId })
        assertTrue(result.entries.all { it.bookmarkId == result.items.single().id })
        assertTrue(result.items.single().tagIds.isEmpty())
    }

    @Test fun deepFoldersAndInlineMarkupDoNotRetainOrLeakClosedFolderScopes() {
        val folders = (0 until 1000).joinToString("") { "<DT><H3>Folder $it</H3><DL>" }
        val inline = "<SPAN>".repeat(1000) + "Deep" + "</SPAN>".repeat(1000)
        val result = parse(folders + "<DT><A HREF='https://deep.test/'>$inline</A>" + "</DL>".repeat(1000) +
            "<DT><A HREF='https://root.test/'>Root</A>")
        assertEquals(2, result.items.size)
        assertEquals(1001, result.folders.size)
        assertTrue(folderPath(result, "Deep").startsWith("Folder 0 / Folder 1"))
        assertTrue(result.folders.all { it.name.length <= 40 })
        assertEquals("root.test", folderPath(result, "Root"))
    }

    @Test fun exportedMarkupEscapesContentAndRoundTripsUnicodeUrlsAndDates() {
        val item = BookmarkItem(title = "中文 <标题> & \"引号\"", url = "https://example.com/?a=1&b=%22#part",
            createdAt = 1_700_000_000_000, updatedAt = 1_700_000_005_000)
        val bytes = BookmarkHtmlCodec.encode(listOf(item))
        assertTrue(bytes.toString(Charsets.UTF_8).contains("&lt;标题&gt; &amp; &quot;"))
        val restored = BookmarkHtmlCodec.decode(bytes).items.single()
        assertEquals(item.title, restored.title)
        assertEquals(item.url, restored.url)
        assertEquals(item.createdAt, restored.createdAt)
        assertEquals(item.updatedAt, restored.updatedAt)
    }

    @Test fun declaredLegacyCharsetAndUnicodeBomAreRespected() {
        val html = "<!DOCTYPE NETSCAPE-Bookmark-file-1><META charset=GB18030><DL><DT><A HREF=\"https://example.com/\">开发文档</A></DL>"
        assertEquals("开发文档", BookmarkHtmlCodec.decode(html.toByteArray(Charset.forName("GB18030"))).items.single().title)
        val utf16 = "\uFEFF" + html.replace("GB18030", "UTF-8")
        assertEquals("开发文档", BookmarkHtmlCodec.decode(utf16.toByteArray(Charsets.UTF_16LE)).items.single().title)
    }

    @Test fun namesUseStorageLimitAndEmptyTitlesFallBackToTheHost() {
        val result = parse("<DT><A HREF=\"https://a.test/\">${"名".repeat(160)}</A>" +
            "<DT><A HREF=\"https://b.test/\">${"名".repeat(161)}</A><DT><A HREF=\"https://c.test/\"></A>")
        assertEquals(listOf("名".repeat(160), "c.test"), result.items.map { it.title })
        assertEquals(1, result.invalidCount)
    }

    @Test fun aWebpageOrEmptyInputIsNotAcceptedAsAnEmptyBackup() {
        assertThrows(IllegalArgumentException::class.java) { BookmarkHtmlCodec.decode(byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { BookmarkHtmlCodec.decode("<html><a href='https://example.com'>Site</a></html>".toByteArray()) }
        assertTrue(parse("").items.isEmpty())
        assertTrue(parse("<DT><A HREF='about:blank'>Empty</A>").items.isEmpty())
    }

    @Test fun oversizedInputsAndCollectionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { BookmarkHtmlCodec.decode(ByteArray(BookmarkCodec.MAX_JSON_BYTES + 1)) }
        assertThrows(IllegalArgumentException::class.java) {
            parse((0..2000).joinToString("") { "<DT><A HREF='https://example.com/$it'>Site</A>" })
        }
    }

    @Test fun checkpointCanCancelParsingBeforeAnyDataIsReturned() {
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            BookmarkHtmlCodec.decode("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL></DL>".toByteArray(), checkpoint = { throw kotlinx.coroutines.CancellationException() })
        }
    }

    @Test fun checkpointCanCancelALargeCommentWithoutWaitingForABookmark() {
        var checkpoints = 0
        val html = "<!DOCTYPE NETSCAPE-Bookmark-file-1><!--${"x".repeat(200_000)}--><DL></DL>"
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            BookmarkHtmlCodec.decode(html.toByteArray(), checkpoint = {
                if (++checkpoints == 3) throw kotlinx.coroutines.CancellationException()
            })
        }
        assertEquals(3, checkpoints)
    }

    @Test fun htmlExportRoundTripsEscapedRealFoldersWithoutLeakingTags() {
        val parent = BookmarkFolder("p", "Work & <files>")
        val child = BookmarkFolder("c", "Docs", parent.id)
        val item = BookmarkItem(title = "Child", url = "https://child.test/", tagIds = setOf("Hidden"))
        val bytes = BookmarkHtmlCodec.encode(listOf(item), listOf(child, parent),
            listOf(FolderEntry("entry", item.id, child.id, 0)))
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(text.contains("<H3>Work &amp; &lt;files&gt;</H3>"))
        assertFalse(text.contains("Hidden"))
        val result = BookmarkHtmlCodec.decode(bytes)
        assertEquals("Work & <files> / Docs", folderPath(result, "Child"))
        assertTrue(result.tags.isEmpty())
        assertTrue(result.items.single().tagIds.isEmpty())
    }

    @Test fun netscapeExportKeepsOrderedOccurrencesInEachFolderAndOnlyUnfiledSitesAtRoot() {
        val folders = listOf(BookmarkFolder("p", "Parent"), BookmarkFolder("c", "Child", "p"),
            BookmarkFolder("empty", "Empty", "p"))
        val sites = listOf("A", "B", "Root").map { BookmarkItem(it, it, "https://${it.lowercase()}.test/") }
        val rows = listOf(FolderEntry("1", "A", "p", 2), FolderEntry("2", "B", "p", 1),
            FolderEntry("3", "A", "p", 0), FolderEntry("4", "A", "c", 0))
        val html = BookmarkHtmlCodec.encode(sites, folders, rows)
        val text = html.toString(Charsets.UTF_8)
        assertTrue(text.startsWith("<!DOCTYPE NETSCAPE-Bookmark-file-1>"))
        assertEquals(5, Regex("<DT><A HREF=").findAll(text).count())
        val result = BookmarkHtmlCodec.decode(html)
        assertEquals(listOf("Parent", "Child", "Empty"), result.folders.map { it.name })
        fun titles(name: String) = result.entries.filter { it.folderId == result.folders.single { f -> f.name == name }.id }
            .sortedBy { it.position }.map { row -> result.items.single { it.id == row.bookmarkId }.title }
        assertEquals(listOf("A", "B", "A"), titles("Parent"))
        assertEquals(listOf("A"), titles("Child"))
        assertTrue(titles("Empty").isEmpty())
        assertEquals("Root", result.items.single { site -> result.entries.none { it.bookmarkId == site.id } }.title)
    }

    @Test fun chromeToolbarAndDuplicateOrderSurvivePersistenceAndTwoFreshMerges() {
        val input = checkNotNull(javaClass.getResource("/bookmarks/chrome-duplicates.html")).readBytes()
        fun merge(library: LibrarySnapshot) = PreparedImport("test", TransferFormat.BOOKMARKS_HTML,
            BookmarkHtmlCodec.decode(input), emptyMap()).plan(library, ImportMode.MERGE, true, null)
        val first = merge(LibrarySnapshot()).library
        val saved = BookmarkCodec.decodeLibrary(BookmarkCodec.encode(first))
        val again = merge(saved)
        assertEquals(0, again.addedEntries)
        assertEquals(first, again.library)
        assertEquals(listOf("Guide & Docs", "Other"), first.bookmarks.map { it.title })
        assertEquals(listOf("Bookmarks bar", "Work & 学习", "资料", "Reading"), first.folders.map { it.name })
        val html = BookmarkHtmlCodec.encode(saved.bookmarks, saved.folders, saved.entries)
        assertTrue(html.toString(Charsets.UTF_8).contains("<H3 PERSONAL_TOOLBAR_FOLDER=\"true\">Bookmarks bar</H3>"))
        val restored = BookmarkHtmlCodec.decode(html)
        val a = restored.items.first().id
        assertEquals(listOf(a, restored.items.last().id, a, a, a), restored.entries.map { it.bookmarkId })
        assertEquals(listOf("Work & 学习", "Work & 学习", "Work & 学习", "资料", "Reading"),
            restored.entries.map { entry -> restored.folders.single { it.id == entry.folderId }.name })
    }

    @Test fun edgeCanDistinguishSameTitleAndUrlWithoutAlteringVisibleTitlesOrOtherFolders() {
        val folders = listOf(BookmarkFolder("a", "A"), BookmarkFolder("b", "B"))
        val item = BookmarkItem("site", "标题".repeat(80), "https://repeat.test/?q=1#here")
        val entries = List(1000) { FolderEntry("e$it", item.id, "a", it) } + FolderEntry("other", item.id, "b", 0)
        val bytes = BookmarkHtmlCodec.encode(listOf(item), folders, entries)
        val text = bytes.toString(Charsets.UTF_8)
        val labels = Regex("<A [^>]+>(.*?)</A>").findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(1000, labels.dropLast(1).distinct().size)
        assertEquals(item.title, labels.first())
        assertEquals(item.title, labels.last())
        assertTrue(labels.all { it.trimEnd() == item.title && it.length <= item.title.length + 10 })
        val restored = BookmarkHtmlCodec.decode(bytes)
        assertEquals(item.title, restored.items.single().title)
        assertEquals(item.url, restored.items.single().url)
        assertEquals(entries.size, restored.entries.size)
        assertEquals(0, restored.invalidCount)
    }

    @Test fun toolbarMarkerIsExplicitAndOnlyForAnUnchangedRoot() {
        val body = "<DT><H3 PERSONAL_TOOLBAR_FOLDER='true'>书签栏</H3><DL>" +
            "<DT><H3 PERSONAL_TOOLBAR_FOLDER='true'>Nested</H3><DL><DT><A HREF='https://a.test/'>A</A></DL></DL>"
        val parsed = parse(body)
        val prepared = PreparedImport("test", TransferFormat.BOOKMARKS_HTML, parsed, emptyMap())
        fun markerCount(folders: List<BookmarkFolder>) = Regex("PERSONAL_TOOLBAR_FOLDER").findAll(
            BookmarkHtmlCodec.encode(emptyList(), folders).toString(Charsets.UTF_8)).count()
        assertEquals(1, markerCount(parsed.folders))
        assertEquals(0, markerCount(parsed.folders.map { it.copy(name = it.name + " 2") }))
        assertEquals(0, markerCount(parse(body.replace("true", "false")).folders))
        val local = LibrarySnapshot(folders = listOf(BookmarkFolder("local", "书签栏")))
        assertEquals(0, markerCount(prepared.plan(local, ImportMode.MERGE, true, null).folders))
        assertEquals(0, markerCount(prepared.plan(local, ImportMode.MERGE, true, FolderDestination.Existing("local")).folders))
    }

    @Test fun exportedLongFolderAbbreviationsAndLiteralSpacingAreStableOnReimport() {
        val parsed = parse("<DT><H3>${"x".repeat(70)}</H3><DL><DT><A HREF='https://a.test/'>A</A></DL>")
        val folders = parsed.folders + BookmarkFolder("other", "Work  area")
        val restored = BookmarkHtmlCodec.decode(BookmarkHtmlCodec.encode(parsed.items, folders, parsed.entries))
        assertEquals(folders.map { it.name }, restored.folders.map { it.name })
        assertEquals(1, restored.entries.size)
    }

    @Test fun exportRefusesUnsafeLinksAndDuplicateCanonicalIdentifiers() {
        val item = BookmarkItem(title = "Example", url = "https://example.com/")
        assertThrows(IllegalArgumentException::class.java) {
            BookmarkHtmlCodec.encode(listOf(item.copy(url = "javascript:alert(1)")))
        }
        assertThrows(IllegalArgumentException::class.java) { BookmarkHtmlCodec.encode(listOf(item, item)) }
    }

    @Test fun deepestSupportedFolderTreeRoundTripsWithoutRecursion() {
        val folders = List(LibraryFolders.MAX_FOLDERS) { index ->
            BookmarkFolder("f$index", "Folder $index", if (index == 0) null else "f${index - 1}")
        }
        val item = BookmarkItem(title = "Deep", url = "https://deep.test/")
        val result = BookmarkHtmlCodec.decode(BookmarkHtmlCodec.encode(listOf(item), folders,
            listOf(FolderEntry("last", item.id, folders.last().id, 0))))
        assertEquals(folders.size, result.folders.size)
        assertEquals(LibraryFolders.path(folders, folders.last().id), folderPath(result, "Deep"))
    }

    private fun folderPath(result: ParsedImport, title: String): String {
        val bookmark = result.items.single { it.title == title }
        val id = result.entries.first { it.bookmarkId == bookmark.id }.folderId
        return LibraryFolders.path(result.folders, id)
    }

    private fun parse(body: String) = BookmarkHtmlCodec.decode(("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><p>" + body + "</DL>").toByteArray())
}
