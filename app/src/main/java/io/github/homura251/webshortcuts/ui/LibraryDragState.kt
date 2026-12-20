package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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

/** The container owns the pointer even when the original lazy item scrolls off screen. */
internal abstract class LibraryDragState(val scrollable: ScrollableState) {
    var draggedId by mutableStateOf<String?>(null)
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set
    var moved by mutableStateOf(false)
        private set
    var coordinates: LayoutCoordinates? = null
    var ids: List<String> = emptyList()
    var canStart = false
    var actions = SortActions()
    var haptic: () -> Unit = {}
    var select: (String) -> Unit = {}
    protected var initialOrder: List<String> = emptyList()
        private set
    private var start = Offset.Zero
    private var touchSlop = 0f

    /** Reject the clipped part of the container, including space behind the system bars. */
    fun rootPoint(point: Offset = pointer): Offset? {
        val container = coordinates?.takeIf { it.isAttached } ?: return null
        return container.localToRoot(point).takeIf { container.boundsInRoot().contains(it) }
    }

    abstract fun sourceAt(point: Offset): String?
    protected abstract fun begin(id: String, point: Offset): Boolean
    protected abstract fun preview()
    protected abstract fun release(id: String)
    protected abstract fun reset()

    fun start(id: String, point: Offset, slop: Float): Boolean {
        if (!canStart || id !in ids || sourceAt(point) != id || !begin(id, point)) return false
        draggedId = id
        initialOrder = ids
        pointer = point
        start = point
        touchSlop = slop
        haptic()
        return true
    }

    fun moveTo(point: Offset) {
        if (draggedId == null || point == pointer) return
        pointer = point
        if ((point - start).getDistance() >= touchSlop) moved = true
        if (moved) preview()
    }

    protected open fun scrollStart(): Float = 0f
    protected open suspend fun scrollTargets(edge: Float, distance: Float): Boolean = false

    suspend fun scrollAtEdge(edge: Float, maxDistance: Float) {
        if (!moved || rootPoint() == null || scrollTargets(edge, maxDistance)) return
        val size = coordinates?.size ?: return
        val top = scrollStart()
        val delta = edgeScrollFraction(pointer.y - top, size.height - top, edge) * maxDistance
        // Scrolling moves the content under the pointer, never the pointer itself.
        if (delta != 0f && scrollable.scrollBy(delta) != 0f && draggedId != null) preview()
    }

    fun finish(released: Boolean) {
        val id = draggedId ?: return
        try {
            when {
                !released || id !in ids || rootPoint() == null -> actions.cancel()
                !moved -> {
                    // Release the inline reorder lock before entering contextual selection.
                    actions.cancel()
                    select(id)
                }
                else -> release(id)
            }
        } finally {
            clear()
        }
    }

    fun clear() {
        draggedId = null
        moved = false
        initialOrder = emptyList()
        reset()
    }
}

internal fun edgeScrollFraction(position: Float, extent: Float, edge: Float): Float {
    val threshold = minOf(extent / 2f, edge)
    if (threshold <= 0f || position < 0f || position >= extent) return 0f
    return when {
        position < threshold -> (position - threshold) / threshold
        position > extent - threshold -> (position - extent + threshold) / threshold
        else -> 0f
    }
}

@Composable
internal fun BindLibraryDrag(
    drag: LibraryDragState,
    ids: List<String>,
    canStart: Boolean,
    draft: ReorderUiState?,
    actions: SortActions,
) {
    val haptic = LocalHapticFeedback.current
    val edge = with(LocalDensity.current) { AppSpacing.minimumTouchTarget.toPx() }
    val speed = with(LocalDensity.current) { 900.dp.toPx() }
    SideEffect {
        drag.ids = ids
        drag.canStart = canStart
        drag.actions = actions
        drag.haptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
    // Back and repository conflicts invalidate a draft independently of the pointer.
    LaunchedEffect(drag, draft?.inline, draft?.saving) {
        if (draft?.inline != true || draft.saving) drag.clear()
    }
    LaunchedEffect(drag, drag.draggedId) {
        if (drag.draggedId == null) return@LaunchedEffect
        drag.scrollable.stopScroll()
        var lastFrame = withFrameNanos { it }
        while (isActive && drag.draggedId != null) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.032f)
            lastFrame = frame
            drag.scrollAtEdge(edge, speed * seconds)
        }
    }
    DisposableEffect(drag) { onDispose { drag.finish(released = false) } }
}

internal fun Modifier.libraryDragGestures(drag: LibraryDragState): Modifier =
    onGloballyPositioned { drag.coordinates = it }.pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!drag.canStart) return@awaitEachGesture
            val id = drag.sourceAt(down.position) ?: return@awaitEachGesture
            // Let a swipe reach the lazy container. Never transfer a hold to another finger.
            val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (hold.id != down.id || currentEvent.changes.size != 1 ||
                (hold.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                !drag.start(id, hold.position, viewConfiguration.touchSlop)) return@awaitEachGesture
            var released = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == hold.id } ?: break
                    // A consumed up is Compose's synthetic ACTION_CANCEL. Consume real ups before
                    // child click listeners, even if the long press never passed touch slop.
                    val cancelled = change.isConsumed || event.changes.size != 1
                    change.consume()
                    if (cancelled) break
                    drag.moveTo(change.position)
                    if (!change.pressed) {
                        released = true
                        break
                    }
                }
            } finally {
                drag.finish(released)
            }
        }
    }
