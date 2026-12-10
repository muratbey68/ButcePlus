package com.my.butceyonetimi

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.my.butceyonetimi.databinding.FragmentPastPaymentsBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayoutMediator
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit

@AndroidEntryPoint
class PastPaymentsFragment : Fragment() {

    private var _binding: FragmentPastPaymentsBinding? = null
    private val binding get() = _binding!!
    private val paymentViewModel: PaymentViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()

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
                updateSelectionUI(frag.getSelectedPayments().size, frag.isSelectionModeActive())
            }
        }
    }

    private val backPressCallback by lazy {
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (paymentViewModel.searchQuery.value?.isNotEmpty() == true) {
                    binding.etSearchPast.setText("")
                    binding.etSearchPast.clearFocus()
                    binding.root.hideKeyboard()
                } else if (currentSelectionModeActive) {
                    clearSelection()
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentPastPaymentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        setupViewPagerAndTabs()
        setupSelectionToolbar()
        setupBackPressBehavior()
        setupSearch()

        paymentViewModel.searchQuery.observe(viewLifecycleOwner) { query ->
            binding.btnClearSearch.visibility = if (query.isNullOrEmpty()) View.GONE else View.VISIBLE
            updateBackPressCallback()
        }
    }

    private fun setupSearch() {
        val currentQuery = paymentViewModel.searchQuery.value ?: ""
        binding.etSearchPast.setText(currentQuery)

        binding.etSearchPast.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                paymentViewModel.setSearchQuery(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchPast.setText("")
            binding.etSearchPast.clearFocus()
            binding.root.hideKeyboard()
        }
    }

    private fun setupBackPressBehavior() {
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressCallback)
    }

    private fun updateBackPressCallback() {
        val isSearchActive = paymentViewModel.searchQuery.value?.isNotEmpty() == true
        backPressCallback.isEnabled = isSearchActive || currentSelectionModeActive
    }

    private fun setupSelectionToolbar() {
        binding.btnSelectAll.setOnClickListener {
            getVisibleFragment()?.toggleAllSelection()
        }

        binding.btnMultiMarkPaid.setOnClickListener {
            val frag = getVisibleFragment()
            if (frag == null) {
                requireContext().showCustomToast("İşlem yapılamıyor: Görünür bir liste yok.")
                return@setOnClickListener
            }
            val selected = frag.getSelectedPayments()
            if (selected.isEmpty()) {
                requireContext().showCustomToast("Lütfen en az bir kayıt seçin")
                return@setOnClickListener
            }
            showMultiMarkActiveConfirmation(selected)
        }

        binding.btnMultiDelete.setOnClickListener {
            getVisibleFragment()?.let { frag ->
                val selected = frag.getSelectedPayments()
                if (selected.isNotEmpty()) {
                    showMultiDeleteConfirmation(selected)
                }
            }
        }
    }

    private fun getVisibleFragment(): PastListChildFragment? {
        val currentItem = binding.viewPagerPast.currentItem
        return childFragmentManager.fragments.filterIsInstance<PastListChildFragment>()
            .find { it.getPagePosition() == currentItem }
    }

    private fun showMultiMarkActiveConfirmation(payments: List<Payment>) {
        if (payments.isEmpty()) return

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)
        
        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Toplu İşlem: Aktif Et"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "${payments.size} adet ödemeyi tekrar aktif etmek istiyor musunuz?"
        
        val cvIconContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)
        cvIconContainer?.setCardBackgroundColor(Color.parseColor("#E8F5E9")) // Light Green
        
        val ivIcon = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        ivIcon?.setImageResource(R.drawable.ic_restore_modern)
        ivIcon?.setColorFilter(Color.parseColor("#4CAF50")) // Green
        
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, Aktif Et"
        btnYes.setBackgroundColor(Color.parseColor("#4CAF50"))
        
        btnYes.setOnClickListener {
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            val currentTime = System.currentTimeMillis()
            payments.forEach { p ->
                paymentViewModel.update(
                    p.copy(
                        isActive = true,
                        isDeleted = false,
                        paidBy = null,
                        completionDate = null,
                        updatedBy = currentUserId,
                        updatedAt = currentTime
                    )
                )
            }
            clearSelection()
            dialog.dismiss()
        }
        
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        
        dialog.show()
    }

    private fun getModifiablePayments(payments: List<Payment>): List<Payment> {
        val currentUserId = sharedViewModel.getCurrentUser()?.uid
        val isAdmin = sharedViewModel.isAdmin.value ?: false
        
        return payments.filter { payment ->
            val isCreatorOrAdmin = payment.createdBy == null || payment.createdBy == currentUserId || !payment.isShared || isAdmin
            isCreatorOrAdmin
        }
    }

    private fun showMultiDeleteConfirmation(payments: List<Payment>) {
        if (payments.isEmpty()) return

        val modifiablePayments = getModifiablePayments(payments)
        if (modifiablePayments.isEmpty()) {
            requireContext().showCustomToast("Seçtiğiniz kayıtları silme yetkiniz yok.")
            clearSelection()
            return
        }

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)
        
        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Toplu Silme"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "${modifiablePayments.size} adet kaydı silmek istediğinizden emin misiniz?"
        
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Sil"
        
        btnYes.setOnClickListener {
            modifiablePayments.forEach { paymentViewModel.deletePermanently(it) }
            clearSelection()
            dialog.dismiss()
        }

        
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        
        dialog.show()
    }

    fun clearSelection() {
        childFragmentManager.fragments.filterIsInstance<PastListChildFragment>()
            .forEach { it.clearSelection() }
        updateSelectionUI(0)
    }

    private var currentSelectionModeActive = false

    fun isSelectionModeActive() = currentSelectionModeActive

    internal fun updateSelectionUI(count: Int, isActive: Boolean = false) {
        currentSelectionModeActive = count > 0 || isActive

        updateBackPressCallback()

        if (currentSelectionModeActive) {
            binding.layoutSelectionHeader.visibility = View.VISIBLE
            binding.cardSelectionToolbar.visibility = View.VISIBLE
            binding.btnSelectAll.visibility = View.VISIBLE
            binding.tvSelectionCount.visibility = View.VISIBLE
            binding.tvSelectionCount.text = "$count kayıt seçildi"

            // Güncellenmiş: ortadaki toplam tutarı göster
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            val frag = getVisibleFragment()
            val selectedPayments = frag?.getSelectedPayments() ?: emptyList()
            if (selectedPayments.isNotEmpty()) {
                val selectedTotalTry = selectedPayments.sumOf { p ->
                    val rate = if (p.currencyCode == "TRY") 1.0 else rates[p.currencyCode] ?: 1.0
                    p.amount * rate
                }
                val nf = NumberFormat.getNumberInstance(Locale("tr", "TR")).apply {
                    minimumFractionDigits = 2
                    maximumFractionDigits = 2
                }
                val totalStr = "${nf.format(selectedTotalTry)} ₺"
                binding.tvSelectionTotal.apply {
                    text = "Seçilenlerin Toplamı: $totalStr"
                    visibility = View.VISIBLE
                }
            } else {
                binding.tvSelectionTotal.visibility = View.GONE
            }

            if (frag?.isAllItemsSelected() == true) {
                binding.btnSelectAll.setImageResource(R.drawable.ic_check_all_modern)
                binding.btnSelectAll.alpha = 1.0f
                binding.btnSelectAll.contentDescription = "Seçimi kaldır"
            } else {
                binding.btnSelectAll.setImageResource(R.drawable.ic_check_all_modern)
                binding.btnSelectAll.alpha = 0.5f
                binding.btnSelectAll.contentDescription = "Tümünü seç"
            }
        } else {
            binding.layoutSelectionHeader.visibility = View.GONE
            binding.cardSelectionToolbar.visibility = View.GONE
            binding.btnSelectAll.visibility = View.GONE
            binding.tvSelectionCount.visibility = View.GONE
        }
    }

    private fun setupViewPagerAndTabs() {
        val householdId = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(Constants.KEY_HOUSEHOLD_ID, null)

        val adapter = PastPagerAdapter(this)
        binding.viewPagerPast.adapter = adapter
        
        if (householdId != null) {
            binding.tabLayoutFilter.visibility = View.VISIBLE
            binding.viewPagerPast.isUserInputEnabled = true
            binding.viewPagerPast.setCurrentItem(2, false)
            paymentViewModel.setFilterMode(FilterMode.ALL)

            TabLayoutMediator(binding.tabLayoutFilter, binding.viewPagerPast) { tab, position ->
                when (position) {
                    0 -> { tab.text = "Kişisel"; tab.setIcon(R.drawable.ic_person) }
                    1 -> { tab.text = "Aile Grubu"; tab.setIcon(R.drawable.ic_family) }
                    2 -> { tab.text = "Toplam"; tab.setIcon(R.drawable.ic_total_all) }
                }
            }.attach()

            binding.viewPagerPast.registerOnPageChangeCallback(pageChangeCallback)
        } else {
            binding.tabLayoutFilter.visibility = View.GONE
            binding.viewPagerPast.isUserInputEnabled = false
            paymentViewModel.setFilterMode(FilterMode.PERSONAL)
        }
    }

    private class PastPagerAdapter(fragment: Fragment) : FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = 3
        override fun createFragment(position: Int): Fragment {
            return PastListChildFragment.newInstance(position)
        }
    }

    private fun applyAmountFormatting(editText: EditText) {
        val symbols = DecimalFormatSymbols(Locale("tr", "TR"))
        symbols.groupingSeparator = '.'
        symbols.decimalSeparator = ','
        val decimalFormat = DecimalFormat("#,###", symbols)

        // Ensure consistent keyboard and allowed characters
        editText.inputType = android.text.InputType.TYPE_CLASS_PHONE 
        editText.keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")

        editText.addTextChangedListener(object : TextWatcher {
            private var isUpdating = false

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isUpdating || count <= 0) return
                
                val currentText = s.toString()
                val addedText = currentText.substring(start, start + count)
                
                if (addedText.contains(".") || addedText.contains(",")) {
                    isUpdating = true
                    val beforeAdded = currentText.substring(0, start)
                    val afterAdded = currentText.substring(start + count)
                    
                    // Normalize: convert dots to commas in the added text
                    val normalizedAdded = addedText.replace('.', ',')
                    val fullText = beforeAdded + normalizedAdded + afterAdded
                    
                    // Ensure only one comma exists in the entire text
                    val firstCommaIndex = fullText.indexOf(',')
                    val resultText = if (firstCommaIndex != -1) {
                        val prefix = fullText.substring(0, firstCommaIndex + 1)
                        val suffix = fullText.substring(firstCommaIndex + 1).replace(",", "").replace(".", "")
                        prefix + suffix
                    } else {
                        fullText
                    }
                    
                    if (resultText != currentText) {
                        editText.setText(resultText)
                        val newSelection = (start + count).coerceAtMost(resultText.length)
                        editText.setSelection(newSelection)
                    }
                    isUpdating = false
                }
            }

            override fun afterTextChanged(s: Editable?) {
                if (isUpdating || s.isNullOrEmpty()) return
                val originalString = s.toString()
                
                isUpdating = true
                try {
                    // Gruplandırma noktalarını temizle
                    val cleanString = originalString.replace(".", "")
                    
                    val parts = cleanString.split(",")
                    val integerPart = parts[0]
                    val decimalPart = if (parts.size > 1) parts[1] else null
                    
                    if (integerPart.isEmpty() && decimalPart == null) {
                        editText.setText("")
                    } else {
                        val integerLong = if (integerPart.isNotEmpty()) integerPart.toLongOrNull() ?: 0L else 0L
                        val formattedInteger = decimalFormat.format(integerLong)
                        
                        val result = StringBuilder(formattedInteger)
                        if (cleanString.contains(",")) {
                            result.append(",")
                            if (decimalPart != null) {
                                // Virgülden sonra sadece 2 rakama izin ver
                                result.append(decimalPart.take(2))
                            }
                        }
                        
                        if (result.toString() != originalString) {
                            val oldSelection = editText.selectionStart
                            val oldLen = originalString.length
                            
                            editText.setText(result.toString())
                            
                            val newLen = result.length
                            val selection = (oldSelection + (newLen - oldLen)).coerceIn(0, newLen)
                            editText.setSelection(selection)
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                isUpdating = false
            }
        })
    }

    private fun parseFormattedAmount(amountStr: String): Double {
        return try {
            val cleanString = amountStr.replace(".", "").replace(",", ".")
            cleanString.toDouble()
        } catch (e: Exception) {
            0.0
        }
    }

    internal fun showEditDialog(payment: Payment) {
        val context = requireContext()
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_payment, null)
        
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_dialog_title)
        tvTitle?.text = "Kayıt Düzenleme"
        
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        val spinnerCategory = dialogView.findViewById<Spinner>(R.id.spinner_payment_category)
        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        val tvSelectedDate = dialogView.findViewById<TextView>(R.id.tv_selected_date)
        val btnDate = dialogView.findViewById<Button>(R.id.btn_select_date)
        val btnTime = dialogView.findViewById<Button>(R.id.btn_select_time)
        val btnSave = dialogView.findViewById<View>(R.id.btn_dialog_save)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_dialog_cancel)

        val cardExtraFeatures = dialogView.findViewById<View>(R.id.card_extra_features)
        val cbInstallments = dialogView.findViewById<CheckBox>(R.id.cb_installments)
        val npInstallments = dialogView.findViewById<NumberPicker>(R.id.np_installment_count)
        val installmentOverlay = dialogView.findViewById<View>(R.id.installment_overlay)
        dialogView.findViewById<View>(R.id.cb_reminder).visibility = View.GONE
        dialogView.findViewById<View>(R.id.cb_is_subscription).visibility = View.GONE

        spinnerCategory.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.CATEGORIES_LIST)
        spinnerCategory.setSelection(Constants.CATEGORIES_LIST.indexOf(payment.category).coerceAtLeast(0))
        
        spinnerCurrency.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)
        spinnerCurrency.setSelection(Constants.CURRENCIES_LIST.indexOf(payment.currencyCode).coerceAtLeast(0))
        
        etName.setText(if (payment.isInstallment) stripInstallmentSuffix(payment.name) else payment.name)
        val initialSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
        val initialDecimalFormat = DecimalFormat("#,###.##", initialSymbols)
        etAmount.setText(initialDecimalFormat.format(payment.amount))
        applyAmountFormatting(etAmount)
        
        // Yetki Kontrolü: Bireysel kullanıcı veya Aile Grubu Yöneticisi ise tarih değiştirebilir
        val householdId = sharedViewModel.householdId.value
        val isAdmin = sharedViewModel.isAdmin.value ?: false
        val canEditDate = householdId == null || isAdmin

        val cardTiming = dialogView.findViewById<View>(R.id.card_timing)
        cardExtraFeatures.visibility = View.GONE

        val tempCalendar = Calendar.getInstance().apply { timeInMillis = payment.paymentDate }
        val format = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        tvSelectedDate.text = format.format(tempCalendar.time)

        if (canEditDate) {
            cardTiming?.visibility = View.VISIBLE
            btnDate.setOnClickListener {
                showWheelDatePickerDialog(tempCalendar) {
                    tvSelectedDate.text = format.format(tempCalendar.time)
                }
            }
            btnTime.setOnClickListener {
                showWheelTimePickerDialog(tempCalendar) {
                    tvSelectedDate.text = format.format(tempCalendar.time)
                }
            }
        } else {
            cardTiming?.visibility = View.GONE
            val restrictedMessage = "Geçmiş bir işlemin sadece adı, tutarı, para birimi ve kategorisi değiştirilebilir."
            btnDate.setOnClickListener { requireContext().showCustomToast(restrictedMessage) }
            btnTime.setOnClickListener { requireContext().showCustomToast(restrictedMessage) }
        }

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        btnSave.setOnClickListener {
            val name = etName.text.toString().trim()
            val amountStr = etAmount.text.toString().trim()
            if (name.isEmpty() || amountStr.isEmpty()) {
                requireContext().showCustomToast("Lütfen tüm bilgileri doldurun")
                return@setOnClickListener
            }

            val amount = parseFormattedAmount(amountStr)
            
            val finalName = if (payment.isInstallment) {
                "$name (${payment.currentInstallment}/${payment.totalInstallments})"
            } else {
                name
            }

            fun performUpdate() {
                val updated = payment.copy(
                    name = finalName,
                    amount = amount,
                    paymentDate = tempCalendar.timeInMillis, // Geçmiş işlemlerde artık bu değişmiyor olsa da var olanı koruyoruz
                    currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                    category = Constants.CATEGORIES_LIST[spinnerCategory.selectedItemPosition],
                    updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                    updatedAt = System.currentTimeMillis()
                    // isActive ve isDeleted aynı kalmalı, geçmiş öğesi aktifleşip diğer menüye geçmesin
                )
                paymentViewModel.update(updated)
                requireContext().showCustomToast("Gider kaydı güncellendi.", R.drawable.uygulama_logosu)
                dialog.dismiss()
            }

            performUpdate()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showWheelDatePickerDialog(calendar: Calendar, onDateSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<NumberPicker>(R.id.np_year)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)

        val months = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        npDay.visibility = View.VISIBLE
        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = months; npMonth.value = calendar.get(Calendar.MONTH)
        npYear.minValue = 2024; npYear.maxValue = 2035; npYear.value = calendar.get(Calendar.YEAR)

        val updateDays = {
            val tempCal = Calendar.getInstance().apply {
                set(Calendar.YEAR, npYear.value)
                set(Calendar.MONTH, npMonth.value)
            }
            val maxDay = tempCal.getActualMaximum(Calendar.DAY_OF_MONTH)
            npDay.minValue = 1
            npDay.maxValue = maxDay
            if (npDay.value > maxDay) npDay.value = maxDay
        }

        updateDays()
        npDay.value = calendar.get(Calendar.DAY_OF_MONTH)
        npMonth.setOnValueChangedListener { _, _, _ -> updateDays() }
        npYear.setOnValueChangedListener { _, _, _ -> updateDays() }

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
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
        val npHour = dialogView.findViewById<NumberPicker>(R.id.np_hour)
        val npMinute = dialogView.findViewById<NumberPicker>(R.id.np_minute)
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

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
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

    internal fun showModernMenu(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val currentUserId = sharedViewModel.getCurrentUser()?.uid
        val isAdmin = sharedViewModel.isAdmin.value ?: false
        val isCreatorOrAdmin = payment.createdBy == null || payment.createdBy == currentUserId || !payment.isShared || isAdmin

        // Populate Details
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
        if (prefixView != null) prefixView.text = "Ödeme Tutarı: "
        dialogView.findViewById<TextView>(R.id.tv_detail_amount).text = amountFormat.format(payment.amount)
        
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
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Ödeme Tarihi: " + dateFormat.format(Date(payment.paymentDate))

        val tvReminder = dialogView.findViewById<TextView>(R.id.tv_detail_reminder)
        if (payment.reminderDaysBefore > 0) {
            tvReminder.text = "Hatırlatma: ${payment.reminderDaysBefore} gün önce"
            tvReminder.visibility = View.VISIBLE
        } else {
            tvReminder.visibility = View.GONE
        }

        if (!payment.createdBy.isNullOrEmpty()) {
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val creatorName = memberMap[payment.createdBy] ?: sharedViewModel.getCreatorName(payment.createdBy!!) ?: "Bir Üye"
            dialogView.findViewById<TextView>(R.id.tv_detail_creator).text = "Kaydeden: $creatorName"
            dialogView.findViewById<TextView>(R.id.tv_detail_created_at).text = "Kaydetme Tarihi: ${dateFormat.format(Date(payment.createdAt))}"

            dialogView.findViewById<View>(R.id.layout_detail_creator).visibility = View.VISIBLE
            dialogView.findViewById<View>(R.id.layout_detail_created_at).visibility = View.VISIBLE
            dialogView.findViewById<View>(R.id.divider_creator).visibility = View.VISIBLE
            dialogView.findViewById<View>(R.id.divider_created_at).visibility = if (!payment.paidBy.isNullOrEmpty()) View.VISIBLE else View.GONE
        } else {
            dialogView.findViewById<View>(R.id.layout_detail_creator).visibility = View.GONE
            dialogView.findViewById<View>(R.id.layout_detail_created_at).visibility = View.GONE
            dialogView.findViewById<View>(R.id.divider_creator).visibility = View.GONE
            dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.GONE
        }

        val layoutPayer = dialogView.findViewById<View>(R.id.layout_detail_payer)
        val tvPaidBy = dialogView.findViewById<TextView>(R.id.tv_detail_paid_by)
        val tvCompletionDate = dialogView.findViewById<TextView>(R.id.tv_detail_completion_date)

        if (!payment.paidBy.isNullOrEmpty()) {
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val payerName = memberMap[payment.paidBy] ?: sharedViewModel.getCreatorName(payment.paidBy!!) ?: "Bir Üye"
            tvPaidBy.text = "Ödeyen: $payerName"
            
            payment.completionDate?.let { date ->
                tvCompletionDate.text = "Ödeme Tarihi: ${dateFormat.format(Date(date))}"
                tvCompletionDate.visibility = View.VISIBLE
            }
            layoutPayer.visibility = View.VISIBLE
        } else {
            layoutPayer.visibility = View.GONE
        }

        val layoutAdminActions = dialogView.findViewById<View>(R.id.layout_admin_actions)
        if (isCreatorOrAdmin) {
            layoutAdminActions.visibility = View.VISIBLE
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_edit).setOnClickListener { dialog.dismiss(); showEditDialog(payment) }
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_delete).setOnClickListener { dialog.dismiss(); showDeleteConfirmationWithNewDesign(payment) }
        } else {
            layoutAdminActions.visibility = View.GONE
        }

        val btnMarkPaid = dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid)
        val btnActivate = dialogView.findViewById<MaterialButton>(R.id.btn_detail_activate)
        val actionContainer = dialogView.findViewById<View>(R.id.layout_action_container)
        val viewDivider = dialogView.findViewById<View>(R.id.view_activate_close_divider)

        if (!payment.isActive) {
            actionContainer.visibility = View.VISIBLE
            btnMarkPaid.visibility = View.GONE
            btnActivate.visibility = View.VISIBLE
            viewDivider.visibility = View.VISIBLE
            btnActivate.setOnClickListener {
                dialog.dismiss()
                showRestoreConfirmation(payment)
            }
        } else {
            actionContainer.visibility = View.GONE
            btnActivate.visibility = View.GONE
            viewDivider.visibility = View.GONE
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_detail_close).setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showDeleteConfirmationWithNewDesign(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "'${payment.name}' kaydını silmek istediğinizden emin misiniz?"
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).setOnClickListener { 
            paymentViewModel.deletePermanently(payment)
            requireContext().showCustomToast("Gider kaydı silindi.", R.drawable.uygulama_logosu)
            dialog.dismiss() 
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showRestoreConfirmation(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title)?.text = "Kayıt Aktif Et"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message)?.text = "'${payment.name}' kaydını tekrar aktif etmek istiyor musunuz?"

        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)?.setCardBackgroundColor(Color.parseColor("#E8F5E9"))
        val ivIcon = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        ivIcon?.setImageResource(R.drawable.ic_restore_modern)
        ivIcon?.setColorFilter(Color.parseColor("#4CAF50"))

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes?.text = "Evet, Aktif Et"
        btnYes?.setBackgroundColor(Color.parseColor("#4CAF50"))
        btnYes?.setOnClickListener {
            paymentViewModel.update(payment.copy(
                isActive = true,
                isDeleted = false,
                paidBy = null,
                completionDate = null,
                updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                updatedAt = System.currentTimeMillis()
            ))
            clearSelection()
            dialog.dismiss()
            requireContext().showCustomToast("Kayıt aktif edildi", R.drawable.uygulama_logosu)
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)?.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    internal fun showIncomeModernMenu(income: Income) {
        val currentUser = FirebaseAuth.getInstance().currentUser
        val currentUserId = currentUser?.uid
        val members = sharedViewModel.householdMembers.value ?: emptyList()
        val isAdmin = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).getBoolean("is_admin", false) || members.find { it["uid"] == currentUserId }?.get("isAdmin") as? Boolean == true
        val isCreator = income.createdBy == null || income.createdBy == currentUserId
        val canModify = isCreator || isAdmin

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_detail_name).text = income.name
        val displayCategory = CategoryUtils.normalizeCategory(income.category)
        dialogView.findViewById<TextView>(R.id.tv_detail_category).text = displayCategory
        
        val cvCategoryIcon = dialogView.findViewById<MaterialCardView>(R.id.cv_category_icon)
        val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
        
        tvCategoryIcon.text = CategoryUtils.getCategoryIcon(income.category, true)
        cvCategoryIcon.setCardBackgroundColor(CategoryUtils.getCategoryColor(income.category, true))
        
        val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        try { amountFormat.currency = java.util.Currency.getInstance(income.currencyCode) } catch (e: Exception) {}
        val prefixView = dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix)
        if (prefixView != null) prefixView.text = "Gelir Tutarı: "
        dialogView.findViewById<TextView>(R.id.tv_detail_amount).text = amountFormat.format(income.amount)
        
        val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
        if (tvAmountTry != null) {
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            if (income.currencyCode != "TRY" && rates.containsKey(income.currencyCode)) {
                val rate = rates[income.currencyCode] ?: 1.0
                val expectedTRY = income.amount * rate
                val tryFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                try { tryFormat.currency = java.util.Currency.getInstance("TRY") } catch(e:Exception){}
                tvAmountTry.text = "(\u2248 ${tryFormat.format(expectedTRY)})"
                tvAmountTry.visibility = View.VISIBLE
            } else {
                tvAmountTry.visibility = View.GONE
            }
        }
        
        val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Gelir Günü: Ayın ${income.dayOfMonth}. günü"
        dialogView.findViewById<TextView>(R.id.tv_detail_reminder).visibility = View.GONE

        val layoutCreator = dialogView.findViewById<View>(R.id.layout_detail_creator)
        val layoutCreatedAt = dialogView.findViewById<View>(R.id.layout_detail_created_at)
        val tvCreator = dialogView.findViewById<TextView>(R.id.tv_detail_creator)
        val tvCreatedAt = dialogView.findViewById<TextView>(R.id.tv_detail_created_at)
        
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val creatorName = memberMap[income.createdBy] ?: (if (income.createdBy == currentUserId) currentUser?.displayName else null) ?: "Bir Üye"
        
        tvCreator.text = "Kaydeden: $creatorName"
        tvCreatedAt.text = "Kaydetme Tarihi: " + dateTimeFormat.format(Date(income.createdAt))

        layoutCreator.visibility = View.VISIBLE
        layoutCreatedAt.visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_creator).visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.GONE

        dialogView.findViewById<View>(R.id.layout_admin_actions).visibility = View.GONE
        dialogView.findViewById<View>(R.id.layout_action_container).visibility = View.GONE
        dialogView.findViewById<MaterialButton>(R.id.btn_detail_close).setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun stripInstallmentSuffix(name: String): String {
        val regex = Regex("""\s\(\d+/\d+\)$""")
        return name.replace(regex, "")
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
        dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(android.graphics.Color.parseColor("#FFF3E0"))

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Geçmiş Tarihli Gider"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Güncellemek istediğiniz gider kaydı geçmiş bir tarihe aittir. Onaylıyor musunuz?"
        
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

    override fun onDestroyView() {
        paymentViewModel.setSearchQuery("")
        super.onDestroyView()
        _binding = null
    }
}

class PastListChildFragment : Fragment() {
    private val paymentViewModel: PaymentViewModel by activityViewModels()
    private val incomeViewModel: IncomeViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private lateinit var adapter: PastPaymentsAdapter
    private var pagePosition: Int = 0

    companion object {
        fun newInstance(position: Int) = PastListChildFragment().apply {
            arguments = Bundle().apply { putInt("position", position) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pagePosition = arguments?.getInt("position") ?: 0
    }

    private val expandedStates = mutableMapOf<String, Boolean>()
    private var mostRecentMonth: String? = null
    private val reusableDate = java.util.Date()
    private val monthYearFormat = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale("tr", "TR"))
    private val currentMonthStr = monthYearFormat.format(java.util.Date()).replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale("tr", "TR")) else it.toString() }
    private var lastQuery: String = ""

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val view = inflater.inflate(R.layout.fragment_payment_list_child, container, false)
        val rv = view.findViewById<RecyclerView>(R.id.rv_payments)
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.itemAnimator = androidx.recyclerview.widget.DefaultItemAnimator()

        val mode = when(pagePosition) {
            0 -> FilterMode.PERSONAL
            1 -> FilterMode.HOUSEHOLD
            else -> FilterMode.ALL
        }

        adapter = PastPaymentsAdapter(
            sharedViewModel = sharedViewModel,
            lifecycleOwner = viewLifecycleOwner,
            onPaymentClick = { (parentFragment as? PastPaymentsFragment)?.showModernMenu(it) },
            onHeaderClick = { month -> 
                val newState = !(expandedStates[month] ?: (month == currentMonthStr || month == mostRecentMonth))
                expandedStates[month] = newState
                adapter.expandedStates = expandedStates
                updateList(paymentViewModel.allPastPayments.value ?: emptyList())
            },
            onIncomeClick = { (parentFragment as? PastPaymentsFragment)?.showIncomeModernMenu(it) },
            onSelectionChanged = { count, isActive ->
                (parentFragment as? PastPaymentsFragment)?.updateSelectionUI(count, isActive)
            },
            getCurrentFilterMode = { mode }
        )
        
        val prefs = requireContext().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val themeType = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT)
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        adapter.updateContext(currentUserId, themeType)
        
        rv.adapter = adapter

        return view
    }

    private fun updateList(payments: List<Payment>, scrollToTop: Boolean = false) {
        val mode = when(pagePosition) {
            0 -> FilterMode.PERSONAL
            1 -> FilterMode.HOUSEHOLD
            else -> FilterMode.ALL
        }

        val query = paymentViewModel.searchQuery.value?.lowercase(Locale("tr", "TR")) ?: ""
        val prefs = requireContext().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val themeType = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT)
        val isDarkMode = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid

        viewLifecycleOwner.lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

            val filteredPayments = payments.filter { p ->
                // Filtreleme modu kontrolü
                val matchesMode = when(mode) {
                    FilterMode.PERSONAL -> !p.isShared
                    FilterMode.HOUSEHOLD -> p.isShared
                    else -> true
                }
                
                if (!matchesMode) return@filter false
                
                // Arama sorgusu kontrolü
                if (query.isEmpty()) return@filter true
                
                val nameMatches = p.name.lowercase(Locale("tr", "TR")).contains(query)
                
                val payerNameResolved = (memberMap[p.paidBy] ?: p.paidByName ?: "").lowercase(Locale("tr", "TR"))
                val creatorNameResolved = (memberMap[p.createdBy] ?: "").lowercase(Locale("tr", "TR"))
                
                val isMe = (p.paidBy == currentUserId || p.createdBy == currentUserId)
                val meMatches = isMe && "siz".contains(query)
                
                nameMatches || payerNameResolved.contains(query) || creatorNameResolved.contains(query) || meMatches
            }

            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            val listItems = mutableListOf<PastPaymentListItem>()

            val grouped = filteredPayments.sortedByDescending { it.paymentDate }.groupBy { p ->
                synchronized(reusableDate) {
                    reusableDate.time = p.paymentDate
                    val monthName = monthYearFormat.format(reusableDate)
                    monthName.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale("tr", "TR")) else it.toString() }
                }
            }

            val latestMonth = grouped.keys.firstOrNull()
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                mostRecentMonth = latestMonth
            }

            val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
                minimumFractionDigits = 2
                maximumFractionDigits = 2
            }
            val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("tr", "TR"))

            for ((month, monthPayments) in grouped) {
                val isExpanded = expandedStates[month] ?: (month == currentMonthStr || month == latestMonth)
                
                val totalPaymentTry = monthPayments.sumOf { p ->
                    if (p.currencyCode == "TRY") p.amount else p.amount * (rates[p.currencyCode] ?: 1.0)
                }

                listItems.add(
                    PastPaymentListItem.MonthHeader(
                        id = "header_$month",
                        month = month,
                        totalAmountOriginal = 0.0,
                        totalAmountTry = totalPaymentTry,
                        paymentCount = monthPayments.size,
                        isExpanded = isExpanded,
                        formattedTotalTry = "Toplam: ${currencyFormat.format(totalPaymentTry)} ₺"
                    )
                )

                if (isExpanded) {
                    // Geçmiş ay alt listesinde yalnızca gider/ödeme kayıtlarını göster
                    monthPayments.forEach { payment ->
                        val symbol = when(payment.currencyCode) {
                            "TRY" -> "₺"
                            "USD" -> "$"
                            "EUR" -> "€"
                            "GBP" -> "£"
                            else -> "₺"
                        }

                        val amountStr = "${currencyFormat.format(payment.amount)} $symbol"
                        val amountTryStr = if (payment.currencyCode != "TRY" && rates.containsKey(payment.currencyCode)) {
                            "(\u2248 ${currencyFormat.format(payment.amount * (rates[payment.currencyCode] ?: 1.0))} ₺)"
                        } else null

                        val isDark = UserColorManager.isDarkTheme(themeType, isDarkMode)
                        val userBgColor = UserColorManager.getUserBackgroundColor(
                            payment.createdBy,
                            isDark,
                            themeType
                        )

                        listItems.add(PastPaymentListItem.PaymentItem(
                            payment = payment,
                            mode = mode,
                            month = month,
                            instanceDate = payment.paymentDate,
                            formattedAmount = amountStr,
                            formattedAmountTry = amountTryStr,
                            formattedDate = "Gider Tarihi: ${dateTimeFormat.format(Date(payment.paymentDate))}",
                            formattedCreatedAt = if (!payment.createdBy.isNullOrEmpty()) "Kaydetme Tarihi: ${dateTimeFormat.format(Date(payment.createdAt))}" else null,
                            formattedCompletionDate = payment.completionDate?.let { "Ödeme Tarihi: ${dateTimeFormat.format(Date(it))}" },
                            creatorName = if (!payment.createdBy.isNullOrEmpty()) "Kaydeden: ${memberMap[payment.createdBy] ?: "Bir Üye"}" else null,
                            payerName = if (!payment.paidBy.isNullOrEmpty()) "Ödeyen: ${memberMap[payment.paidBy] ?: (if (payment.paidBy == currentUserId) "Siz" else null) ?: "Bir Üye"}" else null,
                            backgroundColor = userBgColor,
                            categoryEmoji = CategoryUtils.getCategoryIcon(payment.category, false)
                        ))
                    }
                }
            }

            withContext(kotlinx.coroutines.Dispatchers.Main) {
                adapter.submitList(listItems) {
                    if (scrollToTop) {
                        view?.findViewById<RecyclerView>(R.id.rv_payments)?.scrollToPosition(0)
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        sharedViewModel.themeType.observe(viewLifecycleOwner) { theme ->
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            adapter.updateContext(currentUserId, theme)
            updateList(paymentViewModel.allPastPayments.value ?: emptyList())
        }

        paymentViewModel.allPastPayments.observe(viewLifecycleOwner) { payments ->
            updateList(payments)
        }

        paymentViewModel.searchQuery.observe(viewLifecycleOwner) { query ->
            val q = query ?: ""
            val wasSearching = lastQuery.isNotEmpty()
            val isSearching = q.isNotEmpty()
            
            if (wasSearching && !isSearching) {
                expandedStates.clear()
                updateList(paymentViewModel.allPastPayments.value ?: emptyList(), scrollToTop = true)
            } else {
                updateList(paymentViewModel.allPastPayments.value ?: emptyList())
            }
            lastQuery = q
        }

        incomeViewModel.allIncomes.observe(viewLifecycleOwner) {
            updateList(paymentViewModel.allPastPayments.value ?: emptyList())
        }
        
        sharedViewModel.exchangeRates.observe(viewLifecycleOwner) {
            updateList(paymentViewModel.allPastPayments.value ?: emptyList())
        }
        
        sharedViewModel.memberMap.observe(viewLifecycleOwner) { adapter.setMemberMap(it) }
    }

    fun selectAllItems() {
        if (::adapter.isInitialized) adapter.selectAll()
    }

    fun toggleAllSelection() {
        if (!::adapter.isInitialized) return
        if (adapter.isAllSelected) {
            adapter.clearSelection(keepSelectionMode = true)
        } else {
            adapter.selectAll()
        }
    }

    fun isSelectionModeActive(): Boolean {
        return if (::adapter.isInitialized) adapter.isSelectionModeActive else false
    }

    fun isAllItemsSelected(): Boolean {
        return if (::adapter.isInitialized) adapter.isAllSelected else false
    }

    fun getSelectedPayments(): List<Payment> {
        return adapter.getSelectedPayments()
    }

    fun clearSelection() {
        if (::adapter.isInitialized) adapter.clearSelection()
    }

    fun getPagePosition(): Int = pagePosition
}
