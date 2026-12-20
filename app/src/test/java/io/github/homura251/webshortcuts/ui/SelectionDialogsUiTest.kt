package io.github.homura251.webshortcuts.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.homura251.webshortcuts.data.FolderDestination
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
class SelectionDialogsUiTest {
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

    private fun openMove(vararg additional: String) {
        val selection = (listOf("source") + additional).mapTo(linkedSetOf(), SelectionKey::Folder)
        compose.setContent {
            WebShortcutsTheme(dynamicColor = false) {
                val state = HomeUiState(loading = false, folders = folders, selection = selection, selectionMode = true,
                    page = HomePage.FOLDERS, folder = FolderRoute("home"), folderSaving = busy, folderError = error)
                if (!dismissed) SelectionDialogs(
                    SelectionDialog.MOVE, state, LibrarySelection(selection, state.library), folders, emptyMap(),
                    FolderActions(), SelectionActions(move = { destination ->
                        moves += "source" to (destination as? FolderDestination.Existing)?.id
                        error = null
                        busy = true
                    }),
                    onDismiss = { dismissed = true },
                )
            }
        }
    }

    @Test fun pickerDisablesSubtreeAndKeepsCurrentAndConflictingParentsDisabled() {
        openMove()
        compose.onNodeWithTag("folder_select_home").assertIsSelected().assertIsNotEnabled()
        compose.onNodeWithTag("folder_select_conflict").assertIsNotEnabled()
        compose.onNodeWithTag("folder_search").performTextInput("Work")
        compose.onNodeWithTag("folder_select_source").assertIsNotEnabled()
        compose.onNodeWithTag("folder_select_child").assertIsNotEnabled()
        compose.onNodeWithTag("folder_select_home").assertIsNotEnabled()
        compose.onNodeWithTag("folder_cancel").performClick()
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        assertTrue(dismissed)
        assertTrue(moves.isEmpty())
    }

    @Test fun everySelectedSubtreeIsUnavailableEvenWhenSearching() {
        folders = folders + BookmarkFolder("leaf", "Letters", "target")
        openMove("target")
        compose.onNodeWithTag("folder_search").performTextInput("Later")
        compose.onNodeWithTag("folder_select_target").assertIsNotEnabled()
        compose.onNodeWithTag("folder_select_leaf").assertIsNotEnabled()
        assertTrue(moves.isEmpty())
    }

    @Test fun conflictingSelectionCannotBypassTheCheckByCreatingANewDestination() {
        openMove("duplicate")
        compose.onNodeWithTag("folder_error").assertTextContains("重名", substring = true)
        compose.onNodeWithTag("folder_clear").assertIsNotEnabled()
        compose.onNodeWithTag("folder_search").performTextInput("New target")
        compose.onNodeWithTag("folder_create").assertIsNotEnabled()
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
        compose.onNodeWithTag("folder_select_target").assertIsNotEnabled()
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
        compose.onNodeWithTag("folder_cancel").performClick()
        compose.onNodeWithTag("folder_list").assertDoesNotExist()
        assertTrue(dismissed)
    }
}
