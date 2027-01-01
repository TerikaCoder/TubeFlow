package com.tubeflow.app.ui.history

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tubeflow.app.R
import com.tubeflow.app.ui.player.PlayerActivity
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class HistoryFragment : Fragment(R.layout.fragment_history) {

    private val viewModel: HistoryViewModel by viewModels()

    private lateinit var historyList: RecyclerView
    private lateinit var historyLoading: View
    private lateinit var historyEmptyContainer: View
    private lateinit var clearHistoryButton: MaterialButton
    private lateinit var adapter: HistoryAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        historyList = view.findViewById(R.id.history_list)
        historyLoading = view.findViewById(R.id.history_loading)
        historyEmptyContainer = view.findViewById(R.id.history_empty_container)
        clearHistoryButton = view.findViewById(R.id.clear_history_button)

        adapter = HistoryAdapter(
            onOpen = { entry ->
                PlayerActivity.start(
                    context = requireContext(),
                    url = entry.webpageUrl,
                    videoId = entry.videoId,
                    title = entry.title,
                    channel = entry.channel,
                    thumbnailUrl = entry.thumbnailUrl
                )
            },
            onDelete = { entry -> viewModel.remove(entry.videoId) }
        )
        historyList.layoutManager = LinearLayoutManager(requireContext())
        historyList.adapter = adapter

        clearHistoryButton.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear history")
                .setMessage("Remove all watch history and saved playback positions?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ -> viewModel.clearAll() }
                .show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: HistoryUiState) {
        val hasEntries = state.entries.isNotEmpty()
        historyLoading.visibility = if (state.loading) View.VISIBLE else View.GONE
        historyEmptyContainer.visibility = if (!state.loading && !hasEntries) View.VISIBLE else View.GONE
        clearHistoryButton.visibility = if (!state.loading && hasEntries) View.VISIBLE else View.GONE
        historyList.visibility = if (hasEntries) View.VISIBLE else View.GONE
        adapter.submitList(state.entries)
    }
}
