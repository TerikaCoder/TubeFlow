package com.tubeflow.app.domain.usecase

import com.tubeflow.app.data.settings.SettingsRepository
import com.tubeflow.app.domain.model.ChannelPage
import com.tubeflow.app.domain.model.ExtractionException
import com.tubeflow.app.domain.model.PlaybackMode
import com.tubeflow.app.domain.model.PlaylistInfo
import com.tubeflow.app.domain.model.ResolvedMedia
import com.tubeflow.app.domain.model.SearchResult
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.domain.repository.HistoryRepository
import com.tubeflow.app.domain.repository.SearchHistoryRepository
import com.tubeflow.app.domain.repository.VideoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class SearchVideosUseCase(private val repository: VideoRepository) {
    suspend operator fun invoke(query: String, limit: Int = 25, offset: Int = 0): Result<SearchResult> =
        repository.search(query, limit, offset)
}

data class HomeFeed(
    val videos: List<VideoInfo>,
    val label: String,
    val subtitle: String,
    val hasMore: Boolean = true
)

/**
 * Builds a personalized Home feed from real interest signals:
 * 1. Videos related to the most recently watched video (YouTube Mix / up-next).
 * 2. Videos matching the user's recent search-history queries.
 * 3. The configured fallback query only when there are few or no interest signals, or to top up.
 * Watched videos are excluded and duplicates are removed.
 *
 * Subsequent pages use [offset] (the number of videos already displayed) to load more from
 * the same real sources, excluding anything already shown.
 */
class LoadHomeFeedUseCase(
    private val repository: VideoRepository,
    private val historyRepository: HistoryRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
    private val settingsRepository: SettingsRepository
) {
    suspend operator fun invoke(
        offset: Int = 0,
        limit: Int = 30,
        excludeIds: Set<String> = emptySet()
    ): Result<HomeFeed> {
        val recentHistory = safe { historyRepository.recent(8) }.orEmpty()
        val watchedIds = safe { historyRepository.recent(80) }.orEmpty().map { it.videoId }.toSet()
        val recentSearches = safe { searchHistoryRepository.recent(8) }.orEmpty()
        val seedVideos = recentHistory
            .filter { it.videoId.isNotBlank() }
            .distinctBy { it.videoId }
            .take(MAX_RELATED_SEEDS)
        val searchQueries = recentSearches
            .map { it.query.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(MAX_SEARCH_SEEDS)
        val fallbackQuery = settingsRepository.current().homeQuery
        val initial = offset <= 0
        val wanted = if (initial) limit.coerceIn(1, 60) else limit.coerceIn(1, 40)
        val perSourceLimit = if (initial) {
            (wanted / 2).coerceIn(12, 24)
        } else {
            (wanted + 8).coerceAtMost(50)
        }

        val collected = LinkedHashMap<String, VideoInfo>()
        val excluded = excludeIds + watchedIds
        var lastError: Throwable? = null
        var anySuccess = false
        var addedFromRelated = 0
        var addedFromSearches = 0

        fun addOne(video: VideoInfo): Boolean {
            if (video.id.isBlank()) return false
            if (video.id in excluded) return false
            if (collected.containsKey(video.id)) return false
            collected[video.id] = video
            return true
        }

        fun shortTitle(value: String): String =
            if (value.length <= 48) value else value.take(45).trimEnd() + "…"

        // Every watched video and every recent search contributes its own related list. Results
        // are interleaved round-robin so recommendations stay broad and related to each interest
        // instead of being dominated by a single seed.
        val sourceLists = ArrayList<List<VideoInfo>>()
        var relatedListCount = 0

        // Fetch all interests in parallel so the feed stays broad without making startup slower.
        val fetched = coroutineScope {
            val jobs = ArrayList<kotlinx.coroutines.Deferred<Pair<Boolean, Result<List<VideoInfo>>>>>()
            for (seed in seedVideos) {
                jobs.add(async {
                    true to runCatchingCancellable {
                        repository.getRelated(seed.videoId, perSourceLimit, offset)
                    }
                })
            }
            for (query in searchQueries) {
                jobs.add(async {
                    false to runCatchingCancellable {
                        repository.search(query, perSourceLimit, offset).map { it.videos }
                    }
                })
            }
            jobs.awaitAll()
        }
        for ((isRelated, result) in fetched) {
            result.onSuccess { list ->
                anySuccess = true
                if (list.isNotEmpty()) {
                    sourceLists.add(list)
                    if (isRelated) relatedListCount += 1
                }
            }
            result.exceptionOrNull()?.let { lastError = it }
        }

        val indices = IntArray(sourceLists.size)
        while (collected.size < wanted) {
            var progressed = false
            for (i in sourceLists.indices) {
                val list = sourceLists[i]
                while (indices[i] < list.size) {
                    val video = list[indices[i]++]
                    if (addOne(video)) {
                        if (i < relatedListCount) addedFromRelated += 1 else addedFromSearches += 1
                        progressed = true
                        break
                    }
                }
                if (collected.size >= wanted) break
            }
            if (!progressed) break
        }

        // Top up with the configured fallback query when interests are missing or produce too few
        // fresh results for this page.
        if (collected.size < wanted) {
            val remaining = wanted - collected.size
            val fallback = runCatchingCancellable {
                repository.search(fallbackQuery, (remaining + 8).coerceAtMost(50), offset)
            }
            fallback.onSuccess { search ->
                anySuccess = true
                for (video in search.videos) {
                    if (collected.size >= wanted) break
                    addOne(video)
                }
            }
            fallback.exceptionOrNull()?.let { lastError = it }
        }

        if (collected.isEmpty() && !anySuccess) {
            return Result.failure(
                lastError ?: ExtractionException(
                    "FEED_EMPTY",
                    if (initial) {
                        "No recommendations could be loaded. Check your connection and try again."
                    } else {
                        "Could not load more videos. Check your connection and try again."
                    }
                )
            )
        }
        val page = collected.values.take(wanted).toList()
        if (page.isEmpty() && lastError != null && !anySuccess) {
            return Result.failure(lastError!!)
        }

        val subtitle = if (!initial) {
            ""
        } else {
            buildString {
                val seed = seedVideos.firstOrNull()
                if (addedFromRelated > 0 && seed != null) {
                    append("Because you watched ")
                    append(shortTitle(seed.title.ifBlank { "recent videos" }))
                    if (seedVideos.size > 1) append(" + similar videos")
                }
                if (addedFromSearches > 0 && searchQueries.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append("Matched to your searches for ")
                    append(searchQueries.take(2).joinToString(", ") { "\"$it\"" })
                }
                if (isEmpty()) append("Popular right now on YouTube")
            }
        }
        return Result.success(
            HomeFeed(
                videos = page,
                label = "Recommended for you",
                subtitle = subtitle,
                hasMore = page.isNotEmpty()
            )
        )
    }

    private suspend fun <T> runCatchingCancellable(block: suspend () -> Result<T>): Result<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private suspend fun <T> safe(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val MAX_RELATED_SEEDS = 3
        private const val MAX_SEARCH_SEEDS = 3
    }
}

/**
 * Shorts are derived from the user's recent search history (plus recent watch history as a
 * secondary signal). When the user has no history yet the bridge falls back to general
 * short-form queries so the tab is never empty.
 */
class LoadShortsUseCase(
    private val repository: VideoRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
    private val historyRepository: HistoryRepository
) {
    suspend operator fun invoke(limit: Int = 16): Result<List<VideoInfo>> {
        val searchQueries = safe { searchHistoryRepository.recent(8) }.orEmpty()
            .map { it.query.trim() }
            .filter { it.isNotEmpty() }
        val queries = if (searchQueries.isNotEmpty()) {
            searchQueries.distinctBy { it.lowercase() }.take(4)
        } else {
            safe { historyRepository.recent(3) }.orEmpty()
                .mapNotNull { entry ->
                    entry.title.takeIf { it.isNotBlank() }?.take(64)
                }
                .distinctBy { it.lowercase() }
                .take(2)
        }
        return repository.getShorts(limit, queries)
    }

    private suspend fun <T> safe(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

class GetVideoUseCase(private val repository: VideoRepository) {
    suspend operator fun invoke(urlOrId: String): Result<VideoInfo> =
        repository.getVideo(urlOrId)
}

class GetPlaylistUseCase(private val repository: VideoRepository) {
    suspend operator fun invoke(url: String): Result<PlaylistInfo> =
        repository.getPlaylist(url)
}

class ResolvePlaybackUseCase(private val repository: VideoRepository) {
    suspend operator fun invoke(
        videoUrl: String,
        mode: PlaybackMode,
        preferredHeight: Int?
    ): Result<ResolvedMedia> = repository.resolveMedia(videoUrl, mode, preferredHeight)
}

class LoadRelatedUseCase(private val repository: VideoRepository) {
    suspend operator fun invoke(
        videoId: String,
        limit: Int = 20,
        offset: Int = 0
    ): Result<List<VideoInfo>> =
        repository.getRelated(videoId, limit, offset)
}

class LoadChannelUseCase(private val repository: VideoRepository) {
    suspend operator fun invoke(
        channelId: String?,
        channelUrl: String?,
        channelName: String?,
        offset: Int = 0,
        limit: Int = 24
    ): Result<ChannelPage> =
        repository.getChannel(channelId, channelUrl, channelName, offset, limit)
}
