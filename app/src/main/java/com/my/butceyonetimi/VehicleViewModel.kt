package com.my.butceyonetimi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import javax.inject.Inject

@HiltViewModel
class VehicleViewModel @Inject constructor(
    private val notificationHelper: NotificationHelper,
    private val repository: VehicleRepository
) : ViewModel() {

    private val _vehicles = MutableStateFlow<List<Vehicle>>(emptyList())
    val vehicles: StateFlow<List<Vehicle>> = _vehicles.asStateFlow()

    private val _selectedVehicle = MutableStateFlow<Vehicle?>(null)
    val selectedVehicle: StateFlow<Vehicle?> = _selectedVehicle.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    private val _selectedItems = MutableStateFlow<Set<Int>>(emptySet())
    val selectedItems: StateFlow<Set<Int>> = _selectedItems.asStateFlow()

    fun setSelectionMode(enabled: Boolean) {
        _isSelectionMode.value = enabled
        if (!enabled) {
            _selectedItems.value = emptySet()
        }
    }

    fun toggleSelection(id: Int) {
        val current = _selectedItems.value.toMutableSet()
        if (current.contains(id)) {
            current.remove(id)
        } else {
            current.add(id)
        }
        _selectedItems.value = current
    }

    fun selectAll(ids: List<Int>) {
        _selectedItems.value = ids.toSet()
        _isSelectionMode.value = true
    }

    fun clearSelectedItems() {
        _selectedItems.value = emptySet()
    }

    fun clearSelection() {
        _selectedItems.value = emptySet()
        _isSelectionMode.value = false
    }

    init {
        viewModelScope.launch {
            launch(Dispatchers.IO) {
                val prefs = repository.context.getSharedPreferences(Constants.PREFS_NAME, android.content.Context.MODE_PRIVATE)
                val currentHouseholdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                if (!currentHouseholdId.isNullOrEmpty()) {
                    val allLocal = repository.getAllVehiclesRawSync()
                    val unshared = allLocal.filter { !it.isDeleted && (!it.isShared || it.householdId != currentHouseholdId) }
                    if (unshared.isNotEmpty()) {
                        val updated = unshared.map { it.copy(isShared = true, householdId = currentHouseholdId, updatedAt = System.currentTimeMillis()) }
                        repository.updateAllVehicles(updated)
                    }

                    val allVehicles = repository.getAllVehiclesRawSync().filter { !it.isDeleted }
                    allVehicles.forEach { vehicle ->
                        if (vehicle.isShared && vehicle.householdId == currentHouseholdId) {
                            val maintenances = repository.getMaintenancesStatic(vehicle.id)
                            maintenances.filter { !it.isDeleted }.forEach { repository.syncManager.syncMaintenanceToCloud(it) }
                            val expenses = repository.getExpensesStatic(vehicle.id)
                            expenses.filter { !it.isDeleted }.forEach { repository.syncManager.syncVehicleExpenseToCloud(it) }
                            val reminders = repository.getRemindersStatic(vehicle.id)
                            reminders.filter { !it.isDeleted }.forEach { repository.syncManager.syncReminderToCloud(it) }
                        }
                    }
                }
            }

            repository.getAllVehicles().collect { list ->
                _vehicles.value = list.filter { !it.isDeleted }
                if (_selectedVehicle.value == null && list.isNotEmpty()) {
                    _selectedVehicle.value = list.filter { !it.isDeleted }.firstOrNull()
                }
            }
        }
    }

    fun setSelectedVehicle(vehicle: Vehicle) {
        _selectedVehicle.value = vehicle
    }

    fun selectNextVehicle() {
        val list = _vehicles.value
        val current = _selectedVehicle.value
        if (list.isNotEmpty() && current != null) {
            val currentIndex = list.indexOfFirst { it.id == current.id }
            val nextIndex = if (currentIndex >= list.size - 1) 0 else currentIndex + 1
            _selectedVehicle.value = list[nextIndex]
        }
    }

    fun selectPreviousVehicle() {
        val list = _vehicles.value
        val current = _selectedVehicle.value
        if (list.isNotEmpty() && current != null) {
            val currentIndex = list.indexOfFirst { it.id == current.id }
            val prevIndex = if (currentIndex <= 0) list.size - 1 else currentIndex - 1
            _selectedVehicle.value = list[prevIndex]
        }
    }

    fun addVehicle(
        name: String,
        plate: String,
        brand: String?,
        model: String?,
        year: Int?,
        fuelType: String?,
        vehicleType: String?,
        mileage: Int,
        chassisNumber: String? = null,
        engineNumber: String? = null,
        registrationDate: Long? = null,
        registrationSeriesNumber: String? = null,
        installmentType: String? = null,
        insuranceStartDate: Long? = null,
        cascoStartDate: Long? = null,
        inspectionDate: Long? = null,
        exhaustEmissionDate: Long? = null,
        purchasePrice: Double? = null,
        insuranceCompany: String? = null,
        insurancePolicyNo: String? = null,
        cascoCompany: String? = null,
        cascoPolicyNo: String? = null,
        isShared: Boolean = false
    ) {
        viewModelScope.launch {
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            val prefs = repository.context.getSharedPreferences(Constants.PREFS_NAME, android.content.Context.MODE_PRIVATE)
            val currentHouseholdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            val shouldShare = isShared || !currentHouseholdId.isNullOrEmpty()
            val householdId = if (shouldShare) currentHouseholdId else null
            val finalIsShared = shouldShare
            
            val vehicle = Vehicle(
                remoteId = java.util.UUID.randomUUID().toString(),
                name = name,
                plate = plate,
                brand = brand,
                model = model,
                year = year,
                fuelType = fuelType,
                vehicleType = vehicleType,
                currentMileage = mileage,
                createdBy = currentUserId,
                updatedBy = currentUserId,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
                isShared = finalIsShared,
                householdId = householdId,
                chassisNumber = chassisNumber,
                engineNumber = engineNumber,
                registrationDate = registrationDate?.let { 
                    Calendar.getInstance().apply { 
                        timeInMillis = it
                        set(Calendar.HOUR_OF_DAY, 10)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis 
                },
                registrationSeriesNumber = registrationSeriesNumber,
                installmentType = installmentType,
                insuranceStartDate = insuranceStartDate?.let { 
                    Calendar.getInstance().apply { 
                        timeInMillis = it
                        set(Calendar.HOUR_OF_DAY, 10)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis 
                },
                cascoStartDate = cascoStartDate?.let { 
                    Calendar.getInstance().apply { 
                        timeInMillis = it
                        set(Calendar.HOUR_OF_DAY, 10)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis 
                },
                inspectionDate = inspectionDate?.let { 
                    Calendar.getInstance().apply { 
                        timeInMillis = it
                        set(Calendar.HOUR_OF_DAY, 10)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis 
                },
                exhaustEmissionDate = exhaustEmissionDate?.let { 
                    Calendar.getInstance().apply { 
                        timeInMillis = it
                        set(Calendar.HOUR_OF_DAY, 10)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis 
                },
                purchasePrice = purchasePrice,
                insuranceCompany = insuranceCompany,
                insurancePolicyNo = insurancePolicyNo,
                cascoCompany = cascoCompany,
                cascoPolicyNo = cascoPolicyNo
            )
            val vehicleId = repository.insertVehicle(vehicle).toInt()
            SoundManager.playCashSound()
            
            // Add automatic reminders
            addAutomaticReminders(vehicle.copy(id = vehicleId))
        }
    }

    private suspend fun addAutomaticReminders(vehicle: Vehicle) {
        // Kullanıcının girdiği sigorta başlangıç ve kasko başlangıç tarihlerine 1 yıl ekleyerek hatırlatıcı ekliyoruz.
        
        // Trafik Sigortası
        vehicle.insuranceStartDate?.let { startDate ->
            val expiryDate = Calendar.getInstance().apply {
                timeInMillis = startDate
                add(Calendar.YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 10)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val note = buildString {
                if (!vehicle.insuranceCompany.isNullOrEmpty()) append(vehicle.insuranceCompany)
                if (isNotEmpty()) append(" - ")
                append("Sigorta yenileme yaklaşıyor")
            }
            val reminder = VehicleServiceReminder(
                vehicleId = vehicle.id,
                serviceName = "Trafik Sigortası",
                expiryDate = expiryDate,
                reminderDays = 30,
                note = note
            )
            val id = repository.insertReminder(reminder)
            notificationHelper.scheduleVehicleReminder(reminder.copy(id = id.toInt()), vehicle.name, vehicle.plate)
        }

        // Kasko
        vehicle.cascoStartDate?.let { startDate ->
            val expiryDate = Calendar.getInstance().apply {
                timeInMillis = startDate
                add(Calendar.YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 10)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val note = buildString {
                if (!vehicle.cascoCompany.isNullOrEmpty()) append(vehicle.cascoCompany)
                if (isNotEmpty()) append(" - ")
                append("Kasko yenileme yaklaşıyor")
            }
            val reminder = VehicleServiceReminder(
                vehicleId = vehicle.id,
                serviceName = "Kasko",
                expiryDate = expiryDate,
                reminderDays = 30,
                note = note
            )
            val id = repository.insertReminder(reminder)
            notificationHelper.scheduleVehicleReminder(reminder.copy(id = id.toInt()), vehicle.name, vehicle.plate)
        }

        // Muayene
        vehicle.inspectionDate?.let { date ->
            val expiryDate = Calendar.getInstance().apply {
                timeInMillis = date
                set(Calendar.HOUR_OF_DAY, 10)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val reminder = VehicleServiceReminder(
                vehicleId = vehicle.id,
                serviceName = "Araç Muayenesi",
                expiryDate = expiryDate,
                reminderDays = 30,
                note = "Periyodik muayene yaklaşıyor"
            )
            val id = repository.insertReminder(reminder)
            notificationHelper.scheduleVehicleReminder(reminder.copy(id = id.toInt()), vehicle.name, vehicle.plate)
        }

        // Egzoz Emisyon
        vehicle.exhaustEmissionDate?.let { date ->
            val expiryDate = Calendar.getInstance().apply {
                timeInMillis = date
                set(Calendar.HOUR_OF_DAY, 10)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val reminder = VehicleServiceReminder(
                vehicleId = vehicle.id,
                serviceName = "Egzoz Emisyon Muayenesi",
                expiryDate = expiryDate,
                reminderDays = 30,
                note = "Periyodik muayene yaklaşıyor"
            )
            val id = repository.insertReminder(reminder)
            notificationHelper.scheduleVehicleReminder(reminder.copy(id = id.toInt()), vehicle.name, vehicle.plate)
        }
    }

    fun updateVehicle(vehicle: Vehicle) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            val vehicles = repository.getAllVehiclesRawSync()
            val oldVehicle = vehicles.find { it.id == vehicle.id }
            
            val updatedVehicle = vehicle.copy(
                updatedBy = currentUserId,
                updatedAt = System.currentTimeMillis()
            )
            repository.updateVehicle(updatedVehicle)
            
            // Update or add reminders
            if (oldVehicle != null) {
                updateAutomaticReminders(oldVehicle, updatedVehicle)
            }

            withContext(Dispatchers.Main) {
                if (_selectedVehicle.value?.id == vehicle.id) {
                    _selectedVehicle.value = updatedVehicle
                }
            }
        }
    }

    private suspend fun updateAutomaticReminders(oldVehicle: Vehicle, newVehicle: Vehicle) {
        val reminders = repository.getRemindersStatic(newVehicle.id)

        suspend fun updateOrAdd(serviceName: String, oldDate: Long?, newDate: Long?) {
            val existing = reminders.find { it.serviceName == serviceName }
            val newNote = when(serviceName) {
                "Trafik Sigortası" -> {
                    val companyInfo = newVehicle.insuranceCompany
                    buildString {
                        if (!companyInfo.isNullOrEmpty()) append(companyInfo)
                        if (isNotEmpty()) append(" - ")
                        append("Sigorta yenileme yaklaşıyor")
                    }
                }
                "Kasko" -> {
                    val companyInfo = newVehicle.cascoCompany
                    buildString {
                        if (!companyInfo.isNullOrEmpty()) append(companyInfo)
                        if (isNotEmpty()) append(" - ")
                        append("Kasko yenileme yaklaşıyor")
                    }
                }
                "Araç Muayenesi", "Egzoz Emisyon Muayenesi" -> "Periyodik muayene yaklaşıyor"
                else -> null
            }

            if (newDate != oldDate || existing == null) {
                if (newDate != null) {
                    val expiryDate = if (serviceName == "Trafik Sigortası" || serviceName == "Kasko") {
                        Calendar.getInstance().apply {
                            timeInMillis = newDate
                            add(Calendar.YEAR, 1)
                            set(Calendar.HOUR_OF_DAY, 10)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                    } else {
                        Calendar.getInstance().apply {
                            timeInMillis = newDate
                            set(Calendar.HOUR_OF_DAY, 10)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                    }

                    if (existing != null) {
                        val updated = existing.copy(expiryDate = expiryDate, isCompleted = false, note = newNote)
                        repository.updateReminder(updated)
                        notificationHelper.scheduleVehicleReminder(updated, newVehicle.name, newVehicle.plate)
                    } else {
                        val reminder = VehicleServiceReminder(
                            vehicleId = newVehicle.id,
                            serviceName = serviceName,
                            expiryDate = expiryDate,
                            reminderDays = 30,
                            note = newNote
                        )
                        val id = repository.insertReminder(reminder)
                        notificationHelper.scheduleVehicleReminder(reminder.copy(id = id.toInt()), newVehicle.name, newVehicle.plate)
                    }
                } else if (existing != null) {
                    repository.deleteReminder(existing)
                    notificationHelper.cancelVehicleReminder(existing.id)
                }
            } else if (newDate != null) {
                if (existing.note != newNote) {
                    val updated = existing.copy(note = newNote)
                    repository.updateReminder(updated)
                    notificationHelper.scheduleVehicleReminder(updated, newVehicle.name, newVehicle.plate)
                }
            }
        }

        updateOrAdd("Trafik Sigortası", oldVehicle.insuranceStartDate, newVehicle.insuranceStartDate)
        updateOrAdd("Kasko", oldVehicle.cascoStartDate, newVehicle.cascoStartDate)
        updateOrAdd("Araç Muayenesi", oldVehicle.inspectionDate, newVehicle.inspectionDate)
        updateOrAdd("Egzoz Emisyon Muayenesi", oldVehicle.exhaustEmissionDate, newVehicle.exhaustEmissionDate)
    }

    /**
     * Hatırlatıcıyı tamamlar, araç bilgilerindeki tarihi günceller ve bir sonraki periyodu kurar.
     */
    fun completeVehicleReminder(reminderId: Int) {
        viewModelScope.launch {
            val reminder = repository.getReminderById(reminderId) ?: return@launch
            completeReminderInternal(reminder)
        }
    }

    /**
     * Tamamlanan hatırlatıcıyı tekrar aktif eder ve oluşturulan bir sonraki periyot hatırlatıcısını siler.
     */
    fun uncompleteVehicleReminder(reminderId: Int) {
        viewModelScope.launch {
            val reminder = repository.getReminderById(reminderId) ?: return@launch
            if (!reminder.isCompleted) return@launch
            uncompleteReminderInternal(reminder)
        }
    }

    private suspend fun uncompleteReminderInternal(reminder: VehicleServiceReminder) {
        val vehicle = repository.getAllVehiclesRawSync().find { it.id == reminder.vehicleId } ?: return
        
        // 1. Bir sonraki periyot için otomatik oluşturulmuş olan hatırlatıcıyı bul ve sil
        val allReminders = repository.getRemindersStatic(reminder.vehicleId)
        val nextReminder = allReminders.find { 
            it.serviceName == reminder.serviceName && 
            !it.isCompleted && 
            !it.isDeleted &&
            it.expiryDate > reminder.expiryDate 
        }
        
        nextReminder?.let {
            repository.deleteReminder(it)
            notificationHelper.cancelVehicleReminder(it.id)
        }

        // 2. Mevcut hatırlatıcıyı tekrar aktif et
        val updatedReminder = reminder.copy(isCompleted = false, updatedAt = System.currentTimeMillis())
        repository.updateReminder(updatedReminder)
        notificationHelper.scheduleVehicleReminder(updatedReminder, vehicle.name, vehicle.plate)

        // 3. Araç üzerindeki tarihi eski haline getirmeye çalış (opsiyonel ama tutarlılık için)
        // Tamamlama anında neye set ettiysek onu geri alıyoruz
        val restoredVehicle = when (reminder.serviceName) {
            "Trafik Sigortası" -> {
                val cal = Calendar.getInstance().apply { 
                    timeInMillis = reminder.expiryDate
                    add(Calendar.YEAR, -1)
                    set(Calendar.HOUR_OF_DAY, 10)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                vehicle.copy(insuranceStartDate = cal.timeInMillis, updatedAt = System.currentTimeMillis())
            }
            "Kasko" -> {
                val cal = Calendar.getInstance().apply { 
                    timeInMillis = reminder.expiryDate
                    add(Calendar.YEAR, -1)
                    set(Calendar.HOUR_OF_DAY, 10)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                vehicle.copy(cascoStartDate = cal.timeInMillis, updatedAt = System.currentTimeMillis())
            }
            "Araç Muayenesi" -> {
                val cal = Calendar.getInstance().apply { 
                    timeInMillis = reminder.expiryDate
                    set(Calendar.HOUR_OF_DAY, 10)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                vehicle.copy(inspectionDate = cal.timeInMillis, updatedAt = System.currentTimeMillis())
            }
            "Egzoz Emisyon Muayenesi" -> {
                val cal = Calendar.getInstance().apply { 
                    timeInMillis = reminder.expiryDate
                    set(Calendar.HOUR_OF_DAY, 10)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                vehicle.copy(exhaustEmissionDate = cal.timeInMillis, updatedAt = System.currentTimeMillis())
            }
            else -> vehicle.copy(updatedAt = System.currentTimeMillis())
        }
        repository.updateVehicle(restoredVehicle)

        if (_selectedVehicle.value?.id == vehicle.id) {
            _selectedVehicle.value = restoredVehicle
        }
    }

    private suspend fun completeReminderInternal(reminder: VehicleServiceReminder) {
        val vehicle = repository.getAllVehiclesRawSync().find { it.id == reminder.vehicleId } ?: return
        
        val isAutomobileOrMotorcycle = vehicle.vehicleType?.trim()?.equals("Otomobil", ignoreCase = true) == true || 
                                      vehicle.vehicleType?.trim()?.equals("Motosiklet", ignoreCase = true) == true
        
        val yearsToAdd = when (reminder.serviceName) {
            "Trafik Sigortası", "Kasko" -> 1
            "Araç Muayenesi", "Egzoz Emisyon Muayenesi" -> if (isAutomobileOrMotorcycle) 2 else 1
            else -> 1
        }

        val nextExpiryDate = Calendar.getInstance().apply {
            timeInMillis = reminder.expiryDate
            add(Calendar.YEAR, yearsToAdd)
        }.timeInMillis

        // 1. Mevcut hatırlatıcıyı tamamla
        repository.updateReminder(reminder.copy(isCompleted = true, updatedAt = System.currentTimeMillis()))
        notificationHelper.cancelVehicleReminder(reminder.id)

        // 2. Araç üzerindeki ilgili tarihi güncelle (Araçlarım ekranı için)
        val updatedVehicle = when (reminder.serviceName) {
            "Trafik Sigortası" -> vehicle.copy(insuranceStartDate = reminder.expiryDate, updatedAt = System.currentTimeMillis())
            "Kasko" -> vehicle.copy(cascoStartDate = reminder.expiryDate, updatedAt = System.currentTimeMillis())
            "Araç Muayenesi" -> vehicle.copy(inspectionDate = nextExpiryDate, updatedAt = System.currentTimeMillis())
            "Egzoz Emisyon Muayenesi" -> vehicle.copy(exhaustEmissionDate = nextExpiryDate, updatedAt = System.currentTimeMillis())
            else -> vehicle.copy(updatedAt = System.currentTimeMillis())
        }
        repository.updateVehicle(updatedVehicle)

        // 3. Yeni hatırlatıcı oluştur
        val nextReminder = reminder.copy(
            id = 0,
            remoteId = java.util.UUID.randomUUID().toString(),
            expiryDate = nextExpiryDate,
            isCompleted = false,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        val newId = repository.insertReminder(nextReminder)
        notificationHelper.scheduleVehicleReminder(nextReminder.copy(id = newId.toInt()), vehicle.name, vehicle.plate)
        
        // UI State update
        if (_selectedVehicle.value?.id == vehicle.id) {
            _selectedVehicle.value = updatedVehicle
        }
    }

    fun deleteVehicle(vehicle: Vehicle) {
        viewModelScope.launch {
            val reminders = repository.getRemindersStatic(vehicle.id)
            notificationHelper.cancelAllVehicleAlarms(reminders)
            repository.deleteVehicle(vehicle)
            SoundManager.playDeleteSound()
            if (_selectedVehicle.value?.id == vehicle.id) {
                _selectedVehicle.value = _vehicles.value.firstOrNull { it.id != vehicle.id }
            }
        }
    }

    fun addMaintenance(
        vehicleId: Int,
        description: String,
        mileage: Int,
        date: Long,
        cost: Double,
        type: String,
        location: String? = null,
        replacedParts: String? = null,
        nextMaintenanceMileage: Int? = null,
        nextMaintenanceDate: Long? = null
    ) {
        viewModelScope.launch {
            val sanitizedDescription = description.replace("(Bakım)", "").trim()
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            val maintenance = VehicleMaintenance(
                vehicleId = vehicleId,
                description = sanitizedDescription,
                mileage = mileage,
                date = date,
                cost = cost,
                type = type,
                location = location,
                replacedParts = replacedParts,
                nextMaintenanceMileage = nextMaintenanceMileage,
                nextMaintenanceDate = nextMaintenanceDate,
                createdBy = currentUserId,
                createdAt = System.currentTimeMillis()
            )
            val maintenanceId = repository.insertMaintenance(maintenance).toInt()
            SoundManager.playCashSound()
            
            // Automatically add to expenses if cost > 0
            if (cost > 0) {
                repository.insertExpense(VehicleExpense(
                    vehicleId = vehicleId,
                    description = sanitizedDescription,
                    amount = cost,
                    date = date,
                    category = "Bakım",
                    maintenanceId = maintenanceId,
                    createdBy = currentUserId,
                    createdAt = System.currentTimeMillis()
                ))
            }

            // Add automatic reminder for next maintenance date
            nextMaintenanceDate?.let { nextDate ->
                val vehicle = _vehicles.value.find { it.id == vehicleId }
                val reminder = VehicleServiceReminder(
                    vehicleId = vehicleId,
                    serviceName = "Sonraki Bakım: $sanitizedDescription",
                    expiryDate = nextDate,
                    reminderDays = 7,
                    maintenanceId = maintenanceId,
                    note = "Periyodik bakım hatırlatıcısı"
                )
                val newReminderId = repository.insertReminder(reminder)
                if (vehicle != null) {
                    notificationHelper.scheduleVehicleReminder(reminder.copy(id = newReminderId.toInt()), vehicle.name, vehicle.plate)
                }
            }

            // Also update vehicle mileage if maintenance mileage is higher
            val vehicle = _vehicles.value.find { it.id == vehicleId }
            if (vehicle != null && mileage > vehicle.currentMileage) {
                repository.updateVehicle(vehicle.copy(currentMileage = mileage))
            }
        }
    }

    fun updateMaintenance(maintenance: VehicleMaintenance) {
        viewModelScope.launch {
            val sanitizedDescription = maintenance.description.replace("(Bakım)", "").trim()
            val updatedMaintenance = maintenance.copy(description = sanitizedDescription)
            repository.updateMaintenance(updatedMaintenance)
            
            // Sync with expenses: update amount or delete/add if cost changed to/from 0
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            val dependentExpenses = repository.getExpensesByMaintenance(updatedMaintenance.id)
            
            if (updatedMaintenance.cost > 0) {
                if (dependentExpenses.isEmpty()) {
                    // Cost changed from 0 to >0, create new expense
                    repository.insertExpense(VehicleExpense(
                        vehicleId = updatedMaintenance.vehicleId,
                        description = updatedMaintenance.description,
                        amount = updatedMaintenance.cost,
                        date = updatedMaintenance.date,
                        category = "Bakım",
                        maintenanceId = updatedMaintenance.id,
                        createdBy = currentUserId,
                        createdAt = System.currentTimeMillis()
                    ))
                } else {
                    // Update existing expense(s)
                    dependentExpenses.forEach { expense ->
                        val updatedExpense = expense.copy(
                            vehicleId = updatedMaintenance.vehicleId,
                            description = updatedMaintenance.description,
                            amount = updatedMaintenance.cost,
                            date = updatedMaintenance.date,
                            updatedAt = System.currentTimeMillis()
                        )
                        repository.updateExpense(updatedExpense)
                    }
                }
            } else {
                // Cost is 0, delete any dependent expenses
                dependentExpenses.forEach { expense ->
                    repository.deleteExpense(expense)
                }
            }

            // Update or add reminder for next maintenance
            val existingReminder = repository.getReminderByMaintenanceId(updatedMaintenance.id)
            val vehicle = _vehicles.value.find { it.id == updatedMaintenance.vehicleId }

            if (updatedMaintenance.nextMaintenanceDate != null) {
                if (existingReminder != null) {
                    val updatedReminder = existingReminder.copy(
                        expiryDate = updatedMaintenance.nextMaintenanceDate,
                        serviceName = "Sonraki Bakım: ${updatedMaintenance.description}",
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.updateReminder(updatedReminder)
                    if (vehicle != null) {
                        notificationHelper.scheduleVehicleReminder(updatedReminder, vehicle.name, vehicle.plate)
                    }
                } else {
                    val newReminder = VehicleServiceReminder(
                        vehicleId = updatedMaintenance.vehicleId,
                        serviceName = "Sonraki Bakım: ${updatedMaintenance.description}",
                        expiryDate = updatedMaintenance.nextMaintenanceDate,
                        reminderDays = 7,
                        maintenanceId = updatedMaintenance.id,
                        note = "Periyodik bakım hatırlatıcısı"
                    )
                    val newId = repository.insertReminder(newReminder)
                    if (vehicle != null) {
                        notificationHelper.scheduleVehicleReminder(newReminder.copy(id = newId.toInt()), vehicle.name, vehicle.plate)
                    }
                }
            } else if (existingReminder != null) {
                repository.deleteReminder(existingReminder)
                notificationHelper.cancelVehicleReminder(existingReminder.id)
            }

            // Also update vehicle mileage if maintenance mileage is higher
            if (vehicle != null && updatedMaintenance.mileage > vehicle.currentMileage) {
                repository.updateVehicle(vehicle.copy(currentMileage = updatedMaintenance.mileage))
            }
        }
    }

    fun updateExpense(expense: VehicleExpense) {
        viewModelScope.launch {
            repository.updateExpense(expense)
            
            // Araç kilometresini kontrol edip güncelleme mantığı (Düzenleme için de geçerli)
            expense.mileage?.let { mileage ->
                val currentVehicles = _vehicles.value
                val vehicle = currentVehicles.find { it.id == expense.vehicleId }
                if (vehicle != null && mileage > vehicle.currentMileage) {
                    val updatedVehicle = vehicle.copy(
                        currentMileage = mileage,
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.updateVehicle(updatedVehicle)
                }
            }
        }
    }

    fun addExpense(vehicleId: Int, description: String, amount: Double, date: Long, details: String? = null, category: String? = null, mileage: Int? = null) {
        viewModelScope.launch {
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            repository.insertExpense(VehicleExpense(
                vehicleId = vehicleId,
                description = description,
                amount = amount,
                date = date,
                details = details,
                category = category,
                mileage = mileage,
                createdBy = currentUserId,
                createdAt = System.currentTimeMillis()
            ))
            SoundManager.playCashSound()
            
            // Araç kilometresini kontrol edip güncelleme mantığı
            if (mileage != null) {
                val currentVehicles = _vehicles.value
                val vehicle = currentVehicles.find { it.id == vehicleId }
                if (vehicle != null && mileage > vehicle.currentMileage) {
                    val updatedVehicle = vehicle.copy(
                        currentMileage = mileage,
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.updateVehicle(updatedVehicle)
                }
            }
        }
    }

    fun addReminder(serviceName: String, expiryDate: Long, reminderDays: Int, vehicleId: Int? = null, note: String? = null) {
        val vehicle = (if (vehicleId != null) _vehicles.value.find { it.id == vehicleId } else _selectedVehicle.value) ?: return
        viewModelScope.launch {
            val reminder = VehicleServiceReminder(
                vehicleId = vehicle.id,
                serviceName = serviceName,
                expiryDate = expiryDate,
                reminderDays = reminderDays,
                note = note
            )
            val newId = repository.insertReminder(reminder)
            SoundManager.playCashSound()
            notificationHelper.scheduleVehicleReminder(reminder.copy(id = newId.toInt()), vehicle.name, vehicle.plate)
        }
    }

    fun deleteMaintenance(maintenance: VehicleMaintenance) {
        viewModelScope.launch {
            // Bakıma bağlı harcamaları sil
            val dependentExpenses = repository.getExpensesByMaintenance(maintenance.id)
            dependentExpenses.forEach { repository.deleteExpense(it) }

            // Bakıma bağlı hatırlatıcıları sil ve bildirimleri iptal et
            val dependentReminder = repository.getReminderByMaintenanceId(maintenance.id)
            if (dependentReminder != null) {
                repository.deleteReminder(dependentReminder)
                notificationHelper.cancelVehicleReminder(dependentReminder.id)
            }

            repository.deleteMaintenance(maintenance)
            SoundManager.playDeleteSound()
        }
    }

    fun deleteExpense(expense: VehicleExpense) {
        viewModelScope.launch {
            repository.deleteExpense(expense)
            SoundManager.playDeleteSound()
        }
    }

    fun deleteExpenses(expenses: List<VehicleExpense>) {
        viewModelScope.launch {
            expenses.forEach { repository.deleteExpense(it) }
            if (expenses.isNotEmpty()) SoundManager.playDeleteSound()
        }
    }

    fun deleteMaintenances(maintenances: List<VehicleMaintenance>) {
        viewModelScope.launch {
            maintenances.forEach { maintenance ->
                // Her bir bakım için bağlı harcamaları ve hatırlatıcıları sil
                val dependentExpenses = repository.getExpensesByMaintenance(maintenance.id)
                dependentExpenses.forEach { repository.deleteExpense(it) }

                val dependentReminder = repository.getReminderByMaintenanceId(maintenance.id)
                if (dependentReminder != null) {
                    repository.deleteReminder(dependentReminder)
                    notificationHelper.cancelVehicleReminder(dependentReminder.id)
                }

                repository.deleteMaintenance(maintenance)
            }
            if (maintenances.isNotEmpty()) SoundManager.playDeleteSound()
        }
    }

    fun deleteReminders(reminders: List<VehicleServiceReminder>) {
        viewModelScope.launch {
            reminders.forEach { 
                repository.deleteReminder(it)
                notificationHelper.cancelVehicleReminder(it.id)
            }
            if (reminders.isNotEmpty()) SoundManager.playDeleteSound()
        }
    }

    fun markRemindersAsCompleted(reminders: List<VehicleServiceReminder>) {
        viewModelScope.launch {
            reminders.forEach { reminder ->
                if (!reminder.isCompleted) {
                    completeReminderInternal(reminder)
                }
            }
        }
    }

    fun markRemindersAsUncompleted(reminders: List<VehicleServiceReminder>) {
        viewModelScope.launch {
            reminders.forEach { reminder ->
                if (reminder.isCompleted) {
                    uncompleteReminderInternal(reminder)
                }
            }
        }
    }


    fun updateReminder(reminder: VehicleServiceReminder) {
        val vehicle = _vehicles.value.find { it.id == reminder.vehicleId }
        viewModelScope.launch {
            repository.updateReminder(reminder)
            if (!reminder.isCompleted && vehicle != null) {
                notificationHelper.scheduleVehicleReminder(reminder, vehicle.name, vehicle.plate)
            } else {
                notificationHelper.cancelVehicleReminder(reminder.id)
            }
        }
    }

    fun snoozeReminder(reminder: VehicleServiceReminder, isLeadTime: Boolean) {
        viewModelScope.launch {
            val vehicle = repository.getAllVehiclesRawSync().find { it.id == reminder.vehicleId }
            val vehicleName = vehicle?.name ?: "Araç"
            val plate = vehicle?.plate ?: ""

            val now = System.currentTimeMillis()
            val snoozeMillis = 30 * 60 * 1000L
            val reminderDaysMillis = reminder.reminderDays * 24L * 60L * 60L * 1000L

            // Eğer ön bildirim ise, bildirimin gelmesi gereken zamanı baz al, değilse expiryDate'i
            val currentTriggerTime = if (isLeadTime) {
                reminder.expiryDate - reminderDaysMillis
            } else {
                reminder.expiryDate
            }

            // Yeni tetiklenme zamanı: Şu an veya eski tetiklenme zamanından hangisi büyükse ona 30 dk ekle
            val newTriggerTime = Math.max(now, currentTriggerTime) + snoozeMillis

            // Veritabanındaki expiryDate'i güncelle:
            // Eğer lead time (ön bildirim) erteleniyorsa, ana son tarihi de buna göre kaydırıyoruz ki
            // UI'da ve veritabanında tutarlı olsun.
            val newExpiryDate = if (isLeadTime) {
                newTriggerTime + reminderDaysMillis
            } else {
                newTriggerTime
            }

            val updatedReminder = reminder.copy(
                expiryDate = newExpiryDate,
                updatedAt = now
            )

            repository.updateReminder(updatedReminder)
            notificationHelper.scheduleVehicleReminder(updatedReminder, vehicleName, plate)
        }
    }

    fun toggleReminder(reminder: VehicleServiceReminder) {
        viewModelScope.launch {
            val updated = reminder.copy(isCompleted = !reminder.isCompleted)
            repository.updateReminder(updated)
            if (updated.isCompleted) {
                notificationHelper.cancelVehicleReminder(updated.id)
            } else {
                _vehicles.value.find { it.id == updated.vehicleId }?.let { vehicle ->
                    notificationHelper.scheduleVehicleReminder(updated, vehicle.name, vehicle.plate)
                }
            }
        }
    }

    fun deleteReminder(reminder: VehicleServiceReminder) {
        viewModelScope.launch {
            repository.deleteReminder(reminder)
            notificationHelper.cancelVehicleReminder(reminder.id)
        }
    }

    fun getMaintenancesForSelected() = _selectedVehicle.value?.let { 
        repository.getMaintenances(it.id) 
    }

    fun getAllMaintenances() = repository.getAllMaintenances()

    fun getExpensesForSelected() = _selectedVehicle.value?.let { 
        repository.getExpenses(it.id)
    }

    fun getAllExpenses() = repository.getAllExpenses()

    fun getMaintenanceById(id: Int, callback: (VehicleMaintenance?) -> Unit) {
        viewModelScope.launch {
            val maintenance = repository.getMaintenanceById(id)
            callback(maintenance)
        }
    }

    fun getReminderById(id: Int, callback: (VehicleServiceReminder?) -> Unit) {
        viewModelScope.launch {
            val reminder = repository.getReminderById(id)
            callback(reminder)
        }
    }

    suspend fun getOverdueReminders(currentTime: Long): List<VehicleServiceReminder> {
        return repository.getOverdueReminders(currentTime)
    }

    suspend fun getReminderByIdSuspend(id: Int): VehicleServiceReminder? {
        return repository.getReminderById(id)
    }

    suspend fun getAllVehiclesRawSync(): List<Vehicle> {
        return withContext(Dispatchers.IO) {
            repository.getAllVehiclesRawSync()
        }
    }

    fun getRemindersForSelected() = _selectedVehicle.value?.let {
        repository.getReminders(it.id)
    }

    fun getAllReminders() = repository.getAllReminders()

    fun cleanupMaintenanceDescriptions() {
        viewModelScope.launch(Dispatchers.IO) {
            val maintenances = repository.getAllMaintenancesSync()
            maintenances.forEach { maintenance ->
                if (maintenance.description.contains("(Bakım)")) {
                    val updated = maintenance.copy(
                        description = maintenance.description.replace("(Bakım)", "").trim(),
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.updateMaintenance(updated)
                }
            }

            val expenses = repository.getAllExpensesSync()
            expenses.forEach { expense ->
                if (expense.description.contains("(Bakım)")) {
                    val updated = expense.copy(
                        description = expense.description.replace("(Bakım)", "").trim(),
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.updateExpense(updated)
                }
            }
        }
    }
}
