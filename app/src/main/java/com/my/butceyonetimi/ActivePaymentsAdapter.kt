package com.my.butceyonetimi

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.RecyclerviewItemBinding

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import java.util.concurrent.TimeUnit

class ActivePaymentsAdapter(
    private val onItemClicked: (Payment) -> Unit,
    private val onItemLongClicked: (Int) -> Unit,
    private val onToggleSelection: (Int) -> Unit,
    private val onSelectAll: (Payment) -> Unit,
    private val onMarkPaid: (Payment) -> Unit,
    private val onDelete: (Payment) -> Unit
) : ListAdapter<ActivePaymentListItem, ActivePaymentsAdapter.PaymentViewHolder>(ActivePaymentsDiffCallback()) {

    private val handler = Handler(Looper.getMainLooper())
    private var attachedRecyclerView: RecyclerView? = null
    private var isDarkMode: Boolean = false
    
    private val updateRunnable = object : Runnable {
        override fun run() {
            attachedRecyclerView?.let { rv ->
                val currentTime = System.currentTimeMillis()
                for (i in 0 until rv.childCount) {
                    val view = rv.getChildAt(i)
                    val holder = rv.getChildViewHolder(view) as? PaymentViewHolder
                    if (holder != null) {
                        val pos = holder.adapterPosition
                        if (pos != RecyclerView.NO_POSITION && pos < currentList.size) {
                            holder.updateTimerOnly(getItem(pos), currentTime, isDarkMode)
                        }
                    }
                }
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
        isDarkMode = (recyclerView.context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        handler.post(updateRunnable)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        attachedRecyclerView = null
        handler.removeCallbacks(updateRunnable)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PaymentViewHolder {
        val binding = RecyclerviewItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PaymentViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PaymentViewHolder, position: Int) {
        val item = getItem(position)
        holder.bind(item, onItemClicked, onItemLongClicked, onToggleSelection, onSelectAll, onMarkPaid, onDelete)
    }

    override fun onBindViewHolder(holder: PaymentViewHolder, position: Int, payloads: MutableList<Any>) {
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

    class PaymentViewHolder(private val binding: RecyclerviewItemBinding) : RecyclerView.ViewHolder(binding.root) {
        private var currentItem: ActivePaymentListItem? = null

        fun bind(
            item: ActivePaymentListItem,
            onItemClicked: (Payment) -> Unit,
            onItemLongClicked: (Int) -> Unit,
            onToggleSelection: (Int) -> Unit,
            onSelectAll: (Payment) -> Unit,
            onMarkPaid: (Payment) -> Unit,
            onDelete: (Payment) -> Unit
        ) {
            this.currentItem = item
            updateSelection(item)
            
            binding.paymentName.text = item.name
            binding.paymentName.setTextColor(item.nameTextColor)
            binding.paymentDate.text = item.paymentDateText
            binding.paymentAmount.text = item.originalAmountText
            binding.tvAmountTry.text = item.tryAmountText
            binding.tvAmountTry.visibility = if (item.tryAmountText != null) View.VISIBLE else View.GONE

            binding.tvCreatedBy.text = item.createdByText
            binding.tvCreatedBy.visibility = if (item.createdByText != null) View.VISIBLE else View.GONE
            binding.tvCreatedAt.text = item.createdAtText
            binding.tvCreatedAt.visibility = if (item.createdAtText != null) View.VISIBLE else View.GONE

            binding.tvReminderDate.text = item.reminderDateText
            binding.tvReminderDate.visibility = if (item.reminderDateText != null) View.VISIBLE else View.GONE

            binding.tvCategoryIcon.text = item.categoryIcon
            binding.tvOverdueFromPast.text = item.overdueFromPastText
            binding.tvOverdueFromPast.visibility = if (item.overdueFromPastText != null) View.VISIBLE else View.GONE

            updateTimerOnly(item, System.currentTimeMillis(), (itemView.context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)

            binding.root.setOnClickListener {
                currentItem?.let { current ->
                    if (current.isSelectionMode) {
                        onToggleSelection(current.id)
                    } else {
                        onItemClicked(current.payment)
                    }
                }
            }

            binding.root.setOnLongClickListener {
                currentItem?.let { current ->
                    if (!current.isSelectionMode) {
                        onItemLongClicked(current.id)
                    } else {
                        onToggleSelection(current.id)
                    }
                }
                true
            }

            binding.btnSelectAll.setOnClickListener { currentItem?.let { onSelectAll(it.payment) } }
            binding.btnMarkPaid.setOnClickListener { currentItem?.let { onMarkPaid(it.payment) } }
            binding.btnDelete.setOnClickListener { currentItem?.let { onDelete(it.payment) } }
        }

        fun updateSelection(item: ActivePaymentListItem) {
            this.currentItem = item
            binding.cbSelection.visibility = if (item.isSelectionMode) View.VISIBLE else View.GONE
            binding.cbSelection.isChecked = item.isSelected
            if (item.isSelectionMode) {
                binding.cbSelection.jumpDrawablesToCurrentState()
            }
            
            binding.layoutLeftActions.visibility = if (item.showActions) View.VISIBLE else View.GONE
            binding.layoutRightActions.visibility = if (item.showActions) View.VISIBLE else View.GONE
            binding.btnDelete.visibility = if (item.canDelete) View.VISIBLE else View.GONE
            
            binding.itemCardView.setCardBackgroundColor(item.backgroundColor)
            binding.itemCardView.alpha = item.itemAlpha
        }

        fun updateTimerOnly(item: ActivePaymentListItem, currentTime: Long, isDarkMode: Boolean) {
            val payment = item.payment
            if (!payment.isActive) {
                val statusText = "(Ödendi)"
                if (binding.tvRemainingTime.text != statusText) {
                    binding.tvRemainingTime.text = statusText
                    binding.tvRemainingTime.setTextColor(Color.GRAY)
                }
                return
            }

            val diffMillis = payment.paymentDate - currentTime
            
            if (diffMillis > 0) {
                val days = TimeUnit.MILLISECONDS.toDays(diffMillis)
                val hours = TimeUnit.MILLISECONDS.toHours(diffMillis) % 24
                val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMillis) % 60
                val seconds = TimeUnit.MILLISECONDS.toSeconds(diffMillis) % 60

                val remainingText = when {
                    diffMillis >= 2 * 86400000L -> "${days} gün"
                    diffMillis >= 86400000L -> {
                        if (hours > 0) "$days gün $hours saat" else "$days gün"
                    }
                    else -> {
                        buildString {
                            if (hours > 0) append("$hours saat ")
                            if (minutes > 0) append("$minutes dk")
                            if (hours == 0L && minutes == 0L) append("$seconds sn")
                        }
                    }
                }

                val fullText = "Ödemeye Kalan Süre: $remainingText kaldı"
                if (binding.tvRemainingTime.text != fullText) {
                    binding.tvRemainingTime.text = fullText
                    val timeColor = when {
                        days < 1 -> Color.parseColor("#EF5350")
                        days in 1..3 -> Color.parseColor("#FF9800")
                        else -> if (isDarkMode) Color.WHITE else Color.BLACK
                    }
                    binding.tvRemainingTime.setTextColor(timeColor)
                }
            } else {
                val overdueText = "Ödeme Durumu: Gecikti"
                if (binding.tvRemainingTime.text != overdueText) {
                    binding.tvRemainingTime.text = overdueText
                    binding.tvRemainingTime.setTextColor(Color.parseColor("#EF5350"))
                }
            }
        }
    }
}

class ActivePaymentsDiffCallback : DiffUtil.ItemCallback<ActivePaymentListItem>() {
    override fun areItemsTheSame(oldItem: ActivePaymentListItem, newItem: ActivePaymentListItem): Boolean = 
        oldItem.id == newItem.id
        
    override fun areContentsTheSame(oldItem: ActivePaymentListItem, newItem: ActivePaymentListItem): Boolean = 
        oldItem == newItem

    override fun getChangePayload(oldItem: ActivePaymentListItem, newItem: ActivePaymentListItem): Any? {
        if (oldItem.isSelected != newItem.isSelected || 
            oldItem.isSelectionMode != newItem.isSelectionMode || 
            oldItem.showActions != newItem.showActions) {
            return "SELECTION_CHANGED"
        }
        return super.getChangePayload(oldItem, newItem)
    }
}
