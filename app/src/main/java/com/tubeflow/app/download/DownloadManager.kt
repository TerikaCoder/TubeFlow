package com.tubeflow.app.download

import android.content.Context
import android.os.Environment
import com.tubeflow.app.domain.model.MediaSource
import com.tubeflow.app.domain.model.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Downloads playable media returned by the real yt-dlp extractor into
 * /sdcard/Android/media/com.tubeflow.app/video and exposes progress as a StateFlow.
 * Stream URLs and cookie headers stay in memory and are never logged.
 */
class DownloadManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    private val _tasks = MutableStateFlow(loadCompleted())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    fun storageDir(): File = ensureStorageDir()

    fun findTask(taskId: String): DownloadTask? = _tasks.value.firstOrNull { it.id == taskId }

    fun startDownload(video: VideoInfo, option: DownloadOption): String {
        val taskId = "${video.id}_${option.id}"
        if (jobs[taskId]?.isActive == true) {
            return "Already downloading ${option.label}."
        }
        val dir = ensureStorageDir()
        val safeTitle = sanitizeFileName(video.title).ifBlank { "video" }.take(60)
        val baseName = "${safeTitle}_${video.id}_${option.id}"
        val primaryExt = extensionFor(option.primary, audioOnly = option.audioOnly)
        val primaryFile = File(dir, "$baseName.$primaryExt")
        val audioFile = option.audioSource?.let { audio ->
            File(dir, "${baseName}_audio.${extensionFor(audio, audioOnly = true)}")
        }
        val task = DownloadTask(
            id = taskId,
            videoId = video.id,
            title = video.title.ifBlank { "Untitled" },
            channel = video.channel,
            channelId = video.channelId,
            channelUrl = video.channelUrl,
            thumbnailUrl = video.thumbnailUrl,
            description = video.description,
            webpageUrl = video.webpageUrl,
            filePath = primaryFile.absolutePath,
            audioFilePath = audioFile?.absolutePath,
            qualityLabel = option.qualityLabel,
            audioOnly = option.audioOnly,
            primaryMimeType = option.primary.mimeType,
            audioMimeType = option.audioSource?.mimeType,
            durationSeconds = video.durationSeconds,
            sizeBytes = 0L,
            bytesDownloaded = 0L,
            totalBytes = option.estimatedBytes,
            status = DownloadStatus.QUEUED,
            createdAt = System.currentTimeMillis()
        )
        _tasks.update { current ->
            listOf(task) + current.filterNot { it.id == taskId }
        }
        val job = scope.launch {
            runDownload(task, option, primaryFile, audioFile)
        }
        jobs[taskId] = job
        return "Download started: ${option.label}."
    }

    fun cancelDownload(taskId: String) {
        jobs[taskId]?.cancel()
        _tasks.update { current ->
            current.filterNot { it.id == taskId && it.status != DownloadStatus.COMPLETED }
        }
    }

    fun deleteDownload(task: DownloadTask) {
        jobs.remove(task.id)?.cancel()
        task.filePath?.let { File(it).delete() }
        task.audioFilePath?.let { File(it).delete() }
        task.thumbnailPath?.let { File(it).delete() }
        File(task.filePath.orEmpty() + ".part").delete()
        File(task.audioFilePath.orEmpty() + ".part").delete()
        _tasks.update { current -> current.filterNot { it.id == task.id } }
        persistCompleted()
    }

    private suspend fun runDownload(
        task: DownloadTask,
        option: DownloadOption,
        primaryFile: File,
        audioFile: File?
    ) {
        val tempFiles = ArrayList<File>()
        val targets = listOfNotNull(primaryFile, audioFile)
        val thumbnailFile = File(primaryFile.parentFile, "${primaryFile.nameWithoutExtension}_thumb.jpg")
        try {
            val plan = ArrayList<Pair<MediaSource, File>>()
            plan.add(option.primary to primaryFile)
            val audioSource = option.audioSource
            if (audioSource != null && audioFile != null) {
                plan.add(audioSource to audioFile)
            }
            _tasks.update { current ->
                current.map {
                    if (it.id == task.id) it.copy(status = DownloadStatus.DOWNLOADING) else it
                }
            }
            var completedBytes = 0L
            for ((index, entry) in plan.withIndex()) {
                val (source, target) = entry
                val temp = File(target.parentFile, target.name + ".part")
                tempFiles.add(temp)
                val remainingKnown = plan.drop(index + 1).sumOf { (media, _) ->
                    media.fileSizeBytes ?: 0L
                }
                val downloaded = downloadStream(
                    taskId = task.id,
                    source = source,
                    target = temp,
                    baseBytes = completedBytes,
                    remainingKnownBytes = remainingKnown
                )
                completedBytes += downloaded
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                tempFiles.remove(temp)
            }
            val finalSize = targets.sumOf { it.length() }
            val thumbPath = runCatching {
                val url = task.thumbnailUrl
                if (!url.isNullOrBlank() && downloadThumbnail(url, thumbnailFile)) {
                    thumbnailFile.absolutePath
                } else {
                    thumbnailFile.delete()
                    null
                }
            }.getOrNull()
            _tasks.update { current ->
                current.map {
                    if (it.id == task.id) {
                        it.copy(
                            status = DownloadStatus.COMPLETED,
                            bytesDownloaded = finalSize,
                            totalBytes = finalSize,
                            sizeBytes = finalSize,
                            thumbnailPath = thumbPath,
                            speedBytesPerSec = 0.0,
                            etaSeconds = 0L,
                            error = null
                        )
                    } else {
                        it
                    }
                }
            }
            persistCompleted()
        } catch (ce: CancellationException) {
            tempFiles.forEach { it.delete() }
            targets.forEach { it.delete() }
            thumbnailFile.delete()
            _tasks.update { current -> current.filterNot { it.id == task.id } }
            throw ce
        } catch (t: Throwable) {
            tempFiles.forEach { it.delete() }
            targets.forEach { it.delete() }
            thumbnailFile.delete()
            val message = t.message?.take(160)?.ifBlank { null } ?: "Download failed."
            _tasks.update { current ->
                current.map {
                    if (it.id == task.id) {
                        it.copy(
                            status = DownloadStatus.FAILED,
                            error = message,
                            speedBytesPerSec = 0.0,
                            etaSeconds = null
                        )
                    } else {
                        it
                    }
                }
            }
        } finally {
            jobs.remove(task.id)
        }
    }

    private suspend fun downloadStream(
        taskId: String,
        source: MediaSource,
        target: File,
        baseBytes: Long,
        remainingKnownBytes: Long
    ): Long {
        val connection = openConnection(source)
        try {
            var lastOverallBytes = baseBytes
            var lastSampleTime = System.currentTimeMillis()
            var lastUiTime = 0L
            var speed = 0.0
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val contentLength = connection.contentLengthLong
                        .takeIf { it > 0L }
                        ?: source.fileSizeBytes
                        ?: 0L
                    val estimatedTotal = if (contentLength > 0L) {
                        baseBytes + contentLength + remainingKnownBytes
                    } else {
                        0L
                    }
                    var downloaded = 0L
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiTime >= 200L) {
                            val overall = baseBytes + downloaded
                            val elapsed = (now - lastSampleTime) / 1000.0
                            if (elapsed > 0.05) {
                                val sample = (overall - lastOverallBytes) / elapsed
                                speed = if (speed <= 0.0) sample else speed * 0.6 + sample * 0.4
                                lastOverallBytes = overall
                                lastSampleTime = now
                            }
                            val total = if (estimatedTotal > 0L) maxOf(estimatedTotal, overall) else 0L
                            val eta = if (total > 0L && speed > 1.0) {
                                ((total - overall).coerceAtLeast(0L) / speed).toLong()
                            } else {
                                null
                            }
                            updateProgress(taskId, overall, total, speed, eta)
                            lastUiTime = now
                        }
                    }
                    val finalOverall = baseBytes + downloaded
                    val total = if (estimatedTotal > 0L) maxOf(estimatedTotal, finalOverall) else 0L
                    updateProgress(taskId, finalOverall, total, speed, if (total > 0L) 0L else null)
                    return downloaded
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun updateProgress(
        taskId: String,
        downloaded: Long,
        total: Long,
        speed: Double,
        etaSeconds: Long?
    ) {
        _tasks.update { current ->
            current.map {
                if (it.id == taskId) {
                    it.copy(
                        status = DownloadStatus.DOWNLOADING,
                        bytesDownloaded = downloaded,
                        totalBytes = total,
                        speedBytesPerSec = speed,
                        etaSeconds = etaSeconds
                    )
                } else {
                    it
                }
            }
        }
    }

    private fun openConnection(source: MediaSource): HttpURLConnection {
        var currentUrl = URL(source.url)
        val headers = source.headers.filterKeys { key ->
            val lower = key.lowercase()
            lower == "user-agent" || lower == "referer" || lower == "accept" ||
                lower == "accept-language" || lower == "origin" || lower == "cookie"
        }
        repeat(5) {
            val connection = (currentUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 30_000
                requestMethod = "GET"
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }
            val code = connection.responseCode
            if (code in 300..399 && code != 304) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Download redirect had no location.")
                }
                currentUrl = URL(currentUrl, location)
            } else {
                if (code !in 200..299) {
                    connection.disconnect()
                    throw IllegalStateException("Server returned HTTP $code.")
                }
                return connection
            }
        }
        throw IllegalStateException("Too many redirects while downloading.")
    }

    private fun downloadThumbnail(url: String, target: File): Boolean {
        val temp = File(target.parentFile, target.name + ".part")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 15_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            if (connection.responseCode !in 200..299) return false
            connection.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > 4L * 1024L * 1024L) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (temp.length() <= 0L) return false
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.isFile && target.length() > 0L
        } catch (t: Throwable) {
            false
        } finally {
            temp.delete()
            connection.disconnect()
        }
    }

    private fun ensureStorageDir(): File {
        val primary = File(
            Environment.getExternalStorageDirectory(),
            "Android/media/${appContext.packageName}/video"
        )
        if (primary.exists() || primary.mkdirs()) return primary
        val mediaDir = appContext.getExternalMediaDirs().firstOrNull()
        if (mediaDir != null) {
            val dir = File(mediaDir, "video")
            if (dir.exists() || dir.mkdirs()) return dir
        }
        val fallback = File(appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "video")
        fallback.mkdirs()
        return fallback
    }

    private fun loadCompleted(): List<DownloadTask> {
        val raw = prefs.getString(KEY_TASKS, null) ?: return emptyList()
        val decoded = runCatching {
            json.decodeFromString<List<DownloadTask>>(raw)
        }.getOrDefault(emptyList())
        return decoded
            .filter { task ->
                task.status == DownloadStatus.COMPLETED &&
                    !task.filePath.isNullOrBlank() &&
                    File(task.filePath).isFile &&
                    (task.audioFilePath.isNullOrBlank() || File(task.audioFilePath).isFile)
            }
            .sortedByDescending { it.createdAt }
    }

    private fun persistCompleted() {
        val completed = _tasks.value.filter { it.status == DownloadStatus.COMPLETED }
        val encoded = runCatching { json.encodeToString(completed) }.getOrNull() ?: return
        prefs.edit().putString(KEY_TASKS, encoded).apply()
    }

    private fun sanitizeFileName(value: String): String =
        value.replace(Regex("[^A-Za-z0-9._ -]+"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')

    private fun extensionFor(source: MediaSource, audioOnly: Boolean): String {
        val container = (source.container ?: "").lowercase().trimStart('.')
        val mime = source.mimeType.lowercase()
        return when {
            audioOnly && (container == "m4a" || mime.contains("audio/mp4")) -> "m4a"
            container == "m4a" -> "m4a"
            container == "mp4" || mime.contains("video/mp4") -> "mp4"
            container == "webm" || mime.contains("webm") -> "webm"
            container == "3gp" -> "3gp"
            mime.contains("audio/") -> "m4a"
            else -> "mp4"
        }
    }

    companion object {
        private const val PREFS_NAME = "tubeflow_downloads"
        private const val KEY_TASKS = "completed_tasks"
    }
}
