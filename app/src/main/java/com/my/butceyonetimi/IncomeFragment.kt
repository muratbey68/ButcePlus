package com.my.butceyonetimi

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.concurrent.TimeUnit
import android.text.InputType
import android.os.Bundle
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
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LiveData
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.switchMap
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.my.butceyonetimi.databinding.FragmentIncomeBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

@AndroidEntryPoint
class IncomeFragment : Fragment() {

    private var _binding: FragmentIncomeBinding? = null
    private val binding get() = _binding!!

    private val incomeViewModel: IncomeViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private var isPageCallbackRegistered = false
    private var mediator: TabLayoutMediator? = null

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            val mode = when(position) {
                0 -> FilterMode.PERSONAL
                1 -> FilterMode.HOUSEHOLD
                else -> FilterMode.ALL
            }
            incomeViewModel.setFilterMode(mode)
        }
    }

    private var currentSelectionModeActive = false

    fun isSelectionModeActive() = currentSelectionModeActive

    private val selectionBackCallback by lazy {
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                incomeViewModel.clearSelection()
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentIncomeBinding.inflate(inflater, container, false)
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
                incomeViewModel.updateMonthRange(range.first, range.second)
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
        
        // Önerilerin dolu gelmesi ve bildirim yönlendirmesi için allIncomes'ı gözlemliyoruz
        incomeViewModel.allIncomes.observe(viewLifecycleOwner) { incomes ->
            val highlightId = sharedViewModel.highlightRemoteId.value
            if (!highlightId.isNullOrEmpty() && !incomes.isNullOrEmpty()) {
                val match = incomes.find { it.remoteId == highlightId }
                if (match != null) {
                    showIncomeModernMenu(match)
                    sharedViewModel.clearHighlight()
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sharedViewModel.highlightRemoteId.collect { remoteId ->
                    if (!remoteId.isNullOrEmpty()) {
                        val incomes = incomeViewModel.allIncomes.value ?: emptyList()
                        val match = incomes.find { it.remoteId == remoteId }
                        if (match != null) {
                            showIncomeModernMenu(match)
                            sharedViewModel.clearHighlight()
                        }
                    }
                }
            }
        }

        binding.fabAddIncome.setOnClickListener { showAddIncomeDialog() }
        setupSelectionToolbar()

        setupBackPressBehavior()

        incomeViewModel.incomeListItems.observe(viewLifecycleOwner) { items ->
            // Update total display reactively when items change (selection/mode)
            updateTotalDisplay()
        }

        incomeViewModel.totalIncomeAmount.observe(viewLifecycleOwner) { total ->
            updateTotalDisplay(total)
        }

        sharedViewModel.exchangeRates.observe(viewLifecycleOwner) { rates ->
            incomeViewModel.setExchangeRates(rates ?: emptyMap())
        }

        incomeViewModel.isSelectionMode.observe(viewLifecycleOwner) { isActive ->
            val selectedCount = incomeViewModel.selectedIds.value?.size ?: 0
            updateSelectionUI(selectedCount, isActive)
        }

        incomeViewModel.selectedIds.observe(viewLifecycleOwner) { selected ->
            val isActive = incomeViewModel.isSelectionMode.value ?: false
            updateSelectionUI(selected.size, isActive)
        }

        sharedViewModel.memberMap.observe(viewLifecycleOwner) { map ->
            incomeViewModel.setMemberMap(map ?: emptyMap())
        }

        sharedViewModel.themeType.observe(viewLifecycleOwner) { theme ->
            incomeViewModel.setThemeType(theme)
        }

        arguments?.let {
            val filterCat = it.getString("filter_category")
            if (!filterCat.isNullOrEmpty()) {
                filterByCategory(filterCat)
                it.remove("filter_category")
            }
        }
    }

    fun filterByCategory(categoryName: String?) {
        viewLifecycleOwner.lifecycleScope.launch {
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
            val filter = when(binding.viewPagerIncome.currentItem) {
                0 -> FilterMode.PERSONAL
                1 -> FilterMode.HOUSEHOLD
                else -> FilterMode.ALL
            }
            incomeViewModel.selectAll(filter)
        }

        binding.btnMultiMarkPaid.setOnClickListener {
            val selected = incomeViewModel.getSelectedIncomes()
            if (selected.isNotEmpty()) {
                showMultiRecurringConfirmation(selected)
            }
        }

        binding.btnMultiDelete.setOnClickListener {
            val selected = incomeViewModel.getSelectedIncomes()
            if (selected.isNotEmpty()) {
                showMultiDeleteConfirmation(selected)
            }
        }
    }

    internal fun getVisibleFragment(): IncomeListChildFragment? {
        val currentItem = binding.viewPagerIncome.currentItem
        return childFragmentManager.fragments.filterIsInstance<IncomeListChildFragment>()
            .find { it.getPagePosition() == currentItem }
    }

    private fun getModifiableIncomes(incomes: List<Income>): List<Income> {
        val currentUser = sharedViewModel.getCurrentUser()
        val currentUserId = currentUser?.uid
        val isAdmin = sharedViewModel.isAdmin.value == true
        
        return incomes.filter { income ->
            val isCreator = income.createdBy == null || income.createdBy == currentUserId
            isAdmin || isCreator || income.isShared
        }
    }

    private fun showMultiRecurringConfirmation(incomes: List<Income>) {
        val modifiableIncomes = getModifiableIncomes(incomes)
        if (modifiableIncomes.isEmpty()) {
            requireContext().showCustomToast("Se\u00e7ti\u011finiz kay\u0131tlar\u0131 d\u00fczenleme yetkiniz yok.")
            clearSelection()
            return
        }

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val count = modifiableIncomes.size
        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Tekrar Eden Olarak \u0130\u015faretle"
        
        val message = if (count < incomes.size) "$count adet yetkiniz olan gelir kayd\u0131 tekrar eden olarak i\u015faretlenecektir. Onayl\u0131yor musunuz?" else "$count adet gelir kayd\u0131 tekrar eden olarak i\u015faretlenecektir. Onayl\u0131yor musunuz?"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message

        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_paid_modern)
        iconView.setColorFilter(Color.parseColor("#4CAF50"))
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)
            .setCardBackgroundColor(Color.parseColor("#E8F5E9"))

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, Onayl\u0131yorum"
        btnYes.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        btnYes.setOnClickListener {
            val updated = modifiableIncomes.map { it.copy(isRecurring = true) }
            incomeViewModel.updateAll(updated)
            clearSelection()
            dialog.dismiss()
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showMultiDeleteConfirmation(incomes: List<Income>) {
        val modifiableIncomes = getModifiableIncomes(incomes)
        if (modifiableIncomes.isEmpty()) {
            requireContext().showCustomToast("Se\u00e7ti\u011finiz kay\u0131tlar\u0131 silme yetkiniz yok.")
            clearSelection()
            return
        }

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val count = modifiableIncomes.size
        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Gelir Kayd\u0131n\u0131 Sil"
        val message = if (count < incomes.size) "$count adet yetkiniz olan gelir kayd\u0131 silinecektir. Onayl\u0131yor musunuz?" else "$count adet gelir kayd\u0131 silinecektir. Onayl\u0131yor musunuz?"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, Sil"
        btnYes.setOnClickListener {
            modifiableIncomes.forEach { incomeViewModel.delete(it) }
            requireContext().showCustomToast("${modifiableIncomes.size} adet gelir kaydı silindi.", R.drawable.uygulama_logosu)
            clearSelection()
            dialog.dismiss()
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    fun clearSelection() {
        incomeViewModel.clearSelection()
    }

    internal fun updateSelectionUI(count: Int, isSelectionMode: Boolean) {
        currentSelectionModeActive = isSelectionMode

        selectionBackCallback.isEnabled = currentSelectionModeActive

        if (currentSelectionModeActive) {
            binding.layoutSelectionHeader.visibility = View.VISIBLE
            binding.cardSelectionToolbar.visibility = View.VISIBLE
            binding.btnSelectAll.visibility = View.VISIBLE
            binding.tvSelectionCount.visibility = View.VISIBLE
            binding.tvSelectionCount.text = "$count kayıt seçildi"
        } else {
            binding.layoutSelectionHeader.visibility = View.GONE
            binding.cardSelectionToolbar.visibility = View.GONE
            binding.btnSelectAll.visibility = View.GONE
            binding.tvSelectionCount.visibility = View.GONE
        }
        // Seçim durumunda/sonrasında toplam gösterimini yenile
        updateTotalDisplay()
    }

    private fun showLeaveConfirmationDialog(title: String, message: String) {
        if (!isAdded || requireActivity().isFinishing) return
        
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(false).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = title
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message
        
        val ivIcon = dialogView.findViewById<android.widget.ImageView>(R.id.iv_confirm_icon)
        val cvIconContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)
        val btnOk = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        
        ivIcon.setImageResource(R.drawable.ic_info_modern)
        ivIcon.imageTintList = ColorStateList.valueOf("#1A73E8".toColorInt())
        cvIconContainer.setCardBackgroundColor(ColorStateList.valueOf("#E3F2FD".toColorInt()))
        
        btnOk.text = "Anlad\u0131m"
        btnOk.backgroundTintList = ColorStateList.valueOf("#1A73E8".toColorInt())
        btnCancel.visibility = View.GONE
        
        btnOk.setOnClickListener {
            dialog.dismiss()
        }
        
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun setupViewPagerAndTabs(householdId: String?) {
        mediator?.detach()
        val adapter = IncomePagerAdapter(this, !householdId.isNullOrEmpty())
        binding.viewPagerIncome.adapter = adapter
        
        // Gecikmeyi Giderme: offscreenPageLimit ayarını kaldırıyoruz (varsayılan -1). 
        // Böylece ekran açılırken sadece o anki sayfa yüklenir, takılma olmaz.
        binding.viewPagerIncome.offscreenPageLimit = ViewPager2.OFFSCREEN_PAGE_LIMIT_DEFAULT

        if (!householdId.isNullOrEmpty()) {
            binding.tabLayoutIncome.visibility = View.VISIBLE
            binding.viewPagerIncome.isUserInputEnabled = true
            
            // Önce sayfayı ayarla
            binding.viewPagerIncome.setCurrentItem(2, false)
            
            mediator = TabLayoutMediator(binding.tabLayoutIncome, binding.viewPagerIncome) { tab, position ->
                when (position) {
                    0 -> { tab.text = "Kişisel"; tab.setIcon(R.drawable.ic_person) }
                    1 -> { tab.text = "Aile Grubu"; tab.setIcon(R.drawable.ic_family) }
                    2 -> { tab.text = "Toplam"; tab.setIcon(R.drawable.ic_total_all) }
                }
            }
            mediator?.attach()
        } else {
            binding.tabLayoutIncome.visibility = View.GONE
            binding.viewPagerIncome.isUserInputEnabled = false
            binding.viewPagerIncome.setCurrentItem(0, false)
        }

        if (!isPageCallbackRegistered) {
            binding.viewPagerIncome.registerOnPageChangeCallback(pageChangeCallback)
            isPageCallbackRegistered = true
        }

        updateSelectionUI(0, false)
    }

    internal fun updateTotalDisplay(precalculatedTotal: Double? = null) {
        val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
        val prefs = requireContext().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val fontScale = prefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)
        binding.tvIncomeTotalHeader.textSize = 17f * fontScale

        if (incomeViewModel.incomeListItems.value?.any { it.isSelected } == true) {
            val selected = incomeViewModel.getSelectedIncomes()
            val selectedTotalTry = selected.sumOf { income ->
                val rate = if (income.currencyCode == "TRY") 1.0 else rates[income.currencyCode] ?: 1.0
                income.amount * rate
            }
            val nf = java.text.NumberFormat.getNumberInstance(Locale("tr", "TR"))
            nf.minimumFractionDigits = 2
            nf.maximumFractionDigits = 2
            val totalStr = "${nf.format(selectedTotalTry)} ₺"

            binding.tvIncomeTotalHeader.text = "Seçilen Kayıtlar Toplamı: $totalStr"
            return
        }

        val totalTry = precalculatedTotal ?: incomeViewModel.totalIncomeAmount.value ?: 0.0

        val nf = java.text.NumberFormat.getNumberInstance(Locale("tr", "TR"))
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        val totalStr = "${nf.format(totalTry)} ₺"

        binding.tvIncomeTotalHeader.text = "Gelir Toplamı: $totalStr"
    }

    override fun onResume() {
        super.onResume()
        updateTotalDisplay()
    }

    override fun onPause() {
        super.onPause()
    }

    private fun showAddIncomeDialog(isFromReset: Boolean = false) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_add_payment, null, false)
        setupIncomeDialog(dialogView, null, isFromReset)
    }

    fun setupIncomeDialog(dialogView: View, income: Income?, isFromReset: Boolean = false) {
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_dialog_title)
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        val spinnerCategory = dialogView.findViewById<Spinner>(R.id.spinner_payment_category)

        // Öneri listesini ViewModel'den al (Gözlemlediğimiz için artık dolu gelecek)
        val namesFromAll = incomeViewModel.allIncomes.value?.map { it.name } ?: emptyList()
        val distinctNames = namesFromAll.filterNotNull().distinct().filter { it.isNotBlank() }

        SmartTextWatcher.applySuggestion(etName, distinctNames, isIncome = true) { suggestedCategory ->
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

        etName.setOnTouchListener(null)

        val tilName = dialogView.findViewById<TextInputLayout>(R.id.til_payment_name)
        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        val cbShared = dialogView.findViewById<CheckBox>(R.id.cb_share_with_family)
        val cardSharing = dialogView.findViewById<View>(R.id.card_sharing_option)
        
        // Maaş Zam Oranı Alanları
        val layoutSalaryIncrease = dialogView.findViewById<LinearLayout>(R.id.layout_salary_increase)
        val etSalaryIncrease = dialogView.findViewById<EditText>(R.id.et_salary_increase)
        val btnApplyIncrease = dialogView.findViewById<Button>(R.id.btn_apply_increase)
        
        dialogView.findViewById<View>(R.id.cb_is_subscription).visibility = View.GONE
        
        val cbIsRecurring = dialogView.findViewById<CheckBox>(R.id.cb_is_recurring)
        cbIsRecurring.visibility = View.VISIBLE
        cbIsRecurring.text = "Her Ay Tekrar Eden Gelir"

        val cardTiming = dialogView.findViewById<View>(R.id.card_timing)
        val tvTimingLabel = dialogView.findViewById<TextView>(R.id.tv_timing_label)
        val btnSelectDate = dialogView.findViewById<Button>(R.id.btn_select_date)
        val btnSelectTime = dialogView.findViewById<Button>(R.id.btn_select_time)
        val tvSelectedDate = dialogView.findViewById<TextView>(R.id.tv_selected_date)
        
        cardTiming.visibility = View.VISIBLE
        btnSelectTime.visibility = View.GONE
        tvTimingLabel.text = "Gelir G\u00fcn\u00fc Zaman\u0131"
        tvSelectedDate.text = "Gelir G\u00fcn\u00fc Se\u00e7in (Zorunlu)"
        btnSelectDate.text = "G\u00fcn Se\u00e7"
        
        dialogView.findViewById<View>(R.id.card_extra_features).visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.cb_reminder).visibility = View.GONE
        dialogView.findViewById<View>(R.id.cb_installments).visibility = View.GONE
        
        tvTitle.text = if (income == null) "Gelir Ekle" else "Geliri D\u00fczenle"
        
        etName.hint = null
        tilName.hint = "Gelir Ad\u0131"
        tilName.placeholderText = "\u00d6rn: Ocak Maa\u015f\u0131"
        
        spinnerCategory.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.INCOME_CATEGORIES_LIST)
        spinnerCurrency.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)
        
        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val defaultCurrency = prefs.getString(Constants.KEY_DEFAULT_CURRENCY, "TRY")
        val currencyIndex = Constants.CURRENCIES_LIST.indexOf(defaultCurrency).coerceAtLeast(0)
        spinnerCurrency.setSelection(currencyIndex)
        
        val householdId = sharedViewModel.householdId.value
        cardSharing.visibility = if (!householdId.isNullOrEmpty()) View.VISIBLE else View.GONE
        cbShared.setOnCheckedChangeListener { _, _ -> dialogView.hideKeyboard() }
        cbIsRecurring.setOnCheckedChangeListener { _, _ -> dialogView.hideKeyboard() }

        val hideKeyboardOnSpinner = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) { 
                if (!etName.hasFocus() && !etAmount.hasFocus()) {
                    dialogView.hideKeyboard() 
                }
            }
            override fun onNothingSelected(p0: AdapterView<*>?) {}
        }
        spinnerCategory.onItemSelectedListener = hideKeyboardOnSpinner

        // Zam oranı alanı sadece düzenleme modunda (income != null) görünecek
        layoutSalaryIncrease.visibility = if (income != null) View.VISIBLE else View.GONE

        btnApplyIncrease.setOnClickListener {
            val increaseRateStr = etSalaryIncrease.text.toString()
            val currentAmountStr = etAmount.text.toString()
            
            if (increaseRateStr.isNotEmpty() && currentAmountStr.isNotEmpty()) {
                val rate = parseFormattedAmount(increaseRateStr)
                val currentAmount = parseFormattedAmount(currentAmountStr)
                
                val newAmount = currentAmount * (1 + (rate / 100))
                
                // Türk Lirası formatında (nokta binlik, virgül ondalık) set et
                val trSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
                val decimalFormat = DecimalFormat("#,##0.##", trSymbols)
                etAmount.setText(decimalFormat.format(newAmount))
                
                requireContext().showCustomToast("%$increaseRateStr oranında zam uygulandı.")
                etSalaryIncrease.text.clear()
                dialogView.hideKeyboard()
            } else {
                requireContext().showCustomToast("Lütfen hem tutar hem de zam oranını girin.")
            }
        }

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
        
        applyAmountFormatting(etAmount)

        var selectedDay = income?.dayOfMonth ?: 0
        if (selectedDay > 0) tvSelectedDate.text = "Gelir G\u00fcn\u00fc: Ay\u0131n $selectedDay. g\u00fcn\u00fc"

        val onDayClick = View.OnClickListener {
            dialogView.hideKeyboard()
            showDayPickerDialog { day ->
                selectedDay = day
                tvSelectedDate.text = "Gelir Günü: Ayın $day. günü"
            }
        }
        cardTiming.setOnClickListener(onDayClick)
        btnSelectDate.setOnClickListener(onDayClick)

        if (income != null) {
            etName.setText(income.name)
            // Gruplandırma ayırıcıları olmadan (virgül kullanarak) set edilmeli ki TextWatcher doğru formatlasın
            val trSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
            val initFormat = DecimalFormat("0.##", trSymbols)
            etAmount.setText(initFormat.format(income.amount))
            spinnerCategory.setSelection(Constants.INCOME_CATEGORIES_LIST.indexOf(income.category).coerceAtLeast(0))
            spinnerCurrency.setSelection(Constants.CURRENCIES_LIST.indexOf(income.currencyCode).coerceAtLeast(0))
            cbShared.isChecked = income.isShared
            cbIsRecurring.isChecked = income.isRecurring
        } else {
            // Aile grubuna dahilse varsayılan olarak seçili gelsin
            cbShared.isChecked = !householdId.isNullOrEmpty()
        }

        if (isFromReset) {
            val cvInfoNote = dialogView.findViewById<View>(R.id.cv_info_note)
            val tvInfoNote = dialogView.findViewById<TextView>(R.id.tv_info_note)
            if (cvInfoNote != null && tvInfoNote != null) {
                cvInfoNote.visibility = View.VISIBLE
                tvInfoNote.text = "S\u0131f\u0131rlama i\u015flemi ba\u015far\u0131yla tamamland\u0131. Art\u0131k yeni ba\u015flang\u0131\u00e7 i\u00e7in ilk gelirinizi ekleyebilirsiniz."
            }
        }

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<MaterialButton>(R.id.btn_dialog_save).setOnClickListener {
            val name = etName.text.toString()
            val amountStr = etAmount.text.toString()
            if (name.isNotEmpty() && amountStr.isNotEmpty()) {
                if (selectedDay == 0) {
                    requireContext().showCustomToast("L\u00fctfen bir gelir g\u00fcn\u00fc se\u00e7in")
                    return@setOnClickListener
                }
                
                val amount = parseFormattedAmount(amountStr)
                
                // Recurring income amount change logic
                if (income != null && income.isRecurring && income.amount != amount) {
                    showRecurringUpdateDialog(income, name, amount, selectedDay, spinnerCategory, spinnerCurrency, cbShared, householdId)
                    dialog.dismiss()
                    return@setOnClickListener
                }

                val newIncome = income?.copy(
                    name = name,
                    amount = amount,
                    category = Constants.INCOME_CATEGORIES_LIST[spinnerCategory.selectedItemPosition],
                    currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                    isShared = cbShared.isChecked,
                    householdId = if (cbShared.isChecked) householdId else null,
                    dayOfMonth = selectedDay,
                    isRecurring = cbIsRecurring.isChecked
                ) ?: run {
                    val now = System.currentTimeMillis()
                    val selectedMonthMillis = sharedViewModel.selectedMonth.value ?: now
                    val dateRange = sharedViewModel.dateRange.value
                    val prefDay = sharedViewModel.preferredDay.value ?: 1

                    // Eğer şu anki zaman (now) zaten seçili bütçe aralığındaysa, doğrudan gerçek zamanı kullan.
                    // Bu, maaş günü ofseti (preferredDay) nedeniyle "takvim ayı" farklı görünse bile 
                    // doğru bütçe döneminde kalmamızı sağlar (Örn: 4 Ağustos'un Temmuz bütçesine dahil olması).
                    val finalCreatedAt = if (dateRange != null && now >= dateRange.first && now <= dateRange.second) {
                        now
                    } else if (dateRange != null) {
                        dateRange.first
                    } else {
                        now
                    }

                    // Tekrarlayan gelirlerde başlangıç tarihini o ayın başına çekiyoruz ki
                    // eğer seçilen gün geçmişse bile (örn: bugün 20'si, gelir 15'i) bu ay listelensin.
                    val createdAtToUse = if (cbIsRecurring.isChecked) {
                        val cal = Calendar.getInstance().apply { timeInMillis = finalCreatedAt }
                        cal.set(Calendar.DAY_OF_MONTH, 1)
                        cal.set(Calendar.HOUR_OF_DAY, 0)
                        cal.set(Calendar.MINUTE, 0)
                        cal.set(Calendar.SECOND, 0)
                        cal.set(Calendar.MILLISECOND, 0)
                        cal.timeInMillis
                    } else {
                        finalCreatedAt
                    }

                    Income(
                        name = name,
                        amount = amount,
                        category = Constants.INCOME_CATEGORIES_LIST[spinnerCategory.selectedItemPosition],
                        currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                        isShared = cbShared.isChecked,
                        createdBy = FirebaseAuth.getInstance().currentUser?.uid,
                        householdId = if (cbShared.isChecked) householdId else null,
                        dayOfMonth = selectedDay,
                        isRecurring = cbIsRecurring.isChecked,
                        createdAt = createdAtToUse
                    )
                }
                
                fun performSave() {
                    if (income == null) {
                        incomeViewModel.insert(newIncome)
                        requireContext().showCustomToast("Gelir kaydı başarıyla eklendi.", R.drawable.uygulama_logosu)
                    } else {
                        incomeViewModel.update(newIncome)
                        requireContext().showCustomToast("Gelir kaydı güncellendi.", R.drawable.uygulama_logosu)
                    }

                    // Maaş günü değişmiş olabilir, widget'ı tetikle
                    PaymentWidgetProvider.refreshWidget(requireContext())
                    
                    val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                    prefs.edit().putBoolean(Constants.KEY_POST_RESET_INFO, false).apply()

                    dialog.dismiss()
                }

                performSave()
            } else {
                requireContext().showCustomToast("L\u00fctfen t\u00fcm alanlar\u0131 doldurun")
            }
        }
        
        dialogView.findViewById<MaterialButton>(R.id.btn_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showPastDateConfirmationDialog(onConfirm: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)

        dialogView.findViewById<ImageView>(R.id.iv_confirm_icon).apply {
            setImageResource(R.drawable.ic_info_modern)
            setColorFilter("#FF9800".toColorInt())
        }
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor("#FFF3E0".toColorInt())

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Geçmiş Tarihli Gelir"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Eklemek istediğiniz gelir kaydı geçmiş bir tarihe aittir. Onaylıyor musunuz?"
        
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet"
        btnYes.setBackgroundColor("#FF9800".toColorInt())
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

    private fun showDayPickerDialog(onDaySelected: (Int) -> Unit) {
        val days = (1..31).map { it.toString() }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Ay\u0131n Hangi G\u00fcn\u00fc?")
            .setItems(days) { _, which ->
                onDaySelected(which + 1)
            }
            .show()
    }

    private fun showRecurringUpdateDialog(
        oldIncome: Income,
        newName: String,
        newAmount: Double,
        newDay: Int,
        spinnerCategory: Spinner,
        spinnerCurrency: Spinner,
        cbShared: CheckBox,
        householdId: String?
    ) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Gelir Güncelleme"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Gelir miktarını değiştirdiniz. Bu değişikliği nasıl uygulamak istersiniz?"
        
        val ivIcon = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        ivIcon.setImageResource(R.drawable.ic_info_modern)
        ivIcon.setColorFilter(Color.parseColor("#1A73E8"))

        val btnUpdateFuture = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnUpdateFuture.text = "Bu Aydan İtibaren"
        btnUpdateFuture.setOnClickListener {
            // "Bu Aydan İtibaren" seçildiğinde:
            // 1. Mevcut gelirin endDate'ini bu ayın başı yap (eskisi bu ayın başından hemen önce biter)
            // 2. Yeni bir gelir kaydı oluştur (bu ayın başından itibaren geçerli)

            val calendar = Calendar.getInstance()
            calendar.timeInMillis = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis()
            
            // Bu ayın tam başı
            val thisMonthStart = calendar.clone() as Calendar
            thisMonthStart.set(Calendar.DAY_OF_MONTH, 1)
            thisMonthStart.set(Calendar.HOUR_OF_DAY, 0)
            thisMonthStart.set(Calendar.MINUTE, 0)
            thisMonthStart.set(Calendar.SECOND, 0)
            thisMonthStart.set(Calendar.MILLISECOND, 0)

            // Eski kaydı bu ayın başından tam önce sonlandır
            incomeViewModel.update(oldIncome.copy(endDate = thisMonthStart.timeInMillis))

            // Yeni kayıt oluştur (Asıl oluşturan bilgisini koru)
            val newIncome = Income(
                name = newName,
                amount = newAmount,
                category = Constants.INCOME_CATEGORIES_LIST[spinnerCategory.selectedItemPosition],
                currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                isShared = cbShared.isChecked,
                createdBy = oldIncome.createdBy, // GÜNCELLEME: Mevcut kullanıcı değil, asıl sahibi koru
                householdId = if (cbShared.isChecked) householdId else null,
                dayOfMonth = newDay,
                isRecurring = true,
                createdAt = thisMonthStart.timeInMillis,
                endDate = null
            )
            incomeViewModel.insert(newIncome)
            
            requireContext().showCustomToast("Gelecek dönemler için yeni gelir kaydı oluşturuldu.")
            dialog.dismiss()
        }

        val btnUpdateAll = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        btnUpdateAll.text = "T\u00fcm Ge\u00e7mi\u015fi G\u00fcncelle"
        btnUpdateAll.setOnClickListener {
            val updatedIncome = oldIncome.copy(
                name = newName,
                amount = newAmount,
                category = Constants.INCOME_CATEGORIES_LIST[spinnerCategory.selectedItemPosition],
                currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                isShared = cbShared.isChecked,
                householdId = if (cbShared.isChecked) householdId else null,
                dayOfMonth = newDay,
                isRecurring = true
            )
            incomeViewModel.update(updatedIncome)
            dialog.dismiss()
        }

        dialog.show()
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

    private inner class IncomePagerAdapter(fragment: Fragment, private val hasGroup: Boolean) : FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = if (hasGroup) 3 else 1
        override fun createFragment(position: Int): Fragment {
            return IncomeListChildFragment.newInstance(position)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        if (isPageCallbackRegistered) {
            binding.viewPagerIncome.unregisterOnPageChangeCallback(pageChangeCallback)
            isPageCallbackRegistered = false
        }
        _binding = null
    }

    internal fun showIncomeModernMenu(income: Income) {
        val currentUser = sharedViewModel.getCurrentUser()
        val currentUserId = currentUser?.uid
        val isAdmin = sharedViewModel.isAdmin.value == true
        val isCreator = income.createdBy == null || income.createdBy == currentUserId
        val canModify = isCreator || isAdmin

        if (!canModify && income.isShared) {
            requireContext().showCustomToast("Bu gelir üzerinde işlem yapma yetkiniz yok (Sadece oluşturan veya yönetici yapabilir).")
            return
        }

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_detail_name).text = income.name
        dialogView.findViewById<TextView>(R.id.tv_detail_category).text = income.category
        
        val cvCategoryIcon = dialogView.findViewById<MaterialCardView>(R.id.cv_category_icon)
        val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
        
        tvCategoryIcon.text = when(income.category) {
            "Maa\u015f" -> "\ud83d\udcb0"
            "Kira" -> "\ud83c\udfe0"
            "Ek Gelir" -> "\ud83d\udcb8"
            else -> "\ud83d\udcb5"
        }

        val categoryColor = when(income.category) {
            "Maa\u015f" -> Color.parseColor("#4CAF50")
            "Kira" -> Color.parseColor("#2196F3")
            "Ek Gelir" -> Color.parseColor("#FF9800")
            else -> Color.parseColor("#009688")
        }
        cvCategoryIcon.setCardBackgroundColor(categoryColor)
        
        val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        try { amountFormat.currency = java.util.Currency.getInstance(income.currencyCode) } catch (e: Exception) {}
        val prefixView = dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix)
        if (prefixView != null) prefixView.text = "Gelir Tutar\u0131: "
        dialogView.findViewById<TextView>(R.id.tv_detail_amount).text = amountFormat.format(income.amount)
        
        val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
        if (tvAmountTry != null) {
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            if (income.currencyCode != "TRY" && rates.containsKey(income.currencyCode)) {
                val rate = rates[income.currencyCode] ?: 1.0
                val expectedTRY = income.amount * rate
                val tryFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                try { tryFormat.currency = java.util.Currency.getInstance("TRY") } catch(e:Exception){}
                tvAmountTry.text = "(≈ ${tryFormat.format(expectedTRY)})"
                tvAmountTry.visibility = View.VISIBLE
            } else {
                tvAmountTry.visibility = View.GONE
            }
        }
        
        val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Gelir G\u00fcn\u00fc: Ay\u0131n ${income.dayOfMonth}. g\u00fcn\u00fc"
        dialogView.findViewById<TextView>(R.id.tv_detail_reminder).visibility = View.GONE

        val layoutCreator = dialogView.findViewById<View>(R.id.layout_detail_creator)
        val layoutCreatedAt = dialogView.findViewById<View>(R.id.layout_detail_created_at)
        val tvCreator = dialogView.findViewById<TextView>(R.id.tv_detail_creator)
        val tvCreatedAt = dialogView.findViewById<TextView>(R.id.tv_detail_created_at)

        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val creatorName = if (income.createdBy == currentUserId) {
            memberMap[currentUserId] ?: currentUser?.displayName ?: "Siz"
        } else if (!income.createdBy.isNullOrEmpty()) {
            memberMap[income.createdBy] ?: "Bir Üye"
        } else {
            "Bilinmiyor"
        }
        
        tvCreator.text = "Kaydeden: $creatorName"
        tvCreatedAt.text = "Kaydetme Tarihi: " + dateTimeFormat.format(Date(income.createdAt))

        layoutCreator.visibility = View.VISIBLE
        layoutCreatedAt.visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_creator).visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.GONE

        // İkon renklerini yeşile çek ve person ikonunu ayarla
        val ivCreator = (layoutCreator as? LinearLayout)?.getChildAt(0) as? ImageView
        ivCreator?.setImageResource(R.drawable.ic_person)
        ivCreator?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        
        dialogView.findViewById<ImageView>(R.id.iv_detail_amount_icon)?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        dialogView.findViewById<ImageView>(R.id.iv_detail_date_icon)?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        dialogView.findViewById<ImageView>(R.id.iv_detail_created_at_icon)?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))

        val layoutAdminActions = dialogView.findViewById<View>(R.id.layout_admin_actions)
        if (canModify) {
            layoutAdminActions.visibility = View.VISIBLE
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_edit).apply {
                setOnClickListener {
                    dialog.dismiss()
                    val editDialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_add_payment, null, false)
                    setupIncomeDialog(editDialogView, income)
                }
            }
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_delete).apply {
                setOnClickListener {
                    dialog.dismiss()
                    showDeleteIncomeConfirmation(income)
                }
            }
        } else {
            layoutAdminActions.visibility = View.GONE
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid).visibility = View.GONE
        dialogView.findViewById<MaterialButton>(R.id.btn_detail_close).setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showDeleteIncomeConfirmation(income: Income) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_confirm_title)
        val tvMessage = dialogView.findViewById<TextView>(R.id.tv_confirm_message)
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        val btnNeutral = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_neutral)

        if (income.isRecurring) {
            tvTitle.text = "Tekrarlayan Gelir Silme"
            tvMessage.text = "'${income.name}' her ay tekrar eden bir gelir kaydıdır. Nasıl silmek istiyorsunuz?"
            btnYes.text = "Tümünü Sil (Gelecek/Geçmiş)"
            btnNeutral.text = "Sadece Bu Ayı Sil"
            btnNeutral.visibility = View.VISIBLE
            btnNo.text = "Vazgeç"

            btnYes.setOnClickListener {
                incomeViewModel.delete(income)
                requireContext().showCustomToast("Tüm tekrarlayan gelir kaydı silindi.", R.drawable.uygulama_logosu)
                PaymentWidgetProvider.refreshWidget(requireContext())
                dialog.dismiss()
            }

            btnNeutral.setOnClickListener {
                val selectedMonthTime = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis()
                val monthKey = CategoryUtils.getMonthKey(selectedMonthTime)
                val currentExcluded = income.excludedMonths
                val newExcluded = if (currentExcluded.isEmpty()) monthKey else "$currentExcluded,$monthKey"
                val updated = income.copy(excludedMonths = newExcluded, updatedAt = System.currentTimeMillis())
                incomeViewModel.update(updated)
                requireContext().showCustomToast("Sadece bu aya ait gelir kaydı gizlendi/silindi.", R.drawable.uygulama_logosu)
                PaymentWidgetProvider.refreshWidget(requireContext())
                dialog.dismiss()
            }

            btnNo.setOnClickListener { dialog.dismiss() }
        } else {
            tvTitle.text = "Kayıt Silinsin mi?"
            tvMessage.text = "'${income.name}' gelirini silmek istediğinizden emin misiniz?"
            btnYes.text = "Evet, Sil"
            btnNo.text = "Vazgeç"
            btnNeutral.visibility = View.GONE

            btnYes.setOnClickListener {
                incomeViewModel.delete(income)
                requireContext().showCustomToast("Gelir kaydı silindi.", R.drawable.uygulama_logosu)
                PaymentWidgetProvider.refreshWidget(requireContext())
                dialog.dismiss()
            }
            btnNo.setOnClickListener { dialog.dismiss() }
        }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showMonthYearPickerDialog(calendar: Calendar, onSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        dialogView.hideKeyboard()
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
}

@AndroidEntryPoint
class IncomeListChildFragment : Fragment() {
    private var _binding: RecyclerView? = null
    private val incomeViewModel: IncomeViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private lateinit var adapter: IncomeAdapter
    private var pagePosition: Int = 0
    private lateinit var monthFilteredIncomes: LiveData<List<Income>>

    companion object {
        fun newInstance(position: Int) = IncomeListChildFragment().apply {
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
        
        val rv = view.findViewById<RecyclerView>(R.id.rv_payments)
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.itemAnimator = null
        _binding = rv

        val prefs = requireContext().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val themeType = prefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT)
        val isDarkMode = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid

        adapter = IncomeAdapter(
            isTotalPage = (pagePosition == 2),
            currentUserId = currentUserId,
            themeType = themeType,
            isDarkMode = isDarkMode,
            onSelectionChanged = { id ->
                incomeViewModel.toggleSelection(id)
            }
        ) { income ->
            if (incomeViewModel.isSelectionMode.value == true) {
                incomeViewModel.toggleSelection(income.id)
            } else {
                (parentFragment as? IncomeFragment)?.showIncomeModernMenu(income)
            }
        }
        _binding?.adapter = adapter

        incomeViewModel.incomeListItems.observe(viewLifecycleOwner) { items ->
            val filtered = filterItemsForPage(items)
            adapter.submitList(filtered)
        }
    }

    private fun filterItemsForPage(items: List<IncomeListItem>): List<IncomeListItem> {
        val householdId = sharedViewModel.householdId.value
        var filtered = when {
            householdId.isNullOrEmpty() -> items
            pagePosition == 0 -> items.filter { !it.income.isShared }
            pagePosition == 1 -> items.filter { it.income.isShared }
            else -> items
        }

        categoryFilter?.let { cat ->
            filtered = filtered.filter { it.income.category == cat }
        }
        return filtered
    }

    private var categoryFilter: String? = null

    fun applyCategoryFilter(categoryName: String?) {
        categoryFilter = categoryName
        incomeViewModel.incomeListItems.value?.let {
            adapter.submitList(filterItemsForPage(it))
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    fun isSelectionModeActive(): Boolean {
        return incomeViewModel.isSelectionMode.value ?: false
    }

    fun getSelectedIncomes(): List<Income> {
        return incomeViewModel.getSelectedIncomes()
    }

    fun clearSelection() {
        incomeViewModel.clearSelection()
    }

    fun hasSelectedItems(): Boolean {
        return incomeViewModel.selectedIds.value?.isNotEmpty() ?: false
    }

    fun getPagePosition(): Int = pagePosition
}




