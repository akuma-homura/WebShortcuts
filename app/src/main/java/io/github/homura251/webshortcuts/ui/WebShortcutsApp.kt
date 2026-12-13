package io.github.homura251.webshortcuts.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderButton
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderPicker
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSymbols
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.icons.CropRect
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveExtendedFab
import io.github.homura251.webshortcuts.ui.components.ExpressiveIconButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.theme.AppTheme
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
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showAppearance by rememberSaveable { mutableStateOf(false) }
    var showTagFilter by rememberSaveable { mutableStateOf(false) }
    var showFolders by rememberSaveable { mutableStateOf(false) }
    var showTagManager by rememberSaveable { mutableStateOf(false) }
    var showSorting by rememberSaveable { mutableStateOf<String?>(null) }
    var sortQuery by rememberSaveable { mutableStateOf("") }
    val locale = LocalConfiguration.current.locales[0]
    val orderedTags = remember(state.bookmarks, state.tags, state.sorting, locale) {
        LibraryOrdering.tags(LibrarySnapshot(state.bookmarks, state.tags), state.sorting, locale)
    }
    val selectedFolder = state.tagFilter.ids.singleOrNull()?.let { id -> state.tags.firstOrNull { it.id == id } }
    val canChooseFolder = !state.loading && state.error == null && !state.selectionMode &&
        !state.transferBusy && !state.tagSaving && state.reorder == null && !state.importingLocal
    BackHandler(state.selectionMode && state.tagEditor == null) { tagActions.cancelSelection() }
    BackHandler(state.reorder?.inline == true) {
        if (state.reorder?.saving != true) sortActions.cancel()
    }
    var deleteTarget by remember { mutableStateOf<BookmarkItem?>(null) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val autoCount = state.bookmarks.count { !it.isLocal && it.selectedIconSource == IconSourceMode.AUTO }
    val surfaces = AppTheme.surfaces

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home_screen")
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = surfaces.canvas,
        topBar = {
            TopAppBar(
                title = {
                    if (state.selectionMode) {
                        Text(
                            text = stringResource(R.string.selected_bookmark_count, state.selectedIds.size),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        AppFolderButton(
                            selectedName = selectedFolder?.name,
                            ungrouped = state.tagFilter.untagged,
                            selectedCount = state.tagFilter.ids.size,
                            enabled = canChooseFolder,
                            onClick = { showFolders = true },
                        )
                    }
                },
                navigationIcon = {
                    if (state.selectionMode) {
                        ExpressiveTonalIconButton(onClick = tagActions.cancelSelection, enabled = !state.tagSaving) {
                            Icon(AppSymbols.Close, stringResource(R.string.cancel_selection))
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = surfaces.canvas,
                    scrolledContainerColor = surfaces.scrolledBar,
                ),
                actions = {
                    if (state.selectionMode) {
                        ExpressiveTextButton(
                            onClick = tagActions.selectAll,
                            enabled = !state.tagSaving,
                            modifier = Modifier.testTag("select_all_bookmarks"),
                        ) {
                            Text(stringResource(R.string.select_all))
                        }
                    } else {
                        ExpressiveIconButton(
                            onClick = onImportLocal,
                            enabled = !state.transferBusy && !state.importingLocal,
                            modifier = Modifier.testTag("import_local_page"),
                        ) {
                            Icon(AppSymbols.Description, stringResource(R.string.import_local_page))
                        }
                        ExpressiveIconButton(
                            onClick = { showAppearance = true },
                            enabled = !state.transferBusy,
                            modifier = Modifier.testTag("open_appearance"),
                        ) {
                            Icon(AppSymbols.Palette, contentDescription = stringResource(R.string.appearance_title))
                        }
                        Box {
                            ExpressiveIconButton(onClick = { menuExpanded = true }) {
                                Icon(AppSymbols.MoreVert, contentDescription = stringResource(R.string.more_options))
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                                shape = MaterialTheme.shapes.large,
                                containerColor = surfaces.elevated,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(if (state.refreshing) R.string.refreshing_all else R.string.refresh_all)) },
                                    leadingIcon = { Icon(AppSymbols.Refresh, contentDescription = null) },
                                    enabled = autoCount > 0 && !state.refreshing && !state.transferBusy && state.reorder == null,
                                    onClick = { menuExpanded = false; onRefreshAll() },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.transfer_title)) },
                                    leadingIcon = { Icon(AppSymbols.ImportExport, contentDescription = null) },
                                    enabled = !state.loading && state.error == null && !state.transferBusy && !state.tagSaving && state.reorder == null,
                                    onClick = { menuExpanded = false; onOpenTransfer() },
                                    modifier = Modifier.testTag("open_transfer"),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.manage_tags)) },
                                    leadingIcon = { Icon(AppSymbols.Label, null) },
                                    enabled = !state.transferBusy && !state.tagSaving,
                                    onClick = { menuExpanded = false; showTagManager = true },
                                    modifier = Modifier.testTag("manage_tags"),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.about_menu)) },
                                    leadingIcon = { Icon(AppSymbols.Info, contentDescription = null) },
                                    onClick = { menuExpanded = false; showAbout = true },
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExpressiveExtendedFab(
                text = stringResource(R.string.add_site),
                icon = AppSymbols.Add,
                onClick = { if (!state.transferBusy) onAdd() },
                visible = !state.loading && state.error == null && state.bookmarks.isNotEmpty() && !state.selectionMode && state.reorder == null,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = {
                if (!state.loading && state.error == null && autoCount > 0 && !state.transferBusy && !state.selectionMode && state.reorder == null) {
                    onRefreshAll()
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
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
            )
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
    if (showFolders && canChooseFolder) {
        fun switchFolder(filter: TagFilter) {
            tagActions.filter(filter)
            showFolders = false
        }
        AppFolderPicker(
            title = stringResource(R.string.folders_title),
            folders = orderedTags,
            selectedName = selectedFolder?.name,
            counts = remember(state.bookmarks) { LibraryOrdering.tagCounts(state.bookmarks) },
            totalCount = state.bookmarks.size,
            ungroupedCount = state.bookmarks.count { it.tagIds.isEmpty() },
            ungroupedSelected = state.tagFilter.untagged,
            multipleSelected = state.tagFilter.ids.size > 1,
            onSelect = { name ->
                if (name == null) switchFolder(TagFilter())
                else orderedTags.firstOrNull { it.name == name }?.let { switchFolder(TagFilter(setOf(it.id))) }
            },
            onUngrouped = { switchFolder(TagFilter(untagged = true)) },
            onManage = { showFolders = false; showTagManager = true },
            onDismiss = { showFolders = false },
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
