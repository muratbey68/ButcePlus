package com.my.butceyonetimi

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import android.widget.TextView
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.toColorInt
import com.google.android.material.card.MaterialCardView
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import androidx.activity.OnBackPressedCallback
import com.my.butceyonetimi.databinding.DialogAddVehicleExpenseBinding
import com.my.butceyonetimi.databinding.FragmentVehicleExpenseBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import java.util.Calendar

@AndroidEntryPoint
class VehicleExpenseFragment : Fragment() {
    private var _binding: FragmentVehicleExpenseBinding? = null
    private val binding get() = _binding!!
    private val viewModel: VehicleViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private lateinit var adapter: VehicleExpenseAdapter
    private val expandedStates = mutableMapOf<Int, Boolean>()
    private var currentVehicles: List<Vehicle> = emptyList()
    private var currentExpenses: List<VehicleExpense> = emptyList()
    private var searchQuery: String = ""

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVehicleExpenseBinding.inflate(inflater, container, false)
        return binding.root
    }

    private fun setupSelectionHeader() {
        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_select_all).setOnClickListener {
            val visibleIds = currentExpenses.filter { expandedStates[it.vehicleId] == true }.map { it.id }
            val selectedItems = viewModel.selectedItems.value
            if (visibleIds.isNotEmpty() && visibleIds.all { selectedItems.contains(it) }) {
                viewModel.clearSelectedItems()
            } else {
                viewModel.selectAll(visibleIds)
            }
        }

        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_multi_delete).setOnClickListener {
            val expensesToDelete = currentExpenses.filter { viewModel.selectedItems.value.contains(it.id) }
            if (expensesToDelete.isNotEmpty()) {
                showModernConfirmationDialog(
                    title = "Seçilenleri Sil",
                    message = "${expensesToDelete.size} adet gider kaydını silmek istediğinizden emin misiniz?\n\nBu işlem geri alınamaz.",
                    iconResId = R.drawable.ic_delete,
                    iconColor = "#F44336",
                    iconBgColor = "#FFEBEE",
                    onConfirm = {
                        viewModel.deleteExpenses(expensesToDelete)
                        viewModel.clearSelection()
                        context?.showCustomToast("Seçilen giderler silindi", R.drawable.uygulama_logosu)
                    }
                )
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        setupRecyclerView()
        setupSelectionHeader()
        setupSearch()
        observeViewModel()

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.isSelectionMode.value) {
                    viewModel.clearSelection()
                } else if (searchQuery.isNotEmpty()) {
                    binding.etSearchExpense.setText("")
                    binding.etSearchExpense.clearFocus()
                    binding.root.hideKeyboard()
                } else {
                    isEnabled = false
                    requireActivity().onBackPressed()
                }
            }
        })

        binding.fabAddVehicleExpense.setOnClickListener {
            showAddExpenseDialog()
        }
    }

    private fun setupSearch() {
        binding.etSearchExpense.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val wasSearching = searchQuery.isNotEmpty()
                searchQuery = s?.toString() ?: ""
                val isSearching = searchQuery.isNotEmpty()

                if (wasSearching && !isSearching) {
                    expandedStates.clear()
                    binding.btnClearSearch.visibility = View.GONE
                    updateList(scrollToTop = true)
                } else {
                    binding.btnClearSearch.visibility = if (isSearching) View.VISIBLE else View.GONE
                    updateList()
                }
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchExpense.setText("")
            binding.etSearchExpense.clearFocus()
            binding.root.hideKeyboard()
        }
    }

    private fun setupRecyclerView() {
        adapter = VehicleExpenseAdapter(
            onItemClick = { expense ->
                showExpenseOptions(expense)
            },
            onHeaderClick = { vehicleId ->
                val currentState = expandedStates[vehicleId] ?: false
                expandedStates[vehicleId] = !currentState
                updateList()
            },
            onItemLongClick = { expense ->
                viewModel.setSelectionMode(true)
                viewModel.toggleSelection(expense.id)
            },
            onSelectionToggle = { expense ->
                viewModel.toggleSelection(expense.id)
            }
        )
        binding.rvVehicleExpenses.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@VehicleExpenseFragment.adapter
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.vehicles.collectLatest { vehicles ->
                currentVehicles = vehicles
                updateList()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.getAllExpenses().collectLatest { list ->
                currentExpenses = list
                updateList()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isSelectionMode.collectLatest { isSelectionMode ->
                binding.layoutSelectionHeader.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
                adapter.setSelectionState(isSelectionMode, viewModel.selectedItems.value)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.selectedItems.collectLatest { selectedItems ->
                binding.layoutSelectionHeader.findViewById<TextView>(R.id.tv_selection_count)?.text = "${selectedItems.size} kayıt seçildi"
                
                // Seçilen kayıtların toplamını hesapla
                val totalAmount = currentExpenses.filter { selectedItems.contains(it.id) }.sumOf { it.amount }
                val format = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                val label = if (selectedItems.size > 1) "Seçilen Kayıtlar Toplamı" else "Seçilen Kayıt Toplamı"
                binding.layoutSelectionHeader.findViewById<TextView>(R.id.tv_selection_total)?.text = "$label: ${format.format(totalAmount)}"

                adapter.setSelectionState(viewModel.isSelectionMode.value, selectedItems)
            }
        }
    }

    private fun updateList(scrollToTop: Boolean = false) {
        val newList = mutableListOf<ExpenseListItem>()
        
        // Filter expenses based on search query
        val filteredExpenses = if (searchQuery.isEmpty()) {
            currentExpenses
        } else {
            val query = searchQuery.lowercase(Locale("tr", "TR"))
            currentExpenses.filter { expense ->
                expense.description.lowercase(Locale("tr", "TR")).contains(query) ||
                        (expense.details?.lowercase(Locale("tr", "TR"))?.contains(query) ?: false)
            }
        }
        
        // Group expenses by vehicleId
        val groupedExpenses = filteredExpenses.groupBy { it.vehicleId }
        
        // Filter vehicles that have expenses and sort them by expense count (most records first)
        val vehiclesWithExpenses = currentVehicles.filter { groupedExpenses.containsKey(it.id) }
            .sortedByDescending { groupedExpenses[it.id]?.size ?: 0 }
            
        // Initial state: Expand the one with most records if no state exists yet
        if (expandedStates.isEmpty() && vehiclesWithExpenses.isNotEmpty() && searchQuery.isEmpty()) {
            vehiclesWithExpenses.forEachIndexed { index, vehicle ->
                expandedStates[vehicle.id] = index == 0
            }
        }
        
        // Auto-expand all matching headers when searching
        if (searchQuery.isNotEmpty()) {
            vehiclesWithExpenses.forEach { vehicle ->
                expandedStates[vehicle.id] = true
            }
        } else if (expandedStates.values.all { it }) {
             // Optional: If search is cleared, we might want to keep some expanded, 
             // but let's leave it as is for now or reset to default if desired.
        }

        vehiclesWithExpenses.forEach { vehicle ->
            val expenses = groupedExpenses[vehicle.id] ?: emptyList()
            val totalAmount = expenses.sumOf { it.amount }
            val isExpanded = expandedStates[vehicle.id] ?: false
            
            newList.add(ExpenseListItem.Header(vehicle, expenses.size, totalAmount, isExpanded))
            if (isExpanded) {
                // Sort expenses within the group by date (newest first)
                expenses.sortedByDescending { it.date }.forEach { 
                    newList.add(ExpenseListItem.ExpenseItem(it)) 
                }
            }
        }
        adapter.submitList(newList) {
            if (scrollToTop) {
                binding.rvVehicleExpenses.post {
                    binding.rvVehicleExpenses.scrollToPosition(0)
                }
            }
        }
    }


    private fun showExpenseOptions(expense: VehicleExpense) {
        if (expense.maintenanceId != null) {
            showMaintenanceDetail(expense.maintenanceId)
        } else {
            showExpenseDetail(expense)
        }
    }

    private fun showExpenseDetail(expense: VehicleExpense) {
        val binding = com.my.butceyonetimi.databinding.DialogPaymentDetailViewBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(binding.root)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val greenColor = android.graphics.Color.parseColor("#4CAF50")
        binding.tvDetailCategoryIcon.text = "💸"
        binding.cvCategoryIcon.setCardBackgroundColor(greenColor)
        
        val vehicle = viewModel.vehicles.value.find { it.id == expense.vehicleId }
        val vehicleInfo = if (vehicle != null) {
            val bm = "${vehicle.brand ?: ""} ${vehicle.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${vehicle.plate})" else vehicle.plate
        } else {
            "Araç Bilgisi Yok"
        }
        
        binding.tvDetailName.text = expense.description
        val categoryPrefix = expense.category ?: "Araç Gideri"
        binding.tvDetailCategory.text = "$categoryPrefix • $vehicleInfo"
        
        val currencyFormat = java.text.DecimalFormat("#,##0.00 ₺", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
        binding.tvDetailAmountPrefix.text = "Gider Tutarı: "
        binding.tvDetailAmount.text = currencyFormat.format(expense.amount)
        binding.ivDetailAmountIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)

        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        val sdfDateTime = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())

        // Ödeme Tarihi satırını gizle
        binding.ivDetailDateIcon.visibility = View.GONE
        binding.tvDetailDate.visibility = View.GONE
        binding.dividerDate.visibility = View.GONE
        binding.tvDetailReminder.visibility = View.GONE

        // 1. Gider Tutarı (Zaten üstte)
        binding.dividerAmount.visibility = View.VISIBLE

        // 2. Gider Tarihi (İşlem Tarihi)
        binding.layoutDetailTransactionDate.visibility = View.VISIBLE
        binding.tvDetailTransactionDate.text = "Gider Tarihi: ${sdf.format(java.util.Date(expense.date))}"
        binding.ivDetailTransactionDateIcon.setImageResource(R.drawable.ic_upcoming)
        binding.ivDetailTransactionDateIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.dividerTransactionDate.visibility = View.VISIBLE

        // Kilometre
        if (expense.mileage != null && expense.mileage > 0) {
            binding.layoutDetailMileage.visibility = View.VISIBLE
            binding.ivDetailMileageIcon.setImageResource(R.drawable.ic_speedometer_modern)
            binding.ivDetailMileageIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.tvDetailMileage.text = "Araç Kilometresi: ${java.text.DecimalFormat("#,### KM", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR"))).format(expense.mileage)}"
            binding.dividerMileage.visibility = View.VISIBLE
        } else {
            binding.layoutDetailMileage.visibility = View.GONE
            binding.dividerMileage.visibility = View.GONE
        }

        // 3. Gider Detayı
        if (!expense.details.isNullOrBlank()) {
            binding.layoutDetailNotes.visibility = View.VISIBLE
            binding.tvDetailNotes.text = "Gider Detayı: ${expense.details}"
            binding.ivDetailNotesIcon.setImageResource(R.drawable.ic_summary_modern)
            binding.ivDetailNotesIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.dividerNotes.visibility = View.VISIBLE
        } else {
            binding.layoutDetailNotes.visibility = View.GONE
            binding.dividerNotes.visibility = View.GONE
        }

        // Payer / Servis gizle
        binding.layoutDetailPayer.visibility = View.GONE

        // Oluşturan Bilgisi
        val currentUserId = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        val isAdmin = sharedViewModel.isAdmin.value == true
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

        val creatorName = if (expense.createdBy == currentUserId) {
            memberMap[currentUserId] ?: "Siz"
        } else if (!expense.createdBy.isNullOrEmpty()) {
            memberMap[expense.createdBy] ?: "Bir Üye"
        } else {
            "Bilinmiyor"
        }

        // 4. Oluşturma Tarihi
        binding.layoutDetailCreatedAt.visibility = View.VISIBLE
        binding.ivDetailCreatedAtIcon.setImageResource(R.drawable.ic_history_modern)
        binding.ivDetailCreatedAtIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${sdfDateTime.format(java.util.Date(expense.createdAt))}"
        binding.dividerCreatedAt.visibility = View.VISIBLE

        // 5. Kaydeden
        binding.layoutDetailCreator.visibility = View.VISIBLE
        binding.ivDetailCreatorIcon.setImageResource(R.drawable.ic_person)
        binding.ivDetailCreatorIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailCreator.text = "Kaydeden: $creatorName"
        binding.dividerCreator.visibility = View.VISIBLE

        // Reorder to place Kaydeden and Kaydetme Tarihi at the bottom
        val detailParent = binding.layoutDetailCreator.parent as LinearLayout
        detailParent.removeView(binding.layoutDetailCreator)
        detailParent.removeView(binding.dividerCreator)
        detailParent.removeView(binding.layoutDetailCreatedAt)
        detailParent.removeView(binding.dividerCreatedAt)
        
        detailParent.addView(binding.layoutDetailCreator)
        detailParent.addView(binding.dividerCreator)
        detailParent.addView(binding.layoutDetailCreatedAt)
        
        // Unified Text Styling & Spacing
        val defaultColor = binding.tvDetailName.currentTextColor
        val textViews = listOf(
            binding.tvDetailAmountPrefix, binding.tvDetailAmount,
            binding.tvDetailMileage, binding.tvDetailTransactionDate, 
            binding.tvDetailNotes, binding.tvDetailCreatedAt, binding.tvDetailCreator
        )
        textViews.forEach {
            it.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Body1)
            // Programmatic font size overrides removed to respect XML standards.
            it.setTextColor(defaultColor)
            it.alpha = 1.0f
        }

        // Adjust vertical spacing to match vehicle details
        val dividers = listOf(
            binding.dividerAmount, binding.dividerDate, binding.dividerMileage,
            binding.dividerTransactionDate, binding.dividerNotes, binding.dividerCreator,
            binding.dividerCreatedAt
        )
        val margin4dp = (4 * resources.displayMetrics.density).toInt()
        dividers.forEach {
            val params = it.layoutParams as ViewGroup.MarginLayoutParams
            params.topMargin = margin4dp
            params.bottomMargin = margin4dp
            it.layoutParams = params
        }

        val canModify = (expense.createdBy == null || expense.createdBy == currentUserId) || isAdmin

        if (canModify) {
            binding.layoutAdminActions.visibility = View.VISIBLE
            binding.btnDetailEdit.setOnClickListener {
                dialog.dismiss()
                showEditExpenseDialog(expense)
            }

            binding.btnDetailDelete.setOnClickListener {
                dialog.dismiss()
                showDeleteExpenseConfirmation(expense)
            }
        } else {
            binding.layoutAdminActions.visibility = View.GONE
        }

        binding.btnDetailClose.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(android.view.Gravity.CENTER)
        }
    }

    private fun showEditExpenseDialog(expense: VehicleExpense) {
        val dialogBinding = DialogAddVehicleExpenseBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.tvDialogTitle.text = "Gideri Düzenle"
        
        // Vehicle selection
        val vehicles = viewModel.vehicles.value
        val vehicleItems = vehicles.map { 
            val bm = "${it.brand ?: ""} ${it.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${it.plate})" else "${it.name} (${it.plate})"
        }
        val vehicleAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, vehicleItems)
        dialogBinding.actvExpenseVehicle.setAdapter(vehicleAdapter)
        
        var selectedVehicleId = expense.vehicleId
        val currentVehicleIndex = vehicles.indexOfFirst { it.id == expense.vehicleId }
        if (currentVehicleIndex != -1) {
            dialogBinding.actvExpenseVehicle.setText(vehicleItems[currentVehicleIndex], false)
        }

        dialogBinding.actvExpenseVehicle.setOnItemClickListener { _, _, position, _ ->
            selectedVehicleId = vehicles[position].id
        }

        // Category selection
        val categories = listOf("Parça", "İşçilik", "Malzeme Alımı", "Yakıt", "Vergi/Sigorta", "Temizlik", "Aksesuar", "Diğer")
        val categoryAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, categories)
        dialogBinding.actvExpenseCategory.setAdapter(categoryAdapter)
        
        expense.category?.let {
            dialogBinding.actvExpenseCategory.setText(it, false)
        }

        dialogBinding.tilExpenseDesc.editText?.setText(expense.description)
        dialogBinding.tilExpenseDetails.editText?.setText(expense.details)
        
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        dialogBinding.etExpenseDate.setText(sdf.format(java.util.Date(expense.date)))
        
        SmartTextWatcher.applyAmountFormatting(dialogBinding.tilExpenseAmount.editText!!)
        dialogBinding.tilExpenseAmount.editText?.setText(String.format(java.util.Locale("tr", "TR"), "%.2f", expense.amount))
        
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilExpenseMileage.editText!!, false)
        val df = java.text.DecimalFormat("#,###", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
        dialogBinding.tilExpenseMileage.editText?.setText(expense.mileage?.let { df.format(it) } ?: "")

        fun setupDatePicker(til: com.google.android.material.textfield.TextInputLayout, calendar: java.util.Calendar, onDateSelected: (Long) -> Unit) {
            val editText = til.editText!!
            
            editText.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    til.isEndIconVisible = !s.isNullOrEmpty()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            til.isEndIconVisible = !editText.text.isNullOrEmpty()

            editText.setOnClickListener {
                showWheelDatePickerDialog(calendar) { isCleared ->
                    if (isCleared) {
                        editText.setText("")
                        // Giderler için tarih zorunlu olabilir, ancak teyit amacıyla siliyoruz
                    } else {
                        onDateSelected(calendar.timeInMillis)
                        editText.setText(sdf.format(calendar.time))
                    }
                }
            }

            til.setEndIconOnClickListener {
                editText.text = null
            }
        }

        val expenseCalendar = java.util.Calendar.getInstance().apply { timeInMillis = expense.date }
        var selectedDateMillis = expense.date
        setupDatePicker(dialogBinding.tilExpenseDate, expenseCalendar) { selectedDateMillis = it }

        dialogBinding.btnSaveExpense.setOnClickListener {
            val desc = dialogBinding.tilExpenseDesc.editText?.text.toString()
            val details = dialogBinding.tilExpenseDetails.editText?.text.toString()
            val category = dialogBinding.actvExpenseCategory.text.toString()
            val amountStr = dialogBinding.tilExpenseAmount.editText?.text.toString().replace(".", "").replace(",", ".")
            val mileageStr = dialogBinding.tilExpenseMileage.editText?.text.toString().replace(".", "")

            if (desc.isBlank() || amountStr.isBlank() || mileageStr.isBlank()) {
                context?.showCustomToast("Lütfen açıklama, tutar ve km giriniz")
                return@setOnClickListener
            }

            val amount = amountStr.toDoubleOrNull() ?: expense.amount
            val mileage = mileageStr.toIntOrNull()

            val updatedExpense = expense.copy(
                vehicleId = selectedVehicleId,
                description = desc,
                details = details,
                category = category.ifBlank { null },
                date = selectedDateMillis,
                amount = amount,
                mileage = mileage,
                updatedAt = System.currentTimeMillis()
            )

            fun performUpdate() {
                viewModel.updateExpense(updatedExpense)
                dialog.dismiss()
                context?.showCustomToast("Gider kaydı güncellendi")
            }

            performUpdate()
        }

        dialogBinding.btnCancelExpense.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showMaintenanceDetail(maintenanceId: Int) {
        viewModel.getMaintenanceById(maintenanceId) { maintenance ->
            if (maintenance != null) {
                val binding = com.my.butceyonetimi.databinding.DialogPaymentDetailViewBinding.inflate(layoutInflater)
                val dialog = AlertDialog.Builder(requireContext())
                    .setView(binding.root)
                    .create()
                
                dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

                val greenColor = android.graphics.Color.parseColor("#4CAF50")
                
                binding.tvDetailCategoryIcon.text = "🛠️"
                binding.cvCategoryIcon.setCardBackgroundColor(greenColor)
                
                val vehicle = viewModel.vehicles.value.find { it.id == maintenance.vehicleId }
                val vehicleInfo = if (vehicle != null) {
                    val bm = "${vehicle.brand ?: ""} ${vehicle.model ?: ""}".trim()
                    if (bm.isNotEmpty()) "$bm (${vehicle.plate})" else vehicle.plate
                } else {
                    "Araç Bilgisi Yok"
                }
                binding.tvDetailName.text = maintenance.description
                binding.tvDetailCategory.text = "Araç Bakımı • $vehicleInfo"
                
                val currencyFormat = java.text.DecimalFormat("#,##0.00 ₺", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
                binding.tvDetailAmountPrefix.text = "Bakım Tutarı: "
                binding.tvDetailAmount.text = currencyFormat.format(maintenance.cost)
                binding.ivDetailAmountIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)

                val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
                val sdfDateTime = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())

                // Ödeme Tarihi satırını gizle
                binding.ivDetailDateIcon.visibility = View.GONE
                binding.tvDetailDate.visibility = View.GONE
                binding.dividerDate.visibility = View.GONE
                binding.tvDetailReminder.visibility = View.GONE

                // 2. Kilometre
                binding.layoutDetailMileage.visibility = View.VISIBLE
                binding.ivDetailMileageIcon.setImageResource(R.drawable.ic_speedometer_modern)
                binding.ivDetailMileageIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
                binding.tvDetailMileage.text = "Kilometre: ${java.text.DecimalFormat("#,### KM", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR"))).format(maintenance.mileage)}"
                binding.dividerMileage.visibility = View.VISIBLE

                // 3. Bakım Tarihi (İşlem Tarihi)
                binding.layoutDetailTransactionDate.visibility = View.VISIBLE
                binding.tvDetailTransactionDate.text = "Bakım Tarihi: ${sdf.format(java.util.Date(maintenance.date))}"
                binding.ivDetailTransactionDateIcon.setImageResource(R.drawable.ic_upcoming)
                binding.ivDetailTransactionDateIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
                binding.dividerTransactionDate.visibility = View.VISIBLE
                
                // 4. Değişen Parçalar
                binding.layoutDetailNotes.visibility = View.VISIBLE
                binding.ivDetailNotesIcon.setImageResource(R.drawable.ic_summary_modern)
                binding.ivDetailNotesIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
                val partsText = maintenance.replacedParts?.split("\n")
                    ?.filter { it.isNotBlank() }
                    ?.joinToString("\n") { "* $it" }
                binding.tvDetailNotes.text = if (partsText.isNullOrEmpty()) "Değişen Parçalar: -" else "Değişen Parçalar:\n$partsText"
                binding.dividerNotes.visibility = View.VISIBLE
                
                // 5. Servis/Konum
                binding.layoutDetailPayer.visibility = View.VISIBLE
                binding.ivPaidIcon.setImageResource(R.drawable.ic_car_nav_modern)
                binding.ivPaidIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
                binding.tvDetailPaidBy.text = "Servis/Konum: ${maintenance.location ?: "-"}"
                binding.tvDetailCompletionDate.visibility = View.GONE

                // Oluşturan Bilgisi
                val currentUserId = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
                val isAdmin = sharedViewModel.isAdmin.value == true
                val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

                val creatorName = if (maintenance.createdBy == currentUserId) {
                    memberMap[currentUserId] ?: "Siz"
                } else if (!maintenance.createdBy.isNullOrEmpty()) {
                    memberMap[maintenance.createdBy] ?: "Bir Üye"
                } else {
                    "Bilinmiyor"
                }

                // 6. Kaydetme Tarihi
                binding.layoutDetailCreatedAt.visibility = View.VISIBLE
                binding.ivDetailCreatedAtIcon.setImageResource(R.drawable.ic_history_modern)
                binding.ivDetailCreatedAtIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
                binding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${sdfDateTime.format(java.util.Date(maintenance.createdAt))}"
                binding.dividerCreatedAt.visibility = View.VISIBLE

                // 7. Kaydeden
                binding.layoutDetailCreator.visibility = View.VISIBLE
                binding.ivDetailCreatorIcon.setImageResource(R.drawable.ic_person)
                binding.ivDetailCreatorIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
                binding.tvDetailCreator.text = "Kaydeden: $creatorName"
                binding.dividerCreator.visibility = View.VISIBLE

                // Reorder to place Servis/Konum (Payer) above Kaydeden and Kaydetme Tarihi
                val detailParent = binding.layoutDetailCreator.parent as LinearLayout
                detailParent.removeView(binding.layoutDetailPayer)
                detailParent.removeView(binding.dividerCreatedAt)
                val creatorIndex = detailParent.indexOfChild(binding.layoutDetailCreator)
                detailParent.addView(binding.layoutDetailPayer, creatorIndex)
                detailParent.addView(binding.dividerCreatedAt, creatorIndex + 1)

                // Text Styling & Spacing
                val defaultColor = binding.tvDetailName.currentTextColor
                val textViews = listOf(
                    binding.tvDetailAmountPrefix, binding.tvDetailAmount,
                    binding.tvDetailMileage, binding.tvDetailTransactionDate,
                    binding.tvDetailNotes, binding.tvDetailPaidBy,
                    binding.tvDetailCreator, binding.tvDetailCreatedAt
                )
                textViews.forEach {
                    it.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Body1)
                    it.textSize = 14f
                    it.setTextColor(defaultColor)
                    it.alpha = 1.0f
                }

                // Adjust vertical spacing to match vehicle details
                val dividers = listOf(
                    binding.dividerAmount, binding.dividerDate, binding.dividerMileage,
                    binding.dividerTransactionDate, binding.dividerNotes, binding.dividerCreator,
                    binding.dividerCreatedAt
                )
                val margin4dp = (4 * resources.displayMetrics.density).toInt()
                dividers.forEach {
                    val params = it.layoutParams as ViewGroup.MarginLayoutParams
                    params.topMargin = margin4dp
                    params.bottomMargin = margin4dp
                    it.layoutParams = params
                }

                val canModify = (maintenance.createdBy == null || maintenance.createdBy == currentUserId) || isAdmin
                if (canModify) {
                    binding.layoutAdminActions.visibility = View.VISIBLE
                    binding.btnDetailEdit.setOnClickListener { dialog.dismiss(); context?.showCustomToast("Bakım kaydını Bakımlarım sekmesinden düzenleyebilirsiniz.") }
                    binding.btnDetailDelete.setOnClickListener { dialog.dismiss(); context?.showCustomToast("Bakım kaydını Bakımlarım sekmesinden silebilirsiniz.") }
                } else {
                    binding.layoutAdminActions.visibility = View.GONE
                }

                binding.btnDetailClose.setOnClickListener { dialog.dismiss() }
                dialog.show()

                val window = dialog.window
                if (window != null) {
                    val displayMetrics = resources.displayMetrics
                    window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            } else {
                context?.showCustomToast("Bakım detayı bulunamadı")
            }
        }
    }

    private fun showDeleteExpenseConfirmation(expense: VehicleExpense) {
        showModernConfirmationDialog(
            title = "Gideri Sil",
            message = "${expense.description} kaydını silmek istediğinizden emin misiniz?",
            iconResId = R.drawable.ic_delete,
            iconColor = "#F44336",
            iconBgColor = "#FFEBEE",
            onConfirm = {
                viewModel.deleteExpense(expense)
                context?.showCustomToast("Gider kaydı silindi")
            }
        )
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
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Oluşturmak istediğiniz araç gider kaydı geçmiş bir tarihe aittir. Onaylıyor musunuz?"
        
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
        onConfirm: (Boolean) -> Unit
    ) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_data_reset, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = title
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message
        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(iconResId)
        iconView.setColorFilter(iconColor.toColorInt())
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(iconBgColor.toColorInt())

        val cbOption = dialogView.findViewById<MaterialCheckBox>(R.id.cb_confirm_option)
        if (optionText != null) {
            cbOption.text = optionText
            cbOption.visibility = View.VISIBLE
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).apply {
            setBackgroundColor(iconColor.toColorInt())
            setOnClickListener { onConfirm(cbOption.isChecked); dialog.dismiss() }
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()

        dialog.window?.let { window ->
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(android.view.Gravity.CENTER)
        }
    }

    private fun showAddExpenseDialog() {
        val vehicles = viewModel.vehicles.value
        if (vehicles.isEmpty()) {
            context?.showCustomToast("Lütfen önce bir araç ekleyin")
            return
        }

        val dialogBinding = DialogAddVehicleExpenseBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        // Vehicle selection logic
        val vehicleItems = vehicles.map { 
            val bm = "${it.brand ?: ""} ${it.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${it.plate})" else "${it.name} (${it.plate})"
        }
        val vehicleAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, vehicleItems)
        dialogBinding.actvExpenseVehicle.setAdapter(vehicleAdapter)
        
        var selectedVehicleId: Int = -1
        
        // Pre-select current vehicle if available
        viewModel.selectedVehicle.value?.let { current ->
            val index = vehicles.indexOfFirst { it.id == current.id }
            if (index != -1) {
                dialogBinding.actvExpenseVehicle.setText(vehicleItems[index], false)
                selectedVehicleId = current.id
            }
        }

        dialogBinding.actvExpenseVehicle.setOnItemClickListener { _, _, position, _ ->
            selectedVehicleId = vehicles[position].id
        }

        // Category selection logic
        val categories = listOf("Parça", "İşçilik", "Malzeme Alımı", "Yakıt", "Vergi/Sigorta", "Temizlik", "Aksesuar", "Diğer")
        val categoryAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, categories)
        dialogBinding.actvExpenseCategory.setAdapter(categoryAdapter)

        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        dialogBinding.etExpenseDate.setText(sdf.format(java.util.Date()))

        SmartTextWatcher.applyAmountFormatting(dialogBinding.tilExpenseAmount.editText!!)
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilExpenseMileage.editText!!, false)

        fun setupDatePicker(til: com.google.android.material.textfield.TextInputLayout, calendar: java.util.Calendar, onDateSelected: (Long) -> Unit) {
            val editText = til.editText!!
            
            editText.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    til.isEndIconVisible = !s.isNullOrEmpty()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            til.isEndIconVisible = !editText.text.isNullOrEmpty()

            editText.setOnClickListener {
                showWheelDatePickerDialog(calendar) { isCleared ->
                    if (isCleared) {
                        editText.setText("")
                    } else {
                        onDateSelected(calendar.timeInMillis)
                        editText.setText(sdf.format(calendar.time))
                    }
                }
            }

            til.setEndIconOnClickListener {
                editText.text = null
            }
        }

        val expenseCalendar = java.util.Calendar.getInstance()
        var selectedDateMillis = expenseCalendar.timeInMillis
        setupDatePicker(dialogBinding.tilExpenseDate, expenseCalendar) { selectedDateMillis = it }

        dialogBinding.btnSaveExpense.setOnClickListener {
            val desc = dialogBinding.tilExpenseDesc.editText?.text.toString()
            val category = dialogBinding.actvExpenseCategory.text.toString()
            val amountStr = dialogBinding.tilExpenseAmount.editText?.text.toString().replace(".", "").replace(",", ".")
            val details = dialogBinding.tilExpenseDetails.editText?.text.toString()

            val amount = amountStr.toDoubleOrNull() ?: 0.0
            val mileageStr = dialogBinding.tilExpenseMileage.editText?.text.toString().replace(".", "")
            val mileage = mileageStr.toIntOrNull()

            if (selectedVehicleId == -1) {
                context?.showCustomToast("Lütfen bir araç seçiniz")
                return@setOnClickListener
            }

            if (desc.isBlank() || amountStr.isBlank() || mileageStr.isBlank()) {
                context?.showCustomToast("Lütfen açıklama, tutar ve km giriniz")
                return@setOnClickListener
            }
            
            if (mileage == null || mileage <= 0) {
                context?.showCustomToast("Lütfen geçerli bir araç kilometresi giriniz")
                return@setOnClickListener
            }

            fun performSave() {
                viewModel.addExpense(selectedVehicleId, desc, amount, selectedDateMillis, details.ifBlank { null }, category.ifBlank { null }, mileage)
                dialog.dismiss()
                context?.showCustomToast("Gider kaydı eklendi")
            }

            // Bugünün başlangıcını al (00:00:00)
            val todayStart = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis

            if (selectedDateMillis < todayStart) {
                showPastDateConfirmationDialog {
                    performSave()
                }
            } else {
                performSave()
            }
        }

        dialogBinding.btnCancelExpense.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showWheelDatePickerDialog(calendar: java.util.Calendar, onDateSelected: (Boolean) -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)
        val btnClear = dialogView.findViewById<View>(R.id.btn_clear)

        npDay.visibility = View.VISIBLE
        tvDayName.visibility = View.VISIBLE
        btnClear.visibility = View.VISIBLE

        val months = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = months; npMonth.value = calendar.get(java.util.Calendar.MONTH)
        npYear.minValue = 2000; npYear.maxValue = 2045; npYear.value = calendar.get(java.util.Calendar.YEAR)

        val updateDays = {
            val tempCal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.YEAR, npYear.value)
                set(java.util.Calendar.MONTH, npMonth.value)
            }
            val maxDay = tempCal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
            npDay.minValue = 1
            npDay.maxValue = maxDay
            if (npDay.value > maxDay) npDay.value = maxDay
        }

        val updateDayName = {
            val tmp = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.YEAR, npYear.value)
                set(java.util.Calendar.MONTH, npMonth.value)
                set(java.util.Calendar.DAY_OF_MONTH, npDay.value)
            }
            val sdf = java.text.SimpleDateFormat("EEEE", java.util.Locale("tr", "TR"))
            val name = sdf.format(tmp.time).replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale("tr", "TR")) else it.toString() }
            tvDayName.text = name
        }

        updateDays()
        npDay.value = calendar.get(java.util.Calendar.DAY_OF_MONTH)
        updateDayName()

        npDay.setOnValueChangedListener { _, _, _ -> updateDayName() }
        npMonth.setOnValueChangedListener { _, _, _ -> updateDays(); updateDayName() }
        npYear.setOnValueChangedListener { _, _, _ -> updateDays(); updateDayName() }

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            calendar.set(java.util.Calendar.YEAR, npYear.value)
            calendar.set(java.util.Calendar.MONTH, npMonth.value)
            calendar.set(java.util.Calendar.DAY_OF_MONTH, npDay.value)
            onDateSelected(false)
            dialog.dismiss()
        }
        btnClear.setOnClickListener {
            onDateSelected(true)
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        searchQuery = ""
        viewModel.clearSelection()
        _binding = null
    }
}
