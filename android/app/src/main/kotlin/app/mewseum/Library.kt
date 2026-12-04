package app.mewseum

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.UUID

@Serializable
@Entity(tableName = "photos", indices = [Index(value = ["hash"], unique = true), Index("importedAt")])
data class Memory(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val mimeType: String,
    val mediaType: String = "image",
    val duration: Double? = null,
    val byteSize: Long,
    val width: Int,
    val height: Int,
    val hash: String,
    val importedAt: String = stamp(),
    val capturedAt: String? = null,
    val updatedAt: String = importedAt,
    val caption: String = "",
    val catIds: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val suggestedTags: List<String> = emptyList(),
    val rejectedTags: List<String> = emptyList(),
    val ocrText: String? = null,
    val sourceUrl: String? = null,
    val favorite: Boolean = false,
    val analysis: Observation? = null,
) {
    val isVideo: Boolean get() = mediaType == "video"
}

@Serializable
data class Observation(
    val model: String, val version: String? = null, val analysedAt: String,
    val description: String? = null, val tags: List<String> = emptyList(), val source: String
)

@Serializable
@Entity(tableName = "cats")
data class Cat(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val nickname: String? = null,
    val aliases: List<String> = emptyList(),
    val note: String = "",
    val coverPhotoId: String? = null,
    val createdAt: String = stamp(),
    val updatedAt: String = createdAt,
)

@Serializable
data class AlbumRule(
    val catIds: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val favoritesOnly: Boolean = false
)

@Serializable
@Entity(tableName = "collections")
data class Album(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val photoIds: List<String> = emptyList(),
    val excludedPhotoIds: List<String> = emptyList(),
    val rule: AlbumRule? = null,
    val color: String? = null,
    val createdAt: String = stamp(),
    val updatedAt: String = createdAt,
)

@Entity(tableName = "vectors", primaryKeys = ["memoryId", "version"],
    foreignKeys = [ForeignKey(entity = Memory::class, parentColumns = ["id"],
        childColumns = ["memoryId"], onDelete = ForeignKey.CASCADE)])
data class VectorRow(val memoryId: String, val version: String, val embedding: ByteArray)

@Entity(tableName = "pet_sightings", primaryKeys = ["memoryId", "region"],
    foreignKeys = [ForeignKey(entity = Memory::class, parentColumns = ["id"],
        childColumns = ["memoryId"], onDelete = ForeignKey.CASCADE)])
data class PetSighting(
    val memoryId: String,
    val region: Int,
    val confidence: Float,
    val descriptor: ByteArray,
    val reviewed: Boolean = false,
)

@Entity(tableName = "trash", foreignKeys = [ForeignKey(entity = Memory::class, parentColumns = ["id"],
    childColumns = ["memoryId"], onDelete = ForeignKey.CASCADE)])
data class TrashEntry(@PrimaryKey val memoryId: String, val movedAt: String = stamp())

val archiveJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

class LibraryConverters {
    @TypeConverter fun listFrom(value: String): List<String> = archiveJson.decodeFromString(value)
    @TypeConverter fun listTo(value: List<String>): String = archiveJson.encodeToString(value)
    @TypeConverter fun ruleFrom(value: String?): AlbumRule? = value?.let { archiveJson.decodeFromString(it) }
    @TypeConverter fun ruleTo(value: AlbumRule?): String? = value?.let { archiveJson.encodeToString(it) }
    @TypeConverter fun analysisFrom(value: String?): Observation? = value?.let { archiveJson.decodeFromString(it) }
    @TypeConverter fun analysisTo(value: Observation?): String? = value?.let { archiveJson.encodeToString(it) }
}

/** `photos` holds the real library; cut-out stickers live apart in `stickers` so they never double up in the grid. */
data class LibrarySnapshot(
    val photos: List<Memory> = emptyList(),
    val cats: List<Cat> = emptyList(),
    val albums: List<Album> = emptyList(),
    val stickers: List<Memory> = emptyList(),
)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM photos WHERE id NOT IN (SELECT memoryId FROM trash) ORDER BY importedAt DESC, id") fun observePhotos(): Flow<List<Memory>>
    @Query("SELECT * FROM cats ORDER BY name COLLATE NOCASE") fun observeCats(): Flow<List<Cat>>
    @Query("SELECT * FROM collections ORDER BY name COLLATE NOCASE") fun observeAlbums(): Flow<List<Album>>
    @Query("SELECT * FROM photos WHERE id NOT IN (SELECT memoryId FROM trash) ORDER BY importedAt DESC, id") suspend fun photos(): List<Memory>
    @Query("SELECT * FROM photos") suspend fun ownedPhotos(): List<Memory>
    @Query("SELECT photos.* FROM photos JOIN trash ON photos.id = trash.memoryId ORDER BY trash.movedAt DESC")
    fun observeTrash(): Flow<List<Memory>>
    @Upsert suspend fun moveToTrash(entry: TrashEntry)
    @Query("DELETE FROM trash WHERE memoryId = :id") suspend fun removeTrash(id: String)
    @Query("SELECT * FROM cats") suspend fun cats(): List<Cat>
    @Query("SELECT * FROM collections") suspend fun albums(): List<Album>
    @Query("SELECT * FROM photos WHERE hash = :hash") suspend fun byHash(hash: String): Memory?
    @Query("SELECT * FROM photos WHERE id = :id") suspend fun photo(id: String): Memory?
    @Insert suspend fun insertPhoto(memory: Memory)
    @Update suspend fun updatePhoto(memory: Memory)
    @Upsert suspend fun putCat(cat: Cat)
    @Upsert suspend fun putAlbum(album: Album)
    @Query("DELETE FROM photos WHERE id = :id") suspend fun deletePhoto(id: String)
    @Query("DELETE FROM cats WHERE id = :id") suspend fun deleteCat(id: String)
    @Query("DELETE FROM collections WHERE id = :id") suspend fun deleteAlbum(id: String)
    @Query("SELECT * FROM vectors WHERE version = :version AND memoryId NOT IN (SELECT memoryId FROM trash)") suspend fun vectors(version: String): List<VectorRow>
    @Query("SELECT * FROM photos WHERE id NOT IN (SELECT memoryId FROM vectors WHERE version = :version) " +
        "AND id NOT IN (SELECT memoryId FROM trash) AND fileName != 'Mewseum sticker.png' ORDER BY importedAt LIMIT :limit")
    suspend fun nextUnindexed(version: String, limit: Int): List<Memory>
    @Query("SELECT COUNT(*) FROM vectors WHERE version = :version") suspend fun indexedCount(version: String): Int
    @Upsert suspend fun putVector(row: VectorRow)
    @Query("DELETE FROM vectors WHERE version != :version") suspend fun pruneVectors(version: String)
    @Query("SELECT * FROM pet_sightings WHERE memoryId NOT IN (SELECT memoryId FROM trash) ORDER BY memoryId, region")
    fun observePetSightings(): Flow<List<PetSighting>>
    @Query("SELECT EXISTS(SELECT 1 FROM pet_sightings WHERE memoryId = :memoryId)")
    suspend fun hasPetSightings(memoryId: String): Boolean
    @Query("SELECT * FROM pet_sightings WHERE memoryId NOT IN (SELECT memoryId FROM trash)")
    suspend fun petSightings(): List<PetSighting>
    @Upsert suspend fun putPetSightings(sightings: List<PetSighting>)
    @Query("UPDATE pet_sightings SET reviewed = 1 WHERE memoryId = :id AND region = :region")
    suspend fun reviewPetSighting(id: String, region: Int)
}

@Database(
    entities = [Memory::class, Cat::class, Album::class, VectorRow::class, PetSighting::class, TrashEntry::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
@TypeConverters(LibraryConverters::class)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
}

data class LibraryFilter(val favorites: Boolean = false, val type: String? = null)

fun LibraryDao.observeLibrary(): Flow<LibrarySnapshot> =
    combine(observePhotos(), observeCats(), observeAlbums()) { all, cats, albums ->
        val (stickers, photos) = all.partition(Memory::isSticker)
        LibrarySnapshot(photos, cats, albums, stickers)
    }

fun openLibrary(context: Context): LibraryDatabase =
    Room.databaseBuilder(context.applicationContext, LibraryDatabase::class.java, "library.db").build()

fun stamp(): String = Instant.now().toString()
