package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SlowMoClipEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class PurrMoDatabase : RoomDatabase() {
    abstract fun slowMoClipDao(): SlowMoClipDao

    companion object {
        @Volatile
        private var INSTANCE: PurrMoDatabase? = null

        fun getInstance(context: Context): PurrMoDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PurrMoDatabase::class.java,
                    "purrmo_clips.db",
                ).build().also { INSTANCE = it }
            }
        }
    }
}
