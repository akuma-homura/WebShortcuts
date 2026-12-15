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
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderManager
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
import io.github.homura251.webshortcuts.data.LibrarySnapshot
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
) {
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showTagFilter by rememberSaveable { mutableStateOf(false) }
    var showTagManager by rememberSaveable { mutableStateOf(false) }
    var showFolderManager by rememberSaveable { mutableStateOf(false) }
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
        LibraryOrdering.tags(LibrarySnapshot(state.bookmarks, state.tags), state.sorting, locale)
    }
    val orderedFolders = remember(state.bookmarks, state.folders, state.sorting, locale) {
        LibraryOrdering.folders(LibrarySnapshot(state.bookmarks, state.tags, state.folders), state.sorting, locale)
    }
    val folderCounts = remember(state.bookmarks) { LibraryOrdering.folderCounts(state.bookmarks) }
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
        !showTagManager && !showFolderManager && !showMoveFolder && !showCreateFolder && showSorting == null && deleteTarget == null
    val autoCount = state.bookmarks.count { !it.isLocal && it.selectedIconSource == IconSourceMode.AUTO }
    val canRefresh = !state.loading && state.error == null && autoCount > 0 && !state.refreshing &&
        !state.transferBusy && !state.selectionMode && state.reorder == null && !state.importingLocal &&
        !state.folderSaving && !state.tagSaving

    fun navigate(action: () -> Unit) {
        if (!navigationEnabled) return
        focusManager.clearFocus()
        keyboard?.hide()
        action()
    }
    fun createFolder() {
        if (!navigationEnabled) return
        focusManager.clearFocus()
        keyboard?.hide()
        folderActions.nameChange("")
        createParent = state.activeFolder?.id
        createWithBookmarkId = null
        pendingCreatedFolder = null
        showCreateFolder = true
    }
    fun manageFolders() {
        if (!navigationEnabled) return
        focusManager.clearFocus()
        keyboard?.hide()
        folderActions.nameChange("")
        showFolderManager = true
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
        showMoveFolder = true
    }
    LaunchedEffect(state.loading, state.selectionMode, state.selectedIds.isEmpty(), state.folderSaving) {
        if (!state.loading && !state.folderSaving && (!state.selectionMode || state.selectedIds.isEmpty())) {
            showMoveFolder = false
        }
    }

    // Consume Back while an operation owns this page. Selection, reordering and dialogs
    // register their own handlers; a busy operation must not accidentally finish the Activity.
    BackHandler(state.page == HomePage.FOLDERS && state.error == null) { navigate(onNavigateBack) }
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
    val scopeCount = if (state.inFolder) state.bookmarks.count { it.folderId == state.activeFolder?.id }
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
                        onManage = ::manageFolders,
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
                        onManage = ::manageFolders,
                        onCreate = ::createFolder,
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
                            onCreateChildFolder = ::createFolder,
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
    if (showFolderManager) AppFolderManager(
        folders = orderedFolders, counts = folderCounts,
        busy = state.folderSaving || state.transferBusy, error = state.folderError,
        onRename = folderActions.rename, onDelete = folderActions.delete,
        onClearError = { folderActions.nameChange("") },
        onDismiss = { showFolderManager = false; folderActions.nameChange("") },
        onMoveFolder = folderActions.moveFolder,
    )
    if (showMoveFolder && state.selectionMode) {
        val locations = state.bookmarks.filter { it.id in state.selectedIds }.map { it.folderId }.distinct()
        AppFolderPicker(
            title = stringResource(R.string.folder_move_count, state.selectedIds.size),
            folders = orderedFolders,
            selected = locations.singleOrNull()?.let { FolderDestination.Existing(it) },
            mixedSelection = locations.size > 1,
            counts = folderCounts,
            ungroupedCount = state.bookmarks.count { it.folderId == null },
            error = state.folderError, busy = state.folderSaving || state.transferBusy,
            onSelect = { destination ->
                folderActions.moveSelected((destination as? FolderDestination.Existing)?.id)
            },
            onDismiss = { showMoveFolder = false; folderActions.nameChange("") },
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
            text = { Text(stringResource(R.string.delete_body)) },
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
