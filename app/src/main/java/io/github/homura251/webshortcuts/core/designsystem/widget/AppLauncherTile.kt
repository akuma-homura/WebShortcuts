package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing

/** One tap surface, no permanently visible management controls or nested touch targets. */
@Composable
internal fun AppLauncherTile(
    title: String,
    detail: String?,
    marked: Boolean,
    dragging: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    longClickLabel: String,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) 0.94f else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "launcher_press",
    )
    val container by animateColorAsState(
        targetValue = if (marked || dragging) scheme.tertiaryContainer else Color.Transparent,
        animationSpec = motion.fastEffectsSpec(),
        label = "launcher_tile",
    )
    val shape = MaterialTheme.shapes.largeIncreased
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(min = AppSpacing.minimumTouchTarget)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .combinedClickable(
                interactionSource = source,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = longClickLabel,
            )
            .semantics { selected = marked },
        shape = shape,
        color = container,
        contentColor = if (marked || dragging) scheme.onTertiaryContainer else scheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(vertical = AppSpacing.compact),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppSpacing.micro),
        ) {
            Box {
                icon()
                if (marked) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd),
                        shape = CircleShape,
                        color = scheme.tertiary,
                    ) {
                        Icon(AppSymbols.Check, null, Modifier.size(20.dp).padding(2.dp))
                    }
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelMediumEmphasized,
                textAlign = TextAlign.Center,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (marked || dragging) scheme.onTertiaryContainer else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
