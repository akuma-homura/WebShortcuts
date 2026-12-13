package io.github.homura251.webshortcuts.ui

import android.graphics.Bitmap
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSourceType
import io.github.homura251.webshortcuts.shortcuts.BrowserOption
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.icons.CropRect

data class HomeUiState(
    val bookmarks: List<BookmarkItem> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val refreshing: Boolean = false,
    val refreshingIds: Set<String> = emptySet(),
    val refreshCompleted: Int = 0,
    val refreshTotal: Int = 0,
    val refreshSummary: String? = null,
    val refreshMessages: Map<String, String> = emptyMap(),
    val query: String = "",
    val editor: EditorUiState? = null,
    val transferBusy: Boolean = false,
    val tags: List<BookmarkTag> = emptyList(),
    val tagFilter: TagFilter = TagFilter(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val tagEditor: TagEditorUiState? = null,
    val tagSaving: Boolean = false,
    val tagError: String? = null,
    val newTagName: String = "",
    val sorting: LibrarySortPreferences = LibrarySortPreferences(),
    val reorder: ReorderUiState? = null,
    val browsers: List<BrowserOption> = emptyList(),
    val importingLocal: Boolean = false,
    val sourceFilter: SourceFilter = SourceFilter.ALL,
    val page: HomePage = HomePage.BOOKMARKS,
    val folderQuery: String = "",
    val folder: TagFilter? = null,
    // The active scope stays in query/tagFilter/sourceFilter for selection, sorting and creation.
    // Keep only the inactive views here, including the last detail when back at the directory.
    internal val savedBookmarks: BookmarkScope? = null,
    internal val savedFolder: BookmarkScope? = null,
) {
    val inFolder get() = page == HomePage.FOLDERS && folder != null
    val folderIndex get() = page == HomePage.FOLDERS && folder == null
    val canNavigate get() = !loading && error == null && !selectionMode && !transferBusy &&
        !tagSaving && !importingLocal && editor == null && tagEditor == null && reorder == null

    internal val bookmarkScope get() = if (page == HomePage.BOOKMARKS) BookmarkScope(query, tagFilter, sourceFilter)
        else savedBookmarks ?: BookmarkScope()
    internal val folderScope get() = if (inFolder) BookmarkScope(query, checkNotNull(folder), sourceFilter)
        else savedFolder

    internal fun selectPage(target: HomePage): HomeUiState {
        if (!canNavigate || (target == page && !inFolder)) return this
        // Switching tabs preserves the folder stack. Reselecting the active tab pops to its root.
        return showScopes(target, bookmarkScope, folderScope, showDetail = target != page && folder != null)
    }

    internal fun openFolder(filter: TagFilter): HomeUiState {
        if (!canNavigate || page != HomePage.FOLDERS || !filter.isFolder(tags)) return this
        val detail = folderScope?.takeIf { it.filter == filter } ?: BookmarkScope(filter = filter)
        return showScopes(HomePage.FOLDERS, bookmarkScope, detail, showDetail = true)
    }

    internal fun navigateBack() = selectPage(if (inFolder) HomePage.FOLDERS else HomePage.BOOKMARKS)

    internal fun showScopes(
        target: HomePage,
        collection: BookmarkScope,
        detail: BookmarkScope?,
        showDetail: Boolean,
    ): HomeUiState {
        val route = detail?.filter?.takeIf { showDetail }
        val active = when {
            target == HomePage.BOOKMARKS -> collection
            showDetail && detail != null -> detail
            else -> BookmarkScope()
        }
        return copy(
            page = target, folder = route,
            query = active.query, tagFilter = active.filter, sourceFilter = active.source,
            savedBookmarks = collection.takeIf { target == HomePage.FOLDERS },
            savedFolder = detail.takeUnless { target == HomePage.FOLDERS && showDetail },
        )
    }
}

enum class HomePage { BOOKMARKS, FOLDERS }

data class BookmarkScope(
    val query: String = "",
    val filter: TagFilter = TagFilter(),
    val source: SourceFilter = SourceFilter.ALL,
)

internal fun TagFilter.isFolder(tags: List<BookmarkTag>) =
    if (untagged) ids.isEmpty() else ids.singleOrNull()?.let { id -> tags.any { it.id == id } } == true

enum class SourceFilter { ALL, WEB, LOCAL }

enum class OrderTarget { BOOKMARKS, TAGS }

data class ReorderUiState(
    val target: OrderTarget,
    val baseOrder: List<String>,
    val orderedIds: List<String>,
    val query: String = "",
    val filter: TagFilter = TagFilter(),
    val epoch: Long = 0,
    val saving: Boolean = false,
    val error: String? = null,
    val sourceFilter: SourceFilter = SourceFilter.ALL,
    val inline: Boolean = false,
    val initialOrder: List<String> = emptyList(),
)

enum class TagEditMode { SET, ADD, REMOVE }

data class TagEditorUiState(
    val targetIds: Set<String>,
    val mode: TagEditMode = TagEditMode.SET,
    val initialIds: Set<String> = emptySet(),
    val selectedIds: Set<String> = emptySet(),
    val newNames: List<String> = emptyList(),
    val pendingName: String = "",
    val forEditor: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
)

data class EditorUiState(
    val id: String,
    val isNew: Boolean,
    val title: String = "",
    val url: String = "",
    val mode: IconSourceMode = IconSourceMode.AUTO,
    val preview: Bitmap? = null,
    val sourceLabel: String? = null,
    val sourceUrl: String? = null,
    val lastFetchedAt: Long? = null,
    val statusMessage: String? = null,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val urlError: String? = null,
    val titleError: String? = null,
    val hasCustomImage: Boolean = false,
    val dirty: Boolean = false,
    val canCrop: Boolean = false,
    val centerCrop: Boolean = false,
    val cropSource: Bitmap? = null,
    val cropRect: CropRect? = null,
    val tagIds: Set<String> = emptySet(),
    val initialTagIds: Set<String> = emptySet(),
    val newTagNames: List<String> = emptyList(),
    val browserPackage: String? = null,
    val sourceType: BookmarkSourceType = BookmarkSourceType.WEB,
    val localFileName: String? = null,
    val localDisplayName: String? = null,
    val importingFile: Boolean = false,
) {
    val isLocal: Boolean get() = sourceType != BookmarkSourceType.WEB
}
