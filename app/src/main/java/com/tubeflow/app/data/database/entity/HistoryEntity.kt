package com.tubeflow.app.data.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val channel: String?,
    val thumbnailUrl: String?,
    val webpageUrl: String,
    val durationSeconds: Long?,
    val positionMs: Long,
    val lastWatchedAt: Long,
    val playbackMode: String,
    val sourceUrl: String?
)
