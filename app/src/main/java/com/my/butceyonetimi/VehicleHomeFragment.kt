package com.my.butceyonetimi

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.toColorInt
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import com.my.butceyonetimi.databinding.DialogAddVehicleBinding
import com.my.butceyonetimi.databinding.DialogVehicleDetailViewBinding
import com.my.butceyonetimi.databinding.FragmentVehicleHomeBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject

@AndroidEntryPoint
class VehicleHomeFragment : Fragment() {
    private var _binding: FragmentVehicleHomeBinding? = null
    private val binding get() = _binding!!
    private val viewModel: VehicleViewModel by viewModels({ requireActivity() })
    private val sharedViewModel: SharedViewModel by viewModels({ requireActivity() })

    @Inject
    lateinit var syncManager: SyncManager
    private lateinit var adapter: VehicleAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVehicleHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        setupRecyclerView()
        setupSelectionHeader()
        setupVisibilitySettingsUI()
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

        binding.fabAddVehicle.setOnClickListener {
            showAddEditVehicleDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        setupVisibilitySettingsUI()
    }

    private fun setupSelectionHeader() {
        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_select_all).setOnClickListener {
            val allIds = viewModel.vehicles.value.map { it.id }
            val selectedItems = viewModel.selectedItems.value
            if (allIds.isNotEmpty() && allIds.all { selectedItems.contains(it) }) {
                viewModel.clearSelectedItems()
            } else {
                viewModel.selectAll(allIds)
            }
        }

        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_multi_delete).setOnClickListener {
            val vehiclesToDelete = viewModel.vehicles.value.filter { viewModel.selectedItems.value.contains(it.id) }
            if (vehiclesToDelete.isNotEmpty()) {
                showModernConfirmationDialog(
                    title = "Araçları Sil",
                    message = "${vehiclesToDelete.size} aracı ve bunlara ait tüm gider/bakım kayıtlarını silmek istediğinizden emin misiniz?\n\nBu işlem geri alınamaz.",
                    iconResId = R.drawable.ic_delete,
                    iconColor = "#F44336",
                    iconBgColor = "#FFEBEE",
                    onConfirm = {
                        vehiclesToDelete.forEach { viewModel.deleteVehicle(it) }
                        viewModel.clearSelection()
                        context?.showCustomToast("Seçilen araçlar silindi", R.drawable.uygulama_logosu)
                    }
                )
            }
        }
    }

    private fun setupRecyclerView() {
        adapter = VehicleAdapter(
            onVehicleClick = { vehicle ->
                viewModel.setSelectedVehicle(vehicle)
                showVehicleDetailDialog(vehicle)
            },
            onVehicleLongClick = { vehicle ->
                viewModel.setSelectionMode(true)
                viewModel.toggleSelection(vehicle.id)
            },
            onSelectionToggle = { vehicle ->
                viewModel.toggleSelection(vehicle.id)
            }
        )
        binding.rvVehicles.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = this@VehicleHomeFragment.adapter
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.vehicles.collectLatest { list ->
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
                binding.layoutSelectionHeader.findViewById<TextView>(R.id.tv_selection_count)?.text = "${selectedItems.size} seçildi"
                adapter.setSelectionState(viewModel.isSelectionMode.value, selectedItems)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            syncManager.isVehicleAuthorizedFlow.collect { isAuthorized ->
                if (isAuthorized) {
                    binding.layoutNoPermission.visibility = View.GONE
                    binding.fabAddVehicle.show()
                    binding.rvVehicles.visibility = View.VISIBLE
                } else {
                    binding.layoutNoPermission.visibility = View.VISIBLE
                    binding.fabAddVehicle.hide()
                    binding.rvVehicles.visibility = View.GONE
                    adapter.submitList(emptyList())
                }
            }
        }
    }

    private fun setupVisibilitySettingsUI() {
        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        
        val btnSettings = requireActivity().findViewById<View>(R.id.btn_vehicle_visibility_settings)
        btnSettings?.visibility = if (!householdId.isNullOrEmpty()) View.VISIBLE else View.GONE
        btnSettings?.setOnClickListener {
            lifecycleScope.launch {
                if (syncManager.isAdmin()) {
                    showVehicleVisibilitySettingsDialog()
                } else {
                    requireContext().showCustomToast("Yönetici olmadığınız için bu işlemi yapamazsınız.")
                }
            }
        }
    }

    private fun showVehicleVisibilitySettingsDialog() {
        lifecycleScope.launch {
            val members = sharedViewModel.memberMap.value ?: return@launch
            val householdInfo = syncManager.getHouseholdFullInfo() ?: return@launch
            
            val authorizedUsers = (householdInfo[Constants.KEY_VEHICLE_AUTHORIZED_USERS] as? List<String> 
                ?: householdInfo["admins"] as? List<String> 
                ?: emptyList()).toMutableList()
            
            val currentUserId = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid

            val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_vault_visibility_settings, null)
            val permissionContainer = dialogView.findViewById<LinearLayout>(R.id.layout_members_permission_container)
            
            val tvTitle = dialogView.findViewById<TextView>(R.id.tv_dialog_title)
            if (tvTitle != null) tvTitle.text = "Araç Yönetimi Yetki Ayarları"

            val permissionStatusMap = mutableMapOf<String, Boolean>()

            members.forEach { (uid, name) ->
                val isInitiallyAuthorized = authorizedUsers.contains(uid)
                permissionStatusMap[uid] = isInitiallyAuthorized

                val permissionSwitch = com.google.android.material.materialswitch.MaterialSwitch(requireContext()).apply {
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, 16, 0, 16)
                    layoutParams = lp
                    text = if (uid == currentUserId) "$name (Ben)" else name
                    textSize = 18f
                    isChecked = isInitiallyAuthorized

                    setOnCheckedChangeListener { _, isChecked ->
                        permissionStatusMap[uid] = isChecked
                    }
                }
                permissionContainer.addView(permissionSwitch)
            }

            val dialog = AlertDialog.Builder(requireContext())
                .setView(dialogView)
                .create()
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

            dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_dialog_cancel).setOnClickListener {
                dialog.dismiss()
            }

            val saveButton = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_dialog_save)
            val btnProgress = dialogView.findViewById<View>(R.id.progress_dialog_save)
            
            saveButton.setOnClickListener {
                val authorizedCount = permissionStatusMap.filter { it.value }.size
                if (authorizedCount == 0) {
                    requireContext().showCustomToast("En az bir kullanıcı araç yönetimi yetkisine sahip olmalıdır!")
                    return@setOnClickListener
                }

                saveButton.isEnabled = false
                btnProgress.visibility = View.VISIBLE

                lifecycleScope.launch {
                    val finalAuthorizedList = permissionStatusMap.filter { it.value }.keys.toList()
                    try {
                        val result = syncManager.updateVehicleAuthorizedUsersList(finalAuthorizedList)
                        if (result.first) {
                            requireContext().showCustomToast("Araç yetki ayarları güncellendi.")
                            dialog.dismiss()
                        } else {
                            requireContext().showCustomToast("Hata: ${result.second}")
                            saveButton.isEnabled = true
                            btnProgress.visibility = View.GONE
                        }
                    } catch (e: Exception) {
                        requireContext().showCustomToast("Hata: ${e.message ?: "Bilinmeyen hata"}")
                        saveButton.isEnabled = true
                        btnProgress.visibility = View.GONE
                    }
                }
            }
            dialog.show()
        }
    }

    private fun showVehicleDetailDialog(vehicle: Vehicle) {
        val dialogBinding = DialogVehicleDetailViewBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.tvVehicleDetailName.text = vehicle.name
        makeCopyable(dialogBinding.tvVehicleDetailName, "Araç Adı")

        dialogBinding.tvVehicleDetailPlate.text = vehicle.plate
        makeCopyable(dialogBinding.tvVehicleDetailPlate, "Plaka")

        val vehicleDetails = buildString {
            if (!vehicle.brand.isNullOrEmpty()) append("${vehicle.brand}-")
            if (!vehicle.model.isNullOrEmpty()) append("${vehicle.model}-")
            if (vehicle.year != null) append(vehicle.year)
        }.removeSuffix("-")
        dialogBinding.tvVehicleDetailBrandModel.text = "Marka/Model/Yıl: $vehicleDetails"
        makeCopyable(dialogBinding.tvVehicleDetailBrandModel, "Marka/Model")
        
        dialogBinding.tvVehicleDetailEmoji.text = when(vehicle.vehicleType) {
            "Otomobil" -> "🚗"
            "Motosiklet" -> "🏍️"
            "Minibüs" -> "🚐"
            "Kamyonet" -> "🛻"
            "Kamyon" -> "🚛"
            "Otobüs" -> "🚌"
            else -> "🚗"
        }

        val symbols = java.text.DecimalFormatSymbols(Locale("tr", "TR"))
        symbols.groupingSeparator = '.'
        val df = java.text.DecimalFormat("#,###", symbols)
        dialogBinding.tvVehicleDetailMileage.text = "Güncel KM: ${df.format(vehicle.currentMileage)} KM"
        makeCopyable(dialogBinding.tvVehicleDetailMileage, "Kilometre")

        // Araç Alış Bedeli
        if (vehicle.purchasePrice != null) {
            dialogBinding.layoutVehicleDetailPurchasePrice.visibility = View.VISIBLE
            dialogBinding.dividerPurchasePrice.visibility = View.VISIBLE
            val currencyFormat = java.text.DecimalFormat("#,##0.00 ₺", java.text.DecimalFormatSymbols(Locale("tr", "TR")))
            dialogBinding.tvVehicleDetailPurchasePrice.text = "Alış Bedeli: ${currencyFormat.format(vehicle.purchasePrice)}"
            makeCopyable(dialogBinding.tvVehicleDetailPurchasePrice, "Alış Bedeli")
        } else {
            dialogBinding.layoutVehicleDetailPurchasePrice.visibility = View.GONE
            dialogBinding.dividerPurchasePrice.visibility = View.GONE
        }

        val sdf = SimpleDateFormat("dd/MM/yyyy", Locale("tr", "TR"))
        dialogBinding.tvVehicleDetailDate.text = "Kayıt Tarihi: ${sdf.format(Date(vehicle.createdAt))}"
        makeCopyable(dialogBinding.tvVehicleDetailDate, "Kayıt Tarihi")

        // Yakıt Tipi
        if (!vehicle.fuelType.isNullOrEmpty()) {
            dialogBinding.layoutVehicleDetailFuel.visibility = View.VISIBLE
            dialogBinding.dividerFuel.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailFuelValue.text = "Yakıt Tipi: ${vehicle.fuelType}"
            makeCopyable(dialogBinding.tvVehicleDetailFuelValue, "Yakıt Tipi")
        } else {
            dialogBinding.layoutVehicleDetailFuel.visibility = View.GONE
            dialogBinding.dividerFuel.visibility = View.GONE
        }

        // Opsiyonel Alanlar
        if (!vehicle.chassisNumber.isNullOrEmpty()) {
            dialogBinding.layoutVehicleDetailChassis.visibility = View.VISIBLE
            dialogBinding.dividerChassis.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailChassis.text = "Şase No: ${vehicle.chassisNumber}"
            makeCopyable(dialogBinding.tvVehicleDetailChassis, "Şase No")
        } else {
            dialogBinding.layoutVehicleDetailChassis.visibility = View.GONE
            dialogBinding.dividerChassis.visibility = View.GONE
        }

        if (!vehicle.engineNumber.isNullOrEmpty()) {
            dialogBinding.layoutVehicleDetailEngine.visibility = View.VISIBLE
            dialogBinding.dividerEngine.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailEngine.text = "Motor No: ${vehicle.engineNumber}"
            makeCopyable(dialogBinding.tvVehicleDetailEngine, "Motor No")
        } else {
            dialogBinding.layoutVehicleDetailEngine.visibility = View.GONE
            dialogBinding.dividerEngine.visibility = View.GONE
        }

        if (vehicle.registrationDate != null) {
            dialogBinding.layoutVehicleDetailRegDate.visibility = View.VISIBLE
            dialogBinding.dividerRegDate.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailRegDate.text = "Tescil Tarihi: ${sdf.format(Date(vehicle.registrationDate))}"
            makeCopyable(dialogBinding.tvVehicleDetailRegDate, "Tescil Tarihi")
        } else {
            dialogBinding.layoutVehicleDetailRegDate.visibility = View.GONE
            dialogBinding.dividerRegDate.visibility = View.GONE
        }

        if (!vehicle.registrationSeriesNumber.isNullOrEmpty()) {
            dialogBinding.layoutVehicleDetailRegSeries.visibility = View.VISIBLE
            dialogBinding.dividerRegSeries.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailRegSeries.text = "Tescil Seri No: ${vehicle.registrationSeriesNumber}"
            makeCopyable(dialogBinding.tvVehicleDetailRegSeries, "Tescil Seri No")
        } else {
            dialogBinding.layoutVehicleDetailRegSeries.visibility = View.GONE
            dialogBinding.dividerRegSeries.visibility = View.GONE
        }

        // Sigorta Bilgileri
        if (vehicle.insuranceStartDate != null) {
            val cal = Calendar.getInstance()
            cal.timeInMillis = vehicle.insuranceStartDate
            cal.add(Calendar.YEAR, 1)
            dialogBinding.layoutVehicleDetailInsurance.visibility = View.VISIBLE
            dialogBinding.dividerInsurance.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailInsurance.text = "Sigorta Bitiş: ${sdf.format(cal.time)}"
            makeCopyable(dialogBinding.tvVehicleDetailInsurance, "Sigorta Bitiş")
            
            val combinedInsurance = buildString {
                append(vehicle.insuranceCompany ?: "")
                if (!vehicle.insurancePolicyNo.isNullOrEmpty()) {
                    if (isNotEmpty()) append(" ")
                    append(vehicle.insurancePolicyNo)
                }
            }
            if (combinedInsurance.isNotEmpty()) {
                dialogBinding.layoutVehicleDetailInsuranceInfo.visibility = View.VISIBLE
                dialogBinding.dividerInsuranceInfo.visibility = View.VISIBLE
                dialogBinding.tvVehicleDetailInsuranceInfoValue.text = "Sigorta Bilgileri: $combinedInsurance"
                makeCopyable(dialogBinding.tvVehicleDetailInsuranceInfoValue, "Sigorta Bilgileri")
            } else {
                dialogBinding.layoutVehicleDetailInsuranceInfo.visibility = View.GONE
                dialogBinding.dividerInsuranceInfo.visibility = View.GONE
            }
        } else {
            dialogBinding.layoutVehicleDetailInsuranceInfo.visibility = View.GONE
            dialogBinding.layoutVehicleDetailInsurance.visibility = View.GONE
            dialogBinding.dividerInsurance.visibility = View.GONE
        }

        // Kasko Bilgileri
        if (vehicle.cascoStartDate != null) {
            val cal = Calendar.getInstance()
            cal.timeInMillis = vehicle.cascoStartDate
            cal.add(Calendar.YEAR, 1)
            dialogBinding.layoutVehicleDetailCasco.visibility = View.VISIBLE
            dialogBinding.dividerCasco.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailCasco.text = "Kasko Bitiş: ${sdf.format(cal.time)}"
            makeCopyable(dialogBinding.tvVehicleDetailCasco, "Kasko Bitiş")
            
            val combinedCasco = buildString {
                append(vehicle.cascoCompany ?: "")
                if (!vehicle.cascoPolicyNo.isNullOrEmpty()) {
                    if (isNotEmpty()) append(" ")
                    append(vehicle.cascoPolicyNo)
                }
            }
            if (combinedCasco.isNotEmpty()) {
                dialogBinding.layoutVehicleDetailCascoInfo.visibility = View.VISIBLE
                dialogBinding.dividerCascoInfo.visibility = View.VISIBLE
                dialogBinding.tvVehicleDetailCascoInfoValue.text = "Kasko Bilgileri: $combinedCasco"
                makeCopyable(dialogBinding.tvVehicleDetailCascoInfoValue, "Kasko Bilgileri")
            } else {
                dialogBinding.layoutVehicleDetailCascoInfo.visibility = View.GONE
                dialogBinding.dividerCascoInfo.visibility = View.GONE
            }
        } else {
            dialogBinding.layoutVehicleDetailCascoInfo.visibility = View.GONE
            dialogBinding.layoutVehicleDetailCasco.visibility = View.GONE
            dialogBinding.dividerCasco.visibility = View.GONE
        }

        if (vehicle.inspectionDate != null) {
            dialogBinding.layoutVehicleDetailInspection.visibility = View.VISIBLE
            dialogBinding.dividerInspection.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailInspection.text = "Muayene Tarihi: ${sdf.format(Date(vehicle.inspectionDate))}"
            makeCopyable(dialogBinding.tvVehicleDetailInspection, "Muayene Tarihi")
        } else {
            dialogBinding.layoutVehicleDetailInspection.visibility = View.GONE
            dialogBinding.dividerInspection.visibility = View.GONE
        }

        if (vehicle.exhaustEmissionDate != null) {
            dialogBinding.layoutVehicleDetailExhaust.visibility = View.VISIBLE
            dialogBinding.dividerExhaust.visibility = View.VISIBLE
            dialogBinding.tvVehicleDetailExhaust.text = "Egzoz Emisyon: ${sdf.format(Date(vehicle.exhaustEmissionDate))}"
            makeCopyable(dialogBinding.tvVehicleDetailExhaust, "Egzoz Emisyon")
        } else {
            dialogBinding.layoutVehicleDetailExhaust.visibility = View.GONE
            dialogBinding.dividerExhaust.visibility = View.GONE
        }

        // Oluşturan Bilgisi
        val createdByUid = vehicle.createdBy
        if (!createdByUid.isNullOrEmpty()) {
            val creatorName = sharedViewModel.getCreatorName(createdByUid)
            if (creatorName != null) {
                dialogBinding.layoutCreatedBy.visibility = View.VISIBLE
                dialogBinding.dividerCreatedBy.visibility = View.VISIBLE
                dialogBinding.tvCreatedBy.text = "Kaydeden: $creatorName"
                makeCopyable(dialogBinding.tvCreatedBy, "Kaydeden")
            } else {
                dialogBinding.layoutCreatedBy.visibility = View.GONE
                dialogBinding.dividerCreatedBy.visibility = View.GONE
            }
        } else {
            dialogBinding.layoutCreatedBy.visibility = View.GONE
            dialogBinding.dividerCreatedBy.visibility = View.GONE
        }

        dialogBinding.btnVehicleEdit.setOnClickListener {
            dialog.dismiss()
            showAddEditVehicleDialog(vehicle)
        }

        dialogBinding.btnVehicleDelete.setOnClickListener {
            showDeleteConfirmation(vehicle) {
                dialog.dismiss()
            }
        }

        dialogBinding.btnVehicleMarketValue.setOnClickListener {
            val brand = (vehicle.brand ?: "").trim()
            val model = (vehicle.model ?: "").trim()
            val year = vehicle.year
            val km = vehicle.currentMileage

            // Kategori yolunu belirle
            val categoryPath = when (vehicle.vehicleType) {
                "Otomobil" -> "otomobil"
                "Motosiklet" -> "motosiklet"
                "Minibüs" -> "minibus"
                "Kamyonet" -> "kamyonet"
                "Kamyon" -> "kamyon-kamyon-cekici"
                "Otobüs" -> "otobus"
                else -> "vasita"
            }

            // Arama metni oluştur (Marka + Model)
            val queryText = "$brand $model".trim()
            val encodedQuery = try {
                java.net.URLEncoder.encode(queryText, "UTF-8")
            } catch (e: Exception) {
                queryText
            }

            // Hibrit URL Yapısı: Kategori + query_text + Teknik Filtreler (a4/a5)
            // Bu yapı, Sahibinden'in marka/model filtrelerini düşürmesini engeller ve daha esnektir.
            val urlBuilder = StringBuilder("https://www.sahibinden.com/$categoryPath")
            urlBuilder.append("?query_text=$encodedQuery")

            // Yıl Filtresi (a5): Tam yıl eşleşmesi
            if (year != null && year > 1900) {
                urlBuilder.append("&a5_min=$year")
                urlBuilder.append("&a5_max=$year")
            }
            
            // KM Filtresi (a4): Emsalleri bulmak için +/- 10.000 KM aralık
            // Düşük kilometreli araçlar için (10.000 altı) 0-10.000 aralığını kullan
            if (km >= 0) {
                val kmMin = if (km >= 10000) km - 10000 else 0
                val kmMax = if (km >= 10000) km + 10000 else 10000
                urlBuilder.append("&a4_min=$kmMin")
                urlBuilder.append("&a4_max=$kmMax")
            }

            val url = urlBuilder.toString()
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                startActivity(intent)
            } catch (e: Exception) {
                context?.showCustomToast("Tarayıcı açılamadı", R.drawable.uygulama_logosu)
            }
        }

        dialogBinding.btnVehicleClose.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout(
                (displayMetrics.widthPixels * 0.9).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(android.view.Gravity.CENTER)
        }
    }

    private fun showDeleteConfirmation(vehicle: Vehicle, onDeleted: () -> Unit) {
        showModernConfirmationDialog(
            title = "Aracı Sil?",
            message = "${vehicle.name} (${vehicle.plate}) aracını silmek istediğinizden emin misiniz? Bu araca ait tüm bakım ve gider kayıtları da silinecektir.",
            iconResId = R.drawable.ic_delete,
            iconColor = "#F44336",
            iconBgColor = "#FFEBEE",
            onConfirm = {
                viewModel.deleteVehicle(vehicle)
                onDeleted()
                context?.showCustomToast("Araç silindi", R.drawable.uygulama_logosu)
            }
        )
    }

    private fun showModernConfirmationDialog(
        title: String,
        message: String,
        iconResId: Int,
        iconColor: String,
        iconBgColor: String,
        onConfirm: () -> Unit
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

        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).apply {
            setBackgroundColor(iconColor.toColorInt())
            setOnClickListener {
                onConfirm()
                dialog.dismiss()
            }
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()

        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout(
                (displayMetrics.widthPixels * 0.9).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(android.view.Gravity.CENTER)
        }
    }

    private fun showAddEditVehicleDialog(vehicle: Vehicle? = null) {
        val dialogBinding = DialogAddVehicleBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilVehicleMileage.editText!!, false)
        SmartTextWatcher.applyAmountFormatting(dialogBinding.tilVehiclePurchasePrice.editText!!)

        // Araç Tipi Dropdown
        val vehicleTypes = arrayOf("Otomobil", "Motosiklet", "Minibüs", "Kamyonet", "Kamyon", "Otobüs", "Diğer")
        val vehicleTypeAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, vehicleTypes)
        (dialogBinding.tilVehicleType.editText as? AutoCompleteTextView)?.setAdapter(vehicleTypeAdapter)

        // Yakıt Tipi Dropdown
        val fuelTypes = arrayOf("Benzin", "Benzin + LPG", "Dizel", "Elektrik")
        val fuelAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, fuelTypes)
        (dialogBinding.tilVehicleFuelType.editText as? AutoCompleteTextView)?.setAdapter(fuelAdapter)

        val sdf = SimpleDateFormat("dd/MM/yyyy", Locale("tr", "TR"))
        
        var selectedRegDate: Long? = vehicle?.registrationDate
        var selectedInsuranceDate: Long? = vehicle?.insuranceStartDate
        var selectedCascoDate: Long? = vehicle?.cascoStartDate
        var selectedInspectionDate: Long? = vehicle?.inspectionDate
        var selectedExhaustDate: Long? = vehicle?.exhaustEmissionDate

        fun setupDatePicker(til: com.google.android.material.textfield.TextInputLayout, getDate: () -> Long?, onDateSelected: (Long?) -> Unit) {
            val editText = til.editText!!
            
            // Text değiştikçe end icon (temizleme) görünürlüğünü kontrol et
            editText.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    til.isEndIconVisible = !s.isNullOrEmpty()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            til.isEndIconVisible = !editText.text.isNullOrEmpty()

            editText.setOnClickListener {
                val calendar = Calendar.getInstance()
                getDate()?.let { calendar.timeInMillis = it }
                
                showWheelDatePickerDialog(calendar) { isCleared ->
                    if (isCleared) {
                        val isReminderField = til == dialogBinding.tilVehicleRegDate || 
                                             til == dialogBinding.tilVehicleInsuranceStartDate || 
                                             til == dialogBinding.tilVehicleCascoStartDate || 
                                             til == dialogBinding.tilVehicleInspectionDate || 
                                             til == dialogBinding.tilVehicleExhaustEmissionDate
                        
                        if (isReminderField && vehicle != null && getDate() != null) {
                            val fieldName = when(til) {
                                dialogBinding.tilVehicleRegDate -> "Kayıt"
                                dialogBinding.tilVehicleInsuranceStartDate -> "Sigorta"
                                dialogBinding.tilVehicleCascoStartDate -> "Kasko"
                                dialogBinding.tilVehicleInspectionDate -> "Muayene"
                                dialogBinding.tilVehicleExhaustEmissionDate -> "Egzoz"
                                else -> "Tarih"
                            }
                            showModernConfirmationDialog(
                                title = "$fieldName Tarihini Temizle?",
                                message = "$fieldName tarihini temizlemek istediğinizden emin misiniz? Varsa bu tarihe ait hatırlatıcılar da silinecektir.",
                                iconResId = R.drawable.ic_delete,
                                iconColor = "#F44336",
                                iconBgColor = "#FFEBEE",
                                onConfirm = {
                                    onDateSelected(null)
                                    editText.setText("")
                                }
                            )
                        } else {
                            onDateSelected(null)
                            editText.setText("")
                        }
                    } else {
                        onDateSelected(calendar.timeInMillis)
                        editText.setText(sdf.format(calendar.time))
                    }
                }
            }

            til.setEndIconOnClickListener {
                val isReminderField = til == dialogBinding.tilVehicleRegDate || 
                                     til == dialogBinding.tilVehicleInsuranceStartDate || 
                                     til == dialogBinding.tilVehicleCascoStartDate || 
                                     til == dialogBinding.tilVehicleInspectionDate || 
                                     til == dialogBinding.tilVehicleExhaustEmissionDate

                if (isReminderField && vehicle != null && getDate() != null) {
                    val fieldName = when(til) {
                        dialogBinding.tilVehicleRegDate -> "Kayıt"
                        dialogBinding.tilVehicleInsuranceStartDate -> "Sigorta"
                        dialogBinding.tilVehicleCascoStartDate -> "Kasko"
                        dialogBinding.tilVehicleInspectionDate -> "Muayene"
                        dialogBinding.tilVehicleExhaustEmissionDate -> "Egzoz"
                        else -> "Tarih"
                    }
                    showModernConfirmationDialog(
                        title = "$fieldName Tarihini Temizle?",
                        message = "$fieldName tarihini temizlemek istediğinizden emin misiniz? Varsa bu tarihe ait hatırlatıcılar da silinecektir.",
                        iconResId = R.drawable.ic_delete,
                        iconColor = "#F44336",
                        iconBgColor = "#FFEBEE",
                        onConfirm = {
                            editText.text = null
                            onDateSelected(null)
                        }
                    )
                } else {
                    editText.text = null
                    onDateSelected(null)
                }
            }
        }

        setupDatePicker(dialogBinding.tilVehicleRegDate, { selectedRegDate }) { selectedRegDate = it }
        setupDatePicker(dialogBinding.tilVehicleInsuranceStartDate, { selectedInsuranceDate }) { selectedInsuranceDate = it }
        setupDatePicker(dialogBinding.tilVehicleCascoStartDate, { selectedCascoDate }) { selectedCascoDate = it }
        setupDatePicker(dialogBinding.tilVehicleInspectionDate, { selectedInspectionDate }) { selectedInspectionDate = it }
        setupDatePicker(dialogBinding.tilVehicleExhaustEmissionDate, { selectedExhaustDate }) { selectedExhaustDate = it }

        if (vehicle != null) {
            dialogBinding.tvDialogTitle.text = "Aracı Düzenle"
            dialogBinding.tilVehicleName.editText?.setText(vehicle.name)
            dialogBinding.tilVehiclePlate.editText?.setText(vehicle.plate)
            dialogBinding.tilVehicleBrand.editText?.setText(vehicle.brand)
            dialogBinding.tilVehicleModel.editText?.setText(vehicle.model)
            dialogBinding.tilVehicleYear.editText?.setText(vehicle.year?.toString() ?: "")
            dialogBinding.tilVehicleMileage.editText?.setText(vehicle.currentMileage.toString())
            dialogBinding.tilVehiclePurchasePrice.editText?.setText(vehicle.purchasePrice?.let { String.format("%.2f", it) } ?: "")
            (dialogBinding.tilVehicleType.editText as? AutoCompleteTextView)?.setText(vehicle.vehicleType, false)
            (dialogBinding.tilVehicleFuelType.editText as? AutoCompleteTextView)?.setText(vehicle.fuelType, false)
            dialogBinding.tilVehicleChassis.editText?.setText(vehicle.chassisNumber)
            dialogBinding.tilVehicleEngine.editText?.setText(vehicle.engineNumber)
            dialogBinding.tilVehicleRegSeries.editText?.setText(vehicle.registrationSeriesNumber)
            val combinedInsurance = buildString {
                append(vehicle.insuranceCompany ?: "")
                if (!vehicle.insurancePolicyNo.isNullOrEmpty()) {
                    if (isNotEmpty()) append(" ")
                    append(vehicle.insurancePolicyNo)
                }
            }
            dialogBinding.tilVehicleInsuranceInfo.editText?.setText(combinedInsurance)

            val combinedCasco = buildString {
                append(vehicle.cascoCompany ?: "")
                if (!vehicle.cascoPolicyNo.isNullOrEmpty()) {
                    if (isNotEmpty()) append(" ")
                    append(vehicle.cascoPolicyNo)
                }
            }
            dialogBinding.tilVehicleCascoInfo.editText?.setText(combinedCasco)
            
            selectedRegDate?.let { dialogBinding.tilVehicleRegDate.editText?.setText(sdf.format(Date(it))) }
            selectedInsuranceDate?.let { dialogBinding.tilVehicleInsuranceStartDate.editText?.setText(sdf.format(Date(it))) }
            selectedCascoDate?.let { dialogBinding.tilVehicleCascoStartDate.editText?.setText(sdf.format(Date(it))) }
            selectedInspectionDate?.let { dialogBinding.tilVehicleInspectionDate.editText?.setText(sdf.format(Date(it))) }
            selectedExhaustDate?.let { dialogBinding.tilVehicleExhaustEmissionDate.editText?.setText(sdf.format(Date(it))) }
        }

        dialogBinding.btnSaveVehicle.setOnClickListener {
            val name = dialogBinding.tilVehicleName.editText?.text.toString()
            val vehicleType = dialogBinding.tilVehicleType.editText?.text.toString()
            val plate = dialogBinding.tilVehiclePlate.editText?.text.toString()
            val brand = dialogBinding.tilVehicleBrand.editText?.text.toString()
            val model = dialogBinding.tilVehicleModel.editText?.text.toString()
            val yearStr = dialogBinding.tilVehicleYear.editText?.text.toString()
            val fuelType = dialogBinding.tilVehicleFuelType.editText?.text.toString()
            val mileageStr = dialogBinding.tilVehicleMileage.editText?.text.toString().replace(".", "")
            val purchasePriceStr = dialogBinding.tilVehiclePurchasePrice.editText?.text.toString().replace(".", "").replace(",", ".")
            
            val chassis = dialogBinding.tilVehicleChassis.editText?.text.toString()
            val engine = dialogBinding.tilVehicleEngine.editText?.text.toString()
            val regSeries = dialogBinding.tilVehicleRegSeries.editText?.text.toString()
            val insInfo = dialogBinding.tilVehicleInsuranceInfo.editText?.text.toString()
            val casInfo = dialogBinding.tilVehicleCascoInfo.editText?.text.toString()

            // Split Company and Policy No
            fun splitInfo(info: String): Pair<String?, String?> {
                if (info.isBlank()) return null to null
                val parts = info.trim().split(Regex("\\s+"), 2)
                return if (parts.size > 1) {
                    parts[0] to parts[1]
                } else {
                    parts[0] to null
                }
            }

            val (insCompany, insPolicy) = splitInfo(insInfo)
            val (casCompany, casPolicy) = splitInfo(casInfo)

            if (name.isBlank() || vehicleType.isBlank() || plate.isBlank() || brand.isBlank() || model.isBlank() || 
                yearStr.isBlank() || mileageStr.isBlank() || fuelType.isBlank()) {
                context?.showCustomToast("Lütfen zorunlu alanları (*) doldurunuz")
                return@setOnClickListener
            }

            // Sigorta ve Kasko Tarih Kontrolü
            if (insInfo.isNotBlank() && selectedInsuranceDate == null) {
                context?.showCustomToast("Sigorta bilgisi girdiğiniz için lütfen tarih seçiniz.")
                return@setOnClickListener
            }

            if (casInfo.isNotBlank() && selectedCascoDate == null) {
                context?.showCustomToast("Kasko bilgisi girdiğiniz için lütfen tarih seçiniz.")
                return@setOnClickListener
            }

            val year = yearStr.toIntOrNull()
            val mileage = mileageStr.toIntOrNull() ?: 0
            val purchasePrice = purchasePriceStr.toDoubleOrNull()
            
            if (vehicle == null) {
                viewModel.addVehicle(
                    name, plate, brand, model, year, fuelType, vehicleType, mileage,
                    chassis, engine, selectedRegDate, regSeries, null,
                    selectedInsuranceDate, selectedCascoDate, selectedInspectionDate, selectedExhaustDate, purchasePrice,
                    insCompany, insPolicy, casCompany, casPolicy
                )
                context?.showCustomToast("Araç başarıyla eklendi", R.drawable.uygulama_logosu)
            } else {
                val updatedVehicle = vehicle.copy(
                    name = name,
                    vehicleType = vehicleType,
                    plate = plate,
                    brand = brand,
                    model = model,
                    year = year,
                    fuelType = fuelType,
                    currentMileage = mileage,
                    chassisNumber = chassis,
                    engineNumber = engine,
                    registrationDate = selectedRegDate,
                    registrationSeriesNumber = regSeries,
                    insuranceStartDate = selectedInsuranceDate,
                    cascoStartDate = selectedCascoDate,
                    inspectionDate = selectedInspectionDate,
                    exhaustEmissionDate = selectedExhaustDate,
                    purchasePrice = purchasePrice,
                    insuranceCompany = insCompany,
                    insurancePolicyNo = insPolicy,
                    cascoCompany = casCompany,
                    cascoPolicyNo = casPolicy
                )
                viewModel.updateVehicle(updatedVehicle)
                context?.showCustomToast("Araç güncellendi", R.drawable.uygulama_logosu)
            }
            dialog.dismiss()
        }

        dialogBinding.btnCancelVehicle.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout(
                (displayMetrics.widthPixels * 0.9).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(android.view.Gravity.CENTER)
        }
    }

    private fun showWheelDatePickerDialog(calendar: Calendar, onDateSelected: (Boolean) -> Unit) {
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
        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = months; npMonth.value = calendar.get(Calendar.MONTH)
        npYear.minValue = 2000; npYear.maxValue = 2045; npYear.value = calendar.get(Calendar.YEAR)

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
        updateDayName()

        npDay.setOnValueChangedListener { _, _, _ -> updateDayName() }
        npMonth.setOnValueChangedListener { _, _, _ -> updateDays(); updateDayName() }
        npYear.setOnValueChangedListener { _, _, _ -> updateDays(); updateDayName() }

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            calendar.set(Calendar.YEAR, npYear.value)
            calendar.set(Calendar.MONTH, npMonth.value)
            calendar.set(Calendar.DAY_OF_MONTH, npDay.value)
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

    private fun makeCopyable(view: View, label: String) {
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener {
            val tv = view as? TextView ?: return@setOnClickListener
            val text = tv.text?.toString() ?: return@setOnClickListener
            if (text.isNotBlank()) {
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText(label, text)
                clipboard.setPrimaryClip(clip)
                requireContext().showCustomToast("'$text' panoya kopyalandı")
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        viewModel.clearSelection()
        _binding = null
    }
}
