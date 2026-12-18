package io.github.homura251.webshortcuts.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibraryOrdering
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.icons.IconProcessor
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.icons.IconStore
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences
import io.github.homura251.webshortcuts.ui.theme.LayoutMode
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class HomeDragSortInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver by lazy { IconResolver(context, IconStore(context), IconProcessor()) }
    private val records = (0 until 30).map { index ->
        BookmarkItem(
            id = "site-$index", title = "Site $index", url = "https://site$index.test/",
            selectedIconSource = IconSourceMode.GENERATED,
            createdAt = index.toLong() + 1, updatedAt = index.toLong() + 1,
        )
    }

    @Test fun droppingACardOnAFolderChangesOnlyItsFolder() {
        val fixture = show(
            count = 1,
            folders = listOf(BookmarkFolder(id = "folder-1", name = "Folder")),
            tags = listOf(BookmarkTag(id = "tag-1", name = "Tag")),
        )
        val target = compose.onNodeWithTag("quick_drop_folder_folder-1").fetchSemanticsNode().boundsInRoot.center
        hold("site-0")
        moveTo(target)
        release()
        val saved = fixture.home.bookmarks.single()
        assertEquals("folder-1", saved.folderId)
        assertEquals(emptySet<String>(), saved.tagIds)
        assertEquals(0, fixture.commits)
        assertNull(fixture.home.reorder)
    }

    @Test fun droppingACardOnATagAddsOnlyThatTag() {
        val fixture = show(count = 1, tags = listOf(BookmarkTag(id = "tag-1", name = "Tag")))
        val target = compose.onNodeWithTag("quick_drop_tag_tag-1").fetchSemanticsNode().boundsInRoot.center
        hold("site-0")
        moveTo(target)
        release()
        val saved = fixture.home.bookmarks.single()
        assertNull(saved.folderId)
        assertEquals(setOf("tag-1"), saved.tagIds)
        assertEquals(0, fixture.commits)
        assertNull(fixture.home.reorder)
    }

    @Test fun tappingACardOpensItWithoutStartingAnOrderDraft() {
        val fixture = show()
        compose.onNodeWithTag("bookmark_card_site-0").performTouchInput { click(center) }
        assertEquals(listOf("site-0"), fixture.opened)
        assertTrue(fixture.startedOrders.isEmpty())
        assertEquals(0, fixture.commits)
    }

    @Test fun accessibleContextMenuDoesNotStartDraggingOrOpenTheSite() {
        val fixture = show()
        compose.onNodeWithTag("bookmark_menu_site-0").assertDoesNotExist()
        compose.onNodeWithTag("bookmark_card_site-0").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("select_bookmark_site-0").performScrollTo().assertIsDisplayed()
        assertTrue(fixture.startedOrders.isEmpty())
        assertEquals(0, fixture.commits)
        assertNull(fixture.home.reorder)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun swipingBeforeTheLongPressScrollsWithoutSortingOrOpening() {
        val fixture = show(count = 30)
        val start = cardCenter("site-0")
        val viewport = compose.onNodeWithTag("bookmark_collection").fetchSemanticsNode().boundsInRoot
        compose.onRoot().performTouchInput {
            swipe(start, Offset(start.x, viewport.top + 8f), durationMillis = 180)
        }
        assertTrue(fixture.startedOrders.isEmpty())
        assertEquals(0, fixture.commits)
        assertTrue(fixture.opened.isEmpty())
        assertNull(fixture.home.reorder)
        val remaining = compose.onAllNodesWithTag("bookmark_card_site-0").fetchSemanticsNodes()
        assertTrue(remaining.isEmpty() || remaining.single().boundsInRoot.center.y < start.y)
    }

    @Test fun listLongPressStartsFromTheDisplayedOrderAndSavesOnReleaseWithoutADialog() {
        val fixture = show(sorting = LibrarySortPreferences(bookmarks = BookmarkSortField.CREATED_AT))
        val target = revealCard("site-1")
        hold("site-2")
        assertEquals(listOf("site-2", "site-1", "site-0"), fixture.startedOrders.single())
        compose.onNodeWithTag("reorder_screen").assertDoesNotExist()
        moveTo(target)
        assertEquals(listOf("site-1", "site-2", "site-0"), fixture.home.reorder!!.orderedIds)
        release()
        assertEquals(listOf("site-1", "site-2", "site-0"), fixture.ids)
        assertEquals(BookmarkSortField.MANUAL, fixture.home.sorting.bookmarks)
        assertEquals(1, fixture.commits)
        assertNull(fixture.home.reorder)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun gridLongPressMovesAcrossColumnsAndDoesNotSelectTheBookmark() {
        val fixture = show(count = 4, layout = LayoutMode.GRID)
        val source = cardCenter("site-0")
        val target = revealCard("site-1")
        assertTrue(target.x > source.x)
        hold("site-0")
        moveTo(target)
        release()
        assertEquals(listOf("site-1", "site-0", "site-2", "site-3"), fixture.ids)
        assertEquals(1, fixture.commits)
        assertFalse(fixture.home.selectionMode)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun releasingAHoldOpensTheMenuAndOnlySelectsOnRequest() {
        val fixture = show(sorting = LibrarySortPreferences())
        hold("site-2")
        assertTrue(fixture.selections.isEmpty())
        release()
        assertEquals(listOf("site-0", "site-1", "site-2"), fixture.ids)
        assertEquals(BookmarkSortField.TITLE, fixture.home.sorting.bookmarks)
        assertTrue(fixture.selections.isEmpty())
        compose.onNodeWithTag("select_bookmark_site-2").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("site-2"), fixture.selections)
        assertEquals(setOf("site-2"), fixture.home.selectedIds)
        compose.onNodeWithTag("selection_bar").assertIsDisplayed()
        listOf("batch_move_folder", "batch_add_tags", "batch_remove_tags").forEach { tag ->
            compose.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        assertEquals(0, fixture.commits)
        assertNull(fixture.home.reorder)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun cancellingAMovedPointerDiscardsTheDraft() {
        val fixture = show()
        val target = revealCard("site-1")
        hold("site-0")
        moveTo(target)
        assertNotEquals(listOf("site-0", "site-1", "site-2"), fixture.home.reorder!!.orderedIds)
        compose.onRoot().performTouchInput { cancel() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("site-0", "site-1", "site-2"), fixture.ids)
        assertEquals(0, fixture.commits)
        assertNull(fixture.home.reorder)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun keepingTheCardAtTheBottomScrollsBeyondTheInitiallyVisibleItems() {
        val fixture = show(count = 30)
        val start = cardCenter("site-0")
        val viewport = compose.onNodeWithTag("bookmark_collection").fetchSemanticsNode().boundsInRoot
        hold("site-0")
        moveTo(Offset(start.x, viewport.bottom - 6f))
        repeat(120) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        val position = fixture.home.reorder!!.orderedIds.indexOf("site-0")
        assertTrue("Dragged only to position $position", position >= 6)
        release()
        assertTrue(fixture.ids.indexOf("site-0") >= 6)
        assertEquals(1, fixture.commits)
        assertTrue(fixture.opened.isEmpty())
    }

    private fun show(
        count: Int = 3,
        layout: LayoutMode = LayoutMode.LIST,
        sorting: LibrarySortPreferences = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL),
        items: List<BookmarkItem> = records.take(count),
        tags: List<BookmarkTag> = emptyList(),
        filter: TagFilter = TagFilter(),
        folders: List<BookmarkFolder> = emptyList(),
    ): Fixture {
        val fixture = Fixture(HomeUiState(loading = false, bookmarks = items, tags = tags, folders = folders, tagFilter = filter, sorting = sorting))
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                Box(Modifier.requiredSize(360.dp, 640.dp)) {
                    WebShortcutsApp(
                        fixture.home, resolver, remember { SnackbarHostState() },
                        onQueryChange = {}, onAdd = {}, onEdit = {}, onOpen = { fixture.opened += it.id },
                        onPin = {}, onUpdateShortcut = {}, onRefresh = {}, onRefreshAll = {}, onDelete = {},
                        onDismissEditor = {}, onTitleChange = {}, onUrlChange = {}, onUrlFocusLost = {},
                        onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                        appearance = AppearancePreferences(layoutMode = layout), sortActions = fixture.actions,
                        tagActions = TagActions(select = { item ->
                            assertNull("End the hold before selecting", fixture.home.reorder)
                            fixture.selections += item.id
                            fixture.home = fixture.home.copy(
                                selectionMode = true, selectedIds = fixture.home.selectedIds + item.id,
                            )
                        }),
                        onMoveBookmarkToFolder = { id, folderId ->
                            fixture.home = fixture.home.copy(bookmarks = fixture.home.bookmarks.map {
                                if (it.id == id) it.copy(folderId = folderId) else it
                            })
                        },
                        onAddTagToBookmark = { id, tagId ->
                            fixture.home = fixture.home.copy(bookmarks = fixture.home.bookmarks.map {
                                if (it.id == id) it.copy(tagIds = it.tagIds + tagId) else it
                            })
                        },
                    )
                }
            }
        }
        return fixture
    }

    private fun revealCard(id: String): Offset {
        compose.waitForIdle()
        // Scroll only enough to expose the destination; aligning it at the top could hide the
        // source card. Use the full layout size because boundsInRoot clips a partially visible card.
        val collection = compose.onNodeWithTag("bookmark_collection")
        collection.performScrollToNode(hasTestTag("bookmark_card_$id"))
        val viewport = collection.fetchSemanticsNode().boundsInRoot
        val target = compose.onNodeWithTag("bookmark_card_$id").fetchSemanticsNode()
        val scroll = (target.positionInRoot.y + target.size.height - viewport.bottom + 8f).coerceAtLeast(0f)
        if (scroll > 0f) collection.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, scroll) }
        return cardCenter(id)
    }

    private fun cardCenter(id: String): Offset =
        compose.onNodeWithTag("bookmark_card_$id").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center

    private fun hold(id: String) {
        val point = cardCenter(id)
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(point); advanceEventTime(650) }
        compose.mainClock.advanceTimeBy(650)
        compose.waitForIdle()
    }

    private fun moveTo(point: Offset) {
        compose.onRoot().performTouchInput { moveTo(point, delayMillis = 80) }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
    }

    private fun release() {
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    /** Keep the callback boundary real: gestures change a draft and only save publishes the order. */
    private class Fixture(initial: HomeUiState) {
        var home by mutableStateOf(initial)
        val opened = mutableListOf<String>()
        val selections = mutableListOf<String>()
        val startedOrders = mutableListOf<List<String>>()
        var commits = 0
        val ids: List<String> get() = home.bookmarks.map { it.id }
        val actions = SortActions(
            beginDrag = { visible ->
                startedOrders += visible.toList()
                home = home.copy(reorder = ReorderUiState(
                    OrderTarget.BOOKMARKS, ids, visible, inline = true, initialOrder = visible,
                ))
                true
            },
            move = { id, to ->
                val draft = home.reorder!!
                val moved = draft.orderedIds.toMutableList()
                moved.add(to, moved.removeAt(moved.indexOf(id)))
                home = home.copy(reorder = draft.copy(orderedIds = moved))
            },
            save = {
                val draft = home.reorder!!
                if (draft.orderedIds != draft.initialOrder) {
                    commits++
                    home = home.copy(
                        bookmarks = LibraryOrdering.reorder(home.bookmarks, BookmarkItem::id, draft.baseOrder, draft.orderedIds),
                        sorting = home.sorting.copy(bookmarks = BookmarkSortField.MANUAL),
                        reorder = null,
                    )
                } else home = home.copy(reorder = null)
            },
            cancel = { home = home.copy(reorder = null) },
        )
    }
}
