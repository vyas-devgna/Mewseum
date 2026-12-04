package app.mewseum

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate

class LibraryTest {
    private fun memory(id: String, tags: List<String> = emptyList(), cats: List<String> = emptyList(), favorite: Boolean = false) =
        Memory(id = id, fileName = "$id.jpg", mimeType = "image/jpeg", byteSize = 2,
            width = 1, height = 1, hash = "0".repeat(64), tags = tags, catIds = cats, favorite = favorite,
            importedAt = "2026-12-04T09:00:00Z", capturedAt = "2026-11-03T04:00:00Z")

    @Test fun exclusionWinsAndSmartRuleRequiresAllFilters() {
        val album = Album(name = "Naps", photoIds = listOf("manual", "blocked"), excludedPhotoIds = listOf("blocked"),
            rule = AlbumRule(catIds = listOf("mimi"), tags = listOf("sleepy", "sunbeam"), favoritesOnly = true))
        assertTrue(matchesAlbum(album, memory("manual")))
        assertFalse(matchesAlbum(album, memory("blocked", listOf("sleepy", "sunbeam"), listOf("mimi"), true)))
        assertFalse(matchesAlbum(album, memory("miss", listOf("sleepy"), listOf("mimi"), true)))
        assertTrue(matchesAlbum(album, memory("match", listOf("sleeping", "sunbeam"), listOf("mimi"), true)))
    }

    @Test fun textSearchCombinesAliasDateAndRejectsDismissedSuggestions() {
        val cat = Cat(id = "mimi", name = "Mimi", aliases = listOf("Madame Peach"))
        val matching = memory("match", listOf("sleeping"), listOf(cat.id))
        val rejected = memory("dismissed", cats = listOf(cat.id)).copy(
            suggestedTags = listOf("Nap"), rejectedTags = listOf("nap"))
        val library = LibrarySnapshot(listOf(matching, rejected), listOf(cat))
        assertEquals(listOf(matching), searchMemories(library, "Madame Peach last November naps",
            today = LocalDate.of(2026, 12, 4)))
        assertTrue(searchMemories(library, "Madame Peach last October naps",
            today = LocalDate.of(2026, 12, 4)).isEmpty())
    }

    @Test fun failingCopyStopsBeforeWritingBeyondTheLimit() {
        runBlocking {
            val output = ByteArrayOutputStream()
            val result = runCatching { byteArrayOf(1, 2, 3).inputStream().copyBounded(output, 2) }
            assertTrue(result.isFailure)
            assertEquals(0, output.size())
        }
    }

    @Test fun embeddingsRoundTripAndRejectNonFiniteData() {
        val unit = normalizedVector(FloatArray(512) { if (it == 0) 3f else if (it == 1) 4f else 0f })
        assertEquals(0.6f, unit[0], 0.0001f)
        assertEquals(0.8f, unit[1], 0.0001f)
        assertArrayEquals(unit, vectorValues(vectorBytes(unit)), 0f)
        assertThrows(IllegalArgumentException::class.java) {
            normalizedVector(FloatArray(512) { Float.NaN })
        }
    }
}
