package com.tubeflow.app.ui.search

import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.tubeflow.app.R
import com.tubeflow.app.domain.model.VideoInfo
import com.tubeflow.app.ui.channel.ChannelActivity
import com.tubeflow.app.ui.home.VideoAdapter
import com.tubeflow.app.ui.player.PlayerActivity
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class SearchFragment : Fragment(R.layout.fragment_search) {

    private val viewModel: SearchViewModel by viewModels()

    private lateinit var searchInput: TextInputEditText
    private lateinit var searchButton: MaterialButton
    private lateinit var searchHeader: TextView
    private lateinit var searchList: RecyclerView
    private lateinit var searchLoading: View
    private lateinit var searchStateContainer: View
    private lateinit var searchStateIcon: ImageView
    private lateinit var searchStateText: TextView
    private lateinit var searchRetryButton: MaterialButton
    private lateinit var suggestionsSection: View
    private lateinit var suggestionsTitle: TextView
    private lateinit var suggestionsList: RecyclerView
    private lateinit var suggestionsEmpty: TextView
    private lateinit var clearHistoryButton: MaterialButton
    private lateinit var searchFooter: View
    private lateinit var searchFooterProgress: CircularProgressIndicator
    private lateinit var searchFooterText: TextView

    private lateinit var adapter: VideoAdapter
    private lateinit var suggestionsAdapter: SuggestionAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        searchInput = view.findViewById(R.id.search_input)
        searchButton = view.findViewById(R.id.search_button)
        searchHeader = view.findViewById(R.id.search_header)
        searchList = view.findViewById(R.id.search_list)
        searchLoading = view.findViewById(R.id.search_loading)
        searchStateContainer = view.findViewById(R.id.search_state_container)
        searchStateIcon = view.findViewById(R.id.search_state_icon)
        searchStateText = view.findViewById(R.id.search_state_text)
        searchRetryButton = view.findViewById(R.id.search_retry_button)
        suggestionsSection = view.findViewById(R.id.search_suggestions_section)
        suggestionsTitle = view.findViewById(R.id.search_suggestions_title)
        suggestionsList = view.findViewById(R.id.search_suggestions_list)
        suggestionsEmpty = view.findViewById(R.id.search_suggestions_empty)
        clearHistoryButton = view.findViewById(R.id.search_clear_history)
        searchFooter = view.findViewById(R.id.search_footer)
        searchFooterProgress = view.findViewById(R.id.search_footer_progress)
        searchFooterText = view.findViewById(R.id.search_footer_text)

        adapter = VideoAdapter(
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
        suggestionsAdapter = SuggestionAdapter(
            onPick = { text -> applyAndSearch(text) },
            onDeleteHistory = { text -> viewModel.removeHistory(text) }
        )
        searchList.layoutManager = LinearLayoutManager(requireContext())
        searchList.adapter = adapter
        suggestionsList.layoutManager = LinearLayoutManager(requireContext())
        suggestionsList.adapter = suggestionsAdapter

        searchList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val total = layoutManager.itemCount
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - 4) {
                    viewModel.loadMore()
                }
            }
        })
        searchFooter.setOnClickListener {
            if (viewModel.uiState.value.loadMoreError != null) viewModel.retryLoadMore()
        }

        searchInput.doAfterTextChanged { text ->
            viewModel.onQueryChanged(text?.toString().orEmpty())
        }
        searchButton.setOnClickListener { submitSearch() }
        searchInput.setOnEditorActionListener { _, actionId, event ->
            val pressedEnter = event != null &&
                event.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || pressedEnter) {
                submitSearch()
                true
            } else {
                false
            }
        }
        searchRetryButton.setOnClickListener { viewModel.retry() }
        clearHistoryButton.setOnClickListener { viewModel.clearSearchHistory() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun openChannel(video: VideoInfo) {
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

    private fun submitSearch() {
        hideKeyboard()
        viewModel.search(searchInput.text?.toString().orEmpty())
    }

    private fun applyAndSearch(text: String) {
        searchInput.setText(text)
        searchInput.setSelection(searchInput.text?.length ?: 0)
        hideKeyboard()
        viewModel.search(text)
    }

    private fun hideKeyboard() {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.clearFocus()
    }

    private fun render(state: SearchUiState) {
        val showSuggestions = state.showSuggestions
        suggestionsSection.visibility = if (showSuggestions) View.VISIBLE else View.GONE

        val hasResults = state.videos.isNotEmpty()
        searchLoading.visibility = if (!showSuggestions && state.loading) View.VISIBLE else View.GONE
        searchHeader.visibility =
            if (!showSuggestions && !state.loading && hasResults && !state.header.isNullOrBlank()) View.VISIBLE else View.GONE
        searchHeader.text = state.header.orEmpty()
        searchList.visibility = if (!showSuggestions && !state.loading && hasResults) View.VISIBLE else View.GONE
        adapter.submitList(if (!showSuggestions && hasResults) state.videos else emptyList())

        val showingResults = !showSuggestions && !state.loading && hasResults
        when {
            !showingResults -> searchFooter.visibility = View.GONE
            state.loadingMore -> {
                searchFooter.visibility = View.VISIBLE
                searchFooterProgress.visibility = View.VISIBLE
                searchFooterText.setText(R.string.search_loading_more)
                searchFooter.isClickable = false
            }
            state.loadMoreError != null -> {
                searchFooter.visibility = View.VISIBLE
                searchFooterProgress.visibility = View.GONE
                searchFooterText.text = "${state.loadMoreError}  Tap to retry."
                searchFooter.isClickable = true
            }
            state.canPaginate && !state.hasMore -> {
                searchFooter.visibility = View.VISIBLE
                searchFooterProgress.visibility = View.GONE
                searchFooterText.setText(R.string.search_all_loaded)
                searchFooter.isClickable = false
            }
            else -> searchFooter.visibility = View.GONE
        }

        if (showingResults && state.canPaginate && state.hasMore && !state.loadingMore && state.loadMoreError == null) {
            searchList.post {
                if (isAdded && !searchList.canScrollVertically(1)) {
                    viewModel.loadMore()
                }
            }
        }

        val showState = !showSuggestions && !state.loading && !hasResults
        searchStateContainer.visibility = if (showState) View.VISIBLE else View.GONE
        if (showState) {
            val isError = state.error != null
            searchStateIcon.setImageResource(if (isError) R.drawable.ic_error_outline else R.drawable.ic_search)
            searchStateText.text = when {
                isError -> state.error
                state.hasSearched -> "No results found for \"${state.query}\"."
                else -> getString(R.string.search_empty_hint)
            }
            searchRetryButton.visibility =
                if (isError && !state.submittedQuery.isNullOrBlank()) View.VISIBLE else View.GONE
        }

        if (showSuggestions) {
            suggestionsAdapter.submitList(state.suggestions)
            suggestionsTitle.text = if (state.query.isBlank()) {
                getString(R.string.search_recent_title)
            } else {
                getString(R.string.search_suggestions_title)
            }
            clearHistoryButton.visibility =
                if (state.query.isBlank() && state.history.isNotEmpty()) View.VISIBLE else View.GONE
            val empty = state.suggestions.isEmpty() && !state.suggestionsLoading
            suggestionsEmpty.visibility = if (empty) View.VISIBLE else View.GONE
            if (empty) {
                suggestionsEmpty.text = if (state.query.isBlank()) {
                    getString(R.string.search_no_history)
                } else {
                    "No suggestions found. Press Search to search for \"${state.query}\"."
                }
            }
        } else {
            suggestionsAdapter.submitList(emptyList())
        }
    }
}
