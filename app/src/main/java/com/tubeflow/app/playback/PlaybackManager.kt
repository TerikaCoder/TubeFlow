package com.tubeflow.app.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.VideoInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Snapshot of the single playback session exposed to the UI layer.
 */
data class PlaybackState(
    val connected: Boolean = false,
    val token: String? = null,
    val videoId: String? = null,
    val title: String? = null,
    val channel: String? = null,
    val thumbnailUrl: String? = null,
    val offline: Boolean = false,
    val isShort: Boolean = false,
    val mode: PlaybackMode = PlaybackMode.VIDEO,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val playbackState: Int = Player.STATE_IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
    val errorCode: Int? = null
)

/**
 * Process-wide owner of the MediaController connection to [PlaybackService]. All UI
 * surfaces (Home, Search, Shorts, History and PlayerActivity) use this single controller so
 * playback continues seamlessly in the background.
 */
@OptIn(UnstableApi::class)
object PlaybackManager {

    private lateinit var appContext: Context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingActions = ArrayDeque<() -> Unit>()
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var controller: MediaController? = null
    private var tickerRunning = false
    private var initialized = false

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _controllerFlow = MutableStateFlow<MediaController?>(null)
    val controllerFlow: StateFlow<MediaController?> = _controllerFlow.asStateFlow()

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (controller != null && player === controller) {
                refreshState()
            }
        }
    }

    private val positionTicker = object : Runnable {
        override fun run() {
            val current = controller
            if (current == null) {
                tickerRunning = false
                return
            }
            refreshState()
            tickerRunning = true
            mainHandler.postDelayed(this, POSITION_UPDATE_INTERVAL_MS)
        }
    }

    /** Idempotent process-level initialisation called from Application.onCreate. */
    fun initialize(context: Context) {
        runOnMain {
            if (initialized) return@runOnMain
            appContext = context.applicationContext
            initialized = true
            connectController()
        }
    }

    private fun connectController() {
        val token = SessionToken(
            appContext,
            ComponentName(appContext, PlaybackService::class.java)
        )
        val future = MediaController.Builder(appContext, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (this@PlaybackManager.controller === controller) {
                        this@PlaybackManager.controller = null
                        _controllerFlow.value = null
                        _state.value = PlaybackState(connected = false)
                        scheduleReconnect()
                    }
                }
            })
            .buildAsync()
        future.addListener({
            try {
                val connected = future.get()
                controller = connected
                _controllerFlow.value = connected
                connected.addListener(playerListener)
                refreshState()
                drainPendingActions()
                startTicker()
            } catch (t: Throwable) {
                _state.value = PlaybackState(
                    connected = false,
                    error = "The playback service could not be started."
                )
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    private fun scheduleReconnect() {
        if (!initialized) return
        mainHandler.postDelayed({
            if (initialized && controller == null) {
                connectController()
            }
        }, 1_500L)
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        mainHandler.post(positionTicker)
    }

    private fun drainPendingActions() {
        if (controller == null) return
        val actions = pendingActions.toList()
        pendingActions.clear()
        actions.forEach { it.invoke() }
    }

    private fun runWhenConnected(action: () -> Unit) {
        if (controller != null) {
            action()
        } else {
            pendingActions.addLast(action)
        }
    }

    /**
     * Resolves the current payload and asks the service to prepare and start playback.
     * Any previously playing item is saved to history first.
     */
    fun play(payload: PlaybackPayload, startPositionMs: Long = 0L, autoPlay: Boolean = true) {
        runOnMain {
            if (!initialized) return@runOnMain
            runWhenConnected {
                executePlay(payload, startPositionMs.coerceAtLeast(0L), autoPlay)
            }
        }
    }

    private fun executePlay(payload: PlaybackPayload, startPositionMs: Long, autoPlay: Boolean) {
        val current = controller ?: return
        savePreviousProgressIfNeeded(current, payload)
        val extras = Bundle().apply {
            putString(PlaybackPayloadCodec.EXTRA_KEY_PAYLOAD, PlaybackPayloadCodec.encode(payload))
        }
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(payload.title)
            .setArtist(payload.channel ?: "YouTube")
            .setExtras(extras)
        payload.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { url ->
            runCatching { metadataBuilder.setArtworkUri(Uri.parse(url)) }
        }
        val mediaItem = MediaItem.Builder()
            .setMediaId(payload.token)
            .setUri(payload.primary.url)
            .setMediaMetadata(metadataBuilder.build())
            .build()
        current.setMediaItem(mediaItem)
        current.prepare()
        if (startPositionMs > 0L) {
            current.seekTo(startPositionMs)
        }
        current.playWhenReady = autoPlay
        refreshState()
    }

    private fun savePreviousProgressIfNeeded(current: MediaController, newPayload: PlaybackPayload) {
        val oldItem = current.currentMediaItem ?: return
        if (oldItem.mediaId == newPayload.token) return
        val oldPayload = PlaybackPayloadCodec.decode(
            oldItem.mediaMetadata.extras?.getString(PlaybackPayloadCodec.EXTRA_KEY_PAYLOAD)
        ) ?: return
        if (oldPayload.videoId.isBlank()) return
        val position = current.currentPosition.coerceAtLeast(0L)
        val video = VideoInfo(
            id = oldPayload.videoId,
            title = oldPayload.title,
            channel = oldPayload.channel,
            channelId = oldPayload.channelId,
            channelUrl = oldPayload.channelUrl,
            durationSeconds = oldPayload.durationSeconds,
            thumbnailUrl = oldPayload.thumbnailUrl,
            webpageUrl = oldPayload.webpageUrl
        )
        val mode = oldPayload.playbackMode
        managerScope.launch {
            runCatching {
                (appContext as TubeFlowApplication).historyRepository.saveProgress(video, position, mode)
            }
        }
    }

    fun togglePlayPause() {
        runOnMain {
            val current = controller ?: return@runOnMain
            when {
                current.playbackState == Player.STATE_ENDED -> {
                    current.seekTo(0L)
                    current.play()
                }
                current.isPlaying -> current.pause()
                else -> current.play()
            }
        }
    }

    fun pause() {
        runOnMain { controller?.pause() }
    }

    fun seekTo(positionMs: Long) {
        runOnMain { controller?.seekTo(positionMs.coerceAtLeast(0L)) }
    }

    fun stop() {
        runOnMain {
            val current = controller ?: return@runOnMain
            current.stop()
            current.clearMediaItems()
            refreshState()
        }
    }

    fun currentPositionMs(): Long = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L

    /** Payload of the item currently loaded in the MediaSession, if any. */
    fun currentPayload(): PlaybackPayload? {
        val item = controller?.currentMediaItem ?: return null
        return PlaybackPayloadCodec.decode(
            item.mediaMetadata.extras?.getString(PlaybackPayloadCodec.EXTRA_KEY_PAYLOAD)
        )
    }

    private fun refreshState() {
        val current = controller
        if (current == null) {
            _state.value = PlaybackState(connected = false)
            return
        }
        val item = current.currentMediaItem
        val payload = PlaybackPayloadCodec.decode(
            item?.mediaMetadata?.extras?.getString(PlaybackPayloadCodec.EXTRA_KEY_PAYLOAD)
        )
        val error = current.playerError
        val durationMs = when {
            current.duration != C.TIME_UNSET && current.duration > 0L -> current.duration
            else -> (payload?.durationSeconds ?: 0L) * 1000L
        }
        _state.value = PlaybackState(
            connected = true,
            token = item?.mediaId,
            videoId = payload?.videoId,
            title = payload?.title,
            channel = payload?.channel,
            thumbnailUrl = payload?.thumbnailUrl,
            offline = !payload?.offlineTaskId.isNullOrBlank(),
            isShort = payload?.isShort == true,
            mode = payload?.playbackMode ?: PlaybackMode.VIDEO,
            isPlaying = current.isPlaying,
            isBuffering = current.playbackState == Player.STATE_BUFFERING,
            playbackState = current.playbackState,
            positionMs = current.currentPosition.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            error = error?.let { humanReadableError(it) },
            errorCode = error?.errorCode
        )
    }

    private fun humanReadableError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Network unavailable. Check your connection and try again."

        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "The media server rejected the stream request. The link may have expired; reload the video."

        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "The media stream is no longer available."

        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "This device could not decode the selected stream. Try another quality."

        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
            "The media stream could not be parsed. Try another quality or mode."

        else -> "Playback failed (${error.errorCodeName}). Try another format."
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private const val POSITION_UPDATE_INTERVAL_MS = 500L
}

/** Top-level entry point called from Application initialization. */
fun startPlaybackManager(context: Context) {
    PlaybackManager.initialize(context)
}
