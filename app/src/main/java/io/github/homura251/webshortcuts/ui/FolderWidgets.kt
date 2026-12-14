package io.github.homura251.webshortcuts.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.components.*
import io.github.homura251.webshortcuts.ui.theme.AppSpacing

internal sealed interface FolderPrompt {
    data class New(val parent: String?, val ids: Set<String> = emptySet()) : FolderPrompt
    data class Options(val folder: BookmarkFolder) : FolderPrompt
    data class Rename(val folder: BookmarkFolder) : FolderPrompt
    data class Dissolve(val folder: BookmarkFolder) : FolderPrompt
    data class MoveFolder(val folder: BookmarkFolder) : FolderPrompt
    data class MovePages(val ids: Set<String>) : FolderPrompt
}

@Composable
internal fun FolderCreateButton(enabled: Boolean, modifier: Modifier = Modifier, highlighted: Boolean = false, onCreate: () -> Unit) {
    ExpressiveTonalIconButton(onCreate, enabled = enabled, highlighted = highlighted, modifier = modifier.testTag("folder_create")) {
        Icon(painterResource(R.drawable.symbol_new_folder), stringResource(R.string.folder_new))
    }
}

@Composable
internal fun FolderBackButton(parent: String, onClick: () -> Unit) {
    ExpressiveIconButton(onClick, modifier = Modifier.testTag("folder_back")) {
        Icon(painterResource(R.drawable.symbol_back), stringResource(R.string.folder_parent, parent))
    }
}

@Composable
internal fun FolderTile(
    name: String,
    id: String?,
    count: Int,
    highlighted: Boolean,
    enabled: Boolean,
    open: () -> Unit,
    manage: (() -> Unit)? = null,
) {
    val label = stringResource(R.string.folder_manage, name)
    val action = if (manage != null && enabled)
        Modifier.semantics { onLongClick(label) { manage(); true } } else Modifier
    InteractiveTonalCard(
        onClick = open, enabled = enabled, selected = highlighted, compact = true,
        modifier = Modifier.fillMaxWidth().testTag(if (id == null) "folder_up" else "folder_$id").then(action),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact)) {
            Icon(painterResource(if (id == null) R.drawable.symbol_back else R.drawable.symbol_folder), null,
                tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (id != null) Text(stringResource(R.string.folder_direct_count, count),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (manage != null) ExpressiveIconButton(
                manage, enabled = enabled, modifier = Modifier.testTag("folder_options_$id"),
            ) {
                Icon(painterResource(R.drawable.symbol_more), contentDescription = label)
            }
        }
    }
}

@Composable
internal fun EmptyFolder() {
    TonalCard {
        Text(stringResource(R.string.folder_empty), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.folder_empty_hint), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CancelFolder(dismiss: () -> Unit) {
    ExpressiveTextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
}

@Composable
internal fun FolderDialogs(
    prompt: FolderPrompt,
    home: HomeUiState,
    actions: FolderActions,
    show: (FolderPrompt?) -> Unit,
) {
    val dismiss = { show(null) }
    when (prompt) {
        is FolderPrompt.New, is FolderPrompt.Rename -> {
            val editing = (prompt as? FolderPrompt.Rename)?.folder
            val creating = prompt as? FolderPrompt.New
            val ids = creating?.ids.orEmpty()
            val parent = creating?.parent ?: editing?.parentId
            val focus = remember { FocusRequester() }
            var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
            val duplicate = home.folders.any {
                it.id != editing?.id && it.parentId == parent && it.name.equals(name.trim(), ignoreCase = true)
            }
            val valid = name.isNotBlank() && !duplicate && !home.tagSaving
            val save = {
                if (valid) {
                    when {
                        editing != null -> actions.rename(editing.id, name)
                        ids.isNotEmpty() -> actions.createAndMove(name, parent, ids)
                        else -> actions.create(name, parent)
                    }
                    dismiss()
                }
            }
            ExpressiveAlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(if (editing == null) R.string.folder_new else R.string.folder_rename)) },
                text = {
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    ExpressiveTextField(name, { name = it.take(80) }, stringResource(R.string.folder_name),
                        modifier = Modifier.testTag("folder_name").focusRequester(focus), isError = duplicate,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { save() }),
                        supportingText = if (duplicate) stringResource(R.string.folder_name_taken) else null)
                },
                confirmButton = {
                    ExpressiveButton(
                        onClick = save, enabled = valid, modifier = Modifier.testTag("folder_save"),
                    ) { Text(stringResource(if (ids.isEmpty()) R.string.save else R.string.folder_create_move)) }
                },
                dismissButton = { CancelFolder(dismiss) },
            )
        }
        is FolderPrompt.Options -> ExpressiveAlertDialog(
            onDismissRequest = dismiss, title = { Text(prompt.folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            confirmButton = { CancelFolder(dismiss) },
            text = {
                ConnectedGroup {
                    ConnectedActionItem(0, 3, stringResource(R.string.folder_rename),
                        { show(FolderPrompt.Rename(prompt.folder)) }, Modifier.testTag("folder_rename"))
                    ConnectedActionItem(1, 3, stringResource(R.string.folder_move),
                        { show(FolderPrompt.MoveFolder(prompt.folder)) }, Modifier.testTag("folder_move"))
                    ConnectedActionItem(2, 3, stringResource(R.string.folder_remove),
                        { show(FolderPrompt.Dissolve(prompt.folder)) }, Modifier.testTag("folder_remove"))
                }
            },
        )
        is FolderPrompt.Dissolve -> ExpressiveAlertDialog(
            onDismissRequest = dismiss, title = { Text(stringResource(R.string.folder_remove)) },
            text = { Text(stringResource(R.string.folder_remove_explanation, prompt.folder.name)) },
            confirmButton = {
                ExpressiveTextButton({ actions.remove(prompt.folder.id); dismiss() },
                    modifier = Modifier.testTag("folder_confirm_remove")) { Text(stringResource(R.string.folder_remove)) }
            },
            dismissButton = { CancelFolder(dismiss) },
        )
        is FolderPrompt.MoveFolder -> FolderPicker(home.folders, setOf(prompt.folder.parentId),
            prompt.folder.id, dismiss) { actions.moveFolder(prompt.folder.id, it); dismiss() }
        is FolderPrompt.MovePages -> FolderPicker(home.folders,
            home.bookmarks.filter { it.id in prompt.ids }.map { it.folderId }.toSet(),
            null, dismiss, newFolder = { show(FolderPrompt.New(home.folderId, prompt.ids)) }) {
            actions.move(prompt.ids, it)
            dismiss()
        }
    }
}

@Composable
private fun FolderPicker(
    folders: List<BookmarkFolder>,
    current: Set<String?>,
    exclude: String?,
    dismiss: () -> Unit,
    newFolder: (() -> Unit)? = null,
    choose: (String?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val root = stringResource(R.string.folder_root)
    val choices = remember(folders, exclude, root) {
        val byId = folders.associateBy { it.id }
        val entries = folders.mapNotNull { folder ->
            val path = LibraryFolders.path(folder.id, byId)
            if (exclude != null && path.any { it.id == exclude }) null
            else folder.id to path.joinToString(" › ") { it.name }
        }
        listOf(null to root) + entries.sortedBy { it.second }
    }
    val visible = choices.filter { it.second.contains(query.trim(), ignoreCase = true) }
    ExpressiveAlertDialog(
        onDismissRequest = dismiss, title = { Text(stringResource(R.string.folder_move)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.compact)) {
                if (choices.size > 6) ExpressiveTextField(query, { query = it }, stringResource(R.string.folder_search))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = AppSpacing.editorMaxWidth * 0.6f)
                        .testTag("folder_destinations"),
                    verticalArrangement = Arrangement.spacedBy(AppSpacing.micro),
                ) {
                    itemsIndexed(visible) { index, (id, name) ->
                        val selected = current.size == 1 && id in current
                        ConnectedChoiceItem(index, visible.size, name, selected, { choose(id) },
                            modifier = Modifier.testTag("destination_${id ?: "root"}"), enabled = !selected)
                    }
                }
            }
        },
        confirmButton = {
            if (newFolder != null) ExpressiveTonalButton(newFolder, modifier = Modifier.testTag("destination_new")) {
                Text(stringResource(R.string.folder_create_move))
            } else CancelFolder(dismiss)
        },
        dismissButton = if (newFolder == null) null else ({ CancelFolder(dismiss) }),
    )
}

@Composable
internal fun EditorFolder(
    folders: List<BookmarkFolder>, id: String?, enabled: Boolean, change: (String?) -> Unit,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val name = if (id == null) stringResource(R.string.folder_root)
        else LibraryFolders.path(id, folders.associateBy { it.id }).joinToString(" › ") { it.name }
    ConnectedGroup {
        ConnectedActionItem(0, 1, name, { choosing = true }, Modifier.testTag("editor_folder"),
            supporting = stringResource(R.string.folder_location), enabled = enabled,
            trailingContent = { Icon(painterResource(R.drawable.symbol_folder), null) })
    }
    if (choosing) FolderPicker(folders, setOf(id), null, { choosing = false }) {
        change(it)
        choosing = false
    }
}
