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
import io.github.homura251.webshortcuts.core.designsystem.widget.AppCreateFolderDialog
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryActions
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryBar
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryScaffold
import io.github.homura251.webshortcuts.core.designsystem.widget.AppLibraryTopBar
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSymbols
import io.github.homura251.webshortcuts.core.designsystem.widget.rememberLibraryScrollBehavior
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.LibraryTags
import io.github.homura251.webshortcuts.data.TagFilter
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
    onOpenFolder: (TagFilter) -> Unit = {},
    onFolderQueryChange: (String) -> Unit = {},
    onNavigateBack: () -> Unit = {},
) {
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showTagFilter by rememberSaveable { mutableStateOf(false) }
    var showTagManager by rememberSaveable { mutableStateOf(false) }
    var showCreateFolder by rememberSaveable { mutableStateOf(false) }
    var pendingCreatedFolder by rememberSaveable { mutableStateOf<String?>(null) }
    var showSorting by rememberSaveable { mutableStateOf<String?>(null) }
    var sortQuery by rememberSaveable { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<BookmarkItem?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val pageStates = rememberSaveableStateHolder()
    var savedDetailKey by rememberSaveable { mutableStateOf<String?>(null) }
    val orderedTags = remember(state.bookmarks, state.tags, state.sorting, locale) {
        LibraryOrdering.tags(LibrarySnapshot(state.bookmarks, state.tags), state.sorting, locale)
    }
    val selectedFolder = state.folder?.ids?.singleOrNull()?.let { id -> state.tags.firstOrNull { it.id == id } }
    val contentKey = when {
        state.loading -> "loading"
        state.page == HomePage.BOOKMARKS -> "bookmarks"
        state.folderIndex -> "folders"
        state.folder?.untagged == true -> "folder:ungrouped"
        else -> "folder:id:${selectedFolder?.id}"
    }
    val scrollBehavior = key(contentKey) { rememberLibraryScrollBehavior(state.selectionMode, state.folderIndex) }
    LaunchedEffect(contentKey, state.inFolder) {
        if (!state.loading && state.inFolder && savedDetailKey != contentKey) {
            savedDetailKey?.let(pageStates::removeState)
            savedDetailKey = contentKey
        }
    }
    val navigationEnabled = state.canNavigate && !showAppearance && !showAbout && !showTagFilter &&
        !showTagManager && !showCreateFolder && showSorting == null && deleteTarget == null
    val autoCount = state.bookmarks.count { !it.isLocal && it.selectedIconSource == IconSourceMode.AUTO }
    val canRefresh = !state.loading && state.error == null && autoCount > 0 && !state.refreshing &&
        !state.transferBusy && !state.selectionMode && state.reorder == null && !state.importingLocal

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
        tagActions.catalogNameChange("")
        pendingCreatedFolder = null
        showCreateFolder = true
    }
    fun manageFolders() {
        if (!navigationEnabled) return
        focusManager.clearFocus()
        keyboard?.hide()
        tagActions.catalogNameChange("")
        showTagManager = true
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
    LaunchedEffect(pendingCreatedFolder, state.tags, state.canNavigate, state.folderIndex, state.newTagName, state.tagError) {
        val pending = pendingCreatedFolder ?: return@LaunchedEffect
        if (state.tagSaving) return@LaunchedEffect
        if (state.tagError != null) {
            pendingCreatedFolder = null
        } else if (state.folderIndex && state.canNavigate && state.newTagName.isEmpty()) {
            state.tags.firstOrNull { LibraryTags.key(it.name) == LibraryTags.key(pending.trim()) }?.let {
                pendingCreatedFolder = null
                showCreateFolder = false
                focusManager.clearFocus()
                keyboard?.hide()
                onOpenFolder(TagFilter(setOf(it.id)))
            }
        }
    }

    val title = when {
        state.inFolder -> selectedFolder?.name ?: stringResource(R.string.folder_ungrouped)
        state.folderIndex -> stringResource(R.string.folders_title)
        else -> stringResource(R.string.library_bookmarks_title)
    }
    val scopeCount = if (state.inFolder) state.bookmarks.count {
        if (state.folder?.untagged == true) it.tagIds.isEmpty()
        else it.tagIds.containsAll(state.folder?.ids.orEmpty())
    } else state.bookmarks.size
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
                enabled = if (state.selectionMode) !state.tagSaving else navigationEnabled,
                scrollBehavior = scrollBehavior,
                actions = {
                    AppLibraryActions(
                        selecting = state.selectionMode,
                        selectAllEnabled = !state.tagSaving,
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
                        onAbout = { showAbout = true },
                    )
                },
            )
        },
        bottomBar = {
            AppLibraryBar(
                foldersSelected = state.page == HomePage.FOLDERS,
                enabled = navigationEnabled,
                onBookmarks = { navigate { onPageChange(HomePage.BOOKMARKS) } },
                onFolders = { navigate { onPageChange(HomePage.FOLDERS) } },
                onAdd = if (state.folderIndex) ::createFolder else ({ navigate(onAdd) }),
                addFolder = state.folderIndex,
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
                        orderedTags = orderedTags,
                        onFolderQueryChange = onFolderQueryChange,
                        onOpenFolder = { filter -> navigate { onOpenFolder(filter) } },
                        onManage = ::manageFolders,
                        onCreate = ::createFolder,
                        onShowSorting = { sortQuery = it; showSorting = OrderTarget.TAGS.name },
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
                            onOpenFolder = { filter -> navigate { onOpenFolder(filter) } },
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
            browsers = state.browsers,
            onBrowserChange = onBrowserChange,
            onImportLocal = onImportLocal,
        )
    }
    if (showTagFilter && !state.selectionMode) TagPanel(stringResource(R.string.filter_tags), { showTagFilter = false }) {
        TagFilterContent(state, tagActions.filter)
    }
    if (showCreateFolder && state.folderIndex && !state.loading && state.error == null) {
        AppCreateFolderDialog(
            name = state.newTagName,
            onNameChange = tagActions.catalogNameChange,
            error = state.tagError,
            busy = state.tagSaving || state.transferBusy,
            onConfirm = {
                if (state.canNavigate && state.folderIndex && state.newTagName.isNotBlank()) {
                    pendingCreatedFolder = state.newTagName
                    tagActions.create(state.newTagName)
                }
            },
            onDismiss = {
                if (!state.tagSaving) {
                    tagActions.catalogNameChange("")
                    pendingCreatedFolder = null
                    showCreateFolder = false
                }
            },
        )
    }
    if (showTagManager) TagPanel(stringResource(R.string.folder_manage_title), {
        if (!state.tagSaving) { tagActions.catalogNameChange(""); showTagManager = false }
    }, !state.tagSaving) {
        TagManagerContent(
            state, tagActions.create, tagActions.rename, tagActions.delete,
            onShowSorting = { sortQuery = it; showSorting = OrderTarget.TAGS.name },
            onNewNameChange = tagActions.catalogNameChange,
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
