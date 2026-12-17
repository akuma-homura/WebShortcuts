package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import io.github.homura251.webshortcuts.data.BookmarkFolder

/** Hit-testing lives with the original drag owner, not a popup that would steal the touch. */
internal class ExpandedFolderArea(
    private val scroll: LazyListState,
    private val rtl: Boolean,
    val drop: (String, String) -> Unit,
) {
    var bounds: LayoutCoordinates? = null
    val cells = mutableMapOf<String, LayoutCoordinates>()
    var hovered by mutableStateOf<String?>(null)
        private set
    var inside by mutableStateOf(false)
        private set

    fun track(point: Offset?): Boolean {
        inside = point != null && bounds?.takeIf { it.isAttached }?.boundsInRoot()?.contains(point) == true
        hovered = if (!inside || point == null) null else cells.entries.firstOrNull { (_, cell) ->
            cell.isAttached && cell.boundsInRoot().contains(point)
        }?.key
        return inside
    }

    suspend fun scrollUnder(point: Offset, edge: Float, distance: Float): Boolean {
        if (!track(point)) return false
        val row = bounds?.takeIf { it.isAttached }?.boundsInRoot() ?: return true
        val x = if (rtl) row.right - point.x else point.x - row.left
        val delta = edgeScrollFraction(x, row.width, edge / 2f) * distance
        if (delta != 0f && scroll.scrollBy(delta) != 0f) track(point)
        return true
    }
}

/** Expand after the hovered item so its hit rectangle stays stationary. Never traverse a cycle. */
internal fun expandedFolderTargets(
    root: BookmarkFolder,
    children: Map<String?, List<BookmarkFolder>>,
    expanded: Set<String>,
): List<BookmarkFolder> = buildList {
    val stack = ArrayDeque<BookmarkFolder>()
    val seen = hashSetOf<String>()
    stack.addLast(root)
    while (stack.isNotEmpty()) {
        val item = stack.removeLast()
        if (!seen.add(item.id)) continue
        add(item)
        if (item.id == root.id || item.id in expanded) {
            children[item.id]?.asReversed()?.forEach(stack::addLast)
        }
    }
}
