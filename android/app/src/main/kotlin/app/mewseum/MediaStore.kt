package app.mewseum

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.exifinterface.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

const val PHOTO_BYTES = 20L * 1024 * 1024
const val VIDEO_BYTES = 100L * 1024 * 1024
const val IMPORT_LIMIT = 100
private const val PIXEL_LIMIT = 50_000_000L
private val hex = "0123456789abcdef"

fun ByteArray.hexString(): String = buildString(size * 2) {
    for (byte in this@hexString) {
        val value = byte.toInt() and 255
        append(hex[value shr 4])
        append(hex[value and 15])
    }
}

suspend fun InputStream.copyBounded(
    destination: OutputStream, limit: Long, digest: MessageDigest? = null,
): Long {
    val buffer = ByteArray(64 * 1024)
    var written = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) break
        check(count > 0) { "The source stopped returning bytes." }
        written += count
        require(written <= limit) { "The file exceeds the storage limit for this import." }
        digest?.update(buffer, 0, count)
        destination.write(buffer, 0, count)
    }
    return written
}

private fun ByteArray.startsWith(vararg expected: Int): Boolean =
    size >= expected.size && expected.indices.all { (this[it].toInt() and 255) == expected[it] }

private fun ByteArray.ascii(from: Int, end: Int): String =
    if (size >= end) String(this, from, end - from, Charsets.US_ASCII) else ""

fun mediaMime(file: File): String {
    val head = file.inputStream().buffered().use { input ->
        val buffer = ByteArray(minOf(file.length(), 4096).toInt())
        java.io.DataInputStream(input).readFully(buffer)
        buffer
    }
    return when {
        head.startsWith(0xff, 0xd8, 0xff) -> "image/jpeg"
        head.startsWith(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) -> "image/png"
        head.ascii(0, 6) in setOf("GIF87a", "GIF89a") -> "image/gif"
        head.ascii(0, 4) == "RIFF" && head.ascii(8, 12) == "WEBP" -> "image/webp"
        head.ascii(4, 8) == "ftyp" -> {
            val brands = (8 until minOf(head.size - 3, 64) step 4).map { head.ascii(it, it + 4) }
            when {
                brands.any { it in setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis") } ->
                    throw IllegalArgumentException("Save HEIC or AVIF images as JPEG first.")
                "qt  " in brands -> "video/quicktime"
                brands.any { it in setOf("isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "M4V ", "dash") } ->
                    "video/mp4"
                else -> throw IllegalArgumentException("This ISO media format is unsupported.")
            }
        }
        head.startsWith(0x1a, 0x45, 0xdf, 0xa3) && head.ascii(0, head.size).contains("webm") -> "video/webm"
        head.ascii(4, 8) in setOf("moov","mdat","wide") -> "video/quicktime"
        else -> throw IllegalArgumentException("Choose a JPEG, PNG, GIF, WebP, MP4, WebM or MOV file.")
    }
}

fun originalExtension(mime: String): String = when (mime) {
    "image/jpeg" -> "jpg"
    "image/png" -> "png"
    "image/gif" -> "gif"
    "image/webp" -> "webp"
    "video/mp4" -> "mp4"
    "video/quicktime" -> "mov"
    "video/webm" -> "webm"
    else -> error("Unsupported original type.")
}

data class MediaInfo(val mime: String, val width: Int, val height: Int, val duration: Double?, val date: String?)

private fun validDimensions(width: Int, height: Int) {
    require(width > 0 && height > 0 && width.toLong() * height <= PIXEL_LIMIT) {
        "This file has unsupported dimensions."
    }
}

private fun imageBitmap(file: File, bound: Int, dimensions: ((Int, Int) -> Unit)? = null): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        val width = info.size.width
        val height = info.size.height
        validDimensions(width, height)
        dimensions?.invoke(width, height)
        val scale = (bound.toFloat() / max(width, height)).coerceAtMost(1f)
        decoder.setTargetSize(max(1, (width * scale).toInt()), max(1, (height * scale).toInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

private fun exifDate(file: File): String? = runCatching {
    val exif = ExifInterface(file.path)
    val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: return@runCatching null
    // The PWA uses a UTC-shaped timestamp even when the source omits its offset.
    LocalDateTime.parse(raw, DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)).toString()
        .let { if (it.length == 16) "$it:00Z" else "${it}Z" }
}.getOrNull()

internal fun inspectMedia(file: File): MediaInfo {
    val mime = mediaMime(file)
    val video = mime.startsWith("video/")
    require(file.length() in 1..(if (video) VIDEO_BYTES else PHOTO_BYTES)) {
        if (video) "Choose a video of 100 MiB or less." else "Choose a photo of 20 MiB or less."
    }
    if (!video) {
        var width = 0
        var height = 0
        imageBitmap(file, 128) { w, h -> width = w; height = h }.recycle()
        return MediaInfo(mime, width, height, null, exifDate(file))
    }
    val metadata = MediaMetadataRetriever()
    try {
        metadata.setDataSource(file.path)
        val width = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        validDimensions(width, height)
        val duration = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        require(duration == null || duration > 0) { "This video has no playable duration." }
        val poster = metadata.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)
        requireNotNull(poster) { "Android could not decode this video." }.recycle()
        val rotated = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) in setOf("90", "270")
        return MediaInfo(mime, if (rotated) height else width, if (rotated) width else height,
            duration?.div(1000.0), null)
    } finally {
        metadata.release()
    }
}

data class Report(val imported: Int, val duplicates: Int, val errors: List<String> = emptyList()) {
    fun summary(): String = buildList {
        add("$imported added")
        if (duplicates > 0) add("$duplicates already in your library")
        if (errors.isNotEmpty()) add("${errors.size} couldn’t be added")
    }.joinToString(" · ")
}

class LibraryStore private constructor(val context: Context) {
    val db = openLibrary(context)
    val dao = db.library()
    val originals = File(context.filesDir, "originals")
    val stage = File(context.filesDir, "staging")
    val writes = Mutex()
    val snapshots = dao.observeLibrary()
    private var reconciled = false
    private val decoder = Dispatchers.IO.limitedParallelism(2)
    private val thumbnails = object : LruCache<String, Bitmap>(18 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    companion object {
        @Volatile private var instance: LibraryStore? = null
        fun get(context: Context): LibraryStore = instance ?: synchronized(this) {
            instance ?: LibraryStore(context.applicationContext).also { instance = it }
        }
    }

    fun fileFor(memory: Memory): File = File(originals, "${memory.id}.${originalExtension(memory.mimeType)}")

    internal suspend fun prepareStorage() {
        if (reconciled) return
        check(originals.isDirectory || originals.mkdirs()) { "Couldn’t open original storage." }
        check(stage.isDirectory || stage.mkdirs()) { "Couldn’t open temporary storage." }
        stage.listFiles()?.forEach { it.deleteRecursively() }
        val expected = dao.photos().map { fileFor(it).name }.toHashSet()
        originals.listFiles()?.forEach { if (it.name !in expected) it.delete() }
        reconciled = true
    }

    suspend fun import(uris: List<Uri>, progress: (Int, Int) -> Unit): Report =
        withContext(Dispatchers.IO) {
            require(uris.size <= IMPORT_LIMIT) { "Choose up to $IMPORT_LIMIT items per import." }
            writes.withLock {
                prepareStorage()
                var imported = 0
                var duplicates = 0
                val errors = mutableListOf<String>()
                for ((index, uri) in uris.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    var name = "Memory ${index + 1}"
                    try {
                        require(uri.scheme == "content") { "This share does not provide a readable content URI." }
                        queryName(uri)?.let { name = it }
                        val temporary = File.createTempFile("media-", ".part", stage)
                        try {
                            val hash = MessageDigest.getInstance("SHA-256")
                            val size = checkNotNull(context.contentResolver.openInputStream(uri)) {
                                "Android could not open this file."
                            }.buffered().use { source ->
                                temporary.outputStream().use { source.copyBounded(it, VIDEO_BYTES, hash) }
                            }
                            val fingerprint = hash.digest().hexString()
                            if (dao.byHash(fingerprint) != null) {
                                duplicates++
                            } else {
                                val info = inspectMedia(temporary)
                                val record = Memory(fileName = name, mimeType = info.mime,
                                    mediaType = if (info.mime.startsWith("video/")) "video" else "image",
                                    duration = info.duration, byteSize = size, width = info.width,
                                    height = info.height, hash = fingerprint, capturedAt = info.date)
                                val target = fileFor(record)
                                check(temporary.renameTo(target)) { "Couldn’t save the original." }
                                try {
                                    dao.insertPhoto(record)
                                    imported++
                                } finally {
                                    withContext(NonCancellable) {
                                        if (dao.photo(record.id) == null) target.delete()
                                    }
                                }
                            }
                        } finally {
                            temporary.delete()
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        errors += "$name — ${error.message ?: "Couldn’t read this file."}"
                    }
                    progress(index + 1, uris.size)
                }
                Report(imported, duplicates, errors)
            }
        }

    private fun queryName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.filterNot(Char::isISOControl)?.take(255) else null
        }
    }.getOrNull()?.ifBlank { null }

    suspend fun thumbnail(memory: Memory, detail: Boolean): Bitmap? = withContext(decoder) {
        val bound = if (detail) 1440 else 448
        val key = "${memory.hash}:1:$bound"
        if (!detail) thumbnails[key]?.let { return@withContext it }
        val bitmap = try {
            decodedPreview(memory, bound)
        } catch (_: Exception) {
            null
        }
        if (bitmap != null && !detail) thumbnails.put(key, bitmap)
        bitmap
    }

    internal fun decodedPreview(memory: Memory, bound: Int): Bitmap? {
        val file = fileFor(memory)
        if (!memory.isVideo) return imageBitmap(file, bound)
        val scale = (bound.toFloat() / max(memory.width, memory.height)).coerceAtMost(1f)
        val metadata = MediaMetadataRetriever()
        return try {
            metadata.setDataSource(file.path)
            metadata.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                max(1, (memory.width * scale).toInt()), max(1, (memory.height * scale).toInt()))
        } finally {
            metadata.release()
        }
    }

    suspend fun edit(id: String, change: (Memory) -> Memory) = writes.withLock {
        val original = dao.photo(id) ?: return@withLock
        dao.updatePhoto(change(original).copy(updatedAt = stamp()))
    }

    suspend fun delete(memory: Memory) = withContext(Dispatchers.IO) {
        writes.withLock {
            db.withTransaction {
                for (cat in dao.cats().filter { it.coverPhotoId == memory.id }) {
                    dao.putCat(cat.copy(coverPhotoId = null, updatedAt = stamp()))
                }
                for (album in dao.albums()) {
                    if (memory.id in album.photoIds || memory.id in album.excludedPhotoIds) {
                        dao.putAlbum(album.copy(photoIds = album.photoIds - memory.id,
                            excludedPhotoIds = album.excludedPhotoIds - memory.id, updatedAt = stamp()))
                    }
                }
                dao.deletePhoto(memory.id)
            }
            fileFor(memory).delete()
            Unit
        }
    }

    suspend fun saveCat(cat: Cat) = writes.withLock { dao.putCat(cat.copy(updatedAt = stamp())) }
    suspend fun saveAlbum(album: Album) = writes.withLock { dao.putAlbum(album.copy(updatedAt = stamp())) }
    suspend fun deleteAlbum(id: String) = writes.withLock { dao.deleteAlbum(id) }

    suspend fun deleteCat(id: String) = writes.withLock {
        db.withTransaction {
            val photos = dao.photos()
            for (album in dao.albums().filter { it.rule?.catIds?.contains(id) == true }) {
                dao.putAlbum(album.copy(rule = null, photoIds = photos.filter { matchesAlbum(album, it) }.map(Memory::id),
                    excludedPhotoIds = emptyList(), updatedAt = stamp()))
            }
            for (photo in photos.filter { id in it.catIds }) {
                dao.updatePhoto(photo.copy(catIds = photo.catIds - id, updatedAt = stamp()))
            }
            dao.deleteCat(id)
        }
    }

    suspend fun setMembership(albumId: String, ids: Set<String>, add: Boolean) = writes.withLock {
        val album = dao.albums().find { it.id == albumId } ?: return@withLock
        dao.putAlbum(album.copy(
            photoIds = if (add) (album.photoIds + ids).distinct() else album.photoIds - ids,
            excludedPhotoIds = if (add) album.excludedPhotoIds - ids else (album.excludedPhotoIds + ids).distinct(),
            updatedAt = stamp(),
        ))
    }

    suspend fun setFavorites(ids: Set<String>, favorite: Boolean) = writes.withLock {
        db.withTransaction {
            for (id in ids) dao.photo(id)?.let { dao.updatePhoto(it.copy(favorite = favorite, updatedAt = stamp())) }
        }
    }
}
