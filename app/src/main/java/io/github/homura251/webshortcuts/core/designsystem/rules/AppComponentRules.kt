package io.github.homura251.webshortcuts.core.designsystem.rules

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Geometry shared by nested surfaces and connected choices. */
internal object AppComponentRules {
    val outerCorner = 24.dp
    val innerCorner = 4.dp
    const val maxConnectedChoices = 5
    const val wrapChoicesAtFontScale = 1.5f

    fun insetCorner(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(0.dp)
}

/** Preserve Material's interaction shapes while joining the adjoining edges of a section. */
@Composable
internal fun appSegmentShapes(index: Int, count: Int): ListItemShapes {
    val defaults = ListItemDefaults.shapes()
    return remember(index, count, defaults) {
        val top = if (index == 0) AppComponentRules.outerCorner else AppComponentRules.innerCorner
        val bottom = if (index == count - 1) AppComponentRules.outerCorner else AppComponentRules.innerCorner
        defaults.copy(
            shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
            selectedShape = CircleShape,
        )
    }
}
