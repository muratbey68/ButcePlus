package com.my.butceyonetimi

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "payments",
    indices = [
        Index(value = ["paymentDate"]),
        Index(value = ["isActive"]),
        Index(value = ["isDeleted"]),
        Index(value = ["createdAt"]),
        Index(value = ["remoteId"], unique = true)
    ]
)
data class Payment(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String = "",
    val amount: Double = 0.0,
    val paymentDate: Long = 0L,
    val isActive: Boolean = true,
    val isDeleted: Boolean = false,
    val currencyCode: String = "TRY",
    val category: String = "Diğer",
    val isSubscription: Boolean = false,
    val subscriptionType: String? = null,
    val remoteId: String = UUID.randomUUID().toString(),
    val reminderDaysBefore: Int = 0,
    val createdBy: String? = null,
    val householdId: String? = null,
    val isShared: Boolean = false,
    val paidBy: String? = null, // Ödemeyi yapan kişinin UID'si
    val paidByName: String? = null, // Ödemeyi yapan kişinin adı
    val completionDate: Long? = null, // Ödemenin yapıldığı gerçek tarih
    val createdAt: Long = System.currentTimeMillis(), // Kaydın oluşturulma tarihi
    val isInstallment: Boolean = false, // Taksitli işlem mi?
    val totalInstallments: Int = 0, // Toplam taksit sayısı
    val currentInstallment: Int = 0, // Şu anki taksit no
    val installmentGroupId: String? = null, // Aynı alışverişe ait taksitleri gruplamak için
    val updatedBy: String? = null, // Son güncelleyen kişinin UID'si (örn. erteleme yapan)
    val updatedAt: Long? = null // Son güncellenme tarihi
) {
    constructor() : this(0)
    
    fun toMap(): Map<String, Any?> {
        return mapOf(
            "remoteId" to remoteId,
            "name" to name,
            "amount" to amount,
            "paymentDate" to paymentDate,
            "isActive" to isActive,
            "isDeleted" to isDeleted,
            "currencyCode" to currencyCode,
            "category" to category,
            "isSubscription" to isSubscription,
            "subscriptionType" to subscriptionType,
            "reminderDaysBefore" to reminderDaysBefore,
            "createdBy" to createdBy,
            "householdId" to householdId,
            "isShared" to isShared,
            "paidBy" to paidBy,
            "paidByName" to paidByName,
            "completionDate" to completionDate,
            "createdAt" to createdAt,
            "isInstallment" to isInstallment,
            "totalInstallments" to totalInstallments,
            "currentInstallment" to currentInstallment,
            "installmentGroupId" to installmentGroupId,
            "updatedBy" to updatedBy,
            "updatedAt" to (updatedAt ?: System.currentTimeMillis()) // Eğer null ise şu anki zamanı gönder
        )
    }

    fun isSameContent(other: Payment): Boolean {
        return name == other.name &&
                amount == other.amount &&
                paymentDate == other.paymentDate &&
                isActive == other.isActive &&
                isDeleted == other.isDeleted &&
                currencyCode == other.currencyCode &&
                category == other.category &&
                isSubscription == other.isSubscription &&
                subscriptionType == other.subscriptionType &&
                reminderDaysBefore == other.reminderDaysBefore &&
                isShared == other.isShared &&
                paidBy == other.paidBy &&
                completionDate == other.completionDate &&
                isInstallment == other.isInstallment &&
                totalInstallments == other.totalInstallments &&
                currentInstallment == other.currentInstallment &&
                installmentGroupId == other.installmentGroupId
    }
}
