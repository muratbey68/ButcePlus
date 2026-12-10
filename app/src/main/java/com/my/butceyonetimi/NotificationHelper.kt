package com.my.butceyonetimi

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.core.app.NotificationCompat

@Singleton
class NotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context,
    private val notificationDao: NotificationDao
) {

    private val recentNotifications = mutableMapOf<String, Long>()

    fun showFamilyUpdateNotification(
        title: String,
        message: String,
        remoteId: String? = null,
        isIncome: Boolean = false,
        type: String? = null,
        itemName: String? = null,
        amount: Double? = null,
        currency: String? = null,
        updaterName: String? = null,
        timestamp: Long? = null,
        oldItemName: String? = null,
        oldAmount: Double? = null,
        oldCurrency: String? = null,
        oldCategory: String? = null,
        newCategory: String? = null,
        oldDate: Long? = null,
        newDate: Long? = null,
        oldReminder: Int? = null,
        newReminder: Int? = null,
        oldRecurring: Boolean? = null,
        newRecurring: Boolean? = null
    ) {
        // 1. Her durumda bildirim geçmişine (Room DB) kaydet
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                notificationDao.insert(
                    AppNotification(
                        title = title,
                        message = message,
                        type = type,
                        timestamp = timestamp ?: System.currentTimeMillis(),
                        isEducational = false,
                        remoteId = remoteId
                    )
                )
            } catch (e: Exception) {
                AppLogger.e("NotificationHelper", "Error saving notification", e)
            }
        }

        // 2. Kendi yaptığımız işlemse ekrana pop-up bildirim gösterme, çık
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val lastLocalAction = prefs.getLong("last_local_action_time", 0L)
        if (System.currentTimeMillis() - lastLocalAction < 6000) {
            return 
        }

        val dedupKey = remoteId ?: message
        val now = System.currentTimeMillis()
        if (recentNotifications.containsKey(dedupKey)) {
            val lastTime = recentNotifications[dedupKey]!!
            if (now - lastTime < 10000) {
                return // Aynı bildirim 10 saniye içinde tekrar tetiklendiyse yoksay (çift bildirim önleme)
            }
        }
        recentNotifications[dedupKey] = now

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "family_updates_v3" // Yeni ID ile sistem ayarlarını zorla yeniliyoruz
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Aile Paylaşımı (Anlık)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Aile üyeleri işlem yaptığında anlık bildirim alırsınız."
                enableLights(true)
                enableVibration(true)
                setShowBadge(true)
                setVibrationPattern(longArrayOf(0, 500, 250, 500))
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("is_family_notification", true)
            putExtra("notification_title", title)
            putExtra("notification_message", message)
            if (!remoteId.isNullOrEmpty()) {
                putExtra("highlight_remote_id", remoteId)
            }
            putExtra("is_income", isIncome)
            if (!type.isNullOrEmpty()) putExtra("notification_type", type)
            if (!itemName.isNullOrEmpty()) putExtra("notification_item_name", itemName)
            if (amount != null && amount >= 0) putExtra("notification_amount", amount)
            if (!currency.isNullOrEmpty()) putExtra("notification_currency", currency)
            if (!updaterName.isNullOrEmpty()) putExtra("notification_updater_name", updaterName)
            if (timestamp != null && timestamp > 0) putExtra("notification_timestamp", timestamp)
            if (!oldItemName.isNullOrEmpty()) putExtra("old_item_name", oldItemName)
            if (oldAmount != null && oldAmount >= 0) putExtra("old_amount", oldAmount)
            if (!oldCurrency.isNullOrEmpty()) putExtra("old_currency", oldCurrency)
            if (!oldCategory.isNullOrEmpty()) putExtra("old_category", oldCategory)
            if (!newCategory.isNullOrEmpty()) putExtra("new_category", newCategory)
            if (oldDate != null) putExtra("old_date", oldDate)
            if (newDate != null) putExtra("new_date", newDate)
            if (oldReminder != null) putExtra("old_reminder", oldReminder)
            if (newReminder != null) putExtra("new_reminder", newReminder)
            if (oldRecurring != null) putExtra("old_recurring", oldRecurring)
            if (newRecurring != null) putExtra("new_recurring", newRecurring)
        }
        
        val pi = PendingIntent.getActivity(
            context,
            (System.currentTimeMillis() % 10000).toInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_family)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_MAX) // En yüksek öncelik
            .setCategory(NotificationCompat.CATEGORY_MESSAGE) // Mesaj kategorisi (Doze modunu deler)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(pi, false) // Bazı cihazlarda uyandırmayı zorlar
            .setContentIntent(pi)
            .build()

        nm.notify((System.currentTimeMillis() % 10000).toInt(), notification)
    }

    fun scheduleNotification(payment: Payment) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        
        val calendar = Calendar.getInstance().apply {
            timeInMillis = payment.paymentDate
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val exactTime = calendar.timeInMillis

        val intent = Intent(context, PaymentAlarmReceiver::class.java).apply {
            putExtra("payment_id", payment.id)
            putExtra("payment_name", payment.name)
            putExtra("amount", payment.amount)
            putExtra("payment_date", exactTime)
            putExtra("is_reminder", false)
        }
        val pi = PendingIntent.getBroadcast(
            context, 
            payment.id, 
            intent, 
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        if (payment.isActive && !payment.isDeleted && payment.completionDate == null && exactTime > System.currentTimeMillis()) {
            val showIntent = Intent(context, MainActivity::class.java).apply {
                putExtra("extra_payment_id", payment.id)
            }
            val showPendingIntent = PendingIntent.getActivity(
                context, 
                payment.id + 2000000, 
                showIntent, 
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val info = AlarmManager.AlarmClockInfo(exactTime, showPendingIntent)
                am.setAlarmClock(info, pi)
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, exactTime, pi)
            }
        } else {
            am.cancel(pi)
            cancelReminder(payment.id)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(payment.id)
            nm.cancel(payment.id + 1000000)
        }

        if (!payment.isSubscription && payment.isActive && !payment.isDeleted && payment.completionDate == null && payment.reminderDaysBefore > 0) {
            val remCalendar = (calendar.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, -payment.reminderDaysBefore)
                set(Calendar.HOUR_OF_DAY, 9)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val remTime = remCalendar.timeInMillis
            
            if (remTime > System.currentTimeMillis()) {
                val remIntent = Intent(context, PaymentAlarmReceiver::class.java).apply {
                    putExtra("payment_id", payment.id)
                    putExtra("payment_name", payment.name)
                    putExtra("amount", payment.amount)
                    putExtra("payment_date", exactTime)
                    putExtra("is_reminder", true)
                    putExtra("days_before", payment.reminderDaysBefore)
                }
                val remPi = PendingIntent.getBroadcast(
                    context, 
                    payment.id + 1000000, 
                    remIntent, 
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, remTime, remPi)
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, remTime, remPi)
                }
            } else {
                cancelReminder(payment.id)
            }
        } else {
            cancelReminder(payment.id)
        }
    }

    fun scheduleVehicleReminder(reminder: VehicleServiceReminder, vehicleName: String, plate: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        
        // 1. Ön Hatırlatma (reminderDays > 0 ise)
        if (reminder.reminderDays > 0 && !reminder.isCompleted) {
            val calendar = Calendar.getInstance().apply {
                timeInMillis = reminder.expiryDate
                add(Calendar.DAY_OF_YEAR, -reminder.reminderDays)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val remTime = calendar.timeInMillis

            if (remTime > System.currentTimeMillis() && remTime != reminder.expiryDate) {
                val intent = Intent(context, VehicleAlarmReceiver::class.java).apply {
                    putExtra("reminder_id", reminder.id)
                    putExtra("vehicle_name", vehicleName)
                    putExtra("plate", plate)
                    putExtra("service_name", reminder.serviceName)
                    putExtra("expiry_date", reminder.expiryDate)
                    putExtra("is_lead_time", true)
                }
                
                val pi = PendingIntent.getBroadcast(
                    context,
                    reminder.id + 3000000,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, remTime, pi)
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, remTime, pi)
                }
            }
        }

        // 2. Tam gününde bildirim (expiryDate saatinde)
        if (reminder.expiryDate > System.currentTimeMillis() && !reminder.isCompleted) {
            val intentFull = Intent(context, VehicleAlarmReceiver::class.java).apply {
                putExtra("reminder_id", reminder.id)
                putExtra("vehicle_name", vehicleName)
                putExtra("plate", plate)
                putExtra("service_name", reminder.serviceName)
                putExtra("expiry_date", reminder.expiryDate)
                putExtra("is_lead_time", false)
            }
            
            val piFull = PendingIntent.getBroadcast(
                context,
                reminder.id + 6000000,
                intentFull,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.expiryDate, piFull)
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, reminder.expiryDate, piFull)
            }
        }
    }

    fun cancelVehicleReminder(reminderId: Int) {
        cancelVehicleLeadTimeReminder(reminderId)
        cancelVehicleMainReminder(reminderId)
    }

    fun cancelVehicleLeadTimeReminder(reminderId: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, VehicleAlarmReceiver::class.java)
        
        val pi = PendingIntent.getBroadcast(
            context,
            reminderId + 3000000,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.cancel(pi)
        pi.cancel()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(reminderId + 3000000)
    }

    fun cancelVehicleMainReminder(reminderId: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, VehicleAlarmReceiver::class.java)

        val piFull = PendingIntent.getBroadcast(
            context,
            reminderId + 6000000,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.cancel(piFull)
        piFull.cancel()
        
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(reminderId + 6000000)
    }

    fun snoozeVehicleReminder(reminder: VehicleServiceReminder, vehicleName: String, plate: String, isLeadTime: Boolean) {
        // Bu metod artık NotificationActionReceiver veya ViewModel tarafından 
        // veritabanı güncellemesi yapıldıktan sonra scheduleVehicleReminder çağrılarak yönetiliyor.
        // Geriye dönük uyumluluk veya doğrudan bildirim kapatma için kullanılabilir.
        val notificationId = reminder.id + (if (isLeadTime) 3000000 else 6000000)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(notificationId)
    }

    fun cancelAllVehicleAlarms(reminders: List<VehicleServiceReminder>) {
        reminders.forEach { cancelVehicleReminder(it.id) }
    }

    fun cancelNotification(payment: Payment) {
        cancelNotificationById(payment.id)
    }

    fun cancelNotificationById(paymentId: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, PaymentAlarmReceiver::class.java)
        
        val pi = PendingIntent.getBroadcast(context, paymentId, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        pi.cancel()

        cancelReminder(paymentId)
        
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(paymentId)
        nm.cancel(paymentId + 1000000)
    }

    fun cancelReminder(paymentId: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, PaymentAlarmReceiver::class.java)
        val remPi = PendingIntent.getBroadcast(context, paymentId + 1000000, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(remPi)
        remPi.cancel()
    }
}
