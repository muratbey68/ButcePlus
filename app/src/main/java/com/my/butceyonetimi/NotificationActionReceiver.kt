package com.my.butceyonetimi

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Calendar
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var repository: PaymentRepository

    @Inject
    lateinit var syncManager: SyncManager

    @Inject
    lateinit var notificationHelper: NotificationHelper

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val paymentId = intent.getIntExtra(EXTRA_PAYMENT_ID, 0)
        val notificationDate = intent.getLongExtra("notification_payment_date", 0L)
        if (paymentId == 0) {
            pendingResult.finish()
            return
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid

        when (intent.action) {
            ACTION_PAID -> {
                scope.launch {
                    try {
                        val localPayment = repository.getPaymentById(paymentId) ?: return@launch
                        
                        // KRİTİK: Firestore'dan anlık kontrol et
                        val householdId = localPayment.householdId ?: syncManager.getHouseholdId()
                        if (!householdId.isNullOrEmpty() && !localPayment.remoteId.isNullOrEmpty()) {
                            val remoteDoc = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                                .collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                                .collection(Constants.COLLECTION_PAYMENTS).document(localPayment.remoteId!!).get().await()
                            
                            val isRemotePaid = remoteDoc.exists() && (remoteDoc.getBoolean("isActive") == false || remoteDoc.get("paidBy") != null)
                            if (isRemotePaid) {
                                val paidByName = remoteDoc.getString("paidByName") ?: "başka bir üye"
                                val completionDate = if (remoteDoc.get("completionDate") != null) remoteDoc.getLong("completionDate") else null
                                showAlreadyCompletedMessage(context, localPayment, paidByName, completionDate)
                                notificationManager.cancel(paymentId)
                                // Yerel veriyi güncelle ki tekrar hatırlatmasın
                                repository.update(localPayment.copy(
                                    isActive = false, 
                                    paidBy = remoteDoc.getString("paidBy"),
                                    completionDate = completionDate
                                ))
                                return@launch
                            }
                        }

                        if (!localPayment.isActive || localPayment.isDeleted || localPayment.completionDate != null || !localPayment.paidBy.isNullOrEmpty()) {
                            showAlreadyCompletedMessage(context, localPayment, localPayment.paidBy, localPayment.completionDate)
                            notificationManager.cancel(paymentId)
                            return@launch
                        }

                        if (localPayment.isSubscription) {
                            // Abonelik işlemleri...
                            val historyRecord = localPayment.copy(
                                id = 0,
                                remoteId = UUID.randomUUID().toString(),
                                isSubscription = false,
                                isActive = false,
                                isDeleted = true,
                                paidBy = currentUserId,
                                completionDate = System.currentTimeMillis()
                            )
                            repository.insert(historyRecord)

                            val calendar = Calendar.getInstance().apply {
                                timeInMillis = localPayment.paymentDate
                                if (localPayment.subscriptionType == "Aylık Abonelik") add(Calendar.MONTH, 1)
                                else if (localPayment.subscriptionType == "Yıllık Abonelik") add(Calendar.YEAR, 1)
                            }
                            repository.update(localPayment.copy(paymentDate = calendar.timeInMillis, updatedAt = System.currentTimeMillis()))
                            notificationHelper.scheduleNotification(localPayment.copy(paymentDate = calendar.timeInMillis))
                        } else {
                            // Normal ödemeyi güncelle
                            val householdId = localPayment.householdId ?: syncManager.getHouseholdId()
                            val userName = syncManager.resolveUserName(currentUserId ?: "", householdId ?: "")
                            
                            val updatedPayment = localPayment.copy(
                                isActive = false,
                                isDeleted = false,
                                paidBy = currentUserId,
                                paidByName = userName,
                                completionDate = System.currentTimeMillis(),
                                updatedBy = currentUserId,
                                updatedAt = System.currentTimeMillis()
                            )
                            repository.update(updatedPayment)
                            
                            // Firebase senkronizasyonunu anında tetikle
                            if (!householdId.isNullOrEmpty() && !localPayment.remoteId.isNullOrEmpty()) {
                                syncManager.sendPaymentNotice(updatedPayment)
                            }
                        }
                        PaymentWidgetProvider.refreshWidget(context)
                    } catch (e: Exception) {
                        AppLogger.e("NotificationActionReceiver", "Error in ACTION_PAID", e)
                    } finally {
                        notificationManager.cancel(paymentId)
                        pendingResult.finish()
                    }
                }
            }
            ACTION_SNOOZE -> {
                scope.launch {
                    try {
                        val localPayment = repository.getPaymentById(paymentId) ?: return@launch

                        if (!localPayment.isActive || localPayment.isDeleted || localPayment.completionDate != null || !localPayment.paidBy.isNullOrEmpty()) {
                            showAlreadyCompletedMessage(context, localPayment, localPayment.paidBy, localPayment.completionDate)
                            notificationManager.cancel(paymentId)
                            return@launch
                        }
                        val householdId = localPayment.householdId ?: syncManager.getHouseholdId()
                        if (!householdId.isNullOrEmpty() && !localPayment.remoteId.isNullOrEmpty()) {
                            val remoteDoc = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                                .collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                                .collection(Constants.COLLECTION_PAYMENTS).document(localPayment.remoteId!!).get().await()
                            
                            if (remoteDoc.exists() && (remoteDoc.getBoolean("isActive") == false || remoteDoc.get("paidBy") != null)) {
                                val paidByName = remoteDoc.getString("paidByName") ?: "başka bir üye"
                                val completionDate = if (remoteDoc.get("completionDate") != null) remoteDoc.getLong("completionDate") else null
                                showAlreadyCompletedMessage(context, localPayment, paidByName, completionDate)
                                notificationManager.cancel(paymentId)
                                repository.update(localPayment.copy(
                                    isActive = false, 
                                    paidBy = remoteDoc.getString("paidBy"),
                                    completionDate = completionDate
                                ))
                                return@launch
                            }
                        }

                        val calendar = Calendar.getInstance().apply {
                            add(Calendar.MINUTE, 30)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }

                        repository.update(localPayment.copy(paymentDate = calendar.timeInMillis, updatedAt = System.currentTimeMillis()))
                        notificationHelper.scheduleNotification(localPayment.copy(paymentDate = calendar.timeInMillis))
                        PaymentWidgetProvider.refreshWidget(context)
                        
                        Handler(Looper.getMainLooper()).post { context.showCustomToast("Ödeme 30 dakika ertelendi") }
                    } finally {
                        notificationManager.cancel(paymentId)
                        pendingResult.finish()
                    }
                }
            }
            else -> pendingResult.finish()
        }
    }

    private fun showAlreadyCompletedMessage(context: Context, payment: Payment, userName: String?, completionDate: Long?) {
        val amountFormat = java.text.NumberFormat.getCurrencyInstance(java.util.Locale("tr", "TR"))
        val formattedAmount = if (payment.currencyCode == "TRY") {
            amountFormat.format(payment.amount)
        } else {
            val amountDf = java.text.DecimalFormat("#,##0.00")
            "${amountDf.format(payment.amount)} ${payment.currencyCode}"
        }

        val dateStr = if (completionDate != null) {
            java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(completionDate))
        } else {
            "yakın zamanda"
        }

        val payer = userName ?: payment.paidByName ?: "bir aile üyesi"
        val message = "${payment.name} ($formattedAmount) ödemesi $payer tarafından $dateStr tarihinde yapıldı. Bu ödeme zaten tamamlanmış."
        
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            context.showCustomToast(message)
        }
    }

    companion object {
        const val ACTION_PAID = "com.my.butceyonetimi.ACTION_PAID"
        const val ACTION_SNOOZE = "com.my.butceyonetimi.ACTION_SNOOZE"
        const val EXTRA_PAYMENT_ID = "extra_payment_id"
    }
}
