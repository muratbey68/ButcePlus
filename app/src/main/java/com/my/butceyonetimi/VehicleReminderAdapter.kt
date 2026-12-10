package com.my.butceyonetimi

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.ItemVehicleReminderHeaderBinding
import com.my.butceyonetimi.databinding.ItemVehicleTransactionBinding
import java.text.SimpleDateFormat
import java.util.*

sealed class ReminderListItem {
    abstract val id: String
    
    data class Header(
        val vehicle: Vehicle, 
        val reminderCount: Int,
        val isExpanded: Boolean = false
    ) : ReminderListItem() {
        override val id: String = "header_${vehicle.id}"
    }
    
    data class Reminder(val reminder: VehicleServiceReminder) : ReminderListItem() {
        override val id: String = "reminder_${reminder.id}"
    }
}

class VehicleReminderAdapter(
    private val onItemClick: (VehicleServiceReminder) -> Unit,
    private val onHeaderClick: (Int) -> Unit,
    private val onItemLongClick: (VehicleServiceReminder) -> Unit = {},
    private val onSelectionToggle: (VehicleServiceReminder) -> Unit = {}
) : ListAdapter<ReminderListItem, RecyclerView.ViewHolder>(ReminderDiffCallback()) {

    private val sdf = SimpleDateFormat("dd/MM/yyyy", Locale("tr", "TR"))
    private val dateTimeSdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("tr", "TR"))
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
            is ReminderListItem.Header -> TYPE_HEADER
            is ReminderListItem.Reminder -> TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val layoutInflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderViewHolder(ItemVehicleReminderHeaderBinding.inflate(layoutInflater, parent, false))
        } else {
            ReminderViewHolder(ItemVehicleTransactionBinding.inflate(layoutInflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        when (holder) {
            is HeaderViewHolder -> {
                val header = item as ReminderListItem.Header
                holder.bind(header)
                holder.itemView.setOnClickListener { onHeaderClick(header.vehicle.id) }
            }
            is ReminderViewHolder -> {
                val reminder = item as ReminderListItem.Reminder
                holder.bind(reminder.reminder)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
        } else {
            val item = getItem(position)
            for (payload in payloads) {
                if (payload == "EXPAND_ACTION" && holder is HeaderViewHolder && item is ReminderListItem.Header) {
                    holder.animateArrow(item.isExpanded)
                }
            }
        }
    }

    inner class HeaderViewHolder(private val binding: ItemVehicleReminderHeaderBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(header: ReminderListItem.Header) {
            binding.tvVehiclePlate.text = header.vehicle.plate
            binding.tvVehicleName.text = buildString {
                if (!header.vehicle.brand.isNullOrEmpty()) append("${header.vehicle.brand}-")
                if (!header.vehicle.model.isNullOrEmpty()) append("${header.vehicle.model}-")
                if (header.vehicle.year != null) append(header.vehicle.year)
            }.removeSuffix("-")
            binding.tvReminderCount.text = "${header.reminderCount} Hatırlatıcı"
            
            // Cancel existing animation and set direct rotation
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

    inner class ReminderViewHolder(private val binding: ItemVehicleTransactionBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(reminder: VehicleServiceReminder) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = reminder.expiryDate
                add(Calendar.DAY_OF_YEAR, -reminder.reminderDays)
            }
            val reminderDateStr = sdf.format(cal.time)

            binding.tvTransactionDesc.text = reminder.serviceName
            binding.tvTransactionDate.text = "Son Tarih: ${dateTimeSdf.format(Date(reminder.expiryDate))}"
            binding.tvTransactionExtra.text = if (reminder.reminderDays > 0) {
                "Hatırlatma: $reminderDateStr (${reminder.reminderDays} gün önce)"
            } else {
                "Hatırlatma: $reminderDateStr"
            }
            
            binding.tvTransactionValue.text = if (reminder.isCompleted) {
                "Tamamlandı"
            } else {
                val calNow = Calendar.getInstance()
                val calExpiry = Calendar.getInstance().apply { timeInMillis = reminder.expiryDate }
                
                // Set hours to 0 to compare exact days
                val d1 = Calendar.getInstance().apply {
                    set(calNow.get(Calendar.YEAR), calNow.get(Calendar.MONTH), calNow.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                val d2 = Calendar.getInstance().apply {
                    set(calExpiry.get(Calendar.YEAR), calExpiry.get(Calendar.MONTH), calExpiry.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                
                val diff = d2 - d1
                val days = (diff / (24 * 60 * 60 * 1000)).toInt()
                when {
                    days > 0 -> "$days gün kaldı"
                    days == 0 -> "Bugün son!"
                    else -> "${Math.abs(days)} gün geçti"
                }
            }

            binding.tvTransactionIcon.text = "📅"
            
            val primaryColor = binding.tvTransactionValue.currentTextColor
            binding.viewTransactionTypeBg.background?.setTint(primaryColor)
            
            // Selection CheckBox handling
            binding.cbSelection.visibility = if (isSelectionMode) android.view.View.VISIBLE else android.view.View.GONE
            binding.cbSelection.setOnCheckedChangeListener(null)
            binding.cbSelection.isChecked = selectedIds.contains(reminder.id)
            binding.cbSelection.setOnCheckedChangeListener { _, _ ->
                onSelectionToggle(reminder)
            }

            binding.root.setOnClickListener {
                if (isSelectionMode) {
                    onSelectionToggle(reminder)
                } else {
                    onItemClick(reminder)
                }
            }

            binding.root.setOnLongClickListener {
                onItemLongClick(reminder)
                true
            }
        }
    }

    class ReminderDiffCallback : DiffUtil.ItemCallback<ReminderListItem>() {
        override fun areItemsTheSame(oldItem: ReminderListItem, newItem: ReminderListItem): Boolean {
            return oldItem.id == newItem.id
        }
        
        override fun areContentsTheSame(oldItem: ReminderListItem, newItem: ReminderListItem): Boolean {
            return oldItem == newItem
        }

        override fun getChangePayload(oldItem: ReminderListItem, newItem: ReminderListItem): Any? {
            if (oldItem is ReminderListItem.Header && newItem is ReminderListItem.Header) {
                if (oldItem.isExpanded != newItem.isExpanded) {
                    return "EXPAND_ACTION"
                }
            }
            return super.getChangePayload(oldItem, newItem)
        }
    }
}
