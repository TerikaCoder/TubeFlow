package com.tubeflow.app.ui.downloads

import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.tubeflow.app.R
import com.tubeflow.app.download.DownloadStatus
import com.tubeflow.app.download.DownloadTask
import com.tubeflow.app.ui.util.formatBytes
import com.tubeflow.app.ui.util.formatEta
import com.tubeflow.app.ui.util.formatTransferSpeed
import com.tubeflow.app.ui.util.loadThumbnail
import java.io.File

sealed interface DownloadListItem {
    data class Header(val title: String) : DownloadListItem
    data class Task(val task: DownloadTask) : DownloadListItem
}

class DownloadsAdapter(
    private val onOpen: (DownloadTask) -> Unit,
    private val onDelete: (DownloadTask) -> Unit,
    private val onCancel: (DownloadTask) -> Unit
) : ListAdapter<DownloadListItem, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is DownloadListItem.Header -> TYPE_HEADER
        is DownloadListItem.Task -> TYPE_TASK
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderViewHolder(inflater.inflate(R.layout.item_download_header, parent, false))
        } else {
            TaskViewHolder(inflater.inflate(R.layout.item_download, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is DownloadListItem.Header -> (holder as HeaderViewHolder).bind(item)
            is DownloadListItem.Task -> (holder as TaskViewHolder).bind(item.task, onOpen, onDelete, onCancel)
        }
    }

    class HeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.download_header_title)

        fun bind(item: DownloadListItem.Header) {
            title.text = item.title
        }
    }

    class TaskViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumbnail: ImageView = view.findViewById(R.id.download_thumbnail)
        private val audioBadge: ImageView = view.findViewById(R.id.download_audio_badge)
        private val title: TextView = view.findViewById(R.id.download_title)
        private val channel: TextView = view.findViewById(R.id.download_channel)
        private val meta: TextView = view.findViewById(R.id.download_meta)
        private val progressBar: LinearProgressIndicator = view.findViewById(R.id.download_progress_bar)
        private val detail: TextView = view.findViewById(R.id.download_progress_detail)
        private val action: MaterialButton = view.findViewById(R.id.download_action)

        fun bind(
            task: DownloadTask,
            onOpen: (DownloadTask) -> Unit,
            onDelete: (DownloadTask) -> Unit,
            onCancel: (DownloadTask) -> Unit
        ) {
            val completed = task.status == DownloadStatus.COMPLETED
            val thumbUrl = task.thumbnailPath
                ?.takeIf { File(it).isFile }
                ?.let { Uri.fromFile(File(it)).toString() }
                ?: task.thumbnailUrl
            thumbnail.loadThumbnail(thumbUrl)
            audioBadge.visibility = if (task.audioOnly) View.VISIBLE else View.GONE
            title.text = task.title.ifBlank { "Untitled" }
            channel.text = task.channel?.takeIf { it.isNotBlank() } ?: "YouTube"
            val qualityText = if (task.audioOnly) "Audio" else task.qualityLabel

            if (completed) {
                meta.text = "$qualityText · ${formatBytes(task.sizeBytes)}"
                progressBar.visibility = View.GONE
                detail.visibility = View.GONE
                action.setIconResource(R.drawable.ic_delete)
                action.contentDescription = itemView.context.getString(R.string.download_delete)
                action.setOnClickListener { onDelete(task) }
                itemView.isClickable = true
                itemView.isFocusable = true
                itemView.alpha = 1f
                itemView.setOnClickListener { onOpen(task) }
            } else {
                itemView.setOnClickListener(null)
                itemView.isClickable = false
                itemView.isFocusable = false
                action.setIconResource(R.drawable.ic_close)
                action.contentDescription = itemView.context.getString(R.string.download_cancel)
                action.setOnClickListener { onCancel(task) }

                when (task.status) {
                    DownloadStatus.DOWNLOADING -> {
                        val total = task.totalBytes
                        meta.text = if (total > 0L) {
                            "$qualityText · ${formatBytes(task.bytesDownloaded)} / ${formatBytes(total)}"
                        } else {
                            "$qualityText · ${formatBytes(task.bytesDownloaded)}"
                        }
                        progressBar.visibility = View.VISIBLE
                        if (total > 0L) {
                            progressBar.isIndeterminate = false
                            val percent = ((task.bytesDownloaded * 1000L) / total).toInt().coerceIn(0, 1000)
                            progressBar.setProgressCompat(percent, false)
                        } else {
                            progressBar.isIndeterminate = true
                        }
                        detail.visibility = View.VISIBLE
                        detail.text = buildProgressDetail(task)
                    }
                    DownloadStatus.QUEUED -> {
                        meta.text = "$qualityText · Queued"
                        progressBar.visibility = View.VISIBLE
                        progressBar.isIndeterminate = true
                        detail.visibility = View.VISIBLE
                        detail.text = itemView.context.getString(R.string.download_waiting)
                    }
                    DownloadStatus.FAILED -> {
                        meta.text = "$qualityText · Failed"
                        progressBar.visibility = View.GONE
                        detail.visibility = View.VISIBLE
                        detail.text = task.error?.takeIf { it.isNotBlank() }
                            ?: itemView.context.getString(R.string.download_failed)
                    }
                    DownloadStatus.COMPLETED -> Unit
                }
            }
        }

        private fun buildProgressDetail(task: DownloadTask): String {
            val parts = ArrayList<String>(3)
            if (task.totalBytes > 0L) {
                val percent = ((task.bytesDownloaded * 100L) / task.totalBytes).coerceIn(0L, 100L)
                parts.add("$percent%")
            }
            val speed = formatTransferSpeed(task.speedBytesPerSec)
            if (speed.isNotBlank()) parts.add(speed)
            val eta = formatEta(task.etaSeconds)
            if (eta.isNotBlank() && task.speedBytesPerSec > 0.0) parts.add("$eta left")
            return if (parts.isEmpty()) itemView.context.getString(R.string.download_starting) else parts.joinToString(" · ")
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_TASK = 1

        private val DIFF = object : DiffUtil.ItemCallback<DownloadListItem>() {
            override fun areItemsTheSame(oldItem: DownloadListItem, newItem: DownloadListItem): Boolean =
                when {
                    oldItem is DownloadListItem.Header && newItem is DownloadListItem.Header ->
                        oldItem.title == newItem.title
                    oldItem is DownloadListItem.Task && newItem is DownloadListItem.Task ->
                        oldItem.task.id == newItem.task.id
                    else -> false
                }

            override fun areContentsTheSame(oldItem: DownloadListItem, newItem: DownloadListItem): Boolean =
                oldItem == newItem
        }
    }
}
