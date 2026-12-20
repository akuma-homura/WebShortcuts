package io.github.homura251.webshortcuts.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import io.github.homura251.webshortcuts.core.designsystem.widget.AppBreadcrumbBar
import io.github.homura251.webshortcuts.core.designsystem.widget.AppConfirmRemovalDialog
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryBottomBar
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
    selectionActions: SelectionActions = SelectionActions(),
    onMoveBookmarkToFolder: (String, String?) -> Unit = { _, _ -> },
    onAddTagToBookmark: (String, String) -> Unit = { _, _ -> },
    onToggleEditorTag: (String) -> Unit = {},
    onCreateFolderWithBookmark: (String, String?, String) -> Unit = { _, _, _ -> },
) {
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showTagFilter by rememberSaveable { mutableStateOf(false) }
    var showTagManager by rememberSaveable { mutableStateOf(false) }
    var selectionDialog by rememberSaveable { mutableStateOf<SelectionDialog?>(null) }
    val selected = remember(state.selection, state.entries) { LibrarySelection(state.selection, state.library) }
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
    val orderedFolders = remember(state.entries, state.folders, state.sorting, locale) {
        LibraryOrdering.folders(state.library, state.sorting, locale)
    }
    val folderCounts = remember(state.entries) { LibraryOrdering.folderCounts(state.entries) }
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
        !showTagManager && selectionDialog == null && !showCreateFolder && showSorting == null && deleteTarget == null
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
    fun manageTags() {
        if (!navigationEnabled) return
        focusManager.clearFocus()
        keyboard?.hide()
        tagActions.catalogNameChange("")
        showTagManager = true
    }
    fun showSelectionDialog(dialog: SelectionDialog, name: String = "") {
        if (state.selection.isEmpty() || !state.canSelect) return
        folderActions.nameChange(name)
        selectionDialog = dialog
    }
    LaunchedEffect(state.loading, state.selectionMode, state.selection.isEmpty(), state.folderSaving) {
        if (!state.loading && !state.folderSaving && (!state.selectionMode || state.selection.isEmpty())) {
            selectionDialog = null
        }
    }

    // Consume Back while an operation owns this page. Selection, reordering and dialogs
    // register their own handlers; a busy operation must not accidentally finish the Activity.
    BackHandler(state.page == HomePage.FOLDERS && state.error == null) { navigate(onNavigateBack) }
    BackHandler(state.selectionMode && state.tagEditor == null) { selectionActions.cancel() }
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
    val scopeCount = when {
        !state.inFolder -> state.bookmarks.size
        selectedFolder != null -> folderCounts[selectedFolder.id] ?: 0
        else -> remember(state.bookmarks, state.entries) { state.library.unfiled().size }
    }
    AppLibraryScaffold(
        scrollBehavior = scrollBehavior,
        snackbarHostState = snackbarHostState,
        topBar = {
            Column {
                AppLibraryTopBar(
                    title = title,
                    subtitle = if (state.folderIndex) null else stringResource(R.string.tag_bookmark_count, scopeCount),
                    onBack = if (state.inFolder) ({ navigate(onNavigateBack) }) else null,
                    selectionCount = if (state.selectionMode) state.selection.size else null,
                    onCancelSelection = selectionActions.cancel,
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
                            onSelectAll = selectionActions.selectAll,
                            onImportLocal = onImportLocal,
                            onOpenAppearance = { showAppearance = true },
                            onRefreshAll = onRefreshAll,
                            onOpenTransfer = onOpenTransfer,
                            onSelect = selectionActions.begin,
                            onManageTags = ::manageTags,
                            onAbout = { showAbout = true },
                        )
                    },
                )
                state.activeFolder?.let { current ->
                    AppBreadcrumbBar(
                        folders = state.folders, current = current, enabled = navigationEnabled,
                        onRoot = { navigate { onPageChange(HomePage.FOLDERS) } },
                        onOpenFolder = { route -> navigate { onOpenFolder(route) } },
                    )
                }
            }
        },
        bottomBar = {
            AppLibraryBottomBar(
                selecting = state.selectionMode,
                navigation = {
                    AppLibraryBar(
                        foldersSelected = state.page == HomePage.FOLDERS,
                        enabled = navigationEnabled,
                        onBookmarks = { navigate { onPageChange(HomePage.BOOKMARKS) } },
                        onFolders = { navigate { onPageChange(HomePage.FOLDERS) } },
                        onAdd = { navigate(onAdd) },
                    )
                },
                selection = {
                    AppSelectionBar(
                        enabled = state.canSelect && state.selectionMode && selectionDialog == null,
                        selectionCount = state.selection.size, folderCount = selected.folders.size,
                        entryCount = selected.entries.size,
                        onMove = { showSelectionDialog(SelectionDialog.MOVE) },
                        onAdd = { showSelectionDialog(SelectionDialog.ADD) },
                        onAddTags = { tagActions.editBatch(false) },
                        onRemoveTags = { tagActions.editBatch(true) },
                        onEdit = {
                            when (val key = state.selection.singleOrNull()) {
                                is SelectionKey.Folder -> state.folders.firstOrNull { it.id == key.folderId }?.let {
                                    showSelectionDialog(SelectionDialog.RENAME, it.name)
                                }
                                is SelectionKey.Entry -> selectionActions.editEntry(key.entryId)
                                is SelectionKey.Bookmark -> state.bookmarks.firstOrNull { it.id == key.bookmarkId }?.let(onEdit)
                                null -> Unit
                            }
                        },
                        onRemove = {
                            if (selected.folders.isEmpty()) selectionActions.remove()
                            else showSelectionDialog(SelectionDialog.REMOVE)
                        },
                        onDelete = { showSelectionDialog(SelectionDialog.DELETE) },
                    )
                },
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
                        onSelect = selectionActions.toggle,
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
                            selectionActions = selectionActions,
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
    if (state.selectionMode && state.selection.isNotEmpty()) selectionDialog?.let {
        SelectionDialogs(it, state, selected, orderedFolders, folderCounts, folderActions, selectionActions) {
            selectionDialog = null
            folderActions.nameChange("")
        }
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
        AppConfirmRemovalDialog(
            title = stringResource(R.string.delete_title, bookmark.title),
            confirmLabel = stringResource(R.string.delete_permanently),
            message = stringResource(R.string.delete_body, state.entries.count { it.bookmarkId == bookmark.id }),
            busy = state.folderSaving || state.transferBusy,
            onConfirm = { deleteTarget = null; onDelete(bookmark) },
            onDismiss = { deleteTarget = null },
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
