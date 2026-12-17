package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.LibraryFolders
import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class BookmarkHtmlCodecTest {
    @Test fun distinctTitlesAndPlacementsSurviveWhileInvalidSchemesAreCounted() {
        val result = parse("""<DT><H3>Folder</H3><DL><p>
            <DT><A HREF="HTTPS://EXAMPLE.COM:443">First</A>
            <DT><A HREF="https://example.com/">Duplicate</A>
            <DT><A HREF="https://example.com/path?q=1#section">独立页面</A>
            <DT><A HREF="javascript:alert(1)">Script</A>
            <DT><A HREF="file:///private/file">File</A>
            <DT><A HREF="relative/path">Relative</A></DL>""")
        assertEquals(listOf("First", "Duplicate", "独立页面"), result.items.map { it.title })
        assertEquals(0, result.duplicateCount)
        assertEquals(3, result.invalidCount)
        assertEquals("https://example.com/", result.items.first().url)
        assertEquals(3, result.items.map { it.id }.toSet().size)
        assertEquals(result.items.map { it.id }, result.entries.map { it.bookmarkId })
        assertTrue(result.items.all { it.autoImagePath == null && it.lastFetchedAt == null })
        assertEquals(listOf("Folder"), result.folders.map { it.name })
        assertTrue(result.tags.isEmpty())
        assertTrue(result.items.all { it.tagIds.isEmpty() && it.folderId == result.folders.single().id })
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

    @Test fun duplicateLinksInOneOrSeveralFoldersKeepEveryOccurrenceAndDistinctTitles() {
        val result = parse("""
            <DT><H3>Work</H3><DL><DT><A HREF='https://example.com/' ADD_DATE='7'>First</A></DL>
            <DT><H3>Reference</H3><DL><DT><A HREF='HTTPS://EXAMPLE.COM:443'>First</A></DL>
            <DT><H3>work</H3><DL><DT><A HREF='https://example.com/'>First</A></DL>
            <DT><A HREF='https://example.com/'>Root duplicate</A>
        """)
        assertEquals(listOf("First", "Root duplicate"), result.items.map { it.title })
        assertEquals(0, result.duplicateCount)
        assertEquals(7000, result.items.first().createdAt)
        assertEquals("Work", folderPath(result, "First"))
        assertEquals(listOf("Work", "Reference", "example.com"), result.folders.map { it.name })
        val placements = result.entries.filter { it.bookmarkId == result.items.first().id }
        assertEquals(listOf("Work", "Reference", "Work"), placements.map { LibraryFolders.path(result.folders, it.folderId!!) })
        assertEquals(listOf(0, 0, 1), placements.map { it.sortOrder })
        assertEquals(4, result.entries.map { it.entryId }.toSet().size)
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

    @Test fun emptyAndInvalidOnlyFoldersAreSkippedAndBlankFolderUsesItsParent() {
        val result = parse("""
            <DT><H3>Empty</H3><DL></DL>
            <DT><H3>Invalid</H3><DL><DT><A HREF='javascript:alert(1)'>Invalid</A></DL>
            <DT><H3> Parent </H3><DL><DT><H3>  </H3><DL>
              <DT><A HREF='https://good.test/'>Good</A></DL></DL>
        """)
        assertEquals(1, result.invalidCount)
        assertEquals(listOf("Parent"), result.folders.map { it.name })
        assertEquals("Parent", folderPath(result, "Good"))
    }

    @Test fun folderOverflowKeepsRepeatedPlacementsSoGroupingCanBeDisabledInPreview() {
        val result = parse((0..2000).joinToString("") {
            "<DT><H3>Group $it</H3><DL><DT><A HREF='https://example.com/'>Site</A></DL>"
        })
        assertEquals(1, result.items.size)
        assertEquals(2001, result.entries.size)
        assertEquals(2001, result.folders.size)
        val source = PreparedImport("html", TransferFormat.BOOKMARKS_HTML, result, emptyMap())
        val flat = source.plan(io.github.homura251.webshortcuts.data.LibrarySnapshot(), ImportMode.MERGE, false, null)
        assertTrue(flat.folders.isEmpty())
        assertEquals((0..2000).toList(), flat.entries.map { it.sortOrder })
        BookmarkCodec.validate(flat.library)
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
        val item = BookmarkItem(title = "Child", url = "https://child.test/", folderId = child.id, tagIds = setOf("Hidden"))
        val bytes = BookmarkHtmlCodec.encode(listOf(item), listOf(child, parent))
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(text.contains("<H3>Work &amp; &lt;files&gt;</H3>"))
        assertFalse(text.contains("Hidden"))
        val result = BookmarkHtmlCodec.decode(bytes)
        assertEquals("Work & <files> / Docs", folderPath(result, "Child"))
        assertTrue(result.tags.isEmpty())
        assertTrue(result.items.single().tagIds.isEmpty())
    }

    @Test fun deepestSupportedFolderTreeRoundTripsWithoutRecursion() {
        val folders = List(LibraryFolders.MAX_FOLDERS) { index ->
            BookmarkFolder("f$index", "Folder $index", if (index == 0) null else "f${index - 1}")
        }
        val item = BookmarkItem(title = "Deep", url = "https://deep.test/", folderId = folders.last().id)
        val result = BookmarkHtmlCodec.decode(BookmarkHtmlCodec.encode(listOf(item), folders))
        assertEquals(folders.size, result.folders.size)
        assertEquals(LibraryFolders.path(folders, folders.last().id), folderPath(result, "Deep"))
    }

    private fun folderPath(result: ParsedImport, title: String): String {
        val id = requireNotNull(result.items.single { it.title == title }.folderId)
        return LibraryFolders.path(result.folders, id)
    }

    private fun parse(body: String) = BookmarkHtmlCodec.decode(("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><p>" + body + "</DL>").toByteArray())
}
