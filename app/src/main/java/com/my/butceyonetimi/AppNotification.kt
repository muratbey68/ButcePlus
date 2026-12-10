package com.my.butceyonetimi

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_notifications")
data class AppNotification(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val title: String,
    val message: String,
    val articleContent: String? = null,
    val type: String?,
    val timestamp: Long,
    val isEducational: Boolean,
    val remoteId: String?,
    val isRead: Boolean = false
)
