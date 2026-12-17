package io.github.homura251.webshortcuts.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.widget.AppContextMenu
import io.github.homura251.webshortcuts.core.designsystem.widget.AppSymbols
import io.github.homura251.webshortcuts.core.designsystem.widget.ContextCommand
import io.github.homura251.webshortcuts.data.BookmarkRow
import io.github.homura251.webshortcuts.data.IconSourceMode

@Composable
internal fun BookmarkContextMenu(
    row: BookmarkRow,
    state: HomeUiState,
    shortcuts: ShortcutActions,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onEditTags: () -> Unit,
    onSelect: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onPin: () -> Unit,
    onUpdateShortcut: () -> Unit,
    onRefresh: () -> Unit,
) {
    val item = row.bookmark
    val context = LocalContext.current
    val unambiguous = row.entry != null || state.library.unambiguousEntries(setOf(item.id)) != null
    val commands = buildList {
        fun action(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String,
                   enabled: Boolean = true, destructive: Boolean = false, run: () -> Unit) {
            add(ContextCommand(label, icon, "${tag}_${row.id}", enabled && state.canNavigate, destructive) {
                onDismiss()
                run()
            })
        }
        action(R.string.directory_open, AppSymbols.OpenInNew, "shortcut_open", run = onOpen)
        action(R.string.shortcut_select, AppSymbols.CheckBox, "select_bookmark", run = onSelect)
        action(R.string.edit_bookmark, AppSymbols.Edit, "shortcut_edit", run = onEdit)
        if (!item.isLocal) action(R.string.shortcut_copy_address, AppSymbols.Link, "copy_url") {
            val copied = runCatching {
                val clipboard = checkNotNull(context.getSystemService(ClipboardManager::class.java))
                clipboard.setPrimaryClip(ClipData.newPlainText(item.title, item.url))
            }.isSuccess
            if (!copied || Build.VERSION.SDK_INT < 33) Toast.makeText(context,
                if (copied) R.string.shortcut_clip_done else R.string.shortcut_clip_failed, Toast.LENGTH_SHORT).show()
        }
        action(R.string.shortcut_copy, AppSymbols.ContentCopy, "copy_shortcut") { shortcuts.stage(setOf(row.id), false) }
        if (unambiguous) action(R.string.shortcut_cut, AppSymbols.ContentCut, "cut_shortcut") {
            shortcuts.stage(setOf(row.id), true)
        }
        action(if (unambiguous) R.string.shortcut_move else R.string.shortcut_add_to,
            AppSymbols.FolderOpen, "move_shortcut", run = onMove)
        action(R.string.bookmark_tags, AppSymbols.Label, "shortcut_tags", run = onEditTags)
        action(R.string.shortcut_duplicate, AppSymbols.BookmarkBorder, "duplicate_bookmark") { shortcuts.duplicate(item.id) }
        action(R.string.pin_shortcut, AppSymbols.PushPin, "shortcut_pin", run = onPin)
        if (!item.isLocal && item.selectedIconSource == IconSourceMode.AUTO) {
            action(R.string.refresh_icon, AppSymbols.Refresh, "shortcut_refresh",
                enabled = item.id !in state.refreshingIds, run = onRefresh)
        }
        action(R.string.update_shortcut, AppSymbols.Sync, "shortcut_update", run = onUpdateShortcut)
        if (row.entry != null) action(R.string.shortcut_remove, AppSymbols.Remove, "remove_shortcut") {
            shortcuts.remove(setOf(row.id))
        }
        action(R.string.delete_bookmark, AppSymbols.DeleteOutline, "delete_bookmark", destructive = true, run = onDelete)
    }
    AppContextMenu(item.title, commands, onDismiss)
}
