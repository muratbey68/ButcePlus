package com.my.butceyonetimi

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import com.my.butceyonetimi.databinding.DialogAddVehicleServiceBinding
import com.my.butceyonetimi.databinding.FragmentVehicleServiceBinding
import android.widget.TextView
import android.widget.ImageView
import android.widget.ImageButton
import android.widget.ArrayAdapter
import androidx.core.graphics.toColorInt
import androidx.activity.OnBackPressedCallback
import com.google.android.material.card.MaterialCardView
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@AndroidEntryPoint
class VehicleServiceFragment : Fragment() {
    private var _binding: FragmentVehicleServiceBinding? = null
    private val binding get() = _binding!!
    private val viewModel: VehicleViewModel by activityViewModels()
    private lateinit var reminderAdapter: VehicleReminderAdapter
    private val expandedStates = mutableMapOf<Int, Boolean>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentVehicleServiceBinding.inflate(inflater, container, false)
        return binding.root
    }

    private fun setupSelectionHeader() {
        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_select_all).setOnClickListener {
            val visibleIds = currentReminders.filter { !it.isDeleted && expandedStates[it.vehicleId] == true }.map { it.id }
            val selectedItems = viewModel.selectedItems.value
            if (visibleIds.isNotEmpty() && visibleIds.all { selectedItems.contains(it) }) {
                viewModel.clearSelectedItems()
            } else {
                viewModel.selectAll(visibleIds)
            }
        }

        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_multi_mark_paid).setOnClickListener {
            val selectedIds = viewModel.selectedItems.value
            val remindersToProcess = currentReminders.filter { selectedIds.contains(it.id) }
            if (remindersToProcess.isNotEmpty()) {
                val allCompleted = remindersToProcess.all { it.isCompleted }
                val allUncompleted = remindersToProcess.all { !it.isCompleted }

                if (allCompleted) {
                    showModernConfirmationDialog(
                        title = "Seçilenleri Aktif Et",
                        message = "${remindersToProcess.size} hatırlatıcının tekrar aktif edilmesini onaylıyor musunuz?\n\nBu işlem sonucunda oluşturulan sonraki periyot hatırlatıcıları silinecektir.",
                        iconResId = R.drawable.ic_upcoming,
                        iconColor = "#FF9800",
                        iconBgColor = "#FFF3E0",
                        onConfirm = {
                            viewModel.markRemindersAsUncompleted(remindersToProcess)
                            viewModel.clearSelection()
                            context?.showCustomToast("Seçilen hatırlatıcılar tekrar aktif edildi.", R.drawable.uygulama_logosu)
                        }
                    )
                } else if (allUncompleted) {
                    showModernConfirmationDialog(
                        title = "Seçilenleri Tamamla",
                        message = "${remindersToProcess.size} hatırlatıcının tamamlandığını onaylıyor musunuz?\n\nBu işlem sonucunda ilgili araç bilgileri güncellenecek ve sonraki periyot hatırlatıcıları otomatik olarak kurulacaktır.",
                        iconResId = R.drawable.ic_check_all_modern,
                        iconColor = "#4CAF50",
                        iconBgColor = "#E8F5E9",
                        onConfirm = {
                            viewModel.markRemindersAsCompleted(remindersToProcess)
                            viewModel.clearSelection()
                            context?.showCustomToast("Seçilen hatırlatıcılar tamamlandı ve yeni periyotları oluşturuldu.", R.drawable.uygulama_logosu)
                        }
                    )
                }
            }
        }

        binding.layoutSelectionHeader.findViewById<View>(R.id.btn_multi_delete).setOnClickListener {
            val remindersToDelete = currentReminders.filter { viewModel.selectedItems.value.contains(it.id) }
            if (remindersToDelete.isNotEmpty()) {
                showModernConfirmationDialog(
                    title = "Seçilenleri Sil",
                    message = "${remindersToDelete.size} adet hatırlatıcıyı silmek istediğinizden emin misiniz?\n\nBu işlem geri alınamaz.",
                    iconResId = R.drawable.ic_delete,
                    iconColor = "#F44336",
                    iconBgColor = "#FFEBEE",
                    onConfirm = {
                        viewModel.deleteReminders(remindersToDelete)
                        viewModel.clearSelection()
                        context?.showCustomToast("Seçilen hatırlatıcılar silindi", R.drawable.uygulama_logosu)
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

        binding.fabAddServiceReminder.setOnClickListener {
            showAddServiceReminderDialog()
        }

        // Deep link handling from notification
        arguments?.let { bundle ->
            val reminderId = bundle.getInt("reminder_id", 0)
            val isLeadTime = bundle.getBoolean("is_lead_time", false)
            if (reminderId != 0) {
                viewModel.getReminderById(reminderId) { reminder ->
                    if (reminder != null) {
                        showReminderDetailDialog(reminder, isFromNotification = true, isLeadTime = isLeadTime)
                    }
                }
            }
        }
    }

    private fun setupRecyclerView() {
        reminderAdapter = VehicleReminderAdapter(
            onItemClick = { reminder ->
                showReminderDetailDialog(reminder)
            },
            onHeaderClick = { vehicleId ->
                val currentState = expandedStates[vehicleId] ?: false
                expandedStates[vehicleId] = !currentState
                updateList()
            },
            onItemLongClick = { reminder ->
                viewModel.setSelectionMode(true)
                viewModel.toggleSelection(reminder.id)
            },
            onSelectionToggle = { reminder ->
                viewModel.toggleSelection(reminder.id)
            }
        )
        binding.rvVehicleServices.apply {
            layoutManager = LinearLayoutManager(context)
            adapter = reminderAdapter
        }
    }

    private var currentVehicles: List<Vehicle> = emptyList()
    private var currentReminders: List<VehicleServiceReminder> = emptyList()

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.vehicles.collectLatest { vehicles ->
                currentVehicles = vehicles
                updateList()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.getAllReminders().collectLatest { reminders ->
                currentReminders = reminders
                updateList()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isSelectionMode.collectLatest { isSelectionMode ->
                binding.layoutSelectionHeader.visibility = if (isSelectionMode) View.VISIBLE else View.GONE
                reminderAdapter.setSelectionState(isSelectionMode, viewModel.selectedItems.value)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.selectedItems.collectLatest { selectedItems ->
                binding.layoutSelectionHeader.findViewById<TextView>(R.id.tv_selection_count)?.text = "${selectedItems.size} kayıt seçildi"
                
                val btnMark = binding.layoutSelectionHeader.findViewById<ImageButton>(R.id.btn_multi_mark_paid)
                if (selectedItems.isNotEmpty()) {
                    val selectedReminders = currentReminders.filter { selectedItems.contains(it.id) }
                    val allCompleted = selectedReminders.isNotEmpty() && selectedReminders.all { it.isCompleted }
                    val allUncompleted = selectedReminders.isNotEmpty() && selectedReminders.all { !it.isCompleted }

                    when {
                        allCompleted -> {
                            btnMark?.visibility = View.VISIBLE
                            btnMark?.setImageResource(R.drawable.ic_upcoming)
                            btnMark?.setColorFilter("#FF9800".toColorInt())
                            btnMark?.contentDescription = "Aktif Et"
                        }
                        allUncompleted -> {
                            btnMark?.visibility = View.VISIBLE
                            btnMark?.setImageResource(R.drawable.ic_check_all_modern)
                            btnMark?.setColorFilter("#4CAF50".toColorInt())
                            btnMark?.contentDescription = "Tamamla"
                        }
                        else -> {
                            btnMark?.visibility = View.GONE
                        }
                    }
                } else {
                    btnMark?.visibility = View.GONE
                }

                reminderAdapter.setSelectionState(viewModel.isSelectionMode.value, selectedItems)
            }
        }
    }

    private fun updateList() {
        val newList = mutableListOf<ReminderListItem>()
        
        // Initial state: Keep headers collapsed by default as requested by the user
        if (expandedStates.isEmpty() && currentVehicles.isNotEmpty()) {
            currentVehicles.forEach { vehicle ->
                expandedStates[vehicle.id] = false
            }
        }

        currentVehicles.forEach { vehicle ->
            val vehicleReminders = currentReminders.filter { it.vehicleId == vehicle.id && !it.isDeleted }
            if (vehicleReminders.isNotEmpty()) {
                val isExpanded = expandedStates[vehicle.id] ?: false
                newList.add(ReminderListItem.Header(vehicle, vehicleReminders.size, isExpanded))
                if (isExpanded) {
                    vehicleReminders.forEach { newList.add(ReminderListItem.Reminder(it)) }
                }
            }
        }
        reminderAdapter.submitList(newList)
    }


    private fun showReminderDetailDialog(reminder: VehicleServiceReminder, isFromNotification: Boolean = false, isLeadTime: Boolean = false) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val binding = com.my.butceyonetimi.databinding.DialogPaymentDetailViewBinding.bind(dialogView)
        val sdfDate = SimpleDateFormat("dd MMMM yyyy", Locale("tr", "TR"))
        val sdfFull = SimpleDateFormat("dd MMMM yyyy, HH:mm", Locale("tr", "TR"))

        val reminderCal = Calendar.getInstance().apply {
            timeInMillis = reminder.expiryDate
            add(Calendar.DAY_OF_YEAR, -reminder.reminderDays)
        }

        binding.tvDetailName.text = reminder.serviceName
        binding.tvDetailCategory.text = "Araç Hatırlatıcısı"
        binding.tvDetailCategoryIcon.text = "🔔"
        
        // Ödeme ile ilgili gereksiz alanları gizle
        binding.tvDetailAmount.visibility = View.GONE
        binding.tvDetailAmountPrefix.visibility = View.GONE
        binding.ivDetailAmountIcon.visibility = View.GONE
        binding.dividerAmount.visibility = View.GONE
        binding.tvDetailAmountTry.visibility = View.GONE

        // 1. Satır: Bitiş Tarihi
        binding.tvDetailDate.text = "${reminder.serviceName} Bitiş Tarihi: ${sdfDate.format(Date(reminder.expiryDate))}"
        binding.ivDetailDateIcon.setImageResource(R.drawable.ic_upcoming)
        binding.ivDetailDateIcon.setColorFilter("#4CAF50".toColorInt()) // Yeşil renk
        binding.tvDetailReminder.visibility = View.GONE

        // 2. Satır: Hatırlatma Tarihi
        binding.layoutDetailTransactionDate.visibility = View.VISIBLE
        binding.ivDetailTransactionDateIcon.setImageResource(R.drawable.ic_snooze_modern)
        binding.ivDetailTransactionDateIcon.setColorFilter("#4CAF50".toColorInt()) // Yeşil renk

        val reminderTitle = "Hatırlatma Tarihi: ${sdfFull.format(reminderCal.time)}"
        
        val typedValue = android.util.TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, typedValue, true)
        val plateColor = typedValue.data

        val spannable = android.text.SpannableStringBuilder().apply {
            append(reminderTitle)
            if (reminder.reminderDays > 0) {
                append("\n")
                val start = length
                append("(${reminder.reminderDays} gün önce hatırlatılacak)")
                // Sadece alt bilgi (x gün önce) kısmına stil uygula
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), start, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.RelativeSizeSpan(0.85f), start, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                // Plaka rengi (Primary) ile aynı yap
                setSpan(android.text.style.ForegroundColorSpan(plateColor), start, length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        
        binding.tvDetailTransactionDate.text = spannable
        binding.tvDetailTransactionDate.setLineSpacing(6f, 1f)

        // Divider yönetimi: Sadece satırlar arasında divider göster
        binding.dividerDate.visibility = View.VISIBLE // Bitiş tarihi ile Hatırlatma tarihi arasında

        // Açıklama / Not alanını göster
        if (!reminder.note.isNullOrBlank()) {
            binding.layoutDetailNotes.visibility = View.VISIBLE
            binding.tvDetailNotes.text = "Açıklama: ${reminder.note}"
            binding.ivDetailNotesIcon.setImageResource(R.drawable.ic_edit)
            binding.dividerTransactionDate.visibility = View.VISIBLE
            binding.dividerNotes.visibility = View.GONE
        } else {
            binding.layoutDetailNotes.visibility = View.GONE
            binding.dividerTransactionDate.visibility = View.GONE
        }

        // Diğer gereksiz alanları gizle
        binding.layoutDetailCreator.visibility = View.GONE
        binding.layoutDetailCreatedAt.visibility = View.GONE
        binding.dividerCreator.visibility = View.GONE
        binding.dividerCreatedAt.visibility = View.GONE
        binding.layoutDetailPayer.visibility = View.GONE

        // Text Styling & Spacing
        val defaultColor = binding.tvDetailName.currentTextColor
        val textViews = listOf(
            binding.tvDetailAmount, binding.tvDetailDate, binding.tvDetailReminder, binding.tvDetailTransactionDate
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

        binding.layoutAdminActions.visibility = View.VISIBLE

        if (isFromNotification) {
            binding.btnDetailDelete.text = "Tamam"
            binding.btnDetailDelete.setIconResource(R.drawable.ic_check_all_modern)
            binding.btnDetailDelete.setBackgroundColor("#4CAF50".toColorInt())
            binding.btnDetailDelete.setOnClickListener {
                val intent = Intent(requireContext(), VehicleNotificationActionReceiver::class.java).apply {
                    action = VehicleNotificationActionReceiver.ACTION_DONE
                    putExtra(VehicleNotificationActionReceiver.EXTRA_REMINDER_ID, reminder.id)
                    putExtra("is_lead_time", arguments?.getBoolean("is_lead_time", false) ?: false)
                }
                requireContext().sendBroadcast(intent)
                dialog.dismiss()
            }

            binding.btnDetailEdit.text = "30dk Ertele"
            binding.btnDetailEdit.setIconResource(R.drawable.ic_snooze_modern)
            binding.btnDetailEdit.setOnClickListener {
                viewModel.snoozeReminder(reminder, isLeadTime)
                dialog.dismiss()
                if (isFromNotification) {
                    requireActivity().finish()
                }
            }
        } else {
            // Normal liste tıklaması: Tamamlandı/Aktif Et, Düzenle ve Sil seçenekleri
            binding.btnDetailEdit.setOnClickListener {
                showAddServiceReminderDialog(reminder)
                dialog.dismiss()
            }

            binding.btnDetailDelete.setOnClickListener {
                dialog.dismiss()
                showDeleteReminderConfirmation(reminder)
            }

            // Aksiyon Konteynırı (Tamamlandı veya Aktif Et)
            binding.layoutActionContainer.visibility = View.VISIBLE
            binding.btnDetailMarkPaid.visibility = View.VISIBLE
            
            if (reminder.isCompleted) {
                binding.btnDetailMarkPaid.text = "Aktif Et"
                binding.btnDetailMarkPaid.setIconResource(R.drawable.ic_upcoming) // Aktif etme ikonu
                binding.btnDetailMarkPaid.setBackgroundColor("#FF9800".toColorInt()) // Turuncu renk
                binding.btnDetailMarkPaid.setOnClickListener {
                    dialog.dismiss()
                    showUncompleteReminderConfirmation(reminder)
                }
            } else {
                binding.btnDetailMarkPaid.text = "Tamamlandı"
                binding.btnDetailMarkPaid.setIconResource(R.drawable.ic_check_all_modern)
                binding.btnDetailMarkPaid.setBackgroundColor("#4CAF50".toColorInt())
                binding.btnDetailMarkPaid.setOnClickListener {
                    dialog.dismiss()
                    showCompleteReminderConfirmation(reminder)
                }
            }
            binding.viewActivateCloseDivider.visibility = View.VISIBLE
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

    private fun showDeleteReminderConfirmation(reminder: VehicleServiceReminder) {
        showModernConfirmationDialog(
            title = "Hatırlatıcıyı Sil",
            message = "${reminder.serviceName} hatırlatıcısını silmek istediğinizden emin misiniz?",
            iconResId = R.drawable.ic_delete,
            iconColor = "#F44336",
            iconBgColor = "#FFEBEE",
            onConfirm = {
                viewModel.deleteReminder(reminder)
                context?.showCustomToast("Hatırlatıcı silindi")
            }
        )
    }

    private fun showCompleteReminderConfirmation(reminder: VehicleServiceReminder) {
        showModernConfirmationDialog(
            title = "Tamamlandı Olarak İşaretle",
            message = "${reminder.serviceName} işleminin tamamlandığını onaylıyor musunuz?\n\nBu işlem sonucunda araç bilgileri güncellenecek ve bir sonraki periyot için yeni bir hatırlatıcı otomatik olarak oluşturulacaktır.",
            iconResId = R.drawable.ic_check_all_modern,
            iconColor = "#4CAF50",
            iconBgColor = "#E8F5E9",
            onConfirm = {
                viewModel.completeVehicleReminder(reminder.id)
                context?.showCustomToast("${reminder.serviceName} tamamlandı ve yeni periyot oluşturuldu.", R.drawable.uygulama_logosu)
            }
        )
    }

    private fun showUncompleteReminderConfirmation(reminder: VehicleServiceReminder) {
        showModernConfirmationDialog(
            title = "Hatırlatıcıyı Aktif Et",
            message = "${reminder.serviceName} hatırlatıcısını tekrar aktif etmek istediğinizden emin misiniz?\n\nBu işlem sonucunda bu hatırlatıcı için otomatik oluşturulan bir sonraki periyot hatırlatıcısı silinecektir.",
            iconResId = R.drawable.ic_info_modern,
            iconColor = "#FF9800",
            iconBgColor = "#FFF3E0",
            onConfirm = {
                viewModel.uncompleteVehicleReminder(reminder.id)
                context?.showCustomToast("${reminder.serviceName} tekrar aktif edildi.", R.drawable.uygulama_logosu)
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
            setOnClickListener { onConfirm(); dialog.dismiss() }
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()

        dialog.window?.let { window ->
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(android.view.Gravity.CENTER)
        }
    }

    private fun showAddServiceReminderDialog(reminderToEdit: VehicleServiceReminder? = null) {
        val dialogBinding = DialogAddVehicleServiceBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val vehicles = viewModel.vehicles.value
        val vehicleNames = vehicles.map { "${it.brand ?: ""} ${it.model ?: ""} (${it.plate})".trim() }
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, vehicleNames)
        dialogBinding.actVehicleSelection.setAdapter(adapter)

        var selectedVehicleId = reminderToEdit?.vehicleId ?: viewModel.selectedVehicle.value?.id

        if (selectedVehicleId != null) {
            val currentVehicle = vehicles.find { it.id == selectedVehicleId }
            currentVehicle?.let {
                val name = "${it.brand ?: ""} ${it.model ?: ""} (${it.plate})".trim()
                dialogBinding.actVehicleSelection.setText(name, false)
            }
        }

        dialogBinding.actVehicleSelection.setOnItemClickListener { _, _, position, _ ->
            selectedVehicleId = vehicles[position].id
        }

        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("tr", "TR"))
        val calendar = Calendar.getInstance()
        
        if (reminderToEdit != null) {
            calendar.timeInMillis = reminderToEdit.expiryDate
        } else {
            // Default to today at 10:00
            calendar.set(Calendar.HOUR_OF_DAY, 10)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
        }
        
        var currentSelection = calendar.timeInMillis
        dialogBinding.tvSelectedDateTime.text = sdf.format(Date(currentSelection))

        if (reminderToEdit != null) {
            dialogBinding.tvDialogTitle.text = "Hatırlatıcıyı Düzenle"
            dialogBinding.tilServiceName.editText?.setText(reminderToEdit.serviceName)
            dialogBinding.tilReminderDays.editText?.setText(reminderToEdit.reminderDays.toString())
            dialogBinding.etServiceNote.setText(reminderToEdit.note)
            dialogBinding.btnSaveService.text = "Güncelle"
            
            if (reminderToEdit.reminderDays > 0) {
                dialogBinding.cbPreReminder.isChecked = true
                dialogBinding.tilReminderDays.visibility = View.VISIBLE
            }
        }

        dialogBinding.cbPreReminder.setOnCheckedChangeListener { _, isChecked ->
            dialogBinding.tilReminderDays.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        // Add end icon visibility / TextWatcher logic for til_service_name and til_reminder_days
        fun setupClearIcon(til: com.google.android.material.textfield.TextInputLayout) {
            val editText = til.editText ?: return
            til.endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_CLEAR_TEXT
            
            editText.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    til.isEndIconVisible = !s.isNullOrEmpty()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
            til.isEndIconVisible = !editText.text.isNullOrEmpty()
        }

        setupClearIcon(dialogBinding.tilServiceName)
        setupClearIcon(dialogBinding.tilReminderDays)

        dialogBinding.btnSelectDate.setOnClickListener {
            showWheelDatePickerDialog(calendar) { isCleared ->
                if (isCleared) {
                    // Servis hatırlatıcı için tarih önemli, ama temizleme opsiyonu ekliyoruz
                    dialogBinding.tvSelectedDateTime.text = "Tarih/Saat Seçilmedi"
                } else {
                    currentSelection = calendar.timeInMillis
                    dialogBinding.tvSelectedDateTime.text = sdf.format(Date(currentSelection))
                }
            }
        }

        dialogBinding.btnSelectTime.setOnClickListener {
            showWheelTimePickerDialog(calendar) {
                currentSelection = calendar.timeInMillis
                dialogBinding.tvSelectedDateTime.text = sdf.format(Date(currentSelection))
            }
        }

        dialogBinding.btnSaveService.setOnClickListener {
            val name = dialogBinding.tilServiceName.editText?.text.toString()
            val isPreReminder = dialogBinding.cbPreReminder.isChecked
            val daysStr = dialogBinding.tilReminderDays.editText?.text.toString()

            if (name.isBlank() || selectedVehicleId == null) {
                val errorMsg = if (selectedVehicleId == null) "Lütfen bir araç seçin" else "Lütfen tüm alanları doldurun"
                context?.showCustomToast(errorMsg)
                return@setOnClickListener
            }

            val days = if (isPreReminder) (daysStr.toIntOrNull() ?: 15) else 0
            val note = dialogBinding.etServiceNote.text?.toString()?.takeIf { it.isNotBlank() }

            fun performSave() {
                if (reminderToEdit != null) {
                    val updated = reminderToEdit.copy(
                        vehicleId = selectedVehicleId ?: 0,
                        serviceName = name,
                        expiryDate = currentSelection,
                        reminderDays = days,
                        note = note
                    )
                    viewModel.updateReminder(updated)
                    context?.showCustomToast("Hatırlatıcı güncellendi")
                } else {
                    viewModel.addReminder(name, currentSelection, days, selectedVehicleId, note)
                    context?.showCustomToast("Hatırlatıcı eklendi")
                }
                dialog.dismiss()
            }

            // Bugünün başlangıcını al (00:00:00)
            val now = System.currentTimeMillis()

            if (currentSelection < now) {
                showPastDateConfirmationDialog {
                    performSave()
                }
            } else {
                performSave()
            }
        }

        dialogBinding.btnCancelService.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showWheelDatePickerDialog(calendar: Calendar, onDateSelected: (Boolean) -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<android.widget.TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)
        val btnClear = dialogView.findViewById<View>(R.id.btn_clear)

        npDay.visibility = View.VISIBLE
        tvDayName.visibility = View.VISIBLE
        btnClear.visibility = View.VISIBLE

        val months = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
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

    private fun showWheelTimePickerDialog(calendar: Calendar, onTimeSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_time_picker, null)
        val npHour = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_hour)
        val npMinute = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_minute)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)
        
        npHour.minValue = 0; npHour.maxValue = 23; npHour.value = calendar.get(Calendar.HOUR_OF_DAY)
        npMinute.minValue = 0; npMinute.maxValue = 59; npMinute.value = calendar.get(Calendar.MINUTE)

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

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Geçmiş Tarihli Hatırlatıcı"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Kurmak istediğiniz hatırlatıcı geçmiş bir tarihe aittir veya hatırlatma zamanı geçmişte kalıyor. Yine de devam etmek istiyor musunuz?"
        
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

    override fun onDestroyView() {
        super.onDestroyView()
        viewModel.clearSelection()
        _binding = null
    }
}
