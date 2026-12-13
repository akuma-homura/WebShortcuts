package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.homura251.webshortcuts.transfer.ImportMode
import io.github.homura251.webshortcuts.transfer.ImportPreview
import io.github.homura251.webshortcuts.transfer.TransferFormat
import io.github.homura251.webshortcuts.transfer.TransferPhase
import io.github.homura251.webshortcuts.transfer.TransferProgress
import io.github.homura251.webshortcuts.transfer.TransferUiState
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TransferInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun htmlAutoGroupingSwitchUpdatesThePreviewBeforeImportCanContinue() {
        val grouped = ImportPreview(TransferFormat.BOOKMARKS_HTML, 5, 3, 2, 0, 4, false,
            tagCount = 2, newTagCount = 1, tagUpdatedCount = 2, groupNames = listOf("工作", "example.com"))
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW, preview = grouped))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onAutoGroup = {
                state = state.copy(autoGroup = it, phase = TransferPhase.GROUPING, progress = TransferProgress("正在更新分组…"))
            })
        } }
        compose.onNodeWithTag("import_group_names").assertTextContains("分组预览：工作、example.com")
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag("confirm_import").assertDoesNotExist()
        compose.runOnIdle {
            state = state.copy(phase = TransferPhase.PREVIEW,
                preview = grouped.copy(tagCount = 0, newTagCount = 0, tagUpdatedCount = 0, groupNames = emptyList()))
        }
        compose.onNodeWithTag("import_auto_group").performScrollTo().assertIsOff()
        compose.onNodeWithTag("import_group_names").assertDoesNotExist()
        compose.onNodeWithTag("import_tag_counts").assertTextContains("分组 0 个（保存为标签）；合并将新增 0 个标签，并为 0 条重复收藏补充标签。")
    }

    @Test fun replacementRequiresASecondConfirmationAndAppearanceDefaultsOff() {
        val calls = AtomicInteger()
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW,
            preview = ImportPreview(TransferFormat.BACKUP_ZIP, 2, 1, 1, 0, 3, true)))
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                TransferContent(state, onModeChange = { state = state.copy(mode = it) },
                    onRestoreAppearance = { state = state.copy(restoreAppearance = it) }, onCommit = { calls.incrementAndGet() })
            }
        }
        compose.onNodeWithTag("import_auto_group").assertDoesNotExist()
        compose.onNodeWithTag("restore_appearance").performScrollTo().assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("import_replace").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_import").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(ImportMode.REPLACE, state.mode); assertEquals(0, calls.get()) }
        compose.onNodeWithTag("confirm_replace").performClick()
        compose.runOnIdle { assertEquals(1, calls.get()) }
    }

    @Test fun emptyHtmlCannotClearTheLocalCollectionAndCommittingCannotBeDismissed() {
        var state by mutableStateOf(TransferUiState(visible = true, phase = TransferPhase.PREVIEW,
            preview = ImportPreview(TransferFormat.BOOKMARKS_HTML, 0, 0, 0, 2, 5, false)))
        compose.setContent { WebShortcutsTheme(dynamicColor = false) {
            TransferContent(state, onModeChange = { state = state.copy(mode = it) })
        } }
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("import_replace").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_import").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { state = state.copy(phase = TransferPhase.COMMITTING) }
        compose.onNodeWithTag("close_transfer").assertIsNotEnabled()
    }
}
