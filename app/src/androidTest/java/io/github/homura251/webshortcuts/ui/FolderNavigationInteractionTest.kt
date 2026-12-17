package io.github.homura251.webshortcuts.ui

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderPicker
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.LibraryEntries
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.data.LibrarySortPreferences
import io.github.homura251.webshortcuts.data.FolderSortField
import io.github.homura251.webshortcuts.icons.IconProcessor
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.icons.IconStore
import io.github.homura251.webshortcuts.transfer.ImportPreview
import io.github.homura251.webshortcuts.transfer.TransferFormat
import io.github.homura251.webshortcuts.transfer.TransferPhase
import io.github.homura251.webshortcuts.transfer.TransferUiState
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences
import io.github.homura251.webshortcuts.ui.theme.LayoutMode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

class FolderNavigationInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun folderTabOpensAnInPageDirectoryThenShowsOnlyTheChosenFolder() {
        val folders = listOf(
            BookmarkFolder("docs", "开发文档"), BookmarkFolder("design", "设计参考"),
            BookmarkFolder("reading", "稍后阅读"), BookmarkFolder("travel", "旅行计划"),
            BookmarkFolder("apis", "API 参考", "docs"),
        )
        val items = listOf(
            Triple("Kotlin 语言文档", "https://kotlinlang.org/", setOf("docs")),
            Triple("Android 开发者指南", "https://developer.android.com/", setOf("docs")),
            Triple("Material Design 3", "https://m3.material.io/", setOf("design", "reading")),
            Triple("维基百科", "https://zh.wikipedia.org/", emptySet<String>()),
        ).mapIndexed { index, (title, url, tags) ->
            BookmarkItem(
                id = "page-$index", title = title, url = url, createdAt = index + 1L,
                selectedIconSource = IconSourceMode.GENERATED, folderId = tags.firstOrNull(),
                tagIds = if (index == 1 || index == 2) setOf("learn") else emptySet(),
            )
        }
        val entries = LibraryEntries.migrate(items)
        fun key(index: Int) = entries.single { it.bookmarkId == "page-$index" }.entryId
        compose.showLibrary(HomeUiState(loading = false, bookmarks = items, folders = folders,
            tags = listOf(BookmarkTag("learn", "学习"))), layout = LayoutMode.LIST)
        val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        compose.onNodeWithTag("nav_bookmarks").assert(tab).assertIsSelected()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("nav_folders").assert(tab).assertIsNotSelected()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.onNodeWithTag("nav_folders").assertIsSelected()
        compose.onNodeWithTag("nav_bookmarks").assertIsNotSelected()
        compose.onNodeWithTag("folder_index").assert(hasAnyAncestor(hasTestTag("home_screen")))
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        compose.onNodeWithTag("add_folder").assertIsEnabled()
        compose.capture("home_screen", "28_folder_index.png")

        compose.onNodeWithTag("folder_index").performScrollToKey("folder:id:docs")
        compose.onNodeWithTag("folder_open_docs").performClick()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("开发文档"))
        compose.onNodeWithTag("nav_folders").assertIsSelected()
        compose.onNodeWithTag("add_bookmark").assertIsEnabled()
        compose.onNodeWithTag("bookmark_collection").performScrollToKey(key(1))
        compose.onNodeWithTag("bookmark_card_${key(1)}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_${key(2)}").assertDoesNotExist()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("bookmark_icon_${key(1)}", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.capture("home_screen", "18_folder_home.png")
        compose.onNodeWithTag("card_tag_learn").performScrollTo().performClick()
        compose.onAllNodesWithTag("library_title").assertAny(hasText("开发文档"))
        compose.onNodeWithTag("bookmark_card_${key(0)}").assertDoesNotExist()
        compose.onNodeWithTag("bookmark_card_${key(2)}").assertDoesNotExist()
        compose.onNodeWithTag("bookmark_card_${key(1)}").performScrollTo().assertIsDisplayed()
        compose.capture("home_screen", "33_folder_label_filter.png")
    }

    @Test fun collapsedPathLetsTheUserJumpDirectlyToAnAncestorAndRoot() {
        val folders = listOf(
            BookmarkFolder("first", "工作"), BookmarkFolder("second", "资料", "first"),
            BookmarkFolder("third", "参考", "second"), BookmarkFolder("last", "常用", "third"),
        )
        compose.showLibrary(HomeUiState(loading = false, folders = folders,
            page = HomePage.FOLDERS, folder = FolderRoute("last")))
        compose.onNodeWithTag("breadcrumb_more").assertWidthIsAtLeast(48.dp).performTouchInput { click() }
        compose.onNodeWithTag("breadcrumb_path_second").performScrollTo().performClick()
        compose.onNodeWithTag("breadcrumb_current").assertTextContains("资料")
        compose.onNodeWithTag("breadcrumb_root").assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        compose.onNodeWithTag("folder_open_first").assertExists()
        compose.onNodeWithTag("folder_back").assertDoesNotExist()
    }
}

private fun ComposeContentTestRule.showLibrary(initial: HomeUiState, darkTheme: Boolean = false, layout: LayoutMode = LayoutMode.GRID) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val resolver = IconResolver(context, IconStore(context), IconProcessor())
    setContent {
        var home by remember { mutableStateOf(initial) }
        WebShortcutsTheme(darkTheme = darkTheme, dynamicColor = false) {
            WebShortcutsApp(
                home, resolver, remember { SnackbarHostState() },
                appearance = AppearancePreferences(layoutMode = layout),
                onQueryChange = { home = home.copy(query = it) }, onAdd = {}, onEdit = {}, onOpen = {}, onPin = {},
                onUpdateShortcut = {}, onRefresh = {}, onRefreshAll = {}, onDelete = {},
                onDismissEditor = {}, onTitleChange = {}, onUrlChange = {}, onUrlFocusLost = {},
                onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                tagActions = TagActions(
                    filter = { home = home.copy(tagFilter = it) },
                    toggleFilter = { home = home.copy(tagFilter = home.tagFilter.toggle(it)) },
                ),
                onPageChange = { home = home.selectPage(it) },
                onOpenFolder = { home = home.openFolder(it) },
                onFolderQueryChange = { home = home.copy(folderQuery = it) },
                onNavigateBack = { home = home.navigateBack() },
            )
        }
    }
}

class FolderLargeTextInteractionTest {
    companion object {
        // A previous test's asynchronous restore can overwrite the next 2.0 request.
        // Keep the device at 200% until every per-test Compose activity has closed.
        @JvmField @ClassRule val largeFont: TestRule = LargeFontRule()
    }

    @get:Rule val compose = createComposeRule()

    private fun assertLargeText(tag: String) {
        val layout = compose.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
        compose.runOnIdle { assertEquals(2f, layout.density.fontScale, 0f) }
    }

    @Test fun largeTextLeavesBothLastRowsTouchableAboveTheNavigationAndAddButton() {
        val folders = (1..2000).map { BookmarkFolder("id-$it", "项目资料 / $it") }
        val items = (1..20).map {
            BookmarkItem(
                id = "page-$it", title = "阅读清单 $it", url = "https://example.org/$it", createdAt = it.toLong(),
                selectedIconSource = IconSourceMode.GENERATED, folderId = "id-2000",
            )
        }
        compose.showLibrary(
            HomeUiState(loading = false, bookmarks = items, folders = folders,
                sorting = LibrarySortPreferences(folders = FolderSortField.MANUAL)),
            darkTheme = true,
        )
        assertLargeText("nav_folders")
        compose.onNodeWithTag("nav_folders").performTouchInput { click() }
        assertLargeText("folder_index")
        compose.capture("home_screen", "29_folder_index_large_dark.png")
        compose.onNodeWithTag("add_folder").performTouchInput { click() }
        assertLargeText("folder_create_name")
        compose.onNodeWithTag("folder_create_cancel").assertIsDisplayed().performClick()
        compose.onNodeWithTag("folder_index").performScrollToKey("folder:id:id-2000")
        assertAboveControls("folder_open_id-2000", "add_bookmark")
        compose.onNodeWithTag("folder_open_id-2000").performTouchInput { click() }
        val lastEntry = LibraryEntries.migrate(items).single { it.bookmarkId == "page-1" }.entryId
        compose.onNodeWithTag("bookmark_collection").performScrollToKey(lastEntry)
        assertAboveControls("bookmark_card_$lastEntry", "add_bookmark")
        compose.onNodeWithTag("bookmark_card_$lastEntry").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("library_context_menu").assertIsDisplayed()
        compose.onNodeWithTag("select_bookmark_$lastEntry").performScrollTo().assertIsDisplayed()
    }

    private fun assertAboveControls(rowTag: String, addTag: String) {
        val row = compose.onNodeWithTag(rowTag).assertIsDisplayed().fetchSemanticsNode()
        val tabs = compose.onNodeWithTag("nav_folders").assertIsDisplayed().fetchSemanticsNode()
        val add = compose.onNodeWithTag(addTag).assertIsDisplayed().fetchSemanticsNode()
        // boundsInRoot clips partially hidden rows. Test the full layout height as well as real taps.
        val bottom = row.positionInRoot.y + row.size.height
        assertTrue("$rowTag extends underneath bottom controls", bottom <= minOf(tabs.positionInRoot.y, add.positionInRoot.y) + 1f)
    }

    @Test fun largeTextCanStageANewFolderInsideTheRealTransferSheet() {
        var state by mutableStateOf(
            TransferUiState(
                visible = true, phase = TransferPhase.PREVIEW,
                preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 2, 2, 0, 0, 0, false),
            )
        )
        var commits = 0
        compose.setContent {
            WebShortcutsTheme(darkTheme = true, dynamicColor = false) {
                TransferSheet(
                    state, onDismiss = {}, onChooseImport = {}, onExport = {}, onModeChange = {},
                    onRestoreAppearance = {}, onAutoGroup = {}, onCommit = { commits++ },
                    onRetry = {}, onChooseDestination = {},
                    onDestinationFolder = { state = state.copy(destinationFolder = it) },
                )
            }
        }
        assertLargeText("import_destination_folder")
        compose.onNodeWithTag("import_destination_folder").performScrollTo().performClick()
        assertLargeText("folder_list")
        compose.onNodeWithTag("folder_list").performScrollToNode(hasTestTag("folder_search"))
        compose.onNodeWithTag("folder_search").performClick().assertIsFocused().performTextInput("项目资料")
        compose.onNodeWithTag("folder_list").performScrollToNode(hasTestTag("folder_create"))
        compose.runOnIdle { assertEquals(null, state.destinationFolder) }
        compose.capture("folder_list", "19_import_folder_picker.png")
        compose.onNodeWithTag("folder_create").assertIsDisplayed().performClick()
        compose.onNodeWithTag("import_destination_folder").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(FolderDestination.New("项目资料"), state.destinationFolder)
            assertEquals(0, commits)
        }
    }

    @Test fun largeTextCanReachTheEndOfTheImportFolderPicker() {
        val folders = (1..2000).map { BookmarkFolder("id-$it", "工作 / 资料 / $it") }
        var selected: FolderDestination? = null
        compose.setContent {
            WebShortcutsTheme(darkTheme = true, dynamicColor = false) {
                AppFolderPicker(
                    title = "导入到文件夹", folders = folders, selected = null, allowCreate = true,
                    onSelect = { selected = it }, onDismiss = {},
                )
            }
        }
        assertLargeText("folder_list")
        compose.onNodeWithTag("folder_search").assertIsDisplayed()
        compose.onNodeWithTag("folder_list").performScrollToKey("id-2000")
        compose.onNodeWithTag("folder_select_id-2000").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(FolderDestination.Existing("id-2000"), selected) }
    }
}

/** Dialog windows supply their own density. Set the system scale before the first activity launches. */
private class LargeFontRule : TestRule {
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand(command)
            ).bufferedReader().use { it.readText().trim() }
            fun awaitScale(expected: Float) {
                val resources = instrumentation.targetContext.resources
                val deadline = SystemClock.uptimeMillis() + 10_000
                while (resources.configuration.fontScale != expected && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(50)
                }
                instrumentation.waitForIdleSync()
                assertEquals(expected, resources.configuration.fontScale, 0f)
            }

            val previous = shell("settings --user current get system font_scale").takeUnless { it == "null" }?.toFloat()
            try {
                shell("settings --user current put system font_scale 2.0")
                awaitScale(2f)
                base.evaluate()
            } finally {
                if (previous == null) shell("settings --user current delete system font_scale")
                else shell("settings --user current put system font_scale $previous")
                awaitScale(previous ?: 1f)
            }
        }
    }
}

private fun ComposeTestRule.capture(tag: String, name: String) {
    waitForIdle()
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val bitmap = onNodeWithTag(tag).assertIsDisplayed().captureToImage().asAndroidBitmap()
    val directory = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
    File(directory, name).outputStream().use {
        assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
    }
}
