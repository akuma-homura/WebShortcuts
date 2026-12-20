package io.github.homura251.webshortcuts.ui

import android.graphics.Bitmap
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSourceType
import io.github.homura251.webshortcuts.shortcuts.BrowserOption
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.FolderEntry
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.icons.CropRect
import java.util.Locale

sealed interface SelectionKey {
    data class Folder(val folderId: String) : SelectionKey
    data class Entry(val entryId: String) : SelectionKey
    data class Bookmark(val bookmarkId: String) : SelectionKey
}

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
    val selection: Set<SelectionKey> = emptySet(),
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
    val folders: List<BookmarkFolder> = emptyList(),
    val entries: List<FolderEntry> = emptyList(),
    val folder: FolderRoute? = null,
    val folderSaving: Boolean = false,
    val folderError: String? = null,
    val newFolderName: String = "",
    // The active scope stays in query/tagFilter/sourceFilter for selection, sorting and creation.
    // Keep only the inactive views here, including the last detail when back at the directory.
    internal val savedBookmarks: BookmarkScope? = null,
    internal val savedFolder: BookmarkScope? = null,
) {
    internal val library get() = LibrarySnapshot(bookmarks, tags, folders, entries)
    internal val scope get() = BookmarkScope(query, tagFilter, sourceFilter, activeFolder)
    internal val canSelect get() = !loading && error == null && !tagSaving && !folderSaving && !transferBusy &&
        !importingLocal && editor == null && tagEditor == null && reorder == null
    val inFolder get() = page == HomePage.FOLDERS && folder != null
    val folderIndex get() = page == HomePage.FOLDERS && folder == null
    val activeFolder get() = folder.takeIf { inFolder }
    val canNavigate get() = canSelect && !selectionMode

    internal fun visibleKeys(snapshot: LibrarySnapshot = library): Set<SelectionKey> = buildSet {
        if (page == HomePage.FOLDERS) {
            visibleFolders(snapshot.folders, activeFolder, if (folderIndex) folderQuery else "")
                .mapTo(this) { SelectionKey.Folder(it.id) }
        }
        if (!folderIndex) scope.rowsIn(snapshot).mapTo(this) { it.key }
    }

    internal val bookmarkScope get() = if (page == HomePage.BOOKMARKS) BookmarkScope(query, tagFilter, sourceFilter)
        else savedBookmarks ?: BookmarkScope()
    internal val folderScope get() = if (inFolder) BookmarkScope(query, tagFilter, sourceFilter, folder)
        else savedFolder

    internal fun selectPage(target: HomePage): HomeUiState {
        if (!canNavigate || (target == page && !inFolder)) return this
        // Switching tabs preserves the folder stack. Reselecting the active tab pops to its root.
        return showScopes(target, bookmarkScope, folderScope, showDetail = target != page && folder != null)
    }

    internal fun openFolder(route: FolderRoute): HomeUiState {
        if (!canNavigate || !route.existsIn(folders)) return this
        val detail = folderScope?.takeIf { it.folder == route } ?: BookmarkScope(folder = route)
        return showScopes(HomePage.FOLDERS, bookmarkScope, detail, showDetail = true)
    }

    internal fun navigateBack(): HomeUiState {
        if (!inFolder) return selectPage(HomePage.BOOKMARKS)
        val parent = folders.firstOrNull { it.id == folder?.id }?.parentId
        return if (parent != null) openFolder(FolderRoute(parent)) else selectPage(HomePage.FOLDERS)
    }

    internal fun showScopes(
        target: HomePage,
        collection: BookmarkScope,
        detail: BookmarkScope?,
        showDetail: Boolean,
    ): HomeUiState {
        val route = detail?.folder?.takeIf { showDetail }
        val active = when {
            target == HomePage.BOOKMARKS -> collection
            route != null -> detail
            else -> BookmarkScope()
        }
        return copy(
            page = target, folder = route,
            query = active.query, tagFilter = active.filter, sourceFilter = active.source,
            savedBookmarks = collection.takeIf { target == HomePage.FOLDERS },
            savedFolder = detail.takeUnless { target == HomePage.FOLDERS && route != null },
        )
    }
}

enum class HomePage { BOOKMARKS, FOLDERS }

/** A null route means no directory scope. A route with a null ID is the unfiled view. */
data class FolderRoute(val id: String? = null) {
    internal fun existsIn(folders: List<BookmarkFolder>) = id == null || folders.any { it.id == id }
}

data class BookmarkScope(
    val query: String = "",
    val filter: TagFilter = TagFilter(),
    val source: SourceFilter = SourceFilter.ALL,
    val folder: FolderRoute? = null,
)

/** Display, drag and selection share this key. Opening, editing and pinning use the item. */
internal data class BookmarkRow(val item: BookmarkItem, val entry: FolderEntry? = null) {
    val id get() = entry?.entryId ?: item.id
    val key get() = entry?.let { SelectionKey.Entry(it.entryId) } ?: SelectionKey.Bookmark(item.id)
}

internal fun BookmarkScope.rowsIn(
    library: LibrarySnapshot,
    preferences: LibrarySortPreferences = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL),
    locale: Locale = Locale.getDefault(),
): List<BookmarkRow> {
    val rows = if (folder?.id != null) {
        val byId = library.bookmarks.associateBy { it.id }
        LibraryOrdering.entries(library, folder.id, query, filter, preferences, locale).map {
            BookmarkRow(byId.getValue(it.bookmarkId), it)
        }
    } else {
        val scope = if (folder == null) library else library.copy(bookmarks = library.unfiled())
        LibraryOrdering.bookmarks(scope, query, filter, preferences, locale).map { BookmarkRow(it) }
    }
    return when (source) {
        SourceFilter.ALL -> rows
        SourceFilter.WEB -> rows.filterNot { it.item.isLocal }
        SourceFilter.LOCAL -> rows.filter { it.item.isLocal }
    }
}

/** Apply the same directory boundaries to the displayed list and to a manual reorder. */
internal fun visibleFolders(
    folders: List<BookmarkFolder>,
    folder: FolderRoute?,
    query: String,
): List<BookmarkFolder> = when {
    folder != null && folder.id == null -> emptyList()
    folder != null || query.isBlank() -> LibraryFolders.children(folders, folder?.id)
    else -> LibraryFolders.matchingIds(folders, query).let { ids -> folders.filter { it.id in ids } }
}

enum class SourceFilter { ALL, WEB, LOCAL }

enum class OrderTarget { BOOKMARKS, TAGS, FOLDERS }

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
    val folder: FolderRoute? = null,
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
    val folderDestination: FolderDestination? = null,
    internal val folderChanged: Boolean = false,
    internal val entryId: String? = null,
    val placementCount: Int = 0,
) {
    val folderId get() = (folderDestination as? FolderDestination.Existing)?.id
    val newFolder get() = folderDestination as? FolderDestination.New
    val isLocal: Boolean get() = sourceType != BookmarkSourceType.WEB
}
