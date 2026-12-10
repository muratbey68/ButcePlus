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
import com.google.firebase.auth.FirebaseAuth
import com.my.butceyonetimi.databinding.DialogAddVehicleMaintenanceBinding
import com.my.butceyonetimi.databinding.FragmentVehicleMaintenanceBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.*

@AndroidEntryPoint
class VehicleMaintenanceFragment : Fragment() {
    private var _binding: FragmentVehicleMaintenanceBinding? = null
    private val binding get() = _binding!!
    private val viewModel: VehicleViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private lateinit var adapter: VehicleTransactionAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVehicleMaintenanceBinding.inflate(inflater, container, false)
        return binding.root
    }

    private fun setupSelectionHeader() {
        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_select_all).setOnClickListener {
            val currentList = adapter.currentList.filterIsInstance<VehicleMaintenance>()
            val allIds = currentList.map { it.id }
            val selectedItems = viewModel.selectedItems.value
            if (allIds.isNotEmpty() && allIds.all { selectedItems.contains(it) }) {
                viewModel.clearSelectedItems()
            } else {
                viewModel.selectAll(allIds)
            }
        }

        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_multi_delete).setOnClickListener {
            val currentList = adapter.currentList.filterIsInstance<VehicleMaintenance>()
            val maintenancesToDelete = currentList.filter { viewModel.selectedItems.value.contains(it.id) }
            if (maintenancesToDelete.isNotEmpty()) {
                showModernConfirmationDialog(
                    title = "Seçilenleri Sil",
                    message = "${maintenancesToDelete.size} adet bakım kaydını silmek istediğinizden emin misiniz?\n\nBu işlem geri alınamaz.",
                    iconResId = R.drawable.ic_delete,
                    iconColor = "#F44336",
                    iconBgColor = "#FFEBEE",
                    onConfirm = {
                        viewModel.deleteMaintenances(maintenancesToDelete)
                        viewModel.clearSelection()
                        context?.showCustomToast("Seçilen bakımlar silindi", R.drawable.uygulama_logosu)
                    }
                )
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        setupRecyclerView()
        setupSelectionHeader()
        observeViewModel()

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.isSelectionMode.value) {
                    viewModel.clearSelection()
                } else {
                    isEnabled = false
                    requireActivity().onBackPressed()
                }
            }
        })

        binding.fabAddMaintenance.setOnClickListener {
            showAddMaintenanceDialog()
        }
    }

    private fun setupRecyclerView() {
        adapter = VehicleTransactionAdapter(
            onItemClick = { item ->
                if (item is VehicleMaintenance) {
                    showMaintenanceDetail(item)
                }
            },
            onItemLongClick = { item ->
                if (item is VehicleMaintenance) {
                    viewModel.setSelectionMode(true)
                    viewModel.toggleSelection(item.id)
                }
            },
            onSelectionToggle = { item ->
                if (item is VehicleMaintenance) {
                    viewModel.toggleSelection(item.id)
                }
            }
        )
        binding.rvMaintenance.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@VehicleMaintenanceFragment.adapter
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.vehicles.collectLatest { vehicles ->
                val map = vehicles.associate { it.id to it.plate }
                adapter.updateVehicleMap(map)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.getAllMaintenances().collectLatest { list ->
                adapter.submitList(list)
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
                val currentList = adapter.currentList.filterIsInstance<VehicleMaintenance>()
                val totalAmount = currentList.filter { selectedItems.contains(it.id) }.sumOf { it.cost }
                val format = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                val label = if (selectedItems.size > 1) "Seçilen Kayıtlar Toplamı" else "Seçilen Kayıt Toplamı"
                binding.layoutSelectionHeader.findViewById<TextView>(R.id.tv_selection_total)?.text = "$label: ${format.format(totalAmount)}"

                adapter.setSelectionState(viewModel.isSelectionMode.value, selectedItems)
            }
        }
    }


    private fun showMaintenanceOptions(maintenance: VehicleMaintenance) {
        val options = arrayOf("Detayları Gör", "Sil")
        AlertDialog.Builder(requireContext())
            .setTitle(maintenance.description)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showMaintenanceDetail(maintenance)
                    1 -> showDeleteMaintenanceConfirmation(maintenance)
                }
            }
            .show()
    }

    private fun showMaintenanceDetail(maintenance: VehicleMaintenance) {
        val binding = com.my.butceyonetimi.databinding.DialogPaymentDetailViewBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(binding.root)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val greenColor = android.graphics.Color.parseColor("#4CAF50")

        binding.tvDetailCategoryIcon.text = "🛠️"
        binding.cvCategoryIcon.setCardBackgroundColor(greenColor)
        binding.tvDetailName.text = maintenance.description
        
        val vehicle = viewModel.vehicles.value.find { it.id == maintenance.vehicleId }
        val vehicleInfo = if (vehicle != null) {
            val bm = "${vehicle.brand ?: ""} ${vehicle.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${vehicle.plate})" else vehicle.plate
        } else {
            "Araç Bilgisi Yok"
        }
        binding.tvDetailCategory.text = "Araç Bakımı • $vehicleInfo"
        
        val currencyFormat = DecimalFormat("#,##0.00 ₺", DecimalFormatSymbols(Locale("tr", "TR")))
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
        val partsText = maintenance.replacedParts?.trim()
        binding.tvDetailNotes.text = if (partsText.isNullOrEmpty()) "Değişen Parçalar: -" else "Değişen Parçalar:\n$partsText"
        binding.dividerNotes.visibility = View.VISIBLE

        val kmFormat = java.text.DecimalFormat("#,### KM", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
        
        // 5. Gelecek Bakım KM
        if (maintenance.nextMaintenanceMileage != null) {
            binding.layoutDetailNextMileage.visibility = View.VISIBLE
            binding.ivDetailNextMileageIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.tvDetailNextMileage.text = "Sonraki Bakım KM: ${kmFormat.format(maintenance.nextMaintenanceMileage)}"
            binding.dividerNextMileage.visibility = View.VISIBLE
        } else {
            binding.layoutDetailNextMileage.visibility = View.GONE
            binding.dividerNextMileage.visibility = View.GONE
        }

        // 6. Gelecek Bakım Tarihi
        if (maintenance.nextMaintenanceDate != null) {
            binding.layoutDetailNextDate.visibility = View.VISIBLE
            binding.ivDetailNextDateIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.tvDetailNextDate.text = "Sonraki Bakım Tarihi: ${sdf.format(java.util.Date(maintenance.nextMaintenanceDate))}"
            binding.dividerNextDate.visibility = View.VISIBLE
        } else {
            binding.layoutDetailNextDate.visibility = View.GONE
            binding.dividerNextDate.visibility = View.GONE
        }
        
        // 7. Servis/Konum
        binding.layoutDetailPayer.visibility = View.VISIBLE
        binding.ivPaidIcon.setImageResource(R.drawable.ic_car_nav_modern)
        binding.ivPaidIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailPaidBy.text = "Servis/Konum: ${maintenance.location ?: "-"}"
        binding.tvDetailCompletionDate.visibility = View.GONE

        // Oluşturan Bilgisi
        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val isAdmin = sharedViewModel.isAdmin.value == true
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val isCreator = maintenance.createdBy == null || maintenance.createdBy == currentUserId
        val canModify = isCreator || isAdmin

        val creatorName = if (maintenance.createdBy == currentUserId) {
            memberMap[currentUserId] ?: "Siz"
        } else if (!maintenance.createdBy.isNullOrEmpty()) {
            memberMap[maintenance.createdBy] ?: "Bir Üye"
        } else {
            "Bilinmiyor"
        }

        // 8. Oluşturma Tarihi
        binding.layoutDetailCreatedAt.visibility = View.VISIBLE
        binding.ivDetailCreatedAtIcon.setImageResource(R.drawable.ic_history_modern)
        binding.ivDetailCreatedAtIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${sdfDateTime.format(java.util.Date(maintenance.createdAt))}"
        binding.dividerCreatedAt.visibility = View.VISIBLE

        // 9. Kaydeden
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
            binding.tvDetailCreatedAt, binding.tvDetailCreator,
            binding.tvDetailNextMileage, binding.tvDetailNextDate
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
            binding.dividerCreatedAt, binding.dividerNextMileage, binding.dividerNextDate
        )
        val margin4dp = (4 * resources.displayMetrics.density).toInt()
        dividers.forEach {
            val params = it.layoutParams as ViewGroup.MarginLayoutParams
            params.topMargin = margin4dp
            params.bottomMargin = margin4dp
            it.layoutParams = params
        }

        if (canModify) {
            binding.layoutAdminActions.visibility = View.VISIBLE
            binding.btnDetailEdit.setOnClickListener {
                dialog.dismiss()
                showEditMaintenanceDialog(maintenance)
            }

            binding.btnDetailDelete.setOnClickListener {
                dialog.dismiss()
                showDeleteMaintenanceConfirmation(maintenance)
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

    private fun showEditMaintenanceDialog(maintenance: VehicleMaintenance) {
        val dialogBinding = DialogAddVehicleMaintenanceBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.tvDialogTitle.text = "Bakımı Düzenle"
        
        // Vehicle selection for edit
        val vehicles = viewModel.vehicles.value
        val vehicleItems = vehicles.map { 
            val bm = "${it.brand ?: ""} ${it.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${it.plate})" else "${it.name} (${it.plate})"
        }
        val vehicleAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, vehicleItems)
        dialogBinding.actvMaintenanceVehicle.setAdapter(vehicleAdapter)
        
        var selectedVehicleId = maintenance.vehicleId
        val currentVehicleIndex = vehicles.indexOfFirst { it.id == maintenance.vehicleId }
        if (currentVehicleIndex != -1) {
            dialogBinding.actvMaintenanceVehicle.setText(vehicleItems[currentVehicleIndex], false)
        }

        dialogBinding.actvMaintenanceVehicle.setOnItemClickListener { _, _, position, _ ->
            selectedVehicleId = vehicles[position].id
        }

        dialogBinding.tilMaintenanceDesc.editText?.setText(maintenance.description)
        dialogBinding.tilMaintenanceLocation.editText?.setText(maintenance.location)
        dialogBinding.tilMaintenanceParts.editText?.setText(maintenance.replacedParts)
        // Bullet formatting applied below after other formatters to avoid duplicate listeners
        
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        dialogBinding.etMaintenanceDate.setText(sdf.format(java.util.Date(maintenance.date)))
        
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilMaintenanceMileage.editText!!, false)
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilNextMaintenanceMileage.editText!!, false)
        SmartTextWatcher.applyAmountFormatting(dialogBinding.tilMaintenanceCost.editText!!)
        SmartTextWatcher.applyBulletFormatting(dialogBinding.tilMaintenanceParts.editText!!)

        dialogBinding.tilMaintenanceMileage.editText?.setText(maintenance.mileage.toString())
        dialogBinding.tilMaintenanceCost.editText?.setText(String.format(java.util.Locale("tr", "TR"), "%.2f", maintenance.cost))
        
        maintenance.nextMaintenanceMileage?.let {
            dialogBinding.tilNextMaintenanceMileage.editText?.setText(it.toString())
        }
        
        fun setupDatePickerInternal(til: com.google.android.material.textfield.TextInputLayout, calendar: java.util.Calendar, onDateSelected: (Long?) -> Unit) {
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
                        onDateSelected(null)
                    } else {
                        onDateSelected(calendar.timeInMillis)
                        editText.setText(sdf.format(calendar.time))
                    }
                }
            }

            til.setEndIconOnClickListener {
                editText.text = null
                onDateSelected(null)
            }
        }

        val maintenanceCalendar = java.util.Calendar.getInstance().apply { timeInMillis = maintenance.date }
        var selectedDateMillis = maintenance.date
        setupDatePickerInternal(dialogBinding.tilMaintenanceDate, maintenanceCalendar) { selectedDateMillis = it ?: System.currentTimeMillis() }

        val nextMaintenanceCalendar = java.util.Calendar.getInstance()
        var selectedNextDateMillis: Long? = maintenance.nextMaintenanceDate
        
        maintenance.nextMaintenanceDate?.let {
            nextMaintenanceCalendar.timeInMillis = it
            dialogBinding.etNextMaintenanceDate.setText(sdf.format(java.util.Date(it)))
        }
        
        setupDatePickerInternal(dialogBinding.tilNextMaintenanceDate, nextMaintenanceCalendar) { selectedNextDateMillis = it }

        dialogBinding.btnSaveMaintenance.setOnClickListener {
            val desc = dialogBinding.tilMaintenanceDesc.editText?.text.toString()
            val location = dialogBinding.tilMaintenanceLocation.editText?.text.toString()
            val parts = dialogBinding.tilMaintenanceParts.editText?.text.toString()
            val mileageStr = dialogBinding.tilMaintenanceMileage.editText?.text.toString().replace(".", "")
            val costStr = dialogBinding.tilMaintenanceCost.editText?.text.toString().replace(".", "").replace(",", ".")
            val nextMileageStr = dialogBinding.tilNextMaintenanceMileage.editText?.text.toString().replace(".", "")

            if (desc.isBlank()) {
                context?.showCustomToast("Lütfen açıklama giriniz")
                return@setOnClickListener
            }

            val mileage = mileageStr.toIntOrNull() ?: maintenance.mileage
            val cost = costStr.toDoubleOrNull() ?: maintenance.cost
            val nextMileage = nextMileageStr.toIntOrNull()

            // Chronological Validation
            val allMaintenances = adapter.currentList.filterIsInstance<VehicleMaintenance>()
                .filter { it.vehicleId == selectedVehicleId && it.id != maintenance.id }
            
            val conflictingMileage = allMaintenances.find { 
                (it.date < selectedDateMillis && it.mileage > mileage) || 
                (it.date > selectedDateMillis && it.mileage < mileage)
            }

            if (conflictingMileage != null) {
                val conflictDate = sdf.format(java.util.Date(conflictingMileage.date))
                context?.showCustomToast("Kilometre uyuşmazlığı: $conflictDate tarihindeki kayıt ${conflictingMileage.mileage} KM.")
                return@setOnClickListener
            }

            if (nextMileage != null && nextMileage <= mileage) {
                context?.showCustomToast("Gelecek bakım kilometresi mevcut kilometreden büyük olmalıdır")
                return@setOnClickListener
            }

            if (selectedNextDateMillis != null && selectedNextDateMillis!! <= selectedDateMillis) {
                context?.showCustomToast("Gelecek bakım tarihi bakım tarihinden sonra olmalıdır")
                return@setOnClickListener
            }

            fun performUpdate() {
                val updatedMaintenance = maintenance.copy(
                    vehicleId = selectedVehicleId,
                    description = desc,
                    location = location,
                    replacedParts = parts,
                    date = selectedDateMillis,
                    mileage = mileage,
                    cost = cost,
                    nextMaintenanceMileage = nextMileage,
                    nextMaintenanceDate = selectedNextDateMillis,
                    updatedAt = System.currentTimeMillis()
                )

                viewModel.updateMaintenance(updatedMaintenance)
                dialog.dismiss()
                context?.showCustomToast("Bakım kaydı güncellendi")
            }

            performUpdate()
        }

        dialogBinding.btnCancelMaintenance.setOnClickListener {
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

    private fun showDeleteMaintenanceConfirmation(maintenance: VehicleMaintenance) {
        showModernConfirmationDialog(
            title = "Bakımı Sil",
            message = "${maintenance.description} kaydını silmek istediğinizden emin misiniz?",
            iconResId = R.drawable.ic_delete,
            iconColor = "#F44336",
            iconBgColor = "#FFEBEE",
            onConfirm = {
                viewModel.deleteMaintenance(maintenance)
                context?.showCustomToast("Bakım kaydı silindi")
            }
        )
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

    private fun showAddMaintenanceDialog() {
        val vehicles = viewModel.vehicles.value
        if (vehicles.isEmpty()) {
            context?.showCustomToast("Lütfen önce bir araç ekleyin")
            return
        }

        val dialogBinding = DialogAddVehicleMaintenanceBinding.inflate(layoutInflater)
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
        dialogBinding.actvMaintenanceVehicle.setAdapter(vehicleAdapter)
        
        var selectedVehicleId: Int = -1
        
        // Pre-select current vehicle if available
        viewModel.selectedVehicle.value?.let { current ->
            val index = vehicles.indexOfFirst { it.id == current.id }
            if (index != -1) {
                dialogBinding.actvMaintenanceVehicle.setText(vehicleItems[index], false)
                selectedVehicleId = current.id
            }
        }

        dialogBinding.actvMaintenanceVehicle.setOnItemClickListener { _, _, position, _ ->
            selectedVehicleId = vehicles[position].id
        }

        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilMaintenanceMileage.editText!!, false)
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilNextMaintenanceMileage.editText!!, false)
        SmartTextWatcher.applyAmountFormatting(dialogBinding.tilMaintenanceCost.editText!!)
        SmartTextWatcher.applyBulletFormatting(dialogBinding.tilMaintenanceParts.editText!!)

        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))

        fun setupDatePickerInternal(til: com.google.android.material.textfield.TextInputLayout, calendar: java.util.Calendar, onDateSelected: (Long?) -> Unit) {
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
                        onDateSelected(null)
                    } else {
                        onDateSelected(calendar.timeInMillis)
                        editText.setText(sdf.format(calendar.time))
                    }
                }
            }

            til.setEndIconOnClickListener {
                editText.text = null
                onDateSelected(null)
            }
        }

        val maintenanceCalendar = java.util.Calendar.getInstance()
        var selectedDateMillis = maintenanceCalendar.timeInMillis
        setupDatePickerInternal(dialogBinding.tilMaintenanceDate, maintenanceCalendar) { selectedDateMillis = it ?: System.currentTimeMillis() }

        val nextMaintenanceCalendar = java.util.Calendar.getInstance().apply { add(java.util.Calendar.YEAR, 1) }
        var selectedNextDateMillis: Long? = null
        setupDatePickerInternal(dialogBinding.tilNextMaintenanceDate, nextMaintenanceCalendar) { selectedNextDateMillis = it }

        dialogBinding.btnSaveMaintenance.setOnClickListener {
            val desc = dialogBinding.tilMaintenanceDesc.editText?.text.toString()
            val location = dialogBinding.tilMaintenanceLocation.editText?.text.toString()
            val parts = dialogBinding.tilMaintenanceParts.editText?.text.toString()
            val mileageStr = dialogBinding.tilMaintenanceMileage.editText?.text.toString().replace(".", "")
            val costStr = dialogBinding.tilMaintenanceCost.editText?.text.toString().replace(".", "").replace(",", ".")
            val nextMileageStr = dialogBinding.tilNextMaintenanceMileage.editText?.text.toString().replace(".", "")

            if (selectedVehicleId == -1) {
                context?.showCustomToast("Lütfen bir araç seçiniz")
                return@setOnClickListener
            }

            if (desc.isBlank()) {
                context?.showCustomToast("Lütfen açıklama giriniz")
                return@setOnClickListener
            }

            val mileage = mileageStr.toIntOrNull() ?: 0
            val cost = costStr.toDoubleOrNull() ?: 0.0
            val nextMileage = nextMileageStr.toIntOrNull()

            // Chronological Validation
            val allMaintenances = adapter.currentList.filterIsInstance<VehicleMaintenance>()
                .filter { it.vehicleId == selectedVehicleId }
            
            val conflictingMileage = allMaintenances.find { 
                (it.date < selectedDateMillis && it.mileage > mileage) || 
                (it.date > selectedDateMillis && it.mileage < mileage)
            }

            if (conflictingMileage != null) {
                val conflictDate = sdf.format(java.util.Date(conflictingMileage.date))
                context?.showCustomToast("Kilometre uyuşmazlığı: $conflictDate tarihindeki kayıt ${conflictingMileage.mileage} KM.")
                return@setOnClickListener
            }

            if (nextMileage != null && nextMileage <= mileage) {
                context?.showCustomToast("Gelecek bakım kilometresi mevcut kilometreden büyük olmalıdır")
                return@setOnClickListener
            }

            if (selectedNextDateMillis != null && selectedNextDateMillis!! <= selectedDateMillis) {
                context?.showCustomToast("Gelecek bakım tarihi bakım tarihinden sonra olmalıdır")
                return@setOnClickListener
            }

            fun performSave() {
                viewModel.addMaintenance(selectedVehicleId, desc, mileage, selectedDateMillis, cost, "Periyodik", location, parts, nextMileage, selectedNextDateMillis)
                dialog.dismiss()
                context?.showCustomToast("Bakım kaydı eklendi")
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

        dialogBinding.btnCancelMaintenance.setOnClickListener {
            dialog.dismiss()
        }

        // Set default date
        dialogBinding.etMaintenanceDate.setText(sdf.format(java.util.Date()))

        dialog.show()
        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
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

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Geçmiş Tarihli Bakım"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Girdiğiniz bakım tarihi geçmiş bir tarihe aittir. Onaylıyor musunuz?"
        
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
        viewModel.clearSelection()
        _binding = null
    }
}
