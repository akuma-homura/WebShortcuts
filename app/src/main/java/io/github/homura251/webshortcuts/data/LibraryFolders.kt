package io.github.homura251.webshortcuts.data

import java.util.Locale
import java.util.UUID

data class BookmarkFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val parentId: String? = null,
)

/** Pending choices never create a folder before the enclosing operation commits. */
sealed interface FolderDestination {
    data class Existing(val id: String) : FolderDestination
    data class New(val name: String, val parentId: String? = null) : FolderDestination
}

object LibraryFolders {
    const val MAX_FOLDERS = 2000
    const val MAX_NAME = 40
    private const val MAX_DISPLAY_PATH = 320
    private const val SEPARATOR = " / "

    fun name(value: String): String = value.trim().also {
        require(it.isNotEmpty() && it.length <= MAX_NAME && it.none(Char::isISOControl)) {
            "文件夹名称应为 1–$MAX_NAME 个字符，且不能包含换行"
        }
    }

    fun key(value: String) = value.lowercase(Locale.ROOT)

    fun children(folders: List<BookmarkFolder>, parentId: String?): List<BookmarkFolder> =
        folders.filter { it.parentId == parentId }

    /** Display only. Folder identity never depends on a path or its separators. */
    fun path(folders: List<BookmarkFolder>, id: String): String {
        val byId = folders.associateBy { it.id }
        val parts = mutableListOf<String>()
        var current = byId[id]
        while (current != null && parts.size < folders.size) {
            parts += current.name
            current = current.parentId?.let(byId::get)
        }
        return parts.asReversed().joinToString(SEPARATOR)
    }

    /** Bound both work and storage per row, even when every folder is nested under the last. */
    fun displayPaths(folders: List<BookmarkFolder>): Map<String, String> = buildMap {
        traverse(folders, null) { folder ->
            val parent = folder.parentId?.let(::get)
            val path = if (parent == null) folder.name else parent + SEPARATOR + folder.name
            put(folder.id, if (path.length <= MAX_DISPLAY_PATH) path else {
                // Preserve the root and a suffix of whole names. Never split a surrogate pair.
                val prefix = path.substringBefore(SEPARATOR) + SEPARATOR + "…"
                val suffix = path.indexOf(SEPARATOR, path.length - MAX_DISPLAY_PATH + prefix.length)
                prefix + path.substring(suffix)
            })
        }
    }

    /** Search visible paths and propagate ancestor matches through elided path components. */
    fun matchingIds(folders: List<BookmarkFolder>, query: String): Set<String> {
        val q = query.trim()
        if (q.isEmpty()) return folders.mapTo(mutableSetOf()) { it.id }
        val paths = if ('/' in q) displayPaths(folders) else emptyMap()
        val matches = mutableSetOf<String>()
        traverse(folders, null) { folder ->
            if (folder.parentId in matches || (paths[folder.id] ?: folder.name).contains(q, ignoreCase = true)) {
                matches += folder.id
            }
        }
        return matches
    }

    /** Strict descendants, excluding the supplied folder itself. */
    fun descendantIds(folders: List<BookmarkFolder>, id: String): Set<String> =
        traverse(folders, id) - id

    // Traversing from the root also detects cycles in any disconnected component, regardless
    // of catalog order. Avoid recursion even for a fully nested 2,000-folder import.
    private inline fun traverse(
        folders: List<BookmarkFolder>,
        parentId: String?,
        visit: (BookmarkFolder) -> Unit = {},
    ): Set<String> {
        val children = folders.groupBy { it.parentId }
        val pending = ArrayDeque(children[parentId].orEmpty())
        val visited = mutableSetOf<String>()
        while (pending.isNotEmpty()) {
            val folder = pending.removeFirst()
            if (visited.add(folder.id)) {
                visit(folder)
                pending.addAll(children[folder.id].orEmpty())
            }
        }
        return visited
    }

    internal fun validate(library: LibrarySnapshot) {
        val folders = library.folders
        require(folders.size <= MAX_FOLDERS) { "文件夹数量超过支持的上限（$MAX_FOLDERS）" }
        val ids = mutableSetOf<String>()
        val siblingNames = mutableSetOf<Pair<String?, String>>()
        folders.forEach {
            require(it.id.isNotBlank() && it.id.length <= 128 && it.id.none(Char::isISOControl)) { "文件夹 ID 无效" }
            require(ids.add(it.id)) { "文件夹 ID 重复" }
            require(name(it.name) == it.name) { "文件夹名称包含首尾空白" }
            require(siblingNames.add(it.parentId to key(it.name))) { "此位置已存在同名文件夹" }
        }
        require(folders.all { it.parentId == null || it.parentId in ids }) { "找不到上级文件夹" }
        require(traverse(folders, null).size == folders.size) { "文件夹层级存在循环" }
        require(library.bookmarks.all { it.folderId == null || it.folderId in ids }) { "收藏引用了不存在的文件夹" }
    }
}
