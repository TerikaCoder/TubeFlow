package com.tubeflow.app.ui.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.tubeflow.app.R
import com.tubeflow.app.domain.model.HistoryEntry
import com.tubeflow.app.ui.util.formatDurationMs
import com.tubeflow.app.ui.util.loadThumbnail

class ContinueAdapter(
    private val onClick: (HistoryEntry) -> Unit
) : ListAdapter<HistoryEntry, ContinueAdapter.ContinueViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ContinueViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_continue, parent, false)
        return ContinueViewHolder(view)
    }

    override fun onBindViewHolder(holder: ContinueViewHolder, position: Int) {
        val entry = getItem(position)
        holder.bind(entry)
        holder.itemView.setOnClickListener { onClick(entry) }
    }

    class ContinueViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumbnail: ImageView = view.findViewById(R.id.continue_thumbnail)
        private val title: TextView = view.findViewById(R.id.continue_title)
        private val channel: TextView = view.findViewById(R.id.continue_channel)
        private val progressLabel: TextView = view.findViewById(R.id.continue_progress)
        private val progressBar: LinearProgressIndicator = view.findViewById(R.id.continue_progress_bar)

        fun bind(entry: HistoryEntry) {
            thumbnail.loadThumbnail(entry.thumbnailUrl)
            title.text = entry.title.ifBlank { "Untitled video" }
            channel.text = entry.channel?.takeIf { it.isNotBlank() } ?: "YouTube"
            progressLabel.text = "Resume at ${formatDurationMs(entry.positionMs)}"
            val durationMs = (entry.durationSeconds ?: 0L) * 1000L
            if (durationMs > 0L && entry.positionMs > 0L) {
                val fraction = (entry.positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
                progressBar.visibility = View.VISIBLE
                progressBar.setProgressCompat((fraction * 1000).toInt(), false)
            } else {
                progressBar.visibility = View.GONE
            }
            itemView.contentDescription = "Resume ${title.text} at ${formatDurationMs(entry.positionMs)}"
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
