package com.tubeflow.app.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.tubeflow.app.R
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hosts the single ExoPlayer instance and MediaSession that power foreground UI playback and
 * background audio/video playback. Playback position is periodically persisted to Room.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var progressJob: Job? = null

    private val app: TubeFlowApplication
        get() = application as TubeFlowApplication

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) {
                persistCurrentProgress()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                persistCurrentProgress()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Save where the user was when a network/decoding error interrupted playback.
            persistCurrentProgress()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.playback_channel_name)
            .build()
            .also { it.setSmallIcon(R.drawable.ic_notification) }
        setMediaNotificationProvider(notificationProvider)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(PlaybackMediaSourceFactory(this))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exoPlayer.addListener(playerListener)
        player = exoPlayer

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setId(SESSION_ID)
            .setSessionActivity(sessionActivity)
            .build()

        startProgressLoop()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        // Persist the final position synchronously before tearing the player down.
        runBlocking {
            withTimeoutOrNull(2_000) { saveCurrentProgress() }
        }
        progressJob?.cancel()
        serviceScope.cancel()
        player?.removeListener(playerListener)
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = serviceScope.launch {
            while (isActive) {
                delay(PROGRESS_INTERVAL_MS)
                val exoPlayer = player ?: continue
                if (exoPlayer.isPlaying) {
                    saveCurrentProgress()
                }
            }
        }
    }

    private fun persistCurrentProgress() {
        serviceScope.launch { saveCurrentProgress() }
    }

    private suspend fun saveCurrentProgress() {
        val exoPlayer = player ?: return
        val item = exoPlayer.currentMediaItem ?: return
        val payload = PlaybackPayloadCodec.decode(
            item.mediaMetadata.extras?.getString(PlaybackPayloadCodec.EXTRA_KEY_PAYLOAD)
        ) ?: return
        if (payload.videoId.isBlank()) return
        val position = exoPlayer.currentPosition.coerceAtLeast(0L)
        val video = VideoInfo(
            id = payload.videoId,
            title = payload.title,
            channel = payload.channel,
            channelId = payload.channelId,
            channelUrl = payload.channelUrl,
            durationSeconds = payload.durationSeconds,
            thumbnailUrl = payload.thumbnailUrl,
            webpageUrl = payload.webpageUrl
        )
        val mode = runCatching { PlaybackMode.valueOf(payload.mode) }.getOrDefault(PlaybackMode.VIDEO)
        runCatching { app.historyRepository.saveProgress(video, position, mode) }
    }

    companion object {
        const val SESSION_ID = "tubeflow_playback_session"
        private const val CHANNEL_ID = "tubeflow_playback"
        private const val PROGRESS_INTERVAL_MS = 2_000L
    }
}
