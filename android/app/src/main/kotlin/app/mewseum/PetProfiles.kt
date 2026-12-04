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
