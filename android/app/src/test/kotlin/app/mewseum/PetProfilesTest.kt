package app.mewseum

import org.junit.Assert.*
import org.junit.Test

class PetProfilesTest {
    private fun photo(id: String, cat: String? = null) = Memory(
        id = id, fileName = "$id.jpg", mimeType = "image/jpeg", byteSize = 100,
        width = 20, height = 20, hash = id.padEnd(64, '0'), catIds = listOfNotNull(cat),
    )
    private fun sighting(id: String, first: Float, second: Float, region: Int = 0, reviewed: Boolean = false) =
        PetSighting(id, region, 0.95f,
            vectorBytes(normalizedVector(FloatArray(PET_VECTOR_SIZE).apply { this[0] = first; this[1] = second },
                PET_VECTOR_SIZE)), reviewed)

    @Test fun twoCatsInTheSamePhotoStayInSeparateGroups() {
        val library = LibrarySnapshot(listOf(photo("a"), photo("b"), photo("pair"), photo("dismissed")))
        val groups = discoverPetGroups(library, listOf(
            sighting("a", 1f, .06f), sighting("b", .06f, 1f),
            sighting("pair", 1f, .04f), sighting("pair", .03f, 1f, region = 1),
            sighting("dismissed", 1f, 0f, reviewed = true),
        ))
        assertEquals(setOf(setOf("a", "pair"), setOf("b", "pair")), groups.map { it.memoryIds.toSet() }.toSet())
        assertTrue(groups.all { it.suggestedCatId == null })
    }

    @Test fun profileMatchingNeedsSeparationFromOtherCats() {
        val profiles = listOf(Cat(id = "mimi", name = "Mimi"), Cat(id = "taro", name = "Taro"))
        val library = LibrarySnapshot(listOf(photo("anchor-m", "mimi"), photo("anchor-t", "taro"),
            photo("new"), photo("between")), profiles)
        val groups = discoverPetGroups(library, listOf(sighting("anchor-m", 1f, 0f),
            sighting("anchor-t", 0f, 1f), sighting("new", 1f, .04f), sighting("between", 1f, 1f)))
        assertEquals(1, groups.size)
        assertEquals("mimi", groups.single().suggestedCatId)
        assertEquals(listOf("new"), groups.single().memoryIds)
    }
}
