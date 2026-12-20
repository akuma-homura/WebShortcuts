package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.BookmarkDragState
import io.github.homura251.webshortcuts.ui.FolderRoute
import io.github.homura251.webshortcuts.ui.components.ExpressiveFilterChip
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.libraryDropTarget

private sealed class QuickTarget(val key: String) {
    class Folder(val folder: BookmarkFolder) : QuickTarget("folder:${folder.id}")
    class Tag(val tag: BookmarkTag) : QuickTarget("tag:${tag.id}")
    object Unfiled : QuickTarget("ungrouped")
}

/** Keep both kinds of target close to the start, even when only one catalog is very large. */
private fun quickTargets(folders: List<BookmarkFolder>, tags: List<BookmarkTag>): List<QuickTarget> = buildList {
    repeat(maxOf(folders.size, tags.size)) { index ->
        folders.getOrNull(index)?.let { add(QuickTarget.Folder(it)) }
        tags.getOrNull(index)?.let { add(QuickTarget.Tag(it)) }
        if (index == 0 && folders.isNotEmpty()) add(QuickTarget.Unfiled)
    }
}

/** A single row also works for a large import. The create target never scrolls away sideways. */
@Composable
internal fun AppLibraryDropTargets(
    drag: BookmarkDragState,
    canUnlink: Boolean,
    folders: List<BookmarkFolder>,
    tags: List<BookmarkTag>,
    selectedTags: Set<String>,
    enabled: Boolean,
    onOpenFolder: (FolderRoute) -> Unit,
    onFilterTag: (String) -> Unit,
    onMoveBookmark: (String, String?) -> Unit,
    onAddTag: (String, String) -> Unit,
    onCreateFolder: () -> Unit,
    onCreateWithBookmark: (String) -> Unit,
) {
    val paths = remember(folders) { LibraryFolders.displayPaths(folders) }
    val targets = remember(folders, tags) { quickTargets(folders, tags) }
    val scroll = rememberLazyListState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dragging = drag.draggedId != null
    DisposableEffect(drag, scroll, rtl) {
        drag.quickScroll = scroll
        drag.reverseQuickScroll = rtl
        onDispose {
            drag.quickScroll = null
            drag.quickBar = null
            drag.quickRow = null
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().onGloballyPositioned { drag.quickBar = it }
            .then(if (dragging) Modifier.zIndex(2f).background(MaterialTheme.colorScheme.surfaceContainer) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
    ) {
        if (folders.isEmpty() && tags.isEmpty()) {
            Text(
                stringResource(if (dragging) R.string.touch_create_and_move else R.string.library_drag_create_hint),
                modifier = Modifier.weight(1f),
                maxLines = if (dragging) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            BoxWithConstraints(Modifier.weight(1f)) {
                val chipLimit = AppSpacing.minimumTouchTarget * 4
                // A long path must not push the first tag off a narrow screen.
                val firstPairLimit = if (folders.isNotEmpty() && tags.isNotEmpty()) {
                    ((maxWidth - AppSpacing.compact) / 2).coerceIn(AppSpacing.minimumTouchTarget, chipLimit)
                } else chipLimit
                LazyRow(
                    modifier = Modifier.fillMaxWidth().testTag("quick_drop_row")
                        .onGloballyPositioned { drag.quickRow = it },
                    state = scroll,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    itemsIndexed(targets, key = { _, target -> target.key }) { index, target ->
                        val chip = Modifier.widthIn(max = if (index < 2) firstPairLimit else chipLimit)
                        when (target) {
                            is QuickTarget.Folder -> {
                                val id = target.folder.id
                                val key = "quick-folder:$id"
                                ExpressiveFilterChip(
                                    selected = drag.hoveredKey == key,
                                    onClick = { onOpenFolder(FolderRoute(id)) },
                                    label = {
                                        Text(paths[id].orEmpty(), maxLines = 1, overflow = TextOverflow.StartEllipsis)
                                    },
                                    leadingIcon = { Icon(AppSymbols.Folder, null) },
                                    enabled = enabled || dragging,
                                    modifier = chip.libraryDropTarget(drag, key) { onMoveBookmark(it, id) }
                                        .testTag("quick_drop_folder_$id"),
                                )
                            }
                            is QuickTarget.Tag -> {
                                val tag = target.tag
                                val key = "quick-tag:${tag.id}"
                                ExpressiveFilterChip(
                                    selected = if (dragging) drag.hoveredKey == key else tag.id in selectedTags,
                                    onClick = { onFilterTag(tag.id) },
                                    label = { Text(tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    leadingIcon = { Icon(AppSymbols.Label, null) },
                                    enabled = enabled || dragging,
                                    modifier = chip.libraryDropTarget(drag, key) { onAddTag(it, tag.id) }
                                        .testTag("quick_drop_tag_${tag.id}"),
                                )
                            }
                            QuickTarget.Unfiled -> ExpressiveFilterChip(
                                selected = drag.hoveredKey == target.key,
                                onClick = { onOpenFolder(FolderRoute()) },
                                label = { Text(stringResource(if (dragging && canUnlink) R.string.unlink_entry else R.string.folder_ungrouped)) },
                                leadingIcon = { Icon(AppSymbols.FolderOpen, null) },
                                enabled = enabled || (dragging && canUnlink),
                                modifier = chip.libraryDropTarget(drag.takeIf { canUnlink }, target.key) { onMoveBookmark(it, null) }
                                    .testTag("quick_drop_ungrouped"),
                            )
                        }
                    }
                }
            }
        }
        ExpressiveTonalIconButton(
            onClick = onCreateFolder,
            enabled = enabled || dragging,
            highlighted = drag.hoveredKey == "new-folder",
            modifier = Modifier.libraryDropTarget(drag, "new-folder", onDrop = onCreateWithBookmark)
                .testTag("quick_drop_create_folder"),
        ) { Icon(AppSymbols.CreateNewFolder, stringResource(R.string.library_drag_new_folder)) }
    }
}
