package com.tubeflow.app.ui.channel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.ChannelInfo
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.usecase.LoadChannelUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChannelUiState(
    val loading: Boolean = true,
    val channel: ChannelInfo? = null,
    val fallbackTitle: String = "",
    val videos: List<VideoInfo> = emptyList(),
    val error: String? = null,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val loadMoreError: String? = null
)

class ChannelViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TubeFlowApplication
    private val loadChannel = LoadChannelUseCase(app.videoRepository)

    private val _uiState = MutableStateFlow(ChannelUiState())
    val uiState: StateFlow<ChannelUiState> = _uiState.asStateFlow()

    private var started = false
    private var channelId: String? = null
    private var channelUrl: String? = null
    private var channelName: String? = null
    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null

    fun start(channelId: String?, channelUrl: String?, channelName: String?, title: String?) {
        if (started) return
        started = true
        this.channelId = channelId?.ifBlank { null }
        this.channelUrl = channelUrl?.ifBlank { null }
        this.channelName = channelName?.ifBlank { null } ?: title?.ifBlank { null }
        _uiState.update { it.copy(fallbackTitle = title.orEmpty()) }
        loadInitial()
    }

    fun hasStarted(): Boolean = started

    fun retry() {
        if (_uiState.value.channel == null) {
            loadInitial()
        } else {
            loadMore()
        }
    }

    private fun loadInitial() {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        _uiState.update {
            it.copy(
                loading = true,
                error = null,
                loadingMore = false,
                loadMoreError = null
            )
        }
        loadJob = viewModelScope.launch {
            loadChannel(
                channelId = channelId,
                channelUrl = channelUrl,
                channelName = channelName,
                offset = 0,
                limit = PAGE_SIZE
            ).fold(
                onSuccess = { page ->
                    val uniqueVideos = page.videos.distinctBy { it.id }
                    _uiState.update { current ->
                        current.copy(
                            loading = false,
                            channel = page.channel,
                            fallbackTitle = current.fallbackTitle.ifBlank { page.channel.title },
                            videos = uniqueVideos,
                            error = null,
                            hasMore = page.hasMore && uniqueVideos.isNotEmpty(),
                            loadingMore = false,
                            loadMoreError = null
                        )
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update {
                        it.copy(
                            loading = false,
                            error = throwable.message?.take(300)
                                ?: "Could not load this channel. Check your connection and try again."
                        )
                    }
                }
            )
        }
    }

    /** Loads the next page using the current video count as the offset. */
    fun loadMore() {
        val state = _uiState.value
        if (state.loading || state.loadingMore || !state.hasMore || state.channel == null) return
        if (loadMoreJob?.isActive == true) return
        val offset = state.videos.size
        // Use the number of existing videos as both the offset and (up to a cap) the next page size.
        val pageSize = offset.coerceIn(PAGE_SIZE, MAX_PAGE_SIZE)
        _uiState.update { it.copy(loadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            loadChannel(
                channelId = channelId,
                channelUrl = channelUrl,
                channelName = channelName,
                offset = offset,
                limit = pageSize
            ).fold(
                onSuccess = { page ->
                    val existingIds = _uiState.value.videos.map { it.id }.toSet()
                    val fresh = page.videos.filter { it.id !in existingIds }
                    _uiState.update { current ->
                        val merged = if (fresh.isEmpty()) current.videos else current.videos + fresh
                        val improvedChannel = if (page.channel.title.isNotBlank() || page.channel.subscriberCount != null) {
                            page.channel
                        } else {
                            current.channel
                        }
                        current.copy(
                            channel = improvedChannel,
                            videos = merged,
                            loadingMore = false,
                            hasMore = page.hasMore && fresh.isNotEmpty(),
                            loadMoreError = null
                        )
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update {
                        it.copy(
                            loadingMore = false,
                            loadMoreError = throwable.message?.take(300)
                                ?: "Could not load more channel videos."
                        )
                    }
                }
            )
        }
    }

    companion object {
        const val PAGE_SIZE = 24
        const val MAX_PAGE_SIZE = 40
    }
}
