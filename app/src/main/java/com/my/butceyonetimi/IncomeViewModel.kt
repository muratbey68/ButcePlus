package com.my.butceyonetimi

import android.content.Context
import android.graphics.Color
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.*
import kotlinx.coroutines.*
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject
import dagger.hilt.android.lifecycle.HiltViewModel

@HiltViewModel
class IncomeViewModel @Inject constructor(
    val repository: IncomeRepository,
    private val syncManager: SyncManager,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context
) : ViewModel() {

    private val _filterMode = MutableLiveData(FilterMode.ALL)
    val filterMode: LiveData<FilterMode> = _filterMode

    private val _isAdmin = MutableLiveData<Boolean>(false)
    val isAdmin: LiveData<Boolean> = _isAdmin

    val allIncomes: LiveData<List<Income>> = repository.allIncomes

    private val _monthRange = MutableLiveData<Pair<Long, Long>>()

    val monthFilteredIncomes: LiveData<List<Income>> = _monthRange.switchMap { range ->
        repository.getIncomesBetweenDates(range.first, range.second)
    }

    private val _exchangeRates = MutableLiveData<Map<String, Double>>(loadCachedRates())
    private val _selectedIds = MutableLiveData<Set<Int>>(emptySet())
    val selectedIds: LiveData<Set<Int>> = _selectedIds

    private val _isSelectionMode = MutableLiveData<Boolean>(false)
    val isSelectionMode: LiveData<Boolean> = _isSelectionMode

    private val _memberMap = MutableLiveData<Map<String, String>>(emptyMap())
    val memberMap: LiveData<Map<String, String>> = _memberMap

    private val _themeType = MutableLiveData<String>(Constants.THEME_LIGHT)
    val themeType: LiveData<String> = _themeType

    private var mappingJob: Job? = null

    fun setMemberMap(map: Map<String, String>) {
        _memberMap.value = map
    }

    fun setThemeType(type: String) {
        _themeType.value = type
    }

    companion object {
        private val trLocale = Locale("tr", "TR")
        private val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", trLocale)
        private val tryFormat = NumberFormat.getCurrencyInstance(trLocale).apply { 
            try { currency = java.util.Currency.getInstance("TRY") } catch (e: Exception) {}
        }
    }
    
    val incomeListItems: LiveData<List<IncomeListItem>> = MediatorLiveData<List<IncomeListItem>>().apply {
        var lastUpdateTask: Job? = null
        fun update() {
            val incomes = monthFilteredIncomes.value ?: return
            val rates = _exchangeRates.value ?: emptyMap()
            val selectedIds = _selectedIds.value ?: emptySet()
            val isSelectionMode = _isSelectionMode.value ?: false
            val members = _memberMap.value ?: emptyMap()
            val currentTheme = _themeType.value ?: Constants.THEME_LIGHT
            val mode = _filterMode.value ?: FilterMode.ALL
            val range = _monthRange.value ?: Pair(0L, Long.MAX_VALUE)
            val startMillis = range.first
            val endMillis = range.second

            lastUpdateTask?.cancel()
            lastUpdateTask = viewModelScope.launch(Dispatchers.Default) {
                delay(16)
                
                val filteredAndMapped = incomes.filter { income ->
                    // Önce filterMode (Bireysel/Ev halkı) filtresini uygula
                    val modeMatch = when (mode) {
                        FilterMode.PERSONAL -> !income.isShared
                        FilterMode.HOUSEHOLD -> income.isShared
                        FilterMode.ALL -> true
                    }
                    if (!modeMatch) return@filter false

                    if (income.isRecurring && income.dayOfMonth > 0) {
                        val monthKey = CategoryUtils.getMonthKey(startMillis)
                        if (income.excludedMonths.contains(monthKey)) {
                            return@filter false
                        }
                        // Tekrarlayan gelir bu ayın aralığına düşüyor mu?
                        val cal = Calendar.getInstance().apply { timeInMillis = startMillis }
                        val startMonth = cal.get(Calendar.MONTH)
                        val startYear = cal.get(Calendar.YEAR)
                        
                        var inRange = false
                        for (offset in 0..1) {
                            val occCal = Calendar.getInstance().apply {
                                set(Calendar.YEAR, startYear)
                                set(Calendar.MONTH, startMonth)
                                add(Calendar.MONTH, offset)
                                val maxDay = getActualMaximum(Calendar.DAY_OF_MONTH)
                                set(Calendar.DAY_OF_MONTH, minOf(income.dayOfMonth, maxDay))
                                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                            }
                            val occMillis = occCal.timeInMillis
                            if (occMillis in startMillis until (endMillis + 1)) {
                                // Saat farkından dolayı o gün eklenen gelirin kaçmaması için createdAt'in gününü baz al
                                val incomeStartCal = Calendar.getInstance().apply {
                                    timeInMillis = income.createdAt
                                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                                }
                                val started = occMillis >= incomeStartCal.timeInMillis
                                val notEnded = income.endDate?.let { occMillis < it } ?: true
                                if (started && notEnded) { inRange = true; break }
                            }
                        }
                        inRange
                    } else {
                        // Tek seferlik gelir bu ay mı oluşturuldu?
                        income.createdAt in startMillis until (endMillis + 1)
                    }
                }.map { income ->
                    mapToListItem(income, rates, members, selectedIds.contains(income.id), isSelectionMode, currentTheme, mode)
                }
                postValue(filteredAndMapped)
            }
        }
        addSource(monthFilteredIncomes) { update() }
        addSource(_exchangeRates) { update() }
        addSource(_selectedIds) { update() }
        addSource(_isSelectionMode) { update() }
        addSource(_memberMap) { update() }
        addSource(_themeType) { update() }
        addSource(_filterMode) { update() }
        addSource(_monthRange) { update() }
    }

    fun toggleSelection(id: Int) {
        val current = _selectedIds.value?.toMutableSet() ?: mutableSetOf()
        if (current.contains(id)) current.remove(id) else current.add(id)
        _selectedIds.value = current
        
        // Seçimler tamamen boşalsa dahi selection mode'u otomatik kapatmıyoruz.
        if (current.isNotEmpty()) {
            _isSelectionMode.value = true
        }
    }

    fun clearSelection() {
        _selectedIds.value = emptySet()
        _isSelectionMode.value = false
    }

    fun selectAll(filter: FilterMode = FilterMode.ALL) {
        val incomes = monthFilteredIncomes.value ?: return
        val filteredIds = incomes.filter { 
            when(filter) {
                FilterMode.PERSONAL -> !it.isShared
                FilterMode.HOUSEHOLD -> it.isShared
                FilterMode.ALL -> true
            }
        }.map { it.id }
        
        if (filteredIds.isEmpty()) return

        val current = _selectedIds.value?.toMutableSet() ?: mutableSetOf()
        val allFilteredSelected = filteredIds.all { current.contains(it) }

        if (allFilteredSelected) {
            current.removeAll(filteredIds.toSet())
        } else {
            current.addAll(filteredIds)
        }

        _selectedIds.value = current
        if (current.isNotEmpty()) {
            _isSelectionMode.value = true
        }
    }

    fun getSelectedIncomes(): List<Income> {
        val selectedIds = _selectedIds.value ?: emptySet()
        return monthFilteredIncomes.value?.filter { selectedIds.contains(it.id) } ?: emptyList()
    }

    private fun isDarkMode(): Boolean {
        return (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    private fun mapToListItem(
        income: Income,
        rates: Map<String, Double>,
        members: Map<String, String>,
        isSelected: Boolean,
        isSelectionMode: Boolean,
        themeType: String,
        mode: FilterMode
    ): IncomeListItem {
        val amountFormat = NumberFormat.getCurrencyInstance(trLocale)
        try { amountFormat.currency = java.util.Currency.getInstance(income.currencyCode) } catch (e: Exception) {}

        val amountText = amountFormat.format(income.amount)
        
        val nameText = if (mode == FilterMode.ALL) {
            if (income.isShared) "${income.name} (Aile Grubu)" else "${income.name} (Kişisel)"
        } else {
            income.name
        }
        
        var amountTryText: String? = null
        var amountTryVisibility = View.GONE
        if (income.currencyCode != "TRY" && rates.containsKey(income.currencyCode)) {
            val rate = rates[income.currencyCode] ?: 1.0
            val tryAmount = income.amount * rate
            amountTryText = "(≈ ${tryFormat.format(tryAmount)})"
            amountTryVisibility = View.VISIBLE
        }

        val categoryEmoji = when(income.category) {
            "Maaş" -> "\uD83D\uDCB0"
            "Kira" -> "\uD83C\uDFE0"
            "Ek Gelir" -> "\uD83D\uDCB8"
            else -> "\uD83D\uDCB5"
        }

        val categoryBgColor = when(income.category) {
            "Maaş" -> Color.parseColor("#4CAF50")
            "Kira" -> Color.parseColor("#2196F3")
            "Ek Gelir" -> Color.parseColor("#FF9800")
            else -> Color.parseColor("#009688")
        }

        val dateText = "Gelir Günü: Ayın ${income.dayOfMonth}. günü"
        val dateCreatorText = "Oluşturma Tarihi: ${dateTimeFormat.format(Date(income.createdAt))}"

        val currentUserId = syncManager.getUserId()
        val creatorName = if (income.createdBy == currentUserId) {
            members[currentUserId] ?: "Siz"
        } else if (!income.createdBy.isNullOrEmpty()) {
            members[income.createdBy] ?: "Bir Üye"
        } else {
            "Bilinmiyor"
        }

        val darkMode = isDarkMode()
        val isDarkTheme = UserColorManager.isDarkTheme(themeType, darkMode)

        val incomeGreen = Color.parseColor("#388E3C")
        val nameColor = if (isDarkTheme) Color.WHITE else Color.BLACK
        val amountColor = incomeGreen
        val dateColor = if (isDarkTheme) Color.parseColor("#BDBDBD") else Color.parseColor("#757575")
        val categoryTextColor = if (isDarkTheme) Color.parseColor("#BDBDBD") else Color.parseColor("#757575")
        
        val userBgColor = UserColorManager.getUserBackgroundColor(
            income.createdBy,
            darkMode,
            themeType
        )

        val cardBackgroundColor = if (isSelected) {
            val selectedOverlay = if (isDarkTheme) Color.parseColor("#4D3D3D3D") else Color.parseColor("#4DE3F2FD")
            ColorUtils.compositeColors(selectedOverlay, userBgColor)
        } else userBgColor

        return IncomeListItem(
            id = income.id,
            name = nameText,
            amountText = amountText,
            amountColor = amountColor,
            amountTryText = amountTryText,
            amountTryVisibility = amountTryVisibility,
            categoryText = "Gelir Türü: ${income.category}",
            categoryEmoji = categoryEmoji,
            categoryBgColor = categoryBgColor,
            dateText = dateText,
            dateCreatorText = dateCreatorText,
            dateCreatorVisibility = View.VISIBLE,
            createdByText = "Kaydeden: $creatorName",
            createdByVisibility = if (income.isShared) View.VISIBLE else View.GONE,
            nameColor = nameColor,
            dateColor = dateColor,
            categoryTextColor = categoryTextColor,
            cardBackgroundColor = cardBackgroundColor,
            isSelected = isSelected,
            isSelectionMode = isSelectionMode,
            income = income
        )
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

    val totalIncomeAmount: LiveData<Double> = MediatorLiveData<Double>().apply {
        fun update() {
            val incomes = monthFilteredIncomes.value ?: emptyList()
            val rates = _exchangeRates.value ?: emptyMap()
            val mode = _filterMode.value ?: FilterMode.ALL
            val range = _monthRange.value ?: Pair(0L, Long.MAX_VALUE)
            val startMillis = range.first
            val endMillis = range.second

            val filteredByMode = when (mode) {
                FilterMode.PERSONAL -> incomes.filter { !it.isShared }
                FilterMode.HOUSEHOLD -> incomes.filter { it.isShared }
                FilterMode.ALL -> incomes
            }

            val filteredByDate = filteredByMode.filter { income ->
                if (income.isRecurring && income.dayOfMonth > 0) {
                    val cal = Calendar.getInstance().apply { timeInMillis = startMillis }
                    val startMonth = cal.get(Calendar.MONTH)
                    val startYear = cal.get(Calendar.YEAR)
                    
                    var inRange = false
                    for (offset in 0..1) {
                        val occCal = Calendar.getInstance().apply {
                            set(Calendar.YEAR, startYear)
                            set(Calendar.MONTH, startMonth)
                            add(Calendar.MONTH, offset)
                            val maxDay = getActualMaximum(Calendar.DAY_OF_MONTH)
                            set(Calendar.DAY_OF_MONTH, minOf(income.dayOfMonth, maxDay))
                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        }
                        val occMillis = occCal.timeInMillis
                        if (occMillis in startMillis until (endMillis + 1)) {
                            // Saat farkından dolayı o gün eklenen gelirin kaçmaması için createdAt'in saatini sıfırla
                            val incomeStartCal = Calendar.getInstance().apply {
                                timeInMillis = income.createdAt
                                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                            }
                            val started = occMillis >= incomeStartCal.timeInMillis
                            val notEnded = income.endDate?.let { occMillis < it } ?: true
                            if (started && notEnded) { inRange = true; break }
                        }
                    }
                    inRange
                } else {
                    income.createdAt in startMillis until (endMillis + 1)
                }
            }

            postValue(filteredByDate.sumOf { income ->
                val rate = if (income.currencyCode == "TRY") 1.0 else rates[income.currencyCode] ?: 1.0
                income.amount * rate
            })
        }
        addSource(monthFilteredIncomes) { update() }
        addSource(_exchangeRates) { update() }
        addSource(_filterMode) { update() }
        addSource(_monthRange) { update() }
    }

    fun setFilterMode(mode: FilterMode) {
        _filterMode.value = mode
    }

    fun updateMonthRange(start: Long, end: Long) {
        _monthRange.value = Pair(start, end)
    }

    init {
        checkAdminStatus()
    }

    fun checkAdminStatus() {
        viewModelScope.launch {
            _isAdmin.value = syncManager.isAdmin()
        }
    }

    fun getIncomesBetweenDates(startDate: Long, endDate: Long): LiveData<List<Income>> {
        return repository.getIncomesBetweenDates(startDate, endDate)
    }

    suspend fun getIncomeByRemoteId(remoteId: String): Income? {
        return repository.getIncomeByRemoteId(remoteId)
    }

    suspend fun getAllIncomesRaw(): List<Income> {
        return repository.getAllIncomesRaw()
    }

    suspend fun getYearlyIncomes(year: Int, filterMode: FilterMode = FilterMode.ALL, preferredDay: Int = 1, rates: Map<String, Double> = emptyMap()): Map<Int, Double> = withContext(Dispatchers.IO) {
        val allIncomes = repository.getAllIncomesRaw().filter { i ->
            !i.isDeleted && when(filterMode) {
                FilterMode.PERSONAL -> !i.isShared
                FilterMode.HOUSEHOLD -> i.isShared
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

            val monthIncomes = computeIncludedIncomesForRange(allIncomes, startTime, endTime)
            if (monthIncomes.isNotEmpty()) {
                result[month] = monthIncomes.sumOf { income ->
                    val rate = if (income.currencyCode == "TRY") 1.0 else currentRates[income.currencyCode] ?: 1.0
                    income.amount * rate
                }
            }
        }
        result
    }

    suspend fun getYearlyCategoryIncomes(year: Int, filterMode: FilterMode = FilterMode.ALL, preferredDay: Int = 1, rates: Map<String, Double> = emptyMap()): Map<String, Double> = withContext(Dispatchers.IO) {
        val allIncomes = repository.getAllIncomesRaw().filter { i ->
            !i.isDeleted && when(filterMode) {
                FilterMode.PERSONAL -> !i.isShared
                FilterMode.HOUSEHOLD -> i.isShared
                FilterMode.ALL -> true
            }
        }
        val currentRates = if (rates.isNotEmpty()) rates else _exchangeRates.value ?: emptyMap()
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

        val allYearIncomes = mutableListOf<Income>()

        for (month in 0..11) {
            calendar.set(Calendar.YEAR, year)
            calendar.set(Calendar.MONTH, month)
            val maxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            calendar.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, maxDay))
            calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0)
            val startTime = calendar.timeInMillis
            
            if (startTime >= currentBudgetEndTime) break

            val nextCal = calendar.clone() as Calendar
            nextCal.add(Calendar.MONTH, 1)
            val nextMaxDay = nextCal.getActualMaximum(Calendar.DAY_OF_MONTH)
            nextCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, nextMaxDay))
            
            val endCal = nextCal.clone() as Calendar
            endCal.add(Calendar.DAY_OF_MONTH, -1)
            endCal.set(Calendar.HOUR_OF_DAY, 23); endCal.set(Calendar.MINUTE, 59); endCal.set(Calendar.SECOND, 59); endCal.set(Calendar.MILLISECOND, 999)
            
            val endTime = minOf(endCal.timeInMillis, currentBudgetEndTime - 1)

            val monthIncomes = computeIncludedIncomesForRange(allIncomes, startTime, endTime)
            allYearIncomes.addAll(monthIncomes)
        }

        allYearIncomes.groupBy { CategoryUtils.normalizeCategory(it.category) }
            .mapValues { entry ->
                entry.value.sumOf { income ->
                    val rate = if (income.currencyCode == "TRY") 1.0 else currentRates[income.currencyCode] ?: 1.0
                    income.amount * rate
                }
            }
    }

    private fun computeIncludedIncomesForRange(allIncomes: List<Income>, startMillis: Long, endMillis: Long): List<Income> {
        val startCal = Calendar.getInstance().apply { timeInMillis = startMillis }
        val included = mutableListOf<Income>()
        for (income in allIncomes) {
            if (income.isRecurring && income.dayOfMonth > 0) {
                var found = false
                for (offset in 0..1) {
                    val occCal = startCal.clone() as Calendar
                    occCal.add(Calendar.MONTH, offset)
                    val maxDay = occCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                    occCal.set(Calendar.DAY_OF_MONTH, minOf(income.dayOfMonth, maxDay))
                    occCal.set(Calendar.HOUR_OF_DAY, 0); occCal.set(Calendar.MINUTE, 0); occCal.set(Calendar.SECOND, 0); occCal.set(Calendar.MILLISECOND, 0)
                    val occMillis = occCal.timeInMillis
                    if (occMillis in startMillis..endMillis) {
                        val incomeStartCal = Calendar.getInstance().apply {
                            timeInMillis = income.createdAt
                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        }
                        val started = occMillis >= incomeStartCal.timeInMillis
                        val notEnded = income.endDate?.let { occMillis < it } ?: true
                        if (started && notEnded) { found = true; break }
                    }
                }
                if (found) included.add(income)
            } else {
                if (income.createdAt in startMillis..endMillis) included.add(income)
            }
        }
        return included
    }

    fun insert(income: Income) = viewModelScope.launch {
        repository.insert(income)
        SoundManager.playCashSound()
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun update(income: Income) = viewModelScope.launch {
        if (!canModify(income)) return@launch
        repository.update(income)
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun updateAll(incomes: List<Income>) = viewModelScope.launch {
        val modifiable = incomes.filter { canModify(it) }
        if (modifiable.isEmpty()) return@launch
        
        repository.updateAll(modifiable)
        syncManager.syncIncomesToCloud(modifiable)
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun delete(income: Income) = viewModelScope.launch {
        if (!canModify(income)) return@launch
        repository.delete(income)
        SoundManager.playDeleteSound()
        PaymentWidgetProvider.refreshWidget(context)
    }

    fun deletePermanently(income: Income) = viewModelScope.launch {
        if (!canModify(income)) return@launch
        repository.deletePermanently(income)
        SoundManager.playDeleteSound()
        syncManager.deleteIncomeFromCloud(income.remoteId)
        PaymentWidgetProvider.refreshWidget(context)
    }

    private fun canModify(income: Income): Boolean {
        val userId = syncManager.getUserId()
        val isAdminValue = _isAdmin.value ?: false
        return isAdminValue || income.createdBy == userId || income.isShared
    }
}
