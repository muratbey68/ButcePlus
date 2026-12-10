package com.my.butceyonetimi

object Constants {
    const val PREFS_NAME = "zamanlayici_prefs"
    const val KEY_USER_NAME = "user_name"
    const val KEY_USER_PHOTO = "user_photo"
    const val KEY_HOUSEHOLD_ID = "household_id"
    const val KEY_LAST_SYNC_TIME = "last_sync_time"
    const val KEY_POST_RESET_INFO = "post_reset_info"
    const val KEY_THEME_TYPE = "theme_type"
    const val KEY_PREFERRED_DAY = "preferred_day"
    const val KEY_DEFAULT_CURRENCY = "default_currency"
    const val KEY_NOTIFIED_INVITATION_IDS = "notified_invitation_ids"
    const val KEY_FONT_SCALE = "font_scale"
    const val KEY_FIRST_LAUNCH_DONE = "first_launch_done"
    const val KEY_AUTO_VAULT_TRANSFER = "auto_vault_transfer"
    const val KEY_HIDE_NOTIFICATION_PERMISSION_DIALOG = "hide_notification_permission_dialog"
    const val KEY_HOUSEHOLD_AUTO_VAULT_ENABLED = "autoVaultEnabled"
    const val KEY_HOUSEHOLD_AUTO_VAULT_ENABLED_BY = "autoVaultEnabledBy"
    const val KEY_LAST_VOLUNTARY_LEAVE = "last_voluntary_leave_time"
    
    // Notification Prefs
    const val KEY_NOTIFY_NEW_EXPENSE = "notify_new_expense"
    const val KEY_NOTIFY_NEW_INCOME = "notify_new_income"
    const val KEY_NOTIFY_PAYMENT_PAID = "notify_payment_paid"
    const val KEY_NOTIFY_RECORD_DELETED = "notify_record_deleted"
    const val KEY_NOTIFY_RECORD_UPDATED = "notify_record_updated"

    const val KEY_VAULT_GOAL_AMOUNT = "vault_goal_amount"
    const val KEY_VAULT_GOAL_MONTHS = "vault_goal_months"
    const val KEY_VAULT_GOAL_START_DATE = "vault_goal_start_date"
    const val KEY_VAULT_AUTHORIZED_USERS = "vault_authorized_users"
    const val KEY_VAULT_AUTHORIZED_LOCAL = "vault_authorized_local"
    const val KEY_VAULT_VISIBILITY_PREFS = "vault_visibility_prefs"
    const val KEY_VEHICLE_AUTHORIZED_USERS = "vehicle_authorized_users"
    const val KEY_VEHICLE_AUTHORIZED_LOCAL = "vehicle_authorized_local"
    const val KEY_ENGAGEMENT_NOTIFICATIONS_ENABLED = "engagement_notifications_enabled"

    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"
    const val THEME_SYSTEM = "system"
    const val THEME_YELLOW_LIGHT = "yellow_light"
    const val THEME_YELLOW_DARK = "yellow_dark"
    
    const val ACTION_SHOW_INVITATION = "com.my.butceyonetimi.ACTION_SHOW_INVITATION"
    const val ACTION_SHOW_REMOVAL = "com.my.butceyonetimi.ACTION_SHOW_REMOVAL"
    const val ACTION_WIDGET_REFRESH = "com.my.butceyonetimi.ACTION_WIDGET_REFRESH"
    const val ACTION_WIDGET_CLICK = "com.my.butceyonetimi.ACTION_WIDGET_CLICK"
    const val ACTION_WIDGET_TOGGLE_CHART_TYPE = "com.my.butceyonetimi.ACTION_WIDGET_TOGGLE_CHART_TYPE"
    const val ACTION_WIDGET_TOGGLE_CHART_STYLE = "com.my.butceyonetimi.ACTION_WIDGET_TOGGLE_CHART_STYLE"
    const val ACTION_CATEGORY_DETAIL = "com.my.butceyonetimi.ACTION_CATEGORY_DETAIL"
    const val ACTION_WIDGET_STATISTICS = "com.my.butceyonetimi.ACTION_WIDGET_STATISTICS"
    const val ACTION_WIDGET_VAULT = "com.my.butceyonetimi.ACTION_WIDGET_VAULT"
    const val ACTION_WIDGET_SUMMARY = "com.my.butceyonetimi.ACTION_WIDGET_SUMMARY"
    const val ACTION_WIDGET_HISTORY = "com.my.butceyonetimi.ACTION_WIDGET_HISTORY"
    const val ACTION_WIDGET_INCOME = "com.my.butceyonetimi.ACTION_WIDGET_INCOME"
    const val ACTION_WIDGET_EXPENSE = "com.my.butceyonetimi.ACTION_WIDGET_EXPENSE"
    
    const val KEY_WIDGET_CHART_TYPE = "widget_chart_type" // "expense" or "income"
    const val KEY_WIDGET_CHART_STYLE = "widget_chart_style" // "pie" or "bar"
    const val KEY_WIDGET_SHOW_CHART = "widget_show_chart"
    const val KEY_WIDGET_SHOW_VEHICLES = "widget_show_vehicles"
    const val KEY_WIDGET_SELECTED_TAB = "widget_selected_tab" // "budget" or "vehicle"
    
    const val COLLECTION_USERS = "users"
    const val COLLECTION_HOUSEHOLDS = "households"
    const val COLLECTION_PAYMENTS = "payments"
    const val COLLECTION_VEHICLES = "vehicles"
    const val COLLECTION_MAINTENANCES = "maintenances"
    const val COLLECTION_VEHICLE_EXPENSES = "vehicle_expenses"
    const val COLLECTION_INVITATIONS = "invitations"
    
    const val CHANNEL_ID_UPDATES = "updates_channel"
    const val CHANNEL_NAME_UPDATES = "G\u00fcncellemeler"
    const val CHANNEL_ID_INVITATION = "invitation_channel"
    const val CHANNEL_NAME_INVITATION = "Davetler"
    
    const val NOTIFICATION_ID_INVITATION = 1001

    // Spinner/Adapter i\u00e7in List yap\u0131lar\u0131
    val INCOME_CATEGORIES_LIST = listOf("Maa\u015f", "Ek Gelir", "Kira", "Faiz", "Di\u011fer")
    val CATEGORIES_LIST = listOf("Kredi-Kredi Kartı", "Fatura", "Eğitim", "Kira-Aidat", "Diğer")
    val CURRENCIES_LIST = listOf("TRY", "USD", "EUR", "GBP")
    val SUBSCRIPTION_TYPES_LIST = listOf("Y\u0131ll\u0131k Abonelik", "Ayl\u0131k Abonelik", "Haftal\u0131k Abonelik")


    // Geriye dönük uyumluluk için Map yapıları
    val INCOME_CATEGORIES = INCOME_CATEGORIES_LIST.associateWith { it }
    val CATEGORIES = CATEGORIES_LIST.associateWith { it }
    val CURRENCIES = CURRENCIES_LIST.associateWith { it }
    val SUBSCRIPTION_TYPES = SUBSCRIPTION_TYPES_LIST.associateWith { it }
}
