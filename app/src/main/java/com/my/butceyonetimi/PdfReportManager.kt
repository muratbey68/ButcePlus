package com.my.butceyonetimi

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.os.Environment

import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.graphics.toColorInt
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.firebase.auth.FirebaseAuth
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PdfReportManager @Inject constructor(@ApplicationContext private val context: Context) {

    private data class TransactionItem(
        val timeForSort: Long,
        val dateStr: String,
        val name: String,
        val type: String,
        val creator: String,
        val category: String,
        val amount: Double,
        val isIncome: Boolean,
        val currencyCode: String,
        val vehicleId: Int? = null,
        val plate: String? = null
    )

    private fun getChartColors(): List<Int> {
        return listOf(
            "#1A73E8".toColorInt(), // Birincil Mavi
            "#FF7043".toColorInt(),
            "#26A69A".toColorInt(),
            "#5C6BC0".toColorInt(),
            "#EC407A".toColorInt(),
            "#FFEE58".toColorInt(),
            "#8D6E63".toColorInt(),
            "#78909C".toColorInt(),
            "#FFCA28".toColorInt(),
            "#9CCC65".toColorInt(),
            "#26C6DA".toColorInt(),
            "#BDBDBD".toColorInt()
        )
    }

    private fun getVehicleChartColors(): List<Int> {
        return listOf(
            "#4285F4".toColorInt(), // Modern Mavi
            "#00C853".toColorInt(), // Canlı Yeşil
            "#FFD600".toColorInt(), // Parlak Sarı
            "#FF6D00".toColorInt(), // Turuncu
            "#AA00FF".toColorInt(), // Mor
            "#00B8D4".toColorInt(), // Turkuaz
            "#C6FF00".toColorInt(), // Misket Limonu
            "#FF1744".toColorInt(), // Yumuşak Kırmızı
            "#304FFE".toColorInt(), // İndigo
            "#00BFA5".toColorInt(), // Teal
            "#607D8B".toColorInt(), // Mavi Gri
            "#FF4081".toColorInt()  // Pembe
        )
    }

    fun generateMonthlyReport(
        monthYear: String,
        reportTimeMillis: Long,
        totalIncome: String,
        totalExpense: String,
        balance: String,
        payments: List<Payment>,
        incomes: List<Income>,
        filterMode: FilterMode = FilterMode.ALL,
        members: Map<String, String> = emptyMap(),
        householdName: String = "Bireysel",
        customFileName: String? = null,
        vehiclePlate: String? = null,
        vehiclePlatesMap: Map<Int, String>? = null,
        vehicleIdMap: Map<Int, Int>? = null
    ) {
        if (payments.isEmpty() && incomes.isEmpty()) {
            context.showCustomToast(context.getString(R.string.report_no_data))
            return
        }

        val pdfDocument = PdfDocument()
        try {
            val paint = Paint()
            val textPaint = Paint()
            val footerPaint = Paint()
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
            var page = pdfDocument.startPage(pageInfo)
            var canvas = page.canvas

            val primaryColor = "#1A73E8".toColorInt()
            val headerBgColor = "#F1F3F4".toColorInt()
            val pageWidth = 595f

            val cal = Calendar.getInstance().apply { timeInMillis = reportTimeMillis }
            val yearShort = cal.get(Calendar.YEAR) % 100
            val monthNum = cal.get(Calendar.MONTH) + 1

            val transactions = mutableListOf<TransactionItem>()
            val df = SimpleDateFormat("dd/MM/yy", Locale.getDefault())

            payments.forEach { p ->
                val vid = vehicleIdMap?.get(p.id)
                transactions.add(TransactionItem(
                    timeForSort = p.paymentDate,
                    dateStr = df.format(Date(p.paymentDate)),
                    name = p.name,
                    type = if (p.isShared) context.getString(R.string.report_household_budget) else context.getString(R.string.report_personal_budget),
                    creator = members[p.createdBy] ?: if(p.isShared) "Bilinmiyor" else "Kişisel",
                    category = CategoryUtils.normalizeCategory(p.category),
                    amount = p.amount,
                    isIncome = false,
                    currencyCode = p.currencyCode,
                    vehicleId = vid,
                    plate = vid?.let { vehiclePlatesMap?.get(it) }
                ))
            }

            incomes.forEach { i ->
                val day = if (i.dayOfMonth in 1..31) i.dayOfMonth else 1
                val incomeCal = Calendar.getInstance().apply {
                    timeInMillis = reportTimeMillis
                    set(Calendar.DAY_OF_MONTH, day)
                }
                val ds = String.format(Locale.getDefault(), "%02d/%02d/%02d", day, monthNum, yearShort)
                transactions.add(TransactionItem(
                    timeForSort = incomeCal.timeInMillis,
                    dateStr = ds,
                    name = i.name,
                    type = if (i.isShared) context.getString(R.string.report_household_budget) else context.getString(R.string.report_personal_budget),
                    creator = members[i.createdBy] ?: if(i.isShared) "Bilinmiyor" else "Kişisel",
                    category = CategoryUtils.normalizeCategory(i.category),
                    amount = i.amount,
                    isIncome = true,
                    currencyCode = i.currencyCode
                ))
            }

            transactions.sortBy { it.timeForSort }

            // 1. Arka Plan
            paint.color = Color.WHITE
            canvas.drawRect(0f, 0f, pageWidth, 842f, paint)
            paint.color = primaryColor
            canvas.drawRect(0f, 0f, 15f, 842f, paint)
            canvas.drawRect(0f, 0f, pageWidth, 15f, paint)

            // 2. Başlık
            textPaint.isAntiAlias = true
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textSize = 28f
            textPaint.color = primaryColor

            val mainTitle = if (householdName.contains("Araç")) context.getString(R.string.report_title_vehicle) else context.getString(R.string.report_title_budget)
            val titleWidth = textPaint.measureText(mainTitle)
            val headerStartX = (pageWidth - titleWidth) / 2f
            canvas.drawText(mainTitle, headerStartX, 65f, textPaint)

            // Alt Başlık (Araç Adı ve Plaka)
            if (householdName.contains("Araç") || vehiclePlate != null) {
                textPaint.textSize = 14f
                textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                textPaint.color = Color.DKGRAY
                val vehicleInfo = if (vehiclePlate != null) "$householdName ($vehiclePlate)" else householdName
                val subTitleWidth = textPaint.measureText(vehicleInfo)
                canvas.drawText(vehicleInfo, (pageWidth - subTitleWidth) / 2f, 90f, textPaint)
            }

            val drawFooter = { c: Canvas, p: PdfDocument.Page, pNum: Int ->
                val metaY = 805f
                footerPaint.textSize = 7.5f; footerPaint.color = Color.GRAY
                footerPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)

                val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                val savedName = prefs.getString(Constants.KEY_USER_NAME, null)
                val googleName = try { GoogleSignIn.getLastSignedInAccount(context)?.displayName } catch (e: Exception) { null }
                val user = FirebaseAuth.getInstance().currentUser
                
                // Öncelik Sırası: 
                // 1. Grup üyeleri listesindeki isim (Sizin en son güncellediğiniz isim)
                // 2. Yerel ayarlarda kayıtlı isim
                // 3. Google hesap ismi
                // 4. Firebase profil ismi
                val userName = members[user?.uid] ?: savedName ?: googleName ?: user?.displayName ?: user?.email ?: "Kullanıcı"
                val currentTime = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())

                val reportTypeLabel = when(filterMode) {
                    FilterMode.PERSONAL -> {
                        if (householdName.contains("Araç")) context.getString(R.string.report_vehicle_expense)
                        else context.getString(R.string.report_personal_budget)
                    }
                    FilterMode.HOUSEHOLD -> context.getString(R.string.report_household_budget)
                    else -> context.getString(R.string.report_total_budget)
                }

                val footerPieces = mutableListOf<String>()
                footerPieces.add(context.getString(R.string.report_footer_user, userName))
                footerPieces.add(context.getString(R.string.report_footer_date, currentTime))
                footerPieces.add(context.getString(R.string.report_footer_type, reportTypeLabel))

                if (filterMode != FilterMode.PERSONAL && householdName != "Bireysel") {
                    footerPieces.add(context.getString(R.string.report_footer_household, householdName))
                }

                footerPaint.textAlign = Paint.Align.LEFT
                val startMargin = 30f
                val maxRight = 565f
                val availableWidth = maxRight - startMargin

                var totalTextWidth = 0f
                for (text in footerPieces) {
                    totalTextWidth += footerPaint.measureText(text)
                }

                val gap = if (footerPieces.size > 1) {
                    (availableWidth - totalTextWidth) / (footerPieces.size - 1)
                } else 0f

                var currentX = startMargin
                for (text in footerPieces) {
                    c.drawText(text, currentX, metaY, footerPaint)
                    currentX += footerPaint.measureText(text) + gap
                }

                footerPaint.textAlign = Paint.Align.CENTER
                c.drawText(context.getString(R.string.report_footer_page, pNum), pageWidth / 2f, metaY + 15f, footerPaint)
            }

            var currentPageNum = 1

            val startNewPage = { oldPage: PdfDocument.Page ->
                drawFooter(canvas, oldPage, currentPageNum)
                pdfDocument.finishPage(oldPage)

                currentPageNum++
                val newPage = pdfDocument.startPage(pageInfo)
                val newC = newPage.canvas
                
                // Dış kapsamdaki page ve canvas'ı güncelle ki fonksiyon dönüşünde senkron kalsınlar
                page = newPage
                canvas = newC

                val bgPaint = Paint().apply { color = Color.WHITE }
                newC.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                bgPaint.color = primaryColor
                newC.drawRect(0f, 0f, 15f, 842f, bgPaint)
                newC.drawRect(0f, 0f, pageWidth, 15f, bgPaint)

                Triple(newPage, newC, 40f)
            }

            // 3. Dönem Bilgisi
            textPaint.color = Color.parseColor("#757575")
            textPaint.textSize = 12f
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(context.getString(R.string.report_period), 45f, 115f, textPaint)

            // Özel Turuncu Takvim İkonu Çizimi
            val rx = 45f
            val ry = 126f
            val rw = 22f
            val rh = 24f

            val calPaint = Paint().apply { isAntiAlias = true }
            calPaint.color = Color.parseColor("#FF9800")
            val rectBg = RectF(rx, ry, rx + rw, ry + rh)
            canvas.drawRoundRect(rectBg, 4f, 4f, calPaint)

            calPaint.color = Color.parseColor("#F5F5F5")
            val rectBody = RectF(rx, ry + 7f, rx + rw, ry + rh)
            canvas.drawRoundRect(rectBody, 4f, 4f, calPaint)
            canvas.drawRect(rx, ry + 7f, rx + rw, ry + 10f, calPaint)

            calPaint.color = Color.WHITE
            canvas.drawRoundRect(RectF(rx + 4f, ry - 3f, rx + 7f, ry + 4f), 1.5f, 1.5f, calPaint)
            canvas.drawRoundRect(RectF(rx + 15f, ry - 3f, rx + 18f, ry + 4f), 1.5f, 1.5f, calPaint)

            calPaint.color = Color.parseColor("#E0E0E0")
            canvas.drawRect(rx + 4f, ry + 12f, rx + 8f, ry + 15f, calPaint)
            canvas.drawRect(rx + 10f, ry + 12f, rx + 14f, ry + 15f, calPaint)
            canvas.drawRect(rx + 16f, ry + 12f, rx + 20f, ry + 15f, calPaint)

            canvas.drawRect(rx + 4f, ry + 17f, rx + 8f, ry + 20f, calPaint)
            canvas.drawRect(rx + 10f, ry + 17f, rx + 14f, ry + 20f, calPaint)
            canvas.drawRect(rx + 16f, ry + 17f, rx + 20f, ry + 20f, calPaint)

            textPaint.color = Color.parseColor("#FF9800")
            textPaint.textSize = 24f
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(monthYear, 75f, 149f, textPaint)

            paint.color = Color.parseColor("#EEEEEE")
            paint.strokeWidth = 2f
            canvas.drawLine(45f, 165f, 550f, 165f, paint)

            textPaint.color = Color.BLACK
            textPaint.textSize = 16f
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(context.getString(R.string.report_financial_summary), 45f, 205f, textPaint)

            var tableStartY = 220f
            val isVehicleReport = householdName.contains("Araç") || vehiclePlate != null

            val tableResult = drawTransactionTablePages(
                pdfDocument, page, canvas, transactions, tableStartY, filterMode, startNewPage, isVehicleReport
            )

            page = tableResult.first
            canvas = tableResult.second
            var yPos = tableResult.third

            // 5. Yeni Tasarım Gider Özeti ve 6. Grafik (Aynı Sayfada)
            var expenseTop = yPos + 10f
            
            // Rapor türüne göre özet yüksekliği
            val summaryHeight = if (isVehicleReport) 40f else 90f
            val requiredHeightForSummaryAndCharts = summaryHeight + 225f // Özet + Grafikler + Boşluklar (Artırıldı)

            // Alt sınırı 790f yaparak footer ile çakışmayı önlüyoruz
            if (expenseTop + requiredHeightForSummaryAndCharts > 790f) {
                val newPageData = startNewPage(page)
                page = newPageData.first
                canvas = newPageData.second
                expenseTop = newPageData.third + 10f
            }

            val summaryRect = RectF(300f, expenseTop, 550f, expenseTop + summaryHeight)
            paint.color = Color.parseColor("#F8F9FA")
            canvas.drawRoundRect(summaryRect, 12f, 12f, paint)

            paint.style = Paint.Style.STROKE
            paint.color = Color.parseColor("#E0E0E0")
            paint.strokeWidth = 1f
            canvas.drawRoundRect(summaryRect, 12f, 12f, paint)
            paint.style = Paint.Style.FILL

            textPaint.textSize = 10f
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textAlign = Paint.Align.LEFT

            if (isVehicleReport) {
                // Sadece Gider Göster (Araç Raporu)
                textPaint.color = Color.parseColor("#4285F4")
                canvas.drawText(context.getString(R.string.label_total_expense) + " : ", 315f, expenseTop + 19f, textPaint)
                
                textPaint.color = Color.parseColor("#B71C1C") // Araç tarafında orijinal kırmızı renginde kalıyor
                textPaint.textAlign = Paint.Align.RIGHT
                val expenseLabel = totalExpense.replace("-", "").trim()
                canvas.drawText(expenseLabel, 535f, expenseTop + 19f, textPaint)
            } else {
                // Tam Finansal Özet (Gelir, Gider, Bakiye)
                val rowH = 20f
                val startTextY = expenseTop + 18f
                
                // Gelir
                textPaint.color = Color.parseColor("#2E7D32")
                canvas.drawText(context.getString(R.string.label_total_income) + " : ", 315f, startTextY, textPaint)
                textPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(totalIncome, 535f, startTextY, textPaint)
                
                // Gider
                textPaint.textAlign = Paint.Align.LEFT
                textPaint.color = Color.parseColor("#D32F2F") // Etiket de kırmızı
                canvas.drawText(context.getString(R.string.label_total_expense) + " : ", 315f, startTextY + rowH, textPaint)
                textPaint.textAlign = Paint.Align.RIGHT
                textPaint.color = Color.parseColor("#D32F2F") // Tutar kırmızı
                val expenseVal = "-" + totalExpense.replace("-", "").trim()
                canvas.drawText(expenseVal, 535f, startTextY + rowH, textPaint)
                
                // Bakiye
                textPaint.textAlign = Paint.Align.LEFT
                textPaint.color = Color.parseColor("#4285F4")
                canvas.drawText(context.getString(R.string.label_remaining_balance) + " : ", 315f, startTextY + rowH * 2, textPaint)
                textPaint.textAlign = Paint.Align.RIGHT
                val isNegativeBalance = balance.contains("-")
                if (isNegativeBalance) textPaint.color = Color.parseColor("#B71C1C")
                canvas.drawText(balance, 535f, startTextY + rowH * 2, textPaint)
            }
            
            textPaint.textAlign = Paint.Align.LEFT

            // 6. Grafik - Özet alanından uzaklaştırıldı (Gap artırıldı)
            yPos = expenseTop + summaryHeight + 85f
            if (transactions.isNotEmpty()) {
                drawDualCharts(canvas, transactions.filter { !it.isIncome }, transactions.filter { it.isIncome }, yPos, isVehicleReport, vehiclePlatesMap)
            }

            drawFooter(canvas, page, currentPageNum)
            pdfDocument.finishPage(page)

            val suffix = when(filterMode) {
                FilterMode.PERSONAL -> "Kisisel"
                FilterMode.HOUSEHOLD -> "AileGrubu"
                FilterMode.ALL -> "Toplam"
            }
            val currentDateTime = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
            val prefix = if (isVehicleReport) "Arac_Raporu" else "Butce_Raporu"
            val finalFileName = customFileName ?: "${prefix}_${suffix}_${currentDateTime}.pdf"
            saveAndOpenPdf(pdfDocument, finalFileName)
        } catch (e: Exception) {
            AppLogger.e("PdfReport", "Error generating PDF", e)
            context.showCustomToast(context.getString(R.string.report_save_error))
            pdfDocument.close()
        }
    }

    private fun drawTransactionTablePages(
        pdfDocument: PdfDocument,
        startPage: PdfDocument.Page,
        startCanvas: Canvas,
        transactions: List<TransactionItem>,
        startY: Float,
        filterMode: FilterMode,
        startNewPage: (PdfDocument.Page) -> Triple<PdfDocument.Page, Canvas, Float>,
        isVehicleReport: Boolean
    ): Triple<PdfDocument.Page, Canvas, Float> {
        val paint = Paint()
        val textPaint = Paint()
        var yPos = startY
        var page = startPage
        var canvas = startCanvas

        // Sütun genişlikleri için ağırlıklı hesaplama
        val tableLeft = 45f
        val tableRight = 550f
        val tableWidth = tableRight - tableLeft
        
        val colWeights = if (isVehicleReport) {
            listOf(0.14f, 0.16f, 0.30f, 0.22f, 0.18f) // Tarih, Plaka, Açıklama, Kategori, Tutar
        } else {
            listOf(0.18f, 0.42f, 0.22f, 0.18f) // Tarih, Açıklama, Kategori, Tutar
        }
        
        val centers = mutableListOf<Float>()
        val widths = mutableListOf<Float>()
        var currentX = tableLeft
        for (weight in colWeights) {
            val w = tableWidth * weight
            centers.add(currentX + (w / 2f))
            widths.add(w)
            currentX += w
        }

        fun drawHeaders(y: Float): Float {
            paint.color = "#1A73E8".toColorInt()
            canvas.drawRoundRect(tableLeft, y, tableRight, y + 35f, 10f, 10f, paint)
            textPaint.color = Color.WHITE
            textPaint.textSize = 9.5f
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textAlign = Paint.Align.CENTER

            var currentIdx = 0
            canvas.drawText(context.getString(R.string.report_table_date), centers[currentIdx++], y + 22f, textPaint)
            
            if (isVehicleReport) {
                canvas.drawText(context.getString(R.string.report_table_plate), centers[currentIdx++], y + 22f, textPaint)
            }
            
            canvas.drawText(context.getString(R.string.report_table_desc), centers[currentIdx++], y + 22f, textPaint)
            canvas.drawText(context.getString(R.string.report_table_category), centers[currentIdx++], y + 22f, textPaint)
            canvas.drawText(context.getString(R.string.report_table_amount), centers[currentIdx++], y + 22f, textPaint)

            return y + 55f
        }

        yPos = drawHeaders(yPos)

        textPaint.color = Color.BLACK
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        textPaint.textSize = 8.5f

        transactions.forEachIndexed { idx, transaction ->
            val desc = transaction.name.replace("(Bakım)", "", ignoreCase = true).trim()
            val cat = transaction.category

            val descColIdx = if (isVehicleReport) 2 else 1
            val catColIdx = if (isVehicleReport) 3 else 2
            
            val descLines = wrapText(desc, widths[descColIdx] - 10f, textPaint)
            val catLines = wrapText(cat, widths[catColIdx] - 10f, textPaint)
            val maxLines = maxOf(descLines.size, catLines.size, 1)
            val rowHeight = maxLines * 13f

            if (yPos + rowHeight > 780f) { 
                val newPageData = startNewPage(page)
                page = newPageData.first
                canvas = newPageData.second
                yPos = newPageData.third
                yPos = drawHeaders(yPos)
                textPaint.color = Color.BLACK
                textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                textPaint.textSize = 8.5f
            }

            // Zebra Striping
            if (idx % 2 == 1) {
                val rowPaint = Paint().apply { color = Color.parseColor("#FBFBFB") }
                canvas.drawRect(tableLeft, yPos - 5f, tableRight, yPos + rowHeight + 3f, rowPaint)
            }

            textPaint.textAlign = Paint.Align.CENTER
            
            var currentIdx = 0
            // Tarih
            canvas.drawText(transaction.dateStr, centers[currentIdx++], yPos + 8f, textPaint)
            
            // Plaka
            if (isVehicleReport) {
                canvas.drawText(transaction.plate ?: "-", centers[currentIdx++], yPos + 8f, textPaint)
            }

            // Açıklama
            val descCenter = centers[currentIdx++]
            descLines.forEachIndexed { index, line ->
                canvas.drawText(line, descCenter, yPos + 8f + (index * 13f), textPaint)
            }

            // Kategori
            val catCenter = centers[currentIdx++]
            val catColor = CategoryUtils.getCategoryColor(cat, transaction.isIncome)
            val firstLine = catLines.firstOrNull() ?: ""
            val textWidth = textPaint.measureText(firstLine)
            val circleX = catCenter - (textWidth / 2f) - 10f

            val oldPaintColor = paint.color
            paint.color = catColor
            canvas.drawCircle(circleX, yPos + 5f, 3f, paint)
            paint.color = oldPaintColor

            catLines.forEachIndexed { index, line ->
                canvas.drawText(line, catCenter, yPos + 8f + (index * 13f), textPaint)
            }

            // Tutar
            val amountCenter = centers[currentIdx++]
            val currencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply { 
                minimumFractionDigits = 2
                maximumFractionDigits = 2 
            }
            val symbol = when(transaction.currencyCode) { 
                "TRY" -> "₺"
                "USD" -> "$"
                "EUR" -> "€"
                "GBP" -> "£"
                else -> "₺" 
            }

            val amountText = if (!isVehicleReport && !transaction.isIncome) {
                "-${currencyFormat.format(transaction.amount)} ₺"
            } else {
                "${currencyFormat.format(transaction.amount)} ₺"
            }

            val defaultColor = textPaint.color
            textPaint.color = when {
                transaction.isIncome -> Color.parseColor("#4CAF50")
                !isVehicleReport -> Color.parseColor("#D32F2F") // Bütçe tarafında giderler kırmızı
                else -> Color.BLACK // Araç tarafı siyah kalıyor
            }
            canvas.drawText(amountText, amountCenter, yPos + 8f, textPaint)
            textPaint.color = defaultColor

            yPos += rowHeight + 8f 
            
            // Satır ayırıcı çizgi
            val linePaint = Paint().apply { 
                color = Color.parseColor("#F5F5F5") 
                strokeWidth = 0.5f 
            }
            canvas.drawLine(tableLeft, yPos - 3f, tableRight, yPos - 3f, linePaint)
        }
        return Triple(page, canvas, yPos)
    }

    private fun drawDualCharts(canvas: Canvas, payments: List<TransactionItem>, incomes: List<TransactionItem>, startY: Float, isVehicleReport: Boolean, vehiclePlatesMap: Map<Int, String>? = null) {
        val totalIncome = incomes.sumOf { it.amount }
        val totalExpense = payments.sumOf { it.amount }

        val incomeData = incomes.groupBy { it.category }.mapValues { it.value.sumOf { i -> i.amount } }
        val expenseData = payments.groupBy { it.category }.mapValues { it.value.sumOf { p -> p.amount } }

        val chartPaint = Paint()
        val textPaint = Paint().apply { textSize = 9f; color = Color.BLACK; typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL) }
        val titlePaint = Paint().apply { textSize = 11f; color = Color.BLACK; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }

        val hasIncome = totalIncome > 0
        val hasExpense = totalExpense > 0
        val chartsDrawY = startY + 12f
        val pieSize = 95f // Orijinale daha yakın

        val leftChartStartX = 45f
        val rightChartStartX = 320f

        if (isVehicleReport) {
            // Sol Taraf: Kategori Dağılımı
            if (hasExpense) {
                canvas.drawText(context.getString(R.string.report_expense_distribution_title), leftChartStartX, startY, titlePaint)
                val expenseChartRect = RectF(leftChartStartX, chartsDrawY, leftChartStartX + pieSize, chartsDrawY + pieSize)

                var startAngle = -90f
                var colorIndex = 0
                for ((category, amount) in expenseData.toList().sortedByDescending { it.second }) {
                    val sweepAngle = (amount / totalExpense * 360).toFloat()
                    chartPaint.color = getChartColors()[colorIndex % 12]
                    canvas.drawArc(expenseChartRect, startAngle, sweepAngle, true, chartPaint)
                    startAngle += sweepAngle
                    colorIndex++
                }

                val legendX = expenseChartRect.right + 12f
                val legendY = chartsDrawY + 5f
                colorIndex = 0
                val legendLineHeight = 15f
                for ((category, amount) in expenseData.toList().sortedByDescending { it.second }) {
                    if (colorIndex >= 6) break
                    canvas.drawRect(legendX, legendY + colorIndex * legendLineHeight, legendX + 8, legendY + colorIndex * legendLineHeight + 8, Paint().apply { color = getChartColors()[colorIndex % 12] })
                    val percentage = (amount / totalExpense * 100)
                    val legendText = "$category (%.1f%%)".format(percentage)
                    canvas.drawText(legendText, legendX + 12, legendY + colorIndex * legendLineHeight + 7, textPaint)
                    colorIndex++
                }
            }

            // Sağ Taraf: Araç Payı Dağılımı
            val vehicleData = payments.filter { it.vehicleId != null }.groupBy { vehiclePlatesMap?.get(it.vehicleId) ?: "Bilinmeyen" }.mapValues { it.value.sumOf { p -> p.amount } }
            if (vehicleData.isNotEmpty()) {
                canvas.drawText("Araç Bazlı Dağılım", rightChartStartX, startY, titlePaint)
                val vehicleChartRect = RectF(rightChartStartX, chartsDrawY, rightChartStartX + pieSize, chartsDrawY + pieSize)

                var startAngle = -90f
                var colorIndex = 0
                for ((plate, amount) in vehicleData.toList().sortedByDescending { it.second }) {
                    val sweepAngle = (amount / totalExpense * 360).toFloat()
                    chartPaint.color = getVehicleChartColors()[colorIndex % 12]
                    canvas.drawArc(vehicleChartRect, startAngle, sweepAngle, true, chartPaint)
                    startAngle += sweepAngle
                    colorIndex++
                }

                val legendX = vehicleChartRect.right + 12f
                val legendY = chartsDrawY + 5f
                colorIndex = 0
                val legendLineHeight = 15f
                for ((plate, amount) in vehicleData.toList().sortedByDescending { it.second }) {
                    if (colorIndex >= 6) break
                    canvas.drawRect(legendX, legendY + colorIndex * legendLineHeight, legendX + 8, legendY + colorIndex * legendLineHeight + 8, Paint().apply { color = getVehicleChartColors()[colorIndex % 12] })
                    val percentage = (amount / totalExpense * 100)
                    val legendText = "$plate (%.1f%%)".format(percentage)
                    canvas.drawText(legendText, legendX + 12, legendY + colorIndex * legendLineHeight + 7, textPaint)
                    colorIndex++
                }
            }
        } else {
            // Orijinal Gelir/Gider mantığı
            val incomeStartX = 45f
            val expenseStartX = if (hasIncome) 320f else 45f

            if (hasIncome) {
                canvas.drawText(context.getString(R.string.report_income_distribution), incomeStartX, startY, titlePaint)
                val incomeChartRect = RectF(incomeStartX, chartsDrawY, incomeStartX + pieSize, chartsDrawY + pieSize)

                var startAngle = -90f
                var incomeColorIndex = 0
                for ((category, amount) in incomeData.toList().sortedByDescending { it.second }) {
                    val sweepAngle = (amount / totalIncome * 360).toFloat()
                    chartPaint.color = getChartColors()[incomeColorIndex % 12]
                    canvas.drawArc(incomeChartRect, startAngle, sweepAngle, true, chartPaint)
                    startAngle += sweepAngle
                    incomeColorIndex++
                }

                val incomeLegendX = incomeChartRect.right + 12f
                val incomeLegendY = chartsDrawY + 5f
                incomeColorIndex = 0
                val legendLineHeight = 15f
                for ((category, amount) in incomeData.toList().sortedByDescending { it.second }) {
                    if (incomeColorIndex >= 6) break
                    canvas.drawRect(incomeLegendX, incomeLegendY + incomeColorIndex * legendLineHeight, incomeLegendX + 8, incomeLegendY + incomeColorIndex * legendLineHeight + 8, Paint().apply { color = getChartColors()[incomeColorIndex % 12] })
                    val percentage = (amount / totalIncome * 100)
                    val legendText = "$category (%.1f%%)".format(percentage)
                    canvas.drawText(legendText, incomeLegendX + 12, incomeLegendY + incomeColorIndex * legendLineHeight + 7, textPaint)
                    incomeColorIndex++
                }
            }

            if (hasExpense) {
                canvas.drawText(context.getString(R.string.report_expense_distribution_title), expenseStartX, startY, titlePaint)
                val expenseChartRect = RectF(expenseStartX, chartsDrawY, expenseStartX + pieSize, chartsDrawY + pieSize)

                var startAngle = -90f
                var expenseColorIndex = 0
                for ((category, amount) in expenseData.toList().sortedByDescending { it.second }) {
                    val sweepAngle = (amount / totalExpense * 360).toFloat()
                    chartPaint.color = getChartColors()[expenseColorIndex % 12]
                    canvas.drawArc(expenseChartRect, startAngle, sweepAngle, true, chartPaint)
                    startAngle += sweepAngle
                    expenseColorIndex++
                }

                val expenseLegendX = expenseChartRect.right + 12f
                val expenseLegendY = chartsDrawY + 5f
                expenseColorIndex = 0
                val legendLineHeight = 15f
                for ((category, amount) in expenseData.toList().sortedByDescending { it.second }) {
                    if (expenseColorIndex >= 6) break
                    canvas.drawRect(expenseLegendX, expenseLegendY + expenseColorIndex * legendLineHeight, expenseLegendX + 8, expenseLegendY + expenseColorIndex * legendLineHeight + 8, Paint().apply { color = getChartColors()[expenseColorIndex % 12] })
                    val percentage = (amount / totalExpense * 100)
                    val legendText = "$category (%.1f%%)".format(percentage)
                    canvas.drawText(legendText, expenseLegendX + 12, expenseLegendY + expenseColorIndex * legendLineHeight + 7, textPaint)
                    expenseColorIndex++
                }
            }
        }
    }

    data class ComparisonReportItem(
        val category: String,
        val amount1: Double,
        val amount2: Double,
        val percentageChange: Double,
        val monthlyData: List<Double>? = null,
        val memberCategoryBreakdown: List<Pair<String, Double>>? = null
    )

    data class YearlyMonthlyDetail(
        val monthName: String,
        val totalIncome: Double,
        val totalExpense: Double,
        val savings: Double,
        val categoryDistributions: List<Pair<String, Double>> // Category Name -> Amount
    )

    fun generateComparisonReport(
        month1Name: String,
        month2Name: String,
        total1: Double,
        total2: Double,
        analysisText: String,
        comparisonItems: List<ComparisonReportItem>,
        isSavingReport: Boolean = false,
        isYearly: Boolean = false,
        members: Map<String, String> = emptyMap(),
        householdName: String = "Bireysel",
        totalYearlyIncome: Double? = null,
        totalYearlyExpense: Double? = null,
        totalYearlySaving: Double? = null,
        yearlyMonthlyData: List<Double>? = null,
        yearlyMonthlyDetails: List<YearlyMonthlyDetail>? = null,
        isMemberReport: Boolean = false
    ) {
        val pdfDocument = PdfDocument()
        try {
            val paint = Paint()
            val textPaint = Paint()
            val footerPaint = Paint()
            val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
            var page = pdfDocument.startPage(pageInfo)
            var canvas = page.canvas

            val isVehicleReport = householdName.contains("Araç")
            val primaryColor = if (isVehicleReport) "#4285F4".toColorInt() else "#1A73E8".toColorInt()
            val headerBgColor = "#F1F3F4".toColorInt()
            val pageWidth = 595f

            paint.color = Color.WHITE
            canvas.drawRect(0f, 0f, pageWidth, 842f, paint)
            paint.color = primaryColor
            canvas.drawRect(0f, 0f, 15f, 842f, paint)
            canvas.drawRect(0f, 0f, pageWidth, 15f, paint)

            textPaint.isAntiAlias = true
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textPaint.textSize = 28f
            textPaint.color = primaryColor
            val isComparison = month1Name != month2Name
            
            val title = if (isComparison) {
                if (isYearly) {
                    if (isSavingReport) context.getString(R.string.report_yearly_saving_comparison) else context.getString(R.string.report_yearly_expense_comparison)
                } else {
                    if (isSavingReport) context.getString(R.string.report_monthly_saving_comparison) else context.getString(R.string.report_monthly_expense_comparison)
                }
            } else {
                if (isYearly) {
                    if (isSavingReport) context.getString(R.string.report_yearly_saving_analysis) else context.getString(R.string.report_yearly_expense_analysis)
                } else {
                    if (isMemberReport) "Aylık Kişi Bazlı Gider Analiz Raporu"
                    else if (isSavingReport) context.getString(R.string.report_monthly_saving_analysis) else context.getString(R.string.report_monthly_expense_analysis)
                }
            }
            val titleWidth = textPaint.measureText(title)
            canvas.drawText(title, (pageWidth - titleWidth) / 2f, 65f, textPaint)

            val drawFooter = { c: Canvas, p: PdfDocument.Page, pNum: Int ->
                val metaY = 805f
                footerPaint.textSize = 7.5f; footerPaint.color = Color.GRAY
                footerPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)

                val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                val savedName = prefs.getString(Constants.KEY_USER_NAME, null)
                val googleName = try { GoogleSignIn.getLastSignedInAccount(context)?.displayName } catch (e: Exception) { null }
                val user = FirebaseAuth.getInstance().currentUser
                
                val userName = members[user?.uid] ?: savedName ?: googleName ?: user?.displayName ?: user?.email ?: "Kullanıcı"
                val currentTime = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())

                val reportTypeLabel = if (isComparison) {
                    if (isYearly) context.getString(R.string.report_yearly_comparison)
                    else context.getString(R.string.report_monthly_comparison)
                } else {
                    if (isYearly) context.getString(R.string.report_yearly_analysis)
                    else context.getString(R.string.report_monthly_analysis)
                }

                val footerPieces = mutableListOf<String>()
                footerPieces.add(context.getString(R.string.report_footer_user, userName))
                footerPieces.add(context.getString(R.string.report_footer_date, currentTime))
                footerPieces.add(context.getString(R.string.report_footer_type, reportTypeLabel))

                if (householdName != "Bireysel") {
                    footerPieces.add(context.getString(R.string.report_footer_household, householdName))
                }

                footerPaint.textAlign = Paint.Align.LEFT
                val startMargin = 30f
                val maxRight = 565f
                val availableWidth = maxRight - startMargin

                var totalTextWidth = 0f
                for (text in footerPieces) {
                    totalTextWidth += footerPaint.measureText(text)
                }

                val gap = if (footerPieces.size > 1) {
                    (availableWidth - totalTextWidth) / (footerPieces.size - 1)
                } else 0f

                var currentX = startMargin
                for (text in footerPieces) {
                    c.drawText(text, currentX, metaY, footerPaint)
                    currentX += footerPaint.measureText(text) + gap
                }

                footerPaint.textAlign = Paint.Align.CENTER
                c.drawText(context.getString(R.string.report_footer_page, pNum), pageWidth / 2f, metaY + 15f, footerPaint)
            }

            var currentPageNum = 1

            textPaint.color = Color.parseColor("#757575")
            textPaint.textSize = 12f
            canvas.drawText(if (isComparison) context.getString(R.string.report_comparison_period) else context.getString(R.string.report_period), 45f, 115f, textPaint)

            textPaint.color = Color.parseColor("#FF9800")
            textPaint.textSize = 18f
            val periodText = if (isComparison) "$month1Name - $month2Name" else month2Name
            canvas.drawText(periodText, 45f, 145f, textPaint)

            paint.color = Color.parseColor("#EEEEEE")
            canvas.drawLine(45f, 160f, 550f, 160f, paint)

            textPaint.color = Color.BLACK
            textPaint.textSize = 13f
            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            canvas.drawText(context.getString(R.string.report_analysis_summary), 45f, 185f, textPaint)

            val cleanedText = analysisText
                .replace("<b>", "")
                .replace("</b>", "")
                .replace("<br/>", "\n")
                .replace("<br>", "\n")
                .replace("<font color='.*'>".toRegex(), "")
                .replace("</font>", "")

            val analysisLines = wrapText(cleanedText, 460f, textPaint.apply { textSize = 11f; typeface = Typeface.DEFAULT })
            
            val yStartPos = 205f 
            val lineHeight = 18f
            
            val validLines = analysisLines.filter { it.trim().isNotEmpty() }
            val summaryHeight = (validLines.size * lineHeight) + 15f
            
            var boxHeight = summaryHeight
            if (!isComparison && isYearly) {
                if (totalYearlyIncome != null) boxHeight += lineHeight
                if (totalYearlyExpense != null) boxHeight += lineHeight
                if (totalYearlySaving != null) boxHeight += lineHeight
            }

            // Analiz metni çok uzunsa veya sayfa sonuna çok yakınsa yeni sayfaya geç
            if (yStartPos + boxHeight > 790f) {
                drawFooter(canvas, page, currentPageNum)
                pdfDocument.finishPage(page)
                page = pdfDocument.startPage(pageInfo)
                canvas = page.canvas
                val bgPaint = Paint().apply { color = Color.WHITE }
                canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                bgPaint.color = primaryColor
                canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                currentPageNum++
            }
            
            val currentYStart = if (yStartPos + boxHeight > 790f) 60f else yStartPos

            paint.color = Color.parseColor("#F8F9FA")
            // Analiz kutusu arka planı ve çerçevesi
            canvas.drawRoundRect(RectF(45f, currentYStart - 5f, 550f, currentYStart + boxHeight - 10f), 12f, 12f, paint)
            paint.style = Paint.Style.STROKE
            paint.color = Color.parseColor("#E0E0E0")
            paint.strokeWidth = 1f
            canvas.drawRoundRect(RectF(45f, currentYStart - 5f, 550f, currentYStart + boxHeight - 10f), 12f, 12f, paint)
            paint.style = Paint.Style.FILL

            var yPos = currentYStart
            
            val summaryCurrencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
                minimumFractionDigits = 0
                maximumFractionDigits = 0
            }
            if (!isComparison && isYearly) {
                if (totalYearlyIncome != null) {
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textPaint.color = Color.parseColor("#2E7D32")
                    canvas.drawText("• $month2Name Yılı Toplam Gelir: ${summaryCurrencyFormat.format(totalYearlyIncome)} ₺", 60f, yPos + 10f, textPaint)
                    yPos += lineHeight
                }
                if (totalYearlyExpense != null) {
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textPaint.color = Color.parseColor("#D32F2F")
                    canvas.drawText("• $month2Name Yılı Toplam Gider: ${summaryCurrencyFormat.format(totalYearlyExpense)} ₺", 60f, yPos + 10f, textPaint)
                    yPos += lineHeight
                }
                if (totalYearlySaving != null) {
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textPaint.color = Color.parseColor("#1976D2")
                    canvas.drawText("• $month2Name Yılı Toplam Tasarruf: ${summaryCurrencyFormat.format(totalYearlySaving)} ₺", 60f, yPos + 10f, textPaint)
                    yPos += lineHeight
                }
            }

            for (line in validLines) {
                val trimmedLine = line.trim()
                val isBullet = trimmedLine.startsWith("•")
                val xOffset = if (isBullet) 60f else 75f 
                
                if (line.contains("Dönem:") || isBullet) {
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                } else {
                    textPaint.typeface = Typeface.DEFAULT
                }

                if (line.contains("Değişim Oranı:") || line.contains("Değişim Tutarı:") || line.contains("Net Değişim:") || line.contains("Değişim:")) {
                    val parts = line.split(":", limit = 2)
                    val label = parts[0] + ":"
                    val value = if (parts.size > 1) parts[1] else ""

                    textPaint.color = Color.parseColor("#424242")
                    canvas.drawText(label, xOffset, yPos + 10f, textPaint)

                    val labelWidth = textPaint.measureText(label)
                    
                    val isPositive = line.contains("Artış") || line.contains("(+") || line.contains("+")
                    val isNegative = line.contains("Azalış") || line.contains("(-") || line.contains("-")

                    val color = if (isSavingReport) {
                        if (isPositive) Color.parseColor("#2E7D32") else if (isNegative) Color.parseColor("#D32F2F") else Color.parseColor("#424242")
                    } else {
                        if (isPositive) Color.parseColor("#D32F2F") else if (isNegative) Color.parseColor("#2E7D32") else Color.parseColor("#424242")
                    }
                    textPaint.color = color
                    canvas.drawText(value, xOffset + labelWidth, yPos + 10f, textPaint)
                } else {
                    textPaint.color = Color.parseColor("#424242")
                    canvas.drawText(line, xOffset, yPos + 10f, textPaint)
                }
                yPos += lineHeight
            }
            
            yPos += 45f
            
            // Eğer tablo + grafik için yeterli yer kalmadıysa yeni sayfaya geç
            if (yPos > 600f) {
                drawFooter(canvas, page, currentPageNum)
                pdfDocument.finishPage(page)
                page = pdfDocument.startPage(pageInfo)
                canvas = page.canvas
                val bgPaint = Paint().apply { color = Color.WHITE }
                canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                bgPaint.color = primaryColor
                canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                currentPageNum++
                yPos = 50f
            }

            // TABLO VE GRAFİĞİ ÇİZ
            val tableRight = if (isSavingReport || isComparison) 550f else 280f
            val sideBySideStartY = yPos
            var tableYPos = yPos

            val drawComparisonHeaders = { y: Float ->
                paint.color = primaryColor
                if (isSavingReport) {
                    val headerHeight = 28f
                    canvas.drawRoundRect(RectF(35f, y, 550f, y + headerHeight), 8f, 8f, paint)
                    textPaint.color = Color.WHITE
                    textPaint.textSize = 9f
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

                    val gridLinePaint = Paint().apply { color = Color.parseColor("#4265B8"); strokeWidth = 1f }

                    if (isComparison) {
                        textPaint.textAlign = Paint.Align.LEFT
                        canvas.drawText("TÜR", 50f, y + 18f, textPaint)
                        textPaint.textAlign = Paint.Align.CENTER
                        canvas.drawText(month1Name.uppercase(Locale("tr", "TR")), 185f, y + 18f, textPaint)
                        canvas.drawText(month2Name.uppercase(Locale("tr", "TR")), 285f, y + 18f, textPaint)
                        textPaint.textSize = 7.5f
                        canvas.drawText("$month1Name GELİRE ORANI".uppercase(Locale("tr", "TR")), 390f, y + 18f, textPaint)
                        canvas.drawText("$month2Name GELİRE ORANI".uppercase(Locale("tr", "TR")), 497.5f, y + 18f, textPaint)
                        textPaint.textSize = 9f

                        canvas.drawLine(135f, y, 135f, y + 28f, gridLinePaint)
                        canvas.drawLine(235f, y, 235f, y + 28f, gridLinePaint)
                        canvas.drawLine(335f, y, 335f, y + 28f, gridLinePaint)
                        canvas.drawLine(445f, y, 445f, y + 28f, gridLinePaint)

                        y + 28f
                    } else {
                        textPaint.textAlign = Paint.Align.LEFT
                        canvas.drawText("TÜR", 50f, y + 18f, textPaint)
                        textPaint.textAlign = Paint.Align.CENTER
                        canvas.drawText("TUTAR", 300f, y + 18f, textPaint)
                        textPaint.textSize = 8.5f
                        canvas.drawText("$month2Name GELİR ORANI".uppercase(Locale("tr", "TR")), 465f, y + 18f, textPaint)
                        textPaint.textSize = 9f

                        canvas.drawLine(220f, y, 220f, y + 28f, gridLinePaint)
                        canvas.drawLine(380f, y, 380f, y + 28f, gridLinePaint)

                        y + 28f
                    }
                } else {
                    val headerRight = if (isComparison) 550f else 280f
                    canvas.drawRoundRect(RectF(35f, y, headerRight, y + 28f), 8f, 8f, paint)
                    textPaint.color = Color.WHITE
                    textPaint.textSize = 9f
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

                    if (isComparison) {
                        textPaint.textAlign = Paint.Align.LEFT
                        canvas.drawText("KATEGORİ", 50f, y + 18f, textPaint)
                        textPaint.textAlign = Paint.Align.CENTER
                        canvas.drawText(month1Name.uppercase(Locale("tr", "TR")), 205f, y + 18f, textPaint)
                        canvas.drawText(month2Name.uppercase(Locale("tr", "TR")), 305f, y + 18f, textPaint)
                        canvas.drawText("DEĞİŞİM TUTARI", 405f, y + 18f, textPaint)
                        canvas.drawText("DEĞİŞİM ORANI", 502.5f, y + 18f, textPaint)

                        val gridLinePaint = Paint().apply { color = Color.parseColor("#4265B8"); strokeWidth = 1f }
                        canvas.drawLine(155f, y, 155f, y + 28f, gridLinePaint)
                        canvas.drawLine(255f, y, 255f, y + 28f, gridLinePaint)
                        canvas.drawLine(355f, y, 355f, y + 28f, gridLinePaint)
                        canvas.drawLine(455f, y, 455f, y + 28f, gridLinePaint)
                    } else {
                        textPaint.textAlign = Paint.Align.LEFT
                        val categoryHeaderTitle = if (isMemberReport) "AİLE ÜYESİ" else "KATEGORİ"
                        canvas.drawText(categoryHeaderTitle, 55f, y + 18f, textPaint)
                        textPaint.textAlign = Paint.Align.CENTER
                        canvas.drawText(context.getString(R.string.report_table_share).uppercase(Locale("tr", "TR")), 185f, y + 18f, textPaint)
                        canvas.drawText(context.getString(R.string.report_table_amount).uppercase(Locale("tr", "TR")), 247.5f, y + 18f, textPaint)
                    }
                    y + 35f
                }
            }


            // GRAFİKLER (Tablonun altına, yeni satıra çizilir - aşağıda tablodan sonra çağrılacak)

            val skipTopTable = isYearly && isSavingReport && !isComparison

            if (!skipTopTable) {
                tableYPos = drawComparisonHeaders(tableYPos)

                val income1 = if (isSavingReport) {
                    comparisonItems.find { it.category.equals("Gelir", ignoreCase = true) }?.amount1 ?: 0.0
                } else 0.0

                val income2 = if (isSavingReport) {
                    comparisonItems.find { it.category.equals("Gelir", ignoreCase = true) }?.amount2 ?: 0.0
                } else 0.0

                val comparisonCurrencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
                    minimumFractionDigits = 2
                    maximumFractionDigits = 2
                }

                comparisonItems.forEachIndexed { idx, item ->
                    val rowY = tableYPos
                    val rowHeight = 22f

                    // Zebra şerit arka planı
                    if (idx % 2 == 1) {
                        val zebraPaint = Paint().apply { color = Color.parseColor("#F9FAFB") }
                        canvas.drawRoundRect(RectF(35f, rowY, tableRight, rowY + rowHeight - 2f), 4f, 4f, zebraPaint)
                    }

                    // Kategori / Tür Adı & Renk Noktası
                    val baseColor = CategoryUtils.getCategoryColor(item.category, isSavingReport)
                    val catColor = if (baseColor == Color.parseColor("#9E9E9E") || baseColor == Color.GRAY) {
                        getChartColors()[idx % getChartColors().size]
                    } else {
                        baseColor
                    }
                    paint.color = catColor
                    canvas.drawCircle(43f, rowY + 11f, 3.5f, paint)

                    textPaint.textAlign = Paint.Align.LEFT
                    textPaint.color = Color.parseColor("#333333")
                    textPaint.textSize = 7.5f
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

                    val displayCatName = item.category
                    canvas.drawText(displayCatName, 51f, rowY + 14f, textPaint)

                    if (isComparison) {
                        if (isSavingReport) {
                            val ratio1 = if (income1 > 0) (item.amount1 / income1 * 100) else 0.0
                            val ratio2 = if (income2 > 0) (item.amount2 / income2 * 100) else 0.0

                            textPaint.textAlign = Paint.Align.CENTER
                            textPaint.typeface = Typeface.DEFAULT
                            textPaint.color = Color.parseColor("#424242")

                            // 1. Ay Tutar
                            canvas.drawText("${comparisonCurrencyFormat.format(item.amount1)} ₺", 185f, rowY + 14f, textPaint)
                            // 2. Ay Tutar
                            canvas.drawText("${comparisonCurrencyFormat.format(item.amount2)} ₺", 285f, rowY + 14f, textPaint)
                            // 1. Ay Oran
                            canvas.drawText("%${String.format(Locale("tr"), "%.1f", ratio1)}", 390f, rowY + 14f, textPaint)
                            // 2. Ay Oran
                            canvas.drawText("%${String.format(Locale("tr"), "%.1f", ratio2)}", 497.5f, rowY + 14f, textPaint)
                        } else {
                            // Dönem 1 Tutarı
                            textPaint.textAlign = Paint.Align.CENTER
                            textPaint.typeface = Typeface.DEFAULT
                            textPaint.textSize = 8.5f
                            textPaint.color = Color.parseColor("#424242")
                            canvas.drawText("${comparisonCurrencyFormat.format(item.amount1)} ₺", 205f, rowY + 14f, textPaint)

                            // Dönem 2 Tutarı
                            textPaint.textAlign = Paint.Align.CENTER
                            canvas.drawText("${comparisonCurrencyFormat.format(item.amount2)} ₺", 305f, rowY + 14f, textPaint)

                            // Değişim Tutarı ve Oranı
                            val diff = item.amount2 - item.amount1
                            val percent = if (item.amount1 > 0) {
                                (diff / item.amount1) * 100
                            } else if (item.amount2 > 0) {
                                100.0
                            } else {
                                0.0
                            }
                            val sign = if (diff > 0) "+" else ""
                            val percentSign = if (percent > 0) "+" else ""
                            
                            val diffAmountText = "${sign}${comparisonCurrencyFormat.format(diff)} ₺"
                            val diffPercentText = "$percentSign${String.format(Locale("tr"), "%.1f", percent)}%"

                            val diffColor = if (isSavingReport) {
                                if (diff > 0) Color.parseColor("#2E7D32") else if (diff < 0) Color.parseColor("#D32F2F") else Color.parseColor("#424242")
                            } else {
                                if (diff > 0) Color.parseColor("#D32F2F") else if (diff < 0) Color.parseColor("#2E7D32") else Color.parseColor("#424242")
                            }
                            textPaint.color = diffColor
                            textPaint.textSize = 8.0f
                            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            
                            // Değişim Tutarı
                            canvas.drawText(diffAmountText, 405f, rowY + 14f, textPaint)

                            // Değişim Oranı
                            canvas.drawText(diffPercentText, 502.5f, rowY + 14f, textPaint)
                        }
                    } else {
                        if (isSavingReport) {
                            textPaint.textAlign = Paint.Align.CENTER
                            textPaint.typeface = Typeface.DEFAULT
                            textPaint.color = Color.parseColor("#424242")

                            val ratio2 = if (income2 > 0) (item.amount2 / income2 * 100) else 0.0
                            canvas.drawText("${comparisonCurrencyFormat.format(item.amount2)} ₺", 300f, rowY + 14f, textPaint)
                            canvas.drawText("%${String.format(Locale("tr"), "%.1f", ratio2)}", 465f, rowY + 14f, textPaint)
                        } else {
                            // Oran / Pay (%)
                            textPaint.textAlign = Paint.Align.CENTER
                            textPaint.typeface = Typeface.DEFAULT
                            textPaint.color = Color.parseColor("#424242")

                            val chartTotal = total2
                            val share = if (chartTotal > 0) (Math.abs(item.amount2) / chartTotal * 100) else 0.0
                            val shareText = "%${String.format(Locale("tr"), "%.1f", share)}"
                            canvas.drawText(shareText, 185f, rowY + 14f, textPaint)

                            // Tutar
                            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            canvas.drawText("${comparisonCurrencyFormat.format(item.amount2)} ₺", 247.5f, rowY + 14f, textPaint)
                        }
                    }

                    // Dikey Grid Çizgileri ve Satır Ayırıcı Çizgi
                    val gridPaint = Paint().apply {
                        color = Color.parseColor("#E0E0E0")
                        strokeWidth = 0.5f
                    }
                    if (isSavingReport) {
                        if (isComparison) {
                            canvas.drawLine(135f, rowY, 135f, rowY + rowHeight, gridPaint)
                            canvas.drawLine(235f, rowY, 235f, rowY + rowHeight, gridPaint)
                            canvas.drawLine(335f, rowY, 335f, rowY + rowHeight, gridPaint)
                            canvas.drawLine(445f, rowY, 445f, rowY + rowHeight, gridPaint)
                        } else {
                            canvas.drawLine(220f, rowY, 220f, rowY + rowHeight, gridPaint)
                            canvas.drawLine(380f, rowY, 380f, rowY + rowHeight, gridPaint)
                        }
                    } else if (isComparison) {
                        canvas.drawLine(155f, rowY, 155f, rowY + rowHeight, gridPaint)
                        canvas.drawLine(255f, rowY, 255f, rowY + rowHeight, gridPaint)
                        canvas.drawLine(355f, rowY, 355f, rowY + rowHeight, gridPaint)
                        canvas.drawLine(455f, rowY, 455f, rowY + rowHeight, gridPaint)
                    } else {
                        // No vertical separator line
                    }
                    canvas.drawLine(35f, rowY, 35f, rowY + rowHeight, gridPaint)
                    canvas.drawLine(tableRight, rowY, tableRight, rowY + rowHeight, gridPaint)

                    val linePaint = Paint().apply {
                        color = Color.parseColor("#E0E0E0")
                        strokeWidth = 0.5f
                    }
                    canvas.drawLine(35f, rowY + rowHeight, tableRight, rowY + rowHeight, linePaint)

                    tableYPos += rowHeight
                }
            } else {
                tableYPos = sideBySideStartY
            }

            // GRAFİKLER
            if (!isSavingReport) {
                if (isComparison) {
                    yPos = tableYPos + 25f
                    val chartTotal1 = total1
                    val chartTotal2 = total2

                    if (yPos + 160f > 780f) {
                        drawFooter(canvas, page, currentPageNum)
                        pdfDocument.finishPage(page)
                        page = pdfDocument.startPage(pageInfo)
                        canvas = page.canvas
                        val bgPaint = Paint().apply { color = Color.WHITE }
                        canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                        bgPaint.color = primaryColor
                        canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                        canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                        currentPageNum++
                        yPos = 50f
                    }

                    if (chartTotal1 > 0) {
                        textPaint.color = Color.BLACK; textPaint.textSize = 11f; textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        textPaint.textAlign = Paint.Align.LEFT
                        val title1 = "$month1Name Gider Dağılımı"
                        canvas.drawText(title1, 45f, yPos, textPaint)
                        drawSinglePieChart(canvas, 45f, yPos + 18f, comparisonItems, chartTotal1, isSavingReport, useAmount1 = true)
                    }

                    if (chartTotal2 > 0) {
                        textPaint.color = Color.BLACK; textPaint.textSize = 11f; textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        textPaint.textAlign = Paint.Align.LEFT
                        val title2 = "$month2Name Gider Dağılımı"
                        canvas.drawText(title2, 310f, yPos, textPaint)
                        drawSinglePieChart(canvas, 310f, yPos + 18f, comparisonItems, chartTotal2, isSavingReport, useAmount1 = false)
                    }
                    yPos += 160f
                } else {
                    val chartTotal = total2
                    if (chartTotal > 0) {
                        textPaint.color = Color.BLACK; textPaint.textSize = 10f; textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        textPaint.textAlign = Paint.Align.LEFT
                        val chartTitle = context.getString(R.string.report_expense_chart)
                        canvas.drawText(chartTitle, 305f, sideBySideStartY, textPaint)
                        drawSinglePieChart(canvas, 305f, sideBySideStartY + 15f, comparisonItems, chartTotal, isSavingReport, useAmount1 = false)
                    }
                }
            }

            yPos = if (isComparison) {
                yPos
            } else if (skipTopTable) {
                tableYPos + 15f
            } else {
                maxOf(tableYPos + 20f, sideBySideStartY + 180f)
            }

            // AYLIK DETAYLAR / TABLO (Yıllık Rapor İçin)
            if (!isComparison && isYearly && yearlyMonthlyDetails != null) {
                if (isSavingReport) {
                    yPos += 20f
                    if (yPos + 40f > 780f) {
                        drawFooter(canvas, page, currentPageNum)
                        pdfDocument.finishPage(page)
                        page = pdfDocument.startPage(pageInfo)
                        canvas = page.canvas
                        val bgPaint = Paint().apply { color = Color.WHITE }
                        canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                        bgPaint.color = primaryColor
                        canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                        canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                        currentPageNum++
                        yPos = 50f
                    }

                    textPaint.textAlign = Paint.Align.LEFT
                    textPaint.color = primaryColor; textPaint.textSize = 14f; textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    canvas.drawText("AYLIK DETAYLI DÖKÜM", 35f, yPos, textPaint)
                    yPos += 15f

                    // Tablo Başlığı
                    paint.color = primaryColor
                    canvas.drawRoundRect(RectF(35f, yPos, 550f, yPos + 28f), 8f, 8f, paint)
                    textPaint.color = Color.WHITE
                    textPaint.textSize = 9f
                    textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

                    val gridLinePaint = Paint().apply { color = Color.parseColor("#4265B8"); strokeWidth = 1f }
                    textPaint.textAlign = Paint.Align.LEFT
                    canvas.drawText("AY", 50f, yPos + 18f, textPaint)
                    textPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText("GELİR", 185f, yPos + 18f, textPaint)
                    canvas.drawText("GİDER", 285f, yPos + 18f, textPaint)
                    canvas.drawText("TASARRUF (KALAN)", 390f, yPos + 18f, textPaint)
                    canvas.drawText("GELİRE ORANI", 497.5f, yPos + 18f, textPaint)

                    canvas.drawLine(135f, yPos, 135f, yPos + 28f, gridLinePaint)
                    canvas.drawLine(235f, yPos, 235f, yPos + 28f, gridLinePaint)
                    canvas.drawLine(335f, yPos, 335f, yPos + 28f, gridLinePaint)
                    canvas.drawLine(445f, yPos, 445f, yPos + 28f, gridLinePaint)

                    yPos += 28f

                    val detailCurrencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply {
                        minimumFractionDigits = 2
                        maximumFractionDigits = 2
                    }

                    yearlyMonthlyDetails.forEachIndexed { idx, detail ->
                        if (yPos + 22f > 780f) {
                            drawFooter(canvas, page, currentPageNum)
                            pdfDocument.finishPage(page)
                            page = pdfDocument.startPage(pageInfo)
                            canvas = page.canvas
                            val bgPaint = Paint().apply { color = Color.WHITE }
                            canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                            bgPaint.color = primaryColor
                            canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                            canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                            currentPageNum++
                            yPos = 50f
                        }

                        val rowY = yPos
                        val rowHeight = 22f

                        if (idx % 2 == 1) {
                            val zebraPaint = Paint().apply { color = Color.parseColor("#F9FAFB") }
                            canvas.drawRoundRect(RectF(35f, rowY, 550f, rowY + rowHeight - 2f), 4f, 4f, zebraPaint)
                        }

                        textPaint.textAlign = Paint.Align.LEFT
                        textPaint.color = Color.parseColor("#333333")
                        textPaint.textSize = 8.5f
                        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        canvas.drawText(detail.monthName, 50f, rowY + 14f, textPaint)

                        textPaint.textAlign = Paint.Align.CENTER
                        textPaint.typeface = Typeface.DEFAULT
                        textPaint.color = Color.parseColor("#424242")

                        // Gelir
                        canvas.drawText("${detailCurrencyFormat.format(detail.totalIncome)} ₺", 185f, rowY + 14f, textPaint)
                        // Gider
                        canvas.drawText("${detailCurrencyFormat.format(detail.totalExpense)} ₺", 285f, rowY + 14f, textPaint)
                        // Tasarruf
                        val savingColor = if (detail.savings >= 0) Color.parseColor("#2E7D32") else Color.parseColor("#D32F2F")
                        textPaint.color = savingColor
                        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        canvas.drawText("${detailCurrencyFormat.format(detail.savings)} ₺", 390f, rowY + 14f, textPaint)

                        // Gelire Oranı
                        val ratio = if (detail.totalIncome > 0) (detail.savings / detail.totalIncome * 100) else 0.0
                        textPaint.color = Color.parseColor("#424242")
                        textPaint.typeface = Typeface.DEFAULT
                        canvas.drawText("%${String.format(Locale("tr"), "%.1f", ratio)}", 497.5f, rowY + 14f, textPaint)

                        val cellGridPaint = Paint().apply {
                            color = Color.parseColor("#E0E0E0")
                            strokeWidth = 0.5f
                        }
                        canvas.drawLine(135f, rowY, 135f, rowY + rowHeight, cellGridPaint)
                        canvas.drawLine(235f, rowY, 235f, rowY + rowHeight, cellGridPaint)
                        canvas.drawLine(335f, rowY, 335f, rowY + rowHeight, cellGridPaint)
                        canvas.drawLine(445f, rowY, 445f, rowY + rowHeight, cellGridPaint)
                        canvas.drawLine(35f, rowY, 35f, rowY + rowHeight, cellGridPaint)
                        canvas.drawLine(550f, rowY, 550f, rowY + rowHeight, cellGridPaint)
                        canvas.drawLine(35f, rowY + rowHeight, 550f, rowY + rowHeight, cellGridPaint)

                        yPos += rowHeight
                    }

                    // Yıllık Bar Grafik (Detaylı Döküm Tablosunun Altına)
                    // Yıllık Bar Grafik (Detaylı Döküm Tablosunun Altına)
                    if (yearlyMonthlyData != null && yearlyMonthlyData.isNotEmpty()) {
                        yPos += 20f
                        if (yPos + 145f > 780f) {
                            drawFooter(canvas, page, currentPageNum)
                            pdfDocument.finishPage(page)
                            page = pdfDocument.startPage(pageInfo)
                            canvas = page.canvas
                            val bgPaint = Paint().apply { color = Color.WHITE }
                            canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                            bgPaint.color = primaryColor
                            canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                            canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                            currentPageNum++
                            yPos = 50f
                        }
                        drawYearlyBarChart(canvas, 35f, yPos, 515f, 130f, yearlyMonthlyData, isSavingReport = true)
                        yPos += 145f
                    }
                } else {
                    yPos += 20f
                    if (yPos + 40f > 780f) {
                        drawFooter(canvas, page, currentPageNum)
                        pdfDocument.finishPage(page)
                        page = pdfDocument.startPage(pageInfo)
                        canvas = page.canvas
                        val bgPaint = Paint().apply { color = Color.WHITE }
                        canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                        bgPaint.color = primaryColor
                        canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                        canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                        currentPageNum++
                        yPos = 50f
                    }

                    textPaint.textAlign = Paint.Align.LEFT
                    textPaint.color = primaryColor; textPaint.textSize = 14f; textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    canvas.drawText("AYLIK DETAYLI DÖKÜM", 45f, yPos, textPaint)
                    
                    paint.color = primaryColor
                    paint.strokeWidth = 2f
                    canvas.drawLine(45f, yPos + 8f, 210f, yPos + 8f, paint)
                    
                    yPos += 35f

                    val detailCurrencyFormat = NumberFormat.getInstance(Locale("tr", "TR")).apply { minimumFractionDigits = 0; maximumFractionDigits = 0 }

                    yearlyMonthlyDetails.chunked(3).forEach { row ->
                        val cardHeight = 160f
                        
                        if (yPos + cardHeight > 780f) {
                            drawFooter(canvas, page, currentPageNum)
                            pdfDocument.finishPage(page)
                            page = pdfDocument.startPage(pageInfo)
                            canvas = page.canvas
                            
                            val bgPaint = Paint().apply { color = Color.WHITE }
                            canvas.drawRect(0f, 0f, pageWidth, 842f, bgPaint)
                            bgPaint.color = primaryColor
                            canvas.drawRect(0f, 0f, 15f, 842f, bgPaint)
                            canvas.drawRect(0f, 0f, pageWidth, 15f, bgPaint)
                            
                            currentPageNum++
                            yPos = 50f
                        }
                        
                        row.forEachIndexed { colIdx, detail ->
                            val startX = 45f + (colIdx * 182f)
                            val cardWidth = 175f
                            var itemY = yPos
                            
                            paint.color = Color.parseColor("#F8F9FA")
                            canvas.drawRoundRect(RectF(startX, itemY, startX + cardWidth, itemY + cardHeight - 10f), 12f, 12f, paint)
                            paint.style = Paint.Style.STROKE
                            paint.color = Color.parseColor("#E0E0E0")
                            paint.strokeWidth = 0.8f
                            canvas.drawRoundRect(RectF(startX, itemY, startX + cardWidth, itemY + cardHeight - 10f), 12f, 12f, paint)
                            paint.style = Paint.Style.FILL
                            
                            textPaint.textAlign = Paint.Align.LEFT
                            textPaint.color = primaryColor
                            textPaint.textSize = 11f
                            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            canvas.drawText(detail.monthName.uppercase(Locale("tr", "TR")), startX + 15f, itemY + 22f, textPaint)
                            
                            itemY += 40f
                            textPaint.textSize = 7f
                            textPaint.typeface = Typeface.DEFAULT
                            textPaint.color = Color.parseColor("#616161")
                            canvas.drawText("GELİR", startX + 12f, itemY, textPaint)
                            canvas.drawText("GİDER", startX + 68f, itemY, textPaint)
                            canvas.drawText("TASARRUF", startX + 122f, itemY, textPaint)
                            
                            itemY += 12f
                            textPaint.color = Color.BLACK
                            textPaint.textSize = 8.5f
                            textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            canvas.drawText("${detailCurrencyFormat.format(detail.totalIncome)} ₺", startX + 12f, itemY, textPaint)
                            canvas.drawText("${detailCurrencyFormat.format(detail.totalExpense)} ₺", startX + 68f, itemY, textPaint)

                            val diffColor = if (detail.savings >= 0) Color.parseColor("#2E7D32") else Color.parseColor("#D32F2F")
                            textPaint.color = diffColor
                            canvas.drawText("${detailCurrencyFormat.format(detail.savings)} ₺", startX + 122f, itemY, textPaint)

                            itemY += 10f
                            paint.color = Color.parseColor("#EEEEEE")
                            canvas.drawLine(startX + 10f, itemY, startX + cardWidth - 10f, itemY, paint)
                            
                            itemY += 16f
                            textPaint.textSize = 8.5f
                            
                            detail.categoryDistributions.sortedByDescending { it.second }.take(4).forEach { cat ->
                                val percent = if (detail.totalExpense > 0) (cat.second / detail.totalExpense * 100) else 0.0
                                val amountStr = detailCurrencyFormat.format(cat.second)
                                val percentStr = "%${String.format(Locale("tr"), "%.0f", percent)}"
                                
                                val catColor = CategoryUtils.getCategoryColor(cat.first, false)
                                paint.color = catColor
                                canvas.drawCircle(startX + 15f, itemY - 3f, 3f, paint)
                                
                                val displayCatName = if (cat.first.length > 12) cat.first.take(9) + "..." else cat.first
                                val displayCat = "$percentStr $displayCatName"

                                textPaint.textAlign = Paint.Align.LEFT
                                textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                                textPaint.color = Color.parseColor("#424242")
                                canvas.drawText(displayCat, startX + 22f, itemY, textPaint)
                                
                                textPaint.textAlign = Paint.Align.RIGHT
                                textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                                textPaint.color = Color.parseColor("#616161")
                                canvas.drawText("$amountStr ₺", startX + cardWidth - 10f, itemY, textPaint)
                                
                                itemY += 15f
                            }
                            textPaint.textAlign = Paint.Align.LEFT
                        }
                        yPos += cardHeight
                    }
                }
            }

            drawFooter(canvas, page, currentPageNum)
            pdfDocument.finishPage(page)
            saveAndOpenPdf(pdfDocument, "Karsilastirma_Raporu_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.pdf")
        } catch (e: Exception) {
            AppLogger.e("PdfReport", "Error generating comparison PDF", e)
            context.showCustomToast(context.getString(R.string.report_save_error))
            pdfDocument.close()
        }
    }

    private fun drawSinglePieChart(
        canvas: Canvas,
        x: Float,
        y: Float,
        items: List<ComparisonReportItem>,
        total: Double,
        isSavingReport: Boolean = false,
        useAmount1: Boolean = false
    ) {
        val pieSize = 70f
        val chartRect = RectF(x, y, x + pieSize, y + pieSize)
        val paint = Paint().apply { isAntiAlias = true }
        val textPaint = Paint().apply {
            textSize = 9f
            color = Color.BLACK
            isAntiAlias = true
            typeface = Typeface.DEFAULT
        }

        var startAngle = -90f
        val amounts = items.map { if (useAmount1) it.amount1 else it.amount2 }
        val chartTotal = total

        if (chartTotal <= 0) return

        val sortedWithAmounts = items.zip(amounts).filter { (_, amt) -> amt > 0 || (isSavingReport && amt != 0.0) }.sortedByDescending { (_, amt) -> Math.abs(amt) }
        val displayItems = if (isSavingReport) sortedWithAmounts else sortedWithAmounts.take(5)
        val othersAmount = if (!isSavingReport && sortedWithAmounts.size > 5) sortedWithAmounts.drop(5).sumOf { it.second } else 0.0

        val finalItems = displayItems.toMutableList()
        if (othersAmount > 0) {
            finalItems.add(Pair(ComparisonReportItem("Diğer", 0.0, othersAmount, 0.0), othersAmount))
        }

        finalItems.forEachIndexed { index, (item, amt) ->
            val sweepAngle = ((Math.abs(amt) / chartTotal) * 360).toFloat()
            val isIncome = isSavingReport && item.category != "Gider"
            val baseColor = CategoryUtils.getCategoryColor(item.category, isIncome)
            paint.color = if (item.category == "Diğer") Color.LTGRAY else {
                if (baseColor == Color.parseColor("#9E9E9E") || baseColor == Color.GRAY) {
                    getChartColors()[index % getChartColors().size]
                } else {
                    baseColor
                }
            }
            canvas.drawArc(chartRect, startAngle, sweepAngle, true, paint)
            startAngle += sweepAngle

            val legendX = x + pieSize + 10f
            val legendY = y + (index * 14f) + 2f
            canvas.drawRect(legendX, legendY, legendX + 6f, legendY + 6f, Paint().apply { color = paint.color })
            
            val percent = (Math.abs(amt) / chartTotal) * 100
            val label = item.category
            canvas.drawText("$label (%${String.format(Locale("tr"), "%.1f", percent)})", legendX + 10f, legendY + 6f, textPaint)
        }
    }

    private fun drawYearlyBarChart(
        canvas: Canvas,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        monthlyData: List<Double>,
        isSavingReport: Boolean
    ) {
        val paint = Paint().apply { isAntiAlias = true }
        val textPaint = Paint().apply {
            textSize = 8f
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
            color = Color.DKGRAY
        }
        val valuePaint = Paint().apply {
            textSize = 7f
            textAlign = Paint.Align.LEFT
            isAntiAlias = true
            color = Color.BLACK
            typeface = Typeface.DEFAULT
        }

        paint.color = Color.parseColor("#FAFAFA")
        canvas.drawRoundRect(RectF(x, y, x + width, y + height), 10f, 10f, paint)

        val maxVal = (monthlyData.maxOrNull() ?: 1.0).coerceAtLeast(1.0).toFloat()
        val barWidth = (width - 60f) / 12f
        val chartBottom = y + height - 25f
        val chartTop = y + 40f
        val chartHeight = chartBottom - chartTop
        
        val months = arrayOf("Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara")
        val df = NumberFormat.getInstance(Locale("tr", "TR")).apply { maximumFractionDigits = 0 }

        monthlyData.forEachIndexed { index, amount ->
            val barHeight = (amount.toFloat() / maxVal) * chartHeight
            val barX = x + 30f + (index * barWidth)
            
            val barColor = if (isSavingReport) {
                if (amount >= 0) Color.parseColor("#66BB6A") else Color.parseColor("#EF5350")
            } else {
                Color.parseColor("#EF5350")
            }
            
            paint.color = barColor
            canvas.drawRoundRect(
                RectF(barX + 2f, chartBottom - barHeight, barX + barWidth - 2f, chartBottom),
                4f, 4f, paint
            )
            
            // Ay ismi
            canvas.drawText(months[index], barX + (barWidth / 2f), chartBottom + 12f, textPaint)
            
            // Bar üstü/altı değer (45 derece eğik)
            if (amount != 0.0) {
                canvas.save()
                val valX = barX + (barWidth / 2f)
                val valY = if (amount >= 0) chartBottom - barHeight - 5f else chartBottom - 8f
                canvas.rotate(-45f, valX, valY)
                canvas.drawText(df.format(amount) + " ₺", valX + 2f, valY, valuePaint)
                canvas.restore()
            }
        }
        
        paint.color = Color.LTGRAY
        paint.strokeWidth = 1f
        canvas.drawLine(x + 20f, chartBottom, x + width - 20f, chartBottom, paint)
    }

    private fun drawComparisonChart(
        canvas: Canvas,
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        val1: Double,
        val2: Double,
        label1: String,
        label2: String,
        isSavingReport: Boolean = false
    ) {
        val paint = Paint().apply { isAntiAlias = true }
        val textPaint = Paint().apply {
            textSize = 9f
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }

        paint.color = Color.parseColor("#FAFAFA")
        canvas.drawRoundRect(RectF(x, y, x + width, y + height), 15f, 15f, paint)

        val maxVal = Math.max(Math.abs(val1), Math.abs(val2)).toFloat()
        if (maxVal <= 0) return

        val padding = 30f
        val chartLeft = x + padding
        val chartRight = x + width - padding
        val chartBottom = y + height - 35f
        val chartTop = y + 25f
        val chartHeight = chartBottom - chartTop

        paint.color = Color.parseColor("#EEEEEE")
        paint.strokeWidth = 1f
        for (i in 0..4) {
            val ly = chartBottom - (i * chartHeight / 4f)
            canvas.drawLine(chartLeft, ly, chartRight, ly, paint)
        }

        val barWidth = 60f
        val spacing = 80f
        val chartCenterX = x + width / 2f
        val startX = chartCenterX - (barWidth + (spacing / 2f))

        val h1 = (Math.abs(val1).toFloat() / maxVal) * (chartHeight * 0.9f)
        paint.color = Color.parseColor("#E0E0E0")
        canvas.drawRoundRect(RectF(startX + 3, chartBottom - h1 + 3, startX + barWidth + 3, chartBottom + 3), 10f, 10f, paint)
        paint.color = Color.parseColor("#FF9800")
        canvas.drawRoundRect(RectF(startX, chartBottom - h1, startX + barWidth, chartBottom), 10f, 10f, paint)
        
        val h2 = (Math.abs(val2).toFloat() / maxVal) * (chartHeight * 0.9f)
        paint.color = Color.parseColor("#E0E0E0")
        canvas.drawRoundRect(RectF(startX + barWidth + spacing + 3, chartBottom - h2 + 3, startX + barWidth * 2 + spacing + 3, chartBottom + 3), 10f, 10f, paint)
        paint.color = if (isSavingReport) Color.parseColor("#4CAF50") else Color.parseColor("#1A73E8")
        canvas.drawRoundRect(RectF(startX + barWidth + spacing, chartBottom - h2, startX + barWidth * 2 + spacing, chartBottom), 10f, 10f, paint)

        textPaint.color = Color.parseColor("#616161")
        textPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textPaint.textSize = 10f
        canvas.drawText(label1, startX + barWidth / 2f, chartBottom + 20f, textPaint)
        canvas.drawText(label2, startX + barWidth + spacing + barWidth / 2f, chartBottom + 20f, textPaint)
        
        textPaint.color = Color.BLACK
        textPaint.textSize = 11f
        val df = NumberFormat.getInstance(Locale("tr", "TR")).apply { maximumFractionDigits = 0 }
        canvas.drawText(df.format(val1) + " ₺", startX + barWidth / 2f, chartBottom - h1 - 10f, textPaint)
        canvas.drawText(df.format(val2) + " ₺", startX + barWidth + spacing + barWidth / 2f, chartBottom - h2 - 10f, textPaint)

        paint.color = Color.parseColor("#BDBDBD")
        paint.strokeWidth = 2f
        canvas.drawLine(chartLeft - 5, chartBottom, chartRight + 5, chartBottom, paint)
    }

    private fun wrapText(text: String, width: Float, paint: Paint): List<String> {
        val result = mutableListOf<String>()
        val lines = text.split("\n")
        
        for (line in lines) {
            if (line.isEmpty()) {
                result.add("")
                continue
            }
            
            val words = line.split(" ")
            var currentLine = ""
            
            for (word in words) {
                val testLine = if (currentLine.isEmpty()) word else "$currentLine $word"
                if (paint.measureText(testLine) <= width) {
                    currentLine = testLine
                } else {
                    result.add(currentLine)
                    currentLine = word
                }
            }
            if (currentLine.isNotEmpty()) {
                result.add(currentLine)
            }
        }
        return result
    }

    private fun saveAndOpenPdf(pdfDocument: PdfDocument, fileName: String) {
        val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val storageDir = File(downloadDir, "Bütçe Yönetimi")

        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }

        val file = File(storageDir, fileName)
        try {
            pdfDocument.writeTo(FileOutputStream(file))
            context.showCustomToast(context.getString(R.string.report_save_success), R.drawable.uygulama_logosu)
            openPdf(file)
        } catch (e: Exception) {
            AppLogger.e("PdfReport", "Error writing PDF", e)
            context.showCustomToast(context.getString(R.string.report_save_error))
        } finally {
            pdfDocument.close()
        }
    }

    private fun openPdf(file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            AppLogger.e("PdfReport", "Error opening PDF", e)
            context.showCustomToast(context.getString(R.string.report_open_error))
        }
    }
}
