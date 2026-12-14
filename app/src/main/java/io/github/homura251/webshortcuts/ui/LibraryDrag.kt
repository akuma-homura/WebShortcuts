package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.ui.theme.AppSpacing

internal const val PARENT_TARGET = "folder:up"
internal const val TAG_TARGET = "action:tag"
internal const val NEW_TARGET = "action:new"

/** Hit test only the real 48dp controls, not the surrounding search or sort row. */
internal class LibraryDropZones {
    var grid: LayoutCoordinates? = null
    var tag: LayoutCoordinates? = null
    var create: LayoutCoordinates? = null

    fun action(point: Offset): String? {
        val origin = grid?.takeIf { it.isAttached } ?: return null
        fun inside(control: LayoutCoordinates?) = control != null && control.isAttached &&
            origin.localBoundingBoxOf(control, clipBounds = true).contains(point)
        return when {
            inside(tag) -> TAG_TARGET
            inside(create) -> NEW_TARGET
            else -> null
        }
    }
}
internal fun folderKey(id: String) = "directory:$id"
internal fun pageKey(id: String) = "page:$id"

private data class Drag(val key: String, val point: Offset, val moving: Boolean = false)

private fun LazyGridState.hit(point: Offset, sidePadding: Float): String? {
    val view = layoutInfo
    if (point.x < 0 || point.x >= view.viewportSize.width || point.y < 0 || point.y >= view.viewportSize.height) return null
    // Item offsets are relative to content start; the viewport also includes top padding.
    val x = point.x - sidePadding
    val y = point.y + view.viewportStartOffset
    return view.visibleItemsInfo.firstOrNull {
        x >= it.offset.x && x < it.offset.x + it.size.width &&
            y >= it.offset.y && y < it.offset.y + it.size.height
    }?.key as? String
}

/** Grid owns the gesture so that recycling the original tile during edge scroll cannot cancel it. */
@Composable
internal fun TouchLibraryGrid(
    columns: Int,
    home: HomeUiState,
    pages: List<BookmarkItem>,
    folders: List<BookmarkFolder>,
    parentId: String?,
    actions: FolderActions,
    holdPage: (BookmarkItem) -> Unit,
    holdFolder: (BookmarkFolder) -> Unit,
    zones: LibraryDropZones,
    editTags: (BookmarkItem) -> Unit,
    createFor: (BookmarkItem) -> Unit,
    content: LazyGridScope.(String?) -> Unit,
) {
    val grid = rememberLazyGridState()
    val haptic = LocalHapticFeedback.current
    val byPage = remember(pages) { pages.associateBy { pageKey(it.id) } }
    val byFolder = remember(folders) { folders.associateBy { folderKey(it.id) } }
    val enabled = !home.selectionMode && !home.transferBusy && !home.tagSaving &&
        !home.loading && !home.importingLocal && home.reorder == null && home.error == null
    val currentActions by rememberUpdatedState(actions)
    val currentPageHold by rememberUpdatedState(holdPage)
    val currentFolderHold by rememberUpdatedState(holdFolder)
    val currentEdit by rememberUpdatedState(editTags)
    val currentCreate by rememberUpdatedState(createFor)
    var drag by remember { mutableStateOf<Drag?>(null) }
    val sidePadding = with(LocalDensity.current) { AppSpacing.page.roundToPx().toFloat() }
    val edge = with(LocalDensity.current) { AppSpacing.minimumTouchTarget.toPx() }

    LaunchedEffect(home.folderId, home.globalResults) {
        if (grid.firstVisibleItemIndex > 0) grid.scrollToItem(0)
    }
    LaunchedEffect(drag?.moving) {
        if (drag?.moving != true) return@LaunchedEffect
        var time = withFrameNanos { it }
        while (true) {
            val next = withFrameNanos { it }
            val y = drag?.point?.y ?: break
            val height = grid.layoutInfo.viewportSize.height
            val velocity = when {
                y < 0 || y > height -> 0f
                y < edge -> y - edge
                y > height - edge -> y - (height - edge)
                else -> 0f
            }
            if (velocity != 0f) grid.scrollBy(velocity * 12f * (next - time).coerceAtMost(40_000_000L) / 1e9f)
            time = next
        }
    }

    val gesture = if (!enabled) Modifier else Modifier.pointerInput(
        columns, home.folderId, byPage, byFolder, parentId,
    ) {
        awaitEachGesture {
            // Observe ordinary taps and scrolls, don't intercept them.
            val down = awaitFirstDown(requireUnconsumed = false)
            val key = grid.hit(down.position, sidePadding) ?: return@awaitEachGesture
            val page = byPage[key]
            val folder = byFolder[key]
            if (page == null && folder == null) return@awaitEachGesture
            val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (hold.id != down.id) return@awaitEachGesture
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            drag = Drag(key, hold.position)
            var moving = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull()
                    // The child click handler must never open a URL on release after a hold.
                    event.changes.forEach { it.consume() }
                    if (change == null || change.id != down.id) break
                    moving = moving || (change.position - hold.position).getDistance() > viewConfiguration.touchSlop
                    drag = Drag(key, change.position, moving)
                    if (change.pressed) continue
                    if (!moving) {
                        if (page != null) currentPageHold(page)
                        if (folder != null) currentFolderHold(folder)
                        break
                    }
                    if (page != null) {
                        when (zones.action(change.position)) {
                            TAG_TARGET -> { currentEdit(page); break }
                            NEW_TARGET -> { currentCreate(page); break }
                        }
                    }
                    val target = grid.hit(change.position, sidePadding) ?: break
                    if (target == key) break
                    val destination = byFolder[target]
                    if (destination != null || target == PARENT_TARGET) {
                        val id = if (destination == null) parentId else destination.id
                        if (page != null) currentActions.move(setOf(page.id), id)
                        if (folder != null) currentActions.moveFolder(folder.id, id)
                    } else if (page != null) {
                        byPage[target]?.let { currentActions.reorder(page.id, it.id, pages.map(BookmarkItem::id)) }
                    }
                    break
                }
            } finally {
                drag = null
            }
        }
    }

    val active = drag
    val hover = if (active?.moving == true && active.key in byPage) zones.action(active.point) else null
    val target = hover ?: if (active?.moving == true) grid.hit(active.point, sidePadding)?.takeIf {
        it != active.key && (it == PARENT_TARGET || it in byFolder || active.key in byPage && it in byPage)
    } else null
    Box(modifier = Modifier.widthIn(max = AppSpacing.contentMaxWidth).fillMaxSize()) {
        LazyVerticalGrid(
            state = grid, columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize().testTag("bookmark_collection").onGloballyPositioned { zones.grid = it }.then(gesture),
            contentPadding = PaddingValues(start = AppSpacing.page, end = AppSpacing.page,
                top = AppSpacing.micro, bottom = AppSpacing.minimumTouchTarget * 2),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.related),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.related),
        ) { content(target) }
        if (active != null) {
            val overPage = byPage[target]
            val overFolder = byFolder[target]
            val prompt = when {
                target == TAG_TARGET -> stringResource(R.string.folder_tag_target)
                target == NEW_TARGET -> stringResource(R.string.folder_new_target)
                target == PARENT_TARGET -> stringResource(R.string.folder_drag_move,
                    home.folders.find { it.id == parentId }?.name ?: stringResource(R.string.folder_root))
                overFolder != null -> stringResource(R.string.folder_drag_move, overFolder.name)
                overPage != null -> stringResource(
                    if (home.sorting.bookmarks == BookmarkSortField.MANUAL) R.string.folder_drag_sort
                    else R.string.folder_drag_manual, overPage.title)
                active.key in byFolder -> stringResource(R.string.folder_drag_nest)
                active.moving -> stringResource(R.string.folder_drag_hint)
                else -> stringResource(R.string.folder_drag_hold)
            }
            Surface(
                modifier = Modifier.align(if (active.point.y > grid.layoutInfo.viewportSize.height / 2)
                    Alignment.TopCenter else Alignment.BottomCenter).padding(AppSpacing.content).testTag("drop_feedback"),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shape = MaterialTheme.shapes.large,
            ) {
                Text(prompt, modifier = Modifier.padding(AppSpacing.compactCard), maxLines = 2,
                    style = MaterialTheme.typography.labelLarge, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
