package com.my.butceyonetimi

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.ListItemMonthHeaderBinding
import com.my.butceyonetimi.databinding.RecyclerviewItemBinding
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class GroupedDetailAdapter(
    private val sharedViewModel: SharedViewModel,
    private val lifecycleOwner: LifecycleOwner,
    private val onItemClick: (Any) -> Unit
) : ListAdapter<PastPaymentListItem, RecyclerView.ViewHolder>(GroupedDiffCallback()) {

    private var memberMap: Map<String, String> = emptyMap()
    private val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
    private var themeType: String = Constants.THEME_LIGHT
    var isCompactMode: Boolean = true

    private val expandedMonths = mutableSetOf<String>()
    private var fullList: List<PastPaymentListItem> = emptyList()

    init {
        sharedViewModel.themeType.observe(lifecycleOwner) {
            themeType = it
            notifyDataSetChanged()
        }
    }

    fun setMemberMap(map: Map<String, String>) {
        this.memberMap = map
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setData(items: List<PastPaymentListItem>, expandFirst: Boolean = false) {
        fullList = items
        if (expandFirst) {
            expandedMonths.clear()
            items.filterIsInstance<PastPaymentListItem.MonthHeader>().firstOrNull()?.let {
                expandedMonths.add(it.month)
            }
        }
        
        submitList(applyExpansion(fullList))
    }

    private fun applyExpansion(items: List<PastPaymentListItem>): List<PastPaymentListItem> {
        val result = mutableListOf<PastPaymentListItem>()
        val headers = items.filterIsInstance<PastPaymentListItem.MonthHeader>()
        
        headers.forEach { header ->
            val isExpanded = expandedMonths.contains(header.month)
            result.add(header.copy(isExpanded = isExpanded))
            if (isExpanded) {
                val children = items.filter {
                    when (it) {
                        is PastPaymentListItem.PaymentItem -> it.month == header.month
                        is PastPaymentListItem.IncomeItem -> it.month == header.month
                        else -> false
                    }
                }
                result.addAll(children)
            }
        }
        return result
    }

    private fun toggleExpansion(month: String) {
        if (expandedMonths.contains(month)) {
            expandedMonths.remove(month)
        } else {
            expandedMonths.add(month)
        }
        submitList(applyExpansion(fullList))
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is PastPaymentListItem.MonthHeader -> 0
            is PastPaymentListItem.PaymentItem -> 1
            is PastPaymentListItem.IncomeItem -> 2
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            0 -> HeaderViewHolder(ListItemMonthHeaderBinding.inflate(inflater, parent, false))
            else -> ItemViewHolder(RecyclerviewItemBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = getItem(position)
        when (holder) {
            is HeaderViewHolder -> if (item is PastPaymentListItem.MonthHeader) holder.bind(item)
            is ItemViewHolder -> {
                when (item) {
                    is PastPaymentListItem.PaymentItem -> holder.bindPayment(item, item.mode)
                    is PastPaymentListItem.IncomeItem -> holder.bindIncome(item, item.mode)
                    else -> {}
                }
            }
        }
    }

    inner class HeaderViewHolder(private val binding: ListItemMonthHeaderBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: PastPaymentListItem.MonthHeader) {
            binding.tvMonthHeader.text = item.month
            binding.tvTotalAmount.text = item.formattedTotalTry
            
            binding.ivExpandIcon.animate().cancel()
            binding.ivExpandIcon.rotation = if (item.isExpanded) 180f else 0f
            
            binding.root.setOnClickListener { toggleExpansion(item.month) }
        }
    }

    inner class ItemViewHolder(private val binding: RecyclerviewItemBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bindPayment(item: PastPaymentListItem.PaymentItem, mode: FilterMode) {
            val payment = item.payment
            val context = itemView.context
            val isSystemDarkMode = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val isDark = UserColorManager.isDarkTheme(themeType, isSystemDarkMode)
            
            setupLayout(isDark)

            if (mode == FilterMode.ALL && !isCompactMode) {
                val typeTag = if (payment.isShared) " (Aile Grubu)" else " (Kişisel)"
                binding.paymentName.text = "${payment.name}$typeTag"
            } else {
                binding.paymentName.text = payment.name
            }

            binding.tvCategoryIcon.text = CategoryUtils.getCategoryIcon(payment.category, false)

            if (!payment.createdBy.isNullOrEmpty() && (payment.isShared || mode != FilterMode.PERSONAL)) {
                val creatorName = memberMap[payment.createdBy] ?: "Bilinmeyen"
                binding.tvCreatedBy.text = if (isCompactMode) creatorName else "Kaydeden: $creatorName"
                binding.tvCreatedBy.visibility = View.VISIBLE
            } else {
                binding.tvCreatedBy.visibility = View.GONE
            }

            if (payment.completionDate != null) {
                val dateStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(payment.completionDate!!))
                val payerName = memberMap[payment.paidBy] ?: payment.paidByName ?: "Bilinmeyen"
                
                if (isCompactMode) {
                    binding.tvRemainingTime.text = "Tamamlandı"
                    binding.tvRemainingTime.setTextColor(Color.parseColor("#4CAF50"))
                    binding.tvRemainingTime.visibility = View.VISIBLE
                    binding.tvPaidBy.visibility = View.GONE
                    binding.tvCompletionDate.visibility = View.GONE
                } else {
                    binding.tvRemainingTime.visibility = View.GONE
                    binding.tvPaidBy.text = "Ödeyen: $payerName"
                    binding.tvPaidBy.visibility = View.VISIBLE
                    binding.tvCompletionDate.text = "Ödeme Tarihi: $dateStr"
                    binding.tvCompletionDate.visibility = View.VISIBLE
                }
            } else {
                binding.tvPaidBy.visibility = View.GONE
                binding.tvCompletionDate.visibility = View.GONE
                binding.tvRemainingTime.visibility = View.VISIBLE
                
                val currentTime = System.currentTimeMillis()
                val targetDate = if (item.instanceDate > 0) item.instanceDate else payment.paymentDate
                val diffMillis = targetDate - currentTime

                if (diffMillis > 0) {
                    val days = TimeUnit.MILLISECONDS.toDays(diffMillis)
                    val remainingText = if (days > 0) {
                        "$days gün kaldı"
                    } else {
                        val hours = TimeUnit.MILLISECONDS.toHours(diffMillis)
                        val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMillis) % 60
                        if (hours > 0) "$hours saat $minutes dakika kaldı" else "$minutes dakika kaldı"
                    }
                    binding.tvRemainingTime.text = if (isCompactMode) remainingText else "Durum: $remainingText"
                    binding.tvRemainingTime.setTextColor(if (days < 1) Color.RED else if (isDark) Color.WHITE else Color.BLACK)
                } else {
                    binding.tvRemainingTime.text = "Süresi geçti"
                    binding.tvRemainingTime.setTextColor(Color.RED)
                }
            }

            val currencyFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
            val symbol = sharedViewModel.getCurrencySymbol(payment.currencyCode)
            binding.paymentAmount.text = "${currencyFormat.format(payment.amount)} $symbol"
            
            val displayDate = if (item.instanceDate > 0) item.instanceDate else payment.paymentDate
            val formattedDate = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(displayDate))
            binding.paymentDate.text = if (isCompactMode) formattedDate else "Gider Tarihi: $formattedDate"

            binding.viewCategoryBg.background.setTint(CategoryUtils.getCategoryColor(payment.category, false))
            
            val userBgColor = UserColorManager.getUserBackgroundColor(payment.createdBy, isDark, themeType)
            binding.itemCardView.setCardBackgroundColor(userBgColor)

            itemView.setOnClickListener { onItemClick(item) }
        }

        fun bindIncome(item: PastPaymentListItem.IncomeItem, mode: FilterMode) {
            val income = item.income
            val context = itemView.context
            val isSystemDarkMode = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val isDark = UserColorManager.isDarkTheme(themeType, isSystemDarkMode)
            
            setupLayout(isDark)

            binding.paymentName.text = income.name
            binding.paymentDate.text = if (isCompactMode) CategoryUtils.normalizeCategory(income.category) else "Gelir Türü: ${CategoryUtils.normalizeCategory(income.category)}"

            binding.tvCategoryIcon.text = CategoryUtils.getCategoryIcon(income.category, true)
            binding.viewCategoryBg.background.setTint(CategoryUtils.getCategoryColor(income.category, true))

            if (!income.createdBy.isNullOrEmpty() && (income.isShared || mode != FilterMode.PERSONAL)) {
                val name = memberMap[income.createdBy] ?: "Bilinmeyen"
                binding.tvCreatedBy.text = if (isCompactMode) name else "Kaydeden: $name"
                binding.tvCreatedBy.visibility = View.VISIBLE
            } else {
                binding.tvCreatedBy.visibility = View.GONE
            }

            if (item.instanceDate > 0) {
                val formattedDate = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(item.instanceDate))
                binding.tvRemainingTime.text = formattedDate
            } else {
                binding.tvRemainingTime.text = if (income.dayOfMonth > 0) "Ayın ${income.dayOfMonth}. günü" else "Tarih Belirtilmedi"
            }
            binding.tvRemainingTime.visibility = View.VISIBLE
            binding.tvPaidBy.visibility = View.GONE
            binding.tvCompletionDate.visibility = View.GONE

            val currencyFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
            val symbol = sharedViewModel.getCurrencySymbol(income.currencyCode)
            binding.paymentAmount.text = "${currencyFormat.format(income.amount)} $symbol"
            binding.paymentAmount.setTextColor(Color.parseColor("#388E3C"))

            val userBgColor = UserColorManager.getUserBackgroundColor(income.createdBy, isDark, themeType)
            binding.itemCardView.setCardBackgroundColor(userBgColor)

            itemView.setOnClickListener { onItemClick(item) }
        }

        private fun setupLayout(isDark: Boolean) {
            val context = itemView.context
            val density = context.resources.displayMetrics.density
            val params = binding.itemCardView.layoutParams as ViewGroup.MarginLayoutParams
            val container = binding.itemCardView.getChildAt(0) as? ViewGroup

            if (isCompactMode) {
                val margin4 = (4 * density).toInt()
                val margin8 = (8 * density).toInt()
                params.setMargins(margin4, margin4, margin4, margin4)
                container?.setPadding(margin8, margin8, margin8, margin8)
                binding.paymentName.textSize = 13f
                binding.paymentAmount.textSize = 13f
                binding.viewCategoryBg.visibility = View.GONE
                binding.tvCategoryIcon.visibility = View.GONE
            } else {
                val margin16 = (16 * density).toInt()
                val margin8 = (8 * density).toInt()
                val margin12 = (12 * density).toInt()
                params.setMargins(margin16, margin8, margin16, margin8)
                container?.setPadding(margin12, margin12, margin12, margin12)
                binding.paymentName.textSize = 16f
                binding.paymentAmount.textSize = 16f
                binding.viewCategoryBg.visibility = View.VISIBLE
                binding.tvCategoryIcon.visibility = View.VISIBLE
            }

            if (isDark) {
                binding.paymentName.setTextColor(Color.WHITE)
                binding.paymentDate.setTextColor(Color.LTGRAY)
                binding.tvRemainingTime.setTextColor(Color.WHITE)
            } else {
                binding.paymentName.setTextColor(Color.BLACK)
                binding.paymentDate.setTextColor(Color.GRAY)
                binding.tvRemainingTime.setTextColor(Color.BLACK)
            }
        }
    }
}

class GroupedDiffCallback : DiffUtil.ItemCallback<PastPaymentListItem>() {
    override fun areItemsTheSame(oldItem: PastPaymentListItem, newItem: PastPaymentListItem) = oldItem.id == newItem.id
    override fun areContentsTheSame(oldItem: PastPaymentListItem, newItem: PastPaymentListItem) = oldItem == newItem
}
