package com.my.butceyonetimi

import androidx.lifecycle.LiveData
import androidx.room.*

@Dao
interface PaymentDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(payment: Payment): Long

    @Transaction
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(payments: List<Payment>): List<Long>

    @Update
    suspend fun update(payment: Payment)

    @Transaction
    @Update
    suspend fun updateAll(payments: List<Payment>)

    @Delete
    suspend fun delete(payment: Payment)

    @Query("DELETE FROM payments WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("DELETE FROM payments WHERE id = :id")
    suspend fun deletePermanentlyById(id: Int)

    @Transaction
    @Delete
    suspend fun deleteAll(payments: List<Payment>)

    @Query("DELETE FROM payments WHERE installmentGroupId = :groupId")
    suspend fun deleteByInstallmentGroupId(groupId: String)

    @Query("SELECT * FROM payments WHERE installmentGroupId = :groupId")
    suspend fun getPaymentsByInstallmentGroupId(groupId: String): List<Payment>

    @Query("DELETE FROM payments")
    suspend fun deleteAll()

    @Query("DELETE FROM payments WHERE (householdId IS NOT NULL AND householdId != '') AND (createdBy != :userId AND createdBy IS NOT NULL AND createdBy != '')")
    suspend fun deleteOthersSharedPayments(userId: String)

    @Query("UPDATE payments SET householdId = NULL, isShared = 0 WHERE createdBy = :userId OR createdBy IS NULL OR createdBy = ''")
    suspend fun makeAllPaymentsIndividual(userId: String)

    @Query("SELECT * FROM payments WHERE createdBy = :userId OR createdBy IS NULL OR createdBy = ''")
    suspend fun getMyPayments(userId: String): List<Payment>

    @Query("SELECT * FROM payments")
    suspend fun getAllPaymentsRaw(): List<Payment>

    @Query("SELECT * FROM payments")
    fun getAllPaymentsRawSync(): List<Payment>

    @Query("SELECT * FROM payments WHERE isDeleted = 0 ORDER BY paymentDate ASC")
    fun getAllPayments(): LiveData<List<Payment>>
    
    @Query("SELECT * FROM payments WHERE isSubscription = 1 AND isDeleted = 0 ORDER BY paymentDate ASC")
    fun getAllSubscriptions(): LiveData<List<Payment>>


    // Return payments that have a recorded completionDate (i.e. marked as paid).
    // Note: some code paths mark a payment as paid by setting isDeleted = true
    // while also setting completionDate (notification flows / widgets). To avoid
    // hiding those payments from the Past view we rely on completionDate alone
    // as the authoritative 'ödendi' flag.
    @Query("SELECT * FROM payments WHERE completionDate IS NOT NULL ORDER BY paymentDate DESC")
    fun getPastPayments(): LiveData<List<Payment>>

    @Query("SELECT * FROM payments WHERE paymentDate >= :currentTime AND paymentDate <= :oneWeekLater AND isActive = 1 AND isDeleted = 0 ORDER BY paymentDate ASC, amount DESC")
    fun getUpcomingPayments(currentTime: Long, oneWeekLater: Long): LiveData<List<Payment>>

    // For monthly summaries we should classify payments by their scheduled paymentDate (gider tarihi).
    // Do NOT use completionDate (ödeme yapıldığı tarih) to decide which budget month a payment belongs to,
    // otherwise early payments are attributed to previous budget period. We still allow completed
    // payments to be returned even if marked deleted (some flows set isDeleted when marking paid)
    @Query("SELECT * FROM payments WHERE (isDeleted = 0 OR completionDate IS NOT NULL) AND ((paymentDate BETWEEN :startDate AND :endDate) OR (paymentDate < :startDate AND (isActive = 1 OR (completionDate BETWEEN :startDate AND :endDate)))) ORDER BY paymentDate ASC, amount DESC")
    fun getPaymentsIncludingOverdue(startDate: Long, endDate: Long): LiveData<List<Payment>>

    @Query("SELECT * FROM payments WHERE (isDeleted = 0 OR completionDate IS NOT NULL) AND ((paymentDate BETWEEN :startDate AND :endDate) OR (paymentDate < :startDate AND (isActive = 1 OR (completionDate BETWEEN :startDate AND :endDate)))) ORDER BY paymentDate ASC, amount DESC")
    suspend fun getPaymentsIncludingOverdueSync(startDate: Long, endDate: Long): List<Payment>

    @Query("SELECT * FROM payments WHERE paymentDate BETWEEN :startDate AND :endDate AND isDeleted = 0 ORDER BY paymentDate ASC, amount DESC")
    fun getPaymentsBetweenDates(startDate: Long, endDate: Long): LiveData<List<Payment>>

    @Query("SELECT * FROM payments WHERE paymentDate BETWEEN :startDate AND :endDate AND isDeleted = 0 ORDER BY paymentDate ASC, amount DESC")
    suspend fun getPaymentsBetweenDatesSync(startDate: Long, endDate: Long): List<Payment>

    @Query("SELECT SUM(amount) FROM payments WHERE paymentDate BETWEEN :startTime AND :endTime AND isDeleted = 0")
    fun getTotalForMonth(startTime: Long, endTime: Long): LiveData<Double?>

    @Query("SELECT * FROM payments WHERE id = :id")
    suspend fun getPaymentById(id: Int): Payment?

    @Query("SELECT * FROM payments WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getPaymentByRemoteId(remoteId: String): Payment?

    @Query("SELECT * FROM payments WHERE isActive = 1 AND isDeleted = 0 AND paymentDate <= :currentTime")
    suspend fun getOverduePayments(currentTime: Long): List<Payment>

    @Query("SELECT * FROM payments WHERE isActive = 1 AND isDeleted = 0 AND paymentDate >= :currentTime ORDER BY paymentDate ASC LIMIT 3")
    fun getNextThreePaymentsSync(currentTime: Long): List<Payment>

    @Query("SELECT * FROM payments WHERE isActive = 1 AND isDeleted = 0 AND completionDate IS NULL AND paymentDate BETWEEN :startDate AND :endDate ORDER BY paymentDate ASC")
    fun getWidgetPendingPaymentsSync(startDate: Long, endDate: Long): List<Payment>

    @Query("SELECT * FROM payments WHERE (isDeleted = 0 OR completionDate IS NOT NULL) AND paymentDate BETWEEN :startDate AND :endDate")
    fun getWidgetChartPaymentsSync(startDate: Long, endDate: Long): List<Payment>

    @Query("UPDATE payments SET category = 'Kredi-Kredi Kartı' WHERE category = 'Kredi-Kredi K.'")
    suspend fun migrateCategories()

    @Query("SELECT * FROM payments WHERE isActive = 1 AND isDeleted = 0 ORDER BY paymentDate ASC")
    fun getAllActivePaymentsSync(): List<Payment>

    @Query("SELECT * FROM payments WHERE updatedAt > :lastSyncTime OR (updatedAt IS NULL AND createdAt > :lastSyncTime)")
    fun getPaymentsUpdatedAfterSync(lastSyncTime: Long): List<Payment>
}
