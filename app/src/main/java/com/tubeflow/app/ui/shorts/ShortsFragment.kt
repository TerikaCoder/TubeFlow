package com.tubeflow.app.ui.shorts

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import com.tubeflow.app.R
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.usecase.ResolvePlaybackUseCase
import com.tubeflow.app.playback.PlaybackManager
import com.tubeflow.app.ui.channel.ChannelActivity
import com.tubeflow.app.ui.comments.showCommentsSheet
import com.tubeflow.app.playback.PlaybackPayload
import com.tubeflow.app.playback.PlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.UUID

class ShortsFragment : Fragment(R.layout.fragment_shorts) {

    private val viewModel: ShortsViewModel by viewModels()

    private lateinit var pager: ViewPager2
    private lateinit var adapter: ShortsAdapter
    private lateinit var shortsLoading: View
    private lateinit var shortsStateContainer: View
    private lateinit var shortsStateText: TextView
    private lateinit var shortsRetryButton: MaterialButton

    private var displayedVideos: List<VideoInfo> = emptyList()
    private var selectedPosition: Int = -1
    private var playbackRequestedFor: Int = -1
    private var requestedToken: String? = null
    private var playJob: Job? = null

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            if (::adapter.isInitialized && adapter.videoAt(position) != null) {
                selectPage(position)
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pager = view.findViewById(R.id.shorts_pager)
        shortsLoading = view.findViewById(R.id.shorts_loading)
        shortsStateContainer = view.findViewById(R.id.shorts_state_container)
        shortsStateText = view.findViewById(R.id.shorts_state_text)
        shortsRetryButton = view.findViewById(R.id.shorts_retry_button)

        pager.orientation = ViewPager2.ORIENTATION_VERTICAL
        adapter = ShortsAdapter(
            onRetry = { position -> retryShort(position) },
            onTap = { PlaybackManager.togglePlayPause() },
            onChannelClick = { video -> openChannel(video) },
            onCommentsClick = { position -> openComments(position) }
        )
        pager.adapter = adapter
        pager.offscreenPageLimit = 1
        pager.registerOnPageChangeCallback(pageChangeCallback)

        shortsRetryButton.setOnClickListener {
            displayedVideos = emptyList()
            viewModel.load()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.uiState.collect { state -> render(state) } }
                launch { PlaybackManager.controllerFlow.collect { controller -> adapter.setPlayer(controller) } }
                launch { PlaybackManager.state.collect { playbackState -> updatePlaybackStatus(playbackState) } }
            }
        }
    }

    override fun onDestroyView() {
        playJob?.cancel()
        if (::adapter.isInitialized) {
            adapter.detachAll()
        }
        if (::pager.isInitialized) {
            pager.unregisterOnPageChangeCallback(pageChangeCallback)
            pager.adapter = null
        }
        displayedVideos = emptyList()
        selectedPosition = -1
        playbackRequestedFor = -1
        requestedToken = null
        super.onDestroyView()
    }

    private fun openChannel(video: VideoInfo) {
        val name = video.channel?.takeIf { it.isNotBlank() }
        if (video.channelId.isNullOrBlank() && video.channelUrl.isNullOrBlank() && name == null) return
        ChannelActivity.start(
            context = requireContext(),
            channelId = video.channelId,
            channelUrl = video.channelUrl,
            channelName = name,
            channelTitle = name
        )
    }

    private fun openComments(position: Int) {
        if (!::adapter.isInitialized) return
        val video = adapter.videoAt(position) ?: return
        if (video.id.isBlank()) return
        val app = requireActivity().application as TubeFlowApplication
        showCommentsSheet(
            scope = viewLifecycleOwner.lifecycleScope,
            context = requireContext(),
            repository = app.videoRepository,
            videoId = video.id,
            commentCount = video.commentCount
        )
    }

    private fun cancelCurrentRequest() {
        playJob?.cancel()
        adapter.detachAll()
        displayedVideos = emptyList()
        selectedPosition = -1
        playbackRequestedFor = -1
        requestedToken = null
    }

    private fun render(state: ShortsUiState) {
        if (state.loading) {
            shortsLoading.visibility = View.VISIBLE
            shortsStateContainer.visibility = View.GONE
            pager.visibility = View.GONE
            cancelCurrentRequest()
            return
        }
        shortsLoading.visibility = View.GONE
        if (state.error != null || state.videos.isEmpty()) {
            pager.visibility = View.GONE
            shortsStateContainer.visibility = View.VISIBLE
            shortsStateText.text = state.error ?: "No Shorts found right now. Try again in a moment."
            shortsRetryButton.visibility = View.VISIBLE
            cancelCurrentRequest()
            return
        }
        shortsStateContainer.visibility = View.GONE
        pager.visibility = View.VISIBLE
        if (displayedVideos != state.videos) {
            playJob?.cancel()
            selectedPosition = -1
            playbackRequestedFor = -1
            requestedToken = null
            displayedVideos = state.videos
            adapter.setPlayer(PlaybackManager.controllerFlow.value)
            adapter.submit(state.videos)
            pager.setCurrentItem(0, false)
            selectPage(0)
        }
    }

    private fun selectPage(position: Int) {
        if (position < 0 || position >= adapter.itemCount) return
        if (position == selectedPosition && (playJob?.isActive == true || playbackRequestedFor == position)) {
            adapter.setActive(position)
            return
        }
        selectedPosition = position
        playbackRequestedFor = -1
        requestedToken = null
        adapter.setActive(position)
        loadShort(position)
    }

    private fun retryShort(position: Int) {
        if (position != selectedPosition) {
            selectPage(position)
            return
        }
        playJob?.cancel()
        playbackRequestedFor = -1
        requestedToken = null
        loadShort(position)
    }

    private fun loadShort(position: Int) {
        if (position != selectedPosition) return
        val video = adapter.videoAt(position) ?: return
        playJob?.cancel()
        playbackRequestedFor = -1
        requestedToken = null
        adapter.setState(position, ShortPageState.Loading)

        val app = requireActivity().application as TubeFlowApplication
        val settings = app.settingsRepository.current()
        // Shorts are always watched as video with merged audio.
        val mode = PlaybackMode.VIDEO
        val target = video.webpageUrl.ifBlank { "https://www.youtube.com/watch?v=${video.id}" }

        playJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = ResolvePlaybackUseCase(app.videoRepository)(
                videoUrl = target,
                mode = mode,
                preferredHeight = settings.defaultQualityHeight
            )
            if (selectedPosition != position) return@launch
            result.fold(
                onSuccess = { resolved ->
                    if (selectedPosition != position) return@fold
                    val token = UUID.randomUUID().toString()
                    val payload = PlaybackPayload.fromResolved(resolved, token, isShort = true)
                    requestedToken = token
                    playbackRequestedFor = position
                    adapter.updateVideo(position, resolved.video)
                    adapter.setState(position, ShortPageState.Ready)
                    adapter.setActive(position)
                    PlaybackManager.play(payload, 0L, true)
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    if (selectedPosition != position) return@fold
                    requestedToken = null
                    playbackRequestedFor = -1
                    adapter.setState(
                        position,
                        ShortPageState.Error(throwable.message?.take(250) ?: "Could not load this Short.")
                    )
                }
            )
        }
    }

    private fun updatePlaybackStatus(playbackState: PlaybackState) {
        val position = selectedPosition
        if (position < 0) return
        val token = requestedToken ?: return
        if (playbackState.token != token) return
        val error = playbackState.error
        if (error != null) {
            requestedToken = null
            playbackRequestedFor = -1
            adapter.setState(position, ShortPageState.Error(error))
            return
        }
        val status = when {
            playbackState.isBuffering -> "Buffering…"
            playbackState.isPlaying -> "Playing · tap to pause"
            playbackState.playbackState == Player.STATE_ENDED -> "Replay · tap to play"
            playbackState.playbackState == Player.STATE_READY -> "Paused · tap to play"
            else -> "Starting playback…"
        }
        adapter.setStatus(position, status)
    }
}
