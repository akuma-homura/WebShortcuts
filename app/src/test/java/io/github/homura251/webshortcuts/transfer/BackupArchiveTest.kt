package io.github.homura251.webshortcuts.transfer

import io.github.homura251.webshortcuts.data.BookmarkCodec
import io.github.homura251.webshortcuts.data.BookmarkFolder
import io.github.homura251.webshortcuts.data.BookmarkItem
import io.github.homura251.webshortcuts.data.FolderEntry
import io.github.homura251.webshortcuts.data.BookmarkTag
import io.github.homura251.webshortcuts.ui.theme.AppearancePreferences
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupArchiveTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun archiveEnvelopePreservesMetadataAndRawReferencedAssets() {
        val path = "icons/auto/source.png"
        val item = BookmarkItem(title = "Site", url = "https://example.com/", autoImagePath = path, lastFetchedAt = 1234,
            sourceUrl = "https://example.com/icon.png")
        val asset = temporary.newFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val archive = temporary.newFile()
        BackupArchive.write(archive, listOf(item), AppearancePreferences(), mapOf(path to asset), "1.2.0", 0)
        val (parsed, assets) = BackupArchive.read(archive, temporary.newFolder())
        assertEquals(listOf(item), parsed.items)
        assertEquals(AppearancePreferences(), parsed.appearance)
        assertArrayEquals(asset.readBytes(), assets.getValue(path).readBytes())
        assertNotNull(parsed.exportedAt)
    }

    @Test fun zipRetainsIndependentFoldersEmptySubfoldersAndMultipleTags() {
        val folders = listOf(BookmarkFolder("work", "Work"), BookmarkFolder("docs", "Docs", "work"),
            BookmarkFolder("empty", "Empty", "docs"))
        val tags = listOf(BookmarkTag("work", "Work"), BookmarkTag("both", "Docs"))
        val item = BookmarkItem(title = "Docs", url = "https://example.com/", tagIds = setOf("work", "both"))
        val archive = temporary.newFile()
        val entries = listOf(FolderEntry("a", item.id, "docs", 1), FolderEntry("b", item.id, "docs", 0),
            FolderEntry("c", item.id, "work", 0))
        BackupArchive.write(archive, listOf(item), AppearancePreferences(), emptyMap(), "1.6.0", 0, tags, folders, entries)
        val parsed = BackupArchive.read(archive, temporary.newFolder()).first
        assertEquals(listOf(item), parsed.items)
        assertEquals(tags, parsed.tags)
        assertEquals(folders, parsed.folders)
        assertEquals(entries, parsed.entries)
    }

    @Test fun schemaSixBackupsUseTheSameStableMigrationAsTheLocalLibrary() {
        val old = """{"schemaVersion":6,"bookmarks":[
            {"id":"one","title":"URL","url":"https://example.com/","folderId":"docs","tagIds":["a"],"createdAt":123,"updatedAt":125},
            {"id":"root","title":"Root","url":"https://root.test/","tagIds":[],"folderId":null,"createdAt":130,"updatedAt":130},
            {"id":"two","title":"Second","url":"https://example.com/2","folderId":"docs","tagIds":[],"createdAt":140,"updatedAt":141}],
            "folders":[{"id":"docs","name":"Docs"}],"tags":[{"id":"a","name":"Favorite"}]}"""
        val archive = zip(base().apply {
            this["manifest.json"] = manifest(2)
            this["bookmarks.json"] = old.toByteArray()
        })
        val parsed = BackupArchive.read(archive, temporary.newFolder()).first
        val local = BookmarkCodec.decodeLibrary(old)
        assertEquals(local.bookmarks, parsed.items)
        assertEquals(local.tags, parsed.tags)
        assertEquals(local.folders, parsed.folders)
        assertEquals(local.entries, parsed.entries)
        assertEquals(listOf("one", "two"), parsed.entries.map { it.bookmarkId })
        assertEquals(listOf(0, 1), parsed.entries.map { it.position })
    }

    @Test fun oldZipLabelsNeverBecomeFolders() {
        val old = """{"schemaVersion":5,"bookmarks":[{"id":"one","title":"URL","url":"https://example.com/",
            "tagIds":["docs"]}],"tags":[{"id":"docs","name":"Work / Docs"}]}"""
        val archive = zip(base().apply {
            this["manifest.json"] = manifest(2)
            this["bookmarks.json"] = old.toByteArray()
        })
        val parsed = BackupArchive.read(archive, temporary.newFolder()).first
        assertTrue(parsed.folders.isEmpty())
        assertTrue(parsed.entries.isEmpty())
        assertEquals(setOf("docs"), parsed.items.single().tagIds)
        assertEquals("Work / Docs", parsed.tags.single().name)
    }

    @Test fun unknownVersionsMissingReferencesAndExtraFilesFailClosed() {
        assertRejected(base().apply { this["manifest.json"] = manifest(99) })
        val item = BookmarkItem(title = "Site", url = "https://example.com/", customImagePath = "icons/custom/missing.png")
        assertRejected(base().apply { this["bookmarks.json"] = BookmarkCodec.encode(listOf(item)).toByteArray() })
        assertRejected(base().apply { this["icons/auto/extra.png"] = byteArrayOf(1) })
        assertRejected(base().apply { remove("bookmarks.json") })
    }

    @Test fun invalidImagePathsCannotBeSilentlyDroppedByTheLegacyCodec() {
        val json = JSONObject(BookmarkCodec.encode(listOf(BookmarkItem(title = "Site", url = "https://example.com/"))))
        json.getJSONArray("bookmarks").getJSONObject(0).put("autoImagePath", "../../outside.png")
        assertRejected(base().apply { this["bookmarks.json"] = json.toString().toByteArray() })
        assertRejected(base().apply { this["../escape.txt"] = byteArrayOf(1) })
        assertRejected(base().apply { this["/absolute.txt"] = byteArrayOf(1) })
        assertRejected(base().apply { this["icons/auto/../escape.png"] = byteArrayOf(1) })
    }

    @Test fun invalidAppearanceIsReportedWithoutDiscardingValidBookmarks() {
        val archive = zip(base().apply { this["appearance.json"] = "{\"themeMode\":\"FUTURE\"}".toByteArray() })
        val parsed = BackupArchive.read(archive, temporary.newFolder()).first
        assertNull(parsed.appearance)
        assertEquals(1, parsed.warnings.size)
    }

    @Test fun actualCrcIsVerifiedInsteadOfTrustingZipMetadata() {
        val archive = zip(base(), stored = true)
        val bytes = archive.readBytes()
        val needle = "WebShortcutsBackup".toByteArray()
        val offset = (0..bytes.size - needle.size).first { start -> needle.indices.all { bytes[start + it] == needle[it] } }
        bytes[offset] = 'X'.code.toByte()
        archive.writeBytes(bytes)
        assertThrows(IllegalArgumentException::class.java) { BackupArchive.read(archive, temporary.newFolder()) }
    }

    @Test fun duplicateCentralDirectoryNamesAreRejected() {
        val data = base().apply { this["manifesx.json"] = this.getValue("manifest.json") }
        val archive = zip(data, stored = true)
        val bytes = archive.readBytes()
        val from = "manifesx.json".toByteArray()
        val to = "manifest.json".toByteArray()
        for (start in 0..bytes.size - from.size) if (from.indices.all { bytes[start + it] == from[it] }) to.copyInto(bytes, start)
        archive.writeBytes(bytes)
        assertThrows(IllegalArgumentException::class.java) { BackupArchive.read(archive, temporary.newFolder()) }
    }

    @Test fun archiveAndEntryLimitsApplyBeforeExtraction() {
        val large = temporary.newFile()
        RandomAccessFile(large, "rw").use { it.setLength(BackupArchive.MAX_ARCHIVE_BYTES + 1) }
        assertThrows(IllegalArgumentException::class.java) { BackupArchive.read(large, temporary.newFolder()) }
        val many = zip((0..BackupArchive.MAX_ENTRIES).associate { "icons/auto/$it.png" to byteArrayOf() })
        assertThrows(IllegalArgumentException::class.java) { BackupArchive.read(many, temporary.newFolder()) }
    }

    @Test fun highlyCompressedImagesAreBoundedByActualExpandedBytes() {
        val archive = zip(base().apply { this["icons/auto/large.png"] = ByteArray(5 * 1024 * 1024 + 1) })
        assertTrue(archive.length() < 20_000)
        val failure = assertThrows(java.io.IOException::class.java) { BackupArchive.read(archive, temporary.newFolder()) }
        assertTrue(failure.message!!.contains("limit"))
    }

    private fun base() = linkedMapOf("manifest.json" to manifest(), "bookmarks.json" to BookmarkCodec.encode(emptyList()).toByteArray())
    private fun manifest(version: Int = 1) = JSONObject().put("format", "WebShortcutsBackup").put("formatVersion", version).toString().toByteArray()
    private fun assertRejected(entries: Map<String, ByteArray>) {
        assertThrows(Exception::class.java) { BackupArchive.read(zip(entries), temporary.newFolder()) }
    }

    private fun zip(entries: Map<String, ByteArray>, stored: Boolean = false): File = temporary.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out -> entries.forEach { (name, bytes) ->
            val entry = ZipEntry(name)
            if (stored) { entry.method = ZipEntry.STORED; entry.size = bytes.size.toLong(); entry.crc = CRC32().apply { update(bytes) }.value }
            out.putNextEntry(entry); out.write(bytes); out.closeEntry()
        } }
    }
}
