package io.github.homura251.webshortcuts.core.designsystem.widget

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.core.designsystem.theme.AppSpacing
import io.github.homura251.webshortcuts.data.BookmarkRow
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.LauncherIndex
import io.github.homura251.webshortcuts.data.LauncherSection
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import kotlin.math.roundToInt

/** Both layouts share one lazy grid. Its section positions follow the *filtered* row IDs. */
@Composable
internal fun AppIndexedLauncherGrid(
    grid: Boolean,
    state: LazyGridState,
    rows: List<BookmarkRow>,
    sorting: LibrarySortPreferences,
    enabled: Boolean,
    leadingItems: Int? = null,
    content: @Composable (columns: Int) -> Unit,
) {
    val sections = remember(rows, sorting.bookmarks) { LauncherIndex.sections(rows, sorting.bookmarks) }
    BoxWithConstraints(Modifier.widthIn(max = AppSpacing.contentMaxWidth).fillMaxSize()) {
        val show = sections.size > 1 && maxHeight >= AppSpacing.minimumTouchTarget
        val rail = if (show) AppSpacing.minimumTouchTarget else 0.dp
        val available = maxWidth - AppSpacing.page * 2 - rail
        val minCell = (AppSpacing.minimumTouchTarget + AppSpacing.compact) * LocalDensity.current.fontScale.coerceIn(1f, 2f)
        val columns = if (!grid) 1 else
            ((available + AppSpacing.related) / (minCell + AppSpacing.related)).toInt().coerceIn(1, 8)

        // The rail has a dedicated touch lane, not an overlay on the last bookmark column.
        // Keep the lane while dragging so its appearance cannot shift the active drop slot.
        Box(Modifier.fillMaxSize().padding(end = rail)) { content(columns) }
        if (show && enabled) {
            AppLauncherRail(
                state = state,
                sections = sections,
                alphabetical = sorting.bookmarks == BookmarkSortField.TITLE,
                rows = rows.size,
                leadingItems = leadingItems,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun AppLauncherRail(
    state: LazyGridState,
    sections: List<LauncherSection>,
    alphabetical: Boolean,
    rows: Int,
    leadingItems: Int?,
    modifier: Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val description = stringResource(if (alphabetical) R.string.launcher_name_index else R.string.launcher_time_index)
    var pressed by remember(sections) { mutableIntStateOf(-1) }
    var requested by remember(sections) { mutableIntStateOf(-1) }
    // Header count changes with folders, filters, import/refresh notices and the sticky drag bar.
    fun start() = leadingItems ?: (state.layoutInfo.totalItemsCount - rows).coerceAtLeast(0)
    fun jump(index: Int) {
        requested = index
        state.requestScrollToItem(start() + sections[index].start)
    }
    val visible by remember(state, sections, rows, leadingItems) {
        derivedStateOf {
            val first = state.firstVisibleItemIndex
            val offset = start()
            // A section can begin mid-row or in the last viewport. Preserve the requested
            // section while it is still aligned instead of trapping keyboard/TalkBack on its neighbor.
            val target = sections.getOrNull(requested)?.start?.plus(offset)
            val visible = state.layoutInfo.visibleItemsInfo
            val anchored = target != null && visible.any { item ->
                item.index == target && (!state.canScrollForward || item.row == visible.firstOrNull { it.index == first }?.row)
            }
            if (anchored) requested else sections.indexOfLast { it.start <= first - offset }.coerceAtLeast(0)
        }
    }
    val active = if (pressed in sections.indices) pressed else visible
    val spoken = when (val value = sections[active].preview) {
        LauncherIndex.DIGITS -> stringResource(R.string.launcher_digits)
        LauncherIndex.SYMBOLS -> stringResource(R.string.launcher_special)
        else -> value
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.CenterEnd) {
        val height = (24.dp * sections.size).coerceIn(AppSpacing.minimumTouchTarget, maxHeight)
        val labelHeight = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() }
        // On short screens and with large type, abbreviate the painted rail only. Touch, keys
        // and the adjustable accessibility action still address every populated section.
        val count = (height / labelHeight).toInt().coerceIn(1, sections.size)
        Box(
            Modifier.width(AppSpacing.minimumTouchTarget).height(height).testTag("launcher_index")
                .clearAndSetSemantics {
                    contentDescription = description
                    stateDescription = spoken
                    progressBarRangeInfo = ProgressBarRangeInfo(active.toFloat(), 0f..sections.lastIndex.toFloat(), sections.size - 2)
                    setProgress { value ->
                        jump(value.roundToInt().coerceIn(sections.indices))
                        true
                    }
                }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.DirectionUp -> jump((active - 1).coerceAtLeast(0))
                        Key.DirectionDown -> jump((active + 1).coerceAtMost(sections.lastIndex))
                        else -> return@onKeyEvent false
                    }
                    true
                }
                .focusable()
                .pointerInput(state, sections, rows, leadingItems, count) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun select(y: Float) {
                            val index = LauncherIndex.sectionAt(y / size.height, sections.size, count)
                            if (index == pressed) return
                            pressed = index
                            jump(index)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        down.consume()
                        try {
                            select(down.position.y)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                change.consume()
                                select(change.position.y)
                                if (!change.pressed) break
                            }
                        } finally {
                            pressed = -1
                        }
                    }
                },
        ) {
            repeat(count) { sample ->
                val index = if (count == 1) active else
                    LauncherIndex.sectionAt((sample + 0.5f) / count, sections.size, count)
                val y = height * ((sample + 0.5f) / count - 0.5f)
                Text(
                    sections[index].label,
                    modifier = Modifier.align(Alignment.Center).offset(y = y),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (pressed in sections.indices) {
            Surface(
                shape = MaterialTheme.shapes.extraLargeIncreased,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.padding(end = AppSpacing.minimumTouchTarget + AppSpacing.compact)
                    .testTag("launcher_index_preview"),
            ) {
                Box(
                    Modifier.widthIn(min = 64.dp).heightIn(min = 64.dp).padding(AppSpacing.compact),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(sections[pressed].preview, style = MaterialTheme.typography.titleLargeEmphasized, maxLines = 1)
                }
            }
        }
    }
}
