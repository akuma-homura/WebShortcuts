package io.github.homura251.webshortcuts.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import io.github.homura251.webshortcuts.core.designsystem.motion.appMotionScheme
import io.github.homura251.webshortcuts.core.designsystem.theme.AppShapes
import io.github.homura251.webshortcuts.core.designsystem.theme.AppTypography

/**
 * Unified tonal surface hierarchy for Material 3 Expressive.
 * Light mode uses a soft tinted architectural canvas (`surfaceContainer`) beneath pure white cards (`surfaceContainerLowest`),
 * while Dark mode uses deep obsidian ink (`surface`) beneath velvet elevated containers (`surfaceContainerHigh`).
 */
@Immutable
data class AppSurfaces(
    val canvas: Color,
    val card: Color,
    val inset: Color,
    val elevated: Color,
    val scrolledBar: Color,
    val isDark: Boolean,
)

internal fun resolveAppSurfaces(colors: ColorScheme, darkTheme: Boolean): AppSurfaces =
    if (darkTheme) {
        AppSurfaces(
            canvas = colors.surface,
            card = colors.surfaceContainerHigh,
            inset = colors.surfaceContainerLow,
            elevated = colors.surfaceContainerHighest,
            scrolledBar = colors.surfaceContainer,
            isDark = true,
        )
    } else {
        AppSurfaces(
            canvas = colors.surfaceContainer,
            card = colors.surfaceContainerLowest,
            inset = colors.surfaceContainerLow,
            elevated = colors.surfaceContainerLowest,
            scrolledBar = colors.surfaceContainerHigh,
            isDark = false,
        )
    }

private val LocalAppSurfaces = staticCompositionLocalOf<AppSurfaces?> { null }

object AppTheme {
    val surfaces: AppSurfaces
        @Composable
        @ReadOnlyComposable
        get() = LocalAppSurfaces.current ?: run {
            val scheme = MaterialTheme.colorScheme
            resolveAppSurfaces(scheme, scheme.surface.luminance() < 0.5f)
        }
}

/** Compatibility for screens that use the existing theme package. */
typealias AppSpacing = io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing

@Composable
fun WebShortcutsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    palette: ThemePalette = ThemePalette.EMERALD,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> palette.colorScheme(darkTheme)
    }
    val surfaces = remember(colors, darkTheme) { resolveAppSurfaces(colors, darkTheme) }
    CompositionLocalProvider(LocalAppSurfaces provides surfaces) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = appMotionScheme(),
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
