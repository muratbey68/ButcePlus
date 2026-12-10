package com.my.butceyonetimi

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.switchMap
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.CircleCropTransformation
import com.github.mikephil.charting.animation.Easing
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.animation.ChartAnimator
import com.github.mikephil.charting.renderer.BarChartRenderer
import com.github.mikephil.charting.utils.ViewPortHandler
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import com.github.mikephil.charting.utils.Utils
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.listener.ChartTouchListener
import com.github.mikephil.charting.listener.OnChartGestureListener
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.my.butceyonetimi.databinding.FragmentMonthlyComparisonBinding
import com.my.butceyonetimi.databinding.ItemCategoryComparisonBinding
import com.my.butceyonetimi.databinding.RecyclerviewItemBinding
import com.my.butceyonetimi.databinding.DialogPaymentDetailViewBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import com.github.mikephil.charting.utils.MPPointF
import com.github.mikephil.charting.components.MarkerView
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import android.widget.NumberPicker

@AndroidEntryPoint
class MonthlyComparisonFragment : Fragment() {

    private var _binding: FragmentMonthlyComparisonBinding? = null
    private val binding get() = _binding!!

    private val paymentViewModel: PaymentViewModel by viewModels()
    private val incomeViewModel: IncomeViewModel by viewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()
    private val comparisonAdapter = ComparisonAdapter()

    private lateinit var bottomSheetBehavior: BottomSheetBehavior<View>
    private lateinit var detailAdapter: TransactionDetailAdapter
    private lateinit var detailAdapterMonth1: TransactionDetailAdapter
    private lateinit var detailAdapterMonth2: TransactionDetailAdapter

    private val combinedDateRanges = MutableLiveData<Pair<Pair<Long, Long>, Pair<Long, Long>>>()

    private val calendar1 = Calendar.getInstance()
    private val calendar2 = Calendar.getInstance()
    private val monthYearFormat = SimpleDateFormat("MMMM yyyy", Locale("tr"))
    private lateinit var pdfReportManager: PdfReportManager

    private enum class StatsType { EXPENSE, SAVING }
    private var currentStatsType = StatsType.EXPENSE

    private enum class FilterType { CATEGORY, MEMBER }
    private var currentFilterType = FilterType.CATEGORY
    private val selectedMemberUids = mutableSetOf<String>()

    private var paymentsMonth1 = listOf<Payment>()
    private var paymentsMonth2 = listOf<Payment>()
    private var incomesMonth1 = listOf<Income>()
    private var incomesMonth2 = listOf<Income>()

    private var allCategories = Constants.CATEGORIES_LIST
    private val selectedCategories = Constants.CATEGORIES_LIST.toMutableSet()
    
    private var preferredDay: Int = -1
    private var shouldAnimateChart = false
    private var isInitialLoad = true

    private var lastChartTotal1 = -1.0
    private var lastChartTotal2 = -1.0
    private var lastChartLabel = ""
    private var displayedMemberUids = listOf<String>()
    private var displayedCategories = listOf<String>()
    private var lastHighlightedIndex = -1
    private var lastHighlightedDataSetIndex = -1
    private var lastBottomSheetVisibleState = false

    private var dataProcessingJob: Job? = null
    
    // Gesture properties
    private lateinit var gestureDetector: GestureDetector
    private var isSwipeInAction = false
    private var mTouchSlop = 0f
    private var downX = 0f
    private var downY = 0f

    private val backPressedCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeBottomSheet()
        }
    }

    fun isBottomSheetOpen(): Boolean {
        return ::bottomSheetBehavior.isInitialized &&
               bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN &&
               bottomSheetBehavior.state != BottomSheetBehavior.STATE_COLLAPSED
    }

    fun closeBottomSheet() {
        if (::bottomSheetBehavior.isInitialized) {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentMonthlyComparisonBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pdfReportManager = PdfReportManager(requireContext())
        
        mTouchSlop = ViewConfiguration.get(requireContext()).scaledTouchSlop.toFloat()
        
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)

        allCategories = Constants.CATEGORIES_LIST
        selectedCategories.clear()
        selectedCategories.addAll(allCategories)
        
        setupBottomSheet()
        setupChart()
        setupRecyclerView()
        setupListeners()

        updateCategoryChips()
        updateUI()

        setupDataObservers()
        updateMonthViews()

        sharedViewModel.householdId.observe(viewLifecycleOwner) { id ->
            binding.toggleFilterType.visibility = if (id != null) View.VISIBLE else View.GONE
            if (id == null && currentFilterType == FilterType.MEMBER) {
                currentFilterType = FilterType.CATEGORY
                binding.toggleFilterType.check(R.id.btn_filter_category)
                selectedMemberUids.clear()
                updateCategoryChips()
                updateUI()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        detailAdapter.startTimer()
        detailAdapterMonth1.startTimer()
        detailAdapterMonth2.startTimer()
        shouldAnimateChart = true
        loadData()
    }

    override fun onPause() {
        super.onPause()
        detailAdapter.stopTimer()
        detailAdapterMonth1.stopTimer()
        detailAdapterMonth2.stopTimer()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            backPressedCallback.isEnabled = false
            // Fragment gizlendiğinde grafik seçimlerini temizle
            binding.barChartComparison.highlightValues(null)
            updateChartSelection(-1, -1)
        } else {
            backPressedCallback.isEnabled = (isBottomSheetOpen())
            shouldAnimateChart = true
            loadData()
        }
    }

    private fun setupBottomSheet() {
        val bottomSheet = binding.bottomSheetDetails
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
        bottomSheetBehavior.isHideable = true
        bottomSheetBehavior.peekHeight = 0
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN

        bottomSheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                backPressedCallback.isEnabled = (newState != BottomSheetBehavior.STATE_HIDDEN)

                // Liste her açıldığında veya kapandığında grafiği temizle (Marker'ı kaldır)
                binding.barChartComparison.highlightValues(null)
                updateChartSelection(-1, -1)
            }
            override fun onSlide(bottomSheet: View, slideOffset: Float) {}
        })

        binding.rvDetails.layoutManager = LinearLayoutManager(requireContext())
        detailAdapter = TransactionDetailAdapter(sharedViewModel, viewLifecycleOwner) { item ->
            showTransactionDetailDialog(item)
        }
        binding.rvDetails.adapter = detailAdapter

        binding.rvDetailsMonth1.layoutManager = LinearLayoutManager(requireContext())
        detailAdapterMonth1 = TransactionDetailAdapter(sharedViewModel, viewLifecycleOwner) { item ->
            showTransactionDetailDialog(item)
        }
        detailAdapterMonth1.isCompactMode = true
        binding.rvDetailsMonth1.adapter = detailAdapterMonth1

        binding.rvDetailsMonth2.layoutManager = LinearLayoutManager(requireContext())
        detailAdapterMonth2 = TransactionDetailAdapter(sharedViewModel, viewLifecycleOwner) { item ->
            showTransactionDetailDialog(item)
        }
        detailAdapterMonth2.isCompactMode = true
        binding.rvDetailsMonth2.adapter = detailAdapterMonth2
    }

    private fun setupChart() {
        binding.barChartComparison.apply {
            setNoDataText("")
            description.isEnabled = false
            legend.isEnabled = false

            val typedValue = android.util.TypedValue()
            requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
            val textColor = typedValue.data
            
            xAxis.apply {
                position = XAxis.XAxisPosition.BOTTOM
                setDrawGridLines(false)
                this.textColor = textColor
                textSize = 10f
                granularity = 1f
                setDrawLabels(false)
            }
            
            axisLeft.isEnabled = false
            setExtraTopOffset(60f)
            extraBottomOffset = 25f
            
            // Değerleri 45 derece eğik yazmak için özel renderer
            renderer = RotatedBarValueRenderer(this, animator, viewPortHandler)
            
            setExtraOffsets(5f, 60f, 5f, 25f)
            
            axisRight.isEnabled = false
            setDragEnabled(false)
            setScaleEnabled(false)
            setPinchZoom(false)
            setDoubleTapToZoomEnabled(false)
            setDrawGridBackground(false)
            setDrawValueAboveBar(true)
            description.isEnabled = false
            isHapticFeedbackEnabled = true
            isHighlightPerDragEnabled = true
            setHighlightPerTapEnabled(true)
            marker = CustomChartMarker(requireContext())
            
            // Dokunma yönetimini iyileştirelim.
            // OnChartGestureListener ile scroll kesilmesini yönetiyoruz.
            onChartGestureListener = object : OnChartGestureListener {
                override fun onChartGestureStart(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
                    // Touch Intercept yönetimi OnTouchListener içinde yapılıyor
                }
                override fun onChartGestureEnd(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
                    binding.mainScrollView.requestDisallowInterceptTouchEvent(false)
                    // Parmağı çekince marker'ı gizle ve etiketleri geri getir
                    highlightValues(null)
                    updateChartSelection(-1, -1)
                }
                override fun onChartLongPressed(me: MotionEvent?) {}
                override fun onChartDoubleTapped(me: MotionEvent?) {}
                override fun onChartSingleTapped(me: MotionEvent?) {
                    me?.let {
                        val h = getHighlightByTouchPoint(it.x, it.y)
                        if (h != null) {
                            val e = data?.getEntryForHighlight(h)
                            if (e is BarEntry) {
                                // Seçimi temizle ve listeyi aç
                                highlightValues(null)
                                updateChartSelection(-1, -1)
                                if (currentFilterType == FilterType.CATEGORY || currentStatsType == StatsType.SAVING) {
                                    showDetailsForMonth(h.dataSetIndex, e.x.toInt())
                                } else {
                                    showDetailsForMember(e.x.toInt())
                                }
                            }
                        }
                    }
                }
                override fun onChartFling(me1: MotionEvent?, me2: MotionEvent?, velocityX: Float, velocityY: Float) {}
                override fun onChartScale(me: MotionEvent?, scaleX: Float, scaleY: Float) {}
                override fun onChartTranslate(me: MotionEvent?, dX: Float, dY: Float) {}
            }

            setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
                override fun onValueSelected(e: Entry?, h: Highlight?) {
                    if (h != null) {
                        updateChartSelection(h.x.toInt(), h.dataSetIndex)
                    }
                }
                override fun onNothingSelected() {
                    updateChartSelection(-1, -1)
                }
            })

            setOnTouchListener { v, event ->
                // Liste açıkken grafikle etkileşimi engelle
                if (isBottomSheetOpen()) {
                    return@setOnTouchListener true
                }

                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        val h = getHighlightByTouchPoint(event.x, event.y)
                        if (h != null) {
                            highlightValue(h, true)
                            updateChartSelection(h.x.toInt(), h.dataSetIndex)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = abs(event.x - downX)
                        val dy = abs(event.y - downY)
                        if (dy > dx && dy > mTouchSlop) {
                            v.parent.requestDisallowInterceptTouchEvent(false)
                        } else {
                            v.parent.requestDisallowInterceptTouchEvent(true)
                            val h = getHighlightByTouchPoint(event.x, event.y)
                            if (h != null) {
                                highlightValue(h, true)
                                updateChartSelection(h.x.toInt(), h.dataSetIndex)
                            } else {
                                highlightValues(null)
                                updateChartSelection(-1, -1)
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        highlightValues(null)
                        // Marker'ı anında gizlemek için chart'a tekrar çizim yaptırıyoruz
                        invalidate()
                        updateChartSelection(-1, -1)
                        v.parent.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
            invalidate()
        }
    }

    private fun updateChartSelection(highlightedIndex: Int, dataSetIndex: Int) {
        val chart = binding.barChartComparison
        val data = chart.data ?: return
        
        // Önceki seçimle aynıysa gereksiz invalidate yapma
        if (highlightedIndex == lastHighlightedIndex && dataSetIndex == lastHighlightedDataSetIndex) return

        var feedbackTriggered = false

        for (i in 0 until data.dataSetCount) {
            val dataSet = data.getDataSetByIndex(i) as? BarDataSet ?: continue
            
            val baseColors = if (data.dataSetCount > 1) {
                listOf(if (i == 0) Color.parseColor("#42A5F5") else Color.parseColor("#FFA726"))
            } else {
                getChartColors()
            }
            
            // Değer etiketlerini (çapraz yazılar) her zaman GÖSTER, 
            // SADECE bir bara basılı tutulurken (marker çıkınca) gizle.
            dataSet.setDrawValues(highlightedIndex == -1)

            if (highlightedIndex != -1) {
                val colors = ArrayList<Int>()
                for (j in 0 until dataSet.entryCount) {
                    val color = baseColors[j % baseColors.size]
                    if (i == dataSetIndex && j == highlightedIndex) {
                        // Seçilen barı vurgula (renk tonunu değiştir)
                        colors.add(Color.argb(120, Color.red(color), Color.green(color), Color.blue(color)))
                        feedbackTriggered = true
                    } else {
                        colors.add(color)
                    }
                }
                dataSet.setColors(colors)
            } else {
                // Seçim yoksa orijinal renklere dön
                dataSet.setColors(baseColors)
            }
        }
        
        if (highlightedIndex != -1 && feedbackTriggered) {
            chart.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        
        lastHighlightedIndex = highlightedIndex
        lastHighlightedDataSetIndex = dataSetIndex
        lastBottomSheetVisibleState = isBottomSheetOpen()

        chart.invalidate()
    }

    /**
     * Grafikteki tüm seçimleri, markerları ve etiketleri temizleyen yardımcı fonksiyon.
     * Kullanıcı isteği üzerine detay listesi açılıp kapandığında çağrılır.
     */
    private fun clearChartVisuals() {
        binding.barChartComparison.highlightValues(null)
        // updateChartSelection içinde BottomSheet durumuna göre etiketler gizlenecektir
        updateChartSelection(-1, -1)
        binding.barChartComparison.invalidate()
    }

    private fun setupRecyclerView() {
        binding.rvCategoryComparison.layoutManager = LinearLayoutManager(context)
        binding.rvCategoryComparison.adapter = comparisonAdapter
    }

    private fun setupDataObservers() {
        sharedViewModel.preferredDay.observe(viewLifecycleOwner) { day ->
            if (preferredDay == -1 || preferredDay != day) {
                val isFirstLoad = preferredDay == -1
                preferredDay = day
                
                if (isFirstLoad) {
                    val activeMonth = Calendar.getInstance().apply {
                        val currentDay = get(Calendar.DAY_OF_MONTH)
                        if (currentDay < day) {
                            add(Calendar.MONTH, -1)
                        }
                        set(Calendar.DAY_OF_MONTH, 1)
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    
                    calendar2.timeInMillis = activeMonth.timeInMillis
                    
                    calendar1.timeInMillis = activeMonth.timeInMillis
                    calendar1.add(Calendar.MONTH, -1)
                    
                    updateMonthViews()
                }
                loadData()
            }
        }

        val p1LiveData: LiveData<List<Payment>> = combinedDateRanges.switchMap { ranges ->
            paymentViewModel.getPaymentsIncludingOverdue(ranges.first.first, ranges.first.second, FilterMode.ALL)
        }
        val p2LiveData: LiveData<List<Payment>> = combinedDateRanges.switchMap { ranges ->
            paymentViewModel.getPaymentsIncludingOverdue(ranges.second.first, ranges.second.second, FilterMode.ALL)
        }

        MediatorLiveData<Unit>().apply {
            addSource(p1LiveData) { value = Unit }
            addSource(p2LiveData) { value = Unit }
            addSource(incomeViewModel.allIncomes) { value = Unit }
        }.observe(viewLifecycleOwner) {
            val p1 = p1LiveData.value
            val p2 = p2LiveData.value
            val allIncomes = incomeViewModel.allIncomes.value
            val ranges = combinedDateRanges.value

            if (p1 != null && p2 != null && allIncomes != null && ranges != null) {
                processData(p1, p2, allIncomes, ranges)
            }
        }

        sharedViewModel.memberMap.observe(viewLifecycleOwner) { map ->
            val nonNullMap = map ?: emptyMap()
            detailAdapter.setMemberMap(nonNullMap)
            detailAdapterMonth1.setMemberMap(nonNullMap)
            detailAdapterMonth2.setMemberMap(nonNullMap)
        }

        // İlk yüklemede cache'ten varsa alalım
        sharedViewModel.memberMap.value?.let { map ->
            detailAdapter.setMemberMap(map)
            detailAdapterMonth1.setMemberMap(map)
            detailAdapterMonth2.setMemberMap(map)
        }
    }

    private fun computeIncludedIncomesForRange(allIncomes: List<Income>, startMillis: Long, endMillis: Long): List<Income> {
        val startCal = Calendar.getInstance().apply { timeInMillis = startMillis }
        val endCal = Calendar.getInstance().apply { timeInMillis = endMillis }

        val included = mutableListOf<Income>()
        for (income in allIncomes) {
            if (income.isRecurring && income.dayOfMonth > 0) {
                var found = false
                for (offset in 0..1) {
                    val occCal = startCal.clone() as Calendar
                    occCal.add(Calendar.MONTH, offset)
                    val occDay = minOf(income.dayOfMonth, occCal.getActualMaximum(Calendar.DAY_OF_MONTH))
                    occCal.set(Calendar.DAY_OF_MONTH, occDay)
                    occCal.set(Calendar.HOUR_OF_DAY, 0); occCal.set(Calendar.MINUTE, 0); occCal.set(Calendar.SECOND, 0); occCal.set(Calendar.MILLISECOND, 0)
                    val occMillis = occCal.timeInMillis
                    if (occMillis in startMillis until (endMillis + 1)) {
                        val started = occMillis >= income.createdAt
                        val notEnded = income.endDate?.let { occMillis < it } ?: true
                        if (started && notEnded) { found = true; break }
                    }
                }
                if (found) included.add(income)
            } else {
                if (income.createdAt in startMillis until (endMillis + 1)) included.add(income)
            }
        }
        return included
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupListeners() {
        binding.cardMonth1.setOnClickListener {
            showMonthYearPickerDialog(calendar1) {
                updateMonthViews()
                loadData()
            }
        }

        binding.cardMonth2.setOnClickListener {
            showMonthYearPickerDialog(calendar2) {
                updateMonthViews()
                loadData()
            }
        }

        binding.btnPrevMonth1.setOnClickListener {
            calendar1.add(Calendar.MONTH, -1)
            shouldAnimateChart = true
            updateMonthViews()
            loadData()
        }

        binding.btnNextMonth1.setOnClickListener {
            calendar1.add(Calendar.MONTH, 1)
            shouldAnimateChart = true
            updateMonthViews()
            loadData()
        }

        binding.btnPrevMonth2.setOnClickListener {
            calendar2.add(Calendar.MONTH, -1)
            shouldAnimateChart = true
            updateMonthViews()
            loadData()
        }

        binding.btnNextMonth2.setOnClickListener {
            calendar2.add(Calendar.MONTH, 1)
            shouldAnimateChart = true
            updateMonthViews()
            loadData()
        }

        binding.btnSwapMonths.setOnClickListener {
            val tempTime = calendar1.timeInMillis
            calendar1.timeInMillis = calendar2.timeInMillis
            calendar2.timeInMillis = tempTime
            
            shouldAnimateChart = true
            updateMonthViews()
            loadData()
        }

        binding.btnPrevMode.setOnClickListener {
            navigateToYearly()
        }

        binding.btnNextMode.setOnClickListener {
            navigateToYearly()
        }

        binding.tvViewMode.setOnClickListener {
            navigateToYearly()
        }

        val swipeListener = object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                isSwipeInAction = false
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX
                
                // Dikey kaydırma baskınsa ve eşik değerini aştıysa swipe olarak kabul et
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
                // Hızlı kaydırma (fling) durumunda da kontrol et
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
                    // Sadece bu View üzerindeyken parent'ın (NestedScrollView) dokunmaları kesmesini engelle
                    binding.mainScrollView.requestDisallowInterceptTouchEvent(true)
                    downX = event.x
                    downY = event.y
                    isSwipeInAction = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    
                    // Yatay kaydırma dikeyden çok daha fazlaysa, NestedScrollView'un kontrolü ele almasına izin ver (Scroll için)
                    // Ancak bizim swipe'larımız dikey olduğu için dikey hareket baskınsa bizde kalsın.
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

        binding.cardMonth1.setOnTouchListener(touchListener)
        binding.cardMonth2.setOnTouchListener(touchListener)
        binding.cardModePicker.setOnTouchListener(touchListener)
        binding.tvViewMode.setOnTouchListener(touchListener)
        binding.btnPrevMode.setOnTouchListener(touchListener)
        binding.btnNextMode.setOnTouchListener(touchListener)
        binding.btnPrevMonth1.setOnTouchListener(touchListener)
        binding.btnNextMonth1.setOnTouchListener(touchListener)
        binding.btnPrevMonth2.setOnTouchListener(touchListener)
        binding.btnNextMonth2.setOnTouchListener(touchListener)

        binding.btnExportPdf.setOnClickListener {
            exportToPdf()
        }

        binding.toggleGroupStatsType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val newStatsType = if (checkedId == R.id.btn_stats_expense) StatsType.EXPENSE else StatsType.SAVING
                if (newStatsType != currentStatsType) {
                    currentStatsType = newStatsType
                    shouldAnimateChart = true
                    updateUI()
                }
            }
        }

        binding.toggleFilterType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val newFilterType = if (checkedId == R.id.btn_filter_category) FilterType.CATEGORY else FilterType.MEMBER
                if (newFilterType != currentFilterType) {
                    currentFilterType = newFilterType
                    shouldAnimateChart = true
                    if (newFilterType == FilterType.CATEGORY) {
                        selectedMemberUids.clear()
                        binding.tvFilterTitle.text = "Kategori Bazlı Filtreleme"
                    } else {
                        binding.tvFilterTitle.text = "Kişi Bazlı Filtreleme"
                        selectedMemberUids.clear()
                    }
                    updateCategoryChips()
                    updateUI()
                }
            }
        }
    }

    private fun handleSwipe(event: MotionEvent, isUp: Boolean) {
        val x = event.rawX.toInt()
        val y = event.rawY.toInt()

        val location1 = IntArray(2)
        binding.cardMonth1.getLocationOnScreen(location1)
        val rect1 = android.graphics.Rect(location1[0], location1[1], location1[0] + binding.cardMonth1.width, location1[1] + binding.cardMonth1.height)

        val location2 = IntArray(2)
        binding.cardMonth2.getLocationOnScreen(location2)
        val rect2 = android.graphics.Rect(location2[0], location2[1], location2[0] + binding.cardMonth2.width, location2[1] + binding.cardMonth2.height)

        val locationMode = IntArray(2)
        binding.cardModePicker.getLocationOnScreen(locationMode)
        val rectMode = android.graphics.Rect(locationMode[0], locationMode[1], locationMode[0] + binding.cardModePicker.width, locationMode[1] + binding.cardModePicker.height)

        val btnPrev1Loc = IntArray(2); binding.btnPrevMonth1.getLocationOnScreen(btnPrev1Loc)
        val rectPrev1 = android.graphics.Rect(btnPrev1Loc[0], btnPrev1Loc[1], btnPrev1Loc[0] + binding.btnPrevMonth1.width, btnPrev1Loc[1] + binding.btnPrevMonth1.height)

        val btnNext1Loc = IntArray(2); binding.btnNextMonth1.getLocationOnScreen(btnNext1Loc)
        val rectNext1 = android.graphics.Rect(btnNext1Loc[0], btnNext1Loc[1], btnNext1Loc[0] + binding.btnNextMonth1.width, btnNext1Loc[1] + binding.btnNextMonth1.height)

        val btnPrev2Loc = IntArray(2); binding.btnPrevMonth2.getLocationOnScreen(btnPrev2Loc)
        val rectPrev2 = android.graphics.Rect(btnPrev2Loc[0], btnPrev2Loc[1], btnPrev2Loc[0] + binding.btnPrevMonth2.width, btnPrev2Loc[1] + binding.btnPrevMonth2.height)

        val btnNext2Loc = IntArray(2); binding.btnNextMonth2.getLocationOnScreen(btnNext2Loc)
        val rectNext2 = android.graphics.Rect(btnNext2Loc[0], btnNext2Loc[1], btnNext2Loc[0] + binding.btnNextMonth2.width, btnNext2Loc[1] + binding.btnNextMonth2.height)

        when {
            rect1.contains(x, y) || rectPrev1.contains(x, y) || rectNext1.contains(x, y) -> {
                calendar1.add(Calendar.MONTH, if (isUp) 1 else -1)
                shouldAnimateChart = true
                updateMonthViews()
                loadData()
            }
            (rect2.contains(x, y) || rectPrev2.contains(x, y) || rectNext2.contains(x, y)) && binding.cardMonth2.visibility == View.VISIBLE -> {
                calendar2.add(Calendar.MONTH, if (isUp) 1 else -1)
                shouldAnimateChart = true
                updateMonthViews()
                loadData()
            }
            rectMode.contains(x, y) -> {
                navigateToYearly()
            }
        }
    }

    private fun navigateToYearly() {
        findNavController().navigate(R.id.action_monthlyComparisonFragment_to_yearlyComparisonFragment)
    }

    private fun exportToPdf() {
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val householdName = sharedViewModel.householdName.value ?: "Bireysel"

        if (currentStatsType == StatsType.EXPENSE) {
            if (currentFilterType == FilterType.MEMBER) {
                val members = sharedViewModel.householdMembers.value ?: emptyList()
                val payments = paymentsMonth1
                val memberSpending = mutableMapOf<String, Double>()

                members.forEach { m ->
                    val uid = m["uid"] as? String ?: ""
                    if (uid.isNotEmpty()) memberSpending[uid] = 0.0
                }

                payments.forEach { p ->
                    val uid = p.paidBy ?: p.createdBy ?: ""
                    if (uid.isNotEmpty() && memberSpending.containsKey(uid)) {
                        memberSpending[uid] = (memberSpending[uid] ?: 0.0) + p.amount
                    }
                }

                val targetUids = if (selectedMemberUids.isNotEmpty()) selectedMemberUids.toList() else memberSpending.keys.toList()
                val filteredMemberSpending = targetUids.map { it to (memberSpending[it] ?: 0.0) }
                    .filter { if (selectedMemberUids.isEmpty()) it.second > 0 || memberSpending.values.sum() == 0.0 else true }
                    .sortedByDescending { it.second }
                
                val total = filteredMemberSpending.sumOf { it.second }

                if (filteredMemberSpending.isEmpty()) {
                    requireContext().showCustomToast("Herhangi bir veri bulunamadığından rapor alamazsınız.", R.drawable.uygulama_logosu)
                    return
                }

                val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
                val householdName = sharedViewModel.householdName.value ?: "Bireysel"
                
                val comparisonItems = filteredMemberSpending.map { (uid, amount) ->
                    // Kişiye ait kategorileri bul (Rapor için)
                    val memberCategories = payments
                        .filter { (it.paidBy ?: it.createdBy) == uid }
                        .groupBy { CategoryUtils.normalizeCategory(it.category) }
                        .mapValues { it.value.sumOf { p -> p.amount } }
                        .toList()
                        .sortedByDescending { it.second }

                    PdfReportManager.ComparisonReportItem(
                        category = memberMap[uid] ?: "Üye",
                        amount1 = 0.0,
                        amount2 = amount,
                        percentageChange = if (total > 0) (amount / total) * 100 else 0.0,
                        memberCategoryBreakdown = memberCategories
                    )
                }

                val monthName = monthYearFormat.format(calendar1.time)

                pdfReportManager.generateComparisonReport(
                    month1Name = monthName,
                    month2Name = monthName,
                    total1 = 0.0,
                    total2 = total,
                    analysisText = lastAnalysisText,
                    comparisonItems = comparisonItems,
                    isSavingReport = false,
                    members = memberMap,
                    householdName = householdName,
                    isMemberReport = true
                )
            } else {
                val allItems = getAllComparisonItems()
                val filteredItems = if (currentFilterType == FilterType.CATEGORY) {
                    allItems.filter { selectedCategories.contains(it.category) }
                } else allItems

                pdfReportManager.generateComparisonReport(
                    month1Name = monthYearFormat.format(calendar1.time),
                    month2Name = monthYearFormat.format(calendar2.time),
                    total1 = paymentsMonth1.sumOf { it.amount },
                    total2 = paymentsMonth2.sumOf { it.amount },
                    analysisText = lastAnalysisText,
                    comparisonItems = filteredItems.map {
                        PdfReportManager.ComparisonReportItem(
                            it.category, 
                            it.amount1, 
                            it.amount2, 
                            it.percentageChange,
                            memberCategoryBreakdown = it.memberCategoryBreakdown
                        )
                    },
                    isSavingReport = false,
                    members = memberMap,
                    householdName = householdName
                )
            }
        } else {
            val totalIncome1 = incomesMonth1.sumOf { it.amount }
            val totalExpense1 = paymentsMonth1.sumOf { it.amount }
            val balance1 = totalIncome1 - totalExpense1

            val totalIncome2 = incomesMonth2.sumOf { it.amount }
            val totalExpense2 = paymentsMonth2.sumOf { it.amount }
            val balance2 = totalIncome2 - totalExpense2

            val savingItems = listOf(
                PdfReportManager.ComparisonReportItem(
                    category = "Gelir",
                    amount1 = totalIncome1,
                    amount2 = totalIncome2,
                    percentageChange = if (totalIncome1 > 0) ((totalIncome2 - totalIncome1) / totalIncome1) * 100 else 0.0
                ),
                PdfReportManager.ComparisonReportItem(
                    category = "Gider",
                    amount1 = totalExpense1,
                    amount2 = totalExpense2,
                    percentageChange = if (totalExpense1 > 0) ((totalExpense2 - totalExpense1) / totalExpense1) * 100 else 0.0
                ),
                PdfReportManager.ComparisonReportItem(
                    category = "Tasarruf",
                    amount1 = balance1,
                    amount2 = balance2,
                    percentageChange = if (balance1 != 0.0) ((balance2 - balance1) / Math.abs(balance1)) * 100 else 0.0
                )
            )

            pdfReportManager.generateComparisonReport(
                month1Name = monthYearFormat.format(calendar1.time),
                month2Name = monthYearFormat.format(calendar2.time),
                total1 = balance1,
                total2 = balance2,
                analysisText = lastAnalysisText,
                comparisonItems = savingItems,
                isSavingReport = true,
                members = memberMap,
                householdName = householdName
            )
        }
    }

    private fun loadData() {
        val r1 = getStartAndEndMillis(calendar1)
        val r2 = getStartAndEndMillis(calendar2)
        combinedDateRanges.value = Pair(r1, r2)
    }

    private fun getStartAndEndMillis(calendar: Calendar): Pair<Long, Long> {
        val day = if (preferredDay != -1) preferredDay else 1
        
        val start = calendar.clone() as Calendar
        start.set(Calendar.DAY_OF_MONTH, minOf(day, start.getActualMaximum(Calendar.DAY_OF_MONTH)))
        start.set(Calendar.HOUR_OF_DAY, 0)
        start.set(Calendar.MINUTE, 0)
        start.set(Calendar.SECOND, 0)
        start.set(Calendar.MILLISECOND, 0)

        val end = start.clone() as Calendar
        end.add(Calendar.MONTH, 1)
        end.add(Calendar.MILLISECOND, -1)

        return Pair(start.timeInMillis, end.timeInMillis)
    }

    private fun processData(p1: List<Payment>, p2: List<Payment>, allIncomes: List<Income>, ranges: Pair<Pair<Long, Long>, Pair<Long, Long>>) {
        dataProcessingJob?.cancel()
        dataProcessingJob = lifecycleScope.launch(Dispatchers.Default) {
            val i1 = computeIncludedIncomesForRange(allIncomes, ranges.first.first, ranges.first.second)
            val i2 = computeIncludedIncomesForRange(allIncomes, ranges.second.first, ranges.second.second)

            withContext(Dispatchers.Main) {
                paymentsMonth1 = p1
                paymentsMonth2 = p2
                incomesMonth1 = i1
                incomesMonth2 = i2
                updateUI()
            }
        }
    }

    private fun updateUI() {
        updateMonthNavigationUI()
        if (currentStatsType == StatsType.EXPENSE) {
            updateExpenseUI()
        } else {
            updateSavingUI()
        }

        // Grafikteki seçimleri ve marker'ı temizle
        // Veriler set edildikten sonra seçimleri ve etiketleri temizlemeliyiz
        binding.barChartComparison.highlightValues(null)
        updateChartSelection(-1, -1)
    }

    private fun updateMonthNavigationUI() {
        val isMemberFilter = currentFilterType == FilterType.MEMBER && currentStatsType == StatsType.EXPENSE
        val month2Visibility = if (isMemberFilter) View.GONE else View.VISIBLE
        
        binding.btnPrevMonth2.visibility = month2Visibility
        binding.cardMonth2.visibility = month2Visibility
        binding.btnNextMonth2.visibility = month2Visibility
        binding.btnSwapMonths.visibility = month2Visibility
        
        binding.btnPrevMonth1.visibility = View.VISIBLE
        binding.btnNextMonth1.visibility = View.VISIBLE
        
        if (isMemberFilter) {
        binding.tvLabelMonth1.text = "Gider Ayı"
        } else {
            binding.tvLabelMonth1.text = "Başlangıç Ayı"
        }
    }

    private fun updateExpenseUI() {
        binding.cardCategoryFilter.visibility = View.VISIBLE
        binding.tvChartTitle.text = if (currentFilterType == FilterType.MEMBER) "Kişi Bazlı Gider Dağılımı" else "Gider Karşılaştırması"
        binding.tvTotalComparisonHeader.text = "📊 Gider Karşılaştırması"

        if (currentFilterType == FilterType.MEMBER) {
            updateMemberExpenseUI()
            return
        }

        binding.cardMonth2.visibility = View.VISIBLE
        binding.btnSwapMonths.visibility = View.VISIBLE
        binding.tvLabelMonth1.text = "Başlangıç Ayı"
        binding.cvTotalMonth2.visibility = View.VISIBLE

        val allItems = getAllComparisonItems()
        
        val filteredItems = if (currentFilterType == FilterType.CATEGORY) {
            allItems.filter { selectedCategories.contains(it.category) }
        } else allItems

        val total1 = filteredItems.sumOf { it.amount1 }
        val total2 = filteredItems.sumOf { it.amount2 }

        val labels = filteredItems.map { it.category }
        val entries1 = filteredItems.mapIndexed { index, item -> BarEntry(index.toFloat(), item.amount1.toFloat()) }
        val entries2 = filteredItems.mapIndexed { index, item -> BarEntry(index.toFloat(), item.amount2.toFloat()) }

        updateChart(entries1, entries2, labels, "Gider", shouldAnimateChart)

        binding.tvTotalMonth1Amount.text = String.format(Locale("tr"), "%,.2f ₺", total1)
        binding.tvTotalMonth2Amount.text = String.format(Locale("tr"), "%,.2f ₺", total2)

        val visibility = if (filteredItems.isNotEmpty()) View.VISIBLE else View.GONE
        binding.layoutTotalComparison.visibility = visibility
        binding.tvTotalComparisonHeader.visibility = visibility
        
        binding.rvCategoryComparison.visibility = visibility
        binding.tvCategoryComparisonLabel.visibility = visibility
        binding.tvCategoryComparisonLabel.text = "📊 Kategori Bazlı Değişim"
        binding.tvAnalysisText.visibility = visibility

        loadRecyclerViewProgressively(filteredItems)

        val diff = total2 - total1
        val percent = if (total1 > 0) (diff / total1) * 100 else 0.0
        val trend = if (diff >= 0) "Artış" else "Azalış"
        val color = if (diff >= 0) "#F44336" else "#4CAF50"

        val fmtShort = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = 0
        }
        
        val diffs = filteredItems.map { it to (it.amount2 - it.amount1) }
        val maxIncrease = diffs.filter { it.second > 0 }.maxByOrNull { it.second }
        val maxDecrease = diffs.filter { it.second < 0 }.minByOrNull { it.second }

        var analysis = "• <b>Dönem:</b> ${monthYearFormat.format(calendar1.time)} - ${monthYearFormat.format(calendar2.time)}<br/>" +
                       "• <b>Değişim Oranı:</b> <font color='$color'>%${String.format("%.1f", abs(percent))} $trend</font><br/>" +
                       "• <b>Değişim Tutarı:</b> <font color='$color'>${if (diff >= 0) "+" else ""}${String.format(Locale("tr"), "%,.2f ₺", diff)}</font>"
        
        maxIncrease?.let {
            analysis += "<br/>• <b>En Çok Artış:</b> ${it.first.category} (${fmtShort.format(it.second)} ₺)"
        }
        maxDecrease?.let {
            analysis += "<br/>• <b>En Çok Azalış:</b> ${it.first.category} (${fmtShort.format(abs(it.second))} ₺)"
        }
        
        lastAnalysisText = analysis
        binding.tvAnalysisText.text = android.text.Html.fromHtml(analysis, android.text.Html.FROM_HTML_MODE_COMPACT)
        
        shouldAnimateChart = false
    }

    private fun updateMemberExpenseUI() {
        val month1Name = monthYearFormat.format(calendar1.time)
        binding.tvTotalMonth1Name.text = month1Name

        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val members = sharedViewModel.householdMembers.value ?: emptyList()

        val payments = paymentsMonth1
        val memberSpending = mutableMapOf<String, Double>()

        members.forEach { m ->
            val uid = m["uid"] as? String ?: ""
            if (uid.isNotEmpty()) memberSpending[uid] = 0.0
        }

        payments.forEach { p ->
            val uid = p.paidBy ?: p.createdBy ?: ""
            if (uid.isNotEmpty() && memberSpending.containsKey(uid)) {
                memberSpending[uid] = (memberSpending[uid] ?: 0.0) + p.amount
            }
        }

        val targetUids = if (selectedMemberUids.isNotEmpty()) {
            selectedMemberUids.toList()
        } else {
            memberSpending.keys.toList()
        }

        val totalSpending = memberSpending.values.sum()
        val filteredMemberSpending = targetUids.map { it to (memberSpending[it] ?: 0.0) }
            .filter { 
                if (selectedMemberUids.isEmpty()) {
                    it.second > 0 || totalSpending == 0.0
                } else true 
            }
            .sortedByDescending { it.second }

        displayedMemberUids = filteredMemberSpending.map { it.first }
        val labels = filteredMemberSpending.map { memberMap[it.first] ?: "Üye" }
        val entries = filteredMemberSpending.mapIndexed { index, pair ->
            BarEntry(index.toFloat(), pair.second.toFloat())
        }

        updateGenericChart(entries, labels, "Gider", shouldAnimateChart)

        val total = filteredMemberSpending.sumOf { it.second }
        binding.tvTotalMonth1Amount.text = String.format(Locale("tr"), "%,.2f ₺", total)

        binding.layoutTotalComparison.visibility = View.GONE
        binding.tvTotalComparisonHeader.visibility = View.GONE

        val visibility = if (filteredMemberSpending.isNotEmpty()) View.VISIBLE else View.GONE
        binding.rvCategoryComparison.visibility = visibility
        binding.tvCategoryComparisonLabel.visibility = visibility
        binding.tvCategoryComparisonLabel.text = "📊 Kişi Giderleri"
        binding.tvAnalysisText.visibility = visibility

        val items = filteredMemberSpending.map { (uid, amount) ->
            val member = members.find { (it["uid"] as? String) == uid }
            
            // Kişiye ait kategorileri bul
            val memberCategories = payments
                .filter { (it.paidBy ?: it.createdBy) == uid }
                .groupBy { CategoryUtils.normalizeCategory(it.category) }
                .mapValues { it.value.sumOf { p -> p.amount } }
                .toList()
                .sortedByDescending { it.second }

            CategoryComparisonItem(
                category = memberMap[uid] ?: "Üye",
                amount1 = 0.0,
                amount2 = amount,
                percentageChange = if (total > 0) (amount / total) * 100 else 0.0,
                photoUrl = member?.get("photoUrl") as? String,
                memberCategoryBreakdown = memberCategories,
                memberUid = uid
            )
        }
        loadRecyclerViewProgressively(items)

        val analysis = "• <b>Dönem:</b> $month1Name<br/>" +
                       "• <b>Toplam Gider:</b> ${String.format(Locale("tr"), "%,.2f ₺", total)}<br/>" +
                       "• <b>Katılımcı Sayısı:</b> ${filteredMemberSpending.size}"
        lastAnalysisText = analysis
        binding.tvAnalysisText.text = android.text.Html.fromHtml(analysis, android.text.Html.FROM_HTML_MODE_COMPACT)
        
        shouldAnimateChart = false
    }

    private fun updateSavingUI() {
        binding.cardMonth2.visibility = View.VISIBLE
        binding.btnSwapMonths.visibility = View.VISIBLE
        binding.tvLabelMonth1.text = "Başlangıç Ayı"
        binding.cvTotalMonth2.visibility = View.VISIBLE
        binding.cardCategoryFilter.visibility = View.GONE
        binding.tvChartTitle.text = "Tasarruf Karşılaştırması"
        binding.tvTotalComparisonHeader.text = "📊 Tasarruf Karşılaştırması"
        binding.rvCategoryComparison.visibility = View.GONE
        binding.tvCategoryComparisonLabel.visibility = View.GONE

        val totalIncome1 = incomesMonth1.sumOf { it.amount }
        val totalExpense1 = paymentsMonth1.sumOf { it.amount }
        val balance1 = totalIncome1 - totalExpense1

        val totalIncome2 = incomesMonth2.sumOf { it.amount }
        val totalExpense2 = paymentsMonth2.sumOf { it.amount }
        val balance2 = totalIncome2 - totalExpense2

        val entries1 = listOf(BarEntry(0f, balance1.toFloat()))
        val entries2 = listOf(BarEntry(0f, balance2.toFloat()))
        updateChart(entries1, entries2, listOf("Tasarruf"), "Tasarruf", shouldAnimateChart)

        binding.tvTotalMonth1Amount.text = String.format(Locale("tr"), "%,.2f ₺", balance1)
        binding.tvTotalMonth2Amount.text = String.format(Locale("tr"), "%,.2f ₺", balance2)

        binding.layoutTotalComparison.visibility = View.VISIBLE
        binding.tvTotalComparisonHeader.visibility = View.VISIBLE
        binding.tvAnalysisText.visibility = View.VISIBLE

        val diff = balance2 - balance1
        val color = if (diff >= 0) "#4CAF50" else "#F44336"
        val trend = if (diff >= 0) "Artış" else "Azalış"
        val percent = if (balance1 != 0.0) ((balance2 - balance1) / Math.abs(balance1)) * 100 else if (balance2 != 0.0) 100.0 else 0.0

        val analysis = "• <b>Dönem:</b> ${monthYearFormat.format(calendar1.time)} - ${monthYearFormat.format(calendar2.time)}<br/>" +
                       "• <b>${monthYearFormat.format(calendar1.time)} Tasarruf:</b> ${String.format(Locale("tr"), "%,.2f ₺", balance1)}<br/>" +
                       "• <b>${monthYearFormat.format(calendar2.time)} Tasarruf:</b> ${String.format(Locale("tr"), "%,.2f ₺", balance2)}<br/>" +
                       "• <b>Değişim Oranı:</b> <font color='$color'>%${String.format("%.1f", abs(percent))} $trend</font><br/>" +
                       "• <b>Değişim Tutarı:</b> <font color='$color'>${if (diff >= 0) "+" else ""}${String.format(Locale("tr"), "%,.2f ₺", diff)}</font>"
        
        lastAnalysisText = analysis
        binding.tvAnalysisText.text = android.text.Html.fromHtml(analysis, android.text.Html.FROM_HTML_MODE_COMPACT)
        
        shouldAnimateChart = false
    }

    private fun updateChart(entries1: List<BarEntry>, entries2: List<BarEntry>, labels: List<String>, label: String, animate: Boolean) {
        val chart = binding.barChartComparison
        
        val currentTotal1 = entries1.sumOf { it.y.toDouble() }
        val currentTotal2 = entries2.sumOf { it.y.toDouble() }
        if (currentTotal1 == lastChartTotal1 && currentTotal2 == lastChartTotal2 && label == lastChartLabel && !animate) {
            return
        }
        lastChartTotal1 = currentTotal1
        lastChartTotal2 = currentTotal2
        lastChartLabel = label

        val month1Name = monthYearFormat.format(calendar1.time)
        val month2Name = monthYearFormat.format(calendar2.time)

        val color1 = Color.parseColor("#42A5F5")
        val color2 = Color.parseColor("#FFA726")

        val set1 = BarDataSet(entries1, month1Name)
        set1.color = color1
        set1.highLightAlpha = 0
        set1.setDrawValues(true)
        val typedValue = android.util.TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
        val textColor = typedValue.data
        set1.valueTextColor = textColor
        set1.valueTextSize = 9.5f

        val set2 = BarDataSet(entries2, month2Name)
        set2.color = color2
        set2.highLightAlpha = 0
        set2.setDrawValues(true)
        set2.valueTextColor = textColor
        set2.valueTextSize = 9.5f

        val data = BarData(set1, set2)
        data.setValueFormatter(object : com.github.mikephil.charting.formatter.ValueFormatter() {
            override fun getBarLabel(barEntry: BarEntry?): String {
                if (barEntry == null || barEntry.y == 0f) return ""
                return String.format(Locale("tr"), "%,.0f ₺", barEntry.y)
            }
        })
        val groupSpace = 0.2f
        val barSpace = 0.05f
        val barWidth = 0.35f
        data.barWidth = barWidth
        
        chart.setFitBars(false)
        chart.data = data
        
        val groupCount = labels.size.toFloat()

        chart.xAxis.apply {
            valueFormatter = IndexAxisValueFormatter(labels)
            setDrawLabels(true)
            this.textColor = textColor
            granularity = 1f
            setCenterAxisLabels(true)
            axisMinimum = 0f
            axisMaximum = groupCount
            labelRotationAngle = 0f
        }
        
        chart.groupBars(0f, groupSpace, barSpace)
        displayedCategories = labels
        
        // Kaydırmayı kaldırıp tümünü sığdırıyoruz
        chart.setFitBars(true)
        
        updateLegend(listOf(month1Name to color1, month2Name to color2))
        
        if (animate) {
            chart.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            chart.animateY(1000, Easing.EaseInOutQuad)
        }
        chart.invalidate()
    }

    private fun updateGenericChart(entries: List<BarEntry>, labels: List<String>, label: String, animate: Boolean) {
        val chart = binding.barChartComparison
        val memberColors = listOf(
            Color.parseColor("#00BCD4"), // Turquoise (Turkuaz)
            Color.parseColor("#4CAF50"), // Green (Yeşil)
            Color.parseColor("#42A5F5"), // Blue
            Color.parseColor("#FF9800"), // Orange
            Color.parseColor("#9C27B0"), // Purple
            Color.parseColor("#E91E63"), // Pink
            Color.parseColor("#009688"), // Teal
            Color.parseColor("#8BC34A")  // Light Green
        )
        val set = BarDataSet(entries, label)
        set.setColors(memberColors)
        set.highLightAlpha = 0
        set.setDrawValues(true)
        val typedValue = android.util.TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
        val textColor = typedValue.data
        set.valueTextColor = textColor
        set.valueTextSize = 9.5f

        val data = BarData(set)
        data.setValueFormatter(object : com.github.mikephil.charting.formatter.ValueFormatter() {
            override fun getBarLabel(barEntry: BarEntry?): String {
                if (barEntry == null || barEntry.y == 0f) return ""
                return String.format(Locale("tr"), "%,.0f ₺", barEntry.y)
            }
        })
        data.barWidth = 0.5f
        chart.data = data
        
        chart.xAxis.apply {
            valueFormatter = IndexAxisValueFormatter(labels)
            setDrawLabels(true)
            this.textColor = textColor
            setCenterAxisLabels(false)
            axisMinimum = -0.5f
            axisMaximum = labels.size - 0.5f
            labelRotationAngle = 0f
        }
        
        chart.setFitBars(true)
        displayedCategories = labels
        
        // Kişi bazlı dağılımda X ekseni etiketleri yeterli olduğu için legend'ı gizliyoruz
        updateLegend(emptyList())
        
        if (animate) {
            chart.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            chart.animateY(1000, Easing.EaseInOutQuad)
        }
        chart.invalidate()
    }

    private fun updateLegend(items: List<Pair<String, Int>>) {
        binding.layoutChartLegend.removeAllViews()
        if (items.isEmpty()) {
            binding.layoutChartLegend.visibility = View.GONE
            return
        }

        binding.layoutChartLegend.visibility = View.VISIBLE
        val inflater = LayoutInflater.from(requireContext())
        
        items.forEach { (label, color) ->
            val view = inflater.inflate(R.layout.item_chart_legend, binding.layoutChartLegend, false)
            view.findViewById<View>(R.id.view_color_indicator).setBackgroundColor(color)
            val tvLabel = view.findViewById<TextView>(R.id.tv_legend_category)
            tvLabel.text = label
            tvLabel.maxLines = 1
            tvLabel.ellipsize = android.text.TextUtils.TruncateAt.END
            
            view.findViewById<TextView>(R.id.tv_legend_percentage).visibility = View.GONE
            
            val params = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1.0f
            )
            view.layoutParams = params
            binding.layoutChartLegend.addView(view)
        }
    }

    private fun getChartColors(): List<Int> {
        return listOf(
            Color.parseColor("#42A5F5"), Color.parseColor("#66BB6A"),
            Color.parseColor("#FFA726"), Color.parseColor("#EF5350"),
            Color.parseColor("#AB47BC"), Color.parseColor("#26C6DA"),
            Color.parseColor("#FF7043"), Color.parseColor("#9CCC65"),
            Color.parseColor("#5C6BC0"), Color.parseColor("#EC407A")
        )
    }

    private fun getAllComparisonItems(): List<CategoryComparisonItem> {
        val catMap1 = paymentsMonth1.groupBy { CategoryUtils.normalizeCategory(it.category) }
            .mapValues { it.value.sumOf { p -> p.amount } }
        val catMap2 = paymentsMonth2.groupBy { CategoryUtils.normalizeCategory(it.category) }
            .mapValues { it.value.sumOf { p -> p.amount } }

        val allCats = (catMap1.keys + catMap2.keys).distinct()
        return allCats.map { cat ->
            val a1 = catMap1[cat] ?: 0.0
            val a2 = catMap2[cat] ?: 0.0
            val diff = a2 - a1
            val percent = if (a1 > 0) (diff / a1) * 100 else 0.0
            CategoryComparisonItem(cat, a1, a2, percent)
        }.sortedByDescending { abs(it.percentageChange) }
    }

    private fun updateCategoryChips() {
        binding.chipGroupCategories.removeAllViews()
        
        val items = if (currentFilterType == FilterType.CATEGORY) {
            allCategories
        } else {
            val members = sharedViewModel.householdMembers.value ?: emptyList()
            members.mapNotNull { it["uid"] as? String }
        }

        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

        items.forEach { item ->
            val chip = Chip(requireContext())
            chip.text = if (currentFilterType == FilterType.CATEGORY) item else (memberMap[item] ?: "Üye")
            chip.isCheckable = true
            
            if (currentFilterType == FilterType.CATEGORY) {
                chip.isChecked = selectedCategories.contains(item)
            } else {
                chip.isChecked = selectedMemberUids.contains(item)
            }
            
            chip.setOnCheckedChangeListener { _, isChecked ->
                if (currentFilterType == FilterType.CATEGORY) {
                    if (isChecked) selectedCategories.add(item) else selectedCategories.remove(item)
                } else {
                    if (isChecked) selectedMemberUids.add(item) else selectedMemberUids.remove(item)
                }
                updateChipAllState()
                shouldAnimateChart = false
                updateUI()
            }
            binding.chipGroupCategories.addView(chip)
        }
        updateChipAllState()

        binding.chipAll.setOnClickListener {
            val isChecked = binding.chipAll.isChecked
            if (currentFilterType == FilterType.CATEGORY) {
                if (isChecked) selectedCategories.addAll(allCategories) else selectedCategories.clear()
            } else {
                if (isChecked) {
                    val members = sharedViewModel.householdMembers.value ?: emptyList()
                    selectedMemberUids.addAll(members.mapNotNull { it["uid"] as? String })
                } else selectedMemberUids.clear()
            }
            updateCategoryChips()
            shouldAnimateChart = false
            updateUI()
        }
    }

    private fun updateChipAllState() {
        val totalCount = if (currentFilterType == FilterType.CATEGORY) allCategories.size else (sharedViewModel.householdMembers.value?.size ?: 0)
        val selectedCount = if (currentFilterType == FilterType.CATEGORY) selectedCategories.size else selectedMemberUids.size
        binding.chipAll.isChecked = selectedCount == totalCount
    }

    private fun updateMonthViews() {
        binding.tvMonth1.text = monthYearFormat.format(calendar1.time)
        binding.tvMonth2.text = monthYearFormat.format(calendar2.time)
        
        binding.tvTotalMonth1Name.text = monthYearFormat.format(calendar1.time)
        binding.tvTotalMonth2Name.text = monthYearFormat.format(calendar2.time)

        binding.tvDetailMonth1Name.text = monthYearFormat.format(calendar1.time)
        binding.tvDetailMonth2Name.text = monthYearFormat.format(calendar2.time)
    }

    private fun loadRecyclerViewProgressively(items: List<CategoryComparisonItem>) {
        comparisonAdapter.submitList(items)
    }

    private fun showDetailsForMemberCategory(uid: String, memberName: String, categoryName: String) {
        val monthName = monthYearFormat.format(calendar1.time)
        binding.tvDetailTitle.text = "$monthName - $memberName ($categoryName)"

        // Hem ödeyen hem kaydeden olarak filtrele (uygulama geneli mantığına uygun)
        val filteredPayments = paymentsMonth1.filter { 
            (it.paidBy ?: it.createdBy) == uid && CategoryUtils.normalizeCategory(it.category) == categoryName 
        }

        binding.rvDetails.visibility = View.VISIBLE
        binding.layoutDetailsComparison.visibility = View.GONE
        binding.tvDetailChangeSummary.visibility = View.VISIBLE

        detailAdapter.setPayments(filteredPayments, emptyList(), FilterMode.ALL)
        
        val total = filteredPayments.sumOf { it.amount }
        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        binding.tvDetailChangeSummary.text = "Kategori Toplamı: ${currencyFormat.format(total)} ₺"
        binding.tvDetailChangeSummary.setTextColor(if (isDarkMode()) Color.WHITE else Color.BLACK)

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun showDetailsForMember(index: Int) {
        if (index < 0 || index >= displayedMemberUids.size) return
        val uid = displayedMemberUids[index]
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val name = memberMap[uid] ?: "Üye"
        val monthName = monthYearFormat.format(calendar1.time)

        binding.tvDetailTitle.text = "$monthName - $name Gider Kayıtları"

        val filteredPayments = paymentsMonth1.filter { (it.paidBy ?: it.createdBy) == uid }

        binding.rvDetails.visibility = View.VISIBLE
        binding.layoutDetailsComparison.visibility = View.GONE
        binding.tvDetailChangeSummary.visibility = View.VISIBLE

        detailAdapter.setPayments(filteredPayments, emptyList(), FilterMode.ALL)
        val total = filteredPayments.sumOf { it.amount }
        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        binding.tvDetailChangeSummary.text = "Toplam Gider: ${currencyFormat.format(total)} ₺"
        binding.tvDetailChangeSummary.setTextColor(if (isDarkMode()) Color.WHITE else Color.BLACK)

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun showDetailsForMonth(monthIndex: Int, categoryIndex: Int? = null) {
        if (currentStatsType != StatsType.EXPENSE && currentStatsType != StatsType.SAVING) return

        val monthName = if (monthIndex == 0) monthYearFormat.format(calendar1.time) else monthYearFormat.format(calendar2.time)
        val payments = if (monthIndex == 0) paymentsMonth1 else paymentsMonth2
        val incomes = if (monthIndex == 0) incomesMonth1 else incomesMonth2

        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }

        val titlePrefix = "$monthName - "
        var titleSuffix = ""

        if (currentStatsType == StatsType.SAVING) {
            titleSuffix = "Tasarruf Detayları"

            binding.rvDetails.visibility = View.VISIBLE
            binding.layoutDetailsComparison.visibility = View.GONE
            binding.tvDetailChangeSummary.visibility = View.VISIBLE

            detailAdapter.setPayments(payments, incomes, FilterMode.ALL)
            val totalExpense = payments.sumOf { it.amount }
            val totalIncome = incomes.sumOf { it.amount }
            binding.tvDetailChangeSummary.text = "Gelir: ${currencyFormat.format(totalIncome)} ₺ | Gider: ${currencyFormat.format(totalExpense)} ₺"
        } else {
            // Expense mode
            var categoryName: String? = null
            if (categoryIndex != null && currentFilterType == FilterType.CATEGORY && categoryIndex in displayedCategories.indices) {
                categoryName = displayedCategories[categoryIndex]
            }

            val filteredPayments: List<Payment>
            if (categoryName != null) {
                titleSuffix = "$categoryName Gider Kayıtları"
                filteredPayments = payments.filter { CategoryUtils.normalizeCategory(it.category) == categoryName }
            } else {
                titleSuffix = "Gider Detayları"
                filteredPayments = if (currentFilterType == FilterType.CATEGORY) {
                    payments.filter { selectedCategories.contains(CategoryUtils.normalizeCategory(it.category)) }
                } else {
                    val uids = selectedMemberUids
                    if (uids.isNotEmpty()) payments.filter { (it.paidBy ?: it.createdBy) in uids } else payments
                }
            }

            binding.rvDetails.visibility = View.VISIBLE
            binding.layoutDetailsComparison.visibility = View.GONE
            binding.tvDetailChangeSummary.visibility = View.VISIBLE

            detailAdapter.setPayments(filteredPayments, emptyList(), FilterMode.ALL)
            val totalExpense = filteredPayments.sumOf { it.amount }
            binding.tvDetailChangeSummary.text = "Toplam Gider: ${currencyFormat.format(totalExpense)} ₺"
        }

        binding.tvDetailTitle.text = titlePrefix + titleSuffix
        binding.tvDetailChangeSummary.setTextColor(if (isDarkMode()) Color.WHITE else Color.BLACK)

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun showDetailsForCategory(category: String) {
        if (currentStatsType != StatsType.EXPENSE) return

        val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }

        binding.tvDetailTitle.text = "$category - Dönemsel Karşılaştırma"

        val p1 = paymentsMonth1.filter { CategoryUtils.normalizeCategory(it.category) == category }
        val p2 = paymentsMonth2.filter { CategoryUtils.normalizeCategory(it.category) == category }

        val t1 = p1.sumOf { it.amount }
        val t2 = p2.sumOf { it.amount }
        val diff = t2 - t1

        binding.tvDetailMonth1Total.text = "${currencyFormat.format(t1)} ₺"
        binding.tvDetailMonth2Total.text = "${currencyFormat.format(t2)} ₺"

        val diffText = "${if (diff >= 0) "+" else ""}${currencyFormat.format(diff)} ₺"
        binding.tvDetailChangeSummary.text = "Değişim: $diffText"
        binding.tvDetailChangeSummary.setTextColor(if (diff > 0) Color.parseColor("#F44336") else if (diff < 0) Color.parseColor("#4CAF50") else Color.GRAY)

        detailAdapterMonth1.setPayments(p1, emptyList(), FilterMode.ALL)
        detailAdapterMonth2.setPayments(p2, emptyList(), FilterMode.ALL)

        binding.rvDetails.visibility = View.GONE
        binding.layoutDetailsComparison.visibility = View.VISIBLE
        binding.tvDetailChangeSummary.visibility = View.VISIBLE

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun isDarkMode(): Boolean {
        return (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * Bar üzerindeki değerleri 45 derece eğik yazan özel renderer
     */
    class RotatedBarValueRenderer(chart: BarChart, animator: ChartAnimator, viewPortHandler: ViewPortHandler) 
        : BarChartRenderer(chart, animator, viewPortHandler) {
        override fun drawValue(c: Canvas?, valueText: String?, x: Float, y: Float, color: Int) {
            if (valueText == null || c == null || valueText.isEmpty()) return
            c.save()
            // Etiketi biraz daha yukarı kaydırıp sağa yaslayarak çubukların üzerine binmesini önleyebiliriz
            // x koordinatına küçük bir ofset ekleyerek ve y'yi biraz azaltarak boşluk bırakalım.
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
            return MPPointF(-(width / 2f), -height.toFloat() - 30f)
        }
    }

    private fun showMonthYearPickerDialog(calendar: Calendar, onSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_dialog_title)

        tvTitle.text = "Ay Seçin"
        npDay.visibility = View.GONE
        tvDayName.visibility = View.GONE

        val monthsFull = arrayOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
        npMonth.minValue = 0
        npMonth.maxValue = 11
        npMonth.displayedValues = monthsFull
        npMonth.value = calendar.get(Calendar.MONTH)

        npYear.minValue = 1970
        npYear.maxValue = 2099
        npYear.value = calendar.get(Calendar.YEAR)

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
        btnCancel.setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun showTransactionDetailDialog(item: Any) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_payment_detail_view, null)
        val dialogBinding = DialogPaymentDetailViewBinding.bind(dialogView)
        val dialog = AlertDialog.Builder(requireContext()).setView(dialogView).create()
        // Pencere arka planını şeffaf yaparak oval köşelerin dışındaki renk sızıntısını (varsayılan dialog arka planını) önle
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val currencyFormat = NumberFormat.getCurrencyInstance(Locale("tr", "TR"))
        val dateFormat = SimpleDateFormat("dd MMMM yyyy HH:mm", Locale("tr"))
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

        when (item) {
            is Payment -> {
                dialogBinding.tvDetailName.text = item.name
                dialogBinding.tvDetailCategory.text = item.category
                dialogBinding.tvDetailAmount.text = currencyFormat.format(item.amount)
                dialogBinding.tvDetailDate.text = "Gider Tarihi: ${dateFormat.format(item.paymentDate)}"
                dialogBinding.tvDetailCategoryIcon.text = CategoryUtils.getCategoryIcon(item.category, false)
                
                if (!item.createdBy.isNullOrEmpty()) {
                    val creatorName = memberMap[item.createdBy] ?: "Bilinmeyen"
                    dialogBinding.tvDetailCreator.text = "Kaydeden: $creatorName"
                    dialogBinding.layoutDetailCreator.visibility = View.VISIBLE
                    dialogBinding.dividerCreator.visibility = View.VISIBLE
                    
                    dialogBinding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${dateFormat.format(Date(item.createdAt))}"
                    dialogBinding.tvDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.layoutDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.dividerCreatedAt.visibility = View.VISIBLE
                }

                if (item.completionDate != null) {
                    val payerName = memberMap[item.paidBy] ?: item.paidByName ?: "Bilinmeyen"
                    dialogBinding.tvDetailPaidBy.text = "Ödeyen: $payerName"
                    dialogBinding.tvDetailCompletionDate.text = "Ödeme Tarihi: ${dateFormat.format(item.completionDate)}"
                    dialogBinding.tvDetailCompletionDate.visibility = View.VISIBLE
                    dialogBinding.layoutDetailPayer.visibility = View.VISIBLE
                }
            }
            is Income -> {
                dialogBinding.tvDetailName.text = item.name
                dialogBinding.tvDetailCategory.text = item.category
                dialogBinding.tvDetailAmount.text = currencyFormat.format(item.amount)
                
                val dateText = if (item.dayOfMonth > 0) "Gelir Günü: Ayın ${item.dayOfMonth}. günü" else "Gelir Tarihi: ${dateFormat.format(item.createdAt)}"
                dialogBinding.tvDetailDate.text = dateText
                dialogBinding.tvDetailCategoryIcon.text = CategoryUtils.getCategoryIcon(item.category, true)

                if (!item.createdBy.isNullOrEmpty()) {
                    val creatorName = memberMap[item.createdBy] ?: "Bilinmeyen"
                    dialogBinding.tvDetailCreator.text = "Kaydeden: $creatorName"
                    dialogBinding.layoutDetailCreator.visibility = View.VISIBLE
                    dialogBinding.dividerCreator.visibility = View.VISIBLE
                    
                    dialogBinding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${dateFormat.format(Date(item.createdAt))}"
                    dialogBinding.tvDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.layoutDetailCreatedAt.visibility = View.VISIBLE
                    dialogBinding.dividerCreatedAt.visibility = View.VISIBLE
                }
            }
        }
        
        dialogBinding.btnDetailClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private var lastAnalysisText = ""

    inner class ComparisonAdapter : RecyclerView.Adapter<ComparisonAdapter.ViewHolder>() {
        private var items = listOf<CategoryComparisonItem>()

        fun submitList(newItems: List<CategoryComparisonItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = ItemCategoryComparisonBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return ViewHolder(b)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val inflater = LayoutInflater.from(holder.itemView.context)
            val item = items[position]
            holder.binding.apply {
                tvCategoryName.text = item.category
                
                val isMember = currentFilterType == FilterType.MEMBER
                val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
                val isIncome = currentStatsType == StatsType.SAVING

                val iconColor = if (isMember) Color.parseColor("#42A5F5") else CategoryUtils.getCategoryColor(item.category, isIncome)
                cardIconBg.setCardBackgroundColor(iconColor)
                tvCategoryEmoji.setTextColor(Color.WHITE)
                
                if (isMember) {
                    tvCategoryEmoji.text = "👤"
                    tvTrendDesc.text = "Toplam giderdeki payı"
                    ivTrendArrow.visibility = View.GONE

                    if (!item.photoUrl.isNullOrEmpty()) {
                        ivMemberPhoto.visibility = View.VISIBLE
                        tvCategoryEmoji.visibility = View.GONE
                        ivMemberPhoto.load(item.photoUrl) {
                            crossfade(true)
                            transformations(coil.transform.CircleCropTransformation())
                            error(R.drawable.ic_person)
                            placeholder(R.drawable.ic_person)
                        }
                    } else {
                        ivMemberPhoto.visibility = View.GONE
                        tvCategoryEmoji.visibility = View.VISIBLE
                    }
                } else {
                    tvCategoryEmoji.text = CategoryUtils.getCategoryIcon(item.category, isIncome)
                    tvTrendDesc.text = "Önceki döneme göre değişim"
                    ivTrendArrow.visibility = View.VISIBLE
                    ivMemberPhoto.visibility = View.GONE
                    tvCategoryEmoji.visibility = View.VISIBLE
                }

                val fmt = NumberFormat.getInstance(Locale("tr", "TR")).apply {
                    minimumFractionDigits = 2
                    maximumFractionDigits = 2
                }

                tvMonth1Label.text = monthYearFormat.format(calendar1.time)
                tvMonth2Label.text = monthYearFormat.format(calendar2.time)

                tvMonth1Amount.text = "${fmt.format(item.amount1)} ₺"
                tvMonth2Amount.text = "${fmt.format(item.amount2)} ₺"
                
                val diff = item.amount2 - item.amount1
                val percent = item.percentageChange
                
                if (isMember) {
                    tvPercentageChange.text = String.format("%%% .1f", percent)
                    tvPercentageChange.setTextColor(if (isDarkMode()) Color.WHITE else Color.BLACK)
                    tvDiffAmount.visibility = View.GONE
                    
                    tvMonth1Label.visibility = View.GONE
                    tvMonth1Amount.visibility = View.GONE
                    tvMonth2Label.text = "Gider Tutarı"
                    
                    progressComparison.progress = percent.toInt()

                    // Kişi bazlı detay tablosu
                    layoutMemberDetails.visibility = View.VISIBLE
                    layoutCategoryBreakdown.removeAllViews()
                    
                    val breakdown = item.memberCategoryBreakdown
                    if (!breakdown.isNullOrEmpty()) {
                        breakdown.forEach { (cat, amt) ->
                            val row = inflater.inflate(R.layout.item_member_category_row, layoutCategoryBreakdown, false)
                            val rowPercent = if (item.amount2 > 0) (amt / item.amount2) * 100 else 0.0
                            
                            val tvCat = row.findViewById<TextView>(R.id.tv_row_category)
                            val tvAmt = row.findViewById<TextView>(R.id.tv_row_amount)
                            val viewColor = row.findViewById<View>(R.id.view_cat_color)
                            
                            tvCat.text = "$cat (%${String.format(Locale("tr"), "%.1f", rowPercent)})"
                            tvAmt.text = "${fmt.format(amt)} ₺"
                            
                            // Kategoriye özel rengi set et
                            val catColor = CategoryUtils.getCategoryColor(cat, isIncome)
                            viewColor.backgroundTintList = ColorStateList.valueOf(catColor)
                            
                            row.setOnClickListener {
                                item.memberUid?.let { uid ->
                                    showDetailsForMemberCategory(uid, item.category, cat)
                                }
                            }

                            layoutCategoryBreakdown.addView(row)
                        }
                    }
                } else {
                    layoutMemberDetails.visibility = View.GONE
                    tvPercentageChange.text = String.format("%s%%%.1f", if (diff >= 0) "+" else "-", abs(percent))
                    val color = if (diff > 0) Color.parseColor("#F44336") else if (diff < 0) Color.parseColor("#4CAF50") else Color.GRAY
                    tvPercentageChange.setTextColor(color)
                    ivTrendArrow.setImageResource(if (diff >= 0) R.drawable.ic_arrow_up else R.drawable.ic_chevron_down)
                    ivTrendArrow.rotation = if (diff >= 0) 0f else 180f
                    ivTrendArrow.setColorFilter(color)
                    
                    tvDiffAmount.visibility = View.VISIBLE
                    tvDiffAmount.text = "${if (diff >= 0) "+" else ""}${fmt.format(diff)} ₺"
                    tvDiffAmount.setTextColor(color)

                    tvMonth1Label.visibility = View.VISIBLE
                    tvMonth1Amount.visibility = View.VISIBLE
                    tvMonth1Amount.text = "${fmt.format(item.amount1)} ₺"
                    
                    val maxAmount = maxOf(item.amount1, item.amount2)
                    if (maxAmount > 0) {
                        progressComparison.progress = ((item.amount2 / maxAmount) * 100).toInt()
                    } else {
                        progressComparison.progress = 0
                    }
                }

                root.setOnClickListener {
                    if (currentFilterType == FilterType.CATEGORY) {
                        showDetailsForCategory(item.category)
                    } else {
                        showDetailsForMember(position)
                    }
                }
            }
        }

        override fun getItemCount() = items.size
        inner class ViewHolder(val binding: ItemCategoryComparisonBinding) : RecyclerView.ViewHolder(binding.root)
    }

    data class CategoryComparisonItem(
        val category: String,
        val amount1: Double,
        val amount2: Double,
        val percentageChange: Double,
        val photoUrl: String? = null,
        val memberCategoryBreakdown: List<Pair<String, Double>>? = null,
        val memberUid: String? = null
    )

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
