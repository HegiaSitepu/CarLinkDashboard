package com.carlink.dashboard.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.carlink.dashboard.data.MediaEntry
import com.carlink.dashboard.databinding.ItemMediaEntryBinding

class MediaEntryAdapter(
    private val onSelect: (Int, MediaEntry) -> Unit
) : RecyclerView.Adapter<MediaEntryAdapter.ViewHolder>() {

    private var items: List<MediaEntry> = emptyList()

    fun submitList(newItems: List<MediaEntry>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun getItemAt(index: Int): MediaEntry? = items.getOrNull(index)
    fun itemCountValue(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemMediaEntryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.binding.tvItemTitle.text = item.title
        holder.binding.tvItemSubtitle.text = item.subtitle
        holder.binding.root.setOnClickListener { onSelect(position, item) }
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(val binding: ItemMediaEntryBinding) : RecyclerView.ViewHolder(binding.root)
}
