package io.github.homura251.webshortcuts.shortcuts

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.browser.customtabs.CustomTabsCallback
import androidx.browser.customtabs.ExperimentalMinimizationCallback
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAppTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMinimizationCallback::class)
class BookmarkTabSessionTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val saved = SavedStateHandle()
    private val session = BookmarkTabSession(app, saved)
    private val info = ActivityManager.RecentTaskInfo().apply { numActivities = 1 }
    private val task = ShadowAppTask.newInstance().also { shadowOf(it).setTaskInfo(info) }
    private fun advance(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    @Test fun aSingleEmptySampleDoesNotTriggerANavigation() = runTest {
        var reads = 0
        assertFalse(awaitEmptyHost { ++reads % 2 == 0 })
        reads = 0
        assertTrue(awaitEmptyHost { ++reads > 5 })
        var acted = false
        val check = launch(start = CoroutineStart.UNDISPATCHED) { acted = awaitEmptyHost { true } }
        check.cancel()
        check.join()
        assertFalse(acted)
    }

    @Test fun dismissingPipLeavesTheCardReadyForANewVisitEvenAfterRecreation() {
        session.callbackFor(task).onMinimized(Bundle())
        assertFalse(session.parked)
        session.park(task)
        advance(60_000)
        assertTrue(BookmarkTabSession(app, saved).parked)
        assertFalse(shadowOf(task).isExcludedFromRecents)
        session.reset()
        assertFalse(session.parked)
    }

    @Test fun aLateRejoinWithoutCallbacksDoesNotReopenThePageOnBack() {
        session.park(task)
        advance(2_500)
        assertTrue(session.parked)
        info.numActivities = 2
        advance(1_000)
        assertFalse(session.parked)
        assertFalse(shadowOf(task).isExcludedFromRecents)
    }

    @Test fun expandingAndImmediatelyPressingBackBetweenSamplesClearsTheReopenFlag() {
        val underneath = Robolectric.buildActivity(Activity::class.java).setup()
        session.park(task)
        advance(60_000)
        assertTrue(session.parked)
        info.numActivities = 2
        underneath.pause()
        info.numActivities = 1
        assertFalse(session.parked)
        underneath.stop().destroy()
    }

    @Test fun expandingAfterALongDelayChecksThatTheBrowserActuallyReturned() {
        val callback = session.callbackFor(task)
        session.park(task)
        advance(60_000)
        callback.onUnminimized(Bundle())
        advance(100)
        assertTrue(session.parked)
        info.numActivities = 2
        advance(200)
        assertFalse(session.parked)
    }

    @Test fun anOldCallbackCannotChangeAReusedCardOrItsReplacement() {
        val old = session.callbackFor(task)
        session.park(task)
        session.reset()
        session.callbackFor(task)
        session.park(task)
        advance(60_000)
        info.numActivities = 2
        old.onNavigationEvent(CustomTabsCallback.TAB_SHOWN, null)
        old.onUnminimized(Bundle())
        advance(200)
        assertTrue(session.parked)
    }
}
