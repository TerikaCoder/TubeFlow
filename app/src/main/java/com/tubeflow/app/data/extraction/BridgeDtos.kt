package com.tubeflow.app.data.extraction

import com.tubeflow.app.domain.model.ChannelInfo
import com.tubeflow.app.domain.model.ChannelPage
import com.tubeflow.app.domain.model.CommentInfo
import com.tubeflow.app.domain.model.CookieValidationResult
import com.tubeflow.app.domain.model.MediaKind
import com.tubeflow.app.domain.model.MediaProtocol
import com.tubeflow.app.domain.model.MediaSource
import com.tubeflow.app.domain.model.PlaylistInfo
import com.tubeflow.app.domain.model.RuntimeStatus
import com.tubeflow.app.domain.model.VideoInfo
import kotlinx.serialization.Serializable

@Serializable
data class BridgeRequest(
    val query: String? = null,
    val url: String? = null,
    val videoId: String? = null,
    val channelId: String? = null,
    val channelUrl: String? = null,
    val channelName: String? = null,
    val queries: List<String> = emptyList(),
    val limit: Int = 20,
    val offset: Int = 0,
    val cookieFile: String? = null,
    val jsRuntime: String? = null
)

@Serializable
data class BridgeErrorDto(
    val code: String = "EXTRACTION_FAILED",
    val message: String = "The extraction engine failed."
)

@Serializable
data class VideoDto(
    val id: String = "",
    val title: String = "Untitled",
    val channel: String? = null,
    val channelId: String? = null,
    val channelUrl: String? = null,
    val channelAvatarUrl: String? = null,
    val channelSubscriberText: String? = null,
    val channelSubscriberCount: Long? = null,
    val description: String? = null,
    val durationSeconds: Long? = null,
    val viewCount: Long? = null,
    val likeCount: Long? = null,
    val commentCount: Long? = null,
    val uploadDate: String? = null,
    val thumbnailUrl: String? = null,
    val webpageUrl: String = "",
    val isLive: Boolean = false,
    val playlistId: String? = null,
    val playlistIndex: Int? = null
) {
    fun toDomain(): VideoInfo = VideoInfo(
        id = id,
        title = title,
        channel = channel,
        channelId = channelId,
        channelUrl = channelUrl,
        channelAvatarUrl = channelAvatarUrl,
        channelSubscriberText = channelSubscriberText,
        channelSubscriberCount = channelSubscriberCount,
        description = description,
        durationSeconds = durationSeconds,
        viewCount = viewCount,
        likeCount = likeCount,
        commentCount = commentCount,
        uploadDate = uploadDate,
        thumbnailUrl = thumbnailUrl,
        webpageUrl = webpageUrl.ifBlank { if (id.isNotBlank()) "https://www.youtube.com/watch?v=$id" else "" },
        isLive = isLive,
        playlistId = playlistId,
        playlistIndex = playlistIndex
    )
}

@Serializable
data class SourceDto(
    val id: String = "",
    val url: String,
    val protocol: String = "UNKNOWN",
    val mimeType: String = "video/mp4",
    val container: String? = null,
    val kind: String = "MUXED",
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Double? = null,
    val totalBitrateKbps: Double? = null,
    val audioBitrateKbps: Double? = null,
    val videoBitrateKbps: Double? = null,
    val fileSizeBytes: Long? = null,
    val formatNote: String? = null,
    val language: String? = null,
    val audioChannels: Int? = null,
    val headers: Map<String, String> = emptyMap(),
    val drmProtected: Boolean = false
) {
    fun toDomain(): MediaSource = MediaSource(
        id = id.ifBlank { url.hashCode().toString() },
        url = url,
        protocol = runCatching { MediaProtocol.valueOf(protocol) }.getOrDefault(MediaProtocol.UNKNOWN),
        kind = runCatching { MediaKind.valueOf(kind) }.getOrDefault(MediaKind.MUXED),
        mimeType = mimeType,
        container = container,
        videoCodec = videoCodec,
        audioCodec = audioCodec,
        width = width,
        height = height,
        fps = fps,
        totalBitrateKbps = totalBitrateKbps,
        audioBitrateKbps = audioBitrateKbps,
        videoBitrateKbps = videoBitrateKbps,
        fileSizeBytes = fileSizeBytes,
        formatNote = formatNote,
        language = language,
        audioChannels = audioChannels,
        headers = headers,
        drmProtected = drmProtected
    )
}

@Serializable
data class SearchDataDto(
    val query: String = "",
    val videos: List<VideoDto> = emptyList(),
    val offset: Int = 0,
    val hasMore: Boolean = false
)

@Serializable
data class ChannelDataDto(
    val id: String? = null,
    val title: String? = null,
    val handle: String? = null,
    val description: String? = null,
    val subscriberCount: Long? = null,
    val subscriberText: String? = null,
    val videoCount: Long? = null,
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val channelUrl: String? = null,
    val videos: List<VideoDto> = emptyList(),
    val offset: Int = 0,
    val nextOffset: Int = 0,
    val hasMore: Boolean = false
) {
    fun toDomain(): ChannelPage = ChannelPage(
        channel = ChannelInfo(
            id = id,
            title = title.orEmpty(),
            handle = handle,
            description = description,
            subscriberCount = subscriberCount,
            subscriberText = subscriberText,
            videoCount = videoCount,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            channelUrl = channelUrl
        ),
        videos = videos.map { it.toDomain() }.filter { it.id.isNotBlank() },
        nextOffset = nextOffset,
        hasMore = hasMore
    )
}

@Serializable
data class CommentDto(
    val id: String = "",
    val author: String = "Unknown",
    val text: String = "",
    val likeCount: Long? = null,
    val publishedTime: String? = null,
    val isReply: Boolean = false,
    val isUploader: Boolean = false,
    val isPinned: Boolean = false
) {
    fun toDomain(): CommentInfo = CommentInfo(
        id = id,
        author = author,
        text = text,
        likeCount = likeCount,
        publishedTime = publishedTime,
        isReply = isReply,
        isUploader = isUploader,
        isPinned = isPinned
    )
}

@Serializable
data class CommentsDataDto(
    val videoId: String = "",
    val comments: List<CommentDto> = emptyList()
)

@Serializable
data class ShortsDataDto(
    val videos: List<VideoDto> = emptyList()
)

@Serializable
data class RelatedDataDto(
    val videoId: String = "",
    val videos: List<VideoDto> = emptyList()
)

@Serializable
data class VideoDataDto(
    val video: VideoDto,
    val sources: List<SourceDto> = emptyList()
)

@Serializable
data class PlaylistDataDto(
    val id: String? = null,
    val title: String = "Playlist",
    val uploader: String? = null,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val webpageUrl: String = "",
    val videoCount: Int = 0,
    val entries: List<VideoDto> = emptyList()
) {
    fun toDomain(): PlaylistInfo = PlaylistInfo(
        id = id,
        title = title,
        uploader = uploader,
        description = description,
        thumbnailUrl = thumbnailUrl,
        webpageUrl = webpageUrl,
        videoCount = videoCount,
        entries = entries.map { it.toDomain() }
    )
}

@Serializable
data class RuntimeDataDto(
    val pythonVersion: String = "unknown",
    val ytDlpVersion: String = "unknown",
    val ejsVersion: String? = null,
    val jsRuntimePath: String = "",
    val jsRuntimeAvailable: Boolean = false,
    val jsRuntimeName: String? = null,
    val jsRuntimeVersion: String? = null,
    val jsRuntimeError: String? = null,
    val cookieFilePresent: Boolean = false
) {
    fun toDomain(): RuntimeStatus = RuntimeStatus(
        pythonVersion = pythonVersion,
        ytDlpVersion = ytDlpVersion,
        ejsVersion = ejsVersion,
        jsRuntimePath = jsRuntimePath,
        jsRuntimeAvailable = jsRuntimeAvailable,
        jsRuntimeName = jsRuntimeName,
        jsRuntimeVersion = jsRuntimeVersion,
        jsRuntimeError = jsRuntimeError,
        cookieFilePresent = cookieFilePresent
    )
}

@Serializable
data class CookieDataDto(
    val valid: Boolean = false,
    val cookieCount: Int = 0,
    val expiredCount: Int = 0,
    val hasLoginCookie: Boolean = false,
    val domainCount: Int = 0,
    val message: String = ""
) {
    fun toDomain(): CookieValidationResult = CookieValidationResult(
        valid = valid,
        cookieCount = cookieCount,
        expiredCount = expiredCount,
        hasLoginCookie = hasLoginCookie,
        domainCount = domainCount,
        message = message
    )
}
