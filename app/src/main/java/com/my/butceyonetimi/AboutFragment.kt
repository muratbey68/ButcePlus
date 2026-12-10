package com.my.butceyonetimi

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.my.butceyonetimi.databinding.FragmentAboutBinding
import dagger.hilt.android.AndroidEntryPoint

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
    }

    private fun sendEmail() {
        val email = "murat.ymsk@gmail.com"
        val subject = "Zamanlay\u0131c\u0131 Uygulamas\u0131 - Hata Bildirimi / \u00d6neri"
        
        val appVersion = try {
            val pInfo = requireContext().packageManager.getPackageInfo(requireContext().packageName, 0)
            pInfo.versionName
        } catch (e: Exception) {
            "Bilinmiyor"
        }

        val body = """
            
            --- Teknik Bilgiler ---
            Cihaz Markas\u0131: ${Build.MANUFACTURER}
            Cihaz Modeli: ${Build.MODEL}
            Android S\u00fcr\u00fcm\u00fc: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})
            Uygulama Versiyonu: $appVersion
            -----------------------
            
            L\u00fctfen mesaj\u0131n\u0131z\u0131 buraya yaz\u0131n:
            
        """.trimIndent()

        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }

        try {
            startActivity(Intent.createChooser(intent, "E-posta Uygulamas\u0131 Se\u00e7in"))
        } catch (e: Exception) {
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

