package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex

/** Follow the finger exactly. Only the lift and the other cells' placement use springs. */
@Composable
internal fun LazyGridItemScope.appBookmarkPlacement(dragging: Boolean, offset: () -> Offset): Modifier {
    val motion = MaterialTheme.motionScheme
    val scale by animateFloatAsState(
        targetValue = if (dragging) 1.025f else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "bookmark_drag_scale",
    )
    val placement = if (dragging) Modifier.zIndex(1f) else Modifier.animateItem(
        fadeInSpec = null,
        placementSpec = motion.fastSpatialSpec(),
        fadeOutSpec = null,
    )
    return placement.graphicsLayer {
        val translation = if (dragging) offset() else Offset.Zero
        translationX = translation.x
        translationY = translation.y
        scaleX = scale
        scaleY = scale
    }
}
