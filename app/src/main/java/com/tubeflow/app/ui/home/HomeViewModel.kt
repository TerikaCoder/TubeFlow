package com.tubeflow.app.ui.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.domain.model.HistoryEntry
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.usecase.LoadHomeFeedUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val videos: List<VideoInfo> = emptyList(),
    val continueWatching: List<HistoryEntry> = emptyList(),
    val feedLabel: String = "Recommended for you",
    val feedSubtitle: String = "",
    val error: String? = null,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val loadMoreError: String? = null
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TubeFlowApplication
    private val loadHomeFeed = LoadHomeFeedUseCase(
        repository = app.videoRepository,
        historyRepository = app.historyRepository,
        searchHistoryRepository = app.searchHistoryRepository,
        settingsRepository = app.settingsRepository
    )

    private val cachedHome = app.homeFeedCache.load(app.settingsRepository.current().homeQuery)

    private val _uiState = MutableStateFlow(
        if (cachedHome != null) {
            // Show the last successful feed immediately; loading stays true so pagination waits
            // for the background refresh, but the loading overlay is skipped when videos exist.
            HomeUiState(loading = true, videos = cachedHome.videos)
        } else {
            HomeUiState()
        }
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var feedStale = false
    private var lastSignalSignature: String? = null

    init {
        viewModelScope.launch {
            combine(
                app.historyRepository.observeHistory(),
                app.searchHistoryRepository.observeRecent(8)
            ) { history, searches -> history to searches }
                .collect { (entries, searches) ->
                    val continueEntries = entries.filter { entry ->
                        entry.positionMs > 0L && (
                            entry.durationSeconds == null ||
                                entry.durationSeconds <= 0L ||
                                entry.positionMs < entry.durationSeconds * 1000L - 2_000L
                            )
                    }.take(12)
                    _uiState.update { it.copy(continueWatching = continueEntries) }

                    // Reload the feed when the set of recent watched videos or search queries
                    // changes, but not on every periodic progress save.
                    val signature = entries.take(5).joinToString("|") { it.videoId } +
                        "::" + searches.joinToString("|") { it.query }
                    if (lastSignalSignature == null) {
                        lastSignalSignature = signature
                    } else if (signature != lastSignalSignature) {
                        lastSignalSignature = signature
                        feedStale = true
                    }
                }
        }
        loadFeed(refresh = false)
    }

    /** Called from HomeFragment.onResume: rebuild the feed if interests changed while away. */
    fun onResume() {
        if (feedStale) {
            feedStale = false
            loadFeed(refresh = false)
        }
    }

    fun refresh() {
        feedStale = false
        loadFeed(refresh = true)
    }

    fun retry() = loadFeed(refresh = false)

    private fun loadFeed(refresh: Boolean) {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        val showingCached = _uiState.value.videos.isNotEmpty() && !refresh
        loadJob = viewModelScope.launch {
            _uiState.update { current ->
                current.copy(
                    // Keep loading=true while a cached page is on screen so loadMore waits for
                    // the fresh page; HomeFragment hides the overlay whenever videos exist.
                    loading = !refresh,
                    refreshing = refresh,
                    error = null,
                    loadingMore = false,
                    loadMoreError = null
                )
            }
            // Let the cached list paint its first frame before the Python/yt-dlp refresh starts.
            if (showingCached) delay(180)
            val cacheQuery = app.settingsRepository.current().homeQuery
            loadHomeFeed(offset = 0, limit = INITIAL_PAGE_SIZE).fold(
                onSuccess = { result ->
                    _uiState.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            videos = result.videos,
                            feedLabel = result.label,
                            feedSubtitle = result.subtitle,
                            error = null,
                            loadingMore = false,
                            hasMore = result.hasMore && result.videos.isNotEmpty(),
                            loadMoreError = null
                        )
                    }
                    viewModelScope.launch(Dispatchers.IO) {
                        app.homeFeedCache.save(cacheQuery, result.videos)
                    }
                },
                onFailure = { throwable ->
                    if (throwable is CancellationException) throw throwable
                    _uiState.update {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            hasMore = false,
                            error = throwable.message?.take(300)
                                ?: "Could not load the Home feed. Check your connection and try again."
                        )
                    }
                }
            )
        }
    }

    /** Loads the next page using the current video count as the offset. */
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
        if (state.loading || state.refreshing || state.loadingMore || !state.hasMore) return
        if (loadMoreJob?.isActive == true) return
        if (state.videos.isEmpty()) return
        val offset = state.videos.size
        // Use the number of existing videos as both the offset and (up to a cap) the next page size.
        val pageSize = offset.coerceIn(PAGE_SIZE, MAX_PAGE_SIZE)
        val existingIds = state.videos.map { it.id }.toSet()
        _uiState.update { it.copy(loadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            loadHomeFeed(
                offset = offset,
                limit = pageSize,
                excludeIds = existingIds
            ).fold(
                onSuccess = { page ->
                    _uiState.update { current ->
                        val currentIds = current.videos.map { it.id }.toSet()
                        val fresh = page.videos.filter { it.id !in currentIds }
                        val merged = if (fresh.isEmpty()) current.videos else current.videos + fresh
                        current.copy(
                            loadingMore = false,
                            videos = merged,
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
                                ?: "Could not load more videos. Check your connection and try again."
                        )
                    }
                }
            )
        }
    }

    companion object {
        const val INITIAL_PAGE_SIZE = 30
        const val PAGE_SIZE = 20
        const val MAX_PAGE_SIZE = 40
    }
}
