package io.github.homura251.webshortcuts.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.icons.IconProcessor
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.icons.IconStore
import io.github.homura251.webshortcuts.ui.theme.LayoutMode
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RapidBookmarkDragUiTest {
    @get:Rule val compose = createComposeRule()
    private val ids = listOf("a", "b", "c")
    private val records = ids.map { id ->
        BookmarkItem(id = id, title = id, url = "https://$id.test/", selectedIconSource = IconSourceMode.GENERATED)
    }
    private var draft by mutableStateOf<ReorderUiState?>(null)
    private val previews = mutableListOf<List<String>>()
    private val saves = mutableListOf<List<String>>()
    private val actions = SortActions(
        beginDrag = { visible ->
            draft = ReorderUiState(OrderTarget.BOOKMARKS, ids, visible, inline = true, initialOrder = visible)
            true
        },
        move = { id, to ->
            val current = checkNotNull(draft)
            val order = current.orderedIds.toMutableList()
            order.add(to, order.removeAt(order.indexOf(id)))
            previews += order
            draft = current.copy(orderedIds = order)
        },
        save = {
            saves += checkNotNull(draft).orderedIds
            draft = null
        },
        cancel = { draft = null },
    )

    @Test fun returningToTheFirstSlotBeforeLayoutCancelsThePreview() {
        dragViaSecondSlotAndReleaseAt("a")
        assertEquals(emptyList<List<String>>(), saves)
    }

    @Test fun reachingTheThirdSlotBeforeLayoutSavesOnlyTheFinalOrder() {
        dragViaSecondSlotAndReleaseAt("c")
        assertEquals(listOf(listOf("b", "c", "a")), saves)
    }

    private fun dragViaSecondSlotAndReleaseAt(last: String) {
        val context: Context = ApplicationProvider.getApplicationContext()
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        compose.setContent {
            val home = HomeUiState(
                loading = false, bookmarks = records, reorder = draft,
                sorting = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL),
            )
            WebShortcutsTheme(dynamicColor = false) {
                BookmarkCollection(
                    home, resolver, LayoutMode.LIST, onQueryChange = {}, onAdd = {}, onLayoutChange = {},
                    onOpen = { fail("Drag opened a bookmark") }, onPin = {}, onEdit = {}, onRefresh = {},
                    onUpdateShortcut = {}, onDelete = {}, onClearRefreshSummary = {}, sortActions = actions,
                    selectionActions = SelectionActions(toggle = { fail("Drag selected a bookmark") }),
                )
            }
        }
        val centers = ids.associateWith { id ->
            compose.onNodeWithTag("bookmark_card_$id").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        }
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(centers.getValue("a")); advanceEventTime(650) }
        compose.mainClock.advanceTimeBy(650)
        compose.waitForIdle()
        assertEquals(ids, draft?.orderedIds)
        // Dispatch both moves and the up before Compose can measure the first reordered draft.
        compose.onRoot().performTouchInput {
            moveTo(centers.getValue("b"), delayMillis = 1)
            moveTo(centers.getValue(last), delayMillis = 1)
            up()
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("b", "a", "c"), previews.firstOrNull())
        assertNull(draft)
    }
}
