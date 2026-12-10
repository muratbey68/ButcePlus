package com.my.butceyonetimi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class PaymentAlarmReceiver : BroadcastReceiver() {

    @Inject
    lateinit var repository: PaymentRepository

    @Inject
    lateinit var notificationHelper: NotificationHelper

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        
        scope.launch {
            try {
                if (intent.action == Intent.ACTION_BOOT_COMPLETED || 
                    intent.action == "android.intent.action.QUICKBOOT_POWERON" ||
                    intent.action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                    intent.action == Intent.ACTION_TIME_CHANGED ||
                    intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
                    
                    val allPayments = repository.getAllPaymentsRaw()
                    allPayments.filter { it.isActive && !it.isDeleted }.forEach {
                        notificationHelper.scheduleNotification(it)
                    }
                    return@launch
                }

                val paymentId = intent.getIntExtra("payment_id", 0)
                val isReminder = intent.getBooleanExtra("is_reminder", false)
                val daysBefore = intent.getIntExtra("days_before", 0)
                val paymentDate = intent.getLongExtra("payment_date", 0L)

                if (paymentId != 0) {
                    // Duplicate broadcast protection
                    val key = if (isReminder) paymentId + 1000000 else paymentId
                    val now = System.currentTimeMillis()
                    val last = lastNotificationTimes[key] ?: 0L
                    if (now - last < 5000L) {
                        return@launch
                    }
                    lastNotificationTimes[key] = now

                    val payment = repository.getPaymentById(paymentId)
                    // Ödeme silinmişse, pasifse veya zaten ÖDENMİŞSE (paidBy != null) bildirim gönderme.
                    if (payment != null && payment.isActive && !payment.isDeleted && payment.paidBy == null) {
                        // Bildirimi anında göster
                        showNotification(context, paymentId, payment.name, payment.amount, payment.currencyCode, isReminder, daysBefore, paymentDate)

                        // Uygulama içindeki diyaloğu tetikle
                        if (!isReminder) {
                            val updateIntent = Intent(ACTION_PAYMENT_DUE).apply {
                                putExtra("payment_id", paymentId)
                                putExtra("payment_date", paymentDate)
                                setPackage(context.packageName)
                            }
                            context.sendBroadcast(updateIntent)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun showNotification(context: Context, paymentId: Int, name: String, amount: Double, currencyCode: String, isReminder: Boolean, daysBefore: Int, paymentDate: Long) {
        val channelId = "payment_notifications"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Ödeme Hatırlatıcı", NotificationManager.IMPORTANCE_HIGH).apply {
                enableLights(true)
                enableVibration(true)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }

        // Para birimi formatlama (Türkçe standartlarına göre: 1.234,67 ₺)
        val amountFormat = java.text.NumberFormat.getInstance(java.util.Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        val symbol = when (currencyCode) {
            "TRY" -> "₺"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            else -> currencyCode
        }
        val formattedAmount = "${amountFormat.format(amount)} $symbol"

        val title = if (isReminder) "Yaklaşan Ödeme Hatırlatması" else "Ödeme Zamanı Geldi!"
        val content = if (isReminder) {
            "$name ödemesine $daysBefore gün kaldı. Tutar: $formattedAmount"
        } else {
            "$name ödemesinin zamanı geldi. Tutar: $formattedAmount"
        }

        val mainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(NotificationActionReceiver.EXTRA_PAYMENT_ID, paymentId)
            putExtra("is_reminder", isReminder)
            putExtra("notification_payment_date", paymentDate)
        }
        val pendingIntent = PendingIntent.getActivity(context, paymentId, mainIntent, 
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val notificationBuilder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_payments)
            .setContentTitle(title)
            .setContentText(content)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(pendingIntent)
            .setAutoCancel(false)
            .setOngoing(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (!isReminder) {
            val snoozeIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_SNOOZE
                putExtra(NotificationActionReceiver.EXTRA_PAYMENT_ID, paymentId)
                putExtra("notification_payment_date", paymentDate)
            }
            val snoozePendingIntent = PendingIntent.getBroadcast(context, paymentId * 10 + 2, snoozeIntent, 
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

            val paidIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_PAID
                putExtra(NotificationActionReceiver.EXTRA_PAYMENT_ID, paymentId)
                putExtra("notification_payment_date", paymentDate)
            }
            val paidPendingIntent = PendingIntent.getBroadcast(context, paymentId * 10 + 1, paidIntent, 
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

            notificationBuilder.addAction(0, "30dk Ertele", snoozePendingIntent)
            notificationBuilder.addAction(0, "Ödeme Yaptım", paidPendingIntent)
        }

        notificationManager.notify(if (isReminder) paymentId + 1000000 else paymentId, notificationBuilder.build())
    }

    companion object {
        private val lastNotificationTimes = java.util.concurrent.ConcurrentHashMap<Int, Long>()
        const val ACTION_PAYMENT_DUE = "com.my.butceyonetimi.ACTION_PAYMENT_DUE"
    }
}
