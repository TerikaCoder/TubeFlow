package com.tubeflow.app.data.repository

import androidx.room.withTransaction
import com.tubeflow.app.data.database.TubeFlowDatabase
import com.tubeflow.app.data.database.entity.PlaylistEntity
import com.tubeflow.app.data.database.entity.PlaylistVideoEntity
import com.tubeflow.app.domain.model.PlaylistInfo
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.repository.PlaylistRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PlaylistRepositoryImpl(private val database: TubeFlowDatabase) : PlaylistRepository {
    private val dao = database.playlistDao()

    override fun observePlaylists(): Flow<List<PlaylistInfo>> =
        dao.observePlaylists().map { list ->
            list.map { entity ->
                PlaylistInfo(
                    id = entity.playlistId,
                    title = entity.title,
                    uploader = entity.uploader,
                    description = entity.description,
                    thumbnailUrl = entity.thumbnailUrl,
                    webpageUrl = entity.webpageUrl,
                    videoCount = entity.videoCount,
                    entries = emptyList()
                )
            }
        }

    override fun observeVideos(playlistId: String): Flow<List<VideoInfo>> =
        dao.observeVideos(playlistId).map { list -> list.map { it.toDomain() } }

    override suspend fun savePlaylist(playlist: PlaylistInfo) {
        val id = playlist.id?.takeIf { it.isNotBlank() }
            ?: playlist.webpageUrl.hashCode().toString()
        database.withTransaction {
            dao.upsertPlaylist(
                PlaylistEntity(
                    playlistId = id,
                    title = playlist.title,
                    uploader = playlist.uploader,
                    description = playlist.description,
                    thumbnailUrl = playlist.thumbnailUrl,
                    webpageUrl = playlist.webpageUrl,
                    videoCount = playlist.videoCount.coerceAtLeast(playlist.entries.size),
                    lastOpenedAt = System.currentTimeMillis()
                )
            )
            dao.deleteVideos(id)
            dao.insertVideos(
                playlist.entries.mapIndexed { index, video ->
                    PlaylistVideoEntity(
                        playlistId = id,
                        videoId = video.id.ifBlank { "${video.webpageUrl}-$index" },
                        position = index,
                        title = video.title,
                        channel = video.channel,
                        thumbnailUrl = video.thumbnailUrl,
                        durationSeconds = video.durationSeconds,
                        webpageUrl = video.webpageUrl
                    )
                }
            )
        }
    }

    override suspend fun getVideos(playlistId: String): List<VideoInfo> =
        dao.getVideos(playlistId).map { it.toDomain() }

    override suspend fun deletePlaylist(playlistId: String) = dao.deletePlaylist(playlistId)
}

private fun PlaylistVideoEntity.toDomain(): VideoInfo = VideoInfo(
    id = videoId,
    title = title,
    channel = channel,
    thumbnailUrl = thumbnailUrl,
    durationSeconds = durationSeconds,
    webpageUrl = webpageUrl,
    playlistId = playlistId,
    playlistIndex = position + 1
)
