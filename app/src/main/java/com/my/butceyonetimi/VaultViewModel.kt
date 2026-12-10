package com.my.butceyonetimi

import android.app.Application
import android.content.Context
import android.graphics.Color
import androidx.lifecycle.*
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.*

import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class VaultViewModel @Inject constructor(
    application: Application,
    private val syncManager: SyncManager,
    private val repository: VaultRepository
) : AndroidViewModel(application) {
    private val auth = FirebaseAuth.getInstance()
    private val appDb = PaymentDatabase.getDatabase(application)
    private val themePrefs = application.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

    private val _allVaultItems = MutableLiveData<List<VaultItem>>()
    val allVaultItems: LiveData<List<VaultItem>> = _allVaultItems

    private val _vaultListItems = MutableLiveData<List<VaultListItem>>()
    val vaultListItems: LiveData<List<VaultListItem>> = _vaultListItems

    private val _memberMap = MutableLiveData<Map<String, String>>(emptyMap())
    val memberMap: LiveData<Map<String, String>> = _memberMap

    private val _totalBalance = MutableLiveData<Double>(0.0)
    val totalBalance: LiveData<Double> = _totalBalance

    private val _selectedItems = MutableLiveData<Set<Int>>(emptySet())
    val selectedItems: LiveData<Set<Int>> = _selectedItems

    private val _isSelectionMode = MutableLiveData<Boolean>(false)
    val isSelectionMode: LiveData<Boolean> = _isSelectionMode

    private val _exchangeRates = MutableLiveData<Map<String, Double>>(emptyMap())

    private val _themeType = MutableLiveData<String>(Constants.THEME_LIGHT)
    val themeType: LiveData<String> = _themeType

    private val autoTransferMutex = Mutex()

    fun getRepository(): VaultRepository = repository

    private val vaultObserver = androidx.lifecycle.Observer<List<VaultItem>> { items ->
        val list = items ?: emptyList()
        val distinctItems = list.distinctBy { item ->
            if (item.remoteId.isBlank()) item.id.toString() else item.remoteId
        }
        _allVaultItems.value = distinctItems
        recalculateTotalBalance()
        updateListItems()
        calculateGoalProgress()
    }

    private fun recalculateTotalBalance() {
        val allItems = _allVaultItems.value ?: return
        val rates = _exchangeRates.value ?: emptyMap()
        
        val items = allItems
        
        var total = 0.0
        items.forEach { item ->
            val isLiveAsset = item.type != "CASH" || item.currencyCode != "TRY"
            val rateKey = if (item.type == "CASH") item.currencyCode else item.type
            
            val currentRate = if (item.isManualPrice) item.assetPrice else (rates[rateKey] ?: 0.0)

            if (isLiveAsset && currentRate > 0) {
                total += item.quantity * currentRate
            } else {
                total += item.amount
            }
        }
        _totalBalance.value = total
        calculateGoalProgress()
    }

    init {
        repository.allVaultItems.observeForever(vaultObserver)
        viewModelScope.launch {
            try {
                // Ekran açıldığında sunucu verisini yerelle eşitle
                syncManager.downloadFromCloud()
                scanAndTransferPastBalances()
            } catch (_: Exception) {
            }
        }
    }

    fun setThemeType(type: String) {
        _themeType.value = type
        updateListItems()
    }

    fun setMemberMap(map: Map<String, String>) {
        _memberMap.value = map
        updateListItems()
    }

    companion object {
        private val trLocale = Locale("tr", "TR")
        private val symbols = DecimalFormatSymbols(trLocale)
        private val decimalFormat = DecimalFormat("#,##0.00", symbols)
        private val dateTimeFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", trLocale)
    }

    private var mappingJob: Job? = null
    private var goalCalculationJob: Job? = null

    private suspend fun calculateAveragePastSaving(): Double = withContext(Dispatchers.IO) {
        val settingsPrefs = getApplication<Application>().getSharedPreferences("Settings", Context.MODE_PRIVATE)
        val salaryDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)

        val currentPeriodStart = Calendar.getInstance().apply {
            if (get(Calendar.DAY_OF_MONTH) < salaryDay) {
                add(Calendar.MONTH, -1)
            }
            set(Calendar.DAY_OF_MONTH, salaryDay)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }

        // Tüm gelirleri ve gerekli giderleri TEK seferde çek (Döngü dışında)
        val allIncomes = appDb.incomeDao().getAllIncomesSync().distinctBy { it.remoteId.ifBlank { it.id.toString() } }
        
        val pastBalances = mutableListOf<Double>()
        // Son 12 ayın bakiyelerini hesapla
        for (i in 1..12) {
            val periodStartCal = currentPeriodStart.clone() as Calendar
            periodStartCal.add(Calendar.MONTH, -i)
            val startMillis = periodStartCal.timeInMillis
            
            val periodEndCal = periodStartCal.clone() as Calendar
            periodEndCal.add(Calendar.MONTH, 1)
            periodEndCal.add(Calendar.MILLISECOND, -1)
            val endMillis = periodEndCal.timeInMillis
            
            // Optimize edilmiş versiyonu çağır (Incomes listesini pasla)
            val balance = calculateBalanceForPeriodOptimized(startMillis, endMillis, allIncomes)
            if (kotlin.math.abs(balance) > 0.01) {
                pastBalances.add(balance)
            }
        }
        
        if (pastBalances.isNotEmpty()) pastBalances.average() else 0.0
    }

    private suspend fun calculateBalanceForPeriodOptimized(start: Long, end: Long, allIncomes: List<Income>): Double = withContext(Dispatchers.IO) {
        val mainPrefs = getApplication<Application>().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val householdId = mainPrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        val rates = _exchangeRates.value ?: emptyMap()
        val mode = if (!householdId.isNullOrEmpty()) FilterMode.ALL else FilterMode.PERSONAL

        val incomesByMode = when (mode) {
            FilterMode.PERSONAL -> allIncomes.filter { !it.isShared && !it.isDeleted }
            FilterMode.HOUSEHOLD -> allIncomes.filter { it.isShared && !it.isDeleted }
            FilterMode.ALL -> allIncomes.filter { !it.isDeleted }
        }

        val includedIncomes = mutableListOf<Income>()
        for (income in incomesByMode) {
            if (income.isRecurring && income.dayOfMonth > 0) {
                for (offset in 0..1) {
                    val occCal = java.util.Calendar.getInstance().apply {
                        timeInMillis = start
                        add(java.util.Calendar.MONTH, offset)
                        val maxDay = getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
                        set(java.util.Calendar.DAY_OF_MONTH, kotlin.math.min(income.dayOfMonth, maxDay))
                        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                    }
                    if (occCal.timeInMillis in start..end) {
                        val incomeStartCal = java.util.Calendar.getInstance().apply {
                            timeInMillis = income.createdAt
                            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                        }
                        if (occCal.timeInMillis >= incomeStartCal.timeInMillis && (income.endDate == null || occCal.timeInMillis < income.endDate)) {
                            includedIncomes.add(income)
                            break
                        }
                    }
                }
            } else if (income.createdAt in start..end) {
                includedIncomes.add(income)
            }
        }

        val rawPayments = appDb.paymentDao().getPaymentsIncludingOverdueSync(start, end)
            .distinctBy { it.remoteId.ifBlank { it.id.toString() } }
        
        val filteredPayments = rawPayments.filter { p ->
            (!p.isDeleted || p.completionDate != null) && (p.paymentDate in start..end)
        }

        val paymentsByMode = when(mode) {
            FilterMode.PERSONAL -> filteredPayments.filter { !it.isShared }
            FilterMode.HOUSEHOLD -> filteredPayments.filter { it.isShared }
            FilterMode.ALL -> filteredPayments
        }

        val totalIncome = includedIncomes.sumOf { i -> (if (i.currencyCode != "TRY") rates[i.currencyCode] ?: 1.0 else 1.0) * i.amount }
        val totalExpense = paymentsByMode.sumOf { p -> (if (p.currencyCode != "TRY") rates[p.currencyCode] ?: 1.0 else 1.0) * p.amount }

        totalIncome - totalExpense
    }

    fun updateListItems() {
        val allItems = _allVaultItems.value ?: return
        val items = allItems

        val selected = _selectedItems.value ?: emptySet()
        val isSelection = _isSelectionMode.value ?: false
        val currentTheme = _themeType.value ?: Constants.THEME_LIGHT
        
        mappingJob?.cancel()
        mappingJob = viewModelScope.launch(Dispatchers.Default) {
            delay(16)
            val mapped = items.map { item ->
                mapToListItem(item, selected.contains(item.id), isSelection, currentTheme)
            }
            withContext(Dispatchers.Main) {
                _vaultListItems.value = mapped
            }
        }
    }

    fun updateVisibilityPrefs(hiddenUids: Set<String>) {
        // Fonksiyon gövdesi temizlendi, artık kullanılmıyor.
    }

    private fun mapToListItem(item: VaultItem, isSelected: Boolean, isSelectionMode: Boolean, themeType: String): VaultListItem {
        val isSystemDark = (getApplication<Application>().resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val isDark = UserColorManager.isDarkTheme(themeType, isSystemDark)
        val rates = _exchangeRates.value ?: emptyMap()
        val members = _memberMap.value ?: emptyMap()
        val lastUpdate = themePrefs.getLong("last_rates_update", 0L)

        val typeLabel = when {
            item.type.contains("GOLD") || item.type.contains("ALTIN") -> {
                when (item.type) {
                    "CEYREK_ALTIN" -> "Çeyrek Altın"
                    "YARIM_ALTIN" -> "Yarım Altın"
                    "TAM_ALTIN" -> "Tam Altın"
                    "CUMHURIYET_ALTIN" -> "Cumhuriyet Altını"
                    "ATA_ALTIN" -> "Ata Altın"
                    "RESAT_ALTIN" -> "Reşat Altın"
                    "HAMIT_ALTIN" -> "Hamit Altın"
                    else -> "Gram Altın"
                }
            }
            item.type == "SILVER" -> "Gümüş"
            item.type == "STOCK" -> "Hisse Senedi"
            item.type == "CRYPTO" -> "Kripto"
            else -> {
                val currency = if (item.currencyCode == "TRY") "TL" else item.currencyCode
                "Nakit ($currency)"
            }
        }

        val isLiveAsset = item.type != "CASH" || item.currencyCode != "TRY"
        val rateKey = if (item.type == "CASH") item.currencyCode else item.type
        
        // Manuel fiyat girilen varlıklarda kayıtlı fiyatı kullan, aksi halde güncel kuru al
        val currentRate = if (item.isManualPrice) item.assetPrice else (rates[rateKey] ?: 0.0)

        var displayAmountTl = Math.abs(item.amount)
        if (isLiveAsset && currentRate > 0) {
            displayAmountTl = Math.abs(item.quantity) * currentRate
        }

        // Ana tutar (sağ büyük) HER ZAMAN TL karşılığı olacak
        val amountText = decimalFormat.format(displayAmountTl) + " ₺"
        
        var subAmountText = ""
        var subAmountVisibility = 8 // GONE
        
        if (isLiveAsset) {
            // Döviz, Altın veya Gümüş için sol altta asıl miktar/birim gösterilir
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
            subAmountText = decimalFormat.format(Math.abs(item.quantity)) + unit
            subAmountVisibility = 0
        }

        val dateStr = SimpleDateFormat("dd.MM.yyyy", trLocale).format(Date(item.createdAt))
        var updateTimeText = ""
        var updateTimeVisibility = 8 // GONE

        var tryAmountText = ""
        var tryAmountVisibility = 8

        if (isLiveAsset && lastUpdate > 0) {
            val sdf = SimpleDateFormat("dd.MM.yyyy 'Saat:' HH:mm", trLocale)
            val updateSuffix = if (System.currentTimeMillis() - lastUpdate > 3600000 * 24) " (güncelleme alınamadı internet erişimi yok)" else ""
            updateTimeText = "TCMB Değer Güncelleme Tarihi: ${sdf.format(Date(lastUpdate))}$updateSuffix"
            updateTimeVisibility = 0
        }

        val (emoji, bgColor) = when {
            item.isAutoTransfer -> "💰" to Color.parseColor("#4CAF50")
            item.type.contains("GOLD") || item.type.contains("ALTIN") -> "🪙" to Color.parseColor("#FFC107")
            item.type == "SILVER" -> "⚪" to Color.parseColor("#9E9E9E")
            item.type == "USD" || item.type == "EUR" || item.type == "GBP" -> "💵" to Color.parseColor("#4CAF50")
            item.type == "STOCK" -> "📈" to Color.parseColor("#2196F3")
            item.type == "CRYPTO" -> "₿" to Color.parseColor("#FF9800")
            else -> "💵" to Color.parseColor("#4CAF50")
        }

        val isGold = item.type.contains("GOLD") || item.type.contains("ALTIN")

        val itemAmountColor = when {
            item.amount > 0 -> if (isGold) Color.parseColor("#FFC107") else Color.parseColor("#4CAF50")
            item.amount < 0 -> Color.parseColor("#F44336")
            else -> if (isDark) Color.WHITE else Color.BLACK
        }

        return VaultListItem(
            id = item.id,
            name = item.name,
            details = "$typeLabel • $dateStr",
            amountText = amountText,
            amountColor = itemAmountColor,
            subAmountText = subAmountText,
            subAmountVisibility = subAmountVisibility,
            subAmountColor = Color.GRAY,
            nameColor = if (item.amount > 0 && isGold) Color.parseColor("#FFC107") else (if (isDark) Color.WHITE else Color.BLACK),
            categoryEmoji = emoji,
            categoryBgColor = bgColor,
            isSelected = isSelected,
            isSelectionMode = isSelectionMode,
            vaultItem = item,
            cardBackgroundColor = if (isDark) Color.parseColor("#2C2C2C") else Color.WHITE,
            creatorName = if (item.isAutoTransfer) "Sistem (Otomatik)" else (members[item.createdBy] ?: item.createdBy?.substringBefore("@") ?: "Bilinmiyor"),
            updateTimeText = updateTimeText,
            updateTimeVisibility = updateTimeVisibility,
            tryAmountText = tryAmountText,
            tryAmountVisibility = tryAmountVisibility
        )
    }

    private fun isDarkMode(): Boolean {
        val themeType = _themeType.value ?: Constants.THEME_LIGHT
        val isSystemDark = (getApplication<Application>().resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        return UserColorManager.isDarkTheme(themeType, isSystemDark)
    }

    private val _goalProgress = MutableLiveData<GoalProgress?>()
    val goalProgress: LiveData<GoalProgress?> = _goalProgress

    // Hedefin var olup olmadığını hızlıca kontrol etmek için
    fun hasActiveGoal(): Boolean {
        val prefs = getApplication<Application>().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat(Constants.KEY_VAULT_GOAL_AMOUNT, 0f) > 0
    }

    data class GoalProgress(
        val targetAmount: Double,
        val targetMonths: Int,
        val currentBalance: Double,
        val monthlyRequired: Double,
        val averageMonthlySaving: Double,
        val probability: Int,
        val progressPercent: Int,
        val recommendation: String,
        val remainingAmount: Double,
        val monthlyDiff: Double
    )

    private var lastCalculatedAverageSaving: Double? = null
    private var lastAverageCalculationTime: Long = 0

    fun calculateGoalProgress() {
        val prefs = getApplication<Application>().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val target = prefs.getFloat(Constants.KEY_VAULT_GOAL_AMOUNT, 0f).toDouble()
        val months = prefs.getInt(Constants.KEY_VAULT_GOAL_MONTHS, 0)
        
        if (target > 0) {
            // Eğer son 5 dakika içinde hesaplama yapıldıysa önbelleği kullan (gecikmeyi önlemek için)
            val now = System.currentTimeMillis()
            if (lastCalculatedAverageSaving != null && (now - lastAverageCalculationTime < 300000)) {
                calculateGoalProgress(target, months, lastCalculatedAverageSaving!!)
                return
            }

            goalCalculationJob?.cancel()
            goalCalculationJob = viewModelScope.launch {
                val averageSaving = calculateAveragePastSaving()
                lastCalculatedAverageSaving = averageSaving
                lastAverageCalculationTime = System.currentTimeMillis()
                calculateGoalProgress(target, months, averageSaving)
            }
        } else {
            _goalProgress.value = null
        }
    }

    private fun calculateGoalProgress(targetAmount: Double, targetMonths: Int, averageMonthlySaving: Double) {
        val currentBalance = _totalBalance.value ?: 0.0
        val remainingAmount = (targetAmount - currentBalance).coerceAtLeast(0.0)
        val progressPercent = if (targetAmount > 0) ((currentBalance / targetAmount) * 100).toInt().coerceAtMost(100) else 0
        
        val monthlyRequired = if (targetMonths > 0) remainingAmount / targetMonths else remainingAmount
        
        val monthlyDiff = averageMonthlySaving - monthlyRequired
        val probability = when {
            progressPercent >= 100 -> 100
            monthlyDiff >= 0 -> 100
            monthlyDiff > -500 -> 80
            monthlyDiff > -1500 -> 50
            else -> 20
        }

        val recommendation = when {
            progressPercent >= 100 -> "Hedefinize ulaştınız! Tebrikler."
            monthlyDiff >= 0 -> {
                if (averageMonthlySaving > 0 && targetMonths > 0) {
                    val estimatedMonths = remainingAmount / averageMonthlySaving
                    val roundedMonths = kotlin.math.ceil(estimatedMonths).toInt()

                    if (roundedMonths < targetMonths) {
                        val targetDate = Calendar.getInstance()
                        targetDate.add(Calendar.MONTH, roundedMonths)
                        val dateStr = SimpleDateFormat("MMMM yyyy", trLocale).format(targetDate.time)
                        "Bu hızla devam ederseniz hedefinize $roundedMonths ay sonra ($dateStr) ulaşabilirsiniz."
                    } else {
                        "Bu hızla devam ederseniz hedefinize zamanında ulaşacaksınız."
                    }
                } else {
                    "Bu hızla devam ederseniz hedefinize zamanında ulaşacaksınız."
                }
            }
            monthlyDiff > -1000 -> {
                val diff = decimalFormat.format(kotlin.math.abs(monthlyDiff))
                "Hedefiniz için ayda yaklaşık $diff daha fazla biriktirmelisiniz."
            }
            else -> "Hedefiniz için tasarruflarınızı artırmalı veya süreyi uzatmalısınız."
        }

        _goalProgress.value = GoalProgress(
            targetAmount, targetMonths, currentBalance, monthlyRequired,
            averageMonthlySaving, probability, progressPercent, recommendation,
            remainingAmount, monthlyDiff
        )
    }

    fun toggleSelection(id: Int) {
        val current = _selectedItems.value ?: emptySet()
        val newSet = current.toMutableSet()
        if (newSet.contains(id)) {
            newSet.remove(id)
        } else {
            newSet.add(id)
        }
        _selectedItems.value = newSet
        _isSelectionMode.value = true
        updateListItems()
    }

    fun selectAll() {
        val items = _allVaultItems.value ?: return
        val currentSelected = _selectedItems.value ?: emptySet()
        
        if (currentSelected.size == items.size && items.isNotEmpty()) {
            // Hepsi seçili ise hepsini kaldır ama seçim modundan çıkma
            _selectedItems.value = emptySet()
        } else {
            // Değilse hepsini seç
            _selectedItems.value = items.map { it.id }.toSet()
        }
        _isSelectionMode.value = true
        updateListItems()
    }

    fun clearSelection() {
        _selectedItems.value = emptySet()
        _isSelectionMode.value = false
        updateListItems()
    }

    fun getSelectedVaultItems(): List<VaultItem> {
        val selectedIds = _selectedItems.value ?: return emptyList()
        return _allVaultItems.value?.filter { it.id in selectedIds } ?: emptyList()
    }

    fun insert(item: VaultItem) {
        viewModelScope.launch {
            repository.insert(item)
            SoundManager.playCashSound()
        }
    }

    fun update(item: VaultItem) {
        viewModelScope.launch {
            repository.update(item)
        }
    }

    fun delete(item: VaultItem) {
        viewModelScope.launch {
            repository.delete(item)
            SoundManager.playDeleteSound()
        }
    }

    fun deleteSelectedItems() {
        viewModelScope.launch {
            val selected = getSelectedVaultItems()
            selected.forEach { repository.delete(it) }
            if (selected.isNotEmpty()) {
                SoundManager.playDeleteSound()
            }
            clearSelection()
        }
    }

    fun canModify(item: VaultItem): Boolean {
        return true
    }

    fun setExchangeRates(rates: Map<String, Double>) {
        _exchangeRates.value = rates
        recalculateTotalBalance()
        updateListItems()
        calculateGoalProgress()
        // Kurlar güncellendiğinde veya ilk yüklendiğinde otomatik taramayı tetikle
        scanAndTransferPastBalances()
    }

    fun tryAutoTransferFromMonthlyBalance(
        periodMonthMillis: Long,
        periodEndMillis: Long,
        periodLabel: String,
        remainingBalance: Double
    ) {
        viewModelScope.launch {
            autoTransferMutex.withLock {
                val userId = auth.currentUser?.uid ?: return@withLock
                
                if (kotlin.math.abs(remainingBalance) < 0.01) {
                    android.util.Log.d("VaultViewModel", "Bakiye sıfır ($remainingBalance), aktarım atlanıyor: $periodLabel")
                    return@withLock
                }

                val prefs = getApplication<Application>().getSharedPreferences("Settings", Context.MODE_PRIVATE)
                val salaryDay = prefs.getInt(Constants.KEY_PREFERRED_DAY, 1).coerceAtLeast(1)
                
                val currentPeriodStart = java.util.Calendar.getInstance().apply {
                    if (get(java.util.Calendar.DAY_OF_MONTH) < salaryDay) {
                        add(java.util.Calendar.MONTH, -1)
                    }
                    val maxDay = getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
                    set(java.util.Calendar.DAY_OF_MONTH, kotlin.math.min(salaryDay, maxDay))
                    set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                }.timeInMillis
                
                if (periodMonthMillis > currentPeriodStart) {
                    android.util.Log.d("VaultViewModel", "Gelecek dönem aktarımı atlanıyor: $periodLabel")
                    return@withLock
                }

                val mainPrefs = getApplication<Application>().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                val householdId = mainPrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                val periodCal = java.util.Calendar.getInstance().apply { timeInMillis = periodMonthMillis }
                val periodId = String.format(
                    Locale.US,
                    "%04d-%02d",
                    periodCal.get(java.util.Calendar.YEAR),
                    periodCal.get(java.util.Calendar.MONTH) + 1
                )

                val autoTransferEnabled = if (householdId != null) {
                    repository.getSyncManager().getHouseholdAutoVaultConfig().first
                } else {
                    mainPrefs.getBoolean(Constants.KEY_AUTO_VAULT_TRANSFER, true)
                }
                
                if (!autoTransferEnabled) {
                    android.util.Log.d("VaultViewModel", "Otomatik aktarım kapalı: $periodLabel")
                    return@withLock
                }

                // UI'da "ALL" modu kullanılıyorsa (Household varsa), aktarımı sadece ADMIN yapmalı
                if (householdId != null && !repository.getSyncManager().isAdmin()) {
                    android.util.Log.d("VaultViewModel", "Sadece yönetici otomatik aktarım yapabilir.")
                    return@withLock
                }

                val existing = repository.getAutoTransferByPeriod(periodId)
                val now = System.currentTimeMillis()

                if (existing != null) {
                    if (kotlin.math.abs(existing.amount - remainingBalance) > 0.009) {
                        android.util.Log.d("VaultViewModel", "Mevcut aktarım güncelleniyor: $periodLabel -> $remainingBalance")
                        repository.update(
                            existing.copy(
                                amount = remainingBalance,
                                updatedAt = now,
                                note = "Aylık özet tasarruf otomatik aktarım (Güncellendi)"
                            )
                        )
                    }
                    return@withLock
                }

                if (householdId != null && !repository.getSyncManager().isAdmin()) return@withLock

                android.util.Log.d("VaultViewModel", "Yeni otomatik aktarım oluşturuluyor: $periodLabel -> $remainingBalance")
                repository.insert(
                    VaultItem(
                        id = (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
                        name = "Tasarruf Aktarımı ($periodLabel)",
                        amount = remainingBalance,
                        quantity = 0.0,
                        type = "CASH",
                        assetPrice = 0.0,
                        isManualPrice = false,
                        currencyCode = "TRY",
                        createdBy = userId,
                        householdId = householdId,
                        isShared = householdId != null,
                        createdAt = System.currentTimeMillis(),
                        isAutoTransfer = true,
                        periodId = periodId,
                        note = "Aylık özet tasarruf otomatik aktarım",
                        isDeleted = false,
                        updatedAt = now
                    )
                )

                if (householdId != null) {
                    repository.recordHouseholdAutoTransfer(periodId, householdId)
                }
            }
        }
    }

    private suspend fun calculateBalanceForPeriod(start: Long, end: Long): Double = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val mainPrefs = getApplication<Application>().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val householdId = mainPrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        val rates = _exchangeRates.value ?: emptyMap()
        
        // UI ile aynı mantığı kullan: HouseholdId varsa ALL modunda hesapla
        val mode = if (!householdId.isNullOrEmpty()) FilterMode.ALL else FilterMode.PERSONAL

        val now = System.currentTimeMillis()
        val isPastPeriod = end < now

        // 1. GELİRLER
        val allIncomes = appDb.incomeDao().getAllIncomesSync()
            .distinctBy { it.remoteId.ifBlank { it.id.toString() } }
        val incomesByMode = when (mode) {
            FilterMode.PERSONAL -> allIncomes.filter { !it.isShared && !it.isDeleted }
            FilterMode.HOUSEHOLD -> allIncomes.filter { it.isShared && !it.isDeleted }
            FilterMode.ALL -> allIncomes.filter { !it.isDeleted }
        }

        val includedIncomes = mutableListOf<Income>()
        for (income in incomesByMode) {
            if (income.isRecurring && income.dayOfMonth > 0) {
                for (offset in 0..1) {
                    val occCal = java.util.Calendar.getInstance().apply {
                        timeInMillis = start
                        add(java.util.Calendar.MONTH, offset)
                        val maxDay = getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
                        set(java.util.Calendar.DAY_OF_MONTH, kotlin.math.min(income.dayOfMonth, maxDay))
                        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                    }
                    val occMillis = occCal.timeInMillis
                    if (occMillis in start..end) {
                        val incomeStartCal = java.util.Calendar.getInstance().apply {
                            timeInMillis = income.createdAt
                            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                        }
                        if (occMillis >= incomeStartCal.timeInMillis && (income.endDate == null || occMillis < income.endDate)) {
                            includedIncomes.add(income)
                            break
                        }
                    }
                }
            } else {
                if (income.createdAt in start..end) includedIncomes.add(income)
            }
        }

        // 2. GİDERLER (Döneme ait ödenmiş ve ödenecek tüm giderler)
        // Özet ekranındaki (MonthlySummaryFragment) 'Kalan Bakiye' mantığı ile birebir uyumlu olmalı.
        // getPaymentsIncludingOverdueSync; hem bu dönemin giderlerini hem de geçmişten sarkan aktif (ödenmemiş) giderleri getirir.
        val rawPayments = appDb.paymentDao().getPaymentsIncludingOverdueSync(start, end)
            .distinctBy { it.remoteId.ifBlank { it.id.toString() } }
        
        // Özet ekranındaki gibi silinmemiş veya ödenmiş tüm kayıtları dahil et
        // KRİTİK: Sadece bütçe dönemi (paymentDate) içerisinde olan giderler hesaplanmalı.
        val filteredPayments = rawPayments.filter { p ->
            (!p.isDeleted || p.completionDate != null) && (p.paymentDate in start..end)
        }

        val paymentsByMode = when(mode) {
            FilterMode.PERSONAL -> filteredPayments.filter { !it.isShared }
            FilterMode.HOUSEHOLD -> filteredPayments.filter { it.isShared }
            FilterMode.ALL -> filteredPayments
        }

        val totalIncome = includedIncomes.sumOf { i ->
            val rate = if (i.currencyCode != "TRY") rates[i.currencyCode] ?: 1.0 else 1.0
            i.amount * rate
        }
        val totalExpense = paymentsByMode.sumOf { p ->
            val rate = if (p.currencyCode != "TRY") rates[p.currencyCode] ?: 1.0 else 1.0
            p.amount * rate
        }

        totalIncome - totalExpense
    }

    fun scanAndTransferPastBalances() {
        if (_exchangeRates.value.isNullOrEmpty()) return

        viewModelScope.launch {
            val settingsPrefs = getApplication<Application>().getSharedPreferences("Settings", Context.MODE_PRIVATE)
            val salaryDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)

            val nowCal = java.util.Calendar.getInstance()
            val currentPeriodStart = java.util.Calendar.getInstance().apply {
                if (get(java.util.Calendar.DAY_OF_MONTH) < salaryDay) {
                    add(java.util.Calendar.MONTH, -1)
                }
                set(java.util.Calendar.DAY_OF_MONTH, salaryDay)
                set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }

            // Mevcut ve geçmiş 2 ay (Toplam 3 dönem)
            for (i in 0..2) {
                val periodStartCal = currentPeriodStart.clone() as java.util.Calendar
                periodStartCal.add(java.util.Calendar.MONTH, -i)
                
                val startMillis = periodStartCal.timeInMillis
                
                val periodEndCal = periodStartCal.clone() as java.util.Calendar
                periodEndCal.add(java.util.Calendar.MONTH, 1)
                periodEndCal.add(java.util.Calendar.MILLISECOND, -1)
                val endMillis = periodEndCal.timeInMillis
                
                val sdfLabel = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale("tr", "TR"))
                val label = sdfLabel.format(periodStartCal.time)
                
                val balance = calculateBalanceForPeriod(startMillis, endMillis)
                tryAutoTransferFromMonthlyBalance(startMillis, endMillis, label, balance)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        repository.allVaultItems.removeObserver(vaultObserver)
    }
}
