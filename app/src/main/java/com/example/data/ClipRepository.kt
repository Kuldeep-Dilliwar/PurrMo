package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class ClipRepository(private val dao: SlowMoClipDao) {
    val allClips: Flow<List<SlowMoClipEntity>> = dao.observeAllClips()

    suspend fun insertClip(clip: SlowMoClipEntity): Long = dao.insertClip(clip)

    suspend fun renameClip(id: Long, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isNotEmpty()) {
            dao.updateTitle(id, trimmed)
        }
    }

    suspend fun markSavedToGallery(id: Long) {
        dao.markSavedToGallery(id)
    }

    suspend fun deleteClip(clip: SlowMoClipEntity) {
        dao.deleteClipById(clip.id)
        withContext(Dispatchers.IO) {
            runCatching { File(clip.filePath).takeIf { it.exists() }?.delete() }
            runCatching { File(clip.thumbnailPath).takeIf { it.exists() }?.delete() }
        }
    }
}
