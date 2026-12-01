package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class ClipRepository(
    private val dao: SlowMoClipDao,
    private val clipsDirectory: File? = null,
) {
    val allClips: Flow<List<SlowMoClipEntity>> = dao.observeAllClips()

    suspend fun insertClip(clip: SlowMoClipEntity): Long = dao.insertClip(clip)

    suspend fun renameClip(id: Long, newTitle: String): String? {
        val sanitized = sanitizeClipTitle(newTitle)
        if (sanitized.isNotEmpty()) {
            dao.updateTitle(id, sanitized)
            return sanitized
        }
        return null
    }

    suspend fun markSavedToGallery(id: Long) {
        dao.markSavedToGallery(id)
    }

    suspend fun deleteClip(clip: SlowMoClipEntity) {
        dao.deleteClipById(clip.id)
        withContext(Dispatchers.IO) {
            deleteConfinedFile(clip.filePath)
            deleteConfinedFile(clip.thumbnailPath)
        }
    }

    private fun deleteConfinedFile(path: String) {
        if (path.isBlank()) return
        runCatching {
            val target = File(path)
            val allowedDir = clipsDirectory
            if (allowedDir != null && !isPathConfinedToDirectory(target, allowedDir)) {
                return
            }
            if (target.exists() && target.isFile) {
                target.delete()
            }
        }
    }

    companion object {
        const val MAX_CLIP_TITLE_LENGTH = 80

        /**
         * Strips ASCII/Unicode control characters and newlines, collapses runs of whitespace,
         * and enforces a safe single-line maximum length for user-edited clip titles.
         */
        fun sanitizeClipTitle(rawTitle: String, maxLength: Int = MAX_CLIP_TITLE_LENGTH): String {
            val cleaned = buildString(rawTitle.length) {
                for (ch in rawTitle) {
                    if (ch == '\r' || ch == '\n' || ch == '\t') {
                        append(' ')
                    } else if (!ch.isISOControl()) {
                        append(ch)
                    }
                }
            }
            return cleaned
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(maxLength.coerceAtLeast(1))
                .trim()
        }

        /**
         * Verifies via canonical path comparison that [targetFile] resides strictly inside
         * [allowedDir], preventing directory traversal or accidental deletion outside PurrMo's clips folder.
         */
        fun isPathConfinedToDirectory(targetFile: File, allowedDir: File): Boolean {
            return runCatching {
                val allowedCanonical = allowedDir.canonicalFile.path
                val targetCanonical = targetFile.canonicalFile.path
                val prefix = if (allowedCanonical.endsWith(File.separator)) {
                    allowedCanonical
                } else {
                    allowedCanonical + File.separator
                }
                targetCanonical.startsWith(prefix)
            }.getOrDefault(false)
        }
    }
}
