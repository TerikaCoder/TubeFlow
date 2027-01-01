package com.tubeflow.app.ui.search

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.tubeflow.app.R

class SuggestionAdapter(
    private val onPick: (String) -> Unit,
    private val onDeleteHistory: (String) -> Unit
) : ListAdapter<SearchSuggestion, SuggestionAdapter.SuggestionViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SuggestionViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_search_suggestion, parent, false)
        return SuggestionViewHolder(view)
    }

    override fun onBindViewHolder(holder: SuggestionViewHolder, position: Int) {
        val item = getItem(position)
        holder.bind(item)
        holder.itemView.setOnClickListener { onPick(item.text) }
        holder.deleteButton.setOnClickListener { onDeleteHistory(item.text) }
    }

    class SuggestionViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon: ImageView = view.findViewById(R.id.suggestion_icon)
        private val text: TextView = view.findViewById(R.id.suggestion_text)
        val deleteButton: MaterialButton = view.findViewById(R.id.suggestion_delete)

        fun bind(item: SearchSuggestion) {
            text.text = item.text
            icon.setImageResource(if (item.isHistory) R.drawable.ic_history else R.drawable.ic_search)
            deleteButton.visibility = if (item.isHistory) View.VISIBLE else View.GONE
            deleteButton.contentDescription = "Remove ${item.text} from search history"
            itemView.contentDescription = if (item.isHistory) {
                "Recent search: ${item.text}"
            } else {
                "Search suggestion: ${item.text}"
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<SearchSuggestion>() {
            override fun areItemsTheSame(oldItem: SearchSuggestion, newItem: SearchSuggestion): Boolean =
                oldItem.text == newItem.text && oldItem.isHistory == newItem.isHistory

            override fun areContentsTheSame(oldItem: SearchSuggestion, newItem: SearchSuggestion): Boolean =
                oldItem == newItem
        }
    }
}
