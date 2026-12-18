package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.homura251.webshortcuts.core.designsystem.widget.AppFolderManager
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.ui.theme.WebShortcutsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFolderManagerUiTest {
    @get:Rule val compose = createComposeRule()

    private var folders by mutableStateOf(listOf(
        BookmarkFolder("home", "Work"),
        BookmarkFolder("source", "Reading", "home"),
        BookmarkFolder("child", "Notes", "source"),
        BookmarkFolder("target", "Later"),
        BookmarkFolder("conflict", "Archive"),
        BookmarkFolder("duplicate", "READING", "conflict"),
    ))
    private var busy by mutableStateOf(false)
    private var dismissed by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private val moves = mutableListOf<Pair<String, String?>>()

    private fun openMove() {
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                if (!dismissed) AppFolderManager(
                    folders = folders, counts = emptyMap(), busy = busy, error = error,
                    onRename = { _, _ -> }, onDelete = {}, onClearError = { error = null }, onDismiss = { dismissed = true },
                    onMoveFolder = { id, parent ->
                        moves += id to parent
                        error = null
                        busy = true
                    },
                )
            }
        }
        compose.onNodeWithTag("folder_manager_query").performTextInput("Reading")
        compose.onNodeWithTag("folder_actions_source").performClick()
        compose.onNodeWithTag("folder_move_source").performClick()
    }

    @Test fun pickerExcludesSubtreeAndKeepsCurrentAndConflictingParentsDisabled() {
        openMove()
        compose.onNodeWithTag("folder_select_home").assertIsSelected().assertIsNotEnabled()
        compose.onNodeWithTag("folder_select_conflict").assertIsNotEnabled()
        compose.onNodeWithTag("folder_search").performTextInput("Work")
        compose.onNodeWithTag("folder_select_source").assertDoesNotExist()
        compose.onNodeWithTag("folder_select_child").assertDoesNotExist()
        compose.onNodeWithTag("folder_select_home").assertIsNotEnabled()
        compose.onNodeWithTag("folder_cancel").performClick()
        compose.onNodeWithTag("folder_manager_query").assertTextContains("Reading")
        assertTrue(moves.isEmpty())
    }

    @Test fun oneTapMovesToTopLevelAndWaitsForTheUpdatedTreeAndCompletion() {
        openMove()
        compose.onNodeWithTag("folder_clear").assertTextContains("顶层").performClick()
        compose.runOnIdle {
            assertEquals(1, moves.size)
            assertEquals("source" to null, moves.single())
            folders = folders.map { if (it.id == "source") it.copy(parentId = null) else it }
        }
        compose.onNodeWithTag("folder_cancel").assertIsNotEnabled()
        compose.runOnIdle { busy = false }
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        compose.onNodeWithTag("folder_manager_list").assertDoesNotExist()
        assertTrue(dismissed)
    }

    @Test fun rootConflictIsDisabledAndAFailedMoveCanBeRetriedWithoutLosingSearch() {
        folders = folders + BookmarkFolder("top-duplicate", "reading")
        openMove()
        compose.onNodeWithTag("folder_clear").assertIsNotEnabled()
        compose.onNodeWithTag("folder_search").performTextInput("Later")
        compose.onNodeWithTag("folder_select_target").performClick()
        compose.runOnIdle {
            error = "保存失败"
            busy = false
        }
        compose.onNodeWithTag("folder_error").assertTextContains("保存失败")
        compose.onNodeWithTag("folder_search").assertTextContains("Later")
        compose.onNodeWithTag("folder_select_target").performClick()
        compose.runOnIdle {
            assertEquals(listOf("source" to "target", "source" to "target"), moves)
            busy = false
        }
        compose.onNodeWithTag("folder_list").assertExists()
        compose.runOnIdle {
            folders = folders.map { if (it.id == "source") it.copy(parentId = "target") else it }
        }
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        compose.onNodeWithTag("folder_manager_list").assertDoesNotExist()
        assertTrue(dismissed)
    }
}
