package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.FolderEntry
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.UrlNormalizer
import java.io.StringReader
import java.net.URI
import java.nio.charset.Charset
import java.util.IdentityHashMap
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import org.jsoup.parser.StreamParser

/** Netscape bookmark HTML only. Parsing never loads a resource or executes document content. */
internal object BookmarkHtmlCodec {
    const val MAX_HTML_BYTES = 4 * 1024 * 1024

    fun decode(bytes: ByteArray, now: Long = System.currentTimeMillis(), checkpoint: () -> Unit = {}): ParsedImport {
        require(bytes.size <= MAX_HTML_BYTES) { "HTML 书签文件不能超过 4 MiB" }
        val text = decodeText(bytes).removePrefix("\uFEFF")
        require(Regex("(?i)<!DOCTYPE\\s+NETSCAPE-Bookmark-file-1").containsMatchIn(text) ||
            (Regex("(?i)<dl\\b").containsMatchIn(text) && Regex("(?i)<dt\\b").containsMatchIn(text))) {
            "请选择浏览器导出的 HTML 书签文件或 WebShortcuts ZIP 备份"
        }
        val items = linkedMapOf<String, BookmarkItem>()
        val entries = mutableListOf<FolderEntry>()
        val positions = mutableMapOf<String, Int>()
        var exportedByApp = false
        val grouping = HtmlImportGrouping()
        val folders = IdentityHashMap<Element, HtmlImportGrouping.FolderPath?>()
        val pendingFolders = IdentityHashMap<Element, HtmlImportGrouping.FolderPath?>()
        val nearestFolders = IdentityHashMap<Element, Element?>()
        val labelAncestors = IdentityHashMap<Element, Boolean>()
        var invalid = 0
        var duplicates = 0

        fun containingFolder(element: Element?): Element? {
            val missing = mutableListOf<Element>()
            var cursor = element
            while (cursor != null && cursor.normalName() != "dl" && !nearestFolders.containsKey(cursor)) {
                missing += cursor
                cursor = cursor.parent()
            }
            val folder = if (cursor?.normalName() == "dl") cursor else cursor?.let { nearestFolders[it] }
            missing.forEach { nearestFolders[it] = folder }
            return folder
        }

        fun insideLabel(element: Element?): Boolean {
            val missing = mutableListOf<Element>()
            var cursor = element
            while (cursor != null && cursor.normalName() !in LABEL_BOUNDARIES &&
                !labelAncestors.containsKey(cursor)) {
                missing += cursor
                cursor = cursor.parent()
            }
            val inside = cursor?.let { labelAncestors[it] ?: (it.normalName() == "a" || it.normalName() == "h3") } ?: false
            missing.forEach { labelAncestors[it] = inside }
            return inside
        }

        fun folderPath(folder: Element?): HtmlImportGrouping.FolderPath? {
            if (folder == null) return null
            val missing = mutableListOf<Element>()
            var cursor: Element? = folder
            while (cursor != null && !folders.containsKey(cursor)) {
                missing += cursor
                cursor = containingFolder(cursor.parent())
            }
            var path = cursor?.let { folders[it] }
            missing.asReversed().forEach { current ->
                val parent = containingFolder(current.parent())
                parent?.let { pendingFolders.remove(it) }?.let { path = it }
                path?.let(grouping::register)
                folders[current] = path
            }
            return path
        }

        // Check cancellation while the parser reads large text/comment nodes, as well as per element.
        val reader = object : StringReader(text) {
            override fun read(buffer: CharArray, offset: Int, length: Int): Int {
                checkpoint()
                return super.read(buffer, offset, length)
            }
        }
        StreamParser(Parser.htmlParser()).parse(reader, "").use { parser ->
            val elements = parser.iterator()
            while (elements.hasNext()) {
                checkpoint()
                val element = elements.next()
                val folder = containingFolder(element)
                val path = folderPath(folder)
                val name = element.normalName()
                if (name == "meta" && element.attr("name").equals("generator", true) &&
                    element.attr("content") == "WebShortcuts") exportedByApp = true
                if (name == "h3" && folder != null) {
                    val label = if (exportedByApp) element.wholeText() else element.text()
                    pendingFolders[folder] = grouping.child(path, label, exportedByApp,
                        toolbar = element.attr("personal_toolbar_folder").equals("true", ignoreCase = true))
                }
                if (name == "a" && element.hasAttr("href")) try {
                    val href = element.attr("href").trim()
                    require(href.startsWith("https://", true) || href.startsWith("http://", true))
                    val url = UrlNormalizer.normalize(href)
                    val label = if (exportedByApp) element.wholeText() else element.text()
                    val title = label.trim().ifBlank { URI(url).host ?: "网站" }
                    val created = timestamp(element.attr("add_date")) ?: now
                    val item = BookmarkItem(title = title, url = url, selectedIconSource = IconSourceMode.AUTO,
                        createdAt = created, updatedAt = timestamp(element.attr("last_modified")) ?: created)
                    BookmarkCodec.validate(item)
                    // Keep the first valid title but record every occurrence in document order.
                    val canonical = items.getOrPut(url) { item }
                    if (canonical !== item) duplicates++
                    // A root link in our own export is explicitly unfiled. Browser exports retain
                    // the existing optional domain grouping for links outside any source folder.
                    if (path != null || !exportedByApp) {
                        val folderId = grouping.folderId(path, url)
                        val position = positions[folderId] ?: 0
                        entries += FolderEntry(bookmarkId = canonical.id, folderId = folderId,
                            position = position, createdAt = created)
                        positions[folderId] = position + 1
                    }
                } catch (_: IllegalArgumentException) {
                    invalid++
                }
                if (name == "dl") {
                    folders.remove(element)
                    pendingFolders.remove(element)
                }
                // Keep inline descendants until their complete link/heading text has been read.
                // All other completed nodes can be released, including empty/invalid-only folders.
                if (!insideLabel(element.parent()) && element.parent() != null) element.remove()
                nearestFolders.remove(element)
                labelAncestors.remove(element)
                require(items.size <= BookmarkCodec.MAX_BOOKMARKS) { "HTML 书签超过 2000 条，请分批导入" }
            }
        }
        return ParsedImport(items.values.toList(), invalidCount = invalid, duplicateCount = duplicates,
            folders = grouping.folders(), entries = entries)
    }

    fun encode(items: List<BookmarkItem>, folders: List<BookmarkFolder> = emptyList(),
               entries: List<FolderEntry> = emptyList()): ByteArray {
        val library = LibrarySnapshot(items.map { it.copy(tagIds = emptySet()) }, folders = folders, entries = entries)
        BookmarkCodec.validate(library)
        val websites = items.filterNot(BookmarkItem::isLocal).associateBy { it.id }
        val unfiled = library.unfiled().filterNot(BookmarkItem::isLocal)
        val links = entries.groupBy { it.folderId }
        val children = folders.groupBy { it.parentId }
        val html = buildString {
            append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
            append("<META NAME=\"generator\" CONTENT=\"WebShortcuts\">\n")
            append("<TITLE>WebShortcuts Bookmarks</TITLE>\n<H1>WebShortcuts</H1>\n")
            // Iterate instead of recursing, and keep indentation constant even for very deep paths.
            val stack = ArrayDeque<Iterator<BookmarkFolder>>()
            fun openList(parentId: String?) {
                append("<DL><p>\n")
                val rows = if (parentId == null) unfiled else links[parentId].orEmpty()
                    .sortedBy { it.position }.mapNotNull { websites[it.bookmarkId] }
                val occurrences = mutableMapOf<Pair<String, String>, Int>()
                rows.forEach { item ->
                    require(length <= MAX_HTML_BYTES) { "HTML 导出超过 4 MiB，请使用 ZIP 完整备份" }
                    append("    <DT><A HREF=\"").append(escape(item.url)).append('"')
                    if (item.createdAt > 0) append(" ADD_DATE=\"").append(item.createdAt / 1000).append('"')
                    if (item.updatedAt > 0) append(" LAST_MODIFIED=\"").append(item.updatedAt / 1000).append('"')
                    val key = item.url to item.title
                    val prior = occurrences[key] ?: 0
                    occurrences[key] = prior + 1
                    append('>').append(escape(item.title))
                    appendDuplicateSpacing(prior)
                    append("</A>\n")
                }
                stack.addLast(children[parentId].orEmpty().iterator())
            }
            openList(null)
            while (stack.isNotEmpty()) {
                if (stack.last().hasNext()) {
                    val folder = stack.last().next()
                    append("    <DT><H3")
                    if (HtmlImportGrouping.isToolbar(folder)) append(" PERSONAL_TOOLBAR_FOLDER=\"true\"")
                    append('>').append(escape(folder.name)).append("</H3>\n")
                    openList(folder.id)
                } else {
                    stack.removeLast()
                    append("</DL><p>\n")
                }
            }
        }.toByteArray(Charsets.UTF_8)
        require(html.size <= MAX_HTML_BYTES) { "HTML 导出超过 4 MiB，请使用 ZIP 完整备份" }
        return html
    }

    // Edge coalesces identical URL + title pairs within a folder, regardless of ADD_DATE or ID.
    // Trailing spaces distinguish the exported links without a visible suffix or any URL change.
    // Using two kinds of space bounds the extra length to O(log n) even for thousands of copies.
    // decode() trims both, so this never becomes part of a bookmark's shared title.
    private fun StringBuilder.appendDuplicateSpacing(prior: Int) {
        var ordinal = prior
        while (ordinal > 0) {
            append(if (ordinal % 2 == 1) ' ' else '\u00A0')
            ordinal /= 2
        }
    }

    private fun decodeText(bytes: ByteArray): String {
        val charset = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> Charsets.UTF_16LE
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> Charsets.UTF_16BE
            bytes.size >= 3 && bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte() -> Charsets.UTF_8
            else -> {
                val prefix = String(bytes, 0, minOf(bytes.size, 8192), Charsets.ISO_8859_1)
                val name = Regex("(?i)charset\\s*=\\s*[\"']?([A-Za-z0-9._-]+)").find(prefix)?.groupValues?.get(1)
                name?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
            }
        }
        return bytes.toString(charset)
    }

    private fun timestamp(value: String): Long? = value.toLongOrNull()
        ?.takeIf { it in 0..(Long.MAX_VALUE / 1000) }?.times(1000)

    private fun escape(value: String): String = value.replace("&", "&amp;").replace("\"", "&quot;")
        .replace("<", "&lt;").replace(">", "&gt;")

    private val LABEL_BOUNDARIES = setOf("a", "h3", "dl", "dt", "dd", "body", "html")
}
