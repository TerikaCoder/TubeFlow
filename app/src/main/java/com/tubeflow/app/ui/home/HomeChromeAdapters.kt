package com.tubeflow.app.ui.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.tubeflow.app.R
import com.tubeflow.app.domain.model.HistoryEntry

/**
 * Header rows above the recommendation cards: the horizontal Continue watching carousel and
 * the feed label. Kept as RecyclerView rows so the whole Home tab virtualises its children.
 */
class HomeHeaderAdapter(
    private val onContinueClick: (HistoryEntry) -> Unit,
    private val onHelpClick: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val continueAdapter = ContinueAdapter(onContinueClick)
    private var continueWatching: List<HistoryEntry> = emptyList()
    private var feedLabelText: String = "Recommended for you"

    init {
        setHasStableIds(true)
    }

    override fun getItemCount(): Int = 2

    override fun getItemViewType(position: Int): Int = position

    override fun getItemId(position: Int): Long = position.toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_CONTINUE -> ContinueHeaderViewHolder(
                inflater.inflate(R.layout.item_home_continue, parent, false)
            )
            else -> FeedHeaderViewHolder(
                inflater.inflate(R.layout.item_home_feed_header, parent, false),
                onHelpClick
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is ContinueHeaderViewHolder -> holder.bind(continueWatching)
            is FeedHeaderViewHolder -> holder.bind(feedLabelText)
        }
    }

    fun updateContinue(entries: List<HistoryEntry>) {
        if (entries == continueWatching) return
        continueWatching = entries
        notifyItemChanged(0)
    }

    fun updateFeedLabel(label: String) {
        if (label == feedLabelText) return
        feedLabelText = label
        notifyItemChanged(1)
    }

    inner class ContinueHeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val section: LinearLayout = view.findViewById(R.id.continue_section)
        private val list: RecyclerView = view.findViewById(R.id.continue_list)

        init {
            list.layoutManager = LinearLayoutManager(view.context, RecyclerView.HORIZONTAL, false)
            list.adapter = continueAdapter
            list.itemAnimator = null
        }

        fun bind(entries: List<HistoryEntry>) {
            section.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
            continueAdapter.submitList(entries)
        }
    }

    class FeedHeaderViewHolder(
        view: View,
        onHelpClick: () -> Unit
    ) : RecyclerView.ViewHolder(view) {
        private val label: TextView = view.findViewById(R.id.home_feed_label)
        private val help: ImageButton = view.findViewById(R.id.home_feed_help)

        init {
            help.setOnClickListener { onHelpClick() }
        }

        fun bind(text: String) {
            label.text = text
        }
    }

    private companion object {
        const val TYPE_CONTINUE = 0
    }
}

data class HomeFooterState(
    val visible: Boolean = false,
    val loading: Boolean = false,
    val text: String = "",
    val clickable: Boolean = false
)

/** Footer row below the recommendation cards: pagination progress, retry and end marker. */
class HomeFooterAdapter(
    private val onFooterClick: () -> Unit
) : RecyclerView.Adapter<HomeFooterAdapter.FooterViewHolder>() {

    private var state = HomeFooterState()

    init {
        setHasStableIds(true)
    }

    override fun getItemCount(): Int = 1

    override fun getItemId(position: Int): Long = 0L

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FooterViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_home_footer, parent, false)
        return FooterViewHolder(view)
    }

    override fun onBindViewHolder(holder: FooterViewHolder, position: Int) {
        holder.bind(state)
    }

    fun update(next: HomeFooterState) {
        if (next == state) return
        state = next
        notifyItemChanged(0)
    }

    inner class FooterViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val progress: CircularProgressIndicator = view.findViewById(R.id.home_footer_progress)
        private val text: TextView = view.findViewById(R.id.home_footer_text)

        init {
            view.setOnClickListener { onFooterClick() }
        }

        fun bind(footer: HomeFooterState) {
            itemView.visibility = if (footer.visible) View.VISIBLE else View.GONE
            progress.visibility = if (footer.loading) View.VISIBLE else View.GONE
            text.text = footer.text
            itemView.isClickable = footer.clickable
        }
    }
}
