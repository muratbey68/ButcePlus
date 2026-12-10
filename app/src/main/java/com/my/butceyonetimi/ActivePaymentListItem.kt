package com.my.butceyonetimi

import android.graphics.Color

data class ActivePaymentListItem(
    val id: Int,
    val remoteId: String,
    val name: String,
    val paymentDateText: String,
    val createdByText: String?,
    val createdAtText: String?,
    val reminderDateText: String?,
    val categoryIcon: String,
    val originalAmountText: String,
    val tryAmountText: String?,
    val overdueFromPastText: String?,
    val remainingTimeText: String,
    val remainingTimeColor: Int,
    val backgroundColor: Int,
    val nameTextColor: Int,
    val itemAlpha: Float,
    val isSelectionMode: Boolean,
    val isSelected: Boolean,
    val showActions: Boolean,
    val canDelete: Boolean,
    val isShared: Boolean,
    val isActive: Boolean,
    // Original payment object for click listeners if needed, 
    // though preferably we should pass the ID or the whole item
    val payment: Payment 
)
