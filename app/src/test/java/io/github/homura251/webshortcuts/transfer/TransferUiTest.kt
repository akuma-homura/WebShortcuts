package io.github.homura251.webshortcuts.transfer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.ui.TransferContent
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.LibraryEntries
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Runs important destructive-action and accessibility behavior without requiring an emulator. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransferUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun replacementCannotCommitBeforeItsSecondConfirmation() {
        val commits = AtomicInteger()
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW,
            preview = ImportPreview(TransferFormat.BACKUP_ZIP, 2, 1, 1, 0, 3, true)))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onModeChange = { state = state.copy(mode = it) }, onCommit = { commits.incrementAndGet() })
        } }
        compose.onNodeWithTag("import_auto_group").assertDoesNotExist()
        compose.onNodeWithTag("import_destination_folder").assertDoesNotExist()
        compose.onNodeWithTag("import_replace").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_import").performScrollTo().performClick()
        assertEquals(0, commits.get())
        compose.onNodeWithTag("confirm_replace").assertIsDisplayed().performClick()
        assertEquals(1, commits.get())
    }

    @Test fun htmlGroupingDefaultsOnShowsItsPlanAndBlocksImportWhileRecalculating() {
        val grouped = ImportPreview(
            TransferFormat.BOOKMARKS_HTML, 8, 5, 3, 0, 10, false,
            folderCount = 2, newFolderCount = 1,
            groupNames = listOf("学习", "example.com"),
        )
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW, preview = grouped))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onAutoGroup = {
                state = state.copy(autoGroup = it, phase = TransferPhase.GROUPING, progress = TransferProgress("正在更新分组…"))
            })
        } }
        compose.onNodeWithTag("import_folder_counts").assertTextContains("将新建 1 个文件夹。")
        compose.onNodeWithTag("import_group_names").assertTextContains("导入位置：学习、example.com")
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag("confirm_import").assertDoesNotExist()
        compose.onNodeWithTag("import_auto_group").assertDoesNotExist()
        compose.onNodeWithTag("import_destination_folder").assertDoesNotExist()
        compose.onNodeWithTag("transfer_progress").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            state = state.copy(phase = TransferPhase.PREVIEW,
                preview = grouped.copy(folderCount = 0, newFolderCount = 0, groupNames = emptyList()))
        }
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOff()
        compose.onNodeWithTag("import_group_names").assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsDisplayed()
    }

    @Test fun replacementRequiresFreshConfirmationWhenThePlanChangesOrTheScreenRestores() {
        val restoration = StateRestorationTester(compose)
        val commits = AtomicInteger()
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW,
            mode = ImportMode.REPLACE, destinationFolder = FolderDestination.New("工作"), preview = ImportPreview(
                TransferFormat.BOOKMARKS_HTML, 2, 2, 0, 0, 4, false, folderCount = 1)))
        restoration.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onCommit = { commits.incrementAndGet() })
        } }
        compose.onNodeWithTag("confirm_import").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_replace").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(destinationFolder = FolderDestination.New("阅读")) }
        compose.onNodeWithTag("confirm_replace").assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_replace").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("confirm_replace").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, commits.get()) }
    }

    @Test fun htmlImportCanSelectAnExistingFolderWithoutChangingTheGroupingChoice() {
        val folder = BookmarkFolder("reading", "阅读")
        val preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 3, 2, 1, 0, 4, false,
            availableFolders = listOf(folder))
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW, preview = preview))
        var selections = 0
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onDestinationFolder = {
                selections++
                state = state.copy(destinationFolder = it)
            })
        } }
        compose.onNodeWithTag("import_destination_folder").performScrollTo().performClick()
        compose.onNodeWithTag("folder_select_reading").performClick()
        compose.runOnIdle {
            assertEquals(FolderDestination.Existing(folder.id), state.destinationFolder)
            assertEquals(1, selections)
        }
        compose.onNodeWithTag("import_destination_folder").assertTextContains("在「阅读」内自动分组")
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOn()
        compose.onNodeWithTag("import_destination_folder").performScrollTo().performClick()
        compose.onNodeWithTag("folder_clear").performClick()
        compose.runOnIdle { assertEquals(null, state.destinationFolder); assertEquals(2, selections) }
    }

    @Test fun enteringANewDestinationDoesNotApplyItUntilExplicitlyChosen() {
        val preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 2, 2, 0, 0, 0, false)
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW,
            autoGroup = false, preview = preview))
        var selections = 0
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onDestinationFolder = { selections++; state = state.copy(destinationFolder = it) })
        } }
        compose.onNodeWithTag("import_destination_folder").performScrollTo().performClick()
        compose.onNodeWithTag("folder_search").performTextInput("研究资料")
        compose.runOnIdle { assertEquals(0, selections) }
        compose.onNodeWithTag("folder_cancel").performClick()
        compose.runOnIdle { assertEquals(null, state.destinationFolder); assertEquals(0, selections) }

        compose.onNodeWithTag("import_destination_folder").performScrollTo().performClick()
        compose.onNodeWithTag("folder_search").performTextInput("研究资料")
        compose.onNodeWithTag("folder_create").performClick()
        compose.runOnIdle { assertEquals(FolderDestination.New("研究资料"), state.destinationFolder); assertEquals(1, selections) }
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOff()
    }

    @Test fun groupedHtmlReplacementDoesNotClaimAllTagsWillBeCleared() {
        val clearTagsWarning = "此文件不含标签。替换后将清除本机所有标签及关联。"
        val state = TransferUiState(visible = true, phase = TransferPhase.PREVIEW, mode = ImportMode.REPLACE,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 2, 2, 0, 0, 3, false,
                folderCount = 1, localTagCount = 3, groupNames = listOf("工作")))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) { TransferContent(state) } }
        compose.onNodeWithTag("import_folder_counts").assertTextContains("将新建 1 个文件夹。")
        compose.onNodeWithText(clearTagsWarning).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_replace").assertIsDisplayed()
        compose.onNodeWithText(clearTagsWarning).assertDoesNotExist()
    }

    @Test fun ungroupedHtmlReplacementRetainsCatalogsAndWarnsAboutNewPositions() {
        val clearTagsWarning = "此文件不含标签。替换后将清除本机所有标签及关联。"
        val state = TransferUiState(visible = true, phase = TransferPhase.PREVIEW, mode = ImportMode.REPLACE, autoGroup = false,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 2, 2, 0, 0, 3, false, localTagCount = 3))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) { TransferContent(state) } }
        compose.onNodeWithText(clearTagsWarning).assertDoesNotExist()
        compose.onNodeWithText("保留本机文件夹和标签。", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOff()
    }

    @Test fun htmlFolderLimitExplainsGroupingWithoutClaimingValidUrlsAreEmpty() {
        val groupingLimit = "文件夹将超过 2000 个，可关闭自动分组、改选已有文件夹或先整理文件夹。"
        val emptyHtml = "没有可导入的 HTTP(S) 网站，不会替换本机收藏。"
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW, mode = ImportMode.REPLACE,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 1, 1, 0, 0, 0, false,
                folderCount = 2001, mergedFolderCount = 2001, groupNames = listOf("工作", "学习"))))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) { TransferContent(state) } }
        compose.onNodeWithText(groupingLimit).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(emptyHtml).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOn()

        compose.runOnIdle {
            state = state.copy(mode = ImportMode.MERGE,
                preview = state.preview!!.copy(folderCount = 1, localTagCount = 2000, groupNames = listOf("工作")))
        }
        compose.onNodeWithText(groupingLimit).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(emptyHtml).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle {
            state = state.copy(preview = state.preview!!.copy(folderCount = 2001, mergedFolderCount = 2000))
        }
        compose.onNodeWithText(groupingLimit).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsEnabled()
    }

    @Test fun entryOnlyMergeReportsPlacementsSeparatelyAndBlocksAnOversizedPlan() {
        val preview = ImportPreview(TransferFormat.BACKUP_ZIP, 1, 0, 1, 0, 1, false,
            entryCount = 3, newEntryCount = 2, mergedEntryCount = LibraryEntries.MAX_ENTRIES + 1)
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW, preview = preview))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onModeChange = { state = state.copy(mode = it) })
        } }
        compose.onNodeWithTag("import_entry_counts").assertTextContains("将新增 2 个目录快捷方式。")
        compose.onNodeWithText("导入后快捷方式超过", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("import_replace").performScrollTo().performClick()
        compose.onNodeWithTag("import_entry_counts").assertTextContains("将恢复 3 个目录快捷方式。")
        compose.onNodeWithText("导入后快捷方式超过", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsEnabled()
    }

    @Test fun enlargedTextCanScrollToConfirmationAndCommittingDisablesClose() {
        val commits = AtomicInteger()
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 24, 20, 4, 2, 12, false,
                folderCount = 8, newFolderCount = 6,
                groupNames = listOf("学习资料", "工作项目", "example.com", "android.com", "设计灵感", "阅读收藏"))))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                Box(Modifier.requiredSize(320.dp, 480.dp)) {
                    TransferContent(state, onCommit = { commits.incrementAndGet() })
                }
            }
        } }
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, commits.get())
        compose.runOnIdle { state = state.copy(phase = TransferPhase.COMMITTING) }
        compose.onNodeWithTag("close_transfer").assertIsNotEnabled()
    }
}
