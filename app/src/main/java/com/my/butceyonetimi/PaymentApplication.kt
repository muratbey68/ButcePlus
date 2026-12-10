package com.my.butceyonetimi

import android.app.Application
import com.google.firebase.FirebaseApp
import dagger.hilt.android.HiltAndroidApp
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.ExistingPeriodicWorkPolicy
import java.util.concurrent.TimeUnit

@HiltAndroidApp
class PaymentApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            FirebaseApp.initializeApp(this)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        createNotificationChannels()
        SoundManager.init(this)
        SettingsFragment.applyTheme(this)
        scheduleEngagementNotifications()
    }

    private fun scheduleEngagementNotifications() {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()

            val engagementWork = PeriodicWorkRequestBuilder<EngagementWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setInitialDelay(3, TimeUnit.MINUTES) // İlk açılıştan 3 dakika sonra ilk bildirim
                .build()

            WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "ZamanlayiciEngagementWork",
                ExistingPeriodicWorkPolicy.KEEP,
                engagementWork
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun createNotificationChannels() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            
            // Aile Paylaşımı Kanalı (En yüksek öncelik)
            val familyChannel = android.app.NotificationChannel(
                "family_updates_v3",
                "Aile Paylaşımı",
                android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Aile üyeleri işlem yaptığında anlık Bütçe ve Araç bildirimleri alırsınız."
                enableLights(true)
                enableVibration(true)
                setShowBadge(true)
                setVibrationPattern(longArrayOf(0, 250, 250, 250))
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(familyChannel)
        }
    }
}
