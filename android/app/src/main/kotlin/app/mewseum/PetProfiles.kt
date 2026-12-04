package app.mewseum

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.withLock

internal data class PetGroup(
    val sightings: List<PetSighting>,
    val suggestedCatId: String? = null,
) {
    val memoryIds: List<String> = sightings.map(PetSighting::memoryId).distinct()
    val key: String = "${sightings.first().memoryId}:${sightings.first().region}"
}

private const val MAX_PENDING = 500
private const val MIN_GROUP_SCORE = 0.73f
private const val MIN_PROFILE_SCORE = 0.80f
private const val PROFILE_MARGIN = 0.07f

internal fun discoverPetGroups(library: LibrarySnapshot, sightings: List<PetSighting>): List<PetGroup> {
    val memories = library.photos.associateBy(Memory::id)
    val cats = library.cats.map(Cat::id).toSet()
    val perPhoto = sightings.groupingBy(PetSighting::memoryId).eachCount()
    val anchors = sightings.mapNotNull { sighting ->
        val cat = memories[sighting.memoryId]?.catIds?.singleOrNull()
        if (cat in cats && perPhoto[sighting.memoryId] == 1 && cat != null) cat to sighting else null
    }.groupBy({ it.first }, { it.second }).mapValues { (_, values) ->
        values.sortedByDescending(PetSighting::confidence).take(8).map { vectorValues(it.descriptor) }
    }

    val known = linkedMapOf<String, MutableList<PetSighting>>()
    val unknown = mutableListOf<MutableList<Pair<PetSighting, FloatArray>>>()
    sightings.asSequence()
        .filter { !it.reviewed && memories[it.memoryId]?.catIds?.isEmpty() == true }
        .sortedByDescending { memories[it.memoryId]?.capturedAt ?: memories[it.memoryId]?.importedAt }
        .take(MAX_PENDING).forEach { sighting ->
            val vector = vectorValues(sighting.descriptor)
            if (vector.size != PET_VECTOR_SIZE) return@forEach
            val candidates = anchors.entries.map { (cat, samples) ->
                cat to samples.maxOf { similarity(it, vector) }
            }.sortedByDescending { it.second }
            val best = candidates.firstOrNull()
            val next = candidates.getOrNull(1)?.second ?: 0f
            if (best != null && best.second >= MIN_PROFILE_SCORE && best.second - next >= PROFILE_MARGIN) {
                val group = known.getOrPut(best.first, ::mutableListOf)
                if (group.none { it.memoryId == sighting.memoryId }) group.add(sighting)
            } else {
                val matchingGroup = unknown.asSequence()
                    .filter { group -> group.none { it.first.memoryId == sighting.memoryId } }
                    .map { group -> group to group.take(3).minOf { similarity(it.second, vector) } }
                    .filter { (_, score) -> score >= MIN_GROUP_SCORE }
                    .maxByOrNull { it.second }?.first
                if (matchingGroup == null) unknown.add(mutableListOf(sighting to vector))
                else matchingGroup.add(sighting to vector)
            }
        }
    return (known.map { (cat, group) -> PetGroup(group, cat) } +
        unknown.filter { it.size >= 2 }.map { group -> PetGroup(group.map { it.first }) })
        .sortedWith(compareByDescending<PetGroup> { it.suggestedCatId != null }.thenByDescending { it.memoryIds.size })
}

/** A cat the owner picked by hand is a clearer reference than a guessed group, so the bar is a little lower. */
private const val SELECTED_PROFILE_SCORE = 0.78f

/**
 * Saves a cat profile and fills it from the one cat the owner picked: every photo not yet claimed by another cat whose
 * pet looks like that cat joins the profile, and an album that fills itself is made for them. Returns how many photos
 * the profile holds afterwards, the picked one included.
 */
internal suspend fun LibraryStore.createCatProfile(cat: Cat, reference: String?): Int = writes.withLock {
    db.withTransaction {
        val photos = dao.photos().associateBy(Memory::id)
        val sightings = dao.petSightings().filter { it.memoryId in photos }
        val seed = reference?.let { id -> sightings.filter { it.memoryId == id }.maxByOrNull(PetSighting::confidence) }
        val joined = linkedSetOf<String>()
        if (seed != null) {
            val seedVector = vectorValues(seed.descriptor)
            joined += seed.memoryId
            val perPhoto = sightings.groupingBy(PetSighting::memoryId).eachCount()
            // Cats already in the museum: a photo that looks at least as much like one of them stays theirs.
            val rivals = sightings.filter { perPhoto[it.memoryId] == 1 }.mapNotNull { sighting ->
                val other = photos[sighting.memoryId]?.catIds?.singleOrNull()
                if (other != null && other != cat.id) vectorValues(sighting.descriptor).takeIf { it.size == PET_VECTOR_SIZE } else null
            }
            for ((id, group) in sightings.groupBy(PetSighting::memoryId)) {
                if (id == seed.memoryId) continue
                val memory = photos[id] ?: continue
                if (memory.catIds.isNotEmpty() || memory.isSticker) continue
                val best = group.mapNotNull { sighting ->
                    vectorValues(sighting.descriptor).takeIf { it.size == seedVector.size }?.let { it }
                }.maxByOrNull { similarity(seedVector, it) } ?: continue
                val score = similarity(seedVector, best)
                android.util.Log.i("MewseumCats", "match ${"%.3f".format(score)} ${memory.fileName}")
                if (score >= SELECTED_PROFILE_SCORE && rivals.none { similarity(it, best) >= score }) joined += id
            }
        }
        dao.putCat(cat.copy(coverPhotoId = cat.coverPhotoId ?: seed?.memoryId ?: reference, updatedAt = stamp()))
        for (id in joined) {
            val memory = photos.getValue(id)
            dao.updatePhoto(memory.copy(catIds = (memory.catIds + cat.id).distinct(), updatedAt = stamp()))
        }
        for (sighting in sightings.filter { it.memoryId in joined }) dao.reviewPetSighting(sighting.memoryId, sighting.region)
        if (cat.name.isNotBlank() && dao.albums().none { it.rule?.catIds == listOf(cat.id) }) {
            dao.putAlbum(Album(name = cat.name.trim().take(100), description = "Every photo of ${cat.name.trim()}",
                rule = AlbumRule(catIds = listOf(cat.id))))
        }
        joined.size
    }
}

internal fun LibraryStore.observePetGroups(): Flow<List<PetGroup>> =
    combine(snapshots, dao.observePetSightings(), ::discoverPetGroups).flowOn(Dispatchers.Default)

internal suspend fun LibraryStore.reviewGroup(group: PetGroup, accepted: Set<String>, name: String?) =
    writes.withLock {
        db.withTransaction {
            val selected = dao.photos().filter { it.id in accepted && it.id in group.memoryIds }
            if (selected.isNotEmpty()) {
                val existing = dao.cats().firstOrNull { it.id == group.suggestedCatId }
                val cat = existing ?: Cat(name = requireNotNull(name).trim().take(100), coverPhotoId = selected.first().id)
                require(cat.name.isNotBlank())
                if (existing == null) dao.putCat(cat)
                for (memory in selected) {
                    dao.updatePhoto(memory.copy(catIds = (memory.catIds + cat.id).distinct(), updatedAt = stamp()))
                }
            }
            for (sighting in group.sightings) dao.reviewPetSighting(sighting.memoryId, sighting.region)
        }
    }
