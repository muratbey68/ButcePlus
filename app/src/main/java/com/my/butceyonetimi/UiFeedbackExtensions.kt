package com.my.butceyonetimi

import android.view.Gravity
import android.view.LayoutInflater
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.view.ContextThemeWrapper
import android.view.inputmethod.InputMethodManager
import android.view.View
import android.os.Handler
import android.os.Looper

object ToastManager {
    private var lastToast: Toast? = null
    private val handler = Handler(Looper.getMainLooper())

    fun show(toast: Toast) {
        lastToast?.cancel()
        lastToast = toast
        toast.show()

        // 4 saniye sonra kapat (Toast.LENGTH_LONG ~3.5s olsa da garantiye alıyoruz)
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            lastToast?.cancel()
        }, 4000)
    }
}

@Suppress("DEPRECATION")
fun android.content.Context?.showCustomToast(
    message: String,
    iconResId: Int = R.drawable.ic_launcher_foreground,
    textSize: Float = 22f
) {
    if (this == null) return
    
    val themedContext = ContextThemeWrapper(this, R.style.Theme_Zamanlayici)
    val toastView = LayoutInflater.from(themedContext).inflate(R.layout.toast_bottom_popup, null)

    val tvMessage = toastView.findViewById<TextView>(R.id.tv_popup_message)
    tvMessage.text = message
    tvMessage.setTypeface(null, android.graphics.Typeface.BOLD)
    
    val prefs = getSharedPreferences(Constants.PREFS_NAME, android.content.Context.MODE_PRIVATE)
    val fontScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)
    tvMessage.textSize = textSize * fontScale

    toastView.findViewById<ImageView>(R.id.iv_popup_icon).setImageResource(iconResId)

    val customToast = Toast(this).apply {
        duration = Toast.LENGTH_LONG
        @Suppress("DEPRECATION")
        view = toastView
        setGravity(
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            0,
            (96 * resources.displayMetrics.density).toInt()
        )
    }
    
    ToastManager.show(customToast)
}

/**
 * Klavyeyi kapatmak için kullanılan extension fonksiyon.
 */
fun View.hideKeyboard() {
    val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager
    imm.hideSoftInputFromWindow(windowToken, 0)
}
