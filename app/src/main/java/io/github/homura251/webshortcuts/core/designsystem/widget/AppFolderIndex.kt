package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.rules.appSegmentShapes
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.LibraryFolders
import io.github.homura251.webshortcuts.ui.TagSearchInput
import io.github.homura251.webshortcuts.ui.OrderTarget
import io.github.homura251.webshortcuts.ui.ReorderUiState
import io.github.homura251.webshortcuts.ui.SortActions
import kotlinx.coroutines.isActive
import io.github.homura251.webshortcuts.ui.components.ExpressiveAlertDialog
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTextField
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalButton
import io.github.homura251.webshortcuts.ui.components.ExpressiveTonalIconButton
import io.github.homura251.webshortcuts.ui.components.TonalCard
import io.github.homura251.webshortcuts.ui.components.connectedListItemColors

/** Search and actions scroll with the directory, leaving room for the results even with an IME. */
@Composable
internal fun AppFolderIndex(
    folders: List<BookmarkFolder>,
    counts: Map<String, Int>,
    ungroupedCount: Int,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (String) -> Unit,
    onUngrouped: () -> Unit,
    enabled: Boolean,
    onManage: () -> Unit,
    onSort: () -> Unit,
    onCreate: () -> Unit,
    inlineOrder: ReorderUiState? = null,
    sortActions: SortActions = SortActions(),
    onMoveFolder: (String, String?) -> Unit = { _, _ -> },
    error: String? = null,
    listState: LazyListState = rememberLazyListState(),
) {
    val search = query.trim()
    val paths = remember(folders) { LibraryFolders.displayPaths(folders) }
    val children = remember(folders) { folders.groupingBy { it.parentId }.eachCount() }
    val matching = remember(folders, search) {
        if (search.isEmpty()) folders.filter { it.parentId == null }
        else LibraryFolders.matchingIds(folders, search).let { ids -> folders.filter { it.id in ids } }
    }
    val ungrouped = stringResource(R.string.folder_ungrouped)
    val showUngrouped = ungrouped.contains(search, ignoreCase = true)
    val resultCount = matching.size + if (showUngrouped) 1 else 0
    val folderById = remember(folders) { folders.associateBy { it.id } }
    val displayed = remember(matching, inlineOrder?.orderedIds) {
        if (inlineOrder?.target != OrderTarget.FOLDERS || !inlineOrder.inline) matching
        else inlineOrder.orderedIds.mapNotNull(folderById::get)
    }
    var draggedId by remember { mutableStateOf<String?>(null) }
    var dragCenter by remember { mutableFloatStateOf(0f) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var moved by remember { mutableStateOf(false) }
    var hoverTargetId by remember { mutableStateOf<String?>(null) }
    var rootDrop by remember { mutableStateOf(false) }
    var lastOrderTarget by remember { mutableStateOf<String?>(null) }
    var listCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var rootTargetBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val currentIds by rememberUpdatedState(displayed.map { it.id })
    val currentEnabled by rememberUpdatedState(enabled)
    val currentBegin by rememberUpdatedState(sortActions.beginFolderDrag)
    val currentMove by rememberUpdatedState(sortActions.move)
    val currentSave by rememberUpdatedState(sortActions.save)
    val currentCancel by rememberUpdatedState(sortActions.cancel)
    val currentMoveFolder by rememberUpdatedState(onMoveFolder)
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    val maxScroll = with(LocalDensity.current) { 22.dp.toPx() }
    val haptic = LocalHapticFeedback.current

    fun updateDropPreview() {
        val source = draggedId ?: return
        val layout = listState.layoutInfo
        val rootPoint = listCoordinates?.takeIf { it.isAttached }?.localToRoot(
            Offset(dragX, dragCenter - layout.viewportStartOffset)
        )
        val toRoot = rootPoint != null && rootTargetBounds?.contains(rootPoint) == true
        rootDrop = toRoot
        if (toRoot) {
            hoverTargetId = null
            lastOrderTarget = null
            return
        }
        val target = layout.visibleItemsInfo.firstOrNull { item ->
            val key = item.key as? String
            key?.startsWith("folder:id:") == true &&
                dragCenter >= item.offset && dragCenter < item.offset + item.size
        }
        val targetId = (target?.key as? String)?.removePrefix("folder:id:")
        if (target == null || targetId == null || targetId == source) {
            hoverTargetId = null
            lastOrderTarget = null
            return
        }
        val fraction = ((dragCenter - target.offset) / target.size.toFloat()).coerceIn(0f, 1f)
        if (fraction in 0.24f..0.76f) {
            hoverTargetId = targetId
            lastOrderTarget = null
            return
        }
        hoverTargetId = null
        val before = fraction < 0.24f
        val order = currentIds
        val from = order.indexOf(source)
        val targetIndex = order.indexOf(targetId)
        if (from < 0 || targetIndex < 0) return
        val key = targetId + if (before) ":before" else ":after"
        if (lastOrderTarget == key) return
        lastOrderTarget = key
        val insertion = (targetIndex - (if (from < targetIndex) 1 else 0) + (if (before) 0 else 1))
            .coerceIn(0, order.lastIndex)
        if (insertion != from) {
            moved = true
            currentMove(source, insertion)
        }
    }

    LaunchedEffect(draggedId) {
        if (draggedId == null) return@LaunchedEffect
        while (isActive && draggedId != null) {
            withFrameNanos { }
            val layout = listState.layoutInfo
            val distance = when {
                dragCenter < layout.viewportStartOffset + edge ->
                    ((dragCenter - layout.viewportStartOffset - edge) / edge * maxScroll).coerceAtLeast(-maxScroll)
                dragCenter > layout.viewportEndOffset - edge ->
                    ((dragCenter - layout.viewportEndOffset + edge) / edge * maxScroll).coerceAtMost(maxScroll)
                else -> 0f
            }
            if (distance != 0f) {
                val consumed = listState.scrollBy(distance)
                dragCenter += consumed
                updateDropPreview()
            }
        }
    }

    val folderGestures = Modifier
        .onGloballyPositioned { listCoordinates = it }
        .pointerInput(listState) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!currentEnabled) return@awaitEachGesture
                val contentY = down.position.y + listState.layoutInfo.viewportStartOffset
                val item = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                    contentY >= it.offset && contentY < it.offset + it.size &&
                        (it.key as? String)?.startsWith("folder:id:") == true
                } ?: return@awaitEachGesture
                val source = (item.key as String).removePrefix("folder:id:")
                val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                if (!currentEnabled || !currentBegin(currentIds.toList())) return@awaitEachGesture
                longPress.consume()
                draggedId = source
                dragCenter = longPress.position.y + listState.layoutInfo.viewportStartOffset
                dragX = longPress.position.x
                moved = false
                hoverTargetId = null
                rootDrop = false
                lastOrderTarget = null
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val start = longPress.position
                var released = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == longPress.id } ?: break
                        val cancelled = change.isConsumed
                        change.consume()
                        if (cancelled) break
                        if (event.changes.count { it.pressed } > 1) break
                        if (!change.pressed) { released = true; break }
                        val delta = change.position - change.previousPosition
                        dragCenter += delta.y
                        dragX = change.position.x
                        if ((change.position - start).getDistance() >= viewConfiguration.touchSlop) moved = true
                        updateDropPreview()
                    }
                } finally {
                    val target = hoverTargetId
                    val toRoot = rootDrop
                    val shouldSaveOrder = moved && target == null && !toRoot
                    draggedId = null
                    hoverTargetId = null
                    rootDrop = false
                    if (released && moved) {
                        when {
                            toRoot -> { currentCancel(); currentMoveFolder(source, null) }
                            target != null -> { currentCancel(); currentMoveFolder(source, target) }
                            shouldSaveOrder -> currentSave()
                            else -> currentCancel()
                        }
                    } else currentCancel()
                }
            }
        }

    LazyColumn(
        state = listState,
        userScrollEnabled = draggedId == null && inlineOrder == null,
        modifier = Modifier.widthIn(max = AppSpacing.contentMaxWidth).fillMaxSize()
            .testTag("folder_index").then(folderGestures),
        contentPadding = PaddingValues(
            start = AppSpacing.page, end = AppSpacing.page, top = AppSpacing.micro, bottom = AppSpacing.section,
        ),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        item(key = "folder:query") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TagSearchInput(
                    value = query,
                    onChange = onQueryChange,
                    busy = !enabled,
                    label = stringResource(R.string.folder_search),
                    modifier = Modifier.weight(1f).testTag("folder_query"),
                )
                if (query.isNotEmpty()) {
                    ExpressiveTonalIconButton(
                        onClick = { onQueryChange("") },
                        enabled = enabled,
                        modifier = Modifier.testTag("folder_clear_query"),
                    ) { Icon(AppSymbols.Close, stringResource(R.string.clear_search)) }
                }
            }
        }
        item(key = "folder:actions") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = AppSpacing.compact),
                horizontalArrangement = Arrangement.spacedBy(AppSpacing.compact),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (search.isEmpty()) stringResource(R.string.folder_count, matching.size)
                    else stringResource(R.string.folder_result_count, resultCount),
                    modifier = Modifier.weight(1f).testTag("folder_count")
                        .onGloballyPositioned { rootTargetBounds = it.boundsInRoot() }
                        .then(if (rootDrop) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium) else Modifier),
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ExpressiveTonalIconButton(
                    onClick = onSort, enabled = enabled, modifier = Modifier.testTag("folder_sort"),
                ) { Icon(AppSymbols.Sort, stringResource(R.string.folder_sort)) }
                ExpressiveTonalButton(
                    onClick = onManage, enabled = enabled, modifier = Modifier.testTag("folder_manage"),
                    contentPadding = PaddingValues(horizontal = AppSpacing.related),
                ) { Text(stringResource(R.string.folder_manage_short)) }
            }
        }
        if (error != null) {
            item(key = "folder:drag-error") {
                Text(error, modifier = Modifier.testTag("folder_move_error"),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (showUngrouped) {
            item(key = "folder:ungrouped") {
                AppFolderEntry(
                    title = ungrouped,
                    count = ungroupedCount,
                    index = 0,
                    size = 1,
                    enabled = enabled,
                    onOpen = onUngrouped,
                    ungrouped = true,
                    modifier = Modifier.padding(bottom = AppSpacing.related).testTag("folder_ungrouped"),
                )
            }
        }
        itemsIndexed(displayed, key = { _, folder -> "folder:id:${folder.id}" }) { index, folder ->
            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "folder:id:${folder.id}" }
            val isDragged = draggedId == folder.id
            val highlighted = hoverTargetId == folder.id
            val rowModifier = Modifier
                .then(if (highlighted) Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium) else Modifier)
                .then(if (isDragged && item != null) Modifier.zIndex(1f).graphicsLayer {
                    translationY = dragCenter - item.offset - item.size / 2f
                    scaleX = 1.02f
                    scaleY = 1.02f
                } else Modifier)
                .testTag("folder_open_${folder.id}")
            AppFolderEntry(
                title = if (search.isBlank()) folder.name else paths[folder.id].orEmpty(),
                count = counts[folder.id] ?: 0,
                childCount = children[folder.id] ?: 0,
                index = index,
                size = displayed.size,
                enabled = enabled && inlineOrder == null,
                onOpen = { onOpen(folder.id) },
                modifier = rowModifier,
            )
        }
        if (search.isEmpty() && folders.isEmpty()) {
            item {
                TonalCard(Modifier.fillMaxWidth().testTag("empty_folder_index")) {
                    Text(stringResource(R.string.folder_index_empty), style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(stringResource(R.string.folder_index_empty_hint), style = MaterialTheme.typography.bodyMedium)
                    ExpressiveTonalButton(
                        onClick = onCreate, enabled = enabled, modifier = Modifier.testTag("folder_empty_create"),
                    ) { Text(stringResource(R.string.folder_add)) }
                }
            }
        } else if (resultCount == 0) {
            item {
                Text(
                    stringResource(R.string.folder_no_match),
                    modifier = Modifier.padding(vertical = AppSpacing.related).testTag("folder_no_match"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else if (search.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.folder_manage_hint),
                    modifier = Modifier.padding(top = AppSpacing.related),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun AppFolderEntry(
    title: String,
    count: Int,
    index: Int,
    size: Int,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    ungrouped: Boolean = false,
    childCount: Int = 0,
) {
    SegmentedListItem(
        modifier = modifier.fillMaxWidth(),
        onClick = onOpen,
        enabled = enabled,
        colors = connectedListItemColors(),
        shapes = appSegmentShapes(index, size),
        leadingContent = {
            Icon(
                if (ungrouped) AppSymbols.FolderOpen else AppSymbols.Folder,
                contentDescription = null,
                modifier = Modifier.size(AppSpacing.minimumTouchTarget),
                tint = if (ungrouped) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            )
        },
        supportingContent = {
            Text(
                if (childCount > 0) stringResource(R.string.folder_contents_count, count, childCount)
                else stringResource(if (ungrouped) R.string.folder_ungrouped_count else R.string.tag_bookmark_count, count),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        trailingContent = { Icon(AppSymbols.KeyboardArrowRight, null) },
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMediumEmphasized,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AppCreateFolderDialog(
    name: String,
    onNameChange: (String) -> Unit,
    error: String?,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    confirmLabel: String? = null,
) {
    val invalid = name.isNotBlank() && runCatching { LibraryFolders.name(name) }.isFailure
    val canConfirm = !busy && name.isNotBlank() && !invalid
    val message = if (invalid) stringResource(R.string.folder_invalid_name) else error
    ExpressiveAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title ?: stringResource(R.string.folder_add)) },
        text = {
            // The dialog has its own focus owner. Request once, without stealing focus on edits.
            val nameFocus = remember { FocusRequester() }
            val focusManager = LocalFocusManager.current
            LaunchedEffect(nameFocus) { if (!busy) nameFocus.requestFocus() }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.compact),
            ) {
                ExpressiveTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = stringResource(R.string.folder_name),
                    modifier = Modifier.focusRequester(nameFocus).testTag("folder_create_name"),
                    isError = message != null,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (canConfirm) {
                            focusManager.clearFocus()
                            onConfirm()
                        }
                    }),
                )
                if (message != null) {
                    Text(
                        message,
                        modifier = Modifier.testTag("folder_create_error"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            ExpressiveTextButton(
                onClick = onConfirm,
                enabled = canConfirm,
                modifier = Modifier.testTag("folder_create_confirm"),
            ) { Text(if (busy) stringResource(R.string.saving) else confirmLabel ?: stringResource(R.string.folder_add_confirm)) }
        },
        dismissButton = {
            ExpressiveTextButton(
                onClick = onDismiss, enabled = !busy, modifier = Modifier.testTag("folder_create_cancel"),
            ) { Text(stringResource(R.string.cancel)) }
        },
    )
}
