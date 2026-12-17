package io.github.homura251.webshortcuts.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import io.github.homura251.webshortcuts.icons.CropRect

/** Pure serialization, kept separate from Android I/O for deterministic migration tests. */
object BookmarkCodec {
    const val SCHEMA_VERSION = 7
    const val MAX_BOOKMARKS = 2000
    const val MAX_JSON_BYTES = 4 * 1024 * 1024
    // Leave room for deterministic entries even when the old v6 file was at its 4 MiB limit.
    const val MAX_LIBRARY_BYTES = 6 * 1024 * 1024
    private val iconPath = Regex("icons/(auto|custom)/[a-zA-Z0-9._-]+\\.(webp|png)")
    private val originalPath = Regex("icons/original/[a-zA-Z0-9_-]{1,100}\\.png")
    private val localFile = Regex("[A-Za-z0-9_-]{1,100}\\.(html|mhtml)")
    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")

    fun encode(items: List<BookmarkItem>): String = encode(LibrarySnapshot(items))

    fun encode(library: LibrarySnapshot): String {
        val items = library.bookmarks
        validate(library)
        require(items.size <= MAX_BOOKMARKS) { "收藏数量已达到上限（$MAX_BOOKMARKS）" }
        require(items.map { it.id }.toSet().size == items.size) { "收藏 ID 重复" }
        val records = JSONArray()
        items.forEach { item ->
            validate(item)
            records.put(JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("url", item.url)
                put("sourceType", item.sourceType.name)
                put("browserPackage", item.browserPackage ?: JSONObject.NULL)
                put("localFileName", item.localFileName ?: JSONObject.NULL)
                put("localDisplayName", item.localDisplayName ?: JSONObject.NULL)
                put("selectedIconSource", item.selectedIconSource.name)
                put("autoImagePath", item.autoImagePath ?: JSONObject.NULL)
                put("customImagePath", item.customImagePath ?: JSONObject.NULL)
                put("customOriginalPath", item.customOriginalPath ?: JSONObject.NULL)
                put("customCrop", item.customCrop?.let { crop -> JSONObject().apply {
                    put("left", crop.left.toDouble()); put("top", crop.top.toDouble())
                    put("right", crop.right.toDouble()); put("bottom", crop.bottom.toDouble())
                } } ?: JSONObject.NULL)
                put("sourceUrl", item.sourceUrl ?: JSONObject.NULL)
                put("imageVersion", item.imageVersion)
                put("lastFetchedAt", item.lastFetchedAt ?: JSONObject.NULL)
                put("iconDescription", item.iconDescription ?: JSONObject.NULL)
                put("createdAt", item.createdAt)
                put("updatedAt", item.updatedAt)
                put("tagIds", JSONArray(item.tagIds.sorted()))
            })
        }
        val tags = JSONArray()
        library.tags.forEach { tags.put(JSONObject().put("id", it.id).put("name", it.name)) }
        val folders = JSONArray()
        library.folders.forEach {
            folders.put(JSONObject().put("id", it.id).put("name", it.name).put("parentId", it.parentId ?: JSONObject.NULL))
        }
        val entries = JSONArray()
        library.entries.forEach { entry ->
            entries.put(JSONObject().apply {
                put("entryId", entry.entryId)
                put("bookmarkId", entry.bookmarkId)
                put("folderId", entry.folderId ?: JSONObject.NULL)
                put("sortOrder", entry.sortOrder)
                put("createdAt", entry.createdAt)
            })
        }
        return JSONObject().put("schemaVersion", SCHEMA_VERSION).put("bookmarks", records)
            .put("tags", tags).put("folders", folders).put("entries", entries).toString()
    }

    fun decode(json: String): List<BookmarkItem> = decodeLibrary(json).bookmarks

    fun decodeLibrary(json: String): LibrarySnapshot {
        val trimmed = json.trim()
        require(trimmed.isNotEmpty()) { "收藏数据为空或已损坏" }
        var version = 1
        var tags = emptyList<BookmarkTag>()
        var folders = emptyList<BookmarkFolder>()
        var entries: List<BookmarkEntry>? = null
        val records = if (trimmed.startsWith('[')) JSONArray(trimmed) else {
            val root = JSONObject(trimmed)
            version = root.optInt("schemaVersion", 1)
            require(version in 1..SCHEMA_VERSION) { "收藏来自较新版本，请先更新应用" }
            require(version >= 7 || !root.has("entries")) { "目录快捷方式和收藏版本不一致" }
            if (version >= 4) {
                val catalog = root.getJSONArray("tags")
                require(catalog.length() <= LibraryTags.MAX_TAGS) { "标签数量超过支持的上限" }
                tags = (0 until catalog.length()).map { i -> catalog.getJSONObject(i).let {
                    BookmarkTag(it.getString("id"), it.getString("name"))
                } }
            }
            // Older versions only stored tags. No name or association can establish folder ownership.
            if (version >= 6) {
                val catalog = root.getJSONArray("folders")
                require(catalog.length() <= LibraryFolders.MAX_FOLDERS) { "文件夹数量超过支持的上限" }
                folders = (0 until catalog.length()).map { i -> catalog.getJSONObject(i).let {
                    BookmarkFolder(it.folderString("id"), it.folderString("name"), it.folderReference("parentId"))
                } }
            }
            if (version >= 7) {
                val catalog = root.getJSONArray("entries")
                require(catalog.length() <= LibraryEntries.MAX_ENTRIES) { "快捷方式数量超过支持的上限" }
                entries = (0 until catalog.length()).map { i ->
                    val entry = catalog.getJSONObject(i)
                    require(entry.has("folderId")) { "快捷方式缺少目录" }
                    val order = entry.entryNumber("sortOrder")
                    require(order in 0L until LibraryEntries.MAX_ENTRIES.toLong()) { "快捷方式手动排序无效" }
                    BookmarkEntry(
                        entryId = entry.folderString("entryId"),
                        bookmarkId = entry.folderString("bookmarkId"),
                        folderId = entry.folderReference("folderId"),
                        sortOrder = order.toInt(),
                        createdAt = entry.entryNumber("createdAt"),
                    )
                }
            }
            root.getJSONArray("bookmarks")
        }
        require(records.length() <= MAX_BOOKMARKS) { "收藏数量超过支持的上限" }
        val seen = mutableSetOf<String>()
        val items = (0 until records.length()).map { index ->
            val record = records.getJSONObject(index)
            if (version >= 7) {
                // A missing ID must never silently create a new bookmark, or revive a removed entry.
                validateId(record.folderString("id"))
                require(!record.has("folderId")) { "收藏和快捷方式的目录数据存在冲突" }
            }
            val sourceType = if (version < 5) BookmarkSourceType.WEB else {
                val source = record.nullableString("sourceType") ?: BookmarkSourceType.WEB.name
                BookmarkSourceType.entries.firstOrNull { it.name == source }
                    ?: throw IllegalArgumentException("收藏内容类型无效")
            }
            val url = if (sourceType == BookmarkSourceType.WEB) UrlNormalizer.normalize(record.getString("url"))
                else record.optString("url", "")
            val id = record.nullableString("id") ?: record.nullableString("uuid")
                // Deterministic legacy migration avoids replacing shortcut IDs on every app launch.
                ?: UUID.nameUUIDFromBytes("webshortcuts:$index:$url".toByteArray(Charsets.UTF_8)).toString()
            require(seen.add(id)) { "收藏 ID 重复，已停止读取以保护原始数据" }
            val modeName = record.nullableString("selectedIconSource")
            val mode = if (modeName == null) IconSourceMode.GENERATED
                else IconSourceMode.entries.firstOrNull { it.name == modeName } ?: IconSourceMode.AUTO
            BookmarkItem(
                id = id,
                title = record.nullableString("title") ?: record.nullableString("name")
                    ?: record.nullableString("localDisplayName")?.take(160) ?: URIHostFallback.host(url),
                url = url,
                sourceType = sourceType,
                browserPackage = if (version >= 5) record.nullableString("browserPackage") else null,
                localFileName = if (version >= 5) record.nullableString("localFileName") else null,
                localDisplayName = if (version >= 5) record.nullableString("localDisplayName") else null,
                selectedIconSource = mode,
                autoImagePath = record.nullableString("autoImagePath")?.takeIf(::isSafeIconPath),
                customImagePath = record.nullableString("customImagePath")?.takeIf(::isSafeIconPath),
                customOriginalPath = record.nullableString("customOriginalPath")?.takeIf(::isSafeOriginalPath),
                customCrop = if (!record.has("customCrop") || record.isNull("customCrop")) null
                    else record.getJSONObject("customCrop").let { crop ->
                        CropRect(crop.getDouble("left").toFloat(), crop.getDouble("top").toFloat(),
                            crop.getDouble("right").toFloat(), crop.getDouble("bottom").toFloat())
                    },
                sourceUrl = record.nullableString("sourceUrl")?.let { runCatching { UrlNormalizer.normalize(it) }.getOrNull() },
                imageVersion = record.optInt("imageVersion", 1).coerceAtLeast(1),
                lastFetchedAt = if (record.isNull("lastFetchedAt")) null else record.optLong("lastFetchedAt").takeIf { it > 0 },
                iconDescription = record.nullableString("iconDescription")?.take(256),
                createdAt = record.optLong("createdAt", 0).coerceAtLeast(0),
                updatedAt = record.optLong("updatedAt", record.optLong("createdAt", 0)).coerceAtLeast(0),
                tagIds = if (version < 4) emptySet() else record.getJSONArray("tagIds").let { ids ->
                    require(ids.length() <= LibraryTags.MAX_TAGS) { "收藏标签数量超过上限" }
                    val values = (0 until ids.length()).map(ids::getString)
                    require(values.toSet().size == values.size) { "收藏标签重复" }
                    values.toSet()
                },
                folderId = if (version == 6) record.folderReference("folderId") else null,
            ).also(::validate)
        }
        val snapshot = LibrarySnapshot(items, tags, folders, entries ?: LibraryEntries.migrate(items))
        return LibraryEntries.project(snapshot).also(::validate)
    }

    fun validate(library: LibrarySnapshot) {
        LibraryFolders.validate(library)
        LibraryEntries.validate(library)
        require(library.tags.size <= LibraryTags.MAX_TAGS) { "标签数量超过支持的上限" }
        require(library.tags.map { it.id }.toSet().size == library.tags.size) { "标签 ID 重复" }
        require(library.tags.map { LibraryTags.key(it.name) }.toSet().size == library.tags.size) { "标签名称重复" }
        library.tags.forEach {
            require(it.id.isNotBlank() && it.id.length <= 128 && it.id.none(Char::isISOControl)) { "标签 ID 无效" }
            require(LibraryTags.name(it.name) == it.name) { "标签名称包含首尾空白" }
        }
        val ids = library.tags.map { it.id }.toSet()
        require(library.bookmarks.all { ids.containsAll(it.tagIds) }) { "收藏引用了不存在的标签" }
    }

    fun validateId(id: String) {
        require(id.isNotBlank() && id.length <= 128 && id.none { it.isISOControl() }) { "收藏 ID 无效" }
    }

    fun validate(item: BookmarkItem) {
        validateId(item.id)
        require(item.title.isNotBlank() && item.title.length <= 160 && item.title.none { it.isISOControl() }) {
            "名称应为 1 至 160 个字符，且不能包含换行"
        }
        if (item.isLocal) {
            require(item.url.isEmpty()) { "本地网页不能包含在线网址" }
            require(item.browserPackage == null) { "本地网页使用离线阅读器打开" }
            require(item.localFileName?.let(localFile::matches) == true) { "本地网页文件路径无效" }
            val expectedExtension = if (item.sourceType == BookmarkSourceType.HTML) ".html" else ".mhtml"
            require(item.localFileName?.endsWith(expectedExtension) == true) { "本地网页类型与文件不匹配" }
            require(item.localDisplayName != null && item.localDisplayName.isNotBlank() &&
                item.localDisplayName.length <= 255 && item.localDisplayName.none(Char::isISOControl)) { "本地网页文件名称无效" }
        } else {
            UrlNormalizer.normalize(item.url)
            require(item.localFileName == null && item.localDisplayName == null) { "网站不能引用本地网页文件" }
            require(item.browserPackage == null || (item.browserPackage.length <= 255 && packageName.matches(item.browserPackage))) {
                "浏览器标识无效"
            }
        }
        require(item.imageVersion >= 1) { "图标版本无效" }
        require(item.autoImagePath == null || isSafeIconPath(item.autoImagePath)) { "自动图标路径无效" }
        require(item.customImagePath == null || isSafeIconPath(item.customImagePath)) { "自定义图标路径无效" }
        require(item.customOriginalPath == null || isSafeOriginalPath(item.customOriginalPath)) { "自定义原图路径无效" }
    }

    private fun isSafeIconPath(value: String) = ".." !in value && iconPath.matches(value)
    private fun isSafeOriginalPath(value: String) = originalPath.matches(value)
    private fun JSONObject.nullableString(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

    // Android's getString coerces numbers and objects. A malformed reference must never
    // silently turn into an unfiled bookmark, a root folder or another folder's ID.
    private fun JSONObject.folderString(name: String): String =
        opt(name) as? String ?: throw IllegalArgumentException("文件夹数据格式无效")

    private fun JSONObject.folderReference(name: String): String? =
        if (!has(name) || isNull(name)) null else folderString(name)

    private fun JSONObject.entryNumber(name: String): Long = when (val value = opt(name)) {
        is Long -> value
        is Int -> value.toLong()
        else -> throw IllegalArgumentException("快捷方式数据格式无效")
    }

    private object URIHostFallback {
        fun host(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: "网站"
    }
}
