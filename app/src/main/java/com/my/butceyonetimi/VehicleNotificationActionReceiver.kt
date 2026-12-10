package com.my.butceyonetimi

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

@AndroidEntryPoint
class VehicleNotificationActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var repository: VehicleRepository

    @Inject
    lateinit var notificationHelper: NotificationHelper

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val reminderId = intent.getIntExtra(EXTRA_REMINDER_ID, 0)
        val isLeadTime = intent.getBooleanExtra("is_lead_time", false)
        
        if (reminderId == 0) {
            pendingResult.finish()
            return
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notificationId = reminderId + (if (isLeadTime) 3000000 else 6000000)

        when (intent.action) {
            ACTION_DONE -> {
                scope.launch {
                    try {
                        val reminder = repository.getReminderById(reminderId)
                        if (reminder != null) {
                            if (isLeadTime) {
                                // Sadece ön bildirimi iptal et, asıl bildirim kalsın
                                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                                val alarmIntent = Intent(context, VehicleAlarmReceiver::class.java)
                                val pi = PendingIntent.getBroadcast(
                                    context,
                                    reminderId + 3000000,
                                    alarmIntent,
                                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                                )
                                am.cancel(pi)
                                pi.cancel()
                            } else {
                                // Asıl bildirim, tamamlama ve yenileme mantığını çalıştır
                                completeAndRenewReminder(reminder)
                            }
                        }
                    } catch (e: Exception) {
                        AppLogger.e("VehicleNotificationActionReceiver", "Error processing ACTION_DONE", e)
                    } finally {
                        notificationManager.cancel(notificationId)
                        pendingResult.finish()
                    }
                }
            }
            ACTION_SNOOZE -> {
                scope.launch {
                    try {
                        val reminder = repository.getReminderById(reminderId)
                        if (reminder != null) {
                            val vehicle = repository.getAllVehiclesRawSync().find { it.id == reminder.vehicleId }
                            val vehicleName = vehicle?.name ?: "Araç"
                            val plate = vehicle?.plate ?: ""
                            
                            val now = System.currentTimeMillis()
                            val snoozeMillis = 30 * 60 * 1000L
                            val reminderDaysMillis = reminder.reminderDays * 24L * 60L * 60L * 1000L
                            
                            // Eğer bu bir ön bildirim (lead time) ise, bildirimin zamanı üzerinden ertele
                            val currentTrigger = if (isLeadTime) reminder.expiryDate - reminderDaysMillis else reminder.expiryDate
                            val newTrigger = Math.max(now, currentTrigger) + snoozeMillis
                            
                            // Yeni bitiş tarihini hesapla (eğer lead time ise ana expiryDate'i de kaydırıyoruz)
                            val newExpiryDate = if (isLeadTime) newTrigger + reminderDaysMillis else newTrigger
                            
                            val updatedReminder = reminder.copy(
                                expiryDate = newExpiryDate,
                                updatedAt = now
                            )
                            
                            repository.updateReminder(updatedReminder)
                            notificationHelper.scheduleVehicleReminder(updatedReminder, vehicleName, plate)
                            notificationManager.cancel(notificationId)

                            Handler(Looper.getMainLooper()).post {
                                context.showCustomToast("Hatırlatıcı 30 dakika ertelendi")
                            }
                        }
                    } catch (e: Exception) {
                        AppLogger.e("VehicleNotificationActionReceiver", "Error processing ACTION_SNOOZE", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
            else -> pendingResult.finish()
        }
    }

    private suspend fun completeAndRenewReminder(reminder: VehicleServiceReminder) {
        val vehicle = repository.getAllVehiclesRawSync().find { it.id == reminder.vehicleId } ?: return
        
        val isAutomobileOrMotorcycle = vehicle.vehicleType?.trim()?.equals("Otomobil", ignoreCase = true) == true || 
                                      vehicle.vehicleType?.trim()?.equals("Motosiklet", ignoreCase = true) == true
        
        val yearsToAdd = when (reminder.serviceName) {
            "Trafik Sigortası", "Kasko" -> 1
            "Araç Muayenesi", "Egzoz Emisyon Muayenesi" -> if (isAutomobileOrMotorcycle) 2 else 1
            else -> 1
        }

        val nextExpiryDate = Calendar.getInstance().apply {
            timeInMillis = reminder.expiryDate
            add(Calendar.YEAR, yearsToAdd)
        }.timeInMillis

        // 1. Mevcut hatırlatıcıyı tamamla
        repository.updateReminder(reminder.copy(isCompleted = true, updatedAt = System.currentTimeMillis()))
        notificationHelper.cancelVehicleReminder(reminder.id)

        // 2. Araç üzerindeki ilgili tarihi güncelle
        val updatedVehicle = when (reminder.serviceName) {
            "Trafik Sigortası" -> vehicle.copy(insuranceStartDate = reminder.expiryDate, updatedAt = System.currentTimeMillis())
            "Kasko" -> vehicle.copy(cascoStartDate = reminder.expiryDate, updatedAt = System.currentTimeMillis())
            "Araç Muayenesi" -> vehicle.copy(inspectionDate = nextExpiryDate, updatedAt = System.currentTimeMillis())
            "Egzoz Emisyon Muayenesi" -> vehicle.copy(exhaustEmissionDate = nextExpiryDate, updatedAt = System.currentTimeMillis())
            else -> vehicle.copy(updatedAt = System.currentTimeMillis())
        }
        repository.updateVehicle(updatedVehicle)

        // 3. Yeni hatırlatıcı oluştur
        val nextReminder = reminder.copy(
            id = 0,
            remoteId = java.util.UUID.randomUUID().toString(),
            expiryDate = nextExpiryDate,
            isCompleted = false,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        val newId = repository.insertReminder(nextReminder)
        notificationHelper.scheduleVehicleReminder(nextReminder.copy(id = newId.toInt()), vehicle.name, vehicle.plate)
    }

    companion object {
        const val ACTION_DONE = "com.my.butceyonetimi.VEHICLE_ACTION_DONE"
        const val ACTION_SNOOZE = "com.my.butceyonetimi.VEHICLE_ACTION_SNOOZE"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
    }
}
