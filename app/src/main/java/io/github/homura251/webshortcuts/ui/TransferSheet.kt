package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderDestination
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderPicker
import io.github.homura251.webshortcuts.core.designsystem.widget.AppImportButton
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSymbols
import io.github.homura251.webshortcuts.core.designsystem.widget.AppTransferText
import io.github.homura251.webshortcuts.core.designsystem.widget.AppTransferTextRole
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryEntries
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.data.LibraryTags
import io.github.homura251.webshortcuts.transfer.ImportMode
import io.github.homura251.webshortcuts.transfer.TransferFormat
import io.github.homura251.webshortcuts.transfer.TransferPhase
import io.github.homura251.webshortcuts.transfer.TransferUiState
import io.github.homura251.webshortcuts.ui.components.ConnectedActionItem
import io.github.homura251.webshortcuts.ui.components.ConnectedGroup
import io.github.homura251.webshortcuts.ui.components.ConnectedSwitchItem
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveChoiceOption
import io.github.homura251.webshortcuts.ui.components.ExpressiveConnectedChoices
import io.github.homura251.webshortcuts.ui.components.ExpressiveLoading
import io.github.homura251.webshortcuts.ui.components.ExpressiveModalSheet
import io.github.homura251.webshortcuts.ui.components.ExpressiveProgressBar
import io.github.homura251.webshortcuts.ui.components.ExpressiveStatusPill
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalButton
import io.github.homura251.webshortcuts.ui.components.SectionHeader
import io.github.homura251.webshortcuts.ui.components.SheetHeader
import io.github.homura251.webshortcuts.ui.components.TonalCard
import io.github.homura251.webshortcuts.ui.components.TonalEmphasis
import io.github.homura251.webshortcuts.ui.theme.AppSpacing
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferSheet(
    state: TransferUiState,
    onDismiss: () -> Unit,
    onChooseImport: () -> Unit,
    onExport: (TransferFormat) -> Unit,
    onModeChange: (ImportMode) -> Unit,
    onRestoreAppearance: (Boolean) -> Unit,
    onAutoGroup: (Boolean) -> Unit,
    onDestinationFolder: (FolderDestination?) -> Unit,
    onCommit: () -> Unit,
    onRetry: () -> Unit,
    onChooseDestination: () -> Unit,
) {
    val canDismiss by rememberUpdatedState(state.canDismiss)
    ExpressiveModalSheet(
        onDismissRequest = { if (state.canDismiss) onDismiss() },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden || canDismiss },
        ),
    ) {
        TransferContent(
            state, onDismiss, onChooseImport, onExport, onModeChange, onRestoreAppearance,
            onCommit, onRetry, onChooseDestination, onAutoGroup, onDestinationFolder,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransferContent(
    state: TransferUiState,
    onDismiss: () -> Unit = {},
    onChooseImport: () -> Unit = {},
    onExport: (TransferFormat) -> Unit = {},
    onModeChange: (ImportMode) -> Unit = {},
    onRestoreAppearance: (Boolean) -> Unit = {},
    onCommit: () -> Unit = {},
    onRetry: () -> Unit = {},
    onChooseDestination: () -> Unit = {},
    onAutoGroup: (Boolean) -> Unit = {},
    onDestinationFolder: (FolderDestination?) -> Unit = {},
) {
    var confirmReplace by remember(state.preview, state.destinationFolder, state.mode, state.phase) { mutableStateOf(false) }
    val destination = remember(state.preview, state.destinationFolder) {
        val selected = state.destinationFolder ?: return@remember null
        val paths = LibraryFolders.displayPaths(state.preview?.availableFolders.orEmpty())
        when (selected) {
            is FolderDestination.Existing -> paths[selected.id]
            is FolderDestination.New -> listOfNotNull(
                selected.parentId?.let(paths::get), selected.name
            ).joinToString(" / ")
        }
    }
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.phase) {
        if (state.phase in setOf(TransferPhase.IDLE, TransferPhase.ERROR, TransferPhase.RESULT)) showFolderPicker = false
    }
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("transfer_sheet")
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = AppSpacing.page, end = AppSpacing.page, bottom = AppSpacing.section),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.related),
    ) {
        SheetHeader(
            stringResource(R.string.transfer_title),
            onDismiss,
            supporting = if (state.phase == TransferPhase.IDLE) stringResource(R.string.transfer_subtitle) else null,
            icon = AppSymbols.ImportExport,
            dismissEnabled = state.canDismiss,
            dismissTag = "close_transfer",
        )
        when (state.phase) {
            TransferPhase.IDLE -> {
                TonalCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(AppSpacing.content)) {
                    AppImportButton(
                        title = stringResource(R.string.transfer_choose),
                        onClick = onChooseImport,
                        modifier = Modifier.testTag("choose_import"),
                    )
                }
                ConnectedGroup {
                    TransferExportOption(
                        title = R.string.transfer_export_zip,
                        detail = R.string.transfer_zip_detail,
                        icon = AppSymbols.FolderZip,
                        tag = "export_zip",
                        index = 0,
                    ) { onExport(TransferFormat.BACKUP_ZIP) }
                    TransferExportOption(
                        title = R.string.transfer_export_html,
                        detail = R.string.transfer_html_detail,
                        icon = AppSymbols.Language,
                        tag = "export_html",
                        index = 1,
                    ) { onExport(TransferFormat.BOOKMARKS_HTML) }
                }
                SupportingText(stringResource(R.string.transfer_backup_note))
            }
            TransferPhase.PREVIEW -> state.preview?.let { preview ->
                val html = preview.format == TransferFormat.BOOKMARKS_HTML
                val merge = state.mode == ImportMode.MERGE
                TonalCard(Modifier.fillMaxWidth()) {
                    SectionHeader(stringResource(R.string.transfer_preview_title))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.micro),
                    ) {
                        ExpressiveStatusPill(
                            text = stringResource(
                                if (preview.format == TransferFormat.BACKUP_ZIP) R.string.transfer_zip_format else R.string.transfer_html_format
                            ),
                            emphasis = TonalEmphasis.PRIMARY,
                        )
                        preview.exportedAt?.let {
                            ExpressiveStatusPill(
                                text = stringResource(
                                    R.string.transfer_exported_at,
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)),
                                ),
                                emphasis = TonalEmphasis.SECONDARY,
                            )
                        }
                    }
                    AppTransferText(
                        stringResource(R.string.transfer_preview_counts, preview.itemCount,
                            if (merge) preview.duplicateCount else preview.sourceDuplicates, preview.skippedCount),
                        role = AppTransferTextRole.COUNT,
                        modifier = Modifier.testTag("import_counts"),
                    )
                    SupportingText(
                        stringResource(
                            if (state.mode == ImportMode.MERGE) R.string.transfer_new_counts else R.string.transfer_replace_counts,
                            if (state.mode == ImportMode.MERGE) preview.newCount else preview.itemCount,
                            preview.localCount,
                        )
                    )
                    if (merge) SupportingText(stringResource(if (html) R.string.transfer_keep_html else R.string.transfer_keep_local))
                    SupportingText(stringResource(
                        if (merge) R.string.transfer_entries_added else R.string.transfer_entries_restore,
                        if (merge) preview.newEntryCount else preview.entryCount,
                    ), Modifier.testTag("import_entry_counts"))
                    if (html) {
                        val names = if (merge) preview.groupNames else preview.replacementGroupNames
                        val added = if (merge) preview.newFolderCount else preview.folderCount - preview.localFolderCount
                        SupportingText(stringResource(R.string.transfer_group_counts, added), Modifier.testTag("import_folder_counts"))
                        if (names.isNotEmpty()) SupportingText(
                            stringResource(R.string.transfer_group_names, names.joinToString("、", limit = 6, truncated = "…")),
                            Modifier.testTag("import_group_names"),
                        )
                        SupportingText(stringResource(R.string.transfer_html_note))
                    } else {
                        SupportingText(
                            if (merge) stringResource(R.string.transfer_backup_folder_counts, preview.folderCount, preview.newFolderCount)
                            else stringResource(R.string.transfer_backup_folder_total, preview.folderCount),
                            Modifier.testTag("import_folder_counts"),
                        )
                        SupportingText(
                            if (merge) stringResource(R.string.transfer_tag_counts, preview.tagCount, preview.newTagCount, preview.tagUpdatedCount)
                            else stringResource(R.string.transfer_tag_total, preview.tagCount),
                            Modifier.testTag("import_tag_counts"),
                        )
                    }
                    if (!merge) SupportingText(stringResource(replacementNotice(state)))
                }
                if (preview.format == TransferFormat.BOOKMARKS_HTML && preview.itemCount > 0) {
                    ConnectedGroup {
                        AppFolderDestination(
                            title = stringResource(R.string.transfer_destination_folder),
                            supporting = destination?.let {
                                stringResource(if (state.autoGroup) R.string.transfer_destination_parent else R.string.transfer_destination_selected, it)
                            } ?: stringResource(R.string.transfer_destination_empty),
                            onClick = { showFolderPicker = true },
                            index = 0,
                            count = 2,
                            modifier = Modifier.testTag("import_destination_folder"),
                        )
                        ConnectedSwitchItem(
                            index = 1,
                            count = 2,
                            title = stringResource(R.string.transfer_auto_group),
                            supporting = stringResource(R.string.transfer_auto_group_detail),
                            icon = AppSymbols.Folder,
                            checked = state.autoGroup,
                            onCheckedChange = onAutoGroup,
                            modifier = Modifier.testTag("import_auto_group"),
                        )
                    }
                }
                ExpressiveConnectedChoices(
                    options = listOf(
                        ExpressiveChoiceOption(ImportMode.MERGE, stringResource(R.string.transfer_merge), testTag = "import_merge"),
                        ExpressiveChoiceOption(ImportMode.REPLACE, stringResource(if (html) R.string.transfer_replace_bookmarks else R.string.transfer_replace), testTag = "import_replace"),
                    ),
                    selected = state.mode,
                    onSelect = onModeChange,
                    fillWidth = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if ((if (merge) preview.mergedTagCount else preview.tagCount) > LibraryTags.MAX_TAGS) {
                    SupportingText(stringResource(R.string.transfer_tag_limit))
                }
                if ((if (merge) preview.mergedFolderCount else preview.folderCount) > LibraryFolders.MAX_FOLDERS) {
                    SupportingText(stringResource(if (html) R.string.transfer_group_limit else R.string.transfer_backup_folder_limit))
                }
                if (if (merge) preview.mergeTooLarge else preview.replaceTooLarge) {
                    SupportingText(stringResource(R.string.transfer_merge_size_limit))
                }
                if ((if (merge) preview.mergedEntryCount else preview.entryCount) > LibraryEntries.MAX_ENTRIES) {
                    SupportingText(stringResource(R.string.transfer_entry_limit, LibraryEntries.MAX_ENTRIES))
                }
                if (preview.hasAppearance) {
                    ConnectedSwitchItem(
                        index = 0,
                        count = 1,
                        title = stringResource(R.string.transfer_restore_appearance),
                        icon = AppSymbols.Palette,
                        checked = state.restoreAppearance,
                        onCheckedChange = onRestoreAppearance,
                        modifier = Modifier.testTag("restore_appearance"),
                    )
                }
                preview.warnings.forEach { SupportingText(it) }
                if (preview.format == TransferFormat.BOOKMARKS_HTML && preview.itemCount == 0) {
                    SupportingText(stringResource(R.string.transfer_empty_html))
                }
                if (state.mode == ImportMode.MERGE && preview.localCount + preview.newCount > 2000) SupportingText(stringResource(R.string.transfer_limit))
                ExpressiveButton(
                    onClick = { if (state.mode == ImportMode.REPLACE) confirmReplace = true else onCommit() },
                    enabled = if (state.mode == ImportMode.MERGE) preview.canMerge else preview.canReplace,
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.minimumTouchTarget).testTag("confirm_import"),
                ) {
                    Text(stringResource(R.string.transfer_confirm))
                }
                ExpressiveTextButton(onClick = onRetry) { Text(stringResource(R.string.transfer_retry)) }
            }
            TransferPhase.PICK_IMPORT -> SupportingText(stringResource(R.string.transfer_choose))
            TransferPhase.EXPORT_READY, TransferPhase.PICK_EXPORT -> {
                TonalCard(Modifier.fillMaxWidth()) {
                    SupportingText(stringResource(R.string.transfer_waiting_destination))
                    ExpressiveTonalButton(onClick = onChooseDestination, modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget)) {
                        Text(stringResource(R.string.transfer_choose_destination))
                    }
                }
            }
            TransferPhase.RESULT, TransferPhase.ERROR -> {
                TonalCard(
                    Modifier.fillMaxWidth(),
                    emphasis = if (state.phase == TransferPhase.ERROR) TonalEmphasis.ERROR else TonalEmphasis.PRIMARY,
                ) {
                    if (state.phase == TransferPhase.RESULT) SectionHeader(stringResource(R.string.transfer_result))
                    AppTransferText(state.message.orEmpty(), AppTransferTextRole.BODY, modifier = Modifier.testTag("transfer_result"))
                }
                state.warnings.forEach { SupportingText(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact)) {
                    ExpressiveButton(onClick = onDismiss, modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget)) {
                        Text(stringResource(R.string.transfer_done))
                    }
                    ExpressiveTextButton(onClick = onRetry) { Text(stringResource(R.string.transfer_retry)) }
                }
            }
            else -> {
                TonalCard(Modifier.fillMaxWidth()) {
                    val fraction = state.progress.fraction
                    if (fraction == null) ExpressiveLoading()
                    else ExpressiveProgressBar(progress = { fraction })
                    AppTransferText(state.progress.message, AppTransferTextRole.BODY, modifier = Modifier.testTag("transfer_progress"))
                    if (state.phase == TransferPhase.COMMITTING) SupportingText(stringResource(R.string.transfer_committing))
                }
            }
        }
        if (state.working && state.canDismiss) {
            ExpressiveTextButton(onClick = onDismiss) { Text(stringResource(R.string.transfer_cancel_operation)) }
        }
    }
    if (showFolderPicker && state.phase == TransferPhase.PREVIEW && state.preview?.format == TransferFormat.BOOKMARKS_HTML && state.preview.itemCount > 0) {
        AppFolderPicker(
            title = stringResource(R.string.transfer_destination_folder),
            folders = state.preview.availableFolders,
            selected = state.destinationFolder,
            allowCreate = true,
            onSelect = {
                showFolderPicker = false
                onDestinationFolder(it)
            },
            onDismiss = { showFolderPicker = false },
        )
    }
    if (confirmReplace && state.phase == TransferPhase.PREVIEW && state.mode == ImportMode.REPLACE && state.preview?.canReplace == true) {
        ExpressiveAlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text(stringResource(R.string.transfer_replace_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                ) {
                    Text(stringResource(R.string.transfer_replace_body, state.preview?.localCount ?: 0, state.preview?.itemCount ?: 0))
                    destination?.let {
                        Text(stringResource(if (state.autoGroup) R.string.transfer_destination_parent else R.string.transfer_destination_selected, it))
                    }
                    if (state.preview?.format == TransferFormat.BACKUP_ZIP) {
                        Text(stringResource(R.string.transfer_backup_folder_total, state.preview.folderCount))
                    }
                    Text(stringResource(replacementNotice(state)))
                }
            },
            confirmButton = {
                ExpressiveTextButton(
                    onClick = { confirmReplace = false; onCommit() },
                    destructive = true,
                    modifier = Modifier.testTag("confirm_replace"),
                ) {
                    Text(stringResource(R.string.transfer_replace_confirm))
                }
            },
            dismissButton = {
                ExpressiveTextButton(onClick = { confirmReplace = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

private fun replacementNotice(state: TransferUiState): Int = when {
    state.preview?.format == TransferFormat.BOOKMARKS_HTML -> R.string.transfer_html_replace
    state.preview?.tagCount == 0 && state.preview.localTagCount > 0 -> R.string.transfer_no_tags_replace
    else -> R.string.transfer_tags_replace
}

@Composable
private fun SupportingText(text: String, modifier: Modifier = Modifier) {
    AppTransferText(text, AppTransferTextRole.DETAIL, modifier)
}

@Composable
private fun TransferExportOption(title: Int, detail: Int, icon: ImageVector, tag: String, index: Int, onClick: () -> Unit) {
    ConnectedActionItem(
        index = index,
        count = 2,
        title = stringResource(title),
        onClick = onClick,
        supporting = stringResource(detail),
        icon = icon,
        modifier = Modifier.testTag(tag),
        trailingContent = { Icon(AppSymbols.KeyboardArrowRight, contentDescription = null) },
    )
}
