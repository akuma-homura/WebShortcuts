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

/** The ID is stable for the bookmark's lifetime and is also its launcher shortcut ID. */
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
    /** A bookmark has one location, independent of its zero or more tags. Null means unfiled. */
    val folderId: String? = null,
) {
    val isLocal: Boolean get() = sourceType != BookmarkSourceType.WEB
}

/** Both catalogs and all associations form one persisted, observable transaction. */
data class LibrarySnapshot(
    val bookmarks: List<BookmarkItem> = emptyList(),
    val tags: List<BookmarkTag> = emptyList(),
    val folders: List<BookmarkFolder> = emptyList(),
)
