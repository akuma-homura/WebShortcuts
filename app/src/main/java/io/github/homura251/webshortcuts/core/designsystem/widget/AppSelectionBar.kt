package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.theme.AppTheme

/** Keep the three organization actions within thumb reach, even at the end of a long list. */
@Composable
internal fun AppSelectionBar(
    enabled: Boolean,
    onMove: () -> Unit,
    onAddTags: () -> Unit,
    onRemoveTags: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = AppSpacing.related, vertical = AppSpacing.compact)
            .testTag("selection_bar"),
        horizontalArrangement = Arrangement.Center,
    ) {
        HorizontalFloatingToolbar(
            expanded = true,
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                toolbarContainerColor = AppTheme.surfaces.elevated,
            ),
        ) {
            Row(Modifier.fillMaxWidth()) {
                SelectionAction(stringResource(R.string.touch_move), AppSymbols.Folder, "batch_move_folder", enabled, onMove)
                SelectionAction(stringResource(R.string.touch_add_tags), AppSymbols.Label, "batch_add_tags", enabled, onAddTags)
                SelectionAction(stringResource(R.string.touch_remove_tags), AppSymbols.Remove, "batch_remove_tags", enabled, onRemoveTags)
            }
        }
    }
}

@Composable
private fun RowScope.SelectionAction(
    label: String,
    icon: ImageVector,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ExpressiveTextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = AppSpacing.micro, vertical = AppSpacing.compact),
        modifier = Modifier.weight(1f).heightIn(min = AppSpacing.minimumTouchTarget).testTag(tag),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(AppSpacing.micro)) {
            Icon(icon, contentDescription = null)
            Text(label, textAlign = TextAlign.Center)
        }
    }
}
