package com.my.butceyonetimi

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.RecyclerviewItemUpcomingBinding
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private val INSTALLMENT_REGEX = Regex(" \\(\\d+/\\d+\\)$")

private fun stripInstallmentSuffix(name: String): String {
    return name.replace(INSTALLMENT_REGEX, "").trim()
}

class UpcomingPaymentListAdapter(
    private val sharedViewModel: SharedViewModel,
    private val lifecycleOwner: LifecycleOwner,
    private val isHouseholdMode: Boolean = false
) : ListAdapter<Payment, UpcomingPaymentListAdapter.UpcomingPaymentViewHolder>(PaymentsComparator()) {

    var isSelectionMode: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private var attachedRecyclerView: RecyclerView? = null
    private var isDarkMode: Boolean = false

    // Cached data for less lag
    private var exchangeRatesCache: Map<String, Double> = emptyMap()
    private var householdMembersCache: Map<String, String> = emptyMap()

    init {
        sharedViewModel.exchangeRates.observe(lifecycleOwner) { rates ->
            exchangeRatesCache = rates ?: emptyMap()
            notifyDataSetChanged()
        }
        
        sharedViewModel.dateRange.observe(lifecycleOwner) {
            notifyDataSetChanged()
        }

        if (isHouseholdMode) {
            sharedViewModel.householdMembers.observe(lifecycleOwner) { members ->
                householdMembersCache = members?.associate { 
                    val uid = it["uid"] as? String ?: ""
                    val name = it["name"] as? String ?: ""
                    uid to name
                } ?: emptyMap()
                notifyDataSetChanged()
            }
        }
    }

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!isSelectionMode) {
                attachedRecyclerView?.let { rv ->
                    val currentTime = System.currentTimeMillis()
                    for (i in 0 until rv.childCount) {
                        val view = rv.getChildAt(i)
                        val holder = rv.getChildViewHolder(view) as? UpcomingPaymentViewHolder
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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UpcomingPaymentViewHolder {
        val binding = RecyclerviewItemUpcomingBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return UpcomingPaymentViewHolder(binding)
    }

    override fun onBindViewHolder(holder: UpcomingPaymentViewHolder, position: Int) {
        val current = getItem(position)
        holder.bind(current, sharedViewModel, isHouseholdMode, exchangeRatesCache, householdMembersCache)
    }

    override fun onBindViewHolder(holder: UpcomingPaymentViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            onBindViewHolder(holder, position)
        } else {
            // UpcomingPaymentListAdapter currently doesn't have partial updates defined via payloads
            // but we add this for consistency with other adapters.
            onBindViewHolder(holder, position)
        }
    }

    class UpcomingPaymentViewHolder(private val binding: RecyclerviewItemUpcomingBinding) : RecyclerView.ViewHolder(binding.root) {
        
        companion object {
            private val trLocale = Locale("tr", "TR")
            private val currencyFormat = NumberFormat.getInstance(trLocale).apply {
                minimumFractionDigits = 2
                maximumFractionDigits = 2
            }
            private val monthFormat = SimpleDateFormat("MMMM", trLocale)
        }

        fun bind(
            payment: Payment, 
            sharedViewModel: SharedViewModel, 
            isHouseholdMode: Boolean, 
            exchangeRates: Map<String, Double>,
            memberMap: Map<String, String>
        ) {
            val context = itemView.context
            val currentUserId = sharedViewModel.getCurrentUser()?.uid
            val isAdmin = sharedViewModel.isAdmin.value ?: false

            val baseName = stripInstallmentSuffix(payment.name)
            val displayName = if (payment.isInstallment) {
                val suffix = " (${payment.currentInstallment}/${payment.totalInstallments})"
                "$baseName$suffix"
            } else {
                baseName
            }
            binding.paymentNameUpcoming.text = displayName

            // Yetki Kontrolü: Kaydı oluşturan kişi, admin veya kişisel kayıt sahibi ise işlemlere izin ver
            val hasPermission = payment.createdBy == currentUserId || isAdmin || !payment.isShared

            // Sadece Aile Grubu modunda veya ortak bir ödeme ise kaydeden bilgisini göster
            if (isHouseholdMode && (payment.isShared || !payment.householdId.isNullOrEmpty()) && payment.createdBy != null) {
                val creatorId = payment.createdBy
                val creatorName = memberMap[creatorId] ?: sharedViewModel.getCreatorName(creatorId)
                binding.tvCreatedBy.text = context.getString(R.string.label_created_by, creatorName ?: creatorId)
                binding.tvCreatedBy.visibility = View.VISIBLE
            } else {
                binding.tvCreatedBy.visibility = View.GONE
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

            updateTimerOnly(payment, System.currentTimeMillis(), (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)

            val symbol = when(payment.currencyCode) {
                "TRY" -> "\u20BA"
                "USD" -> "$"
                "EUR" -> "€"
                "GBP" -> "£"
                else -> "\u20BA"
            }
            val originalAmount = "${currencyFormat.format(payment.amount)} $symbol"
            binding.paymentAmountUpcoming.text = originalAmount

            val themeType = sharedViewModel.themeType.value ?: Constants.THEME_LIGHT
            val isDarkMode = (itemView.context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val isDarkTheme = UserColorManager.isDarkTheme(themeType, isDarkMode)

            val primaryTextColor = if (isDarkTheme) Color.WHITE else Color.BLACK
            val secondaryTextColor = if (isDarkTheme) Color.parseColor("#BDBDBD") else Color.parseColor("#757575")

            binding.paymentNameUpcoming.setTextColor(primaryTextColor)
            binding.paymentAmountUpcoming.setTextColor(primaryTextColor)
            binding.tvAmountTry.setTextColor(secondaryTextColor)
            binding.tvCreatedBy.setTextColor(if (isDarkTheme) Color.parseColor("#90CAF9") else Color.parseColor("#1976D2"))

            if (payment.currencyCode != "TRY" && exchangeRates.containsKey(payment.currencyCode)) {
                val rate = exchangeRates[payment.currencyCode] ?: 1.0
                val expectedTRY = payment.amount * rate
                binding.tvAmountTry.text = "(\u2248 ${currencyFormat.format(expectedTRY)} \u20BA)"
                binding.tvAmountTry.visibility = View.VISIBLE
            } else {
                binding.tvAmountTry.visibility = View.GONE
            }
        }

        fun updateTimerOnly(payment: Payment, currentTime: Long, isDarkMode: Boolean) {
            val context = itemView.context
            val diffMillis = payment.paymentDate - currentTime
            
            if (diffMillis > 0) {
                val days = TimeUnit.MILLISECONDS.toDays(diffMillis)
                val hours = TimeUnit.MILLISECONDS.toHours(diffMillis) % 24
                val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMillis) % 60
                val seconds = TimeUnit.MILLISECONDS.toSeconds(diffMillis) % 60

                val timeColor = when {
                    diffMillis < 86400000L -> Color.parseColor("#EF5350")
                    diffMillis < 3 * 86400000L -> Color.parseColor("#FF9800")
                    else -> if (isDarkMode) Color.WHITE else Color.BLACK
                }
                
                val remainingText = when {
                    diffMillis >= 2 * 86400000L -> {
                        context.getString(R.string.label_remaining_days_count, days.toInt())
                    }
                    diffMillis >= 86400000L -> {
                        if (hours > 0) "Kalan: $days gün $hours sa" else "Kalan: $days gün"
                    }
                    else -> {
                        when {
                            hours > 0 -> if (minutes > 0) "Kalan: $hours sa $minutes dk" else "Kalan: $hours sa"
                            minutes > 0 -> "Kalan: $minutes dk $seconds sn"
                            else -> "Kalan: $seconds sn"
                        }
                    }
                }

                if (binding.daysRemainingUpcoming.text != remainingText) {
                    binding.daysRemainingUpcoming.text = remainingText
                    binding.daysRemainingUpcoming.setTextColor(timeColor)
                }
            } else {
                val overdueDays = abs(TimeUnit.MILLISECONDS.toDays(diffMillis))
                val overdueText = context.getString(R.string.label_overdue_days_count, overdueDays.toInt())
                if (binding.daysRemainingUpcoming.text != overdueText) {
                    binding.daysRemainingUpcoming.text = overdueText
                    binding.daysRemainingUpcoming.setTextColor(Color.parseColor("#EF5350"))
                }
            }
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
