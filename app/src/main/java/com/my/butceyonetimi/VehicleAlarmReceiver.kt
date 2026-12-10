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
import java.text.SimpleDateFormat
import java.util.*

@AndroidEntryPoint
class VehicleAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getIntExtra("reminder_id", 0)
        val vehicleName = intent.getStringExtra("vehicle_name") ?: "Araç"
        val plate = intent.getStringExtra("plate") ?: ""
        val serviceName = intent.getStringExtra("service_name") ?: "Servis"
        val expiryDate = intent.getLongExtra("expiry_date", 0L)
        val isLeadTime = intent.getBooleanExtra("is_lead_time", false)

        if (reminderId != 0) {
            showNotification(context, reminderId, vehicleName, plate, serviceName, expiryDate, isLeadTime)
        }
    }

    private fun showNotification(context: Context, reminderId: Int, vehicleName: String, plate: String, serviceName: String, expiryDate: Long, isLeadTime: Boolean) {
        val channelId = "vehicle_reminders"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Araç Servis Hatırlatıcı", NotificationManager.IMPORTANCE_HIGH).apply {
                enableLights(true)
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val mainIntent = Intent(context, VehicleActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("reminder_id", reminderId)
            putExtra("open_fragment", "VehicleServiceFragment")
            putExtra("is_lead_time", isLeadTime)
        }
        val pendingIntent = PendingIntent.getActivity(context, reminderId + (if (isLeadTime) 3000000 else 6000000), mainIntent, 
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val doneIntent = Intent(context, VehicleNotificationActionReceiver::class.java).apply {
            action = VehicleNotificationActionReceiver.ACTION_DONE
            putExtra(VehicleNotificationActionReceiver.EXTRA_REMINDER_ID, reminderId)
            putExtra("is_lead_time", isLeadTime)
        }
        val donePendingIntent = PendingIntent.getBroadcast(context, reminderId + (if (isLeadTime) 4000000 else 7000000), doneIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val snoozeIntent = Intent(context, VehicleNotificationActionReceiver::class.java).apply {
            action = VehicleNotificationActionReceiver.ACTION_SNOOZE
            putExtra(VehicleNotificationActionReceiver.EXTRA_REMINDER_ID, reminderId)
            putExtra("is_lead_time", isLeadTime)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(context, reminderId + (if (isLeadTime) 5000000 else 8000000), snoozeIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val contentText = if (isLeadTime) {
            "$plate plakalı aracın $serviceName zamanı yaklaşıyor."
        } else {
            "$plate plakalı aracın $serviceName zamanı geldi."
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_car_modern)
            .setContentTitle("HATIRLATICI")
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .addAction(0, "Tamam", donePendingIntent)
            .addAction(0, "30dk Ertele", snoozePendingIntent)
            .build()

        notificationManager.notify(reminderId + (if (isLeadTime) 3000000 else 6000000), notification)
    }
}
