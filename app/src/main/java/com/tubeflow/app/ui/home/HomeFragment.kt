package com.tubeflow.app.ui.home

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tubeflow.app.R
import com.tubeflow.app.ui.channel.ChannelActivity
import com.tubeflow.app.ui.player.PlayerActivity
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class HomeFragment : Fragment(R.layout.fragment_home) {

    private val viewModel: HomeViewModel by viewModels()

    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var homeList: RecyclerView
    private lateinit var homeLoading: View
    private lateinit var homeError: View
    private lateinit var homeErrorText: TextView
    private lateinit var homeRetryButton: MaterialButton
    private lateinit var homeEmpty: View
    private lateinit var refreshButton: MaterialButton

    private lateinit var videoAdapter: VideoAdapter
    private lateinit var headerAdapter: HomeHeaderAdapter
    private lateinit var footerAdapter: HomeFooterAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        swipeRefresh = view.findViewById(R.id.swipe_refresh)
        homeList = view.findViewById(R.id.home_recycler)
        homeLoading = view.findViewById(R.id.home_loading)
        homeError = view.findViewById(R.id.home_error)
        homeErrorText = view.findViewById(R.id.home_error_text)
        homeRetryButton = view.findViewById(R.id.home_retry_button)
        homeEmpty = view.findViewById(R.id.home_empty)
        refreshButton = view.findViewById(R.id.home_refresh)

        videoAdapter = VideoAdapter(
            onClick = { video ->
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
            },
            onChannelClick = { video -> openChannel(video) }
        )
        headerAdapter = HomeHeaderAdapter(
            onContinueClick = { entry ->
                PlayerActivity.start(
                    context = requireContext(),
                    url = entry.webpageUrl,
                    videoId = entry.videoId,
                    title = entry.title,
                    channel = entry.channel,
                    thumbnailUrl = entry.thumbnailUrl
                )
            },
            onHelpClick = {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.home_recommendation_title)
                    .setMessage(R.string.home_recommendation_info)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        )
        footerAdapter = HomeFooterAdapter { viewModel.retryLoadMore() }

        homeList.layoutManager = LinearLayoutManager(requireContext())
        homeList.adapter = ConcatAdapter(headerAdapter, videoAdapter, footerAdapter)
        homeList.itemAnimator = null

        swipeRefresh.setColorSchemeColors(
            MaterialColors.getColor(view, androidx.appcompat.R.attr.colorPrimary),
            MaterialColors.getColor(view, com.google.android.material.R.attr.colorTertiary)
        )
        swipeRefresh.setProgressBackgroundColorSchemeColor(
            MaterialColors.getColor(view, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        )
        swipeRefresh.setOnRefreshListener { viewModel.refresh() }
        refreshButton.setOnClickListener { viewModel.refresh() }
        homeRetryButton.setOnClickListener { viewModel.retry() }
        homeList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (!recyclerView.canScrollVertically(1)) {
                    viewModel.loadMore()
                }
            }
        })

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
    }

    private fun openChannel(video: com.tubeflow.app.domain.model.VideoInfo) {
        val name = video.channel?.takeIf { it.isNotBlank() }
        if (video.channelId.isNullOrBlank() && video.channelUrl.isNullOrBlank() && name == null) return
        ChannelActivity.start(
            context = requireContext(),
            channelId = video.channelId,
            channelUrl = video.channelUrl,
            channelName = name,
            channelTitle = name
        )
    }

    private fun render(state: HomeUiState) {
        val hasVideos = state.videos.isNotEmpty()
        homeLoading.visibility = if (state.loading && !hasVideos) View.VISIBLE else View.GONE
        homeError.visibility = if (!state.loading && state.error != null && !hasVideos) View.VISIBLE else View.GONE
        homeErrorText.text = state.error.orEmpty()
        homeEmpty.visibility = if (!state.loading && state.error == null && !hasVideos) View.VISIBLE else View.GONE
        homeList.visibility = if (hasVideos) View.VISIBLE else View.GONE
        swipeRefresh.isRefreshing = state.refreshing
        videoAdapter.submitList(state.videos)

        headerAdapter.updateFeedLabel(state.feedLabel)
        headerAdapter.updateContinue(state.continueWatching)

        footerAdapter.update(
            when {
                state.loadingMore -> HomeFooterState(
                    visible = true,
                    loading = true,
                    text = getString(R.string.home_loading_more)
                )
                state.loadMoreError != null -> HomeFooterState(
                    visible = true,
                    loading = false,
                    text = "${state.loadMoreError}  Tap to retry.",
                    clickable = true
                )
                hasVideos && !state.hasMore && !state.loading && !state.refreshing -> HomeFooterState(
                    visible = true,
                    loading = false,
                    text = getString(R.string.home_all_caught_up)
                )
                else -> HomeFooterState()
            }
        )

        if (hasVideos && state.hasMore && !state.loading && !state.refreshing &&
            !state.loadingMore && state.loadMoreError == null
        ) {
            homeList.post {
                if (isAdded && !homeList.canScrollVertically(1)) {
                    viewModel.loadMore()
                }
            }
        }
    }
}
