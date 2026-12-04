package app.mewseum

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.os.StatFs
import androidx.room.withTransaction
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.MessageDigest
import kotlin.math.sqrt

private const val MODEL_ID = "TinyCLIP-ViT-39M-16-Text-19M-YFCC15M"
private const val REVISION = "3db5c5bb7947742868eaa7aa12ea4649f9d4f082"
private const val PACK_VERSION = "$REVISION-224rgb-1"
private const val DOWNLOAD_WORK = "mewseum-model"
private const val INDEX_WORK = "mewseum-index"
private const val MAX_BYTES = 200_000_000L
private const val EDGE = 224
private const val EMBEDDING = 512
private val gate = Mutex()

private data class Asset(val file: String, val source: String, val bytes: Long, val sha: String)
private val assets = listOf(
    Asset("model.onnx", "onnx/model_quantized.onnx", 84_740_686L,
        "cd682e9bd91142c5bc74ac53ac5cb5a87e0ee16a95ca33ffc902b8d4a3e1283a"),
    Asset("tokenizer.json", "tokenizer.json", 3_642_073L,
        "6d9109cc838977f3ca94a379eec36aecc7c807e1785cd729660ca2fc0171fb35"),
)

private val catPrompts = linkedMapOf(
    "sleepy" to "a cat asleep with its eyes closed",
    "playtime" to "a cat playing with a toy",
    "box lover" to "a cat sitting inside a cardboard box",
    "window watcher" to "a cat looking out of a window",
    "sunbeam" to "a cat lying in a bright sunbeam",
    "belly up" to "a cat lying on its back with its belly up",
    "close up" to "a close up portrait photograph of a cat face",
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
    private val modelRoot = File(context.noBackupFilesDir, "models")
    private val pack = File(modelRoot, PACK_VERSION)
    private val staging = File(modelRoot, "pending")
    private val jobs = WorkManager.getInstance(context)

    val download = jobs.getWorkInfosForUniqueWorkFlow(DOWNLOAD_WORK)
    val indexing = jobs.getWorkInfosForUniqueWorkFlow(INDEX_WORK)
    val installed = download.map { ready() }.distinctUntilChanged()

    private fun ready(): Boolean = assets.all { File(pack, it.file).length() == it.bytes }
    private suspend fun enabled(): Boolean = context.preferences.data.first()[aiEnabledKey] == true

    fun enqueue() {
        if (ready()) enqueueIndex()
        else jobs.enqueueUniqueWork(DOWNLOAD_WORK, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DownloadModelWorker>().setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    internal fun enqueueIndex(continuation: Boolean = false) {
        val policy = if (continuation) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        jobs.enqueueUniqueWork(INDEX_WORK, policy, OneTimeWorkRequestBuilder<IndexLibraryWorker>()
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
    }

    fun pause() {
        jobs.cancelUniqueWork(DOWNLOAD_WORK)
        jobs.cancelUniqueWork(INDEX_WORK)
    }

    suspend fun remove() = withContext(Dispatchers.IO) {
        pause()
        gate.withLock {
            check(!modelRoot.exists() || modelRoot.deleteRecursively()) { "Couldn’t remove model files." }
            store.writes.withLock {
                store.db.withTransaction {
                    store.dao.clearVectors()
                    for (memory in store.dao.photos().filter { it.analysis?.version == PACK_VERSION }) {
                        store.dao.updatePhoto(memory.copy(suggestedTags = emptyList(), analysis = null))
                    }
                }
            }
        }
    }

    internal suspend fun downloadPack(progress: suspend (Float) -> Unit) = gate.withLock {
        if (ready() || !enabled()) return@withLock
        check(modelRoot.isDirectory || modelRoot.mkdirs()) { "Couldn’t open model storage." }
        check(staging.deleteRecursively() && staging.mkdirs()) { "Couldn’t prepare model storage." }
        val existing = modelRoot.walkTopDown().filter(File::isFile).sumOf(File::length)
        require(DOWNLOAD_BYTES + existing <= MAX_BYTES) { "Remove the existing model to free model storage." }
        require(StatFs(modelRoot.path).availableBytes >= DOWNLOAD_BYTES + 8_000_000) {
            "Free at least 100 MB on this device and try again."
        }
        try {
            var completed = 0L
            for (asset in assets) {
                val target = File(staging, asset.file)
                val hash = MessageDigest.getInstance("SHA-256")
                val url = URI("https://huggingface.co/onnx-community/$MODEL_ID-ONNX/resolve/$REVISION/${asset.source}")
                val response = openPublicAsset(url)
                try {
                    response.inputStream.buffered().use { source ->
                        target.outputStream().buffered().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            var lastReported = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = source.read(buffer)
                                if (read < 0) break
                                written += read
                                require(written <= asset.bytes) { "Download exceeded its verified size." }
                                hash.update(buffer, 0, read)
                                out.write(buffer, 0, read)
                                if (written - lastReported >= 1_000_000) {
                                    progress((completed + written).toFloat() / DOWNLOAD_BYTES)
                                    lastReported = written
                                }
                            }
                            check(written == asset.bytes && hash.digest().hexString() == asset.sha) {
                                "The model failed its integrity check."
                            }
                        }
                    }
                } finally {
                    response.disconnect()
                }
                completed += asset.bytes
            }
            check(enabled()) { "Local intelligence is paused." }
            check(pack.deleteRecursively() && staging.renameTo(pack)) { "Couldn’t install the verified model files." }
            progress(1f)
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun openPublicAsset(initial: URI): HttpURLConnection {
        var uri = initial
        repeat(5) {
            val host = uri.host.orEmpty()
            check(uri.scheme == "https" && uri.userInfo == null && uri.port == -1 &&
                (host == "huggingface.co" || host.endsWith(".xethub.hf.co") ||
                    host.endsWith(".huggingface.co") || host.endsWith(".cdn.hf.co"))) {
                "Public model delivery redirected to an unexpected host."
            }
            val connection = uri.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept-Encoding", "identity")
            when (connection.responseCode) {
                200 -> return connection
                301, 302, 303, 307, 308 -> {
                    val redirect = connection.getHeaderField("Location")
                    connection.disconnect()
                    uri = uri.resolve(requireNotNull(redirect) { "Public model delivery returned an invalid redirect." })
                }
                else -> {
                    connection.disconnect()
                    error("Public model delivery is unavailable. Try again.")
                }
            }
        }
        error("Public model delivery returned too many redirects.")
    }

    internal suspend fun index(progress: suspend (Float) -> Unit): Boolean = gate.withLock {
        if (!ready() || !enabled()) return@withLock false
        val unindexed = store.dao.nextUnindexed(PACK_VERSION, 9)
        if (unindexed.isEmpty()) return@withLock false
        val total = store.dao.photos().size.coerceAtLeast(1)
        val already = store.dao.indexedCount(PACK_VERSION)
        ClipEngine(pack).use { engine ->
            val prompts = catPrompts.values.map { "a photo of $it" } + distractors
            val text = engine.text(prompts)
            for ((i, memory) in unindexed.take(8).withIndex()) {
                currentCoroutineContext().ensureActive()
                val bitmap = store.decodedPreview(memory, 1120)
                    ?: error("A memory could not be decoded during indexing.")
                val vector = try { engine.picture(bitmap) } finally { bitmap.recycle() }
                val scores = text.map { dot(it, vector) }
                val winner = scores.indices.maxBy { scores[it] }
                val suggestions = if (winner !in catPrompts.keys.indices) emptyList() else
                    catPrompts.keys.toList().mapIndexed { index, tag -> tag to scores[index] }
                        .sortedByDescending { it.second }.take(3)
                        .filter { it.second >= scores[winner] - 0.028f &&
                            it.second > scores.drop(catPrompts.size).max() + 0.006f }.map { it.first }
                store.writes.withLock {
                    store.db.withTransaction {
                        val latest = store.dao.photo(memory.id) ?: return@withTransaction
                        if (latest.hash != memory.hash) return@withTransaction
                        store.dao.putVector(VectorRow(memory.id, PACK_VERSION, vectorBytes(vector)))
                        val review = suggestions.filter { it !in latest.tags && it !in latest.rejectedTags }
                        store.dao.updatePhoto(latest.copy(suggestedTags = review, analysis = Observation(
                            model = MODEL_ID, version = PACK_VERSION, analysedAt = stamp(),
                            tags = review, source = "device")))
                    }
                }
                progress((already + i + 1f) / total)
            }
        }
        store.dao.nextUnindexed(PACK_VERSION, 1).isNotEmpty()
    }

    suspend fun search(query: String): List<String> = withContext(Dispatchers.IO) {
        gate.withLock {
            check(enabled() && ready()) { "Finish the optional model download in Settings first." }
            val rows = store.dao.vectors(PACK_VERSION)
            check(rows.isNotEmpty()) { "Visual results appear after Mewseum indexes some memories." }
            val queryVector = ClipEngine(pack).use { it.text(listOf(query)).first() }
            rows.map { it.memoryId to dot(queryVector, vectorValues(it.embedding)) }
                .sortedByDescending { it.second }.take(48).map { it.first }
        }
    }

    companion object { const val DOWNLOAD_BYTES = 88_382_759L }
}

class DownloadModelWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val intelligence = Intelligence(applicationContext)
        try {
            intelligence.downloadPack { setProgress(workDataOf("fraction" to it)) }
            intelligence.enqueueIndex()
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(workDataOf("message" to (failure as? IllegalStateException)?.message
                ?.takeIf { it.startsWith("Public model") || it.startsWith("The model") || it.startsWith("Couldn’t") }
                .orEmpty().ifBlank { "The download didn’t finish. Check your connection and free storage, then retry." }))
        }
    }
}

class IndexLibraryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val intelligence = Intelligence(applicationContext)
        try {
            if (intelligence.index { setProgress(workDataOf("fraction" to it.coerceIn(0f, 1f))) }) {
                intelligence.enqueueIndex(continuation = true)
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.failure(workDataOf("message" to "Indexing couldn’t finish on this phone. Retry when it’s available."))
        }
    }
}

internal fun vectorBytes(values: FloatArray): ByteArray =
    ByteBuffer.allocate(values.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).also {
        it.asFloatBuffer().put(values)
    }.array()

internal fun vectorValues(bytes: ByteArray): FloatArray = FloatArray(bytes.size / Float.SIZE_BYTES)
    .also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

internal fun normalizedVector(values: FloatArray): FloatArray {
    require(values.size == EMBEDDING && values.all(Float::isFinite)) { "The model produced an invalid embedding." }
    val size = sqrt(values.sumOf { it.toDouble() * it })
    require(size > 0)
    return FloatArray(values.size) { (values[it] / size).toFloat() }
}

private fun dot(a: FloatArray, b: FloatArray): Float {
    var score = 0f
    for (i in a.indices) score += a[i] * b[i]
    return score
}

private class ClipEngine(directory: File) : AutoCloseable {
    private val tokenizer = ClipTokenizer(File(directory, "tokenizer.json").readText())
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use {
        it.setIntraOpNumThreads(2)
        it.setInterOpNumThreads(1)
        env.createSession(File(directory, "model.onnx").path, it)
    }

    fun text(phrases: List<String>): List<FloatArray> =
        run(phrases, FloatArray(3 * EDGE * EDGE), "text_embeds")

    fun picture(bitmap: Bitmap): FloatArray {
        val length = minOf(bitmap.width, bitmap.height)
        val centered = Bitmap.createBitmap(bitmap, (bitmap.width - length) / 2,
            (bitmap.height - length) / 2, length, length)
        val scaled = Bitmap.createScaledBitmap(centered, EDGE, EDGE, true)
        val pixels = IntArray(EDGE * EDGE)
        scaled.getPixels(pixels, 0, EDGE, 0, 0, EDGE, EDGE)
        if (scaled !== centered) scaled.recycle()
        if (centered !== bitmap) centered.recycle()
        val mean = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
        val standardDeviation = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
        val values = FloatArray(3 * pixels.size) { index ->
            val channel = index / pixels.size
            val value = pixels[index % pixels.size].ushr(16 - 8 * channel) and 255
            (value / 255f - mean[channel]) / standardDeviation[channel]
        }
        return run(listOf("a cat"), values, "image_embeds").first()
    }

    private fun run(phrases: List<String>, image: FloatArray, output: String): List<FloatArray> {
        val pieces = phrases.map(tokenizer::encode)
        val width = pieces.maxOf(LongArray::size)
        val ids = LongArray(pieces.size * width) { ClipTokenizer.STOP }
        val mask = LongArray(ids.size)
        for ((row, tokens) in pieces.withIndex()) {
            tokens.copyInto(ids, row * width)
            for (col in tokens.indices) mask[row * width + col] = 1L
        }
        val textShape = longArrayOf(pieces.size.toLong(), width.toLong())
        val imageShape = longArrayOf(1, 3, EDGE.toLong(), EDGE.toLong())
        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), textShape).use { tokens ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(mask), textShape).use { attention ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(image), imageShape).use { pixels ->
                    session.run(mapOf("input_ids" to tokens, "attention_mask" to attention, "pixel_values" to pixels),
                        setOf(output)).use { result ->
                        val value = result[output].get().value as Array<*>
                        return value.map { normalizedVector(it as FloatArray) }
                    }
                }
            }
        }
    }

    override fun close() = session.close()
}
