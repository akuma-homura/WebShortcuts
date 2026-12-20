package io.github.homura251.webshortcuts.shortcuts

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.PersistableBundle
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.icons.IconResolver
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ShortcutUpdate { NOT_PINNED, REQUESTED, PENDING }

/** Android owns the set of pins, including removals and disabled entries across process restarts. */
class ShortcutPublisher(
    private val context: Context,
    private val iconResolver: IconResolver,
) {
    private suspend fun <T> withLauncher(failure: T, action: suspend ShortcutManager.() -> T): T =
        withContext(Dispatchers.IO) {
            try {
                context.getSystemService(ShortcutManager::class.java)?.action() ?: failure
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The user profile may be locked or the launcher may reject the change.
                failure
            }
        }

    // Older versions pinned the bookmark ID itself and did not set shortcut metadata.
    private fun ShortcutManager.pinsByBookmark(): Map<String, List<String>> =
        pinnedShortcuts.groupBy({ it.extras?.getString(ShortcutIntents.EXTRA_BOOKMARK_ID) ?: it.id }, { it.id })

    /** An accepted request is not a pin. Do not change any existing entry before confirmation. */
    suspend fun pin(bookmark: BookmarkItem): Boolean = withLauncher(false) {
        if (!isRequestPinShortcutSupported) return@withLauncher false
        val icon = Icon.createWithAdaptiveBitmap(iconResolver.resolve(bookmark))
        val shortcut = build(bookmark, UUID.randomUUID().toString(), icon)
        requestPinShortcut(shortcut, null)
    }

    suspend fun update(bookmark: BookmarkItem): ShortcutUpdate = withLauncher(ShortcutUpdate.PENDING) {
        val ids = pinsByBookmark()[bookmark.id] ?: return@withLauncher ShortcutUpdate.NOT_PINNED
        if (updatePins(bookmark, ids)) ShortcutUpdate.REQUESTED else ShortcutUpdate.PENDING
    }

    private suspend fun ShortcutManager.updatePins(bookmark: BookmarkItem, ids: List<String>): Boolean {
        if (isRateLimitingActive) return false
        val icon = Icon.createWithAdaptiveBitmap(iconResolver.resolve(bookmark))
        return updateShortcuts(ids.map { build(bookmark, it, icon) })
    }

    /** Reconcile existing entries only. Importing on a new device never requests a pin. */
    suspend fun reconcileAfterImport(before: List<BookmarkItem>, after: List<BookmarkItem>): Boolean = withLauncher(false) {
        val pins = pinsByBookmark()
        val retained = after.mapTo(hashSetOf()) { it.id }
        val removed = before.filterNot { it.id in retained }.flatMap { pins[it.id].orEmpty() }
        disablePins(removed, "此收藏已被替换，请在 WebShortcuts 中重新添加")

        val previous = before.associateBy { it.id }
        for (item in after) {
            val ids = pins[item.id] ?: continue
            val old = previous[item.id]
            if (old?.copy(tagIds = item.tagIds, updatedAt = item.updatedAt) == item) continue
            enableShortcuts(ids)
            if (!updatePins(item, ids)) return@withLauncher false
        }
        true
    }

    suspend fun disable(id: String): Boolean = disable(setOf(id))

    suspend fun disable(ids: Set<String>): Boolean = withLauncher(false) {
        val pins = pinsByBookmark()
        disablePins(ids.flatMap { pins[it].orEmpty() }, "此收藏已删除，请在 WebShortcuts 中重新添加")
        true
    }

    private fun ShortcutManager.disablePins(ids: List<String>, message: String) {
        if (ids.isEmpty()) return
        disableShortcuts(ids, message)
        removeDynamicShortcuts(ids)
    }

    private fun build(bookmark: BookmarkItem, shortcutId: String, icon: Icon): ShortcutInfo =
        ShortcutInfo.Builder(context, shortcutId)
            .setShortLabel(shortLabel(bookmark.title))
            .setLongLabel(bookmark.title)
            .setIcon(icon)
            .setExtras(PersistableBundle().apply { putString(ShortcutIntents.EXTRA_BOOKMARK_ID, bookmark.id) })
            .setIntent(ShortcutIntents.forBookmark(context, bookmark.id))
            .build()

    private fun shortLabel(title: String): String {
        val count = minOf(40, title.codePointCount(0, title.length))
        return title.substring(0, title.offsetByCodePoints(0, count))
    }
}
