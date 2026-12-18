package io.github.homura251.webshortcuts.shortcuts

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.browser.customtabs.CustomTabsCallback
import androidx.browser.customtabs.ExperimentalMinimizationCallback
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import io.github.homura251.webshortcuts.WebShortcutsApplication
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.icons.IconResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/** Keeps the browser's Custom Tab above a bookmark-specific document root, never above MainActivity. */
class BookmarkWindowActivity : ComponentActivity() {
    private val tabSession by viewModels<BookmarkTabSession>()
    private var routingJob: Job? = null
    private var returnCheck: Job? = null
    private var browserOpened = false
    private var movingToBack = false
    private var hasHostedTab = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        browserOpened = savedInstanceState?.getBoolean(STATE_BROWSER_OPENED) == true
        hasHostedTab = browserOpened || savedInstanceState?.getBoolean(STATE_HAS_HOSTED_TAB) == true
        if (browserOpened) {
            // An older build may have excluded the same document while it was minimized.
            includeInRecents()
            if (tabSession.parked) tabSession.park(hostTask())
        }
        route(intent, launchBrowser = !browserOpened)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // intoExisting clears the previous tab above this root. Resolve fresh metadata and open
        // the saved address again, including URL or browser edits made since the last visit.
        route(intent)
    }

    override fun onResume() {
        super.onResume()
        checkForegroundHost()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // A screen unlock or task transition can delay focus well past onResume.
        if (hasFocus && lifecycle.currentState == Lifecycle.State.RESUMED) checkForegroundHost()
    }

    private fun checkForegroundHost() {
        if (!browserOpened || movingToBack || returnCheck?.isActive == true) return
        returnCheck = lifecycleScope.launch {
            val task = hostTask() ?: return@launch
            val empty = awaitEmptyHost {
                val info = runCatching { task.taskInfo }.getOrNull()
                hasWindowFocus() && info?.numActivities == 1 && info.topActivity == componentName
            }
            if (!empty) return@launch
            // PiP/Back exposes the root once. Only a subsequent foreground visit to the
            // stopped, still-empty document should navigate. A live tab stays above us.
            task.trace(if (tabSession.parked) "reopen" else "background")
            if (tabSession.parked) route(intent) else parkHost()
        }
    }

    @Suppress("DEPRECATION")
    private fun hostTask(): ActivityManager.AppTask? = runCatching {
        getSystemService(ActivityManager::class.java).appTasks.firstOrNull { task ->
            runCatching { task.taskInfo?.persistentId == taskId }.getOrDefault(false)
        }
    }.getOrNull()

    private fun includeInRecents() {
        runCatching { hostTask()?.setExcludeFromRecents(false) }
    }

    private fun parkHost() {
        // Removing the parent would also close its PiP child. Leave the card in Recents.
        movingToBack = moveTaskToBack(true)
    }

    private fun leaveHost() {
        if (hasHostedTab) {
            browserOpened = true
            parkHost()
        } else finishAndRemoveTask()
    }

    override fun onPause() {
        returnCheck?.cancel()
        super.onPause()
    }

    override fun onStop() {
        if (movingToBack) {
            movingToBack = false
            tabSession.park(hostTask())
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_BROWSER_OPENED, browserOpened)
        outState.putBoolean(STATE_HAS_HOSTED_TAB, hasHostedTab)
        super.onSaveInstanceState(outState)
    }

    private fun route(incoming: Intent, launchBrowser: Boolean = true) {
        returnCheck?.cancel()
        routingJob?.cancel()
        if (launchBrowser) {
            movingToBack = false
            tabSession.reset()
            browserOpened = false
        }
        routingJob = lifecycleScope.launch {
            try {
                val id = incoming.getStringExtra(ShortcutIntents.EXTRA_BOOKMARK_ID)
                if (incoming.action != ShortcutIntents.ACTION_OPEN_BOOKMARK || id.isNullOrBlank() || id.length > 128) {
                    if (launchBrowser) fail("快捷方式无效，请在 WebShortcuts 中重新添加")
                    return@launch
                }
                val container = (application as WebShortcutsApplication).container
                val bookmark = container.repository.find(id)
                ensureActive()
                if (bookmark == null || bookmark.isLocal) {
                    if (launchBrowser) fail("此网页收藏已变更，请在 WebShortcuts 中重新打开")
                    return@launch
                }
                if (launchBrowser) {
                    val callback = hostTask()?.let(tabSession::callbackFor)
                    val result = BrowserLauncher.openInBookmarkTask(this@BookmarkWindowActivity, bookmark, callback)
                    if (!result.customTab) {
                        if (result.opened) leaveHost() else fail(result.message ?: "暂时无法打开收藏")
                        return@launch
                    }
                    browserOpened = true
                    hasHostedTab = true
                    includeInRecents()
                }
                refreshTaskDescription(bookmark, container.iconResolver)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("BookmarkWindow", "Window launch failed: ${failure.javaClass.simpleName}")
                if (launchBrowser) fail("暂时无法打开收藏，请打开 WebShortcuts 检查本地数据")
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun refreshTaskDescription(bookmark: BookmarkItem, resolver: IconResolver) {
        try {
            val artwork = resolver.resolve(bookmark)
            coroutineContext.ensureActive()
            val size = minOf(artwork.width, artwork.height, 192)
            val icon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            AdaptiveIconDrawable(null, BitmapDrawable(resources, artwork)).apply {
                setBounds(0, 0, size, size)
                draw(Canvas(icon))
            }
            setTaskDescription(ActivityManager.TaskDescription(bookmark.title, icon))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("BookmarkWindow", "Could not update task artwork: ${failure.javaClass.simpleName}")
            coroutineContext.ensureActive()
            runCatching { setTaskDescription(ActivityManager.TaskDescription(bookmark.title)) }
        }
    }

    private fun fail(message: String) {
        Log.w("BookmarkWindow", message)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        leaveHost()
    }

    private companion object {
        const val STATE_BROWSER_OPENED = "browserOpened"
        const val STATE_HAS_HOSTED_TAB = "hasHostedTab"
    }
}

private fun ActivityManager.AppTask.trace(event: String) {
    if (!Log.isLoggable("BookmarkWindow", Log.DEBUG)) return
    val info = runCatching { taskInfo }.getOrNull() ?: return
    val excluded = info.baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0
    Log.d("BookmarkWindow", "$event task=${info.persistentId} top=${info.topActivity} count=${info.numActivities} excluded=$excluded")
}

/** A departing browser may still be counted at onResume, and a returning one may arrive late. */
internal suspend fun awaitEmptyHost(isEmpty: () -> Boolean): Boolean {
    var empty = isEmpty()
    repeat(20) {
        delay(50)
        val next = isEmpty()
        if (empty && next) return true
        empty = next
    }
    return false
}

/** The card always remains included. Track only whether the next visit needs a new tab. */
internal class BookmarkTabSession(application: Application, private val state: SavedStateHandle) :
    AndroidViewModel(application) {
    private var callback: CustomTabsCallback? = null
    private var rejoinCheck: Job? = null
    private var watcher: Application.ActivityLifecycleCallbacks? = null
    var parked: Boolean
        get() = state["parked"] ?: false
        private set(value) { state["parked"] = value }

    fun reset() {
        callback = null
        stopWatching()
        parked = false
    }

    fun park(task: ActivityManager.AppTask?) {
        stopWatching()
        parked = true
        if (task == null) return
        // Expansion can reparent the browser and Back can close it between two samples.
        // The activity underneath PiP pauses at that handoff, even with no browser callback.
        watcher = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPaused(activity: Activity) { checkRejoined(task) }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }.also { getApplication<Application>().registerActivityLifecycleCallbacks(it) }
        observeTask(task)
    }

    private fun stopWatching() {
        watcher?.let { getApplication<Application>().unregisterActivityLifecycleCallbacks(it) }
        watcher = null
        rejoinCheck?.cancel()
    }

    private fun checkRejoined(task: ActivityManager.AppTask): Boolean {
        if (!parked) return true
        val info = runCatching { task.taskInfo }.getOrNull() ?: return false
        if (info.numActivities <= 1) return false
        task.trace("rejoined")
        parked = false
        stopWatching()
        return true
    }

    // Fall back to bounded sampling when the app underneath belongs to another process.
    private fun observeTask(task: ActivityManager.AppTask) {
        if (!parked) return
        rejoinCheck?.cancel()
        rejoinCheck = viewModelScope.launch {
            repeat(12) {
                if (checkRejoined(task)) return@launch
                delay(50)
            }
            for (attempt in 0..5) {
                if (checkRejoined(task)) return@launch
                delay(400L shl attempt)
            }
            checkRejoined(task)
        }
    }

    @OptIn(ExperimentalMinimizationCallback::class)
    fun callbackFor(task: ActivityManager.AppTask): CustomTabsCallback = object : CustomTabsCallback() {
        override fun onMinimized(extras: Bundle) {
            if (callback === this) task.trace("minimized")
        }

        override fun onUnminimized(extras: Bundle) {
            if (callback !== this) return
            task.trace("expanded")
            observeTask(task)
        }

        override fun onNavigationEvent(navigationEvent: Int, extras: Bundle?) {
            if (callback !== this || navigationEvent != CustomTabsCallback.TAB_SHOWN) return
            task.trace("shown")
            observeTask(task)
        }
    }.also { callback = it }

    override fun onCleared() {
        callback = null
        stopWatching()
    }
}
