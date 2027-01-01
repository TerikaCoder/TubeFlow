package com.tubeflow.app.playback

import com.tubeflow.app.domain.model.MediaKind
import com.tubeflow.app.domain.model.MediaProtocol
import com.tubeflow.app.domain.model.MediaSource
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.ResolvedMedia
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Serialisable description of a single media stream. Headers can contain authenticated
 * request data, so this object is never logged or shown in the UI.
 */
@Serializable
data class PlaybackStream(
    val id: String,
    val url: String,
    val protocol: String,
    val kind: String,
    val mimeType: String,
    val headers: Map<String, String> = emptyMap()
) {
    companion object {
        fun from(source: MediaSource): PlaybackStream = PlaybackStream(
            id = source.id,
            url = source.url,
            protocol = source.protocol.name,
            kind = source.kind.name,
            mimeType = source.mimeType,
            headers = source.headers
        )
    }
}

@Serializable
data class PlaybackPayload(
    val token: String,
    val videoId: String,
    val title: String,
    val channel: String? = null,
    val channelId: String? = null,
    val channelUrl: String? = null,
    val channelAvatarUrl: String? = null,
    val channelSubscriberText: String? = null,
    val channelSubscriberCount: Long? = null,
    val thumbnailUrl: String? = null,
    val webpageUrl: String,
    val durationSeconds: Long? = null,
    val description: String? = null,
    val selectedHeight: Int? = null,
    val offlineTaskId: String? = null,
    val isShort: Boolean = false,
    val mode: String = PlaybackMode.VIDEO.name,
    val primary: PlaybackStream,
    val audioTracks: List<PlaybackStream> = emptyList()
) {
    val playbackMode: PlaybackMode
        get() = runCatching { PlaybackMode.valueOf(mode) }.getOrDefault(PlaybackMode.VIDEO)

    companion object {
        fun fromResolved(
            resolved: ResolvedMedia,
            token: String,
            isShort: Boolean = false
        ): PlaybackPayload {
            val selection = resolved.selection
            val primary = selection.primary
            val extras = selection.audioTracks.filter { candidate ->
                candidate.url != primary.url && candidate.id != primary.id
            }
            return PlaybackPayload(
                token = token,
                videoId = resolved.video.id.ifBlank { resolved.video.webpageUrl },
                title = resolved.video.title,
                channel = resolved.video.channel,
                channelId = resolved.video.channelId,
                channelUrl = resolved.video.channelUrl,
                channelAvatarUrl = resolved.video.channelAvatarUrl,
                channelSubscriberText = resolved.video.channelSubscriberText,
                channelSubscriberCount = resolved.video.channelSubscriberCount,
                thumbnailUrl = resolved.video.thumbnailUrl,
                webpageUrl = resolved.video.webpageUrl,
                durationSeconds = resolved.video.durationSeconds,
                description = resolved.video.description,
                selectedHeight = selection.selectedHeight,
                isShort = isShort || resolved.video.webpageUrl.contains("/shorts/", ignoreCase = true),
                mode = selection.mode.name,
                primary = PlaybackStream.from(primary),
                audioTracks = extras.map { PlaybackStream.from(it) }
            )
        }
    }
}

object PlaybackPayloadCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(payload: PlaybackPayload): String = json.encodeToString(payload)

    fun decode(raw: String?): PlaybackPayload? {
        if (raw.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<PlaybackPayload>(raw) }.getOrNull()
    }

    fun protocolOf(stream: PlaybackStream): MediaProtocol =
        runCatching { MediaProtocol.valueOf(stream.protocol) }.getOrDefault(MediaProtocol.PROGRESSIVE)

    fun kindOf(stream: PlaybackStream): MediaKind =
        runCatching { MediaKind.valueOf(stream.kind) }.getOrDefault(MediaKind.MUXED)

    const val EXTRA_KEY_PAYLOAD = "tubeflow.playback.payload"
}
