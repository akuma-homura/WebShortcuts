package io.github.homura251.webshortcuts.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.LibraryEntries
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.TagFilter
import io.github.homura251.webshortcuts.icons.IconProcessor
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.icons.IconStore
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences
import io.github.homura251.webshortcuts.ui.theme.LayoutMode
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
            selectedIconSource = IconSourceMode.GENERATED, tagIds = ids, folderId = if (i < 2) "b" else null)
    }
    private var home by mutableStateOf(HomeUiState(loading = false, bookmarks = records, tags = tags, folders = folders))
    private var addFolder: FolderRoute? = null
    private var addRequested = false

    private fun card(id: String): String {
        val row = if (home.inFolder) home.entries.single { it.bookmarkId == id }.entryId else id
        return "bookmark_card_$row"
    }

    private fun showHome(
        layout: LayoutMode = LayoutMode.GRID,
        shortcuts: ShortcutActions = ShortcutActions(),
    ): StateRestorationTester {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                WebShortcutsApp(
                    home, resolver, remember { SnackbarHostState() },
                    appearance = AppearancePreferences(layoutMode = layout), shortcuts = shortcuts,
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
                        moveSelected = { target -> home = home.copy(
                            bookmarks = home.bookmarks.map { if (it.id in home.selectedIds) it.copy(folderId = target) else it },
                            selectionMode = false, selectedIds = emptySet(),
                        ) },
                        editorFolder = { target -> home = home.copy(editor = home.editor?.copy(folderDestination = target, dirty = true)) },
                    ),
                    onPageChange = { home = home.selectPage(it) },
                    onOpenFolder = { home = home.openFolder(it) },
                    onFolderQueryChange = { home = home.copy(folderQuery = it) },
                    onNavigateBack = { home = home.navigateBack() },
                )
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
        compose.onNodeWithTag("folder_open_b").assertTextContains("2 个快捷方式").performClick()
        compose.onNodeWithTag("open_tag_filter").assertIsEnabled()
        compose.onNodeWithTag("source_filter_ALL").assertIsSelected()
        compose.onNodeWithTag(card("site-1")).assertIsDisplayed()
        compose.onNodeWithTag(card("site-2")).assertDoesNotExist()
        compose.onNodeWithTag("source_filter_LOCAL").performClick()

        compose.onNodeWithTag("nav_bookmarks").performClick()
        compose.onNodeWithTag("open_tag_filter").assertIsEnabled()
        compose.onNodeWithTag("source_filter_WEB").assertIsSelected()
        compose.onNodeWithTag(card("site-0")).assertIsDisplayed()
        compose.onNodeWithTag(card("site-1")).assertDoesNotExist()
        assertEquals(TagFilter(setOf("topic-a", "topic-b")), home.tagFilter)
        assertEquals("Site 0", home.query)

        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("source_filter_LOCAL").assertIsSelected()
        compose.onNodeWithText("清除搜索和筛选").performScrollTo().performClick()
        assertEquals(TagFilter(), home.tagFilter)
        compose.onNodeWithTag(card("site-1")).assertIsDisplayed()
        compose.onNodeWithTag(card("site-2")).assertDoesNotExist()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("folder_query").assertTextContains("doc")
        compose.onNodeWithTag("folder_open_b").assertIsDisplayed()
        compose.onNodeWithTag("folder_open_a").assertDoesNotExist()
    }

    @Test fun emptyFolderCanReceiveFirstBookmarkAndShowInPlaceActions() {
        home = home.copy(bookmarks = emptyList(), entries = emptyList())
        showHome()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("folder_index").performScrollToNode(hasTestTag("folder_open_c"))
        compose.onNodeWithTag("folder_open_c").performClick()
        compose.onNodeWithTag("empty_folder").assertIsDisplayed()
        compose.onNodeWithText("添加第一个网站").performClick()
        assertEquals(FolderRoute("c"), addFolder)
        compose.onNodeWithTag("directory_menu").performClick()
        compose.onNodeWithTag("folder_rename_c").assertExists()
        compose.onNodeWithTag("folder_manager_list").assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("folder_back").performClick()
        compose.onNodeWithTag("directory_menu").performClick()
        compose.onNodeWithTag("directory_add").assertIsDisplayed()
        compose.onNodeWithTag("directory_sort").assertExists()
        compose.onNodeWithTag("folder_manager_list").assertDoesNotExist()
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
        showHome(LayoutMode.LIST)
        compose.onNodeWithTag("bookmark_collection").performScrollToKey(home.entries.single { it.bookmarkId == "site-0" }.entryId)
        compose.onNodeWithTag("card_tag_topic-a").performScrollTo().performClick()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("Docs"))
        compose.onNodeWithTag(card("site-0")).assertIsDisplayed()
        compose.onNodeWithTag(card("site-1")).assertDoesNotExist()
        assertEquals(FolderRoute("b"), home.activeFolder)
        assertEquals(TagFilter(setOf("topic-a")), home.tagFilter)
        compose.onNodeWithTag("folder_back").performClick()
        compose.onNodeWithTag("folder_ungrouped").performClick()
        compose.onNodeWithTag("bookmark_collection").performScrollToKey(home.entries.single { it.bookmarkId == "site-2" }.entryId)
        compose.onNodeWithTag(card("site-2")).assertIsDisplayed()
        compose.onNodeWithTag("card_tag_topic-a").assertExists()
        compose.onNodeWithTag(card("site-0")).assertDoesNotExist()
        compose.onNodeWithTag("source_filter_LOCAL").performClick()
        compose.onNodeWithText("清除搜索和筛选").performScrollTo().performClick()
        assertEquals(FolderRoute(), home.activeFolder)
        assertEquals(TagFilter(), home.tagFilter)
        compose.onNodeWithTag(card("site-0")).assertDoesNotExist()
    }

    @Test fun movingASelectionChangesOnlyItsLocationAndOffersUnfiledSeparately() {
        home = home.copy(selectionMode = true, selectedIds = setOf("site-0", "site-2"))
        showHome()
        compose.onNodeWithTag("batch_move_folder").assertIsDisplayed().performClick()
        // Mixed source locations do not claim that the whole selection is currently unfiled.
        compose.onNodeWithTag("folder_clear").assertIsNotSelected()
        compose.onNodeWithTag("folder_select_c").performScrollTo().performClick()
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        assertEquals(listOf("c", "b", "c"), home.bookmarks.map { it.folderId })
        assertEquals(records.map { it.tagIds }, home.bookmarks.map { it.tagIds })
        assertEquals(false, home.selectionMode)
    }

    @Test fun invalidatedSelectionClosesTheMoveSheetAndUnlocksNavigation() {
        home = home.copy(selectionMode = true, selectedIds = setOf("site-0"))
        showHome()
        compose.onNodeWithTag("batch_move_folder").assertIsDisplayed().performClick()
        compose.onNodeWithTag("folder_list").assertExists()
        compose.runOnIdle { home = home.copy(selectionMode = false, selectedIds = emptySet()) }
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        compose.onNodeWithTag("nav_folders").assertIsEnabled()
    }

    @Test fun importedBookmarkIdsCannotCollideWithFolderRowsOrCollectionHeaders() {
        val ids = listOf("folder:children", "child-folder:child", "search")
        val imported = records.mapIndexed { i, item -> item.copy(id = ids[i], folderId = "b") }
        home = home.copy(
            bookmarks = imported,
            entries = LibraryEntries.migrate(imported).map { it.copy(entryId = it.bookmarkId) },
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

    @Test fun twoShortcutRowsInOneFolderDoNotDuplicateTheLauncherItem() {
        val owner = home.entries.first()
        home = home.copy(entries = home.entries + owner.copy(entryId = "second", sortOrder = 2))
            .selectPage(HomePage.FOLDERS)
        showHome()
        compose.onNodeWithTag("folder_open_b").assertTextContains("3 个快捷方式").performClick()
        listOf(owner.entryId, "second").forEach { key ->
            compose.onNodeWithTag("bookmark_collection").performScrollToKey(key)
            compose.onNodeWithTag("bookmark_card_$key").assertIsDisplayed()
        }
        compose.onNodeWithTag("nav_bookmarks").performClick()
        compose.onAllNodesWithTag("bookmark_card_${owner.bookmarkId}").assertCountEquals(1)
        compose.onNodeWithTag("bookmark_card_second").assertDoesNotExist()
    }

    @Test fun collapsedTrailNavigatesByIdToAnyAncestorThenDirectlyToRoot() {
        home = home.copy(
            folders = home.folders + listOf(
                BookmarkFolder("child", "Archive / Notes", "b"),
                BookmarkFolder("leaf", "Archive / Notes", "child"),
                BookmarkFolder("deep", "Web", "leaf"),
            ),
        ).selectPage(HomePage.FOLDERS).openFolder(FolderRoute("deep"))
        showHome()
        compose.onNodeWithTag("breadcrumb_current").assertTextContains("Web")
        for (tag in listOf("folder_back", "breadcrumb_root", "breadcrumb_more", "directory_menu")) {
            compose.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        compose.onNodeWithTag("breadcrumb_more").performClick()
        compose.onNodeWithTag("breadcrumb_path_child").performScrollTo().performClick()
        assertEquals(FolderRoute("child"), home.activeFolder)
        compose.onNodeWithTag("breadcrumb_b").performClick()
        assertEquals(FolderRoute("b"), home.activeFolder)
        compose.onNodeWithTag("breadcrumb_root").performClick()
        compose.onNodeWithTag("folder_index").assertIsDisplayed()
        compose.onNodeWithTag("folder_back").assertDoesNotExist()
    }

    @Test fun holdingAChildPastesOnlyTheSelectedShortcutWithoutLeavingTheParent() {
        val second = home.entries.first().copy(entryId = "second", sortOrder = 2)
        home = home.copy(folders = folders + BookmarkFolder("child", "Nested", "b"),
            entries = home.entries + second).openFolder(FolderRoute("b"))
        val selection = setOf(second.entryId)
        home = home.copy(clipboard = home.stageClipboard(selection, cut = true, epoch = 0))
        var target: FolderRoute? = null
        showHome(shortcuts = ShortcutActions(paste = { target = it }))
        compose.onNodeWithTag("clipboard_paste").assertIsNotEnabled()
        compose.onNodeWithTag("folder_open_child").performTouchInput { longClick() }
        compose.onNodeWithTag("directory_paste").assertIsEnabled().performClick()
        assertEquals(FolderRoute("child"), target)
        assertEquals(FolderRoute("b"), home.activeFolder)
        compose.onNodeWithTag("library_context_menu").assertDoesNotExist()
    }

    @Test fun cutFolderCanTravelWithBreadcrumbButCannotBePastedIntoItselfOrAChild() {
        home = home.copy(folders = home.folders + BookmarkFolder("child", "Nested", "b"))
            .selectPage(HomePage.FOLDERS).openFolder(FolderRoute("b"))
        var pasted: Pair<String, String?>? = null
        val initial = home.folders
        showHome(shortcuts = ShortcutActions(
            cutFolder = { id -> home = home.copy(clipboard = LibraryClipboard.Folder(initial.single { it.id == id }, 0L)) },
            paste = {
                pasted = (home.clipboard as LibraryClipboard.Folder).original.id to it?.id
                home = home.copy(clipboard = null)
            },
            cancel = { home = home.copy(clipboard = null) },
        ))
        compose.onNodeWithTag("directory_menu").performClick()
        compose.onNodeWithTag("folder_cut_b").performScrollTo().performClick()
        compose.onNodeWithTag("clipboard_paste").assertIsNotEnabled()
        compose.onNodeWithTag("folder_open_child").performTouchInput { longClick() }
        compose.onNodeWithTag("directory_paste").assertDoesNotExist()
        compose.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithTag("folder_open_child").performClick()
        compose.onNodeWithTag("clipboard_paste").assertIsNotEnabled()
        compose.onNodeWithTag("breadcrumb_root").performClick()
        compose.onNodeWithTag("clipboard_paste").assertIsNotEnabled()
        compose.onNodeWithTag("folder_index").performScrollToKey("folder:id:a")
        compose.onNodeWithTag("folder_open_a").assertIsDisplayed().performClick()
        compose.onNodeWithTag("clipboard_paste").assertIsEnabled()
        assertEquals(initial, home.folders)
        compose.onNodeWithTag("directory_menu").performClick()
        compose.onNodeWithTag("directory_paste").performClick()
        assertEquals("b" to "a", pasted)
        compose.onNodeWithTag("clipboard_bar").assertDoesNotExist()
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
        assertEquals("b", home.bookmarks.first().folderId)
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
        compose.onNodeWithTag("editor_folder").assertTextContains("未归档")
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
        val longList = (100..139).map { records.first().copy(id = "site-$it", createdAt = it.toLong()) }
        home = home.copy(
            bookmarks = longList, entries = LibraryEntries.migrate(longList),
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
        compose.runOnIdle { home = idle.copy(selectionMode = true, selectedIds = setOf(ids.first())) }
        compose.onNodeWithTag("nav_folders").assertDoesNotExist()
        compose.onNodeWithTag("batch_move_folder").assertIsDisplayed()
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
