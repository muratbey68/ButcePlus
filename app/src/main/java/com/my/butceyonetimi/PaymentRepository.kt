package com.my.butceyonetimi

import androidx.lifecycle.LiveData
import com.google.firebase.auth.FirebaseAuth

class PaymentRepository(
    private val paymentDao: PaymentDao,
    private val syncManager: SyncManager
) {

    val allPayments: LiveData<List<Payment>> = paymentDao.getAllPayments()
    val allSubscriptions: LiveData<List<Payment>> = paymentDao.getAllSubscriptions()
    val pastPayments: LiveData<List<Payment>> = paymentDao.getPastPayments()

    fun getUpcomingPayments(currentTime: Long, oneWeekLater: Long): LiveData<List<Payment>> {
        return paymentDao.getUpcomingPayments(currentTime, oneWeekLater)
    }

    fun getTotalForMonth(startTime: Long, endTime: Long): LiveData<Double?> {
        return paymentDao.getTotalForMonth(startTime, endTime)
    }

    fun getPaymentsBetweenDates(startDate: Long, endDate: Long): LiveData<List<Payment>> {
        return paymentDao.getPaymentsBetweenDates(startDate, endDate)
    }

    fun getPaymentsIncludingOverdue(startDate: Long, endDate: Long): LiveData<List<Payment>> {
        return paymentDao.getPaymentsIncludingOverdue(startDate, endDate)
    }

    suspend fun getPaymentById(id: Int): Payment? {
        return paymentDao.getPaymentById(id)
    }

    suspend fun getPaymentByRemoteId(remoteId: String): Payment? {
        return paymentDao.getPaymentByRemoteId(remoteId)
    }

    suspend fun getAllPaymentsRaw(): List<Payment> {
        return paymentDao.getAllPaymentsRaw()
    }

    suspend fun insert(payment: Payment): Long {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val householdId = syncManager.getHouseholdId()
        val now = System.currentTimeMillis()
        
        val finalHouseholdId = when {
            payment.isShared && payment.householdId != null -> payment.householdId
            payment.isShared && householdId != null -> householdId
            else -> null
        }
        
        val p = payment.copy(
            createdAt = now,
            updatedAt = now,
            createdBy = payment.createdBy ?: currentUserId,
            updatedBy = currentUserId,
            householdId = finalHouseholdId,
            isShared = payment.isShared
        )
        
        val id = paymentDao.insert(p)
        
        // BİLDİRİM: Senkronizasyonu beklemeden asenkron gönder (Gecikmeyi önler)
        if (p.isShared && !p.householdId.isNullOrEmpty()) {
            syncManager.launchNotice {
                syncManager.sendNewItemNotice(p.name, p.amount, p.currencyCode, false, p.householdId, p.remoteId)
            }
        }

        syncManager.syncLocalToCloud(p.copy(id = id.toInt()))
        return id
    }

    suspend fun insertAll(payments: List<Payment>): List<Long> {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val householdId = syncManager.getHouseholdId()
        val now = System.currentTimeMillis()
        
        val processedPayments = payments.map { payment ->
            payment.copy(
                createdAt = payment.createdAt.takeIf { it != 0L } ?: now,
                updatedAt = now,
                createdBy = payment.createdBy ?: currentUserId,
                updatedBy = currentUserId,
                householdId = if (payment.isShared && householdId != null && payment.householdId == null) householdId else if (!payment.isShared) null else payment.householdId,
                isShared = payment.isShared
            )
        }
        
        val ids = paymentDao.insertAll(processedPayments)
        val finalPayments = processedPayments.mapIndexed { index, p ->
            p.copy(id = ids.getOrNull(index)?.toInt() ?: 0)
        }
        syncManager.syncPaymentsToCloud(finalPayments)
        return ids
    }

    suspend fun update(payment: Payment) {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val householdId = syncManager.getHouseholdId()
        
        // Önceki durumu kontrol et
        val oldPayment = paymentDao.getPaymentById(payment.id)
        
        val p = payment.copy(
            updatedAt = System.currentTimeMillis(),
            updatedBy = currentUserId,
            householdId = if (payment.isShared && householdId != null && payment.householdId == null) householdId else if (!payment.isShared) null else payment.householdId,
            isShared = payment.isShared
        )

        paymentDao.update(p)

        if (p.isShared && !p.householdId.isNullOrEmpty()) {
            syncManager.launchNotice {
                if (oldPayment?.completionDate == null && p.completionDate != null) {
                    // SADECE ÖDEME BİLDİRİMİ
                    syncManager.sendPaymentNotice(p)
                } else if (oldPayment?.isActive == false && p.isActive == true) {
                    // GEÇMİŞTEN AKTİF ETME: Bildirim gönderme
                } else if (oldPayment != null) {
                    val nameChanged = oldPayment.name != p.name
                    val amountChanged = oldPayment.amount != p.amount
                    val currencyChanged = oldPayment.currencyCode != p.currencyCode
                    val categoryChanged = oldPayment.category != p.category
                    val dateChanged = oldPayment.paymentDate != p.paymentDate
                    val reminderChanged = oldPayment.reminderDaysBefore != p.reminderDaysBefore

                    if (nameChanged || amountChanged || currencyChanged || categoryChanged || dateChanged || reminderChanged) {
                        // GERÇEK DÜZENLEME: Herhangi bir alan değiştiyse
                        syncManager.sendUpdateNotice(
                            name = p.name,
                            amount = p.amount,
                            currencyCode = p.currencyCode,
                            isIncome = false,
                            householdId = p.householdId,
                            remoteId = p.remoteId,
                            oldName = oldPayment.name,
                            oldAmount = oldPayment.amount,
                            oldCurrencyCode = oldPayment.currencyCode,
                            oldCategory = oldPayment.category,
                            newCategory = p.category,
                            oldDate = oldPayment.paymentDate,
                            newDate = p.paymentDate,
                            oldReminder = oldPayment.reminderDaysBefore,
                            newReminder = p.reminderDaysBefore
                        )
                    }
                }
            }
        }

        syncManager.syncLocalToCloud(p)
    }

    suspend fun updateAll(payments: List<Payment>) {
        paymentDao.updateAll(payments)
    }

    suspend fun delete(payment: Payment) {
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val tombstone = payment.copy(
            isDeleted = true,
            isActive = false,
            updatedAt = System.currentTimeMillis(),
            updatedBy = currentUserId
        )
        paymentDao.update(tombstone)
        
        // BİLDİRİM: Silme bildirimi gönder
        if (tombstone.isShared && !tombstone.householdId.isNullOrEmpty()) {
            syncManager.launchNotice {
                syncManager.sendDeleteNotice(tombstone.name, tombstone.amount, tombstone.currencyCode, false, tombstone.householdId, tombstone.remoteId)
            }
        }

        syncManager.syncLocalToCloud(tombstone)
    }

    suspend fun deleteByInstallmentGroupId(groupId: String) {
        val payments = paymentDao.getPaymentsByInstallmentGroupId(groupId)
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        payments.forEach { p ->
            val tombstone = p.copy(
                isDeleted = true,
                isActive = false,
                updatedAt = System.currentTimeMillis(),
                updatedBy = currentUserId
            )
            paymentDao.update(tombstone)
            syncManager.syncLocalToCloud(tombstone)
        }
    }

    suspend fun deleteGroupPermanently(groupId: String) {
        val payments = paymentDao.getPaymentsByInstallmentGroupId(groupId)
        // Metadata kaybını önlemek için önce buluttan siliyoruz
        payments.forEach { p ->
            syncManager.deleteFromCloud(p.remoteId)
            paymentDao.deletePermanentlyById(p.id)
        }
    }

    suspend fun getPaymentsByInstallmentGroupId(groupId: String): List<Payment> {
        return paymentDao.getPaymentsByInstallmentGroupId(groupId)
    }

    suspend fun deletePermanently(payment: Payment) {
        // Metadata kaybını önlemek için önce buluttan silme işlemini başlatıyoruz.
        // SyncManager.deleteFromCloud, hangi koleksiyondan (kişisel/paylaşımlı) sileceğini 
        // yerel veritabanındaki metadata (isShared) üzerinden belirler.
        syncManager.deleteFromCloud(payment.remoteId)
        // Buluttan silme (veya kuyruğa alma) sonrası yerel kaydı fiziksel olarak siliyoruz.
        paymentDao.deletePermanentlyById(payment.id)
    }


    suspend fun getOverduePayments(currentTime: Long): List<Payment> {
        return paymentDao.getOverduePayments(currentTime)
    }
    
    suspend fun syncFromCloud() {
        syncManager.downloadFromCloud()
    }

    suspend fun syncLocalToCloud() {
        syncManager.uploadAllLocalToCloud()
    }

    suspend fun clearLocalData() {
        paymentDao.deleteAll()
    }

    suspend fun deleteOthersSharedPayments(userId: String) {
        paymentDao.deleteOthersSharedPayments(userId)
    }

    suspend fun makeAllPaymentsIndividual(userId: String) {
        paymentDao.makeAllPaymentsIndividual(userId)
    }
}
