package io.github.homura251.webshortcuts.data

import java.util.Locale
import java.util.UUID

/** Root is null. A folder references its parent, never a second list of bookmarks. */
data class BookmarkFolder(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val parentId: String? = null,
)

object LibraryFolders {
    const val LIMIT = 2000
    const val MAX_DEPTH = 32

    fun name(input: String): String = input.trim().also {
        require(it.length in 1..80 && it.none(Char::isISOControl)) { "文件夹名称应为 1–80 个字符，不能包含换行" }
    }

    fun key(folder: BookmarkFolder) = folder.parentId to folder.name.lowercase(Locale.ROOT)

    /** Walk upwards with a strict bound, including when reading untrusted ZIP data. */
    fun path(id: String?, byId: Map<String, BookmarkFolder>): List<BookmarkFolder> {
        val chain = mutableListOf<BookmarkFolder>()
        var cursor = id
        while (cursor != null) {
            require(chain.size < MAX_DEPTH) { "不能移入自身或子目录，文件夹最多 $MAX_DEPTH 层" }
            val folder = requireNotNull(byId[cursor]) { "找不到目标文件夹" }
            chain.add(folder)
            cursor = folder.parentId
        }
        return chain.asReversed()
    }

    fun validate(library: LibrarySnapshot) {
        val folders = library.folders
        require(folders.size <= LIMIT) { "文件夹最多 $LIMIT 个" }
        val byId = folders.associateBy { it.id }
        require(folders.size == byId.size) { "文件夹 ID 重复" }
        val names = mutableSetOf<Pair<String?, String>>()
        folders.forEach {
            BookmarkCodec.validateId(it.id)
            require(name(it.name) == it.name) { "文件夹名称包含首尾空白" }
            require(names.add(key(it))) { "同一级已有同名文件夹，请先改名" }
            path(it.id, byId)
        }
        require(library.bookmarks.all { it.folderId == null || it.folderId in byId }) { "收藏引用了不存在的文件夹" }
    }

    /** Preserve local paths on ID conflicts. Resolve parents before matching same-name siblings. */
    fun merge(local: List<BookmarkFolder>, incoming: List<BookmarkFolder>): Pair<List<BookmarkFolder>, Map<String, String>> {
        val result = local.toMutableList()
        val localById = local.associateBy { it.id }
        val incomingById = incoming.associateBy { it.id }
        val siblings = local.associateBy(::key).toMutableMap()
        val mapping = mutableMapOf<String, String>()
        incoming.sortedBy { path(it.id, incomingById).size }.forEach { folder ->
            val mapped = folder.copy(parentId = folder.parentId?.let(mapping::getValue))
            val target = localById[mapped.id] ?: siblings[key(mapped)] ?: mapped.also {
                siblings[key(it)] = it
                result.add(it)
            }
            mapping[folder.id] = target.id
        }
        return result to mapping
    }
}
