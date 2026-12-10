package com.my.butceyonetimi

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import java.util.concurrent.ConcurrentHashMap

object UserColorManager {
    // Renkleri String yerine Int olarak tutarak parse işlemini bir kez yapıyoruz
    private val colorPaletteInt = intArrayOf(
        Color.parseColor("#42A5F5"), // Soft Blue
        Color.parseColor("#EC407A"), // Soft Pink
        Color.parseColor("#66BB6A"), // Soft Green
        Color.parseColor("#FFA726"), // Soft Orange
        Color.parseColor("#AB47BC"), // Soft Purple
        Color.parseColor("#26C6DA"), // Soft Cyan
        Color.parseColor("#8D6E63"), // Soft Brown
        Color.parseColor("#78909C"), // Soft Blue Grey
        Color.parseColor("#FF7043"), // Soft Deep Orange
        Color.parseColor("#7E57C2"), // Soft Deep Purple
        Color.parseColor("#5C6BC0"), // Soft Indigo
        Color.parseColor("#9CCC65")  // Soft Light Green
    )

    private val defaultGrey = Color.parseColor("#9E9E9E")
    private val darkBg = Color.parseColor("#333333")
    private val lightCardBase = Color.parseColor("#F3F7FA")
    private val lightCardNeutral = Color.parseColor("#EAF0F4")

    // Hesaplanan arka plan renklerini önbelleğe alıyoruz (Hız için kritik)
    private val backgroundColorCache = ConcurrentHashMap<String, Int>()

    fun getUserColor(userId: String?): Int {
        if (userId.isNullOrEmpty()) return defaultGrey
        val index = Math.abs(userId.hashCode()) % colorPaletteInt.size
        return colorPaletteInt[index]
    }

    fun getUserBackgroundColor(userId: String?, isDarkMode: Boolean, themeType: String? = null): Int {
        val safeId = userId ?: "default"
        val safeTheme = themeType ?: (if (isDarkMode) Constants.THEME_DARK else Constants.THEME_LIGHT)
        val cacheKey = "${safeId}_${safeTheme}"
        
        // Eğer bu renk daha önce hesaplandıysa, doğrudan önbellekten döndür
        return backgroundColorCache.getOrPut(cacheKey) {
            if (userId.isNullOrEmpty()) {
                when (safeTheme) {
                    Constants.THEME_YELLOW_DARK -> darkBg
                    Constants.THEME_YELLOW_LIGHT -> Color.parseColor("#FFFDE7")
                    Constants.THEME_LIGHT -> lightCardBase
                    else -> if (isDarkMode) darkBg else Color.WHITE
                }
            } else {
                val baseColor = getUserColor(userId)
                when (safeTheme) {
                    Constants.THEME_YELLOW_DARK -> {
                        // Koyu sarı temada koyu temayı referans alarak düzenliyoruz
                        ColorUtils.blendARGB(baseColor, darkBg, 0.78f)
                    }
                    Constants.THEME_YELLOW_LIGHT -> {
                        // Açık tema, sarı açık tema kart arka planını referans alır
                        ColorUtils.blendARGB(baseColor, Color.WHITE, 0.78f)
                    }
                    Constants.THEME_LIGHT -> {
                        val softened = ColorUtils.blendARGB(baseColor, lightCardBase, 0.86f)
                        ColorUtils.blendARGB(softened, lightCardNeutral, 0.22f)
                    }
                    else -> {
                        if (isDarkMode) {
                            ColorUtils.blendARGB(baseColor, darkBg, 0.78f)
                        } else {
                            ColorUtils.blendARGB(baseColor, Color.WHITE, 0.82f)
                        }
                    }
                }
            }
        }
    }
    
    fun clearCache() {
        backgroundColorCache.clear()
    }

    fun isDarkTheme(themeType: String?, isSystemDarkMode: Boolean): Boolean {
        return when (themeType) {
            Constants.THEME_DARK, Constants.THEME_YELLOW_DARK -> true
            Constants.THEME_LIGHT, Constants.THEME_YELLOW_LIGHT -> false
            else -> isSystemDarkMode
        }
    }
}
