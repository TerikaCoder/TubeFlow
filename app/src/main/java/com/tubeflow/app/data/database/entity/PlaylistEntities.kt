package com.tubeflow.app.data.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val playlistId: String,
    val title: String,
    val uploader: String?,
    val description: String?,
    val thumbnailUrl: String?,
    val webpageUrl: String,
    val videoCount: Int,
    val lastOpenedAt: Long
)

@Entity(
    tableName = "playlist_videos",
    primaryKeys = ["playlistId", "videoId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["playlistId"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("playlistId")]
)
data class PlaylistVideoEntity(
    val playlistId: String,
    val videoId: String,
    val position: Int,
    val title: String,
    val channel: String?,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
    val webpageUrl: String
)
