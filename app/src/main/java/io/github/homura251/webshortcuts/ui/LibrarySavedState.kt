package io.github.homura251.webshortcuts.ui

import android.os.Bundle
import io.github.homura251.webshortcuts.data.LibrarySnapshot
import java.security.MessageDigest

/** A folder can contain far more placements than bookmarks. Two lists of their UUIDs can
 * exhaust Android's activity-state transaction even for a valid, moderately sized library.
 * Keep indices only when the ordered identity list can be checked again on restoration. */
internal fun saveIdOrder(base: List<String>, ids: List<String>): Bundle {
    val positions = base.withIndex().associate { (index, id) -> id to index }
    return Bundle().apply {
        putByteArray("base", fingerprint(base))
        putIntArray("indices", IntArray(ids.size) { positions[ids[it]] ?: -1 })
    }
}

internal fun Bundle.restoreIdOrder(base: List<String>): List<String>? {
    if (!fingerprint(base).contentEquals(getByteArray("base"))) return null
    return getIntArray("indices")?.map { base.getOrNull(it) ?: return null }
}

private fun fingerprint(ids: List<String>): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    for (id in ids) {
        digest.update(id.toByteArray(Charsets.UTF_8))
        digest.update(0) // Control characters are forbidden in every catalog ID.
    }
    return digest.digest()
}

private fun LibrarySnapshot.selectionIds() = buildList {
    folders.forEach { add("f${it.id}") }
    entries.forEach { add("e${it.entryId}") }
    bookmarks.forEach { add("b${it.id}") }
}

internal fun HomeUiState.saveSelection(): Bundle {
    val ids = selection.mapTo(arrayListOf()) {
        when (it) {
            is SelectionKey.Bookmark -> "b${it.bookmarkId}"
            is SelectionKey.Folder -> "f${it.folderId}"
            is SelectionKey.Entry -> "e${it.entryId}"
        }
    }
    // Small selections are cheap to store directly and survive unrelated catalog changes.
    return if (ids.size <= 512) Bundle().apply { putStringArrayList("ids", ids) }
        else saveIdOrder(library.selectionIds(), ids)
}

internal fun Bundle.restoreSelection(library: LibrarySnapshot): Set<SelectionKey> {
    val ids = getStringArrayList("ids") ?: restoreIdOrder(library.selectionIds()).orEmpty()
    return ids.mapNotNullTo(linkedSetOf()) {
        when (it.firstOrNull()) {
            'b' -> SelectionKey.Bookmark(it.drop(1))
            'f' -> SelectionKey.Folder(it.drop(1))
            'e' -> SelectionKey.Entry(it.drop(1))
            else -> null
        }
    }
}
