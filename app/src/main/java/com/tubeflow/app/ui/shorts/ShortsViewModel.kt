package com.tubeflow.app.ui.shorts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.usecase.LoadShortsUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShortsUiState(
    val loading: Boolean = true,
    val videos: List<VideoInfo> = emptyList(),
    val error: String? = null
)

class ShortsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TubeFlowApplication
    private val loadShorts = LoadShortsUseCase(
        repository = app.videoRepository,
        searchHistoryRepository = app.searchHistoryRepository,
        historyRepository = app.historyRepository
    )

    private val _uiState = MutableStateFlow(ShortsUiState())
    val uiState: StateFlow<ShortsUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var lastSignal: String? = null

    init {
        viewModelScope.launch {
            combine(
                app.searchHistoryRepository.observeRecent(8),
                app.historyRepository.observeHistory()
            ) { searches, history ->
                val queries = searches.map { it.query.trim() }.filter { it.isNotEmpty() }
                val signal = if (queries.isNotEmpty()) {
                    "search:" + queries.joinToString("|")
                } else {
                    "watch:" + history.take(3).joinToString("|") { it.videoId }
                }
                signal
            }.collect { signal ->
                if (signal != lastSignal) {
                    lastSignal = signal
                    load()
                }
            }
        }
    }

    fun load() {
        loadJob?.cancel()
        _uiState.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            loadShorts(limit = 16).fold(
                onSuccess = { videos ->
                    _uiState.update {
                        ShortsUiState(loading = false, videos = videos, error = null)
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update {
                        ShortsUiState(
                            loading = false,
                            videos = emptyList(),
                            error = throwable.message?.take(300)
                                ?: "Could not load Shorts. Check your connection and try again."
                        )
                    }
                }
            )
        }
    }
}
