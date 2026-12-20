package io.github.homura251.webshortcuts.shortcuts

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.filters.SdkSuppress
import io.github.homura251.webshortcuts.MainActivity
import io.github.homura251.webshortcuts.WebShortcutsApplication
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.FolderDestination
import io.github.homura251.webshortcuts.data.IconSourceMode
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.io.File
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class BookmarkWindowsTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val application get() = context.applicationContext as WebShortcutsApplication
    private val manager get() = context.getSystemService(ActivityManager::class.java)
    private val testLauncherUi get() = InstrumentationRegistry.getArguments().getString("testLauncherPins") == "true" &&
        android.os.Build.HARDWARE == "ranchu"
    private val launcherPackage by lazy {
        shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
            .trim().substringAfterLast('\n').substringBefore('/')
    }
    private val opened = LinkedBlockingQueue<Intent>()
    private var browserInstance: String? = null
    private var scenario: ActivityScenario<MainActivity>? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { opened.offer(intent) }
    }

    @Before fun prepare(): Unit = runBlocking {
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        application.container.repository.load()
        instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        setFixtureEnabled(true)
        ContextCompat.registerReceiver(context, receiver, IntentFilter(WindowBrowserFixture.ACTION_RESUMED),
            ContextCompat.RECEIVER_EXPORTED)
        try {
            await("The enabled fixture must be discoverable before testing task routing") {
                BrowserCatalog.list(context).any { it.packageName == instrumentation.context.packageName && it.supportsCustomTabs }
            }
        } catch (failure: AssertionError) {
            throw AssertionError("${failure.message}\n${fixtureDiscovery()}", failure)
        }
    }

    @After fun close() {
        shell("am force-stop com.android.chrome")
        context.unregisterReceiver(receiver)
        manager.appTasks.filter { it.taskInfo?.baseIntent?.component?.className == BookmarkWindowActivity::class.java.name }
            .forEach { it.finishAndRemoveTask() }
        scenario?.close()
        setFixtureEnabled(false)
    }

    @Test fun twoLauncherPositionsOpenTheSameEditedBookmark() = runBlocking {
        // Only opt in on the disposable CI emulator. Never place icons on a developer's phone.
        assumeTrue(testLauncherUi)
        val platform = context.getSystemService(ShortcutManager::class.java)
        val publisher = application.container.shortcutPublisher
        val original = BookmarkItem(title = "PinA", url = "https://example.invalid/original",
            selectedIconSource = IconSourceMode.GENERATED)
        val repository = application.container.repository
        repository.save(original, destination = FolderDestination.New("Work"))
        repository.addToFolder(listOf(original.id), FolderDestination.New("Reading"))
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val automation = instrumentation.uiAutomation
        val main = collection()
        repeat(2) { index ->
            await("The app must be in the foreground to request a pin") { main.hasWindowFocus() }
            assertTrue(publisher.pin(original))
            await("Launcher should show the system pin confirmation") {
                val root = automation.rootInActiveWindow ?: return@await false
                val actions = root.findAccessibilityNodeInfosByViewId("${root.packageName}:id/actions_container")
                actions.singleOrNull()?.findAccessibilityNodeInfosByText("Add to home screen")
                    ?.any { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) } == true
            }
            await("Launcher must accept pin ${index + 1}") { platform.pinnedShortcuts.size == index + 1 }
            collection()
        }
        val edited = original.copy(title = "PinB", url = "https://example.invalid/edited",
            browserPackage = instrumentation.context.packageName)
        repository.save(edited)
        assertEquals(ShortcutUpdate.REQUESTED, publisher.update(edited))

        // Exercise both physical launcher icons only after the final placements have gone.
        val entries = repository.librarySnapshot().entries
        assertEquals(2, entries.size)
        repository.remove(setOf(entries.first().folderId), setOf(entries.last().entryId))
        assertEquals(listOf(edited), repository.librarySnapshot().unfiled())
        val pins = platform.pinnedShortcuts
        assertTrue(pins.all { it.isEnabled })
        assertEquals(2, pins.map { it.id }.distinct().size)
        assertTrue(pins.all { it.shortLabel.toString() == edited.title })

        var task = -1
        repeat(2) { index ->
            home()
            val icons = launcherIcons(edited.title)
            if (index == 0) {
                automation.waitForIdle(500, 5000)
                captureScreen("two-launcher-pins.png")
            }
            opened.clear()
            assertTrue(icons[index].performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val openedTask = browserTask(edited)
            if (index == 0) task = openedTask else assertEquals(task, openedTask)
        }
    }

    private fun launcherIcons(label: String): List<AccessibilityNodeInfo> {
        // Launcher3 places new icons on the first non-default workspace page.
        val display = context.resources.displayMetrics
        var icons = emptyList<AccessibilityNodeInfo>()
        var nextSwipe = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        await("Both updated icons should be visible in separate cells") {
            icons = instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                .orEmpty().filter { it.isVisibleToUser && it.isClickable && it.text?.toString() == label }
                .distinctBy { Rect().apply { it.getBoundsInScreen(this) } }
                .sortedBy { Rect().apply { it.getBoundsInScreen(this) }.left }
            if (icons.size == 2) return@await true
            if (System.nanoTime() >= nextSwipe) {
                val y = display.heightPixels / 2
                shell("input swipe ${display.widthPixels * 4 / 5} $y ${display.widthPixels / 5} $y 300")
                nextSwipe = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            }
            false
        }
        return icons
    }

    @Test fun bookmarkCardsAreSeparateReuseTheirIdAndNeverReplaceTheAppLauncher() = runBlocking {
        val browser = instrumentation.context.packageName
        val first = BookmarkItem(title = "First window", url = "https://example.invalid/shared",
            browserPackage = browser, autoImagePath = saveCardIcon(IconSourceMode.AUTO, Color.RED))
        val second = BookmarkItem(title = "Second window", url = first.url,
            browserPackage = browser, selectedIconSource = IconSourceMode.CUSTOM,
            customImagePath = saveCardIcon(IconSourceMode.CUSTOM, Color.BLUE))
        val repository = application.container.repository
        repository.save(first)
        repository.save(second)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val main = collection()

        // Reproduce a pre-upgrade mixed stack: a tab left directly above MainActivity.
        opened.clear()
        instrumentation.runOnMainSync {
            CustomTabsIntent.Builder().build().apply { intent.setPackage(browser) }
                .launchUrl(main, Uri.parse(first.url))
        }
        assertEquals(main.taskId, browserTask(first))
        home()
        assertEquals(main.taskId, collection().taskId)

        val firstTask = open(main, first)
        assertTaskArtwork(firstTask, first)
        assertNotEquals(main.taskId, firstTask)
        assertEquals(BookmarkWindowActivity::class.java.name,
            manager.appTasks.first { it.taskInfo?.taskId == firstTask }.taskInfo!!.baseIntent.component?.className)

        home()
        val restoredMain = collection()
        assertEquals(main.taskId, restoredMain.taskId)
        val secondTask = open(restoredMain, second)
        assertNotEquals(firstTask, secondTask)
        assertTaskArtwork(secondTask, second)
        assertTaskArtwork(firstTask, first)

        // Reopening the same bookmark uses the same card and freshly saved URL/browser metadata.
        val edited = first.copy(title = "Edited window", url = "https://example.invalid/updated",
            selectedIconSource = IconSourceMode.CUSTOM, imageVersion = 2,
            customImagePath = saveCardIcon(IconSourceMode.CUSTOM, Color.GREEN))
        repository.save(edited)
        assertEquals(firstTask, open(collection(), edited))
        assertTaskArtwork(firstTask, edited)
        assertEquals(2, manager.appTasks.count {
            it.taskInfo?.baseIntent?.component?.className == BookmarkWindowActivity::class.java.name
        })

        repeat(2) {
            val lastInstance = browserInstance
            instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            awaitBackgroundCard(firstTask, main)
            assertTrue(hasVisibleTask(secondTask))
            if (!main.hasWindowFocus()) assertEquals(main.taskId, collection().taskId)
            opened.clear()
            selectCard(firstTask)
            assertEquals(firstTask, browserTask(edited))
            assertNotEquals(lastInstance, browserInstance)
        }
        // Exercise removal of the same task as a swipe from Recents, without screen coordinates.
        assertEquals(main.taskId, collection().taskId)
        manager.appTasks.single { it.taskInfo?.taskId == firstTask }.finishAndRemoveTask()
        await("A removed card must disappear") { manager.appTasks.none { it.taskInfo?.taskId == firstTask } }
        assertTrue(hasVisibleTask(secondTask))
        assertNotEquals(firstTask, open(collection(), edited))
    }

    @Test
    fun minimizedFixturePreservesItsBrowserAcrossHostRecreation() = runBlocking {
        val bookmark = BookmarkItem(title = "Floating fixture", url = "https://example.invalid/preserved",
            browserPackage = instrumentation.context.packageName, autoImagePath = "icons/auto/missing.png")
        application.container.repository.save(bookmark)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val main = collection()
        val task = open(main, bookmark)
        val instance = browserInstance
        assertNotNull(instance)
        assertTaskArtwork(task, bookmark)
        recreateHost(task)
        assertTaskArtwork(task, bookmark)
        opened.clear()
        await("The fixture must be ready to minimize") {
            instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(bookmark.url)
                ?.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        assertMinimizedAndRestore(task, main)
        // Android may retain a separate task after PiP; the actual browser instance and page
        // must survive, irrespective of the system-assigned browser task ID.
        val expandedTask = browserTask(bookmark)
        assertEquals(instance, browserInstance)
        assertTrue(hasVisibleTask(task))
        if (expandedTask == task) {
            collection()
            opened.clear()
            selectCard(task)
            assertEquals(task, browserTask(bookmark))
            assertEquals(instance, browserInstance)
        }
        opened.clear()
        assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        awaitBackgroundCard(task, main)
        assertNull("Back immediately after expansion must not relaunch the browser", opened.poll(500, TimeUnit.MILLISECONDS))
    }

    @Test fun dismissingPipKeepsTheCardAndSelectingItReadsFreshData() = runBlocking {
        val original = BookmarkItem(title = "Dismiss window", url = "https://example.invalid/before",
            browserPackage = instrumentation.context.packageName)
        application.container.repository.save(original)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val main = collection()
        val task = open(main, original)
        val instance = browserInstance
        await("Minimize the test browser") {
            instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(original.url)
                ?.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        awaitBackgroundCard(task, main, pip = true)
        opened.clear()
        dismissPip(task, main)
        assertNull("Closing PiP must not start another tab", opened.poll(500, TimeUnit.MILLISECONDS))
        val edited = original.copy(title = "After dismissal", url = "https://example.invalid/after")
        application.container.repository.save(edited)
        recreateHost(task)
        assertTaskArtwork(task, edited)
        selectCard(task)
        assertEquals(task, browserTask(edited))
        assertNotEquals(instance, browserInstance)
    }

    @Test
    fun chromeNativeMinimizeRestoresWithoutLosingTheBookmarkHost() = runBlocking {
        val bookmark = BookmarkItem(title = "Chrome floating window", url = "https://example.com/#webshortcuts-pip",
            browserPackage = "com.android.chrome", selectedIconSource = IconSourceMode.GENERATED)
        application.container.repository.save(bookmark)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val main = collection()
        instrumentation.runOnMainSync { assertTrue(BookmarkWindows.open(main, bookmark).opened) }
        var task = -1
        await("Chrome must open above a bookmark host") {
            task = manager.appTasks.firstOrNull { it.taskInfo?.topActivity?.packageName == "com.android.chrome" }
                ?.taskInfo?.taskId ?: -1
            task >= 0
        }
        recreateHost(task)
        var browserWindow = -1
        await("Chrome's original browser window must be ready") {
            instrumentation.uiAutomation.rootInActiveWindow?.takeIf {
                it.findAccessibilityNodeInfosByViewId("com.android.chrome:id/custom_tabs_minimize_button").isNotEmpty()
            }?.also { browserWindow = it.windowId } != null
        }
        clickView("com.android.chrome:id/custom_tabs_minimize_button")
        assertMinimizedAndRestore(task, main)
        await("Chrome must restore its browser window") {
            instrumentation.uiAutomation.rootInActiveWindow?.let {
                it.packageName?.toString() == "com.android.chrome" && it.windowId == browserWindow
            } == true
        }
        await("The restored Chrome window must have its original bookmark card") { hasVisibleTask(task) }
        if (testLauncherUi) {
            showRecents("recents-after-chrome-expand.png")
            home()
        }
        assertEquals(main.taskId, collection().taskId)
        assertTrue("Switching tasks must keep the restored bookmark card in Recents", hasVisibleTask(task))
        selectCard(task)
        await("Selecting the bookmark card must return to the restored Chrome window") {
            instrumentation.uiAutomation.rootInActiveWindow?.let {
                it.packageName?.toString() == "com.android.chrome" && it.windowId == browserWindow
            } == true
        }
        clickView("com.android.chrome:id/custom_tabs_minimize_button")
        awaitBackgroundCard(task, main, pip = true)
        dismissPip(task, main)
        if (testLauncherUi) {
            showRecents("recents-after-chrome-pip.png")
            // The disposable Pixel Launcher centers the most recent card. Exercise a real
            // overview tap, including Android's task launch path after the browser exited.
            val display = context.resources.displayMetrics
            shell("input tap ${display.widthPixels / 2} ${display.heightPixels / 2}")
        } else selectCard(task)
        await("The same card must open a new Chrome tab after PiP dismissal") {
            manager.appTasks.any {
                val info = it.taskInfo
                info?.taskId == task && info.topActivity?.packageName == "com.android.chrome"
            } && instrumentation.uiAutomation.rootInActiveWindow?.let {
                it.packageName?.toString() == "com.android.chrome" && it.windowId != browserWindow &&
                    it.findAccessibilityNodeInfosByViewId("com.android.chrome:id/close_button").isNotEmpty()
            } == true
        }
        clickView("com.android.chrome:id/close_button")
        awaitBackgroundCard(task, main)
    }

    private fun showRecents(screenshot: String) {
        val automation = instrumentation.uiAutomation
        assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS))
        await("The launcher must show Recents") {
            automation.windows.any { it.root?.packageName?.toString() == launcherPackage }
        }
        automation.waitForIdle(500, 5000)
        captureScreen(screenshot)
    }

    private fun selectCard(task: Int) {
        assertTrue("Card must be available in Recents", hasVisibleTask(task))
        manager.appTasks.single { it.taskInfo?.taskId == task }.moveToFront()
    }

    private fun awaitBackgroundCard(task: Int, main: MainActivity, pip: Boolean = false) {
        // Android can put Home directly behind a task selected from Recents. In either
        // case the original task must be stopped, still in Recents, and free of a tab.
        await("The card must stay in Recents with the collection or Home focused (PiP=$pip)") {
            var settled = false
            instrumentation.runOnMainSync {
                settled = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.STOPPED).filterIsInstance<BookmarkWindowActivity>()
                    .any { it.taskId == task }
            }
            val automation = instrumentation.uiAutomation
            val windows = automation.windows
            settled && hasVisibleTask(task, empty = true) &&
                (main.hasWindowFocus() || windows.any { it.isFocused && it.root?.packageName?.toString() == launcherPackage }) &&
                windows.any { it.isInPictureInPictureMode } == pip
        }
    }

    private fun dismissPip(task: Int, main: MainActivity) {
        await("Android must accept the floating window's dismiss action") {
            instrumentation.uiAutomation.windows.firstOrNull { it.isInPictureInPictureMode }
                ?.root?.performAction(AccessibilityNodeInfo.ACTION_DISMISS) == true
        }
        awaitBackgroundCard(task, main)
    }

    private fun assertMinimizedAndRestore(task: Int, main: MainActivity) {
        awaitBackgroundCard(task, main, pip = true)
        // PiP accessibility bounds can describe the unscaled app surface. Use Android's actual
        // full-screen action instead of coordinates, which can hit the collection underneath.
        await("Android must accept the floating window's full-screen action") {
            instrumentation.uiAutomation.windows.firstOrNull { it.isInPictureInPictureMode }
                ?.root?.performAction(AccessibilityNodeInfo.ACTION_EXPAND) == true
        }
        await("The browser must leave picture-in-picture after expanding") {
            instrumentation.uiAutomation.windows.none { it.isInPictureInPictureMode }
        }
    }

    private suspend fun saveCardIcon(mode: IconSourceMode, color: Int): String {
        val artwork = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        return try {
            artwork.eraseColor(color)
            application.container.iconStore.save(java.util.UUID.randomUUID().toString(), 1, mode, artwork)
        } finally {
            artwork.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun assertTaskArtwork(task: Int, bookmark: BookmarkItem) {
        val artwork = application.container.iconResolver.resolve(bookmark)
        try {
            val expectedColor = artwork.getPixel(0, 0)
            await("The task must show the selected bookmark icon inside the system mask") {
                val description = manager.appTasks.firstOrNull { it.taskInfo?.taskId == task }?.taskInfo?.taskDescription
                description?.label == bookmark.title && description.icon?.let { icon ->
                    icon.getPixel(icon.width / 2, icon.height / 8) == expectedColor &&
                        Color.alpha(icon.getPixel(0, 0)) == 0
                } == true
            }
        } finally {
            artwork.recycle()
        }
    }

    private fun hasVisibleTask(task: Int, empty: Boolean = false): Boolean = manager.appTasks.any {
        val info = it.taskInfo
        info?.taskId == task && (!empty || info.numActivities == 1) &&
            info.baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS == 0
    }

    private fun recreateHost(task: Int) {
        var host: BookmarkWindowActivity? = null
        await("The browser must cover its host before recreation") {
            instrumentation.runOnMainSync {
                host = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.STOPPED)
                    .filterIsInstance<BookmarkWindowActivity>().firstOrNull { it.taskId == task }
            }
            host != null
        }
        val original = host!!
        instrumentation.runOnMainSync { original.recreate() }
        await("The host must finish recreation without replacing the browser") {
            var recreated = false
            instrumentation.runOnMainSync {
                recreated = original.isDestroyed && ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.STOPPED).filterIsInstance<BookmarkWindowActivity>()
                    .any { it.taskId == task && it !== original }
            }
            recreated
        }
    }

    private fun clickView(id: String) {
        await("Expected browser/system control: $id") {
            instrumentation.uiAutomation.windows.asSequence().mapNotNull { it.root }
                .flatMap { it.findAccessibilityNodeInfosByViewId(id).asSequence() }
                .any { node ->
                    var target: AccessibilityNodeInfo? = node
                    while (target != null && !target.isClickable) target = target.parent
                    target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
        }
    }

    private fun collection(): MainActivity {
        // Model an external launcher, not a background app trying to start itself. Wait for the
        // system command so a pending Home transition cannot cover the activity afterwards.
        val component = ComponentName(context, MainActivity::class.java).flattenToString()
        shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n $component")
        var activity: MainActivity? = null
        await("The application launcher should resume the collection, not a previous web page") {
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull()
            }
            activity != null
        }
        return activity!!
    }

    private fun home() {
        // Querying the Home package from the target is subject to package visibility. Let the
        // system resolve and wait for Home itself, just as for the external launcher above.
        shell("am start -W -a android.intent.action.MAIN -c android.intent.category.HOME")
    }

    private fun shell(command: String): String {
        val output = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command)
        ).use { it.readBytes().toString(Charsets.UTF_8) }
        assertFalse(output, output.contains("Error:"))
        return output
    }

    private fun open(activity: MainActivity, bookmark: BookmarkItem): Int {
        opened.clear()
        instrumentation.runOnMainSync { assertTrue(BookmarkWindows.open(activity, bookmark).opened) }
        return browserTask(bookmark)
    }

    private fun browserTask(bookmark: BookmarkItem): Int {
        val event = opened.poll(15, TimeUnit.SECONDS) ?: error("The browser window did not resume")
        assertEquals(bookmark.url, event.getStringExtra("url"))
        assertTrue("The fixture must exercise Custom Tabs", event.getBooleanExtra("customTab", false))
        browserInstance = event.getStringExtra("instanceId")
        return event.getIntExtra("taskId", -1).also { assertTrue(it >= 0) }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        captureScreen("window-timeout-${System.currentTimeMillis()}.png")
        val windows = instrumentation.uiAutomation.windows.joinToString("\n") {
            "window=${it.id}, pip=${it.isInPictureInPictureMode}, package=${it.root?.packageName}"
        }
        val tasks = manager.appTasks.joinToString("\n") { runCatching { it.taskInfo.toString() }.getOrDefault("task unavailable") }
        fail("$message\n$windows\n$tasks")
    }

    private fun captureScreen(name: String) {
        val file = File(context.getExternalFilesDir(null), "screenshots/$name")
        file.parentFile!!.mkdirs()
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun setFixtureEnabled(enabled: Boolean) {
        instrumentation.uiAutomation.adoptShellPermissionIdentity()
        try {
            for (type in listOf(WindowBrowserFixture::class.java, WindowBrowserServiceFixture::class.java)) {
                context.packageManager.setComponentEnabledSetting(ComponentName(instrumentation.context, type),
                    if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP)
            }
        } finally { instrumentation.uiAutomation.dropShellPermissionIdentity() }
    }

    private fun fixtureDiscovery(): String {
        val pkg = instrumentation.context.packageName
        val pm = context.packageManager
        val activities = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com/"))
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg), PackageManager.GET_RESOLVED_FILTER)
            .map { "${it.activityInfo?.name}: enabled=${it.activityInfo?.enabled}, exported=${it.activityInfo?.exported}, authorities=${it.filter?.countDataAuthorities()}" }
        val services = pm.queryIntentServices(Intent(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION).setPackage(pkg), 0)
            .map { "${it.serviceInfo?.name}: enabled=${it.serviceInfo?.enabled}, exported=${it.serviceInfo?.exported}" }
        val globalActivities = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com/"))
            .addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.GET_RESOLVED_FILTER).map { it.activityInfo?.packageName }
        val globalServices = pm.queryIntentServices(Intent(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION), 0)
            .map { it.serviceInfo?.packageName }
        val states = listOf(WindowBrowserFixture::class.java, WindowBrowserServiceFixture::class.java)
            .associate { it.simpleName to pm.getComponentEnabledSetting(ComponentName(instrumentation.context, it)) }
        return "caller=${context.packageName}, fixture=$pkg, states=$states, activities=$activities, services=$services, globalActivities=$globalActivities, globalServices=$globalServices, catalog=${BrowserCatalog.list(context)}"
    }
}
