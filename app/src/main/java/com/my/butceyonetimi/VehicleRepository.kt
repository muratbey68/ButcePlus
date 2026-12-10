package com.my.butceyonetimi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VehicleRepository @Inject constructor(
    private val vehicleDao: VehicleDao,
    val syncManager: SyncManager,
    @dagger.hilt.android.qualifiers.ApplicationContext val context: android.content.Context
) {
    fun getAllVehicles(): Flow<List<Vehicle>> = vehicleDao.getAllVehicles()

    suspend fun insertVehicle(vehicle: Vehicle): Long {
        val id = vehicleDao.insertVehicle(vehicle)
        syncManager.syncVehicleToCloud(vehicle.copy(id = id.toInt()))
        return id
    }

    suspend fun updateVehicle(vehicle: Vehicle) {
        vehicleDao.updateVehicle(vehicle)
        syncManager.syncVehicleToCloud(vehicle)
    }

    suspend fun updateAllVehicles(vehicles: List<Vehicle>) {
        vehicleDao.updateAll(vehicles)
        vehicles.forEach { syncManager.syncVehicleToCloud(it) }
    }

    suspend fun deleteVehicle(vehicle: Vehicle) {
        // Soft delete for sync
        val vehicleToDelete = vehicle.copy(isDeleted = true, updatedAt = System.currentTimeMillis())
        vehicleDao.updateVehicle(vehicleToDelete)
        syncManager.syncVehicleToCloud(vehicleToDelete)
        
        // Physical deletion will be handled by REMOVED event in SyncManager or local cleanup if needed
        // For now, let's keep it in DB as isDeleted=true to ensure sync propagates
    }

    fun getAllMaintenances(): Flow<List<VehicleMaintenance>> = 
        vehicleDao.getAllMaintenances()

    suspend fun getAllMaintenancesSync(): List<VehicleMaintenance> = 
        vehicleDao.getAllMaintenancesSync()

    fun getMaintenances(vehicleId: Int): Flow<List<VehicleMaintenance>> = 
        vehicleDao.getMaintenancesByVehicle(vehicleId)

    suspend fun insertMaintenance(maintenance: VehicleMaintenance): Long {
        val maintenanceToInsert = if (maintenance.remoteId == null) {
            maintenance.copy(remoteId = java.util.UUID.randomUUID().toString())
        } else {
            maintenance
        }
        val id = vehicleDao.insertMaintenance(maintenanceToInsert)
        val finalMaintenance = maintenanceToInsert.copy(id = id.toInt())
        syncManager.syncMaintenanceToCloud(finalMaintenance)
        return id
    }

    suspend fun deleteMaintenance(maintenance: VehicleMaintenance) {
        // Sync: Delete from cloud first or handle soft delete
        maintenance.remoteId?.let { remoteId ->
            syncManager.deleteMaintenanceFromCloud(remoteId)
        }
        vehicleDao.deleteMaintenance(maintenance)
        
        // Also handle dependent expenses
        val dependentExpenses = vehicleDao.getExpensesByMaintenance(maintenance.id)
        dependentExpenses.forEach { expense ->
            expense.remoteId?.let { syncManager.deleteVehicleExpenseFromCloud(it) }
        }
        vehicleDao.deleteExpensesByMaintenance(maintenance.id)

        // Delete associated reminders
        vehicleDao.deleteRemindersByMaintenance(maintenance.id)
    }

    suspend fun updateMaintenance(maintenance: VehicleMaintenance) {
        vehicleDao.updateMaintenance(maintenance)
        syncManager.uploadMaintenanceToCloud(maintenance)
    }

    suspend fun getExpensesByMaintenance(maintenanceId: Int): List<VehicleExpense> {
        return vehicleDao.getExpensesByMaintenance(maintenanceId)
    }

    suspend fun updateExpense(expense: VehicleExpense) {
        vehicleDao.updateExpense(expense)
        syncManager.uploadVehicleExpenseToCloud(expense)
    }

    suspend fun getMaintenanceById(id: Int) = vehicleDao.getMaintenanceById(id)

    suspend fun getMaintenancesStatic(vehicleId: Int): List<VehicleMaintenance> = withContext(Dispatchers.IO) {
        vehicleDao.getMaintenancesByVehicleStatic(vehicleId)
    }

    suspend fun getExpensesStatic(vehicleId: Int): List<VehicleExpense> = withContext(Dispatchers.IO) {
        vehicleDao.getExpensesByVehicleStatic(vehicleId)
    }

    suspend fun getAllVehiclesRawSync(): List<Vehicle> = withContext(Dispatchers.IO) {
        vehicleDao.getAllVehiclesRawSync()
    }

    fun getAllExpenses(): Flow<List<VehicleExpense>> = 
        vehicleDao.getAllExpenses()

    suspend fun getAllExpensesSync(): List<VehicleExpense> = 
        vehicleDao.getAllExpensesSync()

    fun getExpenses(vehicleId: Int): Flow<List<VehicleExpense>> = 
        vehicleDao.getExpensesByVehicle(vehicleId)

    suspend fun insertExpense(expense: VehicleExpense) {
        val expenseToInsert = if (expense.remoteId == null) {
            expense.copy(remoteId = java.util.UUID.randomUUID().toString())
        } else {
            expense
        }
        vehicleDao.insertExpense(expenseToInsert)
        val insertedExpense = vehicleDao.getExpenseByRemoteId(expenseToInsert.remoteId!!)
        if (insertedExpense != null) {
            syncManager.syncVehicleExpenseToCloud(insertedExpense)
        }
    }

    suspend fun deleteExpense(expense: VehicleExpense) {
        // Sync: Delete from cloud
        expense.remoteId?.let { remoteId ->
            syncManager.deleteVehicleExpenseFromCloud(remoteId)
        }
        
        vehicleDao.deleteExpense(expense)
    }

    suspend fun getReminderById(id: Int): VehicleServiceReminder? {
        return vehicleDao.getReminderById(id)
    }

    suspend fun getReminderByMaintenanceId(maintenanceId: Int): VehicleServiceReminder? {
        return vehicleDao.getReminderByMaintenanceId(maintenanceId)
    }

    suspend fun deleteRemindersByMaintenance(maintenanceId: Int) {
        vehicleDao.deleteRemindersByMaintenance(maintenanceId)
    }

    suspend fun getOverdueReminders(currentTime: Long): List<VehicleServiceReminder> {
        return vehicleDao.getOverdueReminders(currentTime)
    }

    fun getReminders(vehicleId: Int): Flow<List<VehicleServiceReminder>> = 
        vehicleDao.getRemindersByVehicle(vehicleId)

    fun getAllReminders(): Flow<List<VehicleServiceReminder>> = 
        vehicleDao.getAllReminders()

    suspend fun getRemindersStatic(vehicleId: Int): List<VehicleServiceReminder> = withContext(Dispatchers.IO) {
        vehicleDao.getRemindersByVehicleStatic(vehicleId)
    }

    suspend fun insertReminder(reminder: VehicleServiceReminder): Long {
        val maintenanceRemoteId = reminder.maintenanceId?.let { vehicleDao.getMaintenanceById(it)?.remoteId }
        val reminderToInsert = if (reminder.remoteId == null) {
            reminder.copy(
                remoteId = java.util.UUID.randomUUID().toString(),
                maintenanceRemoteId = maintenanceRemoteId,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
        } else {
            reminder.copy(
                maintenanceRemoteId = maintenanceRemoteId,
                updatedAt = System.currentTimeMillis()
            )
        }
        val id = vehicleDao.insertReminder(reminderToInsert)
        val finalReminder = reminderToInsert.copy(id = id.toInt())
        syncManager.syncReminderToCloud(finalReminder)
        return id
    }

    suspend fun updateReminder(reminder: VehicleServiceReminder) {
        val maintenanceRemoteId = reminder.maintenanceId?.let { vehicleDao.getMaintenanceById(it)?.remoteId }
        val updatedReminder = reminder.copy(
            maintenanceRemoteId = maintenanceRemoteId,
            updatedAt = System.currentTimeMillis()
        )
        vehicleDao.updateReminder(updatedReminder)
        syncManager.syncReminderToCloud(updatedReminder)
    }

    suspend fun deleteReminder(reminder: VehicleServiceReminder) {
        val reminderToDelete = reminder.copy(isDeleted = true, updatedAt = System.currentTimeMillis())
        vehicleDao.updateReminder(reminderToDelete)
        syncManager.syncReminderToCloud(reminderToDelete)
    }
}
