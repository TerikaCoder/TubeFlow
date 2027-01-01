package com.tubeflow.app.ui.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.CommentInfo
import com.tubeflow.app.domain.model.ExtractionException
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.usecase.LoadRelatedUseCase
import com.tubeflow.app.domain.usecase.ResolvePlaybackUseCase
import com.tubeflow.app.download.DownloadOption
import com.tubeflow.app.download.DownloadOptionsBuilder
import com.tubeflow.app.download.DownloadOptionsCache
import com.tubeflow.app.download.DownloadStatus
import com.tubeflow.app.download.DownloadTask
import com.tubeflow.app.playback.PlaybackManager
import com.tubeflow.app.playback.PlaybackPayload
import com.tubeflow.app.playback.PlaybackStream
import com.tubeflow.app.ui.util.extractVideoId
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class PlayRequest(
    val token: String,
    val payload: PlaybackPayload,
    val startPositionMs: Long
)

data class PlayerUiState(
    val initialLoading: Boolean = true,
    val isSwitching: Boolean = false,
    val videoUrl: String = "",
    val videoId: String = "",
    val title: String = "",
    val channel: String? = null,
    val channelId: String? = null,
    val channelUrl: String? = null,
    val channelAvatarUrl: String? = null,
    val channelSubscriberText: String? = null,
    val channelSubscriberCount: Long? = null,
    val thumbnailUrl: String? = null,
    val description: String? = null,
    val likeCount: Long? = null,
    val commentCount: Long? = null,
    val previewComment: CommentInfo? = null,
    val previewCommentLoading: Boolean = false,
    val previewCommentError: String? = null,
    val mode: PlaybackMode = PlaybackMode.VIDEO,
    val preferredHeight: Int? = null,
    val availableHeights: List<Int> = emptyList(),
    val selectedHeight: Int? = null,
    val payload: PlaybackPayload? = null,
    val initialError: String? = null,
    val initialErrorCode: String? = null,
    val switchError: String? = null,
    val upNext: List<VideoInfo> = emptyList(),
    val relatedLoading: Boolean = false,
    val autoPlay: Boolean = true,
    val downloadOptions: List<DownloadOption> = emptyList(),
    val offline: Boolean = false
)

class PlayerViewModel(
    application: Application,
    savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {

    private val app = application as TubeFlowApplication
    private val resolvePlayback = ResolvePlaybackUseCase(app.videoRepository)
    private val loadRelated = LoadRelatedUseCase(app.videoRepository)
    private val historyRepository = app.historyRepository
    private val settingsRepository = app.settingsRepository

    private var currentVideoUrl: String = savedStateHandle.get<String>(PlayerActivity.EXTRA_VIDEO_URL).orEmpty()
    private var currentVideoId: String = savedStateHandle.get<String>(PlayerActivity.EXTRA_VIDEO_ID)
        ?.takeIf { it.isNotBlank() }
        ?: extractVideoId(currentVideoUrl).orEmpty()
    private val initialTitle: String = savedStateHandle.get<String>(PlayerActivity.EXTRA_TITLE).orEmpty()
    private val initialChannel: String? = savedStateHandle.get<String>(PlayerActivity.EXTRA_CHANNEL)
    private val initialChannelAvatar: String? =
        savedStateHandle.get<String>(PlayerActivity.EXTRA_CHANNEL_AVATAR)
    private val initialChannelSubscriberText: String? =
        savedStateHandle.get<String>(PlayerActivity.EXTRA_CHANNEL_SUBSCRIBER_TEXT)
    private val initialChannelSubscriberCount: Long? =
        savedStateHandle.get<Long>(PlayerActivity.EXTRA_CHANNEL_SUBSCRIBER_COUNT)
    private val initialThumbnail: String? = savedStateHandle.get<String>(PlayerActivity.EXTRA_THUMBNAIL)
    private val offlineDownloadId: String? = savedStateHandle.get<String>(PlayerActivity.EXTRA_DOWNLOAD_ID)
        ?.takeIf { it.isNotBlank() }
    private val attachCurrent: Boolean =
        savedStateHandle.get<Boolean>(PlayerActivity.EXTRA_ATTACH_CURRENT) == true

    private var preferredHeight: Int? = settingsRepository.current().defaultQualityHeight
    private var requestGeneration = 0L
    private var initialModePreference: PlaybackMode = PlaybackMode.VIDEO
    private var relatedJob: Job? = null
    private var relatedGeneration = 0L
    private var previewJob: Job? = null
    private var previewGeneration = 0L
    private var previewLoadedVideoId: String? = null

    /** True while the latest resolve attempt is switching to a different video from the queue. */
    private var pendingVideoChange = false

    /** Token of a playback that ended while recommendations for it were still loading. */
    private var pendingEndedToken: String? = null

    private val recentlyPlayed = ArrayDeque<String>()

    private val _uiState = MutableStateFlow(
        PlayerUiState(
            videoUrl = currentVideoUrl,
            videoId = currentVideoId,
            title = initialTitle,
            channel = initialChannel,
            channelAvatarUrl = initialChannelAvatar,
            channelSubscriberText = initialChannelSubscriberText,
            channelSubscriberCount = initialChannelSubscriberCount,
            thumbnailUrl = initialThumbnail,
            preferredHeight = preferredHeight
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _playRequests = MutableSharedFlow<PlayRequest>(
        replay = 1,
        extraBufferCapacity = 2
    )
    val playRequests: SharedFlow<PlayRequest> = _playRequests.asSharedFlow()

    init {
        viewModelScope.launch {
            if (offlineDownloadId != null) {
                val task = app.downloadManager.findTask(offlineDownloadId)
                if (task == null || task.status != DownloadStatus.COMPLETED ||
                    task.filePath.isNullOrBlank() || !File(task.filePath).isFile
                ) {
                    _uiState.update {
                        it.copy(
                            initialLoading = false,
                            initialError = "This download is no longer available. Remove it from Downloads."
                        )
                    }
                    return@launch
                }
                startOffline(task)
                return@launch
            }
            if (attachCurrent) {
                val currentPayload = PlaybackManager.currentPayload()
                if (currentPayload != null) {
                    adoptCurrent(currentPayload)
                    return@launch
                }
            }
            val saved = if (currentVideoId.isNotBlank()) {
                runCatching { historyRepository.getEntry(currentVideoId) }.getOrNull()
            } else {
                null
            }
            val defaultAudio = settingsRepository.current().audioOnlyByDefault
            // Continuing a video restores the exact mode the user last used for it (e.g. a video
            // left in audio-only resumes in audio-only). Unseen videos start in VIDEO mode with
            // merged audio unless the user explicitly enabled audio-only mode in Settings.
            // The stream itself is always re-extracted fresh below, never reused from history.
            val mode = saved?.mode ?: if (defaultAudio) PlaybackMode.AUDIO else PlaybackMode.VIDEO
            initialModePreference = mode
            val durationMs = (saved?.durationSeconds ?: 0L) * 1000L
            val startPosition = saved?.positionMs?.let { position ->
                if (position > 3_000L && (durationMs <= 0L || position < durationMs - 5_000L)) position else 0L
            } ?: 0L
            resolve(
                targetUrl = initialTarget(),
                mode = mode,
                height = preferredHeight,
                startPositionMs = startPosition,
                initial = true,
                refreshRelated = true,
                queueSeed = emptyList()
            )
        }
    }

    private suspend fun startOffline(task: DownloadTask) {
        val primaryFile = File(task.filePath.orEmpty())
        val audioFile = task.audioFilePath
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.isFile }
        val token = "offline-${task.id}-${UUID.randomUUID()}"
        val primaryKind = when {
            audioFile != null -> "VIDEO_ONLY"
            task.audioOnly -> "AUDIO_ONLY"
            else -> "MUXED"
        }
        val primary = PlaybackStream(
            id = "local-primary",
            url = Uri.fromFile(primaryFile).toString(),
            protocol = "PROGRESSIVE",
            kind = primaryKind,
            mimeType = task.primaryMimeType
        )
        val audioTracks = if (audioFile != null) {
            listOf(
                PlaybackStream(
                    id = "local-audio",
                    url = Uri.fromFile(audioFile).toString(),
                    protocol = "PROGRESSIVE",
                    kind = "AUDIO_ONLY",
                    mimeType = task.audioMimeType ?: "audio/mp4"
                )
            )
        } else {
            emptyList()
        }
        val mode = if (task.audioOnly) PlaybackMode.AUDIO else PlaybackMode.VIDEO
        val selectedHeight = task.qualityLabel.removeSuffix("p").toIntOrNull()
        val thumbnailUrl = task.thumbnailPath
            ?.takeIf { File(it).isFile }
            ?.let { Uri.fromFile(File(it)).toString() }
            ?: task.thumbnailUrl
        val payload = PlaybackPayload(
            token = token,
            videoId = task.videoId,
            title = task.title,
            channel = task.channel,
            channelId = task.channelId,
            channelUrl = task.channelUrl,
            thumbnailUrl = thumbnailUrl,
            webpageUrl = task.webpageUrl,
            durationSeconds = task.durationSeconds,
            description = task.description,
            selectedHeight = selectedHeight,
            offlineTaskId = task.id,
            mode = mode.name,
            primary = primary,
            audioTracks = audioTracks
        )
        currentVideoUrl = task.webpageUrl
        currentVideoId = task.videoId
        initialModePreference = mode
        _uiState.value = PlayerUiState(
            initialLoading = false,
            isSwitching = false,
            videoUrl = task.webpageUrl,
            videoId = task.videoId,
            title = task.title,
            channel = task.channel,
            channelId = task.channelId,
            channelUrl = task.channelUrl,
            thumbnailUrl = thumbnailUrl,
            description = task.description,
            mode = mode,
            preferredHeight = preferredHeight,
            availableHeights = if (mode == PlaybackMode.VIDEO) listOfNotNull(selectedHeight) else emptyList(),
            selectedHeight = selectedHeight,
            payload = payload,
            upNext = emptyList(),
            relatedLoading = false,
            offline = true
        )
        _playRequests.emit(PlayRequest(token, payload, 0L))
    }

    private fun adoptCurrent(payload: PlaybackPayload) {
        val offline = !payload.offlineTaskId.isNullOrBlank()
        currentVideoUrl = payload.webpageUrl
        currentVideoId = payload.videoId
        initialModePreference = payload.playbackMode
        val heights = if (payload.playbackMode == PlaybackMode.VIDEO && payload.selectedHeight != null) {
            listOf(payload.selectedHeight)
        } else {
            emptyList()
        }
        _uiState.value = PlayerUiState(
            initialLoading = false,
            isSwitching = false,
            videoUrl = payload.webpageUrl,
            videoId = payload.videoId,
            title = payload.title,
            channel = payload.channel,
            channelId = payload.channelId,
            channelUrl = payload.channelUrl,
            channelAvatarUrl = payload.channelAvatarUrl,
            channelSubscriberText = payload.channelSubscriberText,
            channelSubscriberCount = payload.channelSubscriberCount,
            thumbnailUrl = payload.thumbnailUrl,
            description = payload.description,
            mode = payload.playbackMode,
            preferredHeight = preferredHeight,
            availableHeights = heights,
            selectedHeight = payload.selectedHeight,
            payload = payload,
            upNext = emptyList(),
            relatedLoading = false,
            downloadOptions = DownloadOptionsCache.get(payload.token),
            offline = offline
        )
        if (!offline && payload.videoId.isNotBlank()) {
            rememberPlayed(payload.videoId)
            loadRelatedFor(payload.videoId, payload.token)
            loadCommentPreview(payload.videoId, payload.token, fetchStats = true)
        }
    }

    fun changeMode(newMode: PlaybackMode, currentPositionMs: Long) {
        val state = _uiState.value
        if (state.payload == null || state.isSwitching || state.mode == newMode) return
        pendingVideoChange = false
        resolve(
            targetUrl = currentTarget(),
            mode = newMode,
            height = preferredHeight,
            startPositionMs = currentPositionMs.coerceAtLeast(0L),
            initial = false,
            refreshRelated = false,
            queueSeed = null
        )
    }

    fun changeQuality(height: Int, currentPositionMs: Long) {
        val state = _uiState.value
        if (state.payload == null || state.isSwitching || state.mode != PlaybackMode.VIDEO) return
        if (state.selectedHeight == height) return
        preferredHeight = height
        pendingVideoChange = false
        resolve(
            targetUrl = currentTarget(),
            mode = PlaybackMode.VIDEO,
            height = height,
            startPositionMs = currentPositionMs.coerceAtLeast(0L),
            initial = false,
            refreshRelated = false,
            queueSeed = null
        )
    }

    fun retry(currentPositionMs: Long) {
        val state = _uiState.value
        if (state.isSwitching) return
        if (state.payload != null) {
            val changingVideo = pendingVideoChange
            resolve(
                targetUrl = currentTarget(),
                mode = state.mode,
                height = preferredHeight,
                startPositionMs = if (changingVideo) 0L else currentPositionMs.coerceAtLeast(0L),
                initial = false,
                refreshRelated = changingVideo,
                queueSeed = if (changingVideo) state.upNext else null
            )
        } else {
            resolve(
                targetUrl = currentTarget(),
                mode = initialModePreference,
                height = preferredHeight,
                startPositionMs = 0L,
                initial = true,
                refreshRelated = true,
                queueSeed = emptyList()
            )
        }
    }

    // ---- Up next / auto-advance ----

    fun setAutoPlay(enabled: Boolean) {
        _uiState.update { it.copy(autoPlay = enabled) }
        if (!enabled) pendingEndedToken = null
    }

    /**
     * Called by the player UI once when the current media item reaches STATE_ENDED.
     * Advances to the next queued video when autoplay is on; if recommendations are still
     * loading it waits for them and advances as soon as they arrive.
     */
    fun onPlaybackEnded(token: String?) {
        val state = _uiState.value
        if (token == null || state.payload?.token != token) return
        if (!state.autoPlay) return
        val queue = state.upNext
        if (queue.isNotEmpty() && !state.isSwitching) {
            pendingEndedToken = null
            playNext()
        } else if (state.relatedLoading) {
            pendingEndedToken = token
        }
    }

    fun playNext() {
        val state = _uiState.value
        if (state.payload == null || state.isSwitching) return
        val next = state.upNext.firstOrNull() ?: return
        val remaining = state.upNext.drop(1)
        switchToVideo(next, remaining)
    }

    fun playAt(position: Int) {
        val state = _uiState.value
        if (state.payload == null || state.isSwitching) return
        val video = state.upNext.getOrNull(position) ?: return
        val remaining = state.upNext.drop(position + 1)
        switchToVideo(video, remaining)
    }

    private fun switchToVideo(video: VideoInfo, remainingQueue: List<VideoInfo>) {
        val target = video.webpageUrl.ifBlank {
            if (video.id.isNotBlank()) "https://www.youtube.com/watch?v=${video.id}" else return
        }
        pendingEndedToken = null
        pendingVideoChange = true
        currentVideoUrl = target
        currentVideoId = video.id.ifBlank { extractVideoId(target).orEmpty() }
        val cleanedSeed = remainingQueue.filter { it.id != video.id }
        _uiState.update { current ->
            current.copy(
                videoUrl = target,
                videoId = currentVideoId,
                title = video.title,
                channel = video.channel,
                channelId = video.channelId,
                channelUrl = video.channelUrl,
                channelAvatarUrl = video.channelAvatarUrl,
                channelSubscriberText = video.channelSubscriberText,
                channelSubscriberCount = video.channelSubscriberCount,
                thumbnailUrl = video.thumbnailUrl,
                upNext = cleanedSeed,
                likeCount = video.likeCount,
                commentCount = video.commentCount,
                previewComment = null,
                previewCommentLoading = false,
                previewCommentError = null,
                isSwitching = true,
                switchError = null,
                relatedLoading = true,
                downloadOptions = emptyList()
            )
        }
        previewJob?.cancel()
        previewGeneration++
        previewLoadedVideoId = null
        resolve(
            targetUrl = target,
            mode = _uiState.value.mode,
            height = preferredHeight,
            startPositionMs = 0L,
            initial = false,
            refreshRelated = true,
            queueSeed = cleanedSeed
        )
    }

    private fun rememberPlayed(id: String) {
        if (id.isBlank()) return
        recentlyPlayed.remove(id)
        recentlyPlayed.addLast(id)
        while (recentlyPlayed.size > 40) recentlyPlayed.removeFirst()
    }

    private fun loadRelatedFor(videoId: String, token: String) {
        relatedJob?.cancel()
        val generation = ++relatedGeneration
        if (videoId.isBlank()) {
            _uiState.update { it.copy(relatedLoading = false) }
            return
        }
        _uiState.update { it.copy(relatedLoading = true) }
        relatedJob = viewModelScope.launch {
            val result = loadRelated(videoId, UP_NEXT_LIMIT)
            if (generation != relatedGeneration) return@launch
            val current = _uiState.value
            if (current.payload?.token != token) return@launch
            result.fold(
                onSuccess = { related ->
                    val existing = current.upNext
                    val merged = ArrayList<VideoInfo>(existing.size + related.size)
                    val seen = HashSet<String>()
                    for (video in existing + related) {
                        if (video.id.isBlank()) continue
                        if (video.id == videoId) continue
                        if (video.id in recentlyPlayed) continue
                        if (!seen.add(video.id)) continue
                        merged.add(video)
                        if (merged.size >= UP_NEXT_LIMIT) break
                    }
                    _uiState.update { state ->
                        if (state.payload?.token != token) state
                        else state.copy(upNext = merged, relatedLoading = false)
                    }
                    if (pendingEndedToken == token && _uiState.value.autoPlay && !_uiState.value.isSwitching) {
                        pendingEndedToken = null
                        if (_uiState.value.upNext.isNotEmpty()) playNext()
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update { state ->
                        if (state.payload?.token != token) state
                        else state.copy(relatedLoading = false)
                    }
                    if (pendingEndedToken == token) pendingEndedToken = null
                }
            )
        }
    }

    private fun loadCommentPreview(videoId: String, token: String, fetchStats: Boolean) {
        previewJob?.cancel()
        val generation = ++previewGeneration
        previewLoadedVideoId = null
        if (videoId.isBlank()) {
            _uiState.update {
                it.copy(
                    previewComment = null,
                    previewCommentLoading = false,
                    previewCommentError = null
                )
            }
            return
        }
        _uiState.update { current ->
            if (current.payload?.token != token) current
            else current.copy(
                previewComment = null,
                previewCommentLoading = true,
                previewCommentError = null
            )
        }
        previewJob = viewModelScope.launch {
            if (fetchStats) {
                val infoResult = app.videoRepository.getVideo(videoId)
                if (generation != previewGeneration) return@launch
                infoResult.fold(
                    onSuccess = { info ->
                        _uiState.update { current ->
                            if (current.payload?.token != token) current
                            else current.copy(
                                likeCount = info.likeCount ?: current.likeCount,
                                commentCount = info.commentCount ?: current.commentCount
                            )
                        }
                    },
                    onFailure = { /* comments may still load even if metadata refresh fails */ }
                )
            }
            if (_uiState.value.commentCount == 0L) {
                previewLoadedVideoId = videoId
                _uiState.update { current ->
                    if (current.payload?.token != token) current
                    else current.copy(
                        previewComment = null,
                        previewCommentLoading = false,
                        previewCommentError = null
                    )
                }
                return@launch
            }
            val result = app.videoRepository.getComments(videoId, 1)
            if (generation != previewGeneration) return@launch
            result.fold(
                onSuccess = { comments ->
                    previewLoadedVideoId = videoId
                    _uiState.update { current ->
                        if (current.payload?.token != token) current
                        else current.copy(
                            previewComment = comments.firstOrNull(),
                            previewCommentLoading = false,
                            previewCommentError = null
                        )
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    previewLoadedVideoId = null
                    _uiState.update { current ->
                        if (current.payload?.token != token) current
                        else current.copy(
                            previewCommentLoading = false,
                            previewCommentError = throwable.message?.take(240)
                                ?: "Could not load comments."
                        )
                    }
                }
            )
        }
    }

    private fun initialTarget(): String = currentVideoUrl.ifBlank { currentVideoId }

    private fun currentTarget(): String = currentVideoUrl.ifBlank {
        currentVideoId.ifBlank { _uiState.value.videoUrl.ifBlank { _uiState.value.videoId } }
    }

    private fun resolve(
        targetUrl: String,
        mode: PlaybackMode,
        height: Int?,
        startPositionMs: Long,
        initial: Boolean,
        refreshRelated: Boolean,
        queueSeed: List<VideoInfo>?
    ) {
        val generation = ++requestGeneration
        val startIsInitial = initial && _uiState.value.payload == null
        _uiState.update { current ->
            if (startIsInitial) {
                current.copy(
                    initialLoading = true,
                    initialError = null,
                    initialErrorCode = null,
                    switchError = null
                )
            } else {
                current.copy(isSwitching = true, switchError = null, downloadOptions = emptyList())
            }
        }
        viewModelScope.launch {
            val result = resolvePlayback(
                videoUrl = targetUrl,
                mode = mode,
                preferredHeight = height
            )
            if (generation != requestGeneration) return@launch
            result.fold(
                onSuccess = { resolved ->
                    val token = UUID.randomUUID().toString()
                    val payload = PlaybackPayload.fromResolved(resolved, token)
                    val downloadOptions = DownloadOptionsBuilder.build(resolved.sources)
                    DownloadOptionsCache.put(token, downloadOptions)
                    val selection = resolved.selection
                    val resolvedUrl = resolved.video.webpageUrl.ifBlank { targetUrl }
                    val resolvedId = resolved.video.id.ifBlank { extractVideoId(resolvedUrl).orEmpty() }
                    val previousVideoId = _uiState.value.videoId
                    val videoChanged = resolvedId != previousVideoId
                    val shouldLoadPreview = videoChanged || previewLoadedVideoId != resolvedId
                    if (shouldLoadPreview) {
                        previewJob?.cancel()
                        previewGeneration++
                        previewLoadedVideoId = null
                    }
                    currentVideoUrl = resolvedUrl
                    currentVideoId = resolvedId
                    pendingVideoChange = false
                    rememberPlayed(resolvedId)
                    _uiState.update { current ->
                        val baseQueue = if (refreshRelated) {
                            (queueSeed ?: emptyList()).filter { it.id != resolvedId && it.id != current.videoId }
                        } else {
                            current.upNext
                        }
                        current.copy(
                            initialLoading = false,
                            isSwitching = false,
                            initialError = null,
                            initialErrorCode = null,
                            switchError = null,
                            videoUrl = resolvedUrl,
                            videoId = resolvedId,
                            title = resolved.video.title,
                            channel = resolved.video.channel,
                            channelId = resolved.video.channelId,
                            channelUrl = resolved.video.channelUrl,
                            channelAvatarUrl = resolved.video.channelAvatarUrl,
                            channelSubscriberText = resolved.video.channelSubscriberText,
                            channelSubscriberCount = resolved.video.channelSubscriberCount,
                            thumbnailUrl = resolved.video.thumbnailUrl,
                            description = resolved.video.description,
                            likeCount = resolved.video.likeCount
                                ?: if (videoChanged) null else current.likeCount,
                            commentCount = resolved.video.commentCount
                                ?: if (videoChanged) null else current.commentCount,
                            previewComment = if (shouldLoadPreview) null else current.previewComment,
                            previewCommentLoading = if (shouldLoadPreview) true else current.previewCommentLoading,
                            previewCommentError = if (shouldLoadPreview) null else current.previewCommentError,
                            mode = selection.mode,
                            preferredHeight = preferredHeight,
                            availableHeights = selection.availableHeights,
                            selectedHeight = selection.selectedHeight,
                            payload = payload,
                            upNext = baseQueue.filter { it.id != resolvedId },
                            relatedLoading = if (refreshRelated) true else current.relatedLoading,
                            downloadOptions = downloadOptions,
                            offline = false
                        )
                    }
                    _playRequests.emit(
                        PlayRequest(
                            token = token,
                            payload = payload,
                            startPositionMs = startPositionMs.coerceAtLeast(0L)
                        )
                    )
                    if (refreshRelated) {
                        loadRelatedFor(resolvedId, token)
                    }
                    if (shouldLoadPreview) {
                        loadCommentPreview(resolvedId, token, fetchStats = false)
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    val message = throwable.message?.take(400)
                        ?: "The video could not be extracted. Check your connection and try again."
                    val code = (throwable as? ExtractionException)?.code
                    if (refreshRelated && !startIsInitial) pendingVideoChange = true
                    _uiState.update { current ->
                        if (startIsInitial) {
                            current.copy(
                                initialLoading = false,
                                initialError = message,
                                initialErrorCode = code
                            )
                        } else {
                            current.copy(
                                isSwitching = false,
                                switchError = message,
                                relatedLoading = false
                            )
                        }
                    }
                    if (pendingEndedToken != null) pendingEndedToken = null
                }
            )
        }
    }

    companion object {
        private const val UP_NEXT_LIMIT = 50
    }
}
