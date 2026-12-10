package com.my.butceyonetimi

import androidx.lifecycle.LiveData
import androidx.room.*

@Dao
interface VaultDao {
    @Query("SELECT * FROM vault_items WHERE isDeleted = 0 ORDER BY createdAt DESC")
    fun getAllVaultItems(): LiveData<List<VaultItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(vaultItem: VaultItem): Long

    @Transaction
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(vaultItems: List<VaultItem>): List<Long>

    @Update
    suspend fun update(vaultItem: VaultItem)

    @Transaction
    @Update
    suspend fun updateAll(vaultItems: List<VaultItem>)

    @Delete
    suspend fun delete(vaultItem: VaultItem)

    @Transaction
    @Delete
    suspend fun deleteAll(vaultItems: List<VaultItem>)

    @Query("DELETE FROM vault_items")
    suspend fun deleteAll()

    @Query("SELECT SUM(amount) FROM vault_items WHERE isDeleted = 0")
    fun getTotalBalance(): LiveData<Double?>

    @Query("SELECT * FROM vault_items WHERE isAutoTransfer = 1 AND periodId = :periodId AND isDeleted = 0 LIMIT 1")
    suspend fun getAutoTransferByPeriod(periodId: String): VaultItem?

    @Query("SELECT EXISTS(SELECT 1 FROM vault_items WHERE isAutoTransfer = 1 AND periodId = :periodId AND isDeleted = 0)")
    suspend fun existsAutoTransfer(periodId: String): Boolean

    @Query("SELECT * FROM vault_items WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getVaultItemByRemoteId(remoteId: String): VaultItem?

    @Query("SELECT * FROM vault_items")
    suspend fun getAllVaultItemsSync(): List<VaultItem>

    @Query("SELECT * FROM vault_items WHERE updatedAt > :lastSyncTime OR (updatedAt IS NULL AND createdAt > :lastSyncTime)")
    fun getVaultItemsUpdatedAfterSync(lastSyncTime: Long): List<VaultItem>

    @Query("DELETE FROM vault_items WHERE id = :id")
    suspend fun deleteById(id: Int)
}
