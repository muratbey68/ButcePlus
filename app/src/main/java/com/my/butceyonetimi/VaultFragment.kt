package com.my.butceyonetimi

import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.tasks.await
import dagger.hilt.android.AndroidEntryPoint
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.materialswitch.MaterialSwitch
import com.my.butceyonetimi.databinding.FragmentVaultBinding
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.util.*

@AndroidEntryPoint
class VaultFragment : Fragment() {

    private var _binding: FragmentVaultBinding? = null
    private val binding get() = _binding!!
    private val viewModel: VaultViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private lateinit var adapter: VaultAdapter
    @javax.inject.Inject lateinit var syncManager: SyncManager
    private var currentSelectionModeActive: Boolean = false
    private var isVaultBalanceVisible: Boolean = true

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            viewModel.clearSelection()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentVaultBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)
        
        // 1. ÖNCE HEDEF UI: Diğer her şeyden önce hedef görünürlüğünü ayarla ki flaş olmasın
        setupGoalUI()
        setupVisibilitySettingsUI()
        setupVisibilitySettingsUI()
        setupPrivacyMode()
        
        setupSelectionUI()
        setupSwipeRefresh()
        setupRecyclerView()
        observeViewModel()
        setupFab()
    }

    private fun setupGoalUI() {
        binding.btnSetGoal.setOnClickListener { showSetGoalDialog() }
        binding.btnEditGoal.setOnClickListener { showSetGoalDialog() }
        binding.btnDeleteGoal.setOnClickListener { showDeleteGoalConfirmationDialog() }
        
        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        
        // KRİTİK: İlk kurulumda UI'ı SharedPreferences'a göre KİLİTLE
        // Bu sayede observer tetiklenene kadar butonun görünmesi imkansız hale gelir.
        val hasGoalAmount = prefs.getFloat(Constants.KEY_VAULT_GOAL_AMOUNT, 0f) > 0
        if (hasGoalAmount) {
            binding.btnSetGoal.visibility = View.GONE
            binding.layoutGoalProgress.visibility = View.VISIBLE
            // Butonları da şimdiden gizle/göster yapalım ki geçiş pürüzsüz olsun
            binding.btnEditGoal.visibility = View.VISIBLE
            binding.btnDeleteGoal.visibility = View.VISIBLE
        } else {
            binding.btnSetGoal.visibility = View.VISIBLE
            binding.layoutGoalProgress.visibility = View.GONE
            binding.btnEditGoal.visibility = View.GONE
            binding.btnDeleteGoal.visibility = View.GONE
        }

        viewModel.goalProgress.observe(viewLifecycleOwner) { progress ->
            // Güncel SharedPreferences kontrolü (Silme işlemi yapılmış olabilir)
            val currentHasGoal = prefs.getFloat(Constants.KEY_VAULT_GOAL_AMOUNT, 0f) > 0
            
            if (progress == null) {
                if (!currentHasGoal) {
                    binding.btnSetGoal.visibility = View.VISIBLE
                    binding.layoutGoalProgress.visibility = View.GONE
                }
                // Eğer hedef varsa ama progress gelmediyse, yukarıdaki ilk kurulum halini korur.
            } else {
                // Veri geldiğinde alanları doldur ve görünürlüğü doğrula
                binding.btnSetGoal.visibility = View.GONE
                binding.layoutGoalProgress.visibility = View.VISIBLE
                binding.btnEditGoal.visibility = View.VISIBLE
                binding.btnDeleteGoal.visibility = View.VISIBLE
                
                binding.progressGoal.progress = progress.progressPercent
                binding.tvGoalProgressPercent.text = if (isVaultBalanceVisible) "%${progress.progressPercent}" else "% **"
                binding.tvGoalRemaining.text = if (isVaultBalanceVisible) "Kalan: ${formatPrice(progress.remainingAmount)}" else "Kalan: ₺ ****"
                binding.tvGoalProbability.text = if (isVaultBalanceVisible) "%${progress.probability}" else "% **"
                binding.tvMonthlyRequired.text = if (isVaultBalanceVisible) formatPrice(progress.monthlyRequired) else "₺ ****"
                binding.tvCurrentAvgSaving.text = if (isVaultBalanceVisible) formatPrice(progress.averageMonthlySaving) else "₺ ****"
                
                // Tarih ve Süre Bilgileri
                val startDate = prefs.getLong(Constants.KEY_VAULT_GOAL_START_DATE, 0L)
                val targetMonths = progress.targetMonths
                
                if (startDate > 0 && targetMonths > 0) {
                    val dateFormat = java.text.SimpleDateFormat("dd MMMM yyyy", java.util.Locale("tr"))
                    val startCal = java.util.Calendar.getInstance().apply { timeInMillis = startDate }
                    binding.tvVaultStartDate.text = if (isVaultBalanceVisible) "Hedef Başlangıç Tarihi: ${dateFormat.format(startCal.time)}" else "Hedef Başlangıç Tarihi: **.**.****"
                    binding.tvVaultStartDate.visibility = View.VISIBLE
                    
                    val endCal = java.util.Calendar.getInstance().apply { 
                        timeInMillis = startDate
                        add(java.util.Calendar.MONTH, targetMonths)
                    }
                    binding.tvVaultEndDate.text = if (isVaultBalanceVisible) "Hedef Bitiş Tarihi: ${dateFormat.format(endCal.time)}" else "Hedef Bitiş Tarihi: **.**.****"
                    binding.tvVaultEndDate.visibility = View.VISIBLE
                    
                    val nowCal = java.util.Calendar.getInstance()
                    val diffYears = nowCal.get(java.util.Calendar.YEAR) - startCal.get(java.util.Calendar.YEAR)
                    val elapsedMonths = (diffYears * 12 + nowCal.get(java.util.Calendar.MONTH) - startCal.get(java.util.Calendar.MONTH)).coerceAtLeast(0)
                    
                    binding.tvVaultGoalDuration.text = if (isVaultBalanceVisible) "$targetMonths Ay - Geçen Süre: $elapsedMonths ay" else "** Ay - Geçen Süre: ** ay"
                    binding.tvVaultGoalDuration.visibility = View.VISIBLE
                } else {
                    binding.tvVaultStartDate.visibility = View.GONE
                    binding.tvVaultEndDate.visibility = View.GONE
                    binding.tvVaultGoalDuration.visibility = View.GONE
                }

                val currentAmount = prefs.getFloat(Constants.KEY_VAULT_GOAL_AMOUNT, 0f)
                binding.tvVaultTargetAmount.text = if (isVaultBalanceVisible) "Hedef Tutar: ${formatPrice(currentAmount.toDouble())}" else "Hedef Tutar: ₺ ****"
                binding.tvVaultTargetAmount.visibility = if (currentAmount > 0) View.VISIBLE else View.GONE
                
                if (isVaultBalanceVisible) {
                    if (progress.probability >= 100) {
                        binding.tvGoalInfo.text = getString(R.string.msg_goal_on_track, formatPrice(progress.averageMonthlySaving), formatPrice(progress.monthlyRequired))
                    } else {
                        binding.tvGoalInfo.text = getString(R.string.msg_goal_info_format, formatPrice(progress.averageMonthlySaving), formatPrice(progress.monthlyRequired), formatPrice(progress.monthlyDiff))
                    }
                } else {
                    binding.tvGoalInfo.text = "Gizlilik modu aktif. Hedef detaylarını görmek için gizlilik modunu kapatın."
                }
                
                binding.tvGoalRecommendation.text = if (isVaultBalanceVisible) progress.recommendation else "****"
                binding.tvGoalRecommendation.visibility = View.VISIBLE
            }
        }
    }

    private fun setupPrivacyMode() {
        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        isVaultBalanceVisible = prefs.getBoolean("key_vault_balance_visible", true)
        
        updatePrivacyModeUI()

        binding.btnToggleVaultVisibility.setOnClickListener {
            isVaultBalanceVisible = !isVaultBalanceVisible
            prefs.edit().putBoolean("key_vault_balance_visible", isVaultBalanceVisible).apply()
            updatePrivacyModeUI()
            updateTotalDisplay()
            adapter.setBalanceVisibility(isVaultBalanceVisible)
        }
    }

    private fun updatePrivacyModeUI() {
        val iconRes = if (isVaultBalanceVisible) R.drawable.ic_visibility_on else R.drawable.ic_visibility_off
        binding.btnToggleVaultVisibility.setImageResource(iconRes)
        setupGoalUI() // Hedef UI'ı da gizlilik moduna göre güncelle
    }

    private fun setupVisibilitySettingsUI() {
        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        
        binding.btnVaultVisibilitySettings.visibility = if (!householdId.isNullOrEmpty()) View.VISIBLE else View.GONE
        binding.btnVaultVisibilitySettings.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                if (syncManager.isAdmin()) {
                    showVisibilitySettingsDialog()
                } else {
                    requireContext().showCustomToast("Yönetici olmadığınız için bu işlemi yapamazsınız.")
                }
            }
        }
    }

    private fun showVisibilitySettingsDialog() {
        viewLifecycleOwner.lifecycleScope.launch {
            val members = sharedViewModel.memberMap.value ?: return@launch
            val householdInfo = syncManager.getHouseholdFullInfo() ?: return@launch
            
            // Kasa erişimi için yetkili kullanıcıları al (önce vault_authorized_users, yoksa admins listesini kullan)
            val authorizedUsers = (householdInfo[Constants.KEY_VAULT_AUTHORIZED_USERS] as? List<String> 
                ?: householdInfo["admins"] as? List<String> 
                ?: emptyList()).toMutableList()
            
            val currentUserId = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid

            val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_vault_visibility_settings, null)
            val permissionContainer = dialogView.findViewById<LinearLayout>(R.id.layout_members_permission_container)
            
            // Yetkilendirme durumu ve admin bilgisi için map'ler
            val permissionStatusMap = mutableMapOf<String, Boolean>()
            val adminUids = mutableSetOf<String>()

            members.forEach { (uid, name) ->
                val memberInfo = (sharedViewModel.householdMembers.value ?: emptyList()).find { it["uid"] == uid }
                val isAdmin = memberInfo?.get("isAdmin") as? Boolean ?: false
                val isInitiallyAuthorized = authorizedUsers.contains(uid)
                
                permissionStatusMap[uid] = isInitiallyAuthorized
                if (isAdmin) adminUids.add(uid)

                val permissionSwitch = MaterialSwitch(requireContext()).apply {
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, 16, 0, 16)
                    layoutParams = lp
                    text = if (uid == currentUserId) "$name (Ben)" else name
                    textSize = 18f
                    isChecked = isInitiallyAuthorized

                    // Yönetici vs yazısını kaldırdık, sadece isim görünecek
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
                AppLogger.i("VaultFragment", "Save button clicked")
                
                // KRİTİK KONTROL: En az bir kişi yetkili kalmalı
                val authorizedCount = permissionStatusMap.filter { it.value }.size

                if (authorizedCount == 0) {
                    AppLogger.w("VaultFragment", "No authorized users - showing toast")
                    requireContext().showCustomToast("En az bir kullanıcı kasa yetkisine sahip olmalıdır!")
                    return@setOnClickListener
                }

                AppLogger.i("VaultFragment", "Save button validation passed, disabling button")
                saveButton.isEnabled = false
                btnProgress.visibility = View.VISIBLE

                viewLifecycleOwner.lifecycleScope.launch {
                    val finalAuthorizedList = permissionStatusMap.filter { it.value }.keys.toList()
                    
                    try {
                        AppLogger.i("VaultFragment", "Saving vault permissions: ${finalAuthorizedList.size} users authorized")
                        val result = syncManager.updateVaultAuthorizedUsersList(finalAuthorizedList)
                        AppLogger.i("VaultFragment", "updateVaultAuthorizedUsersList result: ${result.first} - ${result.second}")
                        
                        if (result.first) {
                            AppLogger.i("VaultFragment", "Vault permissions saved successfully")
                            requireContext().showCustomToast("Yetki ayarları güncellendi.")
                            dialog.dismiss()
                        } else {
                            AppLogger.e("VaultFragment", "Failed to save vault permissions: ${result.second}")
                            requireContext().showCustomToast("Hata: ${result.second}")
                            saveButton.isEnabled = true
                            btnProgress.visibility = View.GONE
                        }
                    } catch (e: Exception) {
                        AppLogger.e("VaultFragment", "Yetki ayarları güncellenirken hata", e)
                        requireContext().showCustomToast("Hata: ${e.message ?: "Bilinmeyen hata"}")
                        saveButton.isEnabled = true
                        btnProgress.visibility = View.GONE
                    }
                }
            }
            dialog.show()
        }
    }

    private fun showSetGoalDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_add_vault_item, null)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_dialog_title).text = getString(R.string.label_vault_goal)
        
        val tilAmount = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_amount)
        val etAmount = dialogView.findViewById<TextInputEditText>(R.id.et_vault_item_amount)
        val tilMonths = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_quantity)
        val etMonths = dialogView.findViewById<TextInputEditText>(R.id.et_vault_item_quantity)
        
        tilAmount.hint = getString(R.string.label_target_amount)
        tilMonths.hint = getString(R.string.label_target_months)
        tilMonths.visibility = View.VISIBLE
        
        // Gizlenecek alanlar
        dialogView.findViewById<View>(R.id.et_vault_item_name).parent.let { if (it is View) it.visibility = View.GONE }
        dialogView.findViewById<View>(R.id.til_asset_type).visibility = View.GONE
        dialogView.findViewById<View>(R.id.til_gold_type).visibility = View.GONE
        dialogView.findViewById<View>(R.id.cb_manual_price).visibility = View.GONE
        dialogView.findViewById<View>(R.id.tv_manual_price_info).visibility = View.GONE
        dialogView.findViewById<View>(R.id.cv_live_price_container).visibility = View.GONE
        dialogView.findViewById<View>(R.id.toggle_transaction_type).visibility = View.GONE
        dialogView.findViewById<View>(R.id.til_asset_price).visibility = View.GONE

        SmartTextWatcher.applyAmountFormatting(etAmount)
        etMonths.inputType = android.text.InputType.TYPE_CLASS_NUMBER

        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val currentAmount = prefs.getFloat(Constants.KEY_VAULT_GOAL_AMOUNT, 0f)
        val currentMonths = prefs.getInt(Constants.KEY_VAULT_GOAL_MONTHS, 0)
        
        if (currentAmount > 0) etAmount.setText(formatNumber(currentAmount.toDouble()).replace(".", ""))
        if (currentMonths > 0) etMonths.setText(currentMonths.toString())

        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_dialog_save).setOnClickListener {
            val amount = parseFormattedAmount(etAmount.text.toString())
            val months = etMonths.text.toString().toIntOrNull() ?: 0
            
            if (amount > 0 && months > 0) {
                val btnSave = it as? com.google.android.material.button.MaterialButton
                btnSave?.isEnabled = false
                
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = syncManager.updateVaultGoal(amount, months)
                    if (result.first) {
                        prefs.edit()
                            .putFloat(Constants.KEY_VAULT_GOAL_AMOUNT, amount.toFloat())
                            .putInt(Constants.KEY_VAULT_GOAL_MONTHS, months)
                            .putLong(Constants.KEY_VAULT_GOAL_START_DATE, System.currentTimeMillis())
                            .apply()
                        viewModel.calculateGoalProgress()
                        dialog.dismiss()
                    } else {
                        btnSave?.isEnabled = true
                        requireContext().showCustomToast(result.second)
                    }
                }
            } else {
                requireContext().showCustomToast(getString(R.string.error_invalid_goal))
            }
        }
        
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showDeleteGoalConfirmationDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Mevcut kasa hedefini silmek istediğinizden emin misiniz?"
        
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_yes).setOnClickListener {
            deleteGoal()
            dialog.dismiss()
        }
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun deleteGoal() {
        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        
        viewLifecycleOwner.lifecycleScope.launch {
            val result = syncManager.deleteVaultGoal()
            if (result.first) {
                prefs.edit()
                    .remove(Constants.KEY_VAULT_GOAL_AMOUNT)
                    .remove(Constants.KEY_VAULT_GOAL_MONTHS)
                    .remove(Constants.KEY_VAULT_GOAL_START_DATE)
                    .apply()
                
                viewModel.calculateGoalProgress()
                requireContext().showCustomToast("Hedef başarıyla silindi")
            } else {
                requireContext().showCustomToast(result.second)
            }
        }
    }

    private fun setupSwipeRefresh() {
        binding.swipeRefreshVault.setColorSchemeResources(R.color.primary)
        binding.swipeRefreshVault.setOnRefreshListener {
            sharedViewModel.triggerSync()
            sharedViewModel.fetchExchangeRates(requireContext())
            viewModel.updateListItems()
            viewModel.scanAndTransferPastBalances()
            
            // UI'da güncellendi bildirimini göster
            requireContext().showCustomToast("Kasa bakiyesi güncellendi")
            
            // Simgeyi bir süre sonra gizle
            _binding?.swipeRefreshVault?.postDelayed({
                _binding?.swipeRefreshVault?.isRefreshing = false
            }, 1000)
        }
    }

    private fun setupSelectionUI() {
        binding.btnSelectAll.setOnClickListener {
            viewModel.selectAll()
        }

        binding.btnDeleteSelected.setOnClickListener {
            showMultiDeleteConfirmation()
        }
    }

    private fun showMultiDeleteConfirmation() {
        val selectedItems = viewModel.getSelectedVaultItems()
        if (selectedItems.isEmpty()) return

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = 
            "${selectedItems.size} adet kaydı silmek istediğinizden emin misiniz?"
        
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_yes).setOnClickListener {
            selectedItems.forEach { viewModel.delete(it) }
            requireContext().showCustomToast("${selectedItems.size} adet kayıt silindi")
            viewModel.clearSelection()
            dialog.dismiss()
        }
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun updateSelectionUI(count: Int, isSelectionMode: Boolean) {
        currentSelectionModeActive = isSelectionMode
        backPressedCallback.isEnabled = isSelectionMode
        
        // Önce SwipeRefresh'i devre dışı bırak ve varsa aktif yenilemeyi durdur.
        binding.swipeRefreshVault.isEnabled = !isSelectionMode
        if (isSelectionMode) {
            binding.swipeRefreshVault.isRefreshing = false
            
            // Devam eden dokunmatik hareketi tamamen iptal etmek için CANCEL sinyali gönder.
            val now = android.os.SystemClock.uptimeMillis()
            val cancelEvent = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            binding.swipeRefreshVault.dispatchTouchEvent(cancelEvent)
            cancelEvent.recycle()

            binding.rvVaultItems.requestDisallowInterceptTouchEvent(true)
        }

        binding.layoutSelectionHeader.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
        binding.layoutTotalBalance.visibility = if (isSelectionMode) View.GONE else View.VISIBLE
        
        if (isSelectionMode) {
            // Hepsini seç butonunun ikonunu sabit tut (çift tık ikonu)
            binding.btnSelectAll.setImageResource(R.drawable.ic_check_all_modern)

            binding.fabAddVaultItem.hide()
        } else {
            // Sadece yetkili ise FAB'ı göster
            val isAuthorized = viewModel.getRepository().getSyncManager().isVaultAuthorizedFlow.value
            if (isAuthorized) {
                binding.fabAddVaultItem.show()
            } else {
                binding.fabAddVaultItem.hide()
            }
        }
        
        // Seçim durumunda/sonrasında toplam gösterimini yenile
        updateTotalDisplay()
    }

    private fun updateTotalDisplay() {
        val items = viewModel.allVaultItems.value ?: emptyList()
        val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
        
        val nf = java.text.NumberFormat.getNumberInstance(Locale("tr", "TR"))
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2

        if (currentSelectionModeActive) {
            val selectedItems = viewModel.getSelectedVaultItems()
            val count = selectedItems.size
            val totalSelected = calculateTotal(selectedItems, rates)
            val totalStr = if (isVaultBalanceVisible) "${nf.format(totalSelected)} ₺" else "₺ ****"
            binding.tvSelectionCount.text = "Seçilen ($count) Kayıt Toplamı: $totalStr"
        } else {
            val total = calculateTotal(items, rates)
            val totalStr = if (isVaultBalanceVisible) "${nf.format(total)} ₺" else "₺ ****"
            binding.tvTotalVaultBalance.text = totalStr
            
            val lastUpdate = sharedViewModel.lastRatesUpdate.value ?: 0L
            if (lastUpdate > 0) {
                val sdf = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
                binding.tvLastCalculationTime.text = "Son güncelleme: ${sdf.format(Date(lastUpdate))}"
            }

        }
    }

    private fun calculateTotal(items: List<VaultItem>, rates: Map<String, Double>): Double {
        var total = 0.0
        items.forEach { item ->
            if (item.type == "CASH") {
                total += item.amount
            } else {
                val livePrice = rates[item.type] ?: 0.0
                val displayPrice = if (item.isManualPrice && item.assetPrice > 0) {
                    item.assetPrice
                } else if (livePrice > 0) {
                    livePrice
                } else {
                    item.assetPrice
                }
                total += item.quantity * displayPrice
            }
        }
        return total
    }

    private fun observeViewModel() {
        binding.layoutNoPermission.setOnClickListener { /* Yetkisiz erişimde alttaki tıklamaları engelle */ }

        viewLifecycleOwner.lifecycleScope.launch {
            syncManager.isVaultAuthorizedFlow.collect { isAuthorized ->
                if (isAuthorized) {
                    binding.layoutNoPermission.visibility = View.GONE
                    if (!currentSelectionModeActive) {
                        binding.fabAddVaultItem.show()
                    }
                    binding.swipeRefreshVault.visibility = View.VISIBLE
                    binding.layoutTotalBalance.visibility = View.VISIBLE
                } else {
                    binding.layoutNoPermission.visibility = View.VISIBLE
                    binding.fabAddVaultItem.hide()
                    binding.swipeRefreshVault.visibility = View.GONE
                    binding.layoutTotalBalance.visibility = View.GONE
                    binding.layoutEmptyVault.visibility = View.GONE
                    adapter.submitList(emptyList())
                }
            }
        }

        sharedViewModel.themeType.observe(viewLifecycleOwner) { themeType ->
            viewModel.setThemeType(themeType)
        }

        sharedViewModel.memberMap.observe(viewLifecycleOwner) { map ->
            viewModel.setMemberMap(map)
        }

        viewModel.vaultListItems.observe(viewLifecycleOwner) { items ->
            adapter.submitList(items)
            binding.layoutEmptyVault.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }

        viewModel.allVaultItems.observe(viewLifecycleOwner) {
            updateTotalDisplay()
        }

        sharedViewModel.exchangeRates.observe(viewLifecycleOwner) { rates ->
            viewModel.setExchangeRates(rates ?: emptyMap())
            updateTotalDisplay()
        }

        sharedViewModel.lastRatesUpdate.observe(viewLifecycleOwner) {
            updateTotalDisplay()
        }

        viewModel.isSelectionMode.observe(viewLifecycleOwner) { isMode ->
            val selected = viewModel.selectedItems.value ?: emptySet()
            updateSelectionUI(selected.size, isMode)
            backPressedCallback.isEnabled = isMode
        }

        viewModel.selectedItems.observe(viewLifecycleOwner) { selected ->
            val isMode = viewModel.isSelectionMode.value ?: false
            updateSelectionUI(selected.size, isMode)
            backPressedCallback.isEnabled = isMode
        }
    }

    private fun updateTotalBalance(items: List<VaultItem>, rates: Map<String, Double>, lastUpdate: Long) {
        updateTotalDisplay()
    }

    private fun setupFab() {
        binding.fabAddVaultItem.setOnClickListener {
            showAddVaultItemDialog()
        }
    }

    private fun setupRecyclerView() {
        adapter = VaultAdapter(
            onItemClick = { item -> showActionDialog(item) },
            onItemLongClick = { id -> viewModel.toggleSelection(id) }
        )
        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        adapter.setBalanceVisibility(prefs.getBoolean("key_vault_balance_visible", true))

        binding.rvVaultItems.layoutManager = LinearLayoutManager(context)
        binding.rvVaultItems.adapter = adapter
    }

    private fun showActionDialog(item: VaultItem) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null, false)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_detail_name).text = item.name
        val categoryText = when {
            item.type.contains("GOLD") || item.type.contains("ALTIN") -> getString(R.string.label_gold)
            item.type == "SILVER" -> getString(R.string.label_silver)
            else -> getString(R.string.label_cash)
        }
        dialogView.findViewById<TextView>(R.id.tv_detail_category).text = categoryText
        
        val cvCategoryIcon = dialogView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cv_category_icon)
        val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
        
        val (emoji, color) = when {
            item.type.contains("GOLD") || item.type.contains("ALTIN") -> "🪙" to android.graphics.Color.parseColor("#FFC107")
            item.type == "SILVER" -> "⚪" to android.graphics.Color.parseColor("#9E9E9E")
            else -> "💵" to android.graphics.Color.parseColor("#4CAF50")
        }
        tvCategoryIcon.text = emoji
        cvCategoryIcon.setCardBackgroundColor(color)
        
        val trLocale = Locale("tr", "TR")
        val trSymbols = DecimalFormatSymbols(trLocale)
        trSymbols.groupingSeparator = '.'
        trSymbols.decimalSeparator = ','
        val trDecimalFormat = DecimalFormat("#,##0.00", trSymbols)

        val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
        val isLiveAsset = item.type != "CASH" || item.currencyCode != "TRY"
        val rateKey = if (item.type == "CASH") item.currencyCode else item.type
        
        // Manuel fiyat girilen varlıklarda kayıtlı fiyatı kullan, aksi halde güncel kuru al
        val currentRate = if (item.isManualPrice) item.assetPrice else (rates[rateKey] ?: 0.0)

        var displayAmountTl = Math.abs(item.amount)
        if (isLiveAsset && currentRate > 0) {
            displayAmountTl = Math.abs(item.quantity) * currentRate
        }

        val tvDetailAmount = dialogView.findViewById<TextView>(R.id.tv_detail_amount)
        dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix).text = "Tutar: "
        val sign = if (item.amount >= 0) "+" else "-"
        tvDetailAmount.text = "$sign${trDecimalFormat.format(displayAmountTl)} ₺"
        
        // Tutar Rengi: Artı ise Yeşil, Eksi ise Kırmızı
        if (item.amount >= 0) {
            tvDetailAmount.setTextColor(android.graphics.Color.parseColor("#4CAF50"))
        } else {
            tvDetailAmount.setTextColor(android.graphics.Color.parseColor("#F44336"))
        }

        val tvDetailAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
        if (isLiveAsset) {
            val unit = when {
                item.type == "CASH" -> when (item.currencyCode) {
                    "USD" -> " $"
                    "EUR" -> " €"
                    "GBP" -> " £"
                    else -> " " + item.currencyCode
                }
                item.type == "GOLD" || item.type == "SILVER" -> " gr"
                item.type == "USD" -> " $"
                item.type == "EUR" -> " €"
                item.type == "GBP" -> " £"
                item.type.contains("ALTIN") -> " adet"
                else -> if (item.type.contains("GOLD")) " gr" else " adet"
            }
            tvDetailAmountTry.visibility = View.VISIBLE
            tvDetailAmountTry.text = "Miktar: " + String.format(trLocale, "%.2f", Math.abs(item.quantity)) + unit
            tvDetailAmountTry.setTextColor(android.graphics.Color.GRAY)
        } else {
            tvDetailAmountTry.visibility = View.GONE
        }

        val sdf = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Kayıt Tarihi: ${sdf.format(Date(item.createdAt))}"
        
        val creatorName = if (item.isAutoTransfer) {
            "Sistem (Otomatik)"
        } else {
            val members = sharedViewModel.memberMap.value ?: emptyMap()
            members[item.createdBy] ?: (if (item.createdBy == sharedViewModel.getCurrentUser()?.uid) "Ben" else item.createdBy?.substringBefore("@"))
                ?: "Bilinmiyor"
        }
        val tvCreator = dialogView.findViewById<TextView>(R.id.tv_detail_creator)
        tvCreator.text = "Kaydeden: $creatorName"

        // İkonlar ve Dividers
        val layoutCreator = dialogView.findViewById<LinearLayout>(R.id.layout_detail_creator)
        val ivCreator = dialogView.findViewById<ImageView>(R.id.iv_detail_creator_icon)
        val ivAmount = dialogView.findViewById<ImageView>(R.id.iv_detail_amount_icon)
        val ivDate = dialogView.findViewById<ImageView>(R.id.iv_detail_date_icon)

        layoutCreator.visibility = View.VISIBLE
        val greenTint = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50"))

        ivCreator?.imageTintList = greenTint
        ivAmount?.imageTintList = greenTint
        ivDate?.imageTintList = greenTint

        // Reused fields for TCMB / Unit Price
        val layoutTcmb = dialogView.findViewById<LinearLayout>(R.id.layout_detail_created_at)
        val tvTcmb = dialogView.findViewById<TextView>(R.id.tv_detail_created_at)
        val ivTcmb = dialogView.findViewById<ImageView>(R.id.iv_detail_created_at_icon)
        val dividerTcmb = dialogView.findViewById<View>(R.id.divider_created_at)
        val dividerCreator = dialogView.findViewById<View>(R.id.divider_creator)

        layoutTcmb.visibility = View.GONE
        dividerTcmb.visibility = View.GONE
        dividerCreator.visibility = View.GONE // Nakit kayıtlarında gereksiz boşluk olmaması için varsayılan olarak GONE

        if (item.type != "CASH") {
            val typeLabel = when (item.type) {
                "SILVER" -> "Gümüş"
                "CEYREK_ALTIN" -> "Çeyrek Altın"
                "YARIM_ALTIN" -> "Yarım Altın"
                "TAM_ALTIN" -> "Tam Altın"
                "CUMHURIYET_ALTIN" -> "Cumhuriyet Altını"
                "ATA_ALTIN" -> "Ata Altın"
                "RESAT_ALTIN" -> "Reşat Altın"
                "HAMIT_ALTIN" -> "Hamit Altın"
                "USD" -> "Amerikan Doları"
                "EUR" -> "Euro"
                "GBP" -> "İngiliz Sterlini"
                "GOLD" -> "Gram Altın"
                else -> item.type
            }

            val isManual = item.isManualPrice
            val displayPrice = if (isManual) item.assetPrice else (rates[item.type] ?: 0.0)
            
            if (displayPrice > 0) {
                val formattedUnitPrice = formatPrice(displayPrice)
                
                layoutTcmb.visibility = View.VISIBLE
                dividerCreator.visibility = View.VISIBLE // Altında içerik olduğu için çizgiyi göster
                
                if (isManual) {
                    tvTcmb.text = "Birim Fiyat (Manuel): $formattedUnitPrice"
                    ivTcmb?.setImageResource(R.drawable.ic_edit)
                } else {
                    tvTcmb.text = "TCMB $typeLabel: $formattedUnitPrice"
                    ivTcmb?.setImageResource(R.drawable.ic_income_trending)

                    // TCMB Değer Güncelleme Tarihi alanı
                    val lastUpdate = sharedViewModel.lastRatesUpdate.value ?: 0L
                    if (lastUpdate > 0) {
                        val timeSdf = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                        val diff = System.currentTimeMillis() - lastUpdate
                        var timeText = "TCMB Değer Güncelleme Tarihi: ${timeSdf.format(Date(lastUpdate))}"
                        
                        if (diff > 24 * 60 * 60 * 1000) {
                            timeText += " (güncelleme alınamadı internet erişimi yok)"
                        }
                        
                        val layoutUpdateDate = dialogView.findViewById<LinearLayout>(R.id.layout_detail_payer)
                        val tvUpdateDate = dialogView.findViewById<TextView>(R.id.tv_detail_paid_by)
                        val ivUpdateDate = dialogView.findViewById<ImageView>(R.id.iv_paid_icon)

                        layoutUpdateDate.visibility = View.VISIBLE
                        dividerTcmb.visibility = View.VISIBLE // Üstünde TCMB alanı olduğu için çizgiyi göster
                        
                        ivUpdateDate.setImageResource(R.drawable.ic_history_modern)
                        ivUpdateDate.imageTintList = greenTint
                        tvUpdateDate.text = timeText
                        
                        dialogView.findViewById<TextView>(R.id.tv_detail_completion_date).visibility = View.GONE
                    }
                }
                ivTcmb?.imageTintList = greenTint
            }
        }

        // Yetki Kontrolü: ViewModel'daki merkezi mantığı kullan
        val canModify = viewModel.canModify(item)

        val layoutAdminActions = dialogView.findViewById<View>(R.id.layout_admin_actions)
        val btnEdit = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_detail_edit)
        val btnDelete = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_detail_delete)
        val dividerEditDelete = dialogView.findViewById<View>(R.id.view_edit_delete_divider)

        if (canModify) {
            layoutAdminActions.visibility = View.VISIBLE
            
            // Otomatik transfer ise DÜZENLEME butonunu gizle (Kimse düzenleyemesin)
            if (item.isAutoTransfer) {
                btnEdit.visibility = View.GONE
                dividerEditDelete.visibility = View.GONE
            } else {
                btnEdit.visibility = View.VISIBLE
                dividerEditDelete.visibility = View.VISIBLE
                btnEdit.setOnClickListener {
                    dialog.dismiss()
                    showAddVaultItemDialog(item)
                }
            }
            
            btnDelete.setOnClickListener {
                dialog.dismiss()
                showDeleteConfirmationDialog(item)
            }
        } else {
            layoutAdminActions.visibility = View.GONE
        }

        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_detail_mark_paid).visibility = View.GONE
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_detail_close).setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showDeleteConfirmationDialog(item: VaultItem) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "'${item.name}' varlığını silmek istediğinizden emin misiniz?"
        
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_yes).setOnClickListener {
            viewModel.delete(item)
            requireContext().showCustomToast(getString(R.string.msg_vault_deleted))
            dialog.dismiss()
        }
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showAddVaultItemDialog(itemToEdit: VaultItem? = null) {
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_vault_item, null)

        dialogView.findViewById<TextView>(R.id.tv_dialog_title).text = if (itemToEdit == null) "Yeni Kayıt Ekle" else "Kaydı Düzenle"
        
        val etName = dialogView.findViewById<TextInputEditText>(R.id.et_vault_item_name)
        val etAmount = dialogView.findViewById<TextInputEditText>(R.id.et_vault_item_amount)
        val etQuantity = dialogView.findViewById<TextInputEditText>(R.id.et_vault_item_quantity)
        val etAssetPrice = dialogView.findViewById<TextInputEditText>(R.id.et_asset_price)
        val tilAssetType = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_asset_type)
        val tilQuantity = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_quantity)
        val tilAmount = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_amount)
        val tilAssetPrice = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_asset_price)
        val menuType = dialogView.findViewById<MaterialAutoCompleteTextView>(R.id.menu_asset_type)
        val menuGoldType = dialogView.findViewById<MaterialAutoCompleteTextView>(R.id.menu_gold_type)
        val tilGoldType = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_gold_type)
        val tilCashCurrency = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_cash_currency)
        val menuCashCurrency = dialogView.findViewById<MaterialAutoCompleteTextView>(R.id.menu_cash_currency)
        val cbManualPrice = dialogView.findViewById<MaterialCheckBox>(R.id.cb_manual_price)
        val tvManualPriceInfo = dialogView.findViewById<TextView>(R.id.tv_manual_price_info)
        val tvLivePrice = dialogView.findViewById<TextView>(R.id.tv_live_price)
        val toggleTransactionType = dialogView.findViewById<MaterialButtonToggleGroup>(R.id.toggle_transaction_type)

        SmartTextWatcher.applyAmountFormatting(etAmount)
        SmartTextWatcher.applyAmountFormatting(etQuantity)
        SmartTextWatcher.applyAmountFormatting(etAssetPrice)

        val types = arrayOf(
            getString(R.string.label_cash),
            getString(R.string.label_gold),
            getString(R.string.label_silver)
        )
        val typeAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, types)
        menuType.setAdapter(typeAdapter)
        tilAssetType.setStartIconDrawable(R.drawable.ic_vault_modern)
        tilAssetType.setStartIconTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50")))

        val goldTypes = arrayOf(
            getString(R.string.gold_type_gram),
            getString(R.string.gold_type_ceyrek),
            getString(R.string.gold_type_yarim),
            getString(R.string.gold_type_tam),
            getString(R.string.gold_type_cumhuriyet)
        )
        val goldTypeAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, goldTypes)
        menuGoldType.setAdapter(goldTypeAdapter)
        tilGoldType.setStartIconDrawable(R.drawable.ic_summary_modern)
        tilGoldType.setStartIconTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#FFC107")))

        val cashCurrencies = arrayOf("TRY", "USD", "EUR", "GBP")
        val cashCurrencyAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, cashCurrencies)
        menuCashCurrency.setAdapter(cashCurrencyAdapter)
        if (itemToEdit == null) menuCashCurrency.setText("TRY", false)
        tilCashCurrency.setStartIconDrawable(R.drawable.ic_payments_modern)
        tilCashCurrency.setStartIconTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50")))

        fun getGoldTypeCode(selectedType: String): String {
            return when (selectedType) {
                getString(R.string.gold_type_ceyrek) -> "CEYREK_ALTIN"
                getString(R.string.gold_type_yarim) -> "YARIM_ALTIN"
                getString(R.string.gold_type_tam) -> "TAM_ALTIN"
                getString(R.string.gold_type_cumhuriyet) -> "CUMHURIYET_ALTIN"
                else -> "GOLD" // Gram Altın
            }
        }

        fun updateVisibilities() {
            val typeStr = menuType.text.toString()
            val isCash = typeStr == getString(R.string.label_cash)
            val isGold = typeStr == getString(R.string.label_gold)
            val isSilver = typeStr == getString(R.string.label_silver)
            
            tilAssetType.helperText = null
            tilGoldType.helperText = null

            when {
                isGold -> {
                    tilAssetType.setStartIconDrawable(R.drawable.ic_summary_modern)
                    tilAssetType.setStartIconTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#FFC107")))
                }
                isSilver -> {
                    tilAssetType.setStartIconDrawable(R.drawable.ic_summary_modern)
                    tilAssetType.setStartIconTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#9E9E9E")))
                }
                else -> {
                    tilAssetType.setStartIconDrawable(R.drawable.ic_vault_modern)
                    tilAssetType.setStartIconTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#4CAF50")))
                }
            }
            
            tilGoldType.visibility = if (isGold) View.VISIBLE else View.GONE
            tilCashCurrency.visibility = if (isCash) View.VISIBLE else View.GONE
            tilQuantity.visibility = if (isCash) View.GONE else View.VISIBLE
            cbManualPrice.visibility = if (isCash) View.GONE else View.VISIBLE
            tvManualPriceInfo.visibility = if (isCash) View.GONE else View.VISIBLE
            dialogView.findViewById<View>(R.id.cv_live_price_container).visibility = if (isCash && menuCashCurrency.text.toString() == "TRY") View.GONE else View.VISIBLE

            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            if (isGold || isSilver || (isCash && menuCashCurrency.text.toString() != "TRY")) {
                val key = when {
                    isGold -> getGoldTypeCode(menuGoldType.text.toString())
                    isSilver -> "SILVER"
                    else -> menuCashCurrency.text.toString()
                }
                val liveRate = rates[key] ?: 0.0
                
                if (liveRate > 0) {
                    tvLivePrice.visibility = View.VISIBLE
                    
                    val ounceKey = if (isGold) "XAU" else if (isSilver) "XAG" else null
                    val usdRate = rates["USD"] ?: 0.0
                    val ounceUsd = if (ounceKey != null) rates[ounceKey] ?: 0.0 else 0.0
                    
                    val ounceTl = ounceUsd * usdRate
                    val ounceInfo = if (ounceUsd > 0 && isGold && menuGoldType.text.toString() == getString(R.string.gold_type_gram)) {
                        "Ons Fiyatı: ${formatNumber(ounceUsd)} $ (≈ ${formatPrice(ounceTl)})\n"
                    } else ""

                    val label = when {
                        isGold -> menuGoldType.text.toString()
                        isSilver -> "Gümüş"
                        else -> menuCashCurrency.text.toString()
                    }
                    
                    val amountInput = parseFormattedAmount(etAmount.text.toString())
                    val quantityInput = parseFormattedAmount(etQuantity.text.toString())
                    val currentQuantity = if (isCash) amountInput else quantityInput
                    val totalTl = currentQuantity * liveRate
                    val conversionText = if (totalTl > 0) "\nToplam TL Karşılığı: ${formatPrice(totalTl)}" else ""
                    
                    tvLivePrice.text = ounceInfo + "Güncel $label Fiyatı: ${formatPrice(liveRate)}" + conversionText
                } else {
                    tvLivePrice.visibility = View.VISIBLE
                    tvLivePrice.text = "Döviz/Varlık fiyat bilgisi şu an alınamıyor."
                }
            } else {
                tvLivePrice.visibility = View.GONE
            }

            if (isCash) {
                tilAmount.visibility = View.VISIBLE
                tilAssetPrice.visibility = View.GONE
                tilAmount.hint = if (menuCashCurrency.text.toString() == "TRY") "Toplam Tutar (TL)" else "Miktar"
            } else {
                tilAssetPrice.visibility = if (cbManualPrice.isChecked) View.VISIBLE else View.GONE
                tilAmount.visibility = View.GONE 
            }
        }

        menuType.setOnItemClickListener { _, _, _, _ -> updateVisibilities() }
        menuGoldType.setOnItemClickListener { _, _, _, _ -> updateVisibilities() }
        menuCashCurrency.setOnItemClickListener { _, _, _, _ -> updateVisibilities() }
        cbManualPrice.setOnCheckedChangeListener { _, _ -> updateVisibilities() }

        val prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val cbShared = dialogView.findViewById<MaterialCheckBox>(R.id.cb_share_with_family)
        val householdIdInPrefs = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        cbShared.visibility = if (!householdIdInPrefs.isNullOrEmpty()) View.VISIBLE else View.GONE

        if (itemToEdit != null) {
            cbShared.isChecked = !itemToEdit.householdId.isNullOrEmpty()
        } else {
            cbShared.isChecked = !householdIdInPrefs.isNullOrEmpty()
        }

        val textWatcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateVisibilities()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        }
        etQuantity.addTextChangedListener(textWatcher)
        etAmount.addTextChangedListener(textWatcher)
        etAssetPrice.addTextChangedListener(textWatcher)

        if (itemToEdit != null) {
            etName.setText(itemToEdit.name)
            
            val trSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
            val initFormat = DecimalFormat("0.##", trSymbols)
            
            etQuantity.setText(initFormat.format(Math.abs(itemToEdit.quantity)))
            val amountToDisplay = if (itemToEdit.type != "CASH" && itemToEdit.quantity != 0.0 && (itemToEdit.type == "USD" || itemToEdit.type == "EUR" || itemToEdit.type == "GBP")) {
                Math.abs(itemToEdit.quantity)
            } else {
                Math.abs(itemToEdit.amount)
            }
            etAmount.setText(initFormat.format(amountToDisplay))
            
            if (itemToEdit.amount < 0) {
                toggleTransactionType.check(R.id.btn_type_minus)
            } else {
                toggleTransactionType.check(R.id.btn_type_plus)
            }

            val typeText = when {
                itemToEdit.type.contains("GOLD") || itemToEdit.type.contains("ALTIN") -> getString(R.string.label_gold)
                itemToEdit.type == "SILVER" -> getString(R.string.label_silver)
                else -> getString(R.string.label_cash)
            }
            menuType.setText(typeText, false)

            if (typeText == getString(R.string.label_cash)) {
                menuCashCurrency.setText(itemToEdit.currencyCode, false)
            }

            if (typeText == getString(R.string.label_gold)) {
                val goldTypeText = when (itemToEdit.type) {
                    "CEYREK_ALTIN" -> getString(R.string.gold_type_ceyrek)
                    "YARIM_ALTIN" -> getString(R.string.gold_type_yarim)
                    "TAM_ALTIN" -> getString(R.string.gold_type_tam)
                    "CUMHURIYET_ALTIN" -> getString(R.string.gold_type_cumhuriyet)
                    else -> getString(R.string.gold_type_gram)
                }
                menuGoldType.setText(goldTypeText, false)
            }

            if (itemToEdit.isManualPrice) {
                cbManualPrice.isChecked = true
                etAssetPrice.setText(initFormat.format(itemToEdit.assetPrice))
            } else {
                cbManualPrice.isChecked = false
            }
        } else {
            menuType.setText(types[0], false)
            menuGoldType.setText(goldTypes[0], false)
        }
        updateVisibilities()

        val btnSave = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_dialog_save)
        val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_dialog_cancel)

        val dialog = androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnSave.setOnClickListener {
            val name = etName.text.toString()
            val typeStr = menuType.text.toString()
            val isCash = typeStr == getString(R.string.label_cash)
            val currencyCode = if (isCash) menuCashCurrency.text.toString() else "TRY"
            
            val type = when {
                typeStr == getString(R.string.label_gold) -> getGoldTypeCode(menuGoldType.text.toString())
                typeStr == getString(R.string.label_silver) -> "SILVER"
                isCash && currencyCode != "TRY" -> currencyCode
                else -> "CASH"
            }

            val amountInputStr = etAmount.text.toString()
            val quantityInputStr = etQuantity.text.toString()
            
            if (name.isEmpty()) {
                requireContext().showCustomToast("Lütfen bir açıklama girin")
                return@setOnClickListener
            }

            if (type == "CASH" && amountInputStr.isEmpty()) {
                requireContext().showCustomToast("Lütfen tutar girin")
                return@setOnClickListener
            }
            
            val isMinus = toggleTransactionType.checkedButtonId == R.id.btn_type_minus
            val multiplier = if (isMinus) -1.0 else 1.0
            val isForeignCashVal = isCash && currencyCode != "TRY"

            if (type != "CASH") {
                // Döviz nakit türleri için etAmount (amountInputStr) miktar olarak kullanılır
                val inputToCheck = if (isForeignCashVal) amountInputStr else quantityInputStr
                
                if (inputToCheck.isEmpty()) {
                    requireContext().showCustomToast("Lütfen miktar girin")
                    return@setOnClickListener
                }
                if (!isForeignCashVal && cbManualPrice.isChecked && etAssetPrice.text.isNullOrBlank()) {
                    requireContext().showCustomToast("Lütfen manuel fiyat girişi yapın")
                    return@setOnClickListener
                }
            }

            var quantity = (if (isForeignCashVal) parseFormattedAmount(amountInputStr) else parseFormattedAmount(quantityInputStr)) * multiplier
            val manualPriceInput = parseFormattedAmount(etAssetPrice.text.toString())
            
            var amount = parseFormattedAmount(amountInputStr) * multiplier
            var assetPrice = 0.0

            if (type != "CASH" && (type == "GOLD" || type == "SILVER" || type.contains("ALTIN"))) {
                val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
                val liveRate = rates[type] ?: 0.0
                
                if (cbManualPrice.isChecked) {
                    if (manualPriceInput > 0) {
                        assetPrice = manualPriceInput
                        amount = quantity * assetPrice
                    }
                } else if (liveRate > 0) {
                    assetPrice = liveRate
                    amount = quantity * assetPrice
                } else if (itemToEdit != null && itemToEdit.assetPrice > 0) {
                    assetPrice = itemToEdit.assetPrice
                    amount = quantity * assetPrice
                }
            } else if (isCash && currencyCode != "TRY") {
                // Döviz nakit kaydı
                val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
                val liveRate = rates[currencyCode] ?: 1.0
                assetPrice = liveRate
                
                // Kullanıcının girdiği döviz miktarı
                val foreignAmount = parseFormattedAmount(amountInputStr) * multiplier
                // amount olarak TL karşılığını kaydediyoruz
                amount = foreignAmount * liveRate
                // quantity alanına döviz miktarını kaydediyoruz (detayda göstermek için)
                quantity = foreignAmount
            }

            val isShared = cbShared.isChecked
            val userId = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid

            val item = (itemToEdit ?: VaultItem()).copy(
                name = name,
                amount = amount,
                quantity = if (isCash && currencyCode == "TRY") 0.0 else quantity,
                type = type,
                assetPrice = assetPrice,
                isManualPrice = (type != "CASH" && cbManualPrice.isChecked),
                currencyCode = currencyCode,
                createdBy = userId,
                isShared = isShared,
                updatedAt = System.currentTimeMillis()
            )
            
            if (itemToEdit == null) {
                viewModel.insert(item)
                requireContext().showCustomToast(getString(R.string.msg_vault_added))
            } else {
                viewModel.update(item)
                requireContext().showCustomToast(getString(R.string.msg_vault_updated))
            }
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun formatNumber(value: Double): String {
        val symbols = DecimalFormatSymbols(Locale("tr", "TR"))
        val df = DecimalFormat("#,##0.00", symbols)
        return df.format(value)
    }

    private fun formatPrice(price: Double): String {
        return "${formatNumber(price)} ₺"
    }

    private fun parseFormattedAmount(amountStr: String): Double {
        return try {
            val cleanString = amountStr.replace(".", "").replace(",", ".")
            cleanString.toDouble()
        } catch (e: Exception) {
            0.0
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        backPressedCallback.remove()
        _binding = null
    }
}
