package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.LibraryFolders

internal sealed interface FolderDrop {
    data class Move(val parentId: String?) : FolderDrop
    data class Insert(val anchor: String, val before: Boolean, val index: Int) : FolderDrop
}

/** Evaluate once per pick-up. Search results can contain ancestors and descendants together. */
internal class FolderDestinations(folders: List<BookmarkFolder>, val source: BookmarkFolder) {
    private val byId = folders.associateBy { it.id }
    val forbidden: Set<String> = LibraryFolders.descendantIds(folders, source.id) + source.id
    private val nameTaken = folders.filter {
        it.id != source.id && LibraryFolders.key(it.name) == LibraryFolders.key(source.name)
    }.mapTo(mutableSetOf()) { it.parentId }
    val up = source.parentId?.let { byId[it]?.parentId }

    fun hasNameConflict(parentId: String?): Boolean = parentId in nameTaken

    fun move(parentId: String?): FolderDrop.Move? {
        if (parentId == source.parentId || hasNameConflict(parentId)) return null
        if (parentId != null && (parentId in forbidden || parentId !in byId)) return null
        return FolderDrop.Move(parentId)
    }

    fun row(ids: List<String>, anchor: String, fraction: Float): FolderDrop? {
        if (anchor == source.id || fraction !in 0f..1f) return null
        val from = ids.indexOf(source.id)
        val target = ids.indexOf(anchor)
        if (from < 0 || target < 0) return null
        // Keep rows stationary during preview. Otherwise moving a row under a still finger
        // would silently change an edge insertion into a move inside another folder.
        if (fraction in 0.22f..0.78f) return move(anchor)
        if (byId[anchor]?.parentId != source.parentId) return null
        val before = fraction < 0.22f
        val to = target - (if (from < target) 1 else 0) + (if (before) 0 else 1)
        return if (from == to) null else FolderDrop.Insert(anchor, before, to)
    }
}

internal class FolderDragState(scrollable: ScrollableState) : LibraryDragState(scrollable) {
    var folders = emptyList<BookmarkFolder>()
    var onMove: (String, String?) -> Unit = { _, _ -> }
    val rows = mutableMapOf<String, LayoutCoordinates>()
    val destinations = mutableMapOf<FolderDrop.Move, LayoutCoordinates>()
    var options by mutableStateOf<FolderDestinations?>(null)
        private set
    var drop by mutableStateOf<FolderDrop?>(null)
        private set

    override fun sourceAt(point: Offset): String? {
        val root = rootPoint(point) ?: return null
        return rows.entries.firstOrNull { (_, bounds) ->
            bounds.isAttached && bounds.boundsInRoot().contains(root)
        }?.key
    }

    override fun begin(id: String, point: Offset): Boolean {
        val source = folders.firstOrNull { it.id == id } ?: return false
        if (!actions.beginFolderDrag(ids)) return false
        options = FolderDestinations(folders, source)
        return true
    }

    private fun resolve(): FolderDrop? {
        val options = options ?: return null
        val root = rootPoint() ?: return null
        val destination = destinations.entries.firstOrNull { (_, bounds) ->
            bounds.isAttached && bounds.boundsInRoot().contains(root)
        }
        if (destination != null) return options.move(destination.key.parentId)
        val anchor = sourceAt(pointer) ?: return null
        val row = rows[anchor] ?: return null
        // Use the full row height even if one edge is clipped by the scrolling viewport.
        val y = row.localPositionOf(coordinates ?: return null, pointer).y
        return options.row(initialOrder, anchor, y / row.size.height)
    }

    override fun preview() { drop = resolve() }

    override suspend fun scrollTargets(edge: Float, distance: Float): Boolean {
        val root = rootPoint() ?: return true
        return destinations.values.any { it.isAttached && it.boundsInRoot().contains(root) }
    }

    override fun release(id: String) {
        val target = if (ids == initialOrder) resolve() else null
        when (target) {
            is FolderDrop.Insert -> {
                actions.move(id, target.index)
                actions.save()
            }
            is FolderDrop.Move -> {
                actions.cancel()
                onMove(id, target.parentId)
            }
            null -> actions.cancel()
        }
    }

    override fun reset() {
        drop = null
        options = null
    }
}

@Composable
internal fun rememberFolderDragState(
    scrollable: ScrollableState,
    folders: List<BookmarkFolder>,
    displayed: List<BookmarkFolder>,
    enabled: Boolean,
    draft: ReorderUiState?,
    actions: SortActions,
    onMove: (String, String?) -> Unit,
    onSelect: (String) -> Unit,
): FolderDragState {
    val drag = remember(scrollable) { FolderDragState(scrollable) }
    val ids = remember(displayed) { displayed.map { it.id } }
    SideEffect {
        if (drag.draggedId != null && drag.folders != folders) drag.finish(released = false)
        drag.folders = folders
        drag.onMove = onMove
        drag.select = onSelect
    }
    BindLibraryDrag(drag, ids, enabled && ids.isNotEmpty(), draft, actions)
    return drag
}
