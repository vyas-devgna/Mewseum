package app.mewseum

import java.text.Normalizer
import java.time.LocalDate
import java.time.Month
import java.util.Locale

private val marks = Regex("\\p{M}+")
private val separators = Regex("[^\\p{L}\\p{N}]+")
private val yearPattern = Regex("\\b(19\\d{2}|20\\d{2}|21\\d{2})\\b")
private val stopWords = setOf("a", "an", "the", "in", "on", "at", "of", "and", "or", "with", "to",
    "next", "beside", "by", "from", "show", "find", "me", "my", "please", "photo", "photos",
    "picture", "pictures", "image", "images", "that", "where", "is", "was")
private val synonyms = mapOf(
    "asleep" to "sleeping", "sleep" to "sleeping", "sleepy" to "sleeping", "eepy" to "sleeping",
    "nap" to "sleeping", "naps" to "sleeping", "napping" to "sleeping", "loaves" to "loaf",
    "loafing" to "loaf", "boxes" to "box", "baskets" to "basket", "cats" to "cat",
    "kittens" to "kitten", "toys" to "toy", "paws" to "paw", "favourites" to "favorite",
    "favouritesonly" to "favorite", "favorites" to "favorite", "favourite" to "favorite",
)
fun normalized(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKD)
    .replace(marks, "").lowercase(Locale.ROOT).replace(separators, " ").trim()
private fun words(value: String): List<String> = normalized(value).split(' ')
    .filter(String::isNotEmpty).map { synonyms[it] ?: it }

fun cleanTags(values: List<String>): List<String> =
    values.map { normalized(it).take(60) }.filter(String::isNotBlank).distinct().take(50)

fun Memory.visibleTags(): List<String> {
    val rejected = cleanTags(rejectedTags).toSet()
    return cleanTags(tags + suggestedTags.filterNot { normalized(it).take(60) in rejected })
}

fun matchesAlbum(album: Album, memory: Memory): Boolean {
    if (memory.id in album.excludedPhotoIds) return false
    if (memory.id in album.photoIds) return true
    val rule = album.rule ?: return false
    val tagWords = words(memory.visibleTags().joinToString(" ")).toSet()
    return (!rule.favoritesOnly || memory.favorite) && memory.catIds.containsAll(rule.catIds) &&
        rule.tags.all { tagWords.containsAll(words(it)) }
}

fun searchMemories(
    library: LibrarySnapshot, query: String, filter: LibraryFilter = LibraryFilter(),
    today: LocalDate = LocalDate.now(),
): List<Memory> {
    var phrase = " ${normalized(query)} "
    val matchingCats = library.cats.filter { cat ->
        (listOfNotNull(cat.name, cat.nickname) + cat.aliases).any {
            normalized(it).isNotEmpty() && " ${normalized(it)} " in phrase
        }
    }
    matchingCats.flatMap { listOfNotNull(it.name, it.nickname) + it.aliases }
        .map(::normalized).filter(String::isNotBlank).sortedByDescending(String::length)
        .forEach { phrase = phrase.replace(" $it ", " ") }
    var year = yearPattern.find(phrase)?.value?.toInt()
    phrase = phrase.replace(yearPattern, " ")
    val month = Month.entries.firstOrNull { " ${it.name.lowercase(Locale.ROOT)} " in phrase }
    if (month != null) {
        val monthName = month.name.lowercase(Locale.ROOT)
        if (" last $monthName " in phrase && year == null) {
            year = if (month.value < today.monthValue) today.year else today.year - 1
        }
        phrase = phrase.replace(" last $monthName ", " ").replace(" $monthName ", " ")
    }
    val day = when {
        " yesterday " in phrase -> today.minusDays(1)
        " today " in phrase -> today
        else -> null
    }
    val tokens = words(phrase)
    val favoritesOnly = filter.favorites || "favorite" in tokens
    val terms = tokens.filterNot { it in stopWords || it in setOf("favorite", "today", "yesterday") }.toSet()
    val catsById = library.cats.associateBy(Cat::id)
    return library.photos.mapNotNull { photo ->
        if (favoritesOnly && !photo.favorite || filter.type != null && photo.mediaType != filter.type) return@mapNotNull null
        if (matchingCats.any { it.id !in photo.catIds }) return@mapNotNull null
        val date = (photo.capturedAt ?: photo.importedAt).take(10)
        if (year != null && date.take(4).toIntOrNull() != year) return@mapNotNull null
        if (month != null && date.drop(5).take(2).toIntOrNull() != month.value) return@mapNotNull null
        if (day != null && day.toString() != date) return@mapNotNull null
        val labels = words((photo.visibleTags() + photo.catIds.mapNotNull(catsById::get).flatMap {
            listOfNotNull("cat", it.name, it.nickname) + it.aliases
        }).joinToString(" ")).toSet()
        val caption = words(photo.caption).toSet()
        val other = words(listOfNotNull(photo.fileName, photo.ocrText, photo.sourceUrl, photo.analysis?.description)
            .joinToString(" ")).toSet()
        val score = terms.sumOf { term ->
            val weight: Int = when {
                term in labels -> 5
                term in caption -> 4
                term in other -> 2
                term.length >= 3 && sequenceOf(labels, caption, other).flatten().any { it.startsWith(term) } -> 1
                else -> return@mapNotNull null
            }
            weight
        }
        photo to score
    }.sortedWith(compareByDescending<Pair<Memory, Int>> { it.second }.thenByDescending { it.first.importedAt })
        .map { it.first }
}
