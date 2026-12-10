package com.my.butceyonetimi

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.RecyclerviewItemBinding
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class TransactionDetailAdapter(
    private val sharedViewModel: SharedViewModel,
    private val lifecycleOwner: LifecycleOwner,
    private val onItemClick: (Any) -> Unit
) : RecyclerView.Adapter<TransactionDetailAdapter.ViewHolder>() {
    private var displayItems: List<Any> = emptyList() // Payment or Income
    private var currentFilterMode: FilterMode = FilterMode.PERSONAL
    private var memberMap: Map<String, String> = emptyMap()
    private val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
    private var themeType: String = Constants.THEME_LIGHT
    var isCompactMode: Boolean = false

    init {
        sharedViewModel.themeType.observe(lifecycleOwner) {
            themeType = it
            notifyDataSetChanged()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val updateRunnable = object : Runnable {
        override fun run() {
            notifyDataSetChanged()
            handler.postDelayed(this, 60000) // Her dakika güncelle
        }
    }

    fun startTimer() {
        handler.post(updateRunnable)
    }

    fun stopTimer() {
        handler.removeCallbacks(updateRunnable)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setPayments(newPayments: List<Payment>, newIncomes: List<Income>, filterMode: FilterMode) {
        displayItems = newIncomes + newPayments
        currentFilterMode = filterMode
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setMemberMap(map: Map<String, String>) {
        this.memberMap = map
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = RecyclerviewItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = displayItems[position]
        val context = holder.itemView.context
        val isSystemDarkMode = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val isDark = UserColorManager.isDarkTheme(themeType, isSystemDarkMode)

        val density = context.resources.displayMetrics.density
        val params = holder.binding.itemCardView.layoutParams as ViewGroup.MarginLayoutParams
        val container = holder.binding.itemCardView.getChildAt(0) as? ViewGroup

        if (isCompactMode) {
            val margin4 = (4 * density).toInt()
            val margin8 = (8 * density).toInt()
            
            params.setMargins(margin4, margin4, margin4, margin4)
            container?.setPadding(margin8, margin8, margin8, margin8)
            
            holder.binding.paymentName.textSize = 13f
            holder.binding.paymentAmount.textSize = 13f
            holder.binding.viewCategoryBg.visibility = View.GONE
            holder.binding.tvCategoryIcon.visibility = View.GONE
            
            val detailsParams = holder.binding.layoutDetails.layoutParams as ViewGroup.MarginLayoutParams
            detailsParams.marginStart = margin8
            holder.binding.layoutDetails.layoutParams = detailsParams
        } else {
            val margin16 = (16 * density).toInt()
            val margin8 = (8 * density).toInt()
            val margin12 = (12 * density).toInt()
            
            params.setMargins(margin16, margin8, margin16, margin8)
            container?.setPadding(margin12, margin12, margin12, margin12)
            
            holder.binding.paymentName.textSize = 16f // Varsayılan boyut
            holder.binding.paymentAmount.textSize = 16f
            holder.binding.viewCategoryBg.visibility = View.VISIBLE
            holder.binding.tvCategoryIcon.visibility = View.VISIBLE
            
            val detailsParams = holder.binding.layoutDetails.layoutParams as ViewGroup.MarginLayoutParams
            detailsParams.marginStart = margin16
            holder.binding.layoutDetails.layoutParams = detailsParams
        }

        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }

        if (item is Income) {
            if (currentFilterMode == FilterMode.ALL && !isCompactMode) {
                val typeTag = if (item.isShared) " (Aile Grubu)" else " (Kişisel)"
                holder.binding.paymentName.text = "${item.name}$typeTag"
            } else {
                holder.binding.paymentName.text = item.name
            }
            holder.binding.paymentDate.text = if (isCompactMode) CategoryUtils.normalizeCategory(item.category) else "Gelir Türü: ${CategoryUtils.normalizeCategory(item.category)}"

            holder.binding.tvCategoryIcon.text = CategoryUtils.getCategoryIcon(item.category, true)
            val iconColor = CategoryUtils.getCategoryColor(item.category, true)
            holder.binding.viewCategoryBg.background.setTint(iconColor)
            holder.binding.viewCategoryBg.alpha = 1.0f
            holder.binding.tvCategoryIcon.setTextColor(Color.WHITE)

            if (!item.createdBy.isNullOrEmpty() && (item.isShared || currentFilterMode != FilterMode.PERSONAL)) {
                val name = memberMap[item.createdBy] ?: "Bilinmeyen"
                holder.binding.tvCreatedBy.text = if (isCompactMode) name else "Kaydeden: $name"
                holder.binding.tvCreatedBy.visibility = View.VISIBLE
            } else {
                holder.binding.tvCreatedBy.visibility = View.GONE
            }

            holder.binding.tvRemainingTime.text = if (item.dayOfMonth > 0) {
                if (isCompactMode) "Ayın ${item.dayOfMonth}. günü" else "Gelir Günü: Ayın ${item.dayOfMonth}. günü"
            } else "Tarih Belirtilmedi"

            if (isDark) {
                val incomeGreen = Color.parseColor("#388E3C")
                holder.binding.tvRemainingTime.setTextColor(incomeGreen)
                holder.binding.paymentDate.setTextColor(incomeGreen)
            } else {
                holder.binding.tvRemainingTime.setTextColor(context.getColor(R.color.primary))
                holder.binding.paymentDate.setTextColor(if (themeType == Constants.THEME_YELLOW_LIGHT) Color.BLACK else Color.GRAY)
            }

            holder.binding.tvRemainingTime.visibility = View.VISIBLE
            holder.binding.tvPaidBy.visibility = View.GONE
            holder.binding.tvCompletionDate.visibility = View.GONE

            val symbol = sharedViewModel.getCurrencySymbol(item.currencyCode)
            holder.binding.paymentAmount.text = "${currencyFormat.format(item.amount)} $symbol"

            if (isCompactMode) {
                holder.binding.tvAmountTry.visibility = View.GONE
            }

            val userBgColor = UserColorManager.getUserBackgroundColor(item.createdBy, isDark, themeType)
            holder.binding.itemCardView.setCardBackgroundColor(userBgColor)

            holder.itemView.setOnClickListener { onItemClick(item) }
        } else if (item is Payment) {
            val payment = item
            if (currentFilterMode == FilterMode.ALL && !isCompactMode) {
                val typeTag = if (payment.isShared) " (Aile Grubu)" else " (Kişisel)"
                holder.binding.paymentName.text = "${payment.name}$typeTag"
            } else {
                holder.binding.paymentName.text = payment.name
            }

            holder.binding.tvCategoryIcon.text = CategoryUtils.getCategoryIcon(payment.category, false)

            if (!payment.createdBy.isNullOrEmpty() && (payment.isShared || currentFilterMode != FilterMode.PERSONAL)) {
                val creatorName = memberMap[payment.createdBy] ?: "Bilinmeyen"
                holder.binding.tvCreatedBy.text = if (isCompactMode) creatorName else "Kaydeden: $creatorName"
                holder.binding.tvCreatedBy.visibility = View.VISIBLE

                if (!isCompactMode) {
                    holder.binding.tvCreatedAt.text = "Kaydetme Tarihi: ${dateTimeFormat.format(Date(payment.createdAt))}"
                    holder.binding.tvCreatedAt.visibility = View.VISIBLE
                } else {
                    holder.binding.tvCreatedAt.visibility = View.GONE
                }
            } else {
                holder.binding.tvCreatedBy.visibility = View.GONE
                holder.binding.tvCreatedAt.visibility = View.GONE
            }

            if (payment.completionDate != null) {
                val dateStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(payment.completionDate!!))
                val payerName = memberMap[payment.paidBy] ?: payment.paidByName ?: "Bilinmeyen"
                
                if (isCompactMode) {
                    holder.binding.tvRemainingTime.text = "Tamamlandı"
                    holder.binding.tvRemainingTime.setTextColor(Color.parseColor("#4CAF50"))
                    holder.binding.tvRemainingTime.visibility = View.VISIBLE
                    holder.binding.tvPaidBy.visibility = View.GONE
                    holder.binding.tvCompletionDate.visibility = View.GONE
                } else {
                    holder.binding.tvRemainingTime.visibility = View.GONE
                    
                    holder.binding.tvPaidBy.text = "Ödeyen: $payerName"
                    holder.binding.tvPaidBy.visibility = View.VISIBLE
                    
                    holder.binding.tvCompletionDate.text = "Ödeme Tarihi: $dateStr"
                    holder.binding.tvCompletionDate.visibility = View.VISIBLE
                }
            } else {
                holder.binding.tvPaidBy.visibility = View.GONE
                holder.binding.tvCompletionDate.visibility = View.GONE
                
                val currentTime = System.currentTimeMillis()
                val diffMillis = payment.paymentDate - currentTime

                if (diffMillis > 0) {
                    val days = TimeUnit.MILLISECONDS.toDays(diffMillis)
                    val hours = TimeUnit.MILLISECONDS.toHours(diffMillis) % 24
                    val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMillis) % 60

                    val remainingText = when {
                        diffMillis >= 2 * 86400000L -> "$days gün kaldı"
                        diffMillis >= 86400000L -> {
                            if (hours > 0) "$days gün $hours saat kaldı" else "$days gün kaldı"
                        }
                        else -> {
                            if (hours > 0) "$hours saat $minutes dk kaldı" else "$minutes dk kaldı"
                        }
                    }

                    holder.binding.tvRemainingTime.text = if (isCompactMode) remainingText else "Durum: $remainingText"

                    val timeColor = when {
                        days < 1 -> Color.parseColor("#EF5350")
                        days in 1..3 -> Color.parseColor("#FF9800")
                        else -> if (isDark) Color.WHITE else Color.BLACK
                    }
                    holder.binding.tvRemainingTime.setTextColor(timeColor)
                } else {
                    val diff = abs(diffMillis)
                    val days = (diff / (24 * 60 * 60 * 1000)).toInt()
                    holder.binding.tvRemainingTime.text = if (days == 0) "Bugün son!" else if (isCompactMode) "$days gün geçti" else "Durum: $days gün geçti"
                    holder.binding.tvRemainingTime.setTextColor(Color.parseColor("#EF5350"))
                }
            }
            // Kompakt modda tamamlanmış ödemeler için özel durumlar bind kısmında ayarlandı.
            // holder.binding.tvRemainingTime.visibility = if (isCompactMode && payment.completionDate != null) View.GONE else View.VISIBLE

            val symbol = sharedViewModel.getCurrencySymbol(payment.currencyCode)
            val originalAmount = "${currencyFormat.format(payment.amount)} $symbol"
            holder.binding.paymentAmount.text = originalAmount
            val formattedDate = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(payment.paymentDate))
            holder.binding.paymentDate.text = if (isCompactMode) formattedDate else "Gider Tarihi: $formattedDate"
            holder.binding.paymentDate.setTextColor(if (isDark) Color.LTGRAY else (if (themeType == Constants.THEME_YELLOW_LIGHT) Color.BLACK else Color.GRAY))
            
            if (isCompactMode) {
                holder.binding.tvAmountTry.visibility = View.GONE
            }

            holder.binding.viewCategoryBg.background.setTint(CategoryUtils.getCategoryColor(payment.category, false))
            holder.binding.viewCategoryBg.alpha = 1.0f
            holder.binding.tvCategoryIcon.setTextColor(Color.WHITE)

            val userBgColor = UserColorManager.getUserBackgroundColor(item.createdBy, isDark, themeType)
            holder.binding.itemCardView.setCardBackgroundColor(userBgColor)

            holder.itemView.setOnClickListener { onItemClick(item) }
        }

        if (isDark) {
            holder.binding.paymentName.setTextColor(Color.WHITE)
            holder.binding.tvAmountTry.setTextColor(Color.LTGRAY)
            holder.binding.tvCompletionDate.setTextColor(Color.LTGRAY)
            holder.binding.tvPaidBy.setTextColor(Color.parseColor("#A5D6A7")) // Açık yeşil
            if (item is Income) {
                holder.binding.paymentAmount.setTextColor(Color.parseColor("#388E3C"))
            } else {
                val typedValue = android.util.TypedValue()
                context.theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, typedValue, true)
                holder.binding.paymentAmount.setTextColor(typedValue.data)
            }
        } else {
            holder.binding.paymentName.setTextColor(Color.BLACK)
            val secondaryColor = if (themeType == Constants.THEME_YELLOW_LIGHT) Color.BLACK else Color.GRAY
            holder.binding.tvAmountTry.setTextColor(secondaryColor)
            holder.binding.tvCompletionDate.setTextColor(secondaryColor)
            holder.binding.tvPaidBy.setTextColor(Color.parseColor("#388E3C")) // Koyu yeşil
            if (item is Income) {
                holder.binding.paymentAmount.setTextColor(Color.parseColor("#388E3C")) // Darker green for light themes
            } else {
                val typedValue = android.util.TypedValue()
                context.theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, typedValue, true)
                holder.binding.paymentAmount.setTextColor(typedValue.data)
            }
        }
    }

    override fun getItemCount() = displayItems.size

    class ViewHolder(val binding: RecyclerviewItemBinding) : RecyclerView.ViewHolder(binding.root)
}
