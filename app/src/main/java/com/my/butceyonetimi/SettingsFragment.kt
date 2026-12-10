package com.my.butceyonetimi

import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.toColorInt
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import com.my.butceyonetimi.databinding.FragmentSettingsBinding
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.*
import javax.inject.Inject

@AndroidEntryPoint
class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val sharedViewModel: SharedViewModel by activityViewModels()
    
    @Inject
    lateinit var repository: PaymentRepository

    @Inject
    lateinit var syncManager: SyncManager

    private lateinit var prefs: SharedPreferences
    private val currencies = arrayOf("TRY", "USD", "EUR", "GBP")
    private val days = (1..31).map { it.toString() }.toTypedArray()

    companion object {
        private const val KEY_DEMO_STEP = "demo_step"
        private const val KEY_DEMO_ORIGINAL_THEME = "demo_original_theme"

        fun applyTheme(context: Context) {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val themeType = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT) ?: Constants.THEME_LIGHT

            when (themeType) {
                Constants.THEME_LIGHT -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                Constants.THEME_DARK -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                Constants.THEME_YELLOW_LIGHT -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                Constants.THEME_YELLOW_DARK -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                Constants.THEME_SYSTEM -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
                else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
            }
        }

        /**
         * Sarı temalar için Activity üzerinde setTheme() çağrısı yapar.
         * Bu metot, super.onCreate()'den ÖNCE çağrılmalıdır.
         */
        fun applyThemeToActivity(activity: androidx.appcompat.app.AppCompatActivity) {
            val prefs = activity.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val themeType = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT) ?: Constants.THEME_LIGHT

            when (themeType) {
                Constants.THEME_LIGHT -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                Constants.THEME_DARK -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                Constants.THEME_YELLOW_LIGHT -> {
                    AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                    activity.setTheme(R.style.Theme_Zamanlayici_YellowLight)
                }
                Constants.THEME_YELLOW_DARK -> {
                    AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                    activity.setTheme(R.style.Theme_Zamanlayici_YellowDark)
                }
                Constants.THEME_SYSTEM -> {
                    AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
                    activity.setTheme(R.style.Theme_Zamanlayici_System)
                }
                else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
            }
            
            // Apply status bar color explicitly to ensure it's black for yellow themes
            applyStatusBarColor(activity, themeType)
        }

        fun applyStatusBarColor(activity: androidx.appcompat.app.AppCompatActivity, themeType: String) {
            val window = activity.window
            val windowInsetsController = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            
            when (themeType) {
                Constants.THEME_YELLOW_LIGHT, Constants.THEME_YELLOW_DARK -> {
                    window.statusBarColor = Color.parseColor("#FFEB3B") // yellow_primary
                    windowInsetsController.isAppearanceLightStatusBars = true // Siyah ikonlar
                }
                Constants.THEME_LIGHT -> {
                    window.statusBarColor = Color.parseColor("#00677D") // primary
                    windowInsetsController.isAppearanceLightStatusBars = false // Beyaz ikonlar
                }
                else -> {
                    window.statusBarColor = Color.BLACK
                    windowInsetsController.isAppearanceLightStatusBars = false
                }
            }
        }

        fun getDefaultCurrency(context: Context): String {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getString(Constants.KEY_DEFAULT_CURRENCY, "TRY") ?: "TRY"
        }
        
        fun areIconsModern(context: Context): Boolean = true
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

        setupThemeSelection()
        setupCurrencySpinner()
        setupPreferredDaySpinner()
        setupFontSizeSlider()
        setupWidgetSettings()
        setupVaultSettings()
        setupPreferredDayAuthority()
        setupDataManagement()
        loadCurrentSettings()
        checkAndShowDemo()
    }

    private fun setupPreferredDayAuthority() {
        viewLifecycleOwner.lifecycleScope.launch {
            val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            val isAdmin = syncManager.isAdmin()

            if (householdId != null && !isAdmin) {
                binding.spinnerPreferredDay.isEnabled = false
                binding.tvPreferredDayWarning.visibility = View.VISIBLE
            } else {
                binding.spinnerPreferredDay.isEnabled = true
                binding.tvPreferredDayWarning.visibility = View.GONE
            }
        }
    }

    private fun setupVaultSettings() {
        viewLifecycleOwner.lifecycleScope.launch {
            val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            val isAdmin = syncManager.isAdmin()
            val userId = syncManager.getUserId()
            
            if (householdId != null) {
                // Household logic
                val (enabled, enabledBy) = syncManager.getHouseholdAutoVaultConfig()
                
                // UI Güncelleme (dinleyiciyi geçici olarak kaldırarak)
                binding.switchAutoVaultTransfer.setOnCheckedChangeListener(null)
                binding.switchAutoVaultTransfer.isChecked = enabled
                
                if (isAdmin) {
                    // Çatışma yönetimi kontrolü
                    val isActiveByOther = enabled && enabledBy != null && enabledBy != userId
                    
                    if (isActiveByOther) {
                        // Başka bir yönetici aktif etmiş, bu yönetici değiştiremez
                        binding.switchAutoVaultTransfer.isEnabled = false
                        binding.switchAutoVaultTransfer.isChecked = false // Kullanıcı isteği: Diğer yöneticilerde kapalı görünmeli
                        binding.tvVaultTransferWarning.visibility = View.VISIBLE
                        
                        val members = syncManager.getHouseholdMembers()
                        val otherAdminName = members.find { it["uid"] == enabledBy }?.get("name") as? String ?: "Başka bir yönetici"
                        binding.tvVaultTransferWarning.text = getString(R.string.msg_auto_vault_other_admin_active, otherAdminName)
                    } else {
                        // Özellik kapalı veya bu yönetici aktif etmiş, kontrol bende
                        binding.switchAutoVaultTransfer.isEnabled = true
                        binding.tvVaultTransferWarning.visibility = View.GONE
                        
                        binding.switchAutoVaultTransfer.setOnCheckedChangeListener { _, isChecked ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                // Çift kontrol (db gecikmeleri için)
                                val (currentEnabled, currentEnabledBy) = syncManager.getHouseholdAutoVaultConfig()
                                if (currentEnabled && currentEnabledBy != null && currentEnabledBy != userId) {
                                    setupVaultSettings() // Arayüzü kilitlemek için yeniden yükle
                                    return@launch
                                }

                                val success = syncManager.setHouseholdAutoVaultConfig(isChecked)
                                if (!success) {
                                    binding.switchAutoVaultTransfer.isChecked = !isChecked
                                    context?.showCustomToast("Ayar güncellenemedi.")
                                } else {
                                    // Başarıyla güncellendiyse uyarı durumunu tazele
                                    setupVaultSettings()
                                }
                            }
                        }
                    }
                } else {
                    // Yönetici değil, sadece izleyebilir
                    binding.switchAutoVaultTransfer.isEnabled = false
                    binding.switchAutoVaultTransfer.isChecked = false // Kullanıcı isteği: Yetkisi olmayanda kapalı görünmeli
                    binding.tvVaultTransferWarning.visibility = View.VISIBLE
                    binding.tvVaultTransferWarning.text = getString(R.string.msg_auto_vault_no_permission)
                }
            } else {
                // ... (Bireysel mantık aynı kalıyor)
                binding.tvVaultTransferWarning.visibility = View.GONE
                binding.switchAutoVaultTransfer.isChecked = prefs.getBoolean(Constants.KEY_AUTO_VAULT_TRANSFER, true)
                binding.switchAutoVaultTransfer.setOnCheckedChangeListener { _, isChecked ->
                    prefs.edit().putBoolean(Constants.KEY_AUTO_VAULT_TRANSFER, isChecked).apply()
                    
                    val user = FirebaseAuth.getInstance().currentUser
                    if (user != null) {
                        FirebaseFirestore.getInstance().collection(Constants.COLLECTION_USERS)
                            .document(user.uid)
                            .set(mapOf(Constants.KEY_AUTO_VAULT_TRANSFER to isChecked), com.google.firebase.firestore.SetOptions.merge())
                    }
                }
            }
        }
    }

    private fun setupWidgetSettings() {
        binding.switchWidgetChart.isChecked = prefs.getBoolean(Constants.KEY_WIDGET_SHOW_CHART, true)
        binding.switchWidgetChart.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Constants.KEY_WIDGET_SHOW_CHART, isChecked).apply()
            
            // Cloud Sync to Firestore
            val user = FirebaseAuth.getInstance().currentUser
            if (user != null) {
                FirebaseFirestore.getInstance().collection(Constants.COLLECTION_USERS)
                    .document(user.uid)
                    .set(mapOf(Constants.KEY_WIDGET_SHOW_CHART to isChecked), com.google.firebase.firestore.SetOptions.merge())
            }

            triggerWidgetUpdate()
        }

        binding.switchWidgetShowVehicles.isChecked = prefs.getBoolean(Constants.KEY_WIDGET_SHOW_VEHICLES, false)
        binding.switchWidgetShowVehicles.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Constants.KEY_WIDGET_SHOW_VEHICLES, isChecked).apply()
            
            // Cloud Sync to Firestore
            val user = FirebaseAuth.getInstance().currentUser
            if (user != null) {
                FirebaseFirestore.getInstance().collection(Constants.COLLECTION_USERS)
                    .document(user.uid)
                    .set(mapOf(Constants.KEY_WIDGET_SHOW_VEHICLES to isChecked), com.google.firebase.firestore.SetOptions.merge())
            }
            
            triggerWidgetUpdate()
        }

        binding.switchEngagementNotifications.isChecked = prefs.getBoolean(Constants.KEY_ENGAGEMENT_NOTIFICATIONS_ENABLED, true)
        binding.switchEngagementNotifications.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean(Constants.KEY_ENGAGEMENT_NOTIFICATIONS_ENABLED, isChecked).apply()
        }
    }

    private fun triggerWidgetUpdate() {
        val intent = Intent(context, PaymentWidgetProvider::class.java).apply {
            action = android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE
        }
        val ids = android.appwidget.AppWidgetManager.getInstance(context)
            .getAppWidgetIds(android.content.ComponentName(requireContext(), PaymentWidgetProvider::class.java))
        intent.putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
        requireContext().sendBroadcast(intent)
    }

    private fun setupFontSizeSlider() {
        val currentScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)
        binding.sliderFontSize.value = currentScale
        
        binding.sliderFontSize.addOnChangeListener { slider, value, fromUser ->
            if (fromUser) {
                binding.tvFontPreview.textSize = 16f * value

                // Sürükleme anında ekrandaki bölüm başlıklarının da boyutunu canlı güncelle
                binding.tvSettingsTitle?.textSize = 24f * value
                binding.tvThemeTitle?.textSize = 14f * value
                binding.tvFontSizeTitle?.textSize = 14f * value
                binding.tvGeneralSettingsTitle?.textSize = 14f * value
            }
        }
        
        binding.sliderFontSize.addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: com.google.android.material.slider.Slider) {}

            override fun onStopTrackingTouch(slider: com.google.android.material.slider.Slider) {
                saveFontScale(slider.value)
            }
        })
        
        binding.tvFontPreview.textSize = 16f * currentScale
    }
    
    private fun saveFontScale(scale: Float) {
        val currentScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 0.70f)
        if (currentScale != scale) {
            prefs.edit().putFloat(Constants.KEY_FONT_SCALE, scale).apply()

            // Save to Firestore
            val user = FirebaseAuth.getInstance().currentUser
            if (user != null) {
                FirebaseFirestore.getInstance().collection(Constants.COLLECTION_USERS)
                    .document(user.uid)
                    .set(mapOf("fontScale" to scale), com.google.firebase.firestore.SetOptions.merge())
                    .addOnFailureListener {
                        // Create document if not exists or ignore
                    }
            }

            requireActivity().recreate()
        }
    }

    private fun checkAndShowDemo() {
        val showDemo = arguments?.getBoolean("SHOW_DEMO", false) ?: false
        val demoStep = prefs.getInt(KEY_DEMO_STEP, 0)

        if (!showDemo && demoStep == 0) return

        viewLifecycleOwner.lifecycleScope.launch {
            when (demoStep) {
                0 -> {
                    // Mevcut tema g\u00f6steriliyor - genel bilgi ver
                    val originalTheme = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT) ?: Constants.THEME_LIGHT
                    prefs.edit().putString(KEY_DEMO_ORIGINAL_THEME, originalTheme).commit()

                    delay(500)
                    if (_binding == null) return@launch
                    showDemoInfo("\uD83C\uDFA8 Farkl\u0131 temalar aras\u0131nda\nge\u00e7i\u015f yapabilirsiniz")
                    positionDemoInfoAbove(binding.layoutThemesContainer)
                    delay(3000)
                    if (_binding == null) return@launch

                    // Ad\u0131m ve temay\u0131 birlikte kaydet
                    applyDemoTheme(Constants.THEME_YELLOW_LIGHT, 1)
                }
                1 -> {
                    // Sar\u0131-A\u00e7\u0131k tema \u015fu anda aktif
                    delay(500)
                    if (_binding == null) return@launch
                    showDemoInfo("\u2600\ufe0f Sar\u0131-A\u00e7\u0131k tema uyguland\u0131")
                    positionDemoInfoAbove(binding.layoutThemesContainer)
                    delay(5000)
                    if (_binding == null) return@launch

                    applyDemoTheme(Constants.THEME_DARK, 2)
                }
                2 -> {
                    // Koyu tema \u015fu anda aktif
                    delay(500)
                    if (_binding == null) return@launch
                    showDemoInfo("\uD83C\uDF19 Koyu tema ile g\u00f6z\nyorgunlu\u011funu azalt\u0131n")
                    positionDemoInfoAbove(binding.layoutThemesContainer)
                    delay(5000)
                    if (_binding == null) return@launch

                    val originalTheme = prefs.getString(KEY_DEMO_ORIGINAL_THEME, Constants.THEME_LIGHT) ?: Constants.THEME_LIGHT
                    applyDemoTheme(originalTheme, 3)
                }
                3 -> {
                    // Tema demosu bitti, font demosuna ge\u00e7
                    prefs.edit()
                        .remove(KEY_DEMO_STEP)
                        .remove(KEY_DEMO_ORIGINAL_THEME)
                        .apply()

                    delay(500)
                    if (_binding == null) return@launch

                    showDemoInfo("\uD83D\uDCC4 Yaz\u0131 boyutunu istedi\u011finiz\ngibi ayarlayabilirsiniz")

                    val scrollView = binding.scrollViewSettings
                    val fontTarget = binding.tvFontSizeTitle
                    withContext(Dispatchers.Main) {
                        scrollView.smoothScrollTo(0, fontTarget.top - 32)
                    }
                    delay(600)
                    if (_binding == null) return@launch
                    positionDemoInfoAbove(binding.tvFontSizeTitle)
                    delay(400)

                    // Font slider'\u0131 kademeli olarak b\u00fcy\u00fct
                    val originalScale = binding.sliderFontSize.value
                    val targetUp = (1.2f).coerceAtMost(binding.sliderFontSize.valueTo)
                    val steps = ((targetUp - originalScale) / 0.1f).toInt()

                    for (i in 1..steps) {
                        delay(200)
                        if (_binding == null) return@launch
                        val rounded = (Math.round((originalScale + i * 0.1f).coerceAtMost(targetUp) * 10f)) / 10f
                        withContext(Dispatchers.Main) {
                            binding.sliderFontSize.value = rounded
                            binding.tvFontPreview.textSize = 16f * rounded
                            binding.tvSettingsTitle.textSize = 24f * rounded
                            binding.tvThemeTitle.textSize = 14f * rounded
                            binding.tvFontSizeTitle.textSize = 14f * rounded
                            binding.tvGeneralSettingsTitle.textSize = 14f * rounded
                        }
                    }

                    delay(500)

                    // Font slider'\u0131 kademeli olarak k\u00fc\u00e7\u00fclt
                    for (i in 1..steps) {
                        delay(200)
                        if (_binding == null) return@launch
                        val rounded = (Math.round((targetUp - i * 0.1f).coerceAtLeast(originalScale) * 10f)) / 10f
                        withContext(Dispatchers.Main) {
                            binding.sliderFontSize.value = rounded
                            binding.tvFontPreview.textSize = 16f * rounded
                            binding.tvSettingsTitle.textSize = 24f * rounded
                            binding.tvThemeTitle.textSize = 14f * rounded
                            binding.tvFontSizeTitle.textSize = 14f * rounded
                            binding.tvGeneralSettingsTitle.textSize = 14f * rounded
                        }
                    }

                    delay(800)
                    if (_binding == null) return@launch

                    // Gelirlerim ekran\u0131na ge\u00e7
                    showDemoInfo("\u2705 Ayarlar\u0131 ke\u015ffettiniz!")
                    delay(1500)
                    if (_binding == null) return@launch

                    binding.cardDemoInfo.animate().alpha(0f).setDuration(500).start()
                    binding.scrollViewSettings.animate()
                        .alpha(0f)
                        .setDuration(1000)
                        .withEndAction {
                            try {
                                val navOptions = NavOptions.Builder()
                                    .setEnterAnim(R.anim.fade_in)
                                    .setExitAnim(R.anim.fade_out)
                                    .setPopEnterAnim(R.anim.fade_in)
                                    .setPopExitAnim(R.anim.fade_out)
                                    .build()
                                findNavController().navigate(R.id.incomeFragment, null, navOptions)
                            } catch (e: Exception) {}
                        }.start()
                }
            }
        }
    }

    private fun applyDemoTheme(themeType: String, nextStep: Int) {
        prefs.edit()
            .putString(Constants.KEY_THEME_TYPE, themeType)
            .putInt(KEY_DEMO_STEP, nextStep)
            .commit()
        requireActivity().recreate()
    }

    private fun positionDemoInfoAbove(targetView: View) {
        binding.cardDemoInfo.post {
            val rootLocation = IntArray(2)
            (binding.root as View).getLocationOnScreen(rootLocation)

            val targetLocation = IntArray(2)
            targetView.getLocationOnScreen(targetLocation)

            val relativeTop = targetLocation[1] - rootLocation[1]

            val params = binding.cardDemoInfo.layoutParams as FrameLayout.LayoutParams
            params.gravity = android.view.Gravity.CENTER_HORIZONTAL
            params.topMargin = relativeTop.coerceAtLeast(4)
            binding.cardDemoInfo.layoutParams = params
        }
    }

    private fun showDemoInfo(text: String) {
        if (_binding == null) return
        binding.tvDemoInfo.text = text
        binding.cardDemoInfo.alpha = 0f
        binding.cardDemoInfo.visibility = View.VISIBLE
        binding.cardDemoInfo.animate()
            .alpha(1f)
            .setDuration(400)
            .start()
    }

    private fun setupDataManagement() {
        binding.cardDataManagement.setOnClickListener {
            showFirstConfirmationDialog()
        }
    }

    private fun showFirstConfirmationDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Veri S\u0131f\u0131rlama Haz\u0131rl\u0131\u011f\u0131"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Uygulama verilerini s\u0131f\u0131rlamak \u00fczeresiniz. Bu i\u015flem t\u00fcm \u00f6demelerinizi, gelirlerinizi ve aboneliklerinizi kapsar. E\u011fer bir aile grubuna \u00fcyeyseniz \u00fcyeli\u011finiz de sonland\u0131r\u0131lacakt\u0131r. \u0130lerlemek istiyor musunuz?"
        
        val wasRecentlyReset = prefs.getBoolean(Constants.KEY_POST_RESET_INFO, false)
        if (wasRecentlyReset) {
            val cvInfoNote = dialogView.findViewById<View>(R.id.cv_info_note)
            val tvInfoNote = dialogView.findViewById<TextView>(R.id.tv_info_note)
            if (cvInfoNote != null && tvInfoNote != null) {
                cvInfoNote.visibility = View.VISIBLE
                tvInfoNote.text = "Zaten k\u0131sa s\u00fcre \u00f6nce bir s\u0131f\u0131rlama yapt\u0131n\u0131z. \u015eu an verileriniz zaten temiz durumda."
            }
        }

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Anlad\u0131m, \u0130lerle"
        btnYes.setOnClickListener {
            dialog.dismiss()
            showSecondFinalConfirmationDialog()
        }
        
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showSecondFinalConfirmationDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Kritik Karar: Verileri Sil"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "BU \u0130\u015eLEM GER\u0130 ALINAMAZ! T\u00fcm verileriniz hem cihaz\u0131n\u0131zdan hem de bulut hesab\u0131n\u0131zdan kal\u0131c\u0131 olarak silinecektir. Onayl\u0131yor musunuz?"
        
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, Her \u015eeyi Kal\u0131c\u0131 Olarak Sil"
        
        btnYes.setOnClickListener {
            dialog.dismiss()
            resetAllData()
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun resetAllData() {
        lifecycleScope.launch {
            try {
                val user = FirebaseAuth.getInstance().currentUser
                if (user != null) {
                    val db = FirebaseFirestore.getInstance()
                    val userId = user.uid
                    
                    val userDoc = try { db.collection(Constants.COLLECTION_USERS).document(userId).get().await() } catch (e: Exception) { null }
                    val householdId = userDoc?.getString(Constants.KEY_HOUSEHOLD_ID)
                    
                    val pCollection = if (householdId != null) db.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).collection(Constants.COLLECTION_PAYMENTS) else db.collection(Constants.COLLECTION_USERS).document(userId).collection(Constants.COLLECTION_PAYMENTS)
                    val pSnapshot = pCollection.whereEqualTo("createdBy", userId).get().await()
                    for (doc in pSnapshot.documents) doc.reference.delete().await()

                    val iCollection = if (householdId != null) db.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).collection("incomes") else db.collection(Constants.COLLECTION_USERS).document(userId).collection("incomes")
                    val iSnapshot = iCollection.whereEqualTo("createdBy", userId).get().await()
                    for (doc in iSnapshot.documents) doc.reference.delete().await()

                    if (householdId != null) {
                        syncManager.leaveHousehold(true)
                    }
                }
                
                syncManager.clearAllLocalData()
                prefs.edit().putBoolean(Constants.KEY_POST_RESET_INFO, true).apply()
                
                if (isAdded) {
                    val bottomNav = requireActivity().findViewById<BottomNavigationView>(R.id.bottom_nav_view)
                    bottomNav?.selectedItemId = R.id.incomeFragment
                    delay(500)
                    showFinalSuccessDialog()
                }
                
            } catch (e: Exception) {
                AppLogger.e("SettingsFragment", "Reset error", e)
                if (isAdded) context.showCustomToast("Hata: ${e.message}")
            }
        }
    }

    private fun showFinalSuccessDialog() {
        if (!isAdded) return
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(false).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "S\u0131f\u0131rlama Tamamland\u0131"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "T\u00fcm yerel ve bulut verileriniz ba\u015far\u0131yla temizlendi. Uygulama fabrika ayarlar\u0131na d\u00f6nd\u00fcr\u00fcld\u00fc."
        
        val ivIcon = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        val cvIconContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)
        val btnOk = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        
        ivIcon.setImageResource(R.drawable.ic_info_modern)
        ivIcon.imageTintList = ColorStateList.valueOf("#4CAF50".toColorInt())
        cvIconContainer.setCardBackgroundColor(ColorStateList.valueOf("#E8F5E9".toColorInt()))
        
        btnOk.text = "Harika"
        btnOk.backgroundTintList = ColorStateList.valueOf("#4CAF50".toColorInt())
        btnCancel.visibility = View.GONE
        
        btnOk.setOnClickListener {
            dialog.dismiss()
            requireActivity().recreate()
        }
        
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun setupThemeSelection() {
        binding.layoutLightTheme.setOnClickListener { saveTheme(Constants.THEME_LIGHT) }
        binding.rbLight.setOnClickListener { saveTheme(Constants.THEME_LIGHT) }
        binding.layoutDarkTheme.setOnClickListener { saveTheme(Constants.THEME_DARK) }
        binding.rbDark.setOnClickListener { saveTheme(Constants.THEME_DARK) }
        binding.layoutYellowLightTheme.setOnClickListener { saveTheme(Constants.THEME_YELLOW_LIGHT) }
        binding.rbYellowLight.setOnClickListener { saveTheme(Constants.THEME_YELLOW_LIGHT) }
        binding.layoutYellowDarkTheme.setOnClickListener { saveTheme(Constants.THEME_YELLOW_DARK) }
        binding.rbYellowDark.setOnClickListener { saveTheme(Constants.THEME_YELLOW_DARK) }
        binding.layoutSystemTheme.setOnClickListener { saveTheme(Constants.THEME_SYSTEM) }
        binding.rbSystem.setOnClickListener { saveTheme(Constants.THEME_SYSTEM) }
    }

    private fun updateThemeUI(type: String) {
        binding.rbLight.isChecked = (type == Constants.THEME_LIGHT)
        binding.rbDark.isChecked = (type == Constants.THEME_DARK)
        binding.rbYellowLight.isChecked = (type == Constants.THEME_YELLOW_LIGHT)
        binding.rbYellowDark.isChecked = (type == Constants.THEME_YELLOW_DARK)
        binding.rbSystem.isChecked = (type == Constants.THEME_SYSTEM)
    }

    private fun setupCurrencySpinner() {
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, currencies)
        binding.spinnerDefaultCurrency.adapter = adapter
        
        binding.spinnerDefaultCurrency.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedCurrency = currencies[position]
                if (selectedCurrency != getDefaultCurrency(requireContext())) {
                    prefs.edit().putString(Constants.KEY_DEFAULT_CURRENCY, selectedCurrency).apply()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun setupPreferredDaySpinner() {
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, days)
        binding.spinnerPreferredDay.adapter = adapter

        binding.ivPreferredDayInfo.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("Maaş Günü Nedir?")
                .setMessage("Bütçe döneminizin hangi gün başlayacağını belirler. Örneğin 15'ini seçerseniz, bütçeniz her ayın 15'inden bir sonraki ayın 14'üne kadar hesaplanır.")
                .setPositiveButton("Anladım", null)
                .show()
        }

        binding.spinnerPreferredDay.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val selectedDay = days[position].toInt()
                if (selectedDay != sharedViewModel.preferredDay.value) {
                    sharedViewModel.setPreferredDay(selectedDay)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun loadCurrentSettings() {
        val themeType = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT) ?: Constants.THEME_LIGHT
        updateThemeUI(themeType)
        val defaultCurrency = prefs.getString(Constants.KEY_DEFAULT_CURRENCY, "TRY")
        val currencyIndex = currencies.indexOf(defaultCurrency).coerceAtLeast(0)
        binding.spinnerDefaultCurrency.setSelection(currencyIndex)

        val preferredDay = sharedViewModel.preferredDay.value ?: 1
        val dayIndex = (preferredDay - 1).coerceIn(0, days.size - 1)
        binding.spinnerPreferredDay.setSelection(dayIndex)
    }

     private fun saveTheme(themeType: String) {
         val currentTheme = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT) ?: Constants.THEME_LIGHT
         if (currentTheme != themeType) {
             // 1. SharedPreferences'e kaydet
             prefs.edit().putString(Constants.KEY_THEME_TYPE, themeType).apply()
             sharedViewModel.setThemeType(themeType)
             
             // Save to Firestore
             val user = FirebaseAuth.getInstance().currentUser
             if (user != null) {
                 FirebaseFirestore.getInstance().collection(Constants.COLLECTION_USERS)
                     .document(user.uid)
                     .set(mapOf("themeType" to themeType), com.google.firebase.firestore.SetOptions.merge())
                     .addOnFailureListener {
                         // Create document if not exists or ignore
                     }
             }

             // 2. UI'yı güncelle
             updateThemeUI(themeType)
             
             // 3. Tema ayarını uygula
             applyTheme(requireContext())
             
             // 4. Activity'i yenile (theme değişimi görünecek)
             requireActivity().recreate()
         }
     }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}


