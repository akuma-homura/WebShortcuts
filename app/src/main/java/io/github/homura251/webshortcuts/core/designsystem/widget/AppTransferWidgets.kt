package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.homura251.webshortcuts.ui.components.ExpressiveButton
import io.github.homura251.webshortcuts.ui.theme.AppSpacing

internal enum class AppTransferTextRole { BODY, DETAIL, COUNT }

/** Transfer screens choose semantic text roles; typography and colors stay in the design system. */
@Composable
internal fun AppTransferText(text: String, role: AppTransferTextRole, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = when (role) {
            AppTransferTextRole.BODY -> MaterialTheme.typography.bodyMedium
            AppTransferTextRole.DETAIL -> MaterialTheme.typography.bodySmall
            AppTransferTextRole.COUNT -> MaterialTheme.typography.titleSmall
        },
        color = if (role == AppTransferTextRole.DETAIL) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
internal fun AppImportButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ExpressiveButton(onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = AppSpacing.minimumTouchTarget)) {
        Icon(AppSymbols.FileDownload, null,
            Modifier.padding(end = AppSpacing.compact).size(ButtonDefaults.IconSize))
        Text(title)
    }
}
