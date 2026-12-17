package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkEntry
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.LibraryEntries
import org.jsoup.nodes.Element

/**
 * A browser file has no intrinsic bookmark/placement identity. Only identical (title, URL)
 * pairs share a body, and each occurrence still creates a different placement. Deterministic
 * IDs make another import of the same file idempotent, including after process recreation.
 */
internal class HtmlPlacements(private val grouping: HtmlImportGrouping) {
    private val items = linkedMapOf<String, BookmarkItem>()
    private val nativeIds = mutableSetOf<String>()
    private val homeOrder = mutableMapOf<String, Int>()
    private val entries = mutableListOf<BookmarkEntry>()
    private val entryIds = mutableSetOf<String>()
    private val counts = mutableMapOf<Pair<String, String?>, Int>()
    private val positions = mutableMapOf<String?, Int>()

    fun add(item: BookmarkItem, element: Element, path: HtmlImportGrouping.FolderPath?) {
        val native = element.validId("data-ws-id")
        var id = native ?: importId("bookmark", item.url, item.title)
        var attempt = 0
        while (items[id]?.let { it.url != item.url || it.title != item.title } == true) {
            id = importId("bookmark-conflict", native.orEmpty(), item.url, item.title, (attempt++).toString())
        }
        if (native != null) nativeIds += id
        val homeOnly = native != null && path == null && element.attr("data-ws-home") == "1"
        // An explicit root placement in our own HTML is not a request to group it by hostname.
        val folder = if (native != null && path == null) null else grouping.folderId(path, item.url)
        if (id !in items) {
            items[id] = item.copy(id = id, folderId = folder)
            element.attr("data-ws-order").toIntOrNull()?.takeIf { it >= 0 }?.let { homeOrder[id] = it }
            if (homeOnly) return
        }
        val key = id to folder
        var occurrence = counts[key] ?: 0
        var entryId = element.validId("data-ws-entry")
        while (entryId == null || !entryIds.add(entryId)) {
            entryId = importId("entry", id, folder.orEmpty(), (occurrence++).toString())
        }
        counts[key] = occurrence
        val order = positions[folder] ?: 0
        positions[folder] = order + 1
        val added = element.attr("data-ws-added").toLongOrNull()?.takeIf { it >= 0 } ?: item.createdAt
        entries += BookmarkEntry(entryId, id, folder, order, added)
    }

    fun checkLimits() {
        require(items.size <= BookmarkCodec.MAX_BOOKMARKS) { "HTML 书签超过 2000 条，请分批导入" }
        require(entries.size <= LibraryEntries.MAX_ENTRIES) { "HTML 快捷方式超过上限，请分批导入" }
    }

    fun result(invalid: Int) = ParsedImport(
        items.values.sortedBy { homeOrder[it.id] ?: Int.MAX_VALUE },
        invalidCount = invalid, folders = grouping.folders(), entries = entries, nativeHtmlIds = nativeIds,
    )

    private fun Element.validId(key: String): String? = attr(key).takeIf {
        it.isNotBlank() && it.length <= 128 && it.none(Char::isISOControl)
    }
}
