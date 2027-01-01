package com.tubeflow.app.data.extraction

import com.tubeflow.app.domain.model.ChannelPage
import com.tubeflow.app.domain.model.CommentInfo
import com.tubeflow.app.domain.model.CookieValidationResult
import com.tubeflow.app.domain.model.ExtractionError
import com.tubeflow.app.domain.model.ExtractionResult
import com.tubeflow.app.domain.model.PlaylistInfo
import com.tubeflow.app.domain.model.RuntimeStatus
import com.tubeflow.app.domain.model.SearchResult
import com.tubeflow.app.domain.model.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Structured Kotlin client for the embedded yt-dlp bridge.
 */
class YtDlpClient(private val python: PythonExecutor) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    suspend fun search(
        query: String,
        limit: Int,
        offset: Int,
        cookieFile: String?,
        jsRuntime: String?
    ): ExtractionResult<SearchResult> {
        val req = BridgeRequest(
            query = query,
            limit = limit,
            offset = offset,
            cookieFile = cookieFile,
            jsRuntime = jsRuntime
        )
        return execute("search", req, SearchDataDto.serializer(), 90_000) { dto ->
            SearchResult(
                query = dto.query.ifBlank { query },
                videos = dto.videos.map { it.toDomain() }.filter { it.id.isNotBlank() },
                offset = dto.offset,
                hasMore = dto.hasMore
            )
        }
    }

    suspend fun related(
        videoId: String,
        limit: Int,
        offset: Int,
        cookieFile: String?,
        jsRuntime: String?
    ): ExtractionResult<List<VideoInfo>> {
        val req = BridgeRequest(
            videoId = videoId,
            limit = limit,
            offset = offset,
            cookieFile = cookieFile,
            jsRuntime = jsRuntime
        )
        return execute("related", req, RelatedDataDto.serializer(), 90_000) { dto ->
            dto.videos.map { it.toDomain() }.filter { it.id.isNotBlank() }
        }
    }

    suspend fun shorts(
        limit: Int,
        queries: List<String>,
        cookieFile: String?,
        jsRuntime: String?
    ): ExtractionResult<List<VideoInfo>> {
        val req = BridgeRequest(
            limit = limit,
            queries = queries,
            cookieFile = cookieFile,
            jsRuntime = jsRuntime
        )
        return execute("shorts", req, ShortsDataDto.serializer(), 90_000) { dto ->
            dto.videos.map { it.toDomain() }.filter { it.id.isNotBlank() }
        }
    }

    suspend fun comments(
        videoId: String,
        limit: Int,
        cookieFile: String?,
        jsRuntime: String?
    ): ExtractionResult<List<CommentInfo>> {
        val req = BridgeRequest(
            videoId = videoId,
            limit = limit,
            cookieFile = cookieFile,
            jsRuntime = jsRuntime
        )
        return execute("comments", req, CommentsDataDto.serializer(), 60_000) { dto ->
            dto.comments.map { it.toDomain() }
                .filter { it.text.isNotBlank() || it.author.isNotBlank() }
        }
    }

    suspend fun channel(
        channelId: String?,
        channelUrl: String?,
        channelName: String?,
        offset: Int,
        limit: Int,
        cookieFile: String?,
        jsRuntime: String?
    ): ExtractionResult<ChannelPage> {
        val req = BridgeRequest(
            channelId = channelId,
            channelUrl = channelUrl,
            channelName = channelName,
            offset = offset,
            limit = limit,
            cookieFile = cookieFile,
            jsRuntime = jsRuntime
        )
        return execute("channel", req, ChannelDataDto.serializer(), 90_000) { dto ->
            dto.toDomain()
        }
    }

    suspend fun getVideo(
        url: String,
        cookieFile: String?,
        jsRuntime: String?
    ): ExtractionResult<Pair<VideoInfo, List<com.tubeflow.app.domain.model.MediaSource>>> {
        val req = BridgeRequest(url = url, cookieFile = cookieFile, jsRuntime = jsRuntime)
        return execute("get_video", req, VideoDataDto.serializer(), 90_000) { dto ->
            dto.video.toDomain() to dto.sources.map { it.toDomain() }
        }
    }

    suspend fun getPlaylist(
        url: String,
        cookieFile: String?,
        jsRuntime: String?
    ): ExtractionResult<PlaylistInfo> {
        val req = BridgeRequest(url = url, cookieFile = cookieFile, jsRuntime = jsRuntime)
        return execute("get_playlist", req, PlaylistDataDto.serializer(), 90_000) { dto ->
            dto.toDomain()
        }
    }

    suspend fun validateCookies(cookieFile: String): ExtractionResult<CookieValidationResult> {
        val req = BridgeRequest(cookieFile = cookieFile)
        return execute("validate_cookies", req, CookieDataDto.serializer(), 20_000) { dto ->
            dto.toDomain()
        }
    }

    suspend fun runtimeStatus(jsRuntime: String?, cookieFile: String?): ExtractionResult<RuntimeStatus> {
        val req = BridgeRequest(jsRuntime = jsRuntime, cookieFile = cookieFile)
        return execute("runtime_status", req, RuntimeDataDto.serializer(), 20_000) { dto ->
            dto.toDomain()
        }
    }

    private suspend fun <T, R> execute(
        function: String,
        request: BridgeRequest,
        serializer: KSerializer<T>,
        timeoutMs: Long,
        map: (T) -> R
    ): ExtractionResult<R> {
        val raw = try {
            withTimeout(timeoutMs) {
                python.call(function, json.encodeToString(BridgeRequest.serializer(), request))
            }
        } catch (e: TimeoutCancellationException) {
            return ExtractionResult.Failure(
                ExtractionError("TIMEOUT", "The extraction request timed out. Check your connection and try again.")
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return ExtractionResult.Failure(
                ExtractionError("PYTHON_ERROR", t.message?.take(300) ?: "The embedded Python engine failed.")
            )
        }

        val envelope = try {
            json.parseToJsonElement(raw).jsonObject
        } catch (t: Throwable) {
            return ExtractionResult.Failure(
                ExtractionError("PARSE_ERROR", "The extraction engine returned an unreadable response.")
            )
        }

        val ok = envelope["ok"]?.jsonPrimitive?.booleanOrNull == true
        if (!ok) {
            return ExtractionResult.Failure(parseError(envelope))
        }
        val dataElement = envelope["data"] ?: return ExtractionResult.Failure(
            ExtractionError("PARSE_ERROR", "The extraction engine returned an empty response.")
        )
        return try {
            val data = json.decodeFromJsonElement(serializer, dataElement)
            ExtractionResult.Success(map(data))
        } catch (t: Throwable) {
            ExtractionResult.Failure(
                ExtractionError("PARSE_ERROR", "The extraction engine response was incomplete.")
            )
        }
    }

    private fun parseError(envelope: JsonObject): ExtractionError {
        val errorObj = envelope["error"]?.jsonObject
        val code = errorObj?.get("code")?.jsonPrimitive?.contentOrNull ?: "EXTRACTION_FAILED"
        val message = errorObj?.get("message")?.jsonPrimitive?.contentOrNull
            ?: "The extraction engine failed."
        return ExtractionError(code, message)
    }
}
