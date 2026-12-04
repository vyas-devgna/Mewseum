package app.mewseum

import kotlinx.serialization.json.*
import java.text.Normalizer
import java.util.Locale

internal class ClipTokenizer(json: String) {
    private val model = Json.parseToJsonElement(json).jsonObject.getValue("model").jsonObject
    private val vocabulary = model.getValue("vocab").jsonObject.mapValues { it.value.jsonPrimitive.int }
    private val merges = model.getValue("merges").jsonArray.mapIndexed { rank, pair ->
        val (first, second) = pair.jsonArray.map { it.jsonPrimitive.content }
        (first to second) to rank
    }.toMap()
    private val token = Regex("[\\p{L}]+|[\\p{N}]|'s|'t|'re|'ve|'m|'ll|'d|[^\\s\\p{L}\\p{N}]+")
    private val byteLevel = Regex("(?i:'s|'t|'re|'ve|'m|'ll|'d)|\\p{L}+|\\p{N}+|[^\\s\\p{L}\\p{N}]+")
    private val bytes = CharArray(256).also { map ->
        var extended = 256
        for (value in map.indices) {
            map[value] = if (value in 33..126 || value in 161..172 || value in 174..255)
                value.toChar() else (extended++).toChar()
        }
    }

    fun encode(text: String): LongArray {
        val normalized = Normalizer.normalize(text.take(1000), Normalizer.Form.NFC).lowercase(Locale.ROOT)
        val ids = token.findAll(normalized).flatMap { match ->
            byteLevel.findAll(match.value).flatMap { encodePart(it.value).asSequence() }
        }.take(75).toList()
        return longArrayOf(START, *ids.toLongArray(), STOP)
    }

    private fun encodePart(text: String): List<Long> {
        val parts = text.toByteArray(Charsets.UTF_8).map { bytes[it.toInt() and 255].toString() }.toMutableList()
        parts[parts.lastIndex] += "</w>"
        while (parts.size > 1) {
            var best = Int.MAX_VALUE
            var selected = -1
            for (i in 0 until parts.lastIndex) {
                val rank = merges[parts[i] to parts[i + 1]] ?: continue
                if (rank < best) { best = rank; selected = i }
            }
            if (selected < 0) break
            val left = parts[selected]
            val right = parts[selected + 1]
            var i = 0
            while (i < parts.lastIndex) {
                if (parts[i] == left && parts[i + 1] == right) {
                    parts[i] = left + right
                    parts.removeAt(i + 1)
                }
                i++
            }
        }
        return parts.map { vocabulary.getValue(it).toLong() }
    }

    companion object {
        const val START = 49406L
        const val STOP = 49407L
    }
}
