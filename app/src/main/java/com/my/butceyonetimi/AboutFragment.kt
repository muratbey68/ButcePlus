package com.my.butceyonetimi

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.my.butceyonetimi.databinding.FragmentAboutBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class AboutFragment : Fragment() {

    private var _binding: FragmentAboutBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAboutBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.layoutContactEmail.setOnClickListener {
            sendEmail()
        }

        binding.btnCheckUpdates.setOnClickListener {
            checkForUpdates()
        }
    }

    private fun checkForUpdates() {
        requireContext().showCustomToast("Güncellemeler kontrol ediliyor...")
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val url = java.net.URL("https://api.github.com/repos/muratbey68/ButcePlus/releases/latest")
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
                    val tagNameTag = "\"tag_name\":\""
                    val startIndex = jsonStr.indexOf(tagNameTag)
                    if (startIndex != -1) {
                        val endIndex = jsonStr.indexOf("\"", startIndex + tagNameTag.length)
                        if (endIndex != -1) {
                            val latestVersion = jsonStr.substring(startIndex + tagNameTag.length, endIndex)
                            val currentVersion = try {
                                requireContext().packageManager.getPackageInfo(requireContext().packageName, 0).versionName ?: "1.0.0"
                            } catch (e: Exception) { "1.0.0" }

                            withContext(Dispatchers.Main) {
                                if (latestVersion.replace("v", "") != currentVersion.replace("v", "")) {
                                    androidx.appcompat.app.AlertDialog.Builder(requireContext())
                                        .setTitle("Yeni Güncelleme Bulundu ($latestVersion)")
                                        .setMessage("Bütçe Plus uygulamasının yeni bir sürümü yayınlandı. İndirmek ister misiniz?")
                                        .setPositiveButton("İndir") { _, _ ->
                                            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/muratbey68/ButcePlus/releases/latest"))
                                            startActivity(browserIntent)
                                        }
                                        .setNegativeButton("İptal", null)
                                        .show()
                                } else {
                                    requireContext().showCustomToast("Uygulamanız güncel! ($currentVersion)")
                                }
                            }
                            return@launch
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    requireContext().showCustomToast("Güncelleme bulunamadı veya internet bağlantısı yok.")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    requireContext().showCustomToast("Güncelleme kontrol edilemedi.")
                }
            }
        }
    }

    private fun sendEmail() {
        val email = "murat.ymsk@gmail.com"
        val subject = "Bütçe Plus Uygulaması - Hata Bildirimi / Öneri"
        
        val appVersion = try {
            val pInfo = requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)
            pInfo.versionName
        } catch (e: Exception) {
            "Bilinmiyor"
        }

        val body = """
            
            --- Teknik Bilgiler ---
            Cihaz Markası: ${Build.MANUFACTURER}
            Cihaz Modeli: ${Build.MODEL}
            Android Sürümü: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})
            Uygulama Versiyonu: $appVersion
            -----------------------
            
            Lütfen mesajınızı buraya yazın:
            
        """.trimIndent()

        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }

        try {
            startActivity(Intent.createChooser(intent, "E-posta Uygulaması Seçin"))
        } catch (e: Exception) {
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
