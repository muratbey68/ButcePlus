package com.my.butceyonetimi

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.Build
import android.os.Bundle
import android.annotation.SuppressLint
import android.provider.Settings
import android.view.View
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.animation.AnimationUtils
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.text.NumberFormat
import java.text.SimpleDateFormat
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import coil.load
import coil.transform.CircleCropTransformation
import com.my.butceyonetimi.databinding.ActivityMainBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val sharedViewModel: SharedViewModel by viewModels()
    private val paymentViewModel: PaymentViewModel by viewModels()
    private val incomeViewModel: IncomeViewModel by viewModels()
    private val vehicleViewModel: VehicleViewModel by viewModels()
    private val auth = FirebaseAuth.getInstance()

    @Inject
    lateinit var syncManager: SyncManager

    // Bildirim izni isteği (Android 13+)
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* izin verdi ya da vermedi — sessizce devam et */ }

    // Uygulama içinde aynı anda yalnızca bir davet diyalogu açık olsun
    private var invitationDialogShown = false
    private var removalDialogShown = false

    private val bottomDestinations = setOf(
        R.id.incomeFragment,
        R.id.paymentsFragment,
        R.id.monthlySummaryFragment,
        R.id.monthlyComparisonFragment,
        R.id.yearlyComparisonFragment,
        R.id.vaultFragment,
        R.id.pastPaymentsFragment,
        R.id.subscriptionsFragment
    )

    private var lastBackPressTime = 0L
    private val activeDialogs = mutableMapOf<Int, AlertDialog>()
    private val activeVehicleDialogs = mutableMapOf<Int, AlertDialog>()
    private val snoozeUntil = mutableMapOf<Int, Long>()
    private val vehicleSnoozeUntil = mutableMapOf<Int, Long>()
    private val shownInvitations = mutableSetOf<String>()
    private var periodicCheckJob: kotlinx.coroutines.Job? = null
    private var isRecreating = false
    private var bellAnimationJob: kotlinx.coroutines.Job? = null
    private var notificationDialog: AlertDialog? = null

    // ---- Kılavuz / Tutorial ----
    private var isTutorialActive = false
    private var currentTutorialStep = 0
    private var demoAnimator: android.animation.AnimatorSet? = null

    private data class TutorialStep(
        val emoji: String,
        val title: String,
        val description: String,
        val tip: String?,
        val targetDestination: Int?
    )

    private val tutorialSteps = listOf(
        TutorialStep(
            "👋", "Bütçe Plus'a Hoş Geldiniz!",
            "Bütçe Plus ile gelir ve giderlerinizi, aboneliklerinizi, birikimlerinizi ve araç masraflarınızı tek merkezden profesyonelce yönetin.\n\nUygulamayı keşfetmek için ekrana dokunabilir veya sağa/sola kaydırabilirsiniz.",
            "İpucu: Sağ üstteki 'Atla' butonu ile dilediğiniz zaman kılavuzu kapatabilirsiniz.",
            null
        ),
        TutorialStep(
            "📈", "1. Gelir Yönetimi ve Takibi",
            "Maaş, kira, freelance veya ek gelir gibi tüm kazanç kaynaklarınızı detaylıca ekleyin ve kategorize edin.\n\n• Düzenli gelirleriniz için 'Her Ay Tekrar Eden' seçeneği ile otomatik takip başlatın.\n• TRY, USD, EUR ve GBP para birimleriyle kayıt girin; TCMB kurları ile TL karşılığı anında hesaplansın.",
            "💡 Pratik İpucu: Bir kayda uzun basarak çoklu seçim modunu açabilir ve toplu silme/işlem yapabilirsiniz.",
            R.id.incomeFragment
        ),
        TutorialStep(
            "📉", "2. Gider, Fatura & Taksit Takibi",
            "Fatura, kira, kredi kartı ve taksitli alışverişlerinizi (2 ila 48 ay) tek seferde planlayın.\n\n• Uygulama her ay taksit tutarını bütçenize otomatik yansıtır.\n• Ödemenize kalan günleri anlık görün; vadesine 3 günden az kalanlar için otomatik uyarılar alın.",
            "💡 Pratik İpucu: Ödemelerinizi tek tıkla 'Ödendi' olarak işaretleyebilir veya erteleyebilirsiniz.",
            R.id.paymentsFragment
        ),
        TutorialStep(
            "🔁", "3. Dijital Abonelik Yönetimi",
            "Netflix, Spotify, internet veya yazılım aboneliklerinizi özel abonelikler ekranında tek çatı altında toplayın.\n\n• Haftalık, aylık veya yıllık yenilenen periyotlar belirleyin.\n• Toplam sabit abonelik maliyetinizi aylık bazda net bir şekilde analiz edin.",
            "Sabit giderlerinizi kontrol altında tutarak gereksiz harcamaları önleyin.",
            R.id.subscriptionsFragment
        ),
        TutorialStep(
            "🚗", "4. Araç Yönetimi & Hızlı Kopyalama",
            "Aracınızın yakıt, bakım, sigorta, kasko, muayene ve egzoz emisyon gibi tüm masraflarını ve tarihlerini kaydedin.\n\n• Yaklaşan servis ve poliçe bitiş hatırlatıcıları ile hiçbir detayı kaçırmayın.",
            "💡 Gizli Kısayol: Araç detay ekranında plaka, şase no, poliçe gibi herhangi bir bilginin üzerine dokunarak anında panoya kopyalayabilirsiniz!\n\n💡 Hızlı Geçiş: Dikey yönlü kaydırma hareketleriyle Bütçe Yönetimi ile Araç Yönetimi arasında hızlıca geçiş yapabilirsiniz.",
            R.id.vehicleHomeFragment
        ),
        TutorialStep(
            "💰", "5. Birikim Kasası ve Hedefler",
            "Ev, araba, tatil veya acil durum fonu gibi hayalleriniz için özel birikim kasaları kurun.\n\n• Hedef tutarı ve vadeyi belirleyin; sistem size ayda ne kadar biriktirmeniz gerektiğini söylesin.",
            "Finansal hedeflerinize ulaşmak artık çok daha planlı ve kolay.",
            R.id.vaultFragment
        ),
        TutorialStep(
            "📊", "6. İstatistikler & PDF Raporlar",
            "Aylık ve yıllık verilerinizi gelişmiş grafiklerle analiz edin; iki dönemi yan yana karşılaştırın.\n\n• Kategori bazlı değişim oranlarını (artış/azalış renkli göstergelerle) inceleyin.\n• Profesyonel, detaylı PDF raporları oluşturarak paylaşıma açın veya arşivleyin.",
            "💡 Pratik İpucu: İstatistik ekranlarında ve ay seçimlerinde aşağı/yukarı veya sağa/sola kaydırma hareketleriyle dönemleri hızlıca değiştirebilirsiniz.",
            R.id.monthlySummaryFragment
        ),
        TutorialStep(
            "👨‍👩‍👧‍👦", "7. Aile Grubu & Ortak Bütçe Yönetimi",
            "Sevdiklerinizi e-posta davetiyle gruba ekleyerek ortak bir bütçe havuzu oluşturun.\n\n• Yönetici yetkileriyle hangi aile üyesinin Kasa veya Araç Yönetimi kayıtlarını görebileceğini güvenle ayarlayın.",
            "Sol menüden Aile Grubu'na erişerek ortak bütçenizi birlikte yönetin!",
            R.id.familyGroupFragment
        ),
        TutorialStep(
            "⚙️", "8. Kişiselleştirme, Tema ve Widget'lar",
            "Zevkinize uygun 5 farklı renk teması ve ayarlanabilir yazı boyutu ölçeği ile uygulamayı kişiselleştirin.\n\n• Ana ekran widget'ları ile uygulamayı açmadan bütçenizi ve ödemelerinizi takip edin.",
            "Sol üstteki ☰ menü ikonundan Ayarlar ve diğer özelliklere erişebilirsiniz.",
            R.id.settingsFragment
        ),
        TutorialStep(
            "🚀", "9. Hazırsınız!",
            "Artık Bütçe Plus'ı tüm gelişmiş özellikleriyle kullanmaya başlayabilirsiniz.\n\nFinanslarınızı ve yaşamınızı tamamen kontrol altına alın!",
            "Uygulamayı keyifle kullanmanız dileğiyle!",
            R.id.incomeFragment
        )
    )

    private val paymentDueReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return

            val paymentId = intent?.getIntExtra("payment_id", -1) ?: -1
            if (paymentId != -1) {
                lifecycleScope.launch {
                    val payment = paymentViewModel.getPaymentById(paymentId)
                    if (payment != null && payment.isActive && !payment.isDeleted) {
                        if ((snoozeUntil[payment.id] ?: 0L) < System.currentTimeMillis()) {
                            showPaymentDueDialog(payment)
                        }
                    }
                }
            }

            val reminderId = intent?.getIntExtra("reminder_id", -1) ?: -1
            if (reminderId != -1) {
                lifecycleScope.launch {
                    val reminder = vehicleViewModel.getReminderByIdSuspend(reminderId)
                    if (reminder != null && !reminder.isCompleted) {
                        if ((vehicleSnoozeUntil[reminder.id] ?: 0L) < System.currentTimeMillis()) {
                            showVehicleReminderDialog(reminder)
                        }
                    }
                }
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val prefs = newBase.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val fontScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)

        val configuration = android.content.res.Configuration(newBase.resources.configuration)
        configuration.fontScale = fontScale
        val newContext = newBase.createConfigurationContext(configuration)
        super.attachBaseContext(newContext)
    }

    private fun showPaymentDueDialog(payment: Payment, fromWidget: Boolean = false) {
        lifecycleScope.launch {
            val currentUserId = auth.currentUser?.uid
            val householdId = payment.householdId ?: syncManager.getHouseholdId()
            
            // 1. KRİTİK: Firestore'dan anlık durum kontrolü (Ahmet'in telefonu senkronize olmamış olabilir)
            if (!householdId.isNullOrEmpty() && !payment.remoteId.isNullOrEmpty()) {
                try {
                    val remoteDoc = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                        .collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                        .collection(Constants.COLLECTION_PAYMENTS).document(payment.remoteId!!).get().await()
                    
                    if (remoteDoc.exists()) {
                        val isRemotePaid = (remoteDoc.getBoolean("isActive") == false) || remoteDoc.get("paidBy") != null
                        if (isRemotePaid) {
                            val paidByName = remoteDoc.getString("paidByName") ?: "bir aile üyesi"
                            val completionDate = if (remoteDoc.get("completionDate") != null) remoteDoc.getLong("completionDate") else null
                            val dateStr = if (completionDate != null) {
                                java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(completionDate))
                            } else {
                                "yakın zamanda"
                            }

                            // Para birimini formatla
                            val amountFormat = java.text.NumberFormat.getCurrencyInstance(java.util.Locale("tr", "TR"))
                            val formattedAmount = if (payment.currencyCode == "TRY") {
                                amountFormat.format(payment.amount)
                            } else {
                                val amountDf = java.text.DecimalFormat("#,##0.00")
                                "${amountDf.format(payment.amount)} ${payment.currencyCode}"
                            }

                            // Bildirimi temizle
                            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                            nm.cancel(payment.id)
                            nm.cancel(payment.id + 1000000)

                            // Yerel veriyi güncelle (arka planda)
                            paymentViewModel.update(payment.copy(
                                isActive = false, 
                                paidBy = remoteDoc.getString("paidBy"),
                                completionDate = completionDate
                            ))

                            showCustomToast("${payment.name} ($formattedAmount) ödemesi $paidByName tarafından $dateStr tarihinde yapıldı. Bu ödeme zaten tamamlanmış.")
                            return@launch // Diyaloğu ASLA gösterme
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.e("MainActivity", "Remote check failed, falling back to local data", e)
                }
            }

            // 2. Yerel veritabanı kontrolü (Fallback)
            val latestPayment = paymentViewModel.getPaymentById(payment.id)
            if (latestPayment == null || !latestPayment.isActive || latestPayment.isDeleted || latestPayment.paidBy != null) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.cancel(payment.id)
                nm.cancel(payment.id + 1000000)
                return@launch
            }

            activeDialogs[latestPayment.id]?.let { existingDialog ->
                if (existingDialog.isShowing) return@launch
            }

            val dialogView = layoutInflater.inflate(R.layout.dialog_payment_detail_view, null)
            // Her durumda dışarı veya geri tuşuyla kapatılmasını engelle ve kendi uyarımızı göster
            val dialog = AlertDialog.Builder(this@MainActivity).setView(dialogView).setCancelable(!fromWidget).create()
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            // Eğer widget'tan gelindiyse kullanıcı geri veya dışarı tıklayarak kapatabilsin
            dialog.setCanceledOnTouchOutside(fromWidget)

            // Eğer dialog ödeme hatırlatma (bildirim) ekranı ise, geri tuşu ve dışarı tıklama ile kapatılmasını engelle
            // ve kullanıcıyı uyar. Widget üzerinden açılan durumlar için bu uyarıları göstermeyelim.
            if (!fromWidget) {
                // Geri tuşuna basıldığında uyarı göster ve eventi tüket
                dialog.setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                        this@MainActivity.showCustomToast("Ödeme hatırlatma ekranından çıkmak için lütfen '30dk Ertele' veya 'Ödedim' seçeneklerini kullanın.")
                        return@setOnKeyListener true
                    }
                    return@setOnKeyListener false
                }

                // Pencere gösterildiğinde dışarı tıklamaları izleyip kullanıcıyı uyar
                dialog.setOnShowListener {
                    dialog.window?.decorView?.setOnTouchListener { _, ev ->
                        if (ev.action == MotionEvent.ACTION_DOWN) {
                            val rawX = ev.rawX.toInt()
                            val rawY = ev.rawY.toInt()
                            val rect = Rect()
                            dialogView.getGlobalVisibleRect(rect)
                            if (!rect.contains(rawX, rawY)) {
                                this@MainActivity.showCustomToast("Ödeme hatırlatma ekranından çıkmak için lütfen '30dk Ertele' veya 'Ödedim' seçeneklerini kullanın.")
                                return@setOnTouchListener true
                            }
                        }
                        return@setOnTouchListener false
                    }
                }
            }

            dialogView.findViewById<TextView>(R.id.tv_detail_name).text = latestPayment.name
            val displayCategory = CategoryUtils.normalizeCategory(latestPayment.category)
            dialogView.findViewById<TextView>(R.id.tv_detail_category).text = displayCategory

            val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
            val cvCategoryIcon = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cv_category_icon)

            tvCategoryIcon.text = CategoryUtils.getCategoryIcon(latestPayment.category, false)
            cvCategoryIcon.setCardBackgroundColor(android.content.res.ColorStateList.valueOf(CategoryUtils.getCategoryColor(latestPayment.category, false)))

            val amountFormat = java.text.NumberFormat.getCurrencyInstance(java.util.Locale("tr", "TR"))
            val amountStr = if (latestPayment.currencyCode == "TRY") {
                amountFormat.format(latestPayment.amount)
            } else {
                val amountDf = java.text.DecimalFormat("#,##0.00")
                "${amountDf.format(latestPayment.amount)} ${latestPayment.currencyCode}"
            }
            dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix).text = "Ödeme Tutarı: "
            val tvDetailAmount = dialogView.findViewById<TextView>(R.id.tv_detail_amount)
            tvDetailAmount.text = amountStr
            val layoutDetailAmount = dialogView.findViewById<View>(R.id.layout_detail_amount) ?: tvDetailAmount
            layoutDetailAmount.setOnClickListener {
                val amountText = tvDetailAmount.text?.toString() ?: ""
                val cleanAmountText = amountText.replace(Regex("[^0-9,.\\-]"), "").trim()
                if (cleanAmountText.isNotEmpty()) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = android.content.ClipData.newPlainText("Tutar", cleanAmountText)
                    clipboard.setPrimaryClip(clip)
                    showCustomToast("Tutar panoya kopyalandı: $cleanAmountText")
                }
            }

            val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
            if (latestPayment.currencyCode != "TRY" && tvAmountTry != null) {
                val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
                val rate = rates[latestPayment.currencyCode] ?: 1.0
                val tryValue = latestPayment.amount * rate
                val amountDf = java.text.DecimalFormat("#,##0.00")
                tvAmountTry.visibility = android.view.View.VISIBLE
                tvAmountTry.text = "(= ₺ ${amountDf.format(tryValue)})"
            }

            val dateFormat = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
            dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Ödeme Tarihi: " + dateFormat.format(java.util.Date(latestPayment.paymentDate))

            val tvReminder = dialogView.findViewById<TextView>(R.id.tv_detail_reminder)
            if (latestPayment.reminderDaysBefore > 0) {
                tvReminder?.text = "Hatırlatma: ${latestPayment.reminderDaysBefore} gün önce"
                tvReminder?.visibility = android.view.View.VISIBLE
            } else {
                tvReminder?.visibility = android.view.View.GONE
            }

            val tvCreator = dialogView.findViewById<TextView>(R.id.tv_detail_creator)
            val tvCreatedAt = dialogView.findViewById<TextView>(R.id.tv_detail_created_at)

            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val creatorName = if (!latestPayment.createdBy.isNullOrEmpty()) {
                memberMap[latestPayment.createdBy] ?: "Bilinmiyor"
            } else {
                "Siz"
            }

            if (!latestPayment.createdBy.isNullOrEmpty()) {
                tvCreator.text = "Kaydeden: $creatorName"
                tvCreatedAt.text = "Kaydetme Tarihi: ${dateFormat.format(java.util.Date(latestPayment.createdAt))}"

                dialogView.findViewById<android.view.View>(R.id.layout_detail_creator)?.visibility = android.view.View.VISIBLE
                dialogView.findViewById<android.view.View>(R.id.layout_detail_created_at)?.visibility = android.view.View.VISIBLE
                dialogView.findViewById<android.view.View>(R.id.divider_creator)?.visibility = android.view.View.VISIBLE
                dialogView.findViewById<android.view.View>(R.id.divider_created_at)?.visibility = android.view.View.VISIBLE
            } else {
                dialogView.findViewById<android.view.View>(R.id.layout_detail_creator)?.visibility = android.view.View.GONE
                dialogView.findViewById<android.view.View>(R.id.layout_detail_created_at)?.visibility = android.view.View.GONE
                dialogView.findViewById<android.view.View>(R.id.divider_creator)?.visibility = android.view.View.GONE
                dialogView.findViewById<android.view.View>(R.id.divider_created_at)?.visibility = android.view.View.GONE
            }

            dialogView.findViewById<android.view.View>(R.id.layout_admin_actions)?.visibility = android.view.View.GONE

            val btnClose = dialogView.findViewById<MaterialButton>(R.id.btn_detail_close)
            val btnMarkPaid = dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid)
            val btnActivate = dialogView.findViewById<MaterialButton>(R.id.btn_detail_activate)
            val actionContainer = dialogView.findViewById<android.view.View>(R.id.layout_action_container)
            val actionDivider = dialogView.findViewById<android.view.View>(R.id.view_activate_close_divider)

            // Varsayılan olarak ödeme hatırlatma modunda butonları gösterelim
            actionContainer.visibility = android.view.View.VISIBLE
            actionDivider.visibility = android.view.View.VISIBLE
            btnMarkPaid.visibility = android.view.View.VISIBLE
            btnActivate.visibility = android.view.View.GONE

            if (fromWidget) {
                // Widget'tan açıldığında Kapat + Ödedim butonları
                btnClose.text = "Kapat"
                btnClose.setIconResource(0)
                btnClose.setOnClickListener {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    nm.cancel(latestPayment.id)
                    dialog.dismiss()
                }

                btnMarkPaid.text = "Ödedim"
                btnMarkPaid.setOnClickListener {
                    lifecycleScope.launch {
                        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
                        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

                        val p = paymentViewModel.getPaymentById(latestPayment.id)
                        if (p != null && (!p.isActive || p.isDeleted)) {
                            val payer = if (p.paidBy == currentUserId) "Siz" else memberMap[p.paidBy] ?: "Bir üye"
                            val timeStr = p.completionDate?.let { date -> java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(date)) } ?: ""

                            // UI'da ödeyen bilgisini göster
                            dialogView.findViewById<android.view.View>(R.id.layout_detail_payer)?.visibility = android.view.View.VISIBLE
                            dialogView.findViewById<TextView>(R.id.tv_detail_paid_by).text = "Ödeyen: $payer"
                            dialogView.findViewById<TextView>(R.id.tv_detail_completion_date).text = "Ödeme Zamanı: $timeStr"

                            // Butonları gizle veya metni değiştir
                            btnMarkPaid.visibility = android.view.View.GONE
                            actionContainer.visibility = android.view.View.GONE
                            actionDivider.visibility = android.view.View.GONE
                            btnClose.text = "Kapat"
                            btnClose.setIconResource(0)

                            this@MainActivity.showCustomToast("Bu ödeme $payer tarafından $timeStr tarihinde ödendi olarak işaretlenmiş!")
                        } else if (p != null) {
                            // Ödendi olarak işaretleme: kaydı silinmiş yapmıyoruz (isDeleted=false).
                            val householdId = p.householdId ?: syncManager.getHouseholdId()
                            val userName = syncManager.resolveUserName(currentUserId ?: "", householdId ?: "")
                            paymentViewModel.update(p.copy(
                                isActive = false,
                                isDeleted = false,
                                paidBy = currentUserId,
                                paidByName = userName,
                                completionDate = System.currentTimeMillis(),
                                updatedBy = currentUserId,
                                updatedAt = System.currentTimeMillis()
                            ))
                            this@MainActivity.showCustomToast("Ödeme tamamlandı olarak işaretlendi")
                        }
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                        nm.cancel(latestPayment.id)
                        dialog.dismiss()
                    }
                }
            } else {
                // Bildirimden veya uygulama içinden açıldığında 30dk Ertele + Ödedim butonları
                btnClose.text = "30dk Ertele"
                btnClose.setIconResource(R.drawable.ic_history_modern)
                btnClose.setOnClickListener {
                    lifecycleScope.launch {
                        val p = paymentViewModel.getPaymentById(latestPayment.id)
                        if (p != null && p.isActive && !p.isDeleted) {
                            // Her zaman şu andan 30 dakika sonrasına ayarla
                            val calendar = java.util.Calendar.getInstance()
                            calendar.add(java.util.Calendar.MINUTE, 30)
                            calendar.set(java.util.Calendar.SECOND, 0)
                            calendar.set(java.util.Calendar.MILLISECOND, 0)

                            val updatedPayment = p.copy(paymentDate = calendar.timeInMillis)
                            paymentViewModel.update(updatedPayment)

                            snoozeUntil[latestPayment.id] = calendar.timeInMillis
                        }
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                        nm.cancel(latestPayment.id)
                        dialog.dismiss()
                        this@MainActivity.showCustomToast("Ödeme 30 dakika ertelendi")
                    }
                }

                btnMarkPaid.text = "Ödedim"
                btnMarkPaid.setOnClickListener {
                    lifecycleScope.launch {
                        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
                        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

                        val p = paymentViewModel.getPaymentById(latestPayment.id)
                        if (p != null && (!p.isActive || p.isDeleted)) {
                            val payer = if (p.paidBy == currentUserId) "Siz" else memberMap[p.paidBy] ?: "Bir üye"
                            val timeStr = p.completionDate?.let { date -> java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(date)) } ?: ""

                            // UI'da ödeyen bilgisini göster
                            dialogView.findViewById<android.view.View>(R.id.layout_detail_payer)?.visibility = android.view.View.VISIBLE
                            dialogView.findViewById<TextView>(R.id.tv_detail_paid_by).text = "Ödeyen: $payer"
                            dialogView.findViewById<TextView>(R.id.tv_detail_completion_date).text = "Ödeme Zamanı: $timeStr"

                            // Butonları gizle veya metni değiştir
                            btnMarkPaid.visibility = android.view.View.GONE
                            actionContainer.visibility = android.view.View.GONE
                            actionDivider.visibility = android.view.View.GONE
                            btnClose.text = "Kapat"
                            btnClose.setIconResource(0)

                            this@MainActivity.showCustomToast("Bu ödeme $payer tarafından $timeStr tarihinde ödendi olarak işaretlenmiş!")
                        } else if (p != null) {
                            // Ödendi olarak işaretleme: kaydı silinmiş yapmıyoruz (isDeleted=false).
                            val householdId = p.householdId ?: syncManager.getHouseholdId()
                            val userName = syncManager.resolveUserName(currentUserId ?: "", householdId ?: "")
                            paymentViewModel.update(p.copy(
                                isActive = false,
                                isDeleted = false,
                                paidBy = currentUserId,
                                paidByName = userName,
                                completionDate = System.currentTimeMillis(),
                                updatedBy = currentUserId,
                                updatedAt = System.currentTimeMillis()
                            ))
                            this@MainActivity.showCustomToast("Ödeme tamamlandı olarak işaretlendi")
                        }
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                        nm.cancel(latestPayment.id)
                        dialog.dismiss()
                    }
                }
            }

            dialog.setOnDismissListener {
                activeDialogs.remove(latestPayment.id)
                if (fromWidget) {
                    try {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                        nm.cancel(latestPayment.id)
                    } catch (_: Exception) {
                    }
                }
            }

            activeDialogs[latestPayment.id] = dialog

            if (!this@MainActivity.isFinishing && !this@MainActivity.isDestroyed) {
                dialog.show()
            }
        }
    }

    private fun showVehicleReminderDialog(reminder: VehicleServiceReminder) {
        lifecycleScope.launch {
            val latestReminder = vehicleViewModel.getReminderByIdSuspend(reminder.id)
            if (latestReminder == null || latestReminder.isCompleted) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.cancel(reminder.id + 3000000)
                nm.cancel(reminder.id + 6000000)
                return@launch
            }

            activeVehicleDialogs[latestReminder.id]?.let { existingDialog ->
                if (existingDialog.isShowing) return@launch
            }

            val vehicleList = vehicleViewModel.getAllVehiclesRawSync()
            val vehicle = vehicleList.find { it.id == latestReminder.vehicleId }
            val vehicleName = vehicle?.name ?: "Araç"
            val vehiclePlate = vehicle?.plate ?: ""

            val dialogView = layoutInflater.inflate(R.layout.dialog_payment_detail_view, null)
            val dialog = AlertDialog.Builder(this@MainActivity).setView(dialogView).setCancelable(false).create()
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

            dialog.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    this@MainActivity.showCustomToast("Hatırlatma ekranından çıkmak için lütfen '30dk Ertele' veya 'Tamamlandı' seçeneklerini kullanın.")
                    return@setOnKeyListener true
                }
                return@setOnKeyListener false
            }

            dialog.setOnShowListener {
                dialog.window?.decorView?.setOnTouchListener { _, ev ->
                    if (ev.action == MotionEvent.ACTION_DOWN) {
                        val rawX = ev.rawX.toInt()
                        val rawY = ev.rawY.toInt()
                        val rect = Rect()
                        dialogView.getGlobalVisibleRect(rect)
                        if (!rect.contains(rawX, rawY)) {
                            this@MainActivity.showCustomToast("Hatırlatma ekranından çıkmak için lütfen '30dk Ertele' veya 'Tamamlandı' seçeneklerini kullanın.")
                            return@setOnTouchListener true
                        }
                    }
                    return@setOnTouchListener false
                }
            }

            dialogView.findViewById<TextView>(R.id.tv_detail_name).text = latestReminder.serviceName
            dialogView.findViewById<TextView>(R.id.tv_detail_category).text = "$vehicleName ($vehiclePlate)"

            val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
            val cvCategoryIcon = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cv_category_icon)

            tvCategoryIcon.text = "🚗"
            cvCategoryIcon.setCardBackgroundColor(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50")))

            dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix).text = "Açıklama: "
            dialogView.findViewById<TextView>(R.id.tv_detail_amount).text = latestReminder.note ?: "Hatırlatma yaklaşıyor"

            val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
            tvAmountTry?.visibility = android.view.View.GONE

            val dateFormat = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault())
            dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Son Geçerlilik Tarihi: " + dateFormat.format(java.util.Date(latestReminder.expiryDate))

            val tvReminder = dialogView.findViewById<TextView>(R.id.tv_detail_reminder)
            tvReminder?.visibility = android.view.View.GONE

            dialogView.findViewById<android.view.View>(R.id.layout_detail_creator)?.visibility = android.view.View.GONE
            dialogView.findViewById<android.view.View>(R.id.layout_detail_created_at)?.visibility = android.view.View.GONE
            dialogView.findViewById<android.view.View>(R.id.divider_creator)?.visibility = android.view.View.GONE
            dialogView.findViewById<android.view.View>(R.id.divider_created_at)?.visibility = android.view.View.GONE
            dialogView.findViewById<android.view.View>(R.id.layout_admin_actions)?.visibility = android.view.View.GONE

            val btnClose = dialogView.findViewById<MaterialButton>(R.id.btn_detail_close)
            val btnMarkPaid = dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid)
            val btnActivate = dialogView.findViewById<MaterialButton>(R.id.btn_detail_activate)
            val actionContainer = dialogView.findViewById<android.view.View>(R.id.layout_action_container)
            val actionDivider = dialogView.findViewById<android.view.View>(R.id.view_activate_close_divider)

            actionContainer.visibility = android.view.View.VISIBLE
            actionDivider.visibility = android.view.View.VISIBLE
            btnMarkPaid.visibility = android.view.View.VISIBLE
            btnActivate.visibility = android.view.View.GONE

            btnClose.text = "30dk Ertele"
            btnClose.setIconResource(R.drawable.ic_history_modern)
            btnClose.setOnClickListener {
                val calendar = java.util.Calendar.getInstance()
                calendar.add(java.util.Calendar.MINUTE, 30)
                vehicleSnoozeUntil[latestReminder.id] = calendar.timeInMillis

                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.cancel(latestReminder.id + 3000000)
                nm.cancel(latestReminder.id + 6000000)
                dialog.dismiss()
                this@MainActivity.showCustomToast("Hatırlatma 30 dakika ertelendi")
            }

            btnMarkPaid.text = "Tamamlandı"
            btnMarkPaid.setOnClickListener {
                vehicleViewModel.completeVehicleReminder(latestReminder.id)
                this@MainActivity.showCustomToast("Hatırlatma tamamlandı ve gelecek periyot planlandı.")

                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.cancel(latestReminder.id + 3000000)
                nm.cancel(latestReminder.id + 6000000)
                dialog.dismiss()
            }

            dialog.setOnDismissListener {
                activeVehicleDialogs.remove(latestReminder.id)
            }

            activeVehicleDialogs[latestReminder.id] = dialog

            if (!this@MainActivity.isFinishing && !this@MainActivity.isDestroyed) {
                dialog.show()
            }
        }
    }



    override fun onResume() {
        super.onResume()

        // Uygulamaya her girildiğinde veya arka plandan dönüldüğünde widget'ı anında yenile
        PaymentWidgetProvider.refreshWidget(this)

        // Bildirim izinlerini kontrol et
        checkNotificationPermissionStatus()

        // Bildirim izni yoksa, sistem diyalogu henüz sorulmamışsa ve "tekrar gösterme" işaretlenmemişse diyaloğu göster
        val isNotificationEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val hideDialog = prefs.getBoolean(Constants.KEY_HIDE_NOTIFICATION_PERMISSION_DIALOG, false)

        if (!isNotificationEnabled && !hideDialog) {
            // Android 13+ için sistem diyalogunun daha önce sorulup sorulmadığını kontrol et
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val isPermissionDeniedOnce = shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                // Eğer daha önce reddedildiyse (rationale gösterilmeli) veya
                // sistem diyalogu zaten bir kez gösterildiyse (bizim özel logic ile takip edebiliriz)
                // Ancak en basiti: rationale doğru ise kullanıcı bir kez reddetmiş demektir.
                // İlk açılışta rationale false, permission NOT_GRANTED olur.
                if (isPermissionDeniedOnce) {
                    showNotificationPermissionDialog(true)
                }
            } else {
                // Android 13 altı için sistem diyalogu yok, direkt bizimkini gösterebiliriz
                showNotificationPermissionDialog(true)
            }
        }

        // Kullanıcı bildirime tıklayarak değilde uygulamaya ana ekrandan girerse gecikmiş/gelmiş ödemeleri bul ve göster:
        lifecycleScope.launch {
            val overduePayments = paymentViewModel.getOverduePayments(System.currentTimeMillis())
            for (payment in overduePayments) {
                if ((snoozeUntil[payment.id] ?: 0L) < System.currentTimeMillis()) {
                    showPaymentDueDialog(payment)
                }
            }

            val overdueVehicleReminders = vehicleViewModel.getOverdueReminders(System.currentTimeMillis())
            for (reminder in overdueVehicleReminders) {
                if ((vehicleSnoozeUntil[reminder.id] ?: 0L) < System.currentTimeMillis()) {
                    showVehicleReminderDialog(reminder)
                }
            }

            try {
                val pendingInvitations = syncManager.getPendingInvitations()
                for (invite in pendingInvitations) {
                    showInvitationDialogBox(invite)
                }
            } catch (e: Exception) {
                // ignore
            }
        }

        periodicCheckJob = lifecycleScope.launch {
            while(true) {
                kotlinx.coroutines.delay(10_000L)
                val overduePayments = paymentViewModel.getOverduePayments(System.currentTimeMillis())
                for (payment in overduePayments) {
                    if ((snoozeUntil[payment.id] ?: 0L) < System.currentTimeMillis()) {
                        showPaymentDueDialog(payment)
                    }
                }

                val overdueVehicleReminders = vehicleViewModel.getOverdueReminders(System.currentTimeMillis())
                for (reminder in overdueVehicleReminders) {
                    if ((vehicleSnoozeUntil[reminder.id] ?: 0L) < System.currentTimeMillis()) {
                        showVehicleReminderDialog(reminder)
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // Uygulamadan her çıkıldığında widget'ı yenile
        PaymentWidgetProvider.refreshWidget(this)
        periodicCheckJob?.cancel()
        stopBellAnimation()
    }

    @SuppressLint("UnprotectedBroadcastReceiver")
    override fun onCreate(savedInstanceState: Bundle?) {
        isRecreating = savedInstanceState != null
        SettingsFragment.applyThemeToActivity(this)
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Kılavuz aktifken geri tuşuna basılırsa kılavuzu bitir
                if (isTutorialActive) { finishTutorial(); return }

                val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
                val navController = navHostFragment?.navController
                val currentDestination = navController?.currentDestination?.id

                val currentFragment = navHostFragment?.childFragmentManager?.primaryNavigationFragment
                if (currentFragment != null) {
                    when (currentFragment) {
                        is PaymentsFragment -> {
                            if (currentFragment.isSelectionModeActive()) { currentFragment.clearSelection(); return }
                        }
                        is IncomeFragment -> {
                            if (currentFragment.isSelectionModeActive()) { currentFragment.clearSelection(); return }
                        }
                        is MonthlyComparisonFragment -> {
                            // No specific bottom sheet or selection mode to handle here yet
                        }
                        is PastPaymentsFragment -> {
                            if (currentFragment.isSelectionModeActive()) { currentFragment.clearSelection(); return }
                        }
                        is MonthlySummaryFragment -> {
                            if (currentFragment.isBottomSheetOpen()) { currentFragment.closeBottomSheet(); return }
                        }
                        is SubscriptionsFragment -> {
                            if (currentFragment.isSelectionModeActive()) { currentFragment.clearSelection(); return }
                        }
                    }
                }

                if (currentDestination == R.id.incomeFragment ||
                    currentDestination == R.id.paymentsFragment ||
                    currentDestination == R.id.monthlySummaryFragment ||
                    currentDestination == R.id.monthlyComparisonFragment ||
                    currentDestination == R.id.yearlyComparisonFragment ||
                    currentDestination == R.id.vaultFragment ||
                    currentDestination == R.id.pastPaymentsFragment ||
                    currentDestination == R.id.subscriptionsFragment) {

                    if (::binding.isInitialized && binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                        binding.drawerLayout.closeDrawer(GravityCompat.START)
                    } else {
                        val currentTime = System.currentTimeMillis()
                        if (currentTime - lastBackPressTime < 2000) {
                            finish()
                        } else {
                            lastBackPressTime = currentTime
                            this@MainActivity.showCustomToast("Çıkmak için tekrar dokunun")
                        }
                    }
                } else if (::binding.isInitialized && binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    binding.drawerLayout.closeDrawer(GravityCompat.START)
                } else if (navController != null) {
                    navController.navigateUp()
                } else {
                    finish()
                }
            }
        })

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)

        binding.btnNotificationWarning.setOnClickListener {
            val isEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
            if (isEnabled) {
                NotificationDropDownDialog().show(supportFragmentManager, "NotificationDropDown")
            } else {
                showNotificationPermissionDialog(false)
            }
        }

        observeViewModel()
        observeUnreadNotifications()

        val navHostFragment = supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        val navController = navHostFragment.navController

        val toggle = ActionBarDrawerToggle(
            this, binding.drawerLayout, binding.toolbar,
            R.string.navigation_drawer_open, R.string.navigation_drawer_close
        )
        binding.drawerLayout.addDrawerListener(toggle)
        toggle.syncState()

        updateNavigationMenu()
        setupBottomNavigation(navController)

        // Toolbar başlığını başlangıç fragmentının label'ına set et
        supportActionBar?.title = ""
        binding.toolbar.title = ""

        val toolbarTitle = binding.toolbar.findViewById<TextView>(R.id.toolbar_title_centered)
        toolbarTitle.text = "Bütçe Yönetimi"

        val toolbarTitleContainer = binding.toolbar.findViewById<View>(R.id.toolbar_title_container)

        val gestureDetector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX
                if (Math.abs(velocityY) > 300 && dy > 30 && Math.abs(dy) > Math.abs(dx)) {
                    val intent = Intent(this@MainActivity, VehicleActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    val options = android.app.ActivityOptions.makeCustomAnimation(this@MainActivity, R.anim.slide_in_top, R.anim.fade_out)
                    startActivity(intent, options.toBundle())
                    return true
                }
                return false
            }

            override fun onScroll(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX
                if (dy > 30 && Math.abs(dy) > Math.abs(dx)) {
                    val intent = Intent(this@MainActivity, VehicleActivity::class.java)
                    intent.flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    val options = android.app.ActivityOptions.makeCustomAnimation(this@MainActivity, R.anim.slide_in_top, R.anim.fade_out)
                    startActivity(intent, options.toBundle())
                    return true
                }
                return false
            }
            override fun onDown(e: android.view.MotionEvent): Boolean = true
        })

        toolbarTitleContainer.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_UP) {
                v.performClick()
            }
            gestureDetector.onTouchEvent(event)
        }

        // Temalardan (recreate) d\u00f6n\u00fcld\u00fc\u011f\u00fcnde BottomNav event'inin tetiklenip sayfay\u0131 IncomeFragment'e atmas\u0131n\u0131 \u00f6nl\u00fcyoruz.
        binding.bottomNavView.post { isRecreating = false }

        binding.navView.setNavigationItemSelectedListener { menuItem ->
            val isGuest = auth.currentUser == null
            when (menuItem.itemId) {
                R.id.incomeFragment, R.id.paymentsFragment,
                R.id.monthlySummaryFragment, R.id.monthlyComparisonFragment,
                R.id.vaultFragment, R.id.pastPaymentsFragment,
                R.id.subscriptionsFragment -> {
                    navController.navigate(menuItem.itemId)

        }
                R.id.vehicleHomeFragment -> {
                    val intent = Intent(this, VehicleActivity::class.java)
                    startActivity(intent)
                }
                R.id.familyGroupFragment -> {
                    if (isGuest) {
                        this.showCustomToast("Bu özellik yalnızca oturum açıldığında kullanılabilir. Lütfen Google hesabınızla giriş yapın.")

        } else {
                        navController.navigate(R.id.familyGroupFragment)

        }

        }
                R.id.settingsFragment -> {
                    navController.navigate(R.id.settingsFragment)

        }
                R.id.aboutFragment -> {
                    navController.navigate(R.id.aboutFragment)

        }
                R.id.nav_updates -> {
                    showAppUpdateInfoDialog()

        }
                R.id.nav_logout -> {
                    if (isGuest) {
                        // Misafir modunda "Oturum Aç" → Login ekranına yönlendir
                        startActivity(Intent(this, LoginActivity::class.java))
                        finish()

        } else {
                        showLogoutConfirmationDialog()
                        
        }

        }

        }
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            true

        }

        navController.addOnDestinationChangedListener { _, destination, _ ->
            binding.toolbar.title = ""
            supportActionBar?.title = ""

            if (bottomDestinations.contains(destination.id)) {
                binding.bottomNavView.visibility = android.view.View.VISIBLE
                val menuId = if (destination.id == R.id.yearlyComparisonFragment) {
                    R.id.monthlyComparisonFragment
                } else {
                    destination.id
                }
                binding.bottomNavView.menu.findItem(menuId)?.isChecked = true
        } else {
                binding.bottomNavView.visibility = android.view.View.GONE
        }

            if (destination.id == R.id.incomeFragment ||
                destination.id == R.id.paymentsFragment ||
                destination.id == R.id.monthlySummaryFragment ||
                destination.id == R.id.monthlyComparisonFragment ||
                destination.id == R.id.yearlyComparisonFragment ||
                destination.id == R.id.vaultFragment ||
                destination.id == R.id.pastPaymentsFragment ||
                destination.id == R.id.subscriptionsFragment) {
                toggle.isDrawerIndicatorEnabled = true
                supportActionBar?.setDisplayHomeAsUpEnabled(false)
                toggle.syncState()
                binding.toolbar.navigationIcon?.setTintList(null)
        } else {
                toggle.isDrawerIndicatorEnabled = false
                supportActionBar?.setDisplayHomeAsUpEnabled(true)
                toggle.setToolbarNavigationClickListener {
                    onBackPressedDispatcher.onBackPressed()

        }
                binding.toolbar.navigationIcon?.setTint(android.graphics.Color.BLACK)

        }

        }

        setupUserData()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        sharedViewModel.fetchExchangeRates(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(paymentDueReceiver, android.content.IntentFilter("com.my.butceyonetimi.ACTION_PAYMENT_DUE"), Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(paymentDueReceiver, android.content.IntentFilter("com.my.butceyonetimi.ACTION_PAYMENT_DUE"))
        }

        handleIntent(intent)

        // Kılavuzun gösterilip gösterilmeyeceğini kontrol et
        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val isFirstLaunchDone = prefs.getBoolean(Constants.KEY_FIRST_LAUNCH_DONE, false)
        if (!isFirstLaunchDone) {
            startInAppTutorial()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)

        // Kılavuzun gösterilip gösterilmeyeceğini kontrol et
        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val isFirstLaunchDone = prefs.getBoolean(Constants.KEY_FIRST_LAUNCH_DONE, false)
        if (!isFirstLaunchDone) {
            startInAppTutorial()
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent?.let {
            val title = it.getStringExtra(EngagementWorker.EXTRA_TITLE)
            val content = it.getStringExtra(EngagementWorker.EXTRA_CONTENT)
            if (!title.isNullOrEmpty() && !content.isNullOrEmpty()) {
                showArticleDialog(title, content)
                it.removeExtra(EngagementWorker.EXTRA_TITLE)
                it.removeExtra(EngagementWorker.EXTRA_CONTENT)
            }

            if (it.getBooleanExtra("OPEN_DRAWER", false)) {
                binding.drawerLayout.openDrawer(GravityCompat.START)
            }
            if (it.hasExtra("NAVIGATE_TO")) {
                val destId = it.getIntExtra("NAVIGATE_TO", -1)
                if (destId != -1) {
                    val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
                    val navController = navHostFragment.navController
                    navController.navigate(destId)
                }
            }
            if (it.getBooleanExtra("DO_LOGOUT", false)) {
                showLogoutConfirmationDialog()
            }
            if (it.getBooleanExtra("SHOW_UPDATE_DIALOG", false)) {
                showAppUpdateInfoDialog()
                it.removeExtra("SHOW_UPDATE_DIALOG")
            }
            if (it.action == Constants.ACTION_SHOW_INVITATION) {

                sharedViewModel.newInvitation.value?.let { invite ->
                    showInvitationDialogBox(invite)
                } ?: run {
                    sharedViewModel.newInvitation.observe(this, object : androidx.lifecycle.Observer<Map<String, Any>?> {
                        override fun onChanged(value: Map<String, Any>?) {
                            if (value != null) {
                                showInvitationDialogBox(value)
                                sharedViewModel.newInvitation.removeObserver(this)
                            }
                        }
                    })
                }
                return
            }

            val notifType = it.getStringExtra("notification_type") ?: it.getStringExtra("type")
            val notifTitle = it.getStringExtra("notification_title") ?: it.getStringExtra("title")
            if (notifType == "MONTHLY_COMPARISON" || notifTitle?.contains("Analizi", true) == true || notifTitle?.contains("İlerleme", true) == true || notifTitle?.contains("Raporu", true) == true) {
                val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
                val navController = navHostFragment.navController
                if (navController.currentDestination?.id != R.id.monthlyComparisonFragment) {
                    navController.navigate(R.id.monthlyComparisonFragment)
                }
                it.removeExtra("notification_type")
                it.removeExtra("title")
                return
            }

            val isFamilyNotif = it.getBooleanExtra("is_family_notification", false)
            val notifMsg = it.getStringExtra("notification_message") ?: it.getStringExtra("message") ?: it.getStringExtra("body")
            val highlightId = it.getStringExtra("highlight_remote_id") ?: it.getStringExtra("remoteId")
            val isIncome = it.getBooleanExtra("is_income", false) || it.getStringExtra("isIncome")?.toBoolean() == true

            if (isFamilyNotif || !notifMsg.isNullOrEmpty() || !highlightId.isNullOrEmpty()) {
                showNotificationDetailDialog(it)
                it.removeExtra("is_family_notification")
                it.removeExtra("notification_message")
                it.removeExtra("message")
                it.removeExtra("body")
            } else if (!highlightId.isNullOrEmpty()) {
                intent.putExtra("is_income", isIncome) // State preservation
                sharedViewModel.setHighlightRemoteId(highlightId)
            }

            var paymentId = it.getIntExtra("payment_id", -1)
            if (paymentId == -1) {
                paymentId = it.getIntExtra("extra_payment_id", -1)
            }
            val action = it.action

            val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
            val navController = navHostFragment.navController

            if (action == "com.my.butceyonetimi.ACTION_WIDGET_HOME") {
                // Sadece uygulamayı aç ("Navigasyon başlangıcına gidecektir")
                return
            } else if (action == "com.my.butceyonetimi.ACTION_WIDGET_EXPENSE") {
                if (navController.currentDestination?.id != R.id.paymentsFragment) {
                    navController.navigate(R.id.paymentsFragment)
                }
                return
            } else if (action == "com.my.butceyonetimi.ACTION_WIDGET_INCOME") {
                if (navController.currentDestination?.id != R.id.incomeFragment) {
                    navController.navigate(R.id.incomeFragment)
                }
                return
            } else if (action == "com.my.butceyonetimi.ACTION_WIDGET_SUMMARY") {
                val categoryType = it.getStringExtra("category_type")
                val bundle = Bundle().apply {
                    putString("filter_type", categoryType)
                }
                if (navController.currentDestination?.id != R.id.monthlySummaryFragment) {
                    navController.navigate(R.id.monthlySummaryFragment, bundle)
                } else {
                    val currentFrag = navHostFragment.childFragmentManager.primaryNavigationFragment
                    if (currentFrag is MonthlySummaryFragment) {
                        currentFrag.setInitialCategoryType(categoryType)
                    }
                }
                return
            } else if (action == "com.my.butceyonetimi.ACTION_WIDGET_STATISTICS") {
                if (navController.currentDestination?.id != R.id.monthlyComparisonFragment) {
                    navController.navigate(R.id.monthlyComparisonFragment)
                }
                return
            } else if (action == "com.my.butceyonetimi.ACTION_WIDGET_VAULT") {
                if (navController.currentDestination?.id != R.id.vaultFragment) {
                    navController.navigate(R.id.vaultFragment)
                }
                return
            } else if (action == "com.my.butceyonetimi.ACTION_WIDGET_ADD") {
                val bundle = Bundle().apply { putBoolean("show_add_dialog", true) }
                val currentDestId = navController.currentDestination?.id
                if (currentDestId != R.id.paymentsFragment) {
                    navController.navigate(R.id.paymentsFragment, bundle)
                } else {
                    val currentFrag = navHostFragment.childFragmentManager.primaryNavigationFragment
                    if (currentFrag is PaymentsFragment) {
                        currentFrag.showAddPaymentDialog()
                    }
                }
                return
            } else if (action == "com.my.butceyonetimi.ACTION_WIDGET_HISTORY") {
                if (navController.currentDestination?.id != R.id.pastPaymentsFragment) {
                    navController.navigate(R.id.pastPaymentsFragment)
                }
                return
            } else if (action == Constants.ACTION_CATEGORY_DETAIL || action == "com.my.butceyonetimi.ACTION_WIDGET_SUMMARY") {
                val categoryName = it.getStringExtra("category_name")
                val categoryType = it.getStringExtra("category_type")
                val startTime = it.getLongExtra("start_time", 0L)
                val endTime = it.getLongExtra("end_time", 0L)

                val bundle = Bundle().apply {
                    putString("filter_category", categoryName)
                    putString("filter_type", categoryType)
                    if (startTime != 0L) putLong("start_time", startTime)
                    if (endTime != 0L) putLong("end_time", endTime)
                }

                // Eğer uygulama zaten Özet ekranındaysa ve arka plandan geliyorsa,
                // fragment'ın hazır olması için küçük bir gecikme ekleyerek fonksiyonu çağırıyoruz.
                if (navController.currentDestination?.id != R.id.monthlySummaryFragment) {
                    navController.navigate(R.id.monthlySummaryFragment, bundle)
                } else {
                    lifecycleScope.launch {
                        // Arka plandan ön plana geçişte fragment'ın UI etkileşimine hazır olması için bekle
                        kotlinx.coroutines.delay(300)
                        val currentFrag = navHostFragment.childFragmentManager.primaryNavigationFragment
                        if (currentFrag is MonthlySummaryFragment) {
                            currentFrag.setInitialCategoryType(categoryType)
                            if (startTime != 0L && endTime != 0L) {
                                currentFrag.setCustomPeriod(startTime, endTime)
                            }
                            currentFrag.showDetailsForCategory(categoryName ?: "", categoryType == "income")
                        }
                    }
                }
                return
            }

            val vehicleReminderId = it.getIntExtra("reminder_id", -1)
            if (vehicleReminderId != -1) {
                lifecycleScope.launch {
                    val reminder = vehicleViewModel.getReminderByIdSuspend(vehicleReminderId)
                    if (reminder != null && !reminder.isCompleted) {
                        if ((vehicleSnoozeUntil[reminder.id] ?: 0L) < System.currentTimeMillis()) {
                            showVehicleReminderDialog(reminder)
                        }
                    }
                }
            }

            if (paymentId != -1) {
                if (action == "MARK_AS_PAID") {
                    lifecycleScope.launch {
                        val payment = paymentViewModel.getPaymentById(paymentId)
                        payment?.let { p ->
                            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
                            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

                            if (!p.isActive || p.isDeleted) {
                                val payer = if (p.paidBy == currentUserId) "Siz" else memberMap[p.paidBy] ?: "Bir üye"
                                val timeStr = p.completionDate?.let { date -> java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(date)) } ?: ""
                                this@MainActivity.showCustomToast("Bu ödeme önceden $payer tarafından $timeStr tarihinde ödendi olarak işaretlenmiş!")
                                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                                nm.cancel(paymentId)
                                return@launch
                            }

                            // MARK_AS_PAID via intent from widget/notification: keep record (isDeleted=false)
                            val householdId = p.householdId ?: syncManager.getHouseholdId()
                            val userName = syncManager.resolveUserName(currentUserId ?: "", householdId ?: "")
                            paymentViewModel.update(p.copy(
                                isActive = false,
                                isDeleted = false,
                                paidBy = currentUserId,
                                paidByName = userName,
                                completionDate = System.currentTimeMillis(),
                                updatedBy = currentUserId,
                                updatedAt = System.currentTimeMillis()
                            ))
                            this@MainActivity.showCustomToast("Ödeme tamamlandı olarak işaretlendi")

                            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                            nm.cancel(paymentId)
                        }
                    }
                } else {
                    val navHostFragment = supportFragmentManager
                        .findFragmentById(R.id.nav_host_fragment) as NavHostFragment
                    val navController = navHostFragment.navController

                    if (navController.currentDestination?.id != R.id.paymentsFragment) {
                        navController.navigate(R.id.paymentsFragment)
                    }

                    lifecycleScope.launch {
                        // Fragment geçişinin stabilitesini sağlamak için küçük bir gecikme ekliyoruz
                        kotlinx.coroutines.delay(500)

                        val payment = paymentViewModel.getPaymentById(paymentId)
                        // Önce yerel kontrol, ama asıl kontrol showPaymentDueDialog içinde Firestore ile yapılacak.
                        if (payment != null && !payment.isDeleted) {
                            if (!payment.isActive || payment.paidBy != null) {
                                val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
                                val payer = if (payment.paidBy == auth.currentUser?.uid) "Siz" else memberMap[payment.paidBy] ?: "Bir aile üyesi"

                                val amountFormat = java.text.NumberFormat.getCurrencyInstance(java.util.Locale("tr", "TR"))
                                val formattedAmount = if (payment.currencyCode == "TRY") {
                                    amountFormat.format(payment.amount)
                                } else {
                                    val amountDf = java.text.DecimalFormat("#,##0.00")
                                    "${amountDf.format(payment.amount)} ${payment.currencyCode}"
                                }

                                val timeStr = payment.completionDate?.let {
                                    java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it))
                                } ?: "yakın zamanda"

                                val payerName = payment.paidByName ?: payer
                                showCustomToast("${payment.name} ($formattedAmount) ödemesi $payerName tarafından $timeStr tarihinde yapıldı. Bu ödeme zaten tamamlanmış.")

                                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                                nm.cancel(paymentId)
                                return@launch
                            }

                            val isReminderExtra = it.getBooleanExtra("is_reminder", false)
                            val isFromWidget = action == "com.my.butceyonetimi.ACTION_WIDGET_CLICK"
                            if (isFromWidget || isReminderExtra || (snoozeUntil[payment.id] ?: 0L) < System.currentTimeMillis()) {
                                val showAsWidget = isFromWidget || isReminderExtra
                                showPaymentDueDialog(payment, fromWidget = showAsWidget)
                            }
                        } else if (payment != null && payment.isDeleted) {
                            this@MainActivity.showCustomToast("Bu kayıt silindiği için görüntülenemiyor.")
                        }
                    }
                }
            }
        }
    }

    private fun setupBottomNavigation(navController: NavController) {
        binding.bottomNavView.setOnItemSelectedListener { item ->
            if (isRecreating || isTutorialActive) return@setOnItemSelectedListener true
            when (item.itemId) {
                R.id.incomeFragment -> {
                    if (navController.currentDestination?.id != R.id.incomeFragment) {
                        navController.navigate(R.id.incomeFragment)

        }
                    true

        }
                R.id.paymentsFragment -> {
                    if (navController.currentDestination?.id != R.id.paymentsFragment) {
                        navController.navigate(R.id.paymentsFragment)

        }
                    true

        }
                R.id.monthlySummaryFragment -> {
                    if (navController.currentDestination?.id != R.id.monthlySummaryFragment) {
                        navController.navigate(R.id.monthlySummaryFragment)

        }
                    true

        }
                R.id.monthlyComparisonFragment -> {
                    if (navController.currentDestination?.id != R.id.monthlyComparisonFragment) {
                        navController.navigate(R.id.monthlyComparisonFragment)

        }
                    true

        }
                R.id.vaultFragment -> {
                    if (navController.currentDestination?.id != R.id.vaultFragment) {
                        navController.navigate(R.id.vaultFragment)

        }
                    true

        }
                R.id.pastPaymentsFragment -> {
                    if (navController.currentDestination?.id != R.id.pastPaymentsFragment) {
                        navController.navigate(R.id.pastPaymentsFragment)

        }
                    true

        }
                R.id.subscriptionsFragment -> {
                    if (navController.currentDestination?.id != R.id.subscriptionsFragment) {
                        navController.navigate(R.id.subscriptionsFragment)
                    }
                    true
                }
                else -> false

        }

        }

        }

    private fun observeViewModel() {
        val currentUser = FirebaseAuth.getInstance().currentUser
        currentUser?.let { user ->
            sharedViewModel.checkUserRoleAndGroup(user.uid)
        }

        sharedViewModel.familyGroupChanges.observe(this) { event ->
            if (event.isRemoved && !removalDialogShown) {
                removalDialogShown = true
                showModernRemovalDialog(event.message)
            }
        }

        sharedViewModel.householdUpdateEvent.observe(this) { update ->
            if (update != null) {
                showCustomToast(update.message)
                sharedViewModel.clearUpdateEvent()
            }
        }

        sharedViewModel.dateRange.observe(this) { range ->
            paymentViewModel.updateMonthRange(range.first, range.second)
            incomeViewModel.updateMonthRange(range.first, range.second)
        }
    }

    private fun setupUserData() {
        val headerView = binding.navView.getHeaderView(0)
        val tvName = headerView.findViewById<TextView>(R.id.tv_user_name)
        val tvEmail = headerView.findViewById<TextView>(R.id.tv_user_email)
        val ivProfile = headerView.findViewById<ImageView>(R.id.iv_user_photo)
        val tvRateUsd = headerView.findViewById<TextView>(R.id.tv_rate_usd)
        val tvRateEur = headerView.findViewById<TextView>(R.id.tv_rate_eur)
        val tvRateGbp = headerView.findViewById<TextView>(R.id.tv_rate_gbp)
        val tvAppVersion = headerView.findViewById<TextView>(R.id.tv_app_version)

        val (versionName, versionCode) = try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else pInfo.versionCode.toLong()
            Pair(pInfo.versionName ?: "1.0.0", code)
        } catch (e: Exception) {
            Pair("?", 0L)
        }
        tvAppVersion?.text = "Sürüm: v$versionName (Build $versionCode)"

        // Profil bilgilerini SharedViewModel üzerinden izle
        sharedViewModel.userProfile.observe(this) { profile ->
            if (profile == null) {
                tvName.text = "Misafir Kullanıcı"
                tvEmail.text = "Gelir Gider Takip Uygulaması"
                ivProfile.setImageResource(R.drawable.uygulama_logosu)

        } else {
                tvName.text = profile.name
                tvEmail.text = profile.email
                ivProfile.load(profile.photoUrl) {
                    crossfade(true)
                    transformations(CircleCropTransformation())
                    placeholder(R.drawable.ic_person)
                    error(R.drawable.ic_person)

        }

        }

        }

        sharedViewModel.householdId.observe(this) { hId ->
            updateNavigationMenu()

        }

        sharedViewModel.exchangeRates.observe(this) { rates ->
            val usd = rates["USD"]
            val eur = rates["EUR"]
            val gbp = rates["GBP"]
            if (usd != null) {
                tvRateUsd.text = String.format("1 USD: %.2f TL", usd)

        }
            if (eur != null) {
                tvRateEur.text = String.format("1 EUR: %.2f TL", eur)

        }
            if (gbp != null) {
                tvRateGbp.text = String.format("1 GBP: %.2f TL", gbp)

        }

        }

        }

    private fun updateNavigationMenu() {
        val isGuest = auth.currentUser == null
        val hId = sharedViewModel.householdId.value
        val menu = binding.navView.menu
        val familyItem = menu.findItem(R.id.familyGroupFragment)
        val logoutItem = menu.findItem(R.id.nav_logout)
        val vehicleItem = menu.findItem(R.id.vehicleHomeFragment)

        // Araçlar butonunu Bütçe Yönetimi ekranında "Araç Yönetimi" olarak göster
        vehicleItem?.apply {
            title = "Araç Yönetimi"
            setIcon(R.drawable.ic_car_nav_modern)
        }

        if (isGuest) {
            familyItem?.title = "Aile Grubu"
            logoutItem?.title = "Oturum Aç"
            logoutItem?.setIcon(R.drawable.ic_login)
        } else {
            logoutItem?.title = "Oturumu Kapat"
            logoutItem?.setIcon(R.drawable.ic_logout)
            if (!hId.isNullOrEmpty()) {
                familyItem?.title = "Aile Grubu"
            } else {
                familyItem?.title = "Aile Grubu Kur / Katıl"
            }
        }
    }

    private fun showModernRemovalDialog(message: String) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(this).setView(dialogView).setCancelable(false).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Gruptan Çıkarıldınız"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message

        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_info_modern)
        iconView.setColorFilter(android.graphics.Color.parseColor("#E91E63")) // Pink

        val btnOk = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnOk.text = "Tamam"
        btnOk.setBackgroundColor(android.graphics.Color.parseColor("#E91E63"))
        btnOk.setOnClickListener {
            removalDialogShown = false
            sharedViewModel.acknowledgeFamilyGroupChange()
            dialog.dismiss()

        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).visibility = android.view.View.GONE
        dialog.show()

        }

    private fun showLogoutConfirmationDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(this).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Oturumu Kapat"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Çıkış yapmak istediğinize emin misiniz?"

        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_logout)
        iconView.setColorFilter(android.graphics.Color.parseColor("#E91E63"))

        val btnOk = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnOk.text = "Evet, Çıkış Yap"
        btnOk.setBackgroundColor(android.graphics.Color.parseColor("#E91E63"))
        btnOk.setOnClickListener {
            dialog.dismiss()

            lifecycleScope.launch {
                // 1. Yerel veritabanını tamamen temizle
                syncManager.clearAllLocalData()

                // 2. SharedPreferences içindeki kullanıcı verilerini temizle
                val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit()
                    .remove(Constants.KEY_USER_NAME)
                    .remove(Constants.KEY_USER_PHOTO)
                    .remove(Constants.KEY_HOUSEHOLD_ID)
                    .remove("is_admin")
                    .remove("cached_member_map")
                    .remove(Constants.KEY_FIRST_LAUNCH_DONE)
                    .apply()

                // 3. Google Sign-In oturumunu da tamamen kapat
                val credentialManager = CredentialManager.create(this@MainActivity)
                credentialManager.clearCredentialState(androidx.credentials.ClearCredentialStateRequest())

                // 4. Firebase oturumunu kapat
                auth.signOut()

                // 5. Widget'ı temizle
                PaymentWidgetProvider.refreshWidget(this@MainActivity)

                // 6. Login ekranına yönlendir
                val intent = Intent(this@MainActivity, LoginActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                finish()
            }
        }

        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        btnNo.visibility = android.view.View.VISIBLE
        btnNo.text = "İptal"
        btnNo.setOnClickListener { dialog.dismiss() }

        dialog.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        periodicCheckJob?.cancel()
    }

    internal fun showNotificationDetailDialog(intent: Intent) {
        val title = intent.getStringExtra("notification_title")
            ?: intent.getStringExtra("title")
            ?: "Bildirim Detayı"

        val message = intent.getStringExtra("notification_message")
            ?: intent.getStringExtra("message")
            ?: intent.getStringExtra("body")
            ?: ""

        val remoteId = intent.getStringExtra("highlight_remote_id")
            ?: intent.getStringExtra("remoteId")

        val isIncome = intent.getBooleanExtra("is_income", false) ||
            intent.getStringExtra("isIncome")?.toBoolean() == true

        val type = intent.getStringExtra("notification_type")
            ?: intent.getStringExtra("type")

        val itemName = intent.getStringExtra("notification_item_name")
            ?: intent.getStringExtra("itemName")
            ?: intent.getStringExtra("name")
            ?: intent.getStringExtra("paymentName")

        val amount = if (intent.hasExtra("notification_amount")) {
            intent.getDoubleExtra("notification_amount", -1.0).takeIf { it >= 0 }
        } else {
            intent.getStringExtra("amount")?.toDoubleOrNull()
        }

        val currency = intent.getStringExtra("notification_currency")
            ?: intent.getStringExtra("currency")
            ?: "₺"

        val updaterName = intent.getStringExtra("notification_updater_name")
            ?: intent.getStringExtra("updaterName")
            ?: intent.getStringExtra("addedByName")
            ?: intent.getStringExtra("updatedByName")
            ?: intent.getStringExtra("deletedByName")
            ?: intent.getStringExtra("paidByName")

        val timestamp = if (intent.hasExtra("notification_timestamp")) {
            intent.getLongExtra("notification_timestamp", System.currentTimeMillis())
        } else {
            intent.getStringExtra("timestamp")?.toLongOrNull() ?: System.currentTimeMillis()
        }

        val oldItemName = intent.getStringExtra("old_item_name")
        val oldAmount = if (intent.hasExtra("old_amount")) {
            intent.getDoubleExtra("old_amount", -1.0).takeIf { it >= 0 }
        } else {
            intent.getStringExtra("oldAmount")?.toDoubleOrNull()
        }
        val oldCurrency = intent.getStringExtra("old_currency") ?: currency
        val oldCategory = intent.getStringExtra("old_category")
        val newCategory = intent.getStringExtra("new_category")
        val oldDate = if (intent.hasExtra("old_date")) intent.getLongExtra("old_date", 0L) else null
        val newDate = if (intent.hasExtra("new_date")) intent.getLongExtra("new_date", 0L) else null
        val oldReminder = if (intent.hasExtra("old_reminder")) intent.getIntExtra("old_reminder", -1).takeIf { it >= 0 } else null
        val newReminder = if (intent.hasExtra("new_reminder")) intent.getIntExtra("new_reminder", -1).takeIf { it >= 0 } else null
        val oldRecurring = if (intent.hasExtra("old_recurring")) intent.getBooleanExtra("old_recurring", false) else null
        val newRecurring = if (intent.hasExtra("new_recurring")) intent.getBooleanExtra("new_recurring", false) else null

        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_notification_detail, null, false)
        val dialog = AlertDialog.Builder(this).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val cvIconContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_notif_icon_container)
        val ivIcon = dialogView.findViewById<ImageView>(R.id.iv_notif_icon)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_notif_title)
        val tvTimestamp = dialogView.findViewById<TextView>(R.id.tv_notif_timestamp)
        val tvMessage = dialogView.findViewById<TextView>(R.id.tv_notif_message)

        val tvValItemName = dialogView.findViewById<TextView>(R.id.tv_val_item_name)
        val tvValAmount = dialogView.findViewById<TextView>(R.id.tv_val_amount)
        val tvValRecordType = dialogView.findViewById<TextView>(R.id.tv_val_record_type)
        val tvValUpdater = dialogView.findViewById<TextView>(R.id.tv_val_updater)
        val tvValAction = dialogView.findViewById<TextView>(R.id.tv_val_action)

        val rowItemName = dialogView.findViewById<View>(R.id.row_item_name)
        val rowAmount = dialogView.findViewById<View>(R.id.row_amount)
        val rowRecordType = dialogView.findViewById<View>(R.id.row_record_type)
        val rowUpdater = dialogView.findViewById<View>(R.id.row_updater)
        val rowAction = dialogView.findViewById<View>(R.id.row_action)

        val div1 = dialogView.findViewById<View>(R.id.div_1)
        val div2 = dialogView.findViewById<View>(R.id.div_2)
        val div3 = dialogView.findViewById<View>(R.id.div_3)
        val div4 = dialogView.findViewById<View>(R.id.div_4)

        val btnGoToRecord = dialogView.findViewById<MaterialButton>(R.id.btn_go_to_record)
        val btnClose = dialogView.findViewById<MaterialButton>(R.id.btn_close_notif)

        tvTitle.text = title
        val dateFormat = SimpleDateFormat("dd MMMM yyyy, HH:mm", Locale("tr", "TR"))
        tvTimestamp.text = dateFormat.format(Date(timestamp))

        if (message.isNotEmpty()) {
            tvMessage.text = message
            dialogView.findViewById<View>(R.id.cv_notif_message_box).visibility = View.VISIBLE
        } else {
            dialogView.findViewById<View>(R.id.cv_notif_message_box).visibility = View.GONE
        }

        val actionText = when (type) {
            "NEW" -> "Yeni Eklendi"
            "UPDATED" -> "Düzenlendi"
            "DELETED" -> "Silindi"
            "PAID" -> "Ödendi"
            else -> "Güncellendi"
        }

        when (type) {
            "NEW" -> {
                cvIconContainer.setCardBackgroundColor(Color.parseColor("#E8F5E9"))
                ivIcon.setImageResource(R.drawable.ic_add_modern)
                ivIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
            }
            "UPDATED" -> {
                cvIconContainer.setCardBackgroundColor(Color.parseColor("#E3F2FD"))
                ivIcon.setImageResource(R.drawable.ic_edit)
                ivIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#2196F3"))
            }
            "DELETED" -> {
                cvIconContainer.setCardBackgroundColor(Color.parseColor("#FFEBEE"))
                ivIcon.setImageResource(R.drawable.ic_delete)
                ivIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#F44336"))
            }
            "PAID" -> {
                cvIconContainer.setCardBackgroundColor(Color.parseColor("#E8F5E9"))
                ivIcon.setImageResource(R.drawable.ic_paid_modern)
                ivIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
            }
            else -> {
                cvIconContainer.setCardBackgroundColor(Color.parseColor("#FFF3E0"))
                ivIcon.setImageResource(R.drawable.ic_family_modern)
                ivIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#FF9800"))
            }
        }

        if (!itemName.isNullOrEmpty()) {
            tvValItemName.text = itemName
            rowItemName.visibility = View.VISIBLE
        } else {
            rowItemName.visibility = View.GONE
            div1.visibility = View.GONE
        }

        if (amount != null && amount >= 0) {
            val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
            try { amountFormat.currency = java.util.Currency.getInstance(currency) } catch (e: Exception) {}
            tvValAmount.text = amountFormat.format(amount)
            rowAmount.visibility = View.VISIBLE
        } else {
            rowAmount.visibility = View.GONE
            div2.visibility = View.GONE
        }

        tvValRecordType.text = if (isIncome) "Gelir Kaydı" else "Gider Kaydı"
        rowRecordType.visibility = View.VISIBLE

        if (!updaterName.isNullOrEmpty()) {
            tvValUpdater.text = updaterName
            rowUpdater.visibility = View.VISIBLE
        } else {
            rowUpdater.visibility = View.GONE
            div3.visibility = View.GONE
        }

        tvValAction.text = actionText
        rowAction.visibility = View.VISIBLE

        val cvComparisonContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_comparison_container)
        val tvComparisonDetails = dialogView.findViewById<TextView>(R.id.tv_comparison_details)
        val btnAdminRevert = dialogView.findViewById<MaterialButton>(R.id.btn_admin_revert)
        val btnAdminRestore = dialogView.findViewById<MaterialButton>(R.id.btn_admin_restore)

        val isAdmin = sharedViewModel.isAdmin.value == true

        if (type == "UPDATED") {
            val hasNameChange = oldItemName != null && oldItemName != itemName
            val hasAmountChange = oldAmount != null && amount != null && oldAmount != amount
            val hasCategoryChange = oldCategory != null && newCategory != null && oldCategory != newCategory
            val hasDateChange = oldDate != null && newDate != null && oldDate != 0L && newDate != 0L && oldDate != newDate
            val hasReminderChange = oldReminder != null && newReminder != null && oldReminder != newReminder
            val hasRecurringChange = oldRecurring != null && newRecurring != null && oldRecurring != newRecurring

            if (hasNameChange || hasAmountChange || hasCategoryChange || hasDateChange || hasReminderChange || hasRecurringChange) {
                val sb = StringBuilder()
                if (hasNameChange) {
                    sb.append("• Kayıt Adı: $oldItemName → $itemName\n")
                }
                if (hasAmountChange) {
                    val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                    try { amountFormat.currency = java.util.Currency.getInstance(currency) } catch(e:Exception){}
                    sb.append("• Tutar: ${amountFormat.format(oldAmount)} → ${amountFormat.format(amount)}\n")
                }
                if (hasCategoryChange) {
                    sb.append("• Kategori/Tür: $oldCategory → $newCategory\n")
                }
                if (hasDateChange) {
                    val df = SimpleDateFormat("dd/MM/yyyy", Locale("tr", "TR"))
                    val oldStr = if (isIncome) "Ayın $oldDate. günü" else df.format(Date(oldDate))
                    val newStr = if (isIncome) "Ayın $newDate. günü" else df.format(Date(newDate))
                    sb.append("• Tarih: $oldStr → $newStr\n")
                }
                if (hasReminderChange) {
                    val oldRemStr = if (oldReminder == 0) "Hatırlatılmıyor" else "$oldReminder gün önce"
                    val newRemStr = if (newReminder == 0) "Hatırlatılmıyor" else "$newReminder gün önce"
                    sb.append("• Hatırlatma: $oldRemStr → $newRemStr\n")
                }
                if (hasRecurringChange) {
                    val oldRecStr = if (oldRecurring == true) "Her ay düzenli" else "Tek seferlik"
                    val newRecStr = if (newRecurring == true) "Her ay düzenli" else "Tek seferlik"
                    sb.append("• Düzenli Durumu: $oldRecStr → $newRecStr")
                }
                tvComparisonDetails.text = sb.toString().trim()
                cvComparisonContainer.visibility = View.VISIBLE
            }
        }

        if (isAdmin && !remoteId.isNullOrEmpty()) {
            if (type == "UPDATED") {
                btnAdminRevert.visibility = View.VISIBLE
                btnAdminRevert.setOnClickListener {
                    lifecycleScope.launch {
                        val success = sharedViewModel.getSyncManager().adminRevertEdit(
                            remoteId = remoteId,
                            oldName = oldItemName ?: itemName ?: "",
                            oldAmount = oldAmount ?: amount ?: 0.0,
                            oldCategory = oldCategory,
                            oldDate = oldDate,
                            oldReminder = oldReminder,
                            oldRecurring = oldRecurring,
                            isIncome = isIncome
                        )
                        if (success) {
                            showCustomToast("Değişiklik yönetici yetkisiyle geri alındı (eski hale getirildi).")
                        } else {
                            showCustomToast("Değişiklik geri alınamadı.")
                        }
                        dialog.dismiss()
                    }
                }
            } else if (type == "DELETED") {
                btnAdminRestore.visibility = View.VISIBLE
                btnAdminRestore.setOnClickListener {
                    lifecycleScope.launch {
                        val success = sharedViewModel.getSyncManager().adminRestoreRecord(
                            remoteId = remoteId,
                            isIncome = isIncome
                        )
                        if (success) {
                            showCustomToast("Silinen kayıt yönetici yetkisiyle geri yüklendi.")
                        } else {
                            showCustomToast("Kayıt geri yüklenemedi.")
                        }
                        dialog.dismiss()
                    }
                }
            }
        }

        if (type == "DELETED" || remoteId.isNullOrEmpty()) {
            btnGoToRecord.visibility = View.GONE
        } else {
            btnGoToRecord.visibility = View.VISIBLE
            btnGoToRecord.setOnClickListener {
                dialog.dismiss()
                sharedViewModel.setHighlightRemoteId(remoteId)
                val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
                val navController = navHostFragment?.navController
                if (navController != null) {
                    if (isIncome) {
                        if (navController.currentDestination?.id != R.id.incomeFragment) {
                            navController.navigate(R.id.incomeFragment)
                        }
                    } else {
                        if (navController.currentDestination?.id != R.id.paymentsFragment) {
                            navController.navigate(R.id.paymentsFragment)
                        }
                    }
                }
            }
        }

        btnClose.setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showInvitationDialogBox(invitation: Map<String, Any>) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_invitation_detail, null)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this).setView(dialogView).setCancelable(false).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val householdName = invitation["householdName"] as? String ?: "Bilinmeyen Grup"
        val fromEmail = invitation["fromEmail"] as? String ?: "Bilinmeyen Kullanıcı"
        val createdAt = (invitation["createdAt"] as? Long) ?: System.currentTimeMillis()
        val dateStr = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(createdAt))
        val invId = invitation["id"] as? String ?: return

        if (shownInvitations.contains(invId)) return
        shownInvitations.add(invId)

        val hId = invitation["householdId"] as? String

        val tvHouseholdName = dialogView.findViewById<TextView>(R.id.tv_detail_household_name)
        val tvInviter = dialogView.findViewById<TextView>(R.id.tv_detail_inviter)
        val tvDate = dialogView.findViewById<TextView>(R.id.tv_detail_date)
        val btnAccept = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_accept)
        val btnReject = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_reject)
        val btnLater = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_later)

        tvHouseholdName.text = "Grup Adı: $householdName"
        tvInviter.text = "Davet Eden: $fromEmail"
        tvDate.text = "Davet Tarihi: $dateStr"

        btnLater.setOnClickListener {
            shownInvitations.remove(invId)
            dialog.dismiss()

        }

        btnReject.setOnClickListener {
            btnReject.isEnabled = false
            btnAccept.isEnabled = false
            btnLater.isEnabled = false
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    syncManager.respondToInvitation(invId, false)

        } catch (e: Exception) {
                    AppLogger.e("MainActivity", "Arka planda davet ret hatası", e)

        }

        }
            shownInvitations.remove(invId)
            sharedViewModel.clearInvitation()
            dialog.dismiss()
            showCustomToast("Davet reddedildi.")

        }

        btnAccept.setOnClickListener {
            btnReject.isEnabled = false
            btnAccept.isEnabled = false
            btnLater.isEnabled = false
            btnAccept.text = "Katılınıyor..."

            if (!hId.isNullOrBlank()) {
                val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putString(Constants.KEY_HOUSEHOLD_ID, hId).apply()
                sharedViewModel.setHouseholdId(hId)
                sharedViewModel.onHouseholdChanged()

                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        syncManager.respondToInvitation(invId, true)

        } catch (e: Exception) {
                        AppLogger.e("MainActivity", "Davet kabul hatası", e)

        }

        }
                sharedViewModel.clearInvitation()
                dialog.dismiss()
                showCustomToast("🎉 '$householdName' grubuna başarıyla katıldınız!")

        } else {
                lifecycleScope.launch {
                    if (syncManager.respondToInvitation(invId, true)) {
                        hId?.let {
                            val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                            prefs.edit().putString(Constants.KEY_HOUSEHOLD_ID, it).apply()
                            sharedViewModel.setHouseholdId(it)
                            sharedViewModel.onHouseholdChanged()

        }

        }
                    sharedViewModel.clearInvitation()
                    dialog.dismiss()
                    showCustomToast("🎉 '$householdName' grubuna başarıyla katıldınız!")

        }

        }

        }

        dialog.setOnDismissListener {
            shownInvitations.remove(invId)

        }

        if (!isFinishing && !isDestroyed) {
             dialog.show()
             val width = (resources.displayMetrics.widthPixels * 0.95).toInt()
             dialog.window?.setLayout(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)

        }

        }

    // ---- Kılavuz / Tutorial Fonksiyonları ----

    private fun startInAppTutorial() {
        isTutorialActive = true
        currentTutorialStep = 0
        binding.tutorialOverlay.visibility = View.VISIBLE
        showTutorialStep(0)

        val gestureDetector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val diffX = e2.x - e1.x
                if (Math.abs(diffX) > 40) {
                    if (diffX < 0) {
                        // Sola kaydırma (Swipe Left) -> İleri
                        if (currentTutorialStep < tutorialSteps.size - 1) {
                            currentTutorialStep++
                            showTutorialStep(currentTutorialStep)
                        } else {
                            finishTutorial()
                        }
                    } else {
                        // Sağa kaydırma (Swipe Right) -> Geri
                        if (currentTutorialStep > 0) {
                            currentTutorialStep--
                            showTutorialStep(currentTutorialStep)
                        }
                    }
                    return true
                }
                return false
            }

            override fun onSingleTapConfirmed(e: android.view.MotionEvent): Boolean {
                // Tek dokunma -> İleri
                if (currentTutorialStep < tutorialSteps.size - 1) {
                    currentTutorialStep++
                    showTutorialStep(currentTutorialStep)
                } else {
                    finishTutorial()
                }
                return true
            }
        })

        binding.tutorialOverlay.setOnTouchListener { v, event ->
            gestureDetector.onTouchEvent(event)
            if (event.action == android.view.MotionEvent.ACTION_UP) {
                v.performClick()
            }
            true
        }

        binding.btnTutorialSkip.setOnClickListener {
            finishTutorial()
        }
    }

    private fun showTutorialStep(stepIndex: Int) {
        val step = tutorialSteps[stepIndex]
        binding.tvTutorialEmoji.text = step.emoji
        binding.tvTutorialTitle.text = step.title
        binding.tvTutorialDesc.text = step.description

        if (step.tip != null) {
            binding.cardTutorialTip.visibility = View.VISIBLE
            binding.tvTutorialTip.text = step.tip
        } else {
            binding.cardTutorialTip.visibility = View.GONE
        }

        // Canlı Jest / Kaydırma Simülasyonu
        demoAnimator?.cancel()
        val demoLayout = binding.layoutGestureDemo
        val demoContent = binding.containerMockContent
        val demoFinger = binding.ivDemoFinger

        demoContent.translationX = 0f
        demoContent.translationY = 0f
        demoFinger.translationX = 0f
        demoFinger.translationY = 0f

        if (stepIndex == 4) { // Araç Yönetimi - Dikey Kaydırma
            demoLayout.visibility = View.VISIBLE
            
            val contentAnim = android.animation.ObjectAnimator.ofFloat(demoContent, "translationY", -22f, 22f).apply {
                duration = 900
                repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
            }
            val fingerAnim = android.animation.ObjectAnimator.ofFloat(demoFinger, "translationY", -28f, 28f).apply {
                duration = 900
                repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
            }
            demoAnimator = android.animation.AnimatorSet().apply {
                playTogether(contentAnim, fingerAnim)
                start()
            }
        } else if (stepIndex == 6) { // İstatistikler - Yatay Kaydırma
            demoLayout.visibility = View.VISIBLE
            
            val contentAnim = android.animation.ObjectAnimator.ofFloat(demoContent, "translationX", -45f, 45f).apply {
                duration = 900
                repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
            }
            val fingerAnim = android.animation.ObjectAnimator.ofFloat(demoFinger, "translationX", -55f, 55f).apply {
                duration = 900
                repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
            }
            demoAnimator = android.animation.AnimatorSet().apply {
                playTogether(contentAnim, fingerAnim)
                start()
            }
        } else {
            demoLayout.visibility = View.GONE
        }

        updateTutorialDots(stepIndex)

        step.targetDestination?.let { destId ->
            val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
            val navController = navHostFragment.navController
            if (navController.currentDestination?.id != destId) {
                navController.navigate(destId)
            }
        }
    }

    private fun updateTutorialDots(activeIndex: Int) {
        binding.layoutTutorialDots.removeAllViews()
        for (i in tutorialSteps.indices) {
            val dot = View(this)
            val size = (8 * resources.displayMetrics.density).toInt()
            val margin = (4 * resources.displayMetrics.density).toInt()
            val params = LinearLayout.LayoutParams(size, size)
            params.setMargins(margin, 0, margin, 0)
            dot.layoutParams = params
            dot.background = ContextCompat.getDrawable(
                this,
                if (i == activeIndex) R.drawable.bg_dot_active else R.drawable.bg_dot_inactive
            )
            binding.layoutTutorialDots.addView(dot)
        }
    }

    private fun finishTutorial() {
        isTutorialActive = false
        binding.tutorialOverlay.visibility = View.GONE

        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(Constants.KEY_FIRST_LAUNCH_DONE, true).apply()

        // Kılavuz bittiğinde başlangıç ekranına (Income) dön
        val navHostFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        navHostFragment.navController.navigate(R.id.incomeFragment)
    }

    internal fun showAppUpdateInfoDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_app_update_info, null)
        val dialog = AlertDialog.Builder(this).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val (versionName, versionCode) = try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else pInfo.versionCode.toLong()
            Pair(pInfo.versionName ?: "1.0.0", code)
        } catch (e: Exception) {
            Pair("?", 0L)
        }

        dialogView.findViewById<TextView>(R.id.tv_current_version_info).text = "Mevcut Sürüm: v$versionName (Build $versionCode)"

        dialogView.findViewById<MaterialButton>(R.id.btn_dialog_check_updates).setOnClickListener {
            dialog.dismiss()
            checkForUpdates()
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_dialog_close_updates).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    internal fun checkForUpdates() {
        showCustomToast("Güncellemeler kontrol ediliyor...")
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val url = java.net.URL("https://api.github.com/repos/muratbey68/ButcePlus/tags")
                val connection = url.openConnection() as java.net.HttpURLConnection
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "application/vnd.github.v3+json")
                
                if (connection.responseCode == 200) {
                    val reader = java.io.BufferedReader(java.io.InputStreamReader(connection.inputStream))
                    val response = StringBuilder()
                    var line: String?
                    while (reader.readLine().also { line = reader.readLine() } != null) {
                        response.append(line)
                    }
                    reader.close()
                    
                    val jsonStr = response.toString()
                    val nameTag = "\"name\":\""
                    val startIndex = jsonStr.indexOf(nameTag)
                    if (startIndex != -1) {
                        val endIndex = jsonStr.indexOf("\"", startIndex + nameTag.length)
                        if (endIndex != -1) {
                            val latestTag = jsonStr.substring(startIndex + nameTag.length, endIndex)
                            val latestNum = latestTag.replace(Regex("[^0-9]"), "").toIntOrNull() ?: 0
                            
                            val (currentVersionName, currentCode) = try {
                                val pInfo = packageManager.getPackageInfo(packageName, 0)
                                val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else pInfo.versionCode.toLong()
                                Pair(pInfo.versionName ?: "1.0.0", code)
                            } catch (e: Exception) { Pair("1.0.0", 0L) }
                            
                            val currentNum = currentVersionName.replace(Regex("[^0-9]"), "").toIntOrNull() ?: currentCode.toInt()

                            withContext(Dispatchers.Main) {
                                if (latestNum > currentNum) {
                                    AlertDialog.Builder(this@MainActivity)
                                        .setTitle("🚀 Yeni Güncelleme Yayında ($latestTag)")
                                        .setMessage("Bütçe Plus uygulamasının yeni bir sürümü yayınlandı! İndirmek ve yeni özellikleri kullanmak ister misiniz?")
                                        .setPositiveButton("İndir ve Yükle") { _, _ ->
                                            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/muratbey68/ButcePlus/releases"))
                                            startActivity(browserIntent)
                                        }
                                        .setNegativeButton("Daha Sonra", null)
                                        .show()
                                } else {
                                    showCustomToast("Tebrikler, Bütçe Plus uygulamanız en son sürümde! (v$currentVersionName)")
                                }
                            }
                            return@launch
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    showCustomToast("Güncelleme kontrol edildi. En son sürümü kullanıyorsunuz.")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    showCustomToast("Güncelleme kontrol edilemedi. Lütfen internet bağlantınızı kontrol edin.")
                }
            }
        }
    }

    private fun observeUnreadNotifications() {
        lifecycleScope.launch {
            try {
                val db = PaymentDatabase.getDatabase(this@MainActivity)
                db.notificationDao().getUnreadCount().observe(this@MainActivity) { count ->
                    val unreadCount = count ?: 0
                    if (unreadCount > 0) {
                        binding.tvNotificationBadge.text = if (unreadCount > 99) "99+" else unreadCount.toString()
                        binding.tvNotificationBadge.visibility = View.VISIBLE
                    } else {
                        binding.tvNotificationBadge.visibility = View.GONE
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("MainActivity", "Error observing unread count", e)
            }
        }
    }

    private fun checkNotificationPermissionStatus() {
        val isEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled()
        binding.btnNotificationWarning.visibility = View.VISIBLE

        if (!isEnabled) {
            binding.btnNotificationWarning.setImageResource(R.drawable.ic_notifications_off)
            startBellAnimation()
        } else {
            binding.btnNotificationWarning.setImageResource(R.drawable.ic_notifications)
            stopBellAnimation()
        }
    }

    private fun startBellAnimation() {
        if (bellAnimationJob?.isActive == true) return
        bellAnimationJob = lifecycleScope.launch {
            while (true) {
                val animation = AnimationUtils.loadAnimation(this@MainActivity, R.anim.bell_swing)
                binding.btnNotificationWarning.startAnimation(animation)
                kotlinx.coroutines.delay(5000)
            }
        }
    }

    private fun stopBellAnimation() {
        bellAnimationJob?.cancel()
        binding.btnNotificationWarning.clearAnimation()
    }

    private fun showNotificationPermissionDialog(showDontShowAgain: Boolean = true) {
        if (notificationDialog?.isShowing == true) return

        val dialogView = layoutInflater.inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(this).setView(dialogView).create()
        notificationDialog = dialog
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Bildirim İzni Gerekli"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text =
            "Ödemelerinizi kaçırmamanız için bildirim göndermemize izin vermeniz önerilir. Ayarlardan bildirimleri açmak ister misiniz?"

        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_notifications_off)
        iconView.setColorFilter(android.graphics.Color.parseColor("#FF9800")) // Orange

        // Tekrar gösterme checkbox'ı
        val checkBox = dialogView.findViewById<com.google.android.material.checkbox.MaterialCheckBox>(R.id.cb_confirm_option)
        checkBox.visibility = if (showDontShowAgain) View.VISIBLE else View.GONE
        checkBox.text = "Bir daha gösterme"
        checkBox.isChecked = false

        val btnOk = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_yes)
        btnOk.text = "İzin Ver"
        btnOk.setOnClickListener {
            if (showDontShowAgain && checkBox.isChecked) {
                getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(Constants.KEY_HIDE_NOTIFICATION_PERMISSION_DIALOG, true).apply()
            }
            dialog.dismiss()
            val intent = Intent().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                } else {
                    action = "android.settings.APP_NOTIFICATION_SETTINGS"
                    putExtra("app_package", packageName)
                    putExtra("app_uid", applicationInfo.uid)
                }
            }
            startActivity(intent)
        }

        val btnNo = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_no)
        btnNo.text = "İptal"
        btnNo.setOnClickListener {
            if (showDontShowAgain && checkBox.isChecked) {
                getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(Constants.KEY_HIDE_NOTIFICATION_PERMISSION_DIALOG, true).apply()
            }
            dialog.dismiss()
        }

        dialog.show()
    }

    internal fun showArticleDialog(title: String, content: String) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(this).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = title
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = content
        dialogView.findViewById<ImageView>(R.id.iv_confirm_icon).setImageResource(R.drawable.ic_info_modern)

        val checkBox = dialogView.findViewById<com.google.android.material.checkbox.MaterialCheckBox>(R.id.cb_confirm_option)
        checkBox.visibility = View.GONE

        val btnOk = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_yes)
        btnOk.text = "Harika, Anladım"
        btnOk.setOnClickListener {
            dialog.dismiss()
        }

        val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_no)
        btnCancel.visibility = View.GONE

        dialog.show()
    }
}
















