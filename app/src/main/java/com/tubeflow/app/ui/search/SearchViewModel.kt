package com.tubeflow.app.ui.search

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.SearchHistoryEntry
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.usecase.GetPlaylistUseCase
import com.tubeflow.app.domain.usecase.GetVideoUseCase
import com.tubeflow.app.domain.usecase.SearchVideosUseCase
import com.tubeflow.app.domain.util.isPlaylistUrl
import com.tubeflow.app.domain.util.looksLikeVideoReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchSuggestion(
    val text: String,
    val isHistory: Boolean
)

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String? = null,
    val loading: Boolean = false,
    val header: String? = null,
    val videos: List<VideoInfo> = emptyList(),
    val error: String? = null,
    val hasSearched: Boolean = false,
    val history: List<SearchHistoryEntry> = emptyList(),
    val suggestions: List<SearchSuggestion> = emptyList(),
    val showSuggestions: Boolean = true,
    val suggestionsLoading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val loadMoreError: String? = null,
    val canPaginate: Boolean = false
)

class SearchViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TubeFlowApplication
    private val searchVideos = SearchVideosUseCase(app.videoRepository)
    private val getVideo = GetVideoUseCase(app.videoRepository)
    private val getPlaylist = GetPlaylistUseCase(app.videoRepository)
    private val searchHistoryRepository = app.searchHistoryRepository
    private val suggestionsRepository = app.suggestionsRepository

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var suggestionJob: Job? = null

    init {
        viewModelScope.launch {
            searchHistoryRepository.observeRecent(10).collect { entries ->
                _uiState.update { state ->
                    if (state.showSuggestions && state.query.isBlank()) {
                        state.copy(
                            history = entries,
                            suggestions = entries.map { SearchSuggestion(it.query, isHistory = true) },
                            suggestionsLoading = false
                        )
                    } else {
                        state.copy(history = entries)
                    }
                }
            }
        }
    }

    /** Called on every text change in the search field. Shows history / live suggestions. */
    fun onQueryChanged(raw: String) {
        val query = raw
        val state = _uiState.value
        if (query == state.query) return
        suggestionJob?.cancel()
        searchJob?.cancel()
        loadMoreJob?.cancel()

        if (query.isBlank()) {
            _uiState.update {
                it.copy(
                    query = "",
                    submittedQuery = null,
                    loading = false,
                    header = null,
                    videos = emptyList(),
                    error = null,
                    hasSearched = false,
                    showSuggestions = true,
                    suggestions = it.history.map { entry -> SearchSuggestion(entry.query, true) },
                    suggestionsLoading = false,
                    loadingMore = false,
                    hasMore = false,
                    loadMoreError = null,
                    canPaginate = false
                )
            }
            return
        }

        val immediate = localSuggestions(query, state.history)
        _uiState.update {
            it.copy(
                query = query,
                loading = false,
                error = null,
                hasSearched = false,
                showSuggestions = true,
                suggestions = immediate,
                suggestionsLoading = true,
                loadingMore = false,
                hasMore = false,
                loadMoreError = null,
                canPaginate = false
            )
        }
        suggestionJob = viewModelScope.launch {
            delay(220)
            val remote = suggestionsRepository.suggest(query, 8)
            val current = _uiState.value
            if (current.query != query || !current.showSuggestions) return@launch
            val merged = (localSuggestions(query, current.history) + remote.map { SearchSuggestion(it, false) })
                .distinctBy { it.text.lowercase() }
                .take(10)
            _uiState.update { it.copy(suggestions = merged, suggestionsLoading = false) }
        }
    }

    fun search(rawInput: String) = startSearch(rawInput, recordHistory = true)

    private fun startSearch(rawInput: String, recordHistory: Boolean) {
        val input = rawInput.trim()
        if (input.isEmpty()) {
            onQueryChanged("")
            return
        }
        suggestionJob?.cancel()
        searchJob?.cancel()
        loadMoreJob?.cancel()
        val isTextQuery = !isPlaylistUrl(input) && !looksLikeVideoReference(input)
        _uiState.update {
            it.copy(
                query = input,
                submittedQuery = input,
                loading = true,
                header = null,
                videos = emptyList(),
                error = null,
                hasSearched = true,
                showSuggestions = false,
                suggestions = emptyList(),
                suggestionsLoading = false,
                loadingMore = false,
                hasMore = false,
                loadMoreError = null,
                canPaginate = isTextQuery
            )
        }
        searchJob = viewModelScope.launch {
            if (recordHistory && isTextQuery) {
                runCatching { searchHistoryRepository.record(input) }
            }
            when {
                isPlaylistUrl(input) -> {
                    getPlaylist(input).fold(
                        onSuccess = { playlist ->
                            try {
                                app.playlistRepository.savePlaylist(playlist)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // A local persistence failure should not hide valid extraction results.
                            }
                            _uiState.update {
                                it.copy(
                                    loading = false,
                                    header = "Playlist · ${playlist.title} · ${playlist.entries.size} videos",
                                    videos = playlist.entries,
                                    error = null,
                                    hasMore = false,
                                    canPaginate = false
                                )
                            }
                        },
                        onFailure = { throwable -> showError(throwable, "Could not load this playlist.") }
                    )
                }

                looksLikeVideoReference(input) -> {
                    getVideo(input).fold(
                        onSuccess = { video ->
                            _uiState.update {
                                it.copy(
                                    loading = false,
                                    header = "Video",
                                    videos = listOf(video),
                                    error = null,
                                    hasMore = false,
                                    canPaginate = false
                                )
                            }
                        },
                        onFailure = { throwable -> showError(throwable, "Could not load this video.") }
                    )
                }

                else -> {
                    searchVideos(input, INITIAL_PAGE_SIZE, 0).fold(
                        onSuccess = { result ->
                            _uiState.update {
                                it.copy(
                                    loading = false,
                                    header = "Results for \"${result.query}\"",
                                    videos = result.videos,
                                    error = null,
                                    loadingMore = false,
                                    hasMore = result.hasMore && result.videos.isNotEmpty(),
                                    loadMoreError = null,
                                    canPaginate = true
                                )
                            }
                        },
                        onFailure = { throwable -> showError(throwable, "Search failed. Check your connection and try again.") }
                    )
                }
            }
        }
    }

    /** Loads more search results using the number of existing results as the offset. */
    fun loadMore() {
        if (_uiState.value.loadMoreError != null) return
        startLoadMore()
    }

    fun retryLoadMore() {
        if (_uiState.value.loadingMore) return
        _uiState.update { it.copy(loadMoreError = null) }
        startLoadMore()
    }

    private fun startLoadMore() {
        val state = _uiState.value
        val query = state.submittedQuery
        if (state.loading || state.loadingMore || !state.hasMore || !state.canPaginate) return
        if (query.isNullOrBlank() || state.error != null) return
        if (loadMoreJob?.isActive == true) return
        val offset = state.videos.size
        // Use the number of existing results as both the offset and (up to a cap) the next page size.
        val pageSize = offset.coerceIn(PAGE_SIZE, MAX_PAGE_SIZE)
        _uiState.update { it.copy(loadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            searchVideos(query, pageSize, offset).fold(
                onSuccess = { result ->
                    if (_uiState.value.submittedQuery != query) return@fold
                    _uiState.update { current ->
                        val existingIds = current.videos.map { it.id }.toSet()
                        val fresh = result.videos.filter { it.id !in existingIds }
                        val merged = if (fresh.isEmpty()) current.videos else current.videos + fresh
                        current.copy(
                            loadingMore = false,
                            videos = merged,
                            hasMore = result.hasMore && fresh.isNotEmpty(),
                            loadMoreError = null
                        )
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update { current ->
                        if (current.submittedQuery != query) current
                        else current.copy(
                            loadingMore = false,
                            loadMoreError = throwable.message?.take(300)
                                ?: "Could not load more results. Check your connection and try again."
                        )
                    }
                }
            )
        }
    }

    fun retry() {
        val query = _uiState.value.submittedQuery ?: _uiState.value.query
        if (query.isNotBlank()) startSearch(query, recordHistory = false)
    }

    fun removeHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { state ->
            val remainingHistory = state.history.filterNot { it.query == trimmed }
            val remainingSuggestions = state.suggestions.filterNot { it.isHistory && it.text == trimmed }
            state.copy(history = remainingHistory, suggestions = remainingSuggestions)
        }
        viewModelScope.launch { runCatching { searchHistoryRepository.remove(trimmed) } }
    }

    fun clearSearchHistory() {
        _uiState.update { state ->
            state.copy(
                history = emptyList(),
                suggestions = if (state.query.isBlank()) emptyList() else state.suggestions.filterNot { it.isHistory }
            )
        }
        viewModelScope.launch { runCatching { searchHistoryRepository.clear() } }
    }

    private fun localSuggestions(query: String, history: List<SearchHistoryEntry>): List<SearchSuggestion> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return history.asSequence()
            .map { it.query }
            .filter { it.contains(needle, ignoreCase = true) }
            .distinctBy { it.lowercase() }
            .take(5)
            .map { SearchSuggestion(it, isHistory = true) }
            .toList()
    }

    private fun showError(throwable: Throwable, fallback: String) {
        if (throwable is CancellationException) throw throwable
        _uiState.update {
            it.copy(
                loading = false,
                header = null,
                videos = emptyList(),
                error = throwable.message?.take(300) ?: fallback,
                loadingMore = false,
                hasMore = false,
                loadMoreError = null,
                canPaginate = false
            )
        }
    }

    companion object {
        const val INITIAL_PAGE_SIZE = 25
        const val PAGE_SIZE = 25
        const val MAX_PAGE_SIZE = 40
    }
}
