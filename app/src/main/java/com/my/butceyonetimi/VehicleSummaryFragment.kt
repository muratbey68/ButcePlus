package com.my.butceyonetimi

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.charts.PieChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.MarkerView
import com.github.mikephil.charting.data.*
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.utils.MPPointF
import com.github.mikephil.charting.utils.Utils
import com.github.mikephil.charting.animation.ChartAnimator
import com.github.mikephil.charting.renderer.BarChartRenderer
import com.github.mikephil.charting.utils.ViewPortHandler
import com.github.mikephil.charting.listener.OnChartGestureListener
import com.github.mikephil.charting.listener.ChartTouchListener
import com.my.butceyonetimi.databinding.FragmentVehicleSummaryBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject
import com.github.mikephil.charting.animation.Easing
import com.google.android.material.bottomsheet.BottomSheetBehavior
import android.widget.LinearLayout
import android.util.TypedValue
import android.view.Gravity
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.RelativeSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.util.Log
import android.widget.Toast
import android.widget.NumberPicker
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import com.google.firebase.auth.FirebaseAuth
import androidx.core.graphics.toColorInt
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.card.MaterialCardView
import com.my.butceyonetimi.databinding.DialogAddVehicleExpenseBinding
import com.my.butceyonetimi.databinding.DialogAddVehicleMaintenanceBinding
import com.my.butceyonetimi.databinding.DialogPaymentDetailViewBinding

@AndroidEntryPoint
class VehicleSummaryFragment : Fragment() {

    private var _binding: FragmentVehicleSummaryBinding? = null
    private val binding get() = _binding!!

    private val viewModel: VehicleViewModel by activityViewModels()
    private val sharedViewModel: SharedViewModel by activityViewModels()

    @Inject
    lateinit var pdfReportManager: PdfReportManager

    private val monthYearFormat = SimpleDateFormat("MMMM yyyy", Locale("tr"))
    private val currencyFormat = DecimalFormat("#,##0.00 ₺", DecimalFormatSymbols(Locale("tr", "TR")))
    private val calendar = Calendar.getInstance()
    
    private var downX = 0f
    private var downY = 0f
    private var mTouchSlop = 0f
    
    private lateinit var gestureDetector: GestureDetector
    private var isSwipeInAction: Boolean = false
    private var isFirstChartAnimation: Boolean = true

    private var currentChartStyle = "pie" // "pie" or "bar"
    private var lastHighlightedIndex = -1

    private var categoryPieChart: PieChart? = null
    private var categoryBarChart: BarChart? = null
    private var vehiclePieChart: PieChart? = null
    private var vehicleBarChart: BarChart? = null
    private var lastGroupsForPie: Map<String, Double>? = null
    private var lastGroupsForBar: Map<String, Double>? = null

    private fun isTouchOnView(view: View, event: MotionEvent): Boolean {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val x = event.rawX
        val y = event.rawY
        return x >= location[0] && x <= location[0] + view.width &&
               y >= location[1] && y <= location[1] + view.height
    }

    private lateinit var legendAdapter: LegendAdapter
    private lateinit var transactionAdapter: VehicleTransactionAdapter
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<View>
    
    private var allExpenses: List<VehicleExpense> = emptyList()
    private var allVehicles: List<Vehicle> = emptyList()
    private var displayVehicles: List<Vehicle?> = listOf(null)
    private var currentVehicleIndex: Int = 0
    private var selectedVehicle: Vehicle? = null
    private var isAllTimeSelected: Boolean = false

    // UI Performansı için önceden filtrelenmiş veriler
    private var filteredExpensesForUI: List<VehicleExpense> = emptyList()
    private var categoryGroups: Map<String, Double> = emptyMap()
    private var vehicleGroups: Map<String, Double> = emptyMap()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentVehicleSummaryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        mTouchSlop = ViewConfiguration.get(requireContext()).scaledTouchSlop.toFloat()
        
        setupBottomSheet()
        setupRecyclerViews()
        setupViewPager()
        setupChartStyleToggle()
        setupListeners()
        updateMonthDisplay()

        observeData()
    }

    fun handleBackPressed(): Boolean {
        if (::bottomSheetBehavior.isInitialized && bottomSheetBehavior.state != BottomSheetBehavior.STATE_HIDDEN) {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
            return true
        }
        return false
    }

    private fun setupBottomSheet() {
        bottomSheetBehavior = BottomSheetBehavior.from(binding.bottomSheet)
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN

        bottomSheetBehavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                // Opsiyonel: State değişimine göre aksiyon alabilirsiniz
            }
            override fun onSlide(bottomSheet: View, slideOffset: Float) {}
        })
    }

    private fun setupRecyclerViews() {
        // Legend
        binding.rvChartLegend.layoutManager = LinearLayoutManager(requireContext())
        legendAdapter = LegendAdapter()
        binding.rvChartLegend.adapter = legendAdapter

        // Transactions
        binding.rvDetails.layoutManager = LinearLayoutManager(requireContext())
        transactionAdapter = VehicleTransactionAdapter(
            onItemClick = { item ->
                showTransactionDetail(item)
            }
        )
        binding.rvDetails.adapter = transactionAdapter
    }

    private fun setupViewPager() {
        binding.btnCategoryChart.textSize = 13f
        binding.btnVehicleChart.textSize = 13f

        binding.viewPagerCharts.adapter = ChartPagerAdapter()
        binding.viewPagerCharts.offscreenPageLimit = 1
        binding.viewPagerCharts.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                lastHighlightedIndex = -1
                if (position == 0) {
                    binding.toggleChartType.check(R.id.btn_category_chart)
                    binding.tvChartTitle.text = "Kategori Bazlı Giderler"
                    binding.tvChartTitle.textSize = 15f
                } else {
                    binding.toggleChartType.check(R.id.btn_vehicle_chart)
                    binding.tvChartTitle.text = "Araç Payı Dağılımı"
                    binding.tvChartTitle.textSize = 15f
                }
                updateDataVisuals()
                updateChartVisibility(position)
                updateChartStyleIcons()
            }
        })

        binding.toggleChartType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                when (checkedId) {
                    R.id.btn_category_chart -> binding.viewPagerCharts.currentItem = 0
                    R.id.btn_vehicle_chart -> binding.viewPagerCharts.currentItem = 1
                }
            }
        }
    }

    private fun observeData() {
        viewLifecycleOwner.lifecycleScope.launch {
            combine(
                viewModel.getAllExpenses(),
                viewModel.vehicles
            ) { expenses, vehicles ->
                allExpenses = expenses
                allVehicles = vehicles
                Pair(expenses, vehicles)
            }.collectLatest { (expenses, vehicles) ->
                displayVehicles = listOf(null) + vehicles
                
                // Update selected vehicle if index is valid
                if (currentVehicleIndex >= displayVehicles.size) {
                    currentVehicleIndex = 0
                }
                selectedVehicle = displayVehicles[currentVehicleIndex]

                updateVehicleDisplay()
                transactionAdapter.updateVehicleMap(vehicles.associate { it.id to it.plate })
                refreshData()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupListeners() {
        binding.btnPrevMonth.setOnClickListener {
            isAllTimeSelected = false
            calendar.add(Calendar.MONTH, -1)
            refreshData()
        }
        binding.btnNextMonth.setOnClickListener {
            isAllTimeSelected = false
            calendar.add(Calendar.MONTH, 1)
            refreshData()
        }

        val monthSwipeListener = object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                isSwipeInAction = false
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX

                // Dikey kaydırma baskın olmalı ve belirli bir eşiği geçmeli
                if (Math.abs(dy) > Math.abs(dx) * 1.5 && dy > mTouchSlop * 3) {
                    if (!isSwipeInAction) {
                        isAllTimeSelected = !isAllTimeSelected
                        isSwipeInAction = true
                        refreshData()
                        binding.cardMonthPicker.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        return true
                    }
                }
                return false
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.rawY - e1.rawY
                // Sadece aşağı kaydırma ve hız kontrolü
                if (Math.abs(velocityY) > 500 && dy > mTouchSlop) {
                    if (!isSwipeInAction) {
                        isAllTimeSelected = !isAllTimeSelected
                        isSwipeInAction = true
                        refreshData()
                        return true
                    }
                }
                return false
            }
        }

        gestureDetector = GestureDetector(requireContext(), monthSwipeListener)

        val commonTouchListener = View.OnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                binding.mainScrollView.requestDisallowInterceptTouchEvent(true)
            }

            val consumed = gestureDetector.onTouchEvent(event)

            if (event.action == MotionEvent.ACTION_UP) {
                binding.mainScrollView.requestDisallowInterceptTouchEvent(false)
                if (!isSwipeInAction) {
                    v.performClick()
                }
            }
            true
        }

        binding.cardMonthPicker.setOnTouchListener(commonTouchListener)
        binding.tvMonthName.setOnTouchListener(commonTouchListener)
        binding.btnPrevMonth.setOnTouchListener(commonTouchListener)
        binding.btnNextMonth.setOnTouchListener(commonTouchListener)

        binding.tvMonthName.setOnClickListener {
            isAllTimeSelected = false
            showMonthYearPickerDialog(calendar) {
                refreshData()
            }
        }

        // Araç Seçici Swipe Listener
        val vehicleSwipeListener = object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                isSwipeInAction = false
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null || displayVehicles.isEmpty()) return false
                val dy = e2.rawY - e1.rawY
                val dx = e2.rawX - e1.rawX

                // Dikey kaydırma baskın olmalı ve belirli bir eşiği geçmeli
                if (Math.abs(dy) > Math.abs(dx) * 1.5 && Math.abs(dy) > mTouchSlop * 3) {
                    if (!isSwipeInAction) {
                        isSwipeInAction = true
                        if (dy > 0) { // Aşağı kaydırma -> Sonraki Araç
                            currentVehicleIndex = (currentVehicleIndex + 1) % displayVehicles.size
                        } else { // Yukarı kaydırma -> Önceki Araç
                            currentVehicleIndex = if (currentVehicleIndex > 0) currentVehicleIndex - 1 else displayVehicles.size - 1
                        }
                        selectedVehicle = displayVehicles[currentVehicleIndex]
                        updateVehicleDisplay()
                        refreshData()
                        binding.cardVehiclePicker.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        return true
                    }
                }
                return false
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null || displayVehicles.isEmpty()) return false
                val dy = e2.rawY - e1.rawY
                // Hızlı kaydırma kontrolü
                if (Math.abs(velocityY) > 500 && Math.abs(dy) > mTouchSlop) {
                    if (!isSwipeInAction) {
                        isSwipeInAction = true
                        if (dy > 0) { // Aşağı kaydırma -> Sonraki Araç
                            currentVehicleIndex = (currentVehicleIndex + 1) % displayVehicles.size
                        } else { // Yukarı kaydırma -> Önceki Araç
                            currentVehicleIndex = if (currentVehicleIndex > 0) currentVehicleIndex - 1 else displayVehicles.size - 1
                        }
                        selectedVehicle = displayVehicles[currentVehicleIndex]
                        updateVehicleDisplay()
                        refreshData()
                        binding.cardVehiclePicker.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        return true
                    }
                }
                return false
            }
        }

        val vehicleGestureDetector = GestureDetector(requireContext(), vehicleSwipeListener)
        val vehicleTouchListener = View.OnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                binding.mainScrollView.requestDisallowInterceptTouchEvent(true)
            }

            val consumed = vehicleGestureDetector.onTouchEvent(event)

            if (event.action == MotionEvent.ACTION_UP) {
                binding.mainScrollView.requestDisallowInterceptTouchEvent(false)
                if (!isSwipeInAction) {
                    v.performClick()
                }
            }
            true
        }

        // Swipe özelliğini tüm araç seçici alanına uygula
        binding.cardVehiclePicker.setOnTouchListener(vehicleTouchListener)
        binding.tvVehicleName.setOnTouchListener(vehicleTouchListener)
        binding.tvVehiclePlate.setOnTouchListener(vehicleTouchListener)
        binding.btnPrevVehicle.setOnTouchListener(vehicleTouchListener)
        binding.btnNextVehicle.setOnTouchListener(vehicleTouchListener)

        binding.btnPrevVehicle.setOnClickListener {
            if (displayVehicles.isNotEmpty()) {
                currentVehicleIndex = if (currentVehicleIndex > 0) currentVehicleIndex - 1 else displayVehicles.size - 1
                selectedVehicle = displayVehicles[currentVehicleIndex]
                updateVehicleDisplay()
                refreshData()
            }
        }
        binding.btnNextVehicle.setOnClickListener {
            if (displayVehicles.isNotEmpty()) {
                currentVehicleIndex = (currentVehicleIndex + 1) % displayVehicles.size
                selectedVehicle = displayVehicles[currentVehicleIndex]
                updateVehicleDisplay()
                refreshData()
            }
        }

        binding.btnGenerateReport.setOnClickListener {
            generatePdfReport()
        }

        binding.btnShowDetails.setOnClickListener {
            if (bottomSheetBehavior.state == BottomSheetBehavior.STATE_EXPANDED) {
                bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
            } else {
                bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }

    private fun updateVehicleDisplay() {
        val vehicle = selectedVehicle
        if (vehicle == null) {
            binding.tvVehicleName.text = "Tüm Araçlar"
            binding.tvVehiclePlate.text = "Tüm Harcamalar"
            binding.tvSummaryVehicleDetail.visibility = View.GONE
        } else {
            binding.tvVehicleName.text = vehicle.name
            binding.tvVehiclePlate.text = vehicle.plate

            val brandModel = "${vehicle.brand ?: ""} ${vehicle.model ?: ""}".trim()
            if (brandModel.isNotEmpty()) {
                val detailText = SpannableStringBuilder().apply {
                    append(brandModel)
                    append(" ")
                    val start = length
                    append("(${vehicle.plate})")
                    setSpan(RelativeSizeSpan(0.85f), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                binding.tvSummaryVehicleDetail.text = detailText
                binding.tvSummaryVehicleDetail.visibility = View.VISIBLE
            } else {
                binding.tvSummaryVehicleDetail.visibility = View.GONE
            }
        }
    }

    private fun showMonthYearPickerDialog(calendar: Calendar, onSelected: () -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)
        val btnAllTime = dialogView.findViewById<MaterialButton>(R.id.btn_clear)

        // Gizle gün picker ve başlık; sadece ay ve yıl gösterilecek
        npDay.visibility = View.GONE
        tvDayName.visibility = View.GONE

        // Tüm Zamanlar seçeneği için btn_clear (Temizle) butonunu kullanıyoruz
        btnAllTime.text = "Tüm Zamanlar"
        btnAllTime.visibility = View.VISIBLE

        val monthsFull = arrayOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
        npMonth.minValue = 0
        npMonth.maxValue = 11
        npMonth.displayedValues = monthsFull
        npMonth.value = calendar.get(Calendar.MONTH)

        val currentYear = calendar.get(Calendar.YEAR)
        npYear.minValue = 1970
        npYear.maxValue = 2099
        npYear.value = currentYear

        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnAllTime.setOnClickListener {
            isAllTimeSelected = true
            onSelected()
            dialog.dismiss()
        }

        btnOk.setOnClickListener {
            isAllTimeSelected = false
            calendar.set(Calendar.YEAR, npYear.value)
            calendar.set(Calendar.MONTH, npMonth.value)
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            onSelected()
            dialog.dismiss()
        }
        btnCancel.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun updateMonthDisplay() {
        val typedValue = TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorPrimary, typedValue, true)
        val primaryColor = typedValue.data

        if (isAllTimeSelected) {
            binding.tvMonthName.text = "Tüm Zamanlar"
        } else {
            binding.tvMonthName.text = monthYearFormat.format(calendar.time)
        }
        
        binding.tvMonthName.setTypeface(null, android.graphics.Typeface.BOLD)
        binding.tvMonthName.setTextColor(primaryColor)
    }

    private fun refreshData() {
        updateMonthDisplay()

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val filteredExpensesByDate = if (isAllTimeSelected) {
                allExpenses
            } else {
                val startOfMonth = calendar.clone() as Calendar
                startOfMonth.set(Calendar.DAY_OF_MONTH, 1)
                startOfMonth.set(Calendar.HOUR_OF_DAY, 0)
                startOfMonth.set(Calendar.MINUTE, 0)
                startOfMonth.set(Calendar.SECOND, 0)

                val endOfMonth = calendar.clone() as Calendar
                endOfMonth.set(Calendar.DAY_OF_MONTH, endOfMonth.getActualMaximum(Calendar.DAY_OF_MONTH))
                endOfMonth.set(Calendar.HOUR_OF_DAY, 23)
                endOfMonth.set(Calendar.MINUTE, 59)
                endOfMonth.set(Calendar.SECOND, 59)

                val startMillis = startOfMonth.timeInMillis
                val endMillis = endOfMonth.timeInMillis

                allExpenses.filter { it.date in startMillis..endMillis }
            }

            val localFilteredForUI = if (selectedVehicle == null) {
                filteredExpensesByDate
            } else {
                filteredExpensesByDate.filter { it.vehicleId == selectedVehicle?.id }
            }

            val localCategoryGroups = localFilteredForUI.groupBy { it.category ?: "Diğer" }
                .mapValues { it.value.sumOf { e -> e.amount } }
                .toList()
                .sortedByDescending { it.second }
                .toMap()

            val vehiclePlateMap = allVehicles.associate { it.id to it.plate }
            val localVehicleGroups = localFilteredForUI.groupBy { vehiclePlateMap[it.vehicleId] ?: "Bilinmeyen" }
                .mapValues { it.value.sumOf { e -> e.amount } }
                .toList()
                .sortedByDescending { it.second }
                .toMap()

            val sortedList = localFilteredForUI.sortedByDescending { it.date }
            val totalAmount = localFilteredForUI.sumOf { it.amount }

            withContext(Dispatchers.Main) {
                filteredExpensesForUI = localFilteredForUI
                categoryGroups = localCategoryGroups
                vehicleGroups = localVehicleGroups

                binding.tvDetailTitle.text = "Tüm İşlemler"
                processExpenses(filteredExpensesForUI)
                transactionAdapter.submitList(sortedList)
                binding.tvDetailAmount.text = currencyFormat.format(totalAmount)
            }
        }
    }

    private fun processExpenses(expenses: List<VehicleExpense>) {
        val total = expenses.sumOf { it.amount }
        binding.tvTotalExpense.text = currencyFormat.format(total)

        updateTypeExpenses(expenses)
        updateDataVisuals()
    }

    private fun showDetailsForCategory(category: String, isVehicleShare: Boolean) {
        binding.tvDetailTitle.text = category
        val filteredExpensesByDate = if (isAllTimeSelected) {
            allExpenses
        } else {
            val startOfMonth = calendar.clone() as Calendar
            startOfMonth.set(Calendar.DAY_OF_MONTH, 1)
            startOfMonth.set(Calendar.HOUR_OF_DAY, 0)
            startOfMonth.set(Calendar.MINUTE, 0)
            startOfMonth.set(Calendar.SECOND, 0)

            val endOfMonth = calendar.clone() as Calendar
            endOfMonth.set(Calendar.DAY_OF_MONTH, endOfMonth.getActualMaximum(Calendar.DAY_OF_MONTH))
            endOfMonth.set(Calendar.HOUR_OF_DAY, 23)
            endOfMonth.set(Calendar.MINUTE, 59)
            endOfMonth.set(Calendar.SECOND, 59)

            allExpenses.filter {
                it.date in startOfMonth.timeInMillis..endOfMonth.timeInMillis
            }
        }

        val filteredExpenses = if (isVehicleShare) {
            val vehiclePlateMap = allVehicles.associate { it.id to it.plate }
            filteredExpensesByDate.filter { (vehiclePlateMap[it.vehicleId] ?: "Bilinmeyen") == category }
        } else {
            filteredExpensesByDate.filter { (it.category ?: "Diğer") == category }
        }

        transactionAdapter.submitList(filteredExpenses.sortedByDescending { it.date })
        binding.tvDetailAmount.text = currencyFormat.format(filteredExpenses.sumOf { it.amount })

        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun updateTypeExpenses(expenses: List<VehicleExpense>) {
        val container = binding.layoutTypeExpenses
        val vehicleTypeMap = allVehicles.associate { it.id to (it.vehicleType ?: "Diğer") }
        val typeGroups = expenses.groupBy { vehicleTypeMap[it.vehicleId] ?: "Diğer" }
            .mapValues { it.value.sumOf { e -> e.amount } }
            .toList()
            .sortedByDescending { it.second }

        val context = requireContext()
        val currentChildCount = container.childCount

        typeGroups.forEachIndexed { index, (type, amount) ->
            val row = if (index < currentChildCount) {
                container.getChildAt(index) as LinearLayout
            } else {
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = 4 }
                    gravity = Gravity.CENTER_VERTICAL

                    addView(TextView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                        alpha = 0.8f
                    })
                    addView(TextView(context).apply {
                        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                    })
                    container.addView(this)
                }
            }

            row.visibility = View.VISIBLE
            val tvType = row.getChildAt(0) as TextView
            val tvAmount = row.getChildAt(1) as TextView

            tvType.text = type
            tvType.setTextColor(getOnPrimaryContainerColor())
            tvAmount.text = currencyFormat.format(amount)
            tvAmount.setTextColor(getOnPrimaryContainerColor())
        }

        for (i in typeGroups.size until currentChildCount) {
            container.getChildAt(i).visibility = View.GONE
        }
    }

    private fun getOnPrimaryContainerColor(): Int {
        val typedValue = TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnPrimaryContainer, typedValue, true)
        return typedValue.data
    }

    private fun updateDataVisuals() {
        val isCategoryChart = binding.viewPagerCharts.currentItem == 0
        val groups = if (isCategoryChart) categoryGroups else vehicleGroups

        val total = groups.values.sum()
        updateLegend(groups, total)

        // Notify Pager Adapter to update charts
        binding.viewPagerCharts.adapter?.notifyDataSetChanged()
        
        // Animate charts if it's the first time
        if (isFirstChartAnimation) {
            categoryPieChart?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            categoryPieChart?.animateY(1000, Easing.EaseInOutQuad)
            categoryBarChart?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            categoryBarChart?.animateY(1000, Easing.EaseInOutQuad)
            vehiclePieChart?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            vehiclePieChart?.animateY(1000, Easing.EaseInOutQuad)
            vehicleBarChart?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            vehicleBarChart?.animateY(1000, Easing.EaseInOutQuad)
            isFirstChartAnimation = false
        }
    }

    private fun updateLegend(groups: Map<String, Double>, total: Double) {
        val colors = getChartColors()
        val isCategoryChart = binding.viewPagerCharts.currentItem == 0
        val items = groups.entries.mapIndexed { index, entry ->
            val percentage = if (total > 0) (entry.value / total * 100).toFloat() else 0f
            val percentageText = "(%.1f%%)".format(percentage)
            
            if (isCategoryChart) {
                LegendItem(entry.key, percentageText, colors[index % colors.size])
            } else {
                val vehicle = allVehicles.find { it.plate == entry.key }
                val brandModel = if (vehicle != null) {
                    val bm = "${vehicle.brand ?: ""} ${vehicle.model ?: ""}".trim()
                    bm.ifEmpty { vehicle.name }
                } else {
                    entry.key
                }

                val title = SpannableStringBuilder().apply {
                    append(brandModel)
                    if (vehicle != null) {
                        append(" ")
                        val start = length
                        append("(${vehicle.plate})")
                        setSpan(RelativeSizeSpan(0.9f), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(StyleSpan(android.graphics.Typeface.NORMAL), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        
                        val typedValue = TypedValue()
                        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurfaceVariant, typedValue, true)
                        setSpan(ForegroundColorSpan(typedValue.data), start, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                
                LegendItem(title, percentageText, colors[index % colors.size])
            }
        }
        legendAdapter.setData(items, isDarkMode())
    }

    private fun getChartColors(): List<Int> {
        return listOf(
            ContextCompat.getColor(requireContext(), R.color.primary),
            Color.parseColor("#FF7043"), Color.parseColor("#26A69A"),
            Color.parseColor("#5C6BC0"), Color.parseColor("#EC407A"),
            Color.parseColor("#FFEE58"), Color.parseColor("#8D6E63"),
            Color.parseColor("#78909C"), Color.parseColor("#FFCA28"),
            Color.parseColor("#9CCC65"), Color.parseColor("#26C6DA"),
            Color.parseColor("#BDBDBD")
        )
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
        chart.setNoDataText("Harcama bulunamadı.")
        chart.setNoDataTextColor(ContextCompat.getColor(requireContext(), R.color.primary))
        chart.isHapticFeedbackEnabled = true
        chart.setTouchEnabled(true)
        chart.setUsePercentValues(false)
        chart.holeRadius = 45f
        chart.transparentCircleRadius = 50f

        chart.setOnTouchListener { v, event ->
            val pieChart = v as PieChart

            if (event.action == MotionEvent.ACTION_DOWN) {
                downX = event.x
                downY = event.y

                v.alpha = 0.5f
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

                val centerX = pieChart.width / 2f
                val centerY = pieChart.height / 2f
                val distance = kotlin.math.hypot((event.x - centerX).toDouble(), (event.y - centerY).toDouble()).toFloat()
                val effectiveRadius = pieChart.radius * 1.3f

                if (distance > effectiveRadius) {
                    v.parent.requestDisallowInterceptTouchEvent(false)
                    pieChart.isRotationEnabled = false
                    return@setOnTouchListener false
                } else {
                    pieChart.isRotationEnabled = true
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
            }

            when (event.action) {
                MotionEvent.ACTION_MOVE -> {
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

                    if (event.action == MotionEvent.ACTION_UP && kotlin.math.abs(upX - downX) < mTouchSlop && kotlin.math.abs(upY - downY) < mTouchSlop) {
                        val h = pieChart.getHighlightByTouchPoint(upX, upY)
                        if (h != null) {
                            val e = pieChart.data?.getEntryForHighlight(h)
                            if (e is PieEntry) {
                                val isVehicleShare = binding.viewPagerCharts.currentItem == 1
                                showDetailsForCategory(e.label, isVehicleShare)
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
            }
            override fun onNothingSelected() {}
        })
    }

    private fun populateBarChart(chart: BarChart, groups: Map<String, Double>) {
        if (groups.isEmpty()) {
            chart.clear()
            chart.setNoDataText("Harcama bulunamadı.")
            return
        }

        val barEntries = ArrayList<BarEntry>()
        val barLabels = ArrayList<String>()
        groups.entries.forEachIndexed { index, entry ->
            barEntries.add(BarEntry(index.toFloat(), entry.value.toFloat()))
            barLabels.add(entry.key)
        }
        val typedValue = android.util.TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
        val textColor = typedValue.data

        val barDataSet = BarDataSet(barEntries, "Harcama").apply {
            this.colors = getChartColors()
            setDrawValues(true)
            valueTextColor = textColor
            valueTextSize = 9.5f
            valueFormatter = object : com.github.mikephil.charting.formatter.ValueFormatter() {
                override fun getFormattedValue(value: Float): String {
                    if (value == 0f) return ""
                    return String.format(Locale("tr"), "%,.0f ₺", value)
                }
            }
        }
        chart.data = BarData(barDataSet).apply {
            barWidth = 0.5f
        }
        chart.xAxis.valueFormatter = IndexAxisValueFormatter(barLabels)
        chart.xAxis.labelCount = barLabels.size
        chart.setFitBars(true)

        if (isFirstChartAnimation) {
            chart.animateY(1000, Easing.EaseInOutQuad)
        } else {
            chart.invalidate()
        }
    }

    private fun generatePdfReport() {
        val filteredExpensesByDate = if (isAllTimeSelected) {
            allExpenses
        } else {
            val startOfMonth = calendar.clone() as Calendar
            startOfMonth.set(Calendar.DAY_OF_MONTH, 1)
            val endOfMonth = calendar.clone() as Calendar
            endOfMonth.set(Calendar.DAY_OF_MONTH, endOfMonth.getActualMaximum(Calendar.DAY_OF_MONTH))

            allExpenses.filter {
                it.date in startOfMonth.timeInMillis..endOfMonth.timeInMillis
            }
        }

        val filteredExpenses = if (selectedVehicle == null) {
            filteredExpensesByDate
        } else {
            filteredExpensesByDate.filter { it.vehicleId == selectedVehicle?.id }
        }

        lifecycleScope.launch {
            val currentDateTime = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
            val vehicleSuffix = selectedVehicle?.plate?.replace(" ", "_") ?: "Tum_Araclar"
            val periodSuffix = if (isAllTimeSelected) "TumZamanlar" else binding.tvMonthName.text.toString().replace(" ", "_")
            val fileName = "AracRaporu_${vehicleSuffix}_${periodSuffix}_${currentDateTime}.pdf"

            val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

            pdfReportManager.generateMonthlyReport(
                monthYear = binding.tvMonthName.text.toString(),
                reportTimeMillis = calendar.timeInMillis,
                totalIncome = "0,00 ₺",
                totalExpense = binding.tvTotalExpense.text.toString(),
                balance = "0,00 ₺",
                payments = filteredExpenses.map { 
                    Payment(
                        id = it.id,
                        name = it.description,
                        amount = it.amount,
                        currencyCode = "TRY",
                        category = it.category ?: "Diğer",
                        paymentDate = it.date,
                        createdAt = it.createdAt
                    )
                },
                incomes = emptyList(),
                filterMode = FilterMode.PERSONAL,
                members = memberMap,
                householdName = selectedVehicle?.name ?: "Tüm Araçlar",
                customFileName = fileName,
                vehiclePlate = selectedVehicle?.plate,
                vehiclePlatesMap = allVehicles.associate { it.id to it.plate },
                vehicleIdMap = filteredExpenses.associate { it.id to it.vehicleId }
            )
        }
    }

    private fun isDarkMode(): Boolean {
        return (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    private inner class ChartPagerAdapter : RecyclerView.Adapter<ChartPagerAdapter.ViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_pager_chart, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val isCategoryChart = position == 0
            val groups = if (isCategoryChart) categoryGroups else vehicleGroups

            if (isCategoryChart) {
                categoryPieChart = holder.pieChart
                categoryBarChart = holder.barChart
            } else {
                vehiclePieChart = holder.pieChart
                vehicleBarChart = holder.barChart
            }

            stylePieChart(holder.pieChart)
            styleBarChart(holder.barChart)

            if (groups.isEmpty()) {
                holder.pieChart.clear()
                holder.pieChart.setNoDataText("Harcama bulunamadı.")
                holder.barChart.clear()
                holder.barChart.setNoDataText("Harcama bulunamadı.")
            } else {
                // Pie Chart
                val pieEntries = groups.map { PieEntry(it.value.toFloat(), it.key) }
                val pieDataSet = PieDataSet(pieEntries, "")
                pieDataSet.colors = getChartColors()
                pieDataSet.setDrawValues(false)
                holder.pieChart.data = PieData(pieDataSet)
                holder.pieChart.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                if (isFirstChartAnimation) {
                    holder.pieChart.animateY(1000, Easing.EaseInOutQuad)
                }
                holder.pieChart.invalidate()

                // Bar Chart
                populateBarChart(holder.barChart, groups)
            }

            updateChartVisibility(position)
        }

        override fun getItemCount() = 2

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val pieChart: PieChart = view.findViewById(R.id.item_pie_chart)
            val barChart: com.github.mikephil.charting.charts.BarChart = view.findViewById(R.id.item_bar_chart)
        }
    }

    private inner class LegendAdapter : RecyclerView.Adapter<LegendAdapter.ViewHolder>() {
        private var items: List<LegendItem> = emptyList()
        private var isDark: Boolean = false

        fun setData(newItems: List<LegendItem>, isDark: Boolean) {
            this.items = newItems
            this.isDark = isDark
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chart_legend, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.colorView.setBackgroundColor(item.color)
            holder.tvCategory.text = item.category
            holder.tvPercentage.text = item.percentage

            holder.tvCategory.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            holder.tvPercentage.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)

            val textColor = if (isDark) Color.WHITE else Color.BLACK
            holder.tvCategory.setTextColor(textColor)
            holder.tvPercentage.setTextColor(textColor)
        }

        override fun getItemCount() = items.size

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val colorView: View = view.findViewById(R.id.view_color_indicator)
            val tvCategory: TextView = view.findViewById(R.id.tv_legend_category)
            val tvPercentage: TextView = view.findViewById(R.id.tv_legend_percentage)
        }
    }

    private data class LegendItem(val category: CharSequence, val percentage: String, val color: Int)

    private fun setupChartStyleToggle() {
        binding.btnChartPie.setOnClickListener {
            currentChartStyle = "pie"
            updateChartVisibility(binding.viewPagerCharts.currentItem)
            updateChartStyleIcons()
        }

        binding.btnChartBar.setOnClickListener {
            currentChartStyle = "bar"
            updateChartVisibility(binding.viewPagerCharts.currentItem)
            updateChartStyleIcons()
        }

        updateChartStyleIcons()
    }

    private fun updateChartVisibility(position: Int) {
        val style = currentChartStyle
        val pieChart = if (position == 0) categoryPieChart else vehiclePieChart
        val barChart = if (position == 0) categoryBarChart else vehicleBarChart

        pieChart?.visibility = if (style == "pie") View.VISIBLE else View.GONE
        barChart?.visibility = if (style == "bar") View.VISIBLE else View.GONE
    }

    private fun updateChartStyleIcons() {
        val style = currentChartStyle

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
        chart.description.isEnabled = false
        chart.setDrawGridBackground(false)
        chart.setDrawBarShadow(false)
        chart.setDrawValueAboveBar(true)
        chart.legend.isEnabled = false
        chart.setPinchZoom(false)
        chart.setDoubleTapToZoomEnabled(false)

        chart.renderer = RotatedBarValueRenderer(chart, chart.animator, chart.viewPortHandler)

        val typedValue = android.util.TypedValue()
        requireContext().theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
        val textColor = typedValue.data

        chart.xAxis.apply {
            position = XAxis.XAxisPosition.BOTTOM
            setDrawGridLines(false)
            granularity = 1f
            this.textColor = textColor
            labelRotationAngle = 0f
        }
        chart.axisLeft.isEnabled = false
        chart.axisRight.isEnabled = false

        chart.setExtraTopOffset(60f)
        chart.extraBottomOffset = 25f
        chart.setExtraOffsets(5f, 60f, 5f, 25f)

        chart.marker = CustomChartMarker(requireContext())

        chart.onChartGestureListener = object : OnChartGestureListener {
            override fun onChartGestureStart(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
                me?.let {
                    val h = chart.getHighlightByTouchPoint(it.x, it.y)
                    if (h != null) {
                        chart.highlightValue(h, true)
                    }
                }
            }

            override fun onChartGestureEnd(me: MotionEvent?, lastPerformedGesture: ChartTouchListener.ChartGesture?) {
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

        chart.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    val h = chart.getHighlightByTouchPoint(event.x, event.y)
                    if (h != null) {
                        chart.highlightValue(h, true)
                        updateChartSelection(chart, h.x.toInt())
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = Math.abs(event.x - downX)
                    val dy = Math.abs(event.y - downY)
                    if (dy > dx && dy > mTouchSlop) {
                        v.parent.requestDisallowInterceptTouchEvent(false)
                    } else {
                        v.parent.requestDisallowInterceptTouchEvent(true)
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
                    val wasUp = event.action == MotionEvent.ACTION_UP
                    val h = if (wasUp) chart.getHighlightByTouchPoint(event.x, event.y) else null

                    chart.highlightValues(null)
                    chart.invalidate()
                    updateChartSelection(chart, -1)
                    v.parent.requestDisallowInterceptTouchEvent(false)

                    if (wasUp && h != null) {
                        val dx = Math.abs(event.x - downX)
                        val dy = Math.abs(event.y - downY)
                        if (dx < mTouchSlop && dy < mTouchSlop) {
                            val category = chart.xAxis.valueFormatter.getFormattedValue(h.x)
                            val isVehicleShare = binding.viewPagerCharts.currentItem == 1
                            showDetailsForCategory(category, isVehicleShare)
                        }
                    }
                }
            }
            true
        }

        chart.setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
            override fun onValueSelected(e: Entry?, h: Highlight?) {
                // Tıklama işlemi ACTION_UP içinde yönetiliyor
            }
            override fun onNothingSelected() {
                updateChartSelection(chart, -1)
            }
        })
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
                    // Diğer barlar: Kendi rengi
                    colors.add(color)
                }
            }
            dataSet.setColors(colors)

            // Seçim sırasında bar üzerindeki tüm yazıları kaldır (sadece marker kalsın)
            dataSet.valueFormatter = object : com.github.mikephil.charting.formatter.ValueFormatter() {
                override fun getFormattedValue(value: Float): String = ""
            }
            chart.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } else {
            // Normale dön
            dataSet.setColors(baseColors)
            dataSet.valueFormatter = object : com.github.mikephil.charting.formatter.ValueFormatter() {
                override fun getFormattedValue(value: Float): String {
                    if (value == 0f) return ""
                    return String.format(Locale("tr"), "%,.0f ₺", value)
                }
            }
        }

        lastHighlightedIndex = highlightedIndex
        chart.invalidate()
    }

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

    private fun showTransactionDetail(item: Any) {
        when (item) {
            is VehicleExpense -> {
                if (item.maintenanceId != null) {
                    viewModel.getMaintenanceById(item.maintenanceId) { maintenance ->
                        if (maintenance != null) showMaintenanceDetail(maintenance)
                    }
                } else {
                    showExpenseDetail(item)
                }
            }
            is VehicleMaintenance -> showMaintenanceDetail(item)
        }
    }

    private fun showExpenseDetail(expense: VehicleExpense) {
        val binding = DialogPaymentDetailViewBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(binding.root)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val greenColor = android.graphics.Color.parseColor("#4CAF50")
        binding.tvDetailCategoryIcon.text = "💸"
        binding.cvCategoryIcon.setCardBackgroundColor(greenColor)
        
        val vehicle = viewModel.vehicles.value.find { it.id == expense.vehicleId }
        val vehicleInfo = if (vehicle != null) {
            val bm = "${vehicle.brand ?: ""} ${vehicle.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${vehicle.plate})" else vehicle.plate
        } else {
            "Araç Bilgisi Yok"
        }
        
        binding.tvDetailName.text = expense.description
        val categoryPrefix = expense.category ?: "Araç Gideri"
        binding.tvDetailCategory.text = "$categoryPrefix • $vehicleInfo"
        
        val currencyFormat = java.text.DecimalFormat("#,##0.00 ₺", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
        binding.tvDetailAmountPrefix.text = "Gider Tutarı: "
        binding.tvDetailAmount.text = currencyFormat.format(expense.amount)
        binding.tvDetailAmount.setOnClickListener {
            val amountText = binding.tvDetailAmount.text?.toString() ?: ""
            val cleanAmountText = amountText.replace(Regex("[^0-9,.\\-]"), "").trim()
            if (cleanAmountText.isNotEmpty()) {
                val clipboard = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = android.content.ClipData.newPlainText("Tutar", cleanAmountText)
                clipboard.setPrimaryClip(clip)
                requireContext().showCustomToast("Tutar panoya kopyalandı: $cleanAmountText")
            }
        }
        binding.ivDetailAmountIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)

        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        val sdfDateTime = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())

        binding.ivDetailDateIcon.visibility = View.GONE
        binding.tvDetailDate.visibility = View.GONE
        binding.dividerDate.visibility = View.GONE
        binding.tvDetailReminder.visibility = View.GONE

        binding.dividerAmount.visibility = View.VISIBLE

        binding.layoutDetailTransactionDate.visibility = View.VISIBLE
        binding.tvDetailTransactionDate.text = "Gider Tarihi: ${sdf.format(java.util.Date(expense.date))}"
        binding.ivDetailTransactionDateIcon.setImageResource(R.drawable.ic_upcoming)
        binding.ivDetailTransactionDateIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.dividerTransactionDate.visibility = View.VISIBLE

        if (expense.mileage != null && expense.mileage > 0) {
            binding.layoutDetailMileage.visibility = View.VISIBLE
            binding.ivDetailMileageIcon.setImageResource(R.drawable.ic_speedometer_modern)
            binding.ivDetailMileageIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.tvDetailMileage.text = "Araç Kilometresi: ${java.text.DecimalFormat("#,### KM", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR"))).format(expense.mileage)}"
            binding.dividerMileage.visibility = View.VISIBLE
        } else {
            binding.layoutDetailMileage.visibility = View.GONE
            binding.dividerMileage.visibility = View.GONE
        }

        binding.layoutDetailNextMileage.visibility = View.GONE
        binding.dividerNextMileage.visibility = View.GONE
        binding.layoutDetailNextDate.visibility = View.GONE
        binding.dividerNextDate.visibility = View.GONE

        if (!expense.details.isNullOrBlank()) {
            binding.layoutDetailNotes.visibility = View.VISIBLE
            binding.tvDetailNotes.text = "Gider Detayı: ${expense.details}"
            binding.ivDetailNotesIcon.setImageResource(R.drawable.ic_summary_modern)
            binding.ivDetailNotesIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.dividerNotes.visibility = View.VISIBLE
        } else {
            binding.layoutDetailNotes.visibility = View.GONE
            binding.dividerNotes.visibility = View.GONE
        }

        binding.layoutDetailPayer.visibility = View.GONE

        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val isAdmin = sharedViewModel.isAdmin.value == true
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()

        val creatorName = if (expense.createdBy == currentUserId) {
            memberMap[currentUserId] ?: "Siz"
        } else if (!expense.createdBy.isNullOrEmpty()) {
            memberMap[expense.createdBy] ?: "Bir Üye"
        } else {
            "Bilinmiyor"
        }

        binding.layoutDetailCreatedAt.visibility = View.VISIBLE
        binding.ivDetailCreatedAtIcon.setImageResource(R.drawable.ic_history_modern)
        binding.ivDetailCreatedAtIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${sdfDateTime.format(java.util.Date(expense.createdAt))}"
        binding.dividerCreatedAt.visibility = View.VISIBLE

        binding.layoutDetailCreator.visibility = View.VISIBLE
        binding.ivDetailCreatorIcon.setImageResource(R.drawable.ic_person)
        binding.ivDetailCreatorIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailCreator.text = "Kaydeden: $creatorName"
        binding.dividerCreator.visibility = View.VISIBLE

        val detailParent = binding.layoutDetailCreator.parent as LinearLayout
        detailParent.removeView(binding.layoutDetailCreator)
        detailParent.removeView(binding.dividerCreator)
        detailParent.removeView(binding.layoutDetailCreatedAt)
        detailParent.removeView(binding.dividerCreatedAt)
        
        detailParent.addView(binding.layoutDetailCreator)
        detailParent.addView(binding.dividerCreator)
        detailParent.addView(binding.layoutDetailCreatedAt)
        
        val defaultColor = binding.tvDetailName.currentTextColor
        val textViews = listOf(
            binding.tvDetailAmountPrefix, binding.tvDetailAmount,
            binding.tvDetailMileage, binding.tvDetailTransactionDate, 
            binding.tvDetailNotes, binding.tvDetailCreatedAt, binding.tvDetailCreator
        )
        textViews.forEach {
            it.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Body1)
            it.setTextColor(defaultColor)
            it.alpha = 1.0f
        }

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

        val canModify = (expense.createdBy == null || expense.createdBy == currentUserId) || isAdmin

        if (canModify) {
            binding.layoutAdminActions.visibility = View.VISIBLE
            binding.btnDetailEdit.setOnClickListener {
                dialog.dismiss()
                showEditExpenseDialog(expense)
            }

            binding.btnDetailDelete.setOnClickListener {
                dialog.dismiss()
                showDeleteExpenseConfirmation(expense)
            }
        } else {
            binding.layoutAdminActions.visibility = View.GONE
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

    private fun showMaintenanceDetail(maintenance: VehicleMaintenance) {
        val binding = DialogPaymentDetailViewBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(binding.root)
            .create()
        
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val greenColor = android.graphics.Color.parseColor("#4CAF50")
        
        binding.tvDetailCategoryIcon.text = "🛠️"
        binding.cvCategoryIcon.setCardBackgroundColor(greenColor)
        
        val vehicle = viewModel.vehicles.value.find { it.id == maintenance.vehicleId }
        val vehicleInfo = if (vehicle != null) {
            val bm = "${vehicle.brand ?: ""} ${vehicle.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${vehicle.plate})" else vehicle.plate
        } else {
            "Araç Bilgisi Yok"
        }
        binding.tvDetailName.text = maintenance.description
        binding.tvDetailCategory.text = "Araç Bakımı • $vehicleInfo"
        
        val currencyFormat = java.text.DecimalFormat("#,##0.00 ₺", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
        binding.tvDetailAmountPrefix.text = "Bakım Tutarı: "
        binding.tvDetailAmount.text = currencyFormat.format(maintenance.cost)
        binding.ivDetailAmountIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)

        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        val sdfDateTime = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())

        binding.ivDetailDateIcon.visibility = View.GONE
        binding.tvDetailDate.visibility = View.GONE
        binding.dividerDate.visibility = View.GONE
        binding.tvDetailReminder.visibility = View.GONE

        binding.layoutDetailMileage.visibility = View.VISIBLE
        binding.ivDetailMileageIcon.setImageResource(R.drawable.ic_speedometer_modern)
        binding.ivDetailMileageIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailMileage.text = "Kilometre: ${java.text.DecimalFormat("#,### KM", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR"))).format(maintenance.mileage)}"
        binding.dividerMileage.visibility = View.VISIBLE

        binding.layoutDetailTransactionDate.visibility = View.VISIBLE
        binding.tvDetailTransactionDate.text = "Bakım Tarihi: ${sdf.format(java.util.Date(maintenance.date))}"
        binding.ivDetailTransactionDateIcon.setImageResource(R.drawable.ic_upcoming)
        binding.ivDetailTransactionDateIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.dividerTransactionDate.visibility = View.VISIBLE
        
        binding.layoutDetailNotes.visibility = View.VISIBLE
        binding.ivDetailNotesIcon.setImageResource(R.drawable.ic_summary_modern)
        binding.ivDetailNotesIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        val partsText = maintenance.replacedParts?.trim()
        binding.tvDetailNotes.text = if (partsText.isNullOrEmpty()) "Değişen Parçalar: -" else "Değişen Parçalar:\n$partsText"
        binding.dividerNotes.visibility = View.VISIBLE

        val kmFormat = java.text.DecimalFormat("#,### KM", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
        
        if (maintenance.nextMaintenanceMileage != null) {
            binding.layoutDetailNextMileage.visibility = View.VISIBLE
            binding.ivDetailNextMileageIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.tvDetailNextMileage.text = "Sonraki Bakım KM: ${kmFormat.format(maintenance.nextMaintenanceMileage)}"
            binding.dividerNextMileage.visibility = View.VISIBLE
        } else {
            binding.layoutDetailNextMileage.visibility = View.GONE
            binding.dividerNextMileage.visibility = View.GONE
        }

        if (maintenance.nextMaintenanceDate != null) {
            binding.layoutDetailNextDate.visibility = View.VISIBLE
            binding.ivDetailNextDateIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
            binding.tvDetailNextDate.text = "Sonraki Bakım Tarihi: ${sdf.format(java.util.Date(maintenance.nextMaintenanceDate))}"
            binding.dividerNextDate.visibility = View.VISIBLE
        } else {
            binding.layoutDetailNextDate.visibility = View.GONE
            binding.dividerNextDate.visibility = View.GONE
        }
        
        binding.layoutDetailPayer.visibility = View.VISIBLE
        binding.ivPaidIcon.setImageResource(R.drawable.ic_car_nav_modern)
        binding.ivPaidIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailPaidBy.text = "Servis/Konum: ${maintenance.location ?: "-"}"
        binding.tvDetailCompletionDate.visibility = View.GONE

        val currentUserId = FirebaseAuth.getInstance().currentUser?.uid
        val isAdmin = sharedViewModel.isAdmin.value == true
        val memberMap = sharedViewModel.memberMap.value ?: emptyMap()
        val isCreator = maintenance.createdBy == null || maintenance.createdBy == currentUserId
        val canModify = isCreator || isAdmin

        val creatorName = if (maintenance.createdBy == currentUserId) {
            memberMap[currentUserId] ?: "Siz"
        } else if (!maintenance.createdBy.isNullOrEmpty()) {
            memberMap[maintenance.createdBy] ?: "Bir Üye"
        } else {
            "Bilinmiyor"
        }

        binding.layoutDetailCreatedAt.visibility = View.VISIBLE
        binding.ivDetailCreatedAtIcon.setImageResource(R.drawable.ic_history_modern)
        binding.ivDetailCreatedAtIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailCreatedAt.text = "Kaydetme Tarihi: ${sdfDateTime.format(java.util.Date(maintenance.createdAt))}"
        binding.dividerCreatedAt.visibility = View.VISIBLE

        binding.layoutDetailCreator.visibility = View.VISIBLE
        binding.ivDetailCreatorIcon.setImageResource(R.drawable.ic_person)
        binding.ivDetailCreatorIcon.imageTintList = android.content.res.ColorStateList.valueOf(greenColor)
        binding.tvDetailCreator.text = "Kaydeden: $creatorName"
        binding.dividerCreator.visibility = View.VISIBLE

        val detailParent = binding.layoutDetailCreator.parent as LinearLayout
        detailParent.removeView(binding.layoutDetailPayer)
        detailParent.removeView(binding.dividerCreatedAt)
        val creatorIndex = detailParent.indexOfChild(binding.layoutDetailCreator)
        detailParent.addView(binding.layoutDetailPayer, creatorIndex)
        detailParent.addView(binding.dividerCreatedAt, creatorIndex + 1)

        val defaultColor = binding.tvDetailName.currentTextColor
        val textViews = listOf(
            binding.tvDetailAmountPrefix, binding.tvDetailAmount,
            binding.tvDetailMileage, binding.tvDetailTransactionDate,
            binding.tvDetailNotes, binding.tvDetailPaidBy,
            binding.tvDetailCreatedAt, binding.tvDetailCreator,
            binding.tvDetailNextMileage, binding.tvDetailNextDate
        )
        textViews.forEach {
            it.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Body1)
            it.setTextColor(defaultColor)
            it.alpha = 1.0f
        }

        val dividers = listOf(
            binding.dividerAmount, binding.dividerDate, binding.dividerMileage,
            binding.dividerTransactionDate, binding.dividerNotes, binding.dividerCreator,
            binding.dividerCreatedAt, binding.dividerNextMileage, binding.dividerNextDate
        )
        val margin4dp = (4 * resources.displayMetrics.density).toInt()
        dividers.forEach {
            val params = it.layoutParams as ViewGroup.MarginLayoutParams
            params.topMargin = margin4dp
            params.bottomMargin = margin4dp
            it.layoutParams = params
        }

        if (canModify) {
            binding.layoutAdminActions.visibility = View.VISIBLE
            binding.btnDetailEdit.setOnClickListener {
                dialog.dismiss()
                showEditMaintenanceDialog(maintenance)
            }

            binding.btnDetailDelete.setOnClickListener {
                dialog.dismiss()
                showDeleteMaintenanceConfirmation(maintenance)
            }
        } else {
            binding.layoutAdminActions.visibility = View.GONE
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

    private fun showEditExpenseDialog(expense: VehicleExpense) {
        val dialogBinding = DialogAddVehicleExpenseBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialogBinding.tvDialogTitle.text = "Gideri Düzenle"
        
        val vehicles = viewModel.vehicles.value
        val vehicleItems = vehicles.map { 
            val bm = "${it.brand ?: ""} ${it.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${it.plate})" else "${it.name} (${it.plate})"
        }
        val vehicleAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, vehicleItems)
        dialogBinding.actvExpenseVehicle.setAdapter(vehicleAdapter)
        
        var selectedVehicleId = expense.vehicleId
        val currentVehicleIndex = vehicles.indexOfFirst { it.id == expense.vehicleId }
        if (currentVehicleIndex != -1) {
            dialogBinding.actvExpenseVehicle.setText(vehicleItems[currentVehicleIndex], false)
        }

        dialogBinding.actvExpenseVehicle.setOnItemClickListener { _, _, position, _ ->
            selectedVehicleId = vehicles[position].id
        }

        val categories = listOf("Parça", "İşçilik", "Malzeme Alımı", "Yakıt", "Vergi/Sigorta", "Temizlik", "Aksesuar", "Diğer")
        val categoryAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, categories)
        dialogBinding.actvExpenseCategory.setAdapter(categoryAdapter)
        
        expense.category?.let {
            dialogBinding.actvExpenseCategory.setText(it, false)
        }

        dialogBinding.tilExpenseDesc.editText?.setText(expense.description)
        dialogBinding.tilExpenseDetails.editText?.setText(expense.details)
        
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        dialogBinding.etExpenseDate.setText(sdf.format(java.util.Date(expense.date)))
        
        SmartTextWatcher.applyAmountFormatting(dialogBinding.tilExpenseAmount.editText!!)
        dialogBinding.tilExpenseAmount.editText?.setText(String.format(java.util.Locale("tr", "TR"), "%.2f", expense.amount))
        
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilExpenseMileage.editText!!, false)
        val df = java.text.DecimalFormat("#,###", java.text.DecimalFormatSymbols(java.util.Locale("tr", "TR")))
        dialogBinding.tilExpenseMileage.editText?.setText(expense.mileage?.let { df.format(it) } ?: "")

        val expenseCalendar = java.util.Calendar.getInstance().apply { timeInMillis = expense.date }
        var selectedDateMillis = expense.date
        
        dialogBinding.etExpenseDate.setOnClickListener {
            showWheelDatePickerDialog(expenseCalendar) { isCleared ->
                if (!isCleared) {
                    selectedDateMillis = expenseCalendar.timeInMillis
                    dialogBinding.etExpenseDate.setText(sdf.format(expenseCalendar.time))
                }
            }
        }

        dialogBinding.btnSaveExpense.setOnClickListener {
            val desc = dialogBinding.tilExpenseDesc.editText?.text.toString()
            val details = dialogBinding.tilExpenseDetails.editText?.text.toString()
            val category = dialogBinding.actvExpenseCategory.text.toString()
            val amountStr = dialogBinding.tilExpenseAmount.editText?.text.toString().replace(".", "").replace(",", ".")
            val mileageStr = dialogBinding.tilExpenseMileage.editText?.text.toString().replace(".", "")

            if (desc.isBlank() || amountStr.isBlank() || mileageStr.isBlank()) {
                context?.showCustomToast("Lütfen açıklama, tutar ve km giriniz")
                return@setOnClickListener
            }

            val amount = amountStr.toDoubleOrNull() ?: expense.amount
            val mileage = mileageStr.toIntOrNull()

            val updatedExpense = expense.copy(
                vehicleId = selectedVehicleId,
                description = desc,
                details = details,
                category = category.ifBlank { null },
                date = selectedDateMillis,
                amount = amount,
                mileage = mileage,
                updatedAt = System.currentTimeMillis()
            )

            viewModel.updateExpense(updatedExpense)
            dialog.dismiss()
            context?.showCustomToast("Gider kaydı güncellendi")
        }

        dialogBinding.btnCancelExpense.setOnClickListener { dialog.dismiss() }
        dialog.show()

        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showEditMaintenanceDialog(maintenance: VehicleMaintenance) {
        val dialogBinding = DialogAddVehicleMaintenanceBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(requireContext())
            .setView(dialogBinding.root)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialogBinding.tvDialogTitle.text = "Bakımı Düzenle"
        
        val vehicles = viewModel.vehicles.value
        val vehicleItems = vehicles.map { 
            val bm = "${it.brand ?: ""} ${it.model ?: ""}".trim()
            if (bm.isNotEmpty()) "$bm (${it.plate})" else "${it.name} (${it.plate})"
        }
        val vehicleAdapter = android.widget.ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, vehicleItems)
        dialogBinding.actvMaintenanceVehicle.setAdapter(vehicleAdapter)
        
        var selectedVehicleId = maintenance.vehicleId
        val currentVehicleIndex = vehicles.indexOfFirst { it.id == maintenance.vehicleId }
        if (currentVehicleIndex != -1) {
            dialogBinding.actvMaintenanceVehicle.setText(vehicleItems[currentVehicleIndex], false)
        }

        dialogBinding.actvMaintenanceVehicle.setOnItemClickListener { _, _, position, _ ->
            selectedVehicleId = vehicles[position].id
        }

        dialogBinding.tilMaintenanceDesc.editText?.setText(maintenance.description)
        dialogBinding.tilMaintenanceLocation.editText?.setText(maintenance.location)
        dialogBinding.tilMaintenanceParts.editText?.setText(maintenance.replacedParts)
        
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("tr", "TR"))
        dialogBinding.etMaintenanceDate.setText(sdf.format(java.util.Date(maintenance.date)))
        
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilMaintenanceMileage.editText!!, false)
        SmartTextWatcher.applyNumericFormatting(dialogBinding.tilNextMaintenanceMileage.editText!!, false)
        SmartTextWatcher.applyAmountFormatting(dialogBinding.tilMaintenanceCost.editText!!)
        SmartTextWatcher.applyBulletFormatting(dialogBinding.tilMaintenanceParts.editText!!)

        dialogBinding.tilMaintenanceMileage.editText?.setText(maintenance.mileage.toString())
        dialogBinding.tilMaintenanceCost.editText?.setText(String.format(java.util.Locale("tr", "TR"), "%.2f", maintenance.cost))
        
        maintenance.nextMaintenanceMileage?.let {
            dialogBinding.tilNextMaintenanceMileage.editText?.setText(it.toString())
        }
        
        val maintenanceCalendar = java.util.Calendar.getInstance().apply { timeInMillis = maintenance.date }
        var selectedDateMillis = maintenance.date
        
        dialogBinding.etMaintenanceDate.setOnClickListener {
            showWheelDatePickerDialog(maintenanceCalendar) { isCleared ->
                if (!isCleared) {
                    selectedDateMillis = maintenanceCalendar.timeInMillis
                    dialogBinding.etMaintenanceDate.setText(sdf.format(maintenanceCalendar.time))
                }
            }
        }

        val nextMaintenanceCalendar = java.util.Calendar.getInstance()
        var selectedNextDateMillis: Long? = maintenance.nextMaintenanceDate
        
        maintenance.nextMaintenanceDate?.let {
            nextMaintenanceCalendar.timeInMillis = it
            dialogBinding.etNextMaintenanceDate.setText(sdf.format(java.util.Date(it)))
        }
        
        dialogBinding.etNextMaintenanceDate.setOnClickListener {
            showWheelDatePickerDialog(nextMaintenanceCalendar) { isCleared ->
                if (isCleared) {
                    dialogBinding.etNextMaintenanceDate.setText("")
                    selectedNextDateMillis = null
                } else {
                    selectedNextDateMillis = nextMaintenanceCalendar.timeInMillis
                    dialogBinding.etNextMaintenanceDate.setText(sdf.format(nextMaintenanceCalendar.time))
                }
            }
        }

        dialogBinding.btnSaveMaintenance.setOnClickListener {
            val desc = dialogBinding.tilMaintenanceDesc.editText?.text.toString()
            val location = dialogBinding.tilMaintenanceLocation.editText?.text.toString()
            val parts = dialogBinding.tilMaintenanceParts.editText?.text.toString()
            val mileageStr = dialogBinding.tilMaintenanceMileage.editText?.text.toString().replace(".", "")
            val costStr = dialogBinding.tilMaintenanceCost.editText?.text.toString().replace(".", "").replace(",", ".")
            val nextMileageStr = dialogBinding.tilNextMaintenanceMileage.editText?.text.toString().replace(".", "")

            if (desc.isBlank()) {
                context?.showCustomToast("Lütfen açıklama giriniz")
                return@setOnClickListener
            }

            val mileage = mileageStr.toIntOrNull() ?: maintenance.mileage
            val cost = costStr.toDoubleOrNull() ?: maintenance.cost
            val nextMileage = nextMileageStr.toIntOrNull()

            if (nextMileage != null && nextMileage <= mileage) {
                context?.showCustomToast("Gelecek bakım kilometresi mevcut kilometreden büyük olmalıdır")
                return@setOnClickListener
            }

            if (selectedNextDateMillis != null && selectedNextDateMillis!! <= selectedDateMillis) {
                context?.showCustomToast("Gelecek bakım tarihi bakım tarihinden sonra olmalıdır")
                return@setOnClickListener
            }

            val updatedMaintenance = maintenance.copy(
                vehicleId = selectedVehicleId,
                description = desc,
                location = location,
                replacedParts = parts,
                date = selectedDateMillis,
                mileage = mileage,
                cost = cost,
                nextMaintenanceMileage = nextMileage,
                nextMaintenanceDate = selectedNextDateMillis,
                updatedAt = System.currentTimeMillis()
            )

            viewModel.updateMaintenance(updatedMaintenance)
            dialog.dismiss()
            context?.showCustomToast("Bakım kaydı güncellendi")
        }

        dialogBinding.btnCancelMaintenance.setOnClickListener { dialog.dismiss() }
        dialog.show()
        val window = dialog.window
        if (window != null) {
            val displayMetrics = resources.displayMetrics
            window.setLayout((displayMetrics.widthPixels * 0.9).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showDeleteExpenseConfirmation(expense: VehicleExpense) {
        showModernConfirmationDialog(
            title = "Gideri Sil",
            message = "${expense.description} kaydını silmek istediğinizden emin misiniz?",
            iconResId = R.drawable.ic_delete,
            iconColor = "#F44336",
            iconBgColor = "#FFEBEE",
            onConfirm = {
                viewModel.deleteExpense(expense)
                context?.showCustomToast("Gider kaydı silindi")
            }
        )
    }

    private fun showDeleteMaintenanceConfirmation(maintenance: VehicleMaintenance) {
        showModernConfirmationDialog(
            title = "Bakımı Sil",
            message = "${maintenance.description} kaydını silmek istediğinizden emin misiniz?",
            iconResId = R.drawable.ic_delete,
            iconColor = "#F44336",
            iconBgColor = "#FFEBEE",
            onConfirm = {
                viewModel.deleteMaintenance(maintenance)
                context?.showCustomToast("Bakım kaydı silindi")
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

    private fun showWheelDatePickerDialog(calendar: Calendar, onDateSelected: (Boolean) -> Unit) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_wheel_date_picker, null)
        val npDay = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_day)
        val npMonth = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_month)
        val npYear = dialogView.findViewById<android.widget.NumberPicker>(R.id.np_year)
        val tvDayName = dialogView.findViewById<TextView>(R.id.tv_selected_day_name)
        val btnOk = dialogView.findViewById<View>(R.id.btn_ok)
        val btnCancel = dialogView.findViewById<View>(R.id.btn_cancel)
        val btnClear = dialogView.findViewById<View>(R.id.btn_clear)

        npDay.visibility = View.VISIBLE
        tvDayName.visibility = View.VISIBLE
        btnClear.visibility = View.VISIBLE

        val months = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        npMonth.minValue = 0; npMonth.maxValue = 11; npMonth.displayedValues = months; npMonth.value = calendar.get(Calendar.MONTH)
        npYear.minValue = 2000; npYear.maxValue = 2045; npYear.value = calendar.get(Calendar.YEAR)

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
            val sdf = java.text.SimpleDateFormat("EEEE", Locale("tr", "TR"))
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

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
