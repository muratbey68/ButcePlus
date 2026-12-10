package com.my.butceyonetimi

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        Payment::class, Income::class, VaultItem::class,
        Vehicle::class, VehicleMaintenance::class, VehicleExpense::class, VehicleServiceReminder::class,
        AppNotification::class
    ],
    version = 32,
    exportSchema = false
)
abstract class PaymentDatabase : RoomDatabase() {

    abstract fun paymentDao(): PaymentDao
    abstract fun incomeDao(): IncomeDao
    abstract fun vaultDao(): VaultDao
    abstract fun vehicleDao(): VehicleDao
    abstract fun notificationDao(): NotificationDao

    companion object {
        @Volatile
        private var INSTANCE: PaymentDatabase? = null

        private val MIGRATION_29_30 = object : Migration(29, 30) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Delete duplicates based on remoteId before adding unique index
                
                // 1. Vehicles
                db.execSQL("""
                    DELETE FROM vehicles 
                    WHERE id NOT IN (
                        SELECT MIN(id) 
                        FROM vehicles 
                        GROUP BY remoteId
                    ) AND remoteId IS NOT NULL AND remoteId != ''
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_vehicles_remoteId` ON `vehicles` (`remoteId`)")

                // 2. Vehicle Maintenances
                db.execSQL("""
                    DELETE FROM vehicle_maintenances 
                    WHERE id NOT IN (
                        SELECT MIN(id) 
                        FROM vehicle_maintenances 
                        GROUP BY remoteId
                    ) AND remoteId IS NOT NULL AND remoteId != ''
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_vehicle_maintenances_remoteId` ON `vehicle_maintenances` (`remoteId`)")

                // 3. Vehicle Expenses
                db.execSQL("""
                    DELETE FROM vehicle_expenses 
                    WHERE id NOT IN (
                        SELECT MIN(id) 
                        FROM vehicle_expenses 
                        GROUP BY remoteId
                    ) AND remoteId IS NOT NULL AND remoteId != ''
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_vehicle_expenses_remoteId` ON `vehicle_expenses` (`remoteId`)")

                // 4. Vehicle Services
                db.execSQL("""
                    DELETE FROM vehicle_services 
                    WHERE id NOT IN (
                        SELECT MIN(id) 
                        FROM vehicle_services 
                        GROUP BY remoteId
                    ) AND remoteId IS NOT NULL AND remoteId != ''
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_vehicle_services_remoteId` ON `vehicle_services` (`remoteId`)")

                // 5. Payments
                db.execSQL("""
                    DELETE FROM payments 
                    WHERE id NOT IN (
                        SELECT MIN(id) 
                        FROM payments 
                        GROUP BY remoteId
                    ) AND remoteId IS NOT NULL AND remoteId != ''
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_payments_remoteId` ON `payments` (`remoteId`)")

                // 6. Incomes
                db.execSQL("""
                    DELETE FROM incomes 
                    WHERE id NOT IN (
                        SELECT MIN(id) 
                        FROM incomes 
                        GROUP BY remoteId
                    ) AND remoteId IS NOT NULL AND remoteId != ''
                """)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_incomes_remoteId` ON `incomes` (`remoteId`)")
            }
        }

        private val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN insuranceCompany TEXT")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN insurancePolicyNo TEXT")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN cascoCompany TEXT")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN cascoPolicyNo TEXT")
            }
        }

        private val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicle_services ADD COLUMN note TEXT")
            }
        }

        private val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN purchasePrice REAL")
            }
        }

        private val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Add missing columns to vehicle_maintenances
                db.execSQL("ALTER TABLE vehicle_maintenances ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vehicle_maintenances ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vehicle_maintenances ADD COLUMN createdBy TEXT")
                
                // Add missing columns to vehicle_expenses
                db.execSQL("ALTER TABLE vehicle_expenses ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vehicle_expenses ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vehicle_expenses ADD COLUMN createdBy TEXT")
                
                val now = System.currentTimeMillis()
                db.execSQL("UPDATE vehicle_maintenances SET createdAt = $now, updatedAt = $now")
                db.execSQL("UPDATE vehicle_expenses SET createdAt = $now, updatedAt = $now")
            }
        }

        private val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN insuranceStartDate INTEGER")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN cascoStartDate INTEGER")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN inspectionDate INTEGER")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN exhaustEmissionDate INTEGER")
            }
        }

        private val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN chassisNumber TEXT")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN engineNumber TEXT")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN registrationDate INTEGER")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN registrationSeriesNumber TEXT")
                db.execSQL("ALTER TABLE vehicles ADD COLUMN installmentType TEXT")
            }
        }

        private val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vehicles ADD COLUMN createdBy TEXT")
            }
        }

        private val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS vehicles (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        plate TEXT NOT NULL,
                        brand TEXT,
                        model TEXT,
                        year INTEGER,
                        fuelType TEXT,
                        currentMileage INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS vehicle_maintenances (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        vehicleId INTEGER NOT NULL,
                        description TEXT NOT NULL,
                        mileage INTEGER NOT NULL,
                        date INTEGER NOT NULL,
                        cost REAL NOT NULL,
                        type TEXT NOT NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS vehicle_expenses (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        vehicleId INTEGER NOT NULL,
                        description TEXT NOT NULL,
                        amount REAL NOT NULL,
                        date INTEGER NOT NULL,
                        category TEXT NOT NULL,
                        paymentId INTEGER
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS vehicle_services (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        vehicleId INTEGER NOT NULL,
                        serviceName TEXT NOT NULL,
                        expiryDate INTEGER NOT NULL,
                        reminderDays INTEGER NOT NULL DEFAULT 15,
                        isCompleted INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }

        private val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Incomes tablosuna updatedBy ekle
                db.execSQL("ALTER TABLE incomes ADD COLUMN updatedBy TEXT")
                
                // Vault_items tablosuna eksik alanları ekle
                db.execSQL("ALTER TABLE vault_items ADD COLUMN updatedBy TEXT")
                db.execSQL("ALTER TABLE vault_items ADD COLUMN updatedAt INTEGER")
                db.execSQL("ALTER TABLE vault_items ADD COLUMN isShared INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vault_items ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE vault_items ADD COLUMN periodId TEXT")
            }
        }

        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Payments indices
                db.execSQL("CREATE INDEX IF NOT EXISTS index_payments_paymentDate ON payments(paymentDate)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_payments_isActive ON payments(isActive)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_payments_isDeleted ON payments(isDeleted)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_payments_createdAt ON payments(createdAt)")
                
                // Incomes indices
                db.execSQL("CREATE INDEX IF NOT EXISTS index_incomes_createdAt ON incomes(createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_incomes_isDeleted ON incomes(isDeleted)")
            }
        }

        private val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Kategori ismini kalıcı olarak güncelle
                db.execSQL("UPDATE payments SET category = 'Kredi-Kredi Kartı' WHERE category = 'Kredi-Kredi K.'")
                db.execSQL("UPDATE incomes SET category = 'Kredi-Kredi Kartı' WHERE category = 'Kredi-Kredi K.'")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE payments ADD COLUMN createdBy TEXT")
                db.execSQL("ALTER TABLE payments ADD COLUMN householdId TEXT")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE payments ADD COLUMN isShared INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE payments ADD COLUMN paidBy TEXT")
                db.execSQL("ALTER TABLE payments ADD COLUMN completionDate INTEGER")
            }
        }

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE payments ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
                val now = System.currentTimeMillis()
                db.execSQL("UPDATE payments SET createdAt = $now WHERE createdAt = 0")
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE payments ADD COLUMN isInstallment INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE payments ADD COLUMN totalInstallments INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE payments ADD COLUMN currentInstallment INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE payments ADD COLUMN installmentGroupId TEXT")
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE payments ADD COLUMN updatedBy TEXT")
                db.execSQL("ALTER TABLE payments ADD COLUMN updatedAt INTEGER")
            }
        }

        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS vault_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        amount REAL NOT NULL,
                        quantity REAL NOT NULL,
                        type TEXT NOT NULL,
                        assetPrice REAL NOT NULL,
                        currencyCode TEXT NOT NULL,
                        remoteId TEXT NOT NULL,
                        createdBy TEXT,
                        householdId TEXT,
                        createdAt INTEGER NOT NULL,
                        isAutoTransfer INTEGER NOT NULL DEFAULT 0,
                        note TEXT
                    )
                """.trimIndent())
            }
        }

        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE vault_items ADD COLUMN isManualPrice INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_30_31 = object : Migration(30, 31) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS app_notifications (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        title TEXT NOT NULL,
                        message TEXT NOT NULL,
                        type TEXT,
                        timestamp INTEGER NOT NULL,
                        isEducational INTEGER NOT NULL,
                        remoteId TEXT,
                        isRead INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
            }
        }

        private val MIGRATION_31_32 = object : Migration(31, 32) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_notifications ADD COLUMN articleContent TEXT")
            }
        }

        fun getDatabase(context: Context): PaymentDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    PaymentDatabase::class.java,
                    "payment_database"
                )
                .addMigrations(
                    MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, 
                    MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, 
                    MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19,
                    MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22,
                    MIGRATION_22_23, MIGRATION_23_24, MIGRATION_24_25,
                    MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, 
                    MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32
                )
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
