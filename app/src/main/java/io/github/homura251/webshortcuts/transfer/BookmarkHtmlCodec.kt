package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkEntry
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.LibraryEntries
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
    fun decode(bytes: ByteArray, now: Long = System.currentTimeMillis(), checkpoint: () -> Unit = {}): ParsedImport {
        require(bytes.size <= BookmarkCodec.MAX_JSON_BYTES) { "HTML 书签文件不能超过 4 MiB" }
        val text = decodeText(bytes).removePrefix("\uFEFF")
        require(Regex("(?i)<!DOCTYPE\\s+NETSCAPE-Bookmark-file-1").containsMatchIn(text) ||
            (Regex("(?i)<dl\\b").containsMatchIn(text) && Regex("(?i)<dt\\b").containsMatchIn(text))) {
            "请选择浏览器导出的 HTML 书签文件或 WebShortcuts ZIP 备份"
        }
        val grouping = HtmlImportGrouping()
        val records = HtmlPlacements(grouping)
        val folders = IdentityHashMap<Element, HtmlImportGrouping.FolderPath?>()
        val pendingNames = IdentityHashMap<Element, String>()
        val nearestFolders = IdentityHashMap<Element, Element?>()
        val labelAncestors = IdentityHashMap<Element, Boolean>()
        var invalid = 0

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
                parent?.let { pendingNames.remove(it) }?.let {
                    path = grouping.child(path, it, native = current.attr("data-ws-folder") == "1")
                }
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
                if (name == "h3" && folder != null) pendingNames[folder] = element.wholeText()
                if (name == "a" && element.hasAttr("href")) try {
                    val href = element.attr("href").trim()
                    require(href.startsWith("https://", true) || href.startsWith("http://", true))
                    val url = UrlNormalizer.normalize(href)
                    val label = if (element.hasAttr("data-ws-id")) element.wholeText() else element.text()
                    val title = label.trim().ifBlank { URI(url).host ?: "网站" }
                    val created = timestamp(element.attr("add_date")) ?: now
                    val item = BookmarkItem(title = title, url = url, selectedIconSource = IconSourceMode.AUTO,
                        createdAt = created, updatedAt = timestamp(element.attr("last_modified")) ?: created)
                    BookmarkCodec.validate(item)
                    records.add(item, element, path)
                } catch (_: IllegalArgumentException) {
                    invalid++
                }
                if (name == "dl") {
                    // A WebShortcuts export can also contain intentionally empty directories.
                    if (path != null && element.attr("data-ws-folder") == "1") grouping.register(path)
                    folders.remove(element)
                    pendingNames.remove(element)
                }
                // Keep inline descendants until their complete link/heading text has been read.
                // All other completed nodes can be released, including empty/invalid-only folders.
                if (!insideLabel(element.parent()) && element.parent() != null) element.remove()
                nearestFolders.remove(element)
                labelAncestors.remove(element)
                records.checkLimits()
            }
        }
        return records.result(invalid)
    }

    fun encode(items: List<BookmarkItem>, folders: List<BookmarkFolder> = emptyList(),
               entries: List<BookmarkEntry> = LibraryEntries.migrate(items), checkpoint: () -> Unit = {}): ByteArray {
        // One standard Netscape anchor per placement. Browsers can ignore data-ws-* attributes.
        val websites = items.filterNot(BookmarkItem::isLocal)
        val byId = websites.associateBy { it.id }
        val positions = websites.mapIndexed { index, item -> item.id to index }.toMap()
        val placements = LibraryEntries.normalize(entries.filter { it.bookmarkId in byId })
        BookmarkCodec.encode(LibrarySnapshot(websites.map { it.copy(tagIds = emptySet()) }, folders = folders,
            entries = placements))
        val placed = placements.mapTo(mutableSetOf()) { it.bookmarkId }
        val links = placements.groupBy { it.folderId }
        val children = folders.groupBy { it.parentId }
        val html = buildString {
            append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
            append("<TITLE>WebShortcuts Bookmarks</TITLE>\n<H1>WebShortcuts</H1>\n")
            // Iterate instead of recursing, and keep indentation constant even for very deep paths.
            val stack = ArrayDeque<Iterator<BookmarkFolder>>()
            fun link(item: BookmarkItem, entry: BookmarkEntry?) {
                checkpoint()
                append("    <DT><A HREF=\"").append(escape(item.url)).append('"')
                append(" DATA-WS-ID=\"").append(escape(item.id)).append('"')
                append(" DATA-WS-ORDER=\"").append(positions.getValue(item.id)).append('"')
                if (entry == null) append(" DATA-WS-HOME=\"1\"") else {
                    append(" DATA-WS-ENTRY=\"").append(escape(entry.entryId)).append('"')
                    append(" DATA-WS-ADDED=\"").append(entry.createdAt).append('"')
                }
                if (item.createdAt > 0) append(" ADD_DATE=\"").append(item.createdAt / 1000).append('"')
                if (item.updatedAt > 0) append(" LAST_MODIFIED=\"").append(item.updatedAt / 1000).append('"')
                append('>').append(escape(item.title)).append("</A>\n")
                // Repeating one long address thousands of times can outgrow the JSON by orders of magnitude.
                require(length <= BookmarkCodec.MAX_JSON_BYTES) { "HTML 导出超过 4 MiB，请使用 ZIP 完整备份" }
            }
            fun openList(parentId: String?) {
                append(if (parentId == null) "<DL><p>\n" else "<DL DATA-WS-FOLDER=\"1\"><p>\n")
                links[parentId].orEmpty().sortedBy { it.sortOrder }.forEach { entry ->
                    link(byId.getValue(entry.bookmarkId), entry)
                }
                if (parentId == null) websites.filterNot { it.id in placed }.forEach { link(it, null) }
                stack.addLast(children[parentId].orEmpty().iterator())
            }
            openList(null)
            while (stack.isNotEmpty()) {
                if (stack.last().hasNext()) {
                    val folder = stack.last().next()
                    append("    <DT><H3>").append(escape(folder.name)).append("</H3>\n")
                    openList(folder.id)
                } else {
                    stack.removeLast()
                    append("</DL><p>\n")
                }
            }
        }.toByteArray(Charsets.UTF_8)
        require(html.size <= BookmarkCodec.MAX_JSON_BYTES) { "HTML 导出超过 4 MiB，请使用 ZIP 完整备份" }
        return html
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
