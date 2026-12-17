package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.ui.components.ExpressiveIconButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.theme.AppTheme

/** Owns page surfaces and insets so feature code only supplies content and actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppLibraryScaffold(
    scrollBehavior: TopAppBarScrollBehavior,
    snackbarHostState: SnackbarHostState,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("home_screen")
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = AppTheme.surfaces.canvas,
        topBar = topBar,
        bottomBar = bottomBar,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        content = content,
    )
}

/** Actions shared by the collection, folder index and folder contents. */
@Composable
fun AppLibraryActions(
    selecting: Boolean,
    selectAllEnabled: Boolean,
    refreshing: Boolean,
    canRefresh: Boolean,
    canImportLocal: Boolean,
    canOpenAppearance: Boolean,
    canTransfer: Boolean,
    canManage: Boolean,
    onSelectAll: () -> Unit,
    onImportLocal: () -> Unit,
    onOpenAppearance: () -> Unit,
    onRefreshAll: () -> Unit,
    onOpenTransfer: () -> Unit,
    onManage: () -> Unit,
    onAbout: () -> Unit,
    onManageTags: () -> Unit = {},
    folderView: Boolean = false,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    if (selecting) {
        ExpressiveTextButton(
            onClick = onSelectAll,
            enabled = selectAllEnabled,
            modifier = Modifier.testTag("select_all_bookmarks"),
        ) { Text(stringResource(R.string.select_all)) }
        return
    }
    ExpressiveIconButton(
        onClick = onImportLocal,
        enabled = canImportLocal,
        modifier = Modifier.testTag("import_local_page"),
    ) { Icon(AppSymbols.Description, stringResource(R.string.import_local_page)) }
    ExpressiveIconButton(
        onClick = onOpenAppearance,
        enabled = canOpenAppearance,
        modifier = Modifier.testTag("open_appearance"),
    ) { Icon(AppSymbols.Palette, stringResource(R.string.appearance_title)) }
    Box {
        ExpressiveIconButton(onClick = { menuExpanded = true }) {
            Icon(AppSymbols.MoreVert, stringResource(R.string.more_options))
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            shape = MaterialTheme.shapes.large,
            containerColor = AppTheme.surfaces.elevated,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(if (refreshing) R.string.refreshing_all else R.string.refresh_all)) },
                leadingIcon = { Icon(AppSymbols.Refresh, null) },
                enabled = canRefresh,
                onClick = { menuExpanded = false; onRefreshAll() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.transfer_title)) },
                leadingIcon = { Icon(AppSymbols.ImportExport, null) },
                enabled = canTransfer,
                onClick = { menuExpanded = false; onOpenTransfer() },
                modifier = Modifier.testTag("open_transfer"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (folderView) R.string.directory_menu else R.string.directory_root)) },
                leadingIcon = { Icon(AppSymbols.Folder, null) },
                enabled = canManage,
                onClick = { menuExpanded = false; onManage() },
                modifier = Modifier.testTag("open_directory_menu"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.manage_tags)) },
                leadingIcon = { Icon(AppSymbols.Label, null) },
                enabled = canManage,
                onClick = { menuExpanded = false; onManageTags() },
                modifier = Modifier.testTag("manage_tags"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.about_menu)) },
                leadingIcon = { Icon(AppSymbols.Info, null) },
                onClick = { menuExpanded = false; onAbout() },
            )
        }
    }
}
