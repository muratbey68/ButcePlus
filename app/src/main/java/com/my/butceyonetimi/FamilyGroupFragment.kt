package com.my.butceyonetimi

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.toColorInt
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.CircleCropTransformation
import com.my.butceyonetimi.databinding.FragmentFamilyGroupBinding
import com.my.butceyonetimi.databinding.ItemHouseholdMemberBinding
import com.my.butceyonetimi.databinding.DialogEditMemberBinding
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject

@AndroidEntryPoint
class FamilyGroupFragment : Fragment() {

    private var _binding: FragmentFamilyGroupBinding? = null
    private val binding get() = _binding!!

    @Inject
    lateinit var syncManager: SyncManager

    private val sharedViewModel: SharedViewModel by activityViewModels()

    private lateinit var prefs: SharedPreferences
    private lateinit var memberAdapter: MemberAdapter
    private lateinit var inviteAdapter: PendingInviteAdapter

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && key.startsWith("notif_")) {
            val hId = sharedViewModel.householdId.value ?: prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            setupNotificationSwitches(hId)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFamilyGroupBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

        setupRecyclerView()
        setupHouseholdManagement()
        setupObservers()
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
    }

    private fun setupNotificationSwitches(hId: String?) {
        val prefix = "notif_${hId ?: "default"}_"
        
        // Listener'ları geçici olarak temizle (setChecked tetiklenmesin diye)
        binding.switchNotifyExpense.setOnCheckedChangeListener(null)
        binding.switchNotifyIncome.setOnCheckedChangeListener(null)
        binding.switchNotifyPaid.setOnCheckedChangeListener(null)
        binding.switchNotifyDeleted.setOnCheckedChangeListener(null)
        binding.switchNotifyUpdated.setOnCheckedChangeListener(null)

        binding.switchNotifyExpense.isChecked = prefs.getBoolean(prefix + Constants.KEY_NOTIFY_NEW_EXPENSE, false)
        binding.switchNotifyIncome.isChecked = prefs.getBoolean(prefix + Constants.KEY_NOTIFY_NEW_INCOME, false)
        binding.switchNotifyPaid.isChecked = prefs.getBoolean(prefix + Constants.KEY_NOTIFY_PAYMENT_PAID, true)
        binding.switchNotifyDeleted.isChecked = prefs.getBoolean(prefix + Constants.KEY_NOTIFY_RECORD_DELETED, false)
        binding.switchNotifyUpdated.isChecked = prefs.getBoolean(prefix + Constants.KEY_NOTIFY_RECORD_UPDATED, false)
        
        binding.switchNotifyExpense.setOnCheckedChangeListener { _, isChecked -> 
            prefs.edit().putBoolean(prefix + Constants.KEY_NOTIFY_NEW_EXPENSE, isChecked).apply()
            lifecycleScope.launch { syncManager.updateCurrentUserProfile(force = true) }
        }
        binding.switchNotifyIncome.setOnCheckedChangeListener { _, isChecked -> 
            prefs.edit().putBoolean(prefix + Constants.KEY_NOTIFY_NEW_INCOME, isChecked).apply()
            lifecycleScope.launch { syncManager.updateCurrentUserProfile(force = true) }
        }
        binding.switchNotifyPaid.setOnCheckedChangeListener { _, isChecked -> 
            prefs.edit().putBoolean(prefix + Constants.KEY_NOTIFY_PAYMENT_PAID, isChecked).apply()
            lifecycleScope.launch { syncManager.updateCurrentUserProfile(force = true) }
        }
        binding.switchNotifyDeleted.setOnCheckedChangeListener { _, isChecked -> 
            prefs.edit().putBoolean(prefix + Constants.KEY_NOTIFY_RECORD_DELETED, isChecked).apply()
            lifecycleScope.launch { syncManager.updateCurrentUserProfile(force = true) }
        }
        binding.switchNotifyUpdated.setOnCheckedChangeListener { _, isChecked -> 
            prefs.edit().putBoolean(prefix + Constants.KEY_NOTIFY_RECORD_UPDATED, isChecked).apply()
            lifecycleScope.launch { syncManager.updateCurrentUserProfile(force = true) }
        }
    }

    private fun setupRecyclerView() {
        memberAdapter = MemberAdapter(
            onEditClick = { member -> showEditMemberDialog(member) },
            onRemoveClick = { member -> showRemoveMemberConfirmation(member) }
        )
        binding.rvMembers.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = memberAdapter
        }

        inviteAdapter = PendingInviteAdapter { invitation ->
            showCancelInviteConfirmation(invitation)
        }
        binding.rvPendingInvites.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = inviteAdapter
        }
    }

    private fun setupObservers() {
        sharedViewModel.householdId.observe(viewLifecycleOwner) { hId ->
            setupNotificationSwitches(hId)
            refreshUI()
        }

        sharedViewModel.householdMembers.observe(viewLifecycleOwner) { members ->
            if (members != null) {
                lifecycleScope.launch {
                    val isAdmin = syncManager.isAdmin()
                    memberAdapter.updateData(members, isAdmin)
                }
            }
        }
    }

    private fun setupHouseholdManagement() {
        refreshUI()

        binding.btnCreateHousehold.setOnClickListener {
            val name = binding.etHouseholdName.text.toString().trim()
            if (name.isEmpty()) {
                binding.etHouseholdName.error = "L\u00fctfen bir grup ad\u0131 girin"
                binding.etHouseholdName.requestFocus()
                return@setOnClickListener
            }

            // Firebase oturum kontrolü
            val currentUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            if (currentUser == null) {
                showErrorDialog("Grup Olu\u015fturulamad\u0131", "Grup olu\u015fturulamad\u0131")
                return@setOnClickListener
            }

            binding.btnCreateHousehold.isEnabled = false
            binding.btnCreateHousehold.text = "Olu\u015fturuluyor..."

            lifecycleScope.launch {
                val (newId, _) = syncManager.createHousehold(name)

                // Fragment hala aktif mi? (güvenli kontrol)
                if (_binding == null) return@launch

                binding.btnCreateHousehold.isEnabled = true
                binding.btnCreateHousehold.text = "Aile Grubu Olu\u015ftur"

                if (newId != null) {
                    prefs.edit().putString(Constants.KEY_HOUSEHOLD_ID, newId).apply()
                    sharedViewModel.setHouseholdId(newId)
                    sharedViewModel.onHouseholdChanged()
                    if (isAdded) {
                        requireContext().showCustomToast("Aile grubunuz ba\u015far\u0131yla kuruldu.")
                    }
                } else {
                    if (isAdded) showErrorDialog("Grup Olu\u015fturulamad\u0131", "Grup olu\u015fturulamad\u0131")
                }
            }
        }

        binding.btnLeaveHousehold.setOnClickListener {
            showLeaveSelectionDialog()
        }

        binding.btnEditHouseholdName.setOnClickListener {
            showEditHouseholdNameDialog()
        }
        
        binding.btnSendInvite.setOnClickListener {
            val email = binding.etInviteEmail.text.toString().lowercase().trim()
            if (email.isEmpty()) {
                binding.etInviteEmail.error = "L\u00fctfen bir e-posta adresi girin"
                binding.etInviteEmail.requestFocus()
                return@setOnClickListener
            }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                binding.etInviteEmail.error = "Ge\u00e7erli bir e-posta adresi girin"
                binding.etInviteEmail.requestFocus()
                return@setOnClickListener
            }
            binding.btnSendInvite.isEnabled = false
            binding.btnSendInvite.text = "G\u00f6nderiliyor..."
            lifecycleScope.launch {
                val result = syncManager.sendInvitation(email)
                if (_binding == null) return@launch
                binding.btnSendInvite.isEnabled = true
                binding.btnSendInvite.text = "G\u00f6nder"
                if (result.first) {
                    binding.etInviteEmail.text.clear()
                    requireContext().showCustomToast("Davet ba\u015far\u0131yla g\u00f6nderildi.")
                } else {
                    requireContext().showCustomToast(result.second)
                }
            }
        }
    }

    private fun showLeaveSelectionDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_confirm_title)
        val tvMessage = dialogView.findViewById<TextView>(R.id.tv_confirm_message)
        val btnKeep = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnDelete = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_neutral)
        val ivIcon = dialogView.findViewById<android.widget.ImageView>(R.id.iv_confirm_icon)

        ivIcon.setImageResource(R.drawable.ic_logout)
        ivIcon.imageTintList = ColorStateList.valueOf("#FF9800".toColorInt())

        tvTitle.text = "Gruptan Ayr\u0131l"
        tvMessage.text = "Gruptan ayr\u0131l\u0131rken bu gruba ekledi\u011finiz veriler (\u00f6demeler ve gelirler) ne yap\u0131ls\u0131n?"
        
        btnKeep.text = "Verilerimi Sakla (Bireysel Yap)"
        btnKeep.backgroundTintList = ColorStateList.valueOf("#4CAF50".toColorInt())
        
        btnDelete.text = "Verilerimi Tamamen Sil"
        btnDelete.visibility = View.VISIBLE
        btnDelete.backgroundTintList = ColorStateList.valueOf("#F44336".toColorInt())
        btnDelete.setTextColor(Color.WHITE)

        btnCancel.text = "Vazge\u00e7"
        btnCancel.visibility = View.VISIBLE

        btnKeep.setOnClickListener { performLeave(false, dialog) }
        btnDelete.setOnClickListener { performLeave(true, dialog) }
        btnCancel.setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.95).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun performLeave(deleteData: Boolean, selectionDialog: AlertDialog) {
        val currentContext = context ?: return

        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            try {
                selectionDialog.findViewById<MaterialButton>(R.id.btn_confirm_yes)?.isEnabled = false
                selectionDialog.findViewById<MaterialButton>(R.id.btn_confirm_no)?.isEnabled = false
                
                val currentHouseholdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                // Anında tepki ver (Optimistik UI)
                selectionDialog.dismiss()
                
                prefs.edit().remove(Constants.KEY_HOUSEHOLD_ID).apply()
                sharedViewModel.markVoluntaryLeave()
                sharedViewModel.setHouseholdId(null)
                sharedViewModel.onHouseholdChanged()
                
                sharedViewModel.triggerLeaveInfoDialog(
                    "Gruptan \u00c7\u0131kt\u0131n\u0131z",
                    if (deleteData) "Gruptan ba\u015far\u0131yla \u00e7\u0131kt\u0131n\u0131z ve gruba \u00f6zel verileriniz tamamen silindi." 
                    else "Gruptan ba\u015far\u0131yla \u00e7\u0131kt\u0131n\u0131z. Verileriniz korunarak bireysel hesab\u0131n\u0131za aktar\u0131ld\u0131."
                )

                navigateToIncomeAfterLeave()

                // Sunucu işlemlerini arka planda bloklamadan yap
                syncManager.launchNotice {
                    try {
                        val success = syncManager.leaveHousehold(deleteData, currentHouseholdId)
                        if (!success) {
                            AppLogger.e("FamilyGroupFragment", "Arka planda ayrılma işlemi başarısız oldu.")
                        }
                    } catch (e: Exception) {
                        AppLogger.e("FamilyGroupFragment", "Arka planda ayrılma işlemi sırasında hata: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                selectionDialog.dismiss()
                if (e !is kotlinx.coroutines.CancellationException) {
                    AppLogger.e("FamilyGroupFragment", "Error leaving household", e)
                    currentContext.showCustomToast("Bir hata olu\u015ftu: ${e.message}")
                }
            }
        }
    }

    private fun navigateToIncomeAfterLeave() {
        if (!isAdded) return
        val navController = try {
            findNavController()
        } catch (e: Exception) {
            AppLogger.w("FamilyGroupFragment", "Cannot find NavController", e)
            return
        }
        val options = androidx.navigation.navOptions {
            launchSingleTop = true
            popUpTo(R.id.familyGroupFragment) { inclusive = true }
        }

        try {
            navController.navigate(R.id.incomeFragment, null, options)
        } catch (e: Exception) {
            // Fallback: hedef zaten aktifse veya graph geçişinde yarış olursa sessizce yoksay.
            AppLogger.w("FamilyGroupFragment", "Income navigation fallback", e)
        }

        activity?.findViewById<BottomNavigationView>(R.id.bottom_nav_view)?.selectedItemId = R.id.incomeFragment
    }

    private fun showErrorDialog(title: String, message: String) {
        if (!isAdded || requireActivity().isFinishing) return
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = title
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message

        val ivIcon = dialogView.findViewById<android.widget.ImageView>(R.id.iv_confirm_icon)
        val cvIconContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)
        val btnOk = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)

        ivIcon.setImageResource(R.drawable.ic_info_modern)
        ivIcon.imageTintList = ColorStateList.valueOf("#F44336".toColorInt())
        cvIconContainer.setCardBackgroundColor(ColorStateList.valueOf("#FFEBEE".toColorInt()))

        btnOk.text = "Tamam"
        btnOk.backgroundTintList = ColorStateList.valueOf("#F44336".toColorInt())
        btnCancel.visibility = View.GONE

        btnOk.setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.92).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showInfoDialog(title: String, message: String, isSuccess: Boolean) {
        if (!isAdded || requireActivity().isFinishing) return
        
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).setCancelable(false).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = title
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = message
        
        val ivIcon = dialogView.findViewById<android.widget.ImageView>(R.id.iv_confirm_icon)
        val cvIconContainer = dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container)
        val btnOk = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        
        ivIcon.setImageResource(R.drawable.ic_info_modern)
        val accentColor = if (isSuccess) "#4CAF50" else "#1A73E8"
        ivIcon.imageTintList = ColorStateList.valueOf(accentColor.toColorInt())
        cvIconContainer.setCardBackgroundColor(ColorStateList.valueOf(if (isSuccess) "#E8F5E9".toColorInt() else "#E3F2FD".toColorInt()))
        
        btnOk.text = "Anlad\u0131m"
        btnOk.backgroundTintList = ColorStateList.valueOf(accentColor.toColorInt())
        btnCancel.visibility = View.GONE
        
        btnOk.setOnClickListener {
            dialog.dismiss()
            refreshUI()
        }
        
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showEditHouseholdNameDialog() {
        val dialogBinding = DialogEditMemberBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogBinding.root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogBinding.tvDialogTitle.text = "Grup Ad\u0131n\u0131 D\u00fczenle"
        
        lifecycleScope.launch {
            val currentName = syncManager.getHouseholdName() ?: ""
            dialogBinding.etMemberName.setText(currentName)
            dialogBinding.btnSave.setOnClickListener {
                val newName = dialogBinding.etMemberName.text.toString().trim()
                if (newName.isNotEmpty()) {
                    lifecycleScope.launch {
                        if (syncManager.updateHouseholdName(newName)) {
                            context.showCustomToast("Grup adı başarıyla güncellendi.")
                            refreshUI()
                            dialog.dismiss()
                        } else {
                            context.showCustomToast("Grup adı güncellenirken bir hata oluştu.")
                        }
                    }
                }
            }
            dialogBinding.btnCancel.setOnClickListener { dialog.dismiss() }
            dialog.show()
        }
    }

    private fun refreshUI() {
        if (!isAdded || _binding == null) return
        val householdId = sharedViewModel.householdId.value ?: prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        
        // Bildirim ayarlarını her zaman göster
        binding.cardNotificationSettings.visibility = if (householdId != null) View.VISIBLE else View.GONE
        
        lifecycleScope.launch {
            val isAdmin = syncManager.isAdmin()
            if (_binding == null) return@launch
            
            if (householdId != null) {
                val name = syncManager.getHouseholdName() ?: "Aile Grubu"
                if (_binding == null) return@launch
                
                binding.tvHouseholdStatus.text = "Ba\u011fl\u0131 Grup: $name"
                binding.layoutNoHousehold.visibility = View.GONE
                binding.layoutInHousehold.visibility = View.VISIBLE
                binding.cardMembers.visibility = View.VISIBLE
                binding.layoutInvitations.visibility = View.GONE
                
                val info = syncManager.getHouseholdFullInfo()
                if (_binding == null) return@launch
                
                if (info != null) {
                    val createdAt = info["createdAt"] as? Long ?: 0L
                    val adminEmail = info["adminEmail"] as? String ?: "Bilinmeyen"
                    val dateStr = if (createdAt > 0) SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(createdAt)) else "-"
                    binding.tvHouseholdInfo.visibility = View.VISIBLE
                    binding.tvHouseholdInfo.text = "Kurulu\u015f: $dateStr\nKurucu: $adminEmail"
                }

                binding.btnEditHouseholdName.visibility = if (isAdmin) View.VISIBLE else View.GONE
                binding.layoutAdminControls.visibility = if (isAdmin) View.VISIBLE else View.GONE
                
                val members = syncManager.getHouseholdMembers()
                if (_binding == null) return@launch
                
                memberAdapter.updateData(members, isAdmin)

                if (isAdmin) {
                    val invites = syncManager.getSentInvitations()
                    if (_binding == null) return@launch
                    if (invites.isNotEmpty()) {
                        binding.tvPendingInvitesTitle.visibility = View.VISIBLE
                        binding.rvPendingInvites.visibility = View.VISIBLE
                        inviteAdapter.updateData(invites)
                    } else {
                        binding.tvPendingInvitesTitle.visibility = View.GONE
                        binding.rvPendingInvites.visibility = View.GONE
                    }
                } else {
                    binding.tvPendingInvitesTitle.visibility = View.GONE
                    binding.rvPendingInvites.visibility = View.GONE
                }
            } else {
                binding.tvHouseholdStatus.text = "\u015eu an bireysel hesab\u0131 kullan\u0131yorsunuz."
                binding.tvHouseholdInfo.visibility = View.GONE
                binding.layoutNoHousehold.visibility = View.VISIBLE
                binding.layoutInHousehold.visibility = View.GONE
                binding.cardMembers.visibility = View.GONE
                
                val invitations = syncManager.getPendingInvitations()
                if (_binding == null) return@launch
                
                if (invitations.isNotEmpty()) {
                    val invite = invitations[0]
                    binding.layoutInvitations.visibility = View.VISIBLE
                    binding.tvInvitationInfo.text = "${invite["fromEmail"]} sizi '${invite["householdName"]}' grubuna davet etti."
                    binding.btnAcceptInvitation.setOnClickListener {
                        val hId = invite["householdId"] as? String
                        val invId = invite["id"] as? String ?: return@setOnClickListener

                        if (!hId.isNullOrBlank()) {
                            binding.layoutInvitations.visibility = View.GONE
                            prefs.edit().putString(Constants.KEY_HOUSEHOLD_ID, hId).apply()
                            sharedViewModel.setHouseholdId(hId)
                            sharedViewModel.onHouseholdChanged()
                            requireContext().showCustomToast("\ud83c\udf89 Gruba ba\u015far\u0131yla kat\u0131ld\u0131n\u0131z!")

                            syncManager.launchNotice {
                                try {
                                    syncManager.respondToInvitation(invId, true)
                                } catch (e: Exception) {
                                    AppLogger.e("FamilyGroupFragment", "Arka planda davet kabul hatası", e)
                                }
                            }
                        } else {
                            lifecycleScope.launch {
                                if (syncManager.respondToInvitation(invId, true)) {
                                    hId?.let { 
                                        prefs.edit().putString(Constants.KEY_HOUSEHOLD_ID, it).apply()
                                        sharedViewModel.setHouseholdId(it)
                                        sharedViewModel.onHouseholdChanged()
                                    }
                                }
                            }
                        }
                    }
                    binding.btnRejectInvitation.setOnClickListener {
                        val invId = invite["id"] as? String ?: return@setOnClickListener
                        binding.layoutInvitations.visibility = View.GONE
                        syncManager.launchNotice {
                            try {
                                syncManager.respondToInvitation(invId, false)
                            } catch (e: Exception) {
                                AppLogger.e("FamilyGroupFragment", "Arka planda davet ret hatası", e)
                            }
                        }
                    }
                } else {
                    binding.layoutInvitations.visibility = View.GONE
                }
            }
        }
    }

    private fun showEditMemberDialog(member: Map<String, Any>) {
        val uid = member["uid"] as String
        val currentName = member["name"] as String
        val isUserAdmin = member["isAdmin"] as Boolean
        
        val dialogBinding = DialogEditMemberBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogBinding.root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        lifecycleScope.launch {
            val iAmAdmin = syncManager.isAdmin()
            dialogBinding.etMemberName.setText(currentName)
            if (iAmAdmin) {
                dialogBinding.cbAdminPrivilege.visibility = View.VISIBLE
                dialogBinding.cbAdminPrivilege.isChecked = isUserAdmin
                
                // Adminler için global isim güncelleme seçeneğini göster
                dialogBinding.cbGlobalName.visibility = View.VISIBLE
                dialogBinding.tilMemberName.hint = "Üye İsmi"
            }
            
            dialogBinding.btnSave.setOnClickListener {
                val newName = dialogBinding.etMemberName.text.toString().trim()
                val makeAdmin = dialogBinding.cbAdminPrivilege.isChecked
                val updateGlobally = dialogBinding.cbGlobalName.isChecked

                // Çoklu tıklamayı engelle ve görsel geri bildirim ver
                dialogBinding.btnSave.isEnabled = false
                dialogBinding.btnSave.alpha = 0.5f

                lifecycleScope.launch {
                    try {
                        if (newName.isNotEmpty()) {
                            if (updateGlobally && iAmAdmin) {
                                AppLogger.i("FamilyGroupFragment", "Updating member global name: $uid")
                                val globalResult = syncManager.updateMemberGlobalName(uid, newName)
                                if (!globalResult) {
                                    requireContext().showCustomToast("Global isim güncellenemedi. Yetkiniz olmayabilir.")
                                    dialogBinding.btnSave.isEnabled = true
                                    dialogBinding.btnSave.alpha = 1.0f
                                    return@launch
                                }
                            } else {
                                val nameResult = syncManager.updateMemberNameLocally(uid, newName)
                                if (!nameResult) {
                                    requireContext().showCustomToast("İsim yerel olarak güncellenirken hata oluştu.")
                                }
                            }
                        }
                        
                        if (iAmAdmin) {
                            AppLogger.i("FamilyGroupFragment", "Setting member admin: $uid makeAdmin=$makeAdmin")
                            val result = syncManager.setMemberAdmin(uid, makeAdmin)
                            if (!result.first) {
                                requireContext().showCustomToast(result.second)
                                dialogBinding.btnSave.isEnabled = true
                                dialogBinding.btnSave.alpha = 1.0f
                                return@launch
                            }
                        }
                        
                        AppLogger.i("FamilyGroupFragment", "Member update successful for $uid")
                        requireContext().showCustomToast("Değişiklikler başarıyla kaydedildi.")
                        refreshUI()
                        dialog.dismiss()
                    } catch (e: Exception) {
                        AppLogger.e("FamilyGroupFragment", "Üye güncelleme hatası", e)
                        requireContext().showCustomToast("Bir hata oluştu: ${e.localizedMessage}")
                        dialogBinding.btnSave.isEnabled = true
                        dialogBinding.btnSave.alpha = 1.0f
                    }
                }
            }
            dialogBinding.btnCancel.setOnClickListener { dialog.dismiss() }
            dialog.show()
        }
    }

    private fun showRemoveMemberConfirmation(member: Map<String, Any>) {
        val uid = member["uid"] as String
        val name = member["name"] as String
        val email = member["email"] as String
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).create()
        dialog.setView(dialogView)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "\u00dcyeyi \u00c7\u0131kar?"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "$name grubunuzdan \u00e7\u0131kar\u0131lacakt\u0131r."
        
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, \u00c7\u0131kar"
        
        btnYes.setOnClickListener {
            lifecycleScope.launch {
                btnYes.isEnabled = false
                val result = syncManager.removeMemberFromHousehold(uid, email, true)
                if (result.first) {
                    refreshUI()
                    dialog.dismiss()
                    context.showCustomToast("\u00dcye gruptan \u00e7\u0131kar\u0131ld\u0131.")
                } else {
                    btnYes.isEnabled = true
                    context.showCustomToast(result.second)
                }
            }
        }
        
        val btnNo = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no)
        btnNo.setOnClickListener { dialog.dismiss() }
        
        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showCancelInviteConfirmation(invitation: Map<String, Any>) {
        val email = invitation["toEmail"] as? String ?: ""
        val invitationId = invitation["id"] as? String ?: return

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Daveti İptal Et?"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "$email adresine gönderilen davet iptal edilecektir."
        
        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, İptal Et"
        btnYes.setOnClickListener {
            lifecycleScope.launch {
                btnYes.isEnabled = false
                if (syncManager.cancelInvitation(invitationId)) {
                    refreshUI()
                    dialog.dismiss()
                    context.showCustomToast("Davet iptal edildi.")
                } else {
                    btnYes.isEnabled = true
                    context.showCustomToast("Davet iptal edilemedi.")
                }
            }
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        _binding = null
    }
}

class PendingInviteAdapter(
    private val onCancelClick: (Map<String, Any>) -> Unit
) : RecyclerView.Adapter<PendingInviteAdapter.InviteViewHolder>() {

    private var invites: List<Map<String, Any>> = emptyList()

    fun updateData(newInvites: List<Map<String, Any>>) {
        this.invites = newInvites
        notifyDataSetChanged()
    }

    class InviteViewHolder(val binding: com.my.butceyonetimi.databinding.ItemPendingInvitationBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): InviteViewHolder {
        val binding = com.my.butceyonetimi.databinding.ItemPendingInvitationBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return InviteViewHolder(binding)
    }

    override fun getItemCount() = invites.size

    override fun onBindViewHolder(holder: InviteViewHolder, position: Int) {
        val invite = invites[position]
        holder.binding.tvInviteEmail.text = invite["toEmail"] as? String ?: ""
        holder.binding.btnCancelInvite.setOnClickListener { onCancelClick(invite) }
    }
}

class MemberAdapter(
    private val onEditClick: (Map<String, Any>) -> Unit,
    private val onRemoveClick: (Map<String, Any>) -> Unit
) : RecyclerView.Adapter<MemberAdapter.MemberViewHolder>() {

    private var members: List<Map<String, Any>> = emptyList()
    private var iAmAdmin: Boolean = false

    fun updateData(newMembers: List<Map<String, Any>>, isAdmin: Boolean) {
        this.members = newMembers
        this.iAmAdmin = isAdmin
        notifyDataSetChanged()
    }

    class MemberViewHolder(val binding: com.my.butceyonetimi.databinding.ItemHouseholdMemberBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MemberViewHolder {
        val binding = com.my.butceyonetimi.databinding.ItemHouseholdMemberBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MemberViewHolder(binding)
    }

    override fun getItemCount() = members.size

    override fun onBindViewHolder(holder: MemberViewHolder, position: Int) {
        val member = members[position]
        val name = member["name"] as? String ?: "\u0130simsiz"
        val email = member["email"] as? String ?: ""
        val isAdmin = member["isAdmin"] as? Boolean ?: false
        val photoUrl = member["photoUrl"] as? String

        holder.binding.tvMemberName.text = name
        holder.binding.tvMemberEmail.text = email
        holder.binding.tvAdminLabel.visibility = if (isAdmin) View.VISIBLE else View.GONE
        holder.binding.ivAdminBadge.visibility = if (isAdmin) View.VISIBLE else View.GONE

        if (!photoUrl.isNullOrEmpty()) {
            holder.binding.ivMemberPhoto.load(photoUrl) {
                crossfade(true)
                transformations(coil.transform.CircleCropTransformation())
                error(R.drawable.ic_person)
                placeholder(R.drawable.ic_person)
            }
        } else {
            holder.binding.ivMemberPhoto.setImageResource(R.drawable.ic_person)
        }

        // Herkes kendi ekranında herhangi bir üyenin ismini düzenleyebilir
        holder.binding.btnEditMember.visibility = View.VISIBLE
        holder.binding.btnEditMember.setOnClickListener { onEditClick(member) }

        // Yalnızca adminler diğer (admin olmayan) üyeleri gruptan çıkarabilir
        if (iAmAdmin && !isAdmin) {
            holder.binding.btnRemoveMember.visibility = View.VISIBLE
            holder.binding.btnRemoveMember.setOnClickListener { onRemoveClick(member) }
        } else {
            holder.binding.btnRemoveMember.visibility = View.GONE
        }
    }
}


