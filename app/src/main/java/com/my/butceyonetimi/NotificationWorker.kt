package com.my.butceyonetimi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.coroutineScope

class NotificationWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val GROUP_KEY_PAYMENTS = "com.my.butceyonetimi.PAYMENT_NOTIFICATIONS"
        const val SUMMARY_ID = 0
    }

    override suspend fun doWork(): Result = coroutineScope {
        val paymentName = inputData.getString("payment_name") ?: "Ödeme"
        val amount = inputData.getDouble("amount", 0.0)
        val paymentId = inputData.getInt("payment_id", 0)

        if (paymentId != 0) {
            showNotification(paymentId, paymentName, amount)
        }
        
        Result.success()
    }

    private fun showNotification(paymentId: Int, name: String, amount: Double) {
        val channelId = "payment_notifications"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Ödeme Hatırlatıcı", NotificationManager.IMPORTANCE_HIGH)
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(NotificationActionReceiver.EXTRA_PAYMENT_ID, paymentId)
        }
        val pendingIntent = PendingIntent.getActivity(context, paymentId, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        // Paid action
        val paidIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_PAID
            putExtra(NotificationActionReceiver.EXTRA_PAYMENT_ID, paymentId)
        }
        val paidPendingIntent = PendingIntent.getBroadcast(context, paymentId * 10, paidIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        // Snooze action
        val snoozeIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_SNOOZE
            putExtra(NotificationActionReceiver.EXTRA_PAYMENT_ID, paymentId)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(context, paymentId * 100, snoozeIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val formattedAmount = java.text.DecimalFormat("#,##0.00", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR"))).format(amount)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_payments) // Güncel ikonumuz
            .setContentTitle("Ödeme Vakti!")
            .setContentText("$name ($formattedAmount ₺)")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .addAction(0, "30dk Ertele", snoozePendingIntent)
            .addAction(0, "Ödeme Yaptım", paidPendingIntent)
            .setGroup(GROUP_KEY_PAYMENTS)
            .setAutoCancel(true)
            .build()

        // Summary notification for grouping
        val summaryNotification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_payments)
            .setGroup(GROUP_KEY_PAYMENTS)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(paymentId, notification)
        notificationManager.notify(SUMMARY_ID, summaryNotification)
    }
}
