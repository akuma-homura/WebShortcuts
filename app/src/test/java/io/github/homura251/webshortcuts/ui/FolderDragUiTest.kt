package io.github.homura251.webshortcuts.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkFolder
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
class FolderDragUiTest {
    @get:Rule val compose = createComposeRule()
    private val folders = listOf(
        BookmarkFolder("a", "A"), BookmarkFolder("b", "B"),
        BookmarkFolder("child", "Child", "a"), BookmarkFolder("leaf", "Leaf", "child"),
    )
    private var draft by mutableStateOf<ReorderUiState?>(null)
    private val moved = mutableListOf<Pair<String, String?>>()
    private val saved = mutableListOf<List<String>>()
    private var opened = false
    private val menus = mutableListOf<String>()
    private var blankMenus = 0
    private val directory = DirectoryActions(showMenu = { blankMenus++ }, showFolderMenu = { menus += it })
    private val actions = SortActions(
        beginFolderDrag = { ids ->
            draft = ReorderUiState(OrderTarget.FOLDERS, folders.map { it.id }, ids, inline = true, initialOrder = ids)
            true
        },
        move = { id, to ->
            val order = draft!!.orderedIds.toMutableList()
            order.add(to, order.removeAt(order.indexOf(id)))
            draft = draft!!.copy(orderedIds = order)
        },
        save = { saved += draft!!.orderedIds; draft = null },
        cancel = { draft = null },
    )

    private fun show(folder: FolderRoute? = null) {
        val context: Context = ApplicationProvider.getApplicationContext()
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        fun move(id: String, parent: String?) {
            assertNull(draft)
            moved += id to parent
        }
        compose.setContent {
            val state = HomeUiState(
                loading = false, folders = folders, page = HomePage.FOLDERS, folder = folder, reorder = draft,
            )
            WebShortcutsTheme(dynamicColor = false) {
                Box(Modifier.requiredSize(360.dp, 640.dp)) {
                    if (folder == null) {
                        FolderPage(
                            state, folders, {}, { opened = true }, {}, {},
                            sortActions = actions, onMoveFolder = ::move, directory = directory,
                        )
                    } else {
                        BookmarkCollection(
                            state, resolver, LayoutMode.LIST, onQueryChange = {}, onAdd = {}, onLayoutChange = {},
                            onOpen = {}, onPin = {}, onEdit = {}, onRefresh = {}, onUpdateShortcut = {}, onDelete = {},
                            onClearRefreshSummary = {}, onOpenFolder = { opened = true },
                            sortActions = actions, onMoveFolder = ::move, directory = directory,
                        )
                    }
                }
            }
        }
    }

    @Test fun centerMovesInsideAndEdgeReordersWithoutOpeningTheFolder() {
        show()
        hold("a")
        moveTo(bounds("folder_open_b").center)
        release()
        assertEquals(listOf("a" to "b"), moved)
        assertTrue(saved.isEmpty())

        hold("a")
        val row = bounds("folder_open_b")
        moveTo(Offset(row.center.x, row.bottom - row.height / 10f))
        release()
        assertEquals(listOf(listOf("b", "a")), saved)
        assertEquals(1, moved.size)
        assertFalse(opened)
    }

    @Test fun aChildInsideTheBookmarkGridCanMoveUpOneLevel() {
        show(FolderRoute("child"))
        hold("leaf")
        moveTo(bounds("drop_folder_up").center)
        release()
        assertEquals(listOf("leaf" to "a"), moved)
        assertTrue(saved.isEmpty())
        assertFalse(opened)
    }

    @Test fun cancelAndBlankSpaceNeverCommitAnEarlierPreview() {
        show()
        hold("a")
        moveTo(bounds("folder_open_b").center)
        release(cancel = true)
        hold("a")
        moveTo(bounds("folder_open_b").center)
        moveTo(bounds("folder_query").center)
        release()
        assertTrue(saved.isEmpty())
        assertTrue(moved.isEmpty())
        assertFalse(opened)
    }

    @Test fun accessibilityCanReorderSiblingsWithoutStartingATouchDrag() {
        show()
        val node = compose.onNodeWithTag("folder_open_a").fetchSemanticsNode()
        val accessible = node.config[SemanticsActions.CustomActions]
        val description = ApplicationProvider.getApplicationContext<Context>()
            .getString(io.github.homura251.webshortcuts.R.string.organize_down)
        compose.runOnIdle { assertTrue(accessible.single { it.label == description }.action()) }
        assertEquals(listOf(listOf("b", "a")), saved)
        assertTrue(menus.isEmpty())
        assertTrue(moved.isEmpty())
    }

    @Test fun longReleaseOpensOnlyTheTouchedRowAndCancelsTheDraft() {
        show()
        hold("a")
        assertTrue(menus.isEmpty())
        release()
        assertEquals(listOf("a"), menus)
        assertEquals(0, blankMenus)
        assertTrue(moved.isEmpty())
        assertTrue(saved.isEmpty())
        assertFalse(opened)
    }

    @Test fun holdingABlankAreaOpensOnlyTheDirectoryMenu() {
        show()
        val view = bounds("folder_index")
        val blank = Offset(view.center.x, view.bottom - 24f)
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(blank); advanceEventTime(650) }
        compose.mainClock.advanceTimeBy(650)
        compose.waitForIdle()
        assertNull(draft)
        release()
        assertEquals(1, blankMenus)
        assertTrue(menus.isEmpty())
        assertTrue(moved.isEmpty())
    }

    @Test fun hoveringAnEligibleFolderOpensItsChildrenWithoutNavigatingOrCommitting() {
        show()
        hold("b")
        moveTo(bounds("folder_open_a").center)
        compose.onNodeWithTag("spring_folder_row").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
        moveTo(bounds("spring_folder_child").center)
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
        assertTrue(moved.isEmpty())
        moveTo(bounds("spring_folder_leaf").center)
        release()
        assertEquals(listOf("b" to "leaf"), moved)
        assertTrue(saved.isEmpty())
        assertTrue(menus.isEmpty())
        assertFalse(opened)
        compose.onNodeWithTag("spring_folder_row").assertDoesNotExist()
    }

    private fun bounds(tag: String) =
        compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun hold(id: String) {
        val start = bounds("folder_open_$id").center
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(start); advanceEventTime(650) }
        compose.mainClock.advanceTimeBy(650)
        compose.waitForIdle()
        assertNotNull(draft)
    }

    private fun moveTo(point: Offset) {
        compose.onRoot().performTouchInput { moveTo(point, delayMillis = 80) }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
    }

    private fun release(cancel: Boolean = false) {
        compose.onRoot().performTouchInput { if (cancel) cancel() else up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertNull(draft)
    }
}
