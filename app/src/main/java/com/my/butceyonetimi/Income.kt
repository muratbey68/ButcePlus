package com.my.butceyonetimi

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "incomes",
    indices = [
        Index(value = ["createdAt"]),
        Index(value = ["isDeleted"]),
        Index(value = ["remoteId"], unique = true)
    ]
)
data class Income(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String = "",
    val amount: Double = 0.0,
    val currencyCode: String = "TRY",
    val category: String = "Diğer",
    val remoteId: String = UUID.randomUUID().toString(),
    val createdBy: String? = null,
    val householdId: String? = null,
    val isShared: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val dayOfMonth: Int = 0, // Ayın günü (1-31)
    val isRecurring: Boolean = false, // Maaş, kira gibi her ay tekrar eden gelir
    val endDate: Long? = null, // Gelirin bittiği tarih (özellikle yinelenen gelirler için)
    val isDeleted: Boolean = false,
    val updatedBy: String? = null, // Son güncellenme yapan UID
    val updatedAt: Long? = null, // Son güncellenme tarihi
    val excludedMonths: String = "" // Virgülle ayrılmış dışlanan ay anahtarları (örn: "2024-10,2024-11")
) {
    fun toMap(): Map<String, Any?> {
        return mapOf(
            "remoteId" to remoteId,
            "name" to name,
            "amount" to amount,
            "currencyCode" to currencyCode,
            "category" to category,
            "createdBy" to createdBy,
            "householdId" to householdId,
            "isShared" to isShared,
            "createdAt" to createdAt,
            "dayOfMonth" to dayOfMonth,
            "isRecurring" to isRecurring,
            "endDate" to endDate,
            "isDeleted" to isDeleted,
            "updatedBy" to updatedBy,
            "updatedAt" to (updatedAt ?: System.currentTimeMillis()),
            "excludedMonths" to excludedMonths
        )
    }
}
