package com.tubeflow.app.domain.repository

import com.tubeflow.app.domain.model.PlaylistInfo
import com.tubeflow.app.domain.model.VideoInfo
import kotlinx.coroutines.flow.Flow

interface PlaylistRepository {
    fun observePlaylists(): Flow<List<PlaylistInfo>>
    fun observeVideos(playlistId: String): Flow<List<VideoInfo>>
    suspend fun savePlaylist(playlist: PlaylistInfo)
    suspend fun getVideos(playlistId: String): List<VideoInfo>
    suspend fun deletePlaylist(playlistId: String)
}
