package com.my.butceyonetimi

import androidx.lifecycle.LiveData

import com.google.firebase.auth.FirebaseAuth

class VaultRepository(

    private val vaultDao: VaultDao,
    private val syncManager: SyncManager
) {
    val allVaultItems: LiveData<List<VaultItem>> = vaultDao.getAllVaultItems()
    val totalBalance: LiveData<Double?> = vaultDao.getTotalBalance()

    suspend fun insert(vaultItem: VaultItem): Long {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val householdId = syncManager.getHouseholdId()
        val now = System.currentTimeMillis()

        val finalHouseholdId = when {
            vaultItem.isShared && vaultItem.householdId != null -> vaultItem.householdId
            vaultItem.isShared && householdId != null -> householdId
            else -> null
        }

        val v = vaultItem.copy(
            createdAt = vaultItem.createdAt.takeIf { it != 0L } ?: now,
            updatedAt = now,
            createdBy = vaultItem.createdBy ?: currentUserId,
            updatedBy = currentUserId,
            householdId = finalHouseholdId,
            isShared = vaultItem.isShared
        )
        val id = vaultDao.insert(v)

        // BİLDİRİM: Yeni kayıt bildirimi gönder
        if (v.isShared && !v.householdId.isNullOrEmpty()) {
            syncManager.launchNotice {
                syncManager.sendNewItemNotice(v.name, v.amount, v.currencyCode, false, v.householdId, v.remoteId)
            }
        }

        syncManager.syncVaultToCloud(v.copy(id = id.toInt()))
        return id
    }

    suspend fun update(vaultItem: VaultItem) {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val householdId = syncManager.getHouseholdId()
        val oldItem = vaultDao.getVaultItemByRemoteId(vaultItem.remoteId)

        val v = vaultItem.copy(
            updatedAt = System.currentTimeMillis(),
            updatedBy = currentUserId,
            householdId = if (vaultItem.isShared && householdId != null && vaultItem.householdId == null) householdId else if (!vaultItem.isShared) null else vaultItem.householdId,
            isShared = vaultItem.isShared
        )
        vaultDao.update(v)

        // BİLDİRİM: Sadece gerçek içerik değiştiyse gönder
        if (v.isShared && !v.householdId.isNullOrEmpty() && oldItem != null) {
            if (oldItem.name != v.name || oldItem.amount != v.amount || oldItem.quantity != v.quantity || oldItem.currencyCode != v.currencyCode || oldItem.type != v.type) {
                syncManager.launchNotice {
                    syncManager.sendUpdateNotice(v.name, v.amount, v.currencyCode, false, v.householdId, v.remoteId)
                }
            }
        }

        syncManager.syncVaultToCloud(v)
    }

    suspend fun insertAll(vaultItems: List<VaultItem>): List<Long> {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val householdId = syncManager.getHouseholdId()
        val now = System.currentTimeMillis()

        val processed = vaultItems.map { item ->
            val finalHouseholdId = if (item.isShared && householdId != null && item.householdId == null) {
                householdId
            } else if (!item.isShared) {
                null
            } else {
                item.householdId
            }

            item.copy(
                createdAt = item.createdAt.takeIf { it != 0L } ?: now,
                updatedAt = now,
                createdBy = item.createdBy ?: currentUserId,
                householdId = finalHouseholdId,
                isShared = item.isShared
            )
        }

        val ids = vaultDao.insertAll(processed)

        val finalItems = processed.mapIndexed { index, item ->
            item.copy(id = ids.getOrNull(index)?.toInt() ?: 0)
        }
        syncManager.syncVaultItemsToCloud(finalItems)
        return ids
    }

    suspend fun delete(vaultItem: VaultItem) {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val tombstone = vaultItem.copy(
            isDeleted = true,
            updatedAt = System.currentTimeMillis(),
            updatedBy = currentUserId
        )
        vaultDao.update(tombstone)

        // BİLDİRİM: Silme bildirimi gönder
        if (tombstone.isShared && !tombstone.householdId.isNullOrEmpty()) {
            syncManager.launchNotice {
                syncManager.sendDeleteNotice(tombstone.name, tombstone.amount, tombstone.currencyCode, false, tombstone.householdId, tombstone.remoteId)
            }
        }

        syncManager.syncVaultToCloud(tombstone)
    }

    suspend fun insertRaw(vaultItem: VaultItem) {
        vaultDao.insert(vaultItem)
    }

    suspend fun insertAllRaw(vaultItems: List<VaultItem>) {
        vaultDao.insertAll(vaultItems)
    }

    suspend fun updateRaw(vaultItem: VaultItem) {
        vaultDao.update(vaultItem)
    }

    suspend fun updateAllRaw(vaultItems: List<VaultItem>) {
        vaultDao.updateAll(vaultItems)
    }

    suspend fun deleteRaw(vaultItem: VaultItem) {
        vaultDao.delete(vaultItem)
    }

    suspend fun deleteAllRaw(vaultItems: List<VaultItem>) {
        vaultDao.deleteAll(vaultItems)
    }

    suspend fun deleteAll() {
        vaultDao.deleteAll()
    }

    suspend fun existsAutoTransfer(periodId: String): Boolean {
        return vaultDao.existsAutoTransfer(periodId)
    }

    suspend fun getAutoTransferByPeriod(periodId: String): VaultItem? {
        return vaultDao.getAutoTransferByPeriod(periodId)
    }

    suspend fun getVaultItemByRemoteId(remoteId: String): VaultItem? {
        return vaultDao.getVaultItemByRemoteId(remoteId)
    }

    suspend fun hasHouseholdAutoTransferBeenRecorded(periodName: String, householdId: String): Boolean {
        return syncManager.hasHouseholdAutoTransferBeenRecorded(periodName, householdId)
    }

    suspend fun recordHouseholdAutoTransfer(periodName: String, householdId: String) {
        syncManager.recordHouseholdAutoTransfer(periodName, householdId)
    }

    fun getSyncManager() = syncManager

    suspend fun syncFromCloud() {
        syncManager.downloadFromCloud()
    }

    suspend fun deletePermanently(vaultItem: VaultItem) {
        syncManager.deleteVaultFromCloud(vaultItem.remoteId)
        vaultDao.deleteById(vaultItem.id)
    }

    suspend fun deleteById(id: Int) {
        vaultDao.deleteById(id)
    }

    suspend fun getAllVaultItemsSync(): List<VaultItem> {
        return vaultDao.getAllVaultItemsSync()
    }
}
