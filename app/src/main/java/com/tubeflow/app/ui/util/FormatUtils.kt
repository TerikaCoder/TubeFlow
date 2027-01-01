package com.tubeflow.app.ui.util

import java.util.Locale

fun formatDuration(seconds: Long?, isLive: Boolean = false): String {
    if (isLive) return "LIVE"
    if (seconds == null || seconds < 0L) return "--:--"
    val total = seconds
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val secs = total % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, secs)
    }
}

fun formatDurationMs(milliseconds: Long): String = formatDuration(milliseconds / 1000L)

fun formatPosition(positionMs: Long, durationSeconds: Long?): String {
    val pos = formatDurationMs(positionMs.coerceAtLeast(0L))
    val total = if (durationSeconds != null && durationSeconds > 0L) formatDuration(durationSeconds) else "--:--"
    return "$pos / $total"
}

fun formatViews(count: Long?): String {
    if (count == null || count < 0L) return ""
    return when {
        count >= 1_000_000_000L -> String.format(Locale.US, "%.1fB views", count / 1_000_000_000.0)
        count >= 1_000_000L -> String.format(Locale.US, "%.1fM views", count / 1_000_000.0)
        count >= 1_000L -> String.format(Locale.US, "%.1fK views", count / 1_000.0)
        else -> "$count views"
    }
}

fun formatUploadDate(uploadDate: String?): String {
    if (uploadDate.isNullOrBlank() || uploadDate.length < 8) return ""
    return "${uploadDate.substring(0, 4)}-${uploadDate.substring(4, 6)}-${uploadDate.substring(6, 8)}"
}

fun qualityLabel(height: Int?): String = height?.let { "${it}p" } ?: "Auto"

val QUALITY_HEIGHTS: List<Int?> = listOf(null, 2160, 1440, 1080, 720, 480, 360, 240)

private fun compactNumber(value: Double, suffix: String): String {
    val formatted = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    return "$formatted$suffix"
}

fun formatCompactCount(count: Long?): String {
    if (count == null || count < 0L) return ""
    return when {
        count >= 1_000_000_000L -> compactNumber(count / 1_000_000_000.0, "B")
        count >= 1_000_000L -> compactNumber(count / 1_000_000.0, "M")
        count >= 1_000L -> compactNumber(count / 1_000.0, "K")
        else -> count.toString()
    }
}

fun formatLikes(count: Long?): String {
    val value = formatCompactCount(count)
    if (value.isEmpty()) return ""
    return if (count == 1L) "1 like" else "$value likes"
}

fun formatCommentsCount(count: Long?): String {
    val value = formatCompactCount(count)
    if (value.isEmpty()) return ""
    return if (count == 1L) "1 comment" else "$value comments"
}

fun formatSubscriberCount(count: Long?): String {
    if (count == null || count < 0L) return ""
    val label = if (count == 1L) "subscriber" else "subscribers"
    return when {
        count >= 1_000_000_000L -> "${compactNumber(count / 1_000_000_000.0, "B")} $label"
        count >= 1_000_000L -> "${compactNumber(count / 1_000_000.0, "M")} $label"
        count >= 1_000L -> "${compactNumber(count / 1_000.0, "K")} $label"
        else -> "$count $label"
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    }
}

fun formatTransferSpeed(bytesPerSecond: Double): String {
    if (bytesPerSecond <= 0.0) return ""
    return "${formatBytes(bytesPerSecond.toLong().coerceAtLeast(1L))}/s"
}

fun formatEta(seconds: Long?): String {
    if (seconds == null || seconds < 0L) return ""
    return when {
        seconds >= 3600L -> String.format(Locale.US, "%d:%02d:%02d", seconds / 3600L, (seconds % 3600L) / 60L, seconds % 60L)
        else -> String.format(Locale.US, "%d:%02d", seconds / 60L, seconds % 60L)
    }
}

fun formatVideoCount(count: Long?): String {
    if (count == null || count < 0L) return ""
    val label = if (count == 1L) "video" else "videos"
    return when {
        count >= 1_000_000_000L -> "${compactNumber(count / 1_000_000_000.0, "B")} $label"
        count >= 1_000_000L -> "${compactNumber(count / 1_000_000.0, "M")} $label"
        count >= 1_000L -> "${compactNumber(count / 1_000.0, "K")} $label"
        else -> "$count $label"
    }
}
