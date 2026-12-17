package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.LibraryFolders
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Offline, bounded browser paths and hostname labels; our own exports can retain empty folders. */
internal class HtmlImportGrouping {
    // Parent links avoid retaining a complete copy of every ancestor's name at every depth.
    class FolderPath internal constructor(
        val parent: FolderPath?,
        val id: String,
        val name: String,
    )

    private val groups = linkedMapOf<String, BookmarkFolder>()

    fun child(parent: FolderPath?, rawName: String, native: Boolean = false): FolderPath? {
        // An exported app name was already bounded. Don't collapse meaningful internal spaces
        // or append a second digest when reimporting a previously shortened browser name.
        val exact = native && rawName.length <= LibraryFolders.MAX_NAME && rawName.none(Char::isISOControl)
        val name = if (exact) rawName.trim() else clean(rawName)
        if (name.isEmpty()) return parent
        val key = LibraryFolders.key(name)
        val seed = "WebShortcuts HTML folder\u0000${parent?.id.orEmpty()}\u0000$key"
        val id = UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
        // Reserve the generated suffix across files. A literal lookalike must not silently
        // merge with a long source folder that was abbreviated on an earlier import.
        val label = if (!exact && (name.length > LibraryFolders.MAX_NAME || GENERATED_SUFFIX.containsMatchIn(name))) {
            val suffix = digest(key).take(12)
            var end = minOf(name.length, LibraryFolders.MAX_NAME - suffix.length - 1)
            if (end in 1 until name.length && name[end - 1].isHighSurrogate() && name[end].isLowSurrogate()) end--
            name.substring(0, end) + "…" + suffix
        } else name
        return FolderPath(parent, id, label)
    }

    fun folderId(path: FolderPath?, url: String): String {
        val leaf = path ?: run {
            // Use the already validated authority without DNS. URI.host rejects local hosts such as "local.1".
            val authority = URI(url).rawAuthority
            val rawHost = if (authority.startsWith('[')) authority.substringBefore(']') + "]"
                else authority.substringBefore(':')
            val host = rawHost.lowercase(Locale.ROOT).removeSuffix(".").removePrefix("www.")
            checkNotNull(child(null, host)) { "网站缺少可分组的域名" }
        }
        register(leaf)
        return leaf.id
    }

    fun register(leaf: FolderPath) {
        val missing = mutableListOf<FolderPath>()
        var cursor: FolderPath? = leaf
        while (cursor != null && cursor.id !in groups) {
            missing += cursor
            cursor = cursor.parent
        }
        missing.asReversed().forEach {
            groups[it.id] = BookmarkFolder(it.id, it.name, it.parent?.id)
        }
    }

    fun folders(): List<BookmarkFolder> = groups.values.toList()

    private fun clean(value: String): String = buildString {
        var space = false
        value.forEach { character ->
            if (character.isWhitespace() || character.isISOControl()) {
                space = isNotEmpty()
            } else {
                if (space) append(' ')
                append(character)
                space = false
            }
        }
    }

    private fun digest(value: String): String = buildString {
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).forEach { byte ->
            val number = byte.toInt() and 0xff
            append(HEX[number ushr 4]).append(HEX[number and 0x0f])
        }
    }

    private companion object {
        const val HEX = "0123456789abcdef"
        val GENERATED_SUFFIX = Regex("…[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
    }
}
