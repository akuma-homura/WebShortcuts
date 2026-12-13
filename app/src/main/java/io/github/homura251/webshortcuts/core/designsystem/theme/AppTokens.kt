package io.github.homura251.webshortcuts.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Keep system typefaces, CJK fallback and the same metrics when a label becomes emphasized.
private val baseline = Typography()
private val regular = Typography(
    displayLarge = baseline.displayLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    displayMedium = baseline.displayMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    displaySmall = baseline.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineLarge = baseline.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
    headlineMedium = baseline.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    headlineSmall = baseline.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15).sp),
    titleLarge = baseline.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15).sp),
)

private fun TextStyle.emphasized() = copy(
    fontWeight = if ((fontWeight ?: FontWeight.Normal) >= FontWeight.Medium) FontWeight.Bold else FontWeight.SemiBold,
)

internal val AppTypography = with(regular) {
    copy(
        displayLargeEmphasized = displayLarge.emphasized(),
        displayMediumEmphasized = displayMedium.emphasized(),
        displaySmallEmphasized = displaySmall.emphasized(),
        headlineLargeEmphasized = headlineLarge.emphasized(),
        headlineMediumEmphasized = headlineMedium.emphasized(),
        headlineSmallEmphasized = headlineSmall.emphasized(),
        titleLargeEmphasized = titleLarge.emphasized(),
        titleMediumEmphasized = titleMedium.emphasized(),
        titleSmallEmphasized = titleSmall.emphasized(),
        bodyLargeEmphasized = bodyLarge.emphasized(),
        bodyMediumEmphasized = bodyMedium.emphasized(),
        bodySmallEmphasized = bodySmall.emphasized(),
        labelLargeEmphasized = labelLarge.emphasized(),
        labelMediumEmphasized = labelMedium.emphasized(),
        labelSmallEmphasized = labelSmall.emphasized(),
    )
}

internal val AppShapes = Shapes(
    largeIncreased = RoundedCornerShape(20.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

/** Shared layout tokens; business screens compose components instead of choosing styling. */
object AppSpacing {
    val page = 20.dp
    val section = 20.dp
    val content = 16.dp
    val compactCard = 12.dp
    val related = 12.dp
    val compact = 8.dp
    val micro = 4.dp
    val minimumTouchTarget = 48.dp
    val contentMaxWidth = 760.dp
    val editorMaxWidth = 640.dp
}
