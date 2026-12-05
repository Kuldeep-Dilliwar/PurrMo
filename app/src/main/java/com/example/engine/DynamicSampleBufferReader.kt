package com.example.engine

import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * Dynamically-sizing direct [ByteBuffer] reader for [MediaExtractor.readSampleData].
 *
 * High-bitrate 4K / 8K H.264 IDR keyframes (especially at 60 / 120 / 240 fps) routinely exceed
 * 512 KB and can reach 2–8 MB. A fixed 512 KB buffer causes [MediaExtractor.readSampleData] to
 * throw [IllegalArgumentException], silently aborting audio remuxing.
 *
 * This reader:
 * 1. Seeds initial capacity from [MediaFormat.KEY_MAX_INPUT_SIZE] (at least [minInitialBytes]).
 * 2. Pre-checks [MediaExtractor.getSampleSize] on API 28+ before every read and grows immediately.
 * 3. Catches [IllegalArgumentException] on older APIs or unknown sample sizes, doubles capacity
 *    up to [maxBytes], and retries the exact same sample without advancing the extractor.
 */
class DynamicSampleBufferReader(
    initialCapacityBytes: Int = DEFAULT_VIDEO_INITIAL_BYTES,
    private val maxCapacityBytes: Int = MAX_SAMPLE_BUFFER_BYTES,
) {
    private val safeMaxBytes = maxCapacityBytes.coerceAtLeast(MIN_BUFFER_BYTES)
    private var directBuffer: ByteBuffer = ByteBuffer.allocateDirect(
        initialCapacityBytes.coerceIn(MIN_BUFFER_BYTES, safeMaxBytes),
    )

    val buffer: ByteBuffer
        get() = directBuffer

    val capacityBytes: Int
        get() = directBuffer.capacity()

    /**
     * Ensures [directBuffer] can hold at least [requiredBytes]. Returns true if capacity is
     * sufficient (or was grown), false if [requiredBytes] exceeds [maxCapacityBytes].
     */
    fun ensureCapacity(requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        if (requiredBytes <= directBuffer.capacity().toLong()) return true
        if (requiredBytes > safeMaxBytes.toLong()) return false
        val nextCap = computeNextCapacity(
            currentCapacity = directBuffer.capacity(),
            requiredBytes = requiredBytes,
            maxCapacity = safeMaxBytes,
        )
        directBuffer = ByteBuffer.allocateDirect(nextCap)
        return true
    }

    /**
     * Reads the current sample from [extractor] into [buffer] at offset 0, automatically growing
     * [buffer] when encountering oversized 4K/8K frames. Returns the sample byte size, or `< 0`
     * at end-of-stream.
     */
    fun readSample(extractor: MediaExtractor): Int {
        val hintedSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { extractor.sampleSize }.getOrDefault(-1L)
        } else {
            -1L
        }
        return readSampleWithRetry(sampleSizeHint = hintedSize) { buf ->
            extractor.readSampleData(buf, 0)
        }
    }

    /**
     * Core retry loop separated from [MediaExtractor] so JVM unit tests can exercise oversized
     * 4K/8K frames, missing size hints, and retry-on-IllegalArgumentException deterministically.
     */
    internal fun readSampleWithRetry(
        sampleSizeHint: Long,
        readInto: (ByteBuffer) -> Int,
    ): Int {
        if (sampleSizeHint > 0L) {
            if (!ensureCapacity(sampleSizeHint)) {
                throw IllegalArgumentException(
                    "Sample size ($sampleSizeHint bytes) exceeds max buffer limit ($safeMaxBytes bytes).",
                )
            }
        }

        while (true) {
            directBuffer.clear()
            try {
                return readInto(directBuffer)
            } catch (iae: IllegalArgumentException) {
                val currentCap = directBuffer.capacity()
                if (currentCap >= safeMaxBytes) {
                    throw iae
                }
                val grown = computeNextCapacity(
                    currentCapacity = currentCap,
                    requiredBytes = currentCap.toLong() + 1L,
                    maxCapacity = safeMaxBytes,
                )
                directBuffer = ByteBuffer.allocateDirect(grown)
            }
        }
    }

    companion object {
        const val MIN_BUFFER_BYTES = 64 * 1024 // 64 KB
        const val DEFAULT_VIDEO_INITIAL_BYTES = 2 * 1024 * 1024 // 2 MB (fits most 4K 120fps IDRs without realloc)
        const val DEFAULT_AUDIO_INITIAL_BYTES = 256 * 1024 // 256 KB
        const val DEFAULT_SUBTITLE_INITIAL_BYTES = 128 * 1024 // 128 KB
        const val MAX_SAMPLE_BUFFER_BYTES = 16 * 1024 * 1024 // 16 MB safety ceiling

        fun forVideoFormat(format: MediaFormat?): DynamicSampleBufferReader {
            val declaredMax = extractMaxInputSize(format)
            val initial = resolveInitialCapacity(
                formatMaxInputSize = declaredMax,
                minInitialBytes = DEFAULT_VIDEO_INITIAL_BYTES,
                maxCapacity = MAX_SAMPLE_BUFFER_BYTES,
            )
            return DynamicSampleBufferReader(
                initialCapacityBytes = initial,
                maxCapacityBytes = MAX_SAMPLE_BUFFER_BYTES,
            )
        }

        fun forAudioFormat(format: MediaFormat?): DynamicSampleBufferReader {
            val declaredMax = extractMaxInputSize(format)
            val initial = resolveInitialCapacity(
                formatMaxInputSize = declaredMax,
                minInitialBytes = DEFAULT_AUDIO_INITIAL_BYTES,
                maxCapacity = MAX_SAMPLE_BUFFER_BYTES,
            )
            return DynamicSampleBufferReader(
                initialCapacityBytes = initial,
                maxCapacityBytes = MAX_SAMPLE_BUFFER_BYTES,
            )
        }

        fun forSubtitleFormat(format: MediaFormat?): DynamicSampleBufferReader {
            val declaredMax = extractMaxInputSize(format)
            val initial = resolveInitialCapacity(
                formatMaxInputSize = declaredMax,
                minInitialBytes = DEFAULT_SUBTITLE_INITIAL_BYTES,
                maxCapacity = 2 * 1024 * 1024,
            )
            return DynamicSampleBufferReader(
                initialCapacityBytes = initial,
                maxCapacityBytes = 2 * 1024 * 1024,
            )
        }

        internal fun resolveInitialCapacity(
            formatMaxInputSize: Int?,
            minInitialBytes: Int,
            maxCapacity: Int = MAX_SAMPLE_BUFFER_BYTES,
        ): Int {
            val safeMax = maxCapacity.coerceAtLeast(MIN_BUFFER_BYTES)
            val safeMin = minInitialBytes.coerceIn(MIN_BUFFER_BYTES, safeMax)
            val candidate = max(safeMin, formatMaxInputSize ?: 0)
            return candidate.coerceIn(safeMin, safeMax)
        }

        internal fun computeNextCapacity(
            currentCapacity: Int,
            requiredBytes: Long,
            maxCapacity: Int = MAX_SAMPLE_BUFFER_BYTES,
        ): Int {
            val safeMax = maxCapacity.coerceAtLeast(MIN_BUFFER_BYTES)
            var next = currentCapacity.coerceAtLeast(MIN_BUFFER_BYTES).toLong()
            val target = requiredBytes.coerceAtMost(safeMax.toLong())
            while (next < target && next < safeMax.toLong()) {
                next = (next * 2L).coerceAtMost(safeMax.toLong())
            }
            return next.coerceIn(MIN_BUFFER_BYTES.toLong(), safeMax.toLong()).toInt()
        }

        private fun extractMaxInputSize(format: MediaFormat?): Int? {
            if (format == null) return null
            if (!format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) return null
            return runCatching { format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }
                .getOrNull()
                ?.takeIf { it > 0 }
        }
    }
}

/**
 * Pure, testable planner for PurrMo's 3-tier resilient audio remux pipeline:
 * 1. Multi-track MP4 remuxer (soft subs, >1 audio track, non-AAC codecs like YouTube Opus, or named tracks)
 * 2. Fast native Android MediaMuxer passthrough (1× single AAC) or slow-mo audio stretch
 * 3. Universal clean AAC-LC auto-transcode fallback whenever Tier 1 & Tier 2 fail
 */
object AudioRemuxStrategy {

    enum class RemuxTier {
        MULTI_TRACK_MP4,
        NATIVE_AAC_PASSTHROUGH,
        NATIVE_SLOWMO_STRETCH,
        UNIVERSAL_AAC_TRANSCODE,
    }

    /**
     * Returns the ordered sequence of remux tiers to attempt for a given clip configuration.
     */
    fun planTiers(
        willIncludeAudio: Boolean,
        willIncludeSubtitles: Boolean,
        audioTrackCount: Int,
        firstAudioMime: String?,
        hasNamedAudioMetadata: Boolean,
        isFpsBoostOnly: Boolean,
    ): List<RemuxTier> {
        if (!willIncludeAudio && !willIncludeSubtitles) return emptyList()

        val tiers = mutableListOf<RemuxTier>()
        val isSingleNativeAac = audioTrackCount == 1 && firstAudioMime == MediaFormat.MIMETYPE_AUDIO_AAC
        val needsMultiTrack = willIncludeSubtitles ||
            (willIncludeAudio && (!isSingleNativeAac || hasNamedAudioMetadata))

        if (needsMultiTrack) {
            tiers.add(RemuxTier.MULTI_TRACK_MP4)
        }

        if (willIncludeAudio) {
            if (isFpsBoostOnly) {
                // Only attempt raw Android MediaMuxer passthrough when the source audio is AAC;
                // non-AAC tracks (e.g., YouTube Opus/Vorbis) cannot be muxed raw into MP4 and
                // should go straight to clean AAC-LC auto-transcode if multi-track failed.
                if (firstAudioMime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                    tiers.add(RemuxTier.NATIVE_AAC_PASSTHROUGH)
                }
                tiers.add(RemuxTier.UNIVERSAL_AAC_TRANSCODE)
            } else {
                // Slow-motion audio already decodes source PCM -> stretches -> encodes clean AAC-LC.
                tiers.add(RemuxTier.NATIVE_SLOWMO_STRETCH)
            }
        }
        return tiers
    }
}
