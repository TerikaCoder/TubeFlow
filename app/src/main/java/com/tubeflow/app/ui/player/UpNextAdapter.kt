package com.tubeflow.app.ui.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.tubeflow.app.R
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.ui.util.formatDuration
import com.tubeflow.app.ui.util.loadThumbnail

class UpNextAdapter(
    private val onClick: (Int) -> Unit
) : ListAdapter<VideoInfo, UpNextAdapter.UpNextViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UpNextViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_up_next, parent, false)
        return UpNextViewHolder(view)
    }

    override fun onBindViewHolder(holder: UpNextViewHolder, position: Int) {
        val video = getItem(position)
        holder.bind(video)
        holder.itemView.setOnClickListener {
            val index = holder.bindingAdapterPosition
            if (index != RecyclerView.NO_POSITION) onClick(index)
        }
    }

    class UpNextViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumbnail: ImageView = view.findViewById(R.id.up_next_thumbnail)
        private val title: TextView = view.findViewById(R.id.up_next_title)
        private val channel: TextView = view.findViewById(R.id.up_next_channel)
        private val duration: TextView = view.findViewById(R.id.up_next_duration)

        fun bind(video: VideoInfo) {
            thumbnail.loadThumbnail(video.thumbnailUrl)
            title.text = video.title.ifBlank { "Untitled video" }
            channel.text = video.channel?.takeIf { it.isNotBlank() } ?: "YouTube"
            val durationText = formatDuration(video.durationSeconds, video.isLive)
            duration.text = durationText
            duration.visibility = if (durationText == "--:--" || durationText.isBlank()) View.GONE else View.VISIBLE
            itemView.contentDescription = "Play next: ${title.text}"
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<VideoInfo>() {
            override fun areItemsTheSame(oldItem: VideoInfo, newItem: VideoInfo): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: VideoInfo, newItem: VideoInfo): Boolean =
                oldItem == newItem
        }
    }
}
