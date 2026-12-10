package com.my.butceyonetimi

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.NavHostFragment
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.my.butceyonetimi.databinding.LayoutNotificationDropdownBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class NotificationDropDownDialog : DialogFragment() {

    private var _binding: LayoutNotificationDropdownBinding? = null
    private val binding get() = _binding!!
    private val viewModel: NotificationViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NORMAL, android.R.style.Theme_Material_Light_Dialog)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = LayoutNotificationDropdownBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Açıldığında tüm okunmamış bildirimleri okundu olarak işaretle (zil üzerindeki kırmızı sayacı sıfırla)
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val db = PaymentDatabase.getDatabase(requireContext())
                db.notificationDao().markAllAsRead()
            } catch (e: Exception) {
                AppLogger.e("NotificationDropDown", "Error marking all read", e)
            }
        }

        val adapter = NotificationAdapter(
            onItemClick = { notification ->
                val activity = requireActivity() as? MainActivity
                val isMonthlyComp = notification.type == "MONTHLY_COMPARISON" || notification.title.contains("Analizi", true) || notification.title.contains("İlerleme", true) || notification.title.contains("Raporu", true)
                if (isMonthlyComp) {
                    val navHostFragment = activity?.supportFragmentManager?.findFragmentById(R.id.nav_host_fragment) as? NavHostFragment
                    val navController = navHostFragment?.navController
                    if (navController?.currentDestination?.id != R.id.monthlyComparisonFragment) {
                        navController?.navigate(R.id.monthlyComparisonFragment)
                    }
                } else if (notification.isEducational) {
                    val rawContent = notification.articleContent.takeIf { !it.isNullOrEmpty() } ?: notification.message
                    val contentToShow = getFullArticleContent(notification.title, rawContent)
                    activity?.showArticleDialog(notification.title, contentToShow)
                } else {
                    val intent = Intent().apply {
                        putExtra("is_family_notification", true)
                        putExtra("notification_message", notification.message)
                        putExtra("remoteId", notification.remoteId)
                        putExtra("body", notification.message)
                    }
                    activity?.showNotificationDetailDialog(intent)
                }
                dismiss()
            }
        )

        binding.rvNotificationsDropdown.layoutManager = LinearLayoutManager(requireContext())
        binding.rvNotificationsDropdown.adapter = adapter

        val itemTouchHelperCallback = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT) {
            override fun onMove(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.adapterPosition
                val item = adapter.currentList.getOrNull(position) ?: return
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val db = PaymentDatabase.getDatabase(requireContext())
                    db.notificationDao().delete(item)
                }
                requireContext().showCustomToast("Bildirim silindi.")
            }

            override fun onChildDraw(
                c: android.graphics.Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val itemView = viewHolder.itemView
                val paint = android.graphics.Paint()
                
                if (dX < 0) {
                    paint.color = android.graphics.Color.parseColor("#F44336")
                    c.drawRect(
                        itemView.right.toFloat() + dX,
                        itemView.top.toFloat(),
                        itemView.right.toFloat(),
                        itemView.bottom.toFloat(),
                        paint
                    )
                    paint.color = android.graphics.Color.WHITE
                    paint.textSize = 42f
                    paint.isAntiAlias = true
                    val text = "Sil"
                    val textWidth = paint.measureText(text)
                    c.drawText(
                        text,
                        itemView.right - textWidth - 60f,
                        itemView.top + (itemView.height / 2) + 15f,
                        paint
                    )
                }
                super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
            }
        }
        ItemTouchHelper(itemTouchHelperCallback).attachToRecyclerView(binding.rvNotificationsDropdown)

        viewModel.allNotifications.observe(viewLifecycleOwner) { list ->
            adapter.submitList(list)
            binding.tvEmptyDropdown.visibility = if (list.isNullOrEmpty()) View.VISIBLE else View.GONE
        }

        binding.btnMarkAllRead.setOnClickListener {
            if (adapter.currentList.isNullOrEmpty()) {
                requireContext().showCustomToast("Bildirim bulunamadığı için bu işlem yapılamaz.")
                return@setOnClickListener
            }

            val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
            val dialog = android.app.AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

            dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Tümünü Okundu İşaretle"
            dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Tüm bildirimleri okundu olarak işaretlemek istiyor musunuz?"
            val ivIcon = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
            ivIcon.setImageResource(R.drawable.ic_check_all_modern)
            ivIcon.setColorFilter(android.graphics.Color.parseColor("#4CAF50"))
            dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(android.graphics.Color.parseColor("#E8F5E9"))

            val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
            btnYes.text = "Evet, İşaretle"
            btnYes.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50"))
            btnYes.setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val db = PaymentDatabase.getDatabase(requireContext())
                    db.notificationDao().markAllAsRead()
                }
                requireContext().showCustomToast("Tüm bildirimler okundu olarak işaretlendi.")
                dialog.dismiss()
            }

            val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
            btnNo.text = "Vazgeç"
            btnNo.setOnClickListener { dialog.dismiss() }

            dialog.show()
        }

        binding.btnDeleteAll.setOnClickListener {
            if (adapter.currentList.isNullOrEmpty()) {
                requireContext().showCustomToast("Bildirim bulunamadığı için bu işlem yapılamaz.")
                return@setOnClickListener
            }

            val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
            val dialog = android.app.AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

            dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Tümünü Sil"
            dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Tüm bildirimleri kalıcı olarak silmek istediğinizden emin misiniz? Bu işlem geri alınamaz."
            val ivIcon = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
            ivIcon.setImageResource(R.drawable.ic_delete)
            ivIcon.setColorFilter(android.graphics.Color.parseColor("#F44336"))
            dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(android.graphics.Color.parseColor("#FFEBEE"))

            val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
            btnYes.text = "Evet, Tümünü Sil"
            btnYes.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#F44336"))
            btnYes.setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val db = PaymentDatabase.getDatabase(requireContext())
                    db.notificationDao().deleteAll()
                }
                requireContext().showCustomToast("Tüm bildirimler silindi.")
                dialog.dismiss()
            }

            val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
            btnNo.text = "Vazgeç"
            btnNo.setOnClickListener { dialog.dismiss() }

            dialog.show()
        }

        binding.btnCloseDropdown.setOnClickListener {
            dismiss()
        }
    }

    private fun getFullArticleContent(title: String, defaultMessage: String): String {
        return when {
            title.contains("MTV", true) -> "• MTV Nedir ve Ne Zaman Ödenir?\nMotorlu Taşıtlar Vergisi, karayollarında hareket eden motorlu taşıtlar için her yıl ödenen vergidir. Ödemeler iki eşit taksit halinde yapılır:\n- 1. Taksit: Ocak ayı sonuna kadar\n- 2. Taksit: Temmuz ayı sonuna kadar\n\n• Nasıl Ödeyebilirsiniz?\n1. GİB (gib.gov.tr) üzerinden dijital vergi dairesi ile kredi veya banka kartıyla kolayca ödeme yapabilirsiniz.\n2. Anlaşmalı bankaların mobil bankacılık uygulamalarından (Ödemeler -> Vergi Ödemeleri) hızlıca gerçekleştirebilirsiniz."
            title.contains("Lastik", true) -> "• 7°C Kuralı Nedir?\nHava sıcaklıkları 7°C'nin altına düştüğünde yaz lastiklerinin hamuru sertleşir ve yol tutuşu düşer. Kış lastikleri soğuk ve karlı havalarda fren mesafesini %40'a varan oranlarda kısalttığı gibi sürüş güvenliğini artırır.\n\n• Yaz Lastiklerine Geçiş:\nHavalar kalıcı olarak 7°C üzerine çıktığında yaz lastiklerine geçilmeli, böylece yakıt tüketimi ve lastik aşınması optimize edilmelidir."
            title.contains("Yağ", true) -> "• Motor Yağı Neden Değiştirilmeli?\nMotor yağı zamanla özelliğini kaybeder, partikül tutar ve motor içindeki sürtünmeyi artırır. Periyodik olarak (genellikle yılda bir veya 10.000 - 15.000 km'de bir) değiştirilmelidir.\n\n• Sentetik mi Mineral mi?\nModern araçlar için üretici onaylı tam sentetik yağlar, yüksek ısıya dayanıklılık ve üstün motor koruması sağlar."
            title.contains("Yakıt", true) -> "• Yakıt Tasarrufu İçin Altın Kurallar:\n1. Lastik Basınçları: Düşük lastik basıncı sürtünmeyi artırarak yakıt tüketimini %5-10 oranında artırır. Lastiklerinizi ayda bir kontrol edin.\n2. Ani Hızlanma ve Frenleme: Yumuşak sürüş tarzı yakıt ekonomisi sağlar.\n3. Rölantide Bekleme: Uzun duraklamalarda motoru kapatmak gereksiz yakıt harcanmasını önler.\n4. Gereksiz Yük: Bagajdaki fazla ağırlıkları azaltmak tüketimi düşürür."
            title.contains("Bakım", true) -> "• Neler Değişmeli?\nPeriyodik bakımda motor yağı, yağ filtresi, hava filtresi, polen filtresi ve yakıt filtresi yenilenir. Ayrıca fren sistemi ve süspansiyonlar kontrol edilir.\n\n• Bütçe Plus Takibi:\nAracınızın bakım tarihlerini ve masraflarını Bütçe Plus uygulamasının Araç Yönetimi bölümünden takip ederek hiçbir bakımı kaçırmayın."
            title.contains("Bütçe", true) -> "• Bütçenizi Üçe Bölün:\n- %50 İhtiyaçlar: Kira, faturalar, market ve temel giderler.\n- %30 İstekler: Eğlence, dışarıda yemek, hobiler.\n- %20 Tasarruf: Birikim kasasına aktarılan tutarlar ve borç ödemeleri.\n\n• Bütçe Plus İpucu:\nGelir ve giderlerinizi düzenli kaydederek bütçe açıklarını önceden fark edebilirsiniz."
            title.contains("Kredi", true) -> "• Altın Kurallar:\n1. Asgari Ödeme Tuzağı: Kredi kartı borcunun sadece asgari tutarını ödemek faiz yükünü katlar. Mümkün olduğunca ekstrenin tamamını ödeyin.\n2. Kredi Maliyetleri: Kredi çekerken faiz oranı kadar toplam maliyete odaklanın.\n3. Planlı Taksitlendirme: Taksitli alışverişlerin gelecekteki aylık bütçenizi nasıl etkileceğini önceden hesaplayın."
            title.contains("Abonelik", true) -> "• Abonelikleri Gözden Geçirin:\nKullandığınız dijital platformlar, dergiler ve üyelikleri düzenli olarak kontrol edin.\n\n• Bütçe Plus Abonelikler:\nUygulamamızın Abonelikler bölümünden yaklaşan ödemeleri takip edin ve kullanmadığınız abonelikleri iptal ederek tasarruf sağlayın."
            title.contains("Acil", true) -> "• Ne Kadar Biriktirmelisiniz?\nUzmanlar, olası beklenmedik durumlara karşı en az 3 ila 6 aylık temel giderinizi acil durum fonu olarak ayırmanızı önerir.\n\n• Nasıl Başlamalı?\nKüçük miktarlarla düzenli birikim yaparak Bütçe Plus tasarruf kasasında biriktirebilirsiniz."
            else -> defaultMessage
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            val params = window.attributes
            params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            params.width = ViewGroup.LayoutParams.MATCH_PARENT
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT
            params.y = 100
            window.attributes = params
            window.setBackgroundDrawableResource(android.R.color.transparent)
            window.setWindowAnimations(android.R.style.Animation_Dialog)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
