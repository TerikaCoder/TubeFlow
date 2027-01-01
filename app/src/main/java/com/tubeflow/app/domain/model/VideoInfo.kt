package com.tubeflow.app.domain.model

import kotlinx.serialization.Serializable

/**
 * Core metadata for a video returned by the extraction engine.
 */
@Serializable
data class VideoInfo(
    val id: String,
    val title: String,
    val channel: String? = null,
    val channelId: String? = null,
    val channelUrl: String? = null,
    val channelAvatarUrl: String? = null,
    val channelSubscriberText: String? = null,
    val channelSubscriberCount: Long? = null,
    val description: String? = null,
    val durationSeconds: Long? = null,
    val viewCount: Long? = null,
    val likeCount: Long? = null,
    val commentCount: Long? = null,
    val uploadDate: String? = null,
    val thumbnailUrl: String? = null,
    val webpageUrl: String,
    val isLive: Boolean = false,
    val playlistId: String? = null,
    val playlistIndex: Int? = null
) {
    val watchUrl: String
        get() = webpageUrl.ifBlank { "https://www.youtube.com/watch?v=$id" }
}
