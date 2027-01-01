package com.tubeflow.app.domain.util

private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

fun normalizeVideoUrl(input: String): String {
    val trimmed = input.trim()
    if (YOUTUBE_ID_REGEX.matches(trimmed)) {
        return "https://www.youtube.com/watch?v=$trimmed"
    }
    return trimmed
}

fun isHttpUrl(input: String): Boolean {
    val t = input.trim().lowercase()
    return t.startsWith("http://") || t.startsWith("https://")
}

fun isPlaylistUrl(input: String): Boolean {
    val t = input.trim().lowercase()
    if (!isHttpUrl(t)) return false
    return t.contains("list=") || t.contains("/playlist") || t.contains("/channel/") || t.contains("/@")
}

fun looksLikeVideoReference(input: String): Boolean {
    val t = input.trim()
    return isHttpUrl(t) || YOUTUBE_ID_REGEX.matches(t)
}
