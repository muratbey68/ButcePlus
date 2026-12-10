package com.my.butceyonetimi

import androidx.lifecycle.LiveData

class IncomeRepository(
    private val incomeDao: IncomeDao,
    private val syncManager: SyncManager
) {
    val allIncomes: LiveData<List<Income>> = incomeDao.getAllIncomes()

    fun getIncomesBetweenDates(startDate: Long, endDate: Long): LiveData<List<Income>> {
        return incomeDao.getIncomesBetweenDates(startDate, endDate)
    }

    suspend fun getIncomesBetweenDatesSync(startDate: Long, endDate: Long): List<Income> {
        return incomeDao.getIncomesBetweenDatesSync(startDate, endDate)
    }

    suspend fun getIncomeByRemoteId(remoteId: String): Income? {
        return incomeDao.getIncomeByRemoteId(remoteId)
    }

    suspend fun insert(income: Income) {
        val householdId = syncManager.getHouseholdId()
        // Paylaşılmışsa householdId'yi koru, yoksa syncManager'dan almayı dene. 
        // ID null olsa bile isShared bilgisini bozmuyoruz.
        val i = income.copy(
            householdId = income.householdId ?: householdId
        )

        val id = incomeDao.insert(i)

        // BİLDİRİM: Senkronizasyonu beklemeden asenkron gönder (Gecikmeyi önler)
        if (i.isShared && !i.householdId.isNullOrEmpty()) {
            syncManager.launchNotice {
                syncManager.sendNewItemNotice(i.name, i.amount, i.currencyCode, true, i.householdId, i.remoteId)
            }
        }

        syncManager.syncIncomeToCloud(i.copy(id = id.toInt()))
    }

    suspend fun update(income: Income) {
        val householdId = syncManager.getHouseholdId()
        val oldIncome = incomeDao.getIncomeByRemoteId(income.remoteId)
        
        val i = income.copy(
            householdId = income.householdId ?: householdId
        )

        incomeDao.update(i)
        
        // BİLDİRİM: Sadece gerçek içerik değiştiyse gönder
        if (i.isShared && !i.householdId.isNullOrEmpty() && oldIncome != null) {
            val nameChanged = oldIncome.name != i.name
            val amountChanged = oldIncome.amount != i.amount
            val currencyChanged = oldIncome.currencyCode != i.currencyCode
            val categoryChanged = oldIncome.category != i.category
            val dayChanged = oldIncome.dayOfMonth != i.dayOfMonth
            val recurringChanged = oldIncome.isRecurring != i.isRecurring

            if (nameChanged || amountChanged || currencyChanged || categoryChanged || dayChanged || recurringChanged) {
                syncManager.launchNotice {
                    syncManager.sendUpdateNotice(
                        name = i.name,
                        amount = i.amount,
                        currencyCode = i.currencyCode,
                        isIncome = true,
                        householdId = i.householdId,
                        remoteId = i.remoteId,
                        oldName = oldIncome.name,
                        oldAmount = oldIncome.amount,
                        oldCurrencyCode = oldIncome.currencyCode,
                        oldCategory = oldIncome.category,
                        newCategory = i.category,
                        oldDate = oldIncome.dayOfMonth.toLong(),
                        newDate = i.dayOfMonth.toLong(),
                        oldRecurring = oldIncome.isRecurring,
                        newRecurring = i.isRecurring
                    )
                }
            }
        }
        
        syncManager.syncIncomeToCloud(i)
    }

    suspend fun updateAll(incomes: List<Income>) {
        incomeDao.updateAll(incomes)
    }

    suspend fun delete(income: Income) {
        val tombstone = income.copy(
            isDeleted = true,
            updatedAt = System.currentTimeMillis()
        )
        incomeDao.update(tombstone)
        
        // BİLDİRİM: Silme bildirimi gönder
        if (tombstone.isShared && !tombstone.householdId.isNullOrEmpty()) {
            syncManager.launchNotice {
                syncManager.sendDeleteNotice(tombstone.name, tombstone.amount, tombstone.currencyCode, true, tombstone.householdId, tombstone.remoteId)
            }
        }

        syncManager.syncIncomeToCloud(tombstone)
    }

    suspend fun deletePermanently(income: Income) {
        syncManager.deleteIncomeFromCloud(income.remoteId)
        incomeDao.deleteById(income.id)
    }

    suspend fun insertAll(incomes: List<Income>) {
        val householdId = syncManager.getHouseholdId()
        val userId = syncManager.getUserId()
        val now = System.currentTimeMillis()

        val processed = incomes.map { income ->
            val finalHouseholdId = if (income.isShared && householdId != null && income.householdId == null) {
                householdId
            } else if (!income.isShared) {
                null
            } else {
                income.householdId
            }

            income.copy(
                createdAt = income.createdAt.takeIf { it != 0L } ?: now,
                updatedAt = now,
                createdBy = income.createdBy ?: userId,
                householdId = finalHouseholdId,
                isShared = income.isShared
            )
        }

        val ids = incomeDao.insertAll(processed)
        val finalIncomes = processed.mapIndexed { index, i ->
            i.copy(id = ids.getOrNull(index)?.toInt() ?: 0)
        }
        syncManager.syncIncomesToCloud(finalIncomes)
    }

    suspend fun getAllIncomesRaw(): List<Income> {
        return incomeDao.getAllIncomesRaw()
    }

    suspend fun deleteAll() {
        incomeDao.deleteAll()
    }
}
