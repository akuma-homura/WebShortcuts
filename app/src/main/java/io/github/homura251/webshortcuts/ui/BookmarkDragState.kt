package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import io.github.homura251.webshortcuts.ui.theme.AppSpacing

internal class BookmarkDragState(private val grid: LazyGridState) : LibraryDragState(grid) {
    val excludedAreas = mutableMapOf<String, LayoutCoordinates>()
    private data class DropTarget(val bounds: LayoutCoordinates, val drop: (String) -> Unit, val hostId: String?)
    private val dropTargets = mutableMapOf<String, DropTarget>()
    var hoveredKey by mutableStateOf<String?>(null)
        private set
    var quickBar: LayoutCoordinates? = null
    var quickRow: LayoutCoordinates? = null
    var reverseQuickScroll = false
    var quickScroll: LazyListState? = null
    var showMenu: (String) -> Unit = {}
    private var canReorder = false
    var horizontalContentPadding = 0f
    private var pendingOrder: List<String>? = null
    private var grabOffset = Offset.Zero

    // Only lazy-grid item offsets exclude the leading padding. All other hit tests use the
    // actual finger in root space, independent of where in the card the user picked it up.
    private fun gridPoint(point: Offset) =
        Offset(point.x - horizontalContentPadding, point.y + grid.layoutInfo.viewportStartOffset)

    override fun sourceAt(point: Offset): String? {
        val root = rootPoint(point) ?: return null
        if (excludedAreas.values.any { it.isAttached && it.boundsInRoot().contains(root) }) return null
        val (x, y) = gridPoint(point)
        return grid.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key in ids && x >= it.offset.x && x < it.offset.x + it.size.width &&
                y >= it.offset.y && y < it.offset.y + it.size.height
        }?.key as? String
    }

    override fun begin(id: String, point: Offset): Boolean {
        val item = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return false
        grabOffset = item.center() - gridPoint(point)
        // A stationary long press must still open its menu if sorting cannot start.
        canReorder = actions.beginDrag(ids)
        return true
    }

    private fun layoutReady(): Boolean {
        val expected = pendingOrder ?: return true
        if (ids != expected) return false
        val visible = grid.layoutInfo.visibleItemsInfo.filter { it.key in ids }.sortedBy { it.index }.map { it.key }
        if (visible != expected.filter { it in visible }) return false
        pendingOrder = null
        return true
    }

    private fun dropKey(): String? {
        val root = rootPoint() ?: return null
        val onBar = quickBar?.takeIf { it.isAttached }?.boundsInRoot()?.contains(root) == true
        return dropTargets.entries.firstOrNull { (_, target) ->
            (!onBar || target.hostId == null) && target.hostId != draggedId &&
                target.bounds.isAttached && target.bounds.boundsInRoot().contains(root)
        }?.key
    }

    private fun reorderTarget(): LazyGridItemInfo? {
        val root = rootPoint() ?: return null
        if (quickBar?.takeIf { it.isAttached }?.boundsInRoot()?.contains(root) == true) return null
        val layout = grid.layoutInfo
        val point = gridPoint(pointer)
        if (point.x < 0 || point.x >= layout.viewportSize.width - 2 * horizontalContentPadding) return null
        // Reject the header, toolbar and empty area after the last card. The gaps between
        // cards and the unoccupied half of an odd final row still have a nearest slot.
        val visible = layout.visibleItemsInfo.filter { it.key in ids }
        if (visible.isEmpty()) return null
        val top = visible.minOf { it.offset.y }
        val bottom = visible.maxOf { it.offset.y + it.size.height }
        if (point.y < top || point.y >= bottom + layout.mainAxisItemSpacing) return null
        val row = visible.groupBy { it.offset.y }.values.minByOrNull { items ->
            val rowTop = items.first().offset.y.toFloat()
            val rowBottom = items.maxOf { it.offset.y + it.size.height }.toFloat()
            kotlin.math.abs(point.y - point.y.coerceIn(rowTop, rowBottom))
        } ?: return null
        return row.minByOrNull { item ->
            val left = item.offset.x.toFloat()
            kotlin.math.abs(point.x - point.x.coerceIn(left, left + item.size.width))
        }
    }

    override fun preview() {
        if (!canReorder) return
        val id = draggedId ?: return
        hoveredKey = dropKey()
        if (hoveredKey != null || !layoutReady()) return
        val to = reorderIndex(ids.size) ?: return
        moveToSlot(id, ids, to)
    }

    private fun reorderIndex(size: Int): Int? {
        val target = reorderTarget() ?: return null
        // Bookmarks are the collection's trailing items. A physical slot stays meaningful
        // when a move updated the draft but the next layout has not placed its new keys yet.
        val start = grid.layoutInfo.totalItemsCount - size
        return (target.index - start).takeIf { it in 0 until size }
    }

    private fun moveToSlot(id: String, order: List<String>, to: Int) {
        val from = order.indexOf(id)
        if (from < 0 || to < 0 || from == to) return
        pendingOrder = order.toMutableList().apply { add(to, removeAt(from)) }
        // Keep the viewport in place instead of following the moved first item's stable key.
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        actions.move(id, to)
    }

    override fun scrollStart(): Float {
        val top = coordinates?.takeIf { it.isAttached }?.boundsInRoot()?.top ?: return 0f
        val bar = quickBar?.takeIf { it.isAttached }?.boundsInRoot() ?: return 0f
        // Start the upward scroll zone immediately below a pinned row of drop targets.
        return if (bar.top <= top + 1f) (bar.bottom - top).coerceAtLeast(0f) else 0f
    }

    override suspend fun scrollTargets(edge: Float, distance: Float): Boolean {
        if (!layoutReady()) return true
        val root = rootPoint() ?: return true
        val bar = quickBar?.takeIf { it.isAttached }?.boundsInRoot() ?: return false
        if (!bar.contains(root)) return false
        val row = quickRow?.takeIf { it.isAttached }?.boundsInRoot() ?: return true
        val scroll = quickScroll ?: return true
        if (!row.contains(root)) return true
        val x = if (reverseQuickScroll) row.right - root.x else root.x - row.left
        val delta = edgeScrollFraction(x, row.width, edge / 2f) * distance
        if (delta != 0f && scroll.scrollBy(delta) != 0f) hoveredKey = dropKey()
        return true
    }

    fun translation(id: String): Offset {
        if (draggedId != id) return Offset.Zero
        val item = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return Offset.Zero
        return gridPoint(pointer) + grabOffset - item.center()
    }

    override fun release(id: String) {
        if (!moved) {
            if (canReorder) actions.cancel()
            if (canReorder || canStart) showMenu(id)
            return
        }
        if (!canReorder) return
        val target = dropTargets[dropKey()]
        val order = pendingOrder ?: ids
        val slot = if (target == null) reorderIndex(order.size) else null
        when {
            target != null -> {
                actions.cancel()
                target.drop(id)
            }
            slot != null -> {
                // The final pointer event may arrive before Compose renders the last preview.
                // Commit the actual release slot, including a rapid return to the starting slot.
                moveToSlot(id, order, slot)
                if ((pendingOrder ?: ids) != initialOrder) actions.save() else actions.cancel()
            }
            else -> actions.cancel()
        }
    }

    fun registerDropTarget(key: String, bounds: LayoutCoordinates, hostId: String?, drop: (String) -> Unit) {
        dropTargets[key] = DropTarget(bounds, drop, hostId)
    }

    fun unregisterDropTarget(key: String) { dropTargets.remove(key) }

    override fun reset() {
        canReorder = false
        pendingOrder = null
        hoveredKey = null
    }

    private fun LazyGridItemInfo.center() = Offset(offset.x + size.width / 2f, offset.y + size.height / 2f)
}

@Composable
internal fun rememberBookmarkDragState(
    grid: LazyGridState,
    ids: List<String>,
    canStart: Boolean,
    draft: ReorderUiState?,
    actions: SortActions,
    onShowMenu: (String) -> Unit,
): BookmarkDragState {
    val drag = remember(grid) { BookmarkDragState(grid) }
    val sidePadding = with(LocalDensity.current) { AppSpacing.page.roundToPx().toFloat() }
    SideEffect {
        drag.horizontalContentPadding = sidePadding
        drag.showMenu = onShowMenu
    }
    BindLibraryDrag(drag, ids, canStart, draft, actions)
    return drag
}

/** Menus and tag chips keep their own gestures, including their full touch targets. */
@Composable
internal fun Modifier.excludeFromBookmarkDrag(drag: BookmarkDragState?, key: String): Modifier {
    if (drag == null) return this
    DisposableEffect(drag, key) { onDispose { drag.excludedAreas.remove(key) } }
    return onGloballyPositioned { drag.excludedAreas[key] = it }
}

@Composable
internal fun Modifier.libraryDropTarget(
    drag: BookmarkDragState?,
    key: String,
    hostId: String? = null,
    onDrop: (String) -> Unit,
): Modifier {
    if (drag == null || (hostId != null && hostId == drag.draggedId)) return this
    val currentDrop by rememberUpdatedState(onDrop)
    DisposableEffect(drag, key) { onDispose { drag.unregisterDropTarget(key) } }
    return onGloballyPositioned { coordinates ->
        drag.registerDropTarget(key, coordinates, hostId) { currentDrop(it) }
    }
}
