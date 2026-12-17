package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.components.ConnectedActionItem
import io.github.homura251.webshortcuts.ui.components.ConnectedGroup
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton

internal data class ContextCommand(
    @param:StringRes val label: Int,
    val icon: ImageVector,
    val tag: String,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val run: () -> Unit,
)

/** One scrollable, large-target surface for directory, folder and shortcut actions. */
@Composable
internal fun AppContextMenu(title: String, actions: List<ContextCommand>, onDismiss: () -> Unit) {
    ExpressiveAlertDialog(
        modifier = Modifier.testTag("library_context_menu"),
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            ConnectedGroup(Modifier.verticalScroll(rememberScrollState())) {
                val regularCount = actions.count { !it.destructive }
                actions.forEachIndexed { index, action ->
                    val modifier = Modifier.heightIn(min = AppSpacing.minimumTouchTarget).testTag(action.tag)
                    if (action.destructive) {
                        ExpressiveTextButton(
                            modifier = modifier.fillMaxWidth(),
                            onClick = action.run,
                            enabled = action.enabled,
                            destructive = true,
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(action.icon, null)
                                Spacer(Modifier.width(AppSpacing.related))
                                Text(stringResource(action.label))
                            }
                        }
                    } else ConnectedActionItem(
                        index = index, count = regularCount, title = stringResource(action.label),
                        onClick = action.run, modifier = modifier, icon = action.icon, enabled = action.enabled,
                    )
                }
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {
            ExpressiveTextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
