package com.my.butceyonetimi

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.my.butceyonetimi.databinding.FragmentSubscriptionsBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

@AndroidEntryPoint
class SubscriptionsFragment : Fragment() {

    private var _binding: FragmentSubscriptionsBinding? = null
    private val binding get() = _binding!!

    private val paymentViewModel: PaymentViewModel by viewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    
    private lateinit var adapter: PaymentListAdapter

    @javax.inject.Inject
    lateinit var syncManager: SyncManager

    private var currentSelectionModeActive = false

    fun isSelectionModeActive(): Boolean = currentSelectionModeActive

    private val selectionBackCallback by lazy {
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                clearSelection()
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSubscriptionsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        setupRecyclerView()
        setupFilterTabs()
        setupSelectionToolbar()
        
        setupBackPressBehavior()
        
        observeSubscriptions()

        binding.fabAddSubscription.setOnClickListener {
            checkExactAlarmPermissionAndShowAddDialog()
        }
    }

    private fun setupBackPressBehavior() {
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, selectionBackCallback)
    }

    private fun setupRecyclerView() {
        adapter = PaymentListAdapter(
            onItemClicked = { payment -> 
                if (adapter.getSelectedPayments().isNotEmpty()) {
                    adapter.toggleSelection(payment.id)
                } else {
                    showModernMenu(payment)
                }
            },
            onItemLongClicked = { payment ->
                adapter.toggleSelection(payment.id)
            },
            onSelectionChanged = { count -> updateSelectionUI(count) },
            onSelectAll = { payment ->
                adapter.selectAll()
            },
            onMarkPaid = { payment ->
                markPaymentAsPaid(payment)
            },
            onDelete = { payment ->
                deletePaymentItem(payment)
            },
            sharedViewModel = sharedViewModel,
            lifecycleOwner = viewLifecycleOwner,
            getCurrentFilterMode = { paymentViewModel.filterMode.value ?: FilterMode.ALL }
        )
        binding.rvSubscriptionsAll.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSubscriptionsAll.adapter = adapter
        
        sharedViewModel.memberMap.observe(viewLifecycleOwner) {
            adapter.setMemberMap(it)
        }
    }

    private fun setupSelectionToolbar() {
        binding.btnSelectAll.setOnClickListener {
            if (adapter.isAllSelected) {
                adapter.clearSelection()
            } else {
                adapter.selectAll()
            }
            updateSelectionUI(adapter.getSelectedPayments().size)
        }

        binding.btnMultiMarkPaid.setOnClickListener {
            val selected = adapter.getSelectedPayments()
            if (selected.isNotEmpty()) {
                showMultiPaidConfirmation(selected)
            }
        }

        binding.btnMultiDelete.setOnClickListener {
            val selected = adapter.getSelectedPayments()
            if (selected.isNotEmpty()) {
                showMultiDeleteConfirmation(selected)
            }
        }
    }

    private fun showMultiPaidConfirmation(selected: List<Payment>) {
        AlertDialog.Builder(requireContext())
            .setTitle("Toplu \u0130\u015flem")
            .setMessage("${selected.size} adet abonelik d\u00f6nemini tamamlamak istiyor musunuz?")
            .setPositiveButton("Evet") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
                    val currentTime = System.currentTimeMillis()
                    selected.forEach { payment ->
                        if (payment.isShared || !payment.householdId.isNullOrEmpty()) {
                            syncManager.sendPaymentNotice(payment)
                        }
                        val historyRecord = payment.copy(
                            id = 0,
                            remoteId = UUID.randomUUID().toString(),
                            isSubscription = false,
                            isActive = false,
                            isDeleted = false, // Geçmişe kopyalarken silindi değil, tamamlandı olarak işaretle
                            paidBy = currentUserId,
                            completionDate = currentTime,
                            updatedBy = currentUserId,
                            updatedAt = currentTime
                        )
                        paymentViewModel.insert(historyRecord)
                        val calendar = Calendar.getInstance().apply { 
                            timeInMillis = payment.paymentDate
                            when (payment.subscriptionType) {
                                "Ayl\u0131k" -> add(Calendar.MONTH, 1)
                                "Y\u0131ll\u0131k" -> add(Calendar.YEAR, 1)
                                "Haftal\u0131k" -> add(Calendar.DAY_OF_YEAR, 7)
                                else -> add(Calendar.MONTH, 1)
                            }
                        }
                        paymentViewModel.update(
                            payment.copy(
                                paymentDate = calendar.timeInMillis,
                                updatedBy = currentUserId,
                                updatedAt = currentTime
                            )
                        )
                    }
                }
                clearSelection()
            }
            .setNegativeButton("\u0130ptal", null)
            .show()
    }

    private fun getModifiablePayments(payments: List<Payment>): List<Payment> {
        val currentUser = FirebaseAuth.getInstance().currentUser
        val currentUserId = currentUser?.uid
        val isAdmin = paymentViewModel.isAdmin.value ?: false
        
        return payments.filter { payment ->
            val isCreatorOrAdmin = payment.createdBy == null || payment.createdBy == currentUserId || !payment.isShared || isAdmin
            isCreatorOrAdmin
        }
    }

    private fun showMultiDeleteConfirmation(payments: List<Payment>) {
        if (payments.isEmpty()) return

        val modifiablePayments = getModifiablePayments(payments)
        if (modifiablePayments.isEmpty()) {
            requireContext().showCustomToast("Se\u00e7ti\u011finiz kay\u0131tlar\u0131 silme yetkiniz yok.")
            clearSelection()
            return
        }

        AlertDialog.Builder(requireContext())
            .setTitle("Toplu Silme")
            .setMessage("${modifiablePayments.size} adet aboneli\u011fi silmek istedi\u011finizden emin misiniz?")
            .setPositiveButton("Sil") { _, _ ->
                modifiablePayments.forEach { paymentViewModel.deletePermanently(it) }
                clearSelection()
            }
            .setNegativeButton("\u0130ptal", null)
            .show()
    }

    fun clearSelection() {
        if (::adapter.isInitialized) adapter.clearSelection()
        updateSelectionUI(0)
    }

    private fun updateSelectionUI(count: Int) {
        currentSelectionModeActive = count > 0 || adapter.isSelectionModeActive
        selectionBackCallback.isEnabled = currentSelectionModeActive

        if (currentSelectionModeActive) {
            binding.layoutSelectionHeader.visibility = View.VISIBLE
            binding.cardSelectionToolbar.visibility = View.VISIBLE
            binding.btnSelectAll.visibility = View.VISIBLE
        } else {
            binding.layoutSelectionHeader.visibility = View.GONE
            binding.cardSelectionToolbar.visibility = View.GONE
            binding.btnSelectAll.visibility = View.GONE
        }
    }

    private fun observeSubscriptions() {
        paymentViewModel.allSubscriptions.observe(viewLifecycleOwner) { allSubs ->
            updateList(allSubs, paymentViewModel.filterMode.value ?: FilterMode.ALL)
        }
        
        paymentViewModel.filterMode.observe(viewLifecycleOwner) { mode ->
            updateList(paymentViewModel.allSubscriptions.value ?: emptyList(), mode)
        }
    }

    private fun updateList(allSubs: List<Payment>, mode: FilterMode) {
        val filtered = allSubs.filter { p ->
            mode == FilterMode.ALL ||
            (mode == FilterMode.PERSONAL && !p.isShared) ||
            (mode == FilterMode.HOUSEHOLD && p.isShared)
        }.sortedBy { it.paymentDate }
        
        adapter.submitList(filtered)
    }

    private fun setupFilterTabs() {
        sharedViewModel.householdId.observe(viewLifecycleOwner) { hId ->
            if (!hId.isNullOrEmpty()) {
                binding.tabLayoutFilter.visibility = View.VISIBLE
                binding.tabLayoutFilter.clearOnTabSelectedListeners()
                
                val currentMode = paymentViewModel.filterMode.value ?: FilterMode.ALL
                val tabIndex = when(currentMode) {
                    FilterMode.PERSONAL -> 0
                    FilterMode.HOUSEHOLD -> 1
                    FilterMode.ALL -> 2
                }
                binding.tabLayoutFilter.getTabAt(tabIndex)?.select()

                binding.tabLayoutFilter.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                    override fun onTabSelected(tab: TabLayout.Tab?) {
                        val mode = when(tab?.position) {
                            0 -> FilterMode.PERSONAL
                            1 -> FilterMode.HOUSEHOLD
                            2 -> FilterMode.ALL
                            else -> FilterMode.ALL
                        }
                        paymentViewModel.setFilterMode(mode)
                    }
                    override fun onTabUnselected(tab: TabLayout.Tab?) {}
                    override fun onTabReselected(tab: TabLayout.Tab?) {}
                })
            } else {
                binding.tabLayoutFilter.visibility = View.GONE
                paymentViewModel.setFilterMode(FilterMode.PERSONAL)
            }
        }
    }

    private fun checkExactAlarmPermissionAndShowAddDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = requireContext().getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!alarmManager.canScheduleExactAlarms()) {
                AlertDialog.Builder(requireContext())
                    .setTitle("Tam Zamanl\u0131 Bildirim \u0130zni")
                    .setMessage("\u00d6demelerinizin tam vaktinde bildirilmesi i\u00e7in 'Tam Zamanl\u0131 Alarm' izni vermeniz gerekmektedir. Ayarlara gitmek ister misiniz?")
                    .setPositiveButton("Ayarlar") { _, _ ->
                        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                        startActivity(intent)
                    }
                    .setNegativeButton("\u0130ptal", null)
                    .show()
                return
            }
        }
        showAddSubscriptionDialog()
    }

    private fun parseFormattedAmount(amountStr: String): Double {
        return try {
            val cleanString = amountStr.replace(".", "").replace(",", ".")
            cleanString.toDouble()
        } catch (e: Exception) {
            0.0
        }
    }

    internal fun showModernMenu(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null)
        val dialog = AlertDialog.Builder(requireContext()).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)

        val currentUser = FirebaseAuth.getInstance().currentUser
        val currentUserId = currentUser?.uid
        val isAdmin = paymentViewModel.isAdmin.value ?: false
        val isCreatorOrAdmin = payment.createdBy == null || payment.createdBy == currentUserId || !payment.isShared || isAdmin

        // Populate Details
        dialogView.findViewById<TextView>(R.id.tv_detail_name).text = payment.name
        dialogView.findViewById<TextView>(R.id.tv_detail_category).text = payment.category
        
        val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        try { amountFormat.currency = java.util.Currency.getInstance(payment.currencyCode) } catch (e: Exception) {}
        val prefixView = dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix)
        if (prefixView != null) prefixView.text = "\u00d6deme Tutar\u0131: "
        dialogView.findViewById<TextView>(R.id.tv_detail_amount).text = amountFormat.format(payment.amount)
        
        val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
        if (tvAmountTry != null) {
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            if (payment.currencyCode != "TRY" && rates.containsKey(payment.currencyCode)) {
                val rate = rates[payment.currencyCode] ?: 1.0
                val expectedTRY = payment.amount * rate
                val tryFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                try { tryFormat.currency = java.util.Currency.getInstance("TRY") } catch(e:Exception){}
                tvAmountTry.text = "(≈ ${tryFormat.format(expectedTRY)})"
                tvAmountTry.visibility = View.VISIBLE
            } else {
                tvAmountTry.visibility = View.GONE
            }
        }
        
        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = dateFormat.format(Date(payment.paymentDate))

        val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
        tvCategoryIcon.text = "\uD83D\uDCC5" 

        val layoutCreator = dialogView.findViewById<View>(R.id.layout_detail_creator)
        val tvCreator = dialogView.findViewById<TextView>(R.id.tv_detail_creator)
        
        if (!payment.createdBy.isNullOrEmpty() && payment.isShared) {
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val creatorName = if (payment.createdBy == currentUserId) {
                memberMap[currentUserId] ?: currentUser?.displayName ?: "Siz"
            } else {
                memberMap[payment.createdBy] ?: "Bir \u00dcye"
            }
            val tvCreatedAt = dialogView.findViewById<TextView>(R.id.tv_detail_created_at)
            tvCreator.text = "Olu\u015fturan: $creatorName"
            tvCreatedAt.text = "Olu\u015fturma Tarihi: ${dateFormat.format(Date(payment.createdAt))}"



            dialogView.findViewById<View>(R.id.layout_detail_creator).visibility = View.VISIBLE
            dialogView.findViewById<View>(R.id.divider_creator).visibility = View.VISIBLE
        } else {
            layoutCreator.visibility = View.GONE
            dialogView.findViewById<View>(R.id.divider_creator).visibility = View.GONE
        }

        val layoutAdminActions = dialogView.findViewById<View>(R.id.layout_admin_actions)
        if (isCreatorOrAdmin) {
            layoutAdminActions.visibility = View.VISIBLE
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_edit).setOnClickListener {
                dialog.dismiss()
                showEditDialog(payment)
            }
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_delete).setOnClickListener {
                dialog.dismiss()
                showDeleteConfirmationWithNewDesign(payment)
            }
        } else {
            layoutAdminActions.visibility = View.GONE
        }

        val btnMarkPaid = dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid)
        btnMarkPaid.text = "D\u00f6nemi Tamamla"
        btnMarkPaid.setOnClickListener {
            dialog.dismiss()
            markAsPaidManually(payment)
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_detail_close).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun markAsPaidManually(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_paid, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)

        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "'${payment.name}' aboneli\u011finin bu d\u00f6nemini tamamlamak istiyor musunuz? Tarih bir sonraki periyoda uzat\u0131lacakt\u0131r."
        
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
                val currentTime = System.currentTimeMillis()
                if (payment.isShared || !payment.householdId.isNullOrEmpty()) {
                    syncManager.sendPaymentNotice(payment)
                }

                val historyRecord = payment.copy(
                    id = 0,
                    remoteId = UUID.randomUUID().toString(),
                    isSubscription = false,
                    isActive = false,
                    isDeleted = true,
                    paidBy = currentUserId,
                    completionDate = currentTime,
                    updatedBy = currentUserId,
                    updatedAt = currentTime
                )
                paymentViewModel.insert(historyRecord)
                val calendar = Calendar.getInstance().apply { 
                    timeInMillis = payment.paymentDate
                    when (payment.subscriptionType) {
                        "Y\u0131ll\u0131k Abonelik" -> add(Calendar.YEAR, 1)
                        "Ayl\u0131k Abonelik" -> add(Calendar.MONTH, 1)
                        "Haftal\u0131k Abonelik" -> add(Calendar.WEEK_OF_YEAR, 1)
                        else -> add(Calendar.MONTH, 1)
                    }
                }
                paymentViewModel.update(
                    payment.copy(
                        paymentDate = calendar.timeInMillis,
                        updatedBy = currentUserId,
                        updatedAt = currentTime
                    )
                )
                
                context.showCustomToast("Abonelik d\u00f6nemi ba\u015far\u0131yla g\u00fcncellendi.")
                dialog.dismiss()
            }
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    internal fun showDeleteConfirmationWithNewDesign(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)

        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "'${payment.name}' aboneli\u011fini silmek istedi\u011finizden emin misiniz? Bu i\u015flem geri al\u0131namaz."
        
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).setOnClickListener {
            paymentViewModel.delete(payment)
            dialog.dismiss()
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showAddSubscriptionDialog() {
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_payment, null)
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        
        // Performans için isim listesini bir kez al ve hafızada tut
        val distinctNames = paymentViewModel.allPayments.value?.filter { it.isSubscription }?.map { it.name }?.distinct() ?: emptyList()
        SmartTextWatcher.applySuggestion(etName, distinctNames)

        val tilName = dialogView.findViewById<TextInputLayout>(R.id.til_payment_name)
        tilName.hint = "🔄 Abonelik Adı"

        SmartTextWatcher.applyAmountFormatting(etAmount)

        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        val tvSelectedDate = dialogView.findViewById<TextView>(R.id.tv_selected_date)
        val btnDate = dialogView.findViewById<Button>(R.id.btn_select_date)
        val btnTime = dialogView.findViewById<Button>(R.id.btn_select_time)
        val cbShared = dialogView.findViewById<CheckBox>(R.id.cb_share_with_family)
        val cardSharing = dialogView.findViewById<View>(R.id.card_sharing_option)
        val layoutSub = dialogView.findViewById<LinearLayout>(R.id.layout_subscription_type)
        val spinnerSub = dialogView.findViewById<Spinner>(R.id.spinner_subscription_type)
        
        val hId = sharedViewModel.householdId.value
        cardSharing.visibility = if (!hId.isNullOrEmpty()) View.VISIBLE else View.GONE
        cbShared.isChecked = !hId.isNullOrEmpty()
        cbShared.setOnCheckedChangeListener { _, _ -> dialogView.hideKeyboard() }
        
        val commonOnItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) { 
                if (!etName.hasFocus() && !etAmount.hasFocus()) {
                    dialogView.hideKeyboard() 
                }
            }
            override fun onNothingSelected(p0: AdapterView<*>?) {}
        }
        spinnerCurrency.onItemSelectedListener = commonOnItemSelectedListener
        spinnerSub.onItemSelectedListener = commonOnItemSelectedListener

        spinnerCurrency.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        spinnerSub.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        
        dialogView.findViewById<View>(R.id.cb_reminder).visibility = View.VISIBLE
        
        layoutSub.visibility = View.VISIBLE
        spinnerSub.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.SUBSCRIPTION_TYPES_LIST)
        
        dialogView.findViewById<View>(R.id.spinner_payment_category).visibility = View.GONE
        dialogView.findViewById<View>(R.id.tv_category_label).visibility = View.GONE
        dialogView.findViewById<View>(R.id.card_extra_features).visibility = View.GONE
        
        spinnerCurrency.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)
        val defaultCurrency = SettingsFragment.getDefaultCurrency(requireContext())
        spinnerCurrency.setSelection(Constants.CURRENCIES_LIST.indexOf(defaultCurrency).coerceAtLeast(0))
        
        val tempCalendar = Calendar.getInstance()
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
        
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        dialogView.findViewById<View>(R.id.btn_dialog_save).setOnClickListener {
            val name = etName.text.toString(); val amountStr = etAmount.text.toString()
            if (name.isNotEmpty() && amountStr.isNotEmpty()) {
                val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
                val isShared = cbShared.isChecked
                val sharedHouseholdId = if (isShared) hId else null
                val sub = Payment(
                    name = name,
                    amount = parseFormattedAmount(amountStr),
                    paymentDate = tempCalendar.timeInMillis,
                    currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                    category = "Abonelik",
                    isSubscription = true,
                    subscriptionType = Constants.SUBSCRIPTION_TYPES_LIST[spinnerSub.selectedItemPosition],
                    isShared = isShared,
                    createdBy = currentUserId,
                    householdId = sharedHouseholdId
                )

                fun performSave() {
                    lifecycleScope.launch { 
                        paymentViewModel.insertPayment(sub)
                        dialog.dismiss()
                    }
                }

                performSave()
            } else {
                context.showCustomToast("L\u00fctfen t\u00fcm alanlar\u0131 doldurun")
            }
        }
        dialogView.findViewById<View>(R.id.btn_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showEditDialog(payment: Payment) {
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_payment, null)
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        
        // Performans için isim listesini bir kez al ve hafızada tut
        val distinctNames = paymentViewModel.allPayments.value?.filter { it.isSubscription }?.map { it.name }?.distinct() ?: emptyList()
        SmartTextWatcher.applySuggestion(etName, distinctNames)

        val tilName = dialogView.findViewById<TextInputLayout>(R.id.til_payment_name)
        tilName.hint = "🔄 Abonelik Adı"

        SmartTextWatcher.applyAmountFormatting(etAmount)

        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        val tvSelectedDate = dialogView.findViewById<TextView>(R.id.tv_selected_date)
        val btnDate = dialogView.findViewById<Button>(R.id.btn_select_date)
        val btnTime = dialogView.findViewById<Button>(R.id.btn_select_time)
        val cbShared = dialogView.findViewById<CheckBox>(R.id.cb_share_with_family)
        val cardSharing = dialogView.findViewById<View>(R.id.card_sharing_option)
        val layoutSub = dialogView.findViewById<LinearLayout>(R.id.layout_subscription_type)
        val spinnerSub = dialogView.findViewById<Spinner>(R.id.spinner_subscription_type)
        
        val cardExtraFeatures = dialogView.findViewById<View>(R.id.card_extra_features)
        val cbIsSubscription = dialogView.findViewById<View>(R.id.cb_is_subscription)

        dialogView.findViewById<View>(R.id.spinner_payment_category).visibility = View.GONE
        dialogView.findViewById<View>(R.id.tv_category_label).visibility = View.GONE
        
        cardExtraFeatures.visibility = View.GONE // Abonelik düzenlemede taksit alanı hiç görünmesin
        cbIsSubscription.visibility = View.GONE // Düzenleme ekranında Abonelik checkbox kaldırıldı

        val hId = sharedViewModel.householdId.value
        cardSharing.visibility = if (!hId.isNullOrEmpty()) View.VISIBLE else View.GONE
        cbShared.isChecked = !hId.isNullOrEmpty()
        cbShared.setOnCheckedChangeListener { _, _ -> dialogView.hideKeyboard() }
        
        val commonOnItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) { 
                if (!etName.hasFocus() && !etAmount.hasFocus()) {
                    dialogView.hideKeyboard() 
                }
            }
            override fun onNothingSelected(p0: AdapterView<*>?) {}
        }
        spinnerCurrency.onItemSelectedListener = commonOnItemSelectedListener
        spinnerSub.onItemSelectedListener = commonOnItemSelectedListener

        spinnerCurrency.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        spinnerSub.setOnTouchListener { v, event ->
            if (event.action == android.view.MotionEvent.ACTION_DOWN) {
                dialogView.hideKeyboard()
                v.performClick()
            }
            false
        }
        
        spinnerCurrency.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)
        spinnerCurrency.setSelection(Constants.CURRENCIES_LIST.indexOf(payment.currencyCode).coerceAtLeast(0))
        
        etName.setText(payment.name)
        val trSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
        val initFormat = DecimalFormat("0.##", trSymbols)
        etAmount.setText(initFormat.format(payment.amount))
        
        val tempCalendar = Calendar.getInstance().apply { timeInMillis = payment.paymentDate; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val format = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()); tvSelectedDate.text = format.format(tempCalendar.time)
        
        btnDate.setOnClickListener { 
            dialogView.hideKeyboard()
            showWheelDatePickerDialog(tempCalendar) { tvSelectedDate.text = format.format(tempCalendar.time) } 
        }
        btnTime.setOnClickListener { 
            dialogView.hideKeyboard()
            showWheelTimePickerDialog(tempCalendar) { tvSelectedDate.text = format.format(tempCalendar.time) } 
        }
        
        val dialog = AlertDialog.Builder(requireContext()).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent); dialog.setView(dialogView)
        dialogView.findViewById<TextView>(R.id.tv_dialog_title).text = "Kayd\u0131 G\u00fcncelle"
        val btnSave = dialogView.findViewById<MaterialButton>(R.id.btn_dialog_save)
        btnSave.text = "G\u00fcncelle"; btnSave.setIconResource(R.drawable.ic_paid_modern)
        
        btnSave.setOnClickListener {
            val isShared = cbShared.isChecked
            val sharedHouseholdId = if (isShared) hId else null
            val updated = payment.copy(
                name = etName.text.toString(),
                amount = parseFormattedAmount(etAmount.text.toString()),
                paymentDate = tempCalendar.timeInMillis,
                currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                subscriptionType = Constants.SUBSCRIPTION_TYPES_LIST[spinnerSub.selectedItemPosition],
                isShared = isShared,
                householdId = sharedHouseholdId,
                updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                updatedAt = System.currentTimeMillis()
            )

            fun performUpdate() {
                paymentViewModel.update(updated)
                dialog.dismiss()
            }

            performUpdate()
        }
        dialogView.findViewById<View>(R.id.btn_dialog_cancel).setOnClickListener { dialog.dismiss() }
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

        val months = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        val dayNameFormat = SimpleDateFormat("EEEE", Locale("tr"))
        
        npDay.visibility = View.VISIBLE
        tvDayName.visibility = View.VISIBLE

        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = months; npMonth.value = calendar.get(Calendar.MONTH)
        npYear.minValue = 2024; npYear.maxValue = 2035; npYear.value = calendar.get(Calendar.YEAR)

        val updateDaysAndName = {
            val maxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            npDay.minValue = 1
            npDay.maxValue = maxDay
            if (npDay.value > maxDay) npDay.value = maxDay
            tvDayName.text = dayNameFormat.format(calendar.time)
        }

        updateDaysAndName()
        npDay.value = calendar.get(Calendar.DAY_OF_MONTH)

        npMonth.setOnValueChangedListener { _, _, newVal -> calendar.set(Calendar.MONTH, newVal); updateDaysAndName() }
        npYear.setOnValueChangedListener { _, _, newVal -> calendar.set(Calendar.YEAR, newVal); updateDaysAndName() }
        npDay.setOnValueChangedListener { _, _, newVal -> calendar.set(Calendar.DAY_OF_MONTH, newVal); updateDaysAndName() }

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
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
        npMinute.minValue = 0; npMinute.maxValue = 59; npMinute.setFormatter { i -> String.format(java.util.Locale.getDefault(), "%02d", i) }; npMinute.value = mMinute
        npHour.setOnValueChangedListener { _, _, newVal -> calendar.set(Calendar.HOUR_OF_DAY, newVal) }
        npMinute.setOnValueChangedListener { _, _, newVal -> calendar.set(Calendar.MINUTE, newVal) }
        // Setting the initial rounded values to the calendar just in case they don't scroll
        calendar.set(Calendar.HOUR_OF_DAY, mHour)
        calendar.set(Calendar.MINUTE, mMinute)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            onTimeSelected()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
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

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Geçmiş Tarihli Abonelik"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Oluşturmak istediğiniz abonelik kaydı geçmiş bir tarihe aittir. Onaylıyor musunuz?"
        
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

    private fun markPaymentAsPaid(payment: Payment) {
        markAsPaidManually(payment)
    }
    
    private fun deletePaymentItem(payment: Payment) {
        showMultiDeleteConfirmation(listOf(payment))
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}


