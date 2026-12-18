package io.github.homura251.webshortcuts.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppContextMenu
import io.github.homura251.webshortcuts.core.designsystem.widget.ContextCommand
import io.github.homura251.webshortcuts.core.designsystem.widget.AppPasteBar
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderPicker
import io.github.homura251.webshortcuts.core.designsystem.widget.AppCreateFolderDialog
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryActions
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryBar
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSelectionBar
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryScaffold
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryTopBar
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSymbols
import io.github.homura251.webshortcuts.core.designsystem.widget.rememberLibraryScrollBehavior
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.icons.CropRect
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebShortcutsApp(
    state: HomeUiState,
    iconResolver: IconResolver,
    snackbarHostState: SnackbarHostState,
    onQueryChange: (String) -> Unit,
    onAdd: () -> Unit,
    onEdit: (BookmarkItem) -> Unit,
    onOpen: (BookmarkItem) -> Unit,
    onPin: (BookmarkItem) -> Unit,
    onUpdateShortcut: (BookmarkItem) -> Unit,
    onRefresh: (BookmarkItem) -> Unit,
    onRefreshAll: () -> Unit,
    onDelete: (BookmarkItem) -> Unit,
    onDismissEditor: () -> Unit,
    onTitleChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onUrlFocusLost: () -> Unit,
    onModeChange: (IconSourceMode) -> Unit,
    onPickImage: () -> Unit,
    onRefetchIcon: () -> Unit,
    onSave: () -> Unit,
    onCenterCropChange: (Boolean) -> Unit = {},
    onCropApply: (CropRect?) -> Unit = {},
    onClearRefreshSummary: () -> Unit = {},
    appearance: AppearancePreferences = AppearancePreferences(),
    onAppearanceChange: (AppearancePreferences) -> Unit = {},
    onOpenTransfer: () -> Unit = {},
    tagActions: TagActions = TagActions(),
    sortActions: SortActions = SortActions(),
    onBrowserChange: (String?) -> Unit = {},
    onImportLocal: () -> Unit = {},
    onSourceFilterChange: (SourceFilter) -> Unit = {},
    onPageChange: (HomePage) -> Unit = {},
    onOpenFolder: (FolderRoute) -> Unit = {},
    onFolderQueryChange: (String) -> Unit = {},
    onNavigateBack: () -> Unit = {},
    folderActions: FolderActions = FolderActions(),
    onMoveBookmarkToFolder: (String, String?) -> Unit = { _, _ -> },
    onAddTagToBookmark: (String, String) -> Unit = { _, _ -> },
    onToggleEditorTag: (String) -> Unit = {},
    onCreateFolderWithBookmark: (String, String?, String) -> Unit = { _, _, _ -> },
    shortcuts: ShortcutActions = ShortcutActions(),
) {
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showTagFilter by rememberSaveable { mutableStateOf(false) }
    var showTagManager by rememberSaveable { mutableStateOf(false) }
    var showSelectionMenu by rememberSaveable { mutableStateOf(false) }
    var singleMove by rememberSaveable { mutableStateOf(false) }
    var showMoveFolder by rememberSaveable { mutableStateOf(false) }
    var createParent by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateFolder by rememberSaveable { mutableStateOf(false) }
    var pendingCreatedFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var createWithBookmarkId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSorting by rememberSaveable { mutableStateOf<String?>(null) }
    var sortQuery by rememberSaveable { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<BookmarkItem?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.selectionMode) {
        if (state.selectionMode) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    val pageStates = rememberSaveableStateHolder()
    var savedDetailKeys by rememberSaveable { mutableStateOf(listOf<String>()) }
    val orderedTags = remember(state.bookmarks, state.tags, state.sorting, locale) {
        LibraryOrdering.tags(state.library, state.sorting, locale)
    }
    val orderedFolders = remember(state.entries, state.folders, state.sorting, locale) {
        LibraryOrdering.folders(state.library, state.sorting, locale)
    }
    val folderCounts = remember(state.entries) { LibraryOrdering.entryCounts(state.entries) }
    val copiesOnly = remember(state.selectedIds, state.entries, state.inFolder) {
        !state.inFolder && state.selectedIds.isNotEmpty() && state.library.unambiguousEntries(state.selectedIds) == null
    }
    val selectedFolder = state.activeFolder?.id?.let { id -> state.folders.firstOrNull { it.id == id } }
    val contentKey = when {
        state.loading -> "loading"
        state.page == HomePage.BOOKMARKS -> "bookmarks"
        state.folderIndex -> "folders"
        state.activeFolder?.id == null -> "folder:ungrouped"
        else -> "folder:id:${selectedFolder?.id}"
    }
    val scrollBehavior = key(contentKey) { rememberLibraryScrollBehavior(state.selectionMode, state.folderIndex) }
    LaunchedEffect(contentKey, state.inFolder) {
        if (!state.loading && state.inFolder) {
            // Keep recent parent views when walking a tree, with a bounded saved-state budget.
            val recent = savedDetailKeys.filterNot { it == contentKey } + contentKey
            recent.dropLast(8).forEach(pageStates::removeState)
            savedDetailKeys = recent.takeLast(8)
        }
    }
    val navigationEnabled = state.canNavigate && !showAppearance && !showAbout && !showTagFilter &&
        !showTagManager && !showSelectionMenu && !showMoveFolder && !showCreateFolder && showSorting == null && deleteTarget == null
    val autoCount = state.bookmarks.count { !it.isLocal && it.selectedIconSource == IconSourceMode.AUTO }
    val canRefresh = !state.loading && state.error == null && autoCount > 0 && !state.refreshing &&
        !state.transferBusy && !state.selectionMode && state.reorder == null && !state.importingLocal &&
        !state.folderSaving && !state.tagSaving

    // Lazy rows can retain their click handler across a temporary save or drag lock.
    val canNavigateNow by rememberUpdatedState(navigationEnabled)
    fun navigate(action: () -> Unit) {
        if (!canNavigateNow) return
        focusManager.clearFocus()
        keyboard?.hide()
        action()
    }
    fun createFolder(parentId: String? = state.activeFolder?.id) {
        if (!navigationEnabled) return
        focusManager.clearFocus()
        keyboard?.hide()
        folderActions.nameChange("")
        createParent = parentId
        createWithBookmarkId = null
        pendingCreatedFolder = null
        showCreateFolder = true
    }

    fun manageTags() {
        if (!navigationEnabled) return
        focusManager.clearFocus()
        keyboard?.hide()
        tagActions.catalogNameChange("")
        showTagManager = true
    }
    fun moveBookmarks() {
        if (state.selectedIds.isEmpty() || state.folderSaving || state.tagSaving || state.transferBusy) return
        folderActions.nameChange("")
        singleMove = false
        showMoveFolder = true
    }
    LaunchedEffect(state.loading, state.selectionMode, state.selectedIds.isEmpty(), state.folderSaving) {
        if (!state.loading && !state.folderSaving && (!state.selectionMode || state.selectedIds.isEmpty())) {
            showMoveFolder = false
            showSelectionMenu = false
            singleMove = false
        }
    }

    val clip = state.clipboard
    val canPaste = remember(clip, state.page, state.activeFolder, state.folders, state.canNavigate) {
        clip?.allowedIn(state) == true
    }
    val directory = rememberDirectoryActions(
        state = state, orderedFolders = orderedFolders, folderActions = folderActions,
        onOpenFolder = { route -> navigate { onOpenFolder(route) } },
        onRoot = { navigate { onPageChange(HomePage.FOLDERS) } },
        onCreate = ::createFolder, onAdd = { navigate(onAdd) },
        onSort = {
            sortQuery = if (state.folderIndex) state.folderQuery else ""
            showSorting = if (state.inFolder && state.activeFolder?.id == null) OrderTarget.BOOKMARKS.name
                else OrderTarget.FOLDERS.name
        },
        onCut = shortcuts.cutFolder, onPaste = shortcuts.paste.takeIf { canPaste },
    )

    // Consume Back while an operation owns this page. Selection, reordering and dialogs
    // register their own handlers; a busy operation must not accidentally finish the Activity.
    BackHandler(state.page == HomePage.FOLDERS && state.error == null) { navigate(onNavigateBack) }
    BackHandler(clip != null && state.page == HomePage.BOOKMARKS && state.canNavigate) { shortcuts.cancel() }
    BackHandler(state.selectionMode && state.tagEditor == null) { tagActions.cancelSelection() }
    BackHandler(state.reorder?.inline == true) {
        if (state.reorder?.saving != true) sortActions.cancel()
    }
    // The repository publishes the new folder before dismissing its editor. Wait for both
    // the catalog and successful completion so a failed save never loses the user's input.
    LaunchedEffect(pendingCreatedFolder, state.folders, state.canNavigate, state.newFolderName, state.folderError) {
        val pending = pendingCreatedFolder ?: return@LaunchedEffect
        if (state.folderSaving) return@LaunchedEffect
        if (state.folderError != null) {
            pendingCreatedFolder = null
        } else if (state.canNavigate && state.newFolderName.isEmpty()) {
            state.folders.firstOrNull {
                it.parentId == createParent && LibraryFolders.key(it.name) == LibraryFolders.key(pending.trim())
            }?.let {
                val createdByDrop = createWithBookmarkId != null
                pendingCreatedFolder = null
                showCreateFolder = false
                createWithBookmarkId = null
                focusManager.clearFocus()
                keyboard?.hide()
                if (!createdByDrop && state.activeFolder?.id != it.id) onOpenFolder(FolderRoute(it.id))
            }
        }
    }

    val title = when {
        state.inFolder -> selectedFolder?.name ?: stringResource(R.string.folder_ungrouped)
        state.folderIndex -> stringResource(R.string.folders_title)
        else -> stringResource(R.string.library_bookmarks_title)
    }
    val scopeCount = if (state.inFolder) state.entries.count { it.folderId == state.activeFolder?.id }
        else state.bookmarks.size
    AppLibraryScaffold(
        scrollBehavior = scrollBehavior,
        snackbarHostState = snackbarHostState,
        topBar = {
            AppLibraryTopBar(
                title = title,
                subtitle = if (state.folderIndex) null else stringResource(R.string.tag_bookmark_count, scopeCount),
                onBack = if (state.inFolder) ({ navigate(onNavigateBack) }) else null,
                selectionCount = if (state.selectionMode) state.selectedIds.size else null,
                onCancelSelection = tagActions.cancelSelection,
                enabled = if (state.selectionMode) !state.tagSaving && !state.folderSaving else navigationEnabled,
                scrollBehavior = scrollBehavior,
                trail = if (state.inFolder && !state.selectionMode) ({
                    DirectoryTrail(state, directory) { route -> navigate { onOpenFolder(route) } }
                }) else null,
                actions = {
                    AppLibraryActions(
                        selecting = state.selectionMode,
                        selectAllEnabled = !state.tagSaving && !state.folderSaving,
                        refreshing = state.refreshing,
                        canRefresh = canRefresh,
                        canImportLocal = state.canNavigate,
                        canOpenAppearance = state.canNavigate,
                        canTransfer = state.canNavigate,
                        canManage = navigationEnabled,
                        onSelectAll = tagActions.selectAll,
                        onImportLocal = onImportLocal,
                        onOpenAppearance = { showAppearance = true },
                        onRefreshAll = onRefreshAll,
                        onOpenTransfer = onOpenTransfer,
                        folderView = state.page == HomePage.FOLDERS,
                        onManage = if (state.page == HomePage.FOLDERS) directory.showMenu
                            else ({ navigate { onPageChange(HomePage.FOLDERS) } }),
                        onManageTags = ::manageTags,
                        onAbout = { showAbout = true },
                    )
                },
            )
        },
        bottomBar = {
            if (state.selectionMode) AppSelectionBar(
                enabled = state.selectedIds.isNotEmpty() && !state.folderSaving && !state.tagSaving && !state.transferBusy,
                onMove = ::moveBookmarks,
                onAddTags = { tagActions.editBatch(false) },
                onRemoveTags = { tagActions.editBatch(true) },
                onMore = { showSelectionMenu = true },
                copyInsteadOfMove = copiesOnly,
            ) else if (clip != null) AppPasteBar(
                count = clip.count, cut = clip.cut, choosing = state.page == HomePage.BOOKMARKS,
                unfiled = state.folderIndex && clip !is LibraryClipboard.Folder,
                enabled = navigationEnabled, canPaste = canPaste, onCancel = shortcuts.cancel,
                onPaste = {
                    if (state.page == HomePage.BOOKMARKS) navigate { onPageChange(HomePage.FOLDERS) }
                    else shortcuts.paste()
                },
            ) else AppLibraryBar(
                foldersSelected = state.page == HomePage.FOLDERS,
                enabled = navigationEnabled,
                onBookmarks = { navigate { onPageChange(HomePage.BOOKMARKS) } },
                onFolders = { navigate { onPageChange(HomePage.FOLDERS) } },
                onAdd = { navigate(onAdd) },
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            pageStates.SaveableStateProvider(contentKey) {
                if (state.folderIndex) {
                    FolderPage(
                        state = state,
                        orderedFolders = orderedFolders,
                        onFolderQueryChange = onFolderQueryChange,
                        onOpenFolder = { filter -> navigate { onOpenFolder(filter) } },
                        directory = directory,
                        onCreate = { createFolder() },
                        onShowSorting = { sortQuery = it; showSorting = OrderTarget.FOLDERS.name },
                        sortActions = sortActions,
                        onMoveFolder = folderActions.moveFolder,
                    )
                } else {
                    PullToRefreshBox(
                        isRefreshing = state.refreshing,
                        onRefresh = { if (canRefresh) onRefreshAll() },
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        BookmarkCollection(
                            state = state,
                            iconResolver = iconResolver,
                            layoutMode = appearance.layoutMode,
                            onQueryChange = onQueryChange,
                            onAdd = onAdd,
                            onImportLocal = onImportLocal,
                            onSourceFilterChange = onSourceFilterChange,
                            onLayoutChange = { onAppearanceChange(appearance.copy(layoutMode = it)) },
                            onOpen = onOpen,
                            onPin = onPin,
                            onEdit = onEdit,
                            onRefresh = onRefresh,
                            onUpdateShortcut = onUpdateShortcut,
                            onDelete = { deleteTarget = it },
                            onClearRefreshSummary = onClearRefreshSummary,
                            tagActions = tagActions,
                            sortActions = sortActions,
                            onShowTagFilter = { showTagFilter = true },
                            onShowSorting = { sortQuery = ""; showSorting = OrderTarget.BOOKMARKS.name },
                            onOpenFolder = { route -> navigate { onOpenFolder(route) } },
                            onCreateChildFolder = { createFolder() },
                            directory = directory,
                            shortcuts = shortcuts,
                            onMoveRow = { row ->
                                folderActions.nameChange("")
                                if (row.entry == null) tagActions.select(row.bookmark) else shortcuts.selectEntry(row.id)
                                singleMove = true
                                showMoveFolder = true
                            },
                            onSortFolders = { sortQuery = ""; showSorting = OrderTarget.FOLDERS.name },
                            onMoveBookmarkToFolder = onMoveBookmarkToFolder,
                            onAddTagToBookmark = onAddTagToBookmark,
                            onMoveFolder = folderActions.moveFolder,
                            onCreateFolderWithBookmark = { bookmarkId ->
                                folderActions.nameChange("")
                                createParent = state.activeFolder?.id
                                pendingCreatedFolder = null
                                createWithBookmarkId = bookmarkId
                                showCreateFolder = true
                            },
                        )
                    }
                }
            }
        }
    }

    if (showAppearance) {
        AppearanceSheet(appearance, onAppearanceChange, onDismiss = { showAppearance = false })
    }
    state.editor?.let { editor ->
        BookmarkEditor(
            state = editor,
            onDismiss = onDismissEditor,
            onTitleChange = onTitleChange,
            onUrlChange = onUrlChange,
            onUrlFocusLost = onUrlFocusLost,
            onModeChange = onModeChange,
            onPickImage = onPickImage,
            onRefetchIcon = onRefetchIcon,
            onSave = onSave,
            onCenterCropChange = onCenterCropChange,
            onCropApply = onCropApply,
            tags = orderedTags,
            onEditTags = tagActions.editEditor,
            folders = orderedFolders,
            onFolderChange = folderActions.editorFolder,
            onToggleTag = onToggleEditorTag,
            browsers = state.browsers,
            onBrowserChange = onBrowserChange,
            onImportLocal = onImportLocal,
        )
    }
    if (showTagFilter && !state.selectionMode) TagPanel(stringResource(R.string.filter_tags), { showTagFilter = false }) {
        TagFilterContent(state, tagActions.filter)
    }
    if (showCreateFolder && !state.loading && state.error == null) {
        AppCreateFolderDialog(
            title = stringResource(if (createWithBookmarkId != null) R.string.touch_create_and_move
                else if (createParent == null) R.string.folder_add else R.string.folder_add_child),
            name = state.newFolderName,
            onNameChange = folderActions.nameChange,
            error = state.folderError,
            busy = state.folderSaving || state.transferBusy,
            onConfirm = {
                if (state.canNavigate && state.newFolderName.isNotBlank()) {
                    pendingCreatedFolder = state.newFolderName
                    val bookmarkId = createWithBookmarkId
                    if (bookmarkId == null) folderActions.create(state.newFolderName, createParent)
                    else onCreateFolderWithBookmark(state.newFolderName, createParent, bookmarkId)
                }
            },
            onDismiss = {
                if (!state.folderSaving) {
                    folderActions.nameChange("")
                    pendingCreatedFolder = null
                    createWithBookmarkId = null
                    showCreateFolder = false
                }
            },
        )
    }
    if (showTagManager) TagPanel(stringResource(R.string.manage_tags), {
        if (!state.tagSaving) { tagActions.catalogNameChange(""); showTagManager = false }
    }, !state.tagSaving) {
        TagManagerContent(
            state, tagActions.create, tagActions.rename, tagActions.delete,
            onShowSorting = { sortQuery = it; showSorting = OrderTarget.TAGS.name },
            onNewNameChange = tagActions.catalogNameChange,
        )
    }
    if (showSelectionMenu && state.selectionMode) {
        val actions = buildList {
            if (!copiesOnly) add(ContextCommand(R.string.shortcut_cut, AppSymbols.ContentCut, "batch_cut") {
                showSelectionMenu = false
                shortcuts.stage(state.selectedIds, true)
            })
            add(ContextCommand(R.string.shortcut_copy, AppSymbols.ContentCopy, "batch_copy") {
                showSelectionMenu = false
                shortcuts.stage(state.selectedIds, false)
            })
            if (state.inFolder) add(ContextCommand(R.string.shortcut_remove_selected, AppSymbols.Remove, "batch_remove") {
                showSelectionMenu = false
                shortcuts.remove(state.selectedIds)
            })
        }
        AppContextMenu(stringResource(R.string.shortcut_batch, state.selectedIds.size), actions) { showSelectionMenu = false }
    }
    if (showMoveFolder && state.selectionMode) {
        val locations = state.entries.filter { (if (state.inFolder) it.entryId else it.bookmarkId) in state.selectedIds }
            .map { it.folderId }.distinct()
        AppFolderPicker(
            title = if (copiesOnly) stringResource(R.string.shortcut_add_to)
                else stringResource(R.string.folder_move_count, state.selectedIds.size),
            folders = orderedFolders,
            selected = locations.singleOrNull()?.let { FolderDestination.Existing(it) },
            mixedSelection = copiesOnly || locations.size > 1,
            counts = folderCounts,
            ungroupedCount = state.entries.count { it.folderId == null },
            error = state.folderError, busy = state.folderSaving || state.transferBusy,
            onSelect = { destination ->
                folderActions.moveSelected((destination as? FolderDestination.Existing)?.id)
            },
            onDismiss = {
                if (!state.folderSaving) {
                    showMoveFolder = false
                    folderActions.nameChange("")
                    if (singleMove) tagActions.cancelSelection()
                    singleMove = false
                }
            },
        )
    }
    state.tagEditor?.let { sheet ->
        val title = stringResource(
            when (sheet.mode) {
                TagEditMode.SET -> R.string.bookmark_tags
                TagEditMode.ADD -> R.string.add_tags
                TagEditMode.REMOVE -> R.string.remove_tags
            }
        )
        TagPanel(title, tagActions.dismiss, !sheet.saving) {
            TagEditorContent(
                orderedTags, sheet, tagActions.toggle, tagActions.toggleNew, tagActions.createDraft, tagActions.apply,
                onPendingChange = tagActions.pendingNameChange, onRemoveSelected = tagActions.removeSelected,
            )
        }
    }
    showSorting?.let { target ->
        SortingSheet(state, OrderTarget.valueOf(target), sortQuery, { showSorting = null }, sortActions)
    }
    if (state.reorder != null && !state.reorder.inline) ReorderDialog(state, sortActions, iconResolver)
    deleteTarget?.let { bookmark ->
        ExpressiveAlertDialog(
            onDismissRequest = { deleteTarget = null },
            icon = { Icon(AppSymbols.DeleteOutline, contentDescription = null) },
            title = { Text(stringResource(R.string.delete_title, bookmark.title)) },
            text = { Text(stringResource(R.string.shortcut_delete_impact, state.entries.count { it.bookmarkId == bookmark.id })) },
            confirmButton = {
                ExpressiveTextButton(onClick = { deleteTarget = null; onDelete(bookmark) }, destructive = true) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                ExpressiveTextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (showAbout) {
        ExpressiveAlertDialog(
            onDismissRequest = { showAbout = false },
            icon = { Icon(AppSymbols.Lock, contentDescription = null) },
            title = { Text(stringResource(R.string.about_title)) },
            text = { Text(stringResource(R.string.about_body), modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                ExpressiveTextButton(onClick = { showAbout = false }) { Text(stringResource(R.string.understood)) }
            },
        )
    }
}
