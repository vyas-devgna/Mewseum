package app.mewseum

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal val Memory.isSticker: Boolean
    get() = mimeType == "image/png" && fileName == "Mewseum sticker.png"

private const val PACK_ID = "mewseum-cats"
private const val PACK_NAME = "Mewseum Cats"
private const val TRAY = "tray.png"
private const val MAX_STICKER_BYTES = 100_000
private val stickerFile = Regex("s(?:[1-9]|[12][0-9]|30)\\.webp")
private val packLock = Any()
private fun Context.packFolder() = File(noBackupFilesDir, "sticker-pack")
private fun Context.packPreferences() = getSharedPreferences("sticker-pack", Context.MODE_PRIVATE)
private fun Context.activePack(): File? = packPreferences().getString("version", null)?.let {
    File(packFolder(), it).takeIf(File::isDirectory)
}

internal fun whatsappPackIntent(context: Context) =
    Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").setPackage("com.whatsapp")
        .putExtra("sticker_pack_authority", "${context.packageName}.stickers")
        .putExtra("sticker_pack_id", PACK_ID)
        .putExtra("sticker_pack_name", PACK_NAME)

internal fun publishStickerPack(context: Context, sources: List<File>) = synchronized(packLock) {
    require(sources.size in 3..30)
    val parent = context.packFolder().apply { mkdirs() }
    val previous = context.activePack()
    val folder = File(parent, UUID.randomUUID().toString())
    check(folder.mkdir())
    try {
        for ((index, file) in sources.withIndex()) {
            val sticker = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) / 512).coerceAtLeast(1))
            }
            try {
                if (index == 0) {
                    val icon = centeredSticker(sticker, 96, 0)
                    try {
                        File(folder, TRAY).outputStream().use { check(icon.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    } finally { icon.recycle() }
                }
                val canvas = centeredSticker(sticker, 512, 18)
                try { writeWebp(canvas, File(folder, "s${index + 1}.webp")) }
                finally { canvas.recycle() }
            } finally { sticker.recycle() }
        }
        check(context.packPreferences().edit().putString("version", folder.name).commit())
    } catch (failure: Exception) {
        if (!context.packPreferences().edit().putString("version", previous?.name).commit()) throw failure
        folder.deleteRecursively()
        throw failure
    }
    parent.listFiles()?.filter { it != folder }?.forEach(File::deleteRecursively)
}

private fun centeredSticker(sticker: Bitmap, size: Int, inset: Int): Bitmap {
    val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val scale = (size - 2f * inset) / maxOf(sticker.width, sticker.height)
    val width = scale * sticker.width
    val height = scale * sticker.height
    Canvas(result).drawBitmap(sticker, null,
        RectF((size - width) / 2, (size - height) / 2, (size + width) / 2, (size + height) / 2),
        Paint(Paint.FILTER_BITMAP_FLAG))
    return result
}

@Suppress("DEPRECATION") // WEBP is the alpha-capable encoder on Android 9 and 10.
private fun writeWebp(sticker: Bitmap, file: File) {
    val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
    for (quality in 90 downTo 10 step 10) {
        file.outputStream().use { check(sticker.compress(format, quality, it)) }
        if (file.length() in 1..MAX_STICKER_BYTES.toLong()) return
    }
    throw java.io.IOException("Sticker is too large for WhatsApp")
}

/** Only the explicitly exported pack is visible through this Android permission-protected provider. */
class StickerPackProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = synchronized(packLock) {
        val folder = requireNotNull(context).activePack()
        when (uri.pathSegments) {
            listOf("metadata"), listOf("metadata", PACK_ID) -> MatrixCursor(arrayOf(
                "sticker_pack_identifier", "sticker_pack_name", "sticker_pack_publisher", "sticker_pack_icon",
                "android_play_store_link", "ios_app_store_link", "sticker_pack_publisher_email",
                "sticker_pack_publisher_website", "sticker_pack_privacy_policy_website",
                "sticker_pack_license_agreement_website", "image_data_version", "whatsapp_will_not_cache_stickers",
                "animated_sticker_pack",
            )).apply {
                if (folder != null) addRow(arrayOf(PACK_ID, PACK_NAME, "Mewseum", TRAY,
                    "", "", "", "", "", "", folder.name, 0, 0))
            }
            listOf("stickers", PACK_ID) -> MatrixCursor(arrayOf(
                "sticker_file_name", "sticker_emoji", "sticker_accessibility_text",
            )).apply {
                for (index in 1..30) {
                    val name = "s$index.webp"
                    if (folder != null && File(folder, name).isFile) addRow(arrayOf(name, "🐱", "Cat sticker"))
                }
            }
            else -> null
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor = synchronized(packLock) {
        val parts = uri.pathSegments
        val name = parts.getOrNull(2)
        if (mode != "r" || parts.size != 3 || parts[0] != "stickers_asset" || parts[1] != PACK_ID ||
            name == null || (name != TRAY && !stickerFile.matches(name))) throw FileNotFoundException()
        val folder = requireNotNull(context).activePack() ?: throw FileNotFoundException()
        val file = File(folder, name)
        AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length())
    }

    override fun getType(uri: Uri): String? = when (uri.pathSegments.firstOrNull()) {
        "metadata", "stickers" -> "vnd.android.cursor.dir/vnd.${uri.authority}.${uri.pathSegments[0]}"
        "stickers_asset" -> if (uri.lastPathSegment == TRAY) "image/png" else "image/webp"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
