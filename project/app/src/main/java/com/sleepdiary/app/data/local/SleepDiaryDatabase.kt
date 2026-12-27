package com.sleepdiary.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sleepdiary.app.data.local.dao.CaptureDao
import com.sleepdiary.app.data.local.dao.MetaDao
import com.sleepdiary.app.data.local.dao.NightDao
import com.sleepdiary.app.data.local.dao.NightDraftDao
import com.sleepdiary.app.data.local.dao.SleepSessionDao
import com.sleepdiary.app.data.local.entity.CaptureEntity
import com.sleepdiary.app.data.local.entity.MetaEntity
import com.sleepdiary.app.data.local.entity.NightDraftEntity
import com.sleepdiary.app.data.local.entity.NightEntity
import com.sleepdiary.app.data.local.entity.SleepSessionEntity

@Database(
    entities = [
        NightEntity::class,
        CaptureEntity::class,
        NightDraftEntity::class,
        SleepSessionEntity::class,
        MetaEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class SleepDiaryDatabase : RoomDatabase() {
    abstract fun nightDao(): NightDao
    abstract fun captureDao(): CaptureDao
    abstract fun nightDraftDao(): NightDraftDao
    abstract fun sleepSessionDao(): SleepSessionDao
    abstract fun metaDao(): MetaDao

    companion object {
        private val upgrade = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE nights ADD COLUMN bedtime_sleepiness TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN mental_activity TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN bedtime_reason TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN prior_day_sleepiness TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN prior_wake_date TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN sleep_quality TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN rested TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN sleep_difficulties TEXT")
                db.execSQL("ALTER TABLE nights ADD COLUMN special_tags TEXT")
            }
        }

        const val DATABASE_NAME = "sleep_diary.db"

        /** SQLite-level append-only enforcement, in addition to the DAO not exposing mutations. */
        private val appendOnlyCallback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS captures_no_update BEFORE UPDATE ON captures " +
                        "BEGIN SELECT RAISE(ABORT, 'captures are append-only: UPDATE forbidden'); END",
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS captures_no_delete BEFORE DELETE ON captures " +
                        "BEGIN SELECT RAISE(ABORT, 'captures are append-only: DELETE forbidden'); END",
                )
            }
        }

        @Volatile
        private var instance: SleepDiaryDatabase? = null

        fun getInstance(context: Context): SleepDiaryDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SleepDiaryDatabase::class.java,
                    DATABASE_NAME,
                )
                    .addMigrations(upgrade)
                    .addCallback(appendOnlyCallback)
                    .build()
                    .also { instance = it }
            }

        fun create(context: Context): SleepDiaryDatabase = getInstance(context)
    }
}
