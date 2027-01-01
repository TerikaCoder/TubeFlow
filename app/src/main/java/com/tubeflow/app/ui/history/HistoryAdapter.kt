package com.tubeflow.app.ui.history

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
import com.tubeflow.app.domain.model.HistoryEntry
import com.tubeflow.app.ui.util.formatDuration
import com.tubeflow.app.ui.util.formatPosition
import com.tubeflow.app.ui.util.loadThumbnail

class HistoryAdapter(
    private val onOpen: (HistoryEntry) -> Unit,
    private val onDelete: (HistoryEntry) -> Unit
) : ListAdapter<HistoryEntry, HistoryAdapter.HistoryViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_history, parent, false)
        return HistoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
        val entry = getItem(position)
        holder.bind(entry)
        holder.itemView.setOnClickListener { onOpen(entry) }
        holder.deleteButton.setOnClickListener { onDelete(entry) }
    }

    class HistoryViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumbnail: ImageView = view.findViewById(R.id.history_thumbnail)
        private val title: TextView = view.findViewById(R.id.history_title)
        private val channel: TextView = view.findViewById(R.id.history_channel)
        private val progress: TextView = view.findViewById(R.id.history_progress)
        private val progressBar: LinearProgressIndicator = view.findViewById(R.id.history_progress_bar)
        val deleteButton: MaterialButton = view.findViewById(R.id.history_delete)

        fun bind(entry: HistoryEntry) {
            thumbnail.loadThumbnail(entry.thumbnailUrl)
            title.text = entry.title.ifBlank { "Untitled video" }
            channel.text = entry.channel?.takeIf { it.isNotBlank() } ?: "YouTube"
            progress.text = if (entry.positionMs > 0L) {
                "Watched ${formatPosition(entry.positionMs, entry.durationSeconds)}"
            } else {
                "Duration ${formatDuration(entry.durationSeconds)}"
            }
            val durationMs = (entry.durationSeconds ?: 0L) * 1000L
            if (durationMs > 0L && entry.positionMs > 0L) {
                progressBar.visibility = View.VISIBLE
                val fraction = (entry.positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
                progressBar.setProgressCompat((fraction * 1000).toInt(), false)
            } else {
                progressBar.visibility = View.GONE
            }
            deleteButton.contentDescription = "Remove ${title.text} from history"
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HistoryEntry>() {
            override fun areItemsTheSame(oldItem: HistoryEntry, newItem: HistoryEntry): Boolean =
                oldItem.videoId == newItem.videoId

            override fun areContentsTheSame(oldItem: HistoryEntry, newItem: HistoryEntry): Boolean =
                oldItem.copy(lastWatchedAt = 0L) == newItem.copy(lastWatchedAt = 0L)
        }
    }
}
