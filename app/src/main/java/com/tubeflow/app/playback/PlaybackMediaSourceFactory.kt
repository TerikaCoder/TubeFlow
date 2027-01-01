package com.tubeflow.app.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory

/**
 * Builds ExoPlayer media sources from the [PlaybackPayload] attached to a [MediaItem]'s
 * metadata extras. Supports progressive HTTP streams, HLS, DASH, and merging separate
 * video-only/audio-only adaptive streams, including alternate audio tracks.
 */
@OptIn(UnstableApi::class)
class PlaybackMediaSourceFactory(private val context: Context) : MediaSource.Factory {

    override fun setDrmSessionManagerProvider(
        drmSessionManagerProvider: androidx.media3.exoplayer.drm.DrmSessionManagerProvider
    ): MediaSource.Factory = this

    override fun setLoadErrorHandlingPolicy(
        loadErrorHandlingPolicy: LoadErrorHandlingPolicy
    ): MediaSource.Factory = this

    override fun getSupportedTypes(): IntArray = intArrayOf(
        C.CONTENT_TYPE_OTHER,
        C.CONTENT_TYPE_HLS,
        C.CONTENT_TYPE_DASH,
        C.CONTENT_TYPE_SS,
        C.CONTENT_TYPE_RTSP
    )

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val payload = PlaybackPayloadCodec.decode(
            mediaItem.mediaMetadata.extras?.getString(PlaybackPayloadCodec.EXTRA_KEY_PAYLOAD)
        ) ?: throw IllegalArgumentException("This media item does not contain playback information.")

        val primary = buildSource(mediaItem, payload.primary)
        if (payload.audioTracks.isEmpty()) {
            return primary
        }
        val sources = ArrayList<MediaSource>(1 + payload.audioTracks.size)
        sources.add(primary)
        payload.audioTracks.forEach { sources.add(buildSource(mediaItem, it)) }
        return MergingMediaSource(*sources.toTypedArray())
    }

    private fun buildSource(mediaItem: MediaItem, stream: PlaybackStream): MediaSource {
        // Each merged stream must load its own URL. Reusing the parent mediaItem for the audio
        // source would make ExoPlayer load the video URL again and produce silent video.
        val streamItem = mediaItem.buildUpon()
            .setUri(stream.url)
            .build()
        val headers = stream.headers.filterKeys { key ->
            key.equals("User-Agent", ignoreCase = true) ||
                key.equals("Referer", ignoreCase = true) ||
                key.equals("Accept", ignoreCase = true) ||
                key.equals("Accept-Language", ignoreCase = true) ||
                key.equals("Origin", ignoreCase = true) ||
                key.equals("Cookie", ignoreCase = true)
        }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(20_000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        val dataSourceFactory = DefaultDataSource.Factory(context.applicationContext, httpFactory)

        return when (PlaybackPayloadCodec.protocolOf(stream)) {
            com.tubeflow.app.domain.model.MediaProtocol.HLS ->
                HlsMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(3))
                    .createMediaSource(streamItem)

            com.tubeflow.app.domain.model.MediaProtocol.DASH ->
                DashMediaSource.Factory(dataSourceFactory)
                    .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(3))
                    .createMediaSource(streamItem)

            else -> ProgressiveMediaSource.Factory(dataSourceFactory, DefaultExtractorsFactory())
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(3))
                .createMediaSource(streamItem)
        }
    }
}
