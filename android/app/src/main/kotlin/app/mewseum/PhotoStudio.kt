package app.mewseum

import ai.onnxruntime.OnnxTensor
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.FloatBuffer
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class StudioTool(val label: String, val working: String) {
    Sticker("Make a sticker", "Cutting out your sticker"),
    Portrait("Blur the background", "Keeping your cat in focus"),
    Enhance("Enhance small photo", "Bringing out the details"),
}

internal data class PhotoPoint(val x: Float, val y: Float)
private const val SEGMENT_EDGE = 1024

internal fun portraitEffect(context: Context, source: Bitmap, point: PhotoPoint, sticker: Boolean): Bitmap {
    val mask = subjectMask(context, source, point)
    val width = source.width
    val height = source.height
    val pixels = IntArray(width * height)
    source.getPixels(pixels, 0, width, 0, 0, width, height)
    val blurred = if (sticker) null else softenedPixels(source)
    var left = width
    var right = -1
    var top = height
    var bottom = -1
    for (y in 0 until height) {
        for (x in 0 until width) {
            val i = y * width + x
            val foreground = ((mask[y][x] + 1.5f) / 3f).coerceIn(0f, 1f)
            val original = pixels[i]
            if (sticker) {
                val alpha = (255 * foreground).roundToInt()
                pixels[i] = (original and 0x00ffffff) or (alpha shl 24)
                if (alpha > 20) {
                    left = minOf(left, x); right = maxOf(right, x)
                    top = minOf(top, y); bottom = maxOf(bottom, y)
                }
            } else {
                val background = requireNotNull(blurred)[i]
                fun blend(shift: Int): Int {
                    val a = (original shr shift) and 255
                    val b = (background shr shift) and 255
                    return (b + (a - b) * foreground).roundToInt()
                }
                pixels[i] = Color.rgb(blend(16), blend(8), blend(0))
            }
        }
    }
    if (!sticker) return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    require(right > left && bottom > top) { "Tap the middle of the subject and try again." }
    val x = (left - 12).coerceAtLeast(0)
    val y = (top - 12).coerceAtLeast(0)
    val cropWidth = (right + 13).coerceAtMost(width) - x
    val cropHeight = (bottom + 13).coerceAtMost(height) - y
    return Bitmap.createBitmap(pixels, y * width + x, width, cropWidth, cropHeight, Bitmap.Config.ARGB_8888)
}

private fun subjectMask(context: Context, source: Bitmap, point: PhotoPoint): Array<FloatArray> {
    val scale = SEGMENT_EDGE.toFloat() / maxOf(source.width, source.height)
    val width = (source.width * scale).roundToInt().coerceAtLeast(1)
    val height = (source.height * scale).roundToInt().coerceAtLeast(1)
    val input = Bitmap.createScaledBitmap(source, width, height, true)
    val pixels = IntArray(width * height)
    input.getPixels(pixels, 0, width, 0, 0, width, height)
    if (input !== source) input.recycle()
    val rgb = FloatArray(3 * pixels.size) { i -> ((pixels[i / 3] shr (16 - 8 * (i % 3))) and 255).toFloat() }
    val mask = modelSession(context, "portrait-encoder.onnx").use { encoder ->
        tensor(rgb, height.toLong(), width.toLong(), 3).use { image ->
            encoder.run(mapOf("input_image" to image)).use { encoded ->
                val embedding = encoded["image_embeddings"].get() as OnnxTensor
                modelSession(context, "portrait-mask.onnx").use { decoder ->
                    val arguments = mapOf(
                        "point_coords" to tensor(floatArrayOf(point.x * width, point.y * height, 0f, 0f), 1, 2, 2),
                        "point_labels" to tensor(floatArrayOf(1f, -1f), 1, 2),
                        "mask_input" to tensor(FloatArray(256 * 256), 1, 1, 256, 256),
                        "has_mask_input" to tensor(floatArrayOf(0f), 1),
                        "orig_im_size" to tensor(floatArrayOf(source.height.toFloat(), source.width.toFloat()), 2),
                    )
                    try {
                        decoder.run(arguments + ("image_embeddings" to embedding), setOf("masks")).use { decoded ->
                            val masks = (decoded["masks"].get().value as Array<*>)[0] as Array<*>
                            (masks[0] as Array<*>).map { it as FloatArray }.toTypedArray()
                        }
                    } finally {
                        arguments.values.forEach(OnnxTensor::close)
                    }
                }
            }
        }
    }
    val fill = mask.sumOf { row -> row.count { it > 0f } }.toFloat() / (source.width * source.height)
    require(fill in 0.012f..0.94f) { "Tap a clear part of the subject and try again." }
    return mask
}

private fun softenedPixels(source: Bitmap): IntArray {
    val ratio = min(1f, 175f / maxOf(source.width, source.height))
    val width = (source.width * ratio).roundToInt().coerceAtLeast(1)
    val height = (source.height * ratio).roundToInt().coerceAtLeast(1)
    val thumbnail = Bitmap.createScaledBitmap(source, width, height, true)
    val pixels = IntArray(width * height)
    thumbnail.getPixels(pixels, 0, width, 0, 0, width, height)
    if (thumbnail !== source) thumbnail.recycle()
    var pass = pixels
    repeat(2) {
        pass = blurAxis(blurAxis(pass, width, height, horizontal = true), width, height, horizontal = false)
    }
    val blurred = Bitmap.createBitmap(pass, width, height, Bitmap.Config.ARGB_8888)
    val rendered = Bitmap.createScaledBitmap(blurred, source.width, source.height, true)
    val result = IntArray(source.width * source.height)
    rendered.getPixels(result, 0, source.width, 0, 0, source.width, source.height)
    if (rendered !== blurred) rendered.recycle()
    blurred.recycle()
    return result
}

private fun blurAxis(pixels: IntArray, width: Int, height: Int, horizontal: Boolean): IntArray =
    IntArray(pixels.size) { i ->
        val x = i % width
        val y = i / width
        var red = 0
        var green = 0
        var blue = 0
        for (offset in -6..6) {
            val sx = if (horizontal) (x + offset).coerceIn(0, width - 1) else x
            val sy = if (horizontal) y else (y + offset).coerceIn(0, height - 1)
            val sample = pixels[sy * width + sx]
            red += Color.red(sample); green += Color.green(sample); blue += Color.blue(sample)
        }
        Color.rgb(red / 13, green / 13, blue / 13)
    }

internal suspend fun enhancePhoto(context: Context, source: Bitmap, progress: (Int, Int) -> Unit): Bitmap {
    val width = source.width
    val height = source.height
    val outWidth = width * 2
    val output = IntArray(outWidth * height * 2)
    val tile = 144
    val border = 14
    val total = ((width + tile - 1) / tile) * ((height + tile - 1) / tile)
    var completed = 0
    modelSession(context, "enhance.onnx").use { session ->
        for (y in 0 until height step tile) {
            for (x in 0 until width step tile) {
                currentCoroutineContext().ensureActive()
                val left = (x - border).coerceAtLeast(0)
                val top = (y - border).coerceAtLeast(0)
                val right = (x + tile + border).coerceAtMost(width)
                val bottom = (y + tile + border).coerceAtMost(height)
                val w = right - left
                val h = bottom - top
                val evenWidth = (w + 1) and -2
                val evenHeight = (h + 1) and -2
                val pixels = IntArray(w * h)
                source.getPixels(pixels, 0, w, left, top, w, h)
                val plane = evenWidth * evenHeight
                val input = FloatArray(3 * plane) { index ->
                    val i = index % plane
                    val sample = pixels[(i / evenWidth).coerceAtMost(h - 1) * w + (i % evenWidth).coerceAtMost(w - 1)]
                    ((sample shr (16 - 8 * (index / plane))) and 255) / 255f
                }
                tensor(input, 1, 3, evenHeight.toLong(), evenWidth.toLong()).use { image ->
                    session.run(mapOf("input" to image)).use { result ->
                        val channels = (result["output"].get().value as Array<*>)[0] as Array<*>
                        val red = channels[0] as Array<*>
                        val green = channels[1] as Array<*>
                        val blue = channels[2] as Array<*>
                        val ox = (x - left) * 2
                        val oy = (y - top) * 2
                        for (dy in 0 until minOf(tile, height - y) * 2) {
                            val r = red[oy + dy] as FloatArray
                            val g = green[oy + dy] as FloatArray
                            val b = blue[oy + dy] as FloatArray
                            for (dx in 0 until minOf(tile, width - x) * 2) {
                                val sx = ox + dx
                                output[(y * 2 + dy) * outWidth + x * 2 + dx] =
                                    Color.rgb(byte(r[sx]), byte(g[sx]), byte(b[sx]))
                            }
                        }
                    }
                }
                progress(++completed, total)
            }
        }
    }
    return Bitmap.createBitmap(output, outWidth, height * 2, Bitmap.Config.ARGB_8888)
}

private fun byte(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).roundToInt()

private fun tensor(values: FloatArray, vararg shape: Long): OnnxTensor =
    OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), shape)
