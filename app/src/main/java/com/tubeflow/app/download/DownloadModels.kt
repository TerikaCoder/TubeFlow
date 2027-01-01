package com.tubeflow.app.download

import com.tubeflow.app.domain.model.MediaKind
import com.tubeflow.app.domain.model.MediaProtocol
import com.tubeflow.app.domain.model.MediaSource
import kotlinx.serialization.Serializable

@Serializable
enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

/**
 * One downloadable media selection. A video download pairs a video-only stream with a
 * separate audio stream (ExoPlayer merges them at playback time), or uses a muxed stream
 * when that is all the extractor returned. Audio-only downloads keep a single stream.
 */
data class DownloadOption(
    val id: String,
    val label: String,
    val qualityLabel: String,
    val primary: MediaSource,
    val audioSource: MediaSource? = null,
    val audioOnly: Boolean = false,
    val estimatedBytes: Long = 0L
)

@Serializable
data class DownloadTask(
    val id: String,
    val videoId: String = "",
    val title: String = "Untitled",
    val channel: String? = null,
    val channelId: String? = null,
    val channelUrl: String? = null,
    val thumbnailUrl: String? = null,
    val thumbnailPath: String? = null,
    val description: String? = null,
    val webpageUrl: String = "",
    val filePath: String? = null,
    val audioFilePath: String? = null,
    val qualityLabel: String = "Video",
    val audioOnly: Boolean = false,
    val primaryMimeType: String = "video/mp4",
    val audioMimeType: String? = null,
    val durationSeconds: Long? = null,
    val sizeBytes: Long = 0L,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Double = 0.0,
    val etaSeconds: Long? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val error: String? = null,
    val createdAt: Long = 0L
)

object DownloadOptionsBuilder {

    fun build(sources: List<MediaSource>): List<DownloadOption> {
        val progressive = sources.filter {
            !it.drmProtected &&
                it.url.startsWith("http") &&
                it.protocol == MediaProtocol.PROGRESSIVE
        }
        if (progressive.isEmpty()) return emptyList()

        val videoOnly = progressive.filter {
            it.kind == MediaKind.VIDEO_ONLY && (it.height ?: 0) > 0
        }
        val muxed = progressive.filter {
            it.kind == MediaKind.MUXED && (it.height ?: 0) > 0
        }
        val audioOnly = progressive.filter { it.kind == MediaKind.AUDIO_ONLY }

        val bestAudio = pickAudio(audioOnly, preferMp4 = true)
        val options = ArrayList<DownloadOption>()

        val heights = (videoOnly.mapNotNull { it.height } + muxed.mapNotNull { it.height })
            .distinct()
            .sortedDescending()
        for (height in heights) {
            val heightAudio = bestAudio
            val videoSource = videoOnly.filter { it.height == height }
                .sortedWith(videoComparator)
                .firstOrNull()
            if (videoSource != null && heightAudio != null) {
                val estimated = (videoSource.fileSizeBytes ?: 0L) + (heightAudio.fileSizeBytes ?: 0L)
                options.add(
                    DownloadOption(
                        id = "${height}p",
                        label = "${height}p",
                        qualityLabel = "${height}p",
                        primary = videoSource,
                        audioSource = heightAudio,
                        audioOnly = false,
                        estimatedBytes = estimated
                    )
                )
                continue
            }
            val muxedSource = muxed.filter { it.height == height }
                .sortedWith(muxedComparator)
                .firstOrNull()
            if (muxedSource != null) {
                options.add(
                    DownloadOption(
                        id = "${height}p",
                        label = "${height}p",
                        qualityLabel = "${height}p",
                        primary = muxedSource,
                        audioSource = null,
                        audioOnly = false,
                        estimatedBytes = muxedSource.fileSizeBytes ?: 0L
                    )
                )
            }
        }

        val audio = pickAudio(audioOnly, preferMp4 = true)
        if (audio != null) {
            options.add(
                DownloadOption(
                    id = "audio",
                    label = "Audio only",
                    qualityLabel = "Audio",
                    primary = audio,
                    audioSource = null,
                    audioOnly = true,
                    estimatedBytes = audio.fileSizeBytes ?: 0L
                )
            )
        }
        return options
    }

    private fun pickAudio(audio: List<MediaSource>, preferMp4: Boolean): MediaSource? {
        if (audio.isEmpty()) return null
        return audio.sortedWith(
            compareByDescending<MediaSource> { source ->
                preferMp4 && isMp4Audio(source)
            }.thenByDescending { it.audioBitrateKbps ?: it.totalBitrateKbps ?: 0.0 }
        ).firstOrNull()
    }

    private fun isMp4Audio(source: MediaSource): Boolean {
        val container = (source.container ?: "").lowercase()
        val mime = source.mimeType.lowercase()
        val codec = (source.audioCodec ?: "").lowercase()
        return container == "m4a" || container == "mp4" ||
            mime.contains("audio/mp4") ||
            codec.startsWith("mp4a") || codec.startsWith("aac")
    }

    private fun isMp4Video(source: MediaSource): Boolean {
        val container = (source.container ?: "").lowercase()
        val codec = (source.videoCodec ?: "").lowercase()
        return container == "mp4" || container == "m4v" ||
            codec.startsWith("avc") || codec.startsWith("h264")
    }

    private val videoComparator: Comparator<MediaSource> =
        compareByDescending<MediaSource> { isMp4Video(it) }
            .thenByDescending { it.videoBitrateKbps ?: it.totalBitrateKbps ?: 0.0 }
            .thenByDescending { it.fps ?: 0.0 }
            .thenByDescending { it.fileSizeBytes ?: 0L }

    private val muxedComparator: Comparator<MediaSource> =
        compareByDescending<MediaSource> { isMp4Video(it) }
            .thenByDescending { it.totalBitrateKbps ?: 0.0 }
            .thenByDescending { it.fps ?: 0.0 }
}

/**
 * Small in-memory cache so a minimized playback session can reopen the download chooser
 * with the same stream options that yt-dlp returned without extracting the video again.
 */
object DownloadOptionsCache {
    private const val MAX_ENTRIES = 8

    private val entries = object : LinkedHashMap<String, List<DownloadOption>>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<DownloadOption>>?
        ): Boolean = size > MAX_ENTRIES
    }

    @Synchronized
    fun put(token: String, options: List<DownloadOption>) {
        if (token.isBlank()) return
        entries[token] = options
    }

    @Synchronized
    fun get(token: String?): List<DownloadOption> {
        if (token.isNullOrBlank()) return emptyList()
        return entries[token].orEmpty()
    }
}
