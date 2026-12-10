package com.my.butceyonetimi

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.ItemVaultRecordBinding

class VaultAdapter(
    private val onItemClick: (VaultItem) -> Unit,
    private val onItemLongClick: (Int) -> Unit
) : ListAdapter<VaultListItem, VaultAdapter.VaultViewHolder>(VaultDiffCallback()) {

    private var isBalanceVisible: Boolean = true

    fun setBalanceVisibility(visible: Boolean) {
        if (isBalanceVisible != visible) {
            isBalanceVisible = visible
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VaultViewHolder {
        val binding = ItemVaultRecordBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VaultViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VaultViewHolder, position: Int) {
        val item = getItem(position)
        holder.bind(item)
    }

    override fun onBindViewHolder(holder: VaultViewHolder, position: Int, payloads: MutableList<Any>) {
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

    inner class VaultViewHolder(private val binding: ItemVaultRecordBinding) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            itemView.setOnClickListener {
                val position = adapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    val item = getItem(position)
                    if (item.isSelectionMode) {
                        onItemLongClick(item.id)
                    } else {
                        onItemClick(item.vaultItem)
                    }
                }
            }

            itemView.setOnLongClickListener {
                val position = adapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    val item = getItem(position)
                    if (!item.isSelectionMode) {
                        onItemLongClick(item.id)
                    }
                }
                true
            }
        }

        fun bind(item: VaultListItem) {
            updateSelection(item)

            binding.tvVaultItemName.text = item.name
            binding.tvVaultItemName.setTextColor(item.nameColor)
            
            binding.tvVaultItemDetails.text = if (!item.creatorName.isNullOrBlank()) {
                "${item.details} • Kaydeden: ${item.creatorName}"
            } else {
                item.details
            }

            binding.tvVaultCategoryIcon.text = item.categoryEmoji
            binding.viewVaultCategoryBg.backgroundTintList = android.content.res.ColorStateList.valueOf(item.categoryBgColor)
            
            binding.tvVaultItemSubAmount.text = if (isBalanceVisible) item.subAmountText else "****"
            binding.tvVaultItemSubAmount.visibility = item.subAmountVisibility
            binding.tvVaultItemSubAmount.setTextColor(item.subAmountColor)

            binding.tvVaultItemAmount.text = if (isBalanceVisible) item.amountText else "****"
            binding.tvVaultItemAmount.setTextColor(item.amountColor)

            binding.tvVaultAmountTry.text = if (isBalanceVisible) item.tryAmountText else "₺ ****"
            binding.tvVaultAmountTry.visibility = if (item.tryAmountVisibility == 0) View.VISIBLE else View.GONE
        }

        fun updateSelection(item: VaultListItem) {
            binding.cbSelection.visibility = if (item.isSelectionMode) View.VISIBLE else View.GONE
            binding.cbSelection.isChecked = item.isSelected
            if (item.isSelectionMode) {
                binding.cbSelection.jumpDrawablesToCurrentState()
            }
            binding.vaultCardView.setCardBackgroundColor(item.cardBackgroundColor)
        }
    }

    class VaultDiffCallback : DiffUtil.ItemCallback<VaultListItem>() {
        override fun areItemsTheSame(oldItem: VaultListItem, newItem: VaultListItem): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: VaultListItem, newItem: VaultListItem): Boolean {
            return oldItem == newItem
        }

        override fun getChangePayload(oldItem: VaultListItem, newItem: VaultListItem): Any? {
            if (oldItem.isSelected != newItem.isSelected || oldItem.isSelectionMode != newItem.isSelectionMode) {
                return "SELECTION_CHANGED"
            }
            return super.getChangePayload(oldItem, newItem)
        }
    }
}

