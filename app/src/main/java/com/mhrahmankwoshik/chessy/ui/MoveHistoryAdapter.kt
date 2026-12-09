package com.mhrahmankwoshik.chessy.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.mhrahmankwoshik.chessy.R
import com.mhrahmankwoshik.chessy.data.model.MoveRecord
import com.mhrahmankwoshik.chessy.review.MoveClassification
import com.mhrahmankwoshik.chessy.databinding.ItemMoveHistoryBinding

class MoveHistoryAdapter : ListAdapter<MoveRecord, MoveHistoryAdapter.ViewHolder>(DiffCallback) {

    class ViewHolder(private val binding: ItemMoveHistoryBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(record: MoveRecord) {
            binding.tvMoveNumber.text = "${record.moveNumber}."
            bindMove(binding.tvWhiteMove, record.whiteMove, record.whiteClassification)
            bindMove(binding.tvBlackMove, record.blackMove, record.blackClassification)
        }

        /** Shows the SAN with its annotation (e.g. "Nf3??"), coloured by its classification. */
        private fun bindMove(view: TextView, san: String?, classification: MoveClassification?) {
            view.text = (san ?: "") + (classification?.annotation ?: "")
            val color = when {
                classification == null -> ContextCompat.getColor(view.context, R.color.textPrimary)
                classification == MoveClassification.BOOK -> ContextCompat.getColor(view.context, R.color.textSecondary)
                else -> classification.color
            }
            view.setTextColor(color)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemMoveHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    companion object DiffCallback : DiffUtil.ItemCallback<MoveRecord>() {
        override fun areItemsTheSame(oldItem: MoveRecord, newItem: MoveRecord): Boolean =
            oldItem.moveNumber == newItem.moveNumber

        override fun areContentsTheSame(oldItem: MoveRecord, newItem: MoveRecord): Boolean =
            oldItem == newItem
    }
}
