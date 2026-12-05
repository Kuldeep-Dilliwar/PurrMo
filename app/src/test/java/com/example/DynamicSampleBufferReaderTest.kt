package com.example

import android.media.MediaFormat
import com.example.engine.AudioRemuxStrategy
import com.example.engine.AudioRemuxStrategy.RemuxTier
import com.example.engine.DynamicSampleBufferReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pure JVM unit tests for 4K/8K dynamic sample buffer sizing and 3-tier resilient audio remuxing.
 */
class DynamicSampleBufferReaderTest {

    @Test
    fun initialCapacityRespectsMinFloorAndDeclaredFormatSize() {
        assertEquals(
            DynamicSampleBufferReader.DEFAULT_VIDEO_INITIAL_BYTES,
            DynamicSampleBufferReader.resolveInitialCapacity(
                formatMaxInputSize = 512 * 1024,
                minInitialBytes = DynamicSampleBufferReader.DEFAULT_VIDEO_INITIAL_BYTES,
            ),
        )
        assertEquals(
            4 * 1024 * 1024,
            DynamicSampleBufferReader.resolveInitialCapacity(
                formatMaxInputSize = 4 * 1024 * 1024,
                minInitialBytes = DynamicSampleBufferReader.DEFAULT_VIDEO_INITIAL_BYTES,
            ),
        )
        assertEquals(
            DynamicSampleBufferReader.MAX_SAMPLE_BUFFER_BYTES,
            DynamicSampleBufferReader.resolveInitialCapacity(
                formatMaxInputSize = 64 * 1024 * 1024,
                minInitialBytes = DynamicSampleBufferReader.DEFAULT_VIDEO_INITIAL_BYTES,
            ),
        )
    }

    @Test
    fun readSamplePreSizesForOversized4kKeyframeWithSizeHint() {
        val reader = DynamicSampleBufferReader(
            initialCapacityBytes = 512 * 1024,
            maxCapacityBytes = 16 * 1024 * 1024,
        )
        val payloadSize = 2_400_000 // 2.4 MB 4K 120fps anime IDR frame
        val payload = ByteArray(payloadSize) { (it and 0xFF).toByte() }
        var attempts = 0

        val bytesRead = reader.readSampleWithRetry(sampleSizeHint = payloadSize.toLong()) { buf ->
            attempts++
            if (buf.capacity() < payloadSize) {
                throw IllegalArgumentException("Buffer too small")
            }
            buf.put(payload)
            payloadSize
        }

        assertEquals(1, attempts)
        assertEquals(payloadSize, bytesRead)
        assertTrue(reader.capacityBytes >= payloadSize)
        val actual = ByteArray(bytesRead)
        reader.buffer.position(0)
        reader.buffer.limit(bytesRead)
        reader.buffer.get(actual)
        assertArrayEquals(payload, actual)
    }

    @Test
    fun readSampleAutoGrowsAndRetriesWithoutSizeHintOn4kFrame() {
        val reader = DynamicSampleBufferReader(
            initialCapacityBytes = 512 * 1024,
            maxCapacityBytes = 16 * 1024 * 1024,
        )
        val payloadSize = 1_650_000 // > 1 MB 4K keyframe, exceeds 512 KB & 1 MB buffers
        val payload = ByteArray(payloadSize) { ((it * 7) and 0xFF).toByte() }
        var attempts = 0

        val bytesRead = reader.readSampleWithRetry(sampleSizeHint = -1L) { buf ->
            attempts++
            if (buf.capacity() < payloadSize) {
                throw IllegalArgumentException("Buffer too small: ${buf.capacity()} < $payloadSize")
            }
            buf.put(payload)
            payloadSize
        }

        // 512 KB -> fail, 1 MB -> fail, 2 MB -> success
        assertEquals(3, attempts)
        assertEquals(payloadSize, bytesRead)
        assertEquals(2 * 1024 * 1024, reader.capacityBytes)
        val actual = ByteArray(bytesRead)
        reader.buffer.position(0)
        reader.buffer.limit(bytesRead)
        reader.buffer.get(actual)
        assertArrayEquals(payload, actual)
    }

    @Test
    fun readSampleRejectsCorruptPayloadExceedingMaxLimit() {
        val reader = DynamicSampleBufferReader(
            initialCapacityBytes = 256 * 1024,
            maxCapacityBytes = 1024 * 1024,
        )
        assertFalse(reader.ensureCapacity(2L * 1024L * 1024L))
        try {
            reader.readSampleWithRetry(sampleSizeHint = 2L * 1024L * 1024L) { 0 }
            fail("Expected IllegalArgumentException for sample exceeding max capacity")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun youtubeOpusFpsBoostPlansMultiTrackThenUniversalAacTranscode() {
        val tiers = AudioRemuxStrategy.planTiers(
            willIncludeAudio = true,
            willIncludeSubtitles = false,
            audioTrackCount = 1,
            firstAudioMime = "audio/opus",
            hasNamedAudioMetadata = false,
            isFpsBoostOnly = true,
        )
        assertEquals(
            listOf(RemuxTier.MULTI_TRACK_MP4, RemuxTier.UNIVERSAL_AAC_TRANSCODE),
            tiers,
        )
    }

    @Test
    fun singleAacFpsBoostPlansPassthroughThenUniversalAacTranscode() {
        val tiers = AudioRemuxStrategy.planTiers(
            willIncludeAudio = true,
            willIncludeSubtitles = false,
            audioTrackCount = 1,
            firstAudioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
            hasNamedAudioMetadata = false,
            isFpsBoostOnly = true,
        )
        assertEquals(
            listOf(RemuxTier.NATIVE_AAC_PASSTHROUGH, RemuxTier.UNIVERSAL_AAC_TRANSCODE),
            tiers,
        )
    }

    @Test
    fun namedAacFpsBoostPlansAllThreeTiersInOrder() {
        val tiers = AudioRemuxStrategy.planTiers(
            willIncludeAudio = true,
            willIncludeSubtitles = false,
            audioTrackCount = 1,
            firstAudioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
            hasNamedAudioMetadata = true,
            isFpsBoostOnly = true,
        )
        assertEquals(
            listOf(
                RemuxTier.MULTI_TRACK_MP4,
                RemuxTier.NATIVE_AAC_PASSTHROUGH,
                RemuxTier.UNIVERSAL_AAC_TRANSCODE,
            ),
            tiers,
        )
    }

    @Test
    fun slowMoMultiTrackAndMutedCasesPlanCleanly() {
        assertEquals(
            listOf(RemuxTier.MULTI_TRACK_MP4, RemuxTier.NATIVE_SLOWMO_STRETCH),
            AudioRemuxStrategy.planTiers(
                willIncludeAudio = true,
                willIncludeSubtitles = true,
                audioTrackCount = 2,
                firstAudioMime = "audio/opus",
                hasNamedAudioMetadata = true,
                isFpsBoostOnly = false,
            ),
        )
        assertEquals(
            emptyList<RemuxTier>(),
            AudioRemuxStrategy.planTiers(
                willIncludeAudio = false,
                willIncludeSubtitles = false,
                audioTrackCount = 1,
                firstAudioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
                hasNamedAudioMetadata = false,
                isFpsBoostOnly = true,
            ),
        )
        assertEquals(
            listOf(RemuxTier.MULTI_TRACK_MP4),
            AudioRemuxStrategy.planTiers(
                willIncludeAudio = false,
                willIncludeSubtitles = true,
                audioTrackCount = 1,
                firstAudioMime = MediaFormat.MIMETYPE_AUDIO_AAC,
                hasNamedAudioMetadata = false,
                isFpsBoostOnly = true,
            ),
        )
    }
}
