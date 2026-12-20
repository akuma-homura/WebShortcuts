package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.rules.AppComponentRules
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.theme.AppTheme

@Composable
internal fun AppLibraryBottomBar(
    selecting: Boolean,
    navigation: @Composable () -> Unit,
    selection: @Composable () -> Unit,
) {
    Crossfade(selecting, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(), label = "library_actions") {
        if (it) selection() else navigation()
    }
}

/** Keep the common actions visible. Permanent deletion of a placed bookmark is in overflow. */
@Composable
internal fun AppSelectionBar(
    enabled: Boolean,
    folderCount: Int,
    entryCount: Int,
    selectionCount: Int,
    onMove: () -> Unit,
    onAdd: () -> Unit,
    onEdit: () -> Unit,
    onAddTags: () -> Unit,
    onRemoveTags: () -> Unit,
    onRemove: () -> Unit,
    onDelete: () -> Unit,
) {
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = AppSpacing.related, vertical = AppSpacing.compact)
            .testTag("selection_bar"),
        contentAlignment = Alignment.Center,
    ) {
        val showText = LocalDensity.current.fontScale < AppComponentRules.wrapChoicesAtFontScale &&
            maxWidth >= AppSpacing.minimumTouchTarget * 6
        HorizontalFloatingToolbar(
            expanded = true,
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = AppTheme.surfaces.elevated),
        ) {
            Row(Modifier.fillMaxWidth()) {
                if (selectionCount == 0) {
                    Text(stringResource(R.string.library_select_hint), style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = AppSpacing.content))
                    return@Row
                }
                if (folderCount > 0 || entryCount > 0) {
                    Action(R.string.touch_move, AppSymbols.Folder, "batch_move_folder", enabled, showText, onMove)
                }
                if (folderCount > 0) {
                    if (selectionCount == 1) {
                        Action(R.string.library_rename, AppSymbols.Edit, "batch_rename", enabled, showText, onEdit)
                    }
                    Action(if (entryCount == 0) R.string.delete else R.string.library_remove,
                        AppSymbols.DeleteOutline, "batch_delete_folders", enabled, showText, onRemove)
                } else {
                    Action(R.string.library_add, AppSymbols.CreateNewFolder, "batch_add_folder", enabled, showText, onAdd)
                    if (entryCount > 0) {
                        Action(R.string.library_unlink, AppSymbols.Remove, "batch_unlink", enabled, showText, onRemove)
                    } else {
                        Action(R.string.touch_add_tags, AppSymbols.Label, "batch_add_tags", enabled, showText, onAddTags)
                        Action(R.string.touch_remove_tags, AppSymbols.Remove, "batch_remove_tags", enabled, showText, onRemoveTags)
                    }
                    var expanded by remember(selectionCount, entryCount) { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        Row { Action(R.string.library_more, AppSymbols.MoreVert, "selection_more", enabled, showText) { expanded = true } }
                        DropdownMenu(
                            expanded = expanded && enabled,
                            onDismissRequest = { expanded = false },
                            shape = MaterialTheme.shapes.large,
                            containerColor = AppTheme.surfaces.elevated,
                        ) {
                            if (selectionCount == 1) DropdownMenuItem(
                                text = { Text(stringResource(R.string.edit_bookmark)) },
                                leadingIcon = { Icon(AppSymbols.Edit, null) },
                                onClick = { expanded = false; onEdit() }, modifier = Modifier.testTag("batch_edit"),
                            )
                            if (entryCount > 0) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.add_tags)) },
                                    leadingIcon = { Icon(AppSymbols.Label, null) },
                                    onClick = { expanded = false; onAddTags() }, modifier = Modifier.testTag("batch_add_tags"),
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.remove_tags)) },
                                    leadingIcon = { Icon(AppSymbols.Remove, null) },
                                    onClick = { expanded = false; onRemoveTags() }, modifier = Modifier.testTag("batch_remove_tags"),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.delete_bookmark), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(AppSymbols.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { expanded = false; onDelete() }, modifier = Modifier.testTag("batch_delete_permanently"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Action(
    label: Int, icon: ImageVector, tag: String, enabled: Boolean, showText: Boolean, onClick: () -> Unit,
) {
    val title = stringResource(if (showText) label else when (label) {
        R.string.library_add -> R.string.library_add_to_folder
        R.string.library_unlink -> R.string.unlink_entry
        R.string.touch_add_tags -> R.string.add_tags
        R.string.touch_remove_tags -> R.string.remove_tags
        else -> label
    })
    ExpressiveTextButton(
        onClick = onClick, enabled = enabled,
        contentPadding = PaddingValues(horizontal = AppSpacing.micro, vertical = AppSpacing.micro),
        modifier = Modifier.weight(1f).testTag(tag),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(AppSpacing.micro)) {
            Icon(icon, contentDescription = if (showText) null else title)
            if (showText) Text(title, style = MaterialTheme.typography.labelMedium)
        }
    }
}
