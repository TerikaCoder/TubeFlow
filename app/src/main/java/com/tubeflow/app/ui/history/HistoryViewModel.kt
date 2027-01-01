package com.tubeflow.app.ui.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.HistoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

data class HistoryUiState(
    val loading: Boolean = true,
    val entries: List<HistoryEntry> = emptyList()
)

class HistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TubeFlowApplication

    private val _uiState = MutableStateFlow(HistoryUiState())
    val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            app.historyRepository.observeHistory().collect { entries ->
                _uiState.value = HistoryUiState(loading = false, entries = entries)
            }
        }
    }

    fun remove(videoId: String) {
        viewModelScope.launch {
            app.historyRepository.remove(videoId)
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            app.historyRepository.clear()
        }
    }
}
