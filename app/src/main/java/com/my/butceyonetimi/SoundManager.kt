package com.my.butceyonetimi

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.util.concurrent.atomic.AtomicBoolean

object SoundManager {
    private var soundPool: SoundPool? = null
    private var cashSoundId: Int = 0
    private var deleteSoundId: Int = 0
    private val isLoaded = AtomicBoolean(false)
    private val isDeleteLoaded = AtomicBoolean(false)

    fun init(context: Context) {
        if (soundPool != null) return

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        soundPool = SoundPool.Builder()
            .setMaxStreams(5)
            .setAudioAttributes(audioAttributes)
            .build()

        soundPool?.let { pool ->
            pool.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    if (sampleId == cashSoundId) {
                        isLoaded.set(true)
                        android.util.Log.d("SoundManager", "Kasa sesi başarıyla yüklendi.")
                    } else if (sampleId == deleteSoundId) {
                        isDeleteLoaded.set(true)
                        android.util.Log.d("SoundManager", "Silme sesi başarıyla yüklendi.")
                    }
                } else {
                    android.util.Log.e("SoundManager", "Ses yükleme hatası (ID: $sampleId): $status")
                }
            }
            
            // Kasa Sesi (Ekleme/Güncelleme)
            val cashResId = context.resources.getIdentifier("cash_register", "raw", context.packageName)
            if (cashResId != 0) {
                cashSoundId = pool.load(context, cashResId, 1)
            } else {
                android.util.Log.e("SoundManager", "cash_register.mp3 dosyası res/raw klasöründe bulunamadı!")
            }

            // Silme Sesi (Hilmi Efekti)
            val deleteResId = context.resources.getIdentifier("delete_sound", "raw", context.packageName)
            if (deleteResId != 0) {
                deleteSoundId = pool.load(context, deleteResId, 1)
            } else {
                android.util.Log.e("SoundManager", "delete_sound.mp3 dosyası res/raw klasöründe bulunamadı!")
            }
        }
    }

    private var lastPlayTime = 0L
    private var lastDeletePlayTime = 0L

    fun playCashSound() {
        val now = System.currentTimeMillis()
        if (now - lastPlayTime < 800) return
        lastPlayTime = now
        if (isLoaded.get() && cashSoundId != 0) {
            soundPool?.play(cashSoundId, 0.7f, 0.7f, 1, 0, 1.0f)
        }
    }

    fun playDeleteSound() {
        val now = System.currentTimeMillis()
        if (now - lastDeletePlayTime < 800) return
        lastDeletePlayTime = now
        if (isDeleteLoaded.get() && deleteSoundId != 0) {
            soundPool?.play(deleteSoundId, 0.8f, 0.8f, 1, 0, 1.0f)
        }
    }

    fun release() {
        soundPool?.release()
        soundPool = null
        isLoaded.set(false)
        isDeleteLoaded.set(false)
    }
}
