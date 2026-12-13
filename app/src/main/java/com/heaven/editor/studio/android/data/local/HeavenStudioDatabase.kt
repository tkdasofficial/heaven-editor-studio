package com.heaven.editor.studio.android.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [ProjectEntity::class], version = 2, exportSchema = false)
abstract class HeavenStudioDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        @Volatile
        private var INSTANCE: HeavenStudioDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_projects_archived_modified` ON `projects` (`isArchived`, `modifiedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_projects_name` ON `projects` (`name`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_projects_recovery` ON `projects` (`recoveryTimestamp`)")
            }
        }

        fun getInstance(context: Context): HeavenStudioDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HeavenStudioDatabase::class.java,
                    "heaven_studio_local.db"
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
