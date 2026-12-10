package com.vidvault.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "videos")
data class Video(
    @PrimaryKey val id: String,
    val remoteUrl: String,
    val thumbUrl: String?,
    val prompt: String,
    val createdAt: Long,
    val durationMs: Long = 0,
    val localPath: String? = null,
    val favorite: Boolean = false,
    val userFolder: String? = null,
    val enhancedPrompt: String? = null,
    val refImageUrl: String? = null,
    val refAssetId: String? = null,
    val raw: String? = null,
)

/** Your own image assets on grok.com, used to resolve a video's reference image. */
@Entity(tableName = "images")
data class ImageAsset(@PrimaryKey val id: String, val url: String)

/** Face signature of the main face in a video's reference image / thumbnail. found=false: no usable face. */
@Entity(tableName = "faces")
data class FaceSig(@PrimaryKey val videoId: String, val geom: String, val hist: String, val found: Boolean)

/** Prompt of a video you deleted, so the prompt library can learn what you didn't keep. */
@Entity(tableName = "deleted_prompts")
data class DeletedPrompt(@PrimaryKey val videoId: String, val prompt: String, val tags: String)

/** Videos you deleted from VidVault; sync never brings these back. */
@Entity(tableName = "hidden")
data class Hidden(@PrimaryKey val id: String)

@Entity(tableName = "tags", primaryKeys = ["videoId", "tag"], indices = [Index("tag")])
data class VideoTag(val videoId: String, val tag: String, val auto: Boolean = true)

data class TagCount(val tag: String, val n: Int)

@Dao
interface VideoDao {
    @Query("SELECT * FROM videos ORDER BY createdAt DESC")
    fun all(): Flow<List<Video>>

    @Query("SELECT * FROM tags")
    fun allTags(): Flow<List<VideoTag>>

    @Query("SELECT * FROM tags") suspend fun allTagsNow(): List<VideoTag>

    @Query("SELECT tag, COUNT(*) AS n FROM tags GROUP BY tag ORDER BY n DESC")
    fun tagCounts(): Flow<List<TagCount>>

    @Query("SELECT * FROM videos WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<Video>

    @Query("SELECT * FROM videos WHERE id = :id")
    suspend fun byId(id: String): Video?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNew(v: Video): Long

    @Update suspend fun update(v: Video)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTags(t: List<VideoTag>)

    @Query("DELETE FROM tags WHERE videoId = :id AND tag = :tag")
    suspend fun removeTag(id: String, tag: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putImages(i: List<ImageAsset>)

    @Query("SELECT * FROM images") fun images(): Flow<List<ImageAsset>>

    @Query("SELECT id FROM hidden") suspend fun hiddenIds(): List<String>
    @Query("SELECT COUNT(*) FROM hidden") fun hiddenCount(): Flow<Int>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun hide(h: List<Hidden>)
    @Query("DELETE FROM hidden") suspend fun clearHidden()

    @Query("DELETE FROM videos WHERE id IN (:ids)") suspend fun deleteVideos(ids: List<String>)
    @Query("DELETE FROM tags WHERE videoId IN (:ids)") suspend fun deleteTagsFor(ids: List<String>)
    @Query("DELETE FROM tags WHERE videoId = :id AND auto = 1") suspend fun clearAutoTags(id: String)

    @Query("SELECT * FROM videos") suspend fun allNow(): List<Video>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putDeletedPrompts(d: List<DeletedPrompt>)
    @Query("SELECT * FROM deleted_prompts") fun deletedPrompts(): Flow<List<DeletedPrompt>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putFace(f: FaceSig)
    @Query("SELECT * FROM faces") suspend fun faces(): List<FaceSig>
    @Query("SELECT videoId FROM faces") suspend fun scannedIds(): List<String>
    @Query("DELETE FROM tags WHERE tag LIKE 'face:%'") suspend fun clearFaceTags()

    @Query("DELETE FROM videos") suspend fun clearVideos()
    @Query("DELETE FROM tags") suspend fun clearTags()
}

@Database(entities = [Video::class, VideoTag::class, ImageAsset::class, Hidden::class, FaceSig::class, DeletedPrompt::class], version = 4)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): VideoDao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context) = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c, AppDb::class.java, "vidvault.db").addMigrations(MIGRATION_2_3, MIGRATION_3_4).fallbackToDestructiveMigration().build().also { inst = it }
        }
    }
}

/** Keeps your library when adding face signatures. */
val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `faces` (`videoId` TEXT NOT NULL, `geom` TEXT NOT NULL, `hist` TEXT NOT NULL, `found` INTEGER NOT NULL, PRIMARY KEY(`videoId`))")
    }
}

val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `deleted_prompts` (`videoId` TEXT NOT NULL, `prompt` TEXT NOT NULL, `tags` TEXT NOT NULL, PRIMARY KEY(`videoId`))")
    }
}
