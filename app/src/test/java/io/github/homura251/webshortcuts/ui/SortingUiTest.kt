package io.github.homura251.webshortcuts.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.material3.SnackbarHostState
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.*
import io.github.homura251.webshortcuts.icons.*
import io.github.homura251.webshortcuts.ui.theme.*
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
class SortingUiTest {
    @get:Rule val compose = createComposeRule()
    private val resolver by lazy {
        val context = ApplicationProvider.getApplicationContext<Context>()
        IconResolver(context, IconStore(context), IconProcessor())
    }
    private val items = (0..29).map { BookmarkItem(id = "site-$it", title = "Site $it", url = "https://site$it.test/",
        selectedIconSource = IconSourceMode.GENERATED, createdAt = it.toLong() + 1) }

    @Test fun holdWithoutTravelSelectsAndDragToFolderDoesNotOpenOrSelect() {
        val page = items.first()
        val folder = BookmarkFolder("inbox", "Inbox")
        val home = HomeUiState(bookmarks = listOf(page), folders = listOf(folder), loading = false)
        var opens = 0
        var selections = 0
        var moved: Pair<Set<String>, String?>? = null
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                BookmarkCollection(home, resolver, LayoutMode.LIST,
                    {}, {}, {}, { opens++ }, {}, {}, {}, {}, {}, {},
                    tagActions = TagActions(select = { selections++ }),
                    folderActions = FolderActions(move = { ids, destination -> moved = ids to destination }))
            }
        }
        compose.onNodeWithTag("bookmark_card_site-0").performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1, selections); assertNull(moved); assertEquals(0, opens) }
        dragCard("bookmark_card_site-0", "folder_inbox")
        compose.runOnIdle {
            assertEquals(setOf(page.id) to folder.id, moved)
            assertEquals(1, selections)
            assertEquals(0, opens)
        }
    }

    @Test fun gridDropSwitchesFromSortingToMovingUpWithoutOpeningThePage() {
        val folder = BookmarkFolder("inbox", "Inbox")
        val inside = items.take(2).map { it.copy(folderId = folder.id) }
        val home = HomeUiState(bookmarks = inside, folders = listOf(folder), folderId = folder.id, loading = false)
        var opens = 0
        var sorted: List<String>? = null
        var movedUp = false
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                BookmarkCollection(home, resolver, LayoutMode.GRID,
                    {}, {}, {}, { opens++ }, {}, {}, {}, {}, {}, {},
                    folderActions = FolderActions(
                        reorder = { from, to, ids -> sorted = listOf(from, to) + ids },
                        move = { ids, dest -> movedUp = ids == setOf("site-1") && dest == null },
                    ))
            }
        }
        dragCard("bookmark_card_site-1", "bookmark_card_site-0")
        compose.runOnIdle { assertEquals(listOf("site-1", "site-0", "site-1", "site-0"), sorted) }
        dragCard("bookmark_card_site-1", "folder_up")
        compose.runOnIdle { assertTrue(movedUp); assertEquals(0, opens) }
    }

    private fun dragCard(from: String, to: String) {
        val source = compose.onNodeWithTag(from).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val target = compose.onNodeWithTag(to).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val grid = compose.onNodeWithTag("bookmark_collection")
        val origin = grid.fetchSemanticsNode().boundsInRoot.topLeft
        grid.performTouchInput {
            down(source.center - origin)
            advanceEventTime(800L)
            moveTo(target.center - origin)
            up()
        }
    }

    @Test fun dragToTagAndNewFolderTargetsActsOnTheOriginalWithoutIntermediateModes() {
        val page = items.first()
        val home = HomeUiState(bookmarks = listOf(page), loading = false)
        var edited: BookmarkItem? = null
        var created: Pair<String, Set<String>>? = null
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                BookmarkCollection(home, resolver, LayoutMode.LIST,
                    {}, {}, {}, { fail("unexpected open") }, {}, {}, {}, {}, {}, {},
                    tagActions = TagActions(edit = { edited = it }),
                    folderActions = FolderActions(createAndMove = { name, _, ids -> created = name to ids }))
            }
        }
        dragCard("bookmark_card_site-0", "open_tag_filter")
        compose.runOnIdle { assertEquals(page, edited) }
        dragCard("bookmark_card_site-0", "folder_create")
        compose.onNodeWithTag("folder_name").performTextInput("Inbox")
        compose.onNodeWithTag("folder_save").performClick()
        compose.runOnIdle { assertEquals("Inbox" to setOf(page.id), created) }
    }

    @Test fun movePickerShowsPathsAndAllowsMovingAnEditedPageBackToRoot() {
        val parent = BookmarkFolder("parent", "Work")
        val child = BookmarkFolder("child", "Docs", parent.id)
        var chosen by mutableStateOf<String?>(child.id)
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                EditorFolder(listOf(parent, child), chosen, enabled = true) { chosen = it }
            }
        }
        compose.onNodeWithTag("editor_folder").performClick()
        compose.onNodeWithTag("destination_child").assertIsNotEnabled()
        compose.onNodeWithTag("destination_root").performClick()
        compose.runOnIdle { assertNull(chosen) }
    }

    @Test fun foldersOpenDirectlyAndTagsFindTheOriginalInAnotherFolder() {
        val folder = BookmarkFolder("inbox", "Inbox")
        val tag = BookmarkTag("tag", "Work")
        val page = items.first().copy(folderId = folder.id, tagIds = setOf(tag.id))
        var home by mutableStateOf(HomeUiState(bookmarks = listOf(page), tags = listOf(tag),
            folders = listOf(folder), loading = false))
        var opened: BookmarkItem? = null
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                BookmarkCollection(home, resolver, LayoutMode.LIST,
                    {}, {}, {}, { opened = it }, {}, {}, {}, {}, {}, {},
                    folderActions = FolderActions(open = { home = home.copy(folderId = it) }))
            }
        }
        compose.onNodeWithTag("bookmark_card_site-0").assertDoesNotExist()
        compose.onNodeWithTag("folder_inbox").performClick()
        compose.onNodeWithTag("bookmark_card_site-0").assertIsDisplayed()
        compose.onNodeWithTag("folder_up").performClick()
        compose.runOnIdle { home = home.copy(tagFilter = TagFilter(setOf(tag.id))) }
        compose.onNodeWithTag("bookmark_card_site-0").performClick()
        compose.runOnIdle { assertEquals(page, opened); assertNull(home.folderId) }
    }

    @Test fun homeSortingSheetEntersManualOrganizerAndCancelReturnsToTheCollection() {
        var home by mutableStateOf(HomeUiState(loading = false, bookmarks = items.take(3)))
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                WebShortcutsApp(home, resolver, remember { SnackbarHostState() },
                    onQueryChange = {}, onAdd = {}, onEdit = {}, onOpen = {}, onPin = {}, onUpdateShortcut = {},
                    onRefresh = {}, onRefreshAll = {}, onDelete = {}, onDismissEditor = {}, onTitleChange = {},
                    onUrlChange = {}, onUrlFocusLost = {}, onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                    sortActions = SortActions(change = { home = home.copy(sorting = it) }, begin = { target, _ ->
                        val ids = home.bookmarks.map { it.id }
                        home = home.copy(reorder = ReorderUiState(target, ids, ids))
                    }, cancel = { home = home.copy(reorder = null) }))
            }
        }
        compose.onNodeWithTag("open_bookmark_sort").performClick()
        compose.onNodeWithTag("sort_bookmarks_CREATED_AT").assertIsSelected()
        compose.onNodeWithTag("sort_bookmarks_MANUAL").performClick()
        compose.onNodeWithTag("organize_order").performClick()
        compose.onNodeWithTag("reorder_screen").assertIsDisplayed()
        val firstIcon = hasTestTag("bookmark_icon_site-0") and hasAnyAncestor(hasTestTag("reorder_row_site-0"))
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(firstIcon, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(firstIcon, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("cancel_reorder").performClick()
        compose.onNodeWithTag("reorder_screen").assertDoesNotExist()
        compose.onNodeWithTag("bookmark_collection").assertIsDisplayed()
        assertEquals(items.take(3), home.bookmarks)
    }

    @Test fun automaticModesHideOrganizerAndDirectionsAreIndependentOfManualOrder() {
        var preferences by mutableStateOf(LibrarySortPreferences())
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            Column { SortingContent(preferences, OrderTarget.BOOKMARKS, { preferences = it }, {}) }
        } }
        compose.onNodeWithTag("sort_bookmarks_CREATED_AT").assertIsSelected()
        compose.onNodeWithTag("organize_order").assertDoesNotExist()
        compose.onNodeWithTag("sort_bookmarks_TITLE").performClick()
        assertEquals(SortDirection.ASCENDING, preferences.bookmarkDirection)
        compose.onNodeWithTag("sort_direction_DESCENDING").performClick()
        assertEquals(SortDirection.DESCENDING, preferences.bookmarkDirection)
        compose.onNodeWithTag("sort_bookmarks_MANUAL").performClick()
        compose.onNodeWithTag("organize_order").assertIsDisplayed()
        compose.onNodeWithTag("sort_direction_DESCENDING").assertDoesNotExist()
    }

    @Test fun largeTextCanSelectManualModeAndReachOrganizer() {
        var preferences by mutableStateOf(LibrarySortPreferences())
        var starts = 0
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column(Modifier.requiredSize(320.dp, 480.dp)) {
                    SortingContent(preferences, OrderTarget.BOOKMARKS, { preferences = it }, { starts++ })
                }
            }
        } }
        compose.onNodeWithTag("sort_options").performScrollToNode(hasTestTag("sort_bookmarks_MANUAL"))
        compose.onNodeWithTag("sort_bookmarks_MANUAL").performClick()
        compose.onNodeWithTag("organize_order").assertIsDisplayed().performClick()
        assertEquals(1, starts)
    }

    @Test fun moveMenuAndAccessibilityActionsWorkWithLargeTextAndBothExitButtonsRemainReachable() {
        var home by mutableStateOf(home(3))
        var saves = 0
        var cancels = 0
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ReorderContent(home, SortActions(move = { id, index -> home = moved(home, id, index) },
                    save = { saves++ }, cancel = { cancels++ }), resolver, Modifier.requiredSize(320.dp, 480.dp))
            }
        } }
        compose.onNodeWithTag("reorder_menu_site-0").performClick()
        compose.onNodeWithTag("reorder_up_site-0").assertIsNotEnabled()
        compose.onNodeWithTag("reorder_down_site-0").performClick()
        assertEquals(listOf("site-1", "site-0", "site-2"), home.reorder!!.orderedIds)
        val accessible = compose.onNodeWithTag("reorder_row_site-0").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { assertTrue(accessible.first().action()) }
        assertEquals("site-0", home.reorder!!.orderedIds.first())
        compose.onNodeWithTag("save_reorder").assertIsDisplayed().performClick()
        compose.onNodeWithTag("cancel_reorder").assertIsDisplayed().performClick()
        assertEquals(1, saves)
        assertEquals(1, cancels)
    }

    @Test fun draggingTheHandleMovesTheDraftAndSavingDisablesControls() {
        var home by mutableStateOf(home(4))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            ReorderContent(home, SortActions(move = { id, index -> home = moved(home, id, index) }), resolver)
        } }
        val first = compose.onNodeWithTag("reorder_drag_site-0").fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithTag("reorder_drag_site-1").fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("reorder_drag_site-0").performTouchInput {
            down(center); moveBy(Offset(0f, second.center.y - first.center.y + 24f), delayMillis = 80)
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(home.reorder!!.orderedIds.indexOf("site-0") > 0)
        compose.runOnIdle { home = home.copy(reorder = home.reorder!!.copy(saving = true)) }
        compose.onNodeWithTag("save_reorder").assertIsNotEnabled()
        compose.onNodeWithTag("cancel_reorder").assertIsNotEnabled()
        compose.onNodeWithTag("reorder_menu_site-0").assertIsNotEnabled()
    }

    @Test fun holdingAHandleNearTheBottomScrollsAcrossMoreThanOneScreen() {
        var home by mutableStateOf(home(30))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            ReorderContent(home, SortActions(move = { id, index -> home = moved(home, id, index) }), resolver,
                Modifier.requiredSize(360.dp, 480.dp))
        } }
        val start = compose.onNodeWithTag("reorder_drag_site-0").fetchSemanticsNode().boundsInRoot
        val viewport = compose.onNodeWithTag("reorder_list").fetchSemanticsNode().boundsInRoot
        val bottom = viewport.bottom
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("reorder_drag_site-0").performTouchInput {
            down(center); moveBy(Offset(0f, bottom - start.center.y - 8f), delayMillis = 100)
        }
        compose.waitForIdle()
        repeat(3) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        compose.onNodeWithTag("reorder_row_site-1").assertIsDisplayed()
        repeat(120) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        assertTrue("Moved only to ${home.reorder!!.orderedIds.indexOf("site-0")}", home.reorder!!.orderedIds.indexOf("site-0") >= 8)
        compose.onRoot().performTouchInput { moveTo(Offset(start.center.x, viewport.top + 4f), delayMillis = 100) }
        compose.waitForIdle()
        repeat(160) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("site-0", home.reorder!!.orderedIds.first())
    }

    @Test fun listAndGridUseTheSameAutomaticOrderAndSortingIsLockedDuringSelection() {
        var layout by mutableStateOf(LayoutMode.LIST)
        var home by mutableStateOf(HomeUiState(loading = false, bookmarks = items.take(3)))
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                BookmarkCollection(home, resolver, layout,
                    {}, {}, { layout = it }, {}, {}, {}, {}, {}, {}, {})
            }
        }
        val newest = compose.onNodeWithTag("bookmark_card_site-2").fetchSemanticsNode().boundsInRoot
        val oldest = compose.onNodeWithTag("bookmark_card_site-0").fetchSemanticsNode().boundsInRoot
        assertTrue(newest.top < oldest.top)
        compose.onNodeWithTag("layout_toggle").performClick()
        compose.onNodeWithTag("bookmark_card_site-2").assertIsDisplayed()
        assertEquals(LayoutMode.GRID, layout)
        compose.runOnIdle { home = home.copy(selectionMode = true) }
        compose.onNodeWithTag("open_bookmark_sort").assertIsNotEnabled()
    }

    private fun home(count: Int): HomeUiState {
        val records = items.take(count)
        val ids = records.map { it.id }
        return HomeUiState(loading = false, bookmarks = records,
            sorting = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL),
            reorder = ReorderUiState(OrderTarget.BOOKMARKS, ids, ids))
    }
    private fun moved(home: HomeUiState, id: String, index: Int): HomeUiState {
        val draft = home.reorder!!
        val ids = draft.orderedIds.toMutableList()
        ids.add(index, ids.removeAt(ids.indexOf(id)))
        return home.copy(reorder = draft.copy(orderedIds = ids))
    }
}
