package com.example.engine

import java.io.File
import java.util.Locale

enum class ImportStreamStrategy {
    DIRECT_ZERO_COPY,
    STAGE_TO_TEMP_CACHE,
}

data class TempCacheSummary(
    val totalBytes: Long = 0L,
    val reclaimableBytes: Long = 0L,
    val protectedBytes: Long = 0L,
    val totalFileCount: Int = 0,
    val reclaimableFileCount: Int = 0,
) {
    val hasReclaimableCache: Boolean get() = reclaimableBytes > 0L || reclaimableFileCount > 0
}

data class TempCacheSweepResult(
    val deletedFileCount: Int = 0,
    val freedBytes: Long = 0L,
    val remainingBytes: Long = 0L,
    val protectedFileCount: Int = 0,
)

/**
 * Pure-Kotlin policy & file sweeper for PurrMo's temporary cache directories (`cacheDir`).
 *
 * Safety guarantees:
 * - Strictly confined to temporary scratch items inside `cacheDir`:
 *   1. `cacheDir/shared_imports/` (legacy v1.0.4 copies or fallback non-seekable stream staging)
 *   2. `cacheDir/purrmo_vid_*.mp4` (orphaned video-only scratch files from interrupted renders)
 *   3. `cacheDir/purrmo_sample_kitten_leap.mp4` (only on explicit manual Clear Temp Cache)
 * - NEVER touches permanent user exports in `filesDir/purrmo_clips`.
 * - NEVER deletes any file path in [protectedPaths] (active Studio clip + active/queued renders)
 *   or active `purrmo_vid_*.mp4` scratch files while [hasActiveRender] is true.
 */
object PurrTempCacheManager {

    const val SHARED_IMPORTS_DIR_NAME = "shared_imports"
    const val TEMP_RENDER_PREFIX = "purrmo_vid_"
    const val SAMPLE_CLIP_FILE_NAME = "purrmo_sample_kitten_leap.mp4"

    /**
     * Decides whether an imported video URI should be streamed zero-copy directly from its
     * original provider (`content://` or `file://`) or staged into a single temporary cache slot.
     */
    fun decideImportStrategy(
        uriScheme: String?,
        isDirectDescriptorSeekable: Boolean,
    ): ImportStreamStrategy {
        return when {
            uriScheme == null || uriScheme.equals("file", ignoreCase = true) ->
                ImportStreamStrategy.DIRECT_ZERO_COPY
            uriScheme.equals("content", ignoreCase = true) && isDirectDescriptorSeekable ->
                ImportStreamStrategy.DIRECT_ZERO_COPY
            else ->
                ImportStreamStrategy.STAGE_TO_TEMP_CACHE
        }
    }

    /**
     * Inspects temporary cache usage inside [cacheDir] without mutating any files.
     */
    fun inspectTempCache(
        cacheDir: File,
        protectedPaths: Set<String> = emptySet(),
        hasActiveRender: Boolean = false,
        includeSampleClip: Boolean = true,
    ): TempCacheSummary {
        val normalizedProtected = normalizePaths(protectedPaths)
        val candidates = collectTempCacheEntries(cacheDir, includeSampleClip = includeSampleClip)

        var totalBytes = 0L
        var reclaimableBytes = 0L
        var protectedBytes = 0L
        var totalFiles = 0
        var reclaimableFiles = 0

        for (entry in candidates) {
            val file = entry.file
            if (!file.exists() || !file.isFile) continue
            val size = file.length().coerceAtLeast(0L)
            totalBytes += size
            totalFiles++

            val isProtected = isEntryProtected(entry, normalizedProtected, hasActiveRender)
            if (isProtected) {
                protectedBytes += size
            } else {
                reclaimableBytes += size
                reclaimableFiles++
            }
        }

        return TempCacheSummary(
            totalBytes = totalBytes,
            reclaimableBytes = reclaimableBytes,
            protectedBytes = protectedBytes,
            totalFileCount = totalFiles,
            reclaimableFileCount = reclaimableFiles,
        )
    }

    /**
     * Sweeps all unreferenced temporary files inside [cacheDir] with **zero** old copies retained.
     */
    fun sweepTempCache(
        cacheDir: File,
        protectedPaths: Set<String> = emptySet(),
        hasActiveRender: Boolean = false,
        includeSampleClip: Boolean = false,
    ): TempCacheSweepResult {
        val normalizedProtected = normalizePaths(protectedPaths)
        val candidates = collectTempCacheEntries(cacheDir, includeSampleClip = includeSampleClip)

        var deletedCount = 0
        var freedBytes = 0L
        var remainingBytes = 0L
        var protectedCount = 0

        for (entry in candidates) {
            val file = entry.file
            if (!file.exists() || !file.isFile) continue
            val size = file.length().coerceAtLeast(0L)

            if (isEntryProtected(entry, normalizedProtected, hasActiveRender)) {
                remainingBytes += size
                protectedCount++
                continue
            }

            val deleted = runCatching { file.delete() }.getOrDefault(false)
            if (deleted) {
                deletedCount++
                freedBytes += size
            } else if (file.exists()) {
                remainingBytes += file.length().coerceAtLeast(0L)
            }
        }

        // Prune empty nested subdirectories inside shared_imports if any exist
        val importsDir = File(cacheDir, SHARED_IMPORTS_DIR_NAME)
        if (importsDir.exists() && importsDir.isDirectory) {
            importsDir.listFiles()?.filter { it.isDirectory }?.forEach { sub ->
                if (sub.listFiles().isNullOrEmpty()) {
                    runCatching { sub.delete() }
                }
            }
        }

        return TempCacheSweepResult(
            deletedFileCount = deletedCount,
            freedBytes = freedBytes,
            remainingBytes = remainingBytes,
            protectedFileCount = protectedCount,
        )
    }

    /**
     * Formats byte counts into a clean, compact human-readable label (e.g., `0 MB`, `42.8 MB`, `2.50 GB`).
     */
    fun formatStorageSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe == 0L -> "0 MB"
            safe < 1_024L -> "$safe B"
            safe < 1_024L * 1_024L -> String.format(Locale.US, "%.1f KB", safe / 1_024.0)
            safe < 1_024L * 1_024L * 1_024L -> String.format(Locale.US, "%.1f MB", safe / (1_024.0 * 1_024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1_024.0 * 1_024.0 * 1_024.0))
        }
    }

    private enum class EntryKind {
        SHARED_IMPORT,
        RENDER_SCRATCH,
        SAMPLE_CLIP,
    }

    private data class CacheEntry(
        val file: File,
        val kind: EntryKind,
    )

    private fun collectTempCacheEntries(
        cacheDir: File,
        includeSampleClip: Boolean,
    ): List<CacheEntry> {
        if (!cacheDir.exists() || !cacheDir.isDirectory) return emptyList()
        val entries = mutableListOf<CacheEntry>()

        val importsDir = File(cacheDir, SHARED_IMPORTS_DIR_NAME)
        if (importsDir.exists() && importsDir.isDirectory) {
            importsDir.walkTopDown()
                .filter { it.isFile }
                .forEach { file -> entries.add(CacheEntry(file, EntryKind.SHARED_IMPORT)) }
        }

        cacheDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            when {
                file.name.startsWith(TEMP_RENDER_PREFIX) && file.name.endsWith(".mp4") -> {
                    entries.add(CacheEntry(file, EntryKind.RENDER_SCRATCH))
                }
                includeSampleClip && file.name == SAMPLE_CLIP_FILE_NAME -> {
                    entries.add(CacheEntry(file, EntryKind.SAMPLE_CLIP))
                }
            }
        }

        return entries
    }

    private fun isEntryProtected(
        entry: CacheEntry,
        normalizedProtected: Set<String>,
        hasActiveRender: Boolean,
    ): Boolean {
        if (entry.kind == EntryKind.RENDER_SCRATCH && hasActiveRender) {
            return true
        }
        val abs = entry.file.absolutePath
        if (abs in normalizedProtected) return true
        val canonical = runCatching { entry.file.canonicalPath }.getOrNull()
        return canonical != null && canonical in normalizedProtected
    }

    private fun normalizePaths(paths: Set<String>): Set<String> {
        if (paths.isEmpty()) return emptySet()
        return buildSet {
            for (raw in paths) {
                if (raw.isBlank()) continue
                add(raw)
                runCatching { File(raw).canonicalPath }.getOrNull()?.let { add(it) }
            }
        }
    }
}
