package com.tubeflow.app.ui.util

import java.util.regex.Pattern

private val VIDEO_ID_PATTERN: Pattern = Pattern.compile(
    "(?:v=|/shorts/|youtu\\.be/|/embed/|/live/|/v/)([A-Za-z0-9_-]{11})"
)
private val BARE_ID_PATTERN: Pattern = Pattern.compile("^[A-Za-z0-9_-]{11}$")

/** Extracts an 11-character YouTube video id from common URL shapes or a bare id. */
fun extractVideoId(urlOrId: String): String? {
    val input = urlOrId.trim()
    if (input.isEmpty()) return null
    if (BARE_ID_PATTERN.matcher(input).matches()) return input
    val matcher = VIDEO_ID_PATTERN.matcher(input)
    return if (matcher.find()) matcher.group(1) else null
}
