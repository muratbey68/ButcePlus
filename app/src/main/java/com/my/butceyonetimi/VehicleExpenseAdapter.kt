package com.my.butceyonetimi

import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.ItemVehicleReminderHeaderBinding
import com.my.butceyonetimi.databinding.ItemVehicleTransactionBinding
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.*

sealed class ExpenseListItem {
    abstract val id: String
    
    data class Header(
        val vehicle: Vehicle, 
        val expenseCount: Int,
        val totalAmount: Double = 0.0,
        val isExpanded: Boolean = false
    ) : ExpenseListItem() {
        override val id: String = "header_${vehicle.id}"
    }
    
    data class ExpenseItem(val expense: VehicleExpense) : ExpenseListItem() {
        override val id: String = "expense_${expense.id}"
    }
}

class VehicleExpenseAdapter(
    private val onItemClick: (VehicleExpense) -> Unit,
    private val onHeaderClick: (Int) -> Unit,
    private val onItemLongClick: (VehicleExpense) -> Unit = {},
    private val onSelectionToggle: (VehicleExpense) -> Unit = {}
) : ListAdapter<ExpenseListItem, RecyclerView.ViewHolder>(ExpenseDiffCallback()) {

    private val sdf = SimpleDateFormat("dd/MM/yyyy", Locale("tr", "TR"))
    private val currencyFormat = DecimalFormat("#,##0.00 ₺", DecimalFormatSymbols(Locale("tr", "TR")))
    private var isSelectionMode = false
    private var selectedIds = setOf<Int>()

    fun setSelectionState(selectionMode: Boolean, selected: Set<Int>) {
        isSelectionMode = selectionMode
        selectedIds = selected
        notifyDataSetChanged()
    }
    
    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is ExpenseListItem.Header -> TYPE_HEADER
            is ExpenseListItem.ExpenseItem -> TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val layoutInflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderViewHolder(ItemVehicleReminderHeaderBinding.inflate(layoutInflater, parent, false))
        } else {
            ExpenseViewHolder(ItemVehicleTransactionBinding.inflate(layoutInflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        when (holder) {
            is HeaderViewHolder -> {
                val header = item as ExpenseListItem.Header
                holder.bind(header)
                holder.itemView.setOnClickListener { onHeaderClick(header.vehicle.id) }
            }
            is ExpenseViewHolder -> {
                val expense = item as ExpenseListItem.ExpenseItem
                holder.bind(expense.expense)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
        } else {
            val item = getItem(position)
            for (payload in payloads) {
                if (payload == "EXPAND_ACTION" && holder is HeaderViewHolder && item is ExpenseListItem.Header) {
                    holder.animateArrow(item.isExpanded)
                }
            }
        }
    }

    inner class HeaderViewHolder(private val binding: ItemVehicleReminderHeaderBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(header: ExpenseListItem.Header) {
            binding.tvVehiclePlate.text = header.vehicle.plate
            binding.tvVehicleName.text = buildString {
                if (!header.vehicle.brand.isNullOrEmpty()) append("${header.vehicle.brand}-")
                if (!header.vehicle.model.isNullOrEmpty()) append("${header.vehicle.model}-")
                if (header.vehicle.year != null) append(header.vehicle.year)
            }.removeSuffix("-")
            binding.tvReminderCount.text = "${header.expenseCount} Gider"
            binding.tvVehicleTotalAmount.text = currencyFormat.format(header.totalAmount)
            
            binding.ivExpandIcon.animate().cancel()
            binding.ivExpandIcon.rotation = if (header.isExpanded) 180f else 0f
        }

        fun animateArrow(isExpanded: Boolean) {
            val targetRotation = if (isExpanded) 180f else 0f
            if (binding.ivExpandIcon.rotation == targetRotation) return

            binding.ivExpandIcon.animate()
                .rotation(targetRotation)
                .setDuration(300)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    inner class ExpenseViewHolder(private val binding: ItemVehicleTransactionBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(expense: VehicleExpense) {
            binding.tvTransactionDesc.text = expense.description
            binding.tvTransactionDate.text = sdf.format(Date(expense.date))
            val categoryInfo = expense.category ?: "Araç Gideri"
            binding.tvTransactionExtra.text = categoryInfo
            binding.tvTransactionValue.text = currencyFormat.format(expense.amount)
            
            if (expense.maintenanceId != null) {
                binding.tvTransactionIcon.text = "🛠️"
                binding.viewTransactionTypeBg.background?.setTint(0xFF2196F3.toInt())
            } else {
                binding.tvTransactionIcon.text = "💸"
                binding.viewTransactionTypeBg.background?.setTint(0xFF4CAF50.toInt())
            }
            
            // Selection CheckBox handling
            binding.cbSelection.visibility = if (isSelectionMode) android.view.View.VISIBLE else android.view.View.GONE
            binding.cbSelection.setOnCheckedChangeListener(null)
            binding.cbSelection.isChecked = selectedIds.contains(expense.id)
            binding.cbSelection.setOnCheckedChangeListener { _, _ ->
                onSelectionToggle(expense)
            }

            binding.root.setOnClickListener {
                if (isSelectionMode) {
                    onSelectionToggle(expense)
                } else {
                    onItemClick(expense)
                }
            }

            binding.root.setOnLongClickListener {
                onItemLongClick(expense)
                true
            }
        }
    }

    class ExpenseDiffCallback : DiffUtil.ItemCallback<ExpenseListItem>() {
        override fun areItemsTheSame(oldItem: ExpenseListItem, newItem: ExpenseListItem): Boolean {
            return oldItem.id == newItem.id
        }
        
        override fun areContentsTheSame(oldItem: ExpenseListItem, newItem: ExpenseListItem): Boolean {
            return oldItem == newItem
        }

        override fun getChangePayload(oldItem: ExpenseListItem, newItem: ExpenseListItem): Any? {
            if (oldItem is ExpenseListItem.Header && newItem is ExpenseListItem.Header) {
                if (oldItem.isExpanded != newItem.isExpanded) {
                    return "EXPAND_ACTION"
                }
            }
            return super.getChangePayload(oldItem, newItem)
        }
    }
}
