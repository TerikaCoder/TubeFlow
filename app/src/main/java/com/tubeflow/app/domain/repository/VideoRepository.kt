package com.tubeflow.app.domain.repository

import com.tubeflow.app.domain.model.ChannelPage
import com.tubeflow.app.domain.model.CommentInfo
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.PlaylistInfo
import com.tubeflow.app.domain.model.ResolvedMedia
import com.tubeflow.app.domain.model.SearchResult
import com.tubeflow.app.domain.model.VideoInfo

interface VideoRepository {
    suspend fun search(query: String, limit: Int, offset: Int = 0): Result<SearchResult>
    suspend fun getRelated(videoId: String, limit: Int = 20, offset: Int = 0): Result<List<VideoInfo>>
    suspend fun getShorts(limit: Int, queries: List<String> = emptyList()): Result<List<VideoInfo>>
    suspend fun getChannel(
        channelId: String?,
        channelUrl: String?,
        channelName: String?,
        offset: Int = 0,
        limit: Int = 20
    ): Result<ChannelPage>
    suspend fun getVideo(urlOrId: String): Result<VideoInfo>
    suspend fun getComments(videoId: String, limit: Int = 20): Result<List<CommentInfo>>
    suspend fun getPlaylist(url: String): Result<PlaylistInfo>
    suspend fun resolveMedia(
        videoUrl: String,
        mode: PlaybackMode,
        preferredHeight: Int?
    ): Result<ResolvedMedia>
}
