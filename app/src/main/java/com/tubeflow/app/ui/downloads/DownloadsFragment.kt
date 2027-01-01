package com.tubeflow.app.ui.downloads

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tubeflow.app.R
import com.tubeflow.app.TubeFlowApplication
import com.tubeflow.app.download.DownloadStatus
import com.tubeflow.app.download.DownloadTask
import com.tubeflow.app.ui.player.PlayerActivity
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class DownloadsFragment : Fragment(R.layout.fragment_downloads) {

    private val app: TubeFlowApplication
        get() = requireActivity().application as TubeFlowApplication

    private lateinit var downloadsList: RecyclerView
    private lateinit var downloadsEmpty: View
    private lateinit var adapter: DownloadsAdapter

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        downloadsList = view.findViewById(R.id.downloads_list)
        downloadsEmpty = view.findViewById(R.id.downloads_empty_container)

        adapter = DownloadsAdapter(
            onOpen = { task ->
                if (task.status == DownloadStatus.COMPLETED) {
                    PlayerActivity.startOffline(requireContext(), task.id)
                }
            },
            onDelete = { task -> confirmDelete(task) },
            onCancel = { task -> app.downloadManager.cancelDownload(task.id) }
        )
        downloadsList.layoutManager = LinearLayoutManager(requireContext())
        downloadsList.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.downloadManager.tasks.collect { tasks -> render(tasks) }
            }
        }
    }

    private fun render(tasks: List<DownloadTask>) {
        val active = tasks
            .filter { it.status != DownloadStatus.COMPLETED }
            .sortedWith(
                compareBy<DownloadTask> { statusRank(it.status) }
                    .thenByDescending { it.createdAt }
            )
        val completed = tasks.filter { it.status == DownloadStatus.COMPLETED }
        val items = buildList {
            if (active.isNotEmpty()) {
                add(DownloadListItem.Header(getString(R.string.downloads_section_active)))
                active.forEach { add(DownloadListItem.Task(it)) }
            }
            if (completed.isNotEmpty()) {
                add(DownloadListItem.Header(getString(R.string.downloads_section_saved)))
                completed.forEach { add(DownloadListItem.Task(it)) }
            }
        }
        downloadsEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        downloadsList.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        adapter.submitList(items)
    }

    private fun statusRank(status: DownloadStatus): Int = when (status) {
        DownloadStatus.DOWNLOADING -> 0
        DownloadStatus.QUEUED -> 1
        DownloadStatus.FAILED -> 2
        DownloadStatus.COMPLETED -> 3
    }

    private fun confirmDelete(task: DownloadTask) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.downloads_delete_title))
            .setMessage(getString(R.string.downloads_delete_message, task.title.ifBlank { "this download" }))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.downloads_delete_confirm) { _, _ ->
                app.downloadManager.deleteDownload(task)
            }
            .show()
    }
}
