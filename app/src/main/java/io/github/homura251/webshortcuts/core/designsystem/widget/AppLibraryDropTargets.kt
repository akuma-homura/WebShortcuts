package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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

/** A single row also works for a large import. The create target never scrolls away sideways. */
@Composable
internal fun AppLibraryDropTargets(
    drag: BookmarkDragState,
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
            LazyRow(
                modifier = Modifier.weight(1f).testTag("quick_drop_row")
                    .onGloballyPositioned { drag.quickRow = it },
                state = scroll,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(folders, key = { "folder:${it.id}" }) { folder ->
                    val key = "quick-folder:${folder.id}"
                    ExpressiveFilterChip(
                        selected = drag.hoveredKey == key,
                        onClick = { onOpenFolder(FolderRoute(folder.id)) },
                        label = {
                            Text(paths[folder.id].orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        leadingIcon = { Icon(AppSymbols.Folder, null) },
                        enabled = enabled || dragging,
                        modifier = Modifier.widthIn(max = AppSpacing.minimumTouchTarget * 4)
                            .libraryDropTarget(drag, key) { id -> onMoveBookmark(id, folder.id) }
                            .testTag("quick_drop_folder_${folder.id}"),
                    )
                }
                items(tags, key = { "tag:${it.id}" }) { tag ->
                    val key = "quick-tag:${tag.id}"
                    ExpressiveFilterChip(
                        selected = if (drag.draggedId != null) drag.hoveredKey == key else tag.id in selectedTags,
                        onClick = { onFilterTag(tag.id) },
                        label = { Text(tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(AppSymbols.Label, null) },
                        enabled = enabled || dragging,
                        modifier = Modifier.widthIn(max = AppSpacing.minimumTouchTarget * 4)
                            .libraryDropTarget(drag, key) { id -> onAddTag(id, tag.id) }
                            .testTag("quick_drop_tag_${tag.id}"),
                    )
                }
                if (folders.isNotEmpty()) item(key = "ungrouped") {
                    ExpressiveFilterChip(
                        selected = drag.hoveredKey == "ungrouped",
                        onClick = { onOpenFolder(FolderRoute()) },
                        label = { Text(stringResource(R.string.folder_ungrouped)) },
                        leadingIcon = { Icon(AppSymbols.FolderOpen, null) },
                        enabled = enabled || dragging,
                        modifier = Modifier.libraryDropTarget(drag, "ungrouped") { id -> onMoveBookmark(id, null) }
                            .testTag("quick_drop_ungrouped"),
                    )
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
