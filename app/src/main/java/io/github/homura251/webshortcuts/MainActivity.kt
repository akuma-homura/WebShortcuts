package io.github.homura251.webshortcuts

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.homura251.webshortcuts.shortcuts.BookmarkWindows
import androidx.core.content.IntentCompat
import io.github.homura251.webshortcuts.ui.TagActions
import io.github.homura251.webshortcuts.ui.WebShortcutsApp
import io.github.homura251.webshortcuts.ui.TransferSheet
import io.github.homura251.webshortcuts.transfer.TransferFormat
import io.github.homura251.webshortcuts.transfer.TransferPhase
import io.github.homura251.webshortcuts.transfer.TransferOpenDocument
import io.github.homura251.webshortcuts.transfer.TransferViewModel
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val transferViewModel: TransferViewModel by viewModels()
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(viewModel::importImage)
    }
    private val importPicker = registerForActivityResult(TransferOpenDocument()) { transferViewModel.onImportPicked(it) }
    private val localPagePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.importLocalPage(it, replaceExisting = true) }
    }
    private val zipExporter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { transferViewModel.onExportPicked(it) }
    private val htmlExporter = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { transferViewModel.onExportPicked(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as WebShortcutsApplication).container
        setContent {
            val themePreferences = container.themePreferences
            val appearance by themePreferences.state.collectAsStateWithLifecycle()
            val darkTheme = appearance.themeMode.isDark(isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            WebShortcutsTheme(darkTheme = darkTheme, dynamicColor = appearance.dynamicColor, palette = appearance.palette) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val transfer by transferViewModel.state.collectAsStateWithLifecycle()
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        viewModel.messages.collect { snackbar.showSnackbar(it) }
                    }
                }
                LaunchedEffect(Unit) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        viewModel.organizationMessages.collectLatest { message ->
                            snackbar.currentSnackbarData?.dismiss()
                            val result = snackbar.showSnackbar(
                                message.text, actionLabel = getString(R.string.touch_undo),
                                withDismissAction = true, duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) viewModel.undoOrganization(message.token)
                            else viewModel.dismissOrganizationMessage(message.token)
                        }
                    }
                }
                LaunchedEffect(transfer.phase, transfer.export?.token) {
                    val prepared = transfer.export
                    if (transfer.phase == TransferPhase.EXPORT_READY && prepared != null) {
                        transferViewModel.exportPickerLaunched()
                        try {
                            if (prepared.format == TransferFormat.BACKUP_ZIP) zipExporter.launch(prepared.filename)
                            else htmlExporter.launch(prepared.filename)
                        } catch (error: Exception) { transferViewModel.pickerFailed(error) }
                    }
                }
                WebShortcutsApp(
                    state = state, iconResolver = container.iconResolver, snackbarHostState = snackbar,
                    onQueryChange = viewModel::setQuery, onAdd = { viewModel.add() }, onEdit = viewModel::edit,
                    onPageChange = viewModel::setPage,
                    onOpenFolder = viewModel::openFolder,
                    onFolderQueryChange = viewModel::setFolderQuery,
                    onNavigateBack = viewModel::navigateBack,
                    onOpen = { bookmark ->
                        val result = BookmarkWindows.open(this, bookmark)
                        if (!result.opened) viewModel.notify(result.message ?: "暂时无法打开此快捷方式")
                    },
                    onPin = viewModel::pin, onUpdateShortcut = viewModel::updateShortcut,
                    onRefresh = viewModel::refresh, onRefreshAll = viewModel::refreshAll, onDelete = viewModel::delete,
                    onDismissEditor = viewModel::dismissEditor, onTitleChange = viewModel::setTitle,
                    onUrlChange = viewModel::setUrl, onUrlFocusLost = viewModel::onUrlFocusLost,
                    onModeChange = viewModel::setMode,
                    onPickImage = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onRefetchIcon = viewModel::refetchIcon, onSave = viewModel::save,
                    onCenterCropChange = viewModel::setCenterCrop,
                    onCropApply = viewModel::applyCustomCrop,
                    onClearRefreshSummary = viewModel::clearRefreshSummary,
                    appearance = appearance,
                    onAppearanceChange = { if (!container.transferGate.busy.value && state.reorder == null) themePreferences.update(it) },
                    sortActions = io.github.homura251.webshortcuts.ui.SortActions(
                        change = viewModel::setSorting, begin = viewModel::beginReorder, move = viewModel::moveReorder,
                        save = viewModel::saveReorder, cancel = viewModel::cancelReorder,
                        beginDrag = viewModel::beginBookmarkDrag,
                        beginFolderDrag = viewModel::beginFolderDrag),
                    onMoveBookmarkToFolder = viewModel::moveBookmarkToFolder,
                    onAddTagToBookmark = viewModel::addTagToBookmark,
                    onToggleEditorTag = viewModel::toggleBookmarkEditorTag,
                    onCreateFolderWithBookmark = viewModel::createFolderWithBookmark,
                    shortcuts = io.github.homura251.webshortcuts.ui.ShortcutActions(
                        selectEntry = viewModel::selectRow, editEntry = viewModel::editEntry,
                        stage = viewModel::stageShortcuts, cutFolder = viewModel::cutFolder,
                        paste = viewModel::pasteHere, cancel = viewModel::cancelClipboard,
                        remove = viewModel::removeShortcuts, duplicate = viewModel::duplicateBookmark,
                    ),
                    folderActions = io.github.homura251.webshortcuts.ui.FolderActions(
                        nameChange = viewModel::setNewFolderName,
                        create = viewModel::createFolder, rename = viewModel::renameFolder, delete = viewModel::deleteFolder,
                        moveSelected = viewModel::moveSelectedBookmarks, editorFolder = viewModel::setEditorFolderDestination,
                        moveFolder = viewModel::moveFolder,
                    ),
                    tagActions = TagActions(
                        filter = viewModel::setTagFilter, toggleFilter = viewModel::toggleTagFilter,
                        select = viewModel::select, selectAll = viewModel::selectAll, cancelSelection = viewModel::cancelSelection,
                        edit = viewModel::editTags, editEditor = viewModel::editEditorTags, editBatch = viewModel::editBatchTags,
                        toggle = viewModel::toggleEditorTag, toggleNew = viewModel::toggleNewTag,
                        removeSelected = viewModel::removeEditorTag,
                        createDraft = viewModel::addDraftTag, apply = viewModel::applyTagEditor, dismiss = viewModel::dismissTagEditor,
                        pendingNameChange = viewModel::setPendingTagName, catalogNameChange = viewModel::setCatalogTagName,
                        create = viewModel::createTag, rename = viewModel::renameTag, delete = viewModel::deleteTag,
                    ),
                    onOpenTransfer = { if (state.reorder == null && !transferViewModel.open()) viewModel.notify("已有导入导出操作正在进行") },
                    onBrowserChange = viewModel::setBrowser,
                    onSourceFilterChange = viewModel::setSourceFilter,
                    onImportLocal = {
                        if (!state.importingLocal && !state.transferBusy) {
                            try { localPagePicker.launch(arrayOf("*/*")) }
                            catch (_: Exception) { viewModel.notify("无法打开文件选择器，请确认设备有可用的文件管理器") }
                        }
                    },
                )
                if (transfer.visible) TransferSheet(transfer, onDismiss = transferViewModel::close,
                    onChooseImport = {
                        transferViewModel.importPickerLaunched()
                        try { importPicker.launch(arrayOf("*/*")) }
                        catch (error: Exception) { transferViewModel.pickerFailed(error) }
                    }, onExport = transferViewModel::prepareExport, onModeChange = transferViewModel::setMode,
                    onRestoreAppearance = transferViewModel::setRestoreAppearance,
                    onAutoGroup = transferViewModel::setAutoGroup,
                    onDestinationFolder = transferViewModel::setDestinationFolder,
                    onCommit = transferViewModel::commitImport, onRetry = transferViewModel::restart,
                    onChooseDestination = transferViewModel::retryExportPicker)
            }
        }
        if (savedInstanceState == null) acceptShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptShare(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshBrowsers()
    }

    private fun acceptShare(intent: Intent?) {
        val document = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java)
            else -> null
        }
        if (document?.scheme == "content") {
            lifecycleScope.launch {
                viewModel.state.first { !it.loading }
                viewModel.importLocalPage(document)
            }
            return
        }
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().take(8192)
        val url = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE).find(text)?.value
            ?.trimEnd('.', ',', '，', '。') ?: text.trim()
        val title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().take(160)
        lifecycleScope.launch {
            viewModel.state.first { !it.loading }
            viewModel.add(url, title)
        }
    }
}
