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
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkSortField
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderEntry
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeDragSortUiTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val resolver by lazy { IconResolver(context, IconStore(context), IconProcessor()) }
    private val records = (0 until 30).map { index ->
        BookmarkItem(
            id = "site-$index", title = "Site $index", url = "https://site$index.test/",
            selectedIconSource = IconSourceMode.GENERATED,
            createdAt = index.toLong() + 1, updatedAt = index.toLong() + 1,
        )
    }

    @Test fun tappingACardOpensItWithoutStartingAnOrderDraft() {
        val fixture = show()
        compose.onNodeWithTag("bookmark_card_site-0").performTouchInput { click(center) }
        assertEquals(listOf("site-0"), fixture.opened)
        assertTrue(fixture.startedOrders.isEmpty())
        assertEquals(0, fixture.commits)
    }

    @Test fun longPressingTheMoreButtonDoesNotStartDraggingItsCard() {
        val fixture = show()
        compose.onNodeWithTag("bookmark_menu_site-0").performTouchInput { longClick() }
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
        val fixture = show(sorting = LibrarySortPreferences())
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

    @Test fun duplicateCardsDragAndSelectIndependentlyByEntryId() {
        val rows = listOf(
            FolderEntry("first", "site-0", "work", 0),
            FolderEntry("second", "site-0", "work", 1),
            FolderEntry("third", "site-1", "work", 2),
            FolderEntry("other", "site-0", "other", 0),
        )
        val fixture = show(count = 2, layout = LayoutMode.GRID,
            folders = listOf(BookmarkFolder("work", "Work"), BookmarkFolder("other", "Other")),
            folder = FolderRoute("work"), entries = rows)
        val target = revealCard("second")
        hold("first")
        assertEquals(listOf("first", "second", "third"), fixture.startedOrders.single())
        moveTo(target)
        release()
        assertEquals(listOf("second", "first", "third"), fixture.ids)
        assertEquals(rows.last(), fixture.home.library.entriesIn("other").single())
        assertEquals(records.take(2), fixture.home.bookmarks)
        assertEquals(1, fixture.commits)
        hold("second")
        release()
        assertEquals(listOf("second"), fixture.selected)
        assertEquals(1, fixture.commits)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun holdingWithoutMovingSelectsWithoutChangingTheOrderOrOpeningTheWebsite() {
        val fixture = show(sorting = LibrarySortPreferences())
        hold("site-2")
        release()
        assertEquals(listOf("site-0", "site-1", "site-2"), fixture.ids)
        assertEquals(BookmarkSortField.CREATED_AT, fixture.home.sorting.bookmarks)
        assertEquals(listOf("site-2"), fixture.selected)
        assertEquals(0, fixture.commits)
        assertNull(fixture.home.reorder)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun offCenterPickUpUsesTheFingerForTheDropAndDiscardsAnyOrderChange() {
        val fixture = show(count = 1, tags = listOf(BookmarkTag("tag", "Label")))
        val target = compose.onNodeWithTag("quick_drop_tag_tag").fetchSemanticsNode().boundsInRoot.center
        val card = compose.onNodeWithTag("bookmark_card_site-0").fetchSemanticsNode().boundsInRoot
        holdAt(Offset(card.left + card.width * 0.12f, card.center.y))
        moveTo(target)
        release()
        assertEquals(listOf("site-0" to "tag"), fixture.addedTags)
        assertTrue(fixture.selected.isEmpty())
        assertEquals(0, fixture.saveCalls)
    }

    @Test fun narrowScreenKeepsTagsAndUnfiledNearTheStartOfALargeFolderCatalog() {
        val fixture = show(
            count = 1, widthDp = 320,
            folders = List(300) { BookmarkFolder("folder-$it", "Long imported folder name $it") },
            tags = List(3) { BookmarkTag("tag-$it", "Tag $it with a long label") },
        )
        val row = compose.onNodeWithTag("quick_drop_row")
        val bounds = row.fetchSemanticsNode().boundsInRoot
        val folder = compose.onNodeWithTag("quick_drop_folder_folder-0").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val tag = compose.onNodeWithTag("quick_drop_tag_tag-0").assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
        assertTrue(folder.right <= tag.boundsInRoot.left)
        assertTrue(tag.positionInRoot.x + tag.size.width <= bounds.right + 1f)
        val target = tag.boundsInRoot.center
        hold("site-0")
        moveTo(target)
        release()
        assertEquals(listOf("site-0" to "tag-0"), fixture.addedTags)
        assertEquals(0, fixture.saveCalls)
        assertTrue(fixture.opened.isEmpty())
        row.performScrollToIndex(2)
        compose.onNodeWithTag("quick_drop_ungrouped").assertIsDisplayed()
        row.performScrollToIndex(4)
        compose.onNodeWithTag("quick_drop_tag_tag-1").assertIsDisplayed()
        row.performScrollToIndex(6)
        compose.onNodeWithTag("quick_drop_tag_tag-2").assertIsDisplayed()
    }

    @Test fun longListPinsDropTargetsOnlyWhileDragging() {
        val fixture = show(count = 30, tags = listOf(BookmarkTag("tag", "Label")))
        compose.onNodeWithTag("bookmark_collection").performScrollToKey("site-21")
        compose.onNodeWithTag("quick_drop_tag_tag").assertIsNotDisplayed()
        hold("site-22")
        val target = compose.onNodeWithTag("quick_drop_tag_tag").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot.center
        moveTo(target)
        release()
        assertEquals(listOf("site-22" to "tag"), fixture.addedTags)
        assertEquals(0, fixture.saveCalls)
        compose.onNodeWithTag("quick_drop_tag_tag").assertIsNotDisplayed()
    }

    // Match the platform dialog width to avoid Robolectric's text-field remeasure loop.
    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h800dp")
    fun droppingOnNewFolderOpensTheNameDialogAndCancelDoesNotSave() {
        val fixture = show(count = 1, widthDp = 320)
        val target = compose.onNodeWithTag("quick_drop_create_folder").fetchSemanticsNode().boundsInRoot.center
        hold("site-0")
        moveTo(target)
        release()
        compose.onNodeWithTag("folder_create_name").assertIsDisplayed()
        compose.onNodeWithTag("folder_create_cancel").performClick()
        compose.onNodeWithTag("folder_create_name").assertDoesNotExist()
        assertNull(fixture.home.reorder)
        assertEquals(0, fixture.saveCalls)
        assertTrue(fixture.selected.isEmpty())
    }

    @Test fun repeatedTagTargetsApplyToTheDraggedBookmarkOnly() {
        val items = records.take(3).mapIndexed { index, item ->
            if (index == 0) item else item.copy(tagIds = setOf("tag"))
        }
        val fixture = show(items = items, tags = listOf(BookmarkTag("tag", "Label")))
        revealCard("site-1")
        val target = compose.onAllNodesWithTag("card_tag_tag").onFirst()
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center
        hold("site-0")
        moveTo(target)
        release()
        assertEquals(listOf("site-0" to "tag"), fixture.addedTags)
        assertEquals(0, fixture.saveCalls)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun cardTagOwnsItsTouchTargetAndNeverPicksUpTheBookmark() {
        val fixture = show(
            items = listOf(records.first().copy(tagIds = setOf("tag"))),
            tags = listOf(BookmarkTag("tag", "Label")),
        )
        val chip = compose.onNodeWithTag("card_tag_tag").performScrollTo()
        chip.performTouchInput { click() }
        assertEquals(listOf("tag"), fixture.filters)
        holdAt(chip.fetchSemanticsNode().boundsInRoot.center)
        release()
        assertTrue(fixture.startedOrders.isEmpty())
        assertTrue(fixture.selected.isEmpty())
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun droppingOnTheSideMarginCancelsAnEarlierValidSort() {
        val fixture = show()
        val target = revealCard("site-1")
        val viewport = compose.onNodeWithTag("bookmark_collection").fetchSemanticsNode().boundsInRoot
        hold("site-0")
        moveTo(target)
        assertNotEquals(fixture.ids, fixture.home.reorder!!.orderedIds)
        moveTo(Offset(viewport.left + 2f, target.y))
        release()
        assertEquals(0, fixture.saveCalls)
        assertTrue(fixture.selected.isEmpty())
        assertNull(fixture.home.reorder)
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

    @Test fun filteredDraggingUsesOnlyVisibleIdsAndKeepsHiddenBookmarksInTheirSlots() {
        val tag = BookmarkTag("work", "Work")
        val items = records.take(5).mapIndexed { index, item ->
            item.copy(tagIds = if (index % 2 == 0) setOf(tag.id) else emptySet())
        }
        val fixture = show(items = items, tags = listOf(tag), filter = TagFilter(setOf(tag.id)))
        val target = revealCard("site-2")
        hold("site-0")
        assertEquals(listOf("site-0", "site-2", "site-4"), fixture.startedOrders.single())
        moveTo(target)
        release()
        assertEquals(listOf("site-2", "site-1", "site-0", "site-3", "site-4"), fixture.ids)
        assertEquals(TagFilter(setOf(tag.id)), fixture.home.tagFilter)
        assertTrue(fixture.opened.isEmpty())
    }

    @Test fun accessibilityMoveActionsReorderWithoutATouchGesture() {
        val fixture = show()
        val down = compose.onNodeWithTag("bookmark_card_site-0").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == context.getString(R.string.organize_down) }
        compose.runOnIdle { assertTrue(down.action()) }
        assertEquals(listOf("site-1", "site-0", "site-2"), fixture.ids)
        val up = compose.onNodeWithTag("bookmark_card_site-0").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].single { it.label == context.getString(R.string.organize_up) }
        compose.runOnIdle { assertTrue(up.action()) }
        assertEquals(listOf("site-0", "site-1", "site-2"), fixture.ids)
        assertEquals(2, fixture.commits)
        assertTrue(fixture.opened.isEmpty())
    }

    private fun show(
        count: Int = 3,
        layout: LayoutMode = LayoutMode.LIST,
        sorting: LibrarySortPreferences = LibrarySortPreferences(bookmarks = BookmarkSortField.MANUAL),
        items: List<BookmarkItem> = records.take(count),
        tags: List<BookmarkTag> = emptyList(),
        filter: TagFilter = TagFilter(),
        widthDp: Int = 360,
        folders: List<BookmarkFolder> = emptyList(),
        folder: FolderRoute? = null,
        entries: List<FolderEntry> = emptyList(),
    ): Fixture {
        val fixture = Fixture(HomeUiState(
            loading = false, bookmarks = items, tags = tags, folders = folders, tagFilter = filter, sorting = sorting,
            entries = entries, folder = folder, page = if (folder == null) HomePage.BOOKMARKS else HomePage.FOLDERS,
        ))
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                Box(Modifier.requiredSize(widthDp.dp, 640.dp)) {
                    WebShortcutsApp(
                        fixture.home, resolver, remember { SnackbarHostState() },
                        onQueryChange = {}, onAdd = {}, onEdit = {}, onOpen = { fixture.opened += it.id },
                        onPin = {}, onUpdateShortcut = {}, onRefresh = {}, onRefreshAll = {}, onDelete = {},
                        onDismissEditor = {}, onTitleChange = {}, onUrlChange = {}, onUrlFocusLost = {},
                        onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                        appearance = AppearancePreferences(layoutMode = layout), sortActions = fixture.actions,
                        selectionActions = SelectionActions(toggle = { key ->
                            assertNull(fixture.home.reorder)
                            fixture.selected += if (folder == null) (key as SelectionKey.Bookmark).bookmarkId
                                else (key as SelectionKey.Entry).entryId
                        }),
                        tagActions = TagActions(toggleFilter = { fixture.filters += it }),
                        onAddTagToBookmark = { id, tag ->
                            assertNull(fixture.home.reorder)
                            fixture.addedTags += id to tag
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

    private fun hold(id: String) = holdAt(cardCenter(id))

    private fun holdAt(point: Offset) {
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
        val selected = mutableListOf<String>()
        val filters = mutableListOf<String>()
        val addedTags = mutableListOf<Pair<String, String>>()
        var saveCalls = 0
        val startedOrders = mutableListOf<List<String>>()
        var commits = 0
        val ids: List<String> get() = home.activeFolder?.id?.let { id ->
            home.library.entriesIn(id).map { it.entryId }
        } ?: home.bookmarks.map { it.id }
        val actions = SortActions(
            beginDrag = { visible ->
                startedOrders += visible.toList()
                home = home.copy(reorder = ReorderUiState(
                    OrderTarget.BOOKMARKS, ids, visible, inline = true, initialOrder = visible, folder = home.activeFolder,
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
                saveCalls++
                val draft = home.reorder!!
                if (draft.orderedIds != draft.initialOrder) {
                    commits++
                    val folderId = draft.folder?.id
                    home = home.copy(
                        bookmarks = if (folderId != null) home.bookmarks else
                            LibraryOrdering.reorder(home.bookmarks, BookmarkItem::id, draft.baseOrder, draft.orderedIds),
                        entries = if (folderId == null) home.entries else
                            LibraryOrdering.reorderEntries(home.library, folderId, draft.baseOrder, draft.orderedIds),
                        sorting = home.sorting.copy(bookmarks = BookmarkSortField.MANUAL),
                        reorder = null,
                    )
                } else home = home.copy(reorder = null)
            },
            cancel = { home = home.copy(reorder = null) },
        )
    }
}
