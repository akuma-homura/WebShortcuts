package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.rules.AppComponentRules
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.theme.AppTheme

/** Use the same decision for nested scrolling and the bar. A compact title must stay reachable. */
@Composable
internal fun rememberLibraryScrollBehavior(selecting: Boolean, folderIndex: Boolean = true): TopAppBarScrollBehavior {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val compact = !folderIndex || selecting || density.fontScale >= AppComponentRules.wrapChoicesAtFontScale ||
        with(density) { window.height.toDp() < 680.dp } || WindowInsets.ime.getBottom(density) > 0
    return if (compact) TopAppBarDefaults.pinnedScrollBehavior()
    else TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
}

@Composable
internal fun AppLibraryTopBar(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    selectionCount: Int?,
    onCancelSelection: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
    enabled: Boolean = true,
    trail: (@Composable () -> Unit)? = null,
) {
    val surfaces = AppTheme.surfaces
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = surfaces.canvas,
        scrolledContainerColor = surfaces.scrolledBar,
    )
    val heading: @Composable () -> Unit = {
        Text(
            selectionCount?.let { stringResource(R.string.selected_bookmark_count, it) } ?: title,
            modifier = Modifier.testTag("library_title").semantics { heading() },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val navigation: @Composable () -> Unit = {
        val selecting = selectionCount != null
        if (selecting || onBack != null) {
            ExpressiveTonalIconButton(
                onClick = if (selecting) onCancelSelection else requireNotNull(onBack),
                enabled = enabled,
                modifier = Modifier.size(AppSpacing.minimumTouchTarget)
                    .testTag(if (selecting) "cancel_selection" else "folder_back"),
            ) {
                Icon(
                    if (selecting) AppSymbols.Close else AppSymbols.ArrowBack,
                    stringResource(if (selecting) R.string.cancel_selection else R.string.folder_back),
                )
            }
        }
    }
    Column {
        if (scrollBehavior.isPinned) {
            TopAppBar(
                title = heading,
                subtitle = {
                    if (selectionCount == null && subtitle != null &&
                        LocalDensity.current.fontScale < AppComponentRules.wrapChoicesAtFontScale) {
                        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = navigation,
                actions = actions,
                colors = colors,
                scrollBehavior = scrollBehavior,
            )
        } else {
            LargeFlexibleTopAppBar(
                title = heading,
                subtitle = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                navigationIcon = navigation,
                actions = actions,
                colors = colors,
                scrollBehavior = scrollBehavior,
            )
        }
        trail?.invoke()
    }
}

/** Scaffold measures this entire row, including the gesture/three-button inset, as its bottom bar. */
@Composable
internal fun AppLibraryBar(
    foldersSelected: Boolean,
    enabled: Boolean,
    onBookmarks: () -> Unit,
    onFolders: () -> Unit,
    onAdd: (() -> Unit)?,
    addFolder: Boolean = false,
) {
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = AppSpacing.related),
        contentAlignment = Alignment.Center,
    ) {
        // On a short viewport let the keyboard and search results share the available space.
        if (imeVisible && maxHeight < AppSpacing.minimumTouchTarget * 7) return@BoxWithConstraints

        val action = onAdd
        val actionSize = 56.dp
        val actionWidth = if (action == null) 0.dp else actionSize + AppSpacing.related
        val tabWidth = ((maxWidth - actionWidth - AppSpacing.content) / 2)
            .coerceIn(AppSpacing.minimumTouchTarget, 112.dp)
        val bookmarks = stringResource(R.string.touch_all_bookmarks)
        val folders = stringResource(R.string.touch_by_folder)
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelLargeEmphasized
        val labelWidth = with(density) {
            maxOf(measurer.measure(bookmarks, style).size.width, measurer.measure(folders, style).size.width).toDp()
        }
        // Prefer readable labels. At larger font scales drop the decorative icon before the text.
        val showText = tabWidth >= labelWidth + AppSpacing.content
        val showIcons = !showText || tabWidth >= labelWidth + AppSpacing.content + AppSpacing.compact + 24.dp
        Row(
            modifier = Modifier.padding(top = AppSpacing.micro, bottom = AppSpacing.related).testTag("library_bar"),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.related),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HorizontalFloatingToolbar(
                expanded = true,
                colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                    toolbarContainerColor = AppTheme.surfaces.elevated,
                ),
            ) {
                val progress by animateFloatAsState(
                    targetValue = if (foldersSelected) 1f else 0f,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "library_tab_position",
                )
                val indicator = MaterialTheme.colorScheme.tertiaryContainer
                Row(
                    Modifier.width(tabWidth * 2).selectableGroup().drawBehind {
                        val width = size.width / 2
                        val position = if (layoutDirection == LayoutDirection.Ltr) progress else 1f - progress
                        drawRoundRect(
                            color = indicator,
                            topLeft = Offset(width * position, 0f),
                            size = Size(width, size.height),
                            cornerRadius = CornerRadius(size.height / 2),
                        )
                    },
                ) {
                    LibraryTab(
                        bookmarks, AppSymbols.BookmarkBorder, "nav_bookmarks",
                        !foldersSelected, enabled, showText, showIcons,
                    ) {
                        focus.clearFocus()
                        onBookmarks()
                    }
                    LibraryTab(
                        folders, AppSymbols.Folder, "nav_folders",
                        foldersSelected, enabled, showText, showIcons,
                    ) {
                        focus.clearFocus()
                        onFolders()
                    }
                }
            }
            if (action != null) {
                val scheme = MaterialTheme.colorScheme
                val description = when {
                    addFolder -> R.string.folder_add
                    else -> R.string.add_site
                }
                FloatingActionButton(
                    onClick = {
                        if (enabled) {
                            focus.clearFocus()
                            action()
                        }
                    },
                    modifier = Modifier.size(actionSize)
                        .testTag(if (addFolder) "add_folder" else "add_bookmark")
                        .semantics { if (!enabled) disabled() },
                    containerColor = if (enabled) scheme.primaryFixed else scheme.surfaceContainerHighest,
                    contentColor = if (enabled) scheme.onPrimaryFixed else scheme.onSurfaceVariant,
                ) {
                    Icon(
                        if (addFolder) AppSymbols.CreateNewFolder else AppSymbols.Add,
                        contentDescription = stringResource(description),
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.LibraryTab(
    label: String,
    icon: ImageVector,
    tag: String,
    active: Boolean,
    enabled: Boolean,
    showText: Boolean,
    showIcons: Boolean,
    onSelect: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tint by animateColorAsState(
        targetValue = when {
            !enabled -> scheme.onSurface.copy(alpha = 0.38f)
            active -> scheme.onTertiaryContainer
            else -> scheme.onSurfaceVariant
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "library_tab_color",
    )
    Row(
        modifier = Modifier.weight(1f).heightIn(min = AppSpacing.minimumTouchTarget)
            .clip(CircleShape).testTag(tag)
            .selectable(selected = active, enabled = enabled, role = Role.Tab, onClick = onSelect),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showIcons) Icon(icon, contentDescription = if (showText) null else label, tint = tint)
        if (showText) Text(
            label,
            style = if (active) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge,
            color = tint,
            maxLines = 1,
        )
    }
}
