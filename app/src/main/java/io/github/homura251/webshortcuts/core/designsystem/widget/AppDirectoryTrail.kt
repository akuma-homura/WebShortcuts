package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.rules.AppComponentRules
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.ui.components.ConnectedActionItem
import io.github.homura251.webshortcuts.ui.components.ExpressiveModalSheet
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.components.SheetHeader

/** Reserve root and menu touch targets before fitting the path, including at 200% font scale. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppDirectoryTrail(
    trail: List<BookmarkFolder>,
    enabled: Boolean,
    onRoot: () -> Unit,
    onMenu: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val ancestors = remember(trail) { trail.dropLast(1) }
    var expanded by remember(trail) { mutableStateOf(false) }
    val current = trail.lastOrNull()?.name ?: stringResource(R.string.folder_ungrouped)
    val expandLabel = stringResource(R.string.directory_expand_path)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = AppSpacing.compact).testTag("directory_trail")) {
        val compact = maxWidth < AppSpacing.minimumTouchTarget * 6 ||
            LocalDensity.current.fontScale >= AppComponentRules.wrapChoicesAtFontScale
        val parent = ancestors.lastOrNull()?.takeUnless { compact && ancestors.size > 1 }
        val collapsed = ancestors.size > (if (parent == null) 0 else 1)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ExpressiveTonalIconButton(onRoot, enabled = enabled,
                modifier = Modifier.size(AppSpacing.minimumTouchTarget).testTag("breadcrumb_root")) {
                Icon(AppSymbols.FolderOpen, stringResource(R.string.directory_root_action))
            }
            if (collapsed) {
                ExpressiveTextButton(
                    { expanded = true }, enabled = enabled, contentPadding = PaddingValues(AppSpacing.micro),
                    modifier = Modifier.size(AppSpacing.minimumTouchTarget).testTag("breadcrumb_more")
                        .semantics { contentDescription = expandLabel },
                ) { Text("…") }
            }
            if (parent != null) {
                if (!collapsed) Separator()
                ExpressiveTextButton(
                    { onOpen(parent.id) }, enabled = enabled, contentPadding = PaddingValues(AppSpacing.micro),
                    modifier = Modifier.weight(1f).testTag("breadcrumb_${parent.id}"),
                ) { Text(parent.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Separator()
            Text(
                current, modifier = Modifier.weight(1f).testTag("breadcrumb_current").padding(start = AppSpacing.compact),
                style = MaterialTheme.typography.labelLargeEmphasized, color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            ExpressiveTonalIconButton(onMenu, enabled = enabled,
                modifier = Modifier.size(AppSpacing.minimumTouchTarget).testTag("directory_menu")) {
                Icon(AppSymbols.MoreVert, stringResource(R.string.directory_menu))
            }
        }
    }
    if (expanded) {
        ExpressiveModalSheet(onDismissRequest = { expanded = false }) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().testTag("breadcrumb_path"),
                contentPadding = PaddingValues(horizontal = AppSpacing.page, vertical = AppSpacing.compact),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                item {
                    SheetHeader(stringResource(R.string.directory_path), { expanded = false }, icon = AppSymbols.Folder)
                }
                item {
                    ConnectedActionItem(0, ancestors.size + 1, stringResource(R.string.directory_root),
                        { expanded = false; onRoot() }, icon = AppSymbols.FolderOpen, enabled = enabled,
                        modifier = Modifier.testTag("breadcrumb_path_root"))
                }
                itemsIndexed(ancestors, key = { _, it -> it.id }) { index, folder ->
                    ConnectedActionItem(index + 1, ancestors.size + 1, folder.name,
                        { expanded = false; onOpen(folder.id) }, icon = AppSymbols.Folder,
                        enabled = enabled, modifier = Modifier.testTag("breadcrumb_path_${folder.id}"))
                }
                item {
                    Text(current, modifier = Modifier.padding(AppSpacing.content),
                        style = MaterialTheme.typography.titleSmallEmphasized, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun Separator() {
    Icon(AppSymbols.KeyboardArrowRight, null, modifier = Modifier.size(AppSpacing.content),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}
