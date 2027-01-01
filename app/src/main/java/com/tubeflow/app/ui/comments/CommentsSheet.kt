package com.tubeflow.app.ui.comments

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.tubeflow.app.R
import com.tubeflow.app.domain.repository.VideoRepository
import com.tubeflow.app.ui.util.formatCommentsCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Opens a read-only comments dialog for a video or Short. There is intentionally no
 * comment input field: TubeFlow only reads public comments and never posts to YouTube.
 */
fun showCommentsSheet(
    scope: CoroutineScope,
    context: Context,
    repository: VideoRepository,
    videoId: String,
    commentCount: Long? = null
) {
    if (videoId.isBlank()) return
    val view = LayoutInflater.from(context).inflate(R.layout.view_comments_sheet, null)
    val summary: TextView = view.findViewById(R.id.comments_sheet_summary)
    val progress: CircularProgressIndicator = view.findViewById(R.id.comments_sheet_progress)
    val errorContainer: LinearLayout = view.findViewById(R.id.comments_sheet_error_container)
    val errorText: TextView = view.findViewById(R.id.comments_sheet_error)
    val retryButton = view.findViewById<View>(R.id.comments_sheet_retry)
    val empty: TextView = view.findViewById(R.id.comments_sheet_empty)
    val list: RecyclerView = view.findViewById(R.id.comments_sheet_list)
    val adapter = CommentsAdapter(scope)
    list.layoutManager = LinearLayoutManager(context)
    list.adapter = adapter
    list.isNestedScrollingEnabled = true

    val countLabel = formatCommentsCount(commentCount)
    summary.text = if (countLabel.isBlank()) {
        context.getString(R.string.comments_top_sorted)
    } else {
        "$countLabel · ${context.getString(R.string.comments_top_sorted)}"
    }

    val dialog = MaterialAlertDialogBuilder(context)
        .setTitle(R.string.comments_title)
        .setView(view)
        .setPositiveButton(R.string.comments_close, null)
        .create()
    dialog.show()

    var job: Job? = null
    fun load() {
        job?.cancel()
        progress.visibility = View.VISIBLE
        errorContainer.visibility = View.GONE
        empty.visibility = View.GONE
        list.visibility = View.GONE
        job = scope.launch {
            val result = repository.getComments(videoId, 25)
            if (!dialog.isShowing) return@launch
            result.fold(
                onSuccess = { comments ->
                    progress.visibility = View.GONE
                    adapter.submit(comments)
                    if (comments.isEmpty()) {
                        empty.visibility = View.VISIBLE
                    } else {
                        list.visibility = View.VISIBLE
                    }
                },
                onFailure = { throwable ->
                    progress.visibility = View.GONE
                    errorText.text = throwable.message?.take(220)
                        ?: context.getString(R.string.comments_error)
                    errorContainer.visibility = View.VISIBLE
                }
            )
        }
    }
    retryButton.setOnClickListener { load() }
    dialog.setOnDismissListener { job?.cancel() }
    load()
}
