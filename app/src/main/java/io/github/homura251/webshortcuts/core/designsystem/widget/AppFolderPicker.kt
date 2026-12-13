package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.LibraryTags
import io.github.homura251.webshortcuts.ui.TagSearchInput
import io.github.homura251.webshortcuts.ui.components.ConnectedActionItem
import io.github.homura251.webshortcuts.ui.components.ConnectedChoiceItem
import io.github.homura251.webshortcuts.ui.components.ExpressiveModalSheet
import io.github.homura251.webshortcuts.ui.components.ExpressiveNoticeCard
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalButton
import io.github.homura251.webshortcuts.ui.components.SheetHeader
import io.github.homura251.webshortcuts.ui.components.TonalEmphasis
import io.github.homura251.webshortcuts.ui.theme.AppSpacing

/** A persistent control in the existing app bar keeps the bookmark grid's viewport unchanged. */
@Composable
internal fun AppFolderButton(
    selectedName: String?,
    ungrouped: Boolean,
    selectedCount: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val label = when {
        ungrouped -> stringResource(R.string.folder_ungrouped)
        selectedCount > 1 -> stringResource(R.string.folder_multiple, selectedCount)
        else -> selectedName ?: stringResource(R.string.folders_title)
    }
    val description = if (selectedName != null || ungrouped) stringResource(R.string.folder_current, label)
        else stringResource(R.string.folders_title)
    ExpressiveTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag("open_folders").semantics { contentDescription = description },
        contentPadding = PaddingValues(horizontal = AppSpacing.related),
    ) {
        Icon(AppSymbols.Folder, null)
        Spacer(Modifier.width(AppSpacing.compact))
        Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun AppFolderDestination(
    title: String,
    supporting: String,
    onClick: () -> Unit,
    index: Int = 0,
    count: Int = 1,
    modifier: Modifier = Modifier,
) {
    ConnectedActionItem(
        index, count, title, onClick, modifier,
        supporting = supporting,
        icon = AppSymbols.Folder,
        trailingContent = { Icon(AppSymbols.KeyboardArrowRight, null) },
    )
}

@Composable
internal fun AppEmptyFolder(name: String, ungrouped: Boolean = false) {
    ExpressiveNoticeCard(
        title = stringResource(R.string.folder_empty, name),
        message = stringResource(if (ungrouped) R.string.folder_ungrouped_empty_hint else R.string.folder_empty_hint),
        icon = AppSymbols.Folder,
        emphasis = TonalEmphasis.SECONDARY,
        modifier = Modifier.testTag("empty_folder"),
    )
}

/**
 * A single selection here replaces the current folder. Home can also show ungrouped bookmarks
 * and open the tag manager. Import can stage a name, but never writes the catalog from this sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppFolderPicker(
    title: String,
    folders: List<BookmarkTag>,
    selectedName: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
    allowCreate: Boolean = false,
    counts: Map<String, Int> = emptyMap(),
    totalCount: Int = 0,
    ungroupedCount: Int = 0,
    ungroupedSelected: Boolean = false,
    onUngrouped: (() -> Unit)? = null,
    onManage: (() -> Unit)? = null,
    multipleSelected: Boolean = false,
) {
    // Never truncate the active IME composition or restore a clipped name as a valid destination.
    var query by rememberSaveable(stateSaver = Saver<String, String>(
        save = { it.takeIf { value -> value.length <= 256 } }, restore = { it },
    )) { mutableStateOf("") }
    var composing by remember { mutableStateOf(false) }
    val availableHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val matching = remember(folders, query) { folders.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    val selectedKey = selectedName?.let(LibraryTags::key)
    val names = remember(folders) { folders.mapTo(hashSetOf()) { LibraryTags.key(it.name) } }
    val staged = selectedName?.takeIf { allowCreate && LibraryTags.key(it) !in names && it.contains(query.trim(), true) }
    val candidate = if (allowCreate && query.isNotBlank()) runCatching { LibraryTags.name(query) }.getOrNull() else null
    val invalid = allowCreate && query.isNotBlank() && candidate == null
    val create = candidate?.takeUnless { LibraryTags.key(it) in names || LibraryTags.key(it) == selectedKey }

    ExpressiveModalSheet(onDismissRequest = onDismiss) {
        // ModalBottomSheet consumes the IME insets. Share its remaining height between all rows,
        // including header and search, so large text cannot squeeze the actions out of the viewport.
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = availableHeight * 0.9f)
                .navigationBarsPadding().testTag("folder_list"),
            contentPadding = PaddingValues(start = AppSpacing.page, end = AppSpacing.page, bottom = AppSpacing.section),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            item {
                SheetHeader(
                    title, onDismiss, icon = AppSymbols.Folder, dismissTag = "folder_cancel",
                    modifier = Modifier.padding(bottom = AppSpacing.related),
                )
            }
            item {
                TagSearchInput(
                    value = query,
                    onChange = { query = it },
                    label = stringResource(if (allowCreate) R.string.folder_search_create else R.string.folder_search),
                    modifier = Modifier.fillMaxWidth().padding(bottom = AppSpacing.related).testTag("folder_search"),
                    onComposingChange = { composing = it },
                    error = invalid,
                )
            }
            if (invalid) item {
                Text(
                    stringResource(R.string.folder_invalid_name),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = AppSpacing.compact).testTag("folder_error"),
                )
            }
            if (create != null) item {
                ConnectedActionItem(
                    index = 0, count = 1,
                    title = stringResource(R.string.folder_create, create),
                    supporting = stringResource(R.string.folder_pending),
                    icon = AppSymbols.Add,
                    onClick = { onSelect(create) },
                    enabled = !composing,
                    modifier = Modifier.testTag("folder_create").padding(bottom = AppSpacing.related),
                )
            }
            if (query.isBlank()) {
                item {
                    ConnectedChoiceItem(
                        index = 0, count = if (onUngrouped == null) 1 else 2,
                        title = stringResource(if (allowCreate) R.string.folder_clear else R.string.all_bookmarks),
                        supporting = if (allowCreate) null else stringResource(R.string.tag_bookmark_count, totalCount),
                        selected = selectedName == null && !ungroupedSelected && !multipleSelected,
                        onClick = { onSelect(null) },
                        modifier = Modifier.testTag("folder_clear"),
                    )
                }
                if (onUngrouped != null) item {
                    ConnectedChoiceItem(
                        index = 1, count = 2,
                        title = stringResource(R.string.folder_ungrouped),
                        supporting = stringResource(R.string.tag_bookmark_count, ungroupedCount),
                        selected = ungroupedSelected,
                        onClick = onUngrouped,
                        modifier = Modifier.testTag("folder_ungrouped"),
                    )
                }
                item {
                    Text(
                        stringResource(if (allowCreate) R.string.folder_import_hint else R.string.folder_manage_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = AppSpacing.related),
                    )
                }
            }
            if (onManage != null) item {
                ConnectedActionItem(
                    index = 0, count = 1,
                    title = stringResource(R.string.folder_manage),
                    icon = AppSymbols.Add,
                    onClick = onManage,
                    modifier = Modifier.testTag("folder_manage").padding(bottom = AppSpacing.related),
                )
            }
            if (staged != null) item {
                ConnectedChoiceItem(
                    index = 0, count = 1,
                    title = staged,
                    supporting = stringResource(R.string.folder_pending),
                    selected = true,
                    icon = AppSymbols.Folder,
                    onClick = { onSelect(staged) },
                    modifier = Modifier.testTag("folder_staged").padding(bottom = AppSpacing.related),
                )
            }
            itemsIndexed(matching, key = { _, tag -> tag.id }) { index, tag ->
                ConnectedChoiceItem(
                    index = index, count = matching.size,
                    title = tag.name,
                    supporting = if (allowCreate) null else stringResource(R.string.tag_bookmark_count, counts[tag.id] ?: 0),
                    icon = AppSymbols.Folder,
                    selected = LibraryTags.key(tag.name) == selectedKey,
                    onClick = { onSelect(tag.name) },
                    modifier = Modifier.testTag("folder_select_${tag.id}"),
                )
            }
            if (matching.isEmpty() && query.isNotBlank() && !allowCreate) item {
                Text(stringResource(R.string.folder_no_match), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
