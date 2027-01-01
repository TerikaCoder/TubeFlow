package com.tubeflow.app.ui.channel

import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.tubeflow.app.R
import com.tubeflow.app.domain.model.ChannelInfo
import com.tubeflow.app.ui.home.VideoAdapter
import com.tubeflow.app.ui.player.PlayerActivity
import com.tubeflow.app.ui.util.bindRichText
import com.tubeflow.app.ui.util.formatSubscriberCount
import com.tubeflow.app.ui.util.formatVideoCount
import com.tubeflow.app.ui.util.loadAvatar
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class ChannelFragment : Fragment(R.layout.fragment_channel) {

    private val viewModel: ChannelViewModel by viewModels()

    private lateinit var scroll: NestedScrollView
    private lateinit var avatar: ImageView
    private lateinit var channelName: TextView
    private lateinit var channelHandle: TextView
    private lateinit var channelStats: TextView
    private lateinit var channelDescription: TextView
    private lateinit var videosList: RecyclerView
    private lateinit var videosEmpty: TextView
    private lateinit var footer: View
    private lateinit var footerProgress: CircularProgressIndicator
    private lateinit var footerText: TextView
    private lateinit var loadingView: View
    private lateinit var errorView: View
    private lateinit var errorText: TextView
    private lateinit var retryButton: MaterialButton
    private lateinit var adapter: VideoAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val root = view.findViewById<View>(R.id.channel_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)

        scroll = view.findViewById(R.id.channel_scroll)
        avatar = view.findViewById(R.id.channel_avatar)
        channelName = view.findViewById(R.id.channel_name)
        channelHandle = view.findViewById(R.id.channel_handle)
        channelStats = view.findViewById(R.id.channel_stats)
        channelDescription = view.findViewById(R.id.channel_description)
        videosList = view.findViewById(R.id.channel_videos)
        videosEmpty = view.findViewById(R.id.channel_videos_empty)
        footer = view.findViewById(R.id.channel_footer)
        footerProgress = view.findViewById(R.id.channel_footer_progress)
        footerText = view.findViewById(R.id.channel_footer_text)
        loadingView = view.findViewById(R.id.channel_loading)
        errorView = view.findViewById(R.id.channel_error)
        errorText = view.findViewById(R.id.channel_error_text)
        retryButton = view.findViewById(R.id.channel_retry)
        val backButton: MaterialButton = view.findViewById(R.id.channel_back)

        adapter = VideoAdapter(onClick = { video ->
            PlayerActivity.start(
                context = requireContext(),
                url = video.webpageUrl.ifBlank { video.id },
                videoId = video.id,
                title = video.title,
                channel = video.channel,
                thumbnailUrl = video.thumbnailUrl,
                channelAvatarUrl = video.channelAvatarUrl,
                channelSubscriberText = video.channelSubscriberText,
                channelSubscriberCount = video.channelSubscriberCount
            )
        })
        videosList.layoutManager = LinearLayoutManager(requireContext())
        videosList.adapter = adapter

        backButton.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        retryButton.setOnClickListener {
            if (viewModel.uiState.value.channel == null) viewModel.retry() else viewModel.loadMore()
        }
        footer.setOnClickListener {
            if (viewModel.uiState.value.loadMoreError != null) viewModel.loadMore()
        }
        scroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            val content = scroll.getChildAt(0) ?: return@setOnScrollChangeListener
            if (content.bottom - (scroll.height + scrollY) < 600) {
                viewModel.loadMore()
            }
        }

        if (savedInstanceState == null) {
            viewModel.start(
                channelId = arguments?.getString(ARG_CHANNEL_ID),
                channelUrl = arguments?.getString(ARG_CHANNEL_URL),
                channelName = arguments?.getString(ARG_CHANNEL_NAME),
                title = arguments?.getString(ARG_CHANNEL_TITLE)
            )
        } else if (!viewModel.hasStarted()) {
            viewModel.start(
                channelId = arguments?.getString(ARG_CHANNEL_ID),
                channelUrl = arguments?.getString(ARG_CHANNEL_URL),
                channelName = arguments?.getString(ARG_CHANNEL_NAME),
                title = arguments?.getString(ARG_CHANNEL_TITLE)
            )
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: ChannelUiState) {
        val channel = state.channel
        if (state.loading && channel == null) {
            loadingView.visibility = View.VISIBLE
            errorView.visibility = View.GONE
            scroll.visibility = View.GONE
            return
        }
        if (state.error != null && channel == null) {
            loadingView.visibility = View.GONE
            scroll.visibility = View.GONE
            errorView.visibility = View.VISIBLE
            errorText.text = state.error
            return
        }
        loadingView.visibility = View.GONE
        errorView.visibility = View.GONE
        scroll.visibility = View.VISIBLE
        bindChannel(channel, state)
        adapter.submitList(state.videos)

        videosEmpty.visibility =
            if (state.videos.isEmpty() && !state.loadingMore) View.VISIBLE else View.GONE

        when {
            state.loadingMore -> {
                footer.visibility = View.VISIBLE
                footerProgress.visibility = View.VISIBLE
                footerText.setText(R.string.channel_loading_more)
                footer.isClickable = false
            }
            state.loadMoreError != null -> {
                footer.visibility = View.VISIBLE
                footerProgress.visibility = View.GONE
                footerText.text = "${state.loadMoreError}  Tap to retry."
                footer.isClickable = true
            }
            state.videos.isNotEmpty() && !state.hasMore -> {
                footer.visibility = View.VISIBLE
                footerProgress.visibility = View.GONE
                footerText.setText(R.string.channel_all_loaded)
                footer.isClickable = false
            }
            else -> footer.visibility = View.GONE
        }

        if (state.hasMore && !state.loadingMore && state.loadMoreError == null && state.videos.isNotEmpty()) {
            scroll.post {
                if (isAdded && !scroll.canScrollVertically(1)) {
                    viewModel.loadMore()
                }
            }
        }
    }

    private fun bindChannel(channel: ChannelInfo?, state: ChannelUiState) {
        val info = channel ?: ChannelInfo(title = state.fallbackTitle)
        avatar.loadAvatar(info.avatarUrl)
        channelName.text = info.title.ifBlank { state.fallbackTitle.ifBlank { "Channel" } }
        val handle = info.handle?.trim().orEmpty().let { raw ->
            when {
                raw.isBlank() -> ""
                raw.startsWith("@") -> raw
                else -> "@$raw"
            }
        }
        channelHandle.text = handle
        channelHandle.visibility = if (handle.isBlank()) View.GONE else View.VISIBLE

        val subscribers = info.subscriberText?.takeIf { it.isNotBlank() }
            ?: formatSubscriberCount(info.subscriberCount).takeIf { it.isNotBlank() }
        val videos = formatVideoCount(info.videoCount).takeIf { it.isNotBlank() }
        val stats = listOfNotNull(subscribers, videos).joinToString(" · ")
        channelStats.text = stats
        channelStats.visibility = if (stats.isBlank()) View.GONE else View.VISIBLE

        val description = info.description?.trim().orEmpty()
        if (description.isBlank()) {
            channelDescription.text = ""
            channelDescription.visibility = View.GONE
        } else {
            bindRichText(channelDescription, description, viewLifecycleOwner.lifecycleScope)
            channelDescription.visibility = View.VISIBLE
        }
    }

    companion object {
        const val ARG_CHANNEL_ID = "channelId"
        const val ARG_CHANNEL_URL = "channelUrl"
        const val ARG_CHANNEL_NAME = "channelName"
        const val ARG_CHANNEL_TITLE = "channelTitle"
    }
}
