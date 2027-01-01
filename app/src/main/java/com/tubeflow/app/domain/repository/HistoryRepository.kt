package com.tubeflow.app.domain.repository

import com.tubeflow.app.domain.model.HistoryEntry
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.VideoInfo
import kotlinx.coroutines.flow.Flow

interface HistoryRepository {
    fun observeHistory(): Flow<List<HistoryEntry>>
    suspend fun getEntry(videoId: String): HistoryEntry?
    suspend fun recent(limit: Int): List<HistoryEntry>
    suspend fun saveProgress(video: VideoInfo, positionMs: Long, mode: PlaybackMode)
    suspend fun remove(videoId: String)
    suspend fun clear()
}
