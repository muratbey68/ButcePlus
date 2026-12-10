package com.my.butceyonetimi

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(
    tableName = "vault_items",
    indices = [Index(value = ["remoteId"], unique = true)]
)
data class VaultItem(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String = "",
    val amount: Double = 0.0, // Toplam TL karşılığı veya nakit tutarı
    val quantity: Double = 0.0, // Altın/Gümüş gramı için
    val type: String = "CASH", // CASH, GOLD, SILVER
    val assetPrice: Double = 0.0, // Eklendiği andaki birim fiyat
    val isManualPrice: Boolean = false, // Kullanıcı fiyatı manuel mi girdi?
    val currencyCode: String = "TRY",
    val remoteId: String = UUID.randomUUID().toString(),
    val createdBy: String? = null,
    val householdId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val isAutoTransfer: Boolean = false,
    val periodId: String? = null, // Yeni eklenen alan: Ay/Yıl bazlı benzersiz ID
    val note: String? = null,
    val isShared: Boolean = false,
    val isDeleted: Boolean = false,
    val updatedBy: String? = null,
    val updatedAt: Long? = null
) {
    fun toMap(): Map<String, Any?> {
        return mapOf(
            "remoteId" to remoteId,
            "name" to name,
            "amount" to amount,
            "quantity" to quantity,
            "type" to type,
            "assetPrice" to assetPrice,
            "isManualPrice" to isManualPrice,
            "currencyCode" to currencyCode,
            "createdBy" to createdBy,
            "householdId" to householdId,
            "isShared" to isShared,
            "createdAt" to createdAt,
            "isAutoTransfer" to isAutoTransfer,
            "periodId" to periodId,
            "note" to note,
            "isDeleted" to isDeleted,
            "updatedBy" to updatedBy,
            "updatedAt" to (updatedAt ?: System.currentTimeMillis())
        )
    }
}
