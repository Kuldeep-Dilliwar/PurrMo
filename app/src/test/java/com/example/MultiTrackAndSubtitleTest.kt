package com.example

import com.example.engine.MultiTrackMp4Muxer
import com.example.engine.RawSubtitleCue
import com.example.engine.SubtitleTrackConverter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

class MultiTrackAndSubtitleTest {

    @Test
    fun supportedSubtitleMimes_acceptsTextFormatsAndRejectsBitmapFormats() {
        assertTrue(SubtitleTrackConverter.isSupportedTextSubtitleMime("text/3gpp-tt"))
        assertTrue(SubtitleTrackConverter.isSupportedTextSubtitleMime("application/x-subrip"))
        assertTrue(SubtitleTrackConverter.isSupportedTextSubtitleMime("text/vtt"))
        assertTrue(SubtitleTrackConverter.isSupportedTextSubtitleMime("text/x-ssa"))
        assertTrue(SubtitleTrackConverter.isSupportedTextSubtitleMime("text/x-ass"))
        assertTrue(SubtitleTrackConverter.isSupportedTextSubtitleMime("application/ttml+xml"))
        assertFalse(SubtitleTrackConverter.isSupportedTextSubtitleMime("application/pgs"))
        assertFalse(SubtitleTrackConverter.isSupportedTextSubtitleMime("application/vobsub"))
        assertFalse(SubtitleTrackConverter.isSupportedTextSubtitleMime("video/avc"))
        assertFalse(SubtitleTrackConverter.isSupportedTextSubtitleMime(null))
    }

    @Test
    fun languageNormalization_mapsIso1AndIso2AndPacksMp4Bits() {
        assertEquals("eng", SubtitleTrackConverter.normalizeLanguageToIso639_2("en"))
        assertEquals("eng", SubtitleTrackConverter.normalizeLanguageToIso639_2("en-US"))
        assertEquals("jpn", SubtitleTrackConverter.normalizeLanguageToIso639_2("ja"))
        assertEquals("jpn", SubtitleTrackConverter.normalizeLanguageToIso639_2("JPN"))
        assertEquals("spa", SubtitleTrackConverter.normalizeLanguageToIso639_2("es_419"))
        assertEquals("und", SubtitleTrackConverter.normalizeLanguageToIso639_2(null))
        assertEquals("und", SubtitleTrackConverter.normalizeLanguageToIso639_2("   "))

        assertEquals("JPN", SubtitleTrackConverter.shortLanguageBadge("ja"))
        assertEquals("ENG", SubtitleTrackConverter.shortLanguageBadge("en-GB"))
        assertEquals(null, SubtitleTrackConverter.shortLanguageBadge("und"))

        assertEquals("Japanese", SubtitleTrackConverter.displayLanguageName("ja", 1))
        assertEquals("English", SubtitleTrackConverter.displayLanguageName("eng", 2))
        assertEquals("Track 3", SubtitleTrackConverter.displayLanguageName(null, 3))

        // Verify ISO-BMFF 15-bit packed language math: ('e'-0x60)<<10 | ('n'-0x60)<<5 | ('g'-0x60)
        val expectedEng = ((('e'.code - 0x60) shl 10) or (('n'.code - 0x60) shl 5) or ('g'.code - 0x60))
        assertEquals(expectedEng, SubtitleTrackConverter.packIso639Language("eng"))
    }

    @Test
    fun cleanTextExtraction_handlesTx3gAssSrtAndEntities() {
        // 1. tx3g UTF-8 round-trip (with multi-byte Japanese characters)
        val encoded = SubtitleTrackConverter.encodeTx3gSample("にゃんこ\nPurr!")
        val decoded = SubtitleTrackConverter.extractCleanText("text/3gpp-tt", encoded)
        assertEquals("にゃんこ\nPurr!", decoded)

        // Empty tx3g sample encodes to 2-byte zero length
        assertArrayEquals(byteArrayOf(0x00, 0x00), SubtitleTrackConverter.encodeTx3gSample(""))

        // 2. Matroska ASS/SSA packet with 8 comma-separated header fields, override tags & \N newline
        val assPacket = "42,0,Default,Cat,0,0,0,,{\\an8\\i1}Meow!\\N{\\r}Purr &amp; nap"
            .toByteArray(StandardCharsets.UTF_8)
        assertEquals(
            "Meow!\nPurr & nap",
            SubtitleTrackConverter.extractCleanText("text/x-ssa", assPacket),
        )

        // 3. SRT / WebVTT HTML formatting tags & HTML entities
        val srtPacket = "<i>Hello <b>kitty</b></i> &lt;3".toByteArray(StandardCharsets.UTF_8)
        assertEquals(
            "Hello kitty <3",
            SubtitleTrackConverter.extractCleanText("application/x-subrip", srtPacket),
        )
    }

    @Test
    fun buildTimedTx3gSamples_clipsToTrimScalesForSlowMoAndEmitsClearCues() {
        // Source trim window: 2.0s to 6.0s (4s source) rendered at 0.25x -> 16.0s output
        val rawCues = listOf(
            // Cue starting before trim (1.5s..3.0s) -> clipped to 0..1s src -> 0..4s output
            RawSubtitleCue(startTimeUs = 1_500_000L, endTimeUs = 3_000_000L, text = "First meow"),
            // Gap from 3.0s..4.0s src (4.0s..8.0s output) -> must emit explicit clear cue!
            // Cue inside trim (4.0s..5.5s) -> 2..3.5s src -> 8..14s output
            RawSubtitleCue(startTimeUs = 4_000_000L, endTimeUs = 5_500_000L, text = "Second meow"),
            // Cue after trim -> excluded
            RawSubtitleCue(startTimeUs = 7_000_000L, endTimeUs = 8_000_000L, text = "Ignored"),
        )

        val samples = SubtitleTrackConverter.buildTimedTx3gSamples(
            rawCues = rawCues,
            videoOriginPtsUs = 2_000_000L,
            videoEndPtsUs = 6_000_000L,
            actualVideoDurationUs = 16_000_000L,
            speedFactor = 0.25f,
        )

        // Expect: [0..4s First meow], [4..8s clear], [8..14s Second meow], [14..16s clear]
        assertEquals(4, samples.size)
        assertEquals("First meow", samples[0].plainText)
        assertEquals(0L, samples[0].startTimeUs)
        assertEquals(4_000_000L, samples[0].durationUs)

        assertEquals("", samples[1].plainText)
        assertArrayEquals(byteArrayOf(0x00, 0x00), samples[1].payload)
        assertEquals(4_000_000L, samples[1].startTimeUs)
        assertEquals(4_000_000L, samples[1].durationUs)

        assertEquals("Second meow", samples[2].plainText)
        assertEquals(8_000_000L, samples[2].startTimeUs)
        assertEquals(6_000_000L, samples[2].durationUs)

        assertEquals("", samples[3].plainText)
        assertEquals(14_000_000L, samples[3].startTimeUs)
        assertEquals(2_000_000L, samples[3].durationUs)
    }

    @Test
    fun multiTrackMp4Muxer_writesValidMultiAudioAndSoftSubtitleIsoBmffContainer() {
        val tempFile = File.createTempFile("purrmo_multitrack_test_", ".mp4")
        try {
            // Minimal valid H.264 Baseline SPS/PPS & Annex-B frames
            val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E, 0x9A.toByte(), 0x74, 0x05, 0x01)
            val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
            val idrAnnexB = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x01, 0x02)
            val pAnnexB = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x03, 0x04)
            val aacAsc = byteArrayOf(0x11, 0x90.toByte()) // AAC-LC 48kHz stereo
            val aacFrame = byteArrayOf(0x21, 0x10, 0x04, 0x60, 0x8C.toByte(), 0x1C)

            MultiTrackMp4Muxer(tempFile).use { muxer ->
                val vTrack = muxer.addVideoTrack(
                    MultiTrackMp4Muxer.VideoTrackConfig(
                        width = 1280,
                        height = 720,
                        sps = sps,
                        pps = pps,
                    ),
                )
                val aJpn = muxer.addAudioTrack(
                    MultiTrackMp4Muxer.AudioTrackConfig(
                        sampleRate = 48_000,
                        channelCount = 2,
                        audioSpecificConfig = aacAsc,
                        languageIso3 = "jpn",
                        trackName = "Japanese",
                    ),
                )
                val aEng = muxer.addAudioTrack(
                    MultiTrackMp4Muxer.AudioTrackConfig(
                        sampleRate = 48_000,
                        channelCount = 2,
                        audioSpecificConfig = aacAsc,
                        languageIso3 = "eng",
                        trackName = "English",
                    ),
                )
                val sEng = muxer.addSubtitleTrack(
                    MultiTrackMp4Muxer.SubtitleTrackConfig(
                        videoWidth = 1280,
                        videoHeight = 720,
                        languageIso3 = "eng",
                        trackName = "English",
                    ),
                )
                val sSpa = muxer.addSubtitleTrack(
                    MultiTrackMp4Muxer.SubtitleTrackConfig(
                        videoWidth = 1280,
                        videoHeight = 720,
                        languageIso3 = "spa",
                        trackName = "Spanish",
                    ),
                )

                // Write 3 video frames (1 keyframe + 2 P-frames)
                muxer.writeSample(vTrack, idrAnnexB, 0L, isKeyFrame = true)
                muxer.writeSample(vTrack, pAnnexB, 33_333L, isKeyFrame = false)
                muxer.writeSample(vTrack, pAnnexB, 66_666L, isKeyFrame = false)

                // Write samples to both audio tracks
                muxer.writeSample(aJpn, aacFrame, 0L)
                muxer.writeSample(aJpn, aacFrame, 21_333L)
                muxer.writeSample(aEng, aacFrame, 0L)
                muxer.writeSample(aEng, aacFrame, 21_333L)

                // Write soft tx3g cues to both subtitle tracks
                muxer.writeSample(
                    trackIndex = sEng,
                    data = SubtitleTrackConverter.encodeTx3gSample("Purr-fect cat!"),
                    presentationTimeUs = 0L,
                    explicitDurationUs = 100_000L,
                )
                muxer.writeSample(
                    trackIndex = sSpa,
                    data = SubtitleTrackConverter.encodeTx3gSample("¡Gato purr-fecto!"),
                    presentationTimeUs = 0L,
                    explicitDurationUs = 100_000L,
                )
                muxer.finish()
            }

            val bytes = tempFile.readBytes()
            val topBoxes = parseBoxes(bytes, 0, bytes.size)
            assertEquals(listOf("ftyp", "mdat", "moov"), topBoxes.map { it.type })

            val moov = topBoxes.first { it.type == "moov" }
            val moovChildren = parseBoxes(bytes, moov.payloadStart, moov.end)
            val traks = moovChildren.filter { it.type == "trak" }
            assertEquals(5, traks.size)

            val handlers = mutableListOf<String>()
            val audioAltGroups = mutableListOf<Int>()
            val subAltGroups = mutableListOf<Int>()
            val trackLanguages = mutableListOf<Int>()
            var foundAvcC = false
            var foundEsdsCount = 0
            var foundTx3gCount = 0
            var foundStss = false

            for (trak in traks) {
                val trakChildren = parseBoxes(bytes, trak.payloadStart, trak.end)
                val tkhd = trakChildren.first { it.type == "tkhd" }
                // tkhd version 1: 4 (ver/flags) + 8 + 8 + 4 + 4 + 8 + 8 + 2 (layer) = offset 46 for alternate_group
                val altGroup = readUInt16(bytes, tkhd.payloadStart + 46)

                val mdia = trakChildren.first { it.type == "mdia" }
                val mdiaChildren = parseBoxes(bytes, mdia.payloadStart, mdia.end)
                val mdhd = mdiaChildren.first { it.type == "mdhd" }
                // mdhd version 1: 4 (ver/flags) + 8 + 8 + 4 + 8 = offset 32 for 16-bit language
                val packedLang = readUInt16(bytes, mdhd.payloadStart + 32)
                trackLanguages.add(packedLang)

                val hdlr = mdiaChildren.first { it.type == "hdlr" }
                val handlerType = String(bytes, hdlr.payloadStart + 8, 4, StandardCharsets.US_ASCII)
                handlers.add(handlerType)
                if (handlerType == "soun") audioAltGroups.add(altGroup)
                if (handlerType == "sbtl") subAltGroups.add(altGroup)

                val minf = mdiaChildren.first { it.type == "minf" }
                val stbl = parseBoxes(bytes, minf.payloadStart, minf.end).first { it.type == "stbl" }
                val stblChildren = parseBoxes(bytes, stbl.payloadStart, stbl.end)
                if (stblChildren.any { it.type == "stss" }) foundStss = true

                val stsd = stblChildren.first { it.type == "stsd" }
                // stsd fullbox: 4 bytes ver/flags + 4 bytes entry_count
                val entries = parseBoxes(bytes, stsd.payloadStart + 8, stsd.end)
                for (entry in entries) {
                    when (entry.type) {
                        "avc1" -> {
                            val sub = parseBoxes(bytes, entry.payloadStart + 78, entry.end)
                            if (sub.any { it.type == "avcC" }) foundAvcC = true
                        }
                        "mp4a" -> {
                            val sub = parseBoxes(bytes, entry.payloadStart + 28, entry.end)
                            if (sub.any { it.type == "esds" }) foundEsdsCount++
                        }
                        "tx3g" -> {
                            val sub = parseBoxes(bytes, entry.payloadStart + 38, entry.end)
                            if (sub.any { it.type == "ftab" }) foundTx3gCount++
                        }
                    }
                }
            }

            assertEquals(listOf("vide", "soun", "soun", "sbtl", "sbtl"), handlers)
            assertEquals(listOf(1, 1), audioAltGroups)
            assertEquals(listOf(2, 2), subAltGroups)
            assertEquals(
                listOf(
                    SubtitleTrackConverter.packIso639Language("und"),
                    SubtitleTrackConverter.packIso639Language("jpn"),
                    SubtitleTrackConverter.packIso639Language("eng"),
                    SubtitleTrackConverter.packIso639Language("eng"),
                    SubtitleTrackConverter.packIso639Language("spa"),
                ),
                trackLanguages,
            )
            assertTrue("Expected avcC box inside avc1", foundAvcC)
            assertTrue("Expected stss keyframe table on video track", foundStss)
            assertEquals(2, foundEsdsCount)
            assertEquals(2, foundTx3gCount)
        } finally {
            tempFile.delete()
        }
    }

    private data class Mp4Box(
        val type: String,
        val payloadStart: Int,
        val end: Int,
    )

    private fun parseBoxes(bytes: ByteArray, start: Int, end: Int): List<Mp4Box> {
        val result = mutableListOf<Mp4Box>()
        var pos = start
        while (pos + 8 <= end) {
            val size32 = readUInt32(bytes, pos)
            val type = String(bytes, pos + 4, 4, StandardCharsets.US_ASCII)
            val boxSize: Long
            val headerSize: Int
            if (size32 == 1L) {
                boxSize = ByteBuffer.wrap(bytes, pos + 8, 8).long
                headerSize = 16
            } else {
                boxSize = size32
                headerSize = 8
            }
            if (boxSize < headerSize || pos + boxSize > end) break
            result.add(Mp4Box(type, pos + headerSize, (pos + boxSize).toInt()))
            pos += boxSize.toInt()
        }
        return result
    }

    private fun readUInt32(bytes: ByteArray, offset: Int): Long {
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    private fun readUInt16(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }
}
