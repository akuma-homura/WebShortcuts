package io.github.homura251.webshortcuts.data

import java.util.UUID
import io.github.homura251.webshortcuts.icons.CropRect

/** File names are freshly allocated, so wrapping the cache revision cannot overwrite old assets. */
internal fun nextImageVersion(current: Int): Int {
    require(current >= 0)
    return if (current == Int.MAX_VALUE) 1 else current + 1
}

/** Explicit icon selection. AUTO retains its mode even when rendering falls back to a monogram. */
enum class IconSourceMode { AUTO, CUSTOM, GENERATED }

/** A local document has a private copy; its browser-independent URL is deliberately empty. */
enum class BookmarkSourceType { WEB, HTML, MHTML }

/** The stable bookmark ID is shared by every launcher entry and the document task. */
data class BookmarkItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val selectedIconSource: IconSourceMode = IconSourceMode.AUTO,
    val autoImagePath: String? = null,
    val customImagePath: String? = null,
    val sourceUrl: String? = null,
    val imageVersion: Int = 1,
    val lastFetchedAt: Long? = null,
    val iconDescription: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val customOriginalPath: String? = null,
    val customCrop: CropRect? = null,
    val tagIds: Set<String> = emptySet(),
    val sourceType: BookmarkSourceType = BookmarkSourceType.WEB,
    /** Null means automatic. An explicit package must never fall back to another account. */
    val browserPackage: String? = null,
    val localFileName: String? = null,
    val localDisplayName: String? = null,
) {
    val isLocal: Boolean get() = sourceType != BookmarkSourceType.WEB
}

/** One occurrence in a real folder. Only the canonical bookmark owns assets and metadata. */
data class FolderEntry(
    val entryId: String = UUID.randomUUID().toString(),
    val bookmarkId: String,
    val folderId: String,
    val position: Int,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Both catalogs and all associations form one persisted, observable transaction. */
data class LibrarySnapshot(
    val bookmarks: List<BookmarkItem> = emptyList(),
    val tags: List<BookmarkTag> = emptyList(),
    val folders: List<BookmarkFolder> = emptyList(),
    val entries: List<FolderEntry> = emptyList(),
) {
    fun unfiled(): List<BookmarkItem> {
        val filed = entries.mapTo(hashSetOf()) { it.bookmarkId }
        return bookmarks.filterNot { it.id in filed }
    }

    fun entriesIn(folderId: String): List<FolderEntry> =
        entries.filter { it.folderId == folderId }.sortedBy { it.position }
}
