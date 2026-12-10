package com.my.butceyonetimi

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

import androidx.core.app.NotificationCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject

data class HouseholdUpdate(val message: String, val remoteId: String? = null)
data class UserProfile(val name: String, val email: String, val photoUrl: String?)
data class LeaveInfo(val title: String, val message: String)
data class FamilyGroupEvent(val isRemoved: Boolean, val message: String)

@HiltViewModel
class SharedViewModel @Inject constructor(
    application: Application,
    private val currencyService: CurrencyService,
    private val syncManager: SyncManager,
    private val notificationHelper: NotificationHelper,
    private val paymentDao: PaymentDao
) : AndroidViewModel(application) {
    companion object {
        private const val KEY_LAST_REMOVAL_HANDLED_AT = "last_removal_handled_at"
    }

    private val themePrefs = application.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
    private val settingsPrefs = application.getSharedPreferences("Settings", Context.MODE_PRIVATE)

    private val _currency = MutableLiveData<String>()
    val currency: LiveData<String> = _currency

    private val _upcomingDays = MutableLiveData<Int>()
    val upcomingDays: LiveData<Int> = _upcomingDays

    private fun loadCachedRates(): Map<String, Double> {
        val rates = mutableMapOf<String, Double>()
        val allPrefs = themePrefs.all
        allPrefs.forEach { (key, value) ->
            if (key.startsWith("rate_") && (value is Float || value is Double)) {
                val code = key.substringAfter("rate_")
                rates[code] = (value as? Number)?.toDouble() ?: 0.0
            }
        }

        // Geriye dönük uyumluluk ve varsayılan değerler
        if (!rates.containsKey("USD")) rates["USD"] = themePrefs.getFloat("rate_USD", 0f).toDouble().let { if (it == 0.0) 1.0 else it }
        if (!rates.containsKey("EUR")) rates["EUR"] = themePrefs.getFloat("rate_EUR", 0f).toDouble().let { if (it == 0.0) 1.0 else it }
        if (!rates.containsKey("GBP")) rates["GBP"] = themePrefs.getFloat("rate_GBP", 0f).toDouble().let { if (it == 0.0) 1.0 else it }

        return rates
    }

    private val _exchangeRates = MutableLiveData<Map<String, Double>>(loadCachedRates())
    val exchangeRates: LiveData<Map<String, Double>> = _exchangeRates

    private val _lastRatesUpdate = MutableLiveData<Long>(themePrefs.getLong("last_rates_update", 0L))
    val lastRatesUpdate: LiveData<Long> = _lastRatesUpdate

    private val _minuteTicker = MutableLiveData<Long>()
    val minuteTicker: LiveData<Long> = _minuteTicker

    private val _householdId = MutableLiveData<String?>(themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null))
    val householdId: LiveData<String?> = _householdId

    private val _householdMembers = MutableLiveData<List<Map<String, Any>>>(emptyList())
    val householdMembers: LiveData<List<Map<String, Any>>> = _householdMembers

    private fun loadMemberMapFromCache(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        try {
            val jsonStr = themePrefs.getString("cached_member_map", "{}")
            if (jsonStr != null) {
                val jsonObject = org.json.JSONObject(jsonStr)
                val keys = jsonObject.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = jsonObject.getString(key)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return map
    }

    private val _memberMap = MutableLiveData<Map<String, String>>(loadMemberMapFromCache())
    val memberMap: LiveData<Map<String, String>> = _memberMap

    private val _householdName = MutableLiveData<String>("Bireysel")
    val householdName: LiveData<String> = _householdName

    private val _newInvitation = MutableLiveData<Map<String, Any>?>()
    val newInvitation: LiveData<Map<String, Any>?> = _newInvitation

    private val _familyGroupChanges = MutableLiveData<FamilyGroupEvent>()
    val familyGroupChanges: LiveData<FamilyGroupEvent> = _familyGroupChanges

    private val _userRole = MutableLiveData<String>()
    val userRole: LiveData<String> = _userRole

    private val _householdUpdateEvent = MutableLiveData<HouseholdUpdate?>()
    val householdUpdateEvent: LiveData<HouseholdUpdate?> = _householdUpdateEvent

    private val _highlightRemoteId = MutableStateFlow<String?>(null)
    val highlightRemoteId: StateFlow<String?> = _highlightRemoteId

    private val _openPaymentDetailEvent = MutableLiveData<Int?>()
    val openPaymentDetailEvent: LiveData<Int?> = _openPaymentDetailEvent

    private val _openAddPaymentEvent = MutableLiveData<Boolean>(false)
    val openAddPaymentEvent: LiveData<Boolean> = _openAddPaymentEvent

    private val _userProfile = MutableLiveData<UserProfile?>()
    val userProfile: LiveData<UserProfile?> = _userProfile

    private val _isAdmin = MutableLiveData<Boolean>(themePrefs?.getBoolean("is_admin", false) ?: false)
    val isAdmin: LiveData<Boolean> = _isAdmin

    private val _selectionCount = MutableLiveData<Int>(0)
    val selectionCount: LiveData<Int> = _selectionCount

    private val _cancelSelectionEvent = MutableLiveData<Boolean>(false)
    val cancelSelectionEvent: LiveData<Boolean> = _cancelSelectionEvent

    private val _showResetSuccessDialog = MutableLiveData<Boolean>(false)
    val showResetSuccessDialog: LiveData<Boolean> = _showResetSuccessDialog

    private val _showLeaveInfoDialog = MutableLiveData<LeaveInfo?>()
    val showLeaveInfoDialog: LiveData<LeaveInfo?> = _showLeaveInfoDialog

    private val _showOtherMemberExitDialog = MutableLiveData<LeaveInfo?>()
    val showOtherMemberExitDialog: LiveData<LeaveInfo?> = _showOtherMemberExitDialog

    private val _dateRange = androidx.lifecycle.MediatorLiveData<Pair<Long, Long>>()
    val dateRange: LiveData<Pair<Long, Long>> = _dateRange

    private val _selectedMonth = MutableLiveData<Long>()
    val selectedMonth: LiveData<Long> = _selectedMonth

    private val _preferredDay = MutableLiveData<Int>()
    val preferredDay: LiveData<Int> = _preferredDay

    private val preferenceChangeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == Constants.KEY_PREFERRED_DAY) {
            val newValue = prefs.getInt(key, 1)
            if (_preferredDay.value != newValue) {
                _preferredDay.postValue(newValue)
            }
        }
    }

    private val _themeType = MutableLiveData<String>(themePrefs.getString(Constants.KEY_THEME_TYPE, Constants.THEME_LIGHT))
    val themeType: LiveData<String> = _themeType

    val isSyncing = syncManager.isSyncing

    private var invitationListener: ListenerRegistration? = null
    private var householdDocListener: ListenerRegistration? = null
    private var userDocListener: ListenerRegistration? = null
    private var membersListener: ListenerRegistration? = null
    private var acceptedInvitationsListener: ListenerRegistration? = null

    private var lastHandledJoinTime: Long = 0L
    private var lastHandledExitTime: Long = 0L
    private var lastHandledPaymentTime: Long = 0L
    private var lastHandledItemAddTime: Long = 0L
    @Volatile
    private var isProcessingRemoval = false

    init {
        settingsPrefs.registerOnSharedPreferenceChangeListener(preferenceChangeListener)
        _preferredDay.value = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
        _currency.value = settingsPrefs.getString("currency", "TRY")
        _upcomingDays.value = settingsPrefs.getInt("upcoming_days", 7)
        fetchRates()
        startMinuteTicker()
        listenToUserChanges()
        listenForInvitations()
        refreshUserProfile()
        syncManager.startRealTimeSync(viewModelScope)
        viewModelScope.launch {
            // Taze kurulumda veri ezilmesini önlemek için önce buluttan indir, sonra yereli karşıya eşitle.
            try { syncManager.downloadFromCloud() } catch (e: Exception) { AppLogger.w("SharedViewModel", "Init download failed", e) }
            try { syncManager.uploadAllLocalToCloud() } catch (e: Exception) { AppLogger.w("SharedViewModel", "Init upload failed", e) }

            // Sonra üyeleri yenile
            refreshHouseholdMembers()
        }
        _householdId.value?.let {
            setupMembersListener(it) 
            listenToHouseholdDocument(it)
            listenToAcceptedInvitations(it)
        }

        _selectedMonth.value = Calendar.getInstance().apply {
            val currentDay = get(Calendar.DAY_OF_MONTH)
            val prefDay = _preferredDay.value ?: 1
            if (currentDay < prefDay) {
                add(Calendar.MONTH, -1)
            }
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // Eğer mevcut bütçe döneminde ödenecek bir şey kalmadıysa bir sonraki döneme geç
        viewModelScope.launch {
            checkAndSkipToNextPeriod()
        }

        _dateRange.addSource(_selectedMonth) { updateDateRange() }
        _dateRange.addSource(_preferredDay) { updateDateRange() }

        updateDateRange()

        checkPendingRemovalNotice()
    }

    private suspend fun checkAndSkipToNextPeriod() {
        val currentMonth = _selectedMonth.value ?: return
        val day = _preferredDay.value ?: 1
        
        // Mevcut bütçe dönemini hesapla
        val cal = Calendar.getInstance().apply { timeInMillis = currentMonth }
        val startCal = cal.clone() as Calendar
        val startDay = minOf(day, startCal.getActualMaximum(Calendar.DAY_OF_MONTH))
        startCal.set(Calendar.DAY_OF_MONTH, startDay)
        startCal.set(Calendar.HOUR_OF_DAY, 0)
        startCal.set(Calendar.MINUTE, 0)
        startCal.set(Calendar.SECOND, 0)
        startCal.set(Calendar.MILLISECOND, 0)

        val nextCal = startCal.clone() as Calendar
        nextCal.add(Calendar.MONTH, 1)
        val nextDay = minOf(day, nextCal.getActualMaximum(Calendar.DAY_OF_MONTH))
        nextCal.set(Calendar.DAY_OF_MONTH, nextDay)
        
        val endCal = nextCal.clone() as Calendar
        endCal.add(Calendar.DAY_OF_MONTH, -1)
        endCal.set(Calendar.HOUR_OF_DAY, 23)
        endCal.set(Calendar.MINUTE, 59)
        endCal.set(Calendar.SECOND, 59)
        endCal.set(Calendar.MILLISECOND, 999)

        // Bu dönemde aktif (ödenmemiş) ödeme var mı kontrol et
        val activePayments = paymentDao.getPaymentsIncludingOverdueSync(startCal.timeInMillis, endCal.timeInMillis)
            .filter { it.isActive && !it.isDeleted }

        // Eğer hiç ödenmemiş gider kalmadıysa ve BUGÜN bu dönemin içindeyse
        val now = System.currentTimeMillis()
        if (activePayments.isEmpty() && now >= startCal.timeInMillis && now <= endCal.timeInMillis) {
            // Bir sonraki döneme geç
            val nextMonthCal = Calendar.getInstance().apply { 
                timeInMillis = currentMonth
                add(Calendar.MONTH, 1)
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            _selectedMonth.postValue(nextMonthCal.timeInMillis)
        }
    }

    private fun updateDateRange() {
        val monthTime = _selectedMonth.value ?: return
        val day = _preferredDay.value ?: 1

        val cal = Calendar.getInstance().apply { timeInMillis = monthTime }
        
        // Başlangıç: seçili ayın preferredDay (ay kısa ise ayın son günü)
        val startCal = cal.clone() as Calendar
        val startDay = minOf(day, startCal.getActualMaximum(Calendar.DAY_OF_MONTH))
        startCal.set(Calendar.DAY_OF_MONTH, startDay)
        startCal.set(Calendar.HOUR_OF_DAY, 0)
        startCal.set(Calendar.MINUTE, 0)
        startCal.set(Calendar.SECOND, 0)
        startCal.set(Calendar.MILLISECOND, 0)

        // Bitiş: bir sonraki ayın preferredDay'in bir gün öncesi (saat 23:59:59)
        val nextCal = startCal.clone() as Calendar
        nextCal.add(Calendar.MONTH, 1)
        val nextDay = minOf(day, nextCal.getActualMaximum(Calendar.DAY_OF_MONTH))
        nextCal.set(Calendar.DAY_OF_MONTH, nextDay)
        
        val endCal = nextCal.clone() as Calendar
        endCal.add(Calendar.DAY_OF_MONTH, -1)
        endCal.set(Calendar.HOUR_OF_DAY, 23)
        endCal.set(Calendar.MINUTE, 59)
        endCal.set(Calendar.SECOND, 59)
        endCal.set(Calendar.MILLISECOND, 999)

        _dateRange.value = Pair(startCal.timeInMillis, endCal.timeInMillis)
    }

    private fun checkPendingRemovalNotice() {
        val title = themePrefs.getString("pending_removal_title", null)
        val message = themePrefs.getString("pending_removal_message", null)
        if (title != null && message != null) {
            triggerLeaveInfoDialog(title, message)
        }
    }

    private fun startMinuteTicker() {
        viewModelScope.launch {
            while (true) {
                _minuteTicker.value = System.currentTimeMillis()
                delay(60000)
            }
        }
    }

    fun setPreferredDay(day: Int) {
        if (_preferredDay.value != day) {
            _preferredDay.value = day
            settingsPrefs.edit().putInt(Constants.KEY_PREFERRED_DAY, day).apply()

            val hId = _householdId.value
            val admin = _isAdmin.value ?: false

            if (!hId.isNullOrEmpty()) {
                // Aile grubundaysa ve adminse, değişikliği hem USER hem de HOUSEHOLD dokümanına kaydet
                if (admin) {
                    val db = FirebaseFirestore.getInstance()
                    val uid = FirebaseAuth.getInstance().currentUser?.uid
                    if (uid != null) {
                        val batch = db.batch()
                        val userRef = db.collection(Constants.COLLECTION_USERS).document(uid)
                        val householdRef = db.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)

                        batch.update(userRef, Constants.KEY_PREFERRED_DAY, day)
                        batch.update(householdRef, Constants.KEY_PREFERRED_DAY, day)

                        batch.commit().addOnFailureListener { e ->
                            AppLogger.e("SharedViewModel", "Failed to sync preferred_day to household", e)
                        }
                    }
                } else {
                    // Admin değilse, aile grubundayken bu değişikliği yapamamalı.
                    // UI tarafında kısıtlanmış olmalı ancak güvenlik için burada da sadece user'a yazabiliriz (veya hiçbir şey yapmayız)
                    // Kullanıcı talebine göre: sadece yöneticiler değiştirebilsin.
                    // Admin değilse LiveData'yı eski haline döndürebiliriz veya hata basabiliriz.
                }
            } else {
                // Bireysel modda ise sadece kullanıcı dokümanına kaydet
                val uid = FirebaseAuth.getInstance().currentUser?.uid
                if (uid != null) {
                    FirebaseFirestore.getInstance().collection(Constants.COLLECTION_USERS)
                        .document(uid)
                        .update(Constants.KEY_PREFERRED_DAY, day)
                }
            }
        }
    }

    fun setThemeType(type: String) {
        if (_themeType.value != type) {
            _themeType.value = type
            UserColorManager.clearCache()
        }
    }

    fun navigateMonth(delta: Int) {
        val current = _selectedMonth.value ?: System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            timeInMillis = current
            add(Calendar.MONTH, delta)
            set(Calendar.DAY_OF_MONTH, 1) // Keep it at start of month for consistency
        }
        _selectedMonth.value = cal.timeInMillis
    }

    fun setSelectedMonth(timeInMillis: Long) {
        _selectedMonth.value = timeInMillis
    }

    fun refreshUserProfile() {
        val user = FirebaseAuth.getInstance().currentUser
        val googleAccount = GoogleSignIn.getLastSignedInAccount(getApplication())

        // Google hesabındaki bilgileri zorla (Firebase Auth profili daha önce manuel düzenlenmiş olabilir)
        val name = googleAccount?.displayName ?: user?.displayName ?: "Kullanıcı"
        var photo = googleAccount?.photoUrl?.toString() ?: user?.photoUrl?.toString()

        if (photo != null && photo.contains("s96-c")) {
            photo = photo.replace("s96-c", "s400-c")
        }

        if (user != null || googleAccount != null) {
            _userProfile.postValue(UserProfile(name, user?.email ?: googleAccount?.email ?: "", photo))
        } else {
            _userProfile.postValue(null)
        }
    }

    fun setHouseholdId(id: String?) {
        if (_householdId.value != id) {
            _householdId.value = id
            if (id != null) {
                setupMembersListener(id)
                listenToHouseholdDocument(id)
                listenToAcceptedInvitations(id)
            } else {
                membersListener?.remove()
                householdDocListener?.remove()
                acceptedInvitationsListener?.remove()
                membersListener = null
                householdDocListener = null
                acceptedInvitationsListener = null
                _householdMembers.postValue(emptyList())
                themePrefs.edit().remove("cached_member_map").apply()
                _memberMap.postValue(emptyMap())
            }
            syncManager.startRealTimeSync(viewModelScope, id)
            viewModelScope.launch {
                syncManager.downloadFromCloud()
                refreshHouseholdMembers()
            }
        }
    }

    fun checkUserRoleAndGroup(userId: String) {
        val db = FirebaseFirestore.getInstance()
        db.collection(Constants.COLLECTION_USERS).document(userId)
            .get()
            .addOnSuccessListener { doc ->
                val role = doc.getString("role") ?: "member"
                _userRole.value = role
                
                val hId = doc.getString(Constants.KEY_HOUSEHOLD_ID)
                if (hId.isNullOrEmpty()) {
                    val notice = doc.get("removalNotice") as? Map<*, *>
                    if (notice != null) {
                        _familyGroupChanges.value = FamilyGroupEvent(
                            true,
                            "Aile Grubundan çıkarıldınız. Bireysel moda dönüyorsunuz."
                        )
                    }
                }
            }
    }

    fun acknowledgeFamilyGroupChange() {
        _familyGroupChanges.value = FamilyGroupEvent(false, "")
        val user = FirebaseAuth.getInstance().currentUser
        user?.let {
            FirebaseFirestore.getInstance()
                .collection(Constants.COLLECTION_USERS).document(it.uid)
                .update("removalNotice", com.google.firebase.firestore.FieldValue.delete())
        }
    }

    fun onHouseholdChanged() {
        _userProfile.postValue(_userProfile.value)
        viewModelScope.launch {
            syncManager.downloadFromCloud()
        }
    }

    fun checkPendingNotifications() {
        // Bu metod, "bireysel moda dön" işleminden sonra sıradaki
        // bekleyen diğer bildirimlerin veya ödemelerin gösterilmesi için tetiklenir.
        // İhtiyaca göre burada bekleyen diğer notification verileri alınabilir.
    }

    private suspend fun refreshHouseholdMembers() {
        val finalMembers = syncManager.getHouseholdMembers()
        _householdMembers.postValue(finalMembers)

        val currentUser = FirebaseAuth.getInstance().currentUser
        if (currentUser != null) {
            val isAdminValue = finalMembers.find { it["uid"] == currentUser.uid }?.get("isAdmin") as? Boolean ?: false
            themePrefs.edit().putBoolean("is_admin", isAdminValue).apply()
            _isAdmin.postValue(isAdminValue)
        }

        val map = mutableMapOf<String, String>()
        finalMembers.forEach { member ->
            val uid = member["uid"] as? String
            val name = member["name"] as? String
            if (uid != null && name != null) map[uid] = name
        }

        try {
            val jsonObject = org.json.JSONObject()
            map.forEach { (key, value) -> jsonObject.put(key, value) }
            themePrefs.edit().putString("cached_member_map", jsonObject.toString()).apply()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        _memberMap.postValue(map)
    }

    fun setHighlightRemoteId(id: String?) { _highlightRemoteId.value = id }
    fun clearHighlight() { _highlightRemoteId.value = null }
    fun openPaymentDetail(id: Int) { _openPaymentDetailEvent.value = id }
    fun clearOpenPaymentDetailEvent() { _openPaymentDetailEvent.value = null }
    fun openAddPayment() { _openAddPaymentEvent.value = true }
    fun clearOpenAddPaymentEvent() { _openAddPaymentEvent.value = false }
    fun setSelectionCount(count: Int) { _selectionCount.value = count }
    fun requestCancelSelection() { _cancelSelectionEvent.value = true }
    fun onCancelSelectionHandled() { _cancelSelectionEvent.value = false }
    fun triggerResetSuccessDialog() { _showResetSuccessDialog.value = true }
    fun resetSuccessDialogShown() { _showResetSuccessDialog.value = false }
    fun triggerLeaveInfoDialog(title: String, message: String) { _showLeaveInfoDialog.postValue(LeaveInfo(title, message)) }
    fun leaveInfoDialogShown() { 
        _showLeaveInfoDialog.value = null
        themePrefs.edit().remove("pending_removal_title").remove("pending_removal_message").apply()
    }
    fun otherMemberExitDialogShown() { _showOtherMemberExitDialog.value = null }
    fun triggerOtherMemberExitDialog(title: String, message: String) { _showOtherMemberExitDialog.postValue(LeaveInfo(title, message)) }

    fun clearLeaveInfoDialogState() { 
        _showLeaveInfoDialog.value = null 
        themePrefs.edit().remove("pending_removal_title").remove("pending_removal_message").apply()
    }
    fun clearUpdateEvent() { _householdUpdateEvent.value = null }

    private fun listenToUserChanges() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val userId = user.uid
        val db = FirebaseFirestore.getInstance()

        userDocListener?.remove()
        userDocListener = db.collection(Constants.COLLECTION_USERS).document(userId)
            .addSnapshotListener { snapshot, _ ->
                if (snapshot == null || !snapshot.exists()) return@addSnapshotListener

                refreshUserProfile()
                viewModelScope.launch {
                    refreshHouseholdMembers()
                }
                
                // Gruptan çıkarılma bildirimi kontrolü
                val removalNotice = snapshot.get("removalNotice") as? Map<*, *>
                if (removalNotice != null) {
                    val timestamp = removalNotice["timestamp"] as? Long ?: 0L
                    val adminName = removalNotice["adminName"] as? String
                        ?: removalNotice["adminEmail"] as? String
                        ?: "Yönetici"
                    val householdName = removalNotice["householdName"] as? String ?: "Aile Grubu"
                    val noticeHouseholdId = removalNotice["householdId"] as? String
                    val currentHouseholdId = snapshot.getString(Constants.KEY_HOUSEHOLD_ID)

                    // Eğer kullanıcı farklı/yeni bir gruptaysa eski notice tekrar çalışmasın.
                    if (!currentHouseholdId.isNullOrBlank() && !noticeHouseholdId.isNullOrBlank() && currentHouseholdId != noticeHouseholdId) {
                        viewModelScope.launch {
                            try {
                                db.collection(Constants.COLLECTION_USERS).document(userId).update("removalNotice", com.google.firebase.firestore.FieldValue.delete())
                            } catch (_: Exception) {}
                        }
                        return@addSnapshotListener
                    }

                    // Eski bildirimlerin yeni grubu bozmaması için;
                    // Eğer kullanıcı şu an bir gruptaysa, gerçekten o grupta olup olmadığını kontrol et
                    if (!currentHouseholdId.isNullOrBlank() && currentHouseholdId == noticeHouseholdId) {
                        viewModelScope.launch {
                            try {
                                val hSnapshot = db.collection(Constants.COLLECTION_HOUSEHOLDS).document(currentHouseholdId).get().await()
                                val mUids = (hSnapshot.get("memberUids") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                                val adm = (hSnapshot.get("admins") as? List<*>)?.mapNotNull { it?.toString() } ?: listOfNotNull(hSnapshot.getString("admin"))

                                if (userId in mUids || userId in adm) {
                                    // Kullanıcı grupta aktif, eski notice'i sil
                                    db.collection(Constants.COLLECTION_USERS).document(userId).update("removalNotice", com.google.firebase.firestore.FieldValue.delete())
                                    return@launch
                                } else {
                                    handleRemovalTransition(
                                        db = db,
                                        userId = userId,
                                        householdName = householdName,
                                        adminName = adminName,
                                        timestamp = timestamp,
                                        notify = true,
                                        noticeHouseholdId = noticeHouseholdId
                                    )
                                }
                            } catch (e: Exception) { }
                        }
                        return@addSnapshotListener
                    }

                    viewModelScope.launch {
                        handleRemovalTransition(
                            db = db,
                            userId = userId,
                            householdName = householdName,
                            adminName = adminName,
                            timestamp = timestamp,
                            notify = true,
                            noticeHouseholdId = noticeHouseholdId
                        )
                    }
                }

                val hId = snapshot.getString(Constants.KEY_HOUSEHOLD_ID)
                val lastVoluntaryLeave = themePrefs.getLong(Constants.KEY_LAST_VOLUNTARY_LEAVE, 0L)
                val now = System.currentTimeMillis()
                val isRecentlyLeft = (now - lastVoluntaryLeave < 15000)

                // Eğer kullanıcı az önce kendi isteğiyle ayrıldıysa ve Firestore henuz güncellenmediyse,
                // eski grup id'sini okuyup uygulamayı zorla eski gruba döndürmesini engelle.
                if (isRecentlyLeft && hId != null) {
                    return@addSnapshotListener
                }

                if (_householdId.value != hId) {
                    setHouseholdId(hId)
                    if (hId != null) {
                        themePrefs.edit().putString(Constants.KEY_HOUSEHOLD_ID, hId).apply()
                    } else {
                        themePrefs.edit().remove(Constants.KEY_HOUSEHOLD_ID).apply()
                        _householdMembers.postValue(emptyList())
                        _householdName.postValue("Bireysel")
                    }
                } else if (hId != null && (membersListener == null || householdDocListener == null)) {
                    setupMembersListener(hId)
                    listenToHouseholdDocument(hId)
                }

                // Aile grubundaysa maaş gününü household dokümanından dinleyeceğiz,
                // bireysel moddaysa user dokümanından dinleyeceğiz.
                if (hId.isNullOrEmpty()) {
                    try {
                        val cloudPreferredDay = snapshot.getLong(Constants.KEY_PREFERRED_DAY)?.toInt()
                        if (cloudPreferredDay != null) {
                            val localPreferredDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
                            if (cloudPreferredDay != localPreferredDay) {
                                settingsPrefs.edit().putInt(Constants.KEY_PREFERRED_DAY, cloudPreferredDay).apply()
                                _preferredDay.postValue(cloudPreferredDay)
                            }
                        }
                    } catch (e: Exception) {
                        AppLogger.e("SharedViewModel", "Error sync preferred_day from individual user doc", e)
                    }
                }

                // Bulut üzerindeki "Otomatik Kasaya Aktar" ayarını yerel ayarlara yansıt
                val cloudAutoTransfer = snapshot.getBoolean(Constants.KEY_AUTO_VAULT_TRANSFER) ?: false
                val localAutoTransfer = themePrefs.getBoolean(Constants.KEY_AUTO_VAULT_TRANSFER, false)
                if (cloudAutoTransfer != localAutoTransfer) {
                    themePrefs.edit().putBoolean(Constants.KEY_AUTO_VAULT_TRANSFER, cloudAutoTransfer).apply()
                }

                val fontScale = snapshot.getDouble("fontScale")?.toFloat()
                if (fontScale != null && fontScale != themePrefs.getFloat(Constants.KEY_FONT_SCALE, 1.0f)) {
                    themePrefs.edit().putFloat(Constants.KEY_FONT_SCALE, fontScale).apply()
                }
                // Aile grubundaysa maaş gününü (preferred_day) household dokümanından al
                try {
                    val cloudPreferredDay = snapshot.getLong(Constants.KEY_PREFERRED_DAY)?.toInt()
                    if (cloudPreferredDay != null) {
                        val localPreferredDay = settingsPrefs.getInt(Constants.KEY_PREFERRED_DAY, 1)
                        if (cloudPreferredDay != localPreferredDay) {
                            settingsPrefs.edit().putInt(Constants.KEY_PREFERRED_DAY, cloudPreferredDay).apply()
                            _preferredDay.postValue(cloudPreferredDay)
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.e("SharedViewModel", "Error sync preferred_day from household doc", e)
                }
            }
    }

    private fun formatRemovalTime(timestamp: Long): String {
        if (timestamp <= 0L) return "Bilinmiyor"
        val sdf = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("tr", "TR"))
        return sdf.format(Date(timestamp))
    }

    private fun buildRemovalMessage(householdName: String, adminName: String, removedAt: Long): String {
        val removalTimeText = formatRemovalTime(removedAt)
        return "Grup: $householdName\nÇıkaran: $adminName\nTarih/Saat: $removalTimeText\n\nUygulama bireysel moda geçirilecektir ve verileriniz korunacaktır."
    }

    fun markVoluntaryLeave() {
        themePrefs.edit().putLong(Constants.KEY_LAST_VOLUNTARY_LEAVE, System.currentTimeMillis()).apply()
    }

    private suspend fun handleRemovalTransition(
        db: FirebaseFirestore,
        userId: String,
        householdName: String,
        adminName: String,
        timestamp: Long,
        notify: Boolean,
        noticeHouseholdId: String?
    ) {
        if (isProcessingRemoval) return

        val now = System.currentTimeMillis()
        val lastVoluntaryLeave = themePrefs.getLong("last_voluntary_leave_time", 0L)
        if (now - lastVoluntaryLeave < 20000) {
            // Eğer son 20 saniye içinde kendi isteğiyle ayrıldıysa, çıkarma işlemini yoksay.
            return
        }

        val effectiveTimestamp = if (timestamp > 0L) timestamp else now
        val lastHandled = themePrefs.getLong(KEY_LAST_REMOVAL_HANDLED_AT, 0L)
        if (effectiveTimestamp <= lastHandled) return

        // Kullanıcı başka bir gruba geçtiyse eski removal notice uygulanmasın.
        val latestHouseholdId = try {
            db.collection(Constants.COLLECTION_USERS)
                .document(userId)
                .get().await()
                .getString(Constants.KEY_HOUSEHOLD_ID)
        } catch (_: Exception) {
            _householdId.value
        }

        if (!latestHouseholdId.isNullOrBlank() && !noticeHouseholdId.isNullOrBlank() && latestHouseholdId != noticeHouseholdId) {
            try {
                db.collection(Constants.COLLECTION_USERS).document(userId).update("removalNotice", com.google.firebase.firestore.FieldValue.delete())
            } catch (_: Exception) {}
            return
        }

        isProcessingRemoval = true
        try {
            // Notice'ı temizle ki tekrar tetiklenmesin.
            try {
                db.collection(Constants.COLLECTION_USERS).document(userId).update("removalNotice", com.google.firebase.firestore.FieldValue.delete())
            } catch (_: Exception) {}

            // Bireysel moda zorla geç (ancak çoktan yeni gruba girmediyse).
            syncManager.cleanUpAfterRemoval(noticeHouseholdId)

            val detailedMessage = buildRemovalMessage(householdName, adminName, effectiveTimestamp)

            if (notify) {
                sendRemovalNotification(householdName, adminName, effectiveTimestamp, detailedMessage)
            }

            // Eğer cleanUpAfterRemoval silme yapmadıysa UI'da da koparmamamız lazım.
            val currentLocalId = themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
            if (currentLocalId == null || currentLocalId == noticeHouseholdId) {
                // Background'dan veya kapalıyken gelme ihtimaline karşı diske kaydet.
                themePrefs.edit()
                    .remove(Constants.KEY_HOUSEHOLD_ID)
                    .putLong(KEY_LAST_REMOVAL_HANDLED_AT, effectiveTimestamp)
                    .putString("pending_removal_title", "Gruptan Çıkarıldınız")
                    .putString("pending_removal_message", detailedMessage)
                    .apply()
                triggerLeaveInfoDialog("Gruptan Çıkarıldınız", detailedMessage)
                setHouseholdId(null)
            }
        } finally {
            isProcessingRemoval = false
        }
    }

    private fun sendRemovalNotification(
        householdName: String,
        adminName: String,
        removedAt: Long,
        message: String
    ) {
        val context = getApplication<Application>()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                Constants.CHANNEL_ID_UPDATES,
                Constants.CHANNEL_NAME_UPDATES,
                NotificationManager.IMPORTANCE_HIGH
            )
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // action ve extra'lar kaldırıldı, bildirim artık sadece uygulamayı açacak.
        }
        val pendingIntent = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)

        val notification = NotificationCompat.Builder(context, Constants.CHANNEL_ID_UPDATES)
            .setSmallIcon(R.drawable.ic_logout)
            .setContentTitle("Grup Güncellemesi")
            .setContentText("$householdName grubundan çıkarıldınız.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager.notify(Constants.NOTIFICATION_ID_INVITATION + 1, notification)
    }

    private fun sendOtherMemberExitNotification(
        title: String,
        message: String,
        exitTime: Long
    ) {
        val context = getApplication<Application>()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                Constants.CHANNEL_ID_UPDATES,
                Constants.CHANNEL_NAME_UPDATES,
                NotificationManager.IMPORTANCE_HIGH
            )
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(context, (exitTime % Int.MAX_VALUE).toInt(), intent, PendingIntent.FLAG_IMMUTABLE)

        val notification = NotificationCompat.Builder(context, Constants.CHANNEL_ID_UPDATES)
            .setSmallIcon(R.drawable.ic_logout)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .build()

        notificationManager.notify((exitTime % Int.MAX_VALUE).toInt(), notification)
    }

    private fun setupMembersListener(hId: String) {
        if (hId.isEmpty()) return
        val db = FirebaseFirestore.getInstance()
        membersListener?.remove()

        val userId = FirebaseAuth.getInstance().currentUser?.uid ?: return

        // Yeni yaklaşım: members alt koleksiyonu yerine household dokümanındaki
        // memberUids dizisini izle; her UID için user dokümanını ayrı ayrı çek.
        membersListener = db.collection(Constants.COLLECTION_HOUSEHOLDS)
            .document(hId)
            .addSnapshotListener { snapshot, e ->
                if (e != null) {
                    AppLogger.e("SharedViewModel", "Members listener error", e)
                    return@addSnapshotListener
                }
                if (snapshot == null || !snapshot.exists()) return@addSnapshotListener

                val memberUids = (snapshot.get("memberUids") as? List<*>)
                    ?.mapNotNull { it?.toString() } ?: emptyList()
                val admins = (snapshot.get("admins") as? List<*>)
                    ?.mapNotNull { it?.toString() }
                    ?: listOfNotNull(snapshot.getString("admin"))

                viewModelScope.launch {
                    try {
                        refreshHouseholdMembers()
                    } catch (ex: Exception) {
                        AppLogger.e("SharedViewModel", "Error processing members", ex)
                    }
                }
            }
    }

    private fun listenToAcceptedInvitations(hId: String) {
        if (hId.isEmpty()) return
        val db = FirebaseFirestore.getInstance()
        acceptedInvitationsListener?.remove()

        acceptedInvitationsListener = db.collection(Constants.COLLECTION_INVITATIONS)
            .whereEqualTo("householdId", hId)
            .addSnapshotListener { snapshot, e ->
                if (e != null) {
                    AppLogger.w("SharedViewModel", "Accepted invitation listener error", e)
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener

                val shouldRefresh = snapshot.documentChanges.any { change ->
                    val status = change.document.getString("status")
                    status == "accepted" || status == "left" || status == "removed"
                }

                if (shouldRefresh) {
                    viewModelScope.launch {
                        try {
                            refreshHouseholdMembers()
                        } catch (ex: Exception) {
                            AppLogger.e("SharedViewModel", "Accepted invitation refresh error", ex)
                        }
                    }
                }
            }
    }

    private fun listenToHouseholdDocument(hId: String) {
        if (hId.isEmpty()) return
        val db = FirebaseFirestore.getInstance()
        val myEmail = FirebaseAuth.getInstance().currentUser?.email
        val myUid = FirebaseAuth.getInstance().currentUser?.uid

        householdDocListener?.remove()
        householdDocListener = db.collection(Constants.COLLECTION_HOUSEHOLDS).document(hId)
            .addSnapshotListener { snapshot, e ->
                val localJoinedAt = themePrefs.getLong("local_joined_at", 0L)
                val recentlyJoined = System.currentTimeMillis() - localJoinedAt < 15000

                if (e != null) {
                    return@addSnapshotListener
                }

                if (snapshot == null || !snapshot.exists()) {
                    if (_householdId.value == hId) {
                        if (!recentlyJoined) {
                            viewModelScope.launch {
                                val userId = FirebaseAuth.getInstance().currentUser?.uid ?: return@launch
                                handleRemovalTransition(
                                    db = db,
                                    userId = userId,
                                    householdName = "Aile Grubu",
                                    adminName = "Yönetici",
                                    timestamp = System.currentTimeMillis(),
                                    notify = true,
                                    noticeHouseholdId = hId
                                )
                            }
                        }
                    }
                    return@addSnapshotListener
                }

                val memberUids = (snapshot.get("memberUids") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                val admins = (snapshot.get("admins") as? List<*>)
                    ?.mapNotNull { it?.toString() }
                    ?: listOfNotNull(snapshot.getString("admin"))
                val kickedUids = (snapshot.get("kickedUids") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()

                val householdName = snapshot.getString("name") ?: "Aile Grubu"
                _householdName.postValue(householdName)

                // removalNotice yazılamasa bile household tarafındaki kicked bilgisiyle çıkarılmayı yakala.
                if (myUid != null) {
                    val lastExit = snapshot.get("lastMemberExit") as? Map<*, *>
                    val kickedUid = lastExit?.get("kickedUid") as? String
                    val leftUid = lastExit?.get("leftUid") as? String
                    val removedAt = (lastExit?.get("timestamp") as? Long) ?: 0L

                    if (!recentlyJoined) {
                        val isOldExitEvent = removedAt > 0L && removedAt < localJoinedAt
                        if (!isOldExitEvent) {
                            val isActuallyMember = myUid in memberUids || myUid in admins
                            if (leftUid != myUid && !isActuallyMember && (kickedUid == myUid || myUid in kickedUids || (memberUids.isNotEmpty()))) {
                                val removedBy = lastExit?.get("removedBy") as? String ?: snapshot.getString("adminEmail") ?: "Yönetici"
                                val removedAtFinal = if (removedAt > 0) removedAt else System.currentTimeMillis()
                                val householdName = snapshot.getString("name") ?: "Aile Grubu"
                                viewModelScope.launch {
                                    val userId = FirebaseAuth.getInstance().currentUser?.uid ?: return@launch
                                    handleRemovalTransition(
                                        db = db,
                                        userId = userId,
                                        householdName = householdName,
                                        adminName = removedBy,
                                        timestamp = removedAtFinal,
                                        notify = true,
                                        noticeHouseholdId = hId
                                    )
                                }
                                return@addSnapshotListener
                            }
                        }
                    }
                }

                val lastExit = snapshot.get("lastMemberExit") as? Map<*, *>
                if (lastExit != null) {
                    val exitTime = lastExit["timestamp"] as? Long ?: 0L
                    val userEmail = lastExit["userEmail"] as? String ?: ""
                    val removedBy = lastExit["removedBy"] as? String

                    val savedLastExitTime = themePrefs.getLong("last_handled_other_exit_time", 0L)

                    if (savedLastExitTime == 0L && exitTime > 0L) {
                        // Uygulama ilk kez kurulduğunda geçmişteki çıkış bildirimlerini engellemek için sadece kaydet
                        themePrefs.edit().putLong("last_handled_other_exit_time", exitTime).apply()
                    } else if (exitTime > savedLastExitTime && userEmail != myEmail && exitTime > localJoinedAt) {
                        themePrefs.edit().putLong("last_handled_other_exit_time", exitTime).apply()

                        val sdf = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault())
                        val dateString = sdf.format(java.util.Date(exitTime))

                        val title = if (removedBy != null) "Gruptan Çıkarılma" else "Gruptan Çıkış"
                        val message = if (removedBy != null) {
                            "$userEmail üyesi, $removedBy tarafından gruptan çıkarıldı.\n\nTarih: $dateString"
                        } else {
                            "$userEmail üyesi gruptan başarıyla çıktı.\n\nTarih: $dateString"
                        }

                        triggerOtherMemberExitDialog(title, message)
                        sendOtherMemberExitNotification(title, message, exitTime)

                        viewModelScope.launch {
                            syncManager.downloadFromCloud()
                            refreshHouseholdMembers()
                        }
                    }
                }

                val lastJoin = snapshot.get("lastMemberJoin") as? Map<*, *>
                if (lastJoin != null) {
                    val joinTime = lastJoin["timestamp"] as? Long ?: 0L
                    val userEmail = lastJoin["userEmail"] as? String ?: ""

                    if (joinTime > lastHandledJoinTime && userEmail != myEmail && System.currentTimeMillis() - joinTime < 30000) {
                        lastHandledJoinTime = joinTime
                        _householdUpdateEvent.postValue(HouseholdUpdate("$userEmail gruba katıldı!"))
                        viewModelScope.launch {
                            syncManager.downloadFromCloud()
                            refreshHouseholdMembers()
                        }
                    }
                }

                val currentMyUid = FirebaseAuth.getInstance().currentUser?.uid ?: themePrefs.getString("logged_in_user_uid", null)

                val lastPayment = snapshot.get("lastPaymentNotice") as? Map<*, *>
                if (lastPayment != null) {
                    val paymentTime = lastPayment["timestamp"] as? Long ?: 0L
                    val payerUid = (lastPayment["actorUid"] ?: lastPayment["paidByUid"]) as? String
                    if (payerUid != null && currentMyUid != null && payerUid == currentMyUid) {
                        // Kendi ödememiz, bildirimi gösterme
                    } else {
                        val paidByName = lastPayment["paidByName"] as? String
                        val paymentName = lastPayment["paymentName"] as? String
                        val amount = (lastPayment["amount"] as? Number)?.toDouble() ?: 0.0
                        val currency = lastPayment["currency"] as? String ?: "₺"
                        val remoteId = lastPayment["remoteId"] as? String

                        if (paymentTime > lastHandledPaymentTime && System.currentTimeMillis() - paymentTime < 30000) {
                            val hId = themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                            val key = "notif_${hId ?: "default"}_" + Constants.KEY_NOTIFY_PAYMENT_PAID
                            if (themePrefs.getBoolean(key, true)) {
                                lastHandledPaymentTime = paymentTime
                                
                                // Kullanıcı adını resolveUserName mantığıyla bul (Yerel takma isim öncelikli)
                                val members = _memberMap.value ?: loadMemberMapFromCache()
                                val payerName = members[payerUid] ?: paidByName ?: "Bir aile üyesi"

                                val df = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale("tr", "TR")))
                                val formattedAmount = df.format(amount)

                                val msg = "$paymentName ödemesi ($formattedAmount $currency) $payerName tarafından ödendi."
                                _householdUpdateEvent.postValue(HouseholdUpdate(msg, remoteId))
                                notificationHelper.showFamilyUpdateNotification(
                                    title = "Ödeme Bildirimi",
                                    message = msg,
                                    remoteId = remoteId,
                                    isIncome = false,
                                    type = "PAID",
                                    itemName = paymentName,
                                    amount = amount,
                                    currency = currency,
                                    updaterName = payerName,
                                    timestamp = paymentTime
                                )
                            }
                        }
                    }
                }

                val lastItemUpdate = snapshot.get("lastItemUpdateNotice") as? Map<*, *>
                if (lastItemUpdate != null) {
                    val updateTime = lastItemUpdate["timestamp"] as? Long ?: 0L
                    val updaterUid = (lastItemUpdate["actorUid"] ?: lastItemUpdate["addedByUid"] ?: lastItemUpdate["updatedByUid"] ?: lastItemUpdate["deletedByUid"]) as? String
                    if (updaterUid != null && currentMyUid != null && updaterUid == currentMyUid) {
                        // Kendi güncellemiz/silmemiz, bildirimi gösterme
                    } else {
                        val updaterName = (lastItemUpdate["addedByName"] ?: lastItemUpdate["updatedByName"] ?: lastItemUpdate["deletedByName"]) as? String
                        val itemName = lastItemUpdate["itemName"] as? String
                        val amount = (lastItemUpdate["amount"] as? Number)?.toDouble() ?: 0.0
                        val currency = lastItemUpdate["currency"] as? String ?: "₺"
                        val oldItemName = lastItemUpdate["oldItemName"] as? String
                        val oldAmount = (lastItemUpdate["oldAmount"] as? Number)?.toDouble()
                        val oldCurrency = lastItemUpdate["oldCurrency"] as? String
                        val oldCategory = lastItemUpdate["oldCategory"] as? String
                        val newCategory = lastItemUpdate["newCategory"] as? String
                        val oldDate = (lastItemUpdate["oldDate"] as? Number)?.toLong()
                        val newDate = (lastItemUpdate["newDate"] as? Number)?.toLong()
                        val oldReminder = (lastItemUpdate["oldReminder"] as? Number)?.toInt()
                        val newReminder = (lastItemUpdate["newReminder"] as? Number)?.toInt()
                        val oldRecurring = lastItemUpdate["oldRecurring"] as? Boolean
                        val newRecurring = lastItemUpdate["newRecurring"] as? Boolean
                        val isIncome = lastItemUpdate["isIncome"] as? Boolean ?: false
                        val remoteId = lastItemUpdate["remoteId"] as? String
                        val type = lastItemUpdate["type"] as? String ?: "NEW"

                        if (updateTime > lastHandledItemAddTime && System.currentTimeMillis() - updateTime < 30000) {
                            val hId = themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                            val prefKey = when(type) {
                                "NEW" -> if (isIncome) Constants.KEY_NOTIFY_NEW_INCOME else Constants.KEY_NOTIFY_NEW_EXPENSE
                                "UPDATED" -> Constants.KEY_NOTIFY_RECORD_UPDATED
                                "DELETED" -> Constants.KEY_NOTIFY_RECORD_DELETED
                                else -> Constants.KEY_NOTIFY_RECORD_UPDATED
                            }

                            if (themePrefs.getBoolean("notif_${hId ?: "default"}_$prefKey", true)) {
                                lastHandledItemAddTime = updateTime
                                
                                // İşlemi yapan kişinin adını yerel takma isim önceliğiyle çöz
                                val members = _memberMap.value ?: loadMemberMapFromCache()
                                val finalUpdaterName = members[updaterUid] ?: updaterName ?: "Bir aile üyesi"

                            val typeStr = if (isIncome) "gelir" else "gider"
                            val actionStr = when(type) {
                                "NEW" -> "eklendi"
                                "UPDATED" -> "düzenlendi"
                                "DELETED" -> "silindi"
                                else -> "güncellendi"
                            }
                            
                            val df = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale("tr", "TR")))
                            val formattedAmount = df.format(amount)

                            val msg = "$itemName $typeStr kaydı ($formattedAmount $currency) $finalUpdaterName tarafından $actionStr."
                            val title = when(type) {
                                "NEW" -> "Yeni Kayıt"
                                "UPDATED" -> "Kayıt Düzenlendi"
                                "DELETED" -> "Kayıt Silindi"
                                else -> "Aile Güncellemesi"
                            }

                            _householdUpdateEvent.postValue(HouseholdUpdate(msg, remoteId))
                            notificationHelper.showFamilyUpdateNotification(
                                title = title,
                                message = msg,
                                remoteId = remoteId,
                                isIncome = isIncome,
                                type = type,
                                itemName = itemName,
                                amount = amount,
                                currency = currency,
                                updaterName = finalUpdaterName,
                                timestamp = updateTime,
                                oldItemName = oldItemName,
                                oldAmount = oldAmount,
                                oldCurrency = oldCurrency,
                                oldCategory = oldCategory,
                                newCategory = newCategory,
                                oldDate = oldDate,
                                newDate = newDate,
                                oldReminder = oldReminder,
                                newReminder = newReminder,
                                oldRecurring = oldRecurring,
                                newRecurring = newRecurring
                            )
                        }
                      }
                    }
                }
            }
    }

    fun triggerSync() { viewModelScope.launch { syncManager.downloadFromCloud() } }

    fun getSyncManager() = syncManager

    fun getCurrentUser() = FirebaseAuth.getInstance().currentUser

    fun fetchExchangeRates(context: Context) {
        fetchRates()
    }

    private fun fetchRates() {
        viewModelScope.launch {
            val rates = currencyService.getExchangeRates()
            _exchangeRates.value = rates
            if (rates.isNotEmpty()) {
                val now = System.currentTimeMillis()
                _lastRatesUpdate.value = now
                themePrefs.edit().putLong("last_rates_update", now).apply()
            }
        }
    }

    fun getCreatorName(creatorId: String): String? {
        val nameFromMap = _memberMap.value?.get(creatorId)
        if (nameFromMap != null) return nameFromMap

        val currentUser = FirebaseAuth.getInstance().currentUser
        if (currentUser?.uid == creatorId) {
            return _userProfile.value?.name ?: currentUser.displayName ?: "Ben"
        }
        return null
    }

    fun getCurrencySymbol(currencyCode: String? = currency.value): String {
        return when (currencyCode) {
            "TRY" -> "₺"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            else -> "₺"
        }
    }

    fun convertAmount(amount: Double, fromCurrency: String, toCurrency: String): Double {
        if (fromCurrency == toCurrency) return amount
        val rates = _exchangeRates.value ?: return amount

        val amountInTry = when (fromCurrency) {
            "TRY" -> amount
            "USD" -> amount * (rates["USD"] ?: 1.0)
            "EUR" -> amount * (rates["EUR"] ?: 1.0)
            "GBP" -> amount * (rates["GBP"] ?: 1.0)
            else -> amount
        }

        return when (toCurrency) {
            "TRY" -> amountInTry
            "USD" -> amountInTry / (rates["USD"] ?: 1.0)
            "EUR" -> amountInTry / (rates["EUR"] ?: 1.0)
            "GBP" -> amountInTry / (rates["GBP"] ?: 1.0)
            else -> amountInTry
        }
    }

    // Hangi davet ID'lerine bildirim gönderildiğini takip et
    private fun getNotifiedInvitationIds(): Set<String> =
        themePrefs.getStringSet(Constants.KEY_NOTIFIED_INVITATION_IDS, emptySet()) ?: emptySet()

    private fun markInvitationNotified(id: String) {
        val current = getNotifiedInvitationIds().toMutableSet()
        current.add(id)
        // Maksimum 50 ID tut (eski cihazlarda bellek tasarrufu)
        val trimmed = if (current.size > 50) current.drop(current.size - 50).toMutableSet() else current
        themePrefs.edit().putStringSet(Constants.KEY_NOTIFIED_INVITATION_IDS, trimmed).apply()
    }

    private fun listenForInvitations() {
        val email = FirebaseAuth.getInstance().currentUser?.email?.lowercase() ?: return
        val db = FirebaseFirestore.getInstance()

        invitationListener?.remove()
        invitationListener = db.collection(Constants.COLLECTION_INVITATIONS)
            .whereEqualTo("toEmail", email)
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snapshot, e ->
                if (e != null || snapshot == null) return@addSnapshotListener

                for (docChange in snapshot.documentChanges) {
                    when (docChange.type) {
                        com.google.firebase.firestore.DocumentChange.Type.ADDED -> {
                            val invId = docChange.document.id
                            val data = docChange.document.data.toMutableMap()
                            data["id"] = invId

                            // Kullanıcı zaten bir gruba bağlıysa dialog/bildirim gösterme
                            val householdId = themePrefs.getString(Constants.KEY_HOUSEHOLD_ID, null)
                            if (householdId.isNullOrEmpty()) {
                                _newInvitation.postValue(data)

                                // Sadece ilk kez bildirim gönder (uygulama her açılışında tekrarlama)
                                if (invId !in getNotifiedInvitationIds()) {
                                    sendInvitationNotification(data)
                                    markInvitationNotified(invId)
                                }
                            }
                        }
                        com.google.firebase.firestore.DocumentChange.Type.REMOVED,
                        com.google.firebase.firestore.DocumentChange.Type.MODIFIED -> {
                            // Davet kabul/reddedildiyse dialog'u temizle
                            if (_newInvitation.value?.get("id") == docChange.document.id) {
                                _newInvitation.postValue(null)
                            }
                        }
                    }
                }
            }
    }

    private fun sendInvitationNotification(invitation: Map<String, Any>) {
        val context = getApplication<Application>()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                Constants.CHANNEL_ID_INVITATION,
                Constants.CHANNEL_NAME_INVITATION,
                NotificationManager.IMPORTANCE_HIGH
            )
            notificationManager.createNotificationChannel(channel)
        }

        val householdName = invitation["householdName"] as? String ?: "Bilinmeyen Grup"
        val fromEmail = invitation["fromEmail"] as? String ?: "Kullanıcı"

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            action = Constants.ACTION_SHOW_INVITATION
        }
        val pendingIntent = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)

        val notification = NotificationCompat.Builder(context, Constants.CHANNEL_ID_INVITATION)
            .setSmallIcon(R.drawable.ic_family)
            .setContentTitle("Aile Grubu Daveti")
            .setContentText("$fromEmail sizi '$householdName' grubuna davet etti.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager.notify(Constants.NOTIFICATION_ID_INVITATION, notification)
    }

    fun clearInvitation() {
        _newInvitation.value = null
    }

    suspend fun respondToInvitation(invitationId: String, accept: Boolean): Boolean {
        return syncManager.respondToInvitation(invitationId, accept)
    }

    fun setCurrency(newCurrency: String) {
        settingsPrefs.edit().putString("currency", newCurrency).apply()
        _currency.value = newCurrency
    }

    fun setUpcomingDays(days: Int) {
        settingsPrefs.edit().putInt("upcoming_days", days).apply()
        _upcomingDays.value = days
    }

    fun updateProfileCloud() {
        viewModelScope.launch {
            try {
                syncManager.updateCurrentUserProfile()
                refreshUserProfile()
                refreshHouseholdMembers()
            } catch (e: Exception) {
                AppLogger.e("SharedViewModel", "Error syncing profile to cloud", e)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        settingsPrefs.unregisterOnSharedPreferenceChangeListener(preferenceChangeListener)
        invitationListener?.remove()
        householdDocListener?.remove()
        userDocListener?.remove()
        membersListener?.remove()
        acceptedInvitationsListener?.remove()
    }
}
