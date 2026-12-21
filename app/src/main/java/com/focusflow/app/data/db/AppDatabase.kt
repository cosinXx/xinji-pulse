package com.focusflow.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        HeartRateSampleEntity::class,
        MetricSampleEntity::class,
        StudySessionEntity::class,
        TimerRecordEntity::class,
        ImportantDateEntity::class,
        DeviceEntity::class,
        CalibrationEntity::class,
        StudyEventEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun heartRateDao(): HeartRateDao
    abstract fun metricDao(): MetricDao
    abstract fun studySessionDao(): StudySessionDao
    abstract fun timerRecordDao(): TimerRecordDao
    abstract fun importantDateDao(): ImportantDateDao
    abstract fun deviceDao(): DeviceDao
    abstract fun calibrationDao(): CalibrationDao
    abstract fun studyEventDao(): StudyEventDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** v1 → v2：新增学习事件时间轴表（保留历史心率/学习数据） */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `study_events` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sessionId` INTEGER, " +
                        "`timestamp` INTEGER NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`detail` TEXT, " +
                        "`source` TEXT NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_study_events_sessionId` ON `study_events` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_study_events_timestamp` ON `study_events` (`timestamp`)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `study_sessions` ADD COLUMN `mode` TEXT NOT NULL DEFAULT 'physiology'")
            }
        }

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "focusflow.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
