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
        newFolder: FolderDestination.New? = null,
        entryId: String? = null,
        changePlacement: Boolean = entryId != null || newFolder != null,
    ): BookmarkItem = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val (tags, added) = LibraryTags.resolve(old.tags, changes ?: TagChanges())
            val created = newFolder?.let { BookmarkFolder(name = LibraryFolders.name(it.name), parentId = it.parentId) }
            val normalized = item.copy(title = item.title.trim(), url = normalizedUrl(item),
                folderId = created?.id ?: item.folderId,
                tagIds = if (changes == null) item.tagIds else (item.tagIds - changes.removeIds) + added)
            BookmarkCodec.validate(normalized)
            val index = old.bookmarks.indexOfFirst { it.id == normalized.id }
            val updated = old.bookmarks.toMutableList().apply {
                if (index < 0) add(0, normalized) else set(index, normalized)
            }
            val folders = if (created == null) old.folders else old.folders + created
            val pending = old.copy(bookmarks = updated, tags = tags, folders = folders)
            val entries = EntryOperations.onSave(pending, normalized, index < 0, entryId, changePlacement || created != null)
            val committed = LibraryEntries.project(pending.copy(entries = entries))
            writeToDisk(committed)
            committed.bookmarks.first { it.id == normalized.id }
        }
    }

    suspend fun delete(id: String): BookmarkItem? = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val deleted = mutableLibrary.value.bookmarks.firstOrNull { it.id == id } ?: return@withLock null
            val old = mutableLibrary.value
            writeToDisk(old.copy(bookmarks = old.bookmarks.filterNot { it.id == id },
                entries = LibraryEntries.normalize(old.entries.filterNot { it.bookmarkId == id })))
            deleted
        }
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
            // A bookmark-only update must not collapse existing shortcuts or resurrect removed ones.
            val old = mutableLibrary.value
            val keep = normalized.mapTo(mutableSetOf(), BookmarkItem::id)
            val existing = old.bookmarks.mapTo(mutableSetOf(), BookmarkItem::id)
            val entries = old.entries.filter { it.bookmarkId in keep } +
                LibraryEntries.migrate(normalized.filterNot { it.id in existing })
            writeToDisk(LibraryEntries.project(old.copy(bookmarks = normalized, entries = LibraryEntries.normalize(entries))))
        }
    }

    suspend fun librarySnapshot(): LibrarySnapshot = withContext(Dispatchers.IO) {
        mutex.withLock { ensureAvailable(); mutableLibrary.value }
    }

    suspend fun replaceAll(snapshot: LibrarySnapshot) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            writeToDisk(LibraryEntries.project(snapshot.copy(bookmarks = snapshot.bookmarks.map {
                it.copy(title = it.title.trim(), url = normalizedUrl(it))
            })))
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

    /** Move a folder without changing its identity or contents; cycles and duplicate siblings are rejected. */
    suspend fun moveFolder(id: String, parentId: String?): LibraryUndo? = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            val folder = old.folders.firstOrNull { it.id == id } ?: error("文件夹已被删除")
            if (folder.parentId == parentId) return@withLock null
            check(parentId == null || old.folders.any { it.id == parentId }) { "目标文件夹已被删除" }
            val descendants = LibraryFolders.descendantIds(old.folders, id)
            require(parentId != id && parentId !in descendants) { "不能将文件夹移动到自身或其子文件夹" }
            require(old.folders.none {
                it.id != id && it.parentId == parentId && LibraryFolders.key(it.name) == LibraryFolders.key(folder.name)
            }) { "目标位置已存在同名文件夹" }
            val updated = old.copy(folders = old.folders.map {
                if (it.id == id) it.copy(parentId = parentId) else it
            })
            writeToDisk(updated)
            LibraryUndo.MoveFolder(id, folder.parentId, parentId)
        }
    }

    /** Remove the directory tree in one commit, retaining all bookmarks and independent tag links. */
    suspend fun deleteFolder(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureAvailable()
            val old = mutableLibrary.value
            if (old.folders.none { it.id == id }) return@withLock
            val removed = LibraryFolders.descendantIds(old.folders, id) + id
            writeToDisk(LibraryEntries.project(old.copy(
                folders = old.folders.filterNot { it.id in removed },
                entries = LibraryEntries.dissolve(old, removed),
            )))
        }
    }

    suspend fun moveBookmarks(ids: Set<String>, folderId: String?): Int =
        moveBookmarksWithUndo(ids, folderId)?.count ?: 0

    suspend fun moveBookmarksWithUndo(ids: Set<String>, folderId: String?): LibraryUndo? =
        changeEntries { EntryOperations.moveBookmarks(it, ids, folderId) }

    suspend fun createFolderAndMoveBookmarks(
        name: String, parentId: String?, bookmarkIds: Set<String>,
    ): LibraryUndo = checkNotNull(changeEntries {
        val folder = BookmarkFolder(name = LibraryFolders.name(name), parentId = parentId)
        EntryOperations.moveBookmarks(it, bookmarkIds, folder.id, folder)
    })

    suspend fun moveEntriesWithUndo(entryIds: Set<String>, folderId: String?): LibraryUndo? =
        changeEntries { EntryOperations.move(it, entryIds, folderId) }

    suspend fun copyEntriesWithUndo(entryIds: Set<String>, folderId: String?): LibraryUndo =
        checkNotNull(changeEntries { library ->
            val bookmarks = LibraryEntries.selected(library, entryIds).map { it.bookmarkId }
            EntryOperations.copy(library, bookmarks, folderId)
        })

    suspend fun copyBookmarksWithUndo(bookmarkIds: Set<String>, folderId: String?): LibraryUndo =
        checkNotNull(changeEntries { EntryOperations.copy(it, bookmarkIds.toList(), folderId) })

    suspend fun createFolderAndMoveEntries(
        name: String, parentId: String?, entryIds: Set<String>,
    ): LibraryUndo = checkNotNull(changeEntries {
        val folder = BookmarkFolder(name = LibraryFolders.name(name), parentId = parentId)
        EntryOperations.move(it, entryIds, folder.id, folder)
    })

    suspend fun createFolderAndCopyBookmarks(
        name: String, parentId: String?, bookmarkIds: Set<String>,
    ): LibraryUndo = checkNotNull(changeEntries {
        val folder = BookmarkFolder(name = LibraryFolders.name(name), parentId = parentId)
        EntryOperations.copy(it, bookmarkIds.toList(), folder.id, folder)
    })

    suspend fun removeEntriesWithUndo(entryIds: Set<String>): LibraryUndo =
        checkNotNull(changeEntries { EntryOperations.remove(it, entryIds) })

    suspend fun reorderEntries(
        folderId: String?, baseOrder: List<String>, orderedScope: List<String>,
    ): LibraryUndo? = changeEntries { EntryOperations.reorder(it, folderId, baseOrder, orderedScope) }

    /** Resolve the entire selection against one current snapshot. Publish only after disk commit. */
    private suspend fun changeEntries(operation: (LibrarySnapshot) -> EntryChange?): LibraryUndo? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                ensureAvailable()
                val change = operation(mutableLibrary.value) ?: return@withLock null
                writeToDisk(change.result)
                change.undo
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
                BookmarkCodec.validate(restored)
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
                    if (total > BookmarkCodec.MAX_LIBRARY_BYTES) throw IOException("收藏文件超过安全读取上限")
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
        require(bytes.size <= BookmarkCodec.MAX_LIBRARY_BYTES) { "收藏文件超过安全存储上限" }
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
