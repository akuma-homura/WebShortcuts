package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.ui.theme.AppSpacing
import kotlinx.coroutines.isActive

/** Owns the gesture at grid level so moving or recycling a card cannot drop it. */
@Stable
internal class BookmarkDragState(val grid: LazyGridState) {
    var draggedId by mutableStateOf<String?>(null)
        private set
    var center by mutableStateOf(Offset.Zero)
        private set

    var coordinates: LayoutCoordinates? = null
    val excludedAreas = mutableMapOf<String, LayoutCoordinates>()
    private data class DropTarget(val coordinates: LayoutCoordinates, val drop: (String) -> Unit, val priority: Int)
    private val dropTargets = mutableMapOf<String, DropTarget>()
    var ids: List<String> = emptyList()
    var canStart = false
    var draft: ReorderUiState? = null
    var actions = SortActions()
    var haptic: () -> Unit = {}
    var horizontalContentPadding = 0f
    private var pendingOrder: List<String>? = null
    private var distance = Offset.Zero
    private var touchSlop = 0f
    private var moved = false

    fun itemAt(point: Offset): LazyGridItemInfo? {
        val rootPoint = coordinates?.takeIf { it.isAttached }?.localToRoot(point) ?: return null
        if (excludedAreas.values.any { it.isAttached && it.boundsInRoot().contains(rootPoint) }) return null
        val x = point.x - horizontalContentPadding
        val y = point.y + grid.layoutInfo.viewportStartOffset
        return grid.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key in ids && x >= it.offset.x && x < it.offset.x + it.size.width &&
                y >= it.offset.y && y < it.offset.y + it.size.height
        }
    }

    fun start(point: Offset, slop: Float): Boolean {
        if (!canStart) return false
        val item = itemAt(point) ?: return false
        if (!actions.beginDrag(ids.toList())) return false
        draggedId = item.key as String
        center = item.center()
        touchSlop = slop
        distance = Offset.Zero
        moved = false
        pendingOrder = null
        haptic()
        return true
    }

    fun dragBy(delta: Offset) {
        if (draggedId == null) return
        center += delta
        distance += delta
        if (distance.getDistance() >= touchSlop) moved = true
        if (moved) moveAtPointer()
    }

    private fun layoutReady(): Boolean {
        val expected = pendingOrder ?: return true
        if (ids != expected) return false
        val visible = grid.layoutInfo.visibleItemsInfo.filter { it.key in ids }.sortedBy { it.index }.map { it.key }
        if (visible != expected.filter { it in visible }) return false
        pendingOrder = null
        return true
    }

    private fun moveAtPointer() {
        val id = draggedId ?: return
        if (draft?.inline != true || draft?.saving == true || !layoutReady()) return
        val layout = grid.layoutInfo
        // Grid indices include search/filter/status rows. Resolve both positions by stable IDs.
        val visible = layout.visibleItemsInfo.filter { it.key in ids }
        if (visible.isEmpty()) return
        val top = maxOf(layout.viewportStartOffset, visible.minOf { it.offset.y })
        val bottom = minOf(layout.viewportEndOffset, visible.maxOf { it.offset.y + it.size.height })
        if (bottom <= top) return
        val point = Offset(center.x, center.y.coerceIn(top + 0.5f, bottom - 0.5f))
        // Pick the row before the column: the empty half of an odd final row still means "last".
        val row = visible.groupBy { it.offset.y }.values.minByOrNull { items ->
            val rowTop = items.first().offset.y.toFloat()
            val rowBottom = items.maxOf { it.offset.y + it.size.height }.toFloat()
            kotlin.math.abs(point.y - point.y.coerceIn(rowTop, rowBottom))
        } ?: return
        val target = row.minByOrNull { item ->
            val dx = point.x - point.x.coerceIn(item.offset.x.toFloat(), (item.offset.x + item.size.width).toFloat())
            kotlin.math.abs(dx)
        } ?: return
        if (target.key == id) return
        val from = ids.indexOf(id)
        val to = ids.indexOf(target.key)
        if (from < 0 || to < 0 || from == to) return
        pendingOrder = ids.toMutableList().apply { add(to, removeAt(from)) }
        // Keep the viewport in place instead of following the moved first item's stable key.
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        actions.move(id, to)
    }

    suspend fun scrollAtEdge(edge: Float, maxDistance: Float) {
        if (!moved || draft?.inline != true || draft?.saving == true || !layoutReady()) return
        val layout = grid.layoutInfo
        val scroll = when {
            center.y < layout.viewportStartOffset + edge ->
                ((center.y - layout.viewportStartOffset - edge) / edge).coerceIn(-1f, 0f)
            center.y > layout.viewportEndOffset - edge ->
                ((center.y - layout.viewportEndOffset + edge) / edge).coerceIn(0f, 1f)
            else -> 0f
        }
        if (scroll != 0f) {
            grid.scrollBy(scroll * maxDistance)
            moveAtPointer()
        }
    }

    fun translation(id: String): Offset {
        if (draggedId != id) return Offset.Zero
        val item = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return Offset.Zero
        return center - item.center()
    }

    fun finish() {
        val id = draggedId ?: return
        // Lazy-grid item offsets exclude the leading content padding. Convert back to the
        // actual grid-local point before comparing against DropTarget bounds in root space.
        val rootPoint = coordinates?.takeIf { it.isAttached }?.localToRoot(
            Offset(center.x + horizontalContentPadding, center.y - grid.layoutInfo.viewportStartOffset)
        )
        val target = rootPoint?.let { point ->
            dropTargets.entries.mapNotNull { (key, candidate) ->
                if (!candidate.coordinates.isAttached) null
                else candidate.coordinates.boundsInRoot().takeIf { it.contains(point) }?.let { bounds ->
                    Triple(key, candidate, bounds.width * bounds.height)
                }
            }.minWithOrNull(
                compareByDescending<Triple<String, DropTarget, Float>> { it.second.priority }
                    .thenBy { it.third }
                    .thenBy { it.first }
            )?.second
        }
        clear()
        if (target != null) {
            actions.cancel()
            target.drop(id)
        } else actions.save()
    }

    fun registerDropTarget(key: String, coordinates: LayoutCoordinates, drop: (String) -> Unit, priority: Int = 0) {
        dropTargets[key] = DropTarget(coordinates, drop, priority)
    }

    fun unregisterDropTarget(key: String) { dropTargets.remove(key) }

    fun cancel() {
        if (draggedId == null) return
        clear()
        actions.cancel()
    }

    fun clear() {
        draggedId = null
        pendingOrder = null
        moved = false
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
): BookmarkDragState {
    val drag = remember(grid) { BookmarkDragState(grid) }
    val haptic = LocalHapticFeedback.current
    val edge = with(LocalDensity.current) { 56.dp.toPx() }
    val speed = with(LocalDensity.current) { 900.dp.toPx() }
    val sidePadding = with(LocalDensity.current) { AppSpacing.page.toPx() }
    SideEffect {
        drag.ids = ids
        drag.canStart = canStart
        drag.draft = draft
        drag.actions = actions
        drag.horizontalContentPadding = sidePadding
        drag.haptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
    LaunchedEffect(draft?.inline, draft?.saving) {
        if (draft?.inline != true || draft.saving) drag.clear()
    }
    LaunchedEffect(drag.draggedId) {
        if (drag.draggedId == null) return@LaunchedEffect
        grid.stopScroll()
        var lastFrame = withFrameNanos { it }
        while (isActive && drag.draggedId != null) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.032f)
            lastFrame = frame
            drag.scrollAtEdge(edge, speed * seconds)
        }
    }
    DisposableEffect(drag) { onDispose { drag.cancel() } }
    return drag
}

internal fun Modifier.bookmarkDragGestures(drag: BookmarkDragState): Modifier =
    onGloballyPositioned { drag.coordinates = it }.pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!drag.canStart || drag.itemAt(down.position) == null) return@awaitEachGesture
            // A normal swipe is left to the grid; only a stationary long press claims the gesture.
            val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!drag.start(longPress.position, viewConfiguration.touchSlop)) return@awaitEachGesture
            var released = false
            try {
                while (true) {
                    // Consume before card buttons see this event, including an up with no movement.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == longPress.id } ?: break
                    // Compose synthesizes a consumed up for ACTION_CANCEL; it must discard the draft.
                    val cancelled = change.isConsumed
                    change.consume()
                    if (cancelled) break
                    if (event.changes.count { it.pressed } > 1) break
                    if (!change.pressed) { released = true; break }
                    drag.dragBy(change.position - change.previousPosition)
                }
            } finally {
                if (released) drag.finish() else drag.cancel()
            }
        }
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
    priority: Int = 0,
    onDrop: (String) -> Unit,
): Modifier {
    if (drag == null) return this
    DisposableEffect(drag, key) { onDispose { drag.unregisterDropTarget(key) } }
    return onGloballyPositioned { drag.registerDropTarget(key, it, onDrop, priority) }
}
