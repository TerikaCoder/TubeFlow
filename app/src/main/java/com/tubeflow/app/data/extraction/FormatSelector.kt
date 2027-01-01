package com.tubeflow.app.data.extraction

import com.tubeflow.app.domain.model.ExtractionException
import com.tubeflow.app.domain.model.MediaKind
import com.tubeflow.app.domain.model.MediaProtocol
import com.tubeflow.app.domain.model.MediaSelection
import com.tubeflow.app.domain.model.MediaSource
import com.tubeflow.app.domain.model.PlaybackMode

/**
 * Deterministic, ExoPlayer-friendly format selection on top of the raw yt-dlp
 * format list. Produces progressive/HLS/DASH streams and merges a separate
 * video-only stream with its primary audio stream when adaptive formats are used.
 */
object FormatSelector {

    /** Auto quality is capped to a widely supported height for reliable device decoding. */
    const val AUTO_MAX_HEIGHT = 1080

    fun select(
        sources: List<MediaSource>,
        mode: PlaybackMode,
        preferredHeight: Int?
    ): MediaSelection {
        val usable = sources.filter { it.url.isNotBlank() && it.protocol != MediaProtocol.UNKNOWN }
        val playable = usable.filter { !it.drmProtected }
        if (playable.isEmpty()) {
            if (sources.any { it.drmProtected }) {
                throw ExtractionException(
                    "DRM_PROTECTED",
                    "This content is DRM protected and cannot be played."
                )
            }
            throw ExtractionException(
                "NO_PLAYABLE_FORMAT",
                "No compatible playable format was found for this video."
            )
        }
        return if (mode == PlaybackMode.AUDIO) {
            selectAudio(playable)
        } else {
            selectVideo(playable, preferredHeight)
        }
    }

    private fun selectVideo(playable: List<MediaSource>, preferredHeight: Int?): MediaSelection {
        val audioOnly = playable.filter { it.kind == MediaKind.AUDIO_ONLY }
        val videoOnly = playable.filter { it.kind == MediaKind.VIDEO_ONLY }
        val muxed = playable.filter { it.kind == MediaKind.MUXED }

        val videoOnlyHeights = videoOnly.mapNotNull { it.height }.filter { it > 0 }.distinct().sortedDescending()
        val muxedHeights = muxed.mapNotNull { it.height }.filter { it > 0 }.distinct().sortedDescending()
        val availableHeights = (videoOnlyHeights + muxedHeights).distinct().sortedDescending()

        val targetHeight: Int? = when {
            availableHeights.isNotEmpty() -> chooseHeight(availableHeights, preferredHeight)
            else -> null
        }

        val bestVideo = videoOnly
            .filter { targetHeight == null || it.height == targetHeight }
            .sortedWith(videoComparator)
            .firstOrNull()
            ?: videoOnly.sortedWith(videoComparator).firstOrNull()
        val bestAudio = audioOnly.sortedWith(audioComparator).firstOrNull()
        val bestMuxed = muxed
            .filter { targetHeight == null || it.height == targetHeight || it.height == null }
            .sortedWith(muxedComparator)
            .firstOrNull()
            ?: muxed.sortedWith(muxedComparator).firstOrNull()

        val chosenHeight = targetHeight ?: bestVideo?.height ?: bestMuxed?.height

        // Prefer merging a video-only stream with the primary audio stream. Only the single
        // primary audio source is merged so ExoPlayer always has one clear audio track.
        if (bestVideo != null && bestAudio != null) {
            return MediaSelection(
                primary = bestVideo,
                audioTracks = listOf(bestAudio),
                availableHeights = availableHeights.ifEmpty { listOfNotNull(chosenHeight) },
                selectedHeight = chosenHeight,
                mode = PlaybackMode.VIDEO
            )
        }
        // No separate audio stream: prefer a muxed stream (which already carries audio) over
        // a silent video-only stream, even if that means using a lower resolution.
        if (bestMuxed != null) {
            return MediaSelection(
                primary = bestMuxed,
                audioTracks = emptyList(),
                availableHeights = availableHeights.ifEmpty { listOfNotNull(bestMuxed.height) },
                selectedHeight = bestMuxed.height ?: chosenHeight,
                mode = PlaybackMode.VIDEO
            )
        }
        if (bestVideo != null) {
            // Last-resort video-only fallback when the extractor returned no audio at all.
            return MediaSelection(
                primary = bestVideo,
                audioTracks = emptyList(),
                availableHeights = availableHeights.ifEmpty { listOfNotNull(chosenHeight) },
                selectedHeight = chosenHeight,
                mode = PlaybackMode.VIDEO
            )
        }
        val audioFallback = bestAudio
        if (audioFallback != null) {
            return MediaSelection(
                primary = audioFallback,
                audioTracks = emptyList(),
                availableHeights = emptyList(),
                selectedHeight = null,
                mode = PlaybackMode.VIDEO
            )
        }
        throw ExtractionException(
            "NO_VIDEO_FORMAT",
            "No video format is available for this media. Try audio-only mode."
        )
    }

    private fun selectAudio(playable: List<MediaSource>): MediaSelection {
        val audioOnly = playable.filter { it.kind == MediaKind.AUDIO_ONLY }
        val muxed = playable.filter { it.kind == MediaKind.MUXED }
        val primary = audioOnly.sortedWith(audioComparator).firstOrNull()
            ?: muxed.sortedWith(muxedComparator).firstOrNull()
            ?: throw ExtractionException(
                "NO_AUDIO_FORMAT",
                "No audio format is available for this media."
            )
        return MediaSelection(
            primary = primary,
            audioTracks = emptyList(),
            availableHeights = emptyList(),
            selectedHeight = null,
            mode = PlaybackMode.AUDIO
        )
    }

    private fun chooseHeight(availableDesc: List<Int>, preferred: Int?): Int {
        if (preferred == null || preferred <= 0) {
            return availableDesc.firstOrNull { it <= AUTO_MAX_HEIGHT } ?: availableDesc.last()
        }
        return availableDesc.firstOrNull { it <= preferred } ?: availableDesc.last()
    }

    private val videoComparator: Comparator<MediaSource> =
        compareByDescending<MediaSource> { it.fps ?: 0.0 }
            .thenByDescending { videoCodecRank(it) }
            .thenByDescending { containerRank(it) }
            .thenByDescending { protocolRank(it) }
            .thenByDescending { it.videoBitrateKbps ?: it.totalBitrateKbps ?: 0.0 }
            .thenByDescending { it.fileSizeBytes ?: 0L }

    private val muxedComparator: Comparator<MediaSource> =
        compareByDescending<MediaSource> { protocolRank(it) }
            .thenByDescending { videoCodecRank(it) }
            .thenByDescending { containerRank(it) }
            .thenByDescending { audioCodecRank(it) }
            .thenByDescending { it.totalBitrateKbps ?: 0.0 }

    private val audioComparator: Comparator<MediaSource> =
        compareByDescending<MediaSource> { audioCodecRank(it) }
            .thenByDescending { protocolRank(it) }
            .thenByDescending { it.audioBitrateKbps ?: it.totalBitrateKbps ?: 0.0 }
            .thenByDescending { it.fileSizeBytes ?: 0L }

    private fun protocolRank(source: MediaSource): Int = when (source.protocol) {
        MediaProtocol.PROGRESSIVE -> 4
        MediaProtocol.HLS -> 3
        MediaProtocol.DASH -> 2
        MediaProtocol.UNKNOWN -> 0
    }

    private fun videoCodecRank(source: MediaSource): Int {
        val codec = (source.videoCodec ?: "").lowercase()
        return when {
            codec.startsWith("avc") || codec.startsWith("h264") -> 5
            codec.startsWith("hev") || codec.startsWith("hvc") || codec.startsWith("h265") -> 4
            codec.startsWith("vp9") || codec.startsWith("vp09") -> 3
            codec.startsWith("av01") || codec.startsWith("av1") -> 2
            codec.isNotEmpty() -> 1
            else -> 0
        }
    }

    private fun audioCodecRank(source: MediaSource): Int {
        val codec = (source.audioCodec ?: "").lowercase()
        val ext = (source.container ?: "").lowercase()
        return when {
            codec.startsWith("mp4a") || codec.startsWith("aac") || ext == "m4a" || ext == "mp4" -> 5
            codec.startsWith("opus") || ext == "webm" -> 4
            codec.startsWith("vorbis") -> 3
            codec.isNotEmpty() -> 2
            else -> 0
        }
    }

    private fun containerRank(source: MediaSource): Int {
        val ext = (source.container ?: "").lowercase()
        return when (ext) {
            "mp4", "m4a", "m4v" -> 4
            "webm" -> 3
            else -> 1
        }
    }
}
