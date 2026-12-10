package com.my.butceyonetimi

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Color
import java.util.*
import java.text.SimpleDateFormat

@Suppress("DEPRECATION")
open class PaymentWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // Her update anında alarmın kurulduğundan emin ol
        scheduleNextUpdate(context)
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action
        
        // Her refresh veya update işleminde bir sonraki dakikayı planla
        if (action == Constants.ACTION_WIDGET_REFRESH || action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) {
            scheduleNextUpdate(context)
        }

        if (action == AppWidgetManager.ACTION_APPWIDGET_UPDATE ||
            action == Constants.ACTION_WIDGET_REFRESH ||
            action == Constants.ACTION_WIDGET_TOGGLE_CHART_TYPE ||
            action == Constants.ACTION_WIDGET_TOGGLE_CHART_STYLE ||
            action == Constants.ACTION_WIDGET_CLICK) {
            
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            
            // Sadece ilk kurulumda veya değerler yoksa varsayılanları ata
            if (prefs.getString(Constants.KEY_WIDGET_CHART_TYPE, null) == null) {
                prefs.edit().putString(Constants.KEY_WIDGET_CHART_TYPE, "expense").apply()
            }
            if (prefs.getString(Constants.KEY_WIDGET_SELECTED_TAB, null) == null) {
                prefs.edit().putString(Constants.KEY_WIDGET_SELECTED_TAB, "budget").apply()
            }

            val appWidgetManager = AppWidgetManager.getInstance(context)
            val componentName = ComponentName(context, this.javaClass)
            val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)

            if (appWidgetIds.isEmpty()) return

            if (action == Constants.ACTION_WIDGET_REFRESH && intent.getBooleanExtra("isManual", false)) {
                // Manuel tıklamada yükleme efekti göster
                val views = RemoteViews(context.packageName, R.layout.payment_widget)
                views.setViewVisibility(R.id.widget_loading_layout, android.view.View.VISIBLE)
                appWidgetManager.partiallyUpdateAppWidget(appWidgetIds, views)

                // Verileri zorla yenile
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
                
                // Manuel yenilemede "Güncelleniyor" yazısının görünmesi için 1.5 saniye bekle
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    appWidgetIds.forEach { id ->
                        updateAppWidget(context, appWidgetManager, id, true)
                    }
                }, 1500)
                return
            }
            
            if (action == Constants.ACTION_WIDGET_CLICK) {
                // ... (existing click logic)
                val widgetAction = intent.getStringExtra("widget_action") ?: "payment_click"
                
                when (widgetAction) {
                    "toggle_chart_type" -> {
                        val targetType = intent.getStringExtra("type")
                        val currentType = prefs.getString(Constants.KEY_WIDGET_CHART_TYPE, "expense")
                        val newType = targetType ?: if (currentType == "expense") "income" else "expense"
                        
                        prefs.edit().putString(Constants.KEY_WIDGET_CHART_TYPE, newType).commit()
                        
                        // Önemli: Listeyi yenilemeden önce kısa bir delay vererek DB/Pref senkronizasyonuna zaman tanıyalım
                        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
                        appWidgetIds.forEach { id ->
                            updateAppWidget(context, appWidgetManager, id, false)
                        }
                        return
                    }
                    "toggle_chart_style" -> {
                        val currentStyle = prefs.getString(Constants.KEY_WIDGET_CHART_STYLE, "pie")
                        val newStyle = if (currentStyle == "pie") "bar" else "pie"
                        prefs.edit().putString(Constants.KEY_WIDGET_CHART_STYLE, newStyle).commit()

                        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
                        appWidgetIds.forEach { id ->
                            updateAppWidget(context, appWidgetManager, id, false)
                        }
                        return
                    }
                    "payment_click" -> {
                        val paymentId = intent.getIntExtra("payment_id", -1)
                        if (paymentId != -1) {
                            val mainIntent = Intent(context, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                putExtra("payment_id", paymentId)
                                this.action = Constants.ACTION_WIDGET_CLICK
                            }
                            context.startActivity(mainIntent)
                        }
                        return
                    }
                    "vehicle_click" -> {
                        val vehicleId = intent.getIntExtra("vehicle_id", -1)
                        val reminderId = intent.getIntExtra("reminder_id", -1)
                        if (vehicleId != -1) {
                            val mainIntent = Intent(context, VehicleActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra("vehicle_id", vehicleId)
                                if (reminderId != -1) {
                                    putExtra("reminder_id", reminderId)
                                    putExtra("open_fragment", "VehicleServiceFragment")
                                }
                            }
                            context.startActivity(mainIntent)
                        }
                        return
                    }
                    "switch_tab" -> {
                        val targetTab = intent.getStringExtra("tab")
                        if (targetTab != null) {
                            prefs.edit().putString(Constants.KEY_WIDGET_SELECTED_TAB, targetTab).commit()
                            
                            // 1. ADIM: Buton renklerini ve başlığı ANINDA güncelle (Gecikme hissini yok et)
                            val quickViews = RemoteViews(context.packageName, R.layout.payment_widget)
                            if (targetTab == "vehicle") {
                                quickViews.setInt(R.id.btn_tab_vehicle, "setBackgroundResource", R.drawable.bg_widget_button_selected)
                                quickViews.setTextColor(R.id.btn_tab_vehicle, Color.WHITE)
                                quickViews.setInt(R.id.btn_tab_budget, "setBackgroundResource", R.drawable.bg_widget_button)
                                quickViews.setTextColor(R.id.btn_tab_budget, Color.parseColor("#B3FFFFFF"))
                                quickViews.setTextViewText(R.id.tv_widget_title, "Yakla\u015fan Hat\u0131rlat\u0131c\u0131lar")
                            } else {
                                quickViews.setInt(R.id.btn_tab_budget, "setBackgroundResource", R.drawable.bg_widget_button_selected)
                                quickViews.setTextColor(R.id.btn_tab_budget, Color.WHITE)
                                quickViews.setInt(R.id.btn_tab_vehicle, "setBackgroundResource", R.drawable.bg_widget_button)
                                quickViews.setTextColor(R.id.btn_tab_vehicle, Color.parseColor("#B3FFFFFF"))
                                quickViews.setTextViewText(R.id.tv_widget_title, "Yakla\u015fan \u00d6demeler")
                            }
                            appWidgetManager.partiallyUpdateAppWidget(appWidgetIds, quickViews)
                        }
                        
                        // 2. ADIM: Listeyi ve kısayolları arka planda tazele
                        appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
                        appWidgetIds.forEach { id ->
                            updateAppWidget(context, appWidgetManager, id, true)
                        }
                        return
                    }
                    "category_detail_click" -> {
                        val categoryName = intent.getStringExtra("category_name")
                        val categoryType = intent.getStringExtra("category_type")
                        val startTime = intent.getLongExtra("start_time", 0L)
                        val endTime = intent.getLongExtra("end_time", 0L)
                        val mainIntent = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            putExtra("category_name", categoryName)
                            putExtra("category_type", categoryType)
                            putExtra("start_time", startTime)
                            putExtra("end_time", endTime)
                            this.action = Constants.ACTION_CATEGORY_DETAIL
                        }
                        context.startActivity(mainIntent)
                        return
                    }
                    "summary_click" -> {
                        val categoryType = intent.getStringExtra("category_type")
                        val startTime = intent.getLongExtra("start_time", 0L)
                        val endTime = intent.getLongExtra("end_time", 0L)
                        val mainIntent = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            putExtra("category_type", categoryType)
                            putExtra("start_time", startTime)
                            putExtra("end_time", endTime)
                            this.action = "com.my.butceyonetimi.ACTION_WIDGET_SUMMARY"
                        }
                        context.startActivity(mainIntent)
                        return
                    }
                }
                
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
                return
            }

            // Normal güncellemeler (Uygulama giriş çıkış veya 30dk bir)
            appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
            appWidgetIds.forEach { id ->
                updateAppWidget(context, appWidgetManager, id, false)
            }
        }
    }

    private fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, shouldScrollToTop: Boolean = false) {
        val views = RemoteViews(context.packageName, R.layout.payment_widget)
        // ... (existing icon and login checks)

        // OTURUM KONTROLÜ: Kullanıcı giriş yapmış mı? (Google veya Misafir)
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val isSessionActive = prefs.getBoolean(Constants.KEY_FIRST_LAUNCH_DONE, false)
        val currentUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
        
        val isLoggedIn = currentUser != null || isSessionActive

        if (!isLoggedIn) {
            views.setViewVisibility(R.id.widget_list, android.view.View.GONE)
            views.setViewVisibility(R.id.widget_loading_layout, android.view.View.GONE)
            views.setViewVisibility(R.id.widget_empty_view, android.view.View.VISIBLE)
            views.setTextViewText(R.id.widget_empty_view, "Widget kullan\u0131m\u0131 i\u00e7in l\u00fctfen uygulamaya giri\u015f yap\u0131n\u0131z.")
            
            // Başlığı da bu durumda genel bir isimle güncelle
            views.setTextViewText(R.id.tv_widget_title, "B\u00fct\u00e7e Y\u00f6netimi")
            
            appWidgetManager.updateAppWidget(appWidgetId, views)
            return
        } else {
            views.setViewVisibility(R.id.widget_list, android.view.View.VISIBLE)
        }

        // Logonun tam dairesel formda izdirilmesi
        try {
            val drawable = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.uygulama_logosu)
            if (drawable != null) {
                val size = 200 // Max safe memory limit
                val appBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(appBitmap)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
                val circularBitmap = getCircularBitmap(appBitmap)
                views.setImageViewBitmap(R.id.widget_app_logo, circularBitmap)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Set up the intent for the RemoteViewsService
        // URI'yi sabit tutarak listenin scroll pozisyonunun korunmasını sağlıyoruz.
        // İçerik değişimi (grafik vs) Service içindeki getItemId ve hasStableIds(false) ile yönetiliyor.
        val intent = Intent(context, WidgetRemoteViewsService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }
        views.setRemoteAdapter(R.id.widget_list, intent)

        // Tab Visibility and Clicks
        // Varsayılan olarak Bütçe seçili gelsin
        val selectedTab = prefs.getString(Constants.KEY_WIDGET_SELECTED_TAB, "budget") ?: "budget"
        
        // Eğer veritabanında araç varsa veya kullanıcı daha önce araç sekmesine bakmışsa sekmeleri göster
        // Not: Burada daha sağlam bir kontrol için araç sayısı kontrol edilebilir.
        val showTabs = prefs.getBoolean(Constants.KEY_WIDGET_SHOW_VEHICLES, true) 

        if (showTabs) {
            views.setViewVisibility(R.id.layout_widget_tabs, android.view.View.VISIBLE)
            
            // Tab Click Intents
            val budgetTabIntent = Intent(context, this.javaClass).apply {
                action = Constants.ACTION_WIDGET_CLICK
                putExtra("widget_action", "switch_tab")
                putExtra("tab", "budget")
                data = Uri.parse("tab://budget")
            }
            views.setOnClickPendingIntent(R.id.btn_tab_budget, PendingIntent.getBroadcast(
                context, 20, budgetTabIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            ))

            val vehicleTabIntent = Intent(context, this.javaClass).apply {
                action = Constants.ACTION_WIDGET_CLICK
                putExtra("widget_action", "switch_tab")
                putExtra("tab", "vehicle")
                data = Uri.parse("tab://vehicle")
            }
            views.setOnClickPendingIntent(R.id.btn_tab_vehicle, PendingIntent.getBroadcast(
                context, 21, vehicleTabIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            ))

            // Highlight Selected Tab
            if (selectedTab == "vehicle") {
                views.setInt(R.id.btn_tab_vehicle, "setBackgroundResource", R.drawable.bg_widget_button_selected)
                views.setTextColor(R.id.btn_tab_vehicle, Color.WHITE)
                views.setInt(R.id.btn_tab_budget, "setBackgroundResource", R.drawable.bg_widget_button)
                views.setTextColor(R.id.btn_tab_budget, Color.parseColor("#B3FFFFFF"))
            } else {
                views.setInt(R.id.btn_tab_budget, "setBackgroundResource", R.drawable.bg_widget_button_selected)
                views.setTextColor(R.id.btn_tab_budget, Color.WHITE)
                views.setInt(R.id.btn_tab_vehicle, "setBackgroundResource", R.drawable.bg_widget_button)
                views.setTextColor(R.id.btn_tab_vehicle, Color.parseColor("#B3FFFFFF"))
            }
        } else {
            views.setViewVisibility(R.id.layout_widget_tabs, android.view.View.GONE)
        }

        // Giriş yapılmışsa varsayılan boş mesajı ayarla
        val emptyMessage = if (selectedTab == "vehicle") "Kayıtlı araç veya hatırlatıcı bulunamadı" else "Yaklaşan ödeme yok"
        views.setTextViewText(R.id.widget_empty_view, emptyMessage)
        views.setEmptyView(R.id.widget_list, R.id.widget_empty_view)

        // Click template for list items - Using BROADCAST to handle internal widget actions
        val clickIntent = Intent(context, this.javaClass).apply {
            action = Constants.ACTION_WIDGET_CLICK
        }
        val clickPendingIntent = PendingIntent.getBroadcast(
            context, if (this is PaymentWidgetProviderLarge) 10 else 0, clickIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        views.setPendingIntentTemplate(R.id.widget_list, clickPendingIntent)

        // Header intent (Refresh Widget) - Tıklandığında widget'ı yenile
        val refreshIntent = Intent(context, this.javaClass).apply {
            action = Constants.ACTION_WIDGET_REFRESH
            putExtra("isManual", true)
        }
        val refreshPendingIntent = PendingIntent.getBroadcast(
            context, if (this is PaymentWidgetProviderLarge) 11 else 1, refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_app_header, refreshPendingIntent)

        // Set up shortcuts based on selected tab
        if (selectedTab == "vehicle") {
            // Vehicle Tab Shortcuts
            setupVehicleShortcuts(context, views)
        } else {
            // Budget Tab Shortcuts (Default)
            setupBudgetShortcuts(context, views)
        }

        views.setTextViewText(R.id.tv_widget_title, if (selectedTab == "vehicle") "Yakla\u015fan Hat\u0131rlat\u0131c\u0131lar" else "Yakla\u015fan \u00d6demeler")
        
        val currentTime = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        views.setTextViewText(R.id.tv_widget_last_update, "Son g\u00fcncelleme: $currentTime")

        views.setViewVisibility(R.id.widget_loading_layout, android.view.View.GONE)
        
        // Sadece açıkça istendiğinde (manuel yenileme veya ilk oluşturma gibi) listeyi en başa al
        if (shouldScrollToTop) {
            views.setScrollPosition(R.id.widget_list, 0)
        }

        appWidgetManager.updateAppWidget(appWidgetId, views)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        scheduleNextUpdate(context)
    }

    private fun scheduleNextUpdate(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
            val intent = Intent(context, this.javaClass).apply { 
                action = Constants.ACTION_WIDGET_REFRESH 
            }
            val pi = PendingIntent.getBroadcast(
                context, 
                if (this is PaymentWidgetProviderLarge) 43 else 42, 
                intent, 
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            
            // 30 dakikada bir güncelleme
            val interval = 30 * 60 * 1000L
            val triggerAt = System.currentTimeMillis() + interval
            
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExact(android.app.AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        try {
            val intent = Intent(context, this.javaClass).apply { action = Constants.ACTION_WIDGET_REFRESH }
            val pi = PendingIntent.getBroadcast(context, if (this is PaymentWidgetProviderLarge) 43 else 42, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val am = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
            am.cancel(pi)
            pi.cancel()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun setupBudgetShortcuts(context: Context, views: RemoteViews) {
        views.setImageViewResource(R.id.btn_widget_income, R.drawable.ic_income_trending)
        views.setImageViewResource(R.id.btn_widget_expense, R.drawable.ic_expense_trending)
        views.setImageViewResource(R.id.btn_widget_summary, R.drawable.ic_summary_modern)
        views.setImageViewResource(R.id.btn_widget_statistics, R.drawable.ic_compare_arrows)
        views.setImageViewResource(R.id.btn_widget_vault, R.drawable.ic_vault_modern)
        views.setImageViewResource(R.id.btn_widget_refresh, R.drawable.ic_history)
        views.setViewVisibility(R.id.btn_widget_refresh, android.view.View.VISIBLE)

        fun createPendingIntent(action: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply { 
                this.action = action 
                data = Uri.parse("budget://$action")
            }
            return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        views.setOnClickPendingIntent(R.id.btn_widget_income, createPendingIntent("com.my.butceyonetimi.ACTION_WIDGET_INCOME", 4))
        views.setOnClickPendingIntent(R.id.btn_widget_expense, createPendingIntent("com.my.butceyonetimi.ACTION_WIDGET_EXPENSE", 2))
        views.setOnClickPendingIntent(R.id.btn_widget_summary, createPendingIntent("com.my.butceyonetimi.ACTION_WIDGET_SUMMARY", 5))
        views.setOnClickPendingIntent(R.id.btn_widget_statistics, createPendingIntent("com.my.butceyonetimi.ACTION_WIDGET_STATISTICS", 6))
        views.setOnClickPendingIntent(R.id.btn_widget_vault, createPendingIntent("com.my.butceyonetimi.ACTION_WIDGET_VAULT", 7))
        views.setOnClickPendingIntent(R.id.btn_widget_refresh, createPendingIntent("com.my.butceyonetimi.ACTION_WIDGET_HISTORY", 3))
    }

    private fun setupVehicleShortcuts(context: Context, views: RemoteViews) {
        // Icons from vehicle_bottom_nav_menu.xml
        views.setImageViewResource(R.id.btn_widget_income, R.drawable.ic_car_nav_modern)
        views.setImageViewResource(R.id.btn_widget_expense, R.drawable.ic_restore_modern)
        views.setImageViewResource(R.id.btn_widget_summary, R.drawable.ic_expense_trending)
        views.setImageViewResource(R.id.btn_widget_statistics, R.drawable.ic_summary_modern)
        views.setImageViewResource(R.id.btn_widget_vault, R.drawable.ic_upcoming)
        views.setViewVisibility(R.id.btn_widget_refresh, android.view.View.GONE) // Vehicle only has 5 items

        fun createVehicleIntent(destId: Int, requestCode: Int): PendingIntent {
            val intent = Intent(context, VehicleActivity::class.java).apply {
                action = "com.my.butceyonetimi.ACTION_VEHICLE_NAVIGATE_$destId"
                data = Uri.parse("vehicle://$destId")
                putExtra("NAVIGATE_TO", destId)
            }
            return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        // Mapping to R.id values in vehicle_bottom_nav_menu.xml
        views.setOnClickPendingIntent(R.id.btn_widget_income, createVehicleIntent(R.id.vehicleHomeFragment, 101))
        views.setOnClickPendingIntent(R.id.btn_widget_expense, createVehicleIntent(R.id.vehicleMaintenanceFragment, 102))
        views.setOnClickPendingIntent(R.id.btn_widget_summary, createVehicleIntent(R.id.vehicleExpenseFragment, 103))
        views.setOnClickPendingIntent(R.id.btn_widget_statistics, createVehicleIntent(R.id.vehicleSummaryFragment, 104))
        views.setOnClickPendingIntent(R.id.btn_widget_vault, createVehicleIntent(R.id.vehicleServiceFragment, 105))
    }

    private fun getCircularBitmap(bitmap: Bitmap): Bitmap {
        val size = Math.min(bitmap.width, bitmap.height)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        val paint = Paint()
        paint.isAntiAlias = true
        paint.color = -0x1000000

        val rect = Rect(0, 0, size, size)
        
        // Resmi ortalamak için
        val dx = (bitmap.width - size) / 2
        val dy = (bitmap.height - size) / 2
        val srcRect = Rect(dx, dy, dx + size, dy + size)

        canvas.drawARGB(0, 0, 0, 0)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(bitmap, srcRect, rect, paint)

        return output
    }

    companion object {
        fun refreshWidget(context: Context) {
            // Tek bir implicit broadcast ile hem küçük hem büyük widget'ı yenile
            val intent = Intent(Constants.ACTION_WIDGET_REFRESH).apply {
                setPackage(context.packageName)
            }
            context.sendBroadcast(intent)
        }
    }
}
