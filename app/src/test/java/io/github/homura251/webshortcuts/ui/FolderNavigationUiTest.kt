package io.github.homura251.webshortcuts.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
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

    private fun showHome() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                WebShortcutsApp(
                    home, resolver, remember { SnackbarHostState() },
                    onQueryChange = { home = home.copy(query = it) },
                    onSourceFilterChange = { home = home.copy(sourceFilter = it) },
                    onAdd = { addFilter = home.tagFilter }, onEdit = {}, onOpen = {}, onPin = {},
                    onUpdateShortcut = {}, onRefresh = {}, onRefreshAll = {}, onDelete = {},
                    onDismissEditor = {}, onTitleChange = {}, onUrlChange = {}, onUrlFocusLost = {},
                    onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                    tagActions = TagActions(filter = { home = home.copy(tagFilter = it) }),
                )
            }
        }
    }

    @Test fun pickingOneFolderReplacesTheIntersectionAndKeepsSearchAndSource() {
        home = home.copy(query = "Site", sourceFilter = SourceFilter.WEB, tagFilter = TagFilter(setOf("a", "b")))
        showHome()
        compose.onNodeWithTag("open_folders").performClick()
        compose.onNodeWithTag("folder_search").performTextInput("doc")
        compose.onNodeWithTag("folder_select_a").assertDoesNotExist()
        compose.onNodeWithTag("folder_select_b").assertTextContains("2 条收藏").performClick()
        compose.onNodeWithTag("folder_search").assertDoesNotExist()
        assertEquals(TagFilter(setOf("b")), home.tagFilter)
        assertEquals("Site", home.query)
        assertEquals(SourceFilter.WEB, home.sourceFilter)
        compose.onNodeWithTag("open_folders").assertTextContains("Docs").performClick()
        compose.onNodeWithTag("folder_ungrouped").performClick()
        assertEquals(TagFilter(untagged = true), home.tagFilter)
        compose.onNodeWithTag("bookmark_card_site-2").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-0").assertDoesNotExist()
        compose.onNodeWithTag("open_folders").performClick()
        compose.onNodeWithTag("folder_clear").performClick()
        assertEquals(TagFilter(), home.tagFilter)
    }

    @Test fun emptyFolderCanReceiveFirstBookmarkAndOpenTheExistingManager() {
        home = home.copy(bookmarks = emptyList())
        showHome()
        compose.onNodeWithTag("open_folders").performClick()
        compose.onNodeWithTag("folder_list").performScrollToNode(hasTestTag("folder_select_c"))
        compose.onNodeWithTag("folder_select_c").performClick()
        compose.onNodeWithTag("empty_folder").assertIsDisplayed()
        compose.onNodeWithText("添加第一个网站").performClick()
        assertEquals(TagFilter(setOf("c")), addFilter)
        compose.onNodeWithTag("open_folders").performClick()
        compose.onNodeWithTag("folder_list").performScrollToNode(hasTestTag("folder_manage"))
        compose.onNodeWithTag("folder_manage").performClick()
        compose.onNodeWithTag("manage_tag_search").assertIsDisplayed()
    }

    @Test fun resettingAnEmptySearchStaysInTheFolder() {
        home = home.copy(tagFilter = TagFilter(setOf("a")), query = "no results", sourceFilter = SourceFilter.LOCAL)
        showHome()
        compose.onNodeWithText("清除搜索和来源筛选").performScrollTo().performClick()
        assertEquals(TagFilter(setOf("a")), home.tagFilter)
        assertEquals("", home.query)
        assertEquals(SourceFilter.ALL, home.sourceFilter)
        compose.onNodeWithTag("bookmark_card_site-0").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_site-1").assertDoesNotExist()
    }

    @Test fun inlineDragAndTransferFreezeTheFolderScope() {
        val ids = records.map { it.id }
        home = home.copy(reorder = ReorderUiState(OrderTarget.BOOKMARKS, ids, ids, inline = true, initialOrder = ids))
        showHome()
        compose.onNodeWithTag("open_folders").assertIsNotEnabled()
        compose.runOnIdle { home = home.copy(reorder = null, transferBusy = true) }
        compose.onNodeWithTag("open_folders").assertIsNotEnabled()
        compose.runOnIdle { home = home.copy(transferBusy = false) }
        compose.onNodeWithTag("open_folders").assertIsEnabled()
    }
}
