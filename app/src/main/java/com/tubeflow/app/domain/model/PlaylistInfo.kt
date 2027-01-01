package com.tubeflow.app.domain.model

data class PlaylistInfo(
    val id: String? = null,
    val title: String,
    val uploader: String? = null,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val webpageUrl: String,
    val videoCount: Int = 0,
    val entries: List<VideoInfo> = emptyList()
)

data class SearchResult(
    val query: String,
    val videos: List<VideoInfo>,
    val offset: Int = 0,
    val hasMore: Boolean = false
)
