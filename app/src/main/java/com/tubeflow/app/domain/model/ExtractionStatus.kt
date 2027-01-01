package com.tubeflow.app.domain.model

data class CookieValidationResult(
    val valid: Boolean,
    val cookieCount: Int,
    val expiredCount: Int,
    val hasLoginCookie: Boolean,
    val domainCount: Int,
    val message: String
)

data class RuntimeStatus(
    val pythonVersion: String,
    val ytDlpVersion: String,
    val ejsVersion: String? = null,
    val jsRuntimePath: String = "",
    val jsRuntimeAvailable: Boolean = false,
    val jsRuntimeName: String? = null,
    val jsRuntimeVersion: String? = null,
    val jsRuntimeError: String? = null,
    val cookieFilePresent: Boolean = false
)

data class HistoryEntry(
    val videoId: String,
    val title: String,
    val channel: String? = null,
    val thumbnailUrl: String? = null,
    val webpageUrl: String,
    val durationSeconds: Long? = null,
    val positionMs: Long = 0L,
    val lastWatchedAt: Long = 0L,
    val mode: PlaybackMode = PlaybackMode.VIDEO
)

data class SearchHistoryEntry(
    val query: String,
    val lastSearchedAt: Long
)

data class ExtractionError(
    val code: String,
    val message: String
)

sealed interface ExtractionResult<out T> {
    data class Success<T>(val value: T) : ExtractionResult<T>
    data class Failure(val error: ExtractionError) : ExtractionResult<Nothing>
}

fun <T> ExtractionResult<T>.toResult(): Result<T> = when (this) {
    is ExtractionResult.Success -> Result.success(value)
    is ExtractionResult.Failure -> Result.failure(ExtractionException(error.code, error.message))
}

class ExtractionException(
    val code: String,
    override val message: String
) : Exception(message)
