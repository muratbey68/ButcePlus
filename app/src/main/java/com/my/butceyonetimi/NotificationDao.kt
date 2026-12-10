package com.my.butceyonetimi

import androidx.lifecycle.LiveData
import androidx.room.*

@Dao
interface NotificationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(notification: AppNotification)

    @Query("SELECT * FROM app_notifications ORDER BY timestamp DESC")
    fun getAllNotifications(): LiveData<List<AppNotification>>

    @Query("SELECT * FROM app_notifications WHERE isEducational = 0 ORDER BY timestamp DESC")
    fun getPaymentNotifications(): LiveData<List<AppNotification>>

    @Query("SELECT * FROM app_notifications WHERE isEducational = 1 ORDER BY timestamp DESC")
    fun getEducationalNotifications(): LiveData<List<AppNotification>>

    @Query("SELECT COUNT(*) FROM app_notifications WHERE isRead = 0")
    fun getUnreadCount(): LiveData<Int>

    @Query("UPDATE app_notifications SET isRead = 1 WHERE id = :id")
    suspend fun markAsRead(id: Int)

    @Query("UPDATE app_notifications SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllAsRead()

    @Delete
    suspend fun delete(notification: AppNotification)

    @Query("DELETE FROM app_notifications WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("DELETE FROM app_notifications")
    suspend fun deleteAll()
}
