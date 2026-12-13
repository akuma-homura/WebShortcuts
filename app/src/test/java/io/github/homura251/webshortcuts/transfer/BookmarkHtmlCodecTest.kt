package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkItem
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
        assertEquals(listOf("Folder"), result.tags.map { it.name })
        assertTrue(result.items.all { it.tagIds == setOf(result.tags.single().id) })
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
        assertEquals(listOf("工作", "工作 / 文档 & 参考", "阅读", "root.test"), result.tags.map { it.name })
        assertEquals(setOf("工作"), tagNames(result, "工作首页"))
        assertEquals(setOf("工作 / 文档 & 参考"), tagNames(result, "文档 首页"))
        assertEquals(setOf("工作"), tagNames(result, "目录之后"))
        assertEquals(setOf("阅读"), tagNames(result, "阅读"))
        assertEquals(setOf("root.test"), tagNames(result, "根目录"))
    }

    @Test fun foldersAlsoWorkWhenDtClosesBeforeTheChildList() {
        val result = parse("""
            <DT><H3>Work</H3></DT><DL>
              <DT><H3>Docs</H3></DT><DL><DT><A HREF='https://docs.test/'>Docs</A></DT></DL>
              <DT><A HREF='https://work.test/'>Work</A></DT>
            </DL>
            <DT><A HREF='https://root.test/'>Root</A></DT>
        """)
        assertEquals(setOf("Work / Docs"), tagNames(result, "Docs"))
        assertEquals(setOf("Work"), tagNames(result, "Work"))
        assertEquals(setOf("root.test"), tagNames(result, "Root"))
    }

    @Test fun duplicateUrlsUnionFolderMembershipsAndPreserveTheFirstBookmark() {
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
        assertEquals(setOf("Work", "Reference", "example.com"), tagNames(result, "First"))
        assertEquals(3, result.tags.size)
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
        assertEquals(setOf("example.com"), tagNames(result, "One"))
        assertEquals(setOf("example.com"), tagNames(result, "Two"))
        assertEquals(setOf("docs.example.com"), tagNames(result, "Docs"))
        assertEquals(setOf("xn--fsqu00a.xn--0zwm56d"), tagNames(result, "Unicode"))
        assertEquals(setOf("localhost"), tagNames(result, "Local"))
        assertEquals(setOf("local.1"), tagNames(result, "Numeric local domain"))
        assertEquals(setOf("192.168.1.2"), tagNames(result, "IPv4"))
        assertEquals(setOf("[::1]"), tagNames(result, "IPv6"))
        assertEquals(7, result.tags.size)
    }

    @Test fun emptyAndInvalidOnlyFoldersCreateNoTagsAndBlankFolderUsesItsParent() {
        val result = parse("""
            <DT><H3>Empty</H3><DL></DL>
            <DT><H3>Invalid</H3><DL><DT><A HREF='javascript:alert(1)'>Invalid</A></DL>
            <DT><H3> Parent </H3><DL><DT><H3>  </H3><DL>
              <DT><A HREF='https://good.test/'>Good</A></DL></DL>
        """)
        assertEquals(1, result.invalidCount)
        assertEquals(listOf("Parent"), result.tags.map { it.name })
        assertEquals(setOf("Parent"), tagNames(result, "Good"))
    }

    @Test fun oversizedGroupCatalogRemainsAvailableForThePreviewToDisableGrouping() {
        val result = parse((0..2000).joinToString("") {
            "<DT><H3>Group $it</H3><DL><DT><A HREF='https://example.com/'>Site</A></DL>"
        })
        assertEquals(1, result.items.size)
        assertEquals(2000, result.duplicateCount)
        assertEquals(2001, result.tags.size)
        assertEquals(2001, result.items.single().tagIds.size)
    }

    @Test fun deepFoldersAndInlineMarkupDoNotRetainOrLeakClosedFolderScopes() {
        val folders = (0 until 1000).joinToString("") { "<DT><H3>Folder $it</H3><DL>" }
        val inline = "<SPAN>".repeat(1000) + "Deep" + "</SPAN>".repeat(1000)
        val result = parse(folders + "<DT><A HREF='https://deep.test/'>$inline</A>" + "</DL>".repeat(1000) +
            "<DT><A HREF='https://root.test/'>Root</A>")
        assertEquals(2, result.items.size)
        assertEquals(2, result.tags.size)
        assertTrue(tagNames(result, "Deep").single().startsWith("Folder 0 / Folder 1"))
        assertTrue(result.tags.all { it.name.length <= 40 })
        assertEquals(setOf("root.test"), tagNames(result, "Root"))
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

    private fun tagNames(result: ParsedImport, title: String): Set<String> {
        val ids = result.items.single { it.title == title }.tagIds
        return result.tags.filter { it.id in ids }.mapTo(linkedSetOf()) { it.name }
    }

    private fun parse(body: String) = BookmarkHtmlCodec.decode(("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><p>" + body + "</DL>").toByteArray())
}
