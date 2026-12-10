package com.my.butceyonetimi

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@AndroidEntryPoint
class FCMService : FirebaseMessagingService() {

    @Inject
    lateinit var notificationHelper: NotificationHelper

    @Inject
    lateinit var syncManager: SyncManager

    private val serviceScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)

        // Cihazı uykudan uyandırmak için WakeLock kullan
        val powerManager = getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        val wakeLock = powerManager.newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK,
            "Zamanlayici:FCMWakeLock"
        )
        wakeLock.acquire(15 * 1000L) // 15 saniye uyandır

        try {
            val data = remoteMessage.data
            val type = data["type"] // Mesaj tipi (update, payment_paid, vb.)
            val remoteId = data["remoteId"]
            val paymentId = data["paymentId"]?.toIntOrNull()

            // Bildirim geldiği anda arka planda verileri anında buluttan indirip yerel veritabanını güncelle
            serviceScope.launch {
                try {
                    syncManager.downloadFromCloud()
                    PaymentWidgetProvider.refreshWidget(applicationContext)
                } catch (e: Exception) {
                    AppLogger.e("FCMService", "Error in background downloadFromCloud", e)
                }
            }

            val actionUid = data["addedByUid"] ?: data["updatedByUid"] ?: data["deletedByUid"] ?: data["paidByUid"] ?: data["payerUid"] ?: data["updaterUid"] ?: data["actorUid"]
            val prefs = applicationContext.getSharedPreferences(Constants.PREFS_NAME, android.content.Context.MODE_PRIVATE)
            val myUid = prefs.getString("logged_in_user_uid", null) ?: com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
            if (!actionUid.isNullOrEmpty() && !myUid.isNullOrEmpty() && actionUid == myUid) {
                return // Kendi yaptığımız işlemin bildirimini kendimize gösterme (arka plan senkronizasyonu yukarıda çalıştı)
            }

            // Eğer bu bir ödeme yapıldı bildirimi ise, yerel bildirimi iptal et
            if (type == "payment_paid" && paymentId != null) {
                val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.cancel(paymentId) // Normal bildirim
                nm.cancel(paymentId + 1000000) // Hatırlatma bildirimi
            }

            val title = data["title"] ?: remoteMessage.notification?.title ?: "Bütçe Yönetimi"
            val message = data["message"] ?: remoteMessage.notification?.body ?: "Yeni bir güncelleme var"
            val isIncome = data["isIncome"]?.toBoolean() ?: false
            val itemName = data["itemName"] ?: data["name"] ?: data["paymentName"]
            val amount = data["amount"]?.toDoubleOrNull()
            val currency = data["currency"]
            val updaterName = data["addedByName"] ?: data["updatedByName"] ?: data["deletedByName"] ?: data["paidByName"] ?: data["updaterName"]
            val timestamp = data["timestamp"]?.toLongOrNull() ?: System.currentTimeMillis()
            
            val oldItemName = data["oldItemName"]
            val oldAmount = data["oldAmount"]?.toDoubleOrNull()
            val oldCurrency = data["oldCurrency"]
            val oldCategory = data["oldCategory"]
            val newCategory = data["newCategory"]
            val oldDate = data["oldDate"]?.toLongOrNull()
            val newDate = data["newDate"]?.toLongOrNull()
            val oldReminder = data["oldReminder"]?.toIntOrNull()
            val newReminder = data["newReminder"]?.toIntOrNull()
            val oldRecurring = data["oldRecurring"]?.toBoolean()
            val newRecurring = data["newRecurring"]?.toBoolean()
            
            notificationHelper.showFamilyUpdateNotification(
                title = title,
                message = message,
                remoteId = remoteId,
                isIncome = isIncome,
                type = type,
                itemName = itemName,
                amount = amount,
                currency = currency,
                updaterName = updaterName,
                timestamp = timestamp,
                oldItemName = oldItemName,
                oldAmount = oldAmount,
                oldCurrency = oldCurrency,
                oldCategory = oldCategory,
                newCategory = newCategory,
                oldDate = oldDate,
                newDate = newDate,
                oldReminder = oldReminder,
                newReminder = newReminder,
                oldRecurring = oldRecurring,
                newRecurring = newRecurring
            )
        } finally {
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // You might want to send this token to your server if you do targeted messaging
    }
}
