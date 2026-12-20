package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton

@Composable
internal fun AppConfirmRemovalDialog(
    title: String,
    message: String,
    confirmLabel: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ExpressiveAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(AppSymbols.DeleteOutline, contentDescription = null) },
        title = { Text(title) },
        text = { Text(message, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            ExpressiveTextButton(onClick = onConfirm, enabled = !busy, destructive = true,
                modifier = Modifier.testTag("confirm_library_removal")) { Text(confirmLabel) }
        },
        dismissButton = {
            ExpressiveTextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.cancel)) }
        },
    )
}
