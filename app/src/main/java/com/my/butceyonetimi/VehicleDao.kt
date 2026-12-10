package com.my.butceyonetimi

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface VehicleDao {
    @Query("SELECT * FROM vehicles")
    fun getAllVehicles(): Flow<List<Vehicle>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVehicle(vehicle: Vehicle): Long

    @Update
    suspend fun updateVehicle(vehicle: Vehicle)

    @Update
    suspend fun updateAll(vehicles: List<Vehicle>)

    @Delete
    suspend fun deleteVehicle(vehicle: Vehicle)

    @Delete
    suspend fun deleteAll(vehicles: List<Vehicle>)

    @Query("DELETE FROM vehicles")
    suspend fun deleteAll()

    @Query("DELETE FROM vehicles WHERE isShared = 1 AND createdBy != :userId")
    suspend fun deleteOthersSharedVehicles(userId: String)

    @Query("UPDATE vehicles SET isShared = 0, householdId = NULL WHERE isShared = 1")
    suspend fun makeAllVehiclesIndividual()

    @Query("SELECT * FROM vehicles WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getVehicleByRemoteId(remoteId: String): Vehicle?

    @Query("SELECT * FROM vehicles WHERE updatedAt > :lastSync")
    suspend fun getVehiclesUpdatedAfterSync(lastSync: Long): List<Vehicle>

    @Query("SELECT * FROM vehicles WHERE createdBy = :userId OR isShared = 1")
    suspend fun getMyVehicles(userId: String): List<Vehicle>

    @Query("SELECT * FROM vehicles")
    fun getAllVehiclesRawSync(): List<Vehicle>

    @Query("SELECT * FROM vehicle_maintenances")
    suspend fun getAllMaintenancesSync(): List<VehicleMaintenance>

    @Query("SELECT * FROM vehicle_maintenances ORDER BY date DESC")
    fun getAllMaintenances(): Flow<List<VehicleMaintenance>>

    @Query("SELECT * FROM vehicle_maintenances WHERE vehicleId = :vehicleId ORDER BY date DESC")
    fun getMaintenancesByVehicle(vehicleId: Int): Flow<List<VehicleMaintenance>>

    @Query("SELECT * FROM vehicle_maintenances WHERE vehicleId = :vehicleId")
    suspend fun getMaintenancesByVehicleStatic(vehicleId: Int): List<VehicleMaintenance>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMaintenance(maintenance: VehicleMaintenance): Long

    @Update
    suspend fun updateMaintenance(maintenance: VehicleMaintenance)

    @Query("SELECT * FROM vehicle_maintenances WHERE id = :id LIMIT 1")
    suspend fun getMaintenanceById(id: Int): VehicleMaintenance?

    @Query("SELECT * FROM vehicle_maintenances WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getMaintenanceByRemoteId(remoteId: String): VehicleMaintenance?

    @Query("SELECT * FROM vehicle_maintenances WHERE updatedAt > :lastSync")
    suspend fun getMaintenancesUpdatedAfterSync(lastSync: Long): List<VehicleMaintenance>

    @Delete
    suspend fun deleteMaintenance(maintenance: VehicleMaintenance)

    @Query("SELECT * FROM vehicle_expenses")
    suspend fun getAllExpensesSync(): List<VehicleExpense>

    @Query("SELECT * FROM vehicle_expenses ORDER BY date DESC")
    fun getAllExpenses(): Flow<List<VehicleExpense>>

    @Query("SELECT * FROM vehicle_expenses WHERE vehicleId = :vehicleId ORDER BY date DESC")
    fun getExpensesByVehicle(vehicleId: Int): Flow<List<VehicleExpense>>

    @Query("SELECT * FROM vehicle_expenses WHERE vehicleId = :vehicleId")
    suspend fun getExpensesByVehicleStatic(vehicleId: Int): List<VehicleExpense>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExpense(expense: VehicleExpense)

    @Update
    suspend fun updateExpense(expense: VehicleExpense)

    @Query("SELECT * FROM vehicle_expenses WHERE id = :id LIMIT 1")
    suspend fun getExpenseById(id: Int): VehicleExpense?

    @Query("SELECT * FROM vehicle_expenses WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getExpenseByRemoteId(remoteId: String): VehicleExpense?

    @Query("SELECT * FROM vehicle_expenses WHERE updatedAt > :lastSync")
    suspend fun getExpensesUpdatedAfterSync(lastSync: Long): List<VehicleExpense>

    @Query("SELECT * FROM vehicle_expenses WHERE maintenanceId = :maintenanceId")
    suspend fun getExpensesByMaintenance(maintenanceId: Int): List<VehicleExpense>

    @Query("DELETE FROM vehicle_expenses WHERE maintenanceId = :maintenanceId")
    suspend fun deleteExpensesByMaintenance(maintenanceId: Int)

    @Query("DELETE FROM vehicle_expenses WHERE vehicleId = :vehicleId")
    suspend fun deleteExpensesByVehicle(vehicleId: Int)

    @Query("DELETE FROM vehicle_maintenances WHERE vehicleId = :vehicleId")
    suspend fun deleteMaintenancesByVehicle(vehicleId: Int)

    @Delete
    suspend fun deleteExpense(expense: VehicleExpense)

    @Query("SELECT * FROM vehicle_services WHERE id = :id")
    suspend fun getReminderById(id: Int): VehicleServiceReminder?

    @Query("SELECT * FROM vehicle_services WHERE vehicleId = :vehicleId")
    fun getRemindersByVehicle(vehicleId: Int): Flow<List<VehicleServiceReminder>>

    @Query("SELECT * FROM vehicle_services ORDER BY expiryDate ASC")
    fun getAllReminders(): Flow<List<VehicleServiceReminder>>

    @Query("SELECT * FROM vehicle_services ORDER BY expiryDate ASC")
    fun getAllRemindersRawSync(): List<VehicleServiceReminder>

    @Query("SELECT * FROM vehicle_services WHERE vehicleId = :vehicleId")
    suspend fun getRemindersByVehicleStatic(vehicleId: Int): List<VehicleServiceReminder>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: VehicleServiceReminder): Long

    @Update
    suspend fun updateReminder(reminder: VehicleServiceReminder)

    @Query("SELECT * FROM vehicle_services WHERE updatedAt > :lastSync")
    suspend fun getRemindersUpdatedAfterSync(lastSync: Long): List<VehicleServiceReminder>

    @Delete
    suspend fun deleteReminder(reminder: VehicleServiceReminder)

    @Query("SELECT * FROM vehicle_services WHERE isCompleted = 0 AND isDeleted = 0 AND expiryDate <= :currentTime")
    suspend fun getOverdueReminders(currentTime: Long): List<VehicleServiceReminder>

    @Query("SELECT * FROM vehicle_services WHERE remoteId = :remoteId LIMIT 1")
    suspend fun getReminderByRemoteId(remoteId: String): VehicleServiceReminder?

    @Query("SELECT * FROM vehicle_services WHERE maintenanceId = :maintenanceId LIMIT 1")
    suspend fun getReminderByMaintenanceId(maintenanceId: Int): VehicleServiceReminder?

    @Query("DELETE FROM vehicle_services WHERE maintenanceId = :maintenanceId")
    suspend fun deleteRemindersByMaintenance(maintenanceId: Int)
}
