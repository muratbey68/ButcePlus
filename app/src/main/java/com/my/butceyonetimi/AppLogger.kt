package com.my.butceyonetimi

import android.content.Context
import android.util.Log
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Uygulama genelinde log yönetimini sağlayan yardımcı nesne.
 * Dosya yazma özelliği (CPU ve Depolama tasarrufu için) kaldırıldı.
 */
object AppLogger {

    private const val GLOBAL_TAG = "ZamanlayiciApp"

    fun init(context: Context) {
        // Dosya loglama kaldırıldı, işlemci ve depolama yormaz.
    }

    fun d(tag: String, message: String) {
        // Sadece hata ayıklama modunda konsola yazdırır, dosyaya yazmaz.
        if (BuildConfig.DEBUG) {
            Log.d("$GLOBAL_TAG:$tag", message)
        }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) {
            Log.e("$GLOBAL_TAG:$tag", message, throwable)
        } else {
            // Log dosyası yerine sadece kritik hataları Crashlytics'e gönderir (bulut tabanlı)
            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.log("$tag: $message")
            throwable?.let { crashlytics.recordException(it) }
        }
    }

    fun i(tag: String, message: String) {
        if (BuildConfig.DEBUG) {
            Log.i("$GLOBAL_TAG:$tag", message)
        }
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) {
            Log.w("$GLOBAL_TAG:$tag", message, throwable)
        }
    }
}
