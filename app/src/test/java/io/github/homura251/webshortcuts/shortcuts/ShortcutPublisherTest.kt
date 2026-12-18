package io.github.homura251.webshortcuts.shortcuts

import android.app.Application
import android.content.Context
import android.content.IntentSender
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import androidx.test.core.app.ApplicationProvider
import io.github.homura251.webshortcuts.AppContainer
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.IconSourceMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowShortcutManager
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShortcutPublisherTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val platform = context.getSystemService(ShortcutManager::class.java)
    private val publisher = AppContainer(context).shortcutPublisher
    private val item = BookmarkItem(id = "work:项目/1", title = "Work", url = "https://example.org/",
        selectedIconSource = IconSourceMode.GENERATED)

    @Test fun independentPinsShareOneRouteAndSurviveAPublisherRestart() = runBlocking {
        assertEquals(ShortcutUpdate.NOT_PINNED, publisher.update(item))
        repeat(2) { assertTrue(publisher.pin(item)) }
        val ids = platform.pinnedShortcuts.map { it.id }.toSet()
        assertEquals(2, ids.size)
        assertFalse(item.id in ids)
        val other = item.copy(id = "personal", title = "Personal")
        assertTrue(publisher.pin(other))
        val restarted = AppContainer(context).shortcutPublisher
        val edited = item.copy(title = "Edited", url = "https://changed.test/", browserPackage = "com.chrome.beta")
        assertEquals(ShortcutUpdate.REQUESTED, restarted.update(edited))
        val pins = platform.pinnedShortcuts.associateBy { it.id }
        ids.forEach { id ->
            val pin = pins.getValue(id)
            assertEquals(edited.title, pin.shortLabel)
            val intent = pin.intent!!
            assertEquals(ShortcutRouterActivity::class.java.name, intent.component!!.className)
            assertEquals(ShortcutIntents.ACTION_OPEN_BOOKMARK, intent.action)
            assertEquals(item.id, intent.getStringExtra(ShortcutIntents.EXTRA_BOOKMARK_ID))
            assertEquals(setOf(ShortcutIntents.EXTRA_BOOKMARK_ID), intent.extras!!.keySet())
            assertNull(intent.data)
        }
        assertEquals(other.title, pins.values.single { it.id !in ids }.shortLabel)
        assertTrue(restarted.disable(item.id))
        assertEquals(ids, pinnedMap("disabledPinnedShortcuts").keys)
    }

    @Test fun removingOnePinLeavesTheLegacyAndRemainingPinsUpdatable() = runBlocking {
        val legacy = ShortcutInfo.Builder(context, item.id).setShortLabel(item.title)
            .setIntent(ShortcutIntents.forBookmark(context, item.id)).build()
        assertTrue(platform.requestPinShortcut(legacy, null))
        repeat(2) { assertTrue(publisher.pin(item)) }
        val removed = platform.pinnedShortcuts.first { it.id != item.id }.id
        pinnedMap("activePinnedShortcuts").remove(removed)
        assertEquals(ShortcutUpdate.REQUESTED, publisher.update(item.copy(title = "New name")))
        val remaining = platform.pinnedShortcuts
        assertEquals(2, remaining.size)
        assertTrue(remaining.any { it.id == item.id })
        assertTrue(remaining.all { it.id != removed && it.shortLabel == "New name" })
        assertTrue(publisher.disable(item.id))
        assertEquals(remaining.map { it.id }.toSet(), pinnedMap("disabledPinnedShortcuts").keys)
        assertTrue(publisher.reconcileAfterImport(emptyList(), listOf(item)))
        assertTrue(pinnedMap("disabledPinnedShortcuts").isEmpty())
        assertEquals(2, platform.pinnedShortcuts.size)
    }

    @Test @Config(shadows = [CancelSecondRequest::class])
    fun cancelledAndUnsupportedRequestsDoNotChangeTheOriginalPin() = runBlocking {
        assertTrue(publisher.pin(item))
        val original = platform.pinnedShortcuts.single()
        assertTrue(publisher.pin(item.copy(title = "Cancelled")))
        shadowOf(platform).setIsRequestPinShortcutSupported(false)
        assertFalse(publisher.pin(item))
        assertEquals(original.id, platform.pinnedShortcuts.single().id)
        assertEquals(item.title, platform.pinnedShortcuts.single().shortLabel)
    }

    @Implements(ShortcutManager::class)
    class CancelSecondRequest : ShadowShortcutManager() {
        @Implementation
        override fun requestPinShortcut(shortcut: ShortcutInfo, resultIntent: IntentSender?): Boolean =
            pinnedShortcuts.isNotEmpty() || super.requestPinShortcut(shortcut, resultIntent)
    }

    // Robolectric 4.15 keeps separate maps for enabled/disabled pins and has no unpin API.
    private fun pinnedMap(field: String): MutableMap<String, ShortcutInfo> =
        ReflectionHelpers.getStaticField(ShadowShortcutManager::class.java, field)
}
