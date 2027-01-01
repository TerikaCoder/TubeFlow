package com.tubeflow.app.domain.model

/**
 * A single read-only YouTube comment (or reply) extracted by yt-dlp.
 */
data class CommentInfo(
    val id: String,
    val author: String,
    val text: String,
    val likeCount: Long? = null,
    val publishedTime: String? = null,
    val isReply: Boolean = false,
    val isUploader: Boolean = false,
    val isPinned: Boolean = false
)
