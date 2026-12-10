package com.my.butceyonetimi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withContext
import java.util.UUID

class SyncManager(
    private val paymentDao: PaymentDao,
    private val incomeDao: IncomeDao,
    private val vaultDao: VaultDao,
    private val vehicleDao: VehicleDao,
    private val notificationDao: NotificationDao,
    private val context: Context
) {

    private val firestore by lazy { FirebaseFirestore.getInstance() }
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val themePrefs by lazy { context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE) }
    private val notificationHelper = NotificationHelper(context, notificationDao)

    // Internal background scope for auth-driven tasks and retries
    private val backgroundScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val _syncError = MutableSharedFlow<String>()
    val syncError: SharedFlow<String> = _syncError

    private val syncCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing

    private val _isOffline = MutableStateFlow(false)
    val isOffline: StateFlow<Boolean> = _isOffline

    private fun incrementSync() {
        if (syncCount.getAndIncrement() == 0) {
            _isSyncing.value = true
        }
    }

    private fun decrementSync() {
        if (syncCount.decrementAndGet() <= 0) {
            syncCount.set(0)
            _isSyncing.value = false
        }
    }

    private var userPaymentsListener: ListenerRegistration? = null
    private var householdPaymentsListener: ListenerRegistration? = null
    private var userIncomesListener: ListenerRegistration? = null
    private var householdIncomesListener: ListenerRegistration? = null
    private var userVaultListener: ListenerRegistration? = null
    private var householdVaultListener: ListenerRegistration? = null
    private var userVehiclesListener: ListenerRegistration? = null
    private var householdVehiclesListener: ListenerRegistration? = null
    private var userMaintenancesListener: ListenerRegistration? = null
    private var householdMaintenancesListener: ListenerRegistration? = null
    private var userVehicleExpensesListener: ListenerRegistration? = null
    private var householdVehicleExpensesListener: ListenerRegistration? = null
    private var userRemindersListener: ListenerRegistration? = null
    private var householdRemindersListener: ListenerRegistration? = null
    private var householdDocListener: ListenerRegistration? = null
    private var userDocListener: ListenerRegistration? = null

    private val _isVaultAuthorized = MutableStateFlow<Boolean>(
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).let { prefs ->
            val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            if (householdId == null) {
                true // Bireysel kullanım
            } else {
                // Son bilinen yetki durumunu al, varsayılan false (güvenli taraf)
                prefs.getBoolean(Constants.KEY_VAULT_AUTHORIZED_LOCAL, false)
            }
        }
    )
    val isVaultAuthorizedFlow: StateFlow<Boolean> = _isVaultAuthorized

    private val _isVehicleAuthorized = MutableStateFlow<Boolean>(
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).let { prefs ->
            val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            if (householdId == null) {
                true
            } else {
                prefs.getBoolean(Constants.KEY_VEHICLE_AUTHORIZED_LOCAL, false)
            }
        }
    )
    val isVehicleAuthorizedFlow: StateFlow<Boolean> = _isVehicleAuthorized

    @Volatile
    private var isSyncingEnabled = true

    fun launchNotice(block: suspend () -> Unit) {
        backgroundScope.launch {
            try {
                block()
            } catch (e: Exception) {
                AppLogger.e("SyncManager", "Notification launch failed", e)
            }
        }
    }

    init {
        observeNetworkConnectivity()
        // Listen for auth state changes so we can start sync/upload when a user signs in
        try {
            auth.addAuthStateListener { firebaseAuth ->
                val user = firebaseAuth.currentUser
                if (user != null) {
                    AppLogger.d("SyncManager", "Auth state: signed in as ${user.uid}. Starting sync and flushing pending ops.")
                    // Start realtime sync using an internal scope and flush pending local changes to cloud
                    backgroundScope.launch {
                        try {
                            // start real-time sync on an internal scope
                            startRealTimeSync(this)
                        } catch (e: Exception) { AppLogger.w("SyncManager", "startRealTimeSync (auth listener) failed", e) }

                        try {
                            uploadAllLocalToCloud()
                        } catch (e: Exception) { AppLogger.w("SyncManager", "uploadAllLocalToCloud (auth listener) failed", e) }

                        try {
                            processPendingDeletes()
                        } catch (e: Exception) { AppLogger.w("SyncManager", "processPendingDeletes failed", e) }
                    }
                } else {
                    AppLogger.d("SyncManager", "Auth state: signed out. Stopping realtime listeners.")
                    stopRealTimeSync()
                }
            }
        } catch (e: Exception) {
            AppLogger.w("SyncManager", "Could not register auth state listener", e)
        }
    }

    private fun observeNetworkConnectivity() {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val networkRequest = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        connectivityManager.registerNetworkCallback(networkRequest, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _isOffline.value = false
                backgroundScope.launch {
                    try {
                        processPendingDeletes()
                        uploadAllLocalToCloud()
                    } catch (e: Exception) {
                        AppLogger.e("SyncManager", "Network restored sync failed", e)
                    }
                }
            }

            override fun onLost(network: Network) {
                _isOffline.value = true
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                _isOffline.value = !hasInternet
            }
        })
        
        // Initial state
        val activeNetwork = connectivityManager.activeNetwork
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
        _isOffline.value = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true
    }

    fun getUserId(): String? {
        val uid = auth.currentUser?.uid
        if (uid != null) {
            context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString("logged_in_user_uid", uid).apply()
        }
        return uid
    }

    private fun recordLocalAction() {
        context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong("last_local_action_time", System.currentTimeMillis()).apply()
    }
    private fun getUserEmail(): String? = auth.currentUser?.email

    fun getHouseholdIdFromPrefs(): String? {
        return context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(Constants.KEY_HOUSEHOLD_ID, null)
    }

    private suspend fun resolveCurrentUserDisplayName(): String {
        val currentUser = auth.currentUser
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val savedName = prefs.getString(Constants.KEY_USER_NAME, null)
        val googleName = try {
            GoogleSignIn.getLastSignedInAccount(context)?.displayName
        } catch (_: Exception) {
            null
        }

        val cloudName = try {
            val uid = currentUser?.uid
            if (uid != null) {
                firestore.collection(Constants.COLLECTION_USERS).document(uid).get().await().getString("displayName")
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }

        return googleName
            ?: currentUser?.displayName
            ?: getUserEmail()?.substringBefore("@")
            ?: "Kullanıcı"
    }

    suspend fun getHouseholdId(): String? {
        val userId = getUserId() ?: return null
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        
        // 1. Önce her zaman yerel hafızaya bak (En hızlı yöntem)
        val localId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
        
        val lastVoluntaryLeave = prefs.getLong(Constants.KEY_LAST_VOLUNTARY_LEAVE, 0L)
        val now = System.currentTimeMillis()
        val isRecentlyLeft = (now - lastVoluntaryLeave < 15000)

        if (isRecentlyLeft && localId == null) {
            return null
        }

        // Eğer yerelde ID varsa, ağa gitmeden bunu döndür ki işlemler takılmasın
        if (!localId.isNullOrEmpty()) {
            return localId
        }

        // 2. Yerelde yoksa Firestore'dan zorla çekmeyi dene
        return try {
            AppLogger.d("SyncManager", "getHouseholdId: Local ID missing, fetching from Firestore for $userId")
            val userDoc = withTimeoutOrNull(5000) {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).get().await()
            }
            
            val cloudId = userDoc?.getString(Constants.KEY_HOUSEHOLD_ID)
            
            if (!cloudId.isNullOrEmpty()) {
                AppLogger.d("SyncManager", "getHouseholdId: Found cloudId: $cloudId, updating local.")
                prefs.edit().putString(Constants.KEY_HOUSEHOLD_ID, cloudId).apply()
                
                // KRİTİK: ID yeni bulunduysa dinleyicileri hemen başlat
                backgroundScope.launch { startRealTimeSync(this, cloudId) }
            }
            cloudId
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "getHouseholdId error", e)
            null
        }
    }

    suspend fun checkAndRestoreHousehold(context: Context) {
        getHouseholdId()
    }

    suspend fun updateCurrentUserProfile(force: Boolean = false) {
        val userId = getUserId() ?: return
        val user = auth.currentUser ?: return
        
        val email = getUserEmail() ?: return
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val settingsPrefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
        val editor = prefs.edit()

        val googleAccount = GoogleSignIn.getLastSignedInAccount(context)
        val finalName = googleAccount?.displayName ?: user.displayName ?: "Kullanıcı"
        var finalPhoto = googleAccount?.photoUrl?.toString() ?: user.photoUrl?.toString() ?: ""
        
        if (finalPhoto.contains("s96-c")) {
            finalPhoto = finalPhoto.replace("s96-c", "s400-c")
        }

        // OPTİMİZASYON: Profil verisi değişmediyse veya son 24 saat içinde güncellendiyse yazma işlemini atla
        val lastProfileSync = prefs.getLong("last_profile_sync_timestamp", 0L)
        val lastSavedName = prefs.getString("last_synced_display_name", "")
        val lastSavedPhoto = prefs.getString("last_synced_photo_url", "")
        val now = System.currentTimeMillis()

        if (!force && now - lastProfileSync < TimeUnit.HOURS.toMillis(24) &&
            finalName == lastSavedName && finalPhoto == lastSavedPhoto) {
            AppLogger.d("SyncManager", "Skipping profile sync - already up to date")
            return
        }
        
        try {
            user.reload().await()
            // Buluttan verileri kontrol et
            val userDoc = try { firestore.collection(Constants.COLLECTION_USERS).document(userId).get().await() } catch (e: Exception) { null }
            
            val cloudHouseholdId = userDoc?.getString(Constants.KEY_HOUSEHOLD_ID)
            val cloudPhoto = userDoc?.getString("photoUrl")
            val cloudName = userDoc?.getString("displayName")

            // Eğer Firebase Auth'ta yoksa ama bulutta varsa, buluttakini kullan (nadiren gerekir)
            val nameToSave = if (finalName == "Kullanıcı" && !cloudName.isNullOrEmpty()) cloudName else finalName
            val photoToSave = if (finalPhoto.isEmpty() && !cloudPhoto.isNullOrEmpty()) cloudPhoto else finalPhoto

            editor.putString(Constants.KEY_USER_NAME, nameToSave)
            if (photoToSave.isNotEmpty()) editor.putString(Constants.KEY_USER_PHOTO, photoToSave)
            
            if (cloudHouseholdId != null) {
                editor.putString(Constants.KEY_HOUSEHOLD_ID, cloudHouseholdId)
            } else {
                editor.remove(Constants.KEY_HOUSEHOLD_ID)
            }
            editor.apply()

            val userData = mutableMapOf<String, Any?>(
                "email" to email,
                "displayName" to nameToSave,
                "lastActive" to System.currentTimeMillis(),
                "photoUrl" to photoToSave
            )

            // Bütçe Günü Bilgisini Ekle (Yedekleme ve bireysel senkronizasyon için)
            if (settingsPrefs.contains(Constants.KEY_PREFERRED_DAY)) {
                userData[Constants.KEY_PREFERRED_DAY] = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
            }
            
            // Kasa Hedef Bilgilerini Ekle
            val goalAmount = prefs.getFloat(Constants.KEY_VAULT_GOAL_AMOUNT, 0f)
            val goalMonths = prefs.getInt(Constants.KEY_VAULT_GOAL_MONTHS, 0)
            val goalStart = prefs.getLong(Constants.KEY_VAULT_GOAL_START_DATE, 0L)
            val hasLocalVaultGoal = prefs.contains(Constants.KEY_VAULT_GOAL_AMOUNT) ||
                prefs.contains(Constants.KEY_VAULT_GOAL_MONTHS) ||
                prefs.contains(Constants.KEY_VAULT_GOAL_START_DATE)

            if (goalAmount > 0) {
                userData[Constants.KEY_VAULT_GOAL_AMOUNT] = goalAmount
                userData[Constants.KEY_VAULT_GOAL_MONTHS] = goalMonths
                userData[Constants.KEY_VAULT_GOAL_START_DATE] = goalStart
            } else if (hasLocalVaultGoal) {
                // Yerelde kullanıcı tarafından temizlendiği netse buluttan da kaldır.
                // Taze kurulum/boş önbellek durumunda buluttaki hedefi yanlışlıkla silmeyiz.
                userData[Constants.KEY_VAULT_GOAL_AMOUNT] = FieldValue.delete()
                userData[Constants.KEY_VAULT_GOAL_MONTHS] = FieldValue.delete()
                userData[Constants.KEY_VAULT_GOAL_START_DATE] = FieldValue.delete()
            }

            val visibilityPrefs = prefs.getStringSet(Constants.KEY_VAULT_VISIBILITY_PREFS, null)
            if (visibilityPrefs != null) {
                userData[Constants.KEY_VAULT_VISIBILITY_PREFS] = visibilityPrefs.toList()
            }

            // Widget Ayarlarını Ekle
            if (prefs.contains(Constants.KEY_WIDGET_SHOW_VEHICLES)) {
                userData[Constants.KEY_WIDGET_SHOW_VEHICLES] = prefs.getBoolean(Constants.KEY_WIDGET_SHOW_VEHICLES, false)
            }
            if (prefs.contains(Constants.KEY_WIDGET_SHOW_CHART)) {
                userData[Constants.KEY_WIDGET_SHOW_CHART] = prefs.getBoolean(Constants.KEY_WIDGET_SHOW_CHART, true)
            }

            // Bildirim Ayarlarını Ekle
            val householdId = cloudHouseholdId ?: prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            val prefPrefix = "notif_${householdId ?: "default"}_"
            val notificationPrefKeys = listOf(
                Constants.KEY_NOTIFY_NEW_EXPENSE,
                Constants.KEY_NOTIFY_NEW_INCOME,
                Constants.KEY_NOTIFY_PAYMENT_PAID,
                Constants.KEY_NOTIFY_RECORD_UPDATED,
                Constants.KEY_NOTIFY_RECORD_DELETED
            )
            val notificationSettings = mutableMapOf<String, Any>()
            notificationPrefKeys.forEach { key ->
                val fullKey = prefPrefix + key
                if (prefs.contains(fullKey)) {
                    notificationSettings[key] = prefs.getBoolean(fullKey, true)
                }
            }
            if (notificationSettings.isNotEmpty()) {
                userData["notificationSettings"] = notificationSettings
            }
            
            if (cloudHouseholdId != null) {
                userData[Constants.KEY_HOUSEHOLD_ID] = cloudHouseholdId
            }

            firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .set(userData, SetOptions.merge())
                .await()

            // Kullanıcı bir gruptaysa, profilini household içinde de güncel tut.
            // Bu sayede rules nedeniyle users/{uid} okunamadığında bile üye listesi doğru görünür.
            if (!cloudHouseholdId.isNullOrBlank()) {
                try {
                    val hDocRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(cloudHouseholdId)
                    val hDoc = hDocRef.get().await()
                    
                    // Kasa Hedefini Household'dan Al (Eğer yerelde yoksa)
                    if (goalAmount <= 0 && !hasLocalVaultGoal) {
                        val hGoalAmount = hDoc.getDouble(Constants.KEY_VAULT_GOAL_AMOUNT)?.toFloat() ?: 0f
                        val hGoalMonths = hDoc.getLong(Constants.KEY_VAULT_GOAL_MONTHS)?.toInt() ?: 0
                        val hGoalStart = hDoc.getLong(Constants.KEY_VAULT_GOAL_START_DATE) ?: 0L
                        
                        if (hGoalAmount > 0) {
                            editor.putFloat(Constants.KEY_VAULT_GOAL_AMOUNT, hGoalAmount)
                            editor.putInt(Constants.KEY_VAULT_GOAL_MONTHS, hGoalMonths)
                            editor.putLong(Constants.KEY_VAULT_GOAL_START_DATE, hGoalStart)
                        } else {
                            editor.remove(Constants.KEY_VAULT_GOAL_AMOUNT)
                            editor.remove(Constants.KEY_VAULT_GOAL_MONTHS)
                            editor.remove(Constants.KEY_VAULT_GOAL_START_DATE)
                        }
                        editor.apply()
                    }

                    val isAdmin = try {
                        val admins = (hDoc.get("admins") as? List<*>)?.mapNotNull { it?.toString() }
                            ?: listOfNotNull(hDoc.getString("admin"))
                        userId in admins
                    } catch (_: Exception) {
                        false
                    }

                    val memberProfile: MutableMap<String, Any?> = mutableMapOf(
                        "uid" to userId,
                        "email" to email,
                        "displayName" to nameToSave,
                        "photoUrl" to photoToSave,
                        "isAdmin" to isAdmin,
                        "updatedAt" to System.currentTimeMillis()
                    )

                    // Admin ise bütçe gününü household ana dokümanına da yaz
                    if (isAdmin && settingsPrefs.contains(Constants.KEY_PREFERRED_DAY)) {
                        val preferredDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
                        hDocRef.update(Constants.KEY_PREFERRED_DAY, preferredDay).await()
                    }

                    // Bildirim tercihlerini profile ekle
                    val memberNotificationSettings = mutableMapOf<String, Any>()
                    notificationPrefKeys.forEach { key ->
                        val fullKey = prefPrefix + key
                        if (prefs.contains(fullKey)) {
                            memberNotificationSettings[key] = prefs.getBoolean(fullKey, true)
                        }
                    }
                    if (memberNotificationSettings.isNotEmpty()) {
                        memberProfile["notificationSettings"] = memberNotificationSettings
                    }

                    hDocRef.update("memberProfiles.$userId", memberProfile).await()
                    
                    // Yerel önbelleğe isAdmin bilgisini kaydet (offline/kurallarda hızlı geri dönüş için)
                    try {
                        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                        if (!cloudHouseholdId.isNullOrBlank()) prefs.edit().putBoolean("is_admin_for_${cloudHouseholdId}", isAdmin).apply()
                    } catch (_: Exception) {}

                    if (isAdmin) {
                        try {
                            hDocRef.update(
                                mapOf(
                                    "adminDisplayName" to nameToSave,
                                    "adminEmail" to email
                                )
                            ).await()
                        } catch (_: Exception) {}
                    }
                    try {
                        hDocRef.collection("members").document(userId)
                            .set(memberProfile, SetOptions.merge()).await()
                    } catch (_: Exception) {}
                    try {
                        hDocRef.update("memberUids", FieldValue.arrayUnion(userId)).await()
                    } catch (_: Exception) {}
                    
                    // Başarılı güncelleme sonrası cache bilgilerini kaydet
                    editor.putLong("last_profile_sync_timestamp", now)
                    editor.putString("last_synced_display_name", nameToSave)
                    editor.putString("last_synced_photo_url", photoToSave ?: "")
                    editor.apply()
                } catch (householdProfileError: Exception) {
                    AppLogger.w("SyncManager", "Household member profile güncellenemedi", householdProfileError)
                }
            }
                
        } catch (e: Exception) { AppLogger.e("SyncManager", "Error syncing profile", e) }
    }

    fun startRealTimeSync(scope: CoroutineScope, explicitHouseholdId: String? = null) {
        if (isOffline.value) {
            AppLogger.d("SyncManager", "Skipping sync start - device is offline")
            return
        }
        val userId = getUserId() ?: return
        isSyncingEnabled = true
        AppLogger.d("SyncManager", "Starting real-time sync for user: $userId, explicitHouseholdId: $explicitHouseholdId")

        // FCM Subscription
        val householdIdForFCM = explicitHouseholdId ?: context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(Constants.KEY_HOUSEHOLD_ID, null)
        if (householdIdForFCM != null) {
            FirebaseMessaging.getInstance().subscribeToTopic("household_$householdIdForFCM")
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) AppLogger.d("SyncManager", "FCM: Subscribed to topic household_$householdIdForFCM")
                    else AppLogger.w("SyncManager", "FCM: Subscription failed", task.exception)
                }
        }
        
        // 1. Kullanıcı Dokümanını Dinle (Grup değişimlerini anında yakalamak için)
        userDocListener?.remove()
        userDocListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .addSnapshotListener { snapshot, e ->
                if (e != null || snapshot == null) return@addSnapshotListener
                val newCloudId = snapshot.getString(Constants.KEY_HOUSEHOLD_ID)
                val currentLocalId = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(Constants.KEY_HOUSEHOLD_ID, null)
                
                // Cloud'dan bildirim ayarlarını al
                val cloudNotifSettings = snapshot.get("notificationSettings") as? Map<String, Any>
                if (cloudNotifSettings != null) {
                    val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                    val prefix = "notif_${newCloudId ?: currentLocalId ?: "default"}_"
                    val editor = prefs.edit()
                    var changed = false
                    cloudNotifSettings.forEach { (key, value) ->
                        if (value is Boolean) {
                            val current = prefs.getBoolean(prefix + key, if (key == Constants.KEY_NOTIFY_PAYMENT_PAID) true else false)
                            if (current != value) {
                                editor.putBoolean(prefix + key, value)
                                changed = true
                            }
                        }
                    }
                    if (changed) editor.apply()
                }

                if (newCloudId != currentLocalId) {
                    AppLogger.d("SyncManager", "Household change detected in UserDoc: $currentLocalId -> $newCloudId")
                    context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putString(Constants.KEY_HOUSEHOLD_ID, newCloudId).apply()
                    // Dinleyicileri yeni ID ile baştan başlat
                    startRealTimeSync(scope, newCloudId)
                }

                // Bireysel modda ise bütçe gününü kullanıcı dokümanından al (yedek geri yükleme)
                if (newCloudId == null) {
                    val cloudPreferredDay = snapshot.getLong(Constants.KEY_PREFERRED_DAY)?.toInt()
                    if (cloudPreferredDay != null) {
                        val settingsPrefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
                        val localDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
                        if (localDay != cloudPreferredDay) {
                            settingsPrefs.edit().putInt(Constants.KEY_PREFERRED_DAY, cloudPreferredDay).apply()
                        }
                    }
                }
            }

        // 2. Kişisel Koleksiyonları Dinle
        userPaymentsListener?.remove()
        userPaymentsListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .collection(Constants.COLLECTION_PAYMENTS)
            .addSnapshotListener { snapshot, e ->
                if (!isSyncingEnabled || e != null || snapshot == null) {
                    if (e != null) AppLogger.e("SyncManager", "User payments listener error", e)
                    return@addSnapshotListener
                }
                scope.launch(Dispatchers.IO) { processSnapshotChanges(snapshot) }
            }
        // ... (diğer kişisel dinleyiciler mevcut)

        userIncomesListener?.remove()
        userIncomesListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .collection("incomes")
            .addSnapshotListener { snapshot, e ->
                if (!isSyncingEnabled || e != null || snapshot == null) {
                    if (e != null) AppLogger.e("SyncManager", "User incomes listener error", e)
                    return@addSnapshotListener
                }
                scope.launch(Dispatchers.IO) { processIncomeSnapshotChanges(snapshot) }
            }

        userVaultListener?.remove()
        userVaultListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .collection("vault_items")
            .addSnapshotListener { snapshot, e ->
                if (!isSyncingEnabled || e != null || snapshot == null) {
                    if (e != null) AppLogger.e("SyncManager", "User vault listener error", e)
                    return@addSnapshotListener
                }
                scope.launch(Dispatchers.IO) { processVaultSnapshotChanges(snapshot) }
            }

        userVehiclesListener?.remove()
        userVehiclesListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .collection(Constants.COLLECTION_VEHICLES)
            .addSnapshotListener { snapshot, e ->
                if (!isSyncingEnabled || e != null || snapshot == null) {
                    if (e != null) AppLogger.e("SyncManager", "User vehicles listener error", e)
                    return@addSnapshotListener
                }
                scope.launch(Dispatchers.IO) { processVehicleSnapshotChanges(snapshot) }
            }

        userMaintenancesListener?.remove()
        userMaintenancesListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .collection(Constants.COLLECTION_MAINTENANCES)
            .addSnapshotListener { snapshot, e ->
                if (!isSyncingEnabled || e != null || snapshot == null) return@addSnapshotListener
                scope.launch(Dispatchers.IO) { processMaintenanceSnapshotChanges(snapshot) }
            }

        userVehicleExpensesListener?.remove()
        userVehicleExpensesListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .collection(Constants.COLLECTION_VEHICLE_EXPENSES)
            .addSnapshotListener { snapshot, e ->
                if (!isSyncingEnabled || e != null || snapshot == null) return@addSnapshotListener
                scope.launch(Dispatchers.IO) { processVehicleExpenseSnapshotChanges(snapshot) }
            }

        userRemindersListener?.remove()
        userRemindersListener = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            .collection("vehicle_services")
            .addSnapshotListener { snapshot, e ->
                if (!isSyncingEnabled || e != null || snapshot == null) return@addSnapshotListener
                scope.launch(Dispatchers.IO) { processReminderSnapshotChanges(snapshot) }
            }

        householdPaymentsListener?.remove()
        householdPaymentsListener = null
        householdIncomesListener?.remove()
        householdIncomesListener = null
        householdVaultListener?.remove()
        householdVaultListener = null

        scope.launch {
            val hId = if (explicitHouseholdId != null || (context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).contains(Constants.KEY_HOUSEHOLD_ID) && explicitHouseholdId == null)) {
                explicitHouseholdId ?: context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).getString(Constants.KEY_HOUSEHOLD_ID, null)
            } else {
                getHouseholdId()
            }

            AppLogger.d("SyncManager", "Resolved householdId for sync: $hId")

            if (hId != null) {
                AppLogger.d("SyncManager", "Starting household sync for: $hId")
                householdPaymentsListener?.remove()
                householdPaymentsListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .collection(Constants.COLLECTION_PAYMENTS)
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) {
                            if (e != null) AppLogger.e("SyncManager", "Household payments listener error for $hId", e)
                            return@addSnapshotListener
                        }
                        AppLogger.d("SyncManager", "Household payments snapshot received for $hId: ${snapshot.size()} docs")
                        scope.launch(Dispatchers.IO) { processSnapshotChanges(snapshot, hId, true) }
                    }

                householdIncomesListener?.remove()
                householdIncomesListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .collection("incomes")
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) {
                            if (e != null) AppLogger.e("SyncManager", "Household incomes listener error for $hId", e)
                            return@addSnapshotListener
                        }
                        scope.launch(Dispatchers.IO) { processIncomeSnapshotChanges(snapshot, hId, true) }
                    }

                householdVaultListener?.remove()
                householdVaultListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .collection("vault_items")
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) {
                            if (e != null) AppLogger.e("SyncManager", "Household vault listener error for $hId", e)
                            return@addSnapshotListener
                        }
                        scope.launch(Dispatchers.IO) { processVaultSnapshotChanges(snapshot, hId, true) }
                    }

                householdVehiclesListener?.remove()
                householdVehiclesListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .collection(Constants.COLLECTION_VEHICLES)
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) {
                            if (e != null) AppLogger.e("SyncManager", "Household vehicles listener error for $hId", e)
                            return@addSnapshotListener
                        }
                        scope.launch(Dispatchers.IO) { processVehicleSnapshotChanges(snapshot, hId, true) }
                    }

                householdMaintenancesListener?.remove()
                householdMaintenancesListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .collection(Constants.COLLECTION_MAINTENANCES)
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) return@addSnapshotListener
                        scope.launch(Dispatchers.IO) { processMaintenanceSnapshotChanges(snapshot, hId, true) }
                    }

                householdVehicleExpensesListener?.remove()
                householdVehicleExpensesListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .collection(Constants.COLLECTION_VEHICLE_EXPENSES)
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) return@addSnapshotListener
                        scope.launch(Dispatchers.IO) { processVehicleExpenseSnapshotChanges(snapshot, hId, true) }
                    }

                householdRemindersListener?.remove()
                householdRemindersListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .collection("vehicle_services")
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) return@addSnapshotListener
                        scope.launch(Dispatchers.IO) { processReminderSnapshotChanges(snapshot, hId, true) }
                    }

                householdDocListener?.remove()
                householdDocListener = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                    .addSnapshotListener { snapshot, e ->
                        if (!isSyncingEnabled || e != null || snapshot == null) {
                            if (e != null) AppLogger.e("SyncManager", "Household doc listener error for $hId", e)
                            return@addSnapshotListener
                        }

                        val userId = getUserId() ?: return@addSnapshotListener
                        val authorizedUsers = snapshot.get(Constants.KEY_VAULT_AUTHORIZED_USERS) as? List<String>
                        val admins = (snapshot.get("admins") as? List<*>)?.mapNotNull { it?.toString() }
                            ?: listOfNotNull(snapshot.getString("admin"))

                        val isAuthorized = if (authorizedUsers == null) {
                            userId in admins
                        } else {
                            authorizedUsers.contains(userId)
                        }
                        _isVaultAuthorized.value = isAuthorized

                        val sharedPrefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

                        // Yerel yetki durumunu kaydet (Uygulama açılışında gecikmesiz bloklama için)
                        sharedPrefs.edit().putBoolean(Constants.KEY_VAULT_AUTHORIZED_LOCAL, isAuthorized).apply()

                        // Araç Yönetimi Yetki Kontrolü
                        val vehicleAuthorizedUsers = snapshot.get(Constants.KEY_VEHICLE_AUTHORIZED_USERS) as? List<String>
                        val isVehicleAuthorized = if (vehicleAuthorizedUsers == null) {
                            userId in admins
                        } else {
                            vehicleAuthorizedUsers.contains(userId)
                        }
                        _isVehicleAuthorized.value = isVehicleAuthorized
                        sharedPrefs.edit().putBoolean(Constants.KEY_VEHICLE_AUTHORIZED_LOCAL, isVehicleAuthorized).apply()

                        // Kasa Hedef Bilgilerini Household Dokümanından Al
                        val hGoalAmount = snapshot.getDouble(Constants.KEY_VAULT_GOAL_AMOUNT)?.toFloat() ?: 0f
                        val hGoalMonths = snapshot.getLong(Constants.KEY_VAULT_GOAL_MONTHS)?.toInt() ?: 0
                        val hGoalStart = snapshot.getLong(Constants.KEY_VAULT_GOAL_START_DATE) ?: 0L

                        // Bütçe Günü (Preferred Day) Senkronizasyonu
                        val cloudPreferredDay = snapshot.getLong(Constants.KEY_PREFERRED_DAY)?.toInt()
                        if (cloudPreferredDay != null) {
                            val settingsPrefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
                            val localDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
                            if (localDay != cloudPreferredDay) {
                                settingsPrefs.edit().putInt(Constants.KEY_PREFERRED_DAY, cloudPreferredDay).apply()
                            }
                        }

                        val editor = sharedPrefs.edit()

                        if (hGoalAmount > 0) {
                            editor.putFloat(Constants.KEY_VAULT_GOAL_AMOUNT, hGoalAmount)
                            editor.putInt(Constants.KEY_VAULT_GOAL_MONTHS, hGoalMonths)
                            editor.putLong(Constants.KEY_VAULT_GOAL_START_DATE, hGoalStart)
                        } else {
                            editor.remove(Constants.KEY_VAULT_GOAL_AMOUNT)
                            editor.remove(Constants.KEY_VAULT_GOAL_MONTHS)
                            editor.remove(Constants.KEY_VAULT_GOAL_START_DATE)
                        }
                        editor.apply()
                    }
            } else {
                // Household yoksa bireysel kullanım, her zaman yetkili
                _isVaultAuthorized.value = true
                _isVehicleAuthorized.value = true
            }
        }
    }

    fun stopRealTimeSync() {
        isSyncingEnabled = false
        userDocListener?.remove()
        userPaymentsListener?.remove()
        householdPaymentsListener?.remove()
        userIncomesListener?.remove()
        householdIncomesListener?.remove()
        userVaultListener?.remove()
        householdVaultListener?.remove()
        userVehiclesListener?.remove()
        householdVehiclesListener?.remove()
        userMaintenancesListener?.remove()
        householdMaintenancesListener?.remove()
        userVehicleExpensesListener?.remove()
        householdVehicleExpensesListener?.remove()
        userRemindersListener?.remove()
        householdRemindersListener?.remove()
        householdDocListener?.remove()
    }

    private suspend fun processSnapshotChanges(
        snapshot: QuerySnapshot,
        householdId: String? = null,
        isHousehold: Boolean = false
    ) {
        if (!isSyncingEnabled) return
        val userId = getUserId() ?: return
        withContext(Dispatchers.IO) {
            for (change in snapshot.documentChanges) {
                val rawPayment = parseDocument(change.document) ?: continue
                val payment = if (isHousehold) {
                    rawPayment.copy(
                        isShared = true,
                        householdId = householdId ?: rawPayment.householdId
                    )
                } else {
                    rawPayment
                }
                when (change.type) {
                    com.google.firebase.firestore.DocumentChange.Type.ADDED,
                    com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                        val existing = paymentDao.getPaymentByRemoteId(payment.remoteId)

                        // Eğer yerelde silinmişse, buluttan gelen güncellemeyi yoksay.
                        // ANCAK: Buluttan gelen veri "ödendi" (completionDate != null) bilgisini içeriyorsa güncellenmesine izin ver.
                        if (existing != null && existing.isDeleted && payment.completionDate == null) {
                            AppLogger.d("SyncManager", "Koruma: ${payment.remoteId} yerelde silinmiş, bulut verisi (ödenmemiş) yoksayıldı.")
                            continue
                        }

                        var paymentToUpdate = payment

                        if (existing != null) {
                            val localUpdatedAt = existing.updatedAt ?: 0L
                            val cloudUpdatedAt = payment.updatedAt ?: 0L

                            // --- Conflict Resolution Logic --- 
                            // Priority 1: Local deletion must persist unless cloud has completionDate (is paid)
                            if (existing.isDeleted && !payment.isDeleted) {
                                if (payment.completionDate != null) {
                                    AppLogger.d("SyncManager", "Conflict: Local payment ${payment.remoteId} is deleted, but cloud is PAID. Accepting cloud state.")
                                } else if (localUpdatedAt >= cloudUpdatedAt) {
                                    AppLogger.w("SyncManager", "Conflict: Local payment ${payment.remoteId} is deleted but cloud is not. Re-syncing local deleted state to cloud.")
                                    syncLocalToCloud(existing) 
                                    continue // Skip further local processing for this snapshot change
                                } else {
                                    // Cloud is newer and not deleted, accept cloud state but log warning
                                    AppLogger.w("SyncManager", "Conflict: Local payment ${payment.remoteId} is deleted, but cloud (newer) is not. Accepting cloud state.")
                                    // Fall through to general update path, paymentToUpdate remains as cloud's non-deleted state
                                }
                            }
                            
                            // Priority 2: Cloud deletion must be applied locally
                            if (!existing.isDeleted && payment.isDeleted) {
                                AppLogger.d("SyncManager", "Applying cloud deletion for ${payment.remoteId}.")
                                paymentToUpdate = payment.copy(id = existing.id) // Ensure local ID is used
                            }
                            // Priority 3: General timestamp-based conflict resolution
                            else if (localUpdatedAt > cloudUpdatedAt) {
                                AppLogger.d("SyncManager", "Skipping payment update: Local data is newer or cloud metadata missing. Local: $localUpdatedAt, Cloud: $cloudUpdatedAt, ID: ${payment.remoteId}")
                                continue
                            }
                            // Priority 4: Same timestamp, same content -> skip to avoid unnecessary DB ops and notification re-scheduling
                            else if (localUpdatedAt == cloudUpdatedAt && cloudUpdatedAt != 0L && existing.isSameContent(payment)) {
                                AppLogger.d("SyncManager", "Skipping payment update: Same content, same timestamp. ID: ${payment.remoteId}")
                                continue
                            }
                            
                            // If we reached here, it means we either accepted a cloud deletion, or the cloud version is newer/equal and not a deletion conflict
                            paymentToUpdate = payment.copy(id = existing.id) // Ensure local ID is used for update
                        }

                        val idToUse: Int
                        if (existing == null) {
                            idToUse = paymentDao.insert(paymentToUpdate).toInt()
                        } else {
                            idToUse = existing.id
                            paymentDao.update(paymentToUpdate)
                        }
                        
                        // Silinen kayıtları yönet
                        if (paymentToUpdate.isDeleted) {
                            backgroundScope.launch(Dispatchers.IO) { deleteFromCloud(paymentToUpdate.remoteId) }
                        }
                        
                        // Bildirim mekanizması (Tercihlere bağlı)
                        val hId = themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                        val prefPrefix = "notif_${hId ?: "default"}_"
                        
                        // Kendi yaptığımız işlemler için bildirim gönderme
                        val isByMe = paymentToUpdate.updatedBy == userId || (paymentToUpdate.updatedBy == null && paymentToUpdate.createdBy == userId)

                        if (!isByMe) {
                            // SyncManager içindeki basit bildirimleri kaldırdık. 
                            // Artık sadece SharedViewModel üzerinden detaylı bildirimler gelecek.
                        }
                        if (paymentToUpdate.isActive && !paymentToUpdate.isDeleted && paymentToUpdate.completionDate == null && paymentToUpdate.paymentDate > System.currentTimeMillis()) { 
                            notificationHelper.scheduleNotification(paymentToUpdate.copy(id = idToUse)) 
                        } else if (!paymentToUpdate.isActive || paymentToUpdate.isDeleted || paymentToUpdate.completionDate != null) {
                            notificationHelper.cancelNotification(paymentToUpdate.copy(id = idToUse)) 
                        }
                        PaymentWidgetProvider.refreshWidget(context)
                    }
                    com.google.firebase.firestore.DocumentChange.Type.REMOVED -> {
                        val existing = paymentDao.getPaymentByRemoteId(payment.remoteId)
                        if (existing != null) {
                            // Çapraz Kontrol: Kayıt silinmemiş, sadece koleksiyon değiştirmiş olabilir
                            if (isHousehold) {
                                if (existing.householdId != householdId) continue // Başka bir gruba veya kişisele taşınmış
                            } else {
                                if (existing.householdId != null) continue // Kişiselden gruba taşınmış
                            }

                            if (existing.isShared == isHousehold) {
                                notificationHelper.cancelNotification(existing)
                                // FİX: REMOVED olayında kaydı fiziksel olarak sil.
                                // Bu, diğer cihazlarda da "Geçmiş" listesinden temizlenmesini sağlar.
                                AppLogger.d("SyncManager", "REMOVED: Deleting payment ${existing.remoteId} physically.")
                                paymentDao.deleteById(existing.id)
                                PaymentWidgetProvider.refreshWidget(context)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun processIncomeSnapshotChanges(
        snapshot: QuerySnapshot,
        householdId: String? = null,
        isHousehold: Boolean = false
    ) {
        if (!isSyncingEnabled) return
        withContext(Dispatchers.IO) {
            for (change in snapshot.documentChanges) {
                val rawIncome = parseIncomeDocument(change.document) ?: continue
                val income = if (isHousehold) {
                    rawIncome.copy(
                        isShared = true,
                        householdId = householdId ?: rawIncome.householdId
                    )
                } else {
                    rawIncome
                }
                when (change.type) {
                    com.google.firebase.firestore.DocumentChange.Type.ADDED,
                    com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                        val existing = incomeDao.getIncomeByRemoteId(income.remoteId)

                        // Çatışma çözümü: Buluttaki veri yereldekinden eskiyse güncelleme yapma
                        if (existing != null) {
                            val localUpdatedAt = existing.updatedAt ?: 0L
                            val cloudUpdatedAt = income.updatedAt ?: 0L

                            // Yerelde silinmişse bulut verisini yoksay (Koruma)
                            if (existing.isDeleted && !income.isDeleted) {
                                if (localUpdatedAt >= cloudUpdatedAt) {
                                    AppLogger.w("SyncManager", "Conflict: Local income ${income.remoteId} is deleted but cloud is not. Re-syncing local deleted state to cloud.")
                                    syncIncomeToCloud(existing)
                                    continue
                                }
                            }

                            if (localUpdatedAt > cloudUpdatedAt) {
                                AppLogger.d("SyncManager", "Skipping income update: Local data is newer. Local: $localUpdatedAt, Cloud: $cloudUpdatedAt, ID: ${income.remoteId}")
                                continue
                            }
                        }

                        if (existing == null) {
                            incomeDao.insert(income)
                        } else {
                            incomeDao.update(income.copy(id = existing.id))
                        }

                        if (income.isDeleted) {
                            backgroundScope.launch(Dispatchers.IO) { deleteIncomeFromCloud(income.remoteId) }
                        }

                        // Bildirim mekanizması (Tercihlere bağlı)
                        val hId = themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                        val prefPrefix = "notif_${hId ?: "default"}_"
                        
                        val currentUserId = getUserId()
                        val isByMe = income.updatedBy == currentUserId || (income.updatedBy == null && income.createdBy == currentUserId)

                        if (!isByMe) {
                            // Basit bildirimleri kaldırdık.
                        }

                        // Gelir güncellendiğinde widget'ı yenile
                        PaymentWidgetProvider.refreshWidget(context)
                    }
                    com.google.firebase.firestore.DocumentChange.Type.REMOVED -> {
                        val existing = incomeDao.getIncomeByRemoteId(income.remoteId)
                        if (existing != null) {
                            // Çapraz Kontrol: Kayıt silinmemiş, sadece koleksiyon değiştirmiş olabilir
                            if (isHousehold) {
                                if (existing.householdId != householdId) continue
                            } else {
                                if (existing.householdId != null) continue
                            }
                            
                            if (existing.isShared == isHousehold) {
                                // FİX: REMOVED olayında kaydı fiziksel olarak sil.
                                AppLogger.d("SyncManager", "REMOVED: Deleting income ${existing.remoteId} physically.")
                                incomeDao.deleteById(existing.id)
                                PaymentWidgetProvider.refreshWidget(context)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun parseDocument(doc: DocumentSnapshot): Payment? {
        val data = doc.data ?: return null
        val remoteId = data["remoteId"] as? String ?: return null
        return Payment(
            remoteId = remoteId,
            name = data["name"] as? String ?: "",
            amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
            paymentDate = (data["paymentDate"] as? Number)?.toLong() ?: 0L,
            isActive = data["isActive"] as? Boolean ?: true,
            isDeleted = data["isDeleted"] as? Boolean ?: false,
            currencyCode = data["currencyCode"] as? String ?: "TRY",
            category = data["category"] as? String ?: "Diğer",
            isSubscription = data["isSubscription"] as? Boolean ?: false,
            subscriptionType = data["subscriptionType"] as? String,
            reminderDaysBefore = (data["reminderDaysBefore"] as? Number)?.toInt() ?: 0,
            createdBy = data["createdBy"] as? String,
            householdId = data["householdId"] as? String,
            isShared = data["isShared"] as? Boolean ?: false,
            paidBy = data["paidBy"] as? String,
            completionDate = (data["completionDate"] as? Number)?.toLong(),
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            isInstallment = data["isInstallment"] as? Boolean ?: false,
            totalInstallments = (data["totalInstallments"] as? Number)?.toInt() ?: 0,
            currentInstallment = (data["currentInstallment"] as? Number)?.toInt() ?: 0,
            installmentGroupId = data["installmentGroupId"] as? String,
            updatedBy = data["updatedBy"] as? String,
            updatedAt = (data["updatedAt"] as? Number)?.toLong()
        )
    }

    private fun parseIncomeDocument(doc: DocumentSnapshot): Income? {
        val data = doc.data ?: return null
        val remoteId = data["remoteId"] as? String ?: doc.id
        return Income(
            remoteId = remoteId,
            name = data["name"] as? String ?: "",
            amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
            currencyCode = data["currencyCode"] as? String ?: "TRY",
            category = data["category"] as? String ?: "Diğer",
            createdBy = data["createdBy"] as? String,
            householdId = data["householdId"] as? String,
            isShared = data["isShared"] as? Boolean ?: false,
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            dayOfMonth = (data["dayOfMonth"] as? Number)?.toInt() ?: 0,
            isRecurring = data["isRecurring"] as? Boolean ?: false,
            endDate = (data["endDate"] as? Number)?.toLong(),
            isDeleted = data["isDeleted"] as? Boolean ?: false,
            updatedBy = data["updatedBy"] as? String,
            updatedAt = (data["updatedAt"] as? Number)?.toLong(),
            excludedMonths = data["excludedMonths"] as? String ?: ""
        )
    }

    suspend fun syncIncomesToCloud(incomes: List<Income>) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val currentHouseholdId = getHouseholdId()
        
        incomes.chunked(500).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { income ->
                val targetHouseholdId = income.householdId ?: currentHouseholdId
                val isActuallyShared = income.isShared && !targetHouseholdId.isNullOrEmpty()
                
                val i = income.copy(
                    createdBy = income.createdBy ?: userId,
                    householdId = if (isActuallyShared) targetHouseholdId else null,
                    isShared = isActuallyShared,
                    updatedAt = income.updatedAt ?: System.currentTimeMillis()
                )

                // OPTİMİZASYON: Sadece verinin yeri değiştiyse eski yerden silme yap
                if (!isActuallyShared && income.isShared && income.householdId != null) { // Paylaşımlıdan Bireysele geçti
                    val oldHouseholdDoc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                        .document(income.householdId!!).collection("incomes").document(i.remoteId)
                    batch.delete(oldHouseholdDoc)
                } else if (isActuallyShared && !income.isShared) { // Bireyselinden Paylaşımlıya geçti
                    val personalDoc = firestore.collection(Constants.COLLECTION_USERS)
                        .document(userId).collection("incomes").document(i.remoteId)
                    batch.delete(personalDoc)
                }

                val docRef = if (isActuallyShared && targetHouseholdId != null) {
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(targetHouseholdId).collection("incomes").document(i.remoteId)
                } else {
                    firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("incomes").document(i.remoteId)
                }
                
                batch.set(docRef, i.toMap(), SetOptions.merge())
            }
            
            try {
                retryWithBackoff { batch.commit().await() }
                AppLogger.d("SyncManager", "Chunked batch synced ${chunk.size} incomes successfully")
            } catch (e: Exception) {
                AppLogger.e("SyncManager", "Error in income chunked batch sync", e)
            }
        }
    }

    suspend fun syncIncomeToCloud(income: Income) = withContext(NonCancellable) {
        val userId = getUserId()
        if (userId == null) {
            AppLogger.w("SyncManager", "Sync aborted: userId is NULL for income ${income.remoteId}")
            return@withContext
        }
        
        var currentHouseholdId = income.householdId
        if (currentHouseholdId == null) {
            currentHouseholdId = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(Constants.KEY_HOUSEHOLD_ID, null)
        }

        try {
            // Paylaşımlı veri koruması: ID yoksa buluttan zorla çekmeyi dene
            if (income.isShared && currentHouseholdId == null) {
                AppLogger.w("SyncManager", "Income is shared but householdId is null. Resolving...")
                currentHouseholdId = getHouseholdId()
            }

            val isActuallyShared = income.isShared && !currentHouseholdId.isNullOrEmpty()
            
            val i = income.copy(
                createdBy = income.createdBy ?: userId,
                householdId = if (isActuallyShared) currentHouseholdId else null,
                isShared = isActuallyShared,
                updatedBy = userId,
                updatedAt = income.updatedAt ?: System.currentTimeMillis()
            )

            val collectionPath = if (isActuallyShared && currentHouseholdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(currentHouseholdId).collection("incomes")
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("incomes")
            }
            
            AppLogger.d("SyncManager", ">>> STARTING INCOME SYNC: ${i.remoteId} (Shared: $isActuallyShared)")

            retryWithBackoff { 
                val docRef = collectionPath.document(i.remoteId)
                docRef.set(i.toMap(), SetOptions.merge()).await()
                AppLogger.d("SyncManager", ">>> INCOME SYNC SUCCESS: ${i.remoteId}")
            }

            withContext(Dispatchers.IO) { incomeDao.update(i) }
            AppLogger.d("SyncManager", ">>> INCOME SYNC SUCCESS: ${i.remoteId}")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error syncing income", e) 
            _syncError.emit("Gelir senkronize edilemedi: ${e.localizedMessage}")
        }
    }

    suspend fun deleteIncomeFromCloud(remoteId: String, isProcessingQueue: Boolean = false) {
        val userId = getUserId() ?: return
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)

        val localItem = withContext(Dispatchers.IO) { incomeDao.getIncomeByRemoteId(remoteId) }
        val isShared = localItem?.isShared ?: (householdId != null)

        // Bildirimi silme işleminden ÖNCE gönderiyoruz ki veri henüz buluttayken bildirim tetiklensin
        if (isShared && householdId != null && localItem != null) {
            launchNotice {
                sendDeleteNotice(localItem.name, localItem.amount, localItem.currencyCode, true, householdId, remoteId)
            }
        }

        try {
            if (isShared && householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection("incomes").document(remoteId).delete().await()
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId)
                    .collection("incomes").document(remoteId).delete().await()
            }
        } catch (e: Exception) {
            if (!isProcessingQueue) enqueueDelete("pending_income_deletes", remoteId)
        }
    }

    suspend fun sendPaymentNotice(payment: Payment) {
        val userId = getUserId() ?: return
        val hId = payment.householdId ?: getHouseholdId() ?: return
        recordLocalAction()
            val userName = resolveUserName(userId, hId)
            
            // Firebase'deki ana ödeme kaydını da güncelle
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
                .collection(Constants.COLLECTION_PAYMENTS).document(payment.remoteId!!)
                .update(mapOf(
                    "isActive" to false,
                    "paidBy" to userId,
                    "paidByName" to userName,
                    "completionDate" to (payment.completionDate ?: System.currentTimeMillis()),
                    "updatedAt" to System.currentTimeMillis()
                )).await()

            val notice = mapOf(
            "paymentName" to payment.name,
            "amount" to payment.amount,
            "currency" to (if (payment.currencyCode == "TRY") "₺" else payment.currencyCode),
            "paidByUid" to userId,
            "paidByName" to userName,
            "remoteId" to payment.remoteId,
            "timestamp" to System.currentTimeMillis(),
            "type" to "PAID",
            "actorUid" to userId
        )
        try { firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId).update("lastPaymentNotice", notice).await() } catch (e: Exception) { AppLogger.e("SyncManager", "Error sending payment notice", e) }
    }

    suspend fun sendNewItemNotice(name: String, amount: Double, currencyCode: String, isIncome: Boolean, householdId: String?, remoteId: String? = null) {
        val userId = getUserId() ?: return
        val hId = householdId ?: getHouseholdId() ?: return
        recordLocalAction()
        try {
            val userName = resolveUserName(userId, hId)
            val currency = if (currencyCode == "TRY") "₺" else currencyCode
            val notice = mapOf(
                "itemName" to name,
                "amount" to amount,
                "currency" to currency,
                "addedByName" to userName,
                "addedByUid" to userId,
                "timestamp" to System.currentTimeMillis(),
                "isIncome" to isIncome,
                "remoteId" to remoteId,
                "type" to "NEW",
                "actorUid" to userId
            )
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId).update("lastItemUpdateNotice", notice).await()
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error sending new item notice", e)
        }
    }

    suspend fun sendUpdateNotice(
        name: String, 
        amount: Double, 
        currencyCode: String, 
        isIncome: Boolean, 
        householdId: String?, 
        remoteId: String? = null,
        oldName: String? = null,
        oldAmount: Double? = null,
        oldCurrencyCode: String? = null,
        oldCategory: String? = null,
        newCategory: String? = null,
        oldDate: Long? = null,
        newDate: Long? = null,
        oldReminder: Int? = null,
        newReminder: Int? = null,
        oldRecurring: Boolean? = null,
        newRecurring: Boolean? = null
    ) {
        val userId = getUserId() ?: return
        val hId = householdId ?: getHouseholdId() ?: return
        recordLocalAction()
        try {
            val userName = resolveUserName(userId, hId)
            val currency = if (currencyCode == "TRY") "₺" else currencyCode
            val oldCurrency = if (oldCurrencyCode == "TRY") "₺" else (oldCurrencyCode ?: currency)
            val notice = mapOf(
                "itemName" to name,
                "amount" to amount,
                "currency" to currency,
                "oldItemName" to (oldName ?: name),
                "oldAmount" to (oldAmount ?: amount),
                "oldCurrency" to oldCurrency,
                "oldCategory" to (oldCategory ?: ""),
                "newCategory" to (newCategory ?: ""),
                "oldDate" to (oldDate ?: 0L),
                "newDate" to (newDate ?: 0L),
                "oldReminder" to (oldReminder ?: -1),
                "newReminder" to (newReminder ?: -1),
                "oldRecurring" to (oldRecurring ?: false),
                "newRecurring" to (newRecurring ?: false),
                "updatedByName" to userName,
                "updatedByUid" to userId,
                "timestamp" to System.currentTimeMillis(),
                "isIncome" to isIncome,
                "remoteId" to remoteId,
                "type" to "UPDATED",
                "actorUid" to userId
            )
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId).update("lastItemUpdateNotice", notice).await()
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error sending update notice", e)
        }
    }

    suspend fun adminRevertEdit(
        remoteId: String, 
        oldName: String, 
        oldAmount: Double, 
        oldCategory: String?, 
        oldDate: Long?, 
        oldReminder: Int?,
        oldRecurring: Boolean?,
        isIncome: Boolean
    ): Boolean {
        if (!isAdmin()) return false
        return withContext(Dispatchers.IO) {
            try {
                if (isIncome) {
                    val income = incomeDao.getIncomeByRemoteId(remoteId)
                    if (income != null) {
                        val currentName = income.name
                        val currentAmount = income.amount
                        val currentCategory = income.category
                        val currentDate = income.dayOfMonth.toLong()
                        val currentRecurring = income.isRecurring

                        val restored = income.copy(
                            name = oldName,
                            amount = oldAmount,
                            category = oldCategory ?: income.category,
                            dayOfMonth = oldDate?.toInt() ?: income.dayOfMonth,
                            isRecurring = oldRecurring ?: income.isRecurring,
                            updatedAt = System.currentTimeMillis()
                        )
                        incomeDao.update(restored)
                        syncIncomeToCloud(restored)
                        val householdId = getHouseholdId()
                        if (householdId != null) {
                            sendUpdateNotice(
                                restored.name, restored.amount, restored.currencyCode, true, householdId, remoteId, 
                                currentName, currentAmount, restored.currencyCode, 
                                currentCategory, restored.category, currentDate, restored.dayOfMonth.toLong(),
                                -1, -1, currentRecurring, restored.isRecurring
                            )
                        }
                        true
                    } else false
                } else {
                    val payment = paymentDao.getPaymentByRemoteId(remoteId)
                    if (payment != null) {
                        val currentName = payment.name
                        val currentAmount = payment.amount
                        val currentCategory = payment.category
                        val currentDate = payment.paymentDate
                        val currentReminder = payment.reminderDaysBefore

                        val restored = payment.copy(
                            name = oldName,
                            amount = oldAmount,
                            category = oldCategory ?: payment.category,
                            paymentDate = oldDate ?: payment.paymentDate,
                            reminderDaysBefore = oldReminder ?: payment.reminderDaysBefore,
                            updatedAt = System.currentTimeMillis()
                        )
                        paymentDao.update(restored)
                        syncLocalToCloud(restored)
                        val householdId = getHouseholdId()
                        if (householdId != null) {
                            sendUpdateNotice(
                                restored.name, restored.amount, restored.currencyCode, false, householdId, remoteId, 
                                currentName, currentAmount, restored.currencyCode, 
                                currentCategory, restored.category, currentDate, restored.paymentDate,
                                currentReminder, restored.reminderDaysBefore, false, false
                            )
                        }
                        true
                    } else false
                }
            } catch (e: Exception) {
                AppLogger.e("SyncManager", "Error in adminRevertEdit", e)
                false
            }
        }
    }

    suspend fun adminRestoreRecord(remoteId: String, isIncome: Boolean): Boolean {
        if (!isAdmin()) return false
        return withContext(Dispatchers.IO) {
            try {
                if (isIncome) {
                    val income = incomeDao.getIncomeByRemoteId(remoteId)
                    if (income != null) {
                        val restored = income.copy(
                            isDeleted = false,
                            updatedAt = System.currentTimeMillis()
                        )
                        incomeDao.update(restored)
                        syncIncomeToCloud(restored)
                        val householdId = getHouseholdId()
                        if (householdId != null) {
                            sendNewItemNotice(restored.name, restored.amount, restored.currencyCode, true, householdId, remoteId)
                        }
                        true
                    } else false
                } else {
                    val payment = paymentDao.getPaymentByRemoteId(remoteId)
                    if (payment != null) {
                        val restored = payment.copy(
                            isDeleted = false,
                            isActive = true,
                            updatedAt = System.currentTimeMillis()
                        )
                        paymentDao.update(restored)
                        syncLocalToCloud(restored)
                        val householdId = getHouseholdId()
                        if (householdId != null) {
                            sendNewItemNotice(restored.name, restored.amount, restored.currencyCode, false, householdId, remoteId)
                        }
                        true
                    } else false
                }
            } catch (e: Exception) {
                AppLogger.e("SyncManager", "Error in adminRestoreRecord", e)
                false
            }
        }
    }

    suspend fun sendDeleteNotice(name: String, amount: Double, currencyCode: String, isIncome: Boolean, householdId: String?, remoteId: String? = null) {
        val userId = getUserId() ?: return
        val hId = householdId ?: getHouseholdId() ?: return
        recordLocalAction()
        try {
            val userName = resolveUserName(userId, hId)
            val currency = if (currencyCode == "TRY") "₺" else currencyCode
            val notice = mapOf(
                "itemName" to name,
                "amount" to amount,
                "currency" to currency,
                "deletedByName" to userName,
                "deletedByUid" to userId,
                "timestamp" to System.currentTimeMillis(),
                "isIncome" to isIncome,
                "remoteId" to remoteId,
                "type" to "DELETED",
                "actorUid" to userId
            )
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId).update("lastItemUpdateNotice", notice).await()
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error sending delete notice", e)
        }
    }

    suspend fun resolveUserName(userId: String, householdId: String): String {
        try {
            // Önce Önbellekten (Cache) household dökümanını almaya çalış, daha hızlıdır.
            // Eğer önbellekte yoksa veya eskiyse sunucuya gider.
            val householdDoc = try {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get(Source.CACHE).await()
            } catch (e: Exception) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get(Source.SERVER).await()
            }
            
            val memberProfiles = householdDoc.get("memberProfiles") as? Map<*, *>
            val profile = memberProfiles?.get(userId) as? Map<*, *>
            val customName = profile?.get("displayName") as? String
            if (!customName.isNullOrBlank()) return customName
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error resolving custom name from household", e)
        }

        try {
            val userDoc = try {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).get(Source.CACHE).await()
            } catch (e: Exception) {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).get(Source.SERVER).await()
            }
            val googleName = userDoc.getString("displayName") ?: auth.currentUser?.displayName
            if (!googleName.isNullOrBlank()) return googleName
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error resolving google name", e)
        }

        return getUserEmail() ?: "Bir aile üyesi"
    }


    suspend fun syncPaymentsToCloud(payments: List<Payment>) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val currentHouseholdId = getHouseholdId()
        
        payments.chunked(500).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { payment ->
                val hId = if (payment.householdId.isNullOrBlank()) null else payment.householdId
                val targetHouseholdId = hId ?: currentHouseholdId
                val isActuallyShared = payment.isShared && !targetHouseholdId.isNullOrBlank()
                
                val p = payment.copy(
                    createdBy = payment.createdBy ?: userId,
                    householdId = if (isActuallyShared) targetHouseholdId else null,
                    isShared = isActuallyShared,
                    updatedAt = payment.updatedAt ?: System.currentTimeMillis()
                )

                // OPTİMİZASYON: Sadece verinin yeri değiştiyse (Kişisel <-> Paylaşımlı) eski yerden silme yap
                if (isActuallyShared && !payment.isShared) { // Paylaşımlıya taşındıysa kişiselden sil
                    val personalDoc = firestore.collection(Constants.COLLECTION_USERS)
                        .document(userId).collection(Constants.COLLECTION_PAYMENTS).document(p.remoteId)
                    batch.delete(personalDoc)
                } else if (!isActuallyShared && payment.isShared && !payment.householdId.isNullOrBlank()) { // Kişisele taşındıysa haneden sil
                    val oldHouseholdDoc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                        .document(payment.householdId!!).collection(Constants.COLLECTION_PAYMENTS).document(p.remoteId)
                    batch.delete(oldHouseholdDoc)
                }

                val docRef = if (isActuallyShared && !targetHouseholdId.isNullOrBlank()) {
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(targetHouseholdId!!).collection(Constants.COLLECTION_PAYMENTS).document(p.remoteId)
                } else {
                    firestore.collection(Constants.COLLECTION_USERS).document(userId).collection(Constants.COLLECTION_PAYMENTS).document(p.remoteId)
                }
                
                batch.set(docRef, p.toMap(), SetOptions.merge())
            }
            try { retryWithBackoff { batch.commit().await() } } catch (e: Exception) { }
        }
    }

    suspend fun syncLocalToCloud(payment: Payment) = withContext(NonCancellable) {
        val userId = getUserId()
        if (userId == null) {
            AppLogger.w("SyncManager", "Sync aborted: userId is NULL for payment ${payment.remoteId}")
            _syncError.emit("Oturum bulunamadı, senkronizasyon ertelendi.")
            return@withContext
        }
        
        // Hızlandırma ve Doğrulama
        var currentHouseholdId = payment.householdId
        if (currentHouseholdId == null) {
            currentHouseholdId = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(Constants.KEY_HOUSEHOLD_ID, null)
        }
        
        try {
            // Eğer ödeme paylaşımlı olarak işaretlenmişse ama householdId hala yoksa, 
            // yanlışlıkla kişisel koleksiyona gitmesini engellemek için bir kez daha güncel ID'yi almayı dene
            if (payment.isShared && currentHouseholdId == null) {
                AppLogger.w("SyncManager", "Payment is shared but householdId is null. Trying to resolve...")
                currentHouseholdId = getHouseholdId()
            }

            val isActuallyShared = payment.isShared && !currentHouseholdId.isNullOrEmpty()
            
            val p = payment.copy(
                createdBy = payment.createdBy ?: userId,
                householdId = if (isActuallyShared) currentHouseholdId else null,
                isShared = isActuallyShared,
                updatedBy = userId,
                updatedAt = payment.updatedAt ?: System.currentTimeMillis()
            )

            val collectionPath = if (isActuallyShared && currentHouseholdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(currentHouseholdId).collection(Constants.COLLECTION_PAYMENTS)
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).collection(Constants.COLLECTION_PAYMENTS)
            }
            
            AppLogger.d("SyncManager", ">>> STARTING SYNC: ${p.remoteId} to ${collectionPath.path}")

            retryWithBackoff { 
                val docRef = collectionPath.document(p.remoteId)
                docRef.set(p.toMap(), SetOptions.merge()).await()
                AppLogger.d("SyncManager", ">>> SYNC SUCCESS: ${p.remoteId}")
            }

            withContext(Dispatchers.IO) { paymentDao.update(p) }
        } catch (e: Exception) {
            _syncError.emit("Senkronizasyon hatası: ${e.localizedMessage}")
        }
    }

    private suspend fun processVaultSnapshotChanges(
        snapshot: QuerySnapshot,
        householdId: String? = null,
        isHousehold: Boolean = false
    ) {
        if (!isSyncingEnabled) return
        withContext(Dispatchers.IO) {
            for (change in snapshot.documentChanges) {
                val rawVaultItem = parseVaultDocument(change.document) ?: continue
                val vaultItem = if (isHousehold) {
                    rawVaultItem.copy(
                        isShared = true,
                        householdId = householdId ?: rawVaultItem.householdId
                    )
                } else {
                    rawVaultItem
                }
                when (change.type) {
                    com.google.firebase.firestore.DocumentChange.Type.ADDED,
                    com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                        val existing = vaultDao.getVaultItemByRemoteId(vaultItem.remoteId)

                        // Çatışma çözümü: Buluttaki veri yereldekinden eskiyse güncelleme yapma
                        if (existing != null) {
                            val localUpdatedAt = existing.updatedAt ?: 0L
                            val cloudUpdatedAt = vaultItem.updatedAt ?: 0L

                            // Yerelde silinmişse bulut verisini yoksay (Koruma)
                            if (existing.isDeleted && !vaultItem.isDeleted) {
                                if (localUpdatedAt >= cloudUpdatedAt) {
                                    AppLogger.w("SyncManager", "Conflict: Local vault item ${vaultItem.remoteId} is deleted but cloud is not. Re-syncing local deleted state to cloud.")
                                    syncVaultToCloud(existing)
                                    continue
                                }
                            }

                            if (localUpdatedAt > cloudUpdatedAt) {
                                AppLogger.d("SyncManager", "Skipping vault update: Local data is newer. Local: $localUpdatedAt, Cloud: $cloudUpdatedAt, ID: ${vaultItem.remoteId}")
                                continue
                            }
                        }

                        if (existing == null) {
                            vaultDao.insert(vaultItem)
                        } else {
                            vaultDao.update(vaultItem.copy(id = existing.id))
                        }

                        // Eğer silinen kayıt ise buluttan da silmeyi tetikle
                        if (vaultItem.isDeleted) {
                            backgroundScope.launch(Dispatchers.IO) { deleteVaultFromCloud(vaultItem.remoteId) }
                        }

                        // Bildirim mekanizması (Tercihlere bağlı)
                        val hId = themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                        val prefPrefix = "notif_${hId ?: "default"}_"

                        val currentUserId = getUserId()
                        val isByMe = vaultItem.updatedBy == currentUserId || (vaultItem.updatedBy == null && vaultItem.createdBy == currentUserId)

                        if (!isByMe) {
                            // Basit bildirimleri kaldırdık.
                        }
                    }
                    com.google.firebase.firestore.DocumentChange.Type.REMOVED -> {
                        val existing = vaultDao.getVaultItemByRemoteId(vaultItem.remoteId)
                        if (existing != null) {
                            // Çapraz Kontrol: Kayıt silinmemiş, sadece koleksiyon değiştirmiş olabilir
                            if (isHousehold) {
                                if (existing.householdId != householdId) continue
                            } else {
                                if (existing.householdId != null) continue
                            }

                            // FİX: Fiziksel silme
                            AppLogger.d("SyncManager", "REMOVED: Deleting vault item ${existing.remoteId} physically.")
                            vaultDao.deleteById(existing.id)
                        }
                    }
                }
            }
        }
    }

    private fun parseVaultDocument(doc: DocumentSnapshot): VaultItem? {
        val data = doc.data ?: return null
        val remoteId = data["remoteId"] as? String ?: doc.id
        return VaultItem(
            remoteId = remoteId,
            name = data["name"] as? String ?: "",
            amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
            quantity = (data["quantity"] as? Number)?.toDouble() ?: 0.0,
            type = data["type"] as? String ?: "CASH",
            assetPrice = (data["assetPrice"] as? Number)?.toDouble() ?: 0.0,
            isManualPrice = data["isManualPrice"] as? Boolean ?: false,
            currencyCode = data["currencyCode"] as? String ?: "TRY",
            createdBy = data["createdBy"] as? String,
            householdId = data["householdId"] as? String,
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            isAutoTransfer = data["isAutoTransfer"] as? Boolean ?: false,
            periodId = data["periodId"] as? String,
            note = data["note"] as? String,
            isShared = data["isShared"] as? Boolean ?: false,
            isDeleted = data["isDeleted"] as? Boolean ?: false,
            updatedBy = data["updatedBy"] as? String,
            updatedAt = (data["updatedAt"] as? Number)?.toLong()
        )
    }

    private suspend fun processVehicleSnapshotChanges(
        snapshot: QuerySnapshot,
        householdId: String? = null,
        isHousehold: Boolean = false
    ) {
        if (!isSyncingEnabled) return
        val userId = getUserId() ?: return
        withContext(Dispatchers.IO) {
            for (change in snapshot.documentChanges) {
                val rawVehicle = parseVehicleDocument(change.document) ?: continue
                val vehicle = if (isHousehold) {
                    rawVehicle.copy(
                        isShared = true,
                        householdId = householdId ?: rawVehicle.householdId
                    )
                } else {
                    rawVehicle
                }
                when (change.type) {
                    com.google.firebase.firestore.DocumentChange.Type.ADDED,
                    com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                        val existing = vehicleDao.getVehicleByRemoteId(vehicle.remoteId ?: "")

                        if (existing != null && existing.isDeleted && !vehicle.isDeleted) {
                            val localUpdatedAt = existing.updatedAt ?: 0L
                            val cloudUpdatedAt = vehicle.updatedAt ?: 0L
                            if (localUpdatedAt >= cloudUpdatedAt) {
                                syncVehicleToCloud(existing)
                                continue
                            }
                        }

                        var vehicleToUpdate = vehicle
                        if (existing != null) {
                            val localUpdatedAt = existing.updatedAt ?: 0L
                            val cloudUpdatedAt = vehicle.updatedAt ?: 0L

                            if (localUpdatedAt > cloudUpdatedAt) continue
                            vehicleToUpdate = vehicle.copy(id = existing.id)
                        }

                        if (existing == null) {
                            vehicleDao.insertVehicle(vehicleToUpdate)
                        } else {
                            vehicleDao.updateVehicle(vehicleToUpdate)
                        }

                        if (vehicleToUpdate.isDeleted) {
                            backgroundScope.launch(Dispatchers.IO) { deleteVehicleFromCloud(vehicleToUpdate.remoteId ?: "") }
                        }
                    }
                    com.google.firebase.firestore.DocumentChange.Type.REMOVED -> {
                        val existing = vehicleDao.getVehicleByRemoteId(vehicle.remoteId ?: "")
                        if (existing != null) {
                            if (isHousehold) {
                                if (existing.householdId != householdId) continue
                            } else {
                                if (existing.householdId != null) continue
                            }
                            if (existing.isShared == isHousehold) {
                                AppLogger.d("SyncManager", "REMOVED: Deleting vehicle ${existing.remoteId} and its records physically.")
                                vehicleDao.deleteExpensesByVehicle(existing.id)
                                vehicleDao.deleteMaintenancesByVehicle(existing.id)
                                vehicleDao.deleteVehicle(existing)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun processMaintenanceSnapshotChanges(
        snapshot: QuerySnapshot,
        householdId: String? = null,
        isHousehold: Boolean = false
    ) {
        if (!isSyncingEnabled) return
        val userId = getUserId() ?: return
        withContext(Dispatchers.IO) {
            for (change in snapshot.documentChanges) {
                val rawMaintenance = parseMaintenanceDocument(change.document) ?: continue
                val vehicleRemoteId = change.document.getString("vehicleRemoteId") ?: continue
                var vehicle = vehicleDao.getVehicleByRemoteId(vehicleRemoteId)
                if (vehicle == null) {
                    kotlinx.coroutines.delay(400)
                    vehicle = vehicleDao.getVehicleByRemoteId(vehicleRemoteId)
                }
                if (vehicle == null) continue

                val maintenance = rawMaintenance.copy(vehicleId = vehicle.id)

                when (change.type) {
                    com.google.firebase.firestore.DocumentChange.Type.ADDED,
                    com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                        val existing = vehicleDao.getMaintenanceByRemoteId(maintenance.remoteId ?: "")
                        if (existing != null && existing.updatedAt >= maintenance.updatedAt) continue

                        val toUpdate = if (existing != null) maintenance.copy(id = existing.id) else maintenance
                        
                        if (toUpdate.isDeleted) {
                            vehicleDao.deleteMaintenance(toUpdate)
                            // Clean up associated reminders
                            vehicleDao.deleteRemindersByMaintenance(toUpdate.id)
                        } else {
                            vehicleDao.insertMaintenance(toUpdate)
                            
                            // Re-link reminders that might have been waiting for this maintenance
                            val orphanedReminders = vehicleDao.getAllRemindersRawSync().filter { 
                                it.maintenanceRemoteId == toUpdate.remoteId && it.maintenanceId == null 
                            }
                            orphanedReminders.forEach { 
                                vehicleDao.updateReminder(it.copy(maintenanceId = toUpdate.id))
                            }
                        }
                    }
                    com.google.firebase.firestore.DocumentChange.Type.REMOVED -> {
                        vehicleDao.getMaintenanceByRemoteId(maintenance.remoteId ?: "")?.let {
                            vehicleDao.deleteMaintenance(it)
                            vehicleDao.deleteRemindersByMaintenance(it.id)
                        }
                    }
                }
            }
        }
    }

    private suspend fun processVehicleExpenseSnapshotChanges(
        snapshot: QuerySnapshot,
        householdId: String? = null,
        isHousehold: Boolean = false
    ) {
        if (!isSyncingEnabled) return
        val userId = getUserId() ?: return
        withContext(Dispatchers.IO) {
            for (change in snapshot.documentChanges) {
                val rawExpense = parseVehicleExpenseDocument(change.document) ?: continue
                val vehicleRemoteId = change.document.getString("vehicleRemoteId") ?: continue
                var vehicle = vehicleDao.getVehicleByRemoteId(vehicleRemoteId)
                if (vehicle == null) {
                    kotlinx.coroutines.delay(400)
                    vehicle = vehicleDao.getVehicleByRemoteId(vehicleRemoteId)
                }
                if (vehicle == null) continue
                
                val maintenanceRemoteId = change.document.getString("maintenanceRemoteId")
                val maintenanceId = maintenanceRemoteId?.let { vehicleDao.getMaintenanceByRemoteId(it)?.id }

                val expense = rawExpense.copy(vehicleId = vehicle.id, maintenanceId = maintenanceId)

                when (change.type) {
                    com.google.firebase.firestore.DocumentChange.Type.ADDED,
                    com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                        val existing = vehicleDao.getExpenseByRemoteId(expense.remoteId ?: "")
                        if (existing != null && existing.updatedAt >= expense.updatedAt) continue

                        val toUpdate = if (existing != null) expense.copy(id = existing.id) else expense
                        
                        if (toUpdate.isDeleted) {
                            vehicleDao.deleteExpense(toUpdate)
                        } else {
                            vehicleDao.insertExpense(toUpdate)
                        }
                    }
                    com.google.firebase.firestore.DocumentChange.Type.REMOVED -> {
                        vehicleDao.getExpenseByRemoteId(expense.remoteId ?: "")?.let {
                            vehicleDao.deleteExpense(it)
                        }
                    }
                }
            }
        }
    }

    private suspend fun processReminderSnapshotChanges(
        snapshot: QuerySnapshot,
        householdId: String? = null,
        isHousehold: Boolean = false
    ) {
        if (!isSyncingEnabled) return
        withContext(Dispatchers.IO) {
            for (change in snapshot.documentChanges) {
                val reminder = parseReminderDocument(change.document) ?: continue
                val vehicleRemoteId = change.document.getString("vehicleRemoteId") ?: continue
                var vehicle = vehicleDao.getVehicleByRemoteId(vehicleRemoteId)
                if (vehicle == null) {
                    kotlinx.coroutines.delay(400)
                    vehicle = vehicleDao.getVehicleByRemoteId(vehicleRemoteId)
                }
                if (vehicle == null) continue
                
                val maintenanceRemoteId = change.document.getString("maintenanceRemoteId")
                val maintenanceId = maintenanceRemoteId?.let { vehicleDao.getMaintenanceByRemoteId(it)?.id }
                
                val finalReminder = reminder.copy(vehicleId = vehicle.id, maintenanceId = maintenanceId, maintenanceRemoteId = maintenanceRemoteId)
                
                when (change.type) {
                    com.google.firebase.firestore.DocumentChange.Type.ADDED,
                    com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                        if (finalReminder.isDeleted) {
                            vehicleDao.getReminderByRemoteId(finalReminder.remoteId ?: "")?.let {
                                vehicleDao.deleteReminder(it)
                            }
                            continue
                        }
                        val existing = vehicleDao.getReminderByRemoteId(finalReminder.remoteId ?: "")
                        if (existing != null && existing.updatedAt >= finalReminder.updatedAt) continue
                        
                        val toUpdate = if (existing != null) {
                            finalReminder.copy(
                                id = existing.id,
                                maintenanceId = maintenanceId ?: existing.maintenanceId,
                                maintenanceRemoteId = maintenanceRemoteId ?: existing.maintenanceRemoteId
                            )
                        } else finalReminder
                        vehicleDao.insertReminder(toUpdate)
                    }
                    com.google.firebase.firestore.DocumentChange.Type.REMOVED -> {
                        vehicleDao.getReminderByRemoteId(finalReminder.remoteId ?: "")?.let {
                            vehicleDao.deleteReminder(it)
                        }
                    }
                }
            }
        }
    }

    private fun parseVehicleDocument(doc: DocumentSnapshot): Vehicle? {
        val data = doc.data ?: return null
        val remoteId = data["remoteId"] as? String ?: return null
        return Vehicle(
            remoteId = remoteId,
            name = data["name"] as? String ?: "",
            plate = data["plate"] as? String ?: "",
            brand = data["brand"] as? String,
            model = data["model"] as? String,
            year = (data["year"] as? Number)?.toInt(),
            fuelType = data["fuelType"] as? String,
            vehicleType = data["vehicleType"] as? String,
            currentMileage = (data["currentMileage"] as? Number)?.toInt() ?: 0,
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            updatedAt = (data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            createdBy = data["createdBy"] as? String,
            updatedBy = data["updatedBy"] as? String,
            isDeleted = data["isDeleted"] as? Boolean ?: false,
            isShared = data["isShared"] as? Boolean ?: false,
            householdId = data["householdId"] as? String,
            chassisNumber = data["chassisNumber"] as? String,
            engineNumber = data["engineNumber"] as? String,
            registrationDate = (data["registrationDate"] as? Number)?.toLong(),
            registrationSeriesNumber = data["registrationSeriesNumber"] as? String,
            installmentType = data["installmentType"] as? String,
            insuranceStartDate = (data["insuranceStartDate"] as? Number)?.toLong(),
            cascoStartDate = (data["cascoStartDate"] as? Number)?.toLong(),
            inspectionDate = (data["inspectionDate"] as? Number)?.toLong(),
            exhaustEmissionDate = (data["exhaustEmissionDate"] as? Number)?.toLong(),
            purchasePrice = (data["purchasePrice"] as? Number)?.toDouble(),
            insuranceCompany = data["insuranceCompany"] as? String,
            insurancePolicyNo = data["insurancePolicyNo"] as? String,
            cascoCompany = data["cascoCompany"] as? String,
            cascoPolicyNo = data["cascoPolicyNo"] as? String
        )
    }

    private fun parseMaintenanceDocument(doc: DocumentSnapshot): VehicleMaintenance? {
        val data = doc.data ?: return null
        val remoteId = data["remoteId"] as? String ?: return null
        return VehicleMaintenance(
            remoteId = remoteId,
            vehicleId = 0, // Placeholder, to be resolved
            description = data["description"] as? String ?: "",
            mileage = (data["mileage"] as? Number)?.toInt() ?: 0,
            date = (data["date"] as? Number)?.toLong() ?: 0,
            cost = (data["cost"] as? Number)?.toDouble() ?: 0.0,
            type = data["type"] as? String ?: "",
            location = data["location"] as? String,
            replacedParts = data["replacedParts"] as? String,
            nextMaintenanceMileage = (data["nextMaintenanceMileage"] as? Number)?.toInt(),
            nextMaintenanceDate = (data["nextMaintenanceDate"] as? Number)?.toLong(),
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            updatedAt = (data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            createdBy = data["createdBy"] as? String,
            isDeleted = data["isDeleted"] as? Boolean ?: false
        )
    }

    private fun parseVehicleExpenseDocument(doc: DocumentSnapshot): VehicleExpense? {
        val data = doc.data ?: return null
        val remoteId = data["remoteId"] as? String ?: return null
        return VehicleExpense(
            remoteId = remoteId,
            vehicleId = 0, // Placeholder
            description = data["description"] as? String ?: "",
            amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
            date = (data["date"] as? Number)?.toLong() ?: 0,
            category = data["category"] as? String ?: "",
            details = data["details"] as? String,
            mileage = (data["mileage"] as? Number)?.toInt(),
            paymentId = null,
            maintenanceId = null, // Placeholder
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            updatedAt = (data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            createdBy = data["createdBy"] as? String,
            isDeleted = data["isDeleted"] as? Boolean ?: false
        )
    }

    private fun parseReminderDocument(doc: DocumentSnapshot): VehicleServiceReminder? {
        val data = doc.data ?: return null
        val remoteId = data["remoteId"] as? String ?: return null
        return VehicleServiceReminder(
            remoteId = remoteId,
            vehicleId = 0,
            serviceName = data["serviceName"] as? String ?: "",
            expiryDate = (data["expiryDate"] as? Number)?.toLong() ?: 0,
            reminderDays = (data["reminderDays"] as? Number)?.toInt() ?: 15,
            isCompleted = data["isCompleted"] as? Boolean ?: false,
            maintenanceId = null,
            maintenanceRemoteId = data["maintenanceRemoteId"] as? String,
            createdAt = (data["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            updatedAt = (data["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            createdBy = data["createdBy"] as? String,
            isDeleted = data["isDeleted"] as? Boolean ?: false,
            note = data["note"] as? String
        )
    }

    suspend fun syncVehicleToCloud(vehicle: Vehicle) = withContext(NonCancellable) {
        val userId = getUserId()
        if (userId == null) {
            AppLogger.w("SyncManager", "Sync aborted: userId is NULL for vehicle ${vehicle.remoteId}")
            return@withContext
        }

        val remoteId = vehicle.remoteId ?: return@withContext
        
        var currentHouseholdId = vehicle.householdId
        if (currentHouseholdId == null) {
            currentHouseholdId = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(Constants.KEY_HOUSEHOLD_ID, null)
        }

        try {
            if (vehicle.isShared && currentHouseholdId == null) {
                currentHouseholdId = getHouseholdId()
            }

            val isActuallyShared = vehicle.isShared && !currentHouseholdId.isNullOrEmpty()

            val v = vehicle.copy(
                createdBy = vehicle.createdBy ?: userId,
                householdId = if (isActuallyShared) currentHouseholdId else null,
                isShared = isActuallyShared,
                updatedBy = userId,
                updatedAt = vehicle.updatedAt ?: System.currentTimeMillis()
            )

            val collectionPath = if (isActuallyShared && currentHouseholdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(currentHouseholdId).collection("vehicles")
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("vehicles")
            }

            AppLogger.d("SyncManager", ">>> SYNC VEHICLE START: ${v.remoteId} (Shared: $isActuallyShared)")

            retryWithBackoff {
                val docRef = collectionPath.document(v.remoteId!!)
                val vehicleData = hashMapOf(
                    "remoteId" to v.remoteId,
                    "name" to v.name,
                    "plate" to v.plate,
                    "brand" to v.brand,
                    "model" to v.model,
                    "year" to v.year,
                    "fuelType" to v.fuelType,
                    "vehicleType" to v.vehicleType,
                    "currentMileage" to v.currentMileage,
                    "createdAt" to v.createdAt,
                    "updatedAt" to v.updatedAt,
                    "createdBy" to v.createdBy,
                    "updatedBy" to v.updatedBy,
                    "isDeleted" to v.isDeleted,
                    "isShared" to v.isShared,
                    "householdId" to v.householdId,
                    "chassisNumber" to v.chassisNumber,
                    "engineNumber" to v.engineNumber,
                    "registrationDate" to v.registrationDate,
                    "registrationSeriesNumber" to v.registrationSeriesNumber,
                    "installmentType" to v.installmentType,
                    "insuranceStartDate" to v.insuranceStartDate,
                    "cascoStartDate" to v.cascoStartDate,
                    "inspectionDate" to v.inspectionDate,
                    "exhaustEmissionDate" to v.exhaustEmissionDate,
                    "purchasePrice" to v.purchasePrice,
                    "insuranceCompany" to v.insuranceCompany,
                    "insurancePolicyNo" to v.insurancePolicyNo,
                    "cascoCompany" to v.cascoCompany,
                    "cascoPolicyNo" to v.cascoPolicyNo
                )
                docRef.set(vehicleData, SetOptions.merge()).await()
            }

            withContext(Dispatchers.IO) { vehicleDao.updateVehicle(v) }
            AppLogger.d("SyncManager", ">>> SYNC VEHICLE SUCCESS: ${v.remoteId}")

            if (isActuallyShared && currentHouseholdId != null) {
                try {
                    firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("vehicles").document(v.remoteId!!).delete().await()
                } catch (_: Exception) {}
            } else if (!isActuallyShared && vehicle.householdId != null) {
                try {
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(vehicle.householdId).collection("vehicles").document(v.remoteId!!).delete().await()
                } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error syncing vehicle", e)
            _syncError.emit("Araç senkronize edilemedi: ${e.localizedMessage}")
        }
    }

    suspend fun syncVehiclesToCloud(vehicles: List<Vehicle>) = withContext(NonCancellable) {
        if (vehicles.isEmpty()) return@withContext
        val userId = getUserId() ?: return@withContext
        incrementSync()
        try {
            vehicles.chunked(500).forEach { batchList ->
                val batch = firestore.batch()
                batchList.forEach { vehicle ->
                    val remoteId = vehicle.remoteId ?: return@forEach
                    val vehicleData = hashMapOf(
                        "remoteId" to remoteId,
                        "name" to vehicle.name,
                        "plate" to vehicle.plate,
                        "brand" to vehicle.brand,
                        "model" to vehicle.model,
                        "year" to vehicle.year,
                        "fuelType" to vehicle.fuelType,
                        "vehicleType" to vehicle.vehicleType,
                        "currentMileage" to vehicle.currentMileage,
                        "createdAt" to vehicle.createdAt,
                        "updatedAt" to vehicle.updatedAt,
                        "createdBy" to vehicle.createdBy,
                        "updatedBy" to vehicle.updatedBy,
                        "isDeleted" to vehicle.isDeleted,
                        "isShared" to vehicle.isShared,
                        "householdId" to vehicle.householdId,
                        "chassisNumber" to vehicle.chassisNumber,
                        "engineNumber" to vehicle.engineNumber,
                        "registrationDate" to vehicle.registrationDate,
                        "registrationSeriesNumber" to vehicle.registrationSeriesNumber,
                        "installmentType" to vehicle.installmentType,
                        "insuranceStartDate" to vehicle.insuranceStartDate,
                        "cascoStartDate" to vehicle.cascoStartDate,
                        "inspectionDate" to vehicle.inspectionDate,
                        "exhaustEmissionDate" to vehicle.exhaustEmissionDate,
                        "purchasePrice" to vehicle.purchasePrice,
                        "insuranceCompany" to vehicle.insuranceCompany,
                        "insurancePolicyNo" to vehicle.insurancePolicyNo,
                        "cascoCompany" to vehicle.cascoCompany,
                        "cascoPolicyNo" to vehicle.cascoPolicyNo
                    )
                    val docRef = if (vehicle.isShared && vehicle.householdId != null) {
                        firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(vehicle.householdId)
                            .collection("vehicles").document(remoteId)
                    } else {
                        firestore.collection(Constants.COLLECTION_USERS).document(userId)
                            .collection("vehicles").document(remoteId)
                    }
                    batch.set(docRef, vehicleData, SetOptions.merge())
                }
                batch.commit().await()
            }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error syncing vehicles batch to cloud", e)
        } finally {
            decrementSync()
        }
    }

    suspend fun deleteVehicleFromCloud(remoteId: String, isProcessingQueue: Boolean = false) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val householdId = getHouseholdId()
        incrementSync()
        try {
            val userDoc = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection(Constants.COLLECTION_VEHICLES).document(remoteId)
            
            val deleteTasks = mutableListOf<com.google.android.gms.tasks.Task<Void>>()
            deleteTasks.add(userDoc.delete())
            
            if (householdId != null) {
                val householdDoc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection(Constants.COLLECTION_VEHICLES).document(remoteId)
                deleteTasks.add(householdDoc.delete())
            }
            
            Tasks.whenAll(deleteTasks).await()
            AppLogger.d("SyncManager", "Vehicle deleted from cloud: $remoteId")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error deleting vehicle from cloud", e)
            if (!isProcessingQueue) {
                enqueueDelete(remoteId, "vehicle")
            }
        } finally {
            decrementSync()
        }
    }

    suspend fun syncReminderToCloud(reminder: VehicleServiceReminder) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val parentVehicle = withContext(Dispatchers.IO) {
            vehicleDao.getAllVehiclesRawSync().find { it.id == reminder.vehicleId }
        }
        val vehicleRemoteId = parentVehicle?.remoteId ?: ""
        val isShared = parentVehicle?.isShared ?: false
        val householdId = parentVehicle?.householdId ?: context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).getString(Constants.KEY_HOUSEHOLD_ID, null)

        val r = reminder.copy(
            createdBy = reminder.createdBy ?: userId,
            updatedAt = System.currentTimeMillis()
        )

        val collectionPath = if (isShared && householdId != null) {
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).collection("vehicle_services")
        } else {
            firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("vehicle_services")
        }

        incrementSync()
        try {
            val maintenanceRemoteId = r.maintenanceRemoteId ?: r.maintenanceId?.let {
                vehicleDao.getMaintenanceById(it)?.remoteId 
            }

            retryWithBackoff {
                val docRef = collectionPath.document(r.remoteId!!)
                val reminderData = hashMapOf(
                    "remoteId" to r.remoteId,
                    "vehicleId" to r.vehicleId,
                    "vehicleRemoteId" to vehicleRemoteId,
                    "serviceName" to r.serviceName,
                    "expiryDate" to r.expiryDate,
                    "reminderDays" to r.reminderDays,
                    "isCompleted" to r.isCompleted,
                    "maintenanceRemoteId" to maintenanceRemoteId,
                    "createdAt" to r.createdAt,
                    "updatedAt" to r.updatedAt,
                    "createdBy" to r.createdBy,
                    "isDeleted" to r.isDeleted,
                    "note" to r.note
                )
                docRef.set(reminderData).await()
            }
            AppLogger.d("SyncManager", "Reminder sync successful: ${r.remoteId}")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error syncing reminder to cloud", e)
        } finally {
            decrementSync()
        }
    }

    suspend fun deleteMaintenanceFromCloud(remoteId: String, isProcessingQueue: Boolean = false) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val householdId = getHouseholdId()
        incrementSync()
        try {
            val userDoc = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection(Constants.COLLECTION_MAINTENANCES).document(remoteId)
            
            val deleteTasks = mutableListOf<com.google.android.gms.tasks.Task<Void>>()
            deleteTasks.add(userDoc.delete())
            
            if (householdId != null) {
                val householdDoc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection(Constants.COLLECTION_MAINTENANCES).document(remoteId)
                deleteTasks.add(householdDoc.delete())
            }
            
            Tasks.whenAll(deleteTasks).await()
            AppLogger.d("SyncManager", "Maintenance deleted from cloud: $remoteId")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error deleting maintenance from cloud", e)
            if (!isProcessingQueue) {
                enqueueDelete(remoteId, "maintenance")
            }
        } finally {
            decrementSync()
        }
    }

    suspend fun deleteVehicleExpenseFromCloud(remoteId: String, isProcessingQueue: Boolean = false) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val householdId = getHouseholdId()
        incrementSync()
        try {
            val userDoc = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection(Constants.COLLECTION_VEHICLE_EXPENSES).document(remoteId)
            
            val deleteTasks = mutableListOf<com.google.android.gms.tasks.Task<Void>>()
            deleteTasks.add(userDoc.delete())
            
            if (householdId != null) {
                val householdDoc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection(Constants.COLLECTION_VEHICLE_EXPENSES).document(remoteId)
                deleteTasks.add(householdDoc.delete())
            }
            
            Tasks.whenAll(deleteTasks).await()
            AppLogger.d("SyncManager", "Vehicle expense deleted from cloud: $remoteId")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error deleting vehicle expense from cloud", e)
            if (!isProcessingQueue) {
                enqueueDelete(remoteId, "vehicle_expense")
            }
        } finally {
            decrementSync()
        }
    }

    suspend fun uploadMaintenanceToCloud(maintenance: VehicleMaintenance) {
        syncMaintenanceToCloud(maintenance)
    }

    suspend fun uploadVehicleExpenseToCloud(expense: VehicleExpense) {
        syncVehicleExpenseToCloud(expense)
    }

    suspend fun syncMaintenanceToCloud(maintenance: VehicleMaintenance) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val remoteId = maintenance.remoteId ?: return@withContext
        
        try {
            val vehicle = vehicleDao.getMaintenanceById(maintenance.id)?.let { 
                vehicleDao.getMyVehicles(userId).find { v -> v.id == it.vehicleId } 
            } ?: return@withContext

            val maintenanceData = hashMapOf(
                "remoteId" to remoteId,
                "vehicleRemoteId" to vehicle.remoteId,
                "description" to maintenance.description,
                "mileage" to maintenance.mileage,
                "date" to maintenance.date,
                "cost" to maintenance.cost,
                "type" to maintenance.type,
                "location" to maintenance.location,
                "replacedParts" to maintenance.replacedParts,
                "nextMaintenanceMileage" to maintenance.nextMaintenanceMileage,
                "nextMaintenanceDate" to maintenance.nextMaintenanceDate,
                "createdAt" to maintenance.createdAt,
                "updatedAt" to maintenance.updatedAt,
                "createdBy" to maintenance.createdBy,
                "isDeleted" to maintenance.isDeleted
            )

            val docRef = if (vehicle.isShared && vehicle.householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(vehicle.householdId)
                    .collection(Constants.COLLECTION_MAINTENANCES).document(remoteId)
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId)
                    .collection(Constants.COLLECTION_MAINTENANCES).document(remoteId)
            }

            docRef.set(maintenanceData, SetOptions.merge()).await()
            vehicleDao.updateMaintenance(maintenance)
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error syncing maintenance", e)
        }
    }

    suspend fun syncVehicleExpenseToCloud(expense: VehicleExpense) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val remoteId = expense.remoteId ?: return@withContext
        
        try {
            val vehicle = vehicleDao.getMyVehicles(userId).find { it.id == expense.vehicleId } ?: return@withContext
            
            val maintenanceRemoteId = expense.maintenanceId?.let { 
                vehicleDao.getMaintenanceById(it)?.remoteId 
            }

            val expenseData = hashMapOf(
                "remoteId" to remoteId,
                "vehicleRemoteId" to vehicle.remoteId,
                "description" to expense.description,
                "amount" to expense.amount,
                "date" to expense.date,
                "category" to expense.category,
                "details" to expense.details,
                "mileage" to expense.mileage,
                "maintenanceRemoteId" to maintenanceRemoteId,
                "createdAt" to expense.createdAt,
                "updatedAt" to expense.updatedAt,
                "createdBy" to expense.createdBy,
                "isDeleted" to expense.isDeleted
            )

            val docRef = if (vehicle.isShared && vehicle.householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(vehicle.householdId)
                    .collection(Constants.COLLECTION_VEHICLE_EXPENSES).document(remoteId)
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId)
                    .collection(Constants.COLLECTION_VEHICLE_EXPENSES).document(remoteId)
            }

            docRef.set(expenseData, SetOptions.merge()).await()
            vehicleDao.updateExpense(expense)
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error syncing vehicle expense", e)
        }
    }

    // Basit retry/backoff yardımcı fonksiyonu: transient hatalarda yeniden dener, permission-type hatalarda hemen fırlatır
    private suspend fun <T> retryWithBackoff(
        maxAttempts: Int = 3,
        initialDelayMs: Long = 500,
        factor: Double = 2.0,
        block: suspend () -> T
    ): T {
        var attempt = 0
        var delayMs = initialDelayMs
        while (true) {
            try {
                return block()
            } catch (e: Exception) {
                attempt++
                val msg = e.message ?: ""
                if (attempt >= maxAttempts) {
                    throw e
                }
                try { kotlinx.coroutines.delay(delayMs) } catch (_: CancellationException) { throw e }
                delayMs = (delayMs * factor).toLong()
            }
        }
    }

    suspend fun syncVaultToCloud(vaultItem: VaultItem) = withContext(NonCancellable) {
        val userId = getUserId()
        if (userId == null) {
            AppLogger.w("SyncManager", "Sync aborted: userId is NULL for vault item ${vaultItem.remoteId}")
            return@withContext
        }

        // Hızlandırma ve Doğrulama
        var currentHouseholdId = vaultItem.householdId
        if (currentHouseholdId == null) {
            currentHouseholdId = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(Constants.KEY_HOUSEHOLD_ID, null)
        }
        
        try {
            if (vaultItem.isShared && currentHouseholdId == null) {
                currentHouseholdId = getHouseholdId()
            }

            val isActuallyShared = vaultItem.isShared && !currentHouseholdId.isNullOrEmpty()
            
            val v = vaultItem.copy(
                createdBy = vaultItem.createdBy ?: userId,
                householdId = if (isActuallyShared) currentHouseholdId else null,
                isShared = isActuallyShared,
                updatedBy = userId,
                updatedAt = vaultItem.updatedAt ?: System.currentTimeMillis()
            )

            val collectionPath = if (isActuallyShared && currentHouseholdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(currentHouseholdId).collection("vault_items")
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("vault_items")
            }
            
            AppLogger.d("SyncManager", ">>> SYNC VAULT START: ${v.remoteId} (Shared: $isActuallyShared, Path: ${collectionPath.path})")

            retryWithBackoff { 
                val docRef = collectionPath.document(v.remoteId)
                docRef.set(v.toMap(), SetOptions.merge()).await()
                AppLogger.d("SyncManager", ">>> VAULT SYNC SUCCESS: ${v.remoteId}")
            }
            
            withContext(Dispatchers.IO) { vaultDao.update(v) }
            AppLogger.d("SyncManager", ">>> SYNC VAULT SUCCESS: ${v.remoteId} (Updated Local DB)")

            if (isActuallyShared && currentHouseholdId != null) {
                // If now shared, delete from personal collection
                try { 
                    firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("vault_items").document(v.remoteId).delete().await() 
                    AppLogger.d("SyncManager", ">>> SYNC VAULT: Deleted from personal after sharing ${v.remoteId}")
                } catch (_: Exception) {}
            } else if (!isActuallyShared && vaultItem.householdId != null) {
                // If not shared anymore, delete from the previous household collection
                try { 
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(vaultItem.householdId).collection("vault_items").document(v.remoteId).delete().await() 
                    AppLogger.d("SyncManager", ">>> SYNC VAULT: Deleted from household after unsharing ${v.remoteId}")
                } catch (_: Exception) {}
            }
            
            AppLogger.d("SyncManager", ">>> SYNC VAULT SUCCESS: ${v.remoteId}")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", ">>> VAULT SYNC FAILED: ${vaultItem.remoteId}", e)
            _syncError.emit("Kasa kaydı senkronize edilemedi: ${e.localizedMessage}")
        }
    }

    suspend fun deleteVaultFromCloud(remoteId: String, isProcessingQueue: Boolean = false) {
        val userId = getUserId() ?: return
        if (isOffline.value && !isProcessingQueue) {
            if (!isProcessingQueue) enqueueDelete("pending_vault_deletes", remoteId)
            return
        }
        val householdId = getHouseholdId()
        
        // Hangi koleksiyondan silineceğini belirlemek için yerel veriyi kontrol et
        val localItem = withContext(Dispatchers.IO) { vaultDao.getVaultItemByRemoteId(remoteId) }
        val isShared = localItem?.isShared ?: (householdId != null)

        // Bildirimi silme işleminden ÖNCE gönderiyoruz
        if (isShared && householdId != null && localItem != null) {
            launchNotice {
                sendDeleteNotice(localItem.name, localItem.amount, localItem.currencyCode, false, householdId, remoteId)
            }
        }

        try {
            if (isShared && householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection("vault_items").document(remoteId).delete().await()
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId)
                    .collection("vault_items").document(remoteId).delete().await()
            }
        } catch (e: Exception) {
            if (!isProcessingQueue) enqueueDelete("pending_vault_deletes", remoteId)
        }
    }

    suspend fun uploadAllLocalToCloud(forceAll: Boolean = false) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        incrementSync()
        try {
            updateCurrentUserProfile()

            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val lastSyncTime = if (forceAll) 0L else prefs.getLong(Constants.KEY_LAST_SYNC_TIME, 0L)

            // 1. Payments: Sadece son senkronizasyondan sonra değişenleri al
            val localPayments = withContext(Dispatchers.IO) { 
                paymentDao.getPaymentsUpdatedAfterSync(lastSyncTime) 
            }
            if (localPayments.isNotEmpty()) {
                AppLogger.d("SyncManager", "uploadAllLocalToCloud: Syncing ${localPayments.size} incremental payments to cloud.")
                syncPaymentsToCloud(localPayments)
            }

            // 2. Incomes
            val localIncomes = withContext(Dispatchers.IO) { 
                incomeDao.getIncomesUpdatedAfterSync(lastSyncTime)
            }
            if (localIncomes.isNotEmpty()) {
                AppLogger.d("SyncManager", "uploadAllLocalToCloud: Syncing ${localIncomes.size} incremental incomes to cloud.")
                syncIncomesToCloud(localIncomes)
            }

            // 3. Vault Items
            val localVaultItems = withContext(Dispatchers.IO) { 
                vaultDao.getVaultItemsUpdatedAfterSync(lastSyncTime)
            }
            if (localVaultItems.isNotEmpty()) {
                AppLogger.d("SyncManager", "uploadAllLocalToCloud: Syncing ${localVaultItems.size} incremental vault items to cloud.")
                syncVaultItemsToCloud(localVaultItems)
            }

            // 4. Vehicles
            val localVehicles = withContext(Dispatchers.IO) {
                vehicleDao.getVehiclesUpdatedAfterSync(lastSyncTime)
            }
            if (localVehicles.isNotEmpty()) {
                AppLogger.d("SyncManager", "uploadAllLocalToCloud: Syncing ${localVehicles.size} incremental vehicles to cloud.")
                syncVehiclesToCloud(localVehicles)
            }

            // 5. Maintenances
            val localMaintenances = withContext(Dispatchers.IO) {
                vehicleDao.getMaintenancesUpdatedAfterSync(lastSyncTime)
            }
            localMaintenances.forEach { maintenance ->
                syncMaintenanceToCloud(maintenance)
            }

            // 6. Vehicle Expenses
            val localVehicleExpenses = withContext(Dispatchers.IO) {
                vehicleDao.getExpensesUpdatedAfterSync(lastSyncTime)
            }
            localVehicleExpenses.forEach { expense ->
                syncVehicleExpenseToCloud(expense)
            }

            // 7. Vehicle Service Reminders
            val localReminders = withContext(Dispatchers.IO) {
                vehicleDao.getRemindersUpdatedAfterSync(lastSyncTime)
            }
            localReminders.forEach { reminder ->
                syncReminderToCloud(reminder)
            }

        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error in uploadAllLocalToCloud", e)
            _syncError.emit("Veriler karşıya yüklenemedi: ${e.localizedMessage}")
        } finally {
            decrementSync()
        }
    }

    suspend fun deleteFromCloud(remoteId: String, isProcessingQueue: Boolean = false) {
        val userId = getUserId() ?: return
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val householdId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)

        // Hangi koleksiyondan silineceğini belirlemek için yerel veriyi kontrol et
        val localItem = withContext(Dispatchers.IO) { paymentDao.getPaymentByRemoteId(remoteId) }
        val isShared = localItem?.isShared ?: (householdId != null)

        // Bildirimi silme işleminden ÖNCE gönderiyoruz
        if (isShared && householdId != null && localItem != null) {
            launchNotice {
                sendDeleteNotice(localItem.name, localItem.amount, localItem.currencyCode, false, householdId, remoteId)
            }
        }

        try {
            if (isShared && householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection(Constants.COLLECTION_PAYMENTS).document(remoteId).delete().await()
            } else {
                firestore.collection(Constants.COLLECTION_USERS).document(userId)
                    .collection(Constants.COLLECTION_PAYMENTS).document(remoteId).delete().await()
            }
        } catch (e: Exception) {
            if (!isProcessingQueue) enqueueDelete("pending_deletes", remoteId)
        }
    }

    private fun enqueueDelete(prefKey: String, remoteId: String) {
        try {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val pending = prefs.getStringSet(prefKey, emptySet())?.toMutableSet() ?: mutableSetOf()
            if (pending.add(remoteId)) {
                prefs.edit().putStringSet(prefKey, pending).apply()
                AppLogger.d("SyncManager", "Enqueued delete for $remoteId in $prefKey")
            }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Failed to enqueue delete: $remoteId in $prefKey", e)
        }
    }

    private suspend fun processPendingDeletes() {
        AppLogger.d("SyncManager", "Processing all pending deletes...")
        processPendingDeletesByType("pending_deletes") { deleteFromCloud(it, isProcessingQueue = true) }
        processPendingDeletesByType("pending_income_deletes") { deleteIncomeFromCloud(it, isProcessingQueue = true) }
        processPendingDeletesByType("pending_vault_deletes") { deleteVaultFromCloud(it, isProcessingQueue = true) }
        processPendingDeletesByType("pending_vehicle_deletes") { deleteVehicleFromCloud(it, isProcessingQueue = true) }
    }

    private suspend fun processPendingDeletesByType(prefKey: String, deleteFunc: suspend (String) -> Unit) {
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val pending = prefs.getStringSet(prefKey, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (pending.isEmpty()) return
        
        AppLogger.d("SyncManager", "Processing $prefKey: ${pending.size} items")
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            val remoteId = iterator.next()
            try {
                deleteFunc(remoteId)
                iterator.remove()
                AppLogger.d("SyncManager", "Successfully processed pending delete for $remoteId from $prefKey")
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "Failed to process pending delete for $remoteId in $prefKey", e)
                
                // Use FirebaseFirestoreException code for cleaner check
                if (e.message?.contains("PERMISSION_DENIED", true) == true) {
                    iterator.remove()
                }
            }
        }
        
        try {
            if (pending.isEmpty()) {
                prefs.edit().remove(prefKey).apply()
            } else {
                prefs.edit().putStringSet(prefKey, pending).apply()
            }
        } catch (_: Exception) {}
    }

    suspend fun downloadFromCloud() = withContext(Dispatchers.IO) {
        val userId = getUserId() ?: return@withContext
        val householdId = getHouseholdId()
        incrementSync()
        try {
            updateCurrentUserProfile()
            
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val lastSyncTime = prefs.getLong(Constants.KEY_LAST_SYNC_TIME, 0L)
            val currentSyncStartTime = System.currentTimeMillis()

            // 1. Ödemeleri İndir
            val cloudPayments = mutableListOf<Payment>()
            
            var userQuery = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection(Constants.COLLECTION_PAYMENTS).whereGreaterThan("updatedAt", lastSyncTime)
            
            val userSnapshot = userQuery.get(Source.DEFAULT).await()
            cloudPayments.addAll(userSnapshot.documents.mapNotNull { doc -> parseDocument(doc) })
            
            if (householdId != null) {
                var householdQuery = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection(Constants.COLLECTION_PAYMENTS).whereGreaterThan("updatedAt", lastSyncTime)
                
                val householdSnapshot = householdQuery.get(Source.DEFAULT).await()
                cloudPayments.addAll(
                    householdSnapshot.documents.mapNotNull { doc ->
                        parseDocument(doc)?.copy(isShared = true, householdId = householdId)
                    }
                )
            }
            
            // Eğer incremental geliyorsa, yereldeki diğer kayıtları silmeye kalkma (full sync değil)
            // Sadece full sync (lastSyncTime == 0) durumunda silme mantığını çalıştır veya silme işlemini isDeleted bayrağı ile yap
            if (lastSyncTime == 0L) {
                val cloudRemoteIds = cloudPayments.map { it.remoteId }
                val localPayments = paymentDao.getAllPaymentsRaw()
                val paymentsToDelete = localPayments.filter { local ->
                    val isCreatedByMe = local.createdBy == userId || local.createdBy.isNullOrEmpty()
                    !isCreatedByMe && local.remoteId.isNotEmpty() && local.remoteId !in cloudRemoteIds
                }
                if (paymentsToDelete.isNotEmpty()) {
                    paymentsToDelete.forEach { notificationHelper.cancelNotification(it) }
                    paymentDao.deleteAll(paymentsToDelete)
                }
            }

            // Toplu ekleme ve güncelleme için listeler
            val paymentsToInsert = mutableListOf<Payment>()
            val paymentsToUpdate = mutableListOf<Payment>()

            cloudPayments.forEach { cloud ->
                val existingLocal = paymentDao.getPaymentByRemoteId(cloud.remoteId)
                if (existingLocal == null) {
                    if (!cloud.isDeleted) paymentsToInsert.add(cloud)
                } else {
                    val localUpdatedAt = existingLocal.updatedAt ?: 0L
                    val cloudUpdatedAt = cloud.updatedAt ?: 0L

                    // Conflict Resolution
                    if (existingLocal.isDeleted && !cloud.isDeleted) {
                        if (cloud.completionDate != null) {
                            AppLogger.d("SyncManager", "Conflict: Local payment ${cloud.remoteId} is deleted, but cloud is PAID. Resurrecting.")
                            paymentsToUpdate.add(cloud.copy(id = existingLocal.id))
                        } else if (localUpdatedAt >= cloudUpdatedAt) {
                            AppLogger.d("SyncManager", "Skipping download update for payment ${cloud.remoteId} as local is DELETED")
                        } else {
                            paymentsToUpdate.add(cloud.copy(id = existingLocal.id))
                        }
                    } else if (localUpdatedAt > cloudUpdatedAt) {
                        AppLogger.d("SyncManager", "Skipping download update for payment ${cloud.remoteId} as local is newer")
                    } else if (localUpdatedAt == cloudUpdatedAt && cloudUpdatedAt != 0L && existingLocal.isSameContent(cloud)) {
                        // Aynı içerik, gereksiz işlem yapma
                    } else {
                        paymentsToUpdate.add(cloud.copy(id = existingLocal.id))
                    }
                }
            }
            
            // Batch insert/update
            if (paymentsToInsert.isNotEmpty()) {
                val ids = paymentDao.insertAll(paymentsToInsert)
                paymentsToInsert.forEachIndexed { index, p ->
                    val id = ids[index].toInt()
                    val insertedPayment = p.copy(id = id)
                    if (insertedPayment.isActive && !insertedPayment.isDeleted && insertedPayment.paymentDate > System.currentTimeMillis()) {
                        notificationHelper.scheduleNotification(insertedPayment)
                    }
                }
            }
            if (paymentsToUpdate.isNotEmpty()) {
                paymentDao.updateAll(paymentsToUpdate)
                paymentsToUpdate.forEach { p ->
                    if (p.isActive && !p.isDeleted && p.paymentDate > System.currentTimeMillis() && p.completionDate == null) {
                        notificationHelper.scheduleNotification(p)
                    } else if (!p.isActive || p.isDeleted || p.completionDate != null) {
                        notificationHelper.cancelNotification(p)
                    }
                }
            }

            // 2. Gelirleri İndir
            val cloudIncomes = mutableListOf<Income>()
            val userIncomeSnapshot = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection("incomes").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
            cloudIncomes.addAll(userIncomeSnapshot.documents.mapNotNull { doc -> parseIncomeDocument(doc) })
            if (householdId != null) {
                val householdIncomeSnapshot = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection("incomes").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
                cloudIncomes.addAll(
                    householdIncomeSnapshot.documents.mapNotNull { doc ->
                        parseIncomeDocument(doc)?.copy(isShared = true, householdId = householdId)
                    }
                )
            }
            
            if (lastSyncTime == 0L) {
                val cloudIncomeRemoteIds = cloudIncomes.map { it.remoteId }
                val localIncomes = incomeDao.getAllIncomesRaw()
                val incomesToDelete = localIncomes.filter { local ->
                    val isCreatedByMe = local.createdBy == userId || local.createdBy.isNullOrEmpty()
                    !isCreatedByMe && local.remoteId.isNotEmpty() && local.remoteId !in cloudIncomeRemoteIds
                }
                if (incomesToDelete.isNotEmpty()) incomeDao.deleteAll(incomesToDelete)
            }

            val incomesToInsert = mutableListOf<Income>()
            val incomesToUpdate = mutableListOf<Income>()

            cloudIncomes.forEach { cloud ->
                val existingLocal = incomeDao.getIncomeByRemoteId(cloud.remoteId)
                if (existingLocal == null) {
                    if (!cloud.isDeleted) incomesToInsert.add(cloud)
                } else {
                    val localUpdatedAt = existingLocal.updatedAt ?: 0L
                    val cloudUpdatedAt = cloud.updatedAt ?: 0L

                    if (existingLocal.isDeleted && !cloud.isDeleted && localUpdatedAt >= cloudUpdatedAt) {
                        AppLogger.d("SyncManager", "Skipping download update for income ${cloud.remoteId} as local is DELETED")
                    } else if (localUpdatedAt > cloudUpdatedAt) {
                        AppLogger.d("SyncManager", "Skipping download update for income ${cloud.remoteId} as local is newer")
                    } else {
                        incomesToUpdate.add(cloud.copy(id = existingLocal.id))
                    }
                }
            }
            
            if (incomesToInsert.isNotEmpty()) incomeDao.insertAll(incomesToInsert)
            if (incomesToUpdate.isNotEmpty()) {
                incomeDao.updateAll(incomesToUpdate)
            }

            // Kasa Hedef Verilerini İndir
            val userDoc = firestore.collection(Constants.COLLECTION_USERS).document(userId).get(Source.DEFAULT).await()
            if (userDoc.exists()) {
                val cloudGoalAmount = userDoc.getDouble(Constants.KEY_VAULT_GOAL_AMOUNT)?.toFloat() ?: 0f
                val cloudGoalMonths = userDoc.getLong(Constants.KEY_VAULT_GOAL_MONTHS)?.toInt() ?: 0
                val cloudGoalStart = userDoc.getLong(Constants.KEY_VAULT_GOAL_START_DATE) ?: 0L

                if (cloudGoalAmount > 0) {
                    val localGoalStart = prefs.getLong(Constants.KEY_VAULT_GOAL_START_DATE, 0L)
                    if (cloudGoalStart > localGoalStart) {
                        prefs.edit()
                            .putFloat(Constants.KEY_VAULT_GOAL_AMOUNT, cloudGoalAmount)
                            .putInt(Constants.KEY_VAULT_GOAL_MONTHS, cloudGoalMonths)
                            .putLong(Constants.KEY_VAULT_GOAL_START_DATE, cloudGoalStart)
                            .apply()
                    } else if (cloudGoalStart < localGoalStart && localGoalStart > 0) {
                        backgroundScope.launch { updateCurrentUserProfile() }
                    }
                } else {
                    prefs.edit()
                        .remove(Constants.KEY_VAULT_GOAL_AMOUNT)
                        .remove(Constants.KEY_VAULT_GOAL_MONTHS)
                        .remove(Constants.KEY_VAULT_GOAL_START_DATE)
                        .apply()
                }

                val notificationPrefKeys = listOf(
                    Constants.KEY_NOTIFY_NEW_EXPENSE,
                    Constants.KEY_NOTIFY_NEW_INCOME,
                    Constants.KEY_NOTIFY_PAYMENT_PAID,
                    Constants.KEY_NOTIFY_RECORD_UPDATED,
                    Constants.KEY_NOTIFY_RECORD_DELETED
                )
                val cloudNotifSettings = userDoc.get("notificationSettings") as? Map<String, Any>
                if (cloudNotifSettings != null) {
                    val prefix = "notif_${householdId ?: "default"}_"
                    notificationPrefKeys.forEach { key ->
                        val cloudVal = cloudNotifSettings[key] as? Boolean
                        if (cloudVal != null) {
                            prefs.edit().putBoolean(prefix + key, cloudVal).apply()
                        }
                    }
                }

                val cloudVisibility = userDoc.get(Constants.KEY_VAULT_VISIBILITY_PREFS) as? List<*>
                if (cloudVisibility != null) {
                    val visibilitySet = cloudVisibility.mapNotNull { it?.toString() }.toSet()
                    prefs.edit().putStringSet(Constants.KEY_VAULT_VISIBILITY_PREFS, visibilitySet).apply()
                }

                // Widget Ayarlarını İndir
                val cloudShowVehicles = userDoc.get(Constants.KEY_WIDGET_SHOW_VEHICLES) as? Boolean
                if (cloudShowVehicles != null) {
                    prefs.edit().putBoolean(Constants.KEY_WIDGET_SHOW_VEHICLES, cloudShowVehicles).apply()
                }
                val cloudShowChart = userDoc.get(Constants.KEY_WIDGET_SHOW_CHART) as? Boolean
                if (cloudShowChart != null) {
                    prefs.edit().putBoolean(Constants.KEY_WIDGET_SHOW_CHART, cloudShowChart).apply()
                }

                try {
                    val settingsPrefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE)
                    val cloudPreferred = userDoc.getLong(Constants.KEY_PREFERRED_DAY)?.toInt() ?: 0
                    if (cloudPreferred > 0) {
                        val localPreferred = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
                        if (cloudPreferred != localPreferred) {
                            settingsPrefs.edit().putInt(Constants.KEY_PREFERRED_DAY, cloudPreferred).apply()
                        }
                    }
                } catch (e: Exception) {}
            }

            // 3. Kasa Kayıtlarını İndir
            val cloudVaultItems = mutableListOf<VaultItem>()
            val userVaultSnapshot = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection("vault_items").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
            cloudVaultItems.addAll(userVaultSnapshot.documents.mapNotNull { doc -> parseVaultDocument(doc) })
            if (householdId != null) {
                val householdVaultSnapshot = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection("vault_items").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
                cloudVaultItems.addAll(
                    householdVaultSnapshot.documents.mapNotNull { doc ->
                        parseVaultDocument(doc)?.copy(isShared = true, householdId = householdId)
                    }
                )
            }
            
            if (lastSyncTime == 0L) {
                val cloudVaultRemoteIds = cloudVaultItems.map { it.remoteId }
                val localVaultItems = vaultDao.getAllVaultItemsSync()
                val vaultToDelete = localVaultItems.filter { local ->
                    val isCreatedByMe = local.createdBy == userId || local.createdBy.isNullOrEmpty()
                    !isCreatedByMe && local.remoteId.isNotEmpty() && local.remoteId !in cloudVaultRemoteIds
                }
                if (vaultToDelete.isNotEmpty()) vaultDao.deleteAll(vaultToDelete)
            }

            val vaultToInsert = mutableListOf<VaultItem>()
            val vaultToUpdate = mutableListOf<VaultItem>()

            cloudVaultItems.forEach { cloud ->
                val existingLocal = vaultDao.getVaultItemByRemoteId(cloud.remoteId)
                if (existingLocal == null) {
                    if (!cloud.isDeleted) vaultToInsert.add(cloud)
                } else {
                    val localUpdatedAt = existingLocal.updatedAt ?: 0L
                    val cloudUpdatedAt = cloud.updatedAt ?: 0L

                    if (existingLocal.isDeleted && !cloud.isDeleted && localUpdatedAt >= cloudUpdatedAt) {
                        AppLogger.d("SyncManager", "Skipping download update for vault ${cloud.remoteId} as local is DELETED")
                    } else if (localUpdatedAt > cloudUpdatedAt) {
                        AppLogger.d("SyncManager", "Skipping download update for vault ${cloud.remoteId} as local is newer")
                    } else {
                        vaultToUpdate.add(cloud.copy(id = existingLocal.id))
                    }
                }
            }
            
            if (vaultToInsert.isNotEmpty()) vaultDao.insertAll(vaultToInsert)
            if (vaultToUpdate.isNotEmpty()) {
                vaultDao.updateAll(vaultToUpdate)
            }

            // 4. Araçları İndir
            val cloudVehicles = mutableListOf<Vehicle>()
            val userVehicleSnapshot = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection("vehicles").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
            cloudVehicles.addAll(userVehicleSnapshot.documents.mapNotNull { doc -> parseVehicleDocument(doc) })
            
            if (householdId != null) {
                val householdVehicleSnapshot = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection("vehicles").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
                cloudVehicles.addAll(
                    householdVehicleSnapshot.documents.mapNotNull { doc ->
                        parseVehicleDocument(doc)?.copy(isShared = true, householdId = householdId)
                    }
                )
            }

            if (lastSyncTime == 0L) {
                val cloudVehicleRemoteIds = cloudVehicles.mapNotNull { it.remoteId }
                val localVehicles = vehicleDao.getAllVehiclesRawSync()
                val vehiclesToDelete = localVehicles.filter { local ->
                    val isCreatedByMe = local.createdBy == userId || local.createdBy.isNullOrEmpty()
                    !isCreatedByMe && !local.remoteId.isNullOrEmpty() && local.remoteId !in cloudVehicleRemoteIds
                }
                if (vehiclesToDelete.isNotEmpty()) vehicleDao.deleteAll(vehiclesToDelete)
            }

            val vehiclesToInsert = mutableListOf<Vehicle>()
            val vehiclesToUpdate = mutableListOf<Vehicle>()

            cloudVehicles.forEach { cloud ->
                val existingLocal = vehicleDao.getVehicleByRemoteId(cloud.remoteId ?: "")
                if (existingLocal == null) {
                    if (!cloud.isDeleted) vehiclesToInsert.add(cloud)
                } else {
                    val localUpdatedAt = existingLocal.updatedAt
                    val cloudUpdatedAt = cloud.updatedAt

                    if (existingLocal.isDeleted && !cloud.isDeleted && localUpdatedAt >= cloudUpdatedAt) {
                        AppLogger.d("SyncManager", "Skipping download update for vehicle ${cloud.remoteId} as local is DELETED")
                    } else if (localUpdatedAt > cloudUpdatedAt) {
                        AppLogger.d("SyncManager", "Skipping download update for vehicle ${cloud.remoteId} as local is newer")
                    } else {
                        vehiclesToUpdate.add(cloud.copy(id = existingLocal.id))
                    }
                }
            }

            if (vehiclesToInsert.isNotEmpty()) {
                vehiclesToInsert.forEach { vehicleDao.insertVehicle(it) }
            }
            if (vehiclesToUpdate.isNotEmpty()) {
                vehicleDao.updateAll(vehiclesToUpdate)
            }

            // 5. Bakımları İndir
            val cloudMaintenances = mutableListOf<VehicleMaintenance>()
            val userMaintenanceSnapshot = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection(Constants.COLLECTION_MAINTENANCES).whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
            val userMaintenanceDocs = userMaintenanceSnapshot.documents
            val householdMaintenanceDocs = if (householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection(Constants.COLLECTION_MAINTENANCES).whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await().documents
            } else {
                emptyList()
            }
            
            cloudMaintenances.addAll(userMaintenanceDocs.mapNotNull { parseMaintenanceDocument(it) })
            cloudMaintenances.addAll(householdMaintenanceDocs.mapNotNull { parseMaintenanceDocument(it) })

            val allMaintenanceDocs = userMaintenanceDocs + householdMaintenanceDocs

            cloudMaintenances.forEach { cloud ->
                val doc = allMaintenanceDocs.find { it.getString("remoteId") == cloud.remoteId }
                val vRemoteId = doc?.getString("vehicleRemoteId")
                val vehicle = vRemoteId?.let { vehicleDao.getVehicleByRemoteId(it) }
                if (vehicle != null) {
                    val maintenance = cloud.copy(vehicleId = vehicle.id)
                    val existing = vehicleDao.getMaintenanceByRemoteId(maintenance.remoteId ?: "")
                    if (existing == null) {
                        if (!maintenance.isDeleted) vehicleDao.insertMaintenance(maintenance)
                    } else {
                        val localUpdatedAt = existing.updatedAt
                        val cloudUpdatedAt = maintenance.updatedAt

                        if (existing.isDeleted && !maintenance.isDeleted && localUpdatedAt >= cloudUpdatedAt) {
                            AppLogger.d("SyncManager", "Skipping download update for maintenance ${maintenance.remoteId} as local is DELETED")
                        } else if (localUpdatedAt > cloudUpdatedAt) {
                            AppLogger.d("SyncManager", "Skipping download update for maintenance ${maintenance.remoteId} as local is newer")
                        } else {
                            vehicleDao.insertMaintenance(maintenance.copy(id = existing.id))
                        }
                    }
                }
            }

            // 6. Araç Masraflarını İndir
            val cloudVehicleExpenses = mutableListOf<VehicleExpense>()
            val userExpSnapshot = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection(Constants.COLLECTION_VEHICLE_EXPENSES).whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
            val userExpDocs = userExpSnapshot.documents
            val householdExpDocs = if (householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection(Constants.COLLECTION_VEHICLE_EXPENSES).whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await().documents
            } else {
                emptyList()
            }
            
            cloudVehicleExpenses.addAll(userExpDocs.mapNotNull { parseVehicleExpenseDocument(it) })
            cloudVehicleExpenses.addAll(householdExpDocs.mapNotNull { parseVehicleExpenseDocument(it) })

            val allExpDocs = userExpDocs + householdExpDocs

            cloudVehicleExpenses.forEach { cloud ->
                val doc = allExpDocs.find { it.getString("remoteId") == cloud.remoteId }
                val vRemoteId = doc?.getString("vehicleRemoteId")
                val mRemoteId = doc?.getString("maintenanceRemoteId")
                
                val vehicle = vRemoteId?.let { vehicleDao.getVehicleByRemoteId(it) }
                val maintenance = mRemoteId?.let { vehicleDao.getMaintenanceByRemoteId(it) }
                
                if (vehicle != null) {
                    val expense = cloud.copy(vehicleId = vehicle.id, maintenanceId = maintenance?.id)
                    val existing = vehicleDao.getExpenseByRemoteId(expense.remoteId ?: "")
                    if (existing == null) {
                        if (!expense.isDeleted) vehicleDao.insertExpense(expense)
                    } else {
                        val localUpdatedAt = existing.updatedAt
                        val cloudUpdatedAt = expense.updatedAt
                        
                        if (existing.isDeleted && !expense.isDeleted && localUpdatedAt >= cloudUpdatedAt) {
                            AppLogger.d("SyncManager", "Skipping download update for expense ${expense.remoteId} as local is DELETED")
                        } else if (localUpdatedAt > cloudUpdatedAt) {
                            AppLogger.d("SyncManager", "Skipping download update for expense ${expense.remoteId} as local is newer")
                        } else {
                            vehicleDao.insertExpense(expense.copy(id = existing.id))
                        }
                    }
                }
            }

            // 7. Araç Hatırlatıcılarını İndir
            val cloudReminders = mutableListOf<VehicleServiceReminder>()
            val userReminderSnapshot = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .collection("vehicle_services").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await()
            val userReminderDocs = userReminderSnapshot.documents
            val householdReminderDocs = if (householdId != null) {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection("vehicle_services").whereGreaterThan("updatedAt", lastSyncTime).get(Source.DEFAULT).await().documents
            } else {
                emptyList()
            }
            
            cloudReminders.addAll(userReminderDocs.mapNotNull { parseReminderDocument(it) })
            cloudReminders.addAll(householdReminderDocs.mapNotNull { parseReminderDocument(it) })

            val allReminderDocs = userReminderDocs + householdReminderDocs

            cloudReminders.forEach { cloud ->
                val doc = allReminderDocs.find { it.getString("remoteId") == cloud.remoteId }
                val vRemoteId = doc?.getString("vehicleRemoteId")
                val vehicle = vRemoteId?.let { vehicleDao.getVehicleByRemoteId(it) }

                if (vehicle != null) {
                    val mRemoteId = doc.getString("maintenanceRemoteId")
                    val maintenance = mRemoteId?.let { vehicleDao.getMaintenanceByRemoteId(it) }
                    
                    val reminder = cloud.copy(
                        vehicleId = vehicle.id, 
                        maintenanceId = maintenance?.id, 
                        maintenanceRemoteId = mRemoteId
                    )
                    val existing = vehicleDao.getReminderByRemoteId(reminder.remoteId ?: "")
                    if (existing == null) {
                        if (!reminder.isDeleted) vehicleDao.insertReminder(reminder)
                    } else {
                        val localUpdatedAt = existing.updatedAt
                        val cloudUpdatedAt = reminder.updatedAt

                        if (reminder.isDeleted) {
                            vehicleDao.deleteReminder(existing)
                        } else if (localUpdatedAt > cloudUpdatedAt) {
                            AppLogger.d("SyncManager", "Skipping download update for reminder ${reminder.remoteId} as local is newer")
                        } else {
                            val toUpdate = reminder.copy(
                                id = existing.id,
                                maintenanceId = maintenance?.id ?: existing.maintenanceId,
                                maintenanceRemoteId = mRemoteId ?: existing.maintenanceRemoteId
                            )
                            vehicleDao.insertReminder(toUpdate)
                        }
                    }
                }
            }

            // Senkronizasyon başarılı, zaman damgasını güncelle
            prefs.edit().putLong(Constants.KEY_LAST_SYNC_TIME, currentSyncStartTime).apply()

        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error downloading from cloud", e)
            _syncError.emit("Buluttaki veriler alınamadı: ${e.localizedMessage}")
        } finally {
            decrementSync()
        }
    }

    suspend fun syncVaultItemsToCloud(vaultItems: List<VaultItem>) = withContext(NonCancellable) {
        val userId = getUserId() ?: return@withContext
        val currentHouseholdId = getHouseholdId()

        vaultItems.chunked(500).forEach { chunk ->
            val batch = firestore.batch()
            chunk.forEach { vaultItem ->
                val hId = if (vaultItem.householdId.isNullOrBlank()) null else vaultItem.householdId
                val targetHouseholdId = hId ?: currentHouseholdId
                val isActuallyShared = vaultItem.isShared && !targetHouseholdId.isNullOrBlank()
                
                AppLogger.d("SyncManager", ">>> BATCH SYNC VAULT: ${vaultItem.remoteId} (Shared: $isActuallyShared, TargetHId: $targetHouseholdId)")
                
                val v = vaultItem.copy(
                    createdBy = vaultItem.createdBy ?: userId,
                    householdId = if (isActuallyShared) targetHouseholdId else null,
                    isShared = isActuallyShared,
                    updatedAt = vaultItem.updatedAt ?: System.currentTimeMillis()
                )

                // OPTİMİZASYON: Sadece verinin yeri değiştiyse eski yerden silme yap
                if (!isActuallyShared && vaultItem.isShared && !vaultItem.householdId.isNullOrBlank()) { // Paylaşımlıdan Bireysele geçti
                    val oldHouseholdDoc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                        .document(vaultItem.householdId!!).collection("vault_items").document(v.remoteId)
                    batch.delete(oldHouseholdDoc)
                } else if (isActuallyShared && !vaultItem.isShared) { // Bireyselinden Paylaşımlıya geçti
                    val personalDoc = firestore.collection(Constants.COLLECTION_USERS)
                        .document(userId).collection("vault_items").document(v.remoteId)
                    batch.delete(personalDoc)
                }

                val docRef = if (isActuallyShared && !targetHouseholdId.isNullOrBlank()) {
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(targetHouseholdId!!).collection("vault_items").document(v.remoteId)
                } else {
                    firestore.collection(Constants.COLLECTION_USERS).document(userId).collection("vault_items").document(v.remoteId)
                }
                
                batch.set(docRef, v.toMap(), SetOptions.merge())
            }
            
            try {
                retryWithBackoff { batch.commit().await() }
                AppLogger.d("SyncManager", "Chunked batch synced ${chunk.size} vault items successfully")
            } catch (e: Exception) {
                AppLogger.e("SyncManager", "Error in vault item chunked batch sync", e)
            }
        }
    }

    suspend fun createHousehold(name: String): Pair<String?, String> {
        // Kullanıcı oturum kontrolü
        val currentUser = auth.currentUser
            ?: return Pair(null, "Grup oluşturulamadı")
        val userId = currentUser.uid
        val email = currentUser.email ?: currentUser.providerData.firstOrNull()?.email ?: "Bilinmeyen"
        val householdId = UUID.randomUUID().toString().substring(0, 8).uppercase()

        AppLogger.d("SyncManager", "createHousehold başlıyor. userId=$userId email=$email householdId=$householdId")

        return try {
            // 1. Kullanıcı dokümanı var mı kontrol et, yoksa oluştur (update için gerekli)
            val userRef = firestore.collection(Constants.COLLECTION_USERS).document(userId)
            val userProfile = mutableMapOf<String, Any>(
                "email" to email,
                "lastActive" to System.currentTimeMillis(),
                "uid" to userId
            )
            currentUser.displayName?.takeIf { it.isNotBlank() }?.let { userProfile["displayName"] = it }
            currentUser.photoUrl?.toString()?.takeIf { it.isNotBlank() }?.let { userProfile["photoUrl"] = it }

            AppLogger.d("SyncManager", "Adım 1: Kullanıcı dokümanı yazılıyor...")
            userRef.set(userProfile, SetOptions.merge()).await()
            AppLogger.d("SyncManager", "Adım 1 tamamlandı.")

            // 2. Household dokümanını oluştur
            val adminDisplayName = currentUser.displayName ?: email.substringBefore("@").ifBlank { "Yonetici" }
            val adminPhotoUrl = currentUser.photoUrl?.toString() ?: ""
            val adminMemberData = hashMapOf(
                "uid" to userId,
                "email" to email,
                "displayName" to adminDisplayName,
                "photoUrl" to adminPhotoUrl,
                "isAdmin" to true,
                "joinedAt" to System.currentTimeMillis()
            )

            val householdData = hashMapOf(
                "name" to name,
                "admin" to userId,
                "adminEmail" to email,
                "adminDisplayName" to adminDisplayName,
                "admins" to listOf(userId),
                "memberUids" to listOf(userId),
                "memberProfiles" to mapOf(userId to adminMemberData),
                Constants.KEY_VAULT_AUTHORIZED_USERS to listOf(userId),
                "createdAt" to System.currentTimeMillis()
            )
            AppLogger.d("SyncManager", "Adım 2: Household yazılıyor -> households/$householdId")
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                .set(householdData).await()
            AppLogger.d("SyncManager", "Adım 2 tamamlandı.")

            // 2.1 Üye profilini household alt koleksiyonuna ekle.
            // Bazı rule setlerinde subcollection yazımı kısıtlı olabilir; ana oluşturmayı bozmasın.
            try {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .collection("members").document(userId)
                    .set(adminMemberData, SetOptions.merge()).await()
            } catch (memberWriteError: Exception) {
                AppLogger.w("SyncManager", "members alt koleksiyonu yazılamadı, grup yine de oluşturuldu.", memberWriteError)
            }

            // 3. Kullanıcı dokümanına household_id'yi set ile ekle (update yerine - doküman garantili var)
            AppLogger.d("SyncManager", "Adım 3: Kullanıcı dokümanına household_id ekleniyor...")
            userRef.set(mapOf(Constants.KEY_HOUSEHOLD_ID to householdId), SetOptions.merge()).await()
            AppLogger.d("SyncManager", "Adım 3 tamamlandı.")

            // FCM Subscription
            FirebaseMessaging.getInstance().subscribeToTopic("household_$householdId")
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) AppLogger.d("SyncManager", "FCM: Subscribed to topic household_$householdId after creation")
                }

            // 4. Sunucu doğrulaması teşhis amaçlıdır; read kuralı kısıtlıysa oluşturmayı bozmayız.
            try {
                // Bildirim Ayarlarını Başlat (Grup sahibi için varsayılanlar)
                val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                val prefix = "notif_${householdId}_"
                prefs.edit()
                    .putBoolean(prefix + Constants.KEY_NOTIFY_NEW_EXPENSE, false)
                    .putBoolean(prefix + Constants.KEY_NOTIFY_NEW_INCOME, false)
                    .putBoolean(prefix + Constants.KEY_NOTIFY_PAYMENT_PAID, true) // Varsayılan: Ödeme yapıldı bildirimi AÇIK
                    .putBoolean(prefix + Constants.KEY_NOTIFY_RECORD_DELETED, false)
                    .putBoolean(prefix + Constants.KEY_NOTIFY_RECORD_UPDATED, false)
                    .apply()

                AppLogger.d("SyncManager", "Adım 4: Sunucu doğrulaması yapılıyor (Source.SERVER)...")
                val verification = firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                    .document(householdId).get(Source.SERVER).await()
                if (!verification.exists()) {
                    AppLogger.w("SyncManager", "Household server doğrulamasında görünmedi: $householdId")
                } else {
                    AppLogger.d("SyncManager", "Adım 4 tamamlandı. Household sunucuda doğrulandı!")
                }
            } catch (verifyError: Exception) {
                AppLogger.w("SyncManager", "Sunucu doğrulaması atlandı (read kuralı/bağlantı): ${verifyError.message}")
            }

            // 5. Yerel SharedPreferences'ı güncelle
            context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(Constants.KEY_HOUSEHOLD_ID, householdId)
                .putLong("local_joined_at", System.currentTimeMillis())
                .apply()

            // Yeni oluşturulan gruba anında dinleyicileri başlat (uygulama yeniden başlatılmadan shared veriler görünür olsun)
            try {
                startRealTimeSync(backgroundScope, householdId)
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "createHousehold: startRealTimeSync çağrısı başarısız", e)
            }

            AppLogger.d("SyncManager", "✅ Household başarıyla oluşturuldu: $householdId")
            Pair(householdId, "Aile grubu başarıyla oluşturuldu.")

        } catch (e: Exception) {
            AppLogger.e("SyncManager", "❌ createHousehold HATA: ${e.javaClass.simpleName}: ${e.message}", e)
            Pair(null, "Grup oluşturulamadı")
        }
    }

    suspend fun isAdmin(): Boolean {
        val userId = getUserId() ?: return false
        val householdId = getHouseholdId() ?: return false

        // Hızlı yerel önbellek kontrolü: eğer daha önce admin olduğu kayıtlıysa hemen true dön
        try {
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            if (!householdId.isNullOrBlank() && prefs.getBoolean("is_admin_for_${householdId}", false)) return true
        } catch (_: Exception) {}

        // Öncelikle sunucudan kontrol etmeye çalış, eğer izin/erişim hatası alırsak cache'e düş
        try {
            val doc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get(Source.SERVER).await()
            val admins = (doc.get("admins") as? List<*>)?.mapNotNull { it?.toString() } ?: listOfNotNull(doc.getString("admin"))
            if (userId in admins) {
                try { context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("is_admin_for_${householdId}", true).apply() } catch (_: Exception) {}
                return true
            }

            // Ayrıca memberProfiles içindeki isAdmin bayrağını da kontrol et (bazı kurallarda admins dizisi okunamıyor olabilir)
            try {
                val memberProfiles = doc.get("memberProfiles") as? Map<*, *>
                val profile = memberProfiles?.get(userId) as? Map<*, *>
                if (profile?.get("isAdmin") as? Boolean == true) {
                    try { context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("is_admin_for_${householdId}", true).apply() } catch (_: Exception) {}
                    return true
                }
            } catch (_: Exception) {}

            return false
        } catch (e: Exception) {
            AppLogger.w("SyncManager", "isAdmin server read failed, falling back to cache: ${e.message}")
            try {
                val doc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get(Source.CACHE).await()
                val admins = (doc.get("admins") as? List<*>)?.mapNotNull { it?.toString() } ?: listOfNotNull(doc.getString("admin"))
                if (userId in admins) {
                    try { context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("is_admin_for_${householdId}", true).apply() } catch (_: Exception) {}
                    return true
                }

                val memberProfiles = try { doc.get("memberProfiles") as? Map<*, *> } catch (_: Exception) { null }
                val profile = memberProfiles?.get(userId) as? Map<*, *>
                if (profile?.get("isAdmin") as? Boolean == true) {
                    try { context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("is_admin_for_${householdId}", true).apply() } catch (_: Exception) {}
                    return true
                }

                return false
            } catch (e2: Exception) {
                AppLogger.w("SyncManager", "isAdmin cache read failed: ${e2.message}")
                return false
            }
        }
    }

    suspend fun setMemberAdmin(memberUid: String, makeAdmin: Boolean): Pair<Boolean, String> {
        if (!isAdmin()) return Pair(false, "Sadece yöneticiler yetki verebilir.")
        val householdId = getHouseholdId() ?: return Pair(false, "Gruba bağlı değilsiniz.")
        
        return try {
            AppLogger.i("SyncManager", "setMemberAdmin: Başlıyor memberUid=$memberUid makeAdmin=$makeAdmin")
            val docRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
            val doc = docRef.get().await()
            val admins = (doc.get("admins") as? List<String> ?: listOf(doc.getString("admin") ?: "")).toMutableList()
            
            if (makeAdmin) {
                if (memberUid !in admins) admins.add(memberUid)
                
                // Household document'i güncelle
                docRef.update("admins", admins).await()
                docRef.update(FieldPath.of("memberProfiles", memberUid, "isAdmin"), true).await()
                
                // Yönetici yapıldığında varsayılan olarak kasa yetkisi de ver
                docRef.update(Constants.KEY_VAULT_AUTHORIZED_USERS, FieldValue.arrayUnion(memberUid)).await()
                
                // Members collection'ını güncelle
                docRef.collection("members").document(memberUid)
                    .set(mapOf("isAdmin" to true), SetOptions.merge()).await()
                
                AppLogger.i("SyncManager", "setMemberAdmin: Admin yetkisi verildi")
                Pair(true, "Yönetici yetkisi verildi.")
            } else {
                if (admins.size <= 1 && memberUid in admins) {
                    return Pair(false, "Grupta en az bir yönetici bulunmalıdır. Başka bir yönetici atamadan yetkinizi devredemezsiniz.")
                }
                admins.remove(memberUid)
                
                // Household document'i güncelle
                docRef.update("admins", admins).await()
                docRef.update(FieldPath.of("memberProfiles", memberUid, "isAdmin"), false).await()
                
                if (memberUid == doc.getString("admin") && admins.isNotEmpty()) {
                    docRef.update("admin", admins[0]).await()
                }
                
                // Members collection'ını güncelle
                docRef.collection("members").document(memberUid)
                    .set(mapOf("isAdmin" to false), SetOptions.merge()).await()
                
                AppLogger.i("SyncManager", "setMemberAdmin: Admin yetkisi alındı")
                Pair(true, "Yönetici yetkisi alındı.")
            }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "setMemberAdmin error: ${e.message}", e)
            Pair(false, "Hata: ${e.message}")
        }
    }

    suspend fun updateHouseholdName(newName: String): Boolean {
        if (!isAdmin()) return false
        val householdId = getHouseholdId() ?: return false
        return try { firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).update("name", newName).await(); true } catch (e: Exception) { false }
    }

    suspend fun sendInvitation(toEmail: String): Pair<Boolean, String> {
        if (!isAdmin()) return Pair(false, "Sadece yöneticiler davet gönderebilir.")
        val fromUid = getUserId() ?: return Pair(false, "Oturum açılmadı.")
        val householdId = getHouseholdId() ?: return Pair(false, "Bir gruba bağlı değilsiniz.")
        val normalizedEmail = toEmail.trim().lowercase()
        if (normalizedEmail.isBlank()) return Pair(false, "Geçerli bir e-posta adresi girin.")
        if (normalizedEmail == (getUserEmail()?.lowercase())) {
            return Pair(false, "Kendinize davet gönderemezsiniz.")
        }

        var validMemberUids = emptySet<String>()

        // Adım 0: Kendi household içinde e-posta zaten var mı? (en güvenilir/ucuz kontrol)
        try {
            val householdDoc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                .document(householdId)
                .get().await()

            val memberUids = (householdDoc.get("memberUids") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
            val adminUid = householdDoc.getString("admin")
            validMemberUids = memberUids.toSet() + listOfNotNull(adminUid)

            val memberProfiles = householdDoc.get("memberProfiles") as? Map<*, *>
            val inProfiles = memberProfiles?.entries
                ?.filter { it.key?.toString() in validMemberUids }
                ?.mapNotNull { it.value as? Map<*, *> }
                ?.any { (it["email"] as? String)?.trim()?.lowercase() == normalizedEmail }
                ?: false

            if (inProfiles) return Pair(false, "Bu kullanıcı zaten grubunuzda.")

            val membersSnapshot = try {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                    .document(householdId)
                    .collection("members")
                    .whereEqualTo("email", normalizedEmail)
                    .limit(1)
                    .get().await()
            } catch (_: Exception) { null }
            
            if (membersSnapshot != null && !membersSnapshot.isEmpty) {
                val foundUid = membersSnapshot.documents[0].id
                if (foundUid in validMemberUids) {
                    return Pair(false, "Bu kullanıcı zaten grubunuzda.")
                }
            }
        } catch (e: Exception) {
            AppLogger.w("SyncManager", "Household içi üyelik kontrolü atlandı: ${e.message}")
        }

        // Adım 1: Kullanıcı varlık ve grup kontrolü
        // Sorgu başarılıysa kesin kontrol yapılır; sorgu permission/rules nedeniyle başarısızsa
        // davet akışı tamamen durdurulmaz.
        var targetUidForKick: String? = null
        try {
            var userQuery = firestore.collection(Constants.COLLECTION_USERS)
                .whereEqualTo("email", normalizedEmail)
                .limit(1)
                .get().await()

            if (userQuery.isEmpty && toEmail.trim() != normalizedEmail) {
                userQuery = firestore.collection(Constants.COLLECTION_USERS)
                    .whereEqualTo("email", toEmail.trim())
                    .limit(1)
                    .get().await()
            }

            if (!userQuery.isEmpty) {
                val targetUserDoc = userQuery.documents[0]
                targetUidForKick = targetUserDoc.id
                val targetHouseholdId = targetUserDoc.getString(Constants.KEY_HOUSEHOLD_ID)
                if (!targetHouseholdId.isNullOrEmpty()) {
                    if (targetHouseholdId == householdId) {
                        if (validMemberUids.isNotEmpty() && targetUidForKick !in validMemberUids) {
                            AppLogger.d("SyncManager", "User has householdId but not in memberUids. Allowing invite.")
                        } else {
                            return Pair(false, "Bu kullanıcı zaten grubunuzda.")
                        }
                    } else {
                        return Pair(false, "Bu kullanıcı zaten başka bir gruba dahil.")
                    }
                }
            }
        } catch (e: Exception) {
            AppLogger.w("SyncManager", "Kullanıcı doğrulama atlandı, davet akışı devam ediyor: ${e.message}")
        }

        // Adım 2: Bekleyen davet tekrar kontrolü (izin yoksa atla)
        try {
            val pendingCheck = firestore.collection(Constants.COLLECTION_INVITATIONS)
                .whereEqualTo("toEmail", normalizedEmail)
                .whereEqualTo("householdId", householdId)
                .whereEqualTo("status", "pending")
                .get().await()
            if (!pendingCheck.isEmpty) return Pair(false, "Bu e-posta adresine zaten bekleyen bir davet gönderildi.")
        } catch (e: Exception) {
            AppLogger.w("SyncManager", "Bekleyen davet kontrolünde izin hatası, devam ediliyor: ${e.message}")
        }

        // Adım 3: Grup adını al
        val householdName = try {
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                .document(householdId).get().await()
                .getString("name") ?: "Aile Grubu"
        } catch (e: Exception) { "Aile Grubu" }

        // Adım 4: Kick listesinden temizle (kritik değil, izin yoksa atla)
        if (targetUidForKick != null) {
            try {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                    .document(householdId)
                    .update("kickedUids", FieldValue.arrayRemove(targetUidForKick))
                    .await()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "kickedUids temizleme hatası: ${e.message}")
            }
        }

        // Adım 5: Daveti oluştur (kritik adım)
        return try {
            val invitationData = mapOf(
                "toEmail" to normalizedEmail,
                "fromUid" to fromUid,
                "fromEmail" to (getUserEmail() ?: ""),
                "householdId" to householdId,
                "householdName" to householdName,
                "status" to "pending",
                "sentAt" to System.currentTimeMillis()
            )
            firestore.collection(Constants.COLLECTION_INVITATIONS).add(invitationData).await()
            Pair(true, "Davet başarıyla gönderildi!")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Davet oluşturma hatası", e)
            Pair(false, "Davet gönderilemedi. Lütfen internet bağlantınızı kontrol edip tekrar deneyin.")
        }
    }

    suspend fun getPendingInvitations(): List<Map<String, Any>> {
        val email = getUserEmail()?.lowercase() ?: return emptyList()
        return try {
            val snapshot = firestore.collection(Constants.COLLECTION_INVITATIONS).whereEqualTo("toEmail", email).whereEqualTo("status", "pending").get().await()
            snapshot.documents.mapNotNull { it.data?.plus("id" to it.id) }
        } catch (e: Exception) { emptyList() }
    }

    suspend fun getSentInvitations(): List<Map<String, Any>> {
        val householdId = getHouseholdId() ?: return emptyList()
        return try {
            val snapshot = firestore.collection(Constants.COLLECTION_INVITATIONS)
                .whereEqualTo("householdId", householdId)
                .whereEqualTo("status", "pending")
                .get().await()
            snapshot.documents.mapNotNull { it.data?.plus("id" to it.id) }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Sent invitations fetch failed", e)
            emptyList()
        }
    }

    suspend fun cancelInvitation(invitationId: String): Boolean {
        if (!isAdmin()) return false
        return try {
            firestore.collection(Constants.COLLECTION_INVITATIONS).document(invitationId).delete().await()
            true
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Invitation cancellation failed", e)
            false
        }
    }

    suspend fun respondToInvitation(invitationId: String, accept: Boolean): Boolean {
        val userId = getUserId() ?: return false

        return try {
            val invitationRef = firestore.collection(Constants.COLLECTION_INVITATIONS).document(invitationId)
            val invitation = invitationRef.get().await()
            val householdId = invitation.getString("householdId")

            if (!accept) {
                try {
                    invitationRef.update("status", "rejected").await()
                } catch (e: Exception) {
                    AppLogger.w("SyncManager", "Davet reject status güncellenemedi", e)
                }
                return true
            }

            if (householdId.isNullOrBlank()) return false

            // Bildirim Ayarlarını Sıfırla (Sadece ödeme bildirimi açık)
            val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val prefix = "notif_${householdId}_"
            prefs.edit()
                .putBoolean(prefix + Constants.KEY_NOTIFY_NEW_EXPENSE, false)
                .putBoolean(prefix + Constants.KEY_NOTIFY_NEW_INCOME, false)
                .putBoolean(prefix + Constants.KEY_NOTIFY_PAYMENT_PAID, true)
                .putBoolean(prefix + Constants.KEY_NOTIFY_RECORD_DELETED, false)
                .putBoolean(prefix + Constants.KEY_NOTIFY_RECORD_UPDATED, false)
                .apply()

            // Yerel household bilgisini en baştan senkronla, yeni grubun ID ve katılım tarihini atayarak
            // okuma dinleyicilerinin gruptan anında atmasını engelle (15 saniye grace period için)
            context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(Constants.KEY_HOUSEHOLD_ID, householdId)
                .putLong("local_joined_at", System.currentTimeMillis())
                .apply()

            val resolvedDisplayName = resolveCurrentUserDisplayName()

            // Profil güncelleme kritik değil; başarısız olsa da kabul akışını durdurma.
            try {
                updateCurrentUserProfile()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "Profil güncelleme başarısız, akış devam ediyor", e)
            }

            // Kritik adım: kullanıcıyı gruba bağla ve household memberUids arrayine ekle (Tek bir Transaction/Batch içinde)
            try {
                val batch = firestore.batch()
                
                val userRef = firestore.collection(Constants.COLLECTION_USERS).document(userId)
                val userUpdates = mapOf(
                    Constants.KEY_HOUSEHOLD_ID to householdId,
                    "removalNotice" to com.google.firebase.firestore.FieldValue.delete()
                )
                batch.set(userRef, userUpdates, com.google.firebase.firestore.SetOptions.merge())

                val hDocRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                batch.update(hDocRef, "memberUids", com.google.firebase.firestore.FieldValue.arrayUnion(userId))

                batch.commit().await()

                // FCM Subscription
                FirebaseMessaging.getInstance().subscribeToTopic("household_$householdId")
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) AppLogger.d("SyncManager", "FCM: Subscribed to topic household_$householdId after joining")
                    }
            } catch (e: Exception) {
                AppLogger.e("SyncManager", "Kritik grup bağlama işlemi başarısız", e)
                // Hata durumunda SharedPreferences'ı geri alabiliriz ya da return edebiliriz.
            }

            // Kalan adımlar best-effort: birinde hata olsa bile kullanıcı artık grupta.
            try {
                invitationRef.update(
                    mapOf(
                        "status" to "accepted",
                        "acceptedByUid" to userId,
                        "acceptedByEmail" to (getUserEmail() ?: ""),
                        "acceptedByName" to resolvedDisplayName,
                        "acceptedAt" to System.currentTimeMillis()
                    )
                ).await()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "Invitation status accepted güncellenemedi", e)
            }

            val hDocRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
            
            val currentUser = auth.currentUser
            val memberData = hashMapOf(
                "uid" to userId,
                "email" to (getUserEmail() ?: "Bilinmeyen"),
                "displayName" to resolvedDisplayName,
                "photoUrl" to (currentUser?.photoUrl?.toString() ?: ""),
                "isAdmin" to false,
                "joinedAt" to System.currentTimeMillis()
            )
            try {
                hDocRef.collection("members").document(userId)
                    .set(memberData, SetOptions.merge()).await()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "members alt koleksiyonu güncellenemedi", e)
            }

            try {
                hDocRef.update("memberProfiles.$userId", memberData).await()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "memberProfiles güncellenemedi", e)
            }

            try {
                val joinInfo = mapOf(
                    "userEmail" to (getUserEmail() ?: "Yeni bir üye"),
                    "timestamp" to System.currentTimeMillis()
                )
                hDocRef.update("lastMemberJoin", joinInfo).await()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "lastMemberJoin güncellenemedi", e)
            }

            // household_id artık kullanıcı dokümanında olduğu için household içindeki profil bilgisini
            // gerçek Google/Firebase adıyla tekrar senkronla.
            try {
                updateCurrentUserProfile()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "Kabul sonrası profil senkronu başarısız", e)
            }

            // Yeni katılım sonrası anında gerçek zamanlı dinleyicileri başlat (uygulamanın yeniden başlatılmasını beklemeyelim)
            try {
                startRealTimeSync(backgroundScope, householdId)
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "respondToInvitation: startRealTimeSync çağrısı başarısız", e)
            }

            true
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "respondToInvitation başarısız", e)
            false
        }
    }

    suspend fun leaveHousehold(deleteUserCreatedData: Boolean = false, explicitHouseholdId: String? = null): Boolean = withContext(NonCancellable) {
        try {
            val userId = auth.currentUser?.uid ?: return@withContext false
            val householdId = explicitHouseholdId ?: try {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).get().await().getString(Constants.KEY_HOUSEHOLD_ID)
            } catch (e: Exception) { null }
            
            // FCM Unsubscribe before clearing IDs
            if (householdId != null) {
                FirebaseMessaging.getInstance().unsubscribeFromTopic("household_$householdId")
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) AppLogger.d("SyncManager", "FCM: Unsubscribed from topic household_$householdId")
                    }
            }

            isSyncingEnabled = false
            stopRealTimeSync()
            
            withContext(Dispatchers.IO) {
                if (deleteUserCreatedData) {
                    paymentDao.deleteOthersSharedPayments(userId)
                    val myPayments = paymentDao.getMyPayments(userId)
                    myPayments.forEach { paymentDao.delete(it) }
                    
                    incomeDao.deleteOthersSharedIncomes(userId)
                    val myIncomes = incomeDao.getAllIncomesRaw().filter { it.createdBy == userId || it.createdBy.isNullOrEmpty() }
                    myIncomes.forEach { incomeDao.delete(it) }

                    val myVaultItems = vaultDao.getAllVaultItemsSync().filter { it.createdBy == userId || it.createdBy.isNullOrEmpty() }
                    myVaultItems.forEach { vaultDao.delete(it) }
                } else {
                    val all = paymentDao.getAllPaymentsRaw()
                    all.forEach { if(it.createdBy == null || it.createdBy.isEmpty()) paymentDao.update(it.copy(createdBy = userId)) }
                    paymentDao.deleteOthersSharedPayments(userId)
                    paymentDao.makeAllPaymentsIndividual(userId)
                    
                    val allIncomes = incomeDao.getAllIncomesRaw()
                    allIncomes.forEach { income ->
                        if (income.createdBy == userId || income.createdBy.isNullOrEmpty()) {
                            incomeDao.update(income.copy(isShared = false, householdId = null, createdBy = userId))
                        } else if (income.isShared) {
                            incomeDao.delete(income)
                        }
                    }

                    val allVaultItems = vaultDao.getAllVaultItemsSync()
                    allVaultItems.forEach { vaultItem ->
                        if (vaultItem.createdBy == userId || vaultItem.createdBy.isNullOrEmpty()) {
                            vaultDao.update(vaultItem.copy(householdId = null, createdBy = userId))
                        } else if (!vaultItem.householdId.isNullOrEmpty()) {
                            vaultDao.delete(vaultItem)
                        }
                    }
                }
            }
            
            if (householdId != null) {
                try {
                    if (deleteUserCreatedData) {
                        deleteUserPaymentsFromHousehold(userId, householdId)
                        deleteUserIncomesFromHousehold(userId, householdId)
                        deleteUserVaultItemsFromHousehold(userId, householdId)
                        deleteUserVehiclesFromHousehold(userId, householdId)
                    } else {
                        uploadAllLocalToCloud()
                    }
                } catch (e: Exception) { AppLogger.e("SyncManager", "Cloud data cleanup error", e) }

                try {
                    val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                    val prefix = "notif_${householdId ?: "default"}_"
                    prefs.edit()
                        .remove(Constants.KEY_VAULT_AUTHORIZED_LOCAL)
                        .remove(Constants.KEY_VAULT_GOAL_AMOUNT)
                        .remove(Constants.KEY_VAULT_GOAL_MONTHS)
                        .remove(Constants.KEY_VAULT_GOAL_START_DATE)
                        .remove(prefix + Constants.KEY_NOTIFY_NEW_EXPENSE)
                        .remove(prefix + Constants.KEY_NOTIFY_NEW_INCOME)
                        .remove(prefix + Constants.KEY_NOTIFY_PAYMENT_PAID)
                        .remove(prefix + Constants.KEY_NOTIFY_RECORD_DELETED)
                        .remove(prefix + Constants.KEY_NOTIFY_RECORD_UPDATED)
                        .apply()

                    _isVaultAuthorized.value = true

                    val hDocRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    val hDoc = hDocRef.get().await()
                    
                    if (hDoc.exists()) {
                        val admins = (hDoc.get("admins") as? List<String> ?: listOf(hDoc.getString("admin") ?: "")).toMutableList()
                        
                        val updates = mutableMapOf<String, Any>(
                            "memberUids" to FieldValue.arrayRemove(userId),
                            "kickedUids" to FieldValue.arrayRemove(userId),
                            "memberProfiles.$userId" to FieldValue.delete(),
                            "lastMemberExit" to mapOf(
                                "userEmail" to (getUserEmail() ?: "Bir üye"),
                                "timestamp" to System.currentTimeMillis(),
                                "leftUid" to userId
                            )
                        )

                        try { hDocRef.collection("members").document(userId).delete().await() } catch (_: Exception) {}

                        try {
                            val myAcceptedInvitations = firestore.collection(Constants.COLLECTION_INVITATIONS)
                                .whereEqualTo("householdId", householdId)
                                .whereEqualTo("acceptedByUid", userId)
                                .get().await()
                            for (doc in myAcceptedInvitations.documents) {
                                doc.reference.update("status", "left", "leftAt", System.currentTimeMillis()).await()
                            }
                        } catch (_: Exception) {}

                        // Admin ve Kasa Yetkisi Devir Mantığı
                        val memberUidsRaw = hDoc.get("memberUids") as? List<*>
                        val remainingMemberUids = (memberUidsRaw?.mapNotNull { it?.toString() } ?: emptyList()).filter { it != userId }
                        val memberProfilesRaw = hDoc.get("memberProfiles") as? Map<String, Any>
                        val authorizedUsers = (hDoc.get(Constants.KEY_VAULT_AUTHORIZED_USERS) as? List<String> ?: emptyList()).toMutableList()
                        
                        val wasAuthorized = authorizedUsers.contains(userId)
                        if (wasAuthorized) {
                            authorizedUsers.remove(userId)
                        }

                        if (remainingMemberUids.isEmpty()) {
                            updates["admins"] = emptyList<String>()
                            updates[Constants.KEY_VAULT_AUTHORIZED_USERS] = emptyList<String>()
                        } else {
                            // 1. Kasa Yetkisi Devri: Eğer tek yetkili ayrılıyorsa, yetkiyi yöneticilere devret
                            if (wasAuthorized && authorizedUsers.isEmpty()) {
                                val remainingAdmins = admins.filter { it != userId }
                                val oldestAdminUid = remainingAdmins.minByOrNull { uid ->
                                    val profile = memberProfilesRaw?.get(uid) as? Map<*, *>
                                    (profile?.get("joinedAt") as? Long) ?: Long.MAX_VALUE
                                }
                                if (oldestAdminUid != null) {
                                    authorizedUsers.add(oldestAdminUid)
                                    AppLogger.i("SyncManager", "Vault authority transferred to admin: $oldestAdminUid")
                                }
                            }

                            // 2. Yönetici Devri ve Bağlı Kasa Yetkisi
                            if (userId in admins) {
                                admins.remove(userId)
                                if (admins.isEmpty()) {
                                    // Hiç yönetici kalmadı, en eski üyeyi bul ve onu admin + kasa yetkilisi yap
                                    val oldestMemberUid = remainingMemberUids.minByOrNull { uid ->
                                        val profile = memberProfilesRaw?.get(uid) as? Map<*, *>
                                        (profile?.get("joinedAt") as? Long) ?: Long.MAX_VALUE
                                    }

                                    if (oldestMemberUid != null) {
                                        updates["admins"] = listOf(oldestMemberUid)
                                        updates["admin"] = oldestMemberUid
                                        val profile = memberProfilesRaw?.get(oldestMemberUid) as? Map<*, *>
                                        updates["adminEmail"] = profile?.get("email")?.toString() ?: "Bilinmeyen"
                                        updates["memberProfiles.$oldestMemberUid.isAdmin"] = true
                                        
                                        // Yeni atanan yöneticiye kasa yetkisi ver (Sistem otomatik olarak yöneticiye güveniyor)
                                        if (!authorizedUsers.contains(oldestMemberUid)) {
                                            authorizedUsers.add(oldestMemberUid)
                                        }
                                        
                                        try { hDocRef.collection("members").document(oldestMemberUid).update("isAdmin", true).await() } catch (_: Exception) {}
                                    }
                                } else {
                                    updates["admins"] = admins
                                }
                            }
                            updates[Constants.KEY_VAULT_AUTHORIZED_USERS] = authorizedUsers
                        }
                        
                        try {
                            hDocRef.update(updates).await()
                        } catch (e: Exception) {
                            AppLogger.w("SyncManager", "Error updating household leaving state", e)
                        }
                    }
                } catch (e: Exception) {}

                try {
                    firestore.collection(Constants.COLLECTION_USERS).document(userId)
                        .update(Constants.KEY_HOUSEHOLD_ID, FieldValue.delete())
                        .await()
                } catch (e: Exception) {}
            }
            
            context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(Constants.KEY_HOUSEHOLD_ID).apply()
            
            true
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Fatal error leaving household", e)
            true
        } finally {
            isSyncingEnabled = true 
        }
    }

    suspend fun cleanUpAfterRemoval(oldHouseholdId: String? = null) {
        val userId = getUserId() ?: return
        
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val currentLocalId = prefs.getString(Constants.KEY_HOUSEHOLD_ID, null)

        // Eğer kullanıcı çoktan başka bir gruba geçtiyse yerel verilerini ve DB'sini silme!
        if (oldHouseholdId != null && !currentLocalId.isNullOrEmpty() && currentLocalId != oldHouseholdId) {
            AppLogger.d("SyncManager", "cleanUpAfterRemoval skipped because user is already in a new group: $currentLocalId vs $oldHouseholdId")
            return
        }

        // Bildirim Ayarlarını Temizle
        val householdIdToClean = oldHouseholdId ?: currentLocalId
        if (householdIdToClean != null) {
            // FCM Unsubscribe
            FirebaseMessaging.getInstance().unsubscribeFromTopic("household_$householdIdToClean")
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) AppLogger.d("SyncManager", "FCM: Unsubscribed from topic household_$householdIdToClean (removal)")
                }

            val prefix = "notif_${householdIdToClean}_"
            prefs.edit()
                .remove(prefix + Constants.KEY_NOTIFY_NEW_EXPENSE)
                .remove(prefix + Constants.KEY_NOTIFY_NEW_INCOME)
                .remove(prefix + Constants.KEY_NOTIFY_PAYMENT_PAID)
                .remove(prefix + Constants.KEY_NOTIFY_RECORD_DELETED)
                .remove(prefix + Constants.KEY_NOTIFY_RECORD_UPDATED)
                .apply()
        }

        isSyncingEnabled = false
        stopRealTimeSync()
        
        // Önce local verileri bireysel moda çevir
        withContext(Dispatchers.IO) {
            val all = paymentDao.getAllPaymentsRaw()
            all.forEach { if(it.createdBy == null || it.createdBy.isEmpty()) paymentDao.update(it.copy(createdBy = userId)) }
            paymentDao.deleteOthersSharedPayments(userId)
            paymentDao.makeAllPaymentsIndividual(userId)
            
            incomeDao.deleteOthersSharedIncomes(userId)
            incomeDao.makeAllIncomesIndividual(userId)

            val allVaultItems = vaultDao.getAllVaultItemsSync()
            allVaultItems.forEach { vaultItem ->
                if (vaultItem.createdBy == userId || vaultItem.createdBy.isNullOrEmpty()) {
                    vaultDao.update(vaultItem.copy(householdId = null, createdBy = userId))
                } else if (!vaultItem.householdId.isNullOrEmpty()) {
                    vaultDao.delete(vaultItem)
                }
            }

            // Araçlar ve ilgili alt veriler için temizlik
            vehicleDao.deleteOthersSharedVehicles(userId)
            vehicleDao.makeAllVehiclesIndividual()

            val allVehicles = vehicleDao.getAllVehiclesRawSync()
            allVehicles.forEach { vehicle ->
                if (vehicle.createdBy == userId || vehicle.createdBy.isNullOrEmpty()) {
                    // Kendi aracımız, householdId temizle
                    if (vehicle.householdId != null) {
                        vehicleDao.updateVehicle(vehicle.copy(householdId = null, isShared = false))
                    }
                }
            }
        }

        // Buluttaki householdId'yi temizle (eğer hala temizlenmemişse ve yeni bir gruba ait değilse)
        try {
            val dbId = firestore.collection(Constants.COLLECTION_USERS).document(userId).get().await().getString(Constants.KEY_HOUSEHOLD_ID)
            if (dbId.isNullOrEmpty() || dbId == oldHouseholdId) {
                firestore.collection(Constants.COLLECTION_USERS).document(userId)
                    .update(Constants.KEY_HOUSEHOLD_ID, FieldValue.delete())
                    .await()
            }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error clearing householdId from user doc during self-cleanup", e)
        }

        // SharedPreferences temizle
        if (currentLocalId.isNullOrEmpty() || currentLocalId == oldHouseholdId) {
            prefs.edit().remove(Constants.KEY_HOUSEHOLD_ID).apply()
        }

        // Verileri tekrar buluta (bireysel koleksiyona) yükle
        uploadAllLocalToCloud()

        // Yeniden senkronizasyonu başlat (bireysel modda)
        isSyncingEnabled = true
        downloadFromCloud()
    }

    suspend fun removeMemberFromHousehold(memberUid: String, memberEmail: String, deletePayments: Boolean = true): Pair<Boolean, String> {
        val householdId = getHouseholdId() ?: return Pair(false, "Grup ID bulunamadı.")
        val adminUser = auth.currentUser
        val adminEmail = adminUser?.email ?: "Yönetici"
        val adminName = adminUser?.displayName ?: "Yönetici"
        
        return try {
            withTimeout(8000) {
                val hDocRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                val hDoc = hDocRef.get().await()
                val removalTimestamp = System.currentTimeMillis()
                val householdName = hDoc.getString("name") ?: "Aile Grubu"
                
                if (!hDoc.exists()) return@withTimeout Pair(false, "Grup dokümanı bulunamadı.")

                val admins = ((hDoc.get("admins") as? List<*>)
                    ?.mapNotNull { it?.toString() }
                    ?: listOfNotNull(hDoc.getString("admin"))).toMutableList()
                val currentUserId = getUserId()
                if (currentUserId !in admins) return@withTimeout Pair(false, "Bu işlem için yetkiniz yok.")

                // 2. Grup dokümanındaki listeleri güncelle
                val updates = mutableMapOf<String, Any>(
                    "memberUids" to FieldValue.arrayRemove(memberUid),
                    "kickedUids" to FieldValue.arrayUnion(memberUid),
                    "memberProfiles.$memberUid" to FieldValue.delete(),
                    "lastMemberExit" to mapOf(
                        "userEmail" to memberEmail,
                        "timestamp" to removalTimestamp,
                        "removedBy" to adminEmail,
                        "kickedUid" to memberUid
                    )
                )
                
                if (memberUid in admins) {
                    admins.remove(memberUid)
                    updates["admins"] = admins
                }
                
                // Alt koleksiyon/ek alan temizliği (önce yapmaya çalışıyoruz kurallara takılmamak için)
                try { hDocRef.collection("members").document(memberUid).delete().await() } catch (e: Exception) {
                    AppLogger.w("SyncManager", "members alt koleksiyonundan silinemedi", e)
                }

                hDocRef.update(updates).await()

                // Üyenin users dokümanını güncellemek rule'a bağlı olabilir; başarısızlık işlemi bozmasın.
                try {
                    firestore.collection(Constants.COLLECTION_USERS).document(memberUid)
                        .update(
                            Constants.KEY_HOUSEHOLD_ID, FieldValue.delete(),
                            "removalNotice", mapOf(
                                "timestamp" to removalTimestamp,
                                "removedAt" to removalTimestamp,
                                "householdId" to householdId,
                                "householdName" to householdName,
                                "reason" to "removed_by_admin",
                                "adminEmail" to adminEmail,
                                "adminName" to adminName
                            )
                        ).await()
                } catch (e: Exception) {
                    AppLogger.w("SyncManager", "Member users dokümanı güncellenemedi", e)
                }

                try {
                    val acceptedInvitations = firestore.collection(Constants.COLLECTION_INVITATIONS)
                        .whereEqualTo("householdId", householdId)
                        .whereEqualTo("acceptedByUid", memberUid)
                        .get().await()
                    for (doc in acceptedInvitations.documents) {
                        doc.reference.update("status", "removed", "removedAt", removalTimestamp).await()
                    }
                } catch (e: Exception) {
                    AppLogger.w("SyncManager", "Accepted invitation status removed olarak güncellenemedi", e)
                }

                // 3. Arka planda veri temizliği yap
                CoroutineScope(Dispatchers.IO).launch {
                    if (deletePayments) {
                        try {
                            deleteUserPaymentsFromHousehold(memberUid, householdId)
                            deleteUserIncomesFromHousehold(memberUid, householdId)
                        } catch (e: Exception) {
                            AppLogger.e("SyncManager", "Cleanup of member data failed", e)
                        }
                    }
                }
                
                Pair(true, "Üye gruptan başarıyla çıkarıldı.")
            }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Critical error removing member", e)
            val errorMsg = if (e is TimeoutCancellationException) {
                "İşlem zaman aşımına uğradı. Lütfen internetinizi kontrol edin."
            } else {
                "Hata: ${e.localizedMessage}"
            }
            Pair(false, errorMsg)
        }
    }


    suspend fun clearAllLocalData() = withContext(Dispatchers.IO) {
        paymentDao.deleteAll()
        incomeDao.deleteAll()
        vaultDao.deleteAll()
        vehicleDao.deleteAll()
    }

    private suspend fun deleteUserVaultItemsFromHousehold(userUid: String, householdId: String) {
        try {
            val vaultRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).collection("vault_items")
            val userVaultByUid = vaultRef.whereEqualTo("createdBy", userUid).get().await()
            if (!userVaultByUid.isEmpty) {
                userVaultByUid.documents.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    for (doc in chunk) { batch.delete(doc.reference) }
                    batch.commit().await()
                }
            }
        } catch (e: Exception) { AppLogger.e("SyncManager", "Error in deleteUserVaultItemsFromHousehold", e) }
    }

    private suspend fun deleteUserPaymentsFromHousehold(userUid: String, householdId: String) {
        try {
            val paymentsRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).collection(Constants.COLLECTION_PAYMENTS)
            val userPaymentsByUid = paymentsRef.whereEqualTo("createdBy", userUid).get().await()
            if (!userPaymentsByUid.isEmpty) { 
                userPaymentsByUid.documents.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    for (doc in chunk) { batch.delete(doc.reference) }
                    batch.commit().await() 
                }
            }
            val localMyPayments = withContext(Dispatchers.IO) { paymentDao.getMyPayments(userUid) }
            if (localMyPayments.isNotEmpty()) { 
                localMyPayments.chunked(500).forEach { chunk ->
                    val batch2 = firestore.batch()
                    var hasOps = false
                    for (p in chunk) { 
                        if (p.remoteId.isNotEmpty()) { 
                            val docRef = paymentsRef.document(p.remoteId)
                            batch2.delete(docRef)
                            hasOps = true
                        }
                    }
                    if (hasOps) batch2.commit().await() 
                }
            }
        } catch (e: Exception) { AppLogger.e("SyncManager", "Error in deleteUserPaymentsFromHousehold", e) }
    }

    private suspend fun deleteUserIncomesFromHousehold(userUid: String, householdId: String) {
        try {
            val incomesRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).collection("incomes")
            val userIncomesByUid = incomesRef.whereEqualTo("createdBy", userUid).get().await()
            if (!userIncomesByUid.isEmpty) { 
                userIncomesByUid.documents.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    for (doc in chunk) { batch.delete(doc.reference) }
                    batch.commit().await() 
                }
            }
        } catch (e: Exception) { AppLogger.e("SyncManager", "Error in deleteUserIncomesFromHousehold", e) }
    }

    private suspend fun deleteUserVehiclesFromHousehold(userUid: String, householdId: String) {
        try {
            val vehiclesRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).collection("vehicles")
            val userVehiclesByUid = vehiclesRef.whereEqualTo("createdBy", userUid).get().await()
            if (!userVehiclesByUid.isEmpty) { 
                userVehiclesByUid.documents.chunked(500).forEach { chunk ->
                    val batch = firestore.batch()
                    for (doc in chunk) { batch.delete(doc.reference) }
                    batch.commit().await() 
                }
            }
        } catch (e: Exception) { AppLogger.e("SyncManager", "Error in deleteUserVehiclesFromHousehold", e) }
    }

    suspend fun getHouseholdName(): String? {
        val householdId = getHouseholdId() ?: return null
        return try { firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get().await().getString("name") } catch (e: Exception) { null }
    }

    suspend fun getHouseholdFullInfo(): Map<String, Any?>? {
        val householdId = getHouseholdId() ?: return null
        return try { firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get().await().data } catch (e: Exception) { null }
    }

    suspend fun getHouseholdMembers(): List<Map<String, Any>> {
        val userId = getUserId() ?: return emptyList()
        val householdId = getHouseholdId() ?: return emptyList()
        return try {
            val householdDoc = try {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get().await()
            } catch (e: Exception) { null }

            val admins = (householdDoc?.get("admins") as? List<*>)
                ?.mapNotNull { it?.toString() }
                ?: listOfNotNull(householdDoc?.getString("admin"))
            val householdAdminDisplayName = householdDoc?.getString("adminDisplayName")

            val myDoc = try {
                firestore.collection(Constants.COLLECTION_USERS).document(userId).get().await()
            } catch (e: Exception) { null }
            val myAliases = myDoc?.get("familyAliases") as? Map<*, *> ?: emptyMap<Any, Any>()

            // Kaynakları birleştir: members alt koleksiyonu + memberUids + admin fallback.
            // Böylece users/{uid} okuma izni olmasa da üyeler görünür kalır.
            val mergedMembers = linkedMapOf<String, MutableMap<String, Any>>()

            fun upsertMember(
                uid: String,
                email: String? = null,
                displayName: String? = null,
                photoUrl: String? = null,
                isAdminOverride: Boolean? = null
            ) {
                val existing = mergedMembers[uid] ?: mutableMapOf<String, Any>(
                    "uid" to uid,
                    "email" to "E-posta Bilgisi Yok",
                    "name" to "Kullanıcı",
                    "photoUrl" to "",
                    "isAdmin" to (uid in admins)
                )

                if (!email.isNullOrBlank()) existing["email"] = email
                if (!displayName.isNullOrBlank()) {
                    val alias = (myAliases[uid] as? String)?.takeIf {
                        it.isNotBlank() && it != "Aile Üyesi" && it != "Kullanıcı"
                    }
                    val currentName = existing["name"] as? String
                    val resolvedDisplayName = if (
                        displayName == "Aile Üyesi" || displayName == "Kullanıcı"
                    ) {
                        email?.substringBefore("@")?.takeIf { it.isNotBlank() } ?: displayName
                    } else {
                        displayName
                    }

                    existing["name"] = when {
                        alias != null -> alias
                        currentName.isNullOrBlank() || currentName == "Aile Üyesi" || currentName == "Kullanıcı" -> resolvedDisplayName
                        else -> currentName
                    }
                }
                if (!photoUrl.isNullOrBlank()) existing["photoUrl"] = photoUrl
                existing["isAdmin"] = isAdminOverride ?: (uid in admins)

                mergedMembers[uid] = existing
            }

            // 0) household ana dokümanındaki memberProfiles (birincil kaynak)
            val memberProfilesRaw = householdDoc?.get("memberProfiles") as? Map<*, *>
            memberProfilesRaw?.forEach { (k, v) ->
                val uid = k?.toString() ?: return@forEach
                val p = v as? Map<*, *> ?: emptyMap<Any, Any>()
                upsertMember(
                    uid = uid,
                    email = p["email"]?.toString(),
                    displayName = p["displayName"]?.toString(),
                    photoUrl = p["photoUrl"]?.toString(),
                    isAdminOverride = p["isAdmin"] as? Boolean
                )
            }

            // 0.5) accepted invitation verilerini de merge et.
            // Böylece memberUids/memberProfiles yazımı gecikse bile yeni katılan üye yöneticide görünür.
            try {
                val invitationSnapshot = firestore.collection(Constants.COLLECTION_INVITATIONS)
                    .whereEqualTo("householdId", householdId)
                    .get().await()

                invitationSnapshot.documents.forEach { doc ->
                    val status = doc.getString("status")
                    if (status == "accepted") {
                        val uid = doc.getString("acceptedByUid") ?: return@forEach
                        val acceptedEmail = doc.getString("acceptedByEmail") ?: doc.getString("toEmail")
                        val acceptedName = doc.getString("acceptedByName")
                        upsertMember(
                            uid = uid,
                            email = acceptedEmail,
                            displayName = acceptedName
                                ?.takeIf { it.isNotBlank() && it != "Kullanici" && it != "Kullanıcı" }
                                ?: acceptedEmail?.substringBefore("@"),
                            isAdminOverride = (uid in admins)
                        )
                    }
                }
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "Accepted invitation üyeleri merge edilemedi", e)
            }

            // 1) members alt koleksiyonu
            val membersSnapshot = try {
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS)
                    .document(householdId).collection("members").get().await()
            } catch (e: Exception) { null }

            if (membersSnapshot != null && !membersSnapshot.isEmpty) {
                membersSnapshot.documents.forEach { doc ->
                    val uid = doc.id
                    upsertMember(
                        uid = uid,
                        email = doc.getString("email"),
                        displayName = doc.getString("displayName") ?: "Kullanici",
                        photoUrl = doc.getString("photoUrl") ?: "",
                        isAdminOverride = doc.getBoolean("isAdmin")
                    )
                }
            }

            // 2) memberUids ile eksik üyeleri en azından placeholder olarak ekle
            val memberUids = (householdDoc?.get("memberUids") as? List<*>)
                ?.mapNotNull { it?.toString() } ?: emptyList()
            val adminUidFromHousehold = householdDoc?.getString("admin")
            val adminEmailFromHousehold = householdDoc?.getString("adminEmail")

            memberUids.forEach { uid ->
                if (uid !in mergedMembers) {
                    when {
                        uid == adminUidFromHousehold -> upsertMember(
                            uid = uid,
                            email = adminEmailFromHousehold ?: "E-posta Bilgisi Yok",
                            displayName = householdAdminDisplayName ?: "Grup Yöneticisi",
                            isAdminOverride = true
                        )
                        uid == userId -> {
                            val currentUser = auth.currentUser
                            upsertMember(
                                uid = uid,
                                email = currentUser?.email ?: getUserEmail() ?: "E-posta Bilgisi Yok",
                                displayName = currentUser?.displayName ?: "Ben",
                                photoUrl = currentUser?.photoUrl?.toString() ?: "",
                                isAdminOverride = (uid in admins)
                            )
                        }
                        else -> {
                            // Rules kısıtlıysa users/{uid} okunamayabilir.
                            // Kabul edilmiş davet kaydından isim/e-posta çekmeyi dene.
                            var invitedEmail: String? = null
                            var invitedName: String? = null
                            try {
                                val acceptedInvite = firestore.collection(Constants.COLLECTION_INVITATIONS)
                                    .whereEqualTo("householdId", householdId)
                                    .whereEqualTo("status", "accepted")
                                    .whereEqualTo("acceptedByUid", uid)
                                    .limit(1)
                                    .get()
                                    .await()
                                if (!acceptedInvite.isEmpty) {
                                    val inviteDoc = acceptedInvite.documents[0]
                                    invitedEmail = inviteDoc.getString("acceptedByEmail")
                                        ?: inviteDoc.getString("toEmail")
                                    invitedName = inviteDoc.getString("acceptedByName")
                                        ?: invitedEmail?.substringBefore("@")
                                }
                            } catch (_: Exception) {}

                            upsertMember(
                                uid = uid,
                                email = invitedEmail,
                                displayName = invitedName ?: "Aile Üyesi",
                                isAdminOverride = (uid in admins)
                            )
                        }
                    }
                }
            }

            // 3) İzin varsa users dokümanından eksik alanları zenginleştir
            // memberUids gecikmeli yazılmış olsa bile mergedMembers içindeki uid'leri de zenginleştir.
            val uidsToEnrich = (memberUids + mergedMembers.keys.toList()).distinct()
            uidsToEnrich.forEach { uid ->
                try {
                    val userDoc = firestore.collection(Constants.COLLECTION_USERS).document(uid).get().await()
                    if (userDoc.exists()) {
                        upsertMember(
                            uid = uid,
                            email = userDoc.getString("email"),
                            displayName = userDoc.getString("displayName") ?: "Kullanıcı",
                            photoUrl = userDoc.getString("photoUrl") ?: "",
                            isAdminOverride = (uid in admins)
                        )
                    }
                } catch (e: Exception) {
                    val isPermissionDenied = (e as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                    
                    if (!isPermissionDenied) {
                        AppLogger.w("SyncManager", "Kullanıcı profili okunamadı: $uid", e)
                    }
                }
            }

            if (mergedMembers.isNotEmpty()) {
                val validMemberUids = (householdDoc?.get("memberUids") as? List<*>)?.mapNotNull { it?.toString() }
                if (validMemberUids != null && validMemberUids.isNotEmpty()) {
                    val adminUidFromHousehold = householdDoc.getString("admin")
                    val validSet = validMemberUids.toSet() + listOfNotNull(adminUidFromHousehold)
                    val keysToRemove = mergedMembers.keys.filter { it !in validSet }
                    keysToRemove.forEach { mergedMembers.remove(it) }
                }
                return mergedMembers.values.map { it.toMap() }
            }

            // Üçüncü fallback: users koleksiyonu sorgusu
            val usersSnapshot = try {
                firestore.collection(Constants.COLLECTION_USERS)
                    .whereEqualTo(Constants.KEY_HOUSEHOLD_ID, householdId)
                    .get().await()
            } catch (e: Exception) { null }
            val parsedFromUsers = if (usersSnapshot != null) parseMembersSnapshot(usersSnapshot, userId, householdId) else emptyList()
            if (parsedFromUsers.isNotEmpty()) return parsedFromUsers

            // Son fallback: en azından kurucu yöneticiyi göster ve eksik verileri düzelt.
            val adminUid = householdDoc?.getString("admin") ?: return emptyList()
            val adminEmail = householdDoc.getString("adminEmail") ?: "E-posta Bilgisi Yok"
            val currentUser = auth.currentUser
            val isMeAdmin = adminUid == userId
            val fallbackName = if (isMeAdmin) currentUser?.displayName ?: "Kullanici" else "Grup Yöneticisi"
            val fallbackPhoto = if (isMeAdmin) currentUser?.photoUrl?.toString() ?: "" else ""

            if (isMeAdmin) {
                // Eksik verileri otomatik onar
                try {
                    val adminMemberData = mapOf(
                        "uid" to userId,
                        "email" to (currentUser?.email ?: adminEmail),
                        "displayName" to (currentUser?.displayName ?: "Kullanici"),
                        "photoUrl" to (currentUser?.photoUrl?.toString() ?: ""),
                        "isAdmin" to true,
                        "joinedAt" to System.currentTimeMillis()
                    )
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                        .collection("members").document(userId)
                        .set(adminMemberData, SetOptions.merge()).await()
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                        .update("memberProfiles.$userId", adminMemberData).await()
                    // memberUids dizisine de ekle (eksikse)
                    firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                        .update("memberUids", com.google.firebase.firestore.FieldValue.arrayUnion(userId)).await()
                } catch (_: Exception) {}
            }

            listOf(mapOf(
                "uid" to adminUid,
                "email" to adminEmail,
                "name" to fallbackName,
                "photoUrl" to fallbackPhoto,
                "isAdmin" to true
            ))
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error getting household members", e)
            emptyList()
        }
    }

    suspend fun parseMembersSnapshot(snapshot: QuerySnapshot, currentUserId: String, householdId: String): List<Map<String, Any>> {
        val myDoc = try { firestore.collection(Constants.COLLECTION_USERS).document(currentUserId).get().await() } catch(e: Exception) { null }
        val myAliases = myDoc?.get("familyAliases") as? Map<*, *> ?: emptyMap<Any, Any>()
        
        val householdDoc = try { firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get().await() } catch (e: Exception) { null }
        val admins = householdDoc?.get("admins") as? List<String> ?: listOf(householdDoc?.getString("admin") ?: "")

        return snapshot.documents
            .map { doc ->
                val uid = doc.id
                val email = doc.getString("email") ?: "E-posta Bilgisi Yok"
                val displayName = doc.getString("displayName") ?: "Kullanıcı"
                val photoUrl = doc.getString("photoUrl") ?: ""
                val alias = (myAliases[uid] as? String)?.takeIf { it.isNotBlank() }
                val name = alias ?: displayName
                mapOf("uid" to uid, "email" to email, "name" to name, "photoUrl" to photoUrl, "isAdmin" to (uid in admins))
            }
    }

    suspend fun updateMemberNameLocally(memberUid: String, newName: String): Boolean {
        val userId = getUserId() ?: return false
        return try { 
            firestore.collection(Constants.COLLECTION_USERS).document(userId)
                .set(mapOf("familyAliases" to mapOf(memberUid to newName)), SetOptions.merge())
                .await()
            true 
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Local alias update failed for member: $memberUid", e)
            false 
        }
    }

    suspend fun updateMemberGlobalName(memberUid: String, newName: String): Boolean {
        val householdId = getHouseholdId() ?: return false
        val userId = getUserId() ?: return false
        if (!isAdmin()) return false
        
        return try {
            val docRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
            
            val updates = hashMapOf<String, Any>(
                "memberProfiles.$memberUid.displayName" to newName,
                "updatedAt" to System.currentTimeMillis()
            )
            
            // 1. Ana dokümandaki profili güncelle
            docRef.update(updates).await()
            
            // 2. members alt koleksiyonundaki ismi güncelle (Best-effort)
            try {
                docRef.collection("members").document(memberUid).update("displayName", newName).await()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "Global name update: members subcollection update failed", e)
            }

            // 3. KRİTİK: Yöneticinin kendi yerel alias listesini de güncelle/temizle 
            // Böylece getHouseholdMembers fonksiyonu alias önceliği nedeniyle eski ismi göstermeye devam etmez.
            try {
                firestore.collection(Constants.COLLECTION_USERS).document(userId)
                    .set(mapOf("familyAliases" to mapOf(memberUid to newName)), SetOptions.merge())
                    .await()
            } catch (e: Exception) {
                AppLogger.w("SyncManager", "Global update: Local alias sync failed", e)
            }

            true
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Global name update failed", e)
            false
        }
    }

    suspend fun getUserEmailByUid(uid: String): String? {
        return try { firestore.collection(Constants.COLLECTION_USERS).document(uid).get().await().getString("email") } catch (e: Exception) { null }
    }

    suspend fun hasHouseholdAutoTransferBeenRecorded(periodName: String, householdId: String): Boolean {
        return try {
            val doc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get().await()
            val recordedTransfers = doc.get("lastAutoTransferByPeriod") as? Map<*, *>
            recordedTransfers?.containsKey(periodName) == true
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error checking household auto transfer record", e)
            false
        }
    }

    suspend fun recordHouseholdAutoTransfer(periodName: String, householdId: String) {
        val userId = getUserId() ?: return // Sadece yönetici bu kaydı güncelleyebilir
        if (!isAdmin()) {
            AppLogger.w("SyncManager", "Non-admin user $userId tried to record household auto transfer.")
            return
        }
        try {
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                .update("lastAutoTransferByPeriod.$periodName", System.currentTimeMillis())
                .await()
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error recording household auto transfer", e)
        }
    }

    suspend fun getHouseholdAutoVaultConfig(): Pair<Boolean, String?> {
        val householdId = getHouseholdId() ?: return Pair(false, null)
        return try {
            val doc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get().await()
            val enabled = doc.getBoolean(Constants.KEY_HOUSEHOLD_AUTO_VAULT_ENABLED) ?: false
            val enabledBy = doc.getString(Constants.KEY_HOUSEHOLD_AUTO_VAULT_ENABLED_BY)
            Pair(enabled, enabledBy)
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error getting household auto vault config", e)
            Pair(false, null)
        }
    }

    suspend fun setHouseholdAutoVaultConfig(enabled: Boolean): Boolean {
        if (!isAdmin()) return false
        val householdId = getHouseholdId() ?: return false
        val userId = getUserId() ?: return false
        
        return try {
            val updates = mutableMapOf<String, Any>(
                Constants.KEY_HOUSEHOLD_AUTO_VAULT_ENABLED to enabled
            )
            if (enabled) {
                // Eğer zaten birisi tarafından aktif edildiyse, onu değiştirmeyelim (çatışma yönetimi)
                val current = getHouseholdAutoVaultConfig()
                if (current.second == null) {
                    updates[Constants.KEY_HOUSEHOLD_AUTO_VAULT_ENABLED_BY] = userId
                }
            } else {
                updates[Constants.KEY_HOUSEHOLD_AUTO_VAULT_ENABLED_BY] = FieldValue.delete()
            }
            
            firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                .update(updates).await()
            true
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error setting household auto vault config", e)
            false
        }
    }

    /**
     * Kasa erişimi için yetkili kullanıcı listesini toplu olarak günceller.
     * vault_authorized_users field'ı kullanılır.
     */
    suspend fun updateVaultAuthorizedUsersList(authorizedUids: List<String>): Pair<Boolean, String> {
        if (!isAdmin()) return Pair(false, "Sadece yöneticiler yetki verebilir.")
        val householdId = getHouseholdId() ?: return Pair(false, "Gruba bağlı değilsiniz.")

        if (authorizedUids.isEmpty()) {
            return Pair(false, "En az bir kullanıcı kasa yetkisine sahip olmalıdır.")
        }

        return try {
            val docRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
            
            // Transaction ile dokümanı oku ve güncelle
            firestore.runTransaction { transaction ->
                // Artık adminleri otomatik eklemiyoruz, gelen listeyi doğrudan kullanıyoruz
                val finalList = authorizedUids.distinct()
                
                // Set ile merge kullanarak alanın varlığından bağımsız güvenli güncelleme
                transaction.set(docRef, mapOf(Constants.KEY_VAULT_AUTHORIZED_USERS to finalList), SetOptions.merge())
                
                // Yerel SharedPreferences'ı anında güncelle (UI tutarlılığı için)
                val userId = getUserId()
                if (userId != null) {
                    val isAuthorized = finalList.contains(userId)
                    context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(Constants.KEY_VAULT_AUTHORIZED_LOCAL, isAuthorized).apply()
                    _isVaultAuthorized.value = isAuthorized
                }
                null
            }.await()
            
            Pair(true, "Kasa yetkileri güncellendi.")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Hata: ${e.message}", e)
            Pair(false, "İşlem başarısız: ${e.localizedMessage ?: "Bilinmeyen hata"}")
        }
    }

    /**
     * Araç Yönetimi erişimi için yetkili kullanıcı listesini toplu olarak günceller.
     */
    suspend fun updateVehicleAuthorizedUsersList(authorizedUids: List<String>): Pair<Boolean, String> {
        if (!isAdmin()) return Pair(false, "Sadece yöneticiler yetki verebilir.")
        val householdId = getHouseholdId() ?: return Pair(false, "Gruba bağlı değilsiniz.")

        if (authorizedUids.isEmpty()) {
            return Pair(false, "En az bir kullanıcı araç yönetimi yetkisine sahip olmalıdır.")
        }

        return try {
            val docRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
            
            firestore.runTransaction { transaction ->
                val finalList = authorizedUids.distinct()
                transaction.set(docRef, mapOf(Constants.KEY_VEHICLE_AUTHORIZED_USERS to finalList), SetOptions.merge())
                
                val userId = getUserId()
                if (userId != null) {
                    val isAuthorized = finalList.contains(userId)
                    context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(Constants.KEY_VEHICLE_AUTHORIZED_LOCAL, isAuthorized).apply()
                    _isVehicleAuthorized.value = isAuthorized
                }
                null
            }.await()
            
            Pair(true, "Araç yetkileri güncellendi.")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Hata: ${e.message}", e)
            Pair(false, "İşlem başarısız: ${e.localizedMessage ?: "Bilinmeyen hata"}")
        }
    }

    /**
     * Kasa erişimi için kullanıcı yetkisini günceller.
     */
    suspend fun updateVaultAuthorizedUsers(memberUid: String, authorize: Boolean): Pair<Boolean, String> {
        if (!isAdmin()) return Pair(false, "Sadece yöneticiler yetki verebilir.")
        val householdId = getHouseholdId() ?: return Pair(false, "Gruba bağlı değilsiniz.")

        return try {
            val docRef = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
            if (authorize) {
                docRef.update(
                    Constants.KEY_VAULT_AUTHORIZED_USERS, FieldValue.arrayUnion(memberUid)
                ).await()
                Pair(true, "Kasa erişim yetkisi verildi.")
            } else {
                docRef.update(
                    Constants.KEY_VAULT_AUTHORIZED_USERS, FieldValue.arrayRemove(memberUid)
                ).await()
                Pair(true, "Kasa erişim yetkisi kaldırıldı.")
            }
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error updating vault authorized users", e)
            Pair(false, "Hata: ${e.message}")
        }
    }

    suspend fun updateVaultGoal(amount: Double, months: Int): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val householdId = getHouseholdId()
        if (householdId == null) return@withContext Pair(false, "Aile grubu bulunamadı")

        try {
            withTimeout(5000) {
                val goalData = mapOf(
                    Constants.KEY_VAULT_GOAL_AMOUNT to amount.toFloat(),
                    Constants.KEY_VAULT_GOAL_MONTHS to months,
                    Constants.KEY_VAULT_GOAL_START_DATE to System.currentTimeMillis()
                )
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .update(goalData).await()
            }
            Pair(true, "Hedef güncellendi")
        } catch (e: TimeoutCancellationException) {
            AppLogger.e("SyncManager", "Vault goal update timeout", e)
            Pair(false, "İşlem zaman aşımına uğradı. İnternet bağlantınızı kontrol edin.")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error updating vault goal", e)
            Pair(false, "Hata: ${e.localizedMessage}")
        }
    }

    suspend fun deleteVaultGoal(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val householdId = getHouseholdId()
        if (householdId == null) return@withContext Pair(false, "Aile grubu bulunamadı")

        try {
            withTimeout(5000) {
                val updates = mapOf(
                    Constants.KEY_VAULT_GOAL_AMOUNT to FieldValue.delete(),
                    Constants.KEY_VAULT_GOAL_MONTHS to FieldValue.delete(),
                    Constants.KEY_VAULT_GOAL_START_DATE to FieldValue.delete()
                )
                firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId)
                    .update(updates).await()
            }
            Pair(true, "Hedef silindi")
        } catch (e: TimeoutCancellationException) {
            AppLogger.e("SyncManager", "Vault goal delete timeout", e)
            Pair(false, "İşlem zaman aşımına uğradı. İnternet bağlantınızı kontrol edin.")
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error deleting vault goal", e)
            Pair(false, "Hata: ${e.localizedMessage}")
        }
    }

    /**
     * Mevcut kullanıcının kasa erişim yetkisi olup olmadığını kontrol eder.
     */
    suspend fun isVaultAuthorized(): Boolean {
        val userId = getUserId() ?: return false
        val householdId = getHouseholdId() ?: return true // Bireysel kullanımda yetkili
        
        return try {
            val doc = firestore.collection(Constants.COLLECTION_HOUSEHOLDS).document(householdId).get().await()
            // Kasa erişimi kontrolü: admins listesine bak
            val admins = (doc.get("admins") as? List<*>)?.mapNotNull { it?.toString() }
                ?: listOfNotNull(doc.getString("admin"))
            
            userId in admins
        } catch (e: Exception) {
            AppLogger.e("SyncManager", "Error checking vault authorization", e)
            false
        }
    }
}