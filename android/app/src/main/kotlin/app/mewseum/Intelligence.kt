package app.mewseum

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import androidx.room.withTransaction
import androidx.work.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.channels.FileChannel
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

private const val PACK_VERSION = "studio-clip-ssd-dino-2"
private const val INDEX_WORK = "mewseum-index"
private const val OLD_DOWNLOAD = "mewseum-model"
private const val EDGE = 224
private const val EMBEDDING = 512
internal const val PET_VECTOR_SIZE = 384
private val gate = Mutex()
internal val environment by lazy { OrtEnvironment.getEnvironment() }
private val sceneMean = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
private val sceneDeviation = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
private val detailMean = floatArrayOf(.485f, .456f, .406f)
private val detailDeviation = floatArrayOf(.229f, .224f, .225f)

private val catPrompts = linkedMapOf(
    "sleepy" to "a cat asleep with its eyes closed",
    "playtime" to "a cat playing with a toy",
    "box lover" to "a cat sitting inside a cardboard box",
    "window watcher" to "a cat looking out of a window",
    "sunbeam" to "a cat lying in a bright sunbeam",
    "belly up" to "a cat lying on its back with its belly up",
    "close up" to "a close up photo of a cat face",
    "stretching" to "a cat stretching its legs",
    "cuddles" to "two cats cuddling together",
    "tiny kitten" to "a tiny young kitten",
    "cozy blanket" to "a cat resting on a soft blanket",
    "loaf" to "a cat sitting with its paws tucked underneath",
)
private val distractors = listOf("a photograph of a dog", "a photograph of an empty landscape",
    "a photograph of a person", "a screenshot of text and documents")

class Intelligence(private val context: Context) {
    private val store = LibraryStore.get(context)
    private val jobs = WorkManager.getInstance(context)
    private val tokenizer by lazy {
        ClipTokenizer(context.assets.open("models/tokenizer.json").bufferedReader().use { it.readText() })
    }
    private val queries = android.util.LruCache<String, FloatArray>(24)
    val indexing = jobs.getWorkInfosForUniqueWorkFlow(INDEX_WORK)

    private suspend fun enabled(): Boolean = context.preferences.data.first()[aiEnabledKey] == true

    internal suspend fun prepare() = withContext(Dispatchers.IO) {
        jobs.cancelUniqueWork(OLD_DOWNLOAD)
        File(context.noBackupFilesDir, "models").deleteRecursively()
        store.dao.pruneVectors(PACK_VERSION)
        if (enabled()) enqueue()
    }

    fun enqueue() {
        jobs.enqueueUniqueWork(INDEX_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<IndexLibraryWorker>()
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
    }

    fun pause() { jobs.cancelUniqueWork(INDEX_WORK) }

    internal suspend fun index(progress: suspend (Float) -> Unit): Boolean = gate.withLock {
        if (!enabled()) return@withLock false
        val pending = store.dao.nextUnindexed(PACK_VERSION, 6)
        if (pending.isEmpty()) return@withLock false
        val total = store.dao.photos().size.coerceAtLeast(1)
        val already = store.dao.indexedCount(PACK_VERSION)
        val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            ClipEngine(context, tokenizer).use { scenes ->
                PetVision(context).use { pets ->
                    val prompts = scenes.text(catPrompts.values.map { "a photo of $it" } + distractors)
                    for ((i, memory) in pending.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val bitmap = try {
                            store.decodedPreview(memory, 1280)
                        } catch (_: RuntimeException) { null }
                        if (bitmap == null) {
                            store.writes.withLock {
                                if (store.dao.photo(memory.id) != null) {
                                    store.dao.putVector(VectorRow(memory.id, PACK_VERSION, byteArrayOf()))
                                }
                            }
                            continue
                        }
                        try {
                            val vector = scenes.picture(bitmap)
                            val detected = pets.find(bitmap).mapIndexed { index, (confidence, descriptor) ->
                                PetSighting(memory.id, index, confidence, vectorBytes(descriptor))
                            }
                            val suggestions = tagsFor(vector, prompts, detected.isNotEmpty())
                            val text = if (memory.ocrText.isNullOrBlank() && !memory.isVideo) {
                                suspendCoroutine<String?> { continuation ->
                                    reader.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener { task ->
                                        continuation.resume(if (task.isSuccessful) task.result.text.take(15_000) else null)
                                    }
                                }?.takeIf(String::isNotBlank)
                            } else null
                            currentCoroutineContext().ensureActive()
                            store.writes.withLock {
                                store.db.withTransaction {
                                    val latest = store.dao.photo(memory.id) ?: return@withTransaction
                                    store.dao.putVector(VectorRow(memory.id, PACK_VERSION, vectorBytes(vector)))
                                    if (!store.dao.hasPetSightings(memory.id)) store.dao.putPetSightings(detected)
                                    val review = suggestions.filter { it !in latest.tags && it !in latest.rejectedTags }
                                    store.dao.updatePhoto(latest.copy(ocrText = latest.ocrText?.takeIf(String::isNotBlank) ?: text,
                                        suggestedTags = review, analysis = Observation(
                                            model = "TinyCLIP", version = PACK_VERSION, analysedAt = stamp(), tags = review,
                                            source = "device",
                                        )))
                                }
                            }
                        } finally {
                            bitmap.recycle()
                        }
                        progress((already + i + 1f) / total)
                    }
                }
            }
        } finally {
            reader.close()
        }
        store.dao.nextUnindexed(PACK_VERSION, 1).isNotEmpty()
    }

    suspend fun search(query: String): List<String> = withContext(Dispatchers.IO) {
        gate.withLock {
            if (!enabled() || query.isBlank()) return@withLock emptyList()
            val rows = store.dao.vectors(PACK_VERSION).filter { it.embedding.size == EMBEDDING * Float.SIZE_BYTES }
            if (rows.isEmpty()) return@withLock emptyList()
            val phrase = query.trim().lowercase(java.util.Locale.ROOT)
            val queryVector = queries.get(phrase) ?: ClipEngine(context, tokenizer).use { engine ->
                val (words, description) = engine.text(listOf(phrase, "a photo of $phrase"))
                normalizedVector(FloatArray(EMBEDDING) { i -> (words[i] + description[i]) * .5f })
                    .also { queries.put(phrase, it) }
            }
            rows.map { it.memoryId to similarity(queryVector, vectorValues(it.embedding)) }
                .filter { it.second >= 0.21f }.sortedByDescending { it.second }.take(32).map { it.first }
        }
    }

    internal suspend fun similar(memoryId: String): List<String> = withContext(Dispatchers.Default) {
        if (!enabled()) return@withContext emptyList()
        val rows = store.dao.vectors(PACK_VERSION).filter { it.embedding.size == EMBEDDING * Float.SIZE_BYTES }
        val origin = rows.firstOrNull { it.memoryId == memoryId } ?: return@withContext emptyList()
        val query = vectorValues(origin.embedding)
        rows.asSequence().filter { it.memoryId != memoryId }
            .map { it.memoryId to similarity(query, vectorValues(it.embedding)) }
            .filter { it.second >= 0.68f }.sortedByDescending { it.second }.take(24).map { it.first }.toList()
    }

    private fun tagsFor(vector: FloatArray, text: List<FloatArray>, hasCat: Boolean): List<String> {
        if (!hasCat) return emptyList()
        val scores = text.map { similarity(it, vector) }
        val best = scores.take(catPrompts.size).max()
        val negative = scores.drop(catPrompts.size).max()
        return catPrompts.keys.toList().mapIndexed { index, tag -> tag to scores[index] }
            .sortedByDescending { it.second }.take(3)
            .filter { it.second >= best - 0.024f && it.second > negative + 0.009f }.map { it.first }
    }
}

class IndexLibraryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val intelligence = Intelligence(applicationContext)
        try {
            if (intelligence.index { setProgress(workDataOf("fraction" to it.coerceIn(0f, 1f))) }) {
                intelligence.enqueue()
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.failure()
        }
    }
}

internal fun vectorBytes(values: FloatArray): ByteArray =
    ByteBuffer.allocate(values.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).also {
        it.asFloatBuffer().put(values)
    }.array()

internal fun vectorValues(bytes: ByteArray): FloatArray = FloatArray(bytes.size / Float.SIZE_BYTES)
    .also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

internal fun normalizedVector(values: FloatArray, dimensions: Int = EMBEDDING): FloatArray {
    require(values.size == dimensions && values.all(Float::isFinite)) { "The model produced an invalid embedding." }
    val size = sqrt(values.sumOf { it.toDouble() * it })
    require(size > 0)
    return FloatArray(values.size) { (values[it] / size).toFloat() }
}

internal fun similarity(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size || a.isEmpty()) return 0f
    var score = 0f
    for (i in a.indices) score += a[i] * b[i]
    return score
}

internal fun modelSession(context: Context, asset: String): OrtSession =
    context.assets.openFd("models/$asset").use { descriptor ->
        descriptor.createInputStream().use { stream ->
            val model = stream.channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.length)
            OrtSession.SessionOptions().use {
                it.setIntraOpNumThreads(2)
                it.setInterOpNumThreads(1)
                environment.createSession(model, it)
            }
        }
    }

private fun pictureTensor(bitmap: Bitmap, mean: FloatArray, deviations: FloatArray): OnnxTensor {
    val scaled = Bitmap.createScaledBitmap(bitmap, EDGE, EDGE, true)
    val pixels = IntArray(EDGE * EDGE)
    scaled.getPixels(pixels, 0, EDGE, 0, 0, EDGE, EDGE)
    if (scaled !== bitmap) scaled.recycle()
    val values = FloatArray(3 * pixels.size) { index ->
        val channel = index / pixels.size
        val value = pixels[index % pixels.size].ushr(16 - 8 * channel) and 255
        (value / 255f - mean[channel]) / deviations[channel]
    }
    return OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), longArrayOf(1, 3, EDGE.toLong(), EDGE.toLong()))
}

private class ClipEngine(context: Context, private val tokenizer: ClipTokenizer) : AutoCloseable {
    private val session = modelSession(context, "scenes.onnx")

    fun text(phrases: List<String>): List<FloatArray> =
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(FloatArray(3 * EDGE * EDGE)),
            longArrayOf(1, 3, EDGE.toLong(), EDGE.toLong())).use { pixels ->
            run(phrases, pixels, "text_embeds")
        }

    fun picture(bitmap: Bitmap): FloatArray {
        val side = minOf(bitmap.width, bitmap.height)
        val crop = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        return try {
            val center = embed(crop)
            if (maxOf(bitmap.width, bitmap.height) < side * 1.35f) return center
            // A second view keeps subjects near the edge of tall and wide photos searchable.
            val padded = letterbox(bitmap)
            val whole = try { embed(padded) } finally { padded.recycle() }
            normalizedVector(FloatArray(EMBEDDING) { i -> center[i] * .4f + whole[i] * .6f })
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
    }

    // Pads instead of squashing so cats keep their proportions in the whole-photo view.
    private fun letterbox(bitmap: Bitmap): Bitmap {
        val edge = maxOf(bitmap.width, bitmap.height)
        return Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).also { square ->
            android.graphics.Canvas(square).apply {
                drawColor(android.graphics.Color.rgb(124, 116, 104))
                drawBitmap(bitmap, (edge - bitmap.width) / 2f, (edge - bitmap.height) / 2f,
                    android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            }
        }
    }

    private fun embed(bitmap: Bitmap) = pictureTensor(bitmap, sceneMean, sceneDeviation).use { pixels ->
        run(listOf("a cat"), pixels, "image_embeds").first()
    }

    private fun run(phrases: List<String>, pixels: OnnxTensor, output: String): List<FloatArray> {
        val pieces = phrases.map(tokenizer::encode)
        val width = pieces.maxOf(LongArray::size)
        val ids = LongArray(pieces.size * width) { ClipTokenizer.STOP }
        val mask = LongArray(ids.size)
        for ((row, tokens) in pieces.withIndex()) {
            tokens.copyInto(ids, row * width)
            for (col in tokens.indices) mask[row * width + col] = 1L
        }
        val shape = longArrayOf(pieces.size.toLong(), width.toLong())
        OnnxTensor.createTensor(environment, LongBuffer.wrap(ids), shape).use { tokens ->
            OnnxTensor.createTensor(environment, LongBuffer.wrap(mask), shape).use { attention ->
                session.run(mapOf("input_ids" to tokens, "attention_mask" to attention, "pixel_values" to pixels),
                    setOf(output)).use { result ->
                    return (result[output].get().value as Array<*>).map { normalizedVector(it as FloatArray) }
                }
            }
        }
    }
    override fun close() = session.close()
}

internal class PetDetector(context: Context) : AutoCloseable {
    private val detector = modelSession(context, "pets.onnx")

    /** [label] is the COCO class to keep: 17 is a cat, 18 a dog, and a small detector often calls a cat a dog. */
    fun boxes(bitmap: Bitmap, minimum: Float = 0.48f, label: Float = 17f): List<Pair<Float, FloatArray>> {
        val side = 300
        val scaled = Bitmap.createScaledBitmap(bitmap, side, side, true)
        val pixels = IntArray(side * side)
        scaled.getPixels(pixels, 0, side, 0, 0, side, side)
        if (scaled !== bitmap) scaled.recycle()
        val buffer = ByteBuffer.allocateDirect(side * side * 3)
        for (pixel in pixels) {
            buffer.put((pixel shr 16).toByte())
            buffer.put((pixel shr 8).toByte())
            buffer.put(pixel.toByte())
        }
        buffer.rewind()
        return OnnxTensor.createTensor(environment, buffer, longArrayOf(1, 300, 300, 3), OnnxJavaType.UINT8).use { input ->
            detector.run(mapOf("inputs" to input)).use { result ->
                val rectangles = ((result["detection_boxes"].get().value as Array<*>)[0] as Array<*>)
                val labels = (result["detection_classes"].get().value as Array<*>)[0] as FloatArray
                val scores = (result["detection_scores"].get().value as Array<*>)[0] as FloatArray
                scores.indices.asSequence().filter { labels[it] == label && scores[it] >= minimum }
                    .sortedByDescending { scores[it] }.take(3).map { scores[it] to (rectangles[it] as FloatArray) }.toList()
            }
        }
    }

    override fun close() = detector.close()
}

private val catSeen = listOf("a photo of a cat", "a photo of a kitten", "a photo with a cat in it",
    "a cat sitting", "a cat lying down", "a close up photo of a cat's face", "a cat in the dark")
private val dogSeen = listOf("a dog sitting", "a puppy", "a dog lying down")
private val catUnseen = listOf("a photo of a dog", "a photo of a person", "a photo of a room", "a photo of a street",
    "a photo of food", "a photo of a landscape", "a screenshot of a phone", "a photo of a car", "a photo of a building",
    "a photo of flowers", "a photo of a document", "a photo of a bird")

/**
 * Zero-shot "is there a cat in this picture" using the same CLIP model that powers search. The small detector is quick
 * but misses cats that are dark, partly out of frame or only a small part of the picture; this reads the whole scene.
 */
internal class CatSense(context: Context) : AutoCloseable {
    private val tokenizer = ClipTokenizer(context.assets.open("models/tokenizer.json").bufferedReader().use { it.readText() })
    private val engine = ClipEngine(context, tokenizer)
    private val cats: List<FloatArray>
    private val others: List<FloatArray>
    private val dogs: List<FloatArray>

    init {
        val all = engine.text(catSeen + catUnseen + dogSeen)
        cats = all.take(catSeen.size)
        others = all.drop(catSeen.size).take(catUnseen.size)
        dogs = all.takeLast(dogSeen.size)
    }

    /** [margin] is how much more the picture looks like a cat than like anything else; [overDog] is the same against dogs only. */
    class Reading(val margin: Float, val overDog: Float)

    fun read(frame: Bitmap): Reading {
        val picture = engine.picture(frame)
        val cat = cats.maxOf { similarity(picture, it) }
        return Reading(cat - others.maxOf { similarity(picture, it) }, cat - dogs.maxOf { similarity(picture, it) })
    }

    override fun close() = engine.close()
}

private class PetVision(context: Context) : AutoCloseable {
    private val detector = PetDetector(context)
    private val descriptor = try {
        modelSession(context, "details.onnx")
    } catch (failure: Exception) {
        detector.close()
        throw failure
    }

    fun find(bitmap: Bitmap): List<Pair<Float, FloatArray>> =
        detector.boxes(bitmap).mapNotNull { (confidence, box) ->
            val left = floor(box[1].coerceIn(0f, 1f) * bitmap.width).toInt()
            val top = floor(box[0].coerceIn(0f, 1f) * bitmap.height).toInt()
            val width = ceil(box[3].coerceIn(0f, 1f) * bitmap.width).toInt() - left
            val height = ceil(box[2].coerceIn(0f, 1f) * bitmap.height).toInt() - top
            if (minOf(width, height) < 28) return@mapNotNull null
            val crop = Bitmap.createBitmap(bitmap, left, top, width, height)
            try {
                confidence to pictureTensor(crop, detailMean, detailDeviation).use { pixels ->
                    descriptor.run(mapOf("pixel_values" to pixels)).use { result ->
                        val sequence = (result["last_hidden_state"].get().value as Array<*>)[0] as Array<*>
                        normalizedVector(sequence[0] as FloatArray, PET_VECTOR_SIZE)
                    }
                }
            } finally {
                if (crop !== bitmap) crop.recycle()
            }
        }

    override fun close() {
        try { descriptor.close() } finally { detector.close() }
    }
}
