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

    @Test
    fun wvttBoxUnwrapping_andQuietTrackPreservation_workCorrectly() {
        // 1. ISO/IEC 14496-30 MP4 wvtt sample wrapping a vttc -> payl box
        val paylBody = "<i>Meow from MP4 WebVTT!</i>".toByteArray(StandardCharsets.UTF_8)
        val paylBox = buildIsoBox("payl", paylBody)
        val vttcBox = buildIsoBox("vttc", paylBox)
        assertEquals(
            "Meow from MP4 WebVTT!",
            SubtitleTrackConverter.extractCleanText("text/vtt", vttcBox),
        )

        // Empty vtte cue box must produce empty string
        val vtteBox = buildIsoBox("vtte", ByteArray(0))
        assertEquals("", SubtitleTrackConverter.extractCleanText("text/vtt", vtteBox))

        // 2. Quiet subtitle track in trim window:
        //    keepTrackWhenQuiet = false -> empty list
        //    keepTrackWhenQuiet = true -> single clean silent [0x00, 0x00] sample spanning full clip
        val outOfWindowCues = listOf(
            RawSubtitleCue(startTimeUs = 30_000_000L, endTimeUs = 33_000_000L, text = "Later line"),
        )
        val dropped = SubtitleTrackConverter.buildTimedTx3gSamples(
            rawCues = outOfWindowCues,
            videoOriginPtsUs = 0L,
            videoEndPtsUs = 5_000_000L,
            actualVideoDurationUs = 10_000_000L,
            speedFactor = 0.5f,
            keepTrackWhenQuiet = false,
        )
        assertTrue(dropped.isEmpty())

        val kept = SubtitleTrackConverter.buildTimedTx3gSamples(
            rawCues = outOfWindowCues,
            videoOriginPtsUs = 0L,
            videoEndPtsUs = 5_000_000L,
            actualVideoDurationUs = 10_000_000L,
            speedFactor = 0.5f,
            keepTrackWhenQuiet = true,
        )
        assertEquals(1, kept.size)
        assertEquals("", kept[0].plainText)
        assertArrayEquals(byteArrayOf(0x00, 0x00), kept[0].payload)
        assertEquals(0L, kept[0].startTimeUs)
        assertEquals(10_000_000L, kept[0].durationUs)
    }

    @Test
    fun matroskaTrackParser_extracts4NamedAudioTracksAndAllSubtitlesIncludingZlibAndBitmap() {
        val tempMkv = File.createTempFile("purrmo_test_", ".mkv")
        try {
            // Build a real binary Matroska (EBML) container:
            // - 1 video track (#1)
            // - 4 named audio tracks (#2..#5) including LanguageBCP47 ("es-419") & custom UTF-8 names
            // - 3 text subtitle tracks:
            //     #6: S_TEXT/ASS (uncompressed)
            //     #7: S_TEXT/UTF8 (SRT, Spanish Latin America es-419)
            //     #8: S_TEXT/ASS (zlib compressed, ContentCompAlgo = 0)
            // - 1 bitmap subtitle track (#9: S_HDMV/PGS)
            val assZlibPayload = compressZlib("1,0,Default,Cat,0,0,0,,{\\i1}Zlib purr!\\NSecond line".toByteArray(StandardCharsets.UTF_8))

            val tracksPayload = concatBytes(
                // Video track #1
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 1L),
                        ebmlUInt(0x83L, 1L), // Video
                        ebmlString(0x86L, "V_MPEG4/ISO/AVC"),
                    ),
                ),
                // 4 Named Audio tracks (#2..#5)
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 2L),
                        ebmlUInt(0x83L, 2L), // Audio
                        ebmlUInt(0x88L, 1L), // FlagDefault = 1
                        ebmlString(0x536EL, "Japanese (Original 2.0)"),
                        ebmlString(0x22B59CL, "jpn"),
                        ebmlString(0x86L, "A_AAC"),
                    ),
                ),
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 3L),
                        ebmlUInt(0x83L, 2L),
                        ebmlUInt(0x88L, 0L),
                        ebmlString(0x536EL, "English Dub 5.1"),
                        ebmlString(0x22B59CL, "eng"),
                        ebmlString(0x86L, "A_OPUS"),
                    ),
                ),
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 4L),
                        ebmlUInt(0x83L, 2L),
                        ebmlUInt(0x88L, 0L),
                        ebmlString(0x536EL, "Hindi (Studio Mix)"),
                        ebmlString(0x22B59CL, "hin"),
                        ebmlString(0x86L, "A_AAC"),
                    ),
                ),
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 5L),
                        ebmlUInt(0x83L, 2L),
                        ebmlUInt(0x88L, 0L),
                        ebmlString(0x536EL, "Español Latino"),
                        ebmlString(0x22B59CL, "spa"),
                        ebmlString(0x22B59DL, "es-419"),
                        ebmlString(0x86L, "A_AAC"),
                    ),
                ),
                // Text subtitle #6: S_TEXT/ASS
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 6L),
                        ebmlUInt(0x83L, 17L), // Subtitle
                        ebmlUInt(0x88L, 1L),
                        ebmlString(0x536EL, "English (Full Subtitles)"),
                        ebmlString(0x22B59CL, "eng"),
                        ebmlString(0x86L, "S_TEXT/ASS"),
                    ),
                ),
                // Text subtitle #7: S_TEXT/UTF8 with BCP-47
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 7L),
                        ebmlUInt(0x83L, 17L),
                        ebmlUInt(0x88L, 0L),
                        ebmlString(0x536EL, "Spanish (Latin America)"),
                        ebmlString(0x22B59CL, "spa"),
                        ebmlString(0x22B59DL, "es-419"),
                        ebmlString(0x86L, "S_TEXT/UTF8"),
                    ),
                ),
                // Text subtitle #8: zlib-compressed S_TEXT/ASS
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 8L),
                        ebmlUInt(0x83L, 17L),
                        ebmlUInt(0x88L, 0L),
                        ebmlString(0x536EL, "Japanese (Zlib ASS)"),
                        ebmlString(0x22B59CL, "jpn"),
                        ebmlString(0x86L, "S_TEXT/ASS"),
                        ebmlElement(
                            0x6D80L, // ContentEncodings
                            ebmlElement(
                                0x6240L, // ContentEncoding
                                ebmlElement(
                                    0x5034L, // ContentCompression
                                    ebmlUInt(0x4254L, 0L), // algo = zlib
                                ),
                            ),
                        ),
                    ),
                ),
                // Bitmap subtitle #9: S_HDMV/PGS
                ebmlElement(
                    0xAEL,
                    concatBytes(
                        ebmlUInt(0xD7L, 9L),
                        ebmlUInt(0x83L, 17L),
                        ebmlUInt(0x88L, 0L),
                        ebmlString(0x536EL, "English PGS"),
                        ebmlString(0x22B59CL, "eng"),
                        ebmlString(0x86L, "S_HDMV/PGS"),
                    ),
                ),
            )

            val infoPayload = ebmlUInt(0x2AD7B1L, 1_000_000L) // TimestampScale = 1ms

            // Cluster starting at 1000ms (1.0s)
            val clusterPayload = concatBytes(
                ebmlUInt(0xE7L, 1000L), // Cluster Timestamp = 1000ms
                // Dummy video SimpleBlock on track 1 (must be skipped cleanly)
                ebmlElement(0xA3L, mkvBlockPayload(trackNum = 1, relTs = 0, data = ByteArray(128) { 0x55 })),
                // BlockGroup for subtitle #6 (ASS) at 1000 + 200 = 1200ms, duration 2500ms -> end 3700ms
                ebmlElement(
                    0xA0L,
                    concatBytes(
                        ebmlElement(
                            0xA1L,
                            mkvBlockPayload(
                                trackNum = 6,
                                relTs = 200,
                                data = "0,0,Default,,0,0,0,,{\\an8}Hello cat!".toByteArray(StandardCharsets.UTF_8),
                            ),
                        ),
                        ebmlUInt(0x9BL, 2500L), // BlockDuration = 2500ms
                    ),
                ),
                // BlockGroup for subtitle #7 (SRT) at 1000 + 500 = 1500ms, duration 1800ms -> end 3300ms
                ebmlElement(
                    0xA0L,
                    concatBytes(
                        ebmlElement(
                            0xA1L,
                            mkvBlockPayload(
                                trackNum = 7,
                                relTs = 500,
                                data = "<i>¡Hola gato!</i>".toByteArray(StandardCharsets.UTF_8),
                            ),
                        ),
                        ebmlUInt(0x9BL, 1800L),
                    ),
                ),
                // BlockGroup for subtitle #8 (zlib-compressed ASS) at 1000 + 1000 = 2000ms, duration 3000ms
                ebmlElement(
                    0xA0L,
                    concatBytes(
                        ebmlElement(
                            0xA1L,
                            mkvBlockPayload(trackNum = 8, relTs = 1000, data = assZlibPayload),
                        ),
                        ebmlUInt(0x9BL, 3000L),
                    ),
                ),
            )

            val ebmlHeader = ebmlElement(0x1A45DFA3L, ebmlString(0x4282L, "matroska"))
            val segment = ebmlElement(
                0x18538067L,
                concatBytes(
                    ebmlElement(0x1549A966L, infoPayload),
                    ebmlElement(0x1654AE6BL, tracksPayload),
                    ebmlElement(0x1F43B675L, clusterPayload),
                ),
            )
            tempMkv.writeBytes(concatBytes(ebmlHeader, segment))

            assertEquals(
                com.example.engine.ContainerType.MKV,
                com.example.engine.ContainerTrackInspector.detectContainerType(tempMkv),
            )

            val meta = com.example.engine.ContainerTrackInspector.inspect(tempMkv)
            assertTrue("Expected parsed MKV metadata", meta != null)
            meta!!

            assertEquals(4, meta.audioTracks.size)
            assertEquals(
                listOf("Japanese (Original 2.0)", "English Dub 5.1", "Hindi (Studio Mix)", "Español Latino"),
                meta.audioTracks.map { it.name },
            )
            assertEquals(listOf("jpn", "eng", "hin", "spa"), meta.audioTracks.map { it.languageIso3 })
            assertEquals("es-419", meta.audioTracks[3].languageBcp47)
            assertTrue(meta.audioTracks[0].isDefault)
            assertFalse(meta.audioTracks[1].isDefault)

            assertEquals(3, meta.textSubtitleTracks.size)
            assertEquals(
                listOf("English (Full Subtitles)", "Spanish (Latin America)", "Japanese (Zlib ASS)"),
                meta.textSubtitleTracks.map { it.name },
            )
            assertEquals("es-419", meta.textSubtitleTracks[1].languageBcp47)
            assertEquals(0, meta.textSubtitleTracks[2].compressionAlgo)

            assertEquals(1, meta.bitmapSubtitleTracks.size)
            assertEquals("S_HDMV/PGS", meta.bitmapSubtitleTracks[0].codecId)

            val cuesByTrack = com.example.engine.ContainerTrackInspector.extractAllSubtitleCues(
                file = tempMkv,
                metadata = meta,
                windowStartUs = 0L,
                windowEndUs = 10_000_000L,
            )
            assertEquals(1, cuesByTrack[6]?.size)
            assertEquals("Hello cat!", cuesByTrack[6]?.get(0)?.text)
            assertEquals(1_200_000L, cuesByTrack[6]?.get(0)?.startTimeUs)
            assertEquals(3_700_000L, cuesByTrack[6]?.get(0)?.endTimeUs)

            assertEquals(1, cuesByTrack[7]?.size)
            assertEquals("¡Hola gato!", cuesByTrack[7]?.get(0)?.text)
            assertEquals(1_500_000L, cuesByTrack[7]?.get(0)?.startTimeUs)
            assertEquals(3_300_000L, cuesByTrack[7]?.get(0)?.endTimeUs)

            assertEquals(1, cuesByTrack[8]?.size)
            assertEquals("Zlib purr!\nSecond line", cuesByTrack[8]?.get(0)?.text)
            assertEquals(2_000_000L, cuesByTrack[8]?.get(0)?.startTimeUs)
            assertEquals(5_000_000L, cuesByTrack[8]?.get(0)?.endTimeUs)
        } finally {
            tempMkv.delete()
        }
    }

    @Test
    fun mp4MuxerAndMp4Parser_roundTripPreserves4AudioTrackNamesElngAndQuietSubtitles() {
        val tempFile = File.createTempFile("purrmo_mp4_roundtrip_", ".mp4")
        try {
            val sps = byteArrayOf(0x67, 0x42, 0x00, 0x1E, 0x9A.toByte(), 0x74, 0x05, 0x01)
            val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
            val idrAnnexB = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x01, 0x02)
            val aacAsc = byteArrayOf(0x11, 0x90.toByte())
            val aacFrame = byteArrayOf(0x21, 0x10, 0x04, 0x60, 0x8C.toByte(), 0x1C)

            MultiTrackMp4Muxer(tempFile).use { muxer ->
                val vTrack = muxer.addVideoTrack(
                    MultiTrackMp4Muxer.VideoTrackConfig(width = 1920, height = 1080, sps = sps, pps = pps),
                )
                val a1 = muxer.addAudioTrack(
                    MultiTrackMp4Muxer.AudioTrackConfig(
                        sampleRate = 48_000,
                        channelCount = 2,
                        audioSpecificConfig = aacAsc,
                        languageIso3 = "jpn",
                        trackName = "Japanese (Original 2.0)",
                        isDefault = true,
                    ),
                )
                val a2 = muxer.addAudioTrack(
                    MultiTrackMp4Muxer.AudioTrackConfig(
                        sampleRate = 48_000,
                        channelCount = 2,
                        audioSpecificConfig = aacAsc,
                        languageIso3 = "eng",
                        trackName = "English Dub",
                        isDefault = false,
                    ),
                )
                val a3 = muxer.addAudioTrack(
                    MultiTrackMp4Muxer.AudioTrackConfig(
                        sampleRate = 48_000,
                        channelCount = 2,
                        audioSpecificConfig = aacAsc,
                        languageIso3 = "spa",
                        trackName = "Español (Latinoamérica)",
                        languageBcp47 = "es-419",
                        isDefault = false,
                    ),
                )
                val a4 = muxer.addAudioTrack(
                    MultiTrackMp4Muxer.AudioTrackConfig(
                        sampleRate = 48_000,
                        channelCount = 2,
                        audioSpecificConfig = aacAsc,
                        languageIso3 = "hin",
                        trackName = "Hindi 5.1",
                        isDefault = false,
                    ),
                )
                val sActive = muxer.addSubtitleTrack(
                    MultiTrackMp4Muxer.SubtitleTrackConfig(
                        videoWidth = 1920,
                        videoHeight = 1080,
                        languageIso3 = "spa",
                        trackName = "Spanish (Latin America)",
                        languageBcp47 = "es-419",
                        isDefault = true,
                    ),
                )
                val sQuiet = muxer.addSubtitleTrack(
                    MultiTrackMp4Muxer.SubtitleTrackConfig(
                        videoWidth = 1920,
                        videoHeight = 1080,
                        languageIso3 = "fra",
                        trackName = "French (Quiet in Trim)",
                        isDefault = false,
                    ),
                )

                muxer.writeSample(vTrack, idrAnnexB, 0L, isKeyFrame = true)
                muxer.writeSample(vTrack, idrAnnexB, 1_000_000L, isKeyFrame = true)
                for (a in listOf(a1, a2, a3, a4)) {
                    muxer.writeSample(a, aacFrame, 0L)
                    muxer.writeSample(a, aacFrame, 21_333L)
                }
                muxer.writeSample(
                    trackIndex = sActive,
                    data = SubtitleTrackConverter.encodeTx3gSample("¡PurrMo funciona!"),
                    presentationTimeUs = 0L,
                    explicitDurationUs = 1_500_000L,
                )
                // Quiet track keeps clean empty tx3g sample
                muxer.writeSample(
                    trackIndex = sQuiet,
                    data = byteArrayOf(0x00, 0x00),
                    presentationTimeUs = 0L,
                    explicitDurationUs = 2_000_000L,
                )
                muxer.finish()
            }

            assertEquals(
                com.example.engine.ContainerType.MP4,
                com.example.engine.ContainerTrackInspector.detectContainerType(tempFile),
            )
            val parsed = com.example.engine.ContainerTrackInspector.inspect(tempFile)
            assertTrue("Expected parsed MP4 metadata", parsed != null)
            parsed!!

            assertEquals(4, parsed.audioTracks.size)
            assertEquals(
                listOf("Japanese (Original 2.0)", "English Dub", "Español (Latinoamérica)", "Hindi 5.1"),
                parsed.audioTracks.map { it.name },
            )
            assertEquals("es-419", parsed.audioTracks[2].languageBcp47)
            assertEquals(listOf(true, false, false, false), parsed.audioTracks.map { it.isDefault })

            assertEquals(2, parsed.textSubtitleTracks.size)
            assertEquals(
                listOf("Spanish (Latin America)", "French (Quiet in Trim)"),
                parsed.textSubtitleTracks.map { it.name },
            )
            assertEquals("es-419", parsed.textSubtitleTracks[0].languageBcp47)

            val extractedCues = com.example.engine.ContainerTrackInspector.extractAllSubtitleCues(
                file = tempFile,
                metadata = parsed,
                windowStartUs = 0L,
                windowEndUs = 3_000_000L,
            )
            val activeTrackId = parsed.textSubtitleTracks[0].containerTrackId
            val quietTrackId = parsed.textSubtitleTracks[1].containerTrackId
            assertEquals(1, extractedCues[activeTrackId]?.size)
            assertEquals("¡PurrMo funciona!", extractedCues[activeTrackId]?.get(0)?.text)
            assertEquals(0L, extractedCues[activeTrackId]?.get(0)?.startTimeUs)
            assertEquals(1_500_000L, extractedCues[activeTrackId]?.get(0)?.endTimeUs)
            assertEquals(0, extractedCues[quietTrackId]?.size)
        } finally {
            tempFile.delete()
        }
    }

    private fun buildIsoBox(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val out = ByteArray(total)
        out[0] = ((total ushr 24) and 0xFF).toByte()
        out[1] = ((total ushr 16) and 0xFF).toByte()
        out[2] = ((total ushr 8) and 0xFF).toByte()
        out[3] = (total and 0xFF).toByte()
        val t = type.toByteArray(StandardCharsets.US_ASCII)
        System.arraycopy(t, 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun compressZlib(input: ByteArray): ByteArray {
        val deflater = java.util.zip.Deflater()
        deflater.setInput(input)
        deflater.finish()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun mkvBlockPayload(trackNum: Int, relTs: Int, data: ByteArray): ByteArray {
        val out = ByteArray(4 + data.size)
        out[0] = (0x80 or trackNum).toByte() // 1-byte VINT track number (< 127)
        out[1] = ((relTs ushr 8) and 0xFF).toByte()
        out[2] = (relTs and 0xFF).toByte()
        out[3] = 0x00 // flags
        System.arraycopy(data, 0, out, 4, data.size)
        return out
    }

    private fun ebmlElement(id: Long, payload: ByteArray): ByteArray {
        val idBytes = encodeEbmlId(id)
        val sizeBytes = encodeEbmlSize(payload.size.toLong())
        return concatBytes(idBytes, sizeBytes, payload)
    }

    private fun ebmlUInt(id: Long, value: Long): ByteArray {
        val bytes = mutableListOf<Byte>()
        var v = value
        do {
            bytes.add(0, (v and 0xFFL).toByte())
            v = v ushr 8
        } while (v != 0L)
        return ebmlElement(id, bytes.toByteArray())
    }

    private fun ebmlString(id: Long, text: String): ByteArray =
        ebmlElement(id, text.toByteArray(StandardCharsets.UTF_8))

    private fun encodeEbmlId(id: Long): ByteArray {
        val bytes = mutableListOf<Byte>()
        var v = id
        while (v > 0L) {
            bytes.add(0, (v and 0xFFL).toByte())
            v = v ushr 8
        }
        return bytes.toByteArray()
    }

    private fun encodeEbmlSize(size: Long): ByteArray {
        return when {
            size < 0x7FL -> byteArrayOf((0x80L or size).toByte())
            size < 0x3FFFL -> byteArrayOf((0x40L or (size ushr 8)).toByte(), (size and 0xFFL).toByte())
            else -> byteArrayOf(
                (0x20L or (size ushr 16)).toByte(),
                ((size ushr 8) and 0xFFL).toByte(),
                (size and 0xFFL).toByte(),
            )
        }
    }

    private fun concatBytes(vararg arrays: ByteArray): ByteArray {
        val total = arrays.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (a in arrays) {
            System.arraycopy(a, 0, out, pos, a.size)
            pos += a.size
        }
        return out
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
