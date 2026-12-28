package com.isaac.ridelab.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.isaac.ridelab.data.model.RideSession
import com.isaac.ridelab.data.model.RideSample

@Database(entities = [RideSession::class, RideSample::class], version = 11, exportSchema = true)
abstract class RideDatabase : RoomDatabase() {
    abstract fun rides(): RideDao
    companion object {
        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN workoutStructureJson TEXT")
            }
        }
        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN calendarEventId TEXT")
            }
        }
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN workoutDescription TEXT")
            }
        }
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN simulationCdaM2 REAL")
                // Rows recorded before CdA was configurable used the 0.2227 model.
                db.execSQL("UPDATE ride_sessions SET simulationCdaM2 = 0.2227")
            }
        }
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_samples ADD COLUMN externalPowerWatts2 INTEGER")
            }
        }
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN simulatedRouteName TEXT")
            }
        }
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN simulationBikeWeightKg REAL")
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN simulationTirePressurePsi REAL")
            }
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN simulatedRouteId TEXT")
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN bodyWeightKg REAL")
            }
        }
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ride_sessions ADD COLUMN analyticsFtpWatts INTEGER")
            }
        }
    }
}
