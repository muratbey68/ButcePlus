package com.my.butceyonetimi

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class NotificationViewModel @Inject constructor(
    notificationDao: NotificationDao
) : ViewModel() {
    val allNotifications: LiveData<List<AppNotification>> = notificationDao.getAllNotifications()
}
