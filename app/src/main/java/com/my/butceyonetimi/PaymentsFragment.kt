package com.my.butceyonetimi

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.toColorInt
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.my.butceyonetimi.databinding.FragmentPaymentsBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.tabs.TabLayoutMediator
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

@AndroidEntryPoint
class PaymentsFragment : Fragment() {

    private var _binding: FragmentPaymentsBinding? = null
    private val binding get() = _binding!!
    private val paymentViewModel: PaymentViewModel by activityViewModels()
    private val incomeViewModel: IncomeViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private var mediator: TabLayoutMediator? = null

    private val selectionBackCallback by lazy {
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                clearSelection()
            }
        }
    }

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            val mode = when(position) {
                0 -> FilterMode.PERSONAL
                1 -> FilterMode.HOUSEHOLD
                else -> FilterMode.ALL
            }
            paymentViewModel.setFilterMode(mode)

            // Sync selection UI when page changes
            getVisibleFragment()?.let { frag ->
                val selectedCount = frag.getSelectedPayments().size
                updateSelectionUI(selectedCount, paymentViewModel.isSelectionMode.value ?: false)
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentPaymentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val monthFormat = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale("tr", "TR"))
        val rangeFormat = java.text.SimpleDateFormat("d MMM", java.util.Locale("tr", "TR"))

        sharedViewModel.selectedMonth.observe(viewLifecycleOwner) { time ->
            binding.tvMonthName.text = monthFormat.format(java.util.Date(time))
        }

        sharedViewModel.dateRange.observe(viewLifecycleOwner) { range ->
            if (range != null) {
                val startStr = rangeFormat.format(java.util.Date(range.first))
                val endStr = rangeFormat.format(java.util.Date(range.second))
                binding.tvDateRange.text = "$startStr - $endStr"
                binding.tvDateRange.visibility = View.VISIBLE
            } else {
                binding.tvDateRange.visibility = View.GONE
            }
        }

        binding.btnPrevMonth.setOnClickListener {
            val cal = Calendar.getInstance()
            cal.timeInMillis = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis()
            cal.add(Calendar.MONTH, -1)
            sharedViewModel.setSelectedMonth(cal.timeInMillis)
        }

        binding.btnNextMonth.setOnClickListener {
            val cal = Calendar.getInstance()
            cal.timeInMillis = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis()
            cal.add(Calendar.MONTH, 1)
            sharedViewModel.setSelectedMonth(cal.timeInMillis)
        }

        binding.tvMonthName.setOnClickListener {
            val cal = Calendar.getInstance()
            cal.timeInMillis = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis()
            showMonthYearPickerDialog(cal) {
                sharedViewModel.setSelectedMonth(cal.timeInMillis)
            }
        }

        sharedViewModel.householdId.observe(viewLifecycleOwner) { householdId ->
            setupViewPagerAndTabs(householdId)
        }
        binding.fab.setOnClickListener { showAddPaymentDialog() }
        setupSelectionToolbar()
        setupBackPressBehavior()

        paymentViewModel.allPayments.observe(viewLifecycleOwner) { payments ->
            val highlightId = sharedViewModel.highlightRemoteId.value
            if (!highlightId.isNullOrEmpty() && !payments.isNullOrEmpty()) {
                val match = payments.find { it.remoteId == highlightId }
                if (match != null) {
                    showDeleteConfirmationWithNewDesign(match)
                    sharedViewModel.clearHighlight()
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sharedViewModel.highlightRemoteId.collect { remoteId ->
                    if (!remoteId.isNullOrEmpty()) {
                        val payments = paymentViewModel.allPayments.value ?: emptyList()
                        val match = payments.find { it.remoteId == remoteId }
                        if (match != null) {
                            showDeleteConfirmationWithNewDesign(match)
                            sharedViewModel.clearHighlight()
                        }
                    }
                }
            }
        }
        paymentViewModel.totalPendingAmount.observe(viewLifecycleOwner) { total ->
            updateTotalDisplay(total)
        }

        paymentViewModel.selectedItems.observe(viewLifecycleOwner) { selected ->
            val isSelectionMode = paymentViewModel.isSelectionMode.value ?: false
            val currentFragment = getVisibleFragment()
            val count = if (isSelectionMode && currentFragment != null) {
                val fragmentItems = currentFragment.getSelectedPayments()
                fragmentItems.size
            } else {
                selected.size
            }
            updateSelectionUI(count, isSelectionMode)
        }

        paymentViewModel.isSelectionMode.observe(viewLifecycleOwner) { isSelectionMode ->
            val selected = paymentViewModel.selectedItems.value ?: emptySet()
            val currentFragment = getVisibleFragment()
            val count = if (isSelectionMode && currentFragment != null) {
                val fragmentItems = currentFragment.getSelectedPayments()
                fragmentItems.size
            } else {
                selected.size
            }
            updateSelectionUI(count, isSelectionMode)
        }

        sharedViewModel.exchangeRates.observe(viewLifecycleOwner) { rates ->
            paymentViewModel.setExchangeRates(rates)
        }

        sharedViewModel.themeType.observe(viewLifecycleOwner) { theme ->
            paymentViewModel.setThemeType(theme)
        }

        arguments?.let {
            if (it.getBoolean("show_add_dialog", false)) {
                it.putBoolean("show_add_dialog", false)
                viewLifecycleOwner.lifecycleScope.launch {
                    kotlinx.coroutines.delay(200)
                    showAddPaymentDialog()
                }
            }

            val filterCat = it.getString("filter_category")
            if (!filterCat.isNullOrEmpty()) {
                filterByCategory(filterCat)
                it.remove("filter_category")
            }
        }
    }

    fun filterByCategory(categoryName: String?) {
        viewLifecycleOwner.lifecycleScope.launch {
            // Child fragment'ların oluşturulması için küçük bir bekleme gerekebilir
            kotlinx.coroutines.delay(300)
            val currentChild = getVisibleFragment()
            currentChild?.applyCategoryFilter(categoryName)
        }
    }

    private fun setupBackPressBehavior() {
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, selectionBackCallback)
    }

    private fun setupSelectionToolbar() {
        binding.btnSelectAll.setOnClickListener {
            val currentFragment = getVisibleFragment()
            currentFragment?.toggleAllSelection()
        }

        binding.btnMultiMarkPaid.setOnClickListener {
            val currentFragment = getVisibleFragment()
            val selected = currentFragment?.getSelectedPayments() ?: emptyList()
            if (selected.isNotEmpty()) {
                showMultiPaidConfirmation(selected)
            } else {
                requireContext().showCustomToast("Lütfen en az bir kayıt seçin")
            }
        }

        binding.btnMultiDelete.setOnClickListener {
            val currentFragment = getVisibleFragment()
            val selected = currentFragment?.getSelectedPayments() ?: emptyList()
            if (selected.isNotEmpty()) {
                showMultiDeleteConfirmation(selected)
            } else {
                requireContext().showCustomToast("Lütfen en az bir kayıt seçin")
            }
        }
    }

    private fun getVisibleFragment(): PaymentListChildFragment? {
        val currentItem = binding.viewPagerPayments.currentItem
        return childFragmentManager.fragments.filterIsInstance<PaymentListChildFragment>()
            .find { it.getPagePosition() == currentItem }
    }

    private fun requestScrollToTopOnAllTabs() {
        childFragmentManager.fragments.filterIsInstance<PaymentListChildFragment>().forEach {
            it.requestScrollToTop()
        }
    }

    internal fun showMultiPaidConfirmation(payments: List<Payment>) {
        if (payments.isEmpty()) return

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val count = payments.size
        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "\u00d6dendi Olarak \u0130\u015faretle"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "$count adet gider kayd\u0131 \u00f6dendi olarak \u0130\u015faretlenecektir. Onayl\u0131yor musunuz?"

        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_paid_modern)
        iconView.setColorFilter(Color.parseColor("#4CAF50"))
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)
            .setCardBackgroundColor(Color.parseColor("#E8F5E9"))

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, Onayl\u0131yorum"
        btnYes.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        btnYes.setOnClickListener {
            paymentViewModel.markPaymentsAsPaid(payments)

            val msg = "${payments.size} adet gider ödendi olarak işaretlendi."
            activity?.runOnUiThread {
                activity?.showCustomToast(msg, R.drawable.uygulama_logosu)
            }
            clearSelection()
            dialog.dismiss()
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun getModifiablePayments(payments: List<Payment>): List<Payment> {
        val currentUser = FirebaseAuth.getInstance().currentUser
        val currentUserId = currentUser?.uid
        val isAdmin = paymentViewModel.isAdmin.value ?: false

        return payments.filter { payment ->
            val isCreator = payment.createdBy == null || payment.createdBy == currentUserId
            isCreator || isAdmin
        }
    }

    internal fun showMultiDeleteConfirmation(payments: List<Payment>) {
        if (payments.isEmpty()) return

        val modifiablePayments = getModifiablePayments(payments)
        if (modifiablePayments.isEmpty()) {
            requireContext().showCustomToast("Se\u00e7ti\u011finiz kay\u0131tlar\u0131 silme yetkiniz yok.")
            clearSelection()
            return
        }

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val count = modifiablePayments.size
        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Gider Kayd\u0131n\u0131 Sil"
        val message = if (count < payments.size) "$count adet yetkiniz olan gider kayd\u0131 silinecektir. Onayl\u0131yor musunuz?" else "$count adet gider kayd\u0131 silinecektir. Onayl\u0131yor musunuz?"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, Sil"
        btnYes.setOnClickListener {
            paymentViewModel.deletePayments(modifiablePayments)
            val msg = "${modifiablePayments.size} adet gider kaydı silindi."
            activity?.runOnUiThread {
                activity?.showCustomToast(msg, R.drawable.uygulama_logosu)
            }
            clearSelection()
            dialog.dismiss()
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    fun clearSelection() {
        paymentViewModel.clearSelection()
    }

    private var currentSelectionModeActive = false

    fun isSelectionModeActive(): Boolean = currentSelectionModeActive

    internal fun updateSelectionUI(count: Int, isSelectionMode: Boolean) {
        currentSelectionModeActive = isSelectionMode

        selectionBackCallback.isEnabled = currentSelectionModeActive

        if (currentSelectionModeActive) {
            binding.layoutSelectionHeader.visibility = View.VISIBLE
            binding.cardSelectionToolbar.visibility = View.VISIBLE
            binding.btnSelectAll.visibility = View.VISIBLE
            binding.tvSelectionCount.visibility = View.VISIBLE
            binding.tvSelectionCount.text = "$count kayıt seçildi"

            val currentFragment = getVisibleFragment()
            if (currentFragment?.isAllItemsSelected() == true) {
                binding.btnSelectAll.alpha = 1.0f
                binding.btnSelectAll.setImageResource(R.drawable.ic_check_all_modern)
            } else {
                binding.btnSelectAll.alpha = 0.5f
                binding.btnSelectAll.setImageResource(R.drawable.ic_check_all_modern)
            }
        } else {
            binding.layoutSelectionHeader.visibility = View.GONE
            binding.cardSelectionToolbar.visibility = View.GONE
            binding.btnSelectAll.visibility = View.GONE
            binding.tvSelectionCount.visibility = View.GONE
        }
        // Seçim durumunda/sonrasında toplam gösterimini yenile
        updateTotalDisplay()
    }

    internal fun markPaymentAsPaid(payment: Payment) {
        showMultiPaidConfirmation(listOf(payment))
    }

    internal fun deletePayment(payment: Payment) {
        showMultiDeleteConfirmation(listOf(payment))
    }

    private fun setupViewPagerAndTabs(householdId: String?) {
        mediator?.detach()
        val adapter = MonthPagerAdapter(this, !householdId.isNullOrEmpty())
        binding.viewPagerPayments.adapter = adapter

        // Gecikmeyi Giderme: offscreenPageLimit ayarını kaldırıyoruz.
        // Böylece ekran açılırken sadece o anki sayfa yüklenir, takılma olmaz.
        binding.viewPagerPayments.offscreenPageLimit = ViewPager2.OFFSCREEN_PAGE_LIMIT_DEFAULT

        if (householdId != null) {
            binding.tabLayoutFilter.visibility = View.VISIBLE
            binding.viewPagerPayments.isUserInputEnabled = true

            // Önce sayfayı ayarla
            binding.viewPagerPayments.setCurrentItem(2, false)
            paymentViewModel.setFilterMode(FilterMode.ALL)

            mediator = TabLayoutMediator(binding.tabLayoutFilter, binding.viewPagerPayments) { tab, position ->
                when (position) {
                    0 -> { tab.text = "Kişisel"; tab.setIcon(R.drawable.ic_person) }
                    1 -> { tab.text = "Aile Grubu"; tab.setIcon(R.drawable.ic_family) }
                    2 -> { tab.text = "Toplam"; tab.setIcon(R.drawable.ic_total_all) }
                }
            }
            mediator?.attach()

            binding.viewPagerPayments.registerOnPageChangeCallback(pageChangeCallback)
        } else {
            binding.tabLayoutFilter.visibility = View.GONE
            binding.viewPagerPayments.isUserInputEnabled = false
            binding.viewPagerPayments.setCurrentItem(0, false)
            paymentViewModel.setFilterMode(FilterMode.PERSONAL)
        }
    }

    private fun updateTotalDisplay(precalculatedTotal: Double? = null) {
        val rates = sharedViewModel.exchangeRates.value ?: emptyMap()

        val currentFragment = getVisibleFragment()
        val selectedPayments = if (paymentViewModel.isSelectionMode.value == true && currentFragment != null) {
            currentFragment.getSelectedPayments()
        } else {
            emptyList()
        }

        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val fontScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)
        binding.tvPaymentsTotalHeader.textSize = 17f * fontScale

        // Eğer seçim aktifse ve seçilen öğe varsa, seçili öğelerin toplamını göster
        if (paymentViewModel.isSelectionMode.value == true && selectedPayments.isNotEmpty()) {
            val selectedTotalTry = selectedPayments.sumOf { payment ->
                val rate = if (payment.currencyCode == "TRY") 1.0 else rates[payment.currencyCode] ?: 1.0
                payment.amount * rate
            }
            val nf = NumberFormat.getNumberInstance(Locale("tr", "TR"))
            nf.minimumFractionDigits = 2
            nf.maximumFractionDigits = 2
            val totalStr = "${nf.format(selectedTotalTry)} ₺"

            binding.tvPaymentsTotalHeader.apply {
                text = "Seçilen Kayıtlar Toplamı: $totalStr"
                visibility = View.VISIBLE
            }
            return
        }

        val totalTry = precalculatedTotal ?: paymentViewModel.totalPendingAmount.value ?: 0.0

        // Format number according to Turkish locale and place the TL symbol after the amount
        val nf = NumberFormat.getNumberInstance(Locale("tr", "TR"))
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        val totalStr = "${nf.format(totalTry)} ₺"

        binding.tvPaymentsTotalHeader.apply {
            text = "Bekleyen Giderler Toplam\u0131: $totalStr"
            visibility = View.VISIBLE
        }
    }

    override fun onResume() {
        super.onResume()
        updateTotalDisplay()
    }

    override fun onPause() {
        super.onPause()
    }

    private class MonthPagerAdapter(fragment: Fragment, private val hasGroup: Boolean) : FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = if (hasGroup) 3 else 1
        override fun createFragment(position: Int): Fragment {
            return PaymentListChildFragment.newInstance(position)
        }
    }

    companion object {
        private val trLocale = Locale("tr", "TR")
        private val symbols = DecimalFormatSymbols(trLocale).apply {
            groupingSeparator = '.'
            decimalSeparator = ','
        }
        private val decimalFormat = DecimalFormat("#,###", symbols)
    }

    private fun applyAmountFormatting(editText: EditText) {
        SmartTextWatcher.applyAmountFormatting(editText)
    }

    private fun parseFormattedAmount(amountStr: String): Double {
        return try {
            val cleanString = amountStr.replace(".", "").replace(",", ".")
            cleanString.toDouble()
        } catch (e: Exception) {
            0.0
        }
    }

    private fun stripInstallmentSuffix(name: String): String {
        return name.replace(Regex(" \\(\\d+/\\d+\\)$"), "").trim()
    }

    private fun formatInstallmentName(baseName: String, installmentNumber: Int, totalInstallments: Int): String {
        return "${stripInstallmentSuffix(baseName)} ($installmentNumber/$totalInstallments)"
    }

    private fun buildInstallmentPayments(
        baseName: String,
        totalAmount: Double,
        installmentCount: Int,
        firstPaymentDate: Long,
        category: String,
        currencyCode: String,
        isShared: Boolean,
        createdBy: String?,
        reminderDaysBefore: Int,
        householdId: String?
    ): List<Payment> {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = firstPaymentDate
        }
        // Kullanıcının girdiği tutar her taksit için olan tutardır.
        // Önceden burada toplam tutar taksit sayısına bölünüyordu; bu istenmeyen davranıştı.
        val installmentAmount = totalAmount
        val installmentGroupId = UUID.randomUUID().toString()
        val cleanBaseName = stripInstallmentSuffix(baseName)

        return (1..installmentCount).map { installmentNumber ->
            val installmentCalendar = calendar.clone() as Calendar
            installmentCalendar.add(Calendar.MONTH, installmentNumber - 1)

            Payment(
                name = formatInstallmentName(cleanBaseName, installmentNumber, installmentCount),
                amount = installmentAmount,
                paymentDate = installmentCalendar.timeInMillis,
                category = category,
                currencyCode = currencyCode,
                isShared = isShared,
                createdBy = createdBy,
                householdId = if (isShared) householdId else null,
                isInstallment = true,
                totalInstallments = installmentCount,
                currentInstallment = installmentNumber,
                installmentGroupId = installmentGroupId,
                reminderDaysBefore = reminderDaysBefore
            )
        }
    }

    private fun showInfoDialog(title: String, message: String) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = title
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message
        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_info_modern)
        iconView.setColorFilter(Color.parseColor("#1A73E8"))
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(Color.parseColor("#E3F2FD"))

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).apply {
            text = "Anlad\u0131m"
            setBackgroundColor(Color.parseColor("#1A73E8"))
            setOnClickListener { dialog.dismiss() }
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).visibility = View.GONE
        dialog.show()
    }

    private fun showValidationDialog(message: String) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Hata"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message
        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_info_modern)
        iconView.setColorFilter(Color.parseColor("#E91E63"))
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(Color.parseColor("#FCE4EC"))

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).apply {
            text = "Tamam"
            setBackgroundColor(Color.parseColor("#E91E63"))
            setOnClickListener { dialog.dismiss() }
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).visibility = View.GONE
        dialog.show()
    }

    internal fun showEditDialog(payment: Payment) {
        val context = requireContext()
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_payment, null)
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        applyAmountFormatting(etAmount)

        // Performans için isim listesini ve geçmiş kategori haritasını bir kez al
        val allPayments = paymentViewModel.allPayments.value ?: emptyList()
        val distinctNames = allPayments.map { stripInstallmentSuffix(it.name) }.distinct().filter { it.isNotBlank() }
        val historyMap = allPayments.associate { stripInstallmentSuffix(it.name) to (it.category ?: "Diğer") }

        val cbIsSubscription = dialogView.findViewById<CheckBox>(R.id.cb_is_subscription)
        val tvCategoryLabel = dialogView.findViewById<TextView>(R.id.tv_category_label)
        val spinnerCategory = dialogView.findViewById<Spinner>(R.id.spinner_payment_category)

        SmartTextWatcher.applySuggestion(etName, distinctNames, historyMap = historyMap) { suggestedCategory ->
            val adapter = spinnerCategory.adapter
            if (adapter != null) {
                for (i in 0 until adapter.count) {
                    if (adapter.getItem(i).toString() == suggestedCategory) {
                        spinnerCategory.setSelection(i)
                        break
                    }
                }
            }
        }
        val layoutSubscriptionType = dialogView.findViewById<View>(R.id.layout_subscription_type)
        val spinnerSubscriptionType = dialogView.findViewById<Spinner>(R.id.spinner_subscription_type)

        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        spinnerCurrency.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)
        spinnerCurrency.setSelection(Constants.CURRENCIES_LIST.indexOf(payment.currencyCode).coerceAtLeast(0))

        val tvSelectedDate = dialogView.findViewById<TextView>(R.id.tv_selected_date)
        val btnDate = dialogView.findViewById<Button>(R.id.btn_select_date)
        val btnTime = dialogView.findViewById<Button>(R.id.btn_select_time)
        val cbShared = dialogView.findViewById<CheckBox>(R.id.cb_share_with_family)
        val cardSharing = dialogView.findViewById<View>(R.id.card_sharing_option)

        val cardExtraFeatures = dialogView.findViewById<View>(R.id.card_extra_features)
        val cbInstallments = dialogView.findViewById<CheckBox>(R.id.cb_installments)
        val layoutInstallments = dialogView.findViewById<View>(R.id.layout_installment_count)
        val npInstallments = dialogView.findViewById<NumberPicker>(R.id.np_installment_count)
        val installmentOverlay = dialogView.findViewById<View>(R.id.installment_overlay)

        npInstallments.minValue = 2; npInstallments.maxValue = 48; npInstallments.wrapSelectorWheel = true
        cbInstallments.setOnCheckedChangeListener { _, isChecked ->
            dialogView.hideKeyboard()
            layoutInstallments.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        val hId = sharedViewModel.householdId.value
        cardSharing.visibility = if (!hId.isNullOrEmpty()) View.VISIBLE else View.GONE
        cbShared.isChecked = payment.isShared
        cbShared.setOnCheckedChangeListener { _, _ -> dialogView.hideKeyboard() }

        val npReminder = dialogView.findViewById<NumberPicker>(R.id.np_reminder_days)
        val cbReminder = dialogView.findViewById<CheckBox>(R.id.cb_reminder)
        val layoutReminder = dialogView.findViewById<View>(R.id.layout_reminder_days)
        npReminder.minValue = 1; npReminder.maxValue = 10; npReminder.wrapSelectorWheel = true

        etName.setText(if (payment.isInstallment) stripInstallmentSuffix(payment.name) else payment.name)
        val trSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
        val initFormat = DecimalFormat("0.##", trSymbols)
        etAmount.setText(initFormat.format(payment.amount))

        cbIsSubscription.visibility = View.GONE

        if (payment.isSubscription) {
            cbReminder.visibility = View.VISIBLE
            cbReminder.isChecked = payment.reminderDaysBefore > 0
            if (cbReminder.isChecked) { layoutReminder.visibility = View.VISIBLE; npReminder.value = payment.reminderDaysBefore }
            cbReminder.setOnCheckedChangeListener { _, isChecked ->
                dialogView.hideKeyboard()
                layoutReminder.visibility = if (isChecked) View.VISIBLE else View.GONE
            }

            tvCategoryLabel.visibility = View.GONE; spinnerCategory.visibility = View.GONE
            layoutSubscriptionType.visibility = View.VISIBLE
            spinnerSubscriptionType.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.SUBSCRIPTION_TYPES_LIST)
            spinnerSubscriptionType.setSelection(Constants.SUBSCRIPTION_TYPES_LIST.indexOf(payment.subscriptionType).coerceAtLeast(0))

            etName.isEnabled = true
            cbInstallments.visibility = View.GONE // Aboneliklerde taksit alanı görünmesin
            layoutInstallments.visibility = View.GONE
            cardExtraFeatures.visibility = View.VISIBLE
        } else {
            cbReminder.isChecked = payment.reminderDaysBefore > 0
            if (cbReminder.isChecked) { layoutReminder.visibility = View.VISIBLE; npReminder.value = payment.reminderDaysBefore }
            cbReminder.setOnCheckedChangeListener { _, isChecked ->
                dialogView.hideKeyboard()
                layoutReminder.visibility = if (isChecked) View.VISIBLE else View.GONE
            }

            spinnerCategory.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.CATEGORIES_LIST)
            spinnerCategory.setSelection(Constants.CATEGORIES_LIST.indexOf(payment.category).coerceAtLeast(0))

            cbInstallments.visibility = View.VISIBLE
            cbInstallments.isChecked = payment.isInstallment
            if (payment.isInstallment) {
                layoutInstallments.visibility = View.VISIBLE
                npInstallments.value = payment.totalInstallments
            }
            cardExtraFeatures.visibility = View.VISIBLE

            // Taksit düzenleme artık aktif
            cbInstallments.isEnabled = true
            npInstallments.isEnabled = true
            installmentOverlay.visibility = View.GONE
        }

        val hideKeyboardOnSpinner = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) {
                if (!etName.hasFocus() && !etAmount.hasFocus()) {
                    dialogView.hideKeyboard()
                }
            }
            override fun onNothingSelected(p0: AdapterView<*>?) {}
        }
        spinnerCategory.onItemSelectedListener = hideKeyboardOnSpinner
        spinnerCurrency.onItemSelectedListener = hideKeyboardOnSpinner
        spinnerSubscriptionType.onItemSelectedListener = hideKeyboardOnSpinner

        spinnerCategory.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        spinnerCurrency.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        spinnerSubscriptionType.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }

        val tempCalendar = Calendar.getInstance().apply { timeInMillis = payment.paymentDate }
        val format = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        tvSelectedDate.text = format.format(tempCalendar.time)
        btnDate.setOnClickListener {
            dialogView.hideKeyboard()
            showWheelDatePickerDialog(tempCalendar) { tvSelectedDate.text = format.format(tempCalendar.time) }
        }
        btnTime.setOnClickListener {
            dialogView.hideKeyboard()
            showWheelTimePickerDialog(tempCalendar) { tvSelectedDate.text = format.format(tempCalendar.time) }
        }

        val dialog = AlertDialog.Builder(context).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent); dialog.setView(dialogView)
        dialogView.findViewById<TextView>(R.id.tv_dialog_title).text = if (payment.isSubscription) "Abonelik G\u00fcncelle" else "Kayd\u0131 G\u00fcncelle"
        val btnSave = dialogView.findViewById<MaterialButton>(R.id.btn_dialog_save)
        btnSave.text = "G\u00fcncelle"

        btnSave.setOnClickListener {
            val name = etName.text.toString().trim(); val amountStr = etAmount.text.toString().trim()
            if (name.isEmpty() || amountStr.isEmpty()) {
                context.showCustomToast("L\u00fctfen Gider Ad\u0131 ve Tutar alanlar\u0131n\u0131 doldurun!")
                return@setOnClickListener
            }
            val amount = parseFormattedAmount(amountStr)
            val isSubscription = payment.isSubscription
            val reminderDays = if (cbReminder.isChecked) npReminder.value else 0; val isShared = cbShared.isChecked
            val currency = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition]
            val category = if (payment.isSubscription) "Abonelik" else Constants.CATEGORIES_LIST[spinnerCategory.selectedItemPosition]
            val subType = if (payment.isSubscription) Constants.SUBSCRIPTION_TYPES_LIST[spinnerSubscriptionType.selectedItemPosition] else null
            val sharedHouseholdId = if (isShared) hId else null

            val paymentDate = tempCalendar.timeInMillis
            if (reminderDays > 0) {
                val reminderTime = paymentDate - TimeUnit.DAYS.toMillis(reminderDays.toLong())
                if (reminderTime < System.currentTimeMillis()) {
                    context.showCustomToast("Hat\u0131rlatma tarihi ge\u00e7mi\u015f bir zaman olamaz! L\u00fctfen hat\u0131rlatma g\u00fcn say\u0131s\u0131n\u0131 veya gider tarihini kontrol edin.")
                    return@setOnClickListener
                }
            }

            fun performUpdate() {
                btnSave.isEnabled = false
                dialog.dismiss()

                viewLifecycleOwner.lifecycleScope.launch {
                    val updatedName = name // Temiz isim

                    // Eğer taksitli işlem durumu değiştiyse veya taksit sayısı değiştiyse
                    if (payment.isInstallment != cbInstallments.isChecked ||
                        (cbInstallments.isChecked && payment.totalInstallments != npInstallments.value)) {

                        // Önceki halini tamamen temizle (Eski grubu veya tekil kaydı)
                        if (payment.installmentGroupId != null) {
                            paymentViewModel.deleteGroupPermanently(payment.installmentGroupId!!).join()
                        } else {
                            paymentViewModel.deletePermanently(payment).join()
                        }

                        if (cbInstallments.isChecked) {
                            // Yeni taksitli işlem oluştur
                            val installmentPayments = buildInstallmentPayments(
                                baseName = updatedName,
                                totalAmount = amount,
                                installmentCount = npInstallments.value,
                                firstPaymentDate = paymentDate,
                                category = category,
                                currencyCode = currency,
                                isShared = isShared,
                                createdBy = payment.createdBy,
                                reminderDaysBefore = reminderDays,
                                householdId = sharedHouseholdId
                            )
                            paymentViewModel.insertPayments(installmentPayments)
                        } else {
                            // Normal işleme çevir (Yeni bir kayıt olarak ekle)
                            val newPayment = payment.copy(
                                id = 0,
                                name = updatedName,
                                amount = amount,
                                paymentDate = paymentDate,
                                category = category,
                                currencyCode = currency,
                                isShared = isShared,
                                householdId = sharedHouseholdId,
                                reminderDaysBefore = reminderDays,
                                subscriptionType = subType,
                                isInstallment = false,
                                totalInstallments = 0,
                                currentInstallment = 0,
                                installmentGroupId = null,
                                updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                                updatedAt = System.currentTimeMillis(),
                                remoteId = UUID.randomUUID().toString()
                            )
                            paymentViewModel.insertPayment(newPayment)
                        }
                    } else if (cbInstallments.isChecked && payment.isInstallment && payment.installmentGroupId != null) {
                        // Taksitli bir işlem güncelleniyor: Kullanıcıya sor
                        withContext(Dispatchers.Main) {
                            showModernConfirmationDialog(
                                title = "Taksit Güncelleme",
                                message = "Bu işlem bir taksit grubuna ait. Değişiklikler nasıl uygulansın?",
                                iconResId = R.drawable.ic_info_modern,
                                iconColor = "#2196F3",
                                iconBgColor = "#E3F2FD",
                                yesButtonText = "Sadece bu taksit kaydını güncelle",
                                noButtonText = "Tüm taksit kayıtlarını düzenle",
                                onConfirm = { applyToAll ->
                                    viewLifecycleOwner.lifecycleScope.launch {
                                        if (applyToAll) {
                                            // Tüm taksitleri güncelle (isim, tutar, kategori vb.)
                                            val groupId = payment.installmentGroupId!!
                                            val groupPayments = paymentViewModel.getPaymentsByInstallmentGroupId(groupId)
                                            val updatedGroup = groupPayments.map { p ->
                                                if (p.id == payment.id) {
                                                    // Şu anki taksidin tarihini de güncelle
                                                    p.copy(
                                                        name = formatInstallmentName(updatedName, p.currentInstallment, p.totalInstallments),
                                                        amount = amount,
                                                        paymentDate = paymentDate,
                                                        category = category,
                                                        currencyCode = currency,
                                                        isShared = isShared,
                                                        householdId = sharedHouseholdId,
                                                        reminderDaysBefore = reminderDays,
                                                        updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                                                        updatedAt = System.currentTimeMillis()
                                                    )
                                                } else {
                                                    // Diğer taksitlerin tarihlerine dokunma
                                                    p.copy(
                                                        name = formatInstallmentName(updatedName, p.currentInstallment, p.totalInstallments),
                                                        amount = amount,
                                                        category = category,
                                                        currencyCode = currency,
                                                        isShared = isShared,
                                                        householdId = sharedHouseholdId,
                                                        reminderDaysBefore = reminderDays,
                                                        updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                                                        updatedAt = System.currentTimeMillis()
                                                    )
                                                }
                                            }
                                            paymentViewModel.insertPayments(updatedGroup)
                                        } else {
                                            // Sadece bu taksidi güncelle
                                            val updatedPayment = payment.copy(
                                                name = formatInstallmentName(updatedName, payment.currentInstallment, payment.totalInstallments),
                                                amount = amount,
                                                paymentDate = paymentDate,
                                                category = category,
                                                currencyCode = currency,
                                                isShared = isShared,
                                                householdId = sharedHouseholdId,
                                                reminderDaysBefore = reminderDays,
                                                updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                                                updatedAt = System.currentTimeMillis()
                                            )
                                            paymentViewModel.update(updatedPayment)
                                        }

                                        activity?.runOnUiThread {
                                            activity?.showCustomToast("Gider kaydı güncellendi.", R.drawable.uygulama_logosu)
                                            PaymentWidgetProvider.refreshWidget(requireContext())
                                        }
                                    }
                                }
                            )
                        }
                        return@launch
                    } else {
                        // Normal güncelleme
                        val updatedPayment = payment.copy(
                            name = updatedName,
                            amount = amount,
                            paymentDate = paymentDate,
                            category = category,
                            currencyCode = currency,
                            isShared = isShared,
                            householdId = sharedHouseholdId,
                            reminderDaysBefore = reminderDays,
                            subscriptionType = subType,
                            updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                            updatedAt = System.currentTimeMillis()
                        )
                        paymentViewModel.update(updatedPayment)
                    }

                    activity?.runOnUiThread {
                        activity?.showCustomToast("Gider kaydı güncellendi.", R.drawable.uygulama_logosu)
                        PaymentWidgetProvider.refreshWidget(requireContext())
                    }
                }
            }

            performUpdate()

            performUpdate()
        }
        dialogView.findViewById<View>(R.id.btn_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    // Ay/Yıl seçim dialogu (wheel) - sadece ay adı (kelime) ve yıl gösterir
    private fun showMonthYearPickerDialog(calendar: Calendar, onSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)

        // Gizle gün picker ve başlık; sadece ay ve yıl gösterilecek
        npDay.visibility = View.GONE
        tvDayName.visibility = View.GONE

        val monthsFull = arrayOf("Ocak","Şubat","Mart","Nisan","Mayıs","Haziran","Temmuz","Ağustos","Eylül","Ekim","Kasım","Aralık")
        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = monthsFull; npMonth.value = calendar.get(Calendar.MONTH)

        val currentYear = calendar.get(Calendar.YEAR)
        npYear.minValue = 1970; npYear.maxValue = 2099; npYear.value = currentYear

        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            calendar.set(Calendar.YEAR, npYear.value)
            calendar.set(Calendar.MONTH, npMonth.value)
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            onSelected()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showWheelDatePickerDialog(calendar: Calendar, onDateSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)

        npDay.visibility = View.VISIBLE
        tvDayName.visibility = View.VISIBLE

        val months = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = months; npMonth.value = calendar.get(Calendar.MONTH)
        npYear.minValue = 2024; npYear.maxValue = 2035; npYear.value = calendar.get(Calendar.YEAR)

        val updateDays = {
            // Gün sayısını seçilen yıl/ay'a göre hesapla
            val tempCal = Calendar.getInstance().apply {
                set(Calendar.YEAR, npYear.value)
                set(Calendar.MONTH, npMonth.value)
            }
            val maxDay = tempCal.getActualMaximum(Calendar.DAY_OF_MONTH)
            npDay.minValue = 1
            npDay.maxValue = maxDay
            if (npDay.value > maxDay) npDay.value = maxDay
        }

        // Gün ismini güncelleyen fonksiyon
        val updateDayName = {
            val tmp = Calendar.getInstance().apply {
                set(Calendar.YEAR, npYear.value)
                set(Calendar.MONTH, npMonth.value)
                set(Calendar.DAY_OF_MONTH, npDay.value)
            }
            val sdf = SimpleDateFormat("EEEE", Locale("tr", "TR"))
            val name = sdf.format(tmp.time).replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("tr", "TR")) else it.toString() }
            tvDayName.text = name
        }

        updateDays()
        npDay.value = calendar.get(Calendar.DAY_OF_MONTH)
        // Başlangıçta gün ismini göster
        updateDayName()

        npDay.setOnValueChangedListener { _, _, _ -> updateDayName() }
        npMonth.setOnValueChangedListener { _, _, _ -> updateDays(); updateDayName() }
        npYear.setOnValueChangedListener { _, _, _ -> updateDays(); updateDayName() }

        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            calendar.set(Calendar.YEAR, npYear.value)
            calendar.set(Calendar.MONTH, npMonth.value)
            calendar.set(Calendar.DAY_OF_MONTH, npDay.value)
            onDateSelected()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showWheelTimePickerDialog(calendar: Calendar, onTimeSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_time_picker, null)
        val npHour = dialogView.findViewById<NumberPicker>(R.id.np_hour); val npMinute = dialogView.findViewById<NumberPicker>(R.id.np_minute)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)

        val now = Calendar.getInstance()
        var mHour = now.get(Calendar.HOUR_OF_DAY)
        var mMinute = now.get(Calendar.MINUTE)

        val rem = mMinute % 10
        mMinute += (10 - rem)
        if (mMinute >= 60) {
            mMinute = 0
            mHour = (mHour + 1) % 24
        }

        npHour.minValue = 0; npHour.maxValue = 23; npHour.value = mHour
        npMinute.minValue = 0; npMinute.maxValue = 59; npMinute.value = mMinute

        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            calendar.set(Calendar.HOUR_OF_DAY, npHour.value)
            calendar.set(Calendar.MINUTE, npMinute.value)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            onTimeSelected()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    internal fun showAddPaymentDialog() {
        val context = requireContext()
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_payment, null)
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        applyAmountFormatting(etAmount)

        // Performans için isim listesini ve geçmiş kategori haritasını bir kez al
        val allPayments = paymentViewModel.allPayments.value ?: emptyList()
        val distinctNames = allPayments.map { stripInstallmentSuffix(it.name) }.distinct().filter { it.isNotBlank() }
        val historyMap = allPayments.associate { stripInstallmentSuffix(it.name) to (it.category ?: "Diğer") }

        val cbIsSubscription = dialogView.findViewById<CheckBox>(R.id.cb_is_subscription)
        val tvCategoryLabel = dialogView.findViewById<TextView>(R.id.tv_category_label)
        val spinnerCategory = dialogView.findViewById<Spinner>(R.id.spinner_payment_category)

        SmartTextWatcher.applySuggestion(etName, distinctNames, historyMap = historyMap) { suggestedCategory ->
            val adapter = spinnerCategory.adapter
            if (adapter != null) {
                for (i in 0 until adapter.count) {
                    if (adapter.getItem(i).toString() == suggestedCategory) {
                        spinnerCategory.setSelection(i)
                        break
                    }
                }
            }
        }
        val layoutSubscriptionType = dialogView.findViewById<View>(R.id.layout_subscription_type)
        val spinnerSubscriptionType = dialogView.findViewById<Spinner>(R.id.spinner_subscription_type)
        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        spinnerCurrency.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)

        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val defaultCurrency = prefs.getString(Constants.KEY_DEFAULT_CURRENCY, "TRY")
        val currencyIndex = Constants.CURRENCIES_LIST.indexOf(defaultCurrency).coerceAtLeast(0)
        spinnerCurrency.setSelection(currencyIndex)

        val tvSelectedDate = dialogView.findViewById<TextView>(R.id.tv_selected_date)
        val btnDate = dialogView.findViewById<Button>(R.id.btn_select_date)
        val btnTime = dialogView.findViewById<Button>(R.id.btn_select_time)
        val cbShared = dialogView.findViewById<CheckBox>(R.id.cb_share_with_family)
        val cardSharing = dialogView.findViewById<View>(R.id.card_sharing_option)

        val cardExtraFeatures = dialogView.findViewById<View>(R.id.card_extra_features)
        val cbInstallments = dialogView.findViewById<CheckBox>(R.id.cb_installments)
        val layoutInstallments = dialogView.findViewById<View>(R.id.layout_installment_count)
        val npInstallments = dialogView.findViewById<NumberPicker>(R.id.np_installment_count)
        val installmentOverlay = dialogView.findViewById<View>(R.id.installment_overlay)

        npInstallments.minValue = 2; npInstallments.maxValue = 48; npInstallments.wrapSelectorWheel = true
        cbInstallments.setOnCheckedChangeListener { _, isChecked ->
            dialogView.hideKeyboard()
            layoutInstallments.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        val householdId = sharedViewModel.householdId.value
        cardSharing.visibility = if (!householdId.isNullOrEmpty()) View.VISIBLE else View.GONE

        // Aile grubuna dahilse varsayılan olarak seçili gelsin
        cbShared.isChecked = !householdId.isNullOrEmpty()

        cbShared.setOnCheckedChangeListener { _, _ -> dialogView.hideKeyboard() }

        val npReminder = dialogView.findViewById<NumberPicker>(R.id.np_reminder_days)
        val cbReminder = dialogView.findViewById<CheckBox>(R.id.cb_reminder)
        val layoutReminder = dialogView.findViewById<View>(R.id.layout_reminder_days)
        npReminder.minValue = 1; npReminder.maxValue = 10; npReminder.wrapSelectorWheel = true
        cbReminder.setOnCheckedChangeListener { _, isChecked ->
            dialogView.hideKeyboard()
            layoutReminder.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        cbIsSubscription.setOnCheckedChangeListener { _, isChecked ->
            dialogView.hideKeyboard()
            if (isChecked) {
                // Abonelik seçildiğinde kategori ve bazı özellikleri pasif yapıyoruz
                tvCategoryLabel.visibility = View.GONE; spinnerCategory.visibility = View.GONE
                layoutSubscriptionType.visibility = View.VISIBLE
                spinnerSubscriptionType.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.SUBSCRIPTION_TYPES_LIST)

                cbInstallments.isChecked = false
                cbInstallments.visibility = View.GONE
                installmentOverlay.visibility = View.GONE

                layoutInstallments.visibility = View.GONE
                if (householdId.isNullOrEmpty()) cardExtraFeatures.visibility = View.GONE
            } else {
                installmentOverlay.visibility = View.GONE
                cbReminder.visibility = View.VISIBLE; tvCategoryLabel.visibility = View.VISIBLE; spinnerCategory.visibility = View.VISIBLE
                layoutSubscriptionType.visibility = View.GONE
                spinnerCategory.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.CATEGORIES_LIST)
                cbInstallments.visibility = View.VISIBLE; cardExtraFeatures.visibility = View.VISIBLE
            }
        }
        spinnerCategory.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.CATEGORIES_LIST)

        val hideKeyboardOnSpinner = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) {
                if (!etName.hasFocus() && !etAmount.hasFocus()) {
                    dialogView.hideKeyboard()
                }
            }
            override fun onNothingSelected(p0: AdapterView<*>?) {}
        }
        spinnerCategory.onItemSelectedListener = hideKeyboardOnSpinner
        spinnerCurrency.onItemSelectedListener = hideKeyboardOnSpinner
        spinnerSubscriptionType.onItemSelectedListener = hideKeyboardOnSpinner

        spinnerCategory.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        spinnerCurrency.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        spinnerSubscriptionType.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }

        val now = System.currentTimeMillis()
        val dateRange = sharedViewModel.dateRange.value
        val defaultTime = if (dateRange != null && now >= dateRange.first && now <= dateRange.second) {
            now
        } else if (dateRange != null) {
            dateRange.first
        } else {
            now
        }

        val tempCalendar = Calendar.getInstance().apply {
            timeInMillis = defaultTime
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            var mMinute = get(Calendar.MINUTE)
            val rem = mMinute % 10
            mMinute += (10 - rem)
            if (mMinute >= 60) {
                mMinute = 0
                add(Calendar.HOUR_OF_DAY, 1)
            }
            set(Calendar.MINUTE, mMinute)
        }
        val format = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        tvSelectedDate.text = format.format(tempCalendar.time)

        btnDate.setOnClickListener {
            dialogView.hideKeyboard()
            showWheelDatePickerDialog(tempCalendar) { tvSelectedDate.text = format.format(tempCalendar.time) }
        }
        btnTime.setOnClickListener {
            dialogView.hideKeyboard()
            showWheelTimePickerDialog(tempCalendar) { tvSelectedDate.text = format.format(tempCalendar.time) }
        }

        val dialog = AlertDialog.Builder(context).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent); dialog.setView(dialogView)

        val btnSave = dialogView.findViewById<MaterialButton>(R.id.btn_dialog_save)
        btnSave.setOnClickListener {
            val name = etName.text.toString().trim(); val amountStr = etAmount.text.toString().trim()
            if (name.isEmpty() || amountStr.isEmpty()) {
                context.showCustomToast("L\u00fctfen Gider Ad\u0131 ve Tutar alanlar\u0131n\u0131 doldurun!")
                return@setOnClickListener
            }
            val amount = parseFormattedAmount(amountStr)
            val isSubscription = cbIsSubscription.isChecked; val isShared = cbShared.isChecked
            val currency = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition]
            val reminderDays = if (cbReminder.isChecked) npReminder.value else 0

            // Shared payment safety check
            if (isShared && householdId.isNullOrEmpty()) {
                context.showCustomToast("Hata: Aile grubu kimliği bulunamadı. Lütfen tekrar giriş yapın veya grubunuzu kontrol edin.")
                return@setOnClickListener
            }
            val sharedHouseholdId = if (isShared) householdId else null

            val paymentDate = tempCalendar.timeInMillis
            if (reminderDays > 0) {
                val reminderTime = paymentDate - TimeUnit.DAYS.toMillis(reminderDays.toLong())
                if (reminderTime < System.currentTimeMillis()) {
                    context.showCustomToast("Hat\u0131rlatma tarihi ge\u00e7mi\u015f bir zaman olamaz! L\u00fctfen hat\u0131rlatma g\u00fcn say\u0131s\u0131n\u0131 veya gider tarihini kontrol edin.")
                    return@setOnClickListener
                }
            }

            fun performSave() {
                btnSave.isEnabled = false
                dialog.dismiss()

                viewLifecycleOwner.lifecycleScope.launch {
                    // Tüm sekmeler için kaydırma isteği gönder
                    requestScrollToTopOnAllTabs()

                    if (isSubscription) {
                        val subType = Constants.SUBSCRIPTION_TYPES_LIST[spinnerSubscriptionType.selectedItemPosition]
                        paymentViewModel.insertPayment(Payment(name = name, amount = amount, paymentDate = paymentDate, category = "Abonelik", isSubscription = true, subscriptionType = subType, currencyCode = currency, isShared = isShared, createdBy = null, householdId = sharedHouseholdId))
                    } else if (cbInstallments.isChecked) {
                        val installmentPayments = buildInstallmentPayments(
                            baseName = name,
                            totalAmount = amount,
                            installmentCount = npInstallments.value,
                            firstPaymentDate = paymentDate,
                            category = Constants.CATEGORIES_LIST[spinnerCategory.selectedItemPosition],
                            currencyCode = currency,
                            isShared = isShared,
                            createdBy = null,
                            reminderDaysBefore = reminderDays,
                            householdId = sharedHouseholdId
                        )

                        withContext(Dispatchers.IO) {
                            // Insert all installments in a single batch to avoid incremental UI updates
                            paymentViewModel.insertPayments(installmentPayments)
                        }
                    } else {
                        paymentViewModel.insertPayment(Payment(name = name, amount = amount, paymentDate = paymentDate, category = Constants.CATEGORIES_LIST[spinnerCategory.selectedItemPosition], currencyCode = currency, isShared = isShared, createdBy = null, reminderDaysBefore = reminderDays, householdId = sharedHouseholdId))
                    }

                    activity?.runOnUiThread {
                        activity?.showCustomToast("Gider kaydı başarıyla eklendi.", R.drawable.uygulama_logosu)

                        // Widget'ı tetikle
                        PaymentWidgetProvider.refreshWidget(requireContext())
                    }
                }
            }

            if (paymentDate < System.currentTimeMillis()) {
                showPastDateConfirmationDialog {
                    performSave()
                }
                return@setOnClickListener
            }

            performSave()
        }

        dialogView.findViewById<View>(R.id.btn_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    internal fun showDeleteConfirmationWithNewDesign(payment: Payment) {
        val currentUser = FirebaseAuth.getInstance().currentUser
        val currentUserId = currentUser?.uid

        // KRİTİK: Açılmadan önce Firestore'dan ödenip ödenmediğini kontrol et
        val householdId = payment.householdId ?: sharedViewModel.householdId.value
        if (!householdId.isNullOrEmpty() && !payment.remoteId.isNullOrEmpty()) {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val remoteDoc = FirebaseFirestore.getInstance()
                        .collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                        .collection(Constants.COLLECTION_PAYMENTS).document(payment.remoteId!!).get().await()
                    
                    if (remoteDoc.exists()) {
                        val isRemotePaid = remoteDoc.getBoolean("isActive") == false || remoteDoc.get("paidBy") != null
                        if (isRemotePaid) {
                            val paidByName = remoteDoc.getString("paidByName") ?: "başka bir üye"
                            val completionDate = remoteDoc.getLong("completionDate")
                            withContext(Dispatchers.Main) {
                                showAlreadyCompletedDialog(payment, paidByName, completionDate)
                            }
                            return@launch
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.e("PaymentsFragment", "Error checking remote payment state", e)
                }

                withContext(Dispatchers.Main) {
                    showPaymentDetailDialogInternal(payment, currentUserId)
                }
            }
            return
        }

        showPaymentDetailDialogInternal(payment, currentUserId)
    }

    private fun showAlreadyCompletedDialog(payment: Payment, paidByName: String?, completionDate: Long?) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<ImageView>(R.id.iv_confirm_icon).apply {
            setImageResource(R.drawable.ic_paid_modern)
            setColorFilter(android.graphics.Color.parseColor("#4CAF50"))
        }
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(android.graphics.Color.parseColor("#E8F5E9"))

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Ödeme Zaten Yapılmış"
        val dateStr = if (completionDate != null) {
            SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(completionDate))
        } else {
            "yakın zamanda"
        }
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "${payment.name} ödemesi $paidByName tarafından $dateStr tarihinde yapıldı. Bu ödeme zaten tamamlanmış."

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Tamam"
        btnYes.setBackgroundColor(android.graphics.Color.parseColor("#4CAF50"))
        btnYes.setOnClickListener { dialog.dismiss() }

        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        btnNo.visibility = View.GONE

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showPaymentDetailDialogInternal(payment: Payment, currentUserId: String?) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val currentUser = FirebaseAuth.getInstance().currentUser
        val isAdmin = paymentViewModel.isAdmin.value ?: false
        val isCreatorOrAdmin = payment.createdBy == currentUserId || isAdmin

        dialogView.findViewById<TextView>(R.id.tv_detail_name).text = payment.name
        val displayCategory = CategoryUtils.normalizeCategory(payment.category)
        dialogView.findViewById<TextView>(R.id.tv_detail_category).text = displayCategory

        val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
        val cvCategoryIcon = dialogView.findViewById<MaterialCardView>(R.id.cv_category_icon)

        tvCategoryIcon.text = CategoryUtils.getCategoryIcon(payment.category, false)
        cvCategoryIcon.setCardBackgroundColor(CategoryUtils.getCategoryColor(payment.category, false))

        val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        try { amountFormat.currency = java.util.Currency.getInstance(payment.currencyCode) } catch (e: Exception) {}
        val prefixView = dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix)
        if (prefixView != null) prefixView.text = "\u00d6deme Tutar\u0131: "
        val tvDetailAmount = dialogView.findViewById<TextView>(R.id.tv_detail_amount)
        if (tvDetailAmount != null) tvDetailAmount.text = amountFormat.format(payment.amount)
        val layoutDetailAmount = dialogView.findViewById<View>(R.id.layout_detail_amount) ?: tvDetailAmount
        layoutDetailAmount?.setOnClickListener {
            val amountText = tvDetailAmount?.text?.toString() ?: ""
            val cleanAmountText = amountText.replace(Regex("[^0-9,.\\-]"), "").trim()
            if (cleanAmountText.isNotEmpty()) {
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("Tutar", cleanAmountText)
                clipboard.setPrimaryClip(clip)
                requireContext().showCustomToast("Tutar panoya kopyalandı: $cleanAmountText")
            }
        }

        val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
        if (tvAmountTry != null) {
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            if (payment.currencyCode != "TRY" && rates.containsKey(payment.currencyCode)) {
                val rate = rates[payment.currencyCode] ?: 1.0
                val expectedTRY = payment.amount * rate
                val tryFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                try { tryFormat.currency = java.util.Currency.getInstance("TRY") } catch(e:Exception){}
                tvAmountTry.text = "(\u2248 ${tryFormat.format(expectedTRY)})"
                tvAmountTry.visibility = View.VISIBLE
            } else {
                tvAmountTry.visibility = View.GONE
            }
        }

        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "\u00d6deme Tarihi: " + dateFormat.format(Date(payment.paymentDate))

        val tvReminder = dialogView.findViewById<TextView>(R.id.tv_detail_reminder)
        if (payment.reminderDaysBefore > 0) {
            tvReminder.text = "Hat\u0131rlatma: ${payment.reminderDaysBefore} g\u00fcn \u00f6nce"
            tvReminder.visibility = View.VISIBLE
        } else {
            tvReminder.visibility = View.GONE
        }

        val tvCreator = dialogView.findViewById<TextView>(R.id.tv_detail_creator)
        val tvCreatedAt = dialogView.findViewById<TextView>(R.id.tv_detail_created_at)

        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val creatorName = if (payment.createdBy == currentUserId) {
            memberMap[currentUserId] ?: currentUser?.displayName ?: "Siz"
        } else if (!payment.createdBy.isNullOrEmpty()) {
            memberMap[payment.createdBy] ?: "Bir \u00dcye"
        } else {
            "Bilinmiyor"
        }

        tvCreator.text = "Kaydeden: $creatorName"
        tvCreatedAt.text = "Kaydetme Tarihi: " + dateFormat.format(Date(payment.createdAt))

        dialogView.findViewById<View>(R.id.layout_detail_creator).visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.layout_detail_created_at).visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_creator).visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.GONE

        if (isCreatorOrAdmin) {
            dialogView.findViewById<View>(R.id.layout_admin_actions).visibility = View.VISIBLE
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_edit).setOnClickListener { dialog.dismiss(); showEditDialog(payment) }
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_delete).setOnClickListener {
                if (payment.isInstallment) {
                    val confirmView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_data_reset, null)
                    val confirmDialog = AlertDialog.Builder(requireContext()).setView(confirmView).setCancelable(true).create()
                    confirmDialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

                    confirmView.findViewById<TextView>(R.id.tv_confirm_title).text = "Gideri Sil"
                    confirmView.findViewById<TextView>(R.id.tv_confirm_message).text = "Bu taksit kayd\u0131n\u0131 m\u0131 silmek istiyorsunuz yoksa t\u00fcm taksitleri mi silmek istiyorsunuz?"
                    val iconView = confirmView.findViewById<ImageView>(R.id.iv_confirm_icon)
                    iconView.setImageResource(R.drawable.ic_delete)
                    iconView.setColorFilter(android.graphics.Color.parseColor("#F44336"))
                    confirmView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(android.graphics.Color.parseColor("#FFEBEE"))

                    val btnThis = confirmView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
                    val btnAll = confirmView.findViewById<MaterialButton>(R.id.btn_confirm_no)

                    btnThis.text = "Bu kayd\u0131 sil"
                    btnThis.setBackgroundColor(android.graphics.Color.parseColor("#F44336"))
                    btnThis.setOnClickListener {
                        viewLifecycleOwner.lifecycleScope.launch {
                            paymentViewModel.deletePermanently(payment)
                            activity?.runOnUiThread {
                                activity?.showCustomToast("Gider kaydı silindi.", R.drawable.uygulama_logosu)
                                PaymentWidgetProvider.refreshWidget(requireContext())
                            }
                            confirmDialog.dismiss()
                            dialog.dismiss()
                        }
                    }

                    btnAll.text = "T\u00fcm taksitleri sil"
                    btnAll.setOnClickListener {
                        viewLifecycleOwner.lifecycleScope.launch {
                            val groupId = payment.installmentGroupId
                            if (!groupId.isNullOrEmpty()) {
                                paymentViewModel.deleteGroupPermanently(groupId).join()
                            }
                            activity?.runOnUiThread {
                                activity?.showCustomToast("Tüm taksitler silindi.", R.drawable.uygulama_logosu)
                            }
                            confirmDialog.dismiss()
                            dialog.dismiss()
                        }
                    }

                    confirmDialog.show()
                } else {
                    showModernConfirmationDialog(
                        title = "Gideri Sil",
                        message = "Bu kayd\u0131 silmek istedi\u011finizden emin misiniz?",
                        iconResId = R.drawable.ic_delete,
                        iconColor = "#F44336",
                        iconBgColor = "#FFEBEE",
                        optionText = null,
                        onConfirm = { _ ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                paymentViewModel.deletePermanently(payment)
                                activity?.runOnUiThread {
                                    activity?.showCustomToast("Gider kaydı silindi.", R.drawable.uygulama_logosu)
                                    PaymentWidgetProvider.refreshWidget(requireContext())
                                }
                                dialog.dismiss()
                            }
                        }
                    )
                }
            }
        } else {
            dialogView.findViewById<View>(R.id.layout_admin_actions).visibility = View.GONE
        }

        val btnMarkPaid = dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid)
        val btnActivate = dialogView.findViewById<MaterialButton>(R.id.btn_detail_activate)
        val actionContainer = dialogView.findViewById<View>(R.id.layout_action_container)
        val viewDivider = dialogView.findViewById<View>(R.id.view_activate_close_divider)

        if (payment.isActive && payment.completionDate == null && payment.paidBy.isNullOrEmpty()) {
            actionContainer.visibility = View.VISIBLE
            btnMarkPaid.visibility = View.VISIBLE
            btnActivate.visibility = View.GONE
            viewDivider.visibility = View.VISIBLE
            btnMarkPaid.setOnClickListener {
                showModernConfirmationDialog(
                    title = "Ödendi İşaretle",
                    message = "Bu ödemeyi tamamlandı olarak işaretle?",
                    iconResId = R.drawable.ic_paid_modern,
                    iconColor = "#4CAF50",
                    iconBgColor = "#E8F5E9",
                    onConfirm = {
                        viewLifecycleOwner.lifecycleScope.launch {
                            val currentTime = System.currentTimeMillis()
                            paymentViewModel.update(
                                payment.copy(
                                    isActive = false,
                                    isDeleted = false,
                                    paidBy = currentUserId,
                                    completionDate = currentTime,
                                    updatedBy = currentUserId,
                                    updatedAt = currentTime
                                )
                            )

                            activity?.runOnUiThread {
                                activity?.showCustomToast("Gider ödendi olarak işaretlendi.", R.drawable.uygulama_logosu)
                                PaymentWidgetProvider.refreshWidget(requireContext())
                            }
                            dialog.dismiss()
                        }
                    }
                )
            }
        } else {
            actionContainer.visibility = View.GONE
            btnMarkPaid.visibility = View.GONE
            btnActivate.visibility = View.GONE
            viewDivider.visibility = View.GONE

            val tvPaidInfo = dialogView.findViewById<TextView>(R.id.tv_detail_paid_by)
            if (tvPaidInfo != null) {
                val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
                val payerName = memberMap[payment.paidBy] ?: payment.paidByName ?: "Bir aile üyesi"
                val dateStr = if (payment.completionDate != null) SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(payment.completionDate!!)) else "yakın zamanda"
                tvPaidInfo.text = "Bu ödeme $payerName tarafından $dateStr tarihinde ödendi."
                tvPaidInfo.visibility = View.VISIBLE
            }
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_detail_close).setOnClickListener { dialog.dismiss() }
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showPastDateConfirmationDialog(onConfirm: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)

        dialogView.findViewById<ImageView>(R.id.iv_confirm_icon).apply {
            setImageResource(R.drawable.ic_info_modern)
            setColorFilter(android.graphics.Color.parseColor("#FF9800"))
        }
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(android.graphics.Color.parseColor("#FFF3E0"))

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Geçmiş Tarihli Gider"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Oluşturmak istediğiniz gider kaydı geçmiş bir tarihe aittir. Onaylıyor musunuz?"

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet"
        btnYes.setBackgroundColor(android.graphics.Color.parseColor("#FF9800"))
        btnYes.setOnClickListener {
            onConfirm()
            dialog.dismiss()
        }

        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        btnNo.text = "Hayır"
        btnNo.setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showModernConfirmationDialog(
        title: String,
        message: String,
        iconResId: Int,
        iconColor: String,
        iconBgColor: String,
        optionText: String? = null,
        yesButtonText: String? = null,
        noButtonText: String? = null,
        onConfirm: (Boolean) -> Unit
    ) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = title
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message
        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(iconResId)
        iconView.setColorFilter(android.graphics.Color.parseColor(iconColor))
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(android.graphics.Color.parseColor(iconBgColor))

        val cbOption = dialogView.findViewById<MaterialCheckBox>(R.id.cb_confirm_option)
        if (optionText != null) {
            cbOption.text = optionText
            cbOption.visibility = View.VISIBLE
        } else {
            cbOption.visibility = View.GONE
        }

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)

        if (yesButtonText != null) btnYes.text = yesButtonText
        if (noButtonText != null) btnNo.text = noButtonText

        btnYes.apply {
            setBackgroundColor(android.graphics.Color.parseColor(iconColor))
            setOnClickListener {
                // Eğer yesButtonText set edilmişse bu "Sadece bu taksit" seçeneği (false)
                // Eğer set edilmemişse normal onay diyaloğu (cbOption.isChecked)
                onConfirm(if (yesButtonText != null) false else cbOption.isChecked)
                dialog.dismiss()
            }
        }
        btnNo.setOnClickListener {
            if (noButtonText != null) {
                // Eğer noButtonText set edilmişse bu "Tüm taksitler" seçeneği (true)
                onConfirm(true)
            }
            dialog.dismiss()
        }
        dialog.show()
    }
}

class PaymentListChildFragment : Fragment() {
    private val paymentViewModel: PaymentViewModel by activityViewModels()
    private val incomeViewModel: IncomeViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private lateinit var adapter: ActivePaymentsAdapter
    private var pagePosition: Int = 0
    private lateinit var rv: RecyclerView

    companion object {
        fun newInstance(position: Int) = PaymentListChildFragment().apply {
            arguments = Bundle().apply { putInt("position", position) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pagePosition = arguments?.getInt("position") ?: 0
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_payment_list_child, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        rv = view.findViewById(R.id.rv_payments)
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.itemAnimator = null
        // Ensure RecyclerView doesn't clip items into the bottom padding so the FAB
        // doesn't obscure the last item. We'll compute bottom padding dynamically
        // based on the Activity's FAB height + a small margin and also account for
        // system gesture/navigation bar insets.
        rv.clipToPadding = false

        val mode = when(pagePosition) {
            0 -> FilterMode.PERSONAL
            1 -> FilterMode.HOUSEHOLD
            else -> FilterMode.ALL
        }

        adapter = ActivePaymentsAdapter(
            onItemClicked = {
                (parentFragment as? PaymentsFragment)?.showDeleteConfirmationWithNewDesign(it)
            },
            onItemLongClicked = { id ->
                paymentViewModel.toggleSelection(id)
            },
            onToggleSelection = { id ->
                paymentViewModel.toggleSelection(id)
            },
            onSelectAll = { payment ->
                // Sadece listede o an görünen (filtrelenmiş) öğelerin ID'lerini al
                val visibleIds = adapter.currentList.map { it.id }
                if (visibleIds.isNotEmpty()) {
                    paymentViewModel.toggleSelectionForItems(visibleIds)
                }
            },
            onMarkPaid = { payment ->
                val selectedPayments = paymentViewModel.getSelectedPayments()
                val targetPayments = if (selectedPayments.isNotEmpty()) selectedPayments else listOf(payment)
                (parentFragment as? PaymentsFragment)?.showMultiPaidConfirmation(targetPayments)
            },
            onDelete = { payment ->
                val selectedPayments = paymentViewModel.getSelectedPayments()
                val targetPayments = if (selectedPayments.isNotEmpty()) selectedPayments else listOf(payment)
                (parentFragment as? PaymentsFragment)?.showMultiDeleteConfirmation(targetPayments)
            }
        )
        rv.adapter = adapter

        // Compute and apply bottom padding so the last item is visible above the FAB.
        rv.post {
            try {
                val fabView = requireActivity().findViewById<View?>(R.id.fab)
                val fabHeight = fabView?.height ?: (56 * resources.displayMetrics.density).toInt()
                val fabMargin = try {
                    val resId = resources.getIdentifier("fab_margin_bottom", "dimen", requireContext().packageName)
                    if (resId != 0) resources.getDimensionPixelSize(resId) else (16 * resources.displayMetrics.density).toInt()
                } catch (e: Exception) {
                    (16 * resources.displayMetrics.density).toInt()
                }
                val bottomPadding = fabHeight + fabMargin
                rv.setPadding(rv.paddingLeft, rv.paddingTop, rv.paddingRight, bottomPadding)
            } catch (e: Exception) {
                // Fallback: ensure some reasonable bottom padding
                val fallback = (72 * resources.displayMetrics.density).toInt()
                rv.setPadding(rv.paddingLeft, rv.paddingTop, rv.paddingRight, fallback)
            }
        }

        // Respect system bar insets (navigation gestures) and add them to padding
        ViewCompat.setOnApplyWindowInsetsListener(rv) { v, insets ->
            val systemBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom + systemBottom)
            insets
        }

        sharedViewModel.memberMap.observe(viewLifecycleOwner) {
            paymentViewModel.setMemberMap(it)
        }

        paymentViewModel.activePaymentListItems.observe(viewLifecycleOwner) { items ->
            val filtered = when(pagePosition) {
                0 -> items.filter { !it.isShared }
                1 -> items.filter { it.isShared }
                else -> items
            }

            val finalItems = if (categoryFilter != null) {
                filtered.filter { it.payment.category == categoryFilter }
            } else filtered

            adapter.submitList(finalItems) {
                if (shouldScrollToTopOnNextUpdate) {
                    rv.scrollToPosition(0)
                    shouldScrollToTopOnNextUpdate = false
                }
                // Sync selection UI with visible items
                (parentFragment as? PaymentsFragment)?.let { parent ->
                    if (parent.isSelectionModeActive()) {
                        parent.updateSelectionUI(getSelectedPayments().size, true)
                    }
                }
            }
        }
    }

    private fun toggleSelection(payment: Payment) {
        paymentViewModel.toggleSelection(payment.id)
    }

    fun selectAllItems() {
        val items = adapter.currentList
        if (items.isEmpty()) return
        val currentIds = items.map { it.id }
        paymentViewModel.selectItems(currentIds)
    }

    fun toggleAllSelection() {
        val items = adapter.currentList
        if (items.isEmpty()) return

        val currentIds = items.map { it.id }
        if (isAllItemsSelected()) {
            paymentViewModel.deselectItems(currentIds)
        } else {
            paymentViewModel.selectItems(currentIds)
        }
    }

    fun isSelectionModeActive(): Boolean {
        return paymentViewModel.activePaymentListItems.value?.any { it.isSelectionMode } ?: false
    }

    fun clearSelection() {
        paymentViewModel.clearSelection()
    }

    fun isAllItemsSelected(): Boolean {
        val items = adapter.currentList
        if (items.isEmpty()) return false
        val selectedIds = paymentViewModel.selectedItems.value ?: emptySet()
        return items.all { selectedIds.contains(it.id) }
    }

    fun hasSelectedItems(): Boolean {
        val items = adapter.currentList
        val selectedIds = paymentViewModel.selectedItems.value ?: emptySet()
        return items.any { selectedIds.contains(it.id) }
    }

    fun getSelectedPayments(): List<Payment> {
        val items = adapter.currentList
        val selectedIds = paymentViewModel.selectedItems.value ?: emptySet()
        return items.filter { selectedIds.contains(it.id) }.map { it.payment }
    }

    fun getPagePosition(): Int = pagePosition

    private var categoryFilter: String? = null
    private var shouldScrollToTopOnNextUpdate = false

    fun requestScrollToTop() {
        shouldScrollToTopOnNextUpdate = true
    }

    fun scrollToTop() {
        if (::rv.isInitialized) {
            rv.post {
                (rv.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
            }
        }
    }

    fun applyCategoryFilter(categoryName: String?) {
        categoryFilter = categoryName
        // Trigger update through observation of activePaymentListItems
        paymentViewModel.activePaymentListItems.value?.let { items ->
            val filtered = when(pagePosition) {
                0 -> items.filter { !it.isShared }
                1 -> items.filter { it.isShared }
                else -> items
            }

            val finalItems = if (categoryFilter != null) {
                filtered.filter { it.payment.category == categoryFilter }
            } else filtered

            adapter.submitList(finalItems)
        }
    }

    private fun updatePayments(payments: List<Payment>) {
        // We don't use this anymore because we observe activePaymentListItems in onViewCreated
    }
}
