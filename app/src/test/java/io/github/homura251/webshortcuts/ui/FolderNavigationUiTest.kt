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
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.TagFilter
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
    private val tags = listOf(BookmarkTag("a", "Work"), BookmarkTag("b", "Docs"), BookmarkTag("c", "Later"))
    private val records = listOf(setOf("a", "b"), setOf("b"), emptySet()).mapIndexed { i, ids ->
        BookmarkItem(id = "site-$i", title = "Site $i", url = "https://site$i.test/",
            selectedIconSource = IconSourceMode.GENERATED, tagIds = ids)
    }
    private var home by mutableStateOf(HomeUiState(loading = false, bookmarks = records, tags = tags))
    private var addFilter: TagFilter? = null

    private fun showHome(): StateRestorationTester {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                WebShortcutsApp(
                    home, resolver, remember { SnackbarHostState() },
                    onQueryChange = { home = home.copy(query = it) },
                    onSourceFilterChange = { home = home.copy(sourceFilter = it) },
                    onAdd = { addFilter = home.tagFilter }, onEdit = {}, onOpen = {}, onPin = {},
                    onUpdateShortcut = {}, onRefresh = {}, onRefreshAll = {}, onDelete = {},
                    onDismissEditor = {}, onTitleChange = {}, onUrlChange = {}, onUrlFocusLost = {},
                    onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                    tagActions = TagActions(
                        filter = { home = home.copy(tagFilter = it) },
                        catalogNameChange = { home = home.copy(newTagName = it, tagError = null) },
                        create = { home = home.copy(tagSaving = true, tagError = null) },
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
        home = home.copy(query = "Site 0", sourceFilter = SourceFilter.WEB, tagFilter = TagFilter(setOf("a", "b")))
        showHome()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("bookmark_collection").assertDoesNotExist()
        compose.onNodeWithTag("folder_query").performTextInput("doc")
        compose.onNodeWithTag("folder_open_a").assertDoesNotExist()
        compose.onNodeWithTag("folder_open_b").assertTextContains("2 条收藏").performClick()
        compose.onNodeWithTag("open_tag_filter").assertDoesNotExist()
        compose.onNodeWithTag("source_filter_ALL").assertIsSelected()
        compose.onNodeWithTag("bookmark_card_site-1").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-2").assertDoesNotExist()
        compose.onNodeWithTag("source_filter_LOCAL").performClick()

        compose.onNodeWithTag("nav_bookmarks").performClick()
        compose.onNodeWithTag("open_tag_filter").assertIsEnabled()
        compose.onNodeWithTag("source_filter_WEB").assertIsSelected()
        compose.onNodeWithTag("bookmark_card_site-0").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-1").assertDoesNotExist()
        assertEquals(TagFilter(setOf("a", "b")), home.tagFilter)
        assertEquals("Site 0", home.query)

        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("source_filter_LOCAL").assertIsSelected()
        compose.onNodeWithText("清除搜索和来源筛选").performScrollTo().performClick()
        assertEquals(TagFilter(setOf("b")), home.tagFilter)
        compose.onNodeWithTag("bookmark_card_site-1").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-2").assertDoesNotExist()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("folder_query").assertTextContains("doc")
        compose.onNodeWithTag("folder_open_b").assertIsDisplayed()
        compose.onNodeWithTag("folder_open_a").assertDoesNotExist()
    }

    @Test fun emptyFolderCanReceiveFirstBookmarkAndOpenTheExistingManager() {
        home = home.copy(bookmarks = emptyList())
        showHome()
        compose.onNodeWithTag("nav_folders").performClick()
        compose.onNodeWithTag("folder_index").performScrollToNode(hasTestTag("folder_open_c"))
        compose.onNodeWithTag("folder_open_c").performClick()
        compose.onNodeWithTag("empty_folder").assertIsDisplayed()
        compose.onNodeWithText("添加第一个网站").performClick()
        assertEquals(TagFilter(setOf("c")), addFilter)
        compose.onNodeWithTag("folder_back").performClick()
        compose.onNodeWithTag("folder_manage").performClick()
        compose.onNodeWithTag("manage_tag_search").assertIsDisplayed()
    }

    @Test fun cardTagNavigatesToAnotherFolderAndUngroupedShowsOnlyUnfiledBookmarks() {
        home = home.selectPage(HomePage.FOLDERS).openFolder(TagFilter(setOf("a")))
        showHome()
        compose.onNodeWithTag("card_tag_b").performScrollTo().performClick()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("Docs"))
        compose.onNodeWithTag("bookmark_card_site-1").assertIsDisplayed()
        compose.onNodeWithTag("folder_back").performClick()
        compose.onNodeWithTag("folder_ungrouped").performClick()
        compose.onNodeWithTag("bookmark_card_site-2").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-0").assertDoesNotExist()
        compose.onNodeWithTag("source_filter_LOCAL").performClick()
        compose.onNodeWithText("清除搜索和来源筛选").performScrollTo().performClick()
        assertEquals(TagFilter(untagged = true), home.tagFilter)
        compose.onNodeWithTag("bookmark_card_site-0").assertDoesNotExist()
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
        compose.runOnIdle { home = home.copy(tagSaving = false, tagError = "保存失败") }
        compose.onNodeWithTag("folder_create_error").assertTextContains("保存失败")
        name.assertTextContains("Research").performClick().assertIsFocused()
        name.performImeAction()
        compose.onNodeWithTag("folder_create_confirm").assertIsNotEnabled()
        // The repository may emit its updated catalog before the write callback clears the draft.
        compose.runOnIdle { home = home.copy(tags = home.tags + BookmarkTag("research", "Research")) }
        name.assertExists()
        compose.runOnIdle { home = home.copy(newTagName = "", tagSaving = false) }
        name.assertDoesNotExist()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("Research"))
        assertEquals(TagFilter(setOf("research")), home.folder)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w640dp-h360dp-land")
    fun landscapeRestoresIndependentCollectionAndFolderIndexScrollPositions() {
        home = home.copy(
            bookmarks = (100..139).map { records.first().copy(id = "site-$it", createdAt = it.toLong()) },
            tags = tags + (100..139).map { BookmarkTag("id-$it", "Folder $it") },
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
        compose.onNodeWithTag("nav_folders").assertIsNotEnabled()
        compose.runOnIdle { home = idle.copy(transferBusy = true) }
        compose.onNodeWithTag("nav_folders").assertIsNotEnabled()
        compose.runOnIdle { home = idle.copy(importingLocal = true) }
        compose.onNodeWithTag("nav_folders").assertIsNotEnabled()
        compose.runOnIdle { home = idle.selectPage(HomePage.FOLDERS).copy(tagSaving = true) }
        compose.onNodeWithTag("nav_bookmarks").assertIsNotEnabled()
        compose.onNodeWithTag("add_folder").assertIsNotEnabled()
        compose.onNodeWithTag("folder_open_b").assertIsNotEnabled()
        compose.onNodeWithTag("folder_sort").assertIsNotEnabled()
        compose.runOnIdle { home = home.copy(tagSaving = false) }
        compose.onNodeWithTag("nav_bookmarks").assertIsEnabled()
        compose.onNodeWithTag("folder_sort").performClick()
        compose.onNodeWithTag("sort_tags_NAME").assertIsDisplayed()
    }
}
