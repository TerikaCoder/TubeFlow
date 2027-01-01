package com.tubeflow.app.data.settings

import android.content.Context
import com.tubeflow.app.domain.model.VideoInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CachedHomeFeed(
    val query: String,
    val savedAtMs: Long = 0L,
    val videos: List<VideoInfo> = emptyList()
)

/**
 * Persists the last successful first page of the Home feed so the tab can paint real
 * content immediately on launch while a fresh feed is fetched from yt-dlp in the background.
 */
class HomeFeedCache(context: Context) {
    private val file = File(context.applicationContext.filesDir, "home_feed_cache.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(query: String): CachedHomeFeed? = runCatching {
        if (!file.isFile) return@runCatching null
        val cached = json.decodeFromString<CachedHomeFeed>(file.readText())
        if (cached.query != query || cached.videos.isEmpty()) null else cached
    }.getOrNull()

    fun save(query: String, videos: List<VideoInfo>) {
        if (videos.isEmpty()) return
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(
                json.encodeToString(
                    CachedHomeFeed(
                        query = query,
                        savedAtMs = System.currentTimeMillis(),
                        videos = videos
                    )
                )
            )
            if (file.exists()) file.delete()
            if (!temp.renameTo(file)) {
                file.writeText(temp.readText())
                temp.delete()
            }
        }
    }
}
