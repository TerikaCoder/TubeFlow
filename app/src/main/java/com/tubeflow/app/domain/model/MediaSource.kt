package com.tubeflow.app.domain.model

enum class MediaProtocol {
    PROGRESSIVE,
    HLS,
    DASH,
    UNKNOWN
}

enum class MediaKind {
    MUXED,
    VIDEO_ONLY,
    AUDIO_ONLY
}

/**
 * A single playable media stream discovered by yt-dlp. Header values may include
 * an authenticated Cookie header for playback; they are never logged.
 */
data class MediaSource(
    val id: String,
    val url: String,
    val protocol: MediaProtocol,
    val kind: MediaKind,
    val mimeType: String,
    val container: String? = null,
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
)

enum class PlaybackMode {
    VIDEO,
    AUDIO
}

/**
 * A resolved playback selection. When [primary] is video-only, [audioTracks] holds
 * one or more audio-only streams to merge with it. Alternate language audio tracks
 * are included after the primary audio track.
 */
data class MediaSelection(
    val primary: MediaSource,
    val audioTracks: List<MediaSource> = emptyList(),
    val availableHeights: List<Int> = emptyList(),
    val selectedHeight: Int? = null,
    val mode: PlaybackMode = PlaybackMode.VIDEO
)

data class ResolvedMedia(
    val video: VideoInfo,
    val sources: List<MediaSource>,
    val selection: MediaSelection
)
