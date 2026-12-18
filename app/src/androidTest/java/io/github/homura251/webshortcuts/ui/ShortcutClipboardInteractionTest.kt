package io.github.homura251.webshortcuts.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.homura251.webshortcuts.MainActivity
import io.github.homura251.webshortcuts.MainViewModel
import io.github.homura251.webshortcuts.R
import io.github.homura251.webshortcuts.WebShortcutsApplication
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.BookmarkRepository
import io.github.homura251.webshortcuts.data.IconSourceMode
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Exercise live gesture, navigation, clipboard, ViewModel and disk rather than mock callbacks. */
class ShortcutClipboardInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun repeatedShortcutCanBeCutAndPastedIntoAChildWithoutMovingItsSibling() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = (context.applicationContext as WebShortcutsApplication).container
        val repo = container.repository
        val vm = compose.runOnIdle { ViewModelProvider(compose.activity)[MainViewModel::class.java] }
        compose.waitUntil(10_000) { !vm.state.value.loading }
        assertNull(repo.loadError.value)
        val token = UUID.randomUUID().toString()
        val ownFolders = mutableListOf<String>()
        try {
            val (parent, child) = runBlocking {
                container.mutationMutex.withLock {
                    val parent = repo.createFolder("资料 ${token.take(8)}").also { ownFolders += it.id }
                    val child = repo.createFolder("阅读", parent.id).also { ownFolders += it.id }
                    repo.save(BookmarkItem(id = token, title = "阅读 ${token.take(8)}",
                        url = "https://example.test/$token", folderId = parent.id,
                        selectedIconSource = IconSourceMode.GENERATED))
                    parent to child
                }
            }
            fun locations() = vm.state.value.entries.filter { it.bookmarkId == token }
            compose.waitUntil(10_000) { locations().size == 1 }
            val first = locations().single().entryId
            compose.runOnIdle { vm.openFolder(FolderRoute(parent.id)) }
            val collection = compose.onNodeWithTag("bookmark_collection")
            collection.performScrollToKey(first)
            compose.onNodeWithTag("bookmark_card_$first").assertIsDisplayed().performTouchInput { longClick() }
            compose.onNodeWithTag("copy_shortcut_$first").performScrollTo().performClick()
            val paste = compose.onNodeWithTag("clipboard_paste")
            paste.assertIsDisplayed().assertIsEnabled().performClick()
            compose.waitUntil(10_000) { locations().size == 2 && !vm.state.value.folderSaving }
            val second = locations().single { it.entryId != first }.entryId
            assertEquals(listOf(parent.id, parent.id), locations().map { it.folderId })
            collection.performScrollToKey(second)
            compose.onNodeWithTag("bookmark_card_$second").performSemanticsAction(SemanticsActions.OnLongClick)
            compose.onNodeWithTag("cut_shortcut_$second").performScrollTo().performClick()
            // Wait for the dialog window to give input back to the activity before navigating into the child.
            compose.waitUntil(10_000) {
                vm.state.value.clipboard?.cut == true && compose.activity.hasWindowFocus()
            }
            compose.onNodeWithTag("library_context_menu").assertDoesNotExist()
            paste.assertIsDisplayed().assertIsNotEnabled()
            // The previous paste's undo surface is still animating above the grid.
            val undo = context.getString(R.string.touch_undo)
            compose.waitUntil(20_000) {
                compose.onAllNodesWithText(undo).fetchSemanticsNodes().isEmpty()
            }
            collection.performScrollToKey(childFolderKey(child.id))
            compose.waitForIdle()
            compose.runOnIdle { check(vm.state.value.canNavigate) }
            compose.onNodeWithTag("folder_open_${child.id}")
                .assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
            compose.waitUntil(10_000) { vm.state.value.activeFolder?.id == child.id }
            paste.assertIsDisplayed().assertIsEnabled()
            assertEquals(listOf(parent.id, parent.id), locations().map { it.folderId })
            paste.performClick()
            val expected = mapOf(first to parent.id, second to child.id)
            compose.waitUntil(10_000) {
                locations().associate { it.entryId to it.folderId } == expected && !vm.state.value.folderSaving
            }
            compose.activityRule.scenario.recreate()
            compose.onNodeWithTag("breadcrumb_root").assertIsDisplayed().performClick()
            compose.onNodeWithTag("folder_index").assertIsDisplayed()
            val disk = BookmarkRepository(context)
            runBlocking { disk.load() }
            assertNull(disk.loadError.value)
            val saved = disk.library.value
            assertEquals(1, saved.bookmarks.count { it.id == token })
            assertEquals(expected, saved.entries.filter { it.bookmarkId == token }.associate { it.entryId to it.folderId })
        } finally {
            runBlocking {
                container.mutationMutex.withLock {
                    repo.delete(token)
                    ownFolders.asReversed().forEach { repo.deleteFolder(it) }
                }
            }
        }
    }
}
