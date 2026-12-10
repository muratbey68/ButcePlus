package com.my.butceyonetimi

import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.NumberPicker
import android.widget.TextView
import com.github.mikephil.charting.listener.ChartTouchListener
import com.github.mikephil.charting.listener.OnChartGestureListener
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.github.mikephil.charting.animation.ChartAnimator
import com.github.mikephil.charting.animation.Easing
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.components.MarkerView
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.formatter.ValueFormatter
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.renderer.BarChartRenderer
import com.github.mikephil.charting.utils.MPPointF
import com.github.mikephil.charting.utils.Utils
import com.github.mikephil.charting.utils.ViewPortHandler
import com.my.butceyonetimi.databinding.FragmentYearlyComparisonBinding
import com.my.butceyonetimi.databinding.ItemYearlyDataBinding
import com.my.butceyonetimi.databinding.ItemCategoryComparisonBinding
import com.my.butceyonetimi.databinding.ItemMonthlyCategoryDetailBinding
import com.my.butceyonetimi.databinding.DialogPaymentDetailViewBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

@AndroidEntryPoint
class YearlyComparisonFragment : Fragment() {

    private var _binding: FragmentYearlyComparisonBinding? = null
    private val binding get() = _binding!!

    private val paymentViewModel: PaymentViewModel by viewModels()
    private val incomeViewModel: IncomeViewModel by viewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()

    private var year1 = Calendar.getInstance().get(Calendar.YEAR)
    private var year2 = Calendar.getInstance().get(Calendar.YEAR)
    private var currentStatsType = StatsType.EXPENSE
    private var isComparisonMode = false
    private var lastHighlightedIndex = -1

    private var downX = 0f
    private var downY = 0f

    private enum class StatsType { EXPENSE, SAVING }

    private val adapter = MonthlyDataAdapter()
    private val categoryComparisonAdapter = CategoryComparisonAdapter()
    private lateinit var pdfReportManager: PdfReportManager
    private var mTouchSlop = 0f

    private lateinit var bottomSheetBehavior: BottomSheetBehavior<View>
    private lateinit var detailAdapter1: GroupedDetailAdapter
    private lateinit var detailAdapter2: GroupedDetailAdapter
    private lateinit var detailAdapterSingle: GroupedDetailAdapter

    private var isNavigating = false
    private lateinit var gestureDetector: GestureDetector
    private var isSwipeInAction = false

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }
    }

    private fun isBottomSheetOpen(): Boolean {
        return ::bottomSheetBehavior.isInitialized &&
                bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN
    }

    private data class MonthlyDataItem(
        val name: String,
        val amount: Double,
        val prevAmount: Double = 0.0,
        val monthIndex: Int,
        var isExpanded: Boolean = false,
        var categoryExpenses: Map<String, Double> = emptyMap()
    )

    private data class TransactionRecord(
        val item: Any,
        val timestamp: Long
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentYearlyComparisonBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, bundle: Bundle?) {
        super.onViewCreated(view, bundle)
        pdfReportManager = PdfReportManager(requireContext())
        mTouchSlop = android.view.ViewConfiguration.get(requireContext()).scaledTouchSlop.toFloat()

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)

        setupUI()
        observeData()
        loadData()
    }

    private fun observeData() {
        // Filtre modu, bütçe günü veya döviz kurları değiştiğinde veriyi yeniden yükle
        paymentViewModel.filterMode.observe(viewLifecycleOwner) { loadData() }
        sharedViewModel.preferredDay.observe(viewLifecycleOwner) { loadData() }
        sharedViewModel.exchangeRates.observe(viewLifecycleOwner) { loadData() }
    }

    private fun setupUI() {
        updateYearViews()
        
        binding.cardYear1.setOnClickListener { showYearPicker(1) }
        binding.cardYear2.setOnClickListener { showYearPicker(2) }
        
        binding.btnSwapYears.setOnClickListener {
            val temp = year1
            year1 = year2
            year2 = temp
            updateYearViews()
            loadData()
        }

        binding.toggleGroupStatsType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                currentStatsType = if (checkedId == R.id.btn_stats_expense) {
                    StatsType.EXPENSE
                } else {
                    StatsType.SAVING
                }
                loadData()
            }
        }

        binding.btnPrevMode.setOnClickListener { navigateToMonthly() }
        binding.btnNextMode.setOnClickListener { navigateToMonthly() }
        binding.tvViewMode.setOnClickListener { navigateToMonthly() }

        binding.btnExportPdf.setOnClickListener {
            exportToPdf()
        }

        binding.rvMonthlyData.layoutManager = LinearLayoutManager(requireContext())
        binding.rvMonthlyData.adapter = adapter

        binding.rvCategoryData.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCategoryData.adapter = categoryComparisonAdapter

        setupBottomSheet()
        setupChart()
        setupGestures()
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val swipeListener = object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                isSwipeInAction = false
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX
                
                if (abs(dy) > abs(dx) && abs(dy) > mTouchSlop) {
                    if (!isSwipeInAction) {
                        isSwipeInAction = true
                        val isUp = dy < 0
                        handleSwipe(e1, isUp)
                        return true
                    }
                }
                return false
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                if (abs(velocityY) > 200 && abs(dy) > mTouchSlop) {
                    if (!isSwipeInAction) {
                        isSwipeInAction = true
                        val isUp = dy < 0
                        handleSwipe(e1, isUp)
                        return true
                    }
                }
                return false
            }
        }

        gestureDetector = GestureDetector(requireContext(), swipeListener)

        val touchListener = View.OnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    binding.mainScrollView.requestDisallowInterceptTouchEvent(true)
                    downX = event.x
                    downY = event.y
                    isSwipeInAction = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dx > dy && dx > mTouchSlop) {
                        binding.mainScrollView.requestDisallowInterceptTouchEvent(false)
                    }
                }
            }
            
            val consumed = gestureDetector.onTouchEvent(event)
            
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                binding.mainScrollView.requestDisallowInterceptTouchEvent(false)
                if (event.action == MotionEvent.ACTION_UP && !isSwipeInAction) {
                    if (abs(event.x - downX) < mTouchSlop && abs(event.y - downY) < mTouchSlop) {
                        v.performClick()
                    }
                }
            }
            true
        }

        binding.cardModePicker.setOnTouchListener(touchListener)
        binding.tvViewMode.setOnTouchListener(touchListener)
        binding.btnPrevMode.setOnTouchListener(touchListener)
        binding.btnNextMode.setOnTouchListener(touchListener)
        binding.cardYear1.setOnTouchListener(touchListener)
        binding.cardYear2.setOnTouchListener(touchListener)
    }

    private fun setupBottomSheet() {
        bottomSheetBehavior = BottomSheetBehavior.from(binding.bottomSheetDetails)
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN

        bottomSheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                backPressedCallback.isEnabled = newState != BottomSheetBehavior.STATE_HIDDEN
            }
            override fun onSlide(bottomSheet: View, slideOffset: Float) {}
        })

        detailAdapter1 = GroupedDetailAdapter(sharedViewModel, viewLifecycleOwner) { item ->
            showTransactionDetailDialog(item)
        }
        detailAdapter1.isCompactMode = true
        binding.rvDetailsMonth1.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDetailsMonth1.adapter = detailAdapter1

        detailAdapter2 = GroupedDetailAdapter(sharedViewModel, viewLifecycleOwner) { item ->
            showTransactionDetailDialog(item)
        }
        detailAdapter2.isCompactMode = true
        binding.rvDetailsMonth2.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDetailsMonth2.adapter = detailAdapter2

        detailAdapterSingle = GroupedDetailAdapter(sharedViewModel, viewLifecycleOwner) { item ->
            showTransactionDetailDialog(item)
        }
        detailAdapterSingle.isCompactMode = true
        binding.rvDetails.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDetails.adapter = detailAdapterSingle
    }

    private fun showDetailsForCategory(category: String) {
        val isIncome = currentStatsType == StatsType.SAVING
        binding.tvDetailTitle.text = if (isComparisonMode) {
            "$category - Dönemsel Karşılaştırma"
        } else {
            "$category - Yıllık Detaylar"
        }

        // Listeyi hemen aç ve içeriği temizle (Görsel tepkiyi hızlandırır)
        detailAdapter1.setData(emptyList())
        detailAdapter2.setData(emptyList())
        detailAdapterSingle.setData(emptyList())
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED

        lifecycleScope.launch {
            val filterMode = paymentViewModel.filterMode.value ?: FilterMode.ALL
            val preferredDay = sharedViewModel.preferredDay.value ?: 1
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

            if (isComparisonMode) {
                binding.layoutDetailsComparison.visibility = View.VISIBLE
                binding.rvDetails.visibility = View.GONE
                binding.layoutDetailHeaderCenter.visibility = View.VISIBLE

                val (items1, total1) = getCategoryTransactionsForYear(category, year1, isIncome, filterMode, preferredDay, rates)
                val (items2, total2) = getCategoryTransactionsForYear(category, year2, isIncome, filterMode, preferredDay, rates)

                detailAdapter1.setMemberMap(memberMap)
                detailAdapter1.setData(groupTransactionsByMonth(items1, filterMode, rates), expandFirst = true)

                detailAdapter2.setMemberMap(memberMap)
                detailAdapter2.setData(groupTransactionsByMonth(items2, filterMode, rates), expandFirst = true)

                binding.tvDetailMonth1Name.text = year1.toString()
                binding.tvDetailMonth1Total.text = NumberFormat.getCurrencyInstance(Locale("tr", "TR")).format(total1)
                binding.tvDetailMonth2Name.text = year2.toString()
                binding.tvDetailMonth2Total.text = NumberFormat.getCurrencyInstance(Locale("tr", "TR")).format(total2)

                val diff = total2 - total1
                val sign = if (diff >= 0) "+" else ""
                binding.tvDetailChangeSummary.text = "Değişim: $sign${NumberFormat.getCurrencyInstance(Locale("tr", "TR")).format(diff)}"

                val isBad = if (!isIncome) diff > 0 else diff < 0
                val color = if (isBad) Color.parseColor("#EF5350") else Color.parseColor("#66BB6A")
                binding.tvDetailChangeSummary.setTextColor(color)
                binding.cvDetailChangeContainer.setStrokeColor(android.content.res.ColorStateList.valueOf(color))

            } else {
                binding.layoutDetailsComparison.visibility = View.GONE
                binding.rvDetails.visibility = View.VISIBLE
                binding.layoutDetailHeaderCenter.visibility = View.GONE

                val (items, _) = getCategoryTransactionsForYear(category, year2, isIncome, filterMode, preferredDay, rates)
                detailAdapterSingle.setMemberMap(memberMap)
                detailAdapterSingle.setData(groupTransactionsByMonth(items, filterMode, rates), expandFirst = true)
            }
        }
    }

    private fun groupTransactionsByMonth(
        items: List<TransactionRecord>,
        filterMode: FilterMode,
        rates: Map<String, Double>
    ): List<PastPaymentListItem> {
        val preferredDay = sharedViewModel.preferredDay.value ?: 1
        val trLocale = Locale("tr", "TR")
        val monthNames = arrayOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
        val currencyFormat = NumberFormat.getCurrencyInstance(trLocale)

        val grouped = items.groupBy { record ->
            val timestamp = record.timestamp
            val cal = Calendar.getInstance()
            cal.timeInMillis = timestamp
            
            // Adjust for preferredDay
            if (cal.get(Calendar.DAY_OF_MONTH) < preferredDay) {
                cal.add(Calendar.MONTH, -1)
            }
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH)
            "$year ${monthNames[month]}"
        }

        val result = mutableListOf<PastPaymentListItem>()
        
        // Sort groups by year and month descending
        val sortedKeys = grouped.keys.sortedWith { k1, k2 ->
            val parts1 = k1.split(" ")
            val parts2 = k2.split(" ")
            val y1 = parts1[0].toInt(); val m1 = monthNames.indexOf(parts1[1])
            val y2 = parts2[0].toInt(); val m2 = monthNames.indexOf(parts2[1])
            if (y1 != y2) y2.compareTo(y1) else m2.compareTo(m1)
        }

        for (key in sortedKeys) {
            val groupRecords = grouped[key] ?: continue
            var totalTry = 0.0
            val children = mutableListOf<PastPaymentListItem>()

            for (record in groupRecords) {
                val item = record.item
                val rate = when (item) {
                    is Payment -> if (item.currencyCode == "TRY") 1.0 else rates[item.currencyCode] ?: 1.0
                    is Income -> if (item.currencyCode == "TRY") 1.0 else rates[item.currencyCode] ?: 1.0
                    else -> 1.0
                }
                val amount = when (item) {
                    is Payment -> item.amount
                    is Income -> item.amount
                    else -> 0.0
                }
                totalTry += amount * rate

                if (item is Payment) {
                    children.add(PastPaymentListItem.PaymentItem(item, filterMode, key, record.timestamp))
                } else if (item is Income) {
                    children.add(PastPaymentListItem.IncomeItem(item, filterMode, key, record.timestamp))
                }
            }

            result.add(PastPaymentListItem.MonthHeader(
                id = "header_$key",
                month = key,
                totalAmountOriginal = totalTry,
                totalAmountTry = totalTry,
                paymentCount = groupRecords.size,
                formattedTotalTry = currencyFormat.format(totalTry)
            ))
            result.addAll(children)
        }
        return result
    }

    private suspend fun getCategoryTransactionsForYear(
        category: String,
        year: Int,
        isIncome: Boolean,
        filterMode: FilterMode,
        preferredDay: Int,
        rates: Map<String, Double>
    ): Pair<List<TransactionRecord>, Double> = withContext(Dispatchers.IO) {
        val calendar = Calendar.getInstance()
        val now = System.currentTimeMillis()

        // Mevcut bütçe bitişini hesapla (groupTransactionsByMonth ile tutarlı olması için)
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

        // Start date: January of 'year' at preferredDay
        calendar.set(year, Calendar.JANUARY, 1, 0, 0, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val maxDayStart = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        calendar.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, maxDayStart))
        val startTime = calendar.timeInMillis

        // End date: January of 'year + 1' at preferredDay
        val endCal = calendar.clone() as Calendar
        endCal.set(year + 1, Calendar.JANUARY, 1, 0, 0, 0)
        endCal.set(Calendar.MILLISECOND, 0)
        val maxDayEnd = endCal.getActualMaximum(Calendar.DAY_OF_MONTH)
        endCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, maxDayEnd))
        val endTime = minOf(endCal.timeInMillis - 1, currentBudgetEndTime - 1)

        if (isIncome) {
            val allIncomes = incomeViewModel.getAllIncomesRaw().filter { i ->
                !i.isDeleted &&
                        (i.createdAt in startTime..endTime || (i.isRecurring && i.dayOfMonth > 0)) &&
                        CategoryUtils.normalizeCategory(i.category) == category &&
                        when(filterMode) {
                            FilterMode.PERSONAL -> !i.isShared
                            FilterMode.HOUSEHOLD -> i.isShared
                            FilterMode.ALL -> true
                        }
            }

            val result = mutableListOf<TransactionRecord>()
            var total = 0.0
            for (income in allIncomes) {
                if (income.isRecurring && income.dayOfMonth > 0) {
                    // Iterate through 13 possible months to cover the overlap correctly
                    for (m in 0..12) {
                        val occCal = Calendar.getInstance()
                        occCal.timeInMillis = startTime
                        occCal.add(Calendar.MONTH, m)

                        val mDay = occCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                        occCal.set(Calendar.DAY_OF_MONTH, minOf(income.dayOfMonth, mDay))
                        occCal.set(Calendar.HOUR_OF_DAY, 0); occCal.set(Calendar.MINUTE, 0); occCal.set(Calendar.SECOND, 0); occCal.set(Calendar.MILLISECOND, 0)
                        val occMillis = occCal.timeInMillis

                        if (occMillis in startTime..endTime) {
                            val incomeStartCal = Calendar.getInstance().apply {
                                timeInMillis = income.createdAt
                                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                            }
                            if (occMillis >= incomeStartCal.timeInMillis && (income.endDate == null || occMillis < income.endDate)) {
                                val rate = if (income.currencyCode == "TRY") 1.0 else rates[income.currencyCode] ?: 1.0
                                total += income.amount * rate
                                result.add(TransactionRecord(income, occMillis))
                            }
                        }
                    }
                } else if (income.createdAt in startTime..endTime) {
                    val rate = if (income.currencyCode == "TRY") 1.0 else rates[income.currencyCode] ?: 1.0
                    total += income.amount * rate
                    result.add(TransactionRecord(income, income.createdAt))
                }
            }
            Pair(result.sortedByDescending { it.timestamp }, total)
        } else {
            val payments = paymentViewModel.getAllPaymentsRaw()
                .filter { p ->
                    p.paymentDate in startTime..endTime &&
                            (!p.isDeleted || p.completionDate != null) &&
                            CategoryUtils.normalizeCategory(p.category) == category &&
                            when(filterMode) {
                                FilterMode.PERSONAL -> !p.isShared
                                FilterMode.HOUSEHOLD -> p.isShared
                                FilterMode.ALL -> true
                            }
                }
            val total = payments.sumOf { p ->
                val rate = if (p.currencyCode == "TRY") 1.0 else rates[p.currencyCode] ?: 1.0
                p.amount * rate
            }
            val result = payments.map { TransactionRecord(it, it.paymentDate) }.sortedByDescending { it.timestamp }
            Pair(result, total)
        }
    }

    private fun handleSwipe(event: MotionEvent, isUp: Boolean) {
        val x = event.rawX.toInt()
        val y = event.rawY.toInt()

        val locMode = IntArray(2); binding.cardModePicker.getLocationOnScreen(locMode)
        val rectMode = android.graphics.Rect(locMode[0], locMode[1], locMode[0] + binding.cardModePicker.width, locMode[1] + binding.cardModePicker.height)

        val locYear1 = IntArray(2); binding.cardYear1.getLocationOnScreen(locYear1)
        val rectYear1 = android.graphics.Rect(locYear1[0], locYear1[1], locYear1[0] + binding.cardYear1.width, locYear1[1] + binding.cardYear1.height)

        val locYear2 = IntArray(2); binding.cardYear2.getLocationOnScreen(locYear2)
        val rectYear2 = android.graphics.Rect(locYear2[0], locYear2[1], locYear2[0] + binding.cardYear2.width, locYear2[1] + binding.cardYear2.height)

        when {
            rectMode.contains(x, y) -> navigateToMonthly()
            rectYear1.contains(x, y) -> {
                if (isUp) year1++ else year1--
                updateYearViews()
                loadData()
                binding.root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            rectYear2.contains(x, y) -> {
                if (isUp) year2++ else year2--
                updateYearViews()
                loadData()
                binding.root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
    }

    private fun setupChart() {
        binding.barChartYearly.apply {
            description.isEnabled = false
            setDrawGridBackground(false)
            setDrawBarShadow(false)
            setDrawValueAboveBar(true)
            legend.isEnabled = false
            setPinchZoom(false)
            setDoubleTapToZoomEnabled(false)

            // Değerleri 45 derece eğik yazmak için özel renderer
            renderer = RotatedBarValueRenderer(this, animator, viewPortHandler)

            val typedValue = android.util.TypedValue()
            requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
            val textColor = typedValue.data

            xAxis.apply {
                position = XAxis.XAxisPosition.BOTTOM
                setDrawGridLines(false)
                granularity = 1f
                labelCount = 12
                this.textColor = textColor
                labelRotationAngle = 0f
            }

            axisLeft.isEnabled = false

            setExtraTopOffset(60f)
            extraBottomOffset = 25f
            setExtraOffsets(5f, 60f, 5f, 25f)
            axisRight.isEnabled = false

            onChartGestureListener = object : OnChartGestureListener {
                override fun onChartGestureStart(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
                    me?.let {
                        val h = getHighlightByTouchPoint(it.x, it.y)
                        if (h != null) {
                            highlightValue(h, true)
                        }
                    }
                }

                override fun onChartGestureEnd(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
                    highlightValues(null)
                    updateChartSelection(-1)
                }
                
                override fun onChartLongPressed(me: MotionEvent?) {}
                override fun onChartDoubleTapped(me: MotionEvent?) {}
                override fun onChartSingleTapped(me: MotionEvent?) {}
                override fun onChartFling(me1: MotionEvent?, me2: MotionEvent?, velocityX: Float, velocityY: Float) {}
                override fun onChartScale(me: MotionEvent?, scaleX: Float, scaleY: Float) {}
                override fun onChartTranslate(me: MotionEvent?, dX: Float, dY: Float) {}
            }

            setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        val h = getHighlightByTouchPoint(event.x, event.y)
                        if (h != null) {
                            highlightValue(h, true)
                            updateChartSelection(h.x.toInt())
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = Math.abs(event.x - downX)
                        val dy = Math.abs(event.y - downY)
                        if (dy > dx && dy > mTouchSlop) {
                            v.parent.requestDisallowInterceptTouchEvent(false)
                        } else {
                            v.parent.requestDisallowInterceptTouchEvent(true)
                            val h = getHighlightByTouchPoint(event.x, event.y)
                            if (h != null) {
                                highlightValue(h, true)
                                updateChartSelection(h.x.toInt())
                            } else {
                                highlightValues(null)
                                updateChartSelection(-1)
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        highlightValues(null)
                        // Marker'ı anında gizlemek için chart'a tekrar çizim yaptırıyoruz
                        invalidate()
                        updateChartSelection(-1)
                        v.parent.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }

            setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
                override fun onValueSelected(e: Entry?, h: Highlight?) {
                    // Görsel seçim OnTouchListener içinde yönetiliyor
                }
                override fun onNothingSelected() {
                    // Görsel seçim OnTouchListener içinde yönetiliyor
                }
            })

            marker = CustomChartMarker(requireContext())
        }
    }

    private fun updateChartSelection(highlightedIndex: Int) {
        if (highlightedIndex == lastHighlightedIndex) return
        
        val chart = binding.barChartYearly
        val data = chart.data ?: return
        val dataSet = data.getDataSetByIndex(0) as? BarDataSet ?: return
        
        val baseColor = if (currentStatsType == StatsType.EXPENSE) Color.parseColor("#EF5350") else Color.parseColor("#66BB6A")

        if (highlightedIndex != -1) {
            val colors = ArrayList<Int>()
            for (i in 0 until dataSet.entryCount) {
                val color = baseColor // Mevcut ana renk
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
            }
            chart.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } else {
            // Normale dön
            dataSet.setColors(listOf(baseColor))
            dataSet.valueFormatter = object : ValueFormatter() {
                override fun getFormattedValue(value: Float): String {
                    if (value == 0f) return ""
                    return String.format(Locale("tr"), "%,.0f ₺", value)
                }
            }
        }
        
        lastHighlightedIndex = highlightedIndex
        chart.invalidate()
    }

    private fun updateYearViews() {
        binding.tvYear1.text = year1.toString()
        binding.tvYear2.text = year2.toString()
        isComparisonMode = year1 != year2
        updateComparisonViewsVisibility()
    }

    private fun showYearPicker(yearIndex: Int) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<Button>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<Button>(R.id.btn_cancel)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_dialog_title)

        tvTitle.text = getString(R.string.label_select_year)
        npDay.visibility = View.GONE
        npMonth.visibility = View.GONE
        tvDayName.visibility = View.GONE

        npYear.minValue = 2000
        npYear.maxValue = 2100
        npYear.value = if (yearIndex == 1) year1 else year2

        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnOk.setOnClickListener {
            if (yearIndex == 1) {
                year1 = npYear.value
            } else {
                year2 = npYear.value
            }
            updateYearViews()
            loadData()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun updateComparisonViewsVisibility() {
        binding.cardAnalysis.visibility = View.VISIBLE // Her zaman görünür olsun, içeriği değişecek
        
        if (isComparisonMode) {
            binding.cardTotalSummary.visibility = View.GONE
            binding.cardMonthlyDetails.visibility = View.GONE
            binding.layoutTotalComparison.visibility = View.VISIBLE
            binding.tvTotalComparisonHeader.visibility = View.VISIBLE
            binding.dividerAnalysis.visibility = View.VISIBLE
            binding.tvAnalysisHeader.text = "📋 Karşılaştırmalı Analiz"
        } else {
            binding.cardTotalSummary.visibility = View.VISIBLE
            binding.cardMonthlyDetails.visibility = View.VISIBLE
            binding.layoutTotalComparison.visibility = View.GONE
            binding.tvTotalComparisonHeader.visibility = View.GONE
            binding.dividerAnalysis.visibility = View.GONE
            binding.tvAnalysisHeader.text = "📋 Yıllık Analiz Özeti"
        }
    }

    private fun loadData() {
        lifecycleScope.launch {
            val filterMode = paymentViewModel.filterMode.value ?: FilterMode.ALL
            val preferredDay = sharedViewModel.preferredDay.value ?: 1
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
            
            // Yıl 2 verileri (Mevcut/Ana Seçim)
            val yearlyExpenses2 = paymentViewModel.getYearlyExpenses(year2, filterMode, preferredDay, rates)
            val yearlyIncomes2 = incomeViewModel.getYearlyIncomes(year2, filterMode, preferredDay, rates)
            
            // Yıl 1 verileri (Karşılaştırma Seçimi)
            val yearlyExpenses1 = if (isComparisonMode) paymentViewModel.getYearlyExpenses(year1, filterMode, preferredDay, rates) else emptyMap()
            val yearlyIncomes1 = if (isComparisonMode) incomeViewModel.getYearlyIncomes(year1, filterMode, preferredDay, rates) else emptyMap()

            // Kategori bazlı veriler (Yıl 2 için)
            val categoryData2 = if (currentStatsType == StatsType.EXPENSE) {
                paymentViewModel.getYearlyCategoryExpenses(year2, filterMode, preferredDay, rates)
            } else {
                incomeViewModel.getYearlyCategoryIncomes(year2, filterMode, preferredDay, rates)
            }
            
            val monthlyItems = mutableListOf<MonthlyDataItem>()
            val entries = mutableListOf<BarEntry>()
            val monthNames = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")

            val currentCal = Calendar.getInstance()
            val currentYear = currentCal.get(Calendar.YEAR)
            val currentMonth = currentCal.get(Calendar.MONTH)
            val currentDay = currentCal.get(Calendar.DAY_OF_MONTH)

            // Mevcut bütçe döneminin sonunu hesapla
            val currentBudgetEndCal = Calendar.getInstance()
            if (currentDay < preferredDay) {
                // Şu anki ayın bütçe günü henüz gelmedi, bütçe ayı içinde
                currentBudgetEndCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentBudgetEndCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
            } else {
                // Şu anki bütçe ayı bitti veya bütçe günü bugün, bir sonraki aya bak
                currentBudgetEndCal.add(Calendar.MONTH, 1)
                currentBudgetEndCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentBudgetEndCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
            }
            currentBudgetEndCal.set(Calendar.HOUR_OF_DAY, 0); currentBudgetEndCal.set(Calendar.MINUTE, 0); currentBudgetEndCal.set(Calendar.SECOND, 0); currentBudgetEndCal.set(Calendar.MILLISECOND, 0)
            val currentBudgetEndTime = currentBudgetEndCal.timeInMillis

            var totalYear2 = 0.0

            for (month in 0..11) {
                // Yılın başından itibaren her ayın başlangıç zamanını hesapla
                val monthStartCal = Calendar.getInstance()
                monthStartCal.set(year2, month, 1, 0, 0, 0)
                monthStartCal.set(Calendar.MILLISECOND, 0)
                val mMaxDay = monthStartCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                monthStartCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, mMaxDay))
                
                // Eğer ayın başlangıcı mevcut bütçe döneminden sonraysa dur (Gelecek aylar)
                if (year2 > currentYear || (year2 == currentYear && monthStartCal.timeInMillis >= currentBudgetEndTime)) break
                
                val expense2 = yearlyExpenses2[month] ?: 0.0
                val income2 = yearlyIncomes2[month] ?: 0.0

                val expense1 = yearlyExpenses1[month] ?: 0.0
                val income1 = yearlyIncomes1[month] ?: 0.0
                
                if (expense2 == 0.0 && income2 == 0.0 && expense1 == 0.0 && income1 == 0.0) continue

                val saving2 = income2 - expense2
                val amount2 = if (currentStatsType == StatsType.EXPENSE) expense2 else saving2
                
                val saving1 = income1 - expense1
                val amount1 = if (currentStatsType == StatsType.EXPENSE) expense1 else saving1
                
                totalYear2 += amount2

                monthlyItems.add(MonthlyDataItem(monthNames[month], amount2, amount1, month))
                entries.add(BarEntry(month.toFloat(), amount2.toFloat()))
            }

            // Analiz Özeti Oluşturma
            val totalYear1 = if (currentStatsType == StatsType.EXPENSE) {
                yearlyExpenses1.values.sum()
            } else {
                yearlyIncomes1.values.sum() - yearlyExpenses1.values.sum()
            }

            val currencyFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
            val typeText = if (currentStatsType == StatsType.EXPENSE) "Gider" else "Tasarruf"

            // Analiz Özeti Metni ve Kategori Verileri
            if (isComparisonMode) {
                val analysisText = StringBuilder()
                analysisText.append("• Dönem: $year1 - $year2\n")

                if (totalYear1 > 0) {
                    val diff = totalYear2 - totalYear1
                    val diffPercentage = (diff / totalYear1) * 100
                    val trend = if (diff >= 0) "Artış" else "Azalış"
                    val color = if (currentStatsType == StatsType.EXPENSE) {
                        if (diff >= 0) "#F44336" else "#4CAF50"
                    } else {
                        if (diff >= 0) "#4CAF50" else "#F44336"
                    }
                    val htmlText = "• <b>Dönem:</b> $year1 - $year2<br/>" +
                                   "• <b>Değişim Oranı:</b> <font color='$color'>%${String.format("%.1f", Math.abs(diffPercentage))} $trend</font><br/>" +
                                   "• <b>Değişim Tutarı:</b> <font color='$color'>${if (diff >= 0) "+" else ""}${currencyFormat.format(diff)}</font>"
                    binding.tvAnalysisSummary.text = android.text.Html.fromHtml(htmlText, android.text.Html.FROM_HTML_MODE_COMPACT)
                } else {
                    binding.tvAnalysisSummary.text = "• Karşılaştırılacak $year1 yılı verisi bulunamadı."
                }

                // Toplam Karşılaştırma Kartları
                binding.tvTotalYear1Name.text = year1.toString()
                binding.tvTotalYear1Amount.text = currencyFormat.format(totalYear1)
                binding.tvTotalYear2Name.text = year2.toString()
                binding.tvTotalYear2Amount.text = currencyFormat.format(totalYear2)
                binding.tvTotalComparisonHeader.text = "📊 Toplam $typeText Karşılaştırması"

                // Kategori listesini güncelle (Karşılaştırmalı)
                val categoryData1 = if (currentStatsType == StatsType.EXPENSE) {
                    paymentViewModel.getYearlyCategoryExpenses(year1, filterMode, preferredDay, rates)
                } else {
                    incomeViewModel.getYearlyCategoryIncomes(year1, filterMode, preferredDay, rates)
                }

                val allCategories = (categoryData2.keys + categoryData1.keys).toSet()
                val categoryItems = allCategories.map { catName ->
                    val a2 = categoryData2[catName] ?: 0.0
                    val a1 = categoryData1[catName] ?: 0.0
                    val normalizedName = CategoryUtils.normalizeCategory(catName)
                    MonthlyDataItem(normalizedName, a2, a1, 0)
                }.sortedByDescending { 
                    val a2 = it.amount
                    val a1 = it.prevAmount
                    val diff = a2 - a1
                    val percent = if (a1 > 0) (diff / a1) * 100 else if (a2 > 0) 100.0 else 0.0
                    abs(percent)
                }

                binding.tvCategoryComparisonLabel.text = "📊 Kategori Bazlı Değişim"
                categoryComparisonAdapter.submitList(categoryItems)
            } else {
                // Tek Yıl Özeti ve Analizi
                val totalYearlyIncome = yearlyIncomes2.values.sum()
                val totalYearlyExpense = yearlyExpenses2.values.sum()
                val totalYearlySaving = totalYearlyIncome - totalYearlyExpense

                binding.tvYearlyTotalIncome.text = currencyFormat.format(totalYearlyIncome)
                binding.tvYearlyTotalExpense.text = currencyFormat.format(totalYearlyExpense)
                binding.tvYearlyRemainingBalance.text = currencyFormat.format(totalYearlySaving)

                // Tek Yıl Analizi Oluştur
                val analysisText = StringBuilder()
                
                if (currentStatsType == StatsType.EXPENSE) {
                    if (categoryData2.isNotEmpty()) {
                        val maxEntry = categoryData2.maxByOrNull { it.value }
                        val minEntry = categoryData2.minByOrNull { it.value }

                        if (maxEntry != null) {
                            val share = if (totalYearlyExpense > 0) (maxEntry.value / totalYearlyExpense * 100) else 0.0
                            analysisText.append("• En çok Gider: ${CategoryUtils.normalizeCategory(maxEntry.key)} (${currencyFormat.format(maxEntry.value)} - Toplam Giderin %${String.format(Locale("tr"), "%.1f", share)}'i)\n")
                        }
                        if (minEntry != null && minEntry != maxEntry) {
                            val share = if (totalYearlyExpense > 0) (minEntry.value / totalYearlyExpense * 100) else 0.0
                            analysisText.append("• En az Gider: ${CategoryUtils.normalizeCategory(minEntry.key)} (${currencyFormat.format(minEntry.value)} - Toplam Giderin %${String.format(Locale("tr"), "%.1f", share)}'i)\n")
                        }

                        val avgMonthly = totalYear2 / (monthlyItems.size.coerceAtLeast(1))
                        analysisText.append("• Aylık Ortalama: ${currencyFormat.format(avgMonthly)}")
                    } else {
                        analysisText.append("• $year2 yılı için henüz veri girişi bulunmuyor.")
                    }
                } else {
                    if (categoryData2.isNotEmpty()) {
                        val maxEntry = categoryData2.maxByOrNull { it.value }
                        if (maxEntry != null) {
                            val incomeShare = if (totalYearlyIncome > 0) (maxEntry.value / totalYearlyIncome * 100) else 0.0
                            analysisText.append("• En Çok Gelir Kaynağı: ${CategoryUtils.normalizeCategory(maxEntry.key)} (${currencyFormat.format(maxEntry.value)} - Toplam Gelirin %${String.format(Locale("tr"), "%.1f", incomeShare)}'i)\n")
                        }
                        
                        val savingRatio = if (totalYearlyIncome > 0) (totalYearlySaving / totalYearlyIncome * 100) else 0.0
                        analysisText.append("• Yıllık Tasarruf Oranı: %${String.format(Locale("tr"), "%.1f", savingRatio)} (Gelirin %${String.format(Locale("tr"), "%.1f", savingRatio)}'i tasarruf edildi)\n")

                        val avgMonthlySaving = totalYearlySaving / (monthlyItems.size.coerceAtLeast(1))
                        analysisText.append("• Aylık Ortalama Tasarruf: ${currencyFormat.format(avgMonthlySaving)}")
                    } else {
                        analysisText.append("• $year2 yılı için henüz veri girişi bulunmuyor.")
                    }
                }
                binding.tvAnalysisSummary.text = analysisText.toString()

                // Kategori listesini güncelle (Tek Yıl)
                val categoryItems = categoryData2.map { 
                    MonthlyDataItem(CategoryUtils.normalizeCategory(it.key), it.value, 0.0, 0)
                }.sortedByDescending { it.amount }
                
                binding.tvCategoryComparisonLabel.text = "📊 Kategori Bazlı Dağılım"
                categoryComparisonAdapter.submitList(categoryItems)
            }

            updateUI(monthlyItems, entries, monthNames)
        }
    }

    private fun updateUI(items: List<MonthlyDataItem>, entries: List<BarEntry>, monthNames: Array<String>) {
        adapter.submitList(items)
        lastHighlightedIndex = -1

        val dataSet = BarDataSet(entries, if (currentStatsType == StatsType.EXPENSE) "Gider" else "Tasarruf")
        val barColors = entries.map { entry ->
            if (currentStatsType == StatsType.EXPENSE) {
                Color.parseColor("#EF5350")
            } else {
                if (entry.y >= 0) Color.parseColor("#66BB6A") else Color.parseColor("#EF5350")
            }
        }
        dataSet.setColors(barColors)
        dataSet.valueTextSize = 9.5f
        dataSet.setDrawValues(true)
        val typedValue = android.util.TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
        dataSet.valueTextColor = typedValue.data
        dataSet.valueFormatter = object : com.github.mikephil.charting.formatter.ValueFormatter() {
            override fun getFormattedValue(value: Float): String {
                if (value == 0f) return ""
                return String.format(Locale("tr"), "%,.0f ₺", value)
            }
        }

        binding.barChartYearly.apply {
            xAxis.valueFormatter = IndexAxisValueFormatter(monthNames)
            data = BarData(dataSet).apply {
                barWidth = 0.5f
            }
            
            setFitBars(true)

            animateY(1000, Easing.EaseInOutQuad)
            invalidate()
        }
        
        binding.tvChartTitle.text = if (currentStatsType == StatsType.EXPENSE) "Yıllık Gider Dağılımı" else "Yıllık Tasarruf Dağılımı"
    }

    private fun showTransactionDetailDialog(item: Any) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null)
        val dialogBinding = DialogPaymentDetailViewBinding.bind(dialogView)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val currencyFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        val dateFormat = SimpleDateFormat("dd MMMM yyyy HH:mm", Locale("tr"))
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

        val (actualItem, instanceDate) = when(item) {
            is PastPaymentListItem.PaymentItem -> item.payment to item.instanceDate
            is PastPaymentListItem.IncomeItem -> item.income to item.instanceDate
            else -> item to null
        }

        when (actualItem) {
            is Payment -> {
                dialogBinding.tvDetailName.text = actualItem.name
                dialogBinding.tvDetailCategory.text = actualItem.category
                dialogBinding.tvDetailAmount.text = currencyFormat.format(actualItem.amount)
                
                val dateToDisplay = instanceDate ?: actualItem.paymentDate
                dialogBinding.tvDetailDate.text = "Gider Tarihi: ${dateFormat.format(dateToDisplay)}"
                dialogBinding.tvDetailCategoryIcon.text = CategoryUtils.getCategoryIcon(actualItem.category, false)

                if (!actualItem.createdBy.isNullOrEmpty()) {
                    val creatorName = memberMap[actualItem.createdBy] ?: "Bilinmeyen"
                    dialogBinding.tvDetailCreator.text = "Kaydeden: $creatorName"
                    dialogBinding.layoutDetailCreator.visibility = View.VISIBLE
                    dialogBinding.dividerCreator.visibility = View.VISIBLE

                    dialogBinding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${dateFormat.format(Date(actualItem.createdAt))}"
                    dialogBinding.tvDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.layoutDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.dividerCreatedAt.visibility = View.VISIBLE
                }

                if (actualItem.completionDate != null) {
                    val payerName = memberMap[actualItem.paidBy] ?: actualItem.paidByName ?: "Bilinmeyen"
                    dialogBinding.tvDetailPaidBy.text = "Ödeyen: $payerName"
                    dialogBinding.tvDetailCompletionDate.text = "Ödeme Tarihi: ${dateFormat.format(actualItem.completionDate)}"
                    dialogBinding.tvDetailCompletionDate.visibility = View.VISIBLE
                    dialogBinding.layoutDetailPayer.visibility = View.VISIBLE
                }
            }
            is Income -> {
                dialogBinding.tvDetailName.text = actualItem.name
                dialogBinding.tvDetailCategory.text = actualItem.category
                dialogBinding.tvDetailAmount.text = currencyFormat.format(actualItem.amount)

                val dateToDisplay = instanceDate ?: actualItem.createdAt
                val dateText = if (actualItem.isRecurring) "Gelir Tarihi: ${dateFormat.format(dateToDisplay)}" 
                               else if (actualItem.dayOfMonth > 0) "Gelir Günü: Ayın ${actualItem.dayOfMonth}. günü" 
                               else "Gelir Tarihi: ${dateFormat.format(actualItem.createdAt)}"
                
                dialogBinding.tvDetailDate.text = dateText
                dialogBinding.tvDetailCategoryIcon.text = CategoryUtils.getCategoryIcon(actualItem.category, true)

                if (!actualItem.createdBy.isNullOrEmpty()) {
                    val creatorName = memberMap[actualItem.createdBy] ?: "Bilinmeyen"
                    dialogBinding.tvDetailCreator.text = "Kaydeden: $creatorName"
                    dialogBinding.layoutDetailCreator.visibility = View.VISIBLE
                    dialogBinding.dividerCreator.visibility = View.VISIBLE

                    dialogBinding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${dateFormat.format(Date(actualItem.createdAt))}"
                    dialogBinding.tvDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.layoutDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.dividerCreatedAt.visibility = View.VISIBLE
                }
            }
        }

        dialogBinding.btnDetailClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun navigateToMonthly() {
        if (isNavigating) return
        isNavigating = true
        findNavController().popBackStack()
    }

    override fun onResume() {
        super.onResume()
        isNavigating = false
    }

    private fun exportToPdf() {
        lifecycleScope.launch {
            val analysisText = binding.tvAnalysisSummary.text.toString()
            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
            val householdName = sharedViewModel.householdName.value ?: "Bireysel"
            
            val filterMode = paymentViewModel.filterMode.value ?: FilterMode.ALL
            val preferredDay = sharedViewModel.preferredDay.value ?: 1
            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()

            val comparisonItems = categoryComparisonAdapter.items.map {
                val diff = it.amount - it.prevAmount
                val percent = if (it.prevAmount > 0) (diff / it.prevAmount) * 100 else if (it.amount > 0) 100.0 else 0.0
                PdfReportManager.ComparisonReportItem(
                    category = it.name,
                    amount1 = it.prevAmount,
                    amount2 = it.amount,
                    percentageChange = percent
                )
            }

            val total1 = if (isComparisonMode) comparisonItems.sumOf { it.amount1 } else 0.0
            val total2 = comparisonItems.sumOf { it.amount2 }

            // Tek yıllık rapor için ek veriler
            var totalYearlyIncome: Double? = null
            var totalYearlySaving: Double? = null
            var yearlyMonthlyData: List<Double>? = null
            var yearlyMonthlyDetails: List<PdfReportManager.YearlyMonthlyDetail>? = null

            if (!isComparisonMode) {
                val currentData = adapter.items // MonthlyDataItem listesi
                val dataMap = currentData.associate { it.monthIndex to it.amount }
                yearlyMonthlyData = (0..11).map { dataMap[it] ?: 0.0 }

                val trLocale = Locale("tr", "TR")
                val currencyFormat = NumberFormat.getCurrencyInstance(trLocale)

                totalYearlyIncome = try {
                    currencyFormat.parse(binding.tvYearlyTotalIncome.text.toString())?.toDouble()
                } catch (e: Exception) { null }

                totalYearlySaving = try {
                    currencyFormat.parse(binding.tvYearlyRemainingBalance.text.toString())?.toDouble()
                } catch (e: Exception) { null }

                // Detaylı aylık verileri topla
                yearlyMonthlyDetails = withContext(Dispatchers.IO) {
                    val months = arrayOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
                    val allPayments = paymentViewModel.getAllPaymentsRaw()
                    val allIncomes = incomeViewModel.getAllIncomesRaw()

                    val currentCal = Calendar.getInstance()
                    val currentYear = currentCal.get(Calendar.YEAR)
                    val currentDay = currentCal.get(Calendar.DAY_OF_MONTH)
                    val currentBudgetEndCal = Calendar.getInstance()
                    if (currentDay < preferredDay) {
                        currentBudgetEndCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentBudgetEndCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
                    } else {
                        currentBudgetEndCal.add(Calendar.MONTH, 1)
                        currentBudgetEndCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, currentBudgetEndCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
                    }
                    currentBudgetEndCal.set(Calendar.HOUR_OF_DAY, 0); currentBudgetEndCal.set(Calendar.MINUTE, 0); currentBudgetEndCal.set(Calendar.SECOND, 0); currentBudgetEndCal.set(Calendar.MILLISECOND, 0)
                    val currentBudgetEndTime = currentBudgetEndCal.timeInMillis

                    (0..11).mapNotNull { monthIdx ->
                        val monthStartCal = Calendar.getInstance()
                        monthStartCal.set(year2, monthIdx, 1, 0, 0, 0)
                        monthStartCal.set(Calendar.MILLISECOND, 0)
                        val mMaxDay = monthStartCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                        monthStartCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, mMaxDay))

                        if (year2 > currentYear || (year2 == currentYear && monthStartCal.timeInMillis >= currentBudgetEndTime)) {
                            return@mapNotNull null
                        }

                        val calendar = Calendar.getInstance()
                        calendar.set(Calendar.YEAR, year2)
                        calendar.set(Calendar.MONTH, monthIdx)
                        val maxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
                        calendar.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, maxDay))
                        calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0)
                        val startTime = calendar.timeInMillis

                        val nextCal = calendar.clone() as Calendar
                        nextCal.add(Calendar.MONTH, 1)
                        val nextMaxDay = nextCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                        nextCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, nextMaxDay))
                        val endCal = nextCal.clone() as Calendar
                        endCal.add(Calendar.DAY_OF_MONTH, -1)
                        endCal.set(Calendar.HOUR_OF_DAY, 23); endCal.set(Calendar.MINUTE, 59); endCal.set(Calendar.SECOND, 59); endCal.set(Calendar.MILLISECOND, 999)
                        val endTime = endCal.timeInMillis

                        val monthExpensesList = allPayments.filter { p ->
                            (!p.isDeleted || p.completionDate != null) &&
                                    p.paymentDate in startTime..endTime &&
                                    when(filterMode) {
                                        FilterMode.PERSONAL -> !p.isShared
                                        FilterMode.HOUSEHOLD -> p.isShared
                                        FilterMode.ALL -> true
                                    }
                        }

                        val monthIncomesList = mutableListOf<Income>()
                        for (income in allIncomes.filter { i -> !i.isDeleted && when(filterMode) {
                            FilterMode.PERSONAL -> !i.isShared
                            FilterMode.HOUSEHOLD -> i.isShared
                            FilterMode.ALL -> true
                        }}) {
                            if (income.isRecurring && income.dayOfMonth > 0) {
                                for (offset in 0..1) {
                                    val occCal = calendar.clone() as Calendar
                                    occCal.add(Calendar.MONTH, offset)
                                    val mDay = occCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                                    occCal.set(Calendar.DAY_OF_MONTH, minOf(income.dayOfMonth, mDay))
                                    occCal.set(Calendar.HOUR_OF_DAY, 0); occCal.set(Calendar.MINUTE, 0); occCal.set(Calendar.SECOND, 0); occCal.set(Calendar.MILLISECOND, 0)
                                    val occMillis = occCal.timeInMillis
                                    if (occMillis in startTime..endTime) {
                                        val incomeStartCal = Calendar.getInstance().apply {
                                            timeInMillis = income.createdAt
                                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                                        }
                                        if (occMillis >= incomeStartCal.timeInMillis && (income.endDate == null || occMillis < income.endDate)) {
                                            monthIncomesList.add(income)
                                        }
                                    }
                                }
                            } else {
                                if (income.createdAt in startTime..endTime) monthIncomesList.add(income)
                            }
                        }

                        val totalE = monthExpensesList.sumOf { p ->
                            val rate = if (p.currencyCode == "TRY") 1.0 else rates[p.currencyCode] ?: 1.0
                            p.amount * rate
                        }
                        val totalI = monthIncomesList.sumOf { i ->
                            val rate = if (i.currencyCode == "TRY") 1.0 else rates[i.currencyCode] ?: 1.0
                            i.amount * rate
                        }

                        if (totalE == 0.0 && totalI == 0.0) null
                        else {
                            val distributions = if (currentStatsType == StatsType.EXPENSE) {
                                monthExpensesList.groupBy { CategoryUtils.normalizeCategory(it.category) }
                                    .mapValues { entry ->
                                        entry.value.sumOf { p ->
                                            val rate = if (p.currencyCode == "TRY") 1.0 else rates[p.currencyCode] ?: 1.0
                                            p.amount * rate
                                        }
                                    }.toList()
                            } else {
                                monthIncomesList.groupBy { CategoryUtils.normalizeCategory(it.category) }
                                    .mapValues { entry ->
                                        entry.value.sumOf { income ->
                                            val rate = if (income.currencyCode == "TRY") 1.0 else rates[income.currencyCode] ?: 1.0
                                            income.amount * rate
                                        }
                                    }.toList()
                            }

                            PdfReportManager.YearlyMonthlyDetail(
                                monthName = months[monthIdx],
                                totalIncome = totalI,
                                totalExpense = totalE,
                                savings = totalI - totalE,
                                categoryDistributions = distributions
                            )
                        }
                    }
                }
            }
            
            val finalTotalYearlyExpense = yearlyMonthlyDetails?.sumOf { it.totalExpense } ?: total2

            pdfReportManager.generateComparisonReport(
                month1Name = if (isComparisonMode) year1.toString() else year2.toString(),
                month2Name = year2.toString(),
                total1 = total1,
                total2 = total2,
                analysisText = analysisText,
                comparisonItems = comparisonItems,
                isSavingReport = currentStatsType == StatsType.SAVING,
                isYearly = true,
                members = memberMap,
                householdName = householdName,
                totalYearlyIncome = totalYearlyIncome,
                totalYearlyExpense = finalTotalYearlyExpense,
                totalYearlySaving = totalYearlySaving,
                yearlyMonthlyData = yearlyMonthlyData,
                yearlyMonthlyDetails = yearlyMonthlyDetails
            )
        }
    }

    private inner class MonthlyDataAdapter : RecyclerView.Adapter<MonthlyDataAdapter.ViewHolder>() {
        var items = listOf<MonthlyDataItem>()

        fun submitList(newItems: List<MonthlyDataItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemYearlyDataBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount() = items.size

        inner class ViewHolder(private val itemBinding: ItemYearlyDataBinding) : RecyclerView.ViewHolder(itemBinding.root) {
            fun bind(item: MonthlyDataItem) {
                itemBinding.tvMonthName.text = item.name
                val currencyFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
                itemBinding.tvAmount.text = currencyFormat.format(item.amount)
                
                if (isComparisonMode && item.prevAmount > 0) {
                    val diff = ((item.amount - item.prevAmount) / item.prevAmount) * 100
                    itemBinding.tvChangePercentage.visibility = View.VISIBLE
                    val sign = if (diff >= 0) "+" else ""
                    itemBinding.tvChangePercentage.text = "$sign${String.format("%.0f", diff)}%"
                    
                    val color = if (diff > 0) {
                        if (currentStatsType == StatsType.EXPENSE) "#EF5350" else "#66BB6A"
                    } else if (diff < 0) {
                        if (currentStatsType == StatsType.EXPENSE) "#66BB6A" else "#EF5350"
                    } else {
                        "#9E9E9E"
                    }
                    itemBinding.tvChangePercentage.setTextColor(Color.parseColor(color))
                } else {
                    itemBinding.tvChangePercentage.visibility = View.GONE
                }

                itemBinding.layoutDetails.visibility = if (item.isExpanded) View.VISIBLE else View.GONE
                itemBinding.ivExpand.rotation = if (item.isExpanded) 180f else 0f

                if (item.isExpanded) {
                    itemBinding.layoutDetails.removeAllViews()
                    
                    val filteredCategories = item.categoryExpenses.toList().sortedByDescending { it.second }
                    
                    if (filteredCategories.isEmpty()) {
                        val loadingTv = TextView(itemBinding.root.context)
                        loadingTv.text = "Yükleniyor..."
                        loadingTv.setPadding(32, 16, 32, 16)
                        itemBinding.layoutDetails.addView(loadingTv)
                    }

                    filteredCategories.forEach { (category, amount) ->
                        val detailBinding = ItemMonthlyCategoryDetailBinding.inflate(
                            LayoutInflater.from(itemBinding.root.context),
                            itemBinding.layoutDetails,
                            false
                        )
                        detailBinding.tvCategoryName.text = category
                        detailBinding.tvAmount.text = currencyFormat.format(amount)

                        val isIncome = currentStatsType == StatsType.SAVING
                        detailBinding.tvCategoryEmoji.text = CategoryUtils.getCategoryIcon(category, isIncome)
                        val color = CategoryUtils.getCategoryColor(category, isIncome)
                        detailBinding.cardIconBg.setCardBackgroundColor(color)
                        detailBinding.tvCategoryEmoji.setTextColor(Color.WHITE)

                        detailBinding.root.setOnClickListener {
                            showDetailsForCategory(category)
                        }

                        itemBinding.layoutDetails.addView(detailBinding.root)
                    }
                }

                itemBinding.layoutHeader.setOnClickListener {
                    if (!item.isExpanded && item.categoryExpenses.isEmpty()) {
                        lifecycleScope.launch {
                            val filterMode = paymentViewModel.filterMode.value ?: FilterMode.ALL
                            val preferredDay = sharedViewModel.preferredDay.value ?: 1
                            val rates = sharedViewModel.exchangeRates.value ?: emptyMap()
                            
                            val calendar = Calendar.getInstance()
                            calendar.set(Calendar.YEAR, year2)
                            calendar.set(Calendar.MONTH, item.monthIndex)
                            val maxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
                            calendar.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, maxDay))
                            calendar.set(Calendar.HOUR_OF_DAY, 0); calendar.set(Calendar.MINUTE, 0); calendar.set(Calendar.SECOND, 0); calendar.set(Calendar.MILLISECOND, 0)
                            val startTime = calendar.timeInMillis

                            val nextCal = calendar.clone() as Calendar
                            nextCal.add(Calendar.MONTH, 1)
                            val nextMaxDay = nextCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                            nextCal.set(Calendar.DAY_OF_MONTH, minOf(preferredDay, nextMaxDay))
                            val endTime = nextCal.timeInMillis - 1

                            val categories = withContext(Dispatchers.IO) {
                                if (currentStatsType == StatsType.EXPENSE) {
                                    val allPayments = paymentViewModel.getAllPaymentsRaw()
                                    allPayments.filter { p ->
                                        (!p.isDeleted || p.completionDate != null) &&
                                                p.paymentDate in startTime..endTime &&
                                                when(filterMode) {
                                            FilterMode.PERSONAL -> !p.isShared
                                            FilterMode.HOUSEHOLD -> p.isShared
                                            FilterMode.ALL -> true
                                        }
                                    }.groupBy { CategoryUtils.normalizeCategory(it.category) }
                                        .mapValues { entry ->
                                            entry.value.sumOf { p ->
                                                val rate = if (p.currencyCode == "TRY") 1.0 else rates[p.currencyCode] ?: 1.0
                                                p.amount * rate
                                            }
                                        }
                                } else {
                                    val allIncomes = incomeViewModel.getAllIncomesRaw().filter { i ->
                                        !i.isDeleted && when(filterMode) {
                                            FilterMode.PERSONAL -> !i.isShared
                                            FilterMode.HOUSEHOLD -> i.isShared
                                            FilterMode.ALL -> true
                                        }
                                    }
                                    
                                    val monthIncomes = mutableListOf<Income>()
                                    for (income in allIncomes) {
                                        if (income.isRecurring && income.dayOfMonth > 0) {
                                            for (offset in 0..1) {
                                                val occCal = calendar.clone() as Calendar
                                                occCal.add(Calendar.MONTH, offset)
                                                val mDay = occCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                                                occCal.set(Calendar.DAY_OF_MONTH, minOf(income.dayOfMonth, mDay))
                                                occCal.set(Calendar.HOUR_OF_DAY, 0); occCal.set(Calendar.MINUTE, 0); occCal.set(Calendar.SECOND, 0); occCal.set(Calendar.MILLISECOND, 0)
                                                val occMillis = occCal.timeInMillis
                                                if (occMillis in startTime..endTime) {
                                                    val incomeStartCal = Calendar.getInstance().apply {
                                                        timeInMillis = income.createdAt
                                                        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                                                    }
                                                    if (occMillis >= incomeStartCal.timeInMillis && (income.endDate == null || occMillis < income.endDate)) {
                                                        monthIncomes.add(income)
                                                    }
                                                }
                                            }
                                        } else {
                                            if (income.createdAt in startTime..endTime) monthIncomes.add(income)
                                        }
                                    }
                                    
                                    monthIncomes.groupBy { CategoryUtils.normalizeCategory(it.category) }
                                        .mapValues { entry ->
                                            entry.value.sumOf { i ->
                                                val rate = if (i.currencyCode == "TRY") 1.0 else rates[i.currencyCode] ?: 1.0
                                                i.amount * rate
                                            }
                                        }
                                }
                            }
                            item.categoryExpenses = categories
                            item.isExpanded = true
                            notifyItemChanged(adapterPosition)
                        }
                    } else {
                        item.isExpanded = !item.isExpanded
                        notifyItemChanged(adapterPosition)
                    }
                }
            }
        }
    }

    private inner class CategoryComparisonAdapter : RecyclerView.Adapter<CategoryComparisonAdapter.ViewHolder>() {
        var items = listOf<MonthlyDataItem>()
        private val currencyFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))

        fun submitList(newItems: List<MonthlyDataItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = com.my.butceyonetimi.databinding.ItemCategoryComparisonBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount() = items.size

        inner class ViewHolder(private val itemBinding: com.my.butceyonetimi.databinding.ItemCategoryComparisonBinding) : 
            RecyclerView.ViewHolder(itemBinding.root) {
            
            fun bind(item: MonthlyDataItem) {
                val isIncome = currentStatsType == StatsType.SAVING
                itemBinding.tvCategoryName.text = item.name
                itemBinding.tvCategoryEmoji.text = CategoryUtils.getCategoryIcon(item.name, isIncome)
                
                val color = CategoryUtils.getCategoryColor(item.name, isIncome)
                itemBinding.cardIconBg.setCardBackgroundColor(color)
                itemBinding.cardIconBg.alpha = 1.0f
                itemBinding.tvCategoryEmoji.setTextColor(Color.WHITE)

                itemBinding.tvMonth1Label.text = if (isComparisonMode) year1.toString() else ""
                itemBinding.tvMonth1Amount.text = if (isComparisonMode) currencyFormat.format(item.prevAmount) else ""
                itemBinding.tvMonth1Label.visibility = if (isComparisonMode) View.VISIBLE else View.INVISIBLE
                itemBinding.tvMonth1Amount.visibility = if (isComparisonMode) View.VISIBLE else View.INVISIBLE

                itemBinding.tvMonth2Label.text = year2.toString()
                itemBinding.tvMonth2Amount.text = currencyFormat.format(item.amount)

                if (item.prevAmount > 0 || isComparisonMode) {
                    val diff = item.amount - item.prevAmount
                    val sign = if (diff >= 0) "+" else ""
                    itemBinding.tvDiffAmount.text = "$sign${currencyFormat.format(diff)}"
                    itemBinding.tvDiffAmount.visibility = View.VISIBLE

                    val percentage = if (item.prevAmount > 0) (diff / item.prevAmount) * 100 else 100.0
                    itemBinding.tvPercentageChange.text = "%${String.format("%.1f", Math.abs(percentage))}"
                    itemBinding.tvPercentageChange.visibility = View.VISIBLE
                    itemBinding.ivTrendArrow.visibility = View.VISIBLE
                    
                    val isBad = if (currentStatsType == StatsType.EXPENSE) diff > 0 else diff < 0
                    val trendColor = if (isBad) Color.parseColor("#EF5350") else Color.parseColor("#66BB6A")
                    
                    itemBinding.tvPercentageChange.setTextColor(trendColor)
                    itemBinding.ivTrendArrow.setColorFilter(trendColor)
                    itemBinding.ivTrendArrow.rotation = if (diff >= 0) 0f else 180f
                    itemBinding.tvDiffAmount.setTextColor(trendColor)
                    
                    itemBinding.progressComparison.progress = (item.amount / (item.amount + item.prevAmount).coerceAtLeast(1.0) * 100).toInt()
                    itemBinding.tvTrendDesc.text = "Geçen yıla göre değişim"
                } else {
                    itemBinding.tvDiffAmount.visibility = View.GONE
                    itemBinding.tvPercentageChange.visibility = View.GONE
                    itemBinding.ivTrendArrow.visibility = View.GONE
                    itemBinding.progressComparison.progress = 100
                    itemBinding.tvTrendDesc.text = "Bu yılki toplam tutar"
                }

                itemBinding.root.setOnClickListener {
                    showDetailsForCategory(item.name)
                }
            }
        }
    }

    /**
     * Bar üzerindeki değerleri 45 derece eğik yazan özel renderer
     */
    class RotatedBarValueRenderer(private val chart: BarChart, animator: ChartAnimator, viewPortHandler: ViewPortHandler)
        : BarChartRenderer(chart, animator, viewPortHandler) {
        override fun drawValue(c: Canvas?, valueText: String?, x: Float, y: Float, color: Int) {
            if (valueText.isNullOrEmpty() || c == null) return
            c.save()
            val xOffset = Utils.convertDpToPixel(5f)
            val yOffset = Utils.convertDpToPixel(5f)
            
            val pt = chart.getPixelForValues(0f, 0f, YAxis.AxisDependency.LEFT)
            val zeroY = pt.y.toFloat()
            val targetY = if (y > zeroY) zeroY - Utils.convertDpToPixel(25f) else y - yOffset

            c.rotate(-45f, x, targetY)
            mValuePaint.color = color
            mValuePaint.textAlign = Paint.Align.LEFT
            c.drawText(valueText, x + xOffset, targetY, mValuePaint)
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
