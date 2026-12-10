package com.my.butceyonetimi

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.ListItemIncomeBinding
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class IncomeAdapter(
    private val isTotalPage: Boolean,
    private val currentUserId: String?,
    private var themeType: String?,
    private var isDarkMode: Boolean,
    private val onSelectionChanged: (Int) -> Unit,
    private val onItemClick: (Income) -> Unit
) : ListAdapter<IncomeListItem, IncomeAdapter.IncomeViewHolder>(IncomeDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): IncomeViewHolder {
        val binding = ListItemIncomeBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return IncomeViewHolder(binding)
    }

    override fun onBindViewHolder(holder: IncomeViewHolder, position: Int) {
        val item = getItem(position)
        holder.bind(item)
        
        holder.itemView.setOnClickListener {
            onItemClick(item.income)
        }

        holder.itemView.setOnLongClickListener {
            onSelectionChanged(item.id)
            true
        }
    }

    override fun onBindViewHolder(holder: IncomeViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
        } else {
            val item = getItem(position)
            for (payload in payloads) {
                if (payload == "SELECTION_CHANGED") {
                    holder.updateSelection(item)
                }
            }
        }
    }

    inner class IncomeViewHolder(private val binding: ListItemIncomeBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: IncomeListItem) {
            updateSelection(item)
            binding.cbSelection.setOnClickListener { onSelectionChanged(item.id) }

            binding.tvIncomeName.text = item.name
            binding.tvIncomeName.setTextColor(item.nameColor)
            
            binding.tvIncomeAmount.text = item.amountText
            binding.tvIncomeAmount.setTextColor(item.amountColor)

            binding.tvAmountTry.text = item.amountTryText
            binding.tvAmountTry.visibility = item.amountTryVisibility

            binding.tvIncomeCategory.text = item.categoryText
            binding.tvIncomeCategory.setTextColor(item.categoryTextColor)
            binding.tvIncomeCategoryIcon.text = item.categoryEmoji
            binding.viewIncomeCategoryBg.background.setTint(item.categoryBgColor)

            binding.tvIncomeDate.text = item.dateText
            binding.tvIncomeDate.setTextColor(item.dateColor)
            binding.tvIncomeDateCreator.text = item.dateCreatorText
            binding.tvIncomeDateCreator.visibility = item.dateCreatorVisibility

            binding.tvIncomeCreatedBy.text = item.createdByText
            binding.tvIncomeCreatedBy.visibility = item.createdByVisibility
        }

        fun updateSelection(item: IncomeListItem) {
            binding.cbSelection.visibility = if (item.isSelectionMode) View.VISIBLE else View.GONE
            binding.cbSelection.isChecked = item.isSelected
            if (item.isSelectionMode) {
                binding.cbSelection.jumpDrawablesToCurrentState()
            }
            binding.root.setCardBackgroundColor(item.cardBackgroundColor)
        }
    }

    class IncomeDiffCallback : DiffUtil.ItemCallback<IncomeListItem>() {
        override fun areItemsTheSame(oldItem: IncomeListItem, newItem: IncomeListItem): Boolean = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: IncomeListItem, newItem: IncomeListItem): Boolean = oldItem == newItem

        override fun getChangePayload(oldItem: IncomeListItem, newItem: IncomeListItem): Any? {
            if (oldItem.isSelected != newItem.isSelected || oldItem.isSelectionMode != newItem.isSelectionMode) {
                return "SELECTION_CHANGED"
            }
            return super.getChangePayload(oldItem, newItem)
        }
    }
}
