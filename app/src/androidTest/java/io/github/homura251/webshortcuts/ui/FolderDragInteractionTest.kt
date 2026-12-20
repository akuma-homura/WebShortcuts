package io.github.homura251.webshortcuts.ui

import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderSortField
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.icons.IconProcessor
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.icons.IconStore
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise both the directory list and a child row nested in the bookmark grid. */
@RunWith(AndroidJUnit4::class)
class FolderDragInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = listOf(
        BookmarkFolder("work", "工作"), BookmarkFolder("archive", "归档"),
        BookmarkFolder("reading", "阅读"), BookmarkFolder("travel", "旅行"),
        BookmarkFolder("project", "项目", "work"),
        BookmarkFolder("docs", "开发文档", "project"), BookmarkFolder("art", "设计参考", "project"),
    )
    private var draft by mutableStateOf<ReorderUiState?>(null)
    private var selection by mutableStateOf(emptySet<SelectionKey>())
    private val moves = mutableListOf<Pair<String, String?>>()
    private val savedOrders = mutableListOf<List<String>>()
    private val opened = mutableListOf<FolderRoute>()
    private val actions = SortActions(
        beginFolderDrag = { ids ->
            assertNull(draft)
            draft = ReorderUiState(OrderTarget.FOLDERS, folders.map { it.id }, ids, inline = true, initialOrder = ids)
            true
        },
        move = { id, to ->
            val current = checkNotNull(draft)
            val order = current.orderedIds.toMutableList()
            order.add(to, order.removeAt(order.indexOf(id)))
            draft = current.copy(orderedIds = order)
        },
        save = {
            savedOrders += checkNotNull(draft).orderedIds
            draft = null
        },
        cancel = { draft = null },
    )

    @Test fun releasingOnARootFolderSelectsInPlaceAndThenAllowsAnotherFolder() {
        show()
        hold("work")
        finish()
        assertEquals(setOf(SelectionKey.Folder("work")), selection)
        compose.onNodeWithTag("batch_rename").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("folder_open_archive").performTouchInput { click() }
        assertEquals(setOf(SelectionKey.Folder("work"), SelectionKey.Folder("archive")), selection)
        compose.onNodeWithTag("batch_rename").assertDoesNotExist()
        compose.onNodeWithTag("batch_move_folder").assertIsEnabled()
        compose.onNodeWithTag("batch_delete_folders").assertIsEnabled()
        compose.onNodeWithTag("nav_bookmarks").assertDoesNotExist()
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.onNodeWithTag("cancel_selection").performClick()
        compose.onNodeWithTag("nav_bookmarks").assertIsEnabled()
        assertTrue(moves.isEmpty() && savedOrders.isEmpty())
    }

    @Test fun releasingOnAChildSelectsItAndLocksTheAncestorTrail() {
        show(FolderRoute("project"))
        hold("docs")
        finish()
        assertEquals(setOf(SelectionKey.Folder("docs")), selection)
        compose.onNodeWithTag("breadcrumb_folder_work").assertIsNotEnabled()
        compose.onNodeWithTag("breadcrumb_folder_project").assertHasNoClickAction()
        compose.onNodeWithTag("batch_rename").assertIsEnabled()
        compose.onNodeWithTag("cancel_selection").performClick()
        compose.onNodeWithTag("breadcrumb_folder_work").assertIsEnabled()
        assertTrue(moves.isEmpty() && savedOrders.isEmpty())
    }

    @Test fun centerPreviewsNestingAndMovesOnlyOnRelease() {
        show()
        hold("work")
        dragTo(bounds("folder_open_archive").center)
        compose.onNodeWithText(context.getString(R.string.library_folder_drop_inside, "归档")).assertIsDisplayed()
        assertTrue(moves.isEmpty())
        capture("34_folder_drop_inside.png")
        finish()
        assertEquals(listOf("work" to "archive"), moves)
        assertTrue(savedOrders.isEmpty())
    }

    @Test fun bottomEdgeInsertsAfterTheSiblingWithoutChangingItsParent() {
        show()
        hold("work")
        val row = bounds("folder_open_archive")
        dragTo(Offset(row.center.x, row.bottom - row.height / 10f))
        compose.onNodeWithText(context.getString(R.string.library_folder_drop_after, "归档")).assertIsDisplayed()
        assertTrue(savedOrders.isEmpty())
        finish()
        assertEquals(listOf(listOf("archive", "work", "reading", "travel")), savedOrders)
        assertTrue(moves.isEmpty())
    }

    @Test fun childRowsCanMoveUpOneLevelOrToTheRootInOneGesture() {
        show(FolderRoute("project"))
        hold("docs")
        listOf("drop_folder_up", "drop_folder_root").forEach { tag ->
            compose.onNodeWithTag(tag).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        dragTo(bounds("drop_folder_up").center)
        capture("35_folder_drop_up.png")
        finish()
        assertEquals(listOf("docs" to "work"), moves)

        hold("art")
        dragTo(bounds("drop_folder_root").center)
        finish()
        assertEquals(listOf("docs" to "work", "art" to null), moves)
        assertTrue(savedOrders.isEmpty())
    }

    @Test fun cancellationOrASecondFingerDiscardsAValidPreview() {
        show()
        hold("work")
        dragTo(bounds("folder_open_archive").center)
        finish { cancel() }

        hold("work")
        dragTo(bounds("folder_open_archive").center)
        val other = bounds("folder_open_work").center
        finish { down(1, other); up(1); up(0) }
        assertTrue(moves.isEmpty())
        assertTrue(savedOrders.isEmpty())
    }

    private fun show(folder: FolderRoute? = null) {
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        compose.setContent {
            val home = HomeUiState(
                loading = false, folders = folders, page = HomePage.FOLDERS, folder = folder, reorder = draft,
                selectionMode = selection.isNotEmpty(), selection = selection,
                sorting = LibrarySortPreferences(folders = FolderSortField.MANUAL),
            )
            WebShortcutsTheme(dynamicColor = false) {
                WebShortcutsApp(
                    home, resolver, remember { SnackbarHostState() },
                    onQueryChange = {}, onAdd = {}, onEdit = {}, onOpen = {}, onPin = {}, onUpdateShortcut = {},
                    onRefresh = {}, onRefreshAll = {}, onDelete = {}, onDismissEditor = {}, onTitleChange = {},
                    onUrlChange = {}, onUrlFocusLost = {}, onModeChange = {}, onPickImage = {}, onRefetchIcon = {},
                    onSave = {}, sortActions = actions, onOpenFolder = { opened += it },
                    selectionActions = SelectionActions(
                        toggle = { key ->
                            assertNull(draft)
                            selection = if (key in selection) selection - key else selection + key
                        },
                        cancel = { selection = emptySet() },
                    ),
                    folderActions = FolderActions(moveFolder = { id, parent ->
                        assertNull("Nesting must discard the reorder draft", draft)
                        moves += id to parent
                    }),
                )
            }
        }
        if (folder == null) compose.onNodeWithTag("folder_index").performScrollToKey("folder:id:work")
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun hold(id: String) {
        val start = bounds("folder_open_$id").center
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(start); advanceEventTime(650) }
        compose.mainClock.advanceTimeBy(650)
        compose.waitForIdle()
        assertEquals(OrderTarget.FOLDERS, draft?.target)
    }

    private fun dragTo(point: Offset) {
        compose.onRoot().performTouchInput { moveTo(point, delayMillis = 80) }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
    }

    private fun finish(end: TouchInjectionScope.() -> Unit = { up() }) {
        compose.onRoot().performTouchInput(end)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertNull(draft)
        assertTrue("Dragging a folder must not navigate", opened.isEmpty())
    }

    private fun capture(name: String) {
        val bitmap = compose.onNodeWithTag("home_screen").captureToImage().asAndroidBitmap()
        val directory = File(checkNotNull(context.getExternalFilesDir(null)), "screenshots")
        check(directory.isDirectory || directory.mkdirs())
        File(directory, name).outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
