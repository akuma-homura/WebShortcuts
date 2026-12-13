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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.homura251.webshortcuts.ui.TransferContent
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
        compose.onNodeWithTag("import_replace").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_import").performScrollTo().performClick()
        assertEquals(0, commits.get())
        compose.onNodeWithTag("confirm_replace").assertIsDisplayed().performClick()
        assertEquals(1, commits.get())
    }

    @Test fun htmlGroupingDefaultsOnShowsItsPlanAndBlocksImportWhileRecalculating() {
        val grouped = ImportPreview(
            TransferFormat.BOOKMARKS_HTML, 8, 5, 3, 0, 10, false,
            tagCount = 2, newTagCount = 1, tagUpdatedCount = 3,
            groupNames = listOf("学习", "example.com"),
        )
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW, preview = grouped))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onAutoGroup = {
                state = state.copy(autoGroup = it, phase = TransferPhase.GROUPING, progress = TransferProgress("正在更新分组…"))
            })
        } }
        compose.onNodeWithTag("import_tag_counts").assertTextContains("分组 2 个（保存为标签）；合并将新增 1 个标签，并为 3 条重复收藏补充标签。")
        compose.onNodeWithTag("import_group_names").assertTextContains("分组预览：学习、example.com")
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag("confirm_import").assertDoesNotExist()
        compose.onNodeWithTag("import_auto_group").assertDoesNotExist()
        compose.onNodeWithTag("transfer_progress").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            state = state.copy(phase = TransferPhase.PREVIEW,
                preview = grouped.copy(tagCount = 0, newTagCount = 0, tagUpdatedCount = 0, groupNames = emptyList()))
        }
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOff()
        compose.onNodeWithTag("import_group_names").assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsDisplayed()
    }

    @Test fun groupedHtmlReplacementDoesNotClaimAllTagsWillBeCleared() {
        val clearTagsWarning = "此文件不含标签。替换后将清除本机所有标签及关联。"
        val state = TransferUiState(visible = true, phase = TransferPhase.PREVIEW, mode = ImportMode.REPLACE,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 2, 2, 0, 0, 3, false,
                tagCount = 1, localTagCount = 3, groupNames = listOf("工作")))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) { TransferContent(state) } }
        compose.onNodeWithTag("import_tag_counts").assertTextContains("分组 1 个（保存为标签）。")
        compose.onNodeWithText(clearTagsWarning).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_replace").assertIsDisplayed()
        compose.onNodeWithText(clearTagsWarning).assertDoesNotExist()
    }

    @Test fun ungroupedHtmlReplacementWarnsThatExistingTagsWillBeCleared() {
        val clearTagsWarning = "此文件不含标签。替换后将清除本机所有标签及关联。"
        val state = TransferUiState(visible = true, phase = TransferPhase.PREVIEW, mode = ImportMode.REPLACE, autoGroup = false,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 2, 2, 0, 0, 3, false, localTagCount = 3))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) { TransferContent(state) } }
        compose.onNodeWithText(clearTagsWarning).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOff()
    }

    @Test fun htmlTagLimitExplainsGroupingWithoutClaimingValidUrlsAreEmpty() {
        val groupingLimit = "分组后的标签超过 2000 个，请关闭自动分组，或先整理标签后重试。"
        val emptyHtml = "没有可导入的 HTTP(S) 网站，不会替换本机收藏。"
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW, mode = ImportMode.REPLACE,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 1, 1, 0, 0, 0, false,
                tagCount = 2001, mergedTagCount = 2001, groupNames = listOf("工作", "学习"))))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) { TransferContent(state) } }
        compose.onNodeWithText(groupingLimit).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(emptyHtml).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOn()

        compose.runOnIdle {
            state = state.copy(mode = ImportMode.MERGE,
                preview = state.preview!!.copy(tagCount = 1, localTagCount = 2000, groupNames = listOf("工作")))
        }
        compose.onNodeWithText(groupingLimit).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(emptyHtml).assertDoesNotExist()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsNotEnabled()
    }

    @Test fun enlargedTextCanScrollToConfirmationAndCommittingDisablesClose() {
        val commits = AtomicInteger()
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 24, 20, 4, 2, 12, false,
                tagCount = 8, newTagCount = 6, tagUpdatedCount = 4,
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
