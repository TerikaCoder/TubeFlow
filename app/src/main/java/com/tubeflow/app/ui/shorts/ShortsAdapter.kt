package com.tubeflow.app.ui.shorts

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.tubeflow.app.R
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.ui.util.formatCompactCount

sealed interface ShortPageState {
    data object Loading : ShortPageState
    data object Ready : ShortPageState
    data class Error(val message: String) : ShortPageState
}

/**
 * Pages for the vertical Shorts ViewPager2. Only the active page's PlayerView is attached to
 * the shared MediaController so ExoPlayer's single video surface is never bound twice.
 */
class ShortsAdapter(
    private val onRetry: (Int) -> Unit,
    private val onTap: (Int) -> Unit,
    private val onChannelClick: ((VideoInfo) -> Unit)? = null,
    private val onCommentsClick: ((Int) -> Unit)? = null
) : RecyclerView.Adapter<ShortsAdapter.ShortViewHolder>() {

    private var items: List<VideoInfo> = emptyList()
    private val resolvedVideos = mutableMapOf<Int, VideoInfo>()
    private val pageStates = mutableMapOf<Int, ShortPageState>()
    private val boundHolders = mutableMapOf<Int, ShortViewHolder>()
    private var player: Player? = null
    private var activePosition = RecyclerView.NO_POSITION

    fun submit(videos: List<VideoInfo>) {
        boundHolders.values.forEach { it.attach(null) }
        boundHolders.clear()
        pageStates.clear()
        resolvedVideos.clear()
        items = videos
        activePosition = RecyclerView.NO_POSITION
        notifyDataSetChanged()
    }

    fun videoAt(position: Int): VideoInfo? = resolvedVideos[position] ?: items.getOrNull(position)

    fun updateVideo(position: Int, video: VideoInfo) {
        resolvedVideos[position] = video
        boundHolders[position]?.bindCounts(video)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ShortViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_short, parent, false)
        return ShortViewHolder(view)
    }

    override fun onBindViewHolder(holder: ShortViewHolder, position: Int) {
        val video = videoAt(position) ?: return
        boundHolders[position] = holder
        holder.bind(video)
        holder.itemView.setOnClickListener { onTap(position) }
        holder.retryButton.setOnClickListener { onRetry(position) }
        holder.commentsButton.setOnClickListener { onCommentsClick?.invoke(position) }
        holder.commentsButton.isEnabled = onCommentsClick != null
        val channelClick = onChannelClick
        if (channelClick != null) {
            holder.channel.setOnClickListener { channelClick(video) }
        } else {
            holder.channel.setOnClickListener(null)
            holder.channel.isClickable = false
        }
        holder.applyState(pageStates[position] ?: ShortPageState.Loading)
        holder.attach(if (position == activePosition) player else null)
    }

    override fun onViewRecycled(holder: ShortViewHolder) {
        val key = boundHolders.entries.firstOrNull { it.value === holder }?.key
        if (key != null) {
            boundHolders.remove(key)
        }
        holder.attach(null)
    }

    fun setActive(position: Int) {
        if (activePosition == position) {
            boundHolders[position]?.attach(player)
            return
        }
        boundHolders[activePosition]?.attach(null)
        activePosition = position
        boundHolders[position]?.attach(player)
    }

    fun setPlayer(player: Player?) {
        this.player = player
        boundHolders[activePosition]?.attach(player)
    }

    fun setState(position: Int, state: ShortPageState) {
        pageStates[position] = state
        boundHolders[position]?.applyState(state)
    }

    fun setStatus(position: Int, status: String) {
        if (pageStates[position] == ShortPageState.Ready) {
            boundHolders[position]?.setStatus(status)
        }
    }

    fun detachAll() {
        player = null
        boundHolders.values.forEach { it.attach(null) }
        boundHolders.clear()
        activePosition = RecyclerView.NO_POSITION
    }

    class ShortViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val playerView: PlayerView = view.findViewById(R.id.short_player)
        private val progress: ProgressBar = view.findViewById(R.id.short_progress)
        private val title: TextView = view.findViewById(R.id.short_title)
        val channel: TextView = view.findViewById(R.id.short_channel)
        private val status: TextView = view.findViewById(R.id.short_status)
        val retryButton: MaterialButton = view.findViewById(R.id.short_retry_button)
        private val likeBox: View = view.findViewById(R.id.short_like_box)
        private val likeCount: TextView = view.findViewById(R.id.short_like_count)
        val commentsButton: View = view.findViewById(R.id.short_comments_button)
        private val commentCount: TextView = view.findViewById(R.id.short_comment_count)

        fun bind(video: VideoInfo) {
            title.text = video.title.ifBlank { "Short" }
            channel.text = video.channel?.takeIf { it.isNotBlank() } ?: "YouTube"
            channel.contentDescription = "Open ${channel.text} channel"
            status.text = "Loading…"
            bindCounts(video)
        }

        fun bindCounts(video: VideoInfo) {
            val likes = formatCompactCount(video.likeCount)
            likeCount.text = likes.ifBlank { "—" }
            likeBox.contentDescription = if (likes.isBlank()) {
                "Likes unavailable"
            } else {
                "Likes: $likes"
            }
            val comments = formatCompactCount(video.commentCount)
            commentCount.text = comments.ifBlank { "—" }
            commentsButton.contentDescription = if (comments.isBlank()) {
                "Comments"
            } else {
                "Comments: $comments"
            }
        }

        fun attach(newPlayer: Player?) {
            if (playerView.player !== newPlayer) {
                playerView.player = newPlayer
            }
        }

        fun applyState(state: ShortPageState) {
            when (state) {
                is ShortPageState.Loading -> {
                    progress.visibility = View.VISIBLE
                    retryButton.visibility = View.GONE
                    status.text = "Loading…"
                }

                is ShortPageState.Ready -> {
                    progress.visibility = View.GONE
                    retryButton.visibility = View.GONE
                    status.text = "Swipe up for next · tap to pause"
                }

                is ShortPageState.Error -> {
                    progress.visibility = View.GONE
                    retryButton.visibility = View.VISIBLE
                    status.text = state.message
                }
            }
        }

        fun setStatus(text: String) {
            status.text = text
        }
    }
}
