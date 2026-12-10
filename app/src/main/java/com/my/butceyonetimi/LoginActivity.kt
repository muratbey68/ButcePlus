package com.my.butceyonetimi

import android.content.Context
import android.content.Intent
import android.os.Bundle

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.my.butceyonetimi.databinding.ActivityLoginBinding
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

@AndroidEntryPoint
class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private var auth: FirebaseAuth? = null
    private var loadingDialog: AlertDialog? = null

    @Inject
    lateinit var repository: PaymentRepository

    @Inject
    lateinit var syncManager: SyncManager

    private val googleSignInLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)!!
            val idToken = account.idToken ?: return@registerForActivityResult
            
            val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(Constants.KEY_USER_NAME, account.displayName)
                .putString(Constants.KEY_USER_PHOTO, account.photoUrl?.toString())
                .apply()

            firebaseAuthWithGoogle(idToken)
        } catch (e: ApiException) {
            AppLogger.e("Login", "Google sign in failed: ${e.statusCode}")
            if (e.statusCode != 12501) { // 12501: User cancelled
                val errorMsg = when (e.statusCode) {
                    10 -> "Giriş yapılamadı (Hata 10: SHA-1 imza uyuşmazlığı)"
                    7 -> "İnternet bağlantısı kurulamadı (Hata 7)"
                    else -> "Giriş yapılamadı: ${e.message}"
                }
                showLoginToast(errorMsg)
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



    override fun onCreate(savedInstanceState: Bundle?) {
        SettingsFragment.applyThemeToActivity(this)
        super.onCreate(savedInstanceState)

        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
            auth = FirebaseAuth.getInstance()
        } catch (e: Exception) {
            AppLogger.e("Login", "Firebase Init Error: ${e.message}")
        }

        if (auth?.currentUser != null) {
            startMainActivity()
        }

        binding.btnGoogleLogin.setOnClickListener {
            if (auth == null) {
                showLoginToast("Firebase ba\u015flat\u0131lamad\u0131. Dosyay\u0131 kontrol edin.")
            } else {
                signIn()
            }
        }

        binding.btnGuestLogin.setOnClickListener {
            showGuestWarningDialog()
        }
    }

    private fun showGuestWarningDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(this).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_confirm_title)
        val tvMessage = dialogView.findViewById<TextView>(R.id.tv_confirm_message)
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        
        val cvIconOuter = dialogView as? MaterialCardView
        val linearLayout = cvIconOuter?.getChildAt(0) as? ViewGroup
        val cvIconContainer = linearLayout?.getChildAt(0) as? MaterialCardView
        val ivIcon = cvIconContainer?.getChildAt(0) as? ImageView

        ivIcon?.setImageResource(R.drawable.ic_info_modern)
        ivIcon?.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#2196F3"))
        cvIconContainer?.setCardBackgroundColor(android.graphics.Color.parseColor("#E3F2FD"))

        tvTitle.text = "Misafir Oturumu Hakk\u0131nda"
        tvMessage.text = "Misafir olarak devam etti\u011finizde verileriniz bulut \u00fczerinde yedeklenmez. Uygulaman\u0131n silinmesi veya verilerin temizlenmesi durumunda t\u00fcm kay\u0131tlar\u0131n\u0131z kal\u0131c\u0131 olarak kaybolacakt\u0131r."

        btnYes.text = "Anlad\u0131m, Devam Et"
        btnYes.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#2196F3"))
        
        btnNo.text = "Vazge\u00e7 ve Oturum A\u00e7"

        btnYes.setOnClickListener {
            dialog.dismiss()
            performGuestLogin()
        }

        btnNo.setOnClickListener {
            dialog.dismiss()
            signIn()
        }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun performGuestLogin() {
        lifecycleScope.launch {
            // Hem payments hem incomes tablosunu temizle (Google hesabına ait veriler misafir modunda görünmesin)
            syncManager.clearAllLocalData()
            val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .remove(Constants.KEY_USER_NAME)
                .remove(Constants.KEY_USER_PHOTO)
                .remove(Constants.KEY_HOUSEHOLD_ID)
                .remove("is_admin")
                .remove("cached_member_map")
                .putBoolean(Constants.KEY_FIRST_LAUNCH_DONE, true)
                .apply()
            
            // Widget'ı temizle
            PaymentWidgetProvider.refreshWidget(this@LoginActivity)

            startMainActivity()
        }
    }

    private fun signIn() {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.default_web_client_id))
            .requestEmail()
            .requestProfile()
            .build()
        
        val googleSignInClient = GoogleSignIn.getClient(this, gso)
        
        // Mevcut hesap listesinin her zaman gelmesi için önce istemciden çıkış yapıyoruz
        googleSignInClient.signOut().addOnCompleteListener {
            googleSignInLauncher.launch(googleSignInClient.signInIntent)
        }
    }

    private fun firebaseAuthWithGoogle(idToken: String) {
        showLoadingDialog()
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth?.signInWithCredential(credential)
            ?.addOnCompleteListener(this) { task ->
                if (task.isSuccessful) {
                    AppLogger.d("Login", "Firebase Auth Success")
                    binding.btnGoogleLogin.isEnabled = false
                    binding.btnGuestLogin.isEnabled = false

                    lifecycleScope.launch {
                        try {
                            // Profil ve ayar güncelleme işlemlerini zaman aşımı ile sarmala (Max 5 saniye)
                            withTimeoutOrNull(5000) {
                                val profileJob = async { syncManager.updateCurrentUserProfile() }

                                // Ayarları Firestore'dan çek
                                val settingsJob = async {
                                    val user = auth?.currentUser
                                    if (user != null) {
                                        val doc = FirebaseFirestore.getInstance().collection(Constants.COLLECTION_USERS)
                                            .document(user.uid).get().await()
                                        if (doc.exists()) {
                                            val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                                            val editor = prefs.edit()

                                            val themeType = doc.getString("themeType")
                                            if (themeType != null) {
                                                editor.putString(Constants.KEY_THEME_TYPE, themeType)
                                            }

                                            val fontScale = doc.getDouble("fontScale")?.toFloat()
                                            if (fontScale != null) {
                                                editor.putFloat(Constants.KEY_FONT_SCALE, fontScale)
                                            }
                                            editor.apply()
                                        }
                                    }
                                }

                                profileJob.await()
                                settingsJob.await()
                            }
                        } catch (e: Exception) {
                            AppLogger.e("Login", "Error during login process", e)
                        } finally {
                            hideLoadingDialog()
                            // Ana ekrana geçişi her koşulda yap (zaman aşımı olsa bile)
                            startMainActivity()
                            syncManager.launchNotice {
                                syncManager.uploadAllLocalToCloud()
                                syncManager.downloadFromCloud()
                            }
                        }
                    }
                } else {
                    hideLoadingDialog()
                    AppLogger.e("Login", "Firebase Auth Failed: ${task.exception?.message}")
                    showLoginToast("Firebase ile oturum a\u00e7ma ba\u015far\u0131s\u0131z. L\u00fctfen tekrar deneyin.")
                }
            }
    }

    private fun showLoadingDialog() {
        if (loadingDialog?.isShowing == true) return

        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(this).setView(dialogView).setCancelable(false).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_confirm_title)
        val tvMessage = dialogView.findViewById<TextView>(R.id.tv_confirm_message)
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        val cvIconContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)

        // İkonu ve butonları gizle
        cvIconContainer.visibility = android.view.View.GONE
        btnYes.visibility = android.view.View.GONE
        btnNo.visibility = android.view.View.GONE

        // Metinleri ayarla
        tvTitle.text = "L\u00fctfen Bekleyin"
        tvTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
        tvTitle.paint.isFakeBoldText = true
        
        tvMessage.text = "Sizin i\u00e7in en iyi ayarlar yap\u0131larak\nuygulama haz\u0131r hale getiriliyor..."
        tvMessage.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)

        // Animasyonlu ProgressBar ve üzerine yeşil giriş logosu için FrameLayout oluştur
        val frameLayout = android.widget.FrameLayout(this)
        val frameParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        )
        frameParams.gravity = android.view.Gravity.CENTER
        frameParams.topMargin = (16 * resources.displayMetrics.density).toInt()
        frameParams.bottomMargin = (24 * resources.displayMetrics.density).toInt()
        frameLayout.layoutParams = frameParams

        // 1. Dönen Yükleme Barı
        val progressBar = android.widget.ProgressBar(this)
        progressBar.isIndeterminate = true
        val pbParams = android.widget.FrameLayout.LayoutParams(
            (64 * resources.displayMetrics.density).toInt(),
            (64 * resources.displayMetrics.density).toInt()
        )
        pbParams.gravity = android.view.Gravity.CENTER
        progressBar.layoutParams = pbParams

        // 2. Ortaya Eklenecek Yeşil Giriş Logosu (Örn: Giriş yapmış insan ikonu)
        val ivLogo = ImageView(this)
        ivLogo.setImageResource(R.drawable.ic_person)
        ivLogo.imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50")) // Yeşil
        val logoParams = android.widget.FrameLayout.LayoutParams(
            (28 * resources.displayMetrics.density).toInt(),
            (28 * resources.displayMetrics.density).toInt()
        )
        logoParams.gravity = android.view.Gravity.CENTER
        ivLogo.layoutParams = logoParams

        // Görünümleri hiyerarşiye ekle
        frameLayout.addView(progressBar)
        frameLayout.addView(ivLogo)

        val linearLayout = cvIconContainer.parent as android.widget.LinearLayout
        linearLayout.addView(frameLayout, 0)

        loadingDialog = dialog
        dialog.show()

        // Modern diyalog genişliği
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun hideLoadingDialog() {
        loadingDialog?.dismiss()
        loadingDialog = null
    }

    private fun startMainActivity() {
        val intent = Intent(this, MainActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
    }

    private fun showLoginToast(message: String, iconResId: Int = R.drawable.ic_launcher_foreground) {
        val themedContext = androidx.appcompat.view.ContextThemeWrapper(this, R.style.Theme_Zamanlayici)
        val toastView = LayoutInflater.from(themedContext).inflate(R.layout.toast_bottom_popup, null)

        val tvMessage = toastView.findViewById<TextView>(R.id.tv_popup_message)
        tvMessage.text = message
        // Giriş ekranı için daha küçük (14sp) ve normal ağırlıklı yazı tipi
        tvMessage.setTypeface(null, android.graphics.Typeface.NORMAL)
        
        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val fontScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)
        tvMessage.textSize = 14f * fontScale

        // Daha zarif görünüm için ikon ve köşe radüsünü ayarlıyoruz (16dp radius, 28dp icon)
        (toastView as? com.google.android.material.card.MaterialCardView)?.radius = 16f * resources.displayMetrics.density
        
        val ivIcon = toastView.findViewById<ImageView>(R.id.iv_popup_icon)
        val iconContainer = ivIcon.parent as? com.google.android.material.card.MaterialCardView
        iconContainer?.layoutParams?.let {
            it.width = (28 * resources.displayMetrics.density).toInt()
            it.height = (28 * resources.displayMetrics.density).toInt()
        }
        
        ivIcon.setImageResource(iconResId)

        Toast(this).apply {
            duration = Toast.LENGTH_LONG
            @Suppress("DEPRECATION")
            view = toastView
            setGravity(android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL, 0, (96 * resources.displayMetrics.density).toInt())
        }.show()
    }
}
