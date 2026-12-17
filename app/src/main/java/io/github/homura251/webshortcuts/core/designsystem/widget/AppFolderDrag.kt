package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.BookmarkDragState
import io.github.homura251.webshortcuts.ui.DirectoryActions
import io.github.homura251.webshortcuts.ui.FolderDragState
import io.github.homura251.webshortcuts.ui.directoryBlankMenu
import io.github.homura251.webshortcuts.ui.FolderDrop
import io.github.homura251.webshortcuts.ui.libraryDragGestures

@Composable
internal fun AppBookmarkGrid(
    columns: Int,
    state: LazyGridState,
    canScroll: Boolean,
    drag: BookmarkDragState,
    folderDrag: FolderDragState,
    directory: DirectoryActions? = null,
    onMoveBookmark: (String, String?) -> Unit = { _, _ -> },
    content: LazyGridScope.() -> Unit,
) {
    AppFolderDragViewport(folderDrag, directory, drag, onMoveBookmark) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            userScrollEnabled = canScroll,
            modifier = Modifier.fillMaxSize().testTag("bookmark_collection").libraryDragGestures(drag),
            contentPadding = PaddingValues(
                start = AppSpacing.page, end = AppSpacing.page, top = AppSpacing.micro, bottom = AppSpacing.content,
            ),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.related),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.related),
            content = content,
        )
    }
}

/** The floating label remains visible after an off-screen source row is recycled. */
@Composable
internal fun AppFolderDragViewport(
    drag: FolderDragState,
    directory: DirectoryActions? = null,
    bookmarks: BookmarkDragState? = null,
    onMoveBookmark: (String, String?) -> Unit = { _, _ -> },
    content: @Composable () -> Unit,
) {
    Box(Modifier.widthIn(max = AppSpacing.contentMaxWidth).fillMaxSize()
        .libraryDragGestures(drag).directoryBlankMenu(drag, bookmarks, directory)) {
        content()
        AppSpringFolders(drag, bookmarks, onMoveBookmark)
        val options = drag.options ?: return@Box
        val panel = drag.spring
        val target = if (panel?.inside == true) panel.hovered?.let { FolderDrop.Move(it) } else drag.drop
        val label = when (val drop = target) {
            is FolderDrop.Move -> when (drop.parentId) {
                null -> stringResource(R.string.library_folder_drop_root)
                else -> stringResource(R.string.library_folder_drop_inside, drag.folders.first { it.id == drop.parentId }.name)
            }
            is FolderDrop.Insert -> stringResource(
                if (drop.before) R.string.library_folder_drop_before else R.string.library_folder_drop_after,
                drag.folders.first { it.id == drop.anchor }.name,
            )
            null -> if (drag.moved) stringResource(R.string.library_folder_drop_cancel) else options.source.name
        }
        Surface(
            modifier = Modifier.graphicsLayer {
                val viewport = drag.coordinates?.size ?: return@graphicsLayer
                val gap = AppSpacing.section.toPx()
                val above = drag.pointer.y - size.height - gap
                val y = if (above >= 0) above else drag.pointer.y + gap
                translationY = y.coerceIn(0f, (viewport.height - size.height).coerceAtLeast(0f))
                translationX = (drag.pointer.x - size.width / 2f).coerceIn(0f, (viewport.width - size.width).coerceAtLeast(0f))
            },
            shape = MaterialTheme.shapes.largeIncreased,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ) {
            Row(
                Modifier.padding(horizontal = AppSpacing.content, vertical = AppSpacing.compact),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
            ) {
                Icon(AppSymbols.Folder, null)
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLargeEmphasized)
            }
        }
    }
}

/** Reuse the header slot while dragging so revealing a destination does not shift the rows. */
@Composable
internal fun AppFolderDropHeader(drag: FolderDragState, content: @Composable () -> Unit) {
    val options = drag.options
    var headerHeight by remember { mutableIntStateOf(0) }
    if (options == null) {
        Box(Modifier.onSizeChanged { headerHeight = it.height }) { content() }
        return
    }
    val height = with(LocalDensity.current) { headerHeight.toDp().coerceAtLeast(AppSpacing.minimumTouchTarget) }
    val up = options.up?.let(options::move)
    val root = options.move(null)
    Row(
        Modifier.fillMaxWidth().heightIn(min = height).onGloballyPositioned { drag.header = it },
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (up == null && root == null) {
            Text(stringResource(R.string.library_folder_drag_hint), style = MaterialTheme.typography.bodySmall)
        }
        listOfNotNull(up, root).forEach { target ->
            DisposableEffect(drag, target) { onDispose { drag.destinations.remove(target) } }
            val top = target.parentId == null
            val highlighted = drag.drop == target
            Surface(
                modifier = Modifier.weight(1f).heightIn(min = height)
                    .onGloballyPositioned { drag.destinations[target] = it }
                    .testTag(if (top) "drop_folder_root" else "drop_folder_up"),
                shape = MaterialTheme.shapes.largeIncreased,
                color = if (highlighted) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(if (top) R.string.library_folder_drop_root else R.string.library_folder_drop_up),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
internal fun Modifier.appFolderDragRow(
    drag: FolderDragState,
    id: String,
    bookmarkHover: Boolean = false,
): Modifier {
    DisposableEffect(drag, id) { onDispose { drag.rows.remove(id) } }
    val alpha by animateFloatAsState(
        targetValue = if (drag.draggedId == id) 0.45f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "folder_pick_up",
    )
    val target = drag.drop
    val color = MaterialTheme.colorScheme.primary
    val menu = stringResource(R.string.directory_menu)
    val upLabel = stringResource(R.string.organize_up)
    val downLabel = stringResource(R.string.organize_down)
    val slots = drag.siblings[id]
    return testTag("folder_open_$id").semantics {
        customActions = buildList {
            if (slots?.previous != null) add(CustomAccessibilityAction(upLabel) { drag.moveAccessibly(id, up = true) })
            if (slots?.next != null) add(CustomAccessibilityAction(downLabel) { drag.moveAccessibly(id, up = false) })
        }
        onLongClick(menu) {
            if (!drag.canStart) false else { drag.onLongPress(id); true }
        }
    }.onGloballyPositioned { drag.rows[id] = it }
        .graphicsLayer { this.alpha = alpha }
        .drawWithContent {
            drawContent()
            if (bookmarkHover || (target is FolderDrop.Move && target.parentId == id)) {
                drawRect(color.copy(alpha = 0.18f))
            } else if (target is FolderDrop.Insert && target.anchor == id) {
                val stroke = AppSpacing.micro.toPx()
                val y = if (target.before) stroke / 2 else size.height - stroke / 2
                drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
            }
        }
}
