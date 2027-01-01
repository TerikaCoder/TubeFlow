package com.tubeflow.app.ui.comments

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.tubeflow.app.R
import com.tubeflow.app.domain.model.CommentInfo
import com.tubeflow.app.ui.util.bindRichText
import com.tubeflow.app.ui.util.formatCompactCount
import kotlinx.coroutines.CoroutineScope

/**
 * Read-only comment list used in the video player and the Shorts comments dialog.
 */
class CommentsAdapter(
    private val scope: CoroutineScope
) : RecyclerView.Adapter<CommentsAdapter.CommentViewHolder>() {

    private var items: List<CommentInfo> = emptyList()

    fun submit(comments: List<CommentInfo>) {
        if (comments == items) return
        items = comments
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CommentViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_comment, parent, false)
        return CommentViewHolder(view, scope)
    }

    override fun onBindViewHolder(holder: CommentViewHolder, position: Int) {
        holder.bind(items[position])
    }

    class CommentViewHolder(
        view: View,
        private val scope: CoroutineScope
    ) : RecyclerView.ViewHolder(view) {
        private val avatar: TextView = view.findViewById(R.id.comment_avatar)
        private val author: TextView = view.findViewById(R.id.comment_author)
        private val badge: TextView = view.findViewById(R.id.comment_badge)
        private val text: TextView = view.findViewById(R.id.comment_text)
        private val likeIcon: ImageView = view.findViewById(R.id.comment_like_icon)
        private val likes: TextView = view.findViewById(R.id.comment_likes)
        private val time: TextView = view.findViewById(R.id.comment_time)

        fun bind(comment: CommentInfo) {
            val displayAuthor = comment.author.ifBlank { "Unknown" }
            author.text = displayAuthor
            val initial = displayAuthor.trimStart('@').trim().firstOrNull()?.uppercaseChar()?.toString()
                ?: "?"
            avatar.text = initial
            if (comment.text.isBlank()) {
                text.text = ""
                text.visibility = View.GONE
            } else {
                bindRichText(text, comment.text, scope)
                text.visibility = View.VISIBLE
            }

            val badges = ArrayList<String>(2)
            if (comment.isPinned) badges.add("Pinned")
            if (comment.isUploader) badges.add("Uploader")
            badge.text = badges.joinToString(" · ")
            badge.visibility = if (badges.isEmpty()) View.GONE else View.VISIBLE

            val likeCount = comment.likeCount
            if (likeCount != null && likeCount > 0L) {
                likes.text = formatCompactCount(likeCount)
                likes.visibility = View.VISIBLE
                likeIcon.visibility = View.VISIBLE
            } else {
                likes.visibility = View.GONE
                likeIcon.visibility = View.GONE
            }
            val published = comment.publishedTime?.trim().orEmpty()
            time.text = published
            time.visibility = if (published.isBlank()) View.GONE else View.VISIBLE

            val density = itemView.resources.displayMetrics.density
            val baseStart = (16f * density).toInt()
            val indent = if (comment.isReply) (24f * density).toInt() else 0
            itemView.setPaddingRelative(
                baseStart + indent,
                itemView.paddingTop,
                itemView.paddingEnd,
                itemView.paddingBottom
            )
        }
    }
}
