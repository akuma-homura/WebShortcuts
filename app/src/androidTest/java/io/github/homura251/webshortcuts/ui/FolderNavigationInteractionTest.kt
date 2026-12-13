package io.github.homura251.webshortcuts.ui

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderPicker
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.IconSourceMode
import io.github.homura251.webshortcuts.icons.IconProcessor
import io.github.homura251.webshortcuts.icons.IconResolver
import io.github.homura251.webshortcuts.icons.IconStore
import io.github.homura251.webshortcuts.transfer.ImportPreview
import io.github.homura251.webshortcuts.transfer.TransferFormat
import io.github.homura251.webshortcuts.transfer.TransferPhase
import io.github.homura251.webshortcuts.transfer.TransferUiState
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

class FolderNavigationInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun choosingAFolderFromHomeShowsItsContentsAndKeepsTheTagFilterAccessible() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = IconResolver(context, IconStore(context), IconProcessor())
        val folders = listOf(BookmarkTag("docs", "开发文档"), BookmarkTag("design", "设计参考"))
        val items = listOf("Android 开发者指南", "Kotlin 语言文档", "Material Design 3").mapIndexed { index, title ->
            BookmarkItem(
                id = "page-$index", title = title,
                url = listOf("https://developer.android.com/", "https://kotlinlang.org/", "https://m3.material.io/")[index],
                createdAt = index + 1L, selectedIconSource = IconSourceMode.GENERATED,
                tagIds = if (index < 2) setOf("docs") else setOf("design"),
            )
        }
        var home by mutableStateOf(HomeUiState(loading = false, bookmarks = items, tags = folders))
        compose.setContent {
            WebShortcutsTheme(darkTheme = false, dynamicColor = false) {
                WebShortcutsApp(
                    home, resolver, remember { SnackbarHostState() },
                    onQueryChange = {}, onAdd = {}, onEdit = {}, onOpen = {}, onPin = {},
                    onUpdateShortcut = {}, onRefresh = {}, onRefreshAll = {}, onDelete = {},
                    onDismissEditor = {}, onTitleChange = {}, onUrlChange = {}, onUrlFocusLost = {},
                    onModeChange = {}, onPickImage = {}, onRefetchIcon = {}, onSave = {},
                    tagActions = TagActions(filter = { home = home.copy(tagFilter = it) }),
                )
            }
        }
        compose.onNodeWithTag("open_folders").performClick()
        compose.onNodeWithTag("folder_list").performScrollToNode(hasTestTag("folder_select_docs"))
        compose.onNodeWithTag("folder_select_docs").performClick()
        compose.onNodeWithTag("open_folders").assertTextContains("开发文档")
        compose.onNodeWithTag("bookmark_card_page-1").assertIsDisplayed()
        compose.onNodeWithTag("bookmark_card_page-2").assertDoesNotExist()
        compose.onNodeWithTag("open_tag_filter").assertIsEnabled()
        compose.capture("home_screen", "18_folder_home.png")
    }
}

class FolderLargeTextInteractionTest {
    private val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(LargeFontRule()).around(compose)

    private fun assertLargeText(tag: String) {
        val layout = compose.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
        compose.runOnIdle { assertEquals(2f, layout.density.fontScale, 0f) }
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
            assertEquals("项目资料", state.destinationFolder)
            assertEquals(0, commits)
        }
    }

    @Test fun largeTextCanReachTheEndOfALargeFolderCatalog() {
        val folders = (1..2000).map { BookmarkTag("id-$it", "工作 / 资料 / $it") }
        var selected: String? = null
        compose.setContent {
            WebShortcutsTheme(darkTheme = true, dynamicColor = false) {
                AppFolderPicker(
                    title = "文件夹", folders = folders, selectedName = null,
                    onSelect = { selected = it }, onDismiss = {}, onUngrouped = {}, onManage = {},
                )
            }
        }
        assertLargeText("folder_list")
        compose.onNodeWithTag("folder_search").assertIsDisplayed()
        compose.onNodeWithTag("folder_list").performScrollToKey("id-2000")
        compose.onNodeWithTag("folder_select_id-2000").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("工作 / 资料 / 2000", selected) }
    }
}

/** Dialog windows supply their own density. Change the emulator before launching the test activity. */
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
