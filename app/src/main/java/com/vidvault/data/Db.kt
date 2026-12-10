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
)

@Entity(tableName = "tags", primaryKeys = ["videoId", "tag"], indices = [Index("tag")])
data class VideoTag(val videoId: String, val tag: String, val auto: Boolean = true)

data class TagCount(val tag: String, val n: Int)

@Dao
interface VideoDao {
    @Query("SELECT * FROM videos ORDER BY createdAt DESC")
    fun all(): Flow<List<Video>>

    @Query("SELECT * FROM tags")
    fun allTags(): Flow<List<VideoTag>>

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

    @Query("DELETE FROM videos") suspend fun clearVideos()
    @Query("DELETE FROM tags") suspend fun clearTags()
}

@Database(entities = [Video::class, VideoTag::class], version = 1)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): VideoDao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(c: Context) = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c, AppDb::class.java, "vidvault.db").build().also { inst = it }
        }
    }
}
