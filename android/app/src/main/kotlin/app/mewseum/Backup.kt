package app.mewseum

import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.zip.CheckedInputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val ARCHIVE_BYTES = 512L * 1024 * 1024
private const val MANIFEST_BYTES = 4L * 1024 * 1024
private const val MEDIA_LIMIT = 10000
private const val GROUP_LIMIT = 1000
private val safeId = Regex("[A-Za-z0-9_-]{1,100}")
private val safePath = Regex("originals/[A-Za-z0-9_-]{1,100}\\.(jpg|jpeg|png|gif|webp|mp4|mov|webm)")
private val safeHash = Regex("[0-9a-f]{64}")
private fun pathFor(memory: Memory) = "originals/${memory.id}.${originalExtension(memory.mimeType)}"
private fun validDate(text: String): Boolean = runCatching { Instant.parse(text) }.isSuccess
internal fun validSource(url: String): Boolean = runCatching {
    val uri = java.net.URI(url)
    uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null
}.getOrDefault(false)

private data class Prepared(val memory: Memory, val bytes: File)

private class CappedOutput(out: OutputStream) : FilterOutputStream(out) {
    private var written = 0L
    override fun write(byte: Int) {
        reserve(1)
        out.write(byte)
    }
    override fun write(buffer: ByteArray, offset: Int, count: Int) {
        reserve(count)
        out.write(buffer, offset, count)
    }
    private fun reserve(count: Int) {
        written += count
        require(written <= ARCHIVE_BYTES) { "This backup exceeds 512 MiB. Export a smaller selection." }
    }
}

private fun validateMemory(photo: Memory) {
    require(photo.id.matches(safeId) && photo.hash.matches(safeHash) && photo.fileName.length <= 255)
    require(validDate(photo.importedAt) && validDate(photo.updatedAt) && (photo.capturedAt?.let(::validDate) != false))
    require(photo.caption.length <= 4000 && (photo.ocrText?.length ?: 0) <= 15_000)
    require(photo.sourceUrl?.let { it.length <= 2000 && validSource(it) } != false)
    require(photo.mediaType in setOf("image", "video") && photo.mimeType.length <= 100)
    require(photo.width > 0 && photo.height > 0 && photo.byteSize > 0L)
    require(photo.duration?.let { it.isFinite() && it > 0 } != false)
    require(photo.catIds.size <= GROUP_LIMIT && photo.catIds.all { it.matches(safeId) })
    require(listOf(photo.tags, photo.suggestedTags, photo.rejectedTags).all { tags ->
        tags.size <= 50 && tags.all { it.length <= 200 }
    })
    photo.analysis?.let {
        require(it.model.length <= 200 && (it.version?.length ?: 0) <= 100 &&
            (it.description?.length ?: 0) <= 4000 && it.tags.size <= 50 &&
            it.tags.all { tag -> tag.length <= 200 } && validDate(it.analysedAt))
    }
}

private fun validateCat(cat: Cat) {
    require(cat.id.matches(safeId) && cat.name.isNotBlank() && cat.name.length <= 100 &&
        (cat.nickname?.length ?: 0) <= 100 && cat.aliases.size <= 15 && cat.aliases.all { it.length <= 100 } &&
        cat.note.length <= 2000 && cat.coverPhotoId?.matches(safeId) != false &&
        validDate(cat.createdAt) && validDate(cat.updatedAt))
}

private fun validateAlbum(album: Album) {
    require(album.id.matches(safeId) && album.name.isNotBlank() && album.name.length <= 100 &&
        album.description.length <= 2000 && (album.color?.length ?: 0) <= 30 &&
        validDate(album.createdAt) && validDate(album.updatedAt))
    require(listOf(album.photoIds, album.excludedPhotoIds).all { ids ->
        ids.size <= MEDIA_LIMIT && ids.all { it.matches(safeId) }
    })
    album.rule?.let { rule ->
        require(rule.catIds.size <= GROUP_LIMIT && rule.catIds.all { it.matches(safeId) } &&
            rule.tags.size <= 50 && rule.tags.all { it.length <= 200 })
    }
}

class Backups(private val store: LibraryStore) {
    suspend fun export(uri: Uri, selection: Set<String>?) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        store.writes.withLock {
            store.prepareStorage()
            val photos = store.dao.photos().filter { selection == null || it.id in selection }
            require(selection == null || selection.isNotEmpty() && photos.size == selection.size) {
                "Choose available memories to export first."
            }
            val photoIds = photos.map(Memory::id).toSet()
            val albums = store.dao.albums().mapNotNull { album ->
                if (selection != null && photos.none { matchesAlbum(album, it) }) return@mapNotNull null
                album.copy(photoIds = album.photoIds.filter { it in photoIds },
                    excludedPhotoIds = album.excludedPhotoIds.filter { it in photoIds })
            }
            val allCats = store.dao.cats()
            val relevantCats = photos.flatMap(Memory::catIds).toSet() + albums.flatMap { it.rule?.catIds.orEmpty() } +
                allCats.filter { it.coverPhotoId in photoIds }.map(Cat::id)
            val cats = allCats.filter { selection == null || it.id in relevantCats }
                .map { it.copy(coverPhotoId = it.coverPhotoId?.takeIf(photoIds::contains)) }
            val manifest = buildJsonObject {
                put("format", "mewseum-archive")
                put("version", 1)
                put("exportedAt", stamp())
                put("photos", JsonArray(photos.map { memory ->
                    buildJsonObject {
                        archiveJson.encodeToJsonElement(memory).jsonObject.forEach { (key, value) -> put(key, value) }
                        put("originalPath", pathFor(memory))
                        put("storageStatus", "local")
                        put("analysisStatus", if (memory.analysis == null) "idle" else "complete")
                    }
                }))
                put("cats", archiveJson.encodeToJsonElement(cats))
                put("collections", archiveJson.encodeToJsonElement(albums))
            }.toString().toByteArray()
            require(photos.size <= MEDIA_LIMIT && cats.size <= GROUP_LIMIT && albums.size <= GROUP_LIMIT &&
                manifest.size <= MANIFEST_BYTES && photos.sumOf(Memory::byteSize) + manifest.size <= ARCHIVE_BYTES) {
                "This library exceeds the ZIP v1 limit. Export a smaller selection."
            }
            val staging = File.createTempFile("export-", ".zip", store.stage)
            try {
                ZipOutputStream(CappedOutput(staging.outputStream().buffered())).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write(manifest)
                    zip.closeEntry()
                    for (memory in photos) {
                        zip.putNextEntry(ZipEntry(pathFor(memory)))
                        val digest = MessageDigest.getInstance("SHA-256")
                        val actual = store.fileFor(memory).inputStream().buffered().use {
                            it.copyBounded(zip, memory.byteSize, digest)
                        }
                        require(actual == memory.byteSize && digest.digest().hexString() == memory.hash) {
                            "An original could not be verified. The backup was not written."
                        }
                        zip.closeEntry()
                    }
                }
                checkNotNull(store.context.contentResolver.openOutputStream(uri, "wt")) {
                    "Android couldn’t open the backup destination."
                }.buffered().use { destination ->
                    staging.inputStream().buffered().use { it.copyBounded(destination, ARCHIVE_BYTES) }
                }
            } finally {
                staging.delete()
            }
        }
    }

    suspend fun restore(uri: Uri, progress: (Int, Int) -> Unit): Report = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        store.writes.withLock {
            store.prepareStorage()
            val staging = kotlin.io.path.createTempDirectory(store.stage.toPath(), "restore-").toFile()
            try {
                val input = File(staging, "archive.zip")
                checkNotNull(store.context.contentResolver.openInputStream(uri)) {
                    "Android couldn’t open this backup."
                }.buffered().use { source ->
                    input.outputStream().buffered().use { source.copyBounded(it, ARCHIVE_BYTES) }
                }
                ZipFile(input).use { zip ->
                    val entries = zip.inventory()
                    val manifestEntry = requireNotNull(entries["manifest.json"]) { "The backup has no manifest." }
                    val manifestBytes = ByteArrayOutputStream()
                    zip.checkedCopy(manifestEntry, manifestBytes, MANIFEST_BYTES)
                    val manifest = archiveJson.parseToJsonElement(manifestBytes.toString(Charsets.UTF_8.name())).jsonObject
                    require(manifest["format"]?.jsonPrimitive?.content == "mewseum-archive" &&
                        manifest["version"]?.jsonPrimitive?.intOrNull == 1) { "This backup format is unsupported." }
                    val photos = requireNotNull(manifest["photos"]).jsonArray
                    val catsJson = requireNotNull(manifest["cats"]).jsonArray
                    val albumsJson = requireNotNull(manifest["collections"]).jsonArray
                    require(photos.size <= MEDIA_LIMIT && catsJson.size <= GROUP_LIMIT && albumsJson.size <= GROUP_LIMIT)
                    val cats = catsJson.map { archiveJson.decodeFromJsonElement<Cat>(it).also(::validateCat) }
                    val albums = albumsJson.map { archiveJson.decodeFromJsonElement<Album>(it).also(::validateAlbum) }
                    require(cats.map(Cat::id).toSet().size == cats.size && albums.map(Album::id).toSet().size == albums.size)
                    val seenIds = mutableSetOf<String>()
                    val usedPaths = mutableSetOf("manifest.json")
                    val prepared = photos.mapIndexed { index, element ->
                        val photo = archiveJson.decodeFromJsonElement<Memory>(element)
                        validateMemory(photo)
                        require(seenIds.add(photo.id)) { "The backup repeats a media ID." }
                        val path = requireNotNull(element.jsonObject["originalPath"]).jsonPrimitive.content
                        require(path.matches(safePath) && path.substringAfter('/').substringBeforeLast('.') == photo.id &&
                            usedPaths.add(path)) { "The backup contains an invalid original path." }
                        val entry = requireNotNull(entries[path]) { "The backup is missing ${photo.fileName}." }
                        val original = File(staging, "media-$index")
                        val digest = MessageDigest.getInstance("SHA-256")
                        val bytes = original.outputStream().buffered().use {
                            zip.checkedCopy(entry, it, if (photo.isVideo) VIDEO_BYTES else PHOTO_BYTES, digest)
                        }
                        require(bytes == photo.byteSize && digest.digest().hexString() == photo.hash) {
                            "${photo.fileName} failed its integrity check."
                        }
                        val info = inspectMedia(original)
                        require(info.mime == photo.mimeType && info.mime.startsWith("${photo.mediaType}/")) {
                            "Unsupported or mismatched original: ${photo.fileName}."
                        }
                        progress(index + 1, photos.size)
                        Prepared(photo.copy(width = info.width, height = info.height,
                            duration = info.duration ?: photo.duration), original)
                    }
                    require(entries.keys == usedPaths) { "The backup contains unreferenced entries." }
                    commit(prepared, cats, albums)
                }
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    private suspend fun commit(prepared: List<Prepared>, cats: List<Cat>, albums: List<Album>): Report {
        val published = mutableListOf<Memory>()
        try {
            return store.db.withTransaction {
                val dao = store.dao
                val existingCats = dao.cats().associateBy(Cat::id)
                val existingAlbums = dao.albums().associateBy(Album::id)
                val reservedCatIds = (existingCats.keys + cats.map(Cat::id)).toMutableSet()
                val reservedAlbumIds = (existingAlbums.keys + albums.map(Album::id)).toMutableSet()
                val reservedPhotoIds = (dao.ownedPhotos().map(Memory::id) + prepared.map { it.memory.id }).toMutableSet()
                val catIds = cats.associate { cat ->
                    val existing = existingCats[cat.id]
                    cat.id to if (existing != null && existing.createdAt != cat.createdAt) freshId(reservedCatIds) else cat.id
                }
                val mediaIds = mutableMapOf<String, String>()
                var duplicates = 0
                for ((memory, source) in prepared) {
                    val duplicate = dao.byHash(memory.hash)
                    if (duplicate != null) {
                        dao.removeTrash(duplicate.id)
                        mediaIds[memory.id] = duplicate.id
                        duplicates++
                    } else {
                        val nextId = if (dao.photo(memory.id) != null) freshId(reservedPhotoIds) else memory.id
                        val next = memory.copy(id = nextId, catIds = memory.catIds.mapNotNull(catIds::get).distinct())
                        val target = store.fileFor(next)
                        check(!target.exists() && source.renameTo(target)) { "Couldn’t publish a restored original." }
                        published.add(next)
                        dao.insertPhoto(next)
                        mediaIds[memory.id] = nextId
                    }
                }
                for (cat in cats) {
                    val id = catIds.getValue(cat.id)
                    if (id !in existingCats) dao.putCat(cat.copy(id = id, coverPhotoId = mediaIds[cat.coverPhotoId]))
                }
                for (album in albums) {
                    val existing = existingAlbums[album.id]
                    if (existing?.createdAt == album.createdAt) continue
                    val id = if (existing != null) freshId(reservedAlbumIds) else album.id
                    val excluded = album.excludedPhotoIds.mapNotNull(mediaIds::get).distinct()
                    val rule = album.rule?.let { original ->
                        val mapped = original.catIds.mapNotNull(catIds::get).distinct()
                        if (mapped.size == original.catIds.distinct().size) original.copy(catIds = mapped) else null
                    }
                    dao.putAlbum(album.copy(id = id, photoIds = album.photoIds.mapNotNull(mediaIds::get).distinct() - excluded.toSet(),
                        excludedPhotoIds = excluded, rule = rule))
                }
                Report(prepared.size - duplicates, duplicates)
            }
        } finally {
            withContext(NonCancellable) {
                for (memory in published) {
                    if (store.dao.photo(memory.id) == null) store.fileFor(memory).delete()
                }
            }
        }
    }

    private fun freshId(reserved: MutableSet<String>): String {
        while (true) {
            val candidate = UUID.randomUUID().toString()
            if (reserved.add(candidate)) return candidate
        }
    }
}

private fun ZipFile.inventory(): Map<String, ZipEntry> {
    val records = linkedMapOf<String, ZipEntry>()
    var expanded = 0L
    val entries = entries()
    while (entries.hasMoreElements()) {
        val entry = entries.nextElement()
        val name = entry.name
        require(!entry.isDirectory && (name == "manifest.json" || name.matches(safePath)) &&
            records.put(name, entry) == null && records.size <= MEDIA_LIMIT + 1) {
            "The backup contains invalid or repeated entries."
        }
        val cap = when {
            name == "manifest.json" -> MANIFEST_BYTES
            name.substringAfterLast('.') in setOf("mov","mp4","webm") -> VIDEO_BYTES
            else -> PHOTO_BYTES
        }
        require(entry.size in 1..cap)
        expanded += entry.size
        require(expanded <= ARCHIVE_BYTES) { "The expanded backup exceeds 512 MiB." }
    }
    return records
}

private suspend fun ZipFile.checkedCopy(entry: ZipEntry, out: OutputStream, limit: Long, digest: MessageDigest? = null): Long {
    val crc = CRC32()
    val bytes = CheckedInputStream(getInputStream(entry).buffered(), crc).use {
        it.copyBounded(out, minOf(limit, entry.size), digest)
    }
    require(bytes == entry.size && crc.value == entry.crc) { "A backup entry failed its integrity check." }
    return bytes
}
