package com.my.butceyonetimi

import androidx.lifecycle.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

enum class FilterMode {
    ALL, PERSONAL, HOUSEHOLD
}

@HiltViewModel
class PaymentViewModel @Inject constructor(
    private val repository: PaymentRepository,
    private val notificationHelper: NotificationHelper,
    private val syncManager: SyncManager,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _memberMap = MutableLiveData<Map<String, String>>(emptyMap())
    fun setMemberMap(map: Map<String, String>) {
        _memberMap.value = map
    }

    private val _filterMode = MutableLiveData(FilterMode.ALL)
    val filterMode: LiveData<FilterMode> = _filterMode

    private val _isAdmin = MutableLiveData<Boolean>(false)
    val isAdmin: LiveData<Boolean> = _isAdmin

    private val _selectedItems = MutableLiveData<Set<Int>>(emptySet())
    val selectedItems: LiveData<Set<Int>> = _selectedItems

    private val _isSelectionMode = MutableLiveData<Boolean>(false)
    val isSelectionMode: LiveData<Boolean> = _isSelectionMode
    private val _longPressedPaymentId = MutableLiveData<Int?>(null)

    private val _themeType = MutableLiveData<String>(Constants.THEME_LIGHT)
    val themeType: LiveData<String> = _themeType

    private val _searchQuery = MutableLiveData<String>("")
    val searchQuery: LiveData<String> = _searchQuery

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setThemeType(type: String) {
        _themeType.value = type
    }

    private var mappingJob: Job? = null

    private val _monthRange = MutableLiveData<Pair<Long, Long>>()
    val monthRange: LiveData<Pair<Long, Long>> = _monthRange

    private val _exchangeRates = MutableLiveData<Map<String, Double>>(loadCachedRates())

    private val _ticker = MutableLiveData<Long>(System.currentTimeMillis())

    val monthFilteredPayments: LiveData<List<Payment>> = _monthRange.switchMap { range ->
        _filterMode.switchMap { mode ->
            repository.getPaymentsIncludingOverdue(range.first, range.second).map { payments ->
                val distinct = payments.distinctBy { it.remoteId.ifBlank { it.id } }
                val m = mode ?: FilterMode.ALL
                when(m) {
                    FilterMode.PERSONAL -> distinct.filter { !it.isShared }
                    FilterMode.HOUSEHOLD -> distinct.filter { it.isShared }
                    FilterMode.ALL -> distinct
                }
            }
        }
    }

    init {
        checkAdminStatus()
        viewModelScope.launch {
            while (true) {
                delay(1000)
                _ticker.postValue(System.currentTimeMillis())
            }
        }
    }

    companion object {
        private val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("tr", "TR"))
        private val dateOnlyFormat = SimpleDateFormat("dd/MM/yyyy", Locale("tr", "TR"))
        private val currencyFormat = java.text.DecimalFormat("#,##0.00", java.text.DecimalFormatSymbols(Locale("tr", "TR")))
        private val installmentRegex = Regex(" \\(\\d+/\\d+\\)$")
        private val monthNameFormat = SimpleDateFormat("MMMM", Locale("tr", "TR"))
    }

    val activePaymentListItems: LiveData<List<ActivePaymentListItem>> = MediatorLiveData<List<ActivePaymentListItem>>().apply {
        var lastUpdateTask: Job? = null
        fun update() {
            val payments = monthFilteredPayments.value ?: return
            val rates = _exchangeRates.value ?: emptyMap()
            val mode = _filterMode.value ?: FilterMode.ALL
            val range = _monthRange.value
            val selected = _selectedItems.value ?: emptySet()
            val selectionMode = _isSelectionMode.value ?: false
            val longPressedId = _longPressedPaymentId.value
            val currentTime = System.currentTimeMillis()
            val isAdminValue = _isAdmin.value ?: false
            val currentUserId = syncManager.getUserId()
            val members = _memberMap.value ?: emptyMap()
            val theme = _themeType.value ?: Constants.THEME_LIGHT

            lastUpdateTask?.cancel()
            lastUpdateTask = viewModelScope.launch(Dispatchers.Default) {
                // UI donmalarını engellemek için kısa bir debounce eklenebilir
                delay(16)
                val preferredDay = context.getSharedPreferences("Settings", Context.MODE_PRIVATE).getInt(Constants.KEY_PREFERRED_DAY, 1)
                val items = payments.filter { it.isActive && it.completionDate == null }.map { payment ->
                    mapToListItem(
                        payment, rates, mode, range, selected.contains(payment.id),
                        selectionMode, longPressedId == payment.id, currentTime,
                        isAdminValue, currentUserId, members,
                        preferredDay, theme
                    )
                }
                postValue(items)
            }
        }
        addSource(monthFilteredPayments) { update() }
        addSource(_exchangeRates) { update() }
        addSource(_filterMode) { update() }
        addSource(_monthRange) { update() }
        addSource(_selectedItems) { update() }
        addSource(_isSelectionMode) { update() }
        addSource(_longPressedPaymentId) { update() }
        addSource(_isAdmin) { update() }
        addSource(_memberMap) { update() }
        addSource(_themeType) { update() }
    }

    private fun mapToListItem(
        payment: Payment,
        rates: Map<String, Double>,
        currentFilterMode: FilterMode,
        range: Pair<Long, Long>?,
        isSelected: Boolean,
        isSelectionMode: Boolean,
        isLongPressed: Boolean,
        currentTime: Long,
        isAdmin: Boolean,
        currentUserId: String?,
        memberMap: Map<String, String>,
        preferredDay: Int,
        themeType: String
    ): ActivePaymentListItem {
        val baseName = if (payment.isInstallment) payment.name.replace(installmentRegex, "").trim() else payment.name
        val nameText = if (payment.isInstallment) {
            val suffix = " (${payment.currentInstallment}/${payment.totalInstallments})"
            if (currentFilterMode == FilterMode.ALL) {
                if (payment.isShared) "$baseName$suffix (Aile Grubu)" else "$baseName$suffix (Kişisel)"
            } else "$baseName$suffix"
        } else {
            if (currentFilterMode == FilterMode.ALL) {
                if (payment.isShared) "${payment.name} (Aile Grubu)" else "${payment.name} (Kişisel)"
            } else payment.name
        }

        val paymentDateText = "Ödeme Tarihi: ${dateTimeFormat.format(Date(payment.paymentDate))}"
        
        var createdByText: String? = null
        var createdAtText: String? = null
        if (!payment.createdBy.isNullOrEmpty()) {
            val creatorName = memberMap[payment.createdBy] ?: "Bir Üye"
            createdByText = "Kaydeden: $creatorName"
            createdAtText = "Kaydetme Tarihi: ${dateTimeFormat.format(Date(payment.createdAt))}"
        }

        var reminderDateText: String? = null
        if (payment.reminderDaysBefore > 0 && payment.isActive) {
            val reminderTime = payment.paymentDate - java.util.concurrent.TimeUnit.DAYS.toMillis(payment.reminderDaysBefore.toLong())
            reminderDateText = "Hatırlatma: ${dateOnlyFormat.format(Date(reminderTime))}"
        }

        val categoryIcon = CategoryUtils.getCategoryIcon(payment.category, false)

        val symbol = when(payment.currencyCode) {
            "TRY" -> "₺"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            else -> "₺"
        }
        val originalAmountText = "${currencyFormat.format(payment.amount)} $symbol"

        var tryAmountText: String? = null
        if (payment.currencyCode != "TRY" && rates.containsKey(payment.currencyCode)) {
            val rate = rates[payment.currencyCode] ?: 1.0
            tryAmountText = "(≈ ${currencyFormat.format(payment.amount * rate)} ₺)"
        }

        var overdueFromPastText: String? = null
        if (range != null && payment.paymentDate < range.first && payment.isActive && !payment.isDeleted) {
            val cal = Calendar.getInstance().apply { timeInMillis = payment.paymentDate }
            val actualPayDay = minOf(preferredDay, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
            
            if (cal.get(Calendar.DAY_OF_MONTH) < actualPayDay) {
                cal.add(Calendar.MONTH, -1)
            }

            val monthName = monthNameFormat.format(cal.time)
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale("tr", "TR")) else it.toString() }
            overdueFromPastText = "$monthName ayı bütçesinden kalan ödemeler"
        }

        val (remainingTimeText, remainingTimeColor) = calculateRemainingTime(payment, currentTime)

        val canDelete = isAdmin || payment.createdBy == null || payment.createdBy == currentUserId || !payment.isShared

        val darkMode = isDarkMode()
        val isDarkTheme = UserColorManager.isDarkTheme(themeType, darkMode)

        val userBgColor = UserColorManager.getUserBackgroundColor(
            payment.createdBy,
            darkMode,
            themeType
        )

        val backgroundColor = if (isSelected) {
            val selectedOverlay = if (isDarkTheme) Color.parseColor("#4D3D3D3D") else Color.parseColor("#4DE3F2FD")
            ColorUtils.compositeColors(selectedOverlay, userBgColor)
        } else userBgColor

        val nameTextColor = if (isDarkTheme) {
            if (payment.isActive) Color.WHITE else Color.LTGRAY
        } else {
            if (payment.isActive) Color.BLACK else Color.GRAY
        }

        val itemAlpha = if (payment.isActive) 1.0f else 0.6f

        return ActivePaymentListItem(
            id = payment.id,
            remoteId = payment.remoteId,
            name = nameText,
            paymentDateText = paymentDateText,
            createdByText = createdByText,
            createdAtText = createdAtText,
            reminderDateText = reminderDateText,
            categoryIcon = categoryIcon,
            originalAmountText = originalAmountText,
            tryAmountText = tryAmountText,
            overdueFromPastText = overdueFromPastText,
            remainingTimeText = remainingTimeText,
            remainingTimeColor = remainingTimeColor,
            backgroundColor = backgroundColor,
            nameTextColor = nameTextColor,
            itemAlpha = itemAlpha,
            isSelectionMode = isSelectionMode,
            isSelected = isSelected,
            showActions = isLongPressed && !isSelectionMode,
            canDelete = canDelete,
            isShared = payment.isShared,
            isActive = payment.isActive,
            payment = payment
        )
    }

    private fun calculateRemainingTime(payment: Payment, currentTime: Long): Pair<String, Int> {
        if (!payment.isActive) return Pair("(Ödendi)", Color.GRAY)

        val diffMillis = payment.paymentDate - currentTime
        if (diffMillis <= 0) return Pair("Ödeme Durumu: Gecikti", Color.parseColor("#EF5350"))

        val days = java.util.concurrent.TimeUnit.MILLISECONDS.toDays(diffMillis)
        val hours = java.util.concurrent.TimeUnit.MILLISECONDS.toHours(diffMillis) % 24
        val minutes = java.util.concurrent.TimeUnit.MILLISECONDS.toMinutes(diffMillis) % 60
        val seconds = java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(diffMillis) % 60

        val text = when {
            days > 0 -> "$days gün kaldı"
            hours == 0L && minutes < 10L -> if (minutes > 0) "$minutes dk $seconds sn kaldı" else "$seconds sn kaldı"
            else -> buildString {
                if (hours > 0) append("$hours saat ")
                append("$minutes dk kaldı")
            }
        }

        val color = when {
            days < 1 -> Color.parseColor("#EF5350")
            days in 1..3 -> Color.parseColor("#FF9800")
            else -> if (isDarkMode()) Color.WHITE else Color.BLACK
        }

        return Pair("Ödemeye Kalan Süre: $text", color)
    }

    private fun isDarkMode(): Boolean {
        return (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    fun toggleSelection(id: Int) {
        val current = _selectedItems.value?.toMutableSet() ?: mutableSetOf()
        if (current.contains(id)) current.remove(id) else current.add(id)
        _selectedItems.value = current
        
        // Seçimler tamamen boşalsa dahi selection mode'u otomatik kapatmıyoruz.
        // Kullanıcı manuel olarak geri tuşu veya kapatma butonu ile çıkmalı.
        if (current.isNotEmpty()) {
            _isSelectionMode.value = true
            _longPressedPaymentId.value = null
        }
    }

    fun toggleSelectionForItems(ids: List<Int>) {
        val current = _selectedItems.value?.toMutableSet() ?: mutableSetOf()
        val allSelected = ids.all { current.contains(it) }
        
        if (allSelected) {
            current.removeAll(ids.toSet())
        } else {
            current.addAll(ids)
        }
        
        _selectedItems.value = current
        if (current.isNotEmpty()) {
            _isSelectionMode.value = true
            _longPressedPaymentId.value = null
        }
    }

    fun selectItems(ids: List<Int>) {
        val current = _selectedItems.value?.toMutableSet() ?: mutableSetOf()
        current.addAll(ids)
        _selectedItems.value = current
        _isSelectionMode.value = true
        _longPressedPaymentId.value = null
    }

    fun deselectItems(ids: List<Int>) {
        val current = _selectedItems.value?.toMutableSet() ?: mutableSetOf()
        current.removeAll(ids.toSet())
        _selectedItems.value = current
    }

    fun selectAll(filter: FilterMode = FilterMode.ALL) {
        val payments = monthFilteredPayments.value ?: return
        val filteredIds = payments.filter { 
            val matchesFilter = when(filter) {
                FilterMode.PERSONAL -> !it.isShared
                FilterMode.HOUSEHOLD -> it.isShared
                FilterMode.ALL -> true
            }
            matchesFilter && it.isActive && !it.isDeleted
        }.map { it.id }
        
        if (filteredIds.isEmpty()) return

        val current = _selectedItems.value?.toMutableSet() ?: mutableSetOf()
        val allFilteredSelected = filteredIds.all { current.contains(it) }

        if (allFilteredSelected) {
            current.removeAll(filteredIds.toSet())
        } else {
            current.addAll(filteredIds)
        }

        _selectedItems.value = current
        _isSelectionMode.value = current.isNotEmpty()
    }

    fun getSelectedPayments(): List<Payment> {
        val selectedIds = _selectedItems.value ?: emptySet()
        if (selectedIds.isEmpty()) return emptyList()
        // Use allPayments.value to get payments across all months if they are selected
        return allPayments.value?.filter { selectedIds.contains(it.id) } ?: emptyList()
    }

    fun clearSelection() {
        _selectedItems.value = emptySet()
        _isSelectionMode.value = false
        _longPressedPaymentId.value = null
    }

    fun setLongPressed(id: Int?) {
        _longPressedPaymentId.value = id
    }

    private fun loadCachedRates(): Map<String, Double> {
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val rates = mutableMapOf<String, Double>()
        
        val allPrefs = prefs.all
        allPrefs.forEach { (key, value) ->
            if (key.startsWith("rate_") && (value is Float || value is Double)) {
                val code = key.substringAfter("rate_")
                rates[code] = (value as? Number)?.toDouble() ?: 0.0
            }
        }

        // Geriye dönük uyumluluk
        if (!rates.containsKey("USD")) rates["USD"] = prefs.getFloat("rate_USD", 0f).toDouble().let { if (it == 0.0) 1.0 else it }
        if (!rates.containsKey("EUR")) rates["EUR"] = prefs.getFloat("rate_EUR", 0f).toDouble().let { if (it == 0.0) 1.0 else it }
        if (!rates.containsKey("GBP")) rates["GBP"] = prefs.getFloat("rate_GBP", 0f).toDouble().let { if (it == 0.0) 1.0 else it }

        return rates
    }

    fun setExchangeRates(rates: Map<String, Double>) {
        _exchangeRates.value = rates
    }

    val totalPendingAmount: LiveData<Double> = MediatorLiveData<Double>().apply {
        fun update() {
            val payments = monthFilteredPayments.value ?: emptyList()
            val rates = _exchangeRates.value ?: emptyMap()
            val mode = _filterMode.value ?: FilterMode.ALL
            val filtered = when (mode) {
                FilterMode.PERSONAL -> payments.filter { it.isActive && !it.isDeleted && !it.isShared }
                FilterMode.HOUSEHOLD -> payments.filter { it.isActive && !it.isDeleted && it.isShared }
                FilterMode.ALL -> payments.filter { it.isActive && !it.isDeleted }
            }

            value = filtered.sumOf { payment ->
                val rate = if (payment.currencyCode == "TRY") 1.0 else rates[payment.currencyCode] ?: 1.0
                payment.amount * rate
            }
        }

        addSource(monthFilteredPayments) { update() }
        addSource(_exchangeRates) { update() }
        addSource(_filterMode) { update() }
        addSource(_monthRange) { update() }
    }

    fun updateMonthRange(start: Long, end: Long) {
        _monthRange.value = Pair(start, end)
    }


    fun checkAdminStatus() {
        viewModelScope.launch {
            _isAdmin.value = syncManager.isAdmin()
        }
    }

    val allPayments: LiveData<List<Payment>> = repository.allPayments.map { payments ->
        payments.distinctBy { it.remoteId.ifBlank { it.id } }
    }

    val allSubscriptions: LiveData<List<Payment>> = repository.allSubscriptions.map { payments ->
        payments.distinctBy { it.remoteId.ifBlank { it.id } }
    }

    val allPastPayments: LiveData<List<Payment>> = repository.pastPayments.map { payments ->
        payments.distinctBy { it.remoteId.ifBlank { it.id } }
    }

    fun setFilterMode(mode: FilterMode) {
        _filterMode.value = mode
    }

    fun getPaymentsIncludingOverdue(startDate: Long, endDate: Long, mode: FilterMode): LiveData<List<Payment>> {
        return repository.getPaymentsIncludingOverdue(startDate, endDate).map { payments ->
            val distinct = payments.distinctBy { it.remoteId.ifBlank { it.id } }
            when(mode) {
                FilterMode.PERSONAL -> distinct.filter { !it.isShared }
                FilterMode.HOUSEHOLD -> distinct.filter { it.isShared }
                FilterMode.ALL -> distinct
            }
        }
    }

    fun getUpcomingPaymentsInRange(currentTime: Long, oneWeekLater: Long): LiveData<List<Payment>> {
        return repository.getUpcomingPayments(currentTime, oneWeekLater).map { payments ->
            payments.distinctBy { it.remoteId.ifBlank { it.id } }
        }
    }

    suspend fun getPaymentById(id: Int): Payment? {
        return repository.getPaymentById(id)
    }

    suspend fun getPaymentByRemoteId(remoteId: String): Payment? {
        return repository.getPaymentByRemoteId(remoteId)
    }

    suspend fun getAllPaymentsRaw(): List<Payment> {
        return repository.getAllPaymentsRaw()
    }

    suspend fun getYearlyExpenses(year: Int, filterMode: FilterMode = FilterMode.ALL, preferredDay: Int = 1, rates: Map<String, Double> = emptyMap()): Map<Int, Double> = withContext(Dispatchers.IO) {
        val allPayments = repository.getAllPaymentsRaw().filter { p ->
            (!p.isDeleted || p.completionDate != null) && when(filterMode) {
                FilterMode.PERSONAL -> !p.isShared
                FilterMode.HOUSEHOLD -> p.isShared
                FilterMode.ALL -> true
            }
        }
        val currentRates = if (rates.isNotEmpty()) rates else _exchangeRates.value ?: emptyMap()
        val result = mutableMapOf<Int, Double>()
        val calendar = Calendar.getInstance()
        
        val currentCal = Calendar.getInstance()
        val currentDay = currentCal.get(Calendar.DAY_OF_MONTH)
        if (currentDay < preferredDay) {
            currentCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        } else {
            currentCal.add(Calendar.MONTH, 1)
            currentCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        }
        currentCal.set(Calendar.HOUR_OF_DAY, 0); currentCal.set(Calendar.MINUTE, 0); currentCal.set(Calendar.SECOND, 0); currentCal.set(Calendar.MILLISECOND, 0)
        val currentBudgetEndTime = currentCal.timeInMillis

        for (month in 0..11) {
            calendar.set(Calendar.YEAR, year)
            calendar.set(Calendar.MONTH, month)
            val maxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            calendar.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, maxDay))
            calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0)
            val startTime = calendar.timeInMillis
            
            // Eğer ayın başlangıcı gelecek bir bütçe dönemine denk geliyorsa bu ayı ve sonrasını atla
            if (startTime >= currentBudgetEndTime) break

            val nextCal = calendar.clone() as Calendar
            nextCal.add(Calendar.MONTH, 1)
            val nextMaxDay = nextCal.getActualMaximum(Calendar.DAY_OF_MONTH)
            nextCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, nextMaxDay))
            
            val endCal = nextCal.clone() as Calendar
            endCal.add(Calendar.DAY_OF_MONTH, -1)
            endCal.set(Calendar.HOUR_OF_DAY, 23); endCal.set(Calendar.MINUTE, 59); endCal.set(Calendar.SECOND, 59); endCal.set(Calendar.MILLISECOND, 999)
            
            // EndTime'ı mevcut bütçe dönemi ile sınırla
            val endTime = minOf(endCal.timeInMillis, currentBudgetEndTime - 1)

            val monthPayments = allPayments.filter { it.paymentDate in startTime..endTime }
            if (monthPayments.isNotEmpty()) {
                result[month] = monthPayments.sumOf { payment ->
                    val rate = if (payment.currencyCode == "TRY") 1.0 else currentRates[payment.currencyCode] ?: 1.0
                    payment.amount * rate
                }
            }
        }
        result
    }

    suspend fun getYearlyCategoryExpenses(year: Int, filterMode: FilterMode = FilterMode.ALL, preferredDay: Int = 1, rates: Map<String, Double> = emptyMap()): Map<String, Double> = withContext(Dispatchers.IO) {
        val allPayments = repository.getAllPaymentsRaw().filter { p ->
            (!p.isDeleted || p.completionDate != null) && when(filterMode) {
                FilterMode.PERSONAL -> !p.isShared
                FilterMode.HOUSEHOLD -> p.isShared
                FilterMode.ALL -> true
            }
        }
        val currentRates = if (rates.isNotEmpty()) rates else _exchangeRates.value ?: emptyMap()
        val calendar = Calendar.getInstance()
        
        // Yılın başı
        calendar.set(Calendar.YEAR, year)
        calendar.set(Calendar.MONTH, 0)
        val startMaxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        calendar.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, startMaxDay))
        calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0)
        val yearStart = calendar.timeInMillis

        // Bir sonraki yılın başı (bütçe gününe göre)
        calendar.set(Calendar.YEAR, year + 1)
        calendar.set(Calendar.MONTH, 0)
        val endMaxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        calendar.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, endMaxDay))
        calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0)
        
        // Gelecek verileri engelle
        val currentCal = Calendar.getInstance()
        val currentDay = currentCal.get(Calendar.DAY_OF_MONTH)
        if (currentDay < preferredDay) {
            currentCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        } else {
            currentCal.add(Calendar.MONTH, 1)
            currentCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        }
        currentCal.set(Calendar.HOUR_OF_DAY, 0); currentCal.set(Calendar.MINUTE, 0); currentCal.set(Calendar.SECOND, 0); currentCal.set(Calendar.MILLISECOND, 0)
        val currentBudgetEndTime = currentCal.timeInMillis
        
        val yearEnd = minOf(calendar.timeInMillis, currentBudgetEndTime)

        allPayments.filter { it.paymentDate in yearStart until yearEnd }
            .groupBy { CategoryUtils.normalizeCategory(it.category) }
            .mapValues { entry ->
                entry.value.sumOf { payment ->
                    val rate = if (payment.currencyCode == "TRY") 1.0 else currentRates[payment.currencyCode] ?: 1.0
                    payment.amount * rate
                }
            }
    }

    suspend fun getOverduePayments(currentTime: Long): List<Payment> {
        return repository.getOverduePayments(currentTime)
    }

    suspend fun insertPayment(payment: Payment): Long {
        val id = repository.insert(payment)
        val insertedPayment = payment.copy(id = id.toInt())
        SoundManager.playCashSound()
        notificationHelper.scheduleNotification(insertedPayment)
        PaymentWidgetProvider.refreshWidget(context)
        return id
    }

    suspend fun insertPayments(payments: List<Payment>): List<Long> {
        val ids = repository.insertAll(payments)
        payments.forEachIndexed { index, payment ->
            val insertedPayment = payment.copy(id = ids[index].toInt())
            notificationHelper.scheduleNotification(insertedPayment)
        }
        SoundManager.playCashSound()
        PaymentWidgetProvider.refreshWidget(context)
        return ids
    }

    fun insert(payment: Payment) = viewModelScope.launch {
        val id = repository.insert(payment)
        val insertedPayment = payment.copy(id = id.toInt())
        SoundManager.playCashSound()
        notificationHelper.scheduleNotification(insertedPayment)
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun insertAndGetId(payment: Payment): LiveData<Long> {
        val result = MutableLiveData<Long>()
        viewModelScope.launch {
            val id = repository.insert(payment)
            SoundManager.playCashSound()
            PaymentWidgetProvider.refreshWidget(context)
            result.postValue(id)
        }
        return result
    }


    fun update(payment: Payment) = viewModelScope.launch {
        if (!canModify(payment)) return@launch
        repository.update(payment)
        SoundManager.playCashSound()
        notificationHelper.scheduleNotification(payment)
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun deleteByInstallmentGroupId(groupId: String) = viewModelScope.launch(Dispatchers.IO) {
        val payments = repository.getPaymentsByInstallmentGroupId(groupId)
        repository.deleteByInstallmentGroupId(groupId)
        payments.forEach { notificationHelper.cancelNotification(it) }
        SoundManager.playDeleteSound()
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun deleteGroupPermanently(groupId: String) = viewModelScope.launch(Dispatchers.IO) {
        val payments = repository.getPaymentsByInstallmentGroupId(groupId)
        repository.deleteGroupPermanently(groupId)
        payments.forEach { notificationHelper.cancelNotification(it) }
        SoundManager.playDeleteSound()
        PaymentWidgetProvider.refreshWidget(context)
    }

    suspend fun getPaymentsByInstallmentGroupId(groupId: String): List<Payment> {
        return repository.getPaymentsByInstallmentGroupId(groupId)
    }

    fun delete(payment: Payment) = viewModelScope.launch {
        if (!canModify(payment)) return@launch
        repository.delete(payment)
        notificationHelper.cancelNotification(payment)
        SoundManager.playDeleteSound()
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun deletePayments(payments: List<Payment>) = viewModelScope.launch {
        val modifiable = payments.filter { canModify(it) }
        if (modifiable.isEmpty()) return@launch
        
        modifiable.forEach { 
            repository.delete(it)
            notificationHelper.cancelNotification(it)
        }
        SoundManager.playDeleteSound()
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun deletePermanently(payment: Payment) = viewModelScope.launch {
        if (!canModify(payment)) return@launch
        repository.deletePermanently(payment)
        notificationHelper.cancelNotification(payment)
        SoundManager.playDeleteSound()
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun markPaymentsAsPaid(payments: List<Payment>) = viewModelScope.launch {
        val currentUserId = syncManager.getUserId()
        val currentTime = System.currentTimeMillis()
        
        val updatedPayments = payments.map { payment ->
            payment.copy(
                isActive = false,
                isDeleted = false,
                paidBy = currentUserId,
                completionDate = currentTime,
                updatedBy = currentUserId,
                updatedAt = currentTime
            )
        }
        
        // Update DB in batch
        repository.updateAll(updatedPayments)
        
        // Cancel notifications for paid payments
        updatedPayments.forEach { notificationHelper.cancelNotification(it) }
        
        // Sync to cloud in batch
        syncManager.syncPaymentsToCloud(updatedPayments)
        
        PaymentWidgetProvider.refreshWidget(context)
    }

    private fun canModify(payment: Payment): Boolean {
        val userId = syncManager.getUserId()
        val isAdminValue = _isAdmin.value ?: false
        
        // 1. Yönetici her türlü değişikliği yapabilir.
        // 2. Kaydı oluşturan kişi her türlü değişikliği yapabilir.
        // 3. Paylaşılan (isShared) bir kayıt ise, hane içindeki diğer üyeler de (örn. ödendi işaretleme için) yetkilidir.
        // 4. Kişisel bir kayıt ise sadece sahibi (createdBy == userId) yetkilidir.
        
        return isAdminValue || payment.createdBy == userId || payment.isShared
    }
}
