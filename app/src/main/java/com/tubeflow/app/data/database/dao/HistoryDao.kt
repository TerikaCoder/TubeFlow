package com.tubeflow.app.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.tubeflow.app.data.database.entity.HistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY lastWatchedAt DESC")
    fun observeAll(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE videoId = :videoId LIMIT 1")
    suspend fun getById(videoId: String): HistoryEntity?

    @Query("SELECT * FROM history ORDER BY lastWatchedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<HistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: HistoryEntity)

    @Query("UPDATE history SET positionMs = :positionMs, lastWatchedAt = :watchedAt WHERE videoId = :videoId")
    suspend fun updatePosition(videoId: String, positionMs: Long, watchedAt: Long): Int

    @Query("UPDATE history SET playbackMode = :mode, lastWatchedAt = :watchedAt WHERE videoId = :videoId")
    suspend fun updatePlaybackMode(videoId: String, mode: String, watchedAt: Long): Int

    @Query("DELETE FROM history WHERE videoId = :videoId")
    suspend fun deleteById(videoId: String)

    @Query("DELETE FROM history")
    suspend fun clear()
}
