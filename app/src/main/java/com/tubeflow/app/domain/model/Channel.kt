package com.tubeflow.app.domain.model

/**
 * Real metadata for a YouTube channel, extracted from the channel page and yt-dlp.
 */
data class ChannelInfo(
    val id: String? = null,
    val title: String = "",
    val handle: String? = null,
    val description: String? = null,
    val subscriberCount: Long? = null,
    val subscriberText: String? = null,
    val videoCount: Long? = null,
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val channelUrl: String? = null
)

/**
 * A page of channel videos. [nextOffset] is the playlist index to request next.
 */
data class ChannelPage(
    val channel: ChannelInfo,
    val videos: List<VideoInfo>,
    val nextOffset: Int,
    val hasMore: Boolean
)
