package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [SlowMoClipEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class PurrMoDatabase : RoomDatabase() {
    abstract fun slowMoClipDao(): SlowMoClipDao

    companion object {
        @Volatile
        private var INSTANCE: PurrMoDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE slow_mo_clips ADD COLUMN renderElapsedMs INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "ALTER TABLE slow_mo_clips ADD COLUMN averageRenderFps REAL NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "ALTER TABLE slow_mo_clips ADD COLUMN totalRenderedFrames INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        fun getInstance(context: Context): PurrMoDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PurrMoDatabase::class.java,
                    "purrmo_clips.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
