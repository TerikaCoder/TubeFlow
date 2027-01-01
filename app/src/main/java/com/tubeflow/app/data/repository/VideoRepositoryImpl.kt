package com.tubeflow.app.data.repository

import com.tubeflow.app.data.extraction.FormatSelector
import com.tubeflow.app.data.extraction.YtDlpClient
import com.tubeflow.app.data.settings.SettingsRepository
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.ResolvedMedia
import com.tubeflow.app.domain.repository.VideoRepository
import com.tubeflow.app.domain.util.normalizeVideoUrl
import com.tubeflow.app.domain.model.toResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class VideoRepositoryImpl(
    private val client: YtDlpClient,
    private val settingsRepository: SettingsRepository
) : VideoRepository {

    private fun cookieFile(): String? = settingsRepository.current().cookieFilePath
    private fun jsRuntime(): String? = settingsRepository.current().jsRuntimePath.ifBlank { null }

    override suspend fun search(query: String, limit: Int, offset: Int) = withContext(Dispatchers.IO) {
        client.search(query, limit, offset, cookieFile(), jsRuntime()).toResult()
    }

    override suspend fun getRelated(videoId: String, limit: Int, offset: Int) = withContext(Dispatchers.IO) {
        client.related(videoId, limit, offset, cookieFile(), jsRuntime()).toResult()
    }

    override suspend fun getShorts(limit: Int, queries: List<String>) = withContext(Dispatchers.IO) {
        client.shorts(limit, queries, cookieFile(), jsRuntime()).toResult()
    }

    override suspend fun getChannel(
        channelId: String?,
        channelUrl: String?,
        channelName: String?,
        offset: Int,
        limit: Int
    ) = withContext(Dispatchers.IO) {
        client.channel(
            channelId = channelId?.ifBlank { null },
            channelUrl = channelUrl?.ifBlank { null },
            channelName = channelName?.ifBlank { null },
            offset = offset,
            limit = limit,
            cookieFile = cookieFile(),
            jsRuntime = jsRuntime()
        ).toResult()
    }

    override suspend fun getVideo(urlOrId: String) = withContext(Dispatchers.IO) {
        client.getVideo(normalizeVideoUrl(urlOrId), cookieFile(), jsRuntime())
            .toResult()
            .map { it.first }
    }

    override suspend fun getComments(videoId: String, limit: Int) = withContext(Dispatchers.IO) {
        client.comments(videoId, limit, cookieFile(), jsRuntime()).toResult()
    }

    override suspend fun getPlaylist(url: String) = withContext(Dispatchers.IO) {
        client.getPlaylist(normalizeVideoUrl(url), cookieFile(), jsRuntime()).toResult()
    }

    override suspend fun resolveMedia(
        videoUrl: String,
        mode: PlaybackMode,
        preferredHeight: Int?
    ): Result<ResolvedMedia> = withContext(Dispatchers.IO) {
        client.getVideo(normalizeVideoUrl(videoUrl), cookieFile(), jsRuntime())
            .toResult()
            .mapCatching { (video, sources) ->
                val selection = FormatSelector.select(sources, mode, preferredHeight)
                ResolvedMedia(video = video, sources = sources, selection = selection)
            }
    }
}
