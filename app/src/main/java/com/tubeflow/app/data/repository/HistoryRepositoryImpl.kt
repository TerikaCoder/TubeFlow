package com.tubeflow.app.data.repository

import com.tubeflow.app.data.database.dao.HistoryDao
import com.tubeflow.app.data.database.entity.HistoryEntity
import com.tubeflow.app.domain.model.HistoryEntry
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.repository.HistoryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class HistoryRepositoryImpl(private val dao: HistoryDao) : HistoryRepository {

    override fun observeHistory(): Flow<List<HistoryEntry>> =
        dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun getEntry(videoId: String): HistoryEntry? = dao.getById(videoId)?.toDomain()

    override suspend fun recent(limit: Int): List<HistoryEntry> =
        dao.recent(limit.coerceIn(1, 100)).map { it.toDomain() }

    override suspend fun saveProgress(video: VideoInfo, positionMs: Long, mode: PlaybackMode) {
        val now = System.currentTimeMillis()
        val safePosition = positionMs.coerceAtLeast(0L)
        val updated = dao.updatePosition(video.id, safePosition, now)
        if (updated == 0) {
            dao.upsert(
                HistoryEntity(
                    videoId = video.id,
                    title = video.title,
                    channel = video.channel,
                    thumbnailUrl = video.thumbnailUrl,
                    webpageUrl = video.webpageUrl,
                    durationSeconds = video.durationSeconds,
                    positionMs = safePosition,
                    lastWatchedAt = now,
                    playbackMode = mode.name,
                    sourceUrl = null
                )
            )
        } else {
            dao.updatePlaybackMode(video.id, mode.name, now)
        }
    }

    override suspend fun remove(videoId: String) = dao.deleteById(videoId)

    override suspend fun clear() = dao.clear()
}

private fun HistoryEntity.toDomain(): HistoryEntry = HistoryEntry(
    videoId = videoId,
    title = title,
    channel = channel,
    thumbnailUrl = thumbnailUrl,
    webpageUrl = webpageUrl,
    durationSeconds = durationSeconds,
    positionMs = positionMs,
    lastWatchedAt = lastWatchedAt,
    mode = runCatching { PlaybackMode.valueOf(playbackMode) }.getOrDefault(PlaybackMode.VIDEO)
)
