package com.my.butceyonetimi

data class IncomeListItem(
    val id: Int,
    val name: String,
    val amountText: String,
    val amountColor: Int,
    val amountTryText: String?,
    val amountTryVisibility: Int,
    val categoryText: String,
    val categoryEmoji: String,
    val categoryBgColor: Int,
    val dateText: String,
    val dateCreatorText: String,
    val dateCreatorVisibility: Int,
    val createdByText: String,
    val createdByVisibility: Int,
    val nameColor: Int,
    val dateColor: Int,
    val categoryTextColor: Int,
    val cardBackgroundColor: Int,
    val isSelected: Boolean,
    val isSelectionMode: Boolean,
    val income: Income // Reference for clicks
)
