package com.tubeflow.app.ui.home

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
import com.tubeflow.app.ui.util.formatUploadDate
import com.tubeflow.app.ui.util.formatViews
import com.tubeflow.app.ui.util.loadThumbnail

class VideoAdapter(
    private val onClick: (VideoInfo) -> Unit,
    private val onChannelClick: ((VideoInfo) -> Unit)? = null
) : ListAdapter<VideoInfo, VideoAdapter.VideoViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_video_card, parent, false)
        return VideoViewHolder(view)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        val video = getItem(position)
        holder.bind(video)
        holder.itemView.setOnClickListener { onClick(video) }
        val channelClick = onChannelClick
        if (channelClick != null) {
            holder.channel.setOnClickListener { channelClick(video) }
        } else {
            holder.channel.setOnClickListener(null)
            holder.channel.isClickable = false
        }
    }

    class VideoViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumbnail: ImageView = view.findViewById(R.id.video_thumbnail)
        private val duration: TextView = view.findViewById(R.id.video_duration)
        private val title: TextView = view.findViewById(R.id.video_title)
        val channel: TextView = view.findViewById(R.id.video_channel)
        private val meta: TextView = view.findViewById(R.id.video_meta)

        fun bind(video: VideoInfo) {
            thumbnail.loadThumbnail(video.thumbnailUrl)
            title.text = video.title.ifBlank { "Untitled video" }
            channel.text = video.channel?.takeIf { it.isNotBlank() } ?: "YouTube"
            channel.contentDescription = "Open ${channel.text} channel"

            val durationText = formatDuration(video.durationSeconds, video.isLive)
            if (video.isLive) {
                duration.text = "LIVE"
                duration.visibility = View.VISIBLE
            } else if (durationText != "--:--" && durationText.isNotBlank()) {
                duration.text = durationText
                duration.visibility = View.VISIBLE
            } else {
                duration.visibility = View.GONE
            }

            val parts = ArrayList<String>(2)
            formatViews(video.viewCount).takeIf { it.isNotBlank() }?.let { parts.add(it) }
            formatUploadDate(video.uploadDate).takeIf { it.isNotBlank() }?.let { parts.add(it) }
            meta.text = parts.joinToString(" · ")
            meta.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
            itemView.contentDescription = "Play ${title.text} by ${channel.text}"
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<VideoInfo>() {
            override fun areItemsTheSame(oldItem: VideoInfo, newItem: VideoInfo): Boolean =
                oldItem.id == newItem.id && oldItem.webpageUrl == newItem.webpageUrl

            override fun areContentsTheSame(oldItem: VideoInfo, newItem: VideoInfo): Boolean =
                oldItem == newItem
        }
    }
}
