package io.github.homura251.webshortcuts.core.designsystem.motion

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale

/**
 * Follow the same observable Android duration scale as the active Compose window. Installing the
 * policy at the root also covers Material's own shape and button-group animations. Never substitute
 * an overshooting spatial spring for an effect such as color or opacity.
 */
@Composable
internal fun appMotionScheme(): MotionScheme {
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    return if (scale <= 0f) ReducedMotion else MotionScheme.expressive()
}

internal object ReducedMotion : MotionScheme by MotionScheme.expressive() {
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
}
