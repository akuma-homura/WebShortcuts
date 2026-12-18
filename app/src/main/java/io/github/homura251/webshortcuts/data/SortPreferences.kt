package io.github.homura251.webshortcuts.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Local display preferences are deliberately excluded from backups. */
class SortPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("sorting", Context.MODE_PRIVATE)
    private val defaults = LibrarySortPreferences(bookmarks = read("bookmarks", BookmarkSortField.TITLE))
    private val mutableState = MutableStateFlow(defaults.copy(
        bookmarkDirection = read("bookmark_direction", defaults.bookmarkDirection),
        tags = read("tags", TagSortField.NAME),
        tagDirection = read("tag_direction", SortDirection.ASCENDING),
        folders = read("folders", FolderSortField.NAME),
        folderDirection = read("folder_direction", SortDirection.ASCENDING),
    ))
    val state = mutableState.asStateFlow()

    fun update(value: LibrarySortPreferences) {
        preferences.edit().putString("bookmarks", value.bookmarks.name)
            .putString("bookmark_direction", value.bookmarkDirection.name)
            .putString("tags", value.tags.name).putString("tag_direction", value.tagDirection.name)
            .putString("folders", value.folders.name).putString("folder_direction", value.folderDirection.name).apply()
        mutableState.value = value
    }

    private inline fun <reified T : Enum<T>> read(key: String, fallback: T): T {
        val stored = try { preferences.getString(key, null) } catch (_: ClassCastException) { null }
        return enumValues<T>().firstOrNull { it.name == stored } ?: fallback
    }
}
