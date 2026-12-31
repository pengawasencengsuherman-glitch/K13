package com.example.aurum.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChecklistStateEntity::class,
        WorkflowStateEntity::class,
        KillSwitchConfigEntity::class,
        ExperimentLogEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AurumDatabase : RoomDatabase() {
    abstract fun aurumDao(): AurumDao

    companion object {
        @Volatile
        private var INSTANCE: AurumDatabase? = null

        fun getInstance(context: Context): AurumDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AurumDatabase::class.java,
                    "aurum_lab.db",
                ).setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
