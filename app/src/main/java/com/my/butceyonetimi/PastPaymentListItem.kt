package com.my.butceyonetimi

sealed class PastPaymentListItem {
    abstract val id: String

    data class MonthHeader(
        override val id: String,
        val month: String,
        val totalAmountOriginal: Double,
        val totalAmountTry: Double,
        val paymentCount: Int,
        val isExpanded: Boolean = false,
        val formattedTotalTry: String = ""
    ) : PastPaymentListItem()

    data class PaymentItem(
        val payment: Payment,
        val mode: FilterMode,
        val month: String,
        val instanceDate: Long = 0L,
        val formattedAmount: String = "",
        val formattedAmountTry: String? = null,
        val formattedDate: String = "",
        val formattedCreatedAt: String? = null,
        val formattedCompletionDate: String? = null,
        val creatorName: String? = null,
        val payerName: String? = null,
        val backgroundColor: Int = 0,
        val isSelected: Boolean = false,
        val isSelectionMode: Boolean = false,
        val categoryEmoji: String = ""
    ) : PastPaymentListItem() {
        override val id: String = "payment_${payment.id}_${instanceDate}"
    }

    data class IncomeItem(
        val income: Income,
        val mode: FilterMode,
        val month: String,
        val instanceDate: Long = 0L,
        val formattedAmount: String = "",
        val formattedAmountTry: String? = null,
        val formattedDate: String = "",
        val formattedCreatedAt: String? = null,
        val creatorName: String? = null,
        val backgroundColor: Int = 0,
        val categoryEmoji: String = "",
        val isSelected: Boolean = false,
        val isSelectionMode: Boolean = false
    ) : PastPaymentListItem() {
        override val id: String = "income_${income.id}_${instanceDate}"
    }
}
