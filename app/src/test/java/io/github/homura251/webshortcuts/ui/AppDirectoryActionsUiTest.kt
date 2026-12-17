package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsActions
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
class AppDirectoryActionsUiTest {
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
    private var query by mutableStateOf("Reading")
    private var cutId: String? = null
    private var parentForCreation: String? = null
    private var error by mutableStateOf<String?>(null)
    private val moves = mutableListOf<Pair<String, String?>>()

    private fun openActions() {
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                val home = HomeUiState(loading = false, page = HomePage.FOLDERS, folders = folders,
                    folderQuery = query, folderSaving = busy, folderError = error)
                val commands = FolderActions(
                    nameChange = { error = null },
                    moveFolder = { id, parent ->
                        moves += id to parent
                        error = null
                        busy = true
                    },
                    rename = { id, name -> folders = folders.map { if (it.id == id) it.copy(name = name) else it } },
                    delete = { id -> folders = folders.filterNot { it.id == id || it.parentId == id } },
                )
                val directory = rememberDirectoryActions(home, folders, commands, {}, {},
                    { parentForCreation = it }, {}, {}, { cutId = it }, null)
                FolderPage(home, folders, { query = it }, {}, {}, {}, directory)
            }
        }
        menu()
    }

    private fun menu() {
        compose.onNodeWithTag("folder_open_source").performScrollTo().performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithTag("library_context_menu").assertIsDisplayed()
        compose.onNodeWithTag("folder_manager_list").assertDoesNotExist()
    }

    private fun openMove() {
        openActions()
        compose.onNodeWithTag("folder_move_source").performScrollTo().performClick()
    }

    @Test fun renameAndDeleteUseTheVisibleRowWithoutLosingTheSearchOrSkippingConfirmation() {
        openActions()
        compose.onNodeWithTag("folder_rename_source").performScrollTo().performClick()
        compose.onNodeWithTag("folder_create_name").performTextReplacement("Reading list")
        compose.onNodeWithTag("folder_create_confirm").performClick()
        compose.onNodeWithTag("folder_query").assertTextContains("Reading")
        compose.onNodeWithTag("folder_open_source").assertTextContains("Work / Reading list")
        menu()
        compose.onNodeWithTag("folder_delete_source").performScrollTo().performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("folder_open_source").assertExists()
        menu()
        compose.onNodeWithTag("folder_delete_source").performScrollTo().performClick()
        compose.onNodeWithTag("folder_delete_confirm").performClick()
        compose.onNodeWithTag("folder_open_source").assertDoesNotExist()
        compose.onNodeWithTag("folder_query").assertTextContains("Reading")
    }

    @Test fun rowCanStageCutAndCreateChildWithoutReenteringTheFolder() {
        val original = folders
        openActions()
        compose.onNodeWithTag("folder_cut_source").performScrollTo().performClick()
        assertEquals("source", cutId)
        assertEquals(original, folders)
        menu()
        compose.onNodeWithTag("directory_create").performScrollTo().performClick()
        assertEquals("source", parentForCreation)
        assertEquals(original, folders)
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
        compose.onNodeWithTag("folder_query").assertTextContains("Reading")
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
        compose.onNodeWithTag("folder_index").assertIsDisplayed()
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
        compose.onNodeWithTag("folder_index").assertIsDisplayed()
    }
}
