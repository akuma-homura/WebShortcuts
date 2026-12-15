package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.core.designsystem.rules.AppComponentRules
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.components.ExpressiveChoiceOption
import io.github.homura251.webshortcuts.ui.components.ExpressiveFilterChip
import io.github.homura251.webshortcuts.ui.theme.AppTheme

/** Mutually exclusive choices. Preserve each choice's accessibility and test identity at large type. */
@Composable
internal fun <T> AppConnectedChoices(
    options: List<ExpressiveChoiceOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    fillWidth: Boolean,
    onCardSurface: Boolean,
) {
    val group = modifier.selectableGroup()
    if (options.size > AppComponentRules.maxConnectedChoices ||
        LocalDensity.current.fontScale >= AppComponentRules.wrapChoicesAtFontScale) {
        FlowRow(
            modifier = group,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.micro),
        ) {
            options.forEach { option ->
                val active = option.value == selected
                val icon = if (active) AppSymbols.Check else option.icon
                ExpressiveFilterChip(
                    selected = active,
                    onClick = { onSelect(option.value) },
                    enabled = enabled && option.enabled,
                    leadingIcon = icon?.let { { Icon(it, null, Modifier.size(16.dp)) } },
                    label = { Text(option.label, textAlign = TextAlign.Center) },
                    modifier = option.testTag?.let { Modifier.testTag(it) } ?: Modifier,
                )
            }
        }
        return
    }
    ButtonGroup(
        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
        modifier = group,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.micro),
    ) {
        options.forEachIndexed { index, option ->
            val active = option.value == selected
            val available = enabled && option.enabled
            customItem(
                buttonGroupContent = {
                    val interaction = remember { MutableInteractionSource() }
                    val scheme = MaterialTheme.colorScheme
                    val effects = MaterialTheme.motionScheme
                    val resting = if (onCardSurface) AppTheme.surfaces.inset else AppTheme.surfaces.card
                    val bg by animateColorAsState(
                        if (active) scheme.tertiaryContainer else resting, effects.fastEffectsSpec(), label = "choice_bg",
                    )
                    val fg by animateColorAsState(
                        if (active) scheme.onTertiaryContainer else scheme.onSurfaceVariant,
                        effects.fastEffectsSpec(), label = "choice_fg",
                    )
                    val icon = if (active) AppSymbols.Check else option.icon
                    val base = if (fillWidth) Modifier.weight(1f) else Modifier
                    ToggleButton(
                        checked = active,
                        onCheckedChange = { onSelect(option.value) },
                        enabled = available,
                        modifier = base.animateWidth(interaction, AppSpacing.compact)
                            .heightIn(min = AppSpacing.minimumTouchTarget)
                            .semantics { role = Role.RadioButton; this.selected = active }
                            .then(option.testTag?.let { Modifier.testTag(it) } ?: Modifier),
                        interactionSource = interaction,
                        shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                        colors = ToggleButtonDefaults.colors(
                            containerColor = bg, contentColor = fg, checkedContainerColor = bg, checkedContentColor = fg,
                        ),
                        contentPadding = PaddingValues(horizontal = AppSpacing.compact, vertical = AppSpacing.micro),
                        icon = icon?.let { { Icon(it, null, Modifier.size(16.dp)) } },
                    ) {
                        Text(
                            option.label,
                            style = if (active) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center,
                        )
                    }
                },
                menuContent = { menu ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = { menu.dismiss(); onSelect(option.value) },
                        modifier = Modifier.semantics { role = Role.RadioButton; this.selected = active },
                        enabled = available,
                    )
                },
            )
        }
    }
}
