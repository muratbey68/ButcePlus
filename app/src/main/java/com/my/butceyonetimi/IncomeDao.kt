package com.my.butceyonetimi

import androidx.lifecycle.LiveData
import androidx.room.*

@Dao
interface IncomeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(income: Income): Long

    @Transaction
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(incomes: List<Income>): List<Long>

    @Update
    suspend fun update(income: Income)

    @Transaction
    @Update
    suspend fun updateAll(incomes: List<Income>)

    @Delete
    suspend fun delete(income: Income)

    @Transaction
    @Delete
    suspend fun deleteAll(incomes: List<Income>)

    @Query("SELECT * FROM incomes WHERE isDeleted = 0 ORDER BY createdAt DESC")
    fun getAllIncomes(): LiveData<List<Income>>

    @Query("SELECT * FROM incomes WHERE isDeleted = 0 AND ((isRecurring = 0 AND createdAt BETWEEN :startDate AND :endDate) OR (isRecurring = 1 AND (endDate IS NULL OR endDate >= :startDate) AND (createdAt <= :endDate)))")
    fun getIncomesBetweenDates(startDate: Long, endDate: Long): LiveData<List<Income>>

    @Query("SELECT * FROM incomes WHERE isDeleted = 0 AND ((isRecurring = 0 AND createdAt BETWEEN :startDate AND :endDate) OR (isRecurring = 1 AND (endDate IS NULL OR endDate >= :startDate) AND (createdAt <= :endDate)))")
    suspend fun getIncomesBetweenDatesSync(startDate: Long, endDate: Long): List<Income>

    @Query("SELECT * FROM incomes")
    suspend fun getAllIncomesRaw(): List<Income>

    @Query("SELECT * FROM incomes WHERE isDeleted = 0")
    fun getAllIncomesSync(): List<Income>

    @Query("SELECT * FROM incomes WHERE id = :id")
    suspend fun getIncomeById(id: Int): Income?

    @Query("SELECT * FROM incomes WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getIncomeByRemoteId(remoteId: String): Income?

    @Query("DELETE FROM incomes WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("DELETE FROM incomes")
    suspend fun deleteAll()

    @Query("DELETE FROM incomes WHERE (householdId IS NOT NULL AND householdId != '') AND (createdBy != :userId AND createdBy IS NOT NULL AND createdBy != '')")
    suspend fun deleteOthersSharedIncomes(userId: String)

    @Query("UPDATE incomes SET category = 'Kredi-Kredi Kartı' WHERE category = 'Kredi-Kredi K.'")
    suspend fun migrateCategories()

    @Query("UPDATE incomes SET householdId = NULL, isShared = 0 WHERE createdBy = :userId OR createdBy IS NULL OR createdBy = ''")
    suspend fun makeAllIncomesIndividual(userId: String)

    @Query("SELECT * FROM incomes WHERE updatedAt > :lastSyncTime OR (updatedAt IS NULL AND createdAt > :lastSyncTime)")
    fun getIncomesUpdatedAfterSync(lastSyncTime: Long): List<Income>
}
