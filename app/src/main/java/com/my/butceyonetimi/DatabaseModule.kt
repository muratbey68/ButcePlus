package com.my.butceyonetimi

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PaymentDatabase {
        return PaymentDatabase.getDatabase(context)
    }

    @Provides
    fun providePaymentDao(database: PaymentDatabase): PaymentDao {
        return database.paymentDao()
    }

    @Provides
    fun provideIncomeDao(database: PaymentDatabase): IncomeDao {
        return database.incomeDao()
    }

    @Provides
    fun provideVaultDao(database: PaymentDatabase): VaultDao {
        return database.vaultDao()
    }

    @Provides
    fun provideVehicleDao(database: PaymentDatabase): VehicleDao {
        return database.vehicleDao()
    }

    @Provides
    fun provideNotificationDao(database: PaymentDatabase): NotificationDao {
        return database.notificationDao()
    }

    @Provides
    @Singleton
    fun provideSyncManager(
        paymentDao: PaymentDao,
        incomeDao: IncomeDao,
        vaultDao: VaultDao,
        vehicleDao: VehicleDao,
        notificationDao: NotificationDao,
        @ApplicationContext context: Context
    ): SyncManager {
        return SyncManager(paymentDao, incomeDao, vaultDao, vehicleDao, notificationDao, context)
    }

    @Provides
    @Singleton
    fun provideRepository(paymentDao: PaymentDao, syncManager: SyncManager): PaymentRepository {
        return PaymentRepository(paymentDao, syncManager)
    }

    @Provides
    @Singleton
    fun provideIncomeRepository(incomeDao: IncomeDao, syncManager: SyncManager): IncomeRepository {
        return IncomeRepository(incomeDao, syncManager)
    }

    @Provides
    @Singleton
    fun provideVaultRepository(vaultDao: VaultDao, syncManager: SyncManager): VaultRepository {
        return VaultRepository(vaultDao, syncManager)
    }

    @Provides
    @Singleton
    fun provideVehicleRepository(
        vehicleDao: VehicleDao,
        syncManager: SyncManager,
        @ApplicationContext context: Context
    ): VehicleRepository {
        return VehicleRepository(vehicleDao, syncManager, context)
    }
}
