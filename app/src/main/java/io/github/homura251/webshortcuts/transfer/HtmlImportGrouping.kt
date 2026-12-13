package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.data.LibraryTags
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Offline, bounded folder/hostname labels. Only folders containing valid bookmarks are registered. */
internal class HtmlImportGrouping {
    // A deep folder tree must not retain a complete copy of every ancestor's full path.
    class FolderPath internal constructor(
        val prefix: String,
        val length: Long,
        val fingerprint: String,
    )

    private data class Group(val id: String, val key: String, val prefix: String, val shortened: Boolean)
    private val groups = linkedMapOf<String, Group>()

    fun child(parent: FolderPath?, rawName: String): FolderPath? {
        val name = clean(rawName)
        if (name.isEmpty()) return parent
        val length = (parent?.length ?: 0) + (if (parent == null) 0 else 3) + name.length
        val prefix = if (parent == null) name.prefix(MAX_NAME) else
            (parent.prefix + " / " + name.prefix(MAX_NAME)).prefix(MAX_NAME)
        val fingerprint = digest((parent?.fingerprint ?: "folder") + "\u0000" + LibraryTags.key(name))
        return FolderPath(prefix, length, fingerprint)
    }

    fun tagId(path: FolderPath?, url: String): String {
        val groupPath = path ?: run {
            // UrlNormalizer has already validated and ASCII-normalized this host; URI never resolves DNS.
            // URI.host rejects some already-valid local hosts such as "local.1". The normalized
            // authority has no credentials or encoded host, so extracting it does not narrow policy.
            val authority = URI(url).rawAuthority
            val rawHost = if (authority.startsWith('[')) authority.substringBefore(']') + "]"
                else authority.substringBefore(':')
            val host = rawHost.lowercase(Locale.ROOT).removeSuffix(".").removePrefix("www.")
            check(host.isNotEmpty()) { "网站缺少可分组的域名" }
            FolderPath(host.prefix(MAX_NAME), host.length.toLong(), digest("host\u0000$host"))
        }
        val long = groupPath.length > MAX_NAME
        val key = if (long) "long:${groupPath.fingerprint}" else "name:${LibraryTags.key(groupPath.prefix)}"
        // Reserve the generated suffix syntax across imports, not just within this batch. A later
        // literal folder named exactly like an old abbreviation must not hijack that existing tag.
        val shortened = long || GENERATED_SUFFIX.containsMatchIn(groupPath.prefix)
        return groups.getOrPut(key) {
            val id = UUID.nameUUIDFromBytes(("WebShortcuts HTML group\u0000$key").toByteArray(Charsets.UTF_8)).toString()
            Group(id, key, groupPath.prefix, shortened)
        }.id
    }

    fun tags(): List<BookmarkTag> {
        // Reserve all natural names first, so a deliberately matching short name cannot collide with
        // an abbreviated long path. Sort long keys so disambiguation is independent of input order.
        val names = groups.values.filterNot { it.shortened }.associate { it.id to it.prefix }.toMutableMap()
        val reserved = names.values.mapTo(mutableSetOf(), LibraryTags::key)
        groups.values.filter { it.shortened }.sortedBy { it.key }.forEach { group ->
            var attempt = 0
            var name: String
            do {
                val suffix = digest(group.key + "\u0000" + attempt++).take(12)
                name = group.prefix.prefix(MAX_NAME - suffix.length - 1) + "…" + suffix
            } while (!reserved.add(LibraryTags.key(name)))
            names[group.id] = name
        }
        return groups.values.map { BookmarkTag(it.id, names.getValue(it.id)) }
    }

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

    private fun String.prefix(limit: Int): String {
        var end = minOf(length, limit)
        if (end in 1 until length && this[end - 1].isHighSurrogate() && this[end].isLowSurrogate()) end--
        return substring(0, end)
    }

    private companion object {
        const val MAX_NAME = 40
        const val HEX = "0123456789abcdef"
        val GENERATED_SUFFIX = Regex("…[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
    }
}
