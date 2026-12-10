package com.my.butceyonetimi

import android.content.res.Configuration
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.RecyclerviewItemBinding
import android.os.Handler
import android.os.Looper
import androidx.core.graphics.ColorUtils
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

private val INSTALLMENT_REGEX = Regex(" \\(\\d+/\\d+\\)$")

private fun stripInstallmentSuffix(name: String): String {
    return name.replace(INSTALLMENT_REGEX, "").trim()
}

class PaymentListAdapter(
    private val onItemClicked: (Payment) -> Unit,
    private val onItemLongClicked: (Payment) -> Unit = {},
    private val onSelectionChanged: (Int) -> Unit = {},
    private val onToggleActive: (Payment) -> Unit = {},
    private val onSelectAll: (Payment) -> Unit = {},
    private val onMarkPaid: (Payment) -> Unit = {},
    private val onDelete: (Payment) -> Unit = {},
    private val sharedViewModel: SharedViewModel,
    private val lifecycleOwner: LifecycleOwner,
    private val getCurrentFilterMode: () -> FilterMode = { FilterMode.PERSONAL }
) : ListAdapter<Payment, PaymentListAdapter.PaymentViewHolder>(PaymentsComparator()) {

    private val selectedItems = mutableSetOf<Int>()
    var isSelectionMode = false
        private set
    val isSelectionModeActive: Boolean
        get() = isSelectionMode
    val isAllSelected: Boolean
        get() = currentList.isNotEmpty() && selectedItems.size == currentList.size
    private var memberMap: Map<String, String> = emptyMap()
    private var longPressedPaymentId: Int? = null
    private var exchangeRatesCache: Map<String, Double> = emptyMap()

    init {
        sharedViewModel.exchangeRates.observe(lifecycleOwner) { rates ->
            exchangeRatesCache = rates ?: emptyMap()
            notifyDataSetChanged()
        }
        sharedViewModel.dateRange.observe(lifecycleOwner) {
            notifyDataSetChanged()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var attachedRecyclerView: RecyclerView? = null
    private var isDarkMode: Boolean = false

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!isSelectionModeActive) {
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

    fun setMemberMap(map: Map<String, String>) {
        this.memberMap = map
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PaymentViewHolder {
        val binding = RecyclerviewItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return PaymentViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PaymentViewHolder, position: Int) {
        val current = getItem(position)
        holder.bind(current, sharedViewModel, lifecycleOwner, getCurrentFilterMode(), isSelectionMode, selectedItems.contains(current.id), memberMap, longPressedPaymentId == current.id, exchangeRatesCache)

        holder.itemView.setOnClickListener {
            val updatedCurrent = getItem(holder.adapterPosition)
            if (isSelectionMode) {
                toggleSelection(updatedCurrent.id)
            } else {
                onItemClicked(updatedCurrent)
            }
        }

        holder.itemView.setOnLongClickListener {
            val updatedCurrent = getItem(holder.adapterPosition)
            longPressedPaymentId = updatedCurrent.id
            holder.showActionButtons()
            true
        }
        
        // Set up action button listeners
        holder.setOnSelectAllClickListener {
            val updatedCurrent = getItem(holder.adapterPosition)
            onSelectAll(updatedCurrent)
            hideActionButtons(holder)
        }
        
        holder.setOnMarkPaidClickListener {
            val updatedCurrent = getItem(holder.adapterPosition)
            onMarkPaid(updatedCurrent)
            hideActionButtons(holder)
        }
        
        holder.setOnDeleteClickListener {
            val updatedCurrent = getItem(holder.adapterPosition)
            onDelete(updatedCurrent)
            hideActionButtons(holder)
        }
    }
    
    override fun onBindViewHolder(holder: PaymentViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
        } else {
            val current = getItem(position)
            for (payload in payloads) {
                if (payload == "SELECTION_CHANGED") {
                    holder.updateSelection(selectedItems.contains(current.id), isSelectionMode)
                }
            }
        }
    }

    private fun hideActionButtons(holder: PaymentViewHolder) {
        longPressedPaymentId = null
        holder.hideActionButtons()
    }

    fun toggleSelection(id: Int) {
        if (selectedItems.contains(id)) {
            selectedItems.remove(id)
        } else {
            selectedItems.add(id)
        }
        
        isSelectionMode = selectedItems.isNotEmpty()
        
        notifyItemRangeChanged(0, itemCount, "SELECTION_CHANGED")
        onSelectionChanged(selectedItems.size)
    }

    fun selectAll() {
        selectedItems.clear()
        currentList.forEach { selectedItems.add(it.id) }
        isSelectionMode = true
        notifyItemRangeChanged(0, itemCount, "SELECTION_CHANGED")
        onSelectionChanged(selectedItems.size)
    }

    fun getSelectedPayments(): List<Payment> {
        return currentList.filter { selectedItems.contains(it.id) }
    }

    fun clearSelection() {
        selectedItems.clear()
        isSelectionMode = false
        notifyItemRangeChanged(0, itemCount, "SELECTION_CHANGED")
        onSelectionChanged(0)
    }

    fun clearAllSelectionsKeepMode() {
        selectedItems.clear()
        isSelectionMode = currentList.isNotEmpty()
        notifyItemRangeChanged(0, itemCount, "SELECTION_CHANGED")
        onSelectionChanged(0)
    }

    class PaymentViewHolder(private val binding: RecyclerviewItemBinding) : RecyclerView.ViewHolder(binding.root) {
        
        companion object {
            private val trLocale = Locale("tr", "TR")
            private val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", trLocale)
            private val dateOnlyFormat = SimpleDateFormat("dd/MM/yyyy", trLocale)
            private val currencyFormat = NumberFormat.getInstance(trLocale).apply {
                minimumFractionDigits = 0
                maximumFractionDigits = 2
            }
            private val monthFormat = SimpleDateFormat("MMMM", trLocale)
        }

        fun bind(
            payment: Payment, 
            sharedViewModel: SharedViewModel, 
            lifecycleOwner: LifecycleOwner, 
            currentFilterMode: FilterMode,
            isSelectionMode: Boolean,
            isSelected: Boolean,
            memberMap: Map<String, String>,
            showActions: Boolean = false,
            exchangeRates: Map<String, Double> = emptyMap()
        ) {
            val context = itemView.context
            updateSelection(isSelected, isSelectionMode)
            
            // Show or hide action buttons based on long-press
            binding.layoutLeftActions.visibility = if (showActions) View.VISIBLE else View.GONE
            binding.layoutRightActions.visibility = if (showActions) View.VISIBLE else View.GONE
            
            val baseName = stripInstallmentSuffix(payment.name)
            val displayName = if (payment.isInstallment) {
                val suffix = " (${payment.currentInstallment}/${payment.totalInstallments})"
                "$baseName$suffix"
            } else {
                baseName
            }

            if (currentFilterMode == FilterMode.ALL) {
                val typeTag = if (payment.isShared) " (Aile Grubu)" else " (Kişisel)"
                binding.paymentName.text = "$displayName$typeTag"
            } else {
                binding.paymentName.text = displayName
            }
            
            // Check if it's an overdue payment from past months
            val currentRange = sharedViewModel.dateRange.value
            if (currentRange != null && payment.paymentDate < currentRange.first && payment.isActive && !payment.isDeleted) {
                val cal = Calendar.getInstance().apply { timeInMillis = payment.paymentDate }
                val preferredDay = sharedViewModel.preferredDay.value ?: 1
                val actualPayDay = minOf(preferredDay, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
                
                // Eğer ödeme günü maaş gününden önceyse, bir önceki ayın bütçesine aittir.
                if (cal.get(Calendar.DAY_OF_MONTH) < actualPayDay) {
                    cal.add(Calendar.MONTH, -1)
                }

                val monthName = monthFormat.format(cal.time)
                    .replaceFirstChar { if (it.isLowerCase()) it.titlecase(trLocale) else it.toString() }
                binding.tvOverdueFromPast.text = "$monthName ayı bütçesinden ödenmemiş giderler"
                binding.tvOverdueFromPast.visibility = View.VISIBLE
            } else {
                binding.tvOverdueFromPast.visibility = View.GONE
            }

            binding.paymentDate.text = "Ödeme Tarihi: ${dateFormat.format(Date(payment.paymentDate))}"
            binding.paymentDate.visibility = View.VISIBLE

            val isDarkMode = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            updateTimerOnly(payment, System.currentTimeMillis(), isDarkMode)

            if (!payment.createdBy.isNullOrEmpty() && (payment.isShared || currentFilterMode != FilterMode.PERSONAL)) {
                val creatorName = memberMap[payment.createdBy]
                binding.tvCreatedBy.text = context.getString(R.string.label_created_by, creatorName ?: payment.createdBy)
                binding.tvCreatedBy.visibility = View.VISIBLE
                
                val createdDateStr = dateFormat.format(Date(payment.createdAt))
                binding.tvCreatedAt.text = "Oluşturma Tarihi: $createdDateStr"
                binding.tvCreatedAt.visibility = View.VISIBLE
            } else {
                binding.tvCreatedBy.visibility = View.GONE
                binding.tvCreatedAt.visibility = View.GONE
            }

            if (payment.reminderDaysBefore > 0 && payment.isActive) {
                val reminderTime = payment.paymentDate - TimeUnit.DAYS.toMillis(payment.reminderDaysBefore.toLong())
                val reminderDateStr = dateOnlyFormat.format(Date(reminderTime))
                binding.tvReminderDate.text = context.getString(R.string.label_reminder_date_info, reminderDateStr)
                binding.tvReminderDate.visibility = View.VISIBLE
            } else {
                binding.tvReminderDate.visibility = View.GONE
            }
            
            binding.tvCategoryIcon.text = CategoryUtils.getCategoryIcon(payment.category, false)

            val symbol = when(payment.currencyCode) {
                "TRY" -> "\u20BA"
                "USD" -> "$"
                "EUR" -> "€"
                "GBP" -> "£"
                else -> "\u20BA"
            }

            val originalAmount = "${currencyFormat.format(payment.amount)} $symbol"
            binding.paymentAmount.text = originalAmount

            if (payment.currencyCode != "TRY" && exchangeRates.containsKey(payment.currencyCode)) {
                val rate = exchangeRates[payment.currencyCode] ?: 1.0
                val expectedTRY = payment.amount * rate
                binding.tvAmountTry.text = "(≈ ${currencyFormat.format(expectedTRY)} \u20BA)"
                binding.tvAmountTry.visibility = View.VISIBLE
            } else {
                binding.tvAmountTry.visibility = View.GONE
            }
            
            val categoryColor = if (payment.isActive) {
                CategoryUtils.getCategoryColor(payment.category, false)
            } else {
                Color.GRAY
            }
            
            binding.viewCategoryBg.background.setTint(categoryColor)

            val themeType = sharedViewModel.themeType.value ?: Constants.THEME_LIGHT
            val darkMode = isDarkMode()
            val isDarkTheme = UserColorManager.isDarkTheme(themeType, darkMode)

            val primaryTextColor = if (isDarkTheme) Color.WHITE else Color.BLACK
            val secondaryTextColor = if (isDarkTheme) Color.parseColor("#BDBDBD") else Color.parseColor("#757575")

            val userBgColor = UserColorManager.getUserBackgroundColor(
                payment.createdBy,
                darkMode,
                themeType
            )

            if (isSelected) {
                val selectedOverlay = if (darkMode) Color.parseColor("#4D3D3D3D") else Color.parseColor("#4DE3F2FD")
                binding.itemCardView.setCardBackgroundColor(ColorUtils.compositeColors(selectedOverlay, userBgColor))
            } else {
                binding.itemCardView.setCardBackgroundColor(userBgColor)
            }
            
            if (payment.isActive) {
                binding.paymentName.setTextColor(primaryTextColor)
                binding.paymentAmount.setTextColor(if (isDarkTheme) Color.WHITE else categoryColor)
                binding.paymentDate.setTextColor(secondaryTextColor)
                binding.tvAmountTry.setTextColor(secondaryTextColor)
                binding.tvRemainingTime.setTextColor(secondaryTextColor)
                binding.tvCreatedAt.setTextColor(secondaryTextColor)
                binding.tvReminderDate.setTextColor(secondaryTextColor)
                binding.tvCreatedBy.setTextColor(if (isDarkTheme) Color.parseColor("#90CAF9") else Color.parseColor("#1976D2"))
            } else {
                binding.paymentName.setTextColor(Color.GRAY)
                binding.paymentAmount.setTextColor(Color.GRAY)
                binding.paymentDate.setTextColor(Color.GRAY)
                binding.tvAmountTry.setTextColor(Color.GRAY)
                binding.tvRemainingTime.setTextColor(Color.GRAY)
                binding.tvCreatedAt.setTextColor(Color.GRAY)
                binding.tvReminderDate.setTextColor(Color.GRAY)
                binding.tvCreatedBy.setTextColor(Color.GRAY)
            }
        }

        fun updateSelection(isSelected: Boolean, isSelectionMode: Boolean) {
            binding.cbSelection.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
            binding.cbSelection.isChecked = isSelected
            if (isSelectionMode) {
                binding.cbSelection.jumpDrawablesToCurrentState()
            }
        }

        fun updateTimerOnly(payment: Payment, currentTime: Long, isDarkMode: Boolean) {
            val context = itemView.context
            if (!payment.isActive) {
                val inactiveText = "(${context.getString(R.string.msg_payment_inactive)})"
                if (binding.tvRemainingTime.text != inactiveText) {
                    binding.tvRemainingTime.text = inactiveText
                    binding.tvRemainingTime.setTextColor(Color.GRAY)
                }
                binding.itemCardView.alpha = 0.6f
                return
            }

            binding.itemCardView.alpha = 1.0f

            val diffMillis = payment.paymentDate - currentTime
            
            if (diffMillis > 0) {
                val days = TimeUnit.MILLISECONDS.toDays(diffMillis)
                val hours = TimeUnit.MILLISECONDS.toHours(diffMillis) % 24
                val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMillis) % 60
                val seconds = TimeUnit.MILLISECONDS.toSeconds(diffMillis) % 60

                val remainingText = when {
                    diffMillis >= 2 * 86400000L -> {
                        context.getString(R.string.msg_remaining_days, days)
                    }
                    diffMillis >= 86400000L -> {
                        if (hours > 0) " (Kalan: $days gün $hours sa)" else " (Kalan: $days gün)"
                    }
                    else -> {
                        buildString {
                            append(" (Kalan: ")
                            if (hours > 0) append("$hours sa ")
                            if (minutes > 0) append("$minutes dk")
                            if (hours == 0L && minutes == 0L) append("$seconds sn")
                            append(")")
                        }
                    }
                }

                if (binding.tvRemainingTime.text != remainingText) {
                    binding.tvRemainingTime.text = remainingText
                    val timeColor = when {
                        days < 1 -> Color.parseColor("#EF5350")
                        days in 1..3 -> Color.parseColor("#FF9800")
                        else -> if (isDarkMode) Color.WHITE else Color.BLACK
                    }
                    binding.tvRemainingTime.setTextColor(timeColor)
                }
            } else {
                val overdueText = context.getString(R.string.msg_overdue)
                if (binding.tvRemainingTime.text != overdueText) {
                    binding.tvRemainingTime.text = overdueText
                    binding.tvRemainingTime.setTextColor(Color.parseColor("#EF5350"))
                }
            }
        }

        private fun isDarkMode(): Boolean {
            return (itemView.context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        
        fun showActionButtons() {
            binding.layoutLeftActions.visibility = View.VISIBLE
            binding.layoutRightActions.visibility = View.VISIBLE
        }
        
        fun hideActionButtons() {
            binding.layoutLeftActions.visibility = View.GONE
            binding.layoutRightActions.visibility = View.GONE
        }
        
        fun setOnSelectAllClickListener(listener: () -> Unit) {
            binding.btnSelectAll.setOnClickListener { listener() }
        }
        
        fun setOnMarkPaidClickListener(listener: () -> Unit) {
            binding.btnMarkPaid.setOnClickListener { listener() }
        }
        
        fun setOnDeleteClickListener(listener: () -> Unit) {
            binding.btnDelete.setOnClickListener { listener() }
        }
    }

    class PaymentsComparator : DiffUtil.ItemCallback<Payment>() {
        override fun areItemsTheSame(oldItem: Payment, newItem: Payment): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: Payment, newItem: Payment): Boolean {
            return oldItem == newItem
        }
    }
}
