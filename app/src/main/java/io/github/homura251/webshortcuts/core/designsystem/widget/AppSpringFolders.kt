package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.BookmarkDragState
import io.github.homura251.webshortcuts.ui.ExpandedFolderArea
import io.github.homura251.webshortcuts.ui.FolderDragState
import io.github.homura251.webshortcuts.ui.FolderDrop
import io.github.homura251.webshortcuts.ui.LibraryDragState
import io.github.homura251.webshortcuts.ui.expandedFolderTargets
import kotlinx.coroutines.delay

private const val SpringOpenMillis = 550L

/** Spring-open a strip opposite the finger. Expansion never changes the visible page or draft. */
@Composable
internal fun BoxScope.AppSpringFolders(
    folders: FolderDragState,
    bookmarks: BookmarkDragState?,
    onMoveBookmark: (String, String?) -> Unit,
) {
    val drag: LibraryDragState = if (folders.draggedId != null) folders else bookmarks ?: return
    val id = drag.draggedId ?: return
    if (!drag.moved) return
    val height = drag.coordinates?.size?.height ?: return
    if (height < with(LocalDensity.current) { AppSpacing.minimumTouchTarget.toPx() * 3 }) return
    val options = folders.options
    val legal = remember(folders.folders, options) {
        if (options == null) folders.folders else folders.folders.filter { options.move(it.id) != null }
    }
    val byId = remember(legal) { legal.associateBy { it.id } }
    val children = remember(legal) { legal.groupBy { it.parentId } }
    val moveBookmark by rememberUpdatedState(onMoveBookmark)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var rootId by remember(drag, id) { mutableStateOf<String?>(null) }
    var atTop by remember(drag, id) { mutableStateOf(false) }
    var expanded by remember(drag, id) { mutableStateOf(emptySet<String>()) }
    val strip = rememberLazyListState()
    val panel = remember(strip, rtl, options, drag, id) {
        ExpandedFolderArea(strip, rtl) { source, destination ->
            if (drag === folders) {
                options?.move(destination)?.let { folders.onMove(source, it.parentId) }
            } else moveBookmark(source, destination)
        }
    }
    val hovered = when {
        panel.inside -> panel.hovered
        drag === folders -> (folders.drop as? FolderDrop.Move)?.parentId
        else -> bookmarks?.hoveredKey?.let { target ->
            when {
                target.startsWith("quick-folder:") -> target.removePrefix("quick-folder:")
                target.startsWith("bookmark-folder-row:") -> target.removePrefix("bookmark-folder-row:")
                else -> null
            }
        }
    }
    LaunchedEffect(panel, hovered, panel.inside) {
        val target = hovered ?: return@LaunchedEffect
        if (target == rootId || children[target].isNullOrEmpty()) return@LaunchedEffect
        delay(SpringOpenMillis)
        if (panel.inside) {
            expanded = expanded + target
        } else {
            // Never place a newly revealed target under an unmoving finger.
            atTop = drag.pointer.y >= height / 2f
            expanded = emptySet()
            rootId = target
            strip.requestScrollToItem(0)
        }
    }
    val root = byId[rootId] ?: return
    val visible = remember(root, children, expanded) { expandedFolderTargets(root, children, expanded) }
    DisposableEffect(drag, panel) {
        drag.spring = panel
        onDispose { if (drag.spring === panel) drag.spring = null }
    }
    Surface(
        modifier = Modifier.align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter)
            .fillMaxWidth().zIndex(3f),
        shape = MaterialTheme.shapes.largeIncreased,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        LazyRow(
            state = strip, userScrollEnabled = false,
            modifier = Modifier.fillMaxWidth().testTag("spring_folder_row")
                .onGloballyPositioned { panel.bounds = it },
            contentPadding = PaddingValues(AppSpacing.micro),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.micro),
        ) {
            items(visible, key = { it.id }) { target ->
                DisposableEffect(panel, target.id) { onDispose { panel.cells.remove(target.id) } }
                val selected = target.id == panel.hovered
                val opened = target.id == root.id || target.id in expanded
                Surface(
                    modifier = Modifier.widthIn(min = AppSpacing.minimumTouchTarget * 2, max = AppSpacing.minimumTouchTarget * 3)
                        .heightIn(min = AppSpacing.minimumTouchTarget).testTag("spring_folder_${target.id}")
                        .onGloballyPositioned { panel.cells[target.id] = it },
                    shape = MaterialTheme.shapes.large,
                    color = when {
                        selected -> MaterialTheme.colorScheme.primaryFixed
                        opened -> MaterialTheme.colorScheme.tertiaryContainer
                        else -> MaterialTheme.colorScheme.surface
                    },
                ) {
                    Row(
                        Modifier.padding(horizontal = AppSpacing.compact),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppSpacing.micro),
                    ) {
                        Icon(if (opened) AppSymbols.FolderOpen else AppSymbols.Folder, null,
                            modifier = Modifier.size(AppSpacing.section))
                        Text(target.name, style = MaterialTheme.typography.labelLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
