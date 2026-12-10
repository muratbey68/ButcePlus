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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.*

class EngagementWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val EXTRA_TITLE = "extra_article_title"
        const val EXTRA_CONTENT = "extra_article_content"
    }

    private data class EngagementTopic(val title: String, val message: String, val content: String)

    override suspend fun doWork(): Result = coroutineScope {
        try {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(Constants.KEY_ENGAGEMENT_NOTIFICATIONS_ENABLED, true)) {
                return@coroutineScope Result.success()
            }

            val db = PaymentDatabase.getDatabase(context)
            
            // 1. Son 30 günde gönderilen bildirim başlıklarını kontrol et (Aynı konunun 1 ay içinde tekrar gönderilmesini önle)
            val recentNotifications = db.notificationDao().getEducationalNotifications().value ?: emptyList()
            val thirtyDaysAgo = System.currentTimeMillis() - (30L * 24 * 60 * 60 * 1000)
            val recentTitles = recentNotifications.filter { it.timestamp > thirtyDaysAgo }.map { it.title }

            // 2. Geçmiş ay ile bu ayı mukayese et (Aylık Gider Karşılaştırma Analizi)
            val calendar = Calendar.getInstance()
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            val currentStart = calendar.timeInMillis
            calendar.add(Calendar.MONTH, 1)
            val currentEnd = calendar.timeInMillis

            calendar.timeInMillis = currentStart
            calendar.add(Calendar.MONTH, -1)
            val lastStart = calendar.timeInMillis
            val lastEnd = currentStart

            val currentPayments = db.paymentDao().getPaymentsBetweenDatesSync(currentStart, currentEnd)
            val lastPayments = db.paymentDao().getPaymentsBetweenDatesSync(lastStart, lastEnd)

            val currentTotal = currentPayments.filter { !it.isDeleted }.sumOf { it.amount }
            val lastTotal = lastPayments.filter { !it.isDeleted }.sumOf { it.amount }

            val df = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale("tr", "TR")))

            val selectedTopic: EngagementTopic = if (lastTotal > 0.0 && !recentTitles.any { it.contains("Aylık Gider Analizi", true) || it.contains("İlerleme", true) }) {
                val diff = currentTotal - lastTotal
                val percent = (kotlin.math.abs(diff) / lastTotal) * 100
                val percentStr = String.format(Locale("tr", "TR"), "%.1f", percent)
                val diffFormatted = df.format(kotlin.math.abs(diff))
                val currentFormatted = df.format(currentTotal)

                if (diff > 0) {
                    EngagementTopic(
                        "⚠️ Aylık Gider Analizi & Uyarı",
                        "Bu ayki toplam giderleriniz ($currentFormatted ₺) geçen aya göre %$percentStr arttı. Detaylar ve bütçe dengeleme önerileri için dokunun.",
                        "• Gider Artış Analizi:\nGeçen aya kıyasla toplam harcamalarınızda yaklaşık %$percentStr ($diffFormatted ₺) artış tespit edildi.\n\n• Nasıl Düzeltebilirsiniz?\n1. Sabit Giderler ve Abonelikler: Kullanmadığınız dijital abonelikleri ve otomatik ödemeleri gözden geçirin.\n2. Kategori Limiti: Bütçe Plus istatistik ekranından en çok harcama yaptığınız kategoriyi inceleyerek önümüzdeki dönem için harcama sınırı belirleyin."
                    )
                } else if (diff < 0) {
                    EngagementTopic(
                        "🎉 Harika İlerleme: Giderleriniz Düştü!",
                        "Tebrikler! Bu ayki toplam giderleriniz ($currentFormatted ₺) geçen aya göre %$percentStr azaldı. İstatistikler için dokunun.",
                        "• Harika Finansal Performans:\nGeçen aya kıyasla harcamalarınızı %$percentStr oranında düşürmeyi ve tasarruf sağlamayı başardınız.\n\n• Tavsiye:\nElde ettiğiniz bu tasarruf miktarını Bütçe Plus 'Birikim Kasası' bölümüne aktararak gelecekteki hedefleriniz için bir adım daha atabilirsiniz. Böyle devam edin!"
                    )
                } else {
                    EngagementTopic(
                        "📊 Aylık Bütçe Durum Raporu",
                        "Bu ayki toplam giderleriniz ($currentFormatted ₺) geçen ayla aynı seviyede dengeli bir seyir izliyor. İncelemek için dokunun.",
                        "• Bütçe Dengesi:\nHarcamalarınız kontrol altında ve geçen ayla benzer bir oranda ilerliyor. Bütçe Plus ile hedeflerinize sadık kalmaya devam edin."
                    )
                }
            } else {
                // Alternatif Uzman İpuçları Havuzu (Son 30 günde gönderilmeyenler)
                val candidateTopics = listOf(
                    EngagementTopic(
                        "💡 Akıllı Bütçe ve Tasarruf Stratejisi", 
                        "Kişisel bütçenizi optimize etmek, gereksiz harcamaları kısmak ve acil durum fonu oluşturmak için güncel finansal stratejiler.",
                        "• Bütçenizi Üçe Bölün (50/30/20 Kuralı):\n- %50 İhtiyaçlar: Kira, faturalar, market ve temel giderler.\n- %30 İstekler: Eğlence, dışarıda yemek, hobiler.\n- %20 Tasarruf: Birikim kasasına aktarılan tutarlar ve borç ödemeleri.\n\n• Bütçe Plus İpucu:\nGelir ve giderlerinizi düzenli kaydederek bütçe açıklarını önceden fark edebilir, tasarruf oranınızı her ay artırabilirsiniz."
                    ),
                    EngagementTopic(
                        "🚗 Araç Bakımı ve Periyodik Kontroller", 
                        "Araç ömrünü uzatan, beklenmedik arızaları ve büyük masrafları önleyen kritik periyodik bakım önerileri.",
                        "• Periyodik Bakımda Neler Değişmeli?\nMotor yağı, yağ filtresi, hava filtresi, polen filtresi ve yakıt filtresi periyodik olarak yenilenmelidir.\n\n• Bütçe Plus Takibi:\nAracınızın bakım tarihlerini ve masraflarını Bütçe Plus uygulamasının Araç Yönetimi bölümünden takip ederek hiçbir bakımı kaçırmayın ve ani arıza maliyetlerinin önüne geçin."
                    ),
                    EngagementTopic(
                        "⛽ Yakıt Ekonomisi ve Sürüş Teknikleri", 
                        "Şehir içi ve şehir dışı sürüşlerde yakıt tüketimini düşüren ve motor verimliliğini artıran yöntemler.",
                        "• Yakıt Tasarrufu İçin Altın Kurallar:\n1. Lastik Basınçları: Düşük lastik basıncı sürtünmeyi artırarak yakıt tüketimini %5-10 oranında artırır.\n2. Yumuşak Sürüş: Ani hızlanma ve sert frenlemeden kaçınmak yakıt ekonomisi sağlar.\n3. Rölantide Bekleme: Uzun duraklamalarda motoru kapatmak gereksiz yakıt harcanmasını önler."
                    )
                ).filter { topic -> recentTitles.none { it.contains(topic.title.take(15), true) } }

                if (candidateTopics.isNotEmpty()) {
                    candidateTopics.random()
                } else {
                    EngagementTopic(
                        "💡 Bütçe Plus Finansal Yaşam Rehberi",
                        "Bütçe dengesini korumak, araç masraflarını optimize etmek ve finansal hedeflere ulaşmak için güncel stratejiler.",
                        "• Finansal Disiplin ve Takip:\nGelir ve giderlerinizi anlık olarak kaydederek hangi kategoriye ne kadar harcadığınızı kolayca analiz edebilir, Bütçe Plus ile geleceğinizi güvence altına alabilirsiniz."
                    )
                }
            }

            showEngagementNotification(selectedTopic.title, selectedTopic.message, selectedTopic.content)
        } catch (e: Exception) {
            e.printStackTrace()
        }
        Result.success()
    }

    private fun showEngagementNotification(title: String, message: String, articleContent: String) {
        val channelId = "engagement_notifications"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val notifType = if (title.contains("Analizi", true) || title.contains("İlerleme", true) || title.contains("Raporu", true)) "MONTHLY_COMPARISON" else "ENGAGEMENT"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Bütçe Plus Asistan & İpuçları",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Yapay zeka destekli aylık bütçe analizleri ve bakım rehberleri"
            }
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_CONTENT, articleContent)
            putExtra("notification_type", notifType)
        }
        val notifId = (System.currentTimeMillis() % 100000).toInt()
        val pendingIntent = PendingIntent.getActivity(
            context, 
            notifId, 
            intent, 
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.uygulama_logosu)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(notifId, notification)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = PaymentDatabase.getDatabase(context)
                db.notificationDao().insert(
                    AppNotification(
                        title = title,
                        message = message,
                        articleContent = articleContent,
                        type = notifType,
                        timestamp = System.currentTimeMillis(),
                        isEducational = true,
                        remoteId = null
                    )
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}
