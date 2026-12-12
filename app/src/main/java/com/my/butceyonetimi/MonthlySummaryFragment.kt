// Tasarrufun rengini duruma g\u00f6re ayarla (Negatifse k\u00edrm\u00edz\u00ed, pozitifse ye\u015fil/normal)
package com.my.butceyonetimi

import android.annotation.SuppressLint
import android.util.Log
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.HapticFeedbackConstants
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.my.butceyonetimi.databinding.FragmentMonthlySummaryBinding
import com.my.butceyonetimi.databinding.RecyclerviewItemBinding
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.charts.PieChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.MarkerView
import com.github.mikephil.charting.formatter.ValueFormatter
import com.github.mikephil.charting.utils.MPPointF
import com.github.mikephil.charting.utils.Utils
import com.github.mikephil.charting.data.*
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.highlight.Highlight
import android.graphics.Canvas
import android.graphics.Paint
import com.github.mikephil.charting.animation.ChartAnimator
import com.github.mikephil.charting.renderer.BarChartRenderer
import com.github.mikephil.charting.utils.ViewPortHandler
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import com.github.mikephil.charting.listener.OnChartGestureListener
import com.github.mikephil.charting.listener.ChartTouchListener
import com.github.mikephil.charting.listener.ChartTouchListener.ChartGesture
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.github.mikephil.charting.animation.Easing
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import android.os.Handler
import android.os.Looper
import javax.inject.Inject
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import android.widget.NumberPicker
import androidx.appcompat.app.AlertDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.button.MaterialButton
import android.widget.ImageView
import com.google.firebase.auth.FirebaseAuth
import android.widget.EditText
import android.widget.Spinner
import android.widget.Button
import android.widget.ArrayAdapter
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import android.text.TextWatcher
import android.text.Editable
import android.content.res.ColorStateList
import android.widget.LinearLayout

@AndroidEntryPoint
class MonthlySummaryFragment : Fragment() {

    private var _binding: FragmentMonthlySummaryBinding? = null
    private val binding get() = _binding!!

    private val paymentViewModel: PaymentViewModel by viewModels()
    private val incomeViewModel: IncomeViewModel by viewModels()
    private val vaultViewModel: VaultViewModel by viewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()

    @Inject
    lateinit var syncManager: SyncManager

    private lateinit var bottomSheetBehavior: BottomSheetBehavior<View>
    private lateinit var detailAdapter: TransactionDetailAdapter
    private lateinit var legendAdapter: LegendAdapter
    private lateinit var pdfReportManager: PdfReportManager

    private var isShowingAllDetails = false
    private var currentDetailCategory: String? = null
    private var currentDetailIsIncome = false

    private val monthYearFormat = SimpleDateFormat("MMMM yyyy", Locale("tr"))
    private var allMonthlyPayments: List<Payment> = emptyList()
    private var allMonthlyIncomes: List<Income> = emptyList()

    private var expensePieChart: PieChart? = null
    private var incomePieChart: PieChart? = null
    private var expenseBarChart: BarChart? = null
    private var incomeBarChart: BarChart? = null

    private var currentPaymentsLiveData: LiveData<List<Payment>>? = null

    private val updateHandler = Handler(Looper.getMainLooper())
    private val updateRunnable = Runnable {
        performUpdateUI()
    }

    private var updateJob: Job? = null
    private var dataProcessingJob: Job? = null
    private var cachedChartColors: List<Int>? = null
    private var lastExpenseGroupsForPie: Map<String, Double>? = null
    private var lastIncomeGroupsForPie: Map<String, Double>? = null
    private var lastExpenseGroupsForBar: Map<String, Double>? = null
    private var lastIncomeGroupsForBar: Map<String, Double>? = null

    // Animation guard timestamps
    private var lastExpensePieAnimateAt: Long = 0L
    private var lastIncomePieAnimateAt: Long = 0L
    private var lastExpenseBarAnimateAt: Long = 0L
    private var lastIncomeBarAnimateAt: Long = 0L

    private var expenseChartStyle = "pie" // "pie" or "bar"
    private var incomeChartStyle = "pie"  // "pie" or "bar"
    private var lastHighlightedIndex = -1

    private var paymentsLoaded = false
    private var incomesLoaded = false
    
    private var pendingCategoryFilter: String? = null
    private var pendingCategoryIsIncome: Boolean = false

    private var downX = 0f
    private var downY = 0f
    private val SWIPE_THRESHOLD = 15f

    // Geri tuşunu yakalamak için callback oluşturuyoruz.
    private val backPressedCallback = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeBottomSheet()
        }
    }

    fun isBottomSheetOpen(): Boolean {
        return ::bottomSheetBehavior.isInitialized && bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN
    }

    fun closeBottomSheet() {
        if (::bottomSheetBehavior.isInitialized) {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }
    }

    fun setInitialCategoryType(categoryType: String?) {
        _binding?.let {
            val position = if (categoryType == "income") 1 else 0
            it.viewPagerCharts.currentItem = position
        }
    }

    fun setCustomPeriod(startTime: Long, endTime: Long) {
        if (startTime != 0L) {
            sharedViewModel.setSelectedMonth(startTime)
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        // Fragment gizlendiğinde veya görünür olduğunda callback durumunu güncelle
        if (hidden) {
            backPressedCallback.isEnabled = false
        } else {
            backPressedCallback.isEnabled = (bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN)
            // Geri dönüldüğünde grafikleri ve verileri tazele
            isFirstDataLoad = true
            updateUIForCurrentMonth()
        }
    }


    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMonthlySummaryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pdfReportManager = PdfReportManager(requireContext())

        // Lifecycle Owner ile geri tu\u015fu dinleyicisini Activity'ye ekliyoruz
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)

        setupFilterTabs()
        setupBottomSheet()
        setupLegendRecyclerView()
        setupViewPager()
        setupChartStyleToggle()
        setupListeners()

        // Consolidated observers to prevent redundant UI updates
        val uiUpdateTrigger = MediatorLiveData<Unit>()
        uiUpdateTrigger.addSource(sharedViewModel.dateRange) { range ->
            incomeViewModel.updateMonthRange(range.first, range.second + 1)
            uiUpdateTrigger.value = Unit
        }
        uiUpdateTrigger.addSource(paymentViewModel.filterMode) { uiUpdateTrigger.value = Unit }
        uiUpdateTrigger.addSource(incomeViewModel.monthFilteredIncomes) { uiUpdateTrigger.value = Unit }
        uiUpdateTrigger.addSource(sharedViewModel.exchangeRates) { uiUpdateTrigger.value = Unit }
        uiUpdateTrigger.addSource(sharedViewModel.householdId) {
            setupFilterTabs()
            uiUpdateTrigger.value = Unit
        }

        sharedViewModel.selectedMonth.observe(viewLifecycleOwner) { monthMillis ->
            binding.tvMonthName.text = monthYearFormat.format(Date(monthMillis))
        }

        uiUpdateTrigger.observe(viewLifecycleOwner) {
            updateUIForCurrentMonth()
        }

        sharedViewModel.memberMap.observe(viewLifecycleOwner) { map ->
            detailAdapter.setMemberMap(map)
        }

        playChartHintAnimation()

        val filterCategory = arguments?.getString("filter_category")
        val filterType = arguments?.getString("filter_type")
        val startTime = arguments?.getLong("start_time", 0L) ?: 0L

        if (startTime != 0L) {
            sharedViewModel.setSelectedMonth(startTime)
        }

        if (filterType != null) {
            setInitialCategoryType(filterType)
            if (filterCategory == null) {
                // If we only have type (from widget summary click), 
                // ensure we are on the right tab after a small delay to allow ViewPager to settle
                view.postDelayed({
                    if (isAdded) {
                        setInitialCategoryType(filterType)
                    }
                }, 300)
            }
        }

        if (filterCategory != null) {
            pendingCategoryFilter = filterCategory
            pendingCategoryIsIncome = filterType == "income"
            
            // Eğer veriler zaten hazırsa direkt göster
            if (allMonthlyPayments.isNotEmpty() || allMonthlyIncomes.isNotEmpty()) {
                showDetailsForCategory(filterCategory, pendingCategoryIsIncome)
                pendingCategoryFilter = null
            }
        }

        // Ay/Yıl yazısına tıklanınca ay/yıl seçim dialogunu aç
        binding.tvMonthName.setOnClickListener {
            val currentMonth = Calendar.getInstance().apply { 
                timeInMillis = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis() 
            }
            showMonthYearPickerDialog(currentMonth) {
                sharedViewModel.setSelectedMonth(currentMonth.timeInMillis)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        detailAdapter.startTimer()
        // Geri tuşu callback'ini BottomSheet durumuna göre senkronize et - Küçük bir gecikmeyle emin oluyoruz
        Handler(Looper.getMainLooper()).postDelayed({
            if (_binding != null && ::bottomSheetBehavior.isInitialized) {
                backPressedCallback.isEnabled = (bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN)
            }
        }, 100)

        // Fragment'a her dönüldüğünde verileri ve grafikleri animasyonlu tazele
        isFirstDataLoad = true
        updateUIForCurrentMonth()

        val householdId = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(Constants.KEY_HOUSEHOLD_ID, null)
        if (!householdId.isNullOrEmpty()) {
            val totalTab = binding.tabLayoutFilter.getTabAt(2)
            totalTab?.select()
            paymentViewModel.setFilterMode(FilterMode.ALL)
        }
    }

    override fun onPause() {
        super.onPause()
        detailAdapter.stopTimer()
    }

    private fun setupFilterTabs() {
        val householdId = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(Constants.KEY_HOUSEHOLD_ID, null)

        if (!householdId.isNullOrEmpty()) {
            binding.tabLayoutFilter.visibility = View.VISIBLE
            binding.tabLayoutFilter.clearOnTabSelectedListeners()
            binding.tabLayoutFilter.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab?) {
                    val mode = when(tab?.position) {
                        0 -> FilterMode.PERSONAL
                        1 -> FilterMode.HOUSEHOLD
                        2 -> FilterMode.ALL
                        else -> FilterMode.PERSONAL
                    }
                    paymentViewModel.setFilterMode(mode)
                }
                override fun onTabUnselected(tab: TabLayout.Tab?) {}
                override fun onTabReselected(tab: TabLayout.Tab?) {}
            })

            val totalTab = binding.tabLayoutFilter.getTabAt(2)
            totalTab?.select()
            paymentViewModel.setFilterMode(FilterMode.ALL)
        } else {
            binding.tabLayoutFilter.visibility = View.GONE
            paymentViewModel.setFilterMode(FilterMode.PERSONAL)
        }
    }

    private fun setupViewPager() {
        binding.viewPagerCharts.adapter = ChartPagerAdapter()
        binding.viewPagerCharts.offscreenPageLimit = 1

        binding.viewPagerCharts.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                lastHighlightedIndex = -1
                if (position == 0) {
                    binding.toggleChartType.check(R.id.btn_expense_chart)
                    binding.tvChartTitle.text = "Gider Da\u011f\u0131l\u0131m\u0131"
                } else {
                    binding.toggleChartType.check(R.id.btn_income_chart)
                    binding.tvChartTitle.text = "Gelir Da\u011f\u0131l\u0131m\u0131"
                }
                
                val data = processedSummaryData
                if (data != null) {
                    updateLegendWithGroups(if (position == 0) data.expenseGroups else data.incomeGroups)
                    
                    // Her sayfa değişiminde grafikleri animasyonlu şekilde tekrar yükle
                    if (position == 0) {
                        populatePieChartWithGroups(expensePieChart, data.expenseGroups, true, forceAnimate = true)
                        populateBarChartWithGroups(expenseBarChart, data.expenseGroups, true, forceAnimate = true)
                    } else {
                        populatePieChartWithGroups(incomePieChart, data.incomeGroups, false, forceAnimate = true)
                        populateBarChartWithGroups(incomeBarChart, data.incomeGroups, false, forceAnimate = true)
                    }
                } else {
                    legendAdapter.setData(emptyList())
                }
                updateChartVisibility(position)
                updateChartStyleIcons()
            }
        })

        binding.toggleChartType.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (isChecked) {
                when (checkedId) {
                    R.id.btn_expense_chart -> binding.viewPagerCharts.currentItem = 0
                    R.id.btn_income_chart -> binding.viewPagerCharts.currentItem = 1
                }
            }
        }
    }

    private fun playChartHintAnimation() {
        viewLifecycleOwner.lifecycleScope.launch {
            delay(2000)
            if (_binding != null) {
                binding.viewPagerCharts.setCurrentItem(1, true)
                delay(2000)
                if (_binding != null) {
                    binding.viewPagerCharts.setCurrentItem(0, true)
                }
            }
        }
    }

    private fun setupLegendRecyclerView() {
        binding.rvChartLegend.layoutManager = LinearLayoutManager(requireContext())
        legendAdapter = LegendAdapter()
        binding.rvChartLegend.adapter = legendAdapter
    }

    private fun setupBottomSheet() {
        val bottomSheet = binding.bottomSheet
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN

        // BottomSheet durumuna göre geri tuşu callback'ini aktifleştir/kapat
        bottomSheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                backPressedCallback.isEnabled = (newState != BottomSheetBehavior.STATE_HIDDEN)
            }
            override fun onSlide(bottomSheet: View, slideOffset: Float) {}
        })

        binding.rvDetails.layoutManager = LinearLayoutManager(requireContext())
        detailAdapter = TransactionDetailAdapter(sharedViewModel, viewLifecycleOwner) { item ->
            showItemDetail(item)
        }
        binding.rvDetails.adapter = detailAdapter
    }

    private fun setupListeners() {
        binding.btnPrevMonth.setOnClickListener {
            sharedViewModel.navigateMonth(-1)
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }
        binding.btnNextMonth.setOnClickListener {
            sharedViewModel.navigateMonth(1)
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }

        binding.btnShowDetails.setOnClickListener {
            showAllDetails()
        }

        binding.btnGenerateReport.setOnClickListener {
            val currentMode = paymentViewModel.filterMode.value ?: FilterMode.PERSONAL
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val householdName = sharedViewModel.householdName.value ?: "Bireysel"

            pdfReportManager.generateMonthlyReport(
                monthYear = binding.tvMonthName.text.toString(),
                reportTimeMillis = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis(),
                totalIncome = binding.tvTotalIncome.text.toString(),
                totalExpense = binding.tvTotalAmount.text.toString(),
                balance = binding.tvRemainingBalance.text.toString(),
                payments = allMonthlyPayments,
                incomes = allMonthlyIncomes,
                filterMode = currentMode,
                members = memberMap,
                householdName = householdName,
                customFileName = null,
                vehiclePlate = null,
                vehiclePlatesMap = null,
                vehicleIdMap = null
            )
        }
    }

    private fun showAllDetails() {
        isShowingAllDetails = true
        currentDetailCategory = null
        val monthMillis = sharedViewModel.selectedMonth.value ?: System.currentTimeMillis()
        binding.tvDetailTitle.text = "${monthYearFormat.format(Date(monthMillis))} - Tüm İşlemler"
        val mode = paymentViewModel.filterMode.value ?: FilterMode.PERSONAL
        detailAdapter.setPayments(allMonthlyPayments, allMonthlyIncomes, mode)


        val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
        val totalIncome = allMonthlyIncomes.sumOf { income ->
            val rate = if (income.currencyCode != "TRY" && rates.containsKey(income.currencyCode)) rates[income.currencyCode] ?: 1.0 else 1.0
            income.amount * rate
        }
        val totalExpense = allMonthlyPayments.sumOf { payment ->
            val rate = if (payment.currencyCode != "TRY" && rates.containsKey(payment.currencyCode)) rates[payment.currencyCode] ?: 1.0 else 1.0
            payment.amount * rate
        }

        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }

        binding.tvDetailAmount.text = "Gelir: ${currencyFormat.format(totalIncome)} ₺\nGider: ${currencyFormat.format(totalExpense)} ₺"

        val isSystemDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val themeType = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT)
        val isDark = UserColorManager.isDarkTheme(themeType, isSystemDark)
        binding.tvDetailAmount.setTextColor(if (isDark) Color.WHITE else Color.BLACK)

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun updateUIForCurrentMonth() {
        // Her zaman gecikmeli çalıştırarak birden fazla tetiklemeyi tek seferde birleştiriyoruz (lag önleme)
        updateHandler.removeCallbacks(updateRunnable)
        updateHandler.postDelayed(updateRunnable, 100)
    }

    private fun showLoadingState() {
        if (_binding == null) return
        // "... ₺" yerine "0,00 ₺" göstererek veya değerleri koruyarak görsel sıçramayı önlüyoruz
        if (binding.tvTotalIncome.text.isEmpty() || binding.tvTotalIncome.text == "... ₺") {
            binding.tvTotalIncome.text = "0,00 ₺"
            binding.tvTotalAmount.text = "0,00 ₺"
            binding.tvRemainingBalance.text = "0,00 ₺"
            binding.tvTotalPaid.text = "0,00 ₺"
            binding.tvTotalUnpaid.text = "0,00 ₺"
        }
        binding.btnShowDetails.isEnabled = false
        binding.btnGenerateReport.isEnabled = false
    }

    private var processedSummaryData: SummaryData? = null
    private var isFirstDataLoad = true
    private var lastProcessedPayments: List<Payment>? = null
    private var lastProcessedIncomes: List<Income>? = null
    private var lastProcessedRates: Map<String, Double>? = null

    data class SummaryData(
        val totalIncome: Double,
        val totalPayment: Double,
        val totalPaid: Double,
        val totalUnpaid: Double,
        val balance: Double,
        val expenseGroups: Map<String, Double>,
        val incomeGroups: Map<String, Double>
    )

    private fun performUpdateUI() {
        if (!isAdded) return
        
        val range = sharedViewModel.dateRange.value ?: return
        val startMillis = range.first
        val endMillis = range.second

        val incomes = incomeViewModel.monthFilteredIncomes.value ?: incomeViewModel.allIncomes.value
        if (incomes == null) {
            paymentsLoaded = false
            incomesLoaded = false
            return
        }

        val mode = paymentViewModel.filterMode.value ?: FilterMode.PERSONAL

        updateJob?.cancel()
        updateJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Default) {
            // Duplicate önleme: Sync sırasında oluşan çift kayıtları remoteId üzerinden tekleştir
            val uniqueIncomes = incomes.distinctBy { it.remoteId.ifBlank { it.id.toString() } }
            
            // Mode'a göre gelirleri filtrele
            val incomesByMode = when (mode) {
                FilterMode.PERSONAL -> uniqueIncomes.filter { !it.isShared && !it.isDeleted }
                FilterMode.HOUSEHOLD -> uniqueIncomes.filter { it.isShared && !it.isDeleted }
                FilterMode.ALL -> uniqueIncomes.filter { !it.isDeleted }
            }

            // Gelirleri döneme göre seç
            val includedIncomes = mutableListOf<Income>()
            for (income in incomesByMode) {
                if (income.isRecurring && income.dayOfMonth > 0) {
                    val cal = Calendar.getInstance().apply { timeInMillis = startMillis }
                    val startMonth = cal.get(Calendar.MONTH)
                    val startYear = cal.get(Calendar.YEAR)
                    
                    var included = false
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
                            val incomeStartCal = Calendar.getInstance().apply {
                                timeInMillis = income.createdAt
                                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                            }
                            val started = occMillis >= incomeStartCal.timeInMillis
                            val notEnded = income.endDate?.let { occMillis < it } ?: true
                            if (started && notEnded) { included = true; break }
                        }
                    }
                    if (included) includedIncomes.add(income)
                } else {
                    if (income.createdAt in startMillis until (endMillis + 1)) includedIncomes.add(income)
                }
            }

            // Ödemeleri getir (LiveData'dan değil, direkt repository/viewModel üzerinden suspend fonksiyon olsa daha iyi olurdu ama mevcut yapıya sadık kalalım)
            // ViewModel'deki LiveData'yı observe ettiğimiz için, buradaki hesaplamayı o observe içinde de yapabiliriz.
            // Ama performUpdateUI hem gelir hem ödeme için tetikleniyor.

            withContext(Dispatchers.Main) {
                allMonthlyIncomes = includedIncomes
                incomesLoaded = true
                paymentsLoaded = false

                currentPaymentsLiveData?.removeObservers(viewLifecycleOwner)
                currentPaymentsLiveData = paymentViewModel.getPaymentsIncludingOverdue(startMillis, endMillis, mode)
                
                currentPaymentsLiveData?.observe(viewLifecycleOwner) { rawPayments ->
                    // Duplicate önleme: Sync sırasında oluşan çift kayıtları remoteId üzerinden tekleştir
                    val uniquePayments = rawPayments.distinctBy { it.remoteId.ifBlank { it.id.toString() } }
                    processAndDisplayData(uniquePayments, includedIncomes)
                }
            }
        }
    }

    private fun processAndDisplayData(payments: List<Payment>, incomes: List<Income>) {
        val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
        
        // Debug logging to help trace past-month calculations
        try {
            val tag = "MonthlySummary"
            Log.d(tag, "processAndDisplayData: payments=${payments.size}, incomes=${incomes.size}, rates=${rates.size}")
            if (payments.isNotEmpty()) {
                Log.d(tag, "Payments details: ${payments.joinToString(separator = " | ") { p -> "id=${p.id},amt=${p.amount},curr=${p.currencyCode},isActive=${p.isActive},isDeleted=${p.isDeleted},paymentDate=${p.paymentDate},completion=${p.completionDate}" }}")
            }
            if (incomes.isNotEmpty()) {
                Log.d(tag, "Incomes details: ${incomes.joinToString(separator = " | ") { i -> "id=${i.id},amt=${i.amount},curr=${i.currencyCode},createdAt=${i.createdAt},rec=${i.isRecurring}" }}")
            }
        } catch (e: Exception) {
            // ignore logging errors
        }
        // Veri değişmediyse işlem yapma (Sonsuz döngüyü engeller)
        // Ancak ilk yüklemede (onResume sonrası) UI'ın güncellendiğinden emin olmalıyız
        if (!isFirstDataLoad && lastProcessedPayments == payments && lastProcessedIncomes == incomes && lastProcessedRates == rates) {
            return
        }
        lastProcessedPayments = payments
        lastProcessedIncomes = incomes
        lastProcessedRates = rates

        dataProcessingJob?.cancel()
        dataProcessingJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Default) {
            val range = sharedViewModel.dateRange.value
            val startMillis = range?.first ?: 0L
            val endMillis = range?.second ?: Long.MAX_VALUE

            if (incomes.isEmpty() && payments.isEmpty()) {
                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    allMonthlyPayments = emptyList()
                    allMonthlyIncomes = emptyList()
                    processedSummaryData = SummaryData(0.0, 0.0, 0.0, 0.0, 0.0, emptyMap(), emptyMap())
                    updateTotalDisplayWithData(processedSummaryData!!)
                    updateChartsWithData(processedSummaryData!!)
                    binding.btnShowDetails.isEnabled = false
                    binding.btnGenerateReport.isEnabled = false
                    paymentsLoaded = true
                }
                return@launch
            }

            // Özet hesaplamasına dahil edilecek ödemeler:
            // 1. Silinmemiş tüm aktif kayıtlar
            // 2. Silinmiş olsa bile bir ödeme tarihine (completionDate) sahip olanlar (Abonelik geçmişi vb.)
            // KRİTİK: Sadece bütçe dönemi (paymentDate) içerisinde olan giderler hesaplanmalı.
            // Geçmişten sarkan (Overdue) ama bu aya ait olmayan giderler bütçeyi saptırmamalı.
            val activePayments = payments.filter { p ->
                (!p.isDeleted || p.completionDate != null) && (p.paymentDate in startMillis..endMillis)
            }

            val totalPayment = activePayments.sumOf { p ->
                val rate = if (p.currencyCode != "TRY") rates[p.currencyCode] ?: 1.0 else 1.0
                p.amount * rate
            }
            val totalIncome = incomes.sumOf { i ->
                val rate = if (i.currencyCode != "TRY") rates[i.currencyCode] ?: 1.0 else 1.0
                i.amount * rate
            }
            // \u00d6denen giderler: completionDate set edilenler VEYA pasif olanlar (Aktif olanlar silinmemi\u015f olmal\u0131)
            val totalPaid = activePayments.filter { p -> p.completionDate != null || !p.isActive }.sumOf { p ->
                val rate = if (p.currencyCode != "TRY") rates[p.currencyCode] ?: 1.0 else 1.0
                p.amount * rate
            }
            // \u00d6denecek giderler: completionDate NULL ve hala aktif
            val totalUnpaid = activePayments.filter { p -> p.completionDate == null && p.isActive }.sumOf { p ->
                val rate = if (p.currencyCode != "TRY") rates[p.currencyCode] ?: 1.0 else 1.0
                p.amount * rate
            }

            val expenseGroups = activePayments.groupBy { CategoryUtils.normalizeCategory(it.category) }.mapValues { entry ->
                entry.value.sumOf { p -> (if (p.currencyCode != "TRY") rates[p.currencyCode] ?: 1.0 else 1.0) * p.amount }
            }
            val incomeGroups = incomes.groupBy { CategoryUtils.normalizeCategory(it.category) }.mapValues { entry ->
                entry.value.sumOf { i -> (if (i.currencyCode != "TRY") rates[i.currencyCode] ?: 1.0 else 1.0) * i.amount }
            }

            val data = SummaryData(
                totalIncome = totalIncome,
                totalPayment = totalPayment,
                totalPaid = totalPaid,
                totalUnpaid = totalUnpaid,
                balance = totalIncome - totalPayment,
                expenseGroups = expenseGroups,
                incomeGroups = incomeGroups
            )

            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                allMonthlyPayments = activePayments
                allMonthlyIncomes = incomes
                paymentsLoaded = true
                incomesLoaded = true
                processedSummaryData = data
                
                updateTotalDisplayWithData(data)

                // BottomSheet içeriğini tazele (Eğer açıksa)
                if (isBottomSheetOpen()) {
                    if (isShowingAllDetails) {
                        showAllDetails()
                    } else if (currentDetailCategory != null) {
                        showDetailsForCategory(currentDetailCategory!!, currentDetailIsIncome)
                    }
                }

                // Özet ekranındaki bakiyeyi Kasa'ya otomatik aktar (Birebir eşitleme)
                val range = sharedViewModel.dateRange.value
                if (range != null) {
                    val cal = Calendar.getInstance().apply { timeInMillis = range.first }
                    val sdfLabel = SimpleDateFormat("MMMM yyyy", Locale("tr", "TR"))
                    val label = sdfLabel.format(cal.time)

                    // Aktarım için bakiye: Özet ekranında hesaplanan Net Bakiye ile birebir aynı olmalı.
                    // data.balance = totalIncome - totalPayment (totalPayment içinde ödenmiş ve bekleyen tüm aktif giderler var)
                    val transferBalance = data.balance

                    vaultViewModel.tryAutoTransferFromMonthlyBalance(
                        periodMonthMillis = range.first,
                        periodEndMillis = range.second,
                        periodLabel = label,
                        remainingBalance = transferBalance
                    )
                }

                // Sadece veri olduğunda ve ilk yüklemede animasyon yap
                val shouldAnimate = isFirstDataLoad && (data.totalIncome > 0.1 || data.totalPayment > 0.1)
                updateChartsWithData(data, forceAnimate = shouldAnimate)
                isFirstDataLoad = false
                
                binding.btnShowDetails.isEnabled = (payments.isNotEmpty() || incomes.isNotEmpty())
                binding.btnGenerateReport.isEnabled = payments.isNotEmpty()

                pendingCategoryFilter?.let { category ->
                    showDetailsForCategory(category, pendingCategoryIsIncome)
                    pendingCategoryFilter = null
                }
            }
        }
    }

    private fun updateTotalDisplayWithData(data: SummaryData) {
        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }

        binding.tvTotalIncome.text = "${currencyFormat.format(data.totalIncome)} ₺"
        binding.tvTotalAmount.text = "${currencyFormat.format(data.totalPayment)} ₺"
        binding.tvRemainingBalance.text = "${currencyFormat.format(data.balance)} ₺"
        binding.tvTotalPaid.text = "${currencyFormat.format(data.totalPaid)} ₺"
        binding.tvTotalUnpaid.text = "${currencyFormat.format(data.totalUnpaid)} ₺"

        val isSystemDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val themeType = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT)
        val isDarkTheme = UserColorManager.isDarkTheme(themeType, isSystemDark)

        val incomeGreen = when {
            themeType == Constants.THEME_YELLOW_DARK -> Color.parseColor("#388E3C")
            isDarkTheme -> Color.parseColor("#388E3C")
            else -> Color.parseColor("#388E3C")
        }

        binding.tvTotalIncome.setTextColor(incomeGreen)

        if (data.balance < 0) {
            // Negatif bakiye için tüm temalarda (dark / yellow dark dahil) aynı kırmızı tonu kullan
            binding.tvRemainingBalance.setTextColor(Color.parseColor("#EF5350"))
        } else {
            binding.tvRemainingBalance.setTextColor(incomeGreen)
        }
    }

    private fun updateCharts() {
        processedSummaryData?.let {
            updateChartsWithData(it)
        }
    }

    private fun updateChartsWithData(data: SummaryData, forceAnimate: Boolean = false) {
        populatePieChartWithGroups(expensePieChart, data.expenseGroups, true, forceAnimate)
        populatePieChartWithGroups(incomePieChart, data.incomeGroups, false, forceAnimate)
        populateBarChartWithGroups(expenseBarChart, data.expenseGroups, true, forceAnimate)
        populateBarChartWithGroups(incomeBarChart, data.incomeGroups, false, forceAnimate)
        if (_binding != null) {
            updateLegendWithGroups(if (binding.viewPagerCharts.currentItem == 0) data.expenseGroups else data.incomeGroups)
        }
    }

    private fun updateLegendWithGroups(groupedByCategory: Map<String, Double>) {
        val isSystemDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val themeType = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT)
        val isDark = UserColorManager.isDarkTheme(themeType, isSystemDark)

        if (groupedByCategory.isEmpty()) {
            legendAdapter.setData(emptyList(), isDark)
            return
        }

        val totalAmount = groupedByCategory.values.sum()
        val colors = getChartColors()
        val legendItems = ArrayList<LegendItem>()
        var index = 0
        for ((category, amount) in groupedByCategory) {
            val color = colors[index % colors.size]
            val percentage = if (totalAmount > 0) (amount / totalAmount * 100).toFloat() else 0f
            legendItems.add(LegendItem(category, "(%.1f%%)".format(percentage), color))
            index++
        }
        legendAdapter.setData(legendItems, isDark)
    }

    private fun populatePieChartWithGroups(chart: PieChart?, groupedByCategory: Map<String, Double>, isExpense: Boolean, forceAnimate: Boolean = false) {
        if (chart == null || _binding == null) return

        val oldGroups = if (isExpense) lastExpenseGroupsForPie else lastIncomeGroupsForPie
        val hasChanged = oldGroups != groupedByCategory
        if (isExpense) lastExpenseGroupsForPie = groupedByCategory else lastIncomeGroupsForPie = groupedByCategory

        if (groupedByCategory.isEmpty()) {
            val textNoData = if (isExpense) "Bu ay için ödeme kaydı bulunamadı." else "Bu ay için gelir kaydı bulunamadı."
            chart.clear()
            chart.setNoDataText(textNoData)
            return
        }

        if (hasChanged || chart.data == null) {
            val entries = groupedByCategory.map { PieEntry(it.value.toFloat(), it.key) }
            val dataSet = PieDataSet(entries, "").apply {
                this.colors = getChartColors()
                setDrawValues(false)
                sliceSpace = 2f
            }
            chart.data = PieData(dataSet)
        }
        
        val isCurrentPage = if (isExpense) binding.viewPagerCharts.currentItem == 0 else binding.viewPagerCharts.currentItem == 1

        // SADECE forceAnimate (sayfa değişimi veya ilk giriş) veya veri GERÇEKTEN değiştiğinde animasyon yap
        if (isCurrentPage && (forceAnimate || hasChanged)) {
            chart.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            chart.animateY(1000, Easing.EaseInOutQuad) // Başta yavaş, sonra hızlanan efekt
        } else {
            chart.invalidate()
        }
    }

    private fun populateBarChartWithGroups(chart: BarChart?, groupedByCategory: Map<String, Double>, isExpense: Boolean, forceAnimate: Boolean = false) {
        if (chart == null || _binding == null) return

        val oldGroups = if (isExpense) lastExpenseGroupsForBar else lastIncomeGroupsForBar
        val hasChanged = oldGroups != groupedByCategory
        if (isExpense) lastExpenseGroupsForBar = groupedByCategory else lastIncomeGroupsForBar = groupedByCategory

        if (groupedByCategory.isEmpty()) {
            val textNoData = if (isExpense) "Bu ay için ödeme kaydı bulunamadı." else "Bu ay için gelir kaydı bulunamadı."
            chart.clear()
            chart.setNoDataText(textNoData)
            return
        }

        if (hasChanged || chart.data == null) {
            val colors = getChartColors()
            val entries = ArrayList<BarEntry>()
            val labels = ArrayList<String>()
            var index = 0
            for ((category, amount) in groupedByCategory) {
                entries.add(BarEntry(index.toFloat(), amount.toFloat()))
                labels.add(category)
                index++
            }

            val dataSet = BarDataSet(entries, "").apply {
                this.colors = colors
                setDrawValues(true)
                val typedValue = android.util.TypedValue()
                requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
                valueTextColor = typedValue.data
                valueTextSize = 10f
                valueFormatter = object : ValueFormatter() {
                    private val trLocale = Locale("tr", "TR")
                    private val format = NumberFormat.getCurrencyInstance(trLocale).apply {
                        minimumFractionDigits = 0
                        maximumFractionDigits = 0
                    }
                    override fun getFormattedValue(value: Float): String {
                        if (value == 0f) return ""
                        return format.format(value.toDouble())
                    }
                    override fun getBarLabel(barEntry: BarEntry?): String {
                        return if (barEntry != null) getFormattedValue(barEntry.y) else ""
                    }
                }
            }

            chart.data = BarData(dataSet).apply {
                barWidth = 0.5f
                setValueTextSize(10f)
            }
            chart.xAxis.valueFormatter = IndexAxisValueFormatter(labels)
            chart.xAxis.labelCount = labels.size
            
            chart.setFitBars(true)
        }

        val isCurrentPage = if (isExpense) binding.viewPagerCharts.currentItem == 0 else binding.viewPagerCharts.currentItem == 1

        if (isCurrentPage && (forceAnimate || hasChanged)) {
            chart.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            chart.animateY(1000, Easing.EaseInOutQuad)
        } else {
            chart.invalidate()
        }
    }


    private fun getChartColors(): List<Int> {
        cachedChartColors?.let { return it }
        val colors = listOf(
            ContextCompat.getColor(requireContext(), R.color.primary),
            Color.parseColor("#FF7043"), Color.parseColor("#26A69A"),
            Color.parseColor("#5C6BC0"), Color.parseColor("#EC407A"),
            Color.parseColor("#FFEE58"), Color.parseColor("#8D6E63"),
            Color.parseColor("#78909C"), Color.parseColor("#FFCA28"),
            Color.parseColor("#9CCC65"), Color.parseColor("#26C6DA"),
            Color.parseColor("#BDBDBD")
        )
        cachedChartColors = colors
        return colors
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun stylePieChart(chart: PieChart) {
        val labelColor = if (isDarkMode()) Color.WHITE else Color.BLACK
        chart.description.isEnabled = false
        chart.legend.isEnabled = false
        chart.isDrawHoleEnabled = true
        chart.setHoleColor(Color.TRANSPARENT)
        chart.setEntryLabelColor(labelColor)
        chart.setEntryLabelTextSize(11f)
        chart.setNoDataText("") // İlk açılışta boş görünsün
        chart.setNoDataTextColor(ContextCompat.getColor(requireContext(), R.color.primary))
        chart.isHapticFeedbackEnabled = true // Titreşimi etkinleştir
        chart.setTouchEnabled(true)
        chart.setUsePercentValues(false)
        chart.holeRadius = 45f
        chart.transparentCircleRadius = 50f

        chart.setOnTouchListener { v, event ->
            val pieChart = v as PieChart

            if (event.action == MotionEvent.ACTION_DOWN) {
                downX = event.x
                downY = event.y

                // Görsel ve titreşim geri bildirimi
                v.alpha = 0.5f
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

                val centerX = pieChart.width / 2f
                val centerY = pieChart.height / 2f
                val distance = kotlin.math.hypot((event.x - centerX).toDouble(), (event.y - centerY).toDouble()).toFloat()

                // Kapsama alan\u0131n\u0131 %30 daha geni\u015fletiyoruz, b\u00f6ylece grafi\u011fe d\u0131\u015ftan dokunsa bile \u00e7evirebilir.
                val effectiveRadius = pieChart.radius * 1.3f

                if (distance > effectiveRadius) {
                    // Dokunulan nokta baya\u011f\u0131 d\u0131\u015fta, ViewPager kayd\u0131rmas\u0131na izin ver
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    pieChart.isRotationEnabled = false
                    return@setOnTouchListener false
                } else {
                    // \u0130\u00e7eride veya yak\u0131n\u0131nda, \u00e7evirme a\u00eç\u0131k olsun ve ebeveyn scroll etmesin
                    pieChart.isRotationEnabled = true
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
            }

            when (event.action) {
                MotionEvent.ACTION_MOVE -> {
                    // E\u011fer rotasyon izni ald\u0131ysak, parmak grafi\u011fin d\u0131\u015f\u0131na ta\u015fsa bile ebeveynin (ViewPager) \u00e7almas\u0131na izin verme
                    if (pieChart.isRotationEnabled) {
                        v.parent.requestDisallowInterceptTouchEvent(true)
                    } else {
                        v.parent.requestDisallowInterceptTouchEvent(false)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1.0f
                    pieChart.highlightValues(null)
                    val upX = event.x
                    val upY = event.y
                    // Sadece küçük bir dokunuş (tap) ise detayları göster
                    if (event.action == MotionEvent.ACTION_UP && kotlin.math.abs(upX - downX) < SWIPE_THRESHOLD && kotlin.math.abs(upY - downY) < SWIPE_THRESHOLD) {
                        val h = pieChart.getHighlightByTouchPoint(upX, upY)
                        if (h != null) {
                            val e = pieChart.data?.getEntryForHighlight(h)
                            if (e is PieEntry) {
                                val isIncome = binding.viewPagerCharts.currentItem == 1
                                showDetailsForCategory(e.label, isIncome)
                            }
                        }
                    }
                    pieChart.highlightValues(null)
                }
            }
            false
        }

        chart.setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
            override fun onValueSelected(e: Entry?, h: Highlight?) {
                // Seçim artık OnTouchListener ACTION_UP içinde yönetiliyor.
            } override fun onNothingSelected() {}
        })
    }

    private fun setupChartStyleToggle() {
        binding.btnChartPie.setOnClickListener {
            val position = binding.viewPagerCharts.currentItem
            if (position == 0) expenseChartStyle = "pie" else incomeChartStyle = "pie"
            updateChartVisibility(position)
            updateChartStyleIcons()
        }

        binding.btnChartBar.setOnClickListener {
            val position = binding.viewPagerCharts.currentItem
            if (position == 0) expenseChartStyle = "bar" else incomeChartStyle = "bar"
            updateChartVisibility(position)
            updateChartStyleIcons()
        }

        updateChartStyleIcons()
    }

    private fun updateChartVisibility(position: Int) {
        val style = if (position == 0) expenseChartStyle else incomeChartStyle
        if (position == 0) {
            expensePieChart?.visibility = if (style == "pie") View.VISIBLE else View.GONE
            expenseBarChart?.visibility = if (style == "bar") View.VISIBLE else View.GONE
        } else {
            incomePieChart?.visibility = if (style == "pie") View.VISIBLE else View.GONE
            incomeBarChart?.visibility = if (style == "bar") View.VISIBLE else View.GONE
        }
    }

    private fun updateChartStyleIcons() {
        val position = binding.viewPagerCharts.currentItem
        val style = if (position == 0) expenseChartStyle else incomeChartStyle

        val primaryColor = ContextCompat.getColor(requireContext(), R.color.primary)
        val selectedBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 8f * resources.displayMetrics.density
            setColor(Color.argb(40, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)))
            setStroke((1 * resources.displayMetrics.density).toInt(), primaryColor)
        }

        if (style == "pie") {
            binding.btnChartPie.background = selectedBg
            binding.btnChartPie.alpha = 1.0f
            binding.btnChartBar.setBackgroundResource(0)
            binding.btnChartBar.alpha = 0.4f
        } else {
            binding.btnChartBar.background = selectedBg
            binding.btnChartBar.alpha = 1.0f
            binding.btnChartPie.setBackgroundResource(0)
            binding.btnChartPie.alpha = 0.4f
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun styleBarChart(chart: BarChart) {
        val labelColor = if (isDarkMode()) Color.WHITE else Color.BLACK
        chart.description.isEnabled = false
        chart.legend.isEnabled = false
        chart.setNoDataText("") // İlk açılışta boş görünsün
        chart.setNoDataTextColor(ContextCompat.getColor(requireContext(), R.color.primary))
        chart.isHapticFeedbackEnabled = true
        chart.setFitBars(true)
        chart.setDrawGridBackground(false)
        chart.setDrawValueAboveBar(true)
        chart.setExtraTopOffset(60f)
        chart.extraBottomOffset = 25f
        chart.setExtraOffsets(5f, 60f, 5f, 25f)
        chart.setPinchZoom(false)
        chart.setScaleEnabled(false)
        chart.isDragEnabled = false

        // Marker ekle
        chart.marker = CustomChartMarker(requireContext())

        // Rotated values ayarları
        chart.renderer = RotatedBarValueRenderer(chart, chart.animator, chart.viewPortHandler)

        chart.xAxis.apply {
            position = XAxis.XAxisPosition.BOTTOM
            setDrawGridLines(false)
            granularity = 1f
            textColor = labelColor
            textSize = 8f
            labelRotationAngle = 0f
            yOffset = 10f // Yazıların alt kısmının kesilmemesi için biraz boşluk bırakıldı
        }
        chart.axisLeft.isEnabled = false
        chart.axisRight.isEnabled = false

        chart.onChartGestureListener = object : OnChartGestureListener {
            override fun onChartGestureStart(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
                me?.let {
                    val h = chart.getHighlightByTouchPoint(it.x, it.y)
                    if (h != null) {
                        chart.highlightValue(h, true)
                        // updateChartSelection(chart, h.x.toInt()) // OnValueSelected içinde yapılacak
                    }
                }
            }

            override fun onChartGestureEnd(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
                // Dokunma bittiğinde hemen temizle
                chart.highlightValues(null)
                updateChartSelection(chart, -1)
            }
            
            override fun onChartLongPressed(me: MotionEvent?) {}
            override fun onChartDoubleTapped(me: MotionEvent?) {}
            override fun onChartSingleTapped(me: MotionEvent?) {}
            override fun onChartFling(me1: MotionEvent?, me2: MotionEvent?, velocityX: Float, velocityY: Float) {}
            override fun onChartScale(me: MotionEvent?, scaleX: Float, scaleY: Float) {}
            override fun onChartTranslate(me: MotionEvent?, dX: Float, dY: Float) {}
        }

        // Dokunma: Sadece kısa dokunma (tıklama) ise grafik etkileşimini al,
        // aşağı/yukarı kaydırma ise parent'a (NestedScrollView) bırak
        chart.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    
                    // Dokunduğumuz anda highlight ve görsel seçimi tetikle
                    val h = chart.getHighlightByTouchPoint(event.x, event.y)
                    if (h != null) {
                        chart.highlightValue(h, true)
                        updateChartSelection(chart, h.x.toInt())
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = Math.abs(event.x - downX)
                    val dy = Math.abs(event.y - downY)
                    // Dikey hareket yataydan büyükse kaydırma, parent'a bırak
                    if (dy > dx && dy > SWIPE_THRESHOLD) {
                        v.parent.requestDisallowInterceptTouchEvent(false)
                    } else {
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        
                        // Parmağı sürüklerken de anlık highlight ve görsel seçimi güncelle
                        val h = chart.getHighlightByTouchPoint(event.x, event.y)
                        if (h != null) {
                            chart.highlightValue(h, true)
                            updateChartSelection(chart, h.x.toInt())
                        } else {
                            chart.highlightValues(null)
                            updateChartSelection(chart, -1)
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.action == MotionEvent.ACTION_UP) {
                        val dx = Math.abs(event.x - downX)
                        val dy = Math.abs(event.y - downY)
                        // Sadece küçük bir dokunuş (tap) ise detayları göster
                        if (dx < SWIPE_THRESHOLD && dy < SWIPE_THRESHOLD) {
                            val h = chart.getHighlightByTouchPoint(event.x, event.y)
                            if (h != null) {
                                val e = chart.data?.getEntryForHighlight(h)
                                if (e is BarEntry) {
                                    val isIncome = binding.viewPagerCharts.currentItem == 1
                                    val formatter = chart.xAxis.valueFormatter
                                    if (formatter != null) {
                                        val category = formatter.getFormattedValue(e.x)
                                        showDetailsForCategory(category, isIncome)
                                    }
                                }
                            }
                        }
                    }
                    chart.highlightValues(null)
                    // Marker'ı anında gizlemek için chart'a tekrar çizim yaptırıyoruz
                    chart.invalidate()
                    updateChartSelection(chart, -1)
                    v.parent.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }

        chart.setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
            override fun onValueSelected(e: Entry?, h: Highlight?) {
                // Seçim artık OnTouchListener ACTION_UP içinde yönetiliyor.
                // Burada sadece görsel geri bildirimi koruyoruz.
            }
            override fun onNothingSelected() {
                updateChartSelection(chart, -1)
            }
        })
    }


    fun showDetailsForCategory(category: String, isIncome: Boolean) {
        isShowingAllDetails = false
        currentDetailCategory = category
        currentDetailIsIncome = isIncome
        val mode = paymentViewModel.filterMode.value ?: FilterMode.PERSONAL
        binding.tvDetailTitle.text = "$category - Detaylar"

        if (isIncome) {
            val filteredIncomes = allMonthlyIncomes.filter {
                val normalizedCat = CategoryUtils.normalizeCategory(it.category)
                normalizedCat == category
            }
            detailAdapter.setPayments(emptyList<Payment>(), filteredIncomes, mode)
            updateDetailAmount(filteredIncomes)
        } else {
            val filteredPayments = allMonthlyPayments.filter {
                val normalizedCat = CategoryUtils.normalizeCategory(it.category)
                normalizedCat == category
            }
            detailAdapter.setPayments(filteredPayments, emptyList<Income>(), mode)
            updateDetailAmount(filteredPayments)
        }

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun updateDetailAmount(items: List<Any>) {
        val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
        val total = items.sumOf { item ->
            val amountRaw = if (item is Payment) item.amount else (item as Income).amount
            val currencyCode = if (item is Payment) item.currencyCode else (item as Income).currencyCode
            val rate = if (currencyCode != "TRY" && rates.containsKey(currencyCode)) rates[currencyCode] ?: 1.0 else 1.0
            amountRaw * rate
        }

        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        binding.tvDetailAmount.text = "Toplam: ${currencyFormat.format(total)} ₺"

        val isSystemDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val themeType = requireActivity().getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT)
        val isDark = UserColorManager.isDarkTheme(themeType, isSystemDark)
        binding.tvDetailAmount.setTextColor(if (isDark) Color.WHITE else Color.BLACK)

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun showItemDetail(item: Any) {
        if (item is Payment) {
            showPaymentDetail(item)
        } else if (item is Income) {
            showIncomeDetail(item)
        }
    }

    private fun showPaymentDetail(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val currentUserId = sharedViewModel.getCurrentUser()?.uid
        val isAdmin = sharedViewModel.isAdmin.value ?: false
        val canModify = isAdmin || payment.createdBy == null || payment.createdBy == currentUserId || payment.isShared

        // Detayları Doldur
        dialogView.findViewById<TextView>(R.id.tv_detail_name).text = payment.name
        val displayCategory = CategoryUtils.normalizeCategory(payment.category)
        dialogView.findViewById<TextView>(R.id.tv_detail_category).text = displayCategory
        
        val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
        val cvCategoryIcon = dialogView.findViewById<MaterialCardView>(R.id.cv_category_icon)
        
        tvCategoryIcon.text = CategoryUtils.getCategoryIcon(payment.category, false)
        cvCategoryIcon.setCardBackgroundColor(CategoryUtils.getCategoryColor(payment.category, false))
        
        val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        try { amountFormat.currency = java.util.Currency.getInstance(payment.currencyCode) } catch (e: Exception) {}
        val prefixView = dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix)
        if (prefixView != null) prefixView.text = "Gider Tutarı: "
        val tvDetailAmount = dialogView.findViewById<TextView>(R.id.tv_detail_amount)
        if (tvDetailAmount != null) tvDetailAmount.text = amountFormat.format(payment.amount)
        val layoutDetailAmount = dialogView.findViewById<View>(R.id.layout_detail_amount) ?: tvDetailAmount
        layoutDetailAmount?.setOnClickListener {
            val amountText = tvDetailAmount?.text?.toString() ?: ""
            val cleanAmountText = amountText.replace(Regex("[^0-9,.\\-]"), "").trim()
            if (cleanAmountText.isNotEmpty()) {
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("Tutar", cleanAmountText)
                clipboard.setPrimaryClip(clip)
                requireContext().showCustomToast("Tutar panoya kopyalandı: $cleanAmountText")
            }
        }
        
        val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
        if (tvAmountTry != null) {
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            if (payment.currencyCode != "TRY" && rates.containsKey(payment.currencyCode)) {
                val rate = rates[payment.currencyCode] ?: 1.0
                val expectedTRY = payment.amount * rate
                val tryFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                try { tryFormat.currency = java.util.Currency.getInstance("TRY") } catch(e:Exception){}
                tvAmountTry.text = "(≈ ${tryFormat.format(expectedTRY)})"
                tvAmountTry.visibility = View.VISIBLE
            } else {
                tvAmountTry.visibility = View.GONE
            }
        }
        
        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Gider Tarihi: " + dateFormat.format(Date(payment.paymentDate))

        val tvReminder = dialogView.findViewById<TextView>(R.id.tv_detail_reminder)
        if (payment.reminderDaysBefore > 0) {
            tvReminder.text = "Hatırlatma: ${payment.reminderDaysBefore} gün önce"
            tvReminder.visibility = View.VISIBLE
        } else {
            tvReminder.visibility = View.GONE
        }

        if (!payment.createdBy.isNullOrEmpty()) {
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val creatorName = memberMap[payment.createdBy] ?: sharedViewModel.getCreatorName(payment.createdBy!!) ?: "Bir Üye"
            dialogView.findViewById<TextView>(R.id.tv_detail_creator).text = "Kaydeden: $creatorName"
            dialogView.findViewById<TextView>(R.id.tv_detail_created_at).text = "Kaydetme Tarihi: ${dateFormat.format(Date(payment.createdAt))}"

            dialogView.findViewById<View>(R.id.layout_detail_creator).visibility = View.VISIBLE
            dialogView.findViewById<View>(R.id.layout_detail_created_at).visibility = View.VISIBLE
            dialogView.findViewById<View>(R.id.divider_creator).visibility = View.VISIBLE
            
            // Eğer ödeyen bilgisi de varsa araya divider'ı göster
            if (!payment.paidBy.isNullOrEmpty()) {
                dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.VISIBLE
            } else {
                dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.GONE
            }
        } else {
            dialogView.findViewById<View>(R.id.layout_detail_creator).visibility = View.GONE
            dialogView.findViewById<View>(R.id.layout_detail_created_at).visibility = View.GONE
            dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.GONE
        }

        val layoutPayer = dialogView.findViewById<View>(R.id.layout_detail_payer)
        val tvPaidBy = dialogView.findViewById<TextView>(R.id.tv_detail_paid_by)
        val tvCompletionDate = dialogView.findViewById<TextView>(R.id.tv_detail_completion_date)

        if (!payment.paidBy.isNullOrEmpty()) {
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val payerName = memberMap[payment.paidBy] ?: sharedViewModel.getCreatorName(payment.paidBy!!) ?: "Bir Üye"
            tvPaidBy.text = "Ödeyen: $payerName"
            
            payment.completionDate?.let { date ->
                tvCompletionDate.text = "Ödeme Tarihi: ${dateFormat.format(Date(date))}"
                tvCompletionDate.visibility = View.VISIBLE
            }
            layoutPayer.visibility = View.VISIBLE
        } else {
            layoutPayer.visibility = View.GONE
        }



        val layoutAdminActions = dialogView.findViewById<View>(R.id.layout_admin_actions)
        if (canModify) {
            layoutAdminActions.visibility = View.VISIBLE
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_edit).setOnClickListener {
                dialog.dismiss()
                showPaymentEditDialog(payment)
            }
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_delete).setOnClickListener {
                dialog.dismiss()
                showPaymentDeleteConfirmation(payment)
            }
        } else {
            layoutAdminActions.visibility = View.GONE
        }

        val btnMarkPaid = dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid)
        if (payment.isActive) {
            btnMarkPaid.visibility = View.VISIBLE
            btnMarkPaid.setOnClickListener {
                dialog.dismiss()
                markPaymentAsPaid(payment)
            }
        } else {
            btnMarkPaid.visibility = View.GONE
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_detail_close).setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun markPaymentAsPaid(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Ödendi Olarak İşaretle"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "'${payment.name}' gider kaydı ödendi olarak işaretlenecektir. Onaylıyor musunuz?"

        val iconView = dialogView.findViewById<ImageView>(R.id.iv_confirm_icon)
        iconView.setImageResource(R.drawable.ic_paid_modern)
        iconView.setColorFilter(Color.parseColor("#4CAF50"))
        dialogView.findViewById<MaterialCardView>(R.id.cv_icon_container).setCardBackgroundColor(Color.parseColor("#E8F5E9"))

        val btnYes = dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes)
        btnYes.text = "Evet, Onaylıyorum"
        btnYes.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        btnYes.setOnClickListener {
            val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
            val currentTime = System.currentTimeMillis()
            paymentViewModel.update(
                payment.copy(
                    isActive = false,
                    isDeleted = false,
                    paidBy = currentUserId,
                    completionDate = currentTime,
                    updatedBy = currentUserId,
                    updatedAt = currentTime
                )
            )
            viewLifecycleOwner.lifecycleScope.launch { 
                val updatedPayment = payment.copy(
                    isActive = false,
                    isDeleted = false,
                    paidBy = currentUserId,
                    completionDate = currentTime,
                    updatedBy = currentUserId,
                    updatedAt = currentTime
                )
                syncManager.syncLocalToCloud(updatedPayment) 
            }
            requireContext().showCustomToast("Gider ödendi olarak işaretlendi.", R.drawable.uygulama_logosu)
            dialog.dismiss()
            updateUIForCurrentMonth()
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showPaymentDeleteConfirmation(payment: Payment) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "'${payment.name}' gider kaydını silmek istediğinizden emin misiniz?"
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).setOnClickListener {
            paymentViewModel.deletePermanently(payment)
            viewLifecycleOwner.lifecycleScope.launch { syncManager.deleteFromCloud(payment.remoteId) }
            requireContext().showCustomToast("Gider kaydı silindi.", R.drawable.uygulama_logosu)
            dialog.dismiss()
            updateUIForCurrentMonth()
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showPaymentEditDialog(payment: Payment) {
        val context = requireContext()
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_payment, null)
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        applyAmountFormatting(etAmount)
        
        val spinnerCategory = dialogView.findViewById<Spinner>(R.id.spinner_payment_category)
        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        
        spinnerCategory.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.CATEGORIES_LIST)
        spinnerCategory.setSelection(Constants.CATEGORIES_LIST.indexOf(payment.category).coerceAtLeast(0))
        
        spinnerCurrency.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)
        spinnerCurrency.setSelection(Constants.CURRENCIES_LIST.indexOf(payment.currencyCode).coerceAtLeast(0))
        
        etName.setText(if (payment.isInstallment) payment.name.replace(Regex(" \\(\\d+/\\d+\\)$"), "").trim() else payment.name)
        val trSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
        val initFormat = DecimalFormat("0.##", trSymbols)
        etAmount.setText(initFormat.format(payment.amount))

        // Yetki Kontrolü: Bireysel kullanıcı veya Aile Grubu Yöneticisi ise tarih değiştirebilir
        val householdId = sharedViewModel.householdId.value
        val isAdmin = sharedViewModel.isAdmin.value ?: false
        val canEditDate = householdId == null || isAdmin

        val cardTiming = dialogView.findViewById<View>(R.id.card_timing)
        val tvSelectedDate = dialogView.findViewById<TextView>(R.id.tv_selected_date)
        val btnDate = dialogView.findViewById<Button>(R.id.btn_select_date)
        val btnTime = dialogView.findViewById<Button>(R.id.btn_select_time)

        val tempCalendar = Calendar.getInstance().apply { timeInMillis = payment.paymentDate }
        val format = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        tvSelectedDate?.text = format.format(tempCalendar.time)

        if (canEditDate) {
            cardTiming?.visibility = View.VISIBLE
            btnDate?.setOnClickListener {
                showWheelDatePickerDialog(tempCalendar) {
                    tvSelectedDate?.text = format.format(tempCalendar.time)
                }
            }
            btnTime?.setOnClickListener {
                showWheelTimePickerDialog(tempCalendar) {
                    tvSelectedDate?.text = format.format(tempCalendar.time)
                }
            }
        } else {
            cardTiming?.visibility = View.GONE
        }

        dialogView.findViewById<View>(R.id.card_extra_features)?.visibility = View.GONE
        dialogView.findViewById<View>(R.id.cb_is_subscription)?.visibility = View.GONE

        val dialog = AlertDialog.Builder(context).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<MaterialButton>(R.id.btn_dialog_save).setOnClickListener {
            val name = etName.text.toString().trim()
            val amountStr = etAmount.text.toString().trim()
            if (name.isEmpty() || amountStr.isEmpty()) {
                context.showCustomToast("Lütfen Gider Adı ve Tutar alanlarını doldurun!")
                return@setOnClickListener
            }
            val amount = try { amountStr.replace(".", "").replace(",", ".").toDouble() } catch (e: Exception) { 0.0 }
            
            val finalName = if (payment.isInstallment) {
                "$name (${payment.currentInstallment}/${payment.totalInstallments})"
            } else {
                name
            }

            val updated = payment.copy(
                name = finalName,
                amount = amount,
                paymentDate = tempCalendar.timeInMillis,
                currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                category = Constants.CATEGORIES_LIST[spinnerCategory.selectedItemPosition],
                updatedBy = FirebaseAuth.getInstance().currentUser?.uid,
                updatedAt = System.currentTimeMillis()
            )
            fun performUpdate() {
                paymentViewModel.update(updated)
                viewLifecycleOwner.lifecycleScope.launch { syncManager.syncLocalToCloud(updated) }
                requireContext().showCustomToast("Gider kaydı güncellendi.", R.drawable.uygulama_logosu)
                dialog.dismiss()
                updateUIForCurrentMonth()
            }

            performUpdate()
        }
        dialogView.findViewById<View>(R.id.btn_dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showWheelDatePickerDialog(calendar: Calendar, onDateSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)

        npDay.visibility = View.VISIBLE
        tvDayName.visibility = View.VISIBLE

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
            onDateSelected()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showWheelTimePickerDialog(calendar: Calendar, onTimeSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_time_picker, null)
        val npHour = dialogView.findViewById<NumberPicker>(R.id.np_hour)
        val npMinute = dialogView.findViewById<NumberPicker>(R.id.np_minute)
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

    private fun showIncomeDetail(income: Income) {
        val currentUser = sharedViewModel.getCurrentUser()
        val currentUserId = currentUser?.uid
        val isAdmin = sharedViewModel.isAdmin.value == true
        val isCreator = income.createdBy == null || income.createdBy == currentUserId
        val canModify = isCreator || isAdmin || income.isShared

        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null, false)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialogView.findViewById<TextView>(R.id.tv_detail_name).text = income.name
        dialogView.findViewById<TextView>(R.id.tv_detail_category).text = CategoryUtils.normalizeCategory(income.category)
        
        val cvCategoryIcon = dialogView.findViewById<MaterialCardView>(R.id.cv_category_icon)
        val tvCategoryIcon = dialogView.findViewById<TextView>(R.id.tv_detail_category_icon)
        
        tvCategoryIcon.text = CategoryUtils.getCategoryIcon(income.category, true)
        cvCategoryIcon.setCardBackgroundColor(CategoryUtils.getCategoryColor(income.category, true))
        
        val amountFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        try { amountFormat.currency = java.util.Currency.getInstance(income.currencyCode) } catch (e: Exception) {}
        val prefixView = dialogView.findViewById<TextView>(R.id.tv_detail_amount_prefix)
        if (prefixView != null) prefixView.text = "Gelir Tutarı: "
        dialogView.findViewById<TextView>(R.id.tv_detail_amount).text = amountFormat.format(income.amount)
        
        val tvAmountTry = dialogView.findViewById<TextView>(R.id.tv_detail_amount_try)
        if (tvAmountTry != null) {
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            if (income.currencyCode != "TRY" && rates.containsKey(income.currencyCode)) {
                val rate = rates[income.currencyCode] ?: 1.0
                val expectedTRY = income.amount * rate
                val tryFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                try { tryFormat.currency = java.util.Currency.getInstance("TRY") } catch(e:Exception){}
                tvAmountTry.text = "(≈ ${tryFormat.format(expectedTRY)})"
                tvAmountTry.visibility = View.VISIBLE
            } else {
                tvAmountTry.visibility = View.GONE
            }
        }
        
        val dateTimeFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        dialogView.findViewById<TextView>(R.id.tv_detail_date).text = "Gelir Günü: Ayın ${income.dayOfMonth}. günü"
        dialogView.findViewById<TextView>(R.id.tv_detail_reminder).visibility = View.GONE

        val layoutCreator = dialogView.findViewById<View>(R.id.layout_detail_creator)
        val layoutCreatedAt = dialogView.findViewById<View>(R.id.layout_detail_created_at)
        val tvCreator = dialogView.findViewById<TextView>(R.id.tv_detail_creator)
        val tvCreatedAt = dialogView.findViewById<TextView>(R.id.tv_detail_created_at)
        
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val creatorName = if (income.createdBy == currentUserId) {
            memberMap[currentUserId] ?: currentUser?.displayName ?: "Siz"
        } else if (!income.createdBy.isNullOrEmpty()) {
            memberMap[income.createdBy] ?: "Bir Üye"
        } else {
            "Bilinmiyor"
        }
        
        tvCreator.text = "Kaydeden: $creatorName"
        tvCreatedAt.text = "Kaydetme Tarihi: " + dateTimeFormat.format(Date(income.createdAt))



        layoutCreator.visibility = View.VISIBLE
        layoutCreatedAt.visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_creator).visibility = View.VISIBLE
        dialogView.findViewById<View>(R.id.divider_created_at).visibility = View.GONE

        // İkon renklerini yeşile çek ve person ikonunu ayarla
        val ivCreator = (layoutCreator as? LinearLayout)?.getChildAt(0) as? ImageView
        ivCreator?.setImageResource(R.drawable.ic_person)
        ivCreator?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        
        dialogView.findViewById<ImageView>(R.id.iv_detail_amount_icon)?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        dialogView.findViewById<ImageView>(R.id.iv_detail_date_icon)?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))
        dialogView.findViewById<ImageView>(R.id.iv_detail_created_at_icon)?.imageTintList = ColorStateList.valueOf(Color.parseColor("#4CAF50"))

        val layoutAdminActions = dialogView.findViewById<View>(R.id.layout_admin_actions)
        if (canModify) {
            layoutAdminActions.visibility = View.VISIBLE
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_edit).setOnClickListener {
                dialog.dismiss()
                showIncomeEditDialog(income)
            }
            dialogView.findViewById<MaterialButton>(R.id.btn_detail_delete).setOnClickListener {
                dialog.dismiss()
                showIncomeDeleteConfirmation(income)
            }
        } else {
            layoutAdminActions.visibility = View.GONE
        }

        dialogView.findViewById<MaterialButton>(R.id.btn_detail_mark_paid).visibility = View.GONE
        dialogView.findViewById<MaterialButton>(R.id.btn_detail_close).setOnClickListener { dialog.dismiss() }

        dialog.show()
        val width = (resources.displayMetrics.widthPixels * 0.90).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showIncomeDeleteConfirmation(income: Income) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_confirm_delete, null)
        val dialog = AlertDialog.Builder(requireContext()).setCancelable(true).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.setView(dialogView)
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "'${income.name}' gelir kaydını silmek istediğinizden emin misiniz?"
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_yes).setOnClickListener {
            incomeViewModel.deletePermanently(income)
            viewLifecycleOwner.lifecycleScope.launch { syncManager.deleteIncomeFromCloud(income.remoteId) }
            requireContext().showCustomToast("Gelir kaydı silindi.", R.drawable.uygulama_logosu)
            dialog.dismiss()
            updateUIForCurrentMonth()
        }
        dialogView.findViewById<MaterialButton>(R.id.btn_confirm_no).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun showIncomeEditDialog(income: Income) {
        val context = requireContext()
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_add_payment, null)
        
        dialogView.findViewById<TextView>(R.id.tv_dialog_title).text = "Gelir Düzenleme"
        
        val etName = dialogView.findViewById<EditText>(R.id.et_payment_name)
        val etAmount = dialogView.findViewById<EditText>(R.id.et_payment_amount)
        val spinnerCategory = dialogView.findViewById<Spinner>(R.id.spinner_payment_category)
        val spinnerCurrency = dialogView.findViewById<Spinner>(R.id.spinner_payment_currency)
        val btnSave = dialogView.findViewById<View>(R.id.btn_dialog_save)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_dialog_cancel)

        val tvCategoryLabel = dialogView.findViewById<TextView>(R.id.tv_category_label)
        if (tvCategoryLabel != null) tvCategoryLabel.text = "Kategori"
        
        val tilName = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_payment_name)
        if (tilName != null) tilName.hint = "Gelir Adı"
        
        val tilAmount = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.til_payment_amount)
        if (tilAmount != null) tilAmount.hint = "Miktar"

        val incomeCategories = listOf("Maaş", "Kira", "Ek Gelir", "Diğer")
        spinnerCategory.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, incomeCategories)
        spinnerCategory.setSelection(incomeCategories.indexOf(income.category).coerceAtLeast(0))
        
        spinnerCurrency.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, Constants.CURRENCIES_LIST)
        spinnerCurrency.setSelection(Constants.CURRENCIES_LIST.indexOf(income.currencyCode).coerceAtLeast(0))
        
        etName.setText(income.name)
        val initialSymbols = DecimalFormatSymbols(Locale("tr", "TR"))
        val initialDecimalFormat = DecimalFormat("#,###.##", initialSymbols)
        etAmount.setText(initialDecimalFormat.format(income.amount))
        applyAmountFormatting(etAmount)
        
        dialogView.findViewById<View>(R.id.card_timing)?.visibility = View.GONE
        dialogView.findViewById<View>(R.id.card_extra_features)?.visibility = View.GONE

        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        
        btnSave.setOnClickListener {
            val name = etName.text.toString().trim()
            val amountStr = etAmount.text.toString().trim()
            if (name.isEmpty() || amountStr.isEmpty()) {
                requireContext().showCustomToast("Lütfen tüm bilgileri doldurun")
                return@setOnClickListener
            }

            val amount = try {
                amountStr.replace(".", "").replace(",", ".").toDouble()
            } catch (e: Exception) { 0.0 }
            
            val updated = income.copy(
                name = name,
                amount = amount,
                currencyCode = Constants.CURRENCIES_LIST[spinnerCurrency.selectedItemPosition],
                category = incomeCategories[spinnerCategory.selectedItemPosition],
                updatedAt = System.currentTimeMillis()
            )
            fun performUpdate() {
                incomeViewModel.update(updated)
                viewLifecycleOwner.lifecycleScope.launch { syncManager.syncIncomeToCloud(updated) }
                requireContext().showCustomToast("Gelir kaydı güncellendi.", R.drawable.uygulama_logosu)
                dialog.dismiss()
                updateUIForCurrentMonth()
            }

                performUpdate()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun applyAmountFormatting(editText: EditText) {
        val symbols = DecimalFormatSymbols(Locale("tr", "TR"))
        symbols.groupingSeparator = '.'
        symbols.decimalSeparator = ','
        val decimalFormat = DecimalFormat("#,###", symbols)

        // Ensure consistent keyboard and allowed characters
        editText.inputType = android.text.InputType.TYPE_CLASS_PHONE 
        editText.keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")

        editText.addTextChangedListener(object : TextWatcher {
            private var isUpdating = false
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (isUpdating || count <= 0) return
                val currentText = s.toString()
                val addedText = currentText.substring(start, start + count)
                if (addedText.contains(".") || addedText.contains(",")) {
                    isUpdating = true
                    val beforeAdded = currentText.substring(0, start)
                    val afterAdded = currentText.substring(start + count)
                    val normalizedAdded = addedText.replace('.', ',')
                    val fullText = beforeAdded + normalizedAdded + afterAdded
                    val firstCommaIndex = fullText.indexOf(',')
                    val resultText = if (firstCommaIndex != -1) {
                        val prefix = fullText.substring(0, firstCommaIndex + 1)
                        val suffix = fullText.substring(firstCommaIndex + 1).replace(",", "").replace(".", "")
                        prefix + suffix
                    } else { fullText }
                    if (resultText != currentText) {
                        editText.setText(resultText)
                        editText.setSelection((start + count).coerceAtMost(resultText.length))
                    }
                    isUpdating = false
                }
            }
            override fun afterTextChanged(s: Editable?) {
                if (isUpdating || s.isNullOrEmpty()) return
                val originalString = s.toString()
                isUpdating = true
                try {
                    val cleanString = originalString.replace(".", "")
                    val parts = cleanString.split(",")
                    val integerPart = parts[0]
                    val decimalPart = if (parts.size > 1) parts[1] else null
                    if (integerPart.isEmpty() && decimalPart == null) {
                        editText.setText("")
                    } else {
                        val integerLong = if (integerPart.isNotEmpty()) integerPart.toLongOrNull() ?: 0L else 0L
                        val formattedInteger = decimalFormat.format(integerLong)
                        val result = StringBuilder(formattedInteger)
                        if (cleanString.contains(",")) {
                            result.append(",")
                            if (decimalPart != null) result.append(decimalPart.take(2))
                        }
                        if (result.toString() != originalString) {
                            val oldSelection = editText.selectionStart
                            val oldLen = originalString.length
                            editText.setText(result.toString())
                            val newLen = result.length
                            editText.setSelection((oldSelection + (newLen - oldLen)).coerceIn(0, newLen))
                        }
                    }
                } catch (e: Exception) { e.printStackTrace() }
                isUpdating = false
            }
        })
    }

    // Ay/Yıl seçim dialogu (wheel) - sadece ay adı (kelime) ve yıl gösterir
    private fun showMonthYearPickerDialog(calendar: Calendar, onSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)

        // Gizle gün picker ve başlık; sadece ay ve yıl gösterilecek
        npDay.visibility = View.GONE
        tvDayName.visibility = View.GONE

        val monthsFull = arrayOf("Ocak","Şubat","Mart","Nisan","Mayıs","Haziran","Temmuz","Ağustos","Eylül","Ekim","Kasım","Aralık")
        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = monthsFull; npMonth.value = calendar.get(Calendar.MONTH)

        val currentYear = calendar.get(Calendar.YEAR)
        npYear.minValue = 1970; npYear.maxValue = 2099; npYear.value = currentYear

        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            calendar.set(Calendar.YEAR, npYear.value)
            calendar.set(Calendar.MONTH, npMonth.value)
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            onSelected()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }


    private fun isDarkMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private inner class ChartPagerAdapter : RecyclerView.Adapter<ChartPagerAdapter.ViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_pager_chart, parent, false)
            return ViewHolder(view)
        }
        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val isExpense = position == 0
            if (isExpense) {
                expensePieChart = holder.pieChart
                expenseBarChart = holder.barChart
            } else {
                incomePieChart = holder.pieChart
                incomeBarChart = holder.barChart
            }
            
            stylePieChart(holder.pieChart)
            styleBarChart(holder.barChart)

            // Mevcut verileri sadece bu sayfa için yükle
            processedSummaryData?.let { data ->
                val groups = if (isExpense) data.expenseGroups else data.incomeGroups
                populatePieChartWithGroups(holder.pieChart, groups, isExpense)
                populateBarChartWithGroups(holder.barChart, groups, isExpense)
            }

            updateChartVisibility(position)
        }
        override fun getItemCount(): Int = 2
        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val pieChart: PieChart = view.findViewById(R.id.item_pie_chart)
            val barChart: BarChart = view.findViewById(R.id.item_bar_chart)
        }
    }

    private inner class LegendAdapter : RecyclerView.Adapter<LegendAdapter.ViewHolder>() {
        private var items: List<LegendItem> = emptyList()
        private var isDark: Boolean = false

        @SuppressLint("NotifyDataSetChanged")
        fun setData(newItems: List<LegendItem>, isDark: Boolean = false) {
            var changed = false
            if (this.isDark != isDark) {
                this.isDark = isDark
                changed = true
            }
            if (items != newItems) {
                items = newItems
                changed = true
            }
            if (changed) notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chart_legend, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.colorView.setBackgroundColor(item.color)
            holder.tvCategory.text = CategoryUtils.normalizeCategory(item.category)
            holder.tvPercentage.text = item.percentage

            val textColor = if (isDark) Color.WHITE else Color.BLACK
            holder.tvCategory.setTextColor(textColor)
            holder.tvPercentage.setTextColor(textColor)
            holder.tvPercentage.textSize = 12f
            holder.tvPercentage.alpha = 0.7f

            holder.itemView.setOnClickListener {
                val isIncome = binding.viewPagerCharts.currentItem == 1
                showDetailsForCategory(item.category, isIncome)
            }
        }
        override fun getItemCount() = items.size
        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val colorView: View = view.findViewById(R.id.view_color_indicator)
            val tvCategory: TextView = view.findViewById(R.id.tv_legend_category)
            val tvPercentage: TextView = view.findViewById(R.id.tv_legend_percentage)
        }
    }

    private data class LegendItem(val category: String, val percentage: String, val color: Int)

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

        dialogView.findViewById<TextView>(R.id.tv_confirm_title).text = "Geçmiş Tarihli Kayıt"
        dialogView.findViewById<TextView>(R.id.tv_confirm_message).text = "Güncellemek istediğiniz kayıt geçmiş bir tarihe aittir. Onaylıyor musunuz?"
        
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

    private fun updateChartSelection(chart: BarChart, highlightedIndex: Int) {
        if (highlightedIndex == lastHighlightedIndex) return

        val data = chart.data ?: return
        val dataSet = data.getDataSetByIndex(0) as? BarDataSet ?: return
        val baseColors = getChartColors()

        if (highlightedIndex != -1) {
            val colors = ArrayList<Int>()
            for (i in 0 until dataSet.entryCount) {
                val color = baseColors[i % baseColors.size]
                if (i == highlightedIndex) {
                    // Dokunulan bar: Daha soluk (düşük alpha)
                    colors.add(Color.argb(120, Color.red(color), Color.green(color), Color.blue(color)))
                } else {
                    // Diğer barlar: Normal renk
                    colors.add(color)
                }
            }
            dataSet.setColors(colors)
            
            // Seçim sırasında bar üzerindeki tüm yazıları kaldır (sadece marker kalsın)
            dataSet.valueFormatter = object : ValueFormatter() {
                override fun getFormattedValue(value: Float): String = ""
                override fun getBarLabel(barEntry: BarEntry?): String = ""
            }
            chart.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } else {
            // Normale dön
            dataSet.setColors(baseColors)
            dataSet.valueFormatter = object : ValueFormatter() {
                private val trLocale = Locale("tr", "TR")
                private val format = NumberFormat.getCurrencyInstance(trLocale).apply {
                    minimumFractionDigits = 0
                    maximumFractionDigits = 0
                }
                override fun getFormattedValue(value: Float): String {
                    if (value == 0f) return ""
                    return format.format(value.toDouble())
                }
                override fun getBarLabel(barEntry: BarEntry?): String {
                    return if (barEntry != null) getFormattedValue(barEntry.y) else ""
                }
            }
        }
        
        lastHighlightedIndex = highlightedIndex
        chart.invalidate()
    }

    /**
     * Bar üzerindeki değerleri 45 derece eğik yazan özel renderer
     */
    class RotatedBarValueRenderer(chart: BarChart, animator: ChartAnimator, viewPortHandler: ViewPortHandler)
        : BarChartRenderer(chart, animator, viewPortHandler) {
        override fun drawValue(c: Canvas?, valueText: String?, x: Float, y: Float, color: Int) {
            if (valueText.isNullOrEmpty() || c == null) return
            c.save()
            val xOffset = Utils.convertDpToPixel(5f)
            val yOffset = Utils.convertDpToPixel(5f)
            c.rotate(-45f, x, y - yOffset)
            mValuePaint.color = color
            mValuePaint.textAlign = Paint.Align.LEFT
            c.drawText(valueText, x + xOffset, y - yOffset, mValuePaint)
            c.restore()
        }
    }

    inner class CustomChartMarker(context: android.content.Context) : MarkerView(context, R.layout.layout_chart_marker) {
        private val tvMarkerValue: android.widget.TextView = findViewById(R.id.tv_marker_value)
        private val trLocale = Locale("tr", "TR")
        private val format = NumberFormat.getCurrencyInstance(trLocale)

        override fun refreshContent(e: Entry?, highlight: Highlight?) {
            if (e is BarEntry) {
                tvMarkerValue.text = format.format(e.y.toDouble())
            }
            super.refreshContent(e, highlight)
        }

        override fun getOffset(): MPPointF {
            return MPPointF(-(width / 2f), -height.toFloat() - 15f)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
