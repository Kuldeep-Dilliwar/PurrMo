package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SlowMoClipDao {
    @Query("SELECT * FROM slow_mo_clips ORDER BY createdAt DESC")
    fun observeAllClips(): Flow<List<SlowMoClipEntity>>

    @Query("SELECT * FROM slow_mo_clips WHERE id = :id LIMIT 1")
    suspend fun getClipById(id: Long): SlowMoClipEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClip(clip: SlowMoClipEntity): Long

    @Query("UPDATE slow_mo_clips SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)

    @Query("UPDATE slow_mo_clips SET savedToGallery = 1 WHERE id = :id")
    suspend fun markSavedToGallery(id: Long)

    @Query("DELETE FROM slow_mo_clips WHERE id = :id")
    suspend fun deleteClipById(id: Long)
}
