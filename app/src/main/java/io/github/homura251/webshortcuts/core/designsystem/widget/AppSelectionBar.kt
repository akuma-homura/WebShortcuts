package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.theme.AppTheme

/** Keep the organization actions within thumb reach, even at the end of a long list. */
@Composable
internal fun AppSelectionBar(
    enabled: Boolean,
    onMove: () -> Unit,
    onAddTags: () -> Unit,
    onRemoveTags: () -> Unit,
    onMore: (() -> Unit)? = null,
    copyInsteadOfMove: Boolean = false,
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
                SelectionAction(stringResource(if (copyInsteadOfMove) R.string.shortcut_add_to else R.string.touch_move),
                    AppSymbols.Folder, "batch_move_folder", enabled, onMove)
                SelectionAction(stringResource(R.string.touch_add_tags), AppSymbols.Label, "batch_add_tags", enabled, onAddTags)
                SelectionAction(stringResource(R.string.touch_remove_tags), AppSymbols.Remove, "batch_remove_tags", enabled, onRemoveTags)
                if (onMore != null) SelectionAction(stringResource(R.string.shortcut_more), AppSymbols.MoreVert,
                    "batch_more", enabled, onMore)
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
        BoxWithConstraints {
            val compact = LocalDensity.current.fontScale > 1.3f || maxWidth < AppSpacing.minimumTouchTarget ||
                label.length > 4
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(AppSpacing.micro)) {
                Icon(icon, contentDescription = label.takeIf { compact })
                if (!compact) Text(label, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Replaces the bottom bar while the user browses destinations; the directory trail stays interactive. */
@Composable
internal fun AppPasteBar(
    count: Int, cut: Boolean, choosing: Boolean, unfiled: Boolean,
    enabled: Boolean, canPaste: Boolean, onCancel: () -> Unit, onPaste: () -> Unit,
) {
    val summary = stringResource(if (cut) R.string.shortcut_count_cut else R.string.shortcut_count_copy, count)
    val action = stringResource(when {
        choosing -> R.string.shortcut_pick_target
        unfiled -> R.string.shortcut_paste_unfiled
        else -> R.string.shortcut_paste_here
    })
    Row(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = AppSpacing.related, vertical = AppSpacing.compact)
            .testTag("clipboard_bar"),
        horizontalArrangement = Arrangement.Center,
    ) {
        HorizontalFloatingToolbar(
            expanded = true,
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = AppTheme.surfaces.elevated),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val compact = maxWidth < AppSpacing.minimumTouchTarget * 6 || LocalDensity.current.fontScale > 1.25f
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(summary, modifier = Modifier.weight(1f).padding(start = AppSpacing.compact),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    ExpressiveTextButton(onClick = onCancel, enabled = enabled,
                        modifier = Modifier.widthIn(min = AppSpacing.minimumTouchTarget).testTag("clipboard_cancel")) {
                        if (compact) Icon(AppSymbols.Close, stringResource(R.string.cancel))
                        else Text(stringResource(R.string.cancel))
                    }
                    ExpressiveTextButton(onClick = onPaste, enabled = enabled && (canPaste || choosing),
                        modifier = Modifier.widthIn(min = AppSpacing.minimumTouchTarget).testTag("clipboard_paste")) {
                        if (compact) Icon(if (choosing) AppSymbols.FolderOpen else AppSymbols.ContentPaste, action)
                        else Text(action)
                    }
                }
            }
        }
    }
}
