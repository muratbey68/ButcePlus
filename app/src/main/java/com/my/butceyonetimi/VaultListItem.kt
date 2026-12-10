package com.my.butceyonetimi

import android.content.res.ColorStateList

data class VaultListItem(
    val id: Int,
    val name: String,
    val details: String,
    val amountText: String,
    val amountColor: Int,
    val subAmountText: String,
    val subAmountVisibility: Int,
    val subAmountColor: Int,
    val nameColor: Int,
    val categoryEmoji: String,
    val categoryBgColor: Int,
    val isSelected: Boolean,
    val isSelectionMode: Boolean,
    val vaultItem: VaultItem, // Keep reference for click listeners if needed
    val cardBackgroundColor: Int,
    val creatorName: String? = null,
    val updateTimeText: String? = null,
    val updateTimeVisibility: Int = 8,
    val tryAmountText: String = "",
    val tryAmountVisibility: Int = 8
)
