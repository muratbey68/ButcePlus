package com.my.butceyonetimi

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*

class WidgetRemoteViewsService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return PaymentRemoteViewsFactory(this.applicationContext)
    }
}

class PaymentRemoteViewsFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {

    private var paymentList: List<Payment> = listOf()
    private var uniqueCreators: List<String> = listOf()
    private var vehicleList: List<Vehicle> = listOf()
    private var reminderList: List<VehicleServiceReminder> = listOf()
    private var chartLegendItems: List<Pair<String, Double>> = listOf()
    private var memberMap: Map<String, String> = emptyMap()
    private var chartBitmap: Bitmap? = null
    private var hasChartData = false
    private var chartTitle = "Özet"
    private var chartTotalText = "0.00 TL"
    private var chartPendingText = "0.00 TL"
    private var showChart = true
    private var currentPeriodStart: Long = 0
    private var currentPeriodEnd: Long = 0
    
    private val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
    private val monthFormat = SimpleDateFormat("MMMM", Locale("tr", "TR"))
    private val turkishLocale = Locale("tr", "TR")
    private val numberFormat = NumberFormat.getInstance(turkishLocale).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }

    override fun onCreate() {}

    override fun onDataSetChanged() {
        val startTimeMeasure = System.currentTimeMillis()
        android.util.Log.d("WidgetRemoteViews", "onDataSetChanged started")
        
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val selectedTab = prefs.getString(Constants.KEY_WIDGET_SELECTED_TAB, "budget") ?: "budget"
        
        if (selectedTab == "vehicle") {
            loadVehicleData()
            return
        }

        showChart = prefs.getBoolean(Constants.KEY_WIDGET_SHOW_CHART, true)
        val isFirstLaunchDone = prefs.getBoolean(Constants.KEY_FIRST_LAUNCH_DONE, false)
        val currentUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
        
        if (currentUser == null && !isFirstLaunchDone) {
            paymentList = emptyList()
            hasChartData = false
            android.util.Log.d("WidgetRemoteViews", "onDataSetChanged: No user session, skipping")
            return
        }

        var identityToken: Long = 0
        try {
            identityToken = android.os.Binder.clearCallingIdentity()
            val database = PaymentDatabase.getDatabase(context)
            
            val settingsPrefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
            val preferredDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
            
            // Bütçe dönemi hesaplama (SharedViewModel ile uyumlu)
            val nowCal = Calendar.getInstance()
            val currentDay = nowCal.get(Calendar.DAY_OF_MONTH)
            
            val startCal = nowCal.clone() as Calendar
            // Eğer bugün maaş gününden önceyse, periyot geçen ay başlamıştır
            if (currentDay < preferredDay) {
                startCal.add(Calendar.MONTH, -1)
            }
            
            val startDay = minOf(preferredDay, startCal.getActualMaximum(Calendar.DAY_OF_MONTH))
            startCal.set(Calendar.DAY_OF_MONTH, startDay)
            startCal.set(Calendar.HOUR_OF_DAY, 0); startCal.set(Calendar.MINUTE, 0); startCal.set(Calendar.SECOND, 0); startCal.set(Calendar.MILLISECOND, 0)

            val nextCal = startCal.clone() as Calendar
            nextCal.add(Calendar.MONTH, 1)
            val nextDay = minOf(preferredDay, nextCal.getActualMaximum(Calendar.DAY_OF_MONTH))
            nextCal.set(Calendar.DAY_OF_MONTH, nextDay)
            
            val endCal = nextCal.clone() as Calendar
            endCal.add(Calendar.DAY_OF_MONTH, -1)
            endCal.set(Calendar.HOUR_OF_DAY, 23); endCal.set(Calendar.MINUTE, 59); endCal.set(Calendar.SECOND, 59); endCal.set(Calendar.MILLISECOND, 999)

            var startTime = startCal.timeInMillis
            var endTime = endCal.timeInMillis
            
            // Tüm ödemeleri al (Raw)
            val allPaymentsRaw = database.paymentDao().getAllPaymentsRawSync() ?: emptyList()
            android.util.Log.d("WidgetRemoteViews", "Fetched ${allPaymentsRaw.size} raw payments from DB")
            
            // Yaklaşan ödemeler listesi için filtreleme ve GRUPLAMA
            // Taksitli işlemlerde aynı döneme birden fazla taksit düşüyorsa (nadir ama mümkün) veya 
            // aynı installmentGroupId'ye sahip kayıtları tekilleştirmek için gruplayalım.
            paymentList = allPaymentsRaw.filter { 
                it.isActive && !it.isDeleted && it.completionDate == null && it.paymentDate in startTime..endTime 
            }.groupBy { 
                // Eğer taksitli ise installmentGroupId'ye göre, değilse remoteId bazlı grupla (senkronizasyon kaynaklı tekrarları önlemek için)
                if (it.isInstallment && it.installmentGroupId != null) {
                    "inst_${it.installmentGroupId}_${it.currentInstallment}"
                } else {
                    "single_${it.remoteId}"
                }
            }.map { group -> 
                // Her gruptan birini seç
                group.value.first()
            }.sortedBy { it.paymentDate }

            // EĞER BU AYDA BEKLEYEN ÖDEME KALMADIYSA GELECEK AYI GÖSTER
            if (paymentList.isEmpty()) {
                val nextStartCal = nextCal.clone() as Calendar
                val nextStartDay = minOf(preferredDay, nextStartCal.getActualMaximum(Calendar.DAY_OF_MONTH))
                nextStartCal.set(Calendar.DAY_OF_MONTH, nextStartDay)
                nextStartCal.set(Calendar.HOUR_OF_DAY, 0); nextStartCal.set(Calendar.MINUTE, 0); nextStartCal.set(Calendar.SECOND, 0); nextStartCal.set(Calendar.MILLISECOND, 0)

                val nextEndCal = nextStartCal.clone() as Calendar
                nextEndCal.add(Calendar.MONTH, 1)
                val nextEndDay = minOf(preferredDay, nextEndCal.getActualMaximum(Calendar.DAY_OF_MONTH))
                nextEndCal.set(Calendar.DAY_OF_MONTH, nextEndDay)
                nextEndCal.add(Calendar.DAY_OF_MONTH, -1)
                nextEndCal.set(Calendar.HOUR_OF_DAY, 23); nextEndCal.set(Calendar.MINUTE, 59); nextEndCal.set(Calendar.SECOND, 59); nextEndCal.set(Calendar.MILLISECOND, 999)

                val nextStartTime = nextStartCal.timeInMillis
                val nextEndTime = nextEndCal.timeInMillis

                val nextMonthPayments = allPaymentsRaw.filter {
                    it.isActive && !it.isDeleted && it.completionDate == null && it.paymentDate in nextStartTime..nextEndTime
                }.groupBy { 
                    if (it.isInstallment && it.installmentGroupId != null) {
                        "inst_${it.installmentGroupId}_${it.currentInstallment}"
                    } else {
                        "single_${it.remoteId}"
                    }
                }.map { group -> 
                    group.value.first()
                }.sortedBy { it.paymentDate }

                if (nextMonthPayments.isNotEmpty()) {
                    paymentList = nextMonthPayments
                    startTime = nextStartTime
                    endTime = nextEndTime
                    // Grafik için de ayarlandığından emin olmak için startCal'ı güncelliyoruz
                    startCal.timeInMillis = nextStartTime
                }
            }

            currentPeriodStart = startTime
            currentPeriodEnd = endTime

            // Benzersiz oluşturucuları belirle (Renklendirme şartı için)
            uniqueCreators = paymentList.mapNotNull { it.createdBy }.distinct()

            // Period (startCal) verisini aktif döneme eşitle
            startCal.timeInMillis = startTime

            // Üye haritasını önbellekten yükle
            loadMemberMap()

            if (showChart) {
                val allIncomes = database.incomeDao().getAllIncomesSync() ?: emptyList()
                val chartType = prefs.getString(Constants.KEY_WIDGET_CHART_TYPE, "expense") ?: "expense"
                prepareChartData(allPaymentsRaw, allIncomes, chartType, startTime, endTime, startCal)
            } else {
                hasChartData = false
            }
            
            android.util.Log.d("WidgetRemoteViews", "onDataSetChanged finished. Items: ${paymentList.size}, Duration: ${System.currentTimeMillis() - startTimeMeasure}ms")
        } catch (e: Exception) {
            android.util.Log.e("WidgetRemoteViews", "Error in onDataSetChanged", e)
            paymentList = emptyList()
        } finally {
            if (identityToken != 0L) {
                android.os.Binder.restoreCallingIdentity(identityToken)
            }
        }
    }


    private fun loadVehicleData() {
        var identityToken: Long = 0
        try {
            identityToken = android.os.Binder.clearCallingIdentity()
            val database = PaymentDatabase.getDatabase(context)
            
            val allVehicles = database.vehicleDao().getAllVehiclesRawSync()
            vehicleList = allVehicles.filter { !it.isDeleted }
            
            val allReminders = database.vehicleDao().getAllRemindersRawSync()
            reminderList = allReminders.filter { !it.isDeleted && !it.isCompleted }
            
            hasChartData = false
        } catch (e: Exception) {
            android.util.Log.e("WidgetRemoteViews", "Error loading vehicle data", e)
            vehicleList = emptyList()
        } finally {
            if (identityToken != 0L) {
                android.os.Binder.restoreCallingIdentity(identityToken)
            }
        }
    }

    private fun prepareChartData(payments: List<Payment>, incomes: List<Income>, chartType: String, startTime: Long, endTime: Long, startCal: Calendar) {
        val monthName = monthFormat.format(startCal.time)
        chartTitle = if (chartType == "expense") "Gider Dağılımı ($monthName)" else "Gelir Dağılımı ($monthName)"
        val groupedData = mutableMapOf<String, Double>()
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val defaultCurrency = prefs.getString(Constants.KEY_DEFAULT_CURRENCY, "TRY") ?: "TRY"
        
        // Kaydedilmiş döviz kurlarını al
        val rates = mutableMapOf<String, Double>()
        listOf("USD", "EUR", "GBP").forEach { code ->
            val rate = prefs.getFloat("rate_$code", 0f).toDouble()
            if (rate > 0) rates[code] = rate
        }

        fun convertToDefault(amount: Double, fromCurrency: String): Double {
            if (fromCurrency == defaultCurrency) return amount
            
            // Önce TRY'ye çevir
            val amountInTry = when (fromCurrency) {
                "TRY" -> amount
                "USD" -> amount * (rates["USD"] ?: 1.0)
                "EUR" -> amount * (rates["EUR"] ?: 1.0)
                "GBP" -> amount * (rates["GBP"] ?: 1.0)
                else -> amount
            }

            // TRY'den hedef para birimine çevir
            return when (defaultCurrency) {
                "TRY" -> amountInTry
                "USD" -> amountInTry / (rates["USD"] ?: 1.0)
                "EUR" -> amountInTry / (rates["EUR"] ?: 1.0)
                "GBP" -> amountInTry / (rates["GBP"] ?: 1.0)
                else -> amountInTry
            }
        }

        val prefix = if (chartType == "expense") "Toplam Gider" else "Toplam Gelir"
        val symbol = when (defaultCurrency) { "TRY" -> "₺"; "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; else -> defaultCurrency }

        if (chartType == "expense") {
            var pendingTotal = 0.0
            
            // Taksitli ve normal ödemeleri, listede olduğu gibi önce tekilleştirelim
            val uniquePayments = payments.filter {
                (!it.isDeleted || it.completionDate != null) && it.paymentDate in startTime..endTime
            }.groupBy {
                if (it.isInstallment && it.installmentGroupId != null) {
                    "inst_${it.installmentGroupId}_${it.currentInstallment}"
                } else {
                    "single_${it.remoteId}"
                }
            }.map { group ->
                group.value.first()
            }

            uniquePayments.forEach {
                val convertedAmount = convertToDefault(it.amount, it.currencyCode)
                val normalizedCategory = CategoryUtils.normalizeCategory(it.category)
                groupedData[normalizedCategory] = (groupedData[normalizedCategory] ?: 0.0) + convertedAmount

                if (it.completionDate == null && !it.isDeleted) {
                    pendingTotal += convertedAmount
                }
            }
            chartPendingText = "Bekleyen: ${numberFormat.format(pendingTotal)} $symbol"
        } else {
            // Gelirleri de giderler gibi tekilleştirelim (remoteId bazlı)
            val uniqueIncomes = incomes.filter { !it.isDeleted }.groupBy { it.remoteId }.map { it.value.first() }
            
            uniqueIncomes.forEach { income ->
                var isIncluded = false
                if (income.isRecurring && income.dayOfMonth > 0) {
                    // Yinelenen gelir kontrolü
                    for (offset in 0..1) {
                        val occCal = startCal.clone() as Calendar
                        occCal.add(Calendar.MONTH, offset)
                        val occDay = minOf(income.dayOfMonth, occCal.getActualMaximum(Calendar.DAY_OF_MONTH))
                        occCal.set(Calendar.DAY_OF_MONTH, occDay)
                        occCal.set(Calendar.HOUR_OF_DAY, 0); occCal.set(Calendar.MINUTE, 0); occCal.set(Calendar.SECOND, 0)
                        val occMillis = occCal.timeInMillis
                        
                        if (occMillis in startTime..endTime) {
                            val started = occMillis >= income.createdAt
                            val notEnded = income.endDate?.let { occMillis <= it } ?: true
                            if (started && notEnded) { isIncluded = true; break }
                        }
                    }
                } else {
                    // Normal gelir kontrolü
                    if (income.createdAt in startTime..endTime) {
                        isIncluded = true
                    }
                }

                if (isIncluded) {
                    val convertedAmount = convertToDefault(income.amount, income.currencyCode)
                    val normalizedCategory = CategoryUtils.normalizeCategory(income.category)
                    groupedData[normalizedCategory] = (groupedData[normalizedCategory] ?: 0.0) + convertedAmount
                }
            }
            chartPendingText = "" // Gelirlerde bekleyen tutar gösterilmiyor
        }


        if (groupedData.isNotEmpty()) {
            val sortedList = groupedData.toList().sortedByDescending { it.second }
            // Maksimum 8 kategori gösterelim (widget alanı için ideal)
            val maxItems = 8
            
            if (sortedList.size <= maxItems) {
                chartLegendItems = sortedList
            } else {
                val topItems = sortedList.take(maxItems - 1)
                val othersTotal = sortedList.drop(maxItems - 1).sumOf { it.second }
                val updatedLegend = topItems.toMutableList()
                updatedLegend.add(Pair("Diğer", othersTotal))
                chartLegendItems = updatedLegend
            }

            val total = groupedData.values.sum()
            chartTotalText = "$prefix: ${numberFormat.format(total)} $symbol"
            
            val isIncomeType = chartType == "income"
            val chartStyle = prefs.getString(Constants.KEY_WIDGET_CHART_STYLE, "pie") ?: "pie"
            chartBitmap = if (chartStyle == "bar") {
                generateBarChartBitmap(chartLegendItems, isIncomeType)
            } else {
                generatePieChartBitmap(chartLegendItems, isIncomeType)
            }
            hasChartData = true
        } else {
            chartLegendItems = emptyList()
            hasChartData = false
            chartBitmap = null
            chartTotalText = "$prefix: 0.00 $symbol"
            chartPendingText = "Bekleyen: 0.00 $symbol"
        }
    }

    private fun getChartColorsList() = listOf(
        "#42A5F5", "#66BB6A", "#FFA726", "#EF5350", "#AB47BC", "#26C6DA",
        "#FF7043", "#D4E157", "#26A69A", "#5C6BC0", "#EC407A", "#78909C",
        "#1DE9B6", "#FFD600", "#FF4081", "#7C4DFF", "#00E5FF", "#00E676"
    ).map { Color.parseColor(it) }

    private fun generatePieChartBitmap(items: List<Pair<String, Double>>, isIncome: Boolean): Bitmap? {
        return try {
            val size = 400
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
            val total = items.sumOf { it.second }
            if (total <= 0) return null
            
            var currentAngle = -90f
            val rect = RectF(30f, 30f, size - 30f, size - 30f)
            val colors = getChartColorsList()

            // Listedeki sırayla (Legend ile aynı sırada) renkleri ve dilimleri çiz
            items.forEachIndexed { index, pair ->
                val sweep = (pair.second / total * 360).toFloat()
                paint.color = colors[index % colors.size]
                canvas.drawArc(rect, currentAngle, sweep, true, paint)
                currentAngle += sweep
            }

            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            canvas.drawCircle(size / 2f, size / 2f, size / 5f, paint)
            bitmap
        } catch (e: Exception) { null }
    }

    private fun generateBarChartBitmap(items: List<Pair<String, Double>>, isIncome: Boolean): Bitmap? {
        return try {
            val w = 700; val h = 360
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
            val max = items.maxOfOrNull { it.second } ?: 1.0
            val colors = getChartColorsList()
            val barW = 60f; val space = 30f
            var currX = (w - (items.size * (barW + space))) / 2f
            items.forEachIndexed { index, pair ->
                val barH = (pair.second / max * (h - 100)).toFloat().coerceAtLeast(10f)
                paint.color = colors[index % colors.size]
                canvas.drawRoundRect(RectF(currX, h - barH - 40f, currX + barW, h - 40f), 8f, 8f, paint)
                
                // Değerleri çiz (tutar)
                paint.color = Color.WHITE
                paint.textSize = 24f
                paint.textAlign = Paint.Align.CENTER
                val amountStr = String.format(turkishLocale, "%,.2f", pair.second)
                canvas.drawText(amountStr, currX + barW/2, h - barH - 50f, paint)

                currX += barW + space
            }
            bitmap
        } catch (e: Exception) { null }
    }

    override fun onDestroy() {}

    override fun getCount(): Int {
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val selectedTab = prefs.getString(Constants.KEY_WIDGET_SELECTED_TAB, "budget") ?: "budget"
        
        return if (selectedTab == "vehicle") {
            reminderList.size
        } else {
            paymentList.size + (if (showChart && hasChartData) 1 + chartLegendItems.size else if (showChart) 1 else 0)
        }
    }

    override fun getViewAt(position: Int): RemoteViews {
        return try {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val selectedTab = prefs.getString(Constants.KEY_WIDGET_SELECTED_TAB, "budget") ?: "budget"

            if (selectedTab == "vehicle") {
                getReminderView(position)
            } else {
                if (position < paymentList.size) {
                    getPaymentView(position)
                } else if (showChart && position == paymentList.size) {
                    getChartView()
                } else if (showChart) {
                    getLegendItemView(position - paymentList.size - 1)
                } else {
                    RemoteViews(context.packageName, R.layout.widget_item).apply { setViewVisibility(R.id.widget_item_container, android.view.View.GONE) }
                }
            }
        } catch (e: Exception) {
            RemoteViews(context.packageName, R.layout.widget_item).apply { setTextViewText(R.id.widget_item_name, "Hata") }
        }
    }

    private fun getVehicleView(position: Int): RemoteViews {
        val vehicle = vehicleList[position]
        val views = RemoteViews(context.packageName, R.layout.widget_item)
        
        views.setTextViewText(R.id.widget_item_name, vehicle.name)
        views.setTextViewText(R.id.widget_item_amount, vehicle.plate)
        views.setTextViewText(R.id.widget_item_date, "${vehicle.brand ?: ""} ${vehicle.model ?: ""}")
        views.setTextViewText(R.id.widget_item_category_icon, "\uD83D\uDE97") // Car emoji
        
        views.setTextColor(R.id.widget_item_name, Color.WHITE)
        views.setTextColor(R.id.widget_item_amount, Color.WHITE)
        views.setTextColor(R.id.widget_item_date, Color.parseColor("#E0E0E0"))
        
        views.setViewVisibility(R.id.widget_item_creator, android.view.View.GONE)
        
        val fillInIntent = Intent().apply {
            putExtra("widget_action", "vehicle_click")
            putExtra("vehicle_id", vehicle.id)
        }
        views.setOnClickFillInIntent(R.id.widget_item_container, fillInIntent)
        
        return views
    }

    private fun getReminderView(position: Int): RemoteViews {
        val reminder = reminderList[position]
        val views = RemoteViews(context.packageName, R.layout.widget_item)
        
        val vehicleIndex = vehicleList.indexOfFirst { it.id == reminder.vehicleId }
        val vehicle = if (vehicleIndex != -1) vehicleList[vehicleIndex] else null
        val vehiclePlate = vehicle?.plate ?: ""

        // Birden fazla araç varsa araç bazlı soft arka plan renkleri, tek araç varsa varsayılan
        val backgroundRes = if (vehicleList.size > 1) {
            when (vehicleIndex % 5) {
                1 -> R.drawable.bg_widget_item_blue
                2 -> R.drawable.bg_widget_item_green
                3 -> R.drawable.bg_widget_item_purple
                4 -> R.drawable.bg_widget_item_red
                else -> R.drawable.bg_widget_item
            }
        } else {
            R.drawable.bg_widget_item
        }
        views.setInt(R.id.widget_item_container, "setBackgroundResource", backgroundRes)
        
        views.setTextViewText(R.id.widget_item_name, reminder.serviceName)
        
        val diff = reminder.expiryDate - System.currentTimeMillis()
        val remain: String
        val statusColor: Int
        
        if (diff < 0) {
            val daysAgo = java.util.concurrent.TimeUnit.MILLISECONDS.toDays(Math.abs(diff))
            remain = "$daysAgo gün önce"
            statusColor = Color.parseColor("#EF5350")
        } else {
            val days = java.util.concurrent.TimeUnit.MILLISECONDS.toDays(diff)
            remain = "$days gün kaldı"
            statusColor = when {
                days <= 30 -> Color.parseColor("#EF5350")
                days <= 45 -> Color.parseColor("#FF9800")
                else -> Color.WHITE
            }
        }
        
        views.setTextViewText(R.id.widget_item_amount, remain)
        views.setTextColor(R.id.widget_item_amount, statusColor)
        
        val customDateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
        val dateStr = customDateFormat.format(Date(reminder.expiryDate))
        var footerText = dateStr
        if (reminder.reminderDays > 0) {
            footerText += " - Hatırlatma: ${reminder.reminderDays} gün önce"
        }

        views.setTextViewText(R.id.widget_item_date, footerText)
        views.setTextColor(R.id.widget_item_date, Color.parseColor("#E0E0E0"))
        
        views.setTextViewText(R.id.widget_item_category_icon, "⏰")
        views.setTextColor(R.id.widget_item_name, Color.WHITE)
        
        if (vehiclePlate.isNotEmpty()) {
            views.setTextViewText(R.id.widget_item_creator, vehiclePlate)
            views.setViewVisibility(R.id.widget_item_creator, android.view.View.VISIBLE)
            views.setTextColor(R.id.widget_item_creator, Color.parseColor("#BBBBBB"))
            views.setTextViewTextSize(R.id.widget_item_creator, android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
        } else {
            views.setViewVisibility(R.id.widget_item_creator, android.view.View.GONE)
        }

        // Yazı boyutlarını Bütçe sekmesi ile aynı yap
        views.setTextViewTextSize(R.id.widget_item_name, android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_item_amount, android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_item_date, android.util.TypedValue.COMPLEX_UNIT_SP, 10f)
        views.setTextViewTextSize(R.id.widget_item_category_icon, android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        
        val fillInIntent = Intent().apply {
            putExtra("widget_action", "vehicle_click")
            putExtra("vehicle_id", reminder.vehicleId)
            putExtra("reminder_id", reminder.id)
        }
        views.setOnClickFillInIntent(R.id.widget_item_container, fillInIntent)
        
        return views
    }

    private fun loadMemberMap() {
        try {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val jsonStr = prefs.getString("cached_member_map", "{}")
            val map = mutableMapOf<String, String>()
            if (jsonStr != null) {
                val jsonObject = org.json.JSONObject(jsonStr)
                val keys = jsonObject.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = jsonObject.getString(key)
                }
            }
            memberMap = map
        } catch (e: Exception) {
            e.printStackTrace()
            memberMap = emptyMap()
        }
    }

    private fun getPaymentView(position: Int): RemoteViews {
        val payment = paymentList[position]
        val views = RemoteViews(context.packageName, R.layout.widget_item)
        
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val userHouseholdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        
        // Aile grubu üyesiyse ve birden fazla kişi kayıt eklediyse renklendir
        val backgroundRes = if (!userHouseholdId.isNullOrEmpty() && uniqueCreators.size > 1 && payment.createdBy != null) {
            val creatorIndex = uniqueCreators.indexOf(payment.createdBy)
            when (creatorIndex % 5) {
                1 -> R.drawable.bg_widget_item_blue
                2 -> R.drawable.bg_widget_item_green
                3 -> R.drawable.bg_widget_item_purple
                4 -> R.drawable.bg_widget_item_red
                else -> R.drawable.bg_widget_item
            }
        } else {
            R.drawable.bg_widget_item
        }
        views.setInt(R.id.widget_item_container, "setBackgroundResource", backgroundRes)

        val symbol = when (payment.currencyCode) { "TRY" -> "₺"; "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; else -> payment.currencyCode }
        
        val baseName = stripInstallmentSuffix(payment.name)
        
        val groupSuffix = if (!userHouseholdId.isNullOrEmpty()) {
            if (payment.isShared) " (Aile Grubu)" else " (Bireysel)"
        } else {
            ""
        }
        
        val displayName = if (payment.isInstallment) {
            "$baseName (${payment.currentInstallment}/${payment.totalInstallments})$groupSuffix"
        } else {
            "$baseName$groupSuffix"
        }

        views.setTextViewText(R.id.widget_item_name, displayName)
        views.setTextViewText(R.id.widget_item_amount, "${numberFormat.format(payment.amount)} $symbol")

        // Oluşturan kişinin adını ekle
        if (!userHouseholdId.isNullOrEmpty() && payment.isShared && payment.createdBy != null) {
            val creatorName = memberMap[payment.createdBy]
            if (creatorName != null) {
                views.setTextViewText(R.id.widget_item_creator, "Ekleyen: $creatorName")
                views.setViewVisibility(R.id.widget_item_creator, android.view.View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_item_creator, android.view.View.GONE)
            }
        } else {
            views.setViewVisibility(R.id.widget_item_creator, android.view.View.GONE)
        }

        // Yazı renklerini başlık ile aynı (Beyaz) yap
        views.setTextColor(R.id.widget_item_name, Color.WHITE)
        views.setTextColor(R.id.widget_item_amount, Color.WHITE)

        // Yazı boyutlarını standart (fontScale bağımsız) yap
        views.setTextViewTextSize(R.id.widget_item_name, android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_item_amount, android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_item_date, android.util.TypedValue.COMPLEX_UNIT_SP, 10f)
        views.setTextViewTextSize(R.id.widget_item_category_icon, android.util.TypedValue.COMPLEX_UNIT_SP, 15f)

        val diff = payment.paymentDate - System.currentTimeMillis()
        val remain: String
        val dateColor: Int
        
        if (diff < 0) {
            remain = "Gecikti"
            dateColor = Color.parseColor("#EF5350")
        } else if (diff < 86400000L) { // 1 günden az
            val hours = java.util.concurrent.TimeUnit.MILLISECONDS.toHours(diff)
            val minutes = java.util.concurrent.TimeUnit.MILLISECONDS.toMinutes(diff) % 60
            val seconds = java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(diff) % 60
            
            remain = when {
                hours > 0 -> if (minutes > 0) "$hours saat $minutes dakika kaldı" else "$hours saat kaldı"
                minutes > 0 -> "$minutes dakika kaldı"
                else -> "$seconds saniye kaldı"
            }
            dateColor = Color.parseColor("#EF5350")
        } else if (diff < 2 * 86400000L) { // 1-2 gün arası
            val days = java.util.concurrent.TimeUnit.MILLISECONDS.toDays(diff)
            val hours = java.util.concurrent.TimeUnit.MILLISECONDS.toHours(diff) % 24
            
            remain = if (hours > 0) "$days gün $hours saat kaldı" else "$days gün kaldı"
            dateColor = Color.parseColor("#FF9800")
        } else {
            remain = "${java.util.concurrent.TimeUnit.MILLISECONDS.toDays(diff)} gün kaldı"
            dateColor = if (diff < 3 * 86400000L) Color.parseColor("#FF9800") else Color.parseColor("#E0E0E0")
        }
        
        views.setTextViewText(R.id.widget_item_date, "${dateFormat.format(Date(payment.paymentDate))} - $remain")
        views.setTextColor(R.id.widget_item_date, dateColor) // Tarih rengine dokunulmadı
        
        // Kategori ikonlarını ve isimlerini normalize et
        val icon = CategoryUtils.getCategoryIcon(payment.category, false)
        views.setTextViewText(R.id.widget_item_category_icon, icon)
        
        views.setOnClickFillInIntent(R.id.widget_item_container, Intent().apply { putExtra("payment_id", payment.id); putExtra("widget_action", "payment_click") })
        return views
    }

    private fun getChartView(): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_chart_item)
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val chartType = prefs.getString(Constants.KEY_WIDGET_CHART_TYPE, "expense") ?: "expense"
        
        views.setTextViewText(R.id.tv_widget_chart_title, if (hasChartData) chartTitle else "$chartTitle (Veri Yok)")
        views.setTextViewText(R.id.tv_widget_chart_total, chartTotalText)
        
        if (chartType == "expense" && hasChartData) {
            views.setTextViewText(R.id.tv_widget_chart_pending, chartPendingText)
            views.setViewVisibility(R.id.tv_widget_chart_pending, android.view.View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.tv_widget_chart_pending, android.view.View.GONE)
        }
        
        views.setTextColor(R.id.btn_widget_expense_dist, if (chartType == "expense") Color.parseColor("#42A5F5") else Color.WHITE)
        views.setTextColor(R.id.btn_widget_income_dist, if (chartType == "income") Color.parseColor("#42A5F5") else Color.WHITE)

        views.setViewVisibility(R.id.iv_widget_legend, android.view.View.GONE)

        val chartStyle = prefs.getString(Constants.KEY_WIDGET_CHART_STYLE, "pie") ?: "pie"
        // Grafik stili ikonunu güncelle (opsiyonel ama kullanıcıya geri bildirim sağlar)
        // R.id.btn_widget_toggle_style (eğer varsa) buraya eklenebilir.

        if (hasChartData && chartBitmap != null) {
            views.setImageViewBitmap(R.id.iv_widget_chart, chartBitmap)
            views.setViewVisibility(R.id.iv_widget_chart, android.view.View.VISIBLE)
            views.setViewVisibility(R.id.tv_widget_chart_total, android.view.View.VISIBLE)
            views.setOnClickFillInIntent(R.id.iv_widget_chart, Intent().apply { 
                putExtra("widget_action", "summary_click")
                putExtra("category_type", chartType)
                putExtra("start_time", currentPeriodStart)
                putExtra("end_time", currentPeriodEnd)
            })
        } else {
            views.setViewVisibility(R.id.iv_widget_chart, android.view.View.GONE)
            views.setViewVisibility(R.id.tv_widget_chart_total, android.view.View.GONE)
        }

        views.setOnClickFillInIntent(R.id.btn_widget_expense_dist, Intent().apply { putExtra("widget_action", "toggle_chart_type"); putExtra("type", "expense") })
        views.setOnClickFillInIntent(R.id.btn_widget_income_dist, Intent().apply { putExtra("widget_action", "toggle_chart_type"); putExtra("type", "income") })
        
        return views
    }

    private fun stripInstallmentSuffix(name: String): String {
        return name.replace(Regex("( \\(\\d+/\\d+\\))+$"), "").trim()
    }

    private fun getLegendItemView(index: Int): RemoteViews {
        val item = chartLegendItems.getOrNull(index) ?: return RemoteViews(context.packageName, R.layout.widget_item)
        val views = RemoteViews(context.packageName, R.layout.widget_item)
        views.setInt(R.id.widget_item_container, "setBackgroundResource", R.drawable.bg_widget_item)
        
        val colors = getChartColorsList()
        val color = colors[index % colors.size]
        
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val chartType = prefs.getString(Constants.KEY_WIDGET_CHART_TYPE, "expense") ?: "expense"
        val isIncome = chartType == "income"
        
        // Tüm kategoriler için uygulama içindeki ikonu kullan
        val icon = CategoryUtils.getCategoryIcon(item.first, isIncome)
        views.setTextViewText(R.id.widget_item_category_icon, icon)
        views.setTextColor(R.id.widget_item_category_icon, color)
        
        val total = chartLegendItems.sumOf { it.second }
        val percentage = if (total > 0) (item.second / total * 100) else 0.0
        
        // Kategori adını ve rengini (grafikteki dilim rengiyle uyumlu nokta) ayarla
        val categoryName = item.first
        val fullText = "$categoryName ●"
        val spannable = SpannableString(fullText)
        spannable.setSpan(
            ForegroundColorSpan(color),
            categoryName.length + 1,
            fullText.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        views.setTextViewText(R.id.widget_item_name, spannable)
        
        views.setTextViewText(R.id.widget_item_amount, "%${String.format(turkishLocale, "%.2f", percentage)}")
        views.setTextColor(R.id.widget_item_amount, Color.WHITE)

        // Kategori detaylarında "Ekleyen" bilgisini gizle
        views.setViewVisibility(R.id.widget_item_creator, android.view.View.GONE)

        val defaultCurrency = prefs.getString(Constants.KEY_DEFAULT_CURRENCY, "TRY") ?: "TRY"
        val symbol = when (defaultCurrency) { "TRY" -> "₺"; "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; else -> defaultCurrency }
        views.setTextViewText(R.id.widget_item_date, "${numberFormat.format(item.second)} $symbol")
        views.setTextColor(R.id.widget_item_date, Color.parseColor("#BBBBBB"))
        
        // Yazı boyutlarını standart (fontScale bağımsız) yap ve ikon boyutunu küçült
        views.setTextViewTextSize(R.id.widget_item_name, android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_item_amount, android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_item_date, android.util.TypedValue.COMPLEX_UNIT_SP, 10f)
        views.setTextViewTextSize(R.id.widget_item_category_icon, android.util.TypedValue.COMPLEX_UNIT_SP, 15f)

        val fillInIntent = Intent().apply {
            putExtra("widget_action", "category_detail_click")
            putExtra("category_name", item.first)
            putExtra("category_type", chartType)
            putExtra("start_time", currentPeriodStart)
            putExtra("end_time", currentPeriodEnd)
        }
        views.setOnClickFillInIntent(R.id.widget_item_container, fillInIntent)
        
        return views
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 2
    override fun getItemId(position: Int): Long {
        return try {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val selectedTab = prefs.getString(Constants.KEY_WIDGET_SELECTED_TAB, "budget") ?: "budget"
            val chartType = prefs.getString(Constants.KEY_WIDGET_CHART_TYPE, "expense") ?: "expense"
            val typeOffset = if (chartType == "expense") 0L else 100000L

            if (selectedTab == "vehicle") {
                if (position < reminderList.size) {
                    reminderList[position].id.toLong() + 200000L
                } else {
                    position.toLong() + 300000L
                }
            } else {
                if (position < paymentList.size) {
                    paymentList[position].id.toLong()
                } else if (showChart && position == paymentList.size) {
                    400000L + typeOffset
                } else if (showChart) {
                    val index = position - paymentList.size - 1
                    500000L + index.toLong() + typeOffset
                } else {
                    position.toLong() + 600000L
                }
            }
        } catch (e: Exception) {
            position.toLong()
        }
    }
    override fun hasStableIds(): Boolean = true
}
