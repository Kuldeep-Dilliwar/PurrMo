package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Lightweight, lifecycle-scoped frame extractor for PurrMo's wheel time picker Start/End preview
 * cards.
 *
 * Uses a single reusable [MediaMetadataRetriever] on a dedicated single-thread IO dispatcher with
 * a small in-memory LRU cache (`16` scaled bitmaps quantized to 50 ms) so spinning the wheels feels
 * snappy on 4K and multi-hour MKV/MP4 files without creating a second `MediaPlayer` or leaking
 * native decoder memory.
 */
class WheelFramePreviewExtractor(
    private val context: Context,
    private val videoUri: Uri,
) {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PurrMo-WheelFramePreview").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    private var retriever: MediaMetadataRetriever? = null
    private var released = false

    private val lruCache = object : LinkedHashMap<Long, Bitmap>(MAX_CACHE_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Bitmap>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    /**
     * Extracts a scaled preview frame at [timestampMs].
     *
     * When [exactFrame] is `false`, uses `OPTION_CLOSEST_SYNC` for instant scrub feedback; when
     * `true`, uses `OPTION_CLOSEST` so the settled Start/End preview reflects the exact frame.
     */
    suspend fun loadFrame(
        timestampMs: Long,
        exactFrame: Boolean = true,
    ): Bitmap? = withContext(dispatcher) {
        if (released) return@withContext null
        val quantizedMs = ((timestampMs.coerceAtLeast(0L) / 50L) * 50L)
        val cacheKey = if (exactFrame) quantizedMs else -(quantizedMs + 1L)

        // Exact frame satisfies both exact and fast requests
        lruCache[quantizedMs]?.takeIf { !it.isRecycled }?.let { return@withContext it }
        if (!exactFrame) {
            lruCache[cacheKey]?.takeIf { !it.isRecycled }?.let { return@withContext it }
        }

        val r = ensureRetriever() ?: return@withContext null
        val timeUs = timestampMs.coerceAtLeast(0L) * 1000L
        val option = if (exactFrame) {
            MediaMetadataRetriever.OPTION_CLOSEST
        } else {
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        }

        val bitmap = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                r.getScaledFrameAtTime(timeUs, option, TARGET_MAX_WIDTH, TARGET_MAX_HEIGHT)
            } else {
                r.getFrameAtTime(timeUs, option)
            }
        }.getOrNull() ?: if (exactFrame) {
            // Graceful fallback to nearest keyframe if an exotic codec rejects OPTION_CLOSEST
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    r.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        TARGET_MAX_WIDTH,
                        TARGET_MAX_HEIGHT,
                    )
                } else {
                    r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            }.getOrNull()
        } else {
            null
        }

        if (bitmap != null && !released) {
            lruCache[cacheKey] = bitmap
        }
        bitmap
    }

    private fun ensureRetriever(): MediaMetadataRetriever? {
        if (released) return null
        retriever?.let { return it }
        return runCatching {
            MediaMetadataRetriever().apply {
                setDataSource(context, videoUri)
            }
        }.getOrNull()?.also { retriever = it }
    }

    fun release() {
        released = true
        executor.execute {
            runCatching { retriever?.release() }
            retriever = null
            lruCache.clear()
        }
        executor.shutdown()
    }

    companion object {
        private const val MAX_CACHE_ENTRIES = 16
        private const val TARGET_MAX_WIDTH = 360
        private const val TARGET_MAX_HEIGHT = 240
    }
}
