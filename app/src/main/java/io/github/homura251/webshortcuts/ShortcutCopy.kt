package io.github.homura251.webshortcuts

import io.github.homura251.webshortcuts.data.BookmarkItem
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The caller holds mutationMutex. Do not publish a second bookmark until all private assets exist.
 * On cancellation after an atomic commit, recheck ownership before discarding staged files.
 */
internal suspend fun AppContainer.duplicateBookmark(
    bookmarkId: String, folderId: String?, epoch: Long,
): BookmarkItem {
    val source = repository.find(bookmarkId) ?: error("收藏已不存在")
    val newId = UUID.randomUUID().toString()
    suspend fun copyIcon(path: String?) = path?.let {
        val bytes = iconStore.exportBytes(it) ?: error("图标文件不可用，未创建副本")
        iconStore.restoreBytes(it, bytes)
    }
    var page: String? = null
    try {
        val now = System.currentTimeMillis()
        val copiedTitle = source.title.take(155).trimEnd().trimEnd { it.isHighSurrogate() } + "（副本）"
        page = source.localFileName?.let { localPageStore.duplicate(it) }
        val copy = source.copy(
            id = newId, title = copiedTitle, folderId = folderId, localFileName = page,
            autoImagePath = copyIcon(source.autoImagePath), customImagePath = copyIcon(source.customImagePath),
            customOriginalPath = copyIcon(source.customOriginalPath), createdAt = now, updatedAt = now,
        )
        transferGate.requireWritable(epoch)
        return repository.save(copy)
    } catch (failure: Exception) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching {
                val owners = repository.snapshot()
                page?.let { name -> if (owners.none { it.localFileName == name }) localPageStore.delete(name) }
                iconStore.cleanup(owners)
            }
        }
        throw failure
    }
}
