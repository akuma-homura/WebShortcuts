package io.github.homura251.webshortcuts.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.FolderEntry
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.data.place
import io.github.homura251.webshortcuts.icons.IconProcessor
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.icons.IconStore
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FolderNavigationUiTest {
    @get:Rule val compose = createComposeRule()
    private val folders = listOf(BookmarkFolder("a", "Work"), BookmarkFolder("b", "Docs"), BookmarkFolder("c", "Later"))
    private val tags = listOf(BookmarkTag("topic-a", "工作"), BookmarkTag("topic-b", "稍后读"))
    private val records = listOf(setOf("topic-a", "topic-b"), setOf("topic-b"), setOf("topic-a")).mapIndexed { i, ids ->
        BookmarkItem(id = "site-$i", title = "Site $i", url = "https://site$i.test/",
            selectedIconSource = IconSourceMode.GENERATED, tagIds = ids)
    }
    private var home by mutableStateOf(HomeUiState(loading = false, bookmarks = records, tags = tags, folders = folders,
        entries = listOf(FolderEntry("row-0", "site-0", "b", 0), FolderEntry("row-1", "site-1", "b", 1))))
    private var addFolder: FolderRoute? = null
    private var addRequested = false

    private fun showHome(fontScale: Float = 1f): StateRestorationTester {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                WebShortcutsTheme(dynamicColor = false) {
                    WebShortcutsApp(
                        home, resolver, remember { SnackbarHostState() },
                        onQueryChange = { home = home.copy(query = it) },
                        onSourceFilterChange = { home = home.copy(sourceFilter = it) },
                        onAdd = { addFolder = home.activeFolder; addRequested = true }, onEdit = {}, onOpen = {}, onPin = {},
                        onUpdateShortcut = {}, onRefresh = {}, onRefreshAll = {}, onDelete = {},
                        onDismissEditor = {}, onTitleChange = {}, onUrlChange = {}, onUrlFocusLost = {},
                        onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                        tagActions = TagActions(
                            filter = { home = home.copy(tagFilter = it) },
                            toggleFilter = { home = home.copy(tagFilter = home.tagFilter.toggle(it)) },
                        ),
                        folderActions = FolderActions(
                            nameChange = { home = home.copy(newFolderName = it, folderError = null) },
                            create = { _, _ -> home = home.copy(folderSaving = true, folderError = null) },
                            editorFolder = { target -> home = home.copy(editor = home.editor?.copy(folderDestination = target, dirty = true)) },
                        ),
                        selectionActions = SelectionActions(
                            begin = { home = home.copy(selectionMode = true) },
                            cancel = { home = home.copy(selectionMode = false, selection = emptySet()) },
                            toggle = { key -> home = home.copy(selectionMode = true,
                                selection = if (key in home.selection) home.selection - key else home.selection + key) },
                            selectAll = { home = home.copy(selection = home.visibleKeys()) },
                            add = { target ->
                                val ids = LibrarySelection(home.selection, home.library).occurrences
                                val next = home.library.place(target, addBookmarkIds = ids)
                                home = home.copy(entries = next.entries, folders = next.folders, selectionMode = false, selection = emptySet())
                            },
                        ),
                        onPageChange = { home = home.selectPage(it) },
                        onOpenFolder = { home = home.openFolder(it) },
                        onFolderQueryChange = { home = home.copy(folderQuery = it) },
                        onNavigateBack = { home = home.navigateBack() },
                    )
                }
            }
        }
        return restoration
    }

    @Test fun switchingTabsPreservesTheCollectionIntersectionAndIndependentFolderSearch() {
        home = home.copy(query = "Site 0", sourceFilter = SourceFilter.WEB, tagFilter = TagFilter(setOf("topic-a", "topic-b")))
        showHome()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("bookmark_collection").assertDoesNotExist()
        compose.onNodeWithTag("folder_query").performTextInput("doc")
        compose.onNodeWithTag("folder_open_a").assertDoesNotExist()
        compose.onNodeWithTag("folder_open_b").assertTextContains("2 条收藏").performClick()
        compose.onNodeWithTag("open_tag_filter").assertIsEnabled()
        compose.onNodeWithTag("source_filter_ALL").assertIsSelected()
        compose.onNodeWithTag("bookmark_card_row-1").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-2").assertDoesNotExist()
        compose.onNodeWithTag("source_filter_LOCAL").performClick()

        compose.onNodeWithTag("nav_bookmarks").performClick()
        compose.onNodeWithTag("open_tag_filter").assertIsEnabled()
        compose.onNodeWithTag("source_filter_WEB").assertIsSelected()
        compose.onNodeWithTag("bookmark_card_site-0").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-1").assertDoesNotExist()
        assertEquals(TagFilter(setOf("topic-a", "topic-b")), home.tagFilter)
        assertEquals("Site 0", home.query)

        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("source_filter_LOCAL").assertIsSelected()
        compose.onNodeWithText("清除搜索和筛选").performScrollTo().performClick()
        assertEquals(TagFilter(), home.tagFilter)
        compose.onNodeWithTag("bookmark_card_row-1").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-2").assertDoesNotExist()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("folder_query").assertTextContains("doc")
        compose.onNodeWithTag("folder_open_b").assertIsDisplayed()
        compose.onNodeWithTag("folder_open_a").assertDoesNotExist()
    }

    @Test fun emptyFolderCanReceiveFirstBookmarkAndTheIndexOffersInPlaceSelection() {
        home = home.copy(bookmarks = emptyList(), entries = emptyList())
        showHome()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("folder_index").performScrollToNode(hasTestTag("folder_open_c"))
        compose.onNodeWithTag("folder_open_c").performClick()
        compose.onNodeWithTag("empty_folder").assertIsDisplayed()
        compose.onNodeWithText("添加第一个网站").performClick()
        assertEquals(FolderRoute("c"), addFolder)
        compose.onNodeWithTag("folder_back").performClick()
        compose.onNodeWithTag("folder_manage").assertDoesNotExist()
        compose.onNodeWithContentDescription("更多选项").performClick()
        compose.onNodeWithTag("begin_selection").performClick()
        compose.onNodeWithTag("selection_bar").assertIsDisplayed()
        compose.onNodeWithTag("folder_open_c").performClick()
        assertEquals(setOf(SelectionKey.Folder("c")), home.selection)
        compose.onNodeWithTag("batch_rename").assertIsDisplayed()
        compose.onNodeWithTag("folder_manager_query").assertDoesNotExist()
    }

    @Test fun theFolderIndexAddsToTheSameBookmarkLibrary() {
        home = home.selectPage(HomePage.FOLDERS)
        showHome()
        compose.onNodeWithTag("add_bookmark").assertIsDisplayed().performClick()
        assertEquals(true, addRequested)
        assertEquals(null, addFolder)
        assertEquals(records, home.bookmarks)
        compose.onNodeWithTag("add_folder").assertExists()
    }

    @Test fun cardLabelFiltersInsideTheFolderAndUnfiledMayStillHaveLabels() {
        home = home.selectPage(HomePage.FOLDERS).openFolder(FolderRoute("b"))
        showHome()
        compose.onNodeWithTag("card_tag_topic-a").performScrollTo().performClick()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("Docs"))
        compose.onNodeWithTag("bookmark_card_row-0").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_row-1").assertDoesNotExist()
        assertEquals(FolderRoute("b"), home.activeFolder)
        assertEquals(TagFilter(setOf("topic-a")), home.tagFilter)
        compose.onNodeWithTag("folder_back").performClick()
        compose.onNodeWithTag("folder_ungrouped").performClick()
        compose.onNodeWithTag("bookmark_card_site-2").assertIsDisplayed()
        compose.onNodeWithTag("card_tag_topic-a").assertExists()
        compose.onNodeWithTag("bookmark_card_site-0").assertDoesNotExist()
        compose.onNodeWithTag("source_filter_LOCAL").performClick()
        compose.onNodeWithText("清除搜索和筛选").performScrollTo().performClick()
        assertEquals(FolderRoute(), home.activeFolder)
        assertEquals(TagFilter(), home.tagFilter)
        compose.onNodeWithTag("bookmark_card_site-0").assertDoesNotExist()
    }

    @Test fun addingASelectionCreatesOccurrencesAndPreservesExistingLocations() {
        home = home.copy(selectionMode = true, selection = setOf(SelectionKey.Bookmark("site-0"), SelectionKey.Bookmark("site-2")))
        showHome()
        compose.onNodeWithTag("batch_add_folder").assertIsDisplayed().performClick()
        compose.onNodeWithTag("folder_clear").assertDoesNotExist()
        compose.onNodeWithTag("folder_select_c").performScrollTo().performClick()
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        assertEquals(listOf("b", "b", "c", "c"), home.entries.map { it.folderId })
        assertEquals(listOf("site-0", "site-2"), home.library.entriesIn("c").map { it.bookmarkId })
        assertEquals(records.map { it.tagIds }, home.bookmarks.map { it.tagIds })
        assertEquals(false, home.selectionMode)
    }

    @Test fun invalidatedSelectionClosesTheMoveSheetAndUnlocksNavigation() {
        home = home.copy(selectionMode = true, selection = setOf(SelectionKey.Bookmark("site-0")))
        showHome()
        compose.onNodeWithTag("batch_add_folder").assertIsDisplayed().performClick()
        compose.onNodeWithTag("folder_list").assertExists()
        compose.runOnIdle { home = home.copy(selectionMode = false, selection = emptySet()) }
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        compose.onNodeWithTag("nav_folders").assertIsEnabled()
    }

    @Test fun importedBookmarkIdsCannotCollideWithFolderRowsOrCollectionHeaders() {
        val ids = listOf("folder:children", "child-folder:child", "search")
        home = home.copy(
            bookmarks = records.mapIndexed { i, item -> item.copy(id = ids[i]) },
            entries = ids.mapIndexed { i, id -> FolderEntry(id, id, "b", i) },
            folders = folders + BookmarkFolder("child", "Reference", "b"),
        ).selectPage(HomePage.FOLDERS).openFolder(FolderRoute("b"))
        showHome()
        compose.onNodeWithTag("folder_open_child").assertExists()
        ids.forEach { id ->
            // A lazy grid need not compose an offscreen card until its stable key is requested.
            compose.onNodeWithTag("bookmark_collection").performScrollToKey(id)
            compose.onNodeWithTag("bookmark_card_$id").assertIsDisplayed()
        }
    }

    @Test fun selectingAChildAndRepeatedOccurrencesShowsOnlyAtomicActionsAndCountsEveryRow() {
        home = home.copy(
            folders = home.folders + BookmarkFolder("child", "Reference", "b"),
            entries = home.entries + FolderEntry("second", "site-0", "b", 2),
        ).openFolder(FolderRoute("b"))
        showHome()
        compose.onNodeWithContentDescription("更多选项").performClick()
        compose.onNodeWithTag("begin_selection").performClick()
        compose.onNodeWithTag("folder_open_child").performScrollTo().performClick()
        compose.onNodeWithTag("batch_rename").assertIsEnabled()
        compose.onNodeWithTag("bookmark_collection").performScrollToKey("second")
        compose.onNodeWithTag("bookmark_card_second").performClick()
        assertEquals(setOf(SelectionKey.Folder("child"), SelectionKey.Entry("second")), home.selection)
        compose.onNodeWithTag("batch_rename").assertDoesNotExist()
        compose.onNodeWithTag("batch_add_folder").assertDoesNotExist()
        compose.onNodeWithTag("selection_more").assertDoesNotExist()
        compose.onNodeWithTag("batch_move_folder").assertIsEnabled()
        compose.onNodeWithTag("select_all_bookmarks").performClick()
        assertEquals(setOf(SelectionKey.Folder("child"), SelectionKey.Entry("row-0"),
            SelectionKey.Entry("row-1"), SelectionKey.Entry("second")), home.selection)
        compose.onNodeWithTag("library_title").assertTextContains("已选择 4 项")
        compose.onNodeWithTag("batch_delete_folders").performClick()
        compose.onNodeWithText("1 个文件夹", substring = true).assertTextContains("另外选中的 3 处放置", substring = true)
        compose.onNodeWithTag("confirm_library_removal").assertIsEnabled().assertTextContains("移除")
    }

    @Test fun folderOnlyDeletionDoesNotClaimExtraPlacementsAndLargeTextKeepsTheCount() {
        home = home.copy(page = HomePage.FOLDERS, selectionMode = true, selection = setOf(SelectionKey.Folder("a")))
        showHome(fontScale = 2f)
        compose.onNodeWithTag("library_title").assertTextContains("1 项").assertContentDescriptionEquals("已选择 1 项")
        compose.onNodeWithTag("batch_delete_folders").performClick()
        compose.onNodeWithText("1 个文件夹", substring = true).assertTextContains("未分类", substring = true)
        compose.onNodeWithText("0 处放置", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("confirm_library_removal").assertTextContains("删除")
    }

    @Test fun singlePlacementCanBeCopiedInPlaceAndPermanentRemovalWarnsAboutAllLocations() {
        home = home.copy(
            selectionMode = true, selection = setOf(SelectionKey.Entry("row-0")),
            entries = home.entries + FolderEntry("elsewhere", "site-0", "c", 0),
            page = HomePage.FOLDERS, folder = FolderRoute("b"),
        )
        showHome()
        compose.onNodeWithTag("batch_unlink").assertIsDisplayed()
        compose.onNodeWithTag("batch_add_folder").performClick()
        compose.onNodeWithTag("folder_select_b").performScrollTo().assertIsEnabled().performClick()
        assertEquals(2, home.library.entriesIn("b").count { it.bookmarkId == "site-0" })
        compose.onNodeWithTag("bookmark_collection").performScrollToKey("row-0")
        compose.onNodeWithTag("bookmark_menu_row-0").performClick()
        compose.onNodeWithTag("select_bookmark_row-0").performClick()
        compose.onNodeWithTag("selection_more").performClick()
        compose.onNodeWithTag("batch_edit").assertIsEnabled()
        compose.onNodeWithTag("batch_add_tags").assertIsEnabled()
        compose.onNodeWithTag("batch_remove_tags").assertIsEnabled()
        compose.onNodeWithTag("batch_delete_permanently").performClick()
        compose.onNodeWithText("共出现在 3 个位置", substring = true).assertTextContains("桌面快捷方式", substring = true)
        compose.onNodeWithTag("confirm_library_removal").assertIsDisplayed().assertTextContains("彻底删除")
        assertEquals(records, home.bookmarks)
    }

    @Test fun breadcrumbsScrollToTheCurrentFolderAndRemainReadableButLockedWhileSelecting() {
        val path = List(6) { index -> BookmarkFolder("level-$index", "目录层级$index", if (index == 0) null else "level-${index - 1}") }
        home = home.copy(folders = folders + path).openFolder(FolderRoute("level-5"))
        showHome(fontScale = 2f)
        val bar = compose.onNodeWithTag("folder_breadcrumbs")
        val last = compose.onNodeWithTag("breadcrumb_folder_level-5").assertIsDisplayed().assertIsSelected()
            .assertHasNoClickAction().assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
        assertEquals(last.size.width.toFloat(), last.boundsInRoot.width, 1f)
        assertEquals(last.size.height.toFloat(), last.boundsInRoot.height, 1f)
        bar.performScrollToKey("folder:level-2")
        compose.onNodeWithTag("breadcrumb_folder_level-2").assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(FolderRoute("level-2"), home.activeFolder)
        compose.onNodeWithTag("breadcrumb_folder_level-2").assertIsSelected().assertHasNoClickAction()
        compose.runOnIdle { home = home.copy(selectionMode = true) }
        bar.performScrollToKey("root")
        compose.onNodeWithTag("breadcrumb_root").assertIsNotEnabled()
        compose.onNodeWithTag("breadcrumb_folder_level-0").assertIsNotEnabled()
        compose.onNodeWithTag("cancel_selection").performClick()
        compose.onNodeWithTag("breadcrumb_root").assertIsEnabled().performClick()
        assertEquals(true, home.folderIndex)
        bar.assertDoesNotExist()
        compose.onNodeWithTag("folder_ungrouped").performScrollTo().performClick()
        compose.onNodeWithTag("breadcrumb_unfiled").assertIsDisplayed().assertIsSelected().assertHasNoClickAction()
        compose.onNodeWithTag("breadcrumb_root").performClick()
        assertEquals(true, home.folderIndex)
    }

    @Test fun nestedFoldersReturnToTheirParentAndLabelsHaveASeparateManager() {
        home = home.copy(folders = home.folders + BookmarkFolder("child", "Reference", "b"))
            .selectPage(HomePage.FOLDERS).openFolder(FolderRoute("b"))
        showHome()
        compose.onNodeWithTag("folder_open_child").performScrollTo().performClick()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("Reference"))
        compose.onNodeWithTag("folder_back").performClick()
        assertEquals(FolderRoute("b"), home.activeFolder)
        compose.onNodeWithContentDescription("更多选项").performClick()
        compose.onNodeWithTag("manage_tags").performClick()
        compose.onNodeWithTag("manage_tag_search").assertIsDisplayed()
        compose.onNodeWithTag("folder_manager_list").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h800dp")
    fun editorChoosesAFolderWithoutChangingItsLabelDraftOrSavedBookmark() {
        home = home.copy(editor = EditorUiState(
            id = "site-0", isNew = false, title = "Site 0", url = "https://site0.test/",
            mode = IconSourceMode.GENERATED, folderDestination = FolderDestination.Existing("b"), tagIds = setOf("topic-a"),
        ))
        showHome()
        compose.onNodeWithTag("editor_folder").performScrollTo().performClick()
        compose.onNodeWithTag("folder_select_c").performScrollTo().performClick()
        compose.onNodeWithTag("editor_folder").assertTextContains("Later")
        assertEquals("c", home.editor?.folderId)
        assertEquals(setOf("topic-a"), home.editor?.tagIds)
        assertEquals("b", home.entries.first().folderId)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h800dp")
    fun firstBookmarkCanStageTheFirstFolderAndChangeItsMind() {
        home = HomeUiState(loading = false, editor = EditorUiState(id = "first", isNew = true))
        showHome()
        compose.onNodeWithTag("editor_folder").performScrollTo().performClick()
        compose.onNodeWithTag("editor_create_folder").assertTextContains("新建文件夹").performClick()
        compose.onNodeWithTag("folder_create_parent").assertDoesNotExist()
        compose.onNodeWithTag("folder_create_name").assertIsFocused().performTextInput("Personal")
        compose.onNodeWithTag("folder_create_confirm").performClick()
        compose.onNodeWithTag("editor_folder").assertTextContains("Personal（待新建）").performClick()
        assertEquals(FolderDestination.New("Personal"), home.editor?.folderDestination)
        compose.onNodeWithTag("folder_clear").performClick()
        compose.onNodeWithTag("editor_folder").assertTextContains("未分类")
        assertEquals(null, home.editor?.folderDestination)
        assertEquals(emptyList<BookmarkFolder>(), home.folders)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h800dp")
    fun editorRetainsTheNameWhileResolvingAConflictAndChangingParents() {
        home = home.copy(
            editor = EditorUiState(id = "site-0", isNew = false, tagIds = setOf("topic-a"),
                folderDestination = FolderDestination.Existing("b")),
            folders = folders + BookmarkFolder("child", "Read", "b"),
        )
        showHome()
        compose.onNodeWithTag("editor_folder").performScrollTo().performClick()
        compose.onNodeWithTag("editor_create_folder").performClick()
        compose.onNodeWithTag("folder_create_name").performTextInput("read")
        compose.onNodeWithTag("folder_create_error").assertTextContains("这里已有同名文件夹")
        compose.onNodeWithTag("folder_create_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("folder_create_parent").assertTextContains("Docs").performScrollTo().performClick()
        compose.onNodeWithTag("folder_clear").assertTextContains("顶层")
        compose.onNodeWithTag("folder_select_a").performScrollTo().performClick()
        compose.onNodeWithTag("folder_create_name").assertTextContains("read")
        compose.onNodeWithTag("folder_create_confirm").performClick()
        compose.onNodeWithTag("editor_folder").assertTextContains("Work / read（待新建）")
        assertEquals(FolderDestination.New("read", "a"), home.editor?.folderDestination)
        assertEquals(setOf("topic-a"), home.editor?.tagIds)
        assertEquals(records, home.bookmarks)
    }

    // Robolectric can loop measuring a text field in a platform dialog above its default 320dp width.
    // Keep only this dialog test at the default width. https://github.com/robolectric/robolectric/issues/8460
    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h800dp")
    fun createFolderKeepsFailedDraftAndOpensOnlyAfterTheSuccessfulWrite() {
        home = home.selectPage(HomePage.FOLDERS)
        showHome()
        compose.onNodeWithTag("add_folder").performClick()
        val name = compose.onNodeWithTag("folder_create_name")
        name.assertIsFocused().performTextInput("Research")
        compose.onNodeWithTag("folder_create_confirm").performClick()
        compose.onNodeWithTag("folder_create_confirm").assertIsNotEnabled()
        compose.runOnIdle { home = home.copy(folderSaving = false, folderError = "保存失败") }
        compose.onNodeWithTag("folder_create_error").assertTextContains("保存失败")
        name.assertTextContains("Research").performClick().assertIsFocused()
        name.performImeAction()
        compose.onNodeWithTag("folder_create_confirm").assertIsNotEnabled()
        // The repository may emit its updated catalog before the write callback clears the draft.
        compose.runOnIdle { home = home.copy(folders = home.folders + BookmarkFolder("research", "Research")) }
        name.assertExists()
        compose.runOnIdle { home = home.copy(newFolderName = "", folderSaving = false) }
        name.assertDoesNotExist()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("Research"))
        assertEquals(FolderRoute("research"), home.folder)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w640dp-h360dp-land")
    fun landscapeRestoresIndependentCollectionAndFolderIndexScrollPositions() {
        home = home.copy(
            bookmarks = (100..139).map { records.first().copy(id = "site-$it", createdAt = it.toLong()) },
            entries = emptyList(),
            folders = folders + (100..139).map { BookmarkFolder("id-$it", "Folder $it") },
        )
        val restoration = showHome()
        compose.onNodeWithTag("bookmark_collection").performScrollToKey("site-101")
        compose.onNodeWithTag("bookmark_card_site-101").assertIsDisplayed()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("folder_index").performScrollToKey("folder:id:id-138")
        compose.onNodeWithTag("folder_open_id-138").assertIsDisplayed().performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("folder_back").performClick()
        compose.onNodeWithTag("folder_open_id-138").assertIsDisplayed()
        compose.onNodeWithTag("nav_bookmarks").performClick()
        compose.onNodeWithTag("bookmark_card_site-101").assertIsDisplayed()
    }

    @Test fun inlineDragSelectionAndWritesFreezeNavigationUntilReleased() {
        val ids = records.map { it.id }
        val idle = home
        home = idle.copy(reorder = ReorderUiState(OrderTarget.BOOKMARKS, ids, ids, inline = true, initialOrder = ids))
        showHome()
        compose.onNodeWithTag("nav_folders").assertIsNotEnabled()
        compose.onNodeWithTag("add_bookmark").assertIsNotEnabled()
        compose.runOnIdle { home = idle.copy(selectionMode = true, selection = setOf(SelectionKey.Bookmark(ids.first()))) }
        compose.onNodeWithTag("nav_folders").assertDoesNotExist()
        compose.onNodeWithTag("batch_add_folder").assertIsDisplayed()
        compose.runOnIdle { home = idle.copy(transferBusy = true) }
        compose.onNodeWithTag("nav_folders").assertIsNotEnabled()
        compose.runOnIdle { home = idle.copy(importingLocal = true) }
        compose.onNodeWithTag("nav_folders").assertIsNotEnabled()
        compose.runOnIdle { home = idle.selectPage(HomePage.FOLDERS).copy(folderSaving = true) }
        compose.onNodeWithTag("nav_bookmarks").assertIsNotEnabled()
        compose.onNodeWithTag("add_folder").assertIsNotEnabled()
        compose.onNodeWithTag("folder_open_b").assertIsNotEnabled()
        compose.onNodeWithTag("folder_sort").assertIsNotEnabled()
        compose.runOnIdle { home = home.copy(folderSaving = false) }
        compose.onNodeWithTag("nav_bookmarks").assertIsEnabled()
        compose.onNodeWithTag("folder_sort").performClick()
        compose.onNodeWithTag("sort_folders_NAME").assertIsDisplayed()
    }
}
