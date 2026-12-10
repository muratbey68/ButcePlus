package com.my.butceyonetimi

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CurrencyService @Inject constructor(
    private val tcmbService: TcmbService,
    private val okHttpClient: OkHttpClient,
    @ApplicationContext private val context: Context
) {
    private val sharedPrefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun getExchangeRates(): Map<String, Double> = withContext(Dispatchers.IO) {
        // Mevcut kurları önbellekten alarak başla, böylece yeni istek başarısız olsa bile verisiz kalmayız
        val rates = getRatesFromCache().toMutableMap()
        
        // 1. TCMB'den Döviz Kurlarını Çek
        try {
            val response = tcmbService.getExchangeRates()
            response.currencyList?.forEach { currency ->
                val code = (if (!currency.currencyCode.isNullOrBlank()) currency.currencyCode else currency.kod)?.trim()?.uppercase()
                val rateStr = currency.forexSelling ?: currency.forexBuying ?: currency.banknoteSelling ?: "0"
                val rate = rateStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                
                if (code != null && rate > 0) {
                    when (code) {
                        "USD" -> rates["USD"] = rate
                        "EUR" -> rates["EUR"] = rate
                        "GBP" -> rates["GBP"] = rate
                    }
                }
            }
            AppLogger.d("CurrencyService", "TCMB kurları başarıyla işlendi.")
        } catch (e: Exception) {
            AppLogger.e("CurrencyService", "TCMB hatası: ${e.message}")
        }

        // 2. Altın ve Gümüş Fiyatlarını Çek (Truncgil API v3)
        try {
            val request = Request.Builder()
                .url("https://finans.truncgil.com/v3/today.json")
                .build()
            
            okHttpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val jsonData = response.body?.string()
                    if (jsonData != null) {
                        val jsonObject = org.json.JSONObject(jsonData)
                        
                        fun parseVal(objName: String): Double {
                            val obj = jsonObject.optJSONObject(objName) ?: return 0.0
                            val valueStr = obj.optString("Alış", obj.optString("Buying", "0"))
                            
                            // Para birimi simgelerini ve boşlukları temizle
                            val clean = valueStr.replace("$", "").replace("₺", "").trim()
                            if (clean.isEmpty()) return 0.0
                            
                            // Sayısal formatı parse et (Virgül ve Nokta karmaşasını çöz)
                            return if (clean.contains(".") && clean.contains(",")) {
                                // Örn: 1.234,56 -> 1234.56
                                clean.replace(".", "").replace(",", ".").toDoubleOrNull() ?: 0.0
                            } else if (clean.contains(",")) {
                                // Örn: 1234,56 -> 1234.56
                                clean.replace(",", ".").toDoubleOrNull() ?: 0.0
                            } else {
                                // Örn: 1234.56
                                clean.toDoubleOrNull() ?: 0.0
                            }
                        }

                        val onsGold = parseVal("ons")
                        val gramGoldDirect = parseVal("gram-altin")
                        val gramSilverDirect = parseVal("gumus")
                        val usdFromApi = parseVal("USD")
                        
                        // USD kurunu belirle (TCMB gelmediyse API'den al)
                        val usdRate = if ((rates["USD"] ?: 0.0) <= 0.0) usdFromApi else rates["USD"]!!
                        if (usdRate > 0) rates["USD"] = usdRate

                        // Altın Verilerini İşle
                        if (onsGold > 0) {
                            rates["XAU"] = onsGold
                            if (usdRate > 0) {
                                // Ons üzerinden Gram TL hesapla (daha hassas)
                                rates["GOLD"] = (onsGold / 31.1034768) * usdRate
                            } else if (gramGoldDirect > 0) {
                                rates["GOLD"] = gramGoldDirect
                            }
                        } else if (gramGoldDirect > 0) {
                            rates["GOLD"] = gramGoldDirect
                        }

                        // Diğer Altın Türleri
                        val goldTypes = mapOf(
                            "ceyrek-altin" to "CEYREK_ALTIN",
                            "yarim-altin" to "YARIM_ALTIN",
                            "tam-altin" to "TAM_ALTIN",
                            "cumhuriyet-altini" to "CUMHURIYET_ALTIN"
                        )
                        goldTypes.forEach { (apiKey, internalKey) ->
                            val value = parseVal(apiKey)
                            if (value > 0) {
                                rates[internalKey] = value
                            }
                        }
                        
                        // Gümüş Verilerini İşle
                        if (gramSilverDirect > 0) {
                            rates["SILVER"] = gramSilverDirect
                            if (usdRate > 0) {
                                // Gram TL üzerinden Ons USD hesapla (UI'da gösterim için)
                                rates["XAG"] = (gramSilverDirect / usdRate) * 31.1034768
                            }
                        }

                        AppLogger.d("CurrencyService", "Altın/Gümüş kurları güncellendi. GOLD: ${rates["GOLD"]}")
                    }
                } else {
                    AppLogger.e("CurrencyService", "API Yanıt Vermedi: ${response.code}")
                }
            }
        } catch (e: Exception) {
            AppLogger.e("CurrencyService", "Altın çekme hatası: ${e.message}")
        }

        if (rates.isNotEmpty()) {
            saveRatesToCache(rates)
        }
        rates
    }

    private fun saveRatesToCache(rates: Map<String, Double>) {
        sharedPrefs.edit().apply {
            rates.forEach { (code, rate) ->
                putFloat("rate_$code", rate.toFloat())
            }
            putLong("last_update", System.currentTimeMillis())
            apply()
        }
    }

    private fun getRatesFromCache(): Map<String, Double> {
        val rates = mutableMapOf<String, Double>()
        val allPrefs = sharedPrefs.all
        allPrefs.forEach { (key, value) ->
            if (key.startsWith("rate_") && value is Float) {
                val code = key.substringAfter("rate_")
                rates[code] = value.toDouble()
            }
        }
        return rates
    }
}
