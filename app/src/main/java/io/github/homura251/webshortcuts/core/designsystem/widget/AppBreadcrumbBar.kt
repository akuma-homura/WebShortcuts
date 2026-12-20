package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.FolderRoute
import io.github.homura251.webshortcuts.ui.theme.AppTheme

/** A null route denotes the folder index. An explicit null ID denotes the virtual unfiled view. */
@Composable
internal fun AppBreadcrumbBar(
    folders: List<BookmarkFolder>,
    current: FolderRoute,
    enabled: Boolean,
    onRoot: () -> Unit,
    onOpenFolder: (FolderRoute) -> Unit,
) {
    val root = stringResource(R.string.folders_title)
    val unfiled = stringResource(R.string.folder_ungrouped)
    val path = remember(folders, current, root, unfiled) {
        buildList {
            add(root to null)
            if (current.id == null) add(unfiled to current)
            else LibraryFolders.ancestors(folders, current.id).forEach { add(it.name to FolderRoute(it.id)) }
        }
    }
    val state = rememberLazyListState()
    val motion = MaterialTheme.motionScheme
    LaunchedEffect(path, LocalDensity.current.fontScale) {
        state.animateScrollToItem(path.lastIndex)
        // A single 40-character name may exceed even the whole viewport at 200% text scale.
        val layout = state.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull { it.index == path.lastIndex } ?: return@LaunchedEffect
        val remaining = last.offset + last.size + layout.afterContentPadding - layout.viewportEndOffset
        if (remaining > 0) state.animateScrollBy(remaining.toFloat(), motion.defaultSpatialSpec())
    }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxWidth().background(AppTheme.surfaces.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .testTag("folder_breadcrumbs"),
        contentPadding = PaddingValues(horizontal = AppSpacing.related, vertical = AppSpacing.micro),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(path, key = { _, part -> part.second?.id?.let { "folder:$it" } ?: if (part.second == null) "root" else "unfiled" }) { index, (label, route) ->
            if (index > 0) Icon(AppSymbols.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            val active = index == path.lastIndex
            val colors = MaterialTheme.colorScheme
            val tag = when {
                route == null -> "breadcrumb_root"
                route.id == null -> "breadcrumb_unfiled"
                else -> "breadcrumb_folder_${route.id}"
            }
            Box(
                modifier = Modifier.sizeIn(minWidth = AppSpacing.minimumTouchTarget, minHeight = AppSpacing.minimumTouchTarget)
                    .clip(CircleShape).testTag(tag)
                    .then(if (active) Modifier.background(colors.tertiaryContainer).semantics { selected = true }
                        else Modifier.clickable(enabled = enabled, role = Role.Button) {
                            if (route == null) onRoot() else onOpenFolder(route)
                        })
                    .padding(horizontal = AppSpacing.related, vertical = AppSpacing.compact),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, softWrap = false,
                    style = if (active) MaterialTheme.typography.titleSmallEmphasized else MaterialTheme.typography.titleSmall,
                    color = when {
                        active -> colors.onTertiaryContainer
                        enabled -> colors.primary
                        else -> colors.onSurfaceVariant
                    },
                )
            }
        }
    }
}
