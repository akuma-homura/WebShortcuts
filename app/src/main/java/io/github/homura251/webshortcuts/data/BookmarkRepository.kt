package io.github.homura251.webshortcuts.data

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Local metadata storage. A completed disk transaction precedes every observable state update.
 * Corrupt or unsupported data remains untouched; subsequent writes are blocked until a successful
 * load, so an empty screen can never accidentally overwrite the user's collection.
 */
class BookmarkRepository(context: Context) {
    private val metadata = AtomicFile(File(context.filesDir, "bookmarks.json"))
    private val mutex = Mutex()
    private var attemptedLoad = false
    private val mutableLibrary = MutableStateFlow(LibrarySnapshot())
    val library: StateFlow<LibrarySnapshot> = mutableLibrary.asStateFlow()
    private val mutableLoadError = MutableStateFlow<String?>(null)
    // Compatibility projection; value reads and collection both use the same committed snapshot.
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class, kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi::class)
    val bookmarks: StateFlow<List<BookmarkItem>> = object : StateFlow<List<BookmarkItem>> {
        override val value get() = library.value.bookmarks
        override val replayCache get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<List<BookmarkItem>>): Nothing =
            library.collect { collector.emit(it.bookmarks) }
    }
    val loadError: StateFlow<String?> = mutableLoadError.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock { readFromDisk() }
    }

    /** Resolve pending labels and a pending location inside the same atomic library write. */
    suspend fun save(
        item: BookmarkItem,
        changes: TagChanges? = null,
        destination: FolderDestination? = null,
        // Only an explicit filing edit supplies the original occurrence. Metadata saves do neither.
        replaceEntryId: String? = null,
    ): BookmarkItem = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val (tags, added) = LibraryTags.resolve(old.tags, changes ?: TagChanges())
            val normalized = item.copy(title = item.title.trim(), url = normalizedUrl(item),
                tagIds = if (changes == null) item.tagIds else (item.tagIds - changes.removeIds) + added)
            BookmarkCodec.validate(normalized)
            val index = old.bookmarks.indexOfFirst { it.id == normalized.id }
            val updated = old.bookmarks.toMutableList().apply {
                if (index < 0) add(0, normalized) else set(index, normalized)
            }
            val library = old.copy(bookmarks = updated, tags = tags)
            val filed = when {
                replaceEntryId != null -> {
                    check(old.entries.any { it.entryId == replaceEntryId && it.bookmarkId == item.id }) {
                        "原位置已变化，请重新编辑"
                    }
                    if (destination == null) library.removePlacements(emptySet(), setOf(replaceEntryId))
                    else library.place(destination, entryIds = setOf(replaceEntryId))
                }
                destination != null -> library.place(destination, addBookmarkIds = listOf(item.id))
                else -> library
            }
            writeToDisk(filed)
            normalized
        }
    }

    suspend fun delete(id: String): BookmarkItem? = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            if (mutableLibrary.value.bookmarks.none { it.id == id }) return@withLock null
            deleteLocked(setOf(id)).single()
        }
    }

    suspend fun deleteBookmarks(ids: Set<String>): List<BookmarkItem> = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            deleteLocked(ids)
        }
    }

    private fun deleteLocked(ids: Set<String>): List<BookmarkItem> {
        val old = mutableLibrary.value
        old.checkSelection(ids)
        val (deleted, kept) = old.bookmarks.partition { it.id in ids }
        writeToDisk(old.copy(bookmarks = kept, entries = old.entries.filterNot { it.bookmarkId in ids }))
        return deleted
    }

    suspend fun find(id: String): BookmarkItem? = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            mutableLibrary.value.bookmarks.firstOrNull { it.id == id }
        }
    }

    suspend fun snapshot(): List<BookmarkItem> = withContext(Dispatchers.IO) {
        mutex.withLock { ensureAvailable(); mutableLibrary.value.bookmarks.toList() }
    }

    /** Caller holds the app mutation mutex while staging images and committing the collection. */
    suspend fun replaceAll(items: List<BookmarkItem>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val normalized = items.map { it.copy(title = it.title.trim(), url = normalizedUrl(it)) }
            val kept = normalized.mapTo(hashSetOf()) { it.id }
            writeToDisk(mutableLibrary.value.copy(bookmarks = normalized,
                entries = mutableLibrary.value.entries.filter { it.bookmarkId in kept }))
        }
    }

    suspend fun librarySnapshot(): LibrarySnapshot = withContext(Dispatchers.IO) {
        mutex.withLock { ensureAvailable(); mutableLibrary.value }
    }

    suspend fun replaceAll(snapshot: LibrarySnapshot) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            writeToDisk(snapshot.copy(bookmarks = snapshot.bookmarks.map {
                it.copy(title = it.title.trim(), url = normalizedUrl(it))
            }))
        }
    }

    suspend fun createTag(rawName: String): BookmarkTag = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val name = LibraryTags.name(rawName)
            require(mutableLibrary.value.tags.none { LibraryTags.key(it.name) == LibraryTags.key(name) }) { "标签名称已存在" }
            require(mutableLibrary.value.tags.size < LibraryTags.MAX_TAGS) { "标签数量已达到上限" }
            val tag = BookmarkTag(name = name)
            writeToDisk(mutableLibrary.value.copy(tags = mutableLibrary.value.tags + tag))
            tag
        }
    }

    suspend fun renameTag(id: String, rawName: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            check(old.tags.any { it.id == id }) { "标签已被删除" }
            val name = LibraryTags.name(rawName)
            require(old.tags.none { it.id != id && LibraryTags.key(it.name) == LibraryTags.key(name) }) { "标签名称已存在" }
            val updated = old.copy(tags = old.tags.map { if (it.id == id) it.copy(name = name) else it })
            if (updated != old) writeToDisk(updated)
        }
    }

    suspend fun deleteTag(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val updated = old.copy(tags = old.tags.filterNot { it.id == id }, bookmarks = old.bookmarks.map {
                if (id in it.tagIds) it.copy(tagIds = it.tagIds - id, updatedAt = System.currentTimeMillis()) else it
            })
            if (updated != old) writeToDisk(updated)
        }
    }

    /** Deltas apply to current records, preserving all unrelated fields and labels. */
    suspend fun applyTags(ids: Set<String>, changes: TagChanges): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            applyTagsLocked(ids, changes)
        }
    }

    suspend fun addTagWithUndo(bookmarkId: String, tagId: String): LibraryUndo? = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val item = mutableLibrary.value.bookmarks.firstOrNull { it.id == bookmarkId } ?: error("收藏已被删除")
            val now = System.currentTimeMillis()
            val changed = applyTagsLocked(setOf(bookmarkId), TagChanges(addIds = setOf(tagId)), now)
            if (changed == 0) return@withLock null
            LibraryUndo.AddTag(item, tagId, now)
        }
    }

    private fun applyTagsLocked(ids: Set<String>, changes: TagChanges, now: Long = System.currentTimeMillis()): Int {
        val old = mutableLibrary.value
        old.checkSelection(ids)
        val (tags, added) = LibraryTags.resolve(old.tags, changes)
        var changed = 0
        val items = old.bookmarks.map { item ->
            val next = if (item.id in ids) (item.tagIds - changes.removeIds) + added else item.tagIds
            if (next == item.tagIds) item else {
                changed++
                item.copy(tagIds = next, updatedAt = now)
            }
        }
        val updated = old.copy(bookmarks = items, tags = tags)
        if (updated != old) writeToDisk(updated)
        return changed
    }

    suspend fun createFolder(rawName: String, parentId: String? = null): BookmarkFolder = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val folder = BookmarkFolder(name = LibraryFolders.name(rawName), parentId = parentId)
            // The codec validates the entire tree, including parent, sibling names and capacity.
            writeToDisk(old.copy(folders = old.folders + folder))
            folder
        }
    }

    suspend fun renameFolder(id: String, rawName: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            check(old.folders.any { it.id == id }) { "文件夹已被删除" }
            val name = LibraryFolders.name(rawName)
            val updated = old.copy(folders = old.folders.map { if (it.id == id) it.copy(name = name) else it })
            if (updated != old) writeToDisk(updated)
        }
    }

    suspend fun moveFolder(id: String, parentId: String?): LibraryUndo? =
        move(setOf(id), emptySet(), parentId?.let { FolderDestination.Existing(it) })

    suspend fun move(
        folderIds: Set<String>, entryIds: Set<String>, destination: FolderDestination?,
    ): LibraryUndo? = organize(folderIds.size + entryIds.size) {
        place(destination, folderIds, entryIds)
    }

    /** A list, not a set: two selected occurrences produce two copies, even in their own folder. */
    suspend fun addToFolder(bookmarkIds: List<String>, destination: FolderDestination): LibraryUndo =
        checkNotNull(organize(bookmarkIds.size) { place(destination, addBookmarkIds = bookmarkIds) })

    suspend fun remove(folderIds: Set<String>, entryIds: Set<String>): LibraryUndo =
        checkNotNull(organize(folderIds.size + entryIds.size) { removePlacements(folderIds, entryIds) })

    private suspend fun organize(
        count: Int, change: LibrarySnapshot.() -> LibrarySnapshot,
    ): LibraryUndo? = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            require(count > 0) { "请选择要整理的项目" }
            val before = mutableLibrary.value
            val after = before.change()
            if (after == before) return@withLock null
            val undo = LibraryUndo.Organization(before, after, count)
            writeToDisk(after)
            undo
        }
    }

    private fun LibrarySnapshot.checkSelection(ids: Set<String>) {
        check(ids.isNotEmpty() && bookmarks.count { it.id in ids } == ids.size) { "所选收藏已被删除，请重新选择" }
    }

    suspend fun undo(change: LibraryUndo): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val restored = change.restore(mutableLibrary.value) ?: return@withLock false
            // A previous parent may have disappeared, become a descendant or gained a namesake.
            try {
                LibraryFolders.validate(restored)
            } catch (_: IllegalArgumentException) {
                return@withLock false
            }
            writeToDisk(restored)
            true
        }
    }

    suspend fun reorderBookmarks(baseOrder: List<String>, orderedScope: List<String>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val updated = old.copy(bookmarks = LibraryOrdering.reorder(old.bookmarks, BookmarkItem::id, baseOrder, orderedScope))
            if (updated != old) writeToDisk(updated)
        }
    }

    suspend fun reorderEntries(folderId: String, baseOrder: List<String>, orderedScope: List<String>) =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                ensureAvailable()
                val old = mutableLibrary.value
                val updated = old.copy(entries = LibraryOrdering.reorderEntries(old, folderId, baseOrder, orderedScope))
                if (updated != old) writeToDisk(updated)
            }
        }

    suspend fun reorderTags(baseOrder: List<String>, orderedScope: List<String>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val updated = old.copy(tags = LibraryOrdering.reorder(old.tags, BookmarkTag::id, baseOrder, orderedScope))
            if (updated != old) writeToDisk(updated)
        }
    }

    suspend fun reorderFolders(baseOrder: List<String>, orderedScope: List<String>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val updated = old.copy(folders = LibraryOrdering.reorder(old.folders, BookmarkFolder::id, baseOrder, orderedScope))
            if (updated != old) writeToDisk(updated)
        }
    }

    private fun ensureAvailable() {
        if (!attemptedLoad) readFromDisk()
        mutableLoadError.value?.let { throw IOException(it) }
    }

    private fun normalizedUrl(item: BookmarkItem): String =
        if (item.isLocal) item.url else UrlNormalizer.normalize(item.url)

    private fun readFromDisk() {
        attemptedLoad = true
        try {
            // AtomicFile.openRead also restores an interrupted write's backup when applicable.
            val input = try { metadata.openRead() } catch (missing: java.io.FileNotFoundException) {
                if (metadata.baseFile.exists() || File(metadata.baseFile.path + ".bak").exists()) throw missing
                mutableLibrary.value = LibrarySnapshot()
                mutableLoadError.value = null
                return
            }
            val json = input.use { stream ->
                val output = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = stream.read(chunk)
                    if (read < 0) break
                    total += read
                    if (total > BookmarkCodec.MAX_JSON_BYTES) throw IOException("收藏文件超过安全读取上限")
                    output.write(chunk, 0, read)
                }
                output.toString(Charsets.UTF_8.name())
            }
            mutableLibrary.value = BookmarkCodec.decodeLibrary(json)
            mutableLoadError.value = null
        } catch (failure: Exception) {
            mutableLoadError.value = "无法读取本地收藏，原文件已保留。${failure.message.orEmpty().take(160)}"
        }
    }

    private fun writeToDisk(snapshot: LibrarySnapshot) {
        val committed = snapshot.copy(
            bookmarks = snapshot.bookmarks.map { it.copy(tagIds = it.tagIds.toSet()) },
            tags = snapshot.tags.toList(),
            folders = snapshot.folders.toList(),
            entries = snapshot.entries.toList(),
        )
        val bytes = BookmarkCodec.encode(committed).toByteArray(Charsets.UTF_8)
        require(bytes.size <= BookmarkCodec.MAX_JSON_BYTES) { "收藏文件超过安全存储上限" }
        val stream = metadata.startWrite()
        try {
            stream.write(bytes)
            metadata.finishWrite(stream)
        } catch (failure: Exception) {
            metadata.failWrite(stream)
            throw failure
        }
        mutableLibrary.value = committed
        mutableLoadError.value = null
    }
}
