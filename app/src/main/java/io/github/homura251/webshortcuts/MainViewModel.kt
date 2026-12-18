package io.github.homura251.webshortcuts

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.nextImageVersion
import io.github.homura251.webshortcuts.data.BookmarkSourceType
import io.github.homura251.webshortcuts.shortcuts.BrowserCatalog
import io.github.homura251.webshortcuts.ui.SourceFilter
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.UrlNormalizer
import io.github.homura251.webshortcuts.data.LibraryTags
import io.github.homura251.webshortcuts.data.TagChanges
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.FolderSortField
import io.github.homura251.webshortcuts.data.TagSortField
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryEntries
import io.github.homura251.webshortcuts.data.LibraryUndo
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.data.OrderConflictException
import io.github.homura251.webshortcuts.ui.OrderTarget
import io.github.homura251.webshortcuts.ui.ReorderUiState
import io.github.homura251.webshortcuts.ui.TagEditorUiState
import io.github.homura251.webshortcuts.ui.TagEditMode
import io.github.homura251.webshortcuts.icons.IconFetchResult
import io.github.homura251.webshortcuts.icons.CropRect
import io.github.homura251.webshortcuts.ui.EditorUiState
import io.github.homura251.webshortcuts.ui.BookmarkScope
import io.github.homura251.webshortcuts.ui.HomePage
import io.github.homura251.webshortcuts.ui.HomeUiState
import io.github.homura251.webshortcuts.ui.LibraryClipboard
import io.github.homura251.webshortcuts.ui.stageClipboard
import io.github.homura251.webshortcuts.ui.unambiguousEntries
import io.github.homura251.webshortcuts.ui.FolderRoute
import io.github.homura251.webshortcuts.ui.visibleFolders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

data class OrganizationMessage(val text: String, val token: Long)

private data class PendingOrganizationUndo(val token: Long, val epoch: Long, val change: LibraryUndo)

/** Owns editor lifetime and guards late network results against URL/mode/editor changes. */
class MainViewModel(application: Application, private val savedState: SavedStateHandle) :
    AndroidViewModel(application) {
    private val container = (application as WebShortcutsApplication).container
    private val repository = container.repository
    private val drafts = EditorDraftStore(application)
    private val mutableState = MutableStateFlow(HomeUiState())
    val state = mutableState.asStateFlow()
    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()
    private val organizationMessage = MutableStateFlow<OrganizationMessage?>(null)
    val organizationMessages = organizationMessage.filterNotNull()
    private var undoSequence = 0L
    private var pendingOrganizationUndo: PendingOrganizationUndo? = null

    private var original: BookmarkItem? = null
    private var autoImage: IconFetchResult? = null
    private var autoImageUrl: String? = null
    private var autoImageFetchedAt: Long? = null
    private var customImage: Bitmap? = null
    private var customOriginal: Bitmap? = null
    private var customOriginalDirty = false
    private var customDraftName: String? = null
    private var originalDraftName: String? = null
    private var lastAttemptedUrl: String? = null
    private var fetchJob: Job? = null
    private var previewJob: Job? = null
    private var importJob: Job? = null
    private var sourceJob: Job? = null
    private var localImportJob: Job? = null
    private var editorEpoch = 0
    private var fetchEpoch = 0
    private var importEpoch = 0
    private var previewEpoch = 0
    private val refreshingIds = mutableSetOf<String>()
    private var libraryUiRestored = false

    init {
        viewModelScope.launch {
            container.sortPreferences.state.collect { sorting -> mutableState.update { it.copy(sorting = sorting) } }
        }
        viewModelScope.launch {
            container.transferGate.busy.collect { busy ->
                mutableState.update { it.copy(transferBusy = busy, clipboard = it.clipboard?.takeIf { clip ->
                    clip.epoch == container.transferGate.epoch
                }) }
                if (busy && mutableState.value.reorder?.saving == false) {
                    publishReorder(null)
                    notify("导入导出已开始，请结束后重新整理顺序")
                }
            }
        }
        viewModelScope.launch {
            repository.library.collect { library ->
                val previousTargets = mutableState.value.tagEditor?.targetIds
                val previousEditor = mutableState.value.editor
                mutableState.update { home ->
                    val known = library.tags.map { it.id }.toSet()
                    val updated = home.copy(bookmarks = library.bookmarks, tags = library.tags, folders = library.folders,
                        entries = library.entries,
                        editor = home.editor?.let { it.copy(tagIds = it.tagIds.intersect(known)).withCurrentFolder(library) },
                        tagEditor = home.tagEditor?.let { sheet -> sheet.copy(selectedIds = sheet.selectedIds.intersect(known)) })
                    if (libraryUiRestored) updated.pruneScopes() else updated
                }
                if (libraryUiRestored) {
                    persistLibraryUi()
                    if (previousEditor != mutableState.value.editor) persistEditor()
                    val sheet = mutableState.value.tagEditor
                    if (previousTargets != null && previousTargets != sheet?.targetIds) publishTagEditor(sheet)
                }
                mutableState.value.reorder?.let { draft ->
                    if (!draft.saving && !reorderMatches(draft, library)) {
                        publishReorder(null)
                        notify("收藏、文件夹或标签已发生变化，请重新进入整理")
                    }
                }
            }
        }
        viewModelScope.launch {
            repository.loadError.collect { error -> mutableState.update { it.copy(error = error) } }
        }
        viewModelScope.launch {
            try {
                repository.load()
                if (repository.loadError.value == null) {
                    restoreLibraryUi()
                    restoreEditor()
                    restoreTagEditor()
                    restoreReorder()
                    container.mutationMutex.withLock { cleanUnusedIcons() }
                }
                drafts.prune(listOfNotNull(customDraftName, originalDraftName).toSet())
                mutableState.update { it.copy(loading = false) }
            } catch (error: Exception) {
                rethrowCancellation(error)
                mutableState.update { it.copy(loading = false, error = "无法读取本地收藏，原文件已保留。请重新打开应用重试。") }
            }
        }
    }

    fun setPage(page: HomePage) = navigate { it.selectPage(page) }

    fun openFolder(route: FolderRoute) = navigate { it.openFolder(route) }

    fun navigateBack() = navigate { it.navigateBack() }

    private fun navigate(change: (HomeUiState) -> HomeUiState) {
        if (container.transferGate.busy.value || !mutableState.value.canNavigate) return
        mutableState.update(change)
        persistLibraryUi()
    }

    fun setFolderQuery(value: String) {
        val home = mutableState.value
        if (!home.folderIndex || !home.canNavigate || container.transferGate.busy.value) return
        savedState["folders.search"] = value
        mutableState.update { it.copy(folderQuery = value) }
    }

    fun setQuery(value: String) {
        val home = mutableState.value
        if (home.selectionMode || home.reorder != null) return
        savedState[if (home.inFolder) "folder.query" else "home.query"] = value
        mutableState.update { it.copy(query = value) }
    }

    fun refreshBrowsers() {
        viewModelScope.launch {
            try {
                val browsers = withContext(Dispatchers.IO) { BrowserCatalog.list(getApplication()) }
                mutableState.update { it.copy(browsers = browsers) }
            } catch (error: Exception) {
                rethrowCancellation(error)
                notify("暂时无法读取浏览器列表，请稍后返回重试")
            }
        }
    }

    fun setBrowser(packageName: String?) {
        val editor = mutableState.value.editor ?: return
        if (editor.saving || editor.isLocal) return
        changeEditor { it.copy(browserPackage = packageName, dirty = true) }
    }

    fun setSourceFilter(value: SourceFilter) {
        val home = mutableState.value
        if (home.folderIndex || home.selectionMode || home.reorder != null) return
        savedState[if (home.inFolder) "folder.sourceFilter" else "home.sourceFilter"] = value.name
        mutableState.update { it.copy(sourceFilter = value) }
    }

    /** Copies the chosen document before exposing a draft; no persisted URI grant is needed. */
    fun importLocalPage(uri: Uri, replaceExisting: Boolean = false) {
        val home = mutableState.value
        if (transferBlocked() || home.loading || home.error != null || home.selectionMode || localImportJob?.isActive == true) return
        val existingEditor = home.editor
        if (existingEditor != null && (!replaceExisting || !existingEditor.isLocal || existingEditor.saving)) {
            notify("请先保存或关闭正在编辑的收藏")
            return
        }
        val epoch = editorEpoch
        val collectionEpoch = container.transferGate.epoch
        mutableState.update { it.copy(importingLocal = true, editor = it.editor?.copy(importingFile = true)) }
        localImportJob = viewModelScope.launch {
            try {
                container.mutationMutex.withLock {
                    container.transferGate.requireWritable(collectionEpoch)
                    val imported = container.localPageStore.importDocument(uri)
                    if (epoch != editorEpoch || !container.transferGate.allowsMutation(collectionEpoch)) {
                        container.localPageStore.delete(imported.fileName)
                        return@withLock
                    }
                    val inferredTitle = imported.displayName.substringBeforeLast('.').take(160).ifBlank { "本地网页" }
                    if (existingEditor == null) {
                        beginEditor(null, EditorUiState(id = UUID.randomUUID().toString(), isNew = true,
                            title = inferredTitle, mode = IconSourceMode.GENERATED, dirty = true,
                            sourceType = imported.sourceType, localFileName = imported.fileName,
                            localDisplayName = imported.displayName, tagIds = home.tagFilter.ids,
                            folderDestination = home.activeFolder?.id?.let { FolderDestination.Existing(it) }))
                    } else {
                        changeEditor { it.copy(sourceType = imported.sourceType, localFileName = imported.fileName,
                            localDisplayName = imported.displayName, importingFile = false, dirty = true, error = null) }
                    }
                }
            } catch (error: Exception) {
                rethrowCancellation(error)
                val message = error.message?.take(180) ?: "本地网页导入失败，请重新选择文件"
                if (existingEditor != null) changeEditor { it.copy(importingFile = false, error = message) }
                notify(message)
            } finally {
                mutableState.update { it.copy(importingLocal = false, editor = it.editor?.copy(importingFile = false)) }
            }
        }
    }

    fun setTagFilter(filter: TagFilter) {
        val home = mutableState.value
        if (home.folderIndex || home.selectionMode || home.reorder != null) return
        val next = filter.prune(repository.library.value.tags)
        val key = if (home.inFolder) "folder" else "home"
        savedState["$key.tagIds"] = ArrayList(next.ids)
        savedState["$key.untagged"] = next.untagged
        mutableState.update { it.copy(tagFilter = next) }
    }

    fun toggleTagFilter(id: String) = setTagFilter(mutableState.value.tagFilter.toggle(id))

    fun setSorting(value: LibrarySortPreferences) {
        if (mutableState.value.selectionMode || transferBlocked()) return
        container.sortPreferences.update(value)
    }

    fun beginReorder(target: OrderTarget, query: String = "") {
        val home = mutableState.value
        if (home.folderIndex && target == OrderTarget.BOOKMARKS) return
        if (home.loading || home.error != null || home.selectionMode || home.tagSaving ||
            home.editor != null || home.tagEditor != null || transferBlocked()) return
        if ((target == OrderTarget.BOOKMARKS && home.sorting.bookmarks != BookmarkSortField.MANUAL) ||
            (target == OrderTarget.TAGS && home.sorting.tags != TagSortField.MANUAL) ||
            (target == OrderTarget.FOLDERS && (home.page != HomePage.FOLDERS || home.sorting.folders != FolderSortField.MANUAL))) return
        val library = repository.library.value
        val search = when (target) {
            OrderTarget.BOOKMARKS -> home.query
            OrderTarget.TAGS -> query
            OrderTarget.FOLDERS -> if (home.folderIndex) home.folderQuery else ""
        }
        val draft = ReorderUiState(target, library.orderIds(target, home.activeFolder), emptyList(), search,
            if (target == OrderTarget.BOOKMARKS) home.tagFilter else TagFilter(), container.transferGate.epoch,
            sourceFilter = home.sourceFilter, folder = home.activeFolder)
        val ids = reorderScope(draft, library)
        if (ids.size < 2) { notify("至少需要两项才能整理顺序"); return }
        publishReorder(draft.copy(orderedIds = ids))
    }

    /** Start from the displayed order without changing the user's sorting preference until a drop is saved. */
    fun beginBookmarkDrag(visibleIds: List<String>): Boolean {
        val home = mutableState.value
        if (home.loading || home.error != null || home.selectionMode || home.tagSaving || home.importingLocal ||
            home.editor != null || home.tagEditor != null || transferBlocked()) return false
        if (visibleIds.isEmpty()) return false
        val library = repository.library.value
        val ids = visibleIds.toList()
        val draft = ReorderUiState(
            target = OrderTarget.BOOKMARKS,
            baseOrder = library.orderIds(OrderTarget.BOOKMARKS, home.activeFolder),
            orderedIds = ids,
            query = home.query,
            filter = home.tagFilter,
            epoch = container.transferGate.epoch,
            sourceFilter = home.sourceFilter,
            inline = true,
            initialOrder = ids,
            folder = home.activeFolder,
        )
        // Stale UI IDs, duplicate IDs and a changed filter must never move hidden or missing items.
        if (!reorderMatches(draft, library)) return false
        publishReorder(draft)
        return true
    }

    /** Folder rows use the same long-press drag lifecycle as bookmarks. */
    fun beginFolderDrag(visibleIds: List<String>): Boolean {
        val home = mutableState.value
        if (home.loading || home.error != null || home.selectionMode || home.folderSaving || home.tagSaving ||
            home.editor != null || home.tagEditor != null || transferBlocked() || visibleIds.isEmpty()) return false
        val library = repository.library.value
        val ids = visibleIds.toList()
        val draft = ReorderUiState(
            target = OrderTarget.FOLDERS,
            baseOrder = library.folders.map { it.id },
            orderedIds = ids,
            query = if (home.folderIndex) home.folderQuery else "",
            epoch = container.transferGate.epoch,
            inline = true,
            initialOrder = ids,
            folder = home.activeFolder,
        )
        if (!reorderMatches(draft, library)) return false
        publishReorder(draft)
        return true
    }

    fun moveReorder(id: String, toIndex: Int) {
        val draft = mutableState.value.reorder ?: return
        if (draft.saving) return
        val from = draft.orderedIds.indexOf(id)
        if (from < 0 || toIndex !in draft.orderedIds.indices || from == toIndex) return
        val moved = draft.orderedIds.toMutableList().apply { add(toIndex, removeAt(from)) }
        val ordered = if (draft.target == OrderTarget.FOLDERS) {
            val folders = repository.library.value.folders.associateBy { it.id }
            val source = folders[id] ?: return
            val siblings = moved.filter { folders[it]?.parentId == source.parentId }.iterator()
            // A search can interleave multiple branches. Reordering siblings must not move
            // other branches past their hidden children in the persisted global order.
            draft.orderedIds.map { if (folders[it]?.parentId == source.parentId) siblings.next() else it }
        } else moved
        publishReorder(draft.copy(orderedIds = ordered, error = null))
    }

    fun cancelReorder() {
        if (mutableState.value.reorder?.saving == true) return
        publishReorder(null)
    }

    fun saveReorder() {
        val draft = mutableState.value.reorder ?: return
        if (draft.saving) return
        if (draft.inline && draft.orderedIds == draft.initialOrder) {
            publishReorder(null)
            return
        }
        mutableState.update { it.copy(reorder = draft.copy(saving = true, error = null)) }
        viewModelScope.launch {
            var organization: LibraryUndo? = null
            try {
                container.mutationMutex.withLock {
                    if (!container.transferGate.allowsMutation(draft.epoch) || !reorderMatches(draft, repository.librarySnapshot()))
                        throw OrderConflictException()
                    when (draft.target) {
                        OrderTarget.BOOKMARKS -> if (draft.folder == null) {
                            repository.reorderBookmarks(draft.baseOrder, draft.orderedIds)
                        } else {
                            organization = repository.reorderEntries(draft.folder.id, draft.baseOrder, draft.orderedIds)
                        }
                        OrderTarget.TAGS -> repository.reorderTags(draft.baseOrder, draft.orderedIds)
                        OrderTarget.FOLDERS -> repository.reorderFolders(draft.baseOrder, draft.orderedIds)
                    }
                    if (draft.inline) {
                        val current = container.sortPreferences.state.value
                        val sorting = when (draft.target) {
                            OrderTarget.BOOKMARKS -> current.copy(bookmarks = BookmarkSortField.MANUAL)
                            OrderTarget.FOLDERS -> current.copy(folders = FolderSortField.MANUAL)
                            OrderTarget.TAGS -> current
                        }
                        if (sorting != current) {
                            container.sortPreferences.update(sorting)
                            mutableState.update { it.copy(sorting = sorting) }
                        }
                    }
                }
                publishReorder(null)
                organization?.let { offerOrganizationUndo(it, "目录顺序已保存", draft.epoch) }
                    ?: notify("手动顺序已保存")
            } catch (error: Exception) {
                rethrowCancellation(error)
                if (error is OrderConflictException) { publishReorder(null); notify(error.message.orEmpty()) }
                else if (draft.inline) {
                    publishReorder(null)
                    notify("顺序保存失败，已恢复原顺序。请检查剩余空间后重试")
                } else publishReorder(draft.copy(error = "顺序保存失败，请检查剩余空间后重试"))
            }
        }
    }

    private fun LibrarySnapshot.orderIds(target: OrderTarget, route: FolderRoute?): List<String> = when (target) {
        OrderTarget.BOOKMARKS -> if (route == null) bookmarks.map { it.id }
            else LibraryEntries.inFolder(this, route.id).map { it.entryId }
        OrderTarget.TAGS -> tags.map { it.id }
        OrderTarget.FOLDERS -> folders.map { it.id }
    }

    private fun reorderScope(draft: ReorderUiState, library: LibrarySnapshot): List<String> = when (draft.target) {
        OrderTarget.BOOKMARKS -> BookmarkScope(draft.query, draft.filter, draft.sourceFilter, draft.folder).idsIn(library)
        OrderTarget.TAGS -> library.tags.filter { it.name.contains(draft.query.trim(), true) }.map { it.id }
        OrderTarget.FOLDERS -> visibleFolders(library.folders, draft.folder, draft.query).map { it.id }
    }

    private fun reorderMatches(draft: ReorderUiState, library: LibrarySnapshot): Boolean {
        val home = mutableState.value
        if (draft.target == OrderTarget.BOOKMARKS && (home.folderIndex || draft.query != home.query ||
            draft.filter != home.tagFilter || draft.sourceFilter != home.sourceFilter)) return false
        if (draft.target == OrderTarget.FOLDERS && (home.page != HomePage.FOLDERS ||
            (home.folderIndex && draft.query != home.folderQuery))) return false
        if (draft.target != OrderTarget.TAGS && draft.folder != home.activeFolder) return false
        return library.orderIds(draft.target, draft.folder) == draft.baseOrder && draft.orderedIds.distinct().size == draft.orderedIds.size &&
            reorderScope(draft, library).toSet() == draft.orderedIds.toSet()
    }

    private fun publishReorder(draft: ReorderUiState?) {
        REORDER_KEYS.forEach { savedState.remove<Any?>(it) }
        // An active finger gesture cannot be resumed after process recreation.
        if (draft != null && !draft.inline) {
            savedState["order.target"] = draft.target.name
            savedState["order.base"] = ArrayList(draft.baseOrder)
            savedState["order.ids"] = ArrayList(draft.orderedIds)
            savedState["order.query"] = draft.query
            savedState["order.tags"] = ArrayList(draft.filter.ids)
            savedState["order.untagged"] = draft.filter.untagged
            savedState["order.source"] = draft.sourceFilter.name
            saveRoute("order.folder", draft.folder)
        }
        mutableState.update { it.copy(reorder = draft) }
    }

    private fun restoreReorder() {
        val target = savedState.get<String>("order.target") ?: return
        val draft = runCatching { ReorderUiState(OrderTarget.valueOf(target),
            savedState.get<ArrayList<String>>("order.base").orEmpty(), savedState.get<ArrayList<String>>("order.ids").orEmpty(),
            savedState["order.query"] ?: "", TagFilter(savedState.get<ArrayList<String>>("order.tags").orEmpty().toSet(),
                savedState["order.untagged"] ?: false), container.transferGate.epoch,
            sourceFilter = SourceFilter.valueOf(savedState.get<String>("order.source") ?: "ALL"),
            folder = readRoute("order.folder")) }.getOrNull()
        val home = mutableState.value
        if (draft != null && draft.orderedIds.size >= 2 && !home.selectionMode && home.editor == null && home.tagEditor == null &&
            !container.transferGate.busy.value && reorderMatches(draft, repository.library.value)) publishReorder(draft)
        else { publishReorder(null); notify("收藏、文件夹或标签已发生变化，请重新进入整理") }
    }

    fun select(item: BookmarkItem) {
        val home = mutableState.value
        // Legacy body-only callers may select a directory row only when it is unambiguous.
        val key = if (home.inFolder) home.entries.singleOrNull {
            it.bookmarkId == item.id && it.folderId == home.activeFolder?.id
        }?.entryId ?: return else item.id
        selectRow(key)
    }

    fun selectRow(key: String) {
        val home = mutableState.value
        if (transferBlocked() || home.tagSaving || home.loading || home.error != null || home.folderIndex ||
            key !in home.visibleBookmarkIds()) return
        val selected = if (key in home.selectedIds) home.selectedIds - key else home.selectedIds + key
        savedState["home.selecting"] = true
        savedState["home.selected"] = ArrayList(selected)
        mutableState.update { it.copy(selectionMode = true, selectedIds = selected) }
    }

    private fun BookmarkScope.idsIn(library: LibrarySnapshot): List<String> {
        val matching = LibraryTags.filter(library.bookmarks, library.tags, query, filter)
            .filter { matchesSource(it, source) }.mapTo(linkedSetOf()) { it.id }
        if (folder == null) return matching.toList()
        return LibraryEntries.inFolder(library, folder.id).filter { it.bookmarkId in matching }.map { it.entryId }
    }

    private fun HomeUiState.visibleBookmarkIds(): Set<String> =
        if (folderIndex) emptySet() else BookmarkScope(query, tagFilter, sourceFilter, activeFolder)
            .idsIn(library).toSet()

    fun selectAll() {
        val home = mutableState.value
        if (!home.selectionMode || home.tagSaving || home.folderSaving) return
        val ids = home.visibleBookmarkIds()
        savedState["home.selected"] = ArrayList(ids)
        mutableState.update { it.copy(selectedIds = ids) }
    }

    fun cancelSelection() {
        if (mutableState.value.tagSaving || mutableState.value.folderSaving) return
        savedState["home.selecting"] = false
        savedState["home.selected"] = arrayListOf<String>()
        mutableState.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    fun editTags(item: BookmarkItem) {
        if (transferBlocked()) return
        val home = mutableState.value
        if (item.id !in home.ownerIds(home.visibleBookmarkIds())) return
        val latest = repository.library.value.bookmarks.firstOrNull { it.id == item.id } ?: return
        publishTagEditor(TagEditorUiState(setOf(item.id), initialIds = latest.tagIds, selectedIds = latest.tagIds))
    }

    fun editEditorTags() {
        val editor = mutableState.value.editor ?: return
        if (editor.saving || transferBlocked()) return
        publishTagEditor(TagEditorUiState(setOf(editor.id), initialIds = editor.tagIds,
            selectedIds = editor.tagIds, newNames = editor.newTagNames, forEditor = true))
    }

    fun editBatchTags(remove: Boolean) {
        val home = mutableState.value
        if (home.selectedIds.isEmpty() || home.tagSaving || transferBlocked()) return
        val owners = home.ownerIds(home.selectedIds)
        if (owners.isNotEmpty()) publishTagEditor(TagEditorUiState(owners, if (remove) TagEditMode.REMOVE else TagEditMode.ADD))
    }

    fun toggleEditorTag(id: String) {
        val sheet = mutableState.value.tagEditor ?: return
        if (sheet.saving) return
        publishTagEditor(sheet.copy(selectedIds = if (id in sheet.selectedIds) sheet.selectedIds - id else sheet.selectedIds + id,
            pendingName = "", error = null))
    }

    fun removeEditorTag(id: String) {
        val sheet = mutableState.value.tagEditor ?: return
        if (sheet.saving) return
        publishTagEditor(sheet.copy(selectedIds = sheet.selectedIds - id, pendingName = "", error = null))
    }

    fun toggleNewTag(name: String) {
        val sheet = mutableState.value.tagEditor ?: return
        if (sheet.saving) return
        publishTagEditor(sheet.copy(newNames = sheet.newNames.filterNot { it == name }, pendingName = "", error = null))
    }

    fun addDraftTag(raw: String) {
        val sheet = mutableState.value.tagEditor ?: return
        if (sheet.saving || sheet.mode == TagEditMode.REMOVE || raw.isBlank()) return
        try {
            publishTagEditor(stageTag(sheet, raw))
        } catch (error: IllegalArgumentException) { publishTagEditor(sheet.copy(pendingName = raw.take(160), error = error.message)) }
    }

    fun setPendingTagName(value: String) {
        val sheet = mutableState.value.tagEditor ?: return
        if (sheet.saving) return
        publishTagEditor(sheet.copy(pendingName = value.take(160), error = null))
    }

    private fun stageTag(sheet: TagEditorUiState, raw: String): TagEditorUiState {
        if (raw.isBlank() || sheet.mode == TagEditMode.REMOVE) return sheet
        val name = LibraryTags.name(raw)
        val existing = repository.library.value.tags.firstOrNull { LibraryTags.key(it.name) == LibraryTags.key(name) }
        val pending = (sheet.newNames + name).distinctBy(LibraryTags::key)
        val unresolved = pending.count { value -> repository.library.value.tags.none { LibraryTags.key(it.name) == LibraryTags.key(value) } }
        if (existing == null) require(repository.library.value.tags.size + unresolved <= LibraryTags.MAX_TAGS) { "标签数量已达到上限（2000）" }
        return if (existing != null) sheet.copy(selectedIds = sheet.selectedIds + existing.id,
            newNames = sheet.newNames.filterNot { LibraryTags.key(it) == LibraryTags.key(name) }, pendingName = "", error = null)
        else sheet.copy(newNames = pending, pendingName = "", error = null)
    }

    fun dismissTagEditor() {
        if (mutableState.value.tagEditor?.saving == true) return
        publishTagEditor(null)
    }

    fun applyTagEditor() {
        val epoch = container.transferGate.epoch
        val before = mutableState.value.tagEditor ?: return
        if (before.saving || transferBlocked()) return
        val sheet = try { stageTag(before, before.pendingName) }
            catch (error: IllegalArgumentException) { publishTagEditor(before.copy(error = error.message)); return }
        if (sheet.forEditor) {
            changeEditor { it.copy(tagIds = sheet.selectedIds, newTagNames = sheet.newNames, dirty = true) }
            publishTagEditor(null)
            return
        }
        val changes = when (sheet.mode) {
            TagEditMode.SET -> TagChanges(sheet.selectedIds - sheet.initialIds, sheet.initialIds - sheet.selectedIds, sheet.newNames)
            TagEditMode.ADD -> TagChanges(addIds = sheet.selectedIds, newNames = sheet.newNames)
            TagEditMode.REMOVE -> TagChanges(removeIds = sheet.selectedIds)
        }
        publishTagEditor(before.copy(saving = true, error = null))
        mutableState.update { it.copy(tagSaving = true) }
        viewModelScope.launch {
            try {
                val count = container.mutationMutex.withLock {
                    container.transferGate.requireWritable(epoch)
                    repository.applyTags(sheet.targetIds, changes)
                }
                publishTagEditor(null)
                mutableState.update { it.copy(tagSaving = false) }
                cancelSelection()
                notify("已更新 $count 条收藏的标签")
            } catch (error: Exception) {
                rethrowCancellation(error)
                publishTagEditor(before.copy(error = "标签未保存。${error.message.orEmpty().take(120)}"))
                mutableState.update { it.copy(tagSaving = false) }
            }
        }
    }

    fun setCatalogTagName(value: String) {
        if (mutableState.value.tagSaving || transferBlocked()) return
        updateCatalogTagName(value.take(160))
    }

    private fun updateCatalogTagName(value: String) {
        savedState["tags.catalogInput"] = value
        mutableState.update { it.copy(newTagName = value, tagError = null) }
    }

    fun createTag(name: String) {
        if (name.isBlank()) return
        mutateCatalog(onSuccess = {
            if (mutableState.value.newTagName == name) updateCatalogTagName("")
        }) { repository.createTag(name); Unit }
    }
    fun renameTag(id: String, name: String) = mutateCatalog { repository.renameTag(id, name) }
    fun deleteTag(id: String) = mutateCatalog { repository.deleteTag(id) }

    private fun mutateCatalog(onSuccess: () -> Unit = {}, announce: Boolean = true, block: suspend (Long) -> Unit) {
        val epoch = container.transferGate.epoch
        if (transferBlocked() || mutableState.value.tagSaving) return
        mutableState.update { it.copy(tagSaving = true, tagError = null) }
        viewModelScope.launch {
            try {
                container.mutationMutex.withLock { container.transferGate.requireWritable(epoch); block(epoch) }
                onSuccess()
                if (announce) notify("标签已保存")
            } catch (error: Exception) {
                rethrowCancellation(error)
                val message = error.message?.take(160) ?: "标签保存失败，请重试"
                mutableState.update { it.copy(tagError = message) }
                notify(message)
            }
            finally { mutableState.update { it.copy(tagSaving = false) } }
        }
    }

    fun setNewFolderName(value: String) {
        if (mutableState.value.folderSaving) return
        val input = value.take(160)
        savedState["folders.input"] = input
        mutableState.update { it.copy(newFolderName = input, folderError = null) }
    }

    fun createFolder(name: String, parentId: String? = null) {
        if (name.isBlank()) return
        mutateFolder {
            val created = repository.createFolder(name, parentId)
            savedState["folders.input"] = ""
            mutableState.update { home ->
                // The repository may finish before its flow reaches the UI.
                val updated = home.copy(folders = repository.library.value.folders, newFolderName = "", folderSaving = false)
                updated.openFolder(FolderRoute(created.id))
            }
            persistLibraryUi()
            notify("已创建文件夹")
        }
    }

    fun renameFolder(id: String, name: String) = mutateFolder {
        repository.renameFolder(id, name)
        notify("文件夹已重命名")
    }

    fun deleteFolder(id: String) = mutateFolder {
        repository.deleteFolder(id)
        notify("文件夹已删除，收藏仍保留在全部收藏")
    }

    fun moveFolder(id: String, parentId: String?) = mutateFolder { epoch ->
        repository.moveFolder(id, parentId)?.let { offerOrganizationUndo(it, "文件夹已移动", epoch) }
    }

    fun moveBookmarkToFolder(id: String, folderId: String?) {
        val home = mutableState.value
        if (id !in home.visibleBookmarkIds()) return
        mutateFolder { epoch ->
            val current = repository.librarySnapshot()
            val copy = !home.inFolder && current.unambiguousEntries(setOf(id)) == null
            val change = when {
                home.inFolder -> {
                    check(current.entries.any { it.entryId == id && it.folderId == home.activeFolder?.id }) {
                        "快捷方式位置已变，请重新选择"
                    }
                    repository.moveEntriesWithUndo(setOf(id), folderId)
                }
                copy -> repository.copyBookmarksWithUndo(setOf(id), folderId)
                else -> repository.moveBookmarksWithUndo(setOf(id), folderId)
            }
            change?.let { offerOrganizationUndo(it, if (copy) "已添加快捷方式" else "快捷方式已移动", epoch) }
        }
    }

    fun addTagToBookmark(bookmarkId: String, tagId: String) {
        if (!mutableState.value.canNavigate) return
        mutateCatalog(announce = false) { epoch ->
            repository.addTagWithUndo(bookmarkId, tagId)?.let { offerOrganizationUndo(it, "已添加标签", epoch) }
        }
    }

    fun createFolderWithBookmark(name: String, parentId: String?, bookmarkId: String) {
        if (name.isBlank()) return
        val home = mutableState.value
        mutateFolder { epoch ->
            val source = repository.librarySnapshot()
            val ids = setOf(bookmarkId)
            val copy = !home.inFolder && source.unambiguousEntries(ids) == null
            val undo = when {
                home.inFolder -> {
                    check(source.entries.any { it.entryId == bookmarkId && it.folderId == home.activeFolder?.id }) {
                        "快捷方式位置已变，请重新选择"
                    }
                    repository.createFolderAndMoveEntries(name, parentId, ids)
                }
                copy -> repository.createFolderAndCopyBookmarks(name, parentId, ids)
                else -> repository.createFolderAndMoveBookmarks(name, parentId, ids)
            }
            val snapshot = repository.library.value
            savedState["folders.input"] = ""
            mutableState.update { home ->
                home.copy(folders = snapshot.folders, bookmarks = snapshot.bookmarks, entries = snapshot.entries,
                    newFolderName = "")
            }
            persistLibraryUi()
            offerOrganizationUndo(undo, if (copy) "已创建文件夹并添加快捷方式" else "已创建文件夹并移入收藏", epoch)
        }
    }

    fun moveSelectedBookmarks(folderId: String?) {
        val home = mutableState.value
        if (!home.selectionMode || home.selectedIds.isEmpty() || home.folderIndex) return
        val scope = BookmarkScope(home.query, home.tagFilter, home.sourceFilter, home.activeFolder)
        mutateFolder(moving = true) { epoch ->
            val current = repository.librarySnapshot()
            check(scope.idsIn(current).toSet().containsAll(home.selectedIds)) { "所选收藏已变化，请重新选择" }
            val copy = !home.inFolder && current.unambiguousEntries(home.selectedIds) == null
            val change = when {
                home.inFolder -> repository.moveEntriesWithUndo(home.selectedIds, folderId)
                copy -> repository.copyBookmarksWithUndo(home.selectedIds, folderId)
                else -> repository.moveBookmarksWithUndo(home.selectedIds, folderId)
            }
            mutableState.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
            persistLibraryUi()
            change?.let { offerOrganizationUndo(it, if (copy) "已添加 ${it.count} 个快捷方式" else "已移动 ${it.count} 个快捷方式", epoch) }
        }
    }

    fun stageShortcuts(ids: Set<String>, cut: Boolean) {
        val home = mutableState.value
        if (transferBlocked() || home.loading || home.tagSaving || !home.visibleBookmarkIds().containsAll(ids)) return
        val staged = home.stageClipboard(ids, cut, container.transferGate.epoch)
            ?: return notify("请在具体文件夹中选择要剪切的快捷方式")
        mutableState.update { it.copy(clipboard = staged, selectionMode = false, selectedIds = emptySet(), folderError = null) }
        persistLibraryUi()
    }

    fun cutFolder(id: String) {
        val home = mutableState.value
        if (!home.canNavigate || transferBlocked()) return
        val source = home.folders.firstOrNull { it.id == id } ?: return
        val clip = LibraryClipboard.Folder(source, container.transferGate.epoch)
        mutableState.update { it.copy(clipboard = clip, folderError = null) }
    }

    fun cancelClipboard() {
        if (!mutableState.value.folderSaving) mutableState.update { it.copy(clipboard = null, folderError = null) }
    }

    fun pasteHere(destination: FolderRoute? = mutableState.value.activeFolder) {
        val home = mutableState.value
        val clip = home.clipboard ?: return
        if (!clip.allowedIn(home, destination)) return notify("请选择其他目标文件夹")
        mutateFolder { epoch ->
            check(clip.epoch == epoch && mutableState.value.clipboard === clip) { "收藏库已变化，请重新选择" }
            val undo = clip.paste(repository, destination?.id)
            mutableState.update { it.copy(clipboard = null) }
            undo?.let { offerOrganizationUndo(it, if (clip.cut) "已移动 ${it.count} 项" else "已粘贴 ${it.count} 个快捷方式", epoch) }
        }
    }

    fun removeShortcuts(ids: Set<String>) {
        val home = mutableState.value
        if (!home.inFolder || ids.isEmpty() || !home.visibleBookmarkIds().containsAll(ids)) return
        mutateFolder(moving = home.selectionMode) { epoch ->
            check(repository.librarySnapshot().entries.count { it.entryId in ids && it.folderId == home.activeFolder?.id } == ids.size) {
                "快捷方式位置已变化，未执行移除"
            }
            val undo = repository.removeEntriesWithUndo(ids)
            mutableState.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
            persistLibraryUi()
            offerOrganizationUndo(undo, "已移除 ${undo.count} 个快捷方式，收藏仍保留", epoch)
        }
    }

    fun duplicateBookmark(bookmarkId: String) {
        val home = mutableState.value
        if (bookmarkId !in home.ownerIds(home.visibleBookmarkIds())) return
        mutateFolder { epoch ->
            val copy = container.duplicateBookmark(bookmarkId, home.activeFolder?.id, epoch)
            val undo = LibraryUndo.Duplicate(repository.library.value, copy.id)
            offerOrganizationUndo(undo, "已创建独立副本", epoch)
        }
    }

    private fun offerOrganizationUndo(change: LibraryUndo, message: String, epoch: Long) {
        val token = ++undoSequence
        pendingOrganizationUndo = PendingOrganizationUndo(token, epoch, change)
        organizationMessage.value = OrganizationMessage(message, token)
    }

    fun dismissOrganizationMessage(token: Long) {
        if (organizationMessage.value?.token == token) organizationMessage.value = null
        if (pendingOrganizationUndo?.token == token) pendingOrganizationUndo = null
    }

    fun undoOrganization(token: Long) {
        val pending = pendingOrganizationUndo?.takeIf { it.token == token } ?: return
        if (organizationMessage.value?.token == token) organizationMessage.value = null
        if (pending.epoch != container.transferGate.epoch) {
            pendingOrganizationUndo = null
            notify("导入已改变收藏，已保留当前数据")
            return
        }
        val home = mutableState.value
        if (home.loading || home.error != null || home.folderSaving || home.tagSaving || home.transferBusy ||
            home.importingLocal || home.editor != null || home.tagEditor != null || home.reorder != null) {
            organizationMessage.value = OrganizationMessage("当前操作完成后可撤销", token)
            return
        }
        mutableState.update { it.copy(folderSaving = true, folderError = null) }
        viewModelScope.launch {
            try {
                val restored = container.mutationMutex.withLock {
                    container.transferGate.requireWritable(pending.epoch)
                    val copy = (pending.change as? LibraryUndo.Duplicate)?.copied
                    if (copy != null && container.shortcutPublisher.isPinned(copy.id)) return@withLock false
                    val restored = repository.undo(pending.change)
                    if (copy != null && restored) {
                        // Metadata is already committed; orphan cleanup can also be retried at launch.
                        runCatching {
                            copy.localFileName?.let { name ->
                                if (repository.bookmarks.value.none { it.localFileName == name }) container.localPageStore.delete(name)
                            }
                            cleanUnusedIcons()
                        }
                    }
                    restored
                }
                if (pendingOrganizationUndo?.token == token) pendingOrganizationUndo = null
                notify(if (restored) "已撤销整理" else "收藏或文件夹已变化，未覆盖后续修改")
            } catch (error: Exception) {
                rethrowCancellation(error)
                if (pending.epoch == container.transferGate.epoch) {
                    organizationMessage.value = OrganizationMessage("撤销失败，请重试", token)
                } else {
                    pendingOrganizationUndo = null
                    notify("导入已改变收藏，已保留当前数据")
                }
            } finally {
                mutableState.update { it.copy(folderSaving = false) }
            }
        }
    }

    private fun mutateFolder(moving: Boolean = false, block: suspend (Long) -> Unit) {
        val home = mutableState.value
        val epoch = container.transferGate.epoch
        if (home.loading || home.error != null || home.tagSaving || home.importingLocal || home.editor != null || home.reorder != null ||
            home.tagEditor != null || home.selectionMode != moving || transferBlocked()) return
        mutableState.update { it.copy(folderSaving = true, folderError = null) }
        viewModelScope.launch {
            try {
                container.mutationMutex.withLock { container.transferGate.requireWritable(epoch); block(epoch) }
            } catch (error: Exception) {
                rethrowCancellation(error)
                val message = error.message?.take(160) ?: "文件夹保存失败，请重试"
                mutableState.update { it.copy(folderError = message) }
                notify(message)
            } finally { mutableState.update { it.copy(folderSaving = false) } }
        }
    }

    /** A folder can disappear while either tab is active, including during full replacement. */
    private fun HomeUiState.pruneScopes(): HomeUiState {
        val collection = bookmarkScope
        val detail = folderScope?.takeIf { it.folder?.existsIn(folders) == true }
            ?.let { it.copy(filter = it.filter.prune(tags)) }
        val next = showScopes(page, collection.copy(filter = collection.filter.prune(tags)), detail, folder != null)
        if (!next.selectionMode && next.tagEditor == null) return next
        // Replacing a library may keep an item's ID but move it outside the open folder.
        val visible = next.visibleBookmarkIds()
        return next.copy(
            selectionMode = next.selectionMode && !next.folderIndex,
            selectedIds = next.selectedIds.intersect(visible),
            tagEditor = next.tagEditor?.let { sheet ->
                if (sheet.forEditor) sheet else sheet.copy(targetIds = sheet.targetIds.intersect(next.ownerIds(visible)))
                    .takeIf { it.targetIds.isNotEmpty() }
            },
        )
    }

    // Empty IDs cannot occur in the catalog. Reserve "" for an explicit unfiled scope.
    private fun saveRoute(key: String, route: FolderRoute?) {
        if (route == null) savedState.remove<String>(key) else savedState[key] = route.id.orEmpty()
    }

    private fun readRoute(key: String) = savedState.get<String>(key)?.let { FolderRoute(it.ifEmpty { null }) }

    private fun saveScope(key: String, scope: BookmarkScope) {
        savedState["$key.query"] = scope.query
        savedState["$key.sourceFilter"] = scope.source.name
        savedState["$key.tagIds"] = ArrayList(scope.filter.ids)
        savedState["$key.untagged"] = scope.filter.untagged
    }

    private fun readScope(key: String) = BookmarkScope(
        query = savedState["$key.query"] ?: "",
        source = SourceFilter.entries.firstOrNull { it.name == savedState.get<String>("$key.sourceFilter") } ?: SourceFilter.ALL,
        filter = TagFilter(savedState.get<ArrayList<String>>("$key.tagIds").orEmpty().toSet(),
            savedState["$key.untagged"] ?: false),
    )

    private fun persistLibraryUi() {
        val home = mutableState.value
        savedState["home.page"] = home.page.name
        savedState["folders.search"] = home.folderQuery
        savedState["folders.showDetail"] = home.folder != null
        saveRoute("folder.id", home.folderScope?.folder)
        saveScope("home", home.bookmarkScope)
        saveScope("folder", home.folderScope ?: BookmarkScope())
        savedState["home.selecting"] = home.selectionMode
        savedState["home.selected"] = ArrayList(home.selectedIds)
    }

    private fun restoreLibraryUi() {
        val library = repository.library.value
        val page = HomePage.entries.firstOrNull { it.name == savedState.get<String>("home.page") } ?: HomePage.BOOKMARKS
        val selected = savedState.get<ArrayList<String>>("home.selected").orEmpty().toSet()
        mutableState.update {
            it.copy(bookmarks = library.bookmarks, tags = library.tags, folders = library.folders, entries = library.entries,
                folderQuery = savedState["folders.search"] ?: "",
                newFolderName = savedState["folders.input"] ?: "",
                selectionMode = savedState["home.selecting"] ?: false, selectedIds = selected,
                newTagName = savedState["tags.catalogInput"] ?: "")
                .showScopes(page, readScope("home"), readScope("folder").copy(folder = readRoute("folder.id")),
                    savedState["folders.showDetail"] ?: false)
                .pruneScopes()
        }
        libraryUiRestored = true
        persistLibraryUi()
    }

    private fun publishTagEditor(sheet: TagEditorUiState?) {
        TAG_SHEET_KEYS.forEach { savedState.remove<Any?>(it) }
        if (sheet != null) {
            savedState["tags.targets"] = ArrayList(sheet.targetIds)
            savedState["tags.mode"] = sheet.mode.name
            savedState["tags.initial"] = ArrayList(sheet.initialIds)
            savedState["tags.selected"] = ArrayList(sheet.selectedIds)
            savedState["tags.names"] = ArrayList(sheet.newNames)
            savedState["tags.input"] = sheet.pendingName
            savedState["tags.editor"] = sheet.forEditor
        }
        mutableState.update { it.copy(tagEditor = sheet) }
    }

    private fun restoreTagEditor() {
        val targets = savedState.get<ArrayList<String>>("tags.targets")?.toSet() ?: return
        val forEditor = savedState.get<Boolean>("tags.editor") ?: false
        val home = mutableState.value
        val validTargets = when {
            forEditor -> targets.intersect(setOfNotNull(home.editor?.id))
            else -> targets.intersect(home.ownerIds(home.visibleBookmarkIds()))
        }
        if (validTargets.isEmpty()) { publishTagEditor(null); return }
        val known = repository.library.value.tags.map { it.id }.toSet()
        publishTagEditor(TagEditorUiState(validTargets,
            mode = runCatching { TagEditMode.valueOf(savedState["tags.mode"] ?: "SET") }.getOrDefault(TagEditMode.SET),
            initialIds = savedState.get<ArrayList<String>>("tags.initial").orEmpty().intersect(known),
            selectedIds = savedState.get<ArrayList<String>>("tags.selected").orEmpty().intersect(known),
            newNames = savedState.get<ArrayList<String>>("tags.names").orEmpty(),
            pendingName = savedState["tags.input"] ?: "", forEditor = forEditor))
    }

    fun add(url: String = "", title: String = "") {
        if (transferBlocked()) return
        if (mutableState.value.loading || mutableState.value.selectionMode) return
        if (mutableState.value.error != null) {
            notify("本地数据尚未成功读取，请重新打开应用后重试")
            return
        }
        if (mutableState.value.editor?.dirty == true) {
            notify("请先保存或关闭正在编辑的收藏")
            return
        }
        val home = mutableState.value
        beginEditor(null, EditorUiState(id = UUID.randomUUID().toString(), isNew = true, title = title, url = url,
            dirty = url.isNotBlank(), tagIds = home.tagFilter.ids,
            folderDestination = home.activeFolder?.id?.let { FolderDestination.Existing(it) }))
        if (url.isNotBlank()) onUrlFocusLost()
    }

    fun edit(item: BookmarkItem) = openBookmarkEditor(item, null)

    fun editEntry(item: BookmarkItem, entryId: String) = openBookmarkEditor(item, entryId)

    private fun openBookmarkEditor(item: BookmarkItem, entryId: String?) {
        if (transferBlocked()) return
        val locations = repository.library.value.entries.filter { it.bookmarkId == item.id }
        val placement = if (entryId == null) locations.singleOrNull() else locations.firstOrNull { it.entryId == entryId }
            ?: return notify("此快捷方式已被移除")
        beginEditor(item, EditorUiState(
            id = item.id, isNew = false, title = item.title, url = item.url,
            mode = item.selectedIconSource, sourceLabel = item.iconDescription,
            hasCustomImage = item.customImagePath != null, cropRect = item.customCrop,
            tagIds = item.tagIds, initialTagIds = item.tagIds,
            entryId = placement?.entryId,
            multipleLocations = placement == null && locations.size > 1,
            folderDestination = placement?.folderId?.let { FolderDestination.Existing(it) },
            browserPackage = item.browserPackage, sourceType = item.sourceType,
            localFileName = item.localFileName, localDisplayName = item.localDisplayName,
        ))
    }

    fun setEditorFolder(folderId: String?) =
        setEditorFolderDestination(folderId?.let { FolderDestination.Existing(it) })

    fun setEditorFolderDestination(destination: FolderDestination?) {
        val editor = mutableState.value.editor ?: return
        if (editor.saving || editor.importingFile || editor.multipleLocations || transferBlocked()) return
        val library = repository.library.value
        if (destination == editor.folderDestination) return
        if (destination is FolderDestination.Existing && library.folders.none { it.id == destination.id }) return
        val current = editor.currentFolder(library)
        val changed = destination != current?.let { FolderDestination.Existing(it) }
        changeEditor { it.copy(folderDestination = destination, folderChanged = changed, dirty = true, error = null) }
    }

    fun toggleBookmarkEditorTag(tagId: String) {
        val editor = mutableState.value.editor ?: return
        if (editor.saving || editor.importingFile || transferBlocked()) return
        if (repository.library.value.tags.none { it.id == tagId }) return
        changeEditor { draft ->
            draft.copy(tagIds = if (tagId in draft.tagIds) draft.tagIds - tagId else draft.tagIds + tagId, dirty = true)
        }
    }

    private fun EditorUiState.currentFolder(library: LibrarySnapshot): String? =
        if (entryId == null) library.bookmarks.firstOrNull { it.id == id }?.folderId
        else library.entries.firstOrNull { it.entryId == entryId && it.bookmarkId == id }?.folderId

    // A pending folder keeps its name and parent even if the parent disappears. The user
    // can choose a replacement without losing the draft or silently filing it at the root.
    private fun EditorUiState.withCurrentFolder(library: LibrarySnapshot): EditorUiState {
        if (newFolder != null || multipleLocations) return this
        if ((isNew || folderChanged) && FolderRoute(folderId).existsIn(library.folders)) return this
        val current = currentFolder(library)
        return copy(folderDestination = current?.let { FolderDestination.Existing(it) }, folderChanged = false)
    }

    private fun beginEditor(item: BookmarkItem?, editor: EditorUiState, loadCropSource: Boolean = true) {
        cancelEditorJobs()
        original = item
        autoImage = null
        autoImageUrl = null
        autoImageFetchedAt = null
        customImage = null
        customOriginal = null
        customOriginalDirty = false
        customDraftName = null
        originalDraftName = null
        lastAttemptedUrl = null
        persistEditor(editor)
        mutableState.update { it.copy(editor = editor) }
        updatePreview()
        if (loadCropSource && item?.customOriginalPath != null) {
            val epoch = editorEpoch
            sourceJob = viewModelScope.launch {
                val source = container.iconStore.readOriginal(item.customOriginalPath)
                if (epoch != editorEpoch) return@launch
                customOriginal = source
                changeEditor { it.copy(cropSource = source, canCrop = source != null) }
            }
        }
    }

    fun dismissEditor() {
        if (mutableState.value.editor?.saving == true || mutableState.value.editor?.importingFile == true) return
        closeEditor()
    }

    private fun closeEditor() {
        val discarded = customDraftName
        val discardedOriginal = originalDraftName
        cancelEditorJobs()
        original = null
        autoImage = null
        customImage = null
        customOriginal = null
        customOriginalDirty = false
        customDraftName = null
        originalDraftName = null
        DRAFT_KEYS.forEach { savedState.remove<Any?>(it) }
        if (mutableState.value.tagEditor?.forEditor == true) publishTagEditor(null)
        // A closed editor must already have no restorable draft when subscribers observe it.
        mutableState.update { it.copy(editor = null) }
        viewModelScope.launch { drafts.delete(discarded); drafts.delete(discardedOriginal) }
    }

    fun setTitle(value: String) {
        if (mutableState.value.editor?.saving == true) return
        changeEditor { it.copy(title = value, titleError = null, dirty = true) }
        updatePreview()
    }

    fun setUrl(value: String) {
        if (mutableState.value.editor?.saving == true || mutableState.value.editor?.isLocal == true) return
        fetchJob?.cancel()
        fetchEpoch++
        lastAttemptedUrl = null
        changeEditor { it.copy(url = value, urlError = null, loading = importJob?.isActive == true, error = null, statusMessage = null, dirty = true) }
        updatePreview()
    }

    fun setMode(value: IconSourceMode) {
        if (mutableState.value.editor?.saving == true || importJob?.isActive == true) return
        if (value == IconSourceMode.AUTO && mutableState.value.editor?.isLocal == true) return
        fetchJob?.cancel()
        fetchEpoch++
        changeEditor { it.copy(mode = value, loading = false, error = null, dirty = true) }
        updatePreview()
        if (value == IconSourceMode.AUTO && !hasAutoImageForCurrentUrl()) fetchIcon(force = true)
    }

    fun onUrlFocusLost() {
        val editor = mutableState.value.editor ?: return
        if (editor.isLocal || editor.saving || editor.url.isBlank()) return
        val normalized = normalizeOrShowError(editor.url) ?: return
        changeEditor { current -> current.copy(
            url = normalized,
            title = current.title.ifBlank { Uri.parse(normalized).host.orEmpty().removePrefix("www.") },
            urlError = null,
        ) }
        updatePreview()
        if (editor.mode == IconSourceMode.AUTO && !hasAutoImageForCurrentUrl()) fetchIcon(force = false)
    }

    fun refetchIcon() = fetchIcon(force = true)

    private fun fetchIcon(force: Boolean) {
        val editor = mutableState.value.editor ?: return
        if (editor.isLocal || editor.mode != IconSourceMode.AUTO || editor.saving || importJob?.isActive == true) return
        val target = normalizeOrShowError(editor.url) ?: return
        if (fetchJob?.isActive == true && lastAttemptedUrl == target) return
        if (!force && lastAttemptedUrl == target) return
        fetchJob?.cancel()
        lastAttemptedUrl = target
        val epoch = editorEpoch
        val requestEpoch = ++fetchEpoch
        changeEditor { it.copy(loading = true, error = null, statusMessage = null, urlError = null) }
        fetchJob = viewModelScope.launch {
            try {
                val result = container.siteIconDiscoverer.fetch(target)
                if (!isCurrentRequest(epoch, requestEpoch, target)) return@launch
                if (result != null) {
                    autoImage = result
                    autoImageUrl = target
                    autoImageFetchedAt = System.currentTimeMillis()
                    changeEditor { it.copy(loading = false, sourceLabel = result.description, error = null,
                        statusMessage = "已获取新图标，保存后应用并请求桌面同步", dirty = true) }
                } else {
                    val cached = hasAutoImageForCurrentUrl()
                    changeEditor { it.copy(loading = false, error = if (cached) "暂未获取到新图标，已保留缓存图标" else "未能获取高清图标，已使用默认字母图标") }
                }
                updatePreview()
            } catch (error: Exception) {
                rethrowCancellation(error)
                if (isCurrentRequest(epoch, requestEpoch, target)) {
                    changeEditor { it.copy(loading = false, error = "未能获取高清图标，已保留可用图标或使用字母图标") }
                    updatePreview()
                }
            }
        }
    }

    fun importImage(uri: Uri) {
        val editor = mutableState.value.editor ?: return
        if (editor.saving || editor.importingFile) return
        fetchJob?.cancel()
        fetchEpoch++
        importJob?.cancel()
        sourceJob?.cancel()
        val epoch = editorEpoch
        val requestEpoch = ++importEpoch
        changeEditor { it.copy(loading = true, error = null) }
        importJob = viewModelScope.launch {
            try {
                val imported = container.iconImporter.importEditable(uri)
                val bitmap = imported.fitted
                if (epoch != editorEpoch || requestEpoch != importEpoch) return@launch
                val name = drafts.write(editor.id, bitmap)
                val sourceName = try { drafts.write(editor.id, imported.original) }
                    catch (error: Exception) { drafts.delete(name); throw error }
                if (epoch != editorEpoch || requestEpoch != importEpoch) {
                    drafts.delete(name); drafts.delete(sourceName); return@launch
                }
                val previousName = customDraftName
                val previousOriginal = originalDraftName
                customImage = bitmap
                customOriginal = imported.original
                customOriginalDirty = true
                customDraftName = name
                originalDraftName = sourceName
                importJob = null // The image is ready before the UI enables Save or another edit.
                changeEditor { it.copy(mode = IconSourceMode.CUSTOM, loading = false, error = null, statusMessage = null,
                    hasCustomImage = true, dirty = true, canCrop = true, centerCrop = false,
                    cropSource = imported.original, cropRect = null) }
                updatePreview()
                drafts.delete(previousName)
                drafts.delete(previousOriginal)
            } catch (error: Exception) {
                rethrowCancellation(error)
                if (epoch == editorEpoch && requestEpoch == importEpoch) {
                    importJob = null
                    changeEditor { it.copy(loading = false, error = "无法导入这张图片。请选择不超过 5 MB、边长不超过 4096 像素的 PNG、JPEG 或 WebP 图片。") }
                }
            }
        }
    }

    fun setCenterCrop(crop: Boolean) {
        val source = customOriginal ?: return
        val side = minOf(source.width, source.height).toFloat()
        val rect = if (crop) CropRect((source.width - side) / (2f * source.width),
            (source.height - side) / (2f * source.height),
            (source.width + side) / (2f * source.width), (source.height + side) / (2f * source.height)) else null
        applyCustomCrop(rect, centerCrop = crop)
    }

    fun applyCustomCrop(crop: CropRect?) = applyCustomCrop(crop, centerCrop = false)

    private fun applyCustomCrop(crop: CropRect?, centerCrop: Boolean) {
        val editor = mutableState.value.editor ?: return
        val source = customOriginal ?: return
        if (editor.saving || importJob?.isActive == true || editor.mode != IconSourceMode.CUSTOM) return
        val epoch = editorEpoch
        val requestEpoch = ++importEpoch
        changeEditor { it.copy(loading = true, error = null, statusMessage = null) }
        importJob = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.Default) { container.iconProcessor.crop(source, crop) }
                val name = drafts.write(editor.id, bitmap)
                if (epoch != editorEpoch || requestEpoch != importEpoch) { drafts.delete(name); return@launch }
                val previousName = customDraftName
                customImage = bitmap
                customDraftName = name
                importJob = null
                changeEditor { it.copy(centerCrop = centerCrop, cropRect = crop, loading = false, dirty = true) }
                updatePreview()
                drafts.delete(previousName)
            } catch (error: Exception) {
                rethrowCancellation(error)
                if (epoch == editorEpoch && requestEpoch == importEpoch) {
                    importJob = null
                    changeEditor { it.copy(loading = false, error = "无法保存裁切预览，请重试") }
                }
            }
        }
    }

    fun save() {
        val collectionEpoch = container.transferGate.epoch
        if (transferBlocked()) return
        val editor = mutableState.value.editor ?: return
        if (editor.saving || editor.importingFile) return
        if (importJob?.isActive == true) { notify("请等待图片处理完成后保存"); return }
        if (customOriginalDirty && customOriginal == null) {
            changeEditor { it.copy(error = "原图草稿已过期，请重新导入图片后保存，或放弃本次编辑") }
            return
        }
        val url = if (editor.isLocal) "" else normalizeOrShowError(editor.url) ?: return
        if (editor.isLocal && container.localPageStore.resolve(editor.localFileName.orEmpty()) == null) {
            changeEditor { it.copy(error = "本地文件已不可用，请重新导入后保存") }
            return
        }
        val title = editor.title.trim()
        if (title.isEmpty() || title.length > 160 || title.any { it.isISOControl() }) {
            changeEditor { it.copy(titleError = "请输入 1–160 个字符的网站名称，不包含换行") }
            return
        }
        if (editor.mode == IconSourceMode.CUSTOM && customImage == null && original?.customImagePath == null) {
            changeEditor { it.copy(error = "请先选择一张自定义图片，或切换图标模式") }
            return
        }
        val continueAutomaticFetch = !editor.isLocal && editor.mode == IconSourceMode.AUTO &&
            (fetchJob?.isActive == true || lastAttemptedUrl != url)
        fetchJob?.cancel()
        fetchEpoch++
        changeEditor { it.copy(saving = true, loading = false, error = null) }
        val pendingAuto = autoImage.takeIf { autoImageUrl == url }
        val pendingCustom = customImage
        val pendingOriginal = customOriginal.takeIf { customOriginalDirty }
        val changes = TagChanges(editor.tagIds - editor.initialTagIds, editor.initialTagIds - editor.tagIds, editor.newTagNames)
        val filingOnly = !editor.isNew && original?.let {
            it.title == title && it.url == url && it.selectedIconSource == editor.mode &&
                it.browserPackage == editor.browserPackage && it.sourceType == editor.sourceType &&
                it.localFileName == editor.localFileName && it.localDisplayName == editor.localDisplayName
        } == true && pendingAuto == null && pendingCustom == null && pendingOriginal == null
        viewModelScope.launch {
            var saved = false
            var wasPinned = false
            var synced = false
            var backgroundFetch: BookmarkItem? = null
            try {
                container.mutationMutex.withLock {
                    container.transferGate.requireWritable(collectionEpoch)
                    val latest = repository.find(editor.id)
                    check(editor.isNew || latest != null) { "此收藏已被删除" }
                    val previous = latest ?: original
                    if (filingOnly) {
                        if (editor.folderChanged) {
                            repository.save(checkNotNull(latest).copy(folderId = editor.folderId,
                                updatedAt = System.currentTimeMillis()), changes, editor.newFolder, editor.entryId,
                                changePlacement = editor.folderChanged)
                        } else repository.applyTags(setOf(editor.id), changes)
                        saved = true
                        synced = true
                        return@withLock
                    }
                    val version = nextImageVersion(previous?.imageVersion ?: 0)
                    val sameUrl = previous?.url == url
                    var autoPath = previous?.autoImagePath.takeIf { sameUrl }
                    var customPath = previous?.customImagePath
                    var customOriginalPath = previous?.customOriginalPath
                    if (pendingAuto != null) autoPath = container.iconStore.save(editor.id, version, IconSourceMode.AUTO, pendingAuto.bitmap)
                    if (pendingCustom != null) customPath = container.iconStore.save(editor.id, version, IconSourceMode.CUSTOM, pendingCustom)
                    if (pendingOriginal != null) customOriginalPath = container.iconStore.saveOriginal(editor.id, version, pendingOriginal)
                    val now = System.currentTimeMillis()
                    val item = BookmarkItem(
                        id = editor.id, title = title, url = url, selectedIconSource = editor.mode,
                        autoImagePath = autoPath, customImagePath = customPath,
                        customOriginalPath = customOriginalPath,
                        customCrop = if (pendingCustom != null) editor.cropRect else previous?.customCrop,
                        sourceUrl = pendingAuto?.sourceUrl ?: previous?.sourceUrl.takeIf { sameUrl },
                        imageVersion = version,
                        lastFetchedAt = if (pendingAuto != null) autoImageFetchedAt ?: now else previous?.lastFetchedAt.takeIf { sameUrl },
                        iconDescription = pendingAuto?.description ?: previous?.iconDescription.takeIf { sameUrl },
                        createdAt = previous?.createdAt ?: now, updatedAt = now,
                        tagIds = previous?.tagIds.orEmpty(),
                        folderId = if (editor.isNew || editor.folderChanged) editor.folderId else previous?.folderId,
                        browserPackage = if (editor.isLocal) null else editor.browserPackage,
                        sourceType = editor.sourceType, localFileName = editor.localFileName,
                        localDisplayName = editor.localDisplayName,
                    )
                    val committed = repository.save(item, changes, editor.newFolder, editor.entryId.takeIf { editor.folderChanged },
                        changePlacement = editor.folderChanged)
                    saved = true
                    if (continueAutomaticFetch && committed.autoImagePath == null) backgroundFetch = committed
                    wasPinned = container.shortcutPublisher.isPinned(committed.id)
                    synced = if (wasPinned) try { container.shortcutPublisher.update(committed) } catch (error: Exception) { rethrowCancellation(error); false } else true
                    cleanUnusedIcons()
                }
            } catch (error: Exception) {
                rethrowCancellation(error)
                if (!saved) {
                    changeEditor { it.copy(saving = false, error = "保存失败，原有收藏未被覆盖。${error.message.orEmpty().take(120)}") }
                    return@launch
                }
            }
            closeEditor()
            notify(when {
                filingOnly -> if (editor.folderChanged) "收藏已保存" else "标签已保存"
                backgroundFetch != null -> "已保存，正在继续获取网站图标"
                !synced -> "已保存；桌面更新暂未完成，可在收藏菜单中重试"
                wasPinned -> "已保存并请求更新桌面快捷方式"
                else -> "已保存，可在收藏菜单中添加到桌面"
            })
            // Save is immediate. A late AUTO image still goes through refreshOne's mode/URL/version
            // checks, so it cannot replace a custom image selected after the editor closes.
            backgroundFetch?.let(::refresh)
        }
    }

    fun delete(item: BookmarkItem) {
        val collectionEpoch = container.transferGate.epoch
        if (transferBlocked()) return
        viewModelScope.launch {
            try {
                container.mutationMutex.withLock {
                    container.transferGate.requireWritable(collectionEpoch)
                    repository.delete(item.id)
                    try { container.shortcutPublisher.disable(item.id) } catch (error: Exception) { rethrowCancellation(error) }
                    item.localFileName?.let { file ->
                        if (repository.bookmarks.value.none { it.localFileName == file } && mutableState.value.editor?.localFileName != file)
                            container.localPageStore.delete(file)
                    }
                    cleanUnusedIcons()
                }
                notify("已删除收藏；对应的旧桌面快捷方式将不可用")
            } catch (error: Exception) { rethrowCancellation(error); notify("删除失败，请重试") }
        }
    }

    fun pin(item: BookmarkItem) {
        val collectionEpoch = container.transferGate.epoch
        if (transferBlocked()) return
        viewModelScope.launch {
            try {
                val accepted = container.mutationMutex.withLock {
                    container.transferGate.requireWritable(collectionEpoch)
                    repository.find(item.id)?.let { container.shortcutPublisher.pin(it) } ?: false
                }
                notify(if (accepted) "已向桌面发送添加请求，请在系统提示中确认" else "当前桌面不支持添加，或系统暂时无法处理请求")
            } catch (error: Exception) { rethrowCancellation(error); notify("暂时无法添加到桌面，请稍后重试") }
        }
    }

    fun updateShortcut(item: BookmarkItem) {
        val collectionEpoch = container.transferGate.epoch
        if (transferBlocked()) return
        viewModelScope.launch {
            try {
                if (!container.shortcutPublisher.isPinned(item.id)) {
                    notify("请先将这个网站添加到桌面")
                    return@launch
                }
                val updated = container.mutationMutex.withLock {
                    container.transferGate.requireWritable(collectionEpoch)
                    repository.find(item.id)?.let { container.shortcutPublisher.update(it) } ?: false
                }
                notify(if (updated) "已请求更新桌面快捷方式，实际刷新时间取决于桌面启动器" else "系统暂未接受更新，请稍后重试")
            } catch (error: Exception) { rethrowCancellation(error); notify("桌面更新失败，请稍后重试") }
        }
    }

    fun refresh(item: BookmarkItem) {
        if (transferBlocked()) return
        if (item.isLocal || item.selectedIconSource != IconSourceMode.AUTO) { notify("只有在线网页的自动图标会被刷新"); return }
        if (item.id in mutableState.value.refreshingIds) return
        viewModelScope.launch {
            val result = refreshOne(item)
            // Another refresh already owns the row; do not replace its live feedback.
            if (item.id !in mutableState.value.refreshingIds) notify(result.message)
        }
    }

    fun clearRefreshSummary() { mutableState.update { it.copy(refreshSummary = null) } }

    fun refreshAll() {
        if (transferBlocked()) return
        if (mutableState.value.refreshing) return
        val candidates = repository.bookmarks.value.filter { !it.isLocal && it.selectedIconSource == IconSourceMode.AUTO }
        if (candidates.isEmpty()) { notify("暂无需要刷新的自动图标"); return }
        mutableState.update { it.copy(refreshing = true, refreshCompleted = 0, refreshTotal = candidates.size, refreshSummary = null) }
        viewModelScope.launch {
            var updated = 0
            var pendingSync = 0
            var failed = 0
            var skipped = 0
            var completed = 0
            try {
                for (item in candidates) {
                    when (refreshOne(item)) {
                        RefreshResult.UPDATED, RefreshResult.SYNC_REQUESTED -> updated++
                        RefreshResult.SYNC_PENDING -> { updated++; pendingSync++ }
                        RefreshResult.FAILED -> failed++
                        RefreshResult.SKIPPED -> skipped++
                    }
                    completed++
                    mutableState.update { it.copy(refreshCompleted = completed) }
                }
            } finally {
                val summary = (if (completed < candidates.size) "刷新已停止（$completed/${candidates.size}）：" else "刷新完成：") +
                    "已更新 $updated 个图标，$failed 个保留原图" +
                    (if (skipped > 0) "，$skipped 个已跳过" else "") +
                    (if (pendingSync > 0) "；$pendingSync 个桌面同步待重试" else "")
                mutableState.update { it.copy(refreshing = false, refreshSummary = summary) }
                notify(summary)
            }
        }
    }

    private suspend fun refreshOne(snapshot: BookmarkItem): RefreshResult {
        if (snapshot.isLocal) return RefreshResult.SKIPPED
        val collectionEpoch = container.transferGate.epoch
        if (!container.transferGate.allowsMutation(collectionEpoch)) return RefreshResult.SKIPPED
        synchronized(refreshingIds) {
            if (!refreshingIds.add(snapshot.id)) return RefreshResult.SKIPPED
            mutableState.update { it.copy(
                refreshingIds = refreshingIds.toSet(),
                refreshMessages = it.refreshMessages + (snapshot.id to "正在获取网站图标…"),
            ) }
        }
        var fetched: IconFetchResult? = null
        var outcome = RefreshResult.FAILED
        var cancelled = false
        try {
            val result = container.siteIconDiscoverer.fetch(snapshot.url) ?: return outcome
            fetched = result
            outcome = container.mutationMutex.withLock {
                if (!container.transferGate.allowsMutation(collectionEpoch)) return@withLock RefreshResult.SKIPPED
                val latest = repository.find(snapshot.id) ?: return@withLock RefreshResult.SKIPPED
                // An editor may have saved a custom icon, different URL, or newer auto image during IO.
                if (latest.selectedIconSource != IconSourceMode.AUTO || latest.url != snapshot.url || latest.imageVersion != snapshot.imageVersion) return@withLock RefreshResult.SKIPPED
                val version = nextImageVersion(latest.imageVersion)
                val path = container.iconStore.save(latest.id, version, IconSourceMode.AUTO, result.bitmap)
                val now = System.currentTimeMillis()
                val updated = latest.copy(autoImagePath = path, sourceUrl = result.sourceUrl, iconDescription = result.description, imageVersion = version, lastFetchedAt = now, updatedAt = now)
                repository.save(updated)
                // A saved image is already a successful refresh, even if its launcher update
                // is rate-limited or rejected. Do not report it as a failed download.
                outcome = RefreshResult.UPDATED
                val sync = try {
                    if (!container.shortcutPublisher.isPinned(updated.id)) RefreshResult.UPDATED
                    else if (container.shortcutPublisher.update(updated)) RefreshResult.SYNC_REQUESTED
                    else RefreshResult.SYNC_PENDING
                } catch (error: Exception) { rethrowCancellation(error); RefreshResult.SYNC_PENDING }
                outcome = sync
                cleanUnusedIcons()
                sync
            }
            return outcome
        } catch (error: Exception) {
            cancelled = error is CancellationException
            rethrowCancellation(error)
            return outcome
        } finally {
            fetched?.bitmap?.recycle()
            synchronized(refreshingIds) {
                refreshingIds.remove(snapshot.id)
                mutableState.update { it.copy(
                    refreshingIds = refreshingIds.toSet(),
                    refreshMessages = it.refreshMessages + (snapshot.id to
                        if (cancelled && outcome == RefreshResult.FAILED) "刷新已停止，已保留原图" else outcome.message),
                ) }
            }
        }
    }

    private fun updatePreview() {
        val editor = mutableState.value.editor ?: return
        previewJob?.cancel()
        val epoch = ++previewEpoch
        val origin = original
        val normalizedUrl = runCatching { UrlNormalizer.normalize(editor.url) }.getOrNull()
        val newAuto = autoImage?.bitmap.takeIf { autoImageUrl == normalizedUrl }
        val newCustom = customImage
        val oldAutoValid = origin?.url == normalizedUrl
        val label = when (editor.mode) {
            IconSourceMode.CUSTOM -> if (editor.hasCustomImage) "本地自定义图片 · 仅存于此设备" else "请选择一张图片"
            IconSourceMode.GENERATED -> "字母生成 · 根据域名分配配色"
            IconSourceMode.AUTO -> autoImage?.description.takeIf { autoImageUrl == normalizedUrl } ?: origin?.iconDescription.takeIf { oldAutoValid } ?: "自动发现 · Manifest / Touch Icon / Favicon"
        }
        val sourceUrl = if (editor.mode == IconSourceMode.AUTO)
            autoImage?.sourceUrl.takeIf { autoImageUrl == normalizedUrl } ?: origin?.sourceUrl.takeIf { oldAutoValid } else null
        val fetchedAt = if (editor.mode == IconSourceMode.AUTO)
            autoImageFetchedAt.takeIf { autoImageUrl == normalizedUrl } ?: origin?.lastFetchedAt.takeIf { oldAutoValid } else null
        mutableState.update { it.copy(editor = it.editor?.copy(sourceLabel = label, sourceUrl = sourceUrl, lastFetchedAt = fetchedAt)) }
        previewJob = viewModelScope.launch {
            val bitmap = try {
                withContext(Dispatchers.Default) {
                    when (editor.mode) {
                        IconSourceMode.CUSTOM -> newCustom ?: origin?.let { container.iconResolver.resolve(it.copy(title = editor.title, url = editor.url, selectedIconSource = IconSourceMode.CUSTOM)) } ?: container.iconResolver.generated(editor.title, editor.url)
                        IconSourceMode.GENERATED -> container.iconResolver.generated(editor.title, editor.url)
                        IconSourceMode.AUTO -> newAuto ?: origin?.takeIf { oldAutoValid }?.let { container.iconResolver.resolve(it.copy(title = editor.title, selectedIconSource = IconSourceMode.AUTO)) } ?: container.iconResolver.generated(editor.title, editor.url)
                    }
                }
            } catch (error: Exception) { rethrowCancellation(error); container.iconResolver.generated(editor.title, editor.url) }
            if (epoch == previewEpoch && mutableState.value.editor?.id == editor.id) mutableState.update { it.copy(editor = it.editor?.copy(preview = bitmap)) }
        }
    }

    private fun hasAutoImageForCurrentUrl(): Boolean {
        val url = mutableState.value.editor?.url?.let { runCatching { UrlNormalizer.normalize(it) }.getOrNull() } ?: return false
        return (autoImage != null && autoImageUrl == url) || (original?.url == url && original?.autoImagePath != null)
    }

    private fun isCurrentRequest(epoch: Int, requestEpoch: Int, url: String): Boolean {
        val editor = mutableState.value.editor ?: return false
        return epoch == editorEpoch && requestEpoch == fetchEpoch && editor.mode == IconSourceMode.AUTO && !editor.saving && runCatching { UrlNormalizer.normalize(editor.url) }.getOrNull() == url
    }

    private fun normalizeOrShowError(url: String): String? = try {
        UrlNormalizer.normalize(url)
    } catch (error: IllegalArgumentException) {
        changeEditor { it.copy(urlError = error.message ?: "请输入有效的 http 或 https 网址") }
        null
    }

    private fun changeEditor(transform: (EditorUiState) -> EditorUiState) {
        val editor = mutableState.value.editor ?: return
        val epoch = editorEpoch
        // Subscribers can save or recreate the editor as soon as they observe this state.
        // Commit the matching draft snapshot before publishing readiness or changed coordinates.
        persistEditor(transform(editor))
        mutableState.update { home ->
            if (editorEpoch == epoch && home.editor?.id == editor.id)
                home.copy(editor = home.editor?.let(transform)) else home
        }
    }

    private fun persistEditor(editor: EditorUiState? = mutableState.value.editor) {
        editor ?: return
        savedState["draft.id"] = editor.id
        savedState["draft.new"] = editor.isNew
        savedState["draft.title"] = editor.title
        savedState["draft.url"] = editor.url
        savedState["draft.mode"] = editor.mode.name
        savedState["draft.browser"] = editor.browserPackage
        savedState["draft.sourceType"] = editor.sourceType.name
        savedState["draft.localFile"] = editor.localFileName
        savedState["draft.localName"] = editor.localDisplayName
        savedState["draft.dirty"] = editor.dirty
        savedState["draft.custom"] = customDraftName
        savedState["draft.original"] = originalDraftName
        savedState["draft.tags"] = ArrayList(editor.tagIds)
        savedState["draft.folder"] = editor.folderId
        savedState["draft.entryId"] = editor.entryId
        savedState["draft.multipleLocations"] = editor.multipleLocations
        savedState["draft.newFolder"] = editor.newFolder?.name
        savedState["draft.newFolderParent"] = editor.newFolder?.parentId
        savedState["draft.folderChanged"] = editor.folderChanged
        savedState["draft.initialTags"] = ArrayList(editor.initialTagIds)
        savedState["draft.newTags"] = ArrayList(editor.newTagNames)
        savedState["draft.crop"] = editor.cropRect?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }
    }

    private suspend fun restoreEditor() {
        val id = savedState.get<String>("draft.id") ?: return
        val isNew = savedState.get<Boolean>("draft.new") ?: true
        val previous = if (isNew) null else repository.find(id)
        if (!isNew && previous == null) { DRAFT_KEYS.forEach { savedState.remove<Any?>(it) }; return }
        val title = savedState.get<String>("draft.title").orEmpty()
        val url = savedState.get<String>("draft.url").orEmpty()
        val mode = runCatching { IconSourceMode.valueOf(savedState.get<String>("draft.mode") ?: "AUTO") }.getOrDefault(IconSourceMode.AUTO)
        val dirty = savedState.get<Boolean>("draft.dirty") ?: false
        val customName = savedState.get<String>("draft.custom")
        val sourceName = savedState.get<String>("draft.original")
        val crop = if (savedState.contains("draft.crop")) savedState.get<FloatArray>("draft.crop")?.let { values ->
            runCatching { require(values.size == 4); CropRect(values[0], values[1], values[2], values[3]) }.getOrNull()
        } else previous?.customCrop
        val knownTags = repository.library.value.tags.map { it.id }.toSet()
        val tagIds = if (savedState.contains("draft.tags")) savedState.get<ArrayList<String>>("draft.tags").orEmpty().intersect(knownTags) else previous?.tagIds.orEmpty()
        val initialTags = if (savedState.contains("draft.initialTags")) savedState.get<ArrayList<String>>("draft.initialTags").orEmpty().intersect(knownTags) else previous?.tagIds.orEmpty()
        val newTags = savedState.get<ArrayList<String>>("draft.newTags").orEmpty().toList()
        val destination = savedState.get<String>("draft.newFolder")?.let {
            FolderDestination.New(it, savedState["draft.newFolderParent"])
        } ?: savedState.get<String>("draft.folder")?.let { FolderDestination.Existing(it) }
        val sourceType = runCatching { BookmarkSourceType.valueOf(savedState.get<String>("draft.sourceType") ?: previous?.sourceType?.name ?: "WEB") }.getOrDefault(BookmarkSourceType.WEB)
        beginEditor(previous, EditorUiState(id = id, isNew = isNew, title = title, url = url, mode = mode, dirty = dirty,
            hasCustomImage = previous?.customImagePath != null, cropRect = crop,
            sourceType = sourceType,
            browserPackage = if (savedState.contains("draft.browser")) savedState["draft.browser"] else previous?.browserPackage,
            localFileName = savedState.get<String>("draft.localFile") ?: previous?.localFileName,
            localDisplayName = savedState.get<String>("draft.localName") ?: previous?.localDisplayName,
            folderDestination = destination, folderChanged = savedState["draft.folderChanged"] ?: false,
            entryId = savedState["draft.entryId"], multipleLocations = savedState["draft.multipleLocations"] ?: false,
            tagIds = tagIds, initialTagIds = initialTags, newTagNames = newTags)
            .withCurrentFolder(repository.library.value), loadCropSource = false)
        customImage = drafts.read(customName)
        customDraftName = customName.takeIf { customImage != null }
        val restoredSource = drafts.read(sourceName)
        customOriginal = if (sourceName != null) restoredSource else container.iconStore.readOriginal(previous?.customOriginalPath)
        originalDraftName = sourceName
        customOriginalDirty = sourceName != null
        if (customImage == null && customOriginal != null && (customName != null || sourceName != null)) {
            // A disposable preview can be rebuilt; the original plus coordinates are authoritative.
            try {
                val recovered = withContext(Dispatchers.Default) { container.iconProcessor.crop(customOriginal!!, crop) }
                customDraftName = drafts.write(id, recovered)
                customImage = recovered
            } catch (error: Exception) { rethrowCancellation(error) }
        }
        changeEditor { it.copy(hasCustomImage = customImage != null || previous?.customImagePath != null,
            cropSource = customOriginal, canCrop = customOriginal != null,
            error = when {
                sourceName != null && restoredSource == null -> "原图草稿已过期，请重新导入图片后保存，或放弃本次编辑"
                customName != null && customImage == null -> "图片草稿已过期，请重新选择图片"
                else -> null
            }) }
        updatePreview()
        if (mode == IconSourceMode.AUTO && !hasAutoImageForCurrentUrl() && url.isNotBlank()) fetchIcon(force = true)
    }

    private suspend fun cleanUnusedIcons() {
        try { container.iconStore.cleanup(repository.bookmarks.value) } catch (error: Exception) { rethrowCancellation(error) }
        try { container.localPageStore.cleanup(repository.bookmarks.value,
            listOfNotNull(mutableState.value.editor?.localFileName).toSet())
        } catch (error: Exception) { rethrowCancellation(error) }
    }

    private fun cancelEditorJobs() {
        editorEpoch++
        fetchEpoch++
        importEpoch++
        previewEpoch++
        fetchJob?.cancel()
        previewJob?.cancel()
        importJob?.cancel()
        sourceJob?.cancel()
    }

    fun notify(message: String) { messageChannel.trySend(message) }
    private fun transferBlocked(): Boolean {
        if (mutableState.value.folderSaving) {
            notify("请等待文件夹保存完成")
            return true
        }
        if (mutableState.value.reorder != null) {
            notify("请先完成或取消顺序整理")
            return true
        }
        if (!container.transferGate.busy.value) return false
        notify("导入导出进行中，请完成或取消当前操作")
        return true
    }
    private fun rethrowCancellation(error: Exception) { if (error is CancellationException) throw error }
    private fun matchesSource(item: BookmarkItem, filter: SourceFilter): Boolean = when (filter) {
        SourceFilter.ALL -> true
        SourceFilter.WEB -> !item.isLocal
        SourceFilter.LOCAL -> item.isLocal
    }
    private enum class RefreshResult(val message: String) {
        UPDATED("已更新图标，保存在此设备"),
        SYNC_REQUESTED("已更新图标并请求桌面同步，显示时间由启动器决定"),
        SYNC_PENDING("图标已更新，桌面同步待重试"),
        FAILED("未获取到新图标，已保留原图"),
        SKIPPED("收藏已修改或正在刷新，本次未覆盖"),
    }
    private companion object {
        val REORDER_KEYS = listOf("order.target", "order.base", "order.ids", "order.query", "order.tags", "order.untagged", "order.source", "order.folder")
        val DRAFT_KEYS = listOf("draft.id", "draft.new", "draft.title", "draft.url", "draft.mode", "draft.dirty", "draft.custom", "draft.original", "draft.crop", "draft.tags", "draft.initialTags", "draft.newTags", "draft.browser", "draft.sourceType", "draft.localFile", "draft.localName", "draft.folder", "draft.folderChanged", "draft.entryId", "draft.multipleLocations", "draft.newFolder", "draft.newFolderParent")
        val TAG_SHEET_KEYS = listOf("tags.targets", "tags.mode", "tags.initial", "tags.selected", "tags.names", "tags.input", "tags.editor")
    }
}
