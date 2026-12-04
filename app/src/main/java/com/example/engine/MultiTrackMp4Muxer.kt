package com.example.engine

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Pure-Kotlin streaming ISO-BMFF (`.mp4`) multi-track muxer (zero FFmpeg / zero native bloat).
 *
 * Unlike Android's built-in `MediaMuxer` (which rejects >1 audio track and all subtitle tracks),
 * [MultiTrackMp4Muxer] writes standards-compliant MP4 containers supporting:
 * - 1 H.264 (`avc1` + `avcC`) video track with keyframe (`stss`) indexing
 * - Unlimited AAC (`mp4a` + `esds`) audio tracks with ISO 639-2 language codes & `alternate_group=1`
 * - Unlimited 3GPP Timed Text (`tx3g` + `ftab`) soft subtitle tracks with ISO 639-2 language codes
 *   & `alternate_group=2`
 * - Automatic `co64` 64-bit chunk offsets when files exceed 4 GB
 */
class MultiTrackMp4Muxer(outputFile: File) : Closeable {

    data class VideoTrackConfig(
        val width: Int,
        val height: Int,
        val sps: ByteArray,
        val pps: ByteArray,
        val timescale: Int = 90_000,
    )

    data class AudioTrackConfig(
        val sampleRate: Int,
        val channelCount: Int,
        val audioSpecificConfig: ByteArray,
        val languageIso3: String = "und",
        val languageBcp47: String? = null,
        val trackName: String = "Audio",
        val averageBitrate: Int = 192_000,
        val isDefault: Boolean? = null,
    )

    data class SubtitleTrackConfig(
        val videoWidth: Int,
        val videoHeight: Int,
        val languageIso3: String = "und",
        val languageBcp47: String? = null,
        val trackName: String = "Subtitles",
        val timescale: Int = 1_000,
        val isDefault: Boolean? = null,
    )

    private enum class TrackKind { VIDEO, AUDIO, SUBTITLE }

    private class TrackState(
        val trackId: Int,
        val kind: TrackKind,
        val timescale: Int,
        val languageIso3: String,
        val languageBcp47: String? = null,
        val trackName: String,
        val videoConfig: VideoTrackConfig? = null,
        val audioConfig: AudioTrackConfig? = null,
        val subtitleConfig: SubtitleTrackConfig? = null,
        val isPrimaryInGroup: Boolean = true,
    ) {
        val sampleOffsets = ArrayList<Long>(256)
        val sampleSizes = ArrayList<Int>(256)
        val samplePtsUs = ArrayList<Long>(256)
        val explicitDurationsUs = ArrayList<Long>(256)
        val syncSampleIndices = ArrayList<Int>(64) // 1-based for MP4 stss
    }

    private val raf: RandomAccessFile = RandomAccessFile(outputFile, "rw")
    private val tracks = mutableListOf<TrackState>()
    private var mdatHeaderPos: Long = 0L
    private var mdatDataStartPos: Long = 0L
    private var finished = false
    private var closed = false

    init {
        raf.setLength(0L)
        // 1. Write ISO-BMFF ftyp box
        val ftyp = buildBox("ftyp") {
            writeFourCc("isom")
            writeUInt32(0x00000200L)
            writeFourCc("isom")
            writeFourCc("iso2")
            writeFourCc("avc1")
            writeFourCc("mp41")
        }
        raf.write(ftyp)

        // 2. Reserve 16-byte extended 64-bit mdat header (patched on finish)
        mdatHeaderPos = raf.filePointer
        val mdatHeader = ByteArrayOutputStream(16)
        mdatHeader.writeUInt32(1L) // size == 1 signals 64-bit largesize immediately follows type
        mdatHeader.writeFourCc("mdat")
        mdatHeader.writeUInt64(16L)
        raf.write(mdatHeader.toByteArray())
        mdatDataStartPos = raf.filePointer
    }

    fun addVideoTrack(config: VideoTrackConfig): Int {
        val trackId = tracks.size + 1
        tracks.add(
            TrackState(
                trackId = trackId,
                kind = TrackKind.VIDEO,
                timescale = config.timescale.coerceAtLeast(1_000),
                languageIso3 = "und",
                trackName = "VideoHandler",
                videoConfig = config,
                isPrimaryInGroup = true,
            ),
        )
        return trackId - 1
    }

    fun addAudioTrack(config: AudioTrackConfig): Int {
        val isFirstAudio = tracks.none { it.kind == TrackKind.AUDIO }
        val trackId = tracks.size + 1
        tracks.add(
            TrackState(
                trackId = trackId,
                kind = TrackKind.AUDIO,
                timescale = config.sampleRate.coerceAtLeast(8_000),
                languageIso3 = SubtitleTrackConverter.normalizeLanguageToIso639_2(config.languageIso3),
                languageBcp47 = config.languageBcp47?.trim()?.takeIf { it.isNotEmpty() },
                trackName = config.trackName,
                audioConfig = config,
                isPrimaryInGroup = config.isDefault ?: isFirstAudio,
            ),
        )
        return trackId - 1
    }

    fun addSubtitleTrack(config: SubtitleTrackConfig): Int {
        val isFirstSub = tracks.none { it.kind == TrackKind.SUBTITLE }
        val trackId = tracks.size + 1
        tracks.add(
            TrackState(
                trackId = trackId,
                kind = TrackKind.SUBTITLE,
                timescale = config.timescale.coerceAtLeast(1_000),
                languageIso3 = SubtitleTrackConverter.normalizeLanguageToIso639_2(config.languageIso3),
                languageBcp47 = config.languageBcp47?.trim()?.takeIf { it.isNotEmpty() },
                trackName = config.trackName,
                subtitleConfig = config,
                isPrimaryInGroup = config.isDefault ?: isFirstSub,
            ),
        )
        return trackId - 1
    }

    /**
     * Streams a single sample directly into `mdat`.
     * For H.264 video samples, automatically converts Annex-B start codes (`00 00 01` / `00 00 00 01`)
     * to 4-byte length-prefixed AVCC NALUs if needed.
     */
    fun writeSample(
        trackIndex: Int,
        data: ByteArray,
        presentationTimeUs: Long,
        isKeyFrame: Boolean = true,
        explicitDurationUs: Long = -1L,
    ) {
        check(!finished && !closed) { "MultiTrackMp4Muxer already finished or closed" }
        val track = tracks[trackIndex]
        val payload = if (track.kind == TrackKind.VIDEO) {
            convertAnnexBToAvcc(data)
        } else {
            data
        }
        if (payload.isEmpty()) return

        val offset = raf.filePointer
        raf.write(payload)

        track.sampleOffsets.add(offset)
        track.sampleSizes.add(payload.size)
        track.samplePtsUs.add(presentationTimeUs.coerceAtLeast(0L))
        track.explicitDurationsUs.add(explicitDurationUs)
        if (track.kind == TrackKind.VIDEO && isKeyFrame) {
            track.syncSampleIndices.add(track.sampleOffsets.size) // 1-based
        }
    }

    fun finish() {
        if (finished || closed) return
        finished = true

        val mdatEndPos = raf.filePointer
        val mdatTotalSize = mdatEndPos - mdatHeaderPos
        // Patch 64-bit mdat largesize
        raf.seek(mdatHeaderPos + 8L)
        val sizeBytes = ByteArrayOutputStream(8).apply { writeUInt64(mdatTotalSize) }.toByteArray()
        raf.write(sizeBytes)
        raf.seek(mdatEndPos)

        // Build complete moov box
        val nonEmptyTracks = tracks.filter { it.sampleOffsets.isNotEmpty() }
        val movieTimescale = 1_000L
        val trackDurationsTicks = nonEmptyTracks.associateWith { computeTrackSampleDeltas(it) }
        val maxMovieDurationMs = nonEmptyTracks.maxOfOrNull { tr ->
            val sumTicks = trackDurationsTicks[tr]?.sumOf { it.toLong() } ?: 0L
            ((sumTicks * movieTimescale) / tr.timescale.toLong()).coerceAtLeast(1L)
        } ?: 1L

        val moov = buildBox("moov") {
            write(buildMvhd(movieTimescale, maxMovieDurationMs, nextTrackId = tracks.size + 1))
            for (tr in nonEmptyTracks) {
                val deltas = trackDurationsTicks[tr]!!
                write(buildTrak(tr, deltas, movieTimescale))
            }
        }
        raf.write(moov)
    }

    override fun close() {
        if (closed) return
        if (!finished) {
            runCatching { finish() }
        }
        closed = true
        runCatching { raf.close() }
    }

    private fun computeTrackSampleDeltas(track: TrackState): IntArray {
        val count = track.sampleOffsets.size
        val deltas = IntArray(count)
        val ts = track.timescale.toDouble()
        for (i in 0 until count) {
            val explicitUs = track.explicitDurationsUs[i]
            val durUs = when {
                explicitUs > 0L -> explicitUs
                i + 1 < count -> (track.samplePtsUs[i + 1] - track.samplePtsUs[i]).coerceAtLeast(1L)
                i > 0 -> (track.samplePtsUs[i] - track.samplePtsUs[i - 1]).coerceAtLeast(1L)
                track.kind == TrackKind.AUDIO -> ((1024.0 / ts) * 1_000_000.0).roundToLong()
                else -> 33_333L
            }
            val ticks = ((durUs.toDouble() * ts) / 1_000_000.0).roundToLong().coerceAtLeast(1L)
            deltas[i] = ticks.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return deltas
    }

    private fun buildMvhd(timescale: Long, duration: Long, nextTrackId: Int): ByteArray =
        buildFullBox("mvhd", version = 1, flags = 0) {
            writeUInt64(0L) // creation_time
            writeUInt64(0L) // modification_time
            writeUInt32(timescale)
            writeUInt64(duration)
            writeUInt32(0x00010000L) // rate 1.0
            writeUInt16(0x0100) // volume 1.0
            writeZeros(10) // reserved
            writeIdentityMatrix()
            writeZeros(24) // pre_defined[6]
            writeUInt32(nextTrackId.toLong())
        }

    private fun buildTrak(track: TrackState, deltas: IntArray, movieTimescale: Long): ByteArray {
        val mediaDurationTicks = deltas.sumOf { it.toLong() }.coerceAtLeast(1L)
        val movieDurationTicks = ((mediaDurationTicks * movieTimescale) / track.timescale.toLong())
            .coerceAtLeast(1L)

        return buildBox("trak") {
            write(buildTkhd(track, movieDurationTicks))
            write(buildMdia(track, deltas, mediaDurationTicks))
            if (track.kind == TrackKind.AUDIO || track.kind == TrackKind.SUBTITLE) {
                write(buildUdtaName(track.trackName))
            }
        }
    }

    private fun buildTkhd(track: TrackState, movieDuration: Long): ByteArray {
        val flags = when (track.kind) {
            TrackKind.VIDEO -> 0x000003
            TrackKind.AUDIO -> if (track.isPrimaryInGroup) 0x000003 else 0x000002
            TrackKind.SUBTITLE -> if (track.isPrimaryInGroup) 0x000003 else 0x000002
        }
        val layer = if (track.kind == TrackKind.SUBTITLE) -1 else 0
        val alternateGroup = when (track.kind) {
            TrackKind.VIDEO -> 0
            TrackKind.AUDIO -> 1
            TrackKind.SUBTITLE -> 2
        }
        val volume = if (track.kind == TrackKind.AUDIO) 0x0100 else 0
        val widthPx: Int
        val heightPx: Int
        val tyPx: Int
        when (track.kind) {
            TrackKind.VIDEO -> {
                val cfg = track.videoConfig!!
                widthPx = cfg.width
                heightPx = cfg.height
                tyPx = 0
            }
            TrackKind.AUDIO -> {
                widthPx = 0
                heightPx = 0
                tyPx = 0
            }
            TrackKind.SUBTITLE -> {
                val cfg = track.subtitleConfig!!
                val subH = max(60, (cfg.videoHeight * 15) / 100)
                widthPx = cfg.videoWidth
                heightPx = subH
                tyPx = (cfg.videoHeight - subH).coerceAtLeast(0)
            }
        }

        return buildFullBox("tkhd", version = 1, flags = flags) {
            writeUInt64(0L) // creation_time
            writeUInt64(0L) // modification_time
            writeUInt32(track.trackId.toLong())
            writeUInt32(0L) // reserved
            writeUInt64(movieDuration)
            writeZeros(8) // reserved[2]
            writeUInt16(layer and 0xFFFF)
            writeUInt16(alternateGroup)
            writeUInt16(volume)
            writeUInt16(0) // reserved
            writeTranslationMatrix(tx = 0, ty = tyPx)
            writeUInt32(widthPx.toLong() shl 16)
            writeUInt32(heightPx.toLong() shl 16)
        }
    }

    private fun buildMdia(track: TrackState, deltas: IntArray, mediaDurationTicks: Long): ByteArray =
        buildBox("mdia") {
            write(buildMdhd(track.timescale, mediaDurationTicks, track.languageIso3))
            val bcp47 = track.languageBcp47
            if (!bcp47.isNullOrBlank()) {
                write(buildElng(bcp47))
            }
            write(buildHdlr(track))
            write(buildMinf(track, deltas))
        }

    private fun buildElng(bcp47: String): ByteArray =
        buildFullBox("elng", version = 0, flags = 0) {
            write(bcp47.toByteArray(StandardCharsets.UTF_8))
            write(0) // null-terminated extended language tag (ISO/IEC 14496-12)
        }

    private fun buildMdhd(timescale: Int, durationTicks: Long, languageIso3: String): ByteArray =
        buildFullBox("mdhd", version = 1, flags = 0) {
            writeUInt64(0L) // creation_time
            writeUInt64(0L) // modification_time
            writeUInt32(timescale.toLong())
            writeUInt64(durationTicks)
            writeUInt16(SubtitleTrackConverter.packIso639Language(languageIso3))
            writeUInt16(0) // pre_defined
        }

    private fun buildHdlr(track: TrackState): ByteArray {
        val handlerType = when (track.kind) {
            TrackKind.VIDEO -> "vide"
            TrackKind.AUDIO -> "soun"
            TrackKind.SUBTITLE -> "sbtl"
        }
        return buildFullBox("hdlr", version = 0, flags = 0) {
            writeUInt32(0L) // pre_defined
            writeFourCc(handlerType)
            writeZeros(12) // reserved[3]
            val nameBytes = track.trackName.toByteArray(StandardCharsets.UTF_8)
            write(nameBytes)
            write(0) // null-terminated UTF-8 handler name
        }
    }

    private fun buildMinf(track: TrackState, deltas: IntArray): ByteArray =
        buildBox("minf") {
            when (track.kind) {
                TrackKind.VIDEO -> write(
                    buildFullBox("vmhd", version = 0, flags = 1) {
                        writeZeros(8) // graphicsmode + opcolor[3]
                    },
                )
                TrackKind.AUDIO -> write(
                    buildFullBox("smhd", version = 0, flags = 0) {
                        writeZeros(4) // balance + reserved
                    },
                )
                TrackKind.SUBTITLE -> write(
                    buildFullBox("nmhd", version = 0, flags = 0) {},
                )
            }
            write(
                buildBox("dinf") {
                    write(
                        buildFullBox("dref", version = 0, flags = 0) {
                            writeUInt32(1L) // entry_count
                            write(buildFullBox("url ", version = 0, flags = 1) {})
                        },
                    )
                },
            )
            write(buildStbl(track, deltas))
        }

    private fun buildStbl(track: TrackState, deltas: IntArray): ByteArray =
        buildBox("stbl") {
            write(buildStsd(track))
            write(buildStts(deltas))
            if (track.kind == TrackKind.VIDEO && track.syncSampleIndices.isNotEmpty()) {
                write(buildStss(track.syncSampleIndices))
            }
            write(buildStsc())
            write(buildStsz(track.sampleSizes))
            write(buildStcoOrCo64(track.sampleOffsets))
        }

    private fun buildStsd(track: TrackState): ByteArray =
        buildFullBox("stsd", version = 0, flags = 0) {
            writeUInt32(1L) // entry_count
            when (track.kind) {
                TrackKind.VIDEO -> write(buildAvc1Entry(track.videoConfig!!))
                TrackKind.AUDIO -> write(buildMp4aEntry(track.audioConfig!!))
                TrackKind.SUBTITLE -> write(buildTx3gEntry(track.subtitleConfig!!))
            }
        }

    private fun buildAvc1Entry(cfg: VideoTrackConfig): ByteArray {
        val cleanSps = stripAnnexBStartCode(cfg.sps)
        val cleanPps = stripAnnexBStartCode(cfg.pps)
        val profile = if (cleanSps.size > 1) cleanSps[1].toInt() and 0xFF else 0x64
        val compat = if (cleanSps.size > 2) cleanSps[2].toInt() and 0xFF else 0x00
        val level = if (cleanSps.size > 3) cleanSps[3].toInt() and 0xFF else 0x28

        val avcC = buildBox("avcC") {
            write(1) // configurationVersion
            write(profile) // AVCProfileIndication
            write(compat) // profile_compatibility
            write(level) // AVCLevelIndication
            write(0xFF) // lengthSizeMinusOne = 3 (4-byte NAL length)
            write(0xE1) // numOfSequenceParameterSets = 1
            writeUInt16(cleanSps.size)
            write(cleanSps)
            write(1) // numOfPictureParameterSets = 1
            writeUInt16(cleanPps.size)
            write(cleanPps)
        }

        return buildBox("avc1") {
            writeZeros(6) // reserved
            writeUInt16(1) // data_reference_index
            writeZeros(16) // pre_defined + reserved
            writeUInt16(cfg.width)
            writeUInt16(cfg.height)
            writeUInt32(0x00480000L) // horizresolution 72 dpi
            writeUInt32(0x00480000L) // vertresolution 72 dpi
            writeUInt32(0L) // reserved
            writeUInt16(1) // frame_count
            writeZeros(32) // compressorname
            writeUInt16(0x0018) // depth = 24
            writeUInt16(0xFFFF) // pre_defined = -1
            write(avcC)
        }
    }

    private fun buildMp4aEntry(cfg: AudioTrackConfig): ByteArray {
        val esds = buildFullBox("esds", version = 0, flags = 0) {
            val asc = cfg.audioSpecificConfig
            val decSpecific = ByteArrayOutputStream().apply {
                write(0x05) // DecoderSpecificInfoTag
                writeDescriptorLength(asc.size)
                write(asc)
            }.toByteArray()

            val decConfig = ByteArrayOutputStream().apply {
                write(0x04) // DecoderConfigDescrTag
                writeDescriptorLength(13 + decSpecific.size)
                write(0x40) // objectTypeIndication: Audio ISO/IEC 14496-3 (AAC)
                write(0x15) // streamType=5 (Audio) << 2 | 1
                write(0x00); write(0x18); write(0x00) // bufferSizeDB (6144)
                writeUInt32((cfg.averageBitrate * 2L).coerceAtLeast(128_000L)) // maxBitrate
                writeUInt32(cfg.averageBitrate.toLong().coerceAtLeast(64_000L)) // avgBitrate
                write(decSpecific)
            }.toByteArray()

            val slConfig = byteArrayOf(0x06, 0x01, 0x02) // SLConfigDescrTag

            write(0x03) // ES_DescrTag
            writeDescriptorLength(3 + decConfig.size + slConfig.size)
            writeUInt16(0) // ES_ID
            write(0x00) // flags
            write(decConfig)
            write(slConfig)
        }

        return buildBox("mp4a") {
            writeZeros(6) // reserved
            writeUInt16(1) // data_reference_index
            writeZeros(8) // reserved[2]
            writeUInt16(cfg.channelCount.coerceIn(1, 8))
            writeUInt16(16) // sampleSize = 16 bits
            writeUInt16(0) // pre_defined
            writeUInt16(0) // reserved
            writeUInt32((cfg.sampleRate.toLong() and 0xFFFFL) shl 16)
            write(esds)
        }
    }

    private fun buildTx3gEntry(cfg: SubtitleTrackConfig): ByteArray {
        val subH = max(60, (cfg.videoHeight * 15) / 100).coerceAtMost(Short.MAX_VALUE.toInt())
        val subW = cfg.videoWidth.coerceAtMost(Short.MAX_VALUE.toInt())
        val fontSize = (cfg.videoHeight / 22).coerceIn(18, 56)
        val fontName = "Sans-Serif".toByteArray(StandardCharsets.US_ASCII)

        val ftab = buildBox("ftab") {
            writeUInt16(1) // entry_count
            writeUInt16(1) // font_ID
            write(fontName.size)
            write(fontName)
        }

        return buildBox("tx3g") {
            writeZeros(6) // reserved
            writeUInt16(1) // data_reference_index
            writeUInt32(0L) // displayFlags
            write(1) // horizontalJustification = center
            write(0xFF) // verticalJustification = -1 (bottom)
            writeUInt32(0x00000000L) // backgroundColorRGBA (transparent)
            // defaultTextBox: top, left, bottom, right
            writeUInt16(0)
            writeUInt16(0)
            writeUInt16(subH)
            writeUInt16(subW)
            // defaultStyle: startChar, endChar, fontId, faceStyleFlags, fontSize, textColorRGBA
            writeUInt16(0)
            writeUInt16(0)
            writeUInt16(1)
            write(0)
            write(fontSize)
            writeUInt32(0xFFFFFFFFL) // opaque white text
            write(ftab)
        }
    }

    private fun buildStts(deltas: IntArray): ByteArray {
        val runs = mutableListOf<Pair<Int, Int>>()
        for (d in deltas) {
            if (runs.isNotEmpty() && runs.last().second == d) {
                val prev = runs.last()
                runs[runs.lastIndex] = (prev.first + 1) to d
            } else {
                runs.add(1 to d)
            }
        }
        return buildFullBox("stts", version = 0, flags = 0) {
            writeUInt32(runs.size.toLong())
            for ((count, delta) in runs) {
                writeUInt32(count.toLong())
                writeUInt32(delta.toLong())
            }
        }
    }

    private fun buildStss(syncIndices: List<Int>): ByteArray =
        buildFullBox("stss", version = 0, flags = 0) {
            writeUInt32(syncIndices.size.toLong())
            for (idx in syncIndices) {
                writeUInt32(idx.toLong())
            }
        }

    private fun buildStsc(): ByteArray =
        buildFullBox("stsc", version = 0, flags = 0) {
            writeUInt32(1L) // 1 sample per chunk for universal compatibility
            writeUInt32(1L) // first_chunk
            writeUInt32(1L) // samples_per_chunk
            writeUInt32(1L) // sample_description_index
        }

    private fun buildStsz(sizes: List<Int>): ByteArray =
        buildFullBox("stsz", version = 0, flags = 0) {
            writeUInt32(0L) // sample_size = 0 (variable)
            writeUInt32(sizes.size.toLong())
            for (sz in sizes) {
                writeUInt32(sz.toLong())
            }
        }

    private fun buildStcoOrCo64(offsets: List<Long>): ByteArray {
        val needs64 = offsets.any { it > 0xFFFFFFFFL }
        return if (needs64) {
            buildFullBox("co64", version = 0, flags = 0) {
                writeUInt32(offsets.size.toLong())
                for (off in offsets) {
                    writeUInt64(off)
                }
            }
        } else {
            buildFullBox("stco", version = 0, flags = 0) {
                writeUInt32(offsets.size.toLong())
                for (off in offsets) {
                    writeUInt32(off)
                }
            }
        }
    }

    private fun buildUdtaName(name: String): ByteArray =
        buildBox("udta") {
            write(
                buildBox("name") {
                    write(name.toByteArray(StandardCharsets.UTF_8))
                },
            )
        }

    companion object {
        /**
         * Strips leading Annex-B start codes (`00 00 00 01` or `00 00 01`) from a single SPS/PPS buffer.
         */
        fun stripAnnexBStartCode(data: ByteArray): ByteArray {
            if (data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() &&
                data[2] == 0.toByte() && data[3] == 1.toByte()
            ) {
                return data.copyOfRange(4, data.size)
            }
            if (data.size >= 3 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 1.toByte()) {
                return data.copyOfRange(3, data.size)
            }
            return data
        }

        /**
         * Converts an Annex-B H.264 access unit (with `00 00 01` or `00 00 00 01` NAL start codes)
         * into 4-byte big-endian length-prefixed AVCC format required inside MP4 `mdat`.
         * If the sample is already AVCC length-prefixed, returns it unchanged.
         */
        fun convertAnnexBToAvcc(sample: ByteArray): ByteArray {
            if (sample.size < 4) return sample
            val startsWithAnnexB4 = sample[0] == 0.toByte() && sample[1] == 0.toByte() &&
                sample[2] == 0.toByte() && sample[3] == 1.toByte()
            val startsWithAnnexB3 = sample[0] == 0.toByte() && sample[1] == 0.toByte() &&
                sample[2] == 1.toByte()
            if (!startsWithAnnexB4 && !startsWithAnnexB3) {
                return sample
            }

            val nalRanges = mutableListOf<Pair<Int, Int>>()
            var pos = 0
            val len = sample.size
            while (pos < len) {
                val scLen = startCodeLengthAt(sample, pos)
                if (scLen > 0) {
                    val nalStart = pos + scLen
                    var nalEnd = nalStart
                    while (nalEnd < len && startCodeLengthAt(sample, nalEnd) == 0) {
                        nalEnd++
                    }
                    if (nalEnd > nalStart) {
                        nalRanges.add(nalStart to nalEnd)
                    }
                    pos = nalEnd
                } else {
                    pos++
                }
            }
            if (nalRanges.isEmpty()) return sample

            val totalSize = nalRanges.sumOf { 4 + (it.second - it.first) }
            val out = ByteArray(totalSize)
            var dst = 0
            for ((start, end) in nalRanges) {
                val nalLen = end - start
                out[dst++] = ((nalLen shr 24) and 0xFF).toByte()
                out[dst++] = ((nalLen shr 16) and 0xFF).toByte()
                out[dst++] = ((nalLen shr 8) and 0xFF).toByte()
                out[dst++] = (nalLen and 0xFF).toByte()
                System.arraycopy(sample, start, out, dst, nalLen)
                dst += nalLen
            }
            return out
        }

        private fun startCodeLengthAt(buf: ByteArray, pos: Int): Int {
            val n = buf.size
            if (pos + 3 < n && buf[pos] == 0.toByte() && buf[pos + 1] == 0.toByte() &&
                buf[pos + 2] == 0.toByte() && buf[pos + 3] == 1.toByte()
            ) {
                return 4
            }
            if (pos + 2 < n && buf[pos] == 0.toByte() && buf[pos + 1] == 0.toByte() &&
                buf[pos + 2] == 1.toByte()
            ) {
                return 3
            }
            return 0
        }

        private inline fun buildBox(type: String, bodyWriter: ByteArrayOutputStream.() -> Unit): ByteArray {
            val body = ByteArrayOutputStream()
            body.bodyWriter()
            val bodyBytes = body.toByteArray()
            val out = ByteArrayOutputStream(8 + bodyBytes.size)
            out.writeUInt32((8 + bodyBytes.size).toLong())
            out.writeFourCc(type)
            out.write(bodyBytes)
            return out.toByteArray()
        }

        private inline fun buildFullBox(
            type: String,
            version: Int,
            flags: Int,
            bodyWriter: ByteArrayOutputStream.() -> Unit,
        ): ByteArray = buildBox(type) {
            write(version and 0xFF)
            write((flags shr 16) and 0xFF)
            write((flags shr 8) and 0xFF)
            write(flags and 0xFF)
            bodyWriter()
        }

        private fun ByteArrayOutputStream.writeFourCc(code: String) {
            require(code.length == 4) { "FourCC must be 4 chars: $code" }
            write(code[0].code and 0xFF)
            write(code[1].code and 0xFF)
            write(code[2].code and 0xFF)
            write(code[3].code and 0xFF)
        }

        private fun ByteArrayOutputStream.writeUInt16(v: Int) {
            write((v shr 8) and 0xFF)
            write(v and 0xFF)
        }

        private fun ByteArrayOutputStream.writeUInt32(v: Long) {
            write(((v shr 24) and 0xFFL).toInt())
            write(((v shr 16) and 0xFFL).toInt())
            write(((v shr 8) and 0xFFL).toInt())
            write((v and 0xFFL).toInt())
        }

        private fun ByteArrayOutputStream.writeUInt64(v: Long) {
            writeUInt32((v ushr 32) and 0xFFFFFFFFL)
            writeUInt32(v and 0xFFFFFFFFL)
        }

        private fun ByteArrayOutputStream.writeZeros(count: Int) {
            repeat(count) { write(0) }
        }

        private fun ByteArrayOutputStream.writeIdentityMatrix() {
            writeTranslationMatrix(0, 0)
        }

        private fun ByteArrayOutputStream.writeTranslationMatrix(tx: Int, ty: Int) {
            writeUInt32(0x00010000L); writeUInt32(0L); writeUInt32(0L)
            writeUInt32(0L); writeUInt32(0x00010000L); writeUInt32(0L)
            writeUInt32(tx.toLong() shl 16); writeUInt32(ty.toLong() shl 16); writeUInt32(0x40000000L)
        }

        private fun ByteArrayOutputStream.writeDescriptorLength(length: Int) {
            var remaining = length
            val chunks = IntArray(4)
            var count = 0
            do {
                chunks[count++] = remaining and 0x7F
                remaining = remaining ushr 7
            } while (remaining > 0 && count < 4)
            for (i in count - 1 downTo 0) {
                val b = if (i > 0) chunks[i] or 0x80 else chunks[i]
                write(b)
            }
        }
    }
}
