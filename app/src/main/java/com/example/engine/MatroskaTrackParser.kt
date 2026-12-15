package com.example.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater
import kotlin.math.min

/**
 * Pure-Kotlin streaming Matroska / WebM (EBML) parser (zero FFmpeg / zero native dependencies).
 *
 * Solves two major Android `MediaExtractor` limitations on `.mkv` files:
 * 1. Reads exact `TrackEntry.Name`, `Language`, `LanguageBCP47`, `FlagDefault`, and `FlagForced`
 *    for every audio and subtitle track.
 * 2. Extracts ALL embedded text subtitle tracks (`S_TEXT/UTF8`, `S_TEXT/ASS`, `S_TEXT/SSA`,
 *    `S_TEXT/WEBVTT`, including zlib-compressed and header-stripped tracks) with exact
 *    `BlockDuration` timestamps in a single fast streaming pass that skips video/audio payloads.
 */
object MatroskaTrackParser {

    // Top-level & container EBML IDs
    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMESTAMP_SCALE = 0x2AD7B1L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_FLAG_DEFAULT = 0x88L
    private const val ID_FLAG_FORCED = 0x55AAL
    private const val ID_NAME = 0x536EL
    private const val ID_LANGUAGE = 0x22B59CL
    private const val ID_LANGUAGE_BCP47 = 0x22B59DL
    private const val ID_CODEC_ID = 0x86L
    private const val ID_CONTENT_ENCODINGS = 0x6D80L
    private const val ID_CONTENT_ENCODING = 0x6240L
    private const val ID_CONTENT_COMPRESSION = 0x5034L
    private const val ID_CONTENT_COMP_ALGO = 0x4254L
    private const val ID_CONTENT_COMP_SETTINGS = 0x4255L

    // Cluster & Block EBML IDs
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_CLUSTER_TIMESTAMP = 0xE7L
    private const val ID_SIMPLE_BLOCK = 0xA3L
    private const val ID_BLOCK_GROUP = 0xA0L
    private const val ID_BLOCK = 0xA1L
    private const val ID_BLOCK_DURATION = 0x9BL

    private const val TRACK_TYPE_AUDIO = 2
    private const val TRACK_TYPE_SUBTITLE = 17
    private const val SUBTITLE_PREROLL_US = 8_000_000L

    private data class SegmentLayout(
        val segmentDataStart: Long,
        val segmentEnd: Long,
        val timestampScaleNs: Long,
        val metadata: ParsedContainerMetadata,
    )

    fun inspect(file: File): ParsedContainerMetadata? {
        return runCatching {
            FileRandomAccessSource(file).use { source ->
                inspect(source)
            }
        }.getOrNull()
    }

    fun inspect(source: RandomAccessSource): ParsedContainerMetadata? {
        return runCatching {
            source.seek(0L)
            parseSegmentHeader(BufferedSeekReader(source, source.length))?.metadata
        }.getOrNull()
    }

    /**
     * Streams through Matroska `Cluster` elements once and collects cues for ALL requested text
     * subtitle tracks simultaneously, jumping over video & audio block bodies in O(1).
     */
    fun extractAllSubtitleCues(
        file: File,
        subtitleTracks: List<ParsedContainerTrack>,
        windowStartUs: Long,
        windowEndUs: Long,
        isCancelled: () -> Boolean = { false },
    ): Map<Int, List<RawSubtitleCue>> {
        if (subtitleTracks.isEmpty()) return emptyMap()
        return runCatching {
            FileRandomAccessSource(file).use { source ->
                extractAllSubtitleCues(
                    source = source,
                    subtitleTracks = subtitleTracks,
                    windowStartUs = windowStartUs,
                    windowEndUs = windowEndUs,
                    isCancelled = isCancelled,
                )
            }
        }.getOrElse { subtitleTracks.associate { it.containerTrackId to emptyList() } }
    }

    fun extractAllSubtitleCues(
        source: RandomAccessSource,
        subtitleTracks: List<ParsedContainerTrack>,
        windowStartUs: Long,
        windowEndUs: Long,
        isCancelled: () -> Boolean = { false },
    ): Map<Int, List<RawSubtitleCue>> {
        if (subtitleTracks.isEmpty()) return emptyMap()
        val trackByNumber = subtitleTracks.associateBy { it.containerTrackId }
        val result = subtitleTracks.associate { it.containerTrackId to mutableListOf<RawSubtitleCue>() }

        return runCatching {
            source.seek(0L)
            val reader = BufferedSeekReader(source, source.length)
            val layout = parseSegmentHeader(reader) ?: return@runCatching result
                val tsScaleNs = layout.timestampScaleNs.coerceAtLeast(1L)
                val safeMinUs = (windowStartUs - SUBTITLE_PREROLL_US).coerceAtLeast(0L)
                val safeMaxUs = windowEndUs + 2_000_000L

                reader.seek(layout.segmentDataStart)
                var pastWindowClusters = 0
                while (reader.position < layout.segmentEnd) {
                    if (isCancelled()) break
                    val elem = reader.readElementHeader(layout.segmentEnd) ?: break
                    val payloadStart = reader.position
                    val elemEnd = elem.endPosition(payloadStart, layout.segmentEnd)

                    if (elem.id == ID_CLUSTER) {
                        val clusterStartUs = scanClusterForSubtitles(
                            reader = reader,
                            clusterEnd = elemEnd,
                            timestampScaleNs = tsScaleNs,
                            trackByNumber = trackByNumber,
                            output = result,
                            windowMinUs = safeMinUs,
                            windowMaxUs = safeMaxUs,
                            isCancelled = isCancelled,
                        )
                        if (clusterStartUs != null && clusterStartUs > safeMaxUs) {
                            pastWindowClusters++
                            if (pastWindowClusters >= 3) break
                        }
                        if (elem.unknownSize) {
                            // scanClusterForSubtitles stops right before the next Segment-level element
                            if (reader.position <= payloadStart) break
                            continue
                        }
                    }
                    if (elemEnd <= reader.position) {
                        if (elem.unknownSize) break
                    } else {
                        reader.seek(elemEnd)
                    }
                }
                result
        }.getOrElse { result }
    }

    private fun parseSegmentHeader(reader: BufferedSeekReader): SegmentLayout? {
        val fileLen = reader.fileLength
        reader.seek(0L)
        val ebml = reader.readElementHeader(fileLen) ?: return null
        if (ebml.id != ID_EBML) return null
        reader.seek(ebml.endPosition(reader.position, fileLen))

        // Locate the Segment element
        var segmentDataStart = -1L
        var segmentEnd = fileLen
        while (reader.position < fileLen) {
            val elem = reader.readElementHeader(fileLen) ?: break
            val payloadStart = reader.position
            val end = elem.endPosition(payloadStart, fileLen)
            if (elem.id == ID_SEGMENT) {
                segmentDataStart = payloadStart
                segmentEnd = end
                break
            }
            reader.seek(end)
        }
        if (segmentDataStart < 0L) return null

        var timestampScaleNs = 1_000_000L
        var parsedTracks: Triple<List<ParsedContainerTrack>, List<ParsedContainerTrack>, List<ParsedContainerTrack>>? = null
        val seekOffsets = mutableMapOf<Long, Long>()

        reader.seek(segmentDataStart)
        while (reader.position < segmentEnd) {
            val elem = reader.readElementHeader(segmentEnd) ?: break
            val payloadStart = reader.position
            val elemEnd = elem.endPosition(payloadStart, segmentEnd)
            when (elem.id) {
                ID_SEEK_HEAD -> parseSeekHead(reader, elemEnd, seekOffsets)
                ID_INFO -> timestampScaleNs = parseInfoTimestampScale(reader, elemEnd)
                ID_TRACKS -> parsedTracks = parseTracksElement(reader, elemEnd)
                ID_CLUSTER -> break // Stop fast scan at first Cluster
            }
            if (elemEnd <= payloadStart && elem.unknownSize) break
            reader.seek(elemEnd)
            if (parsedTracks != null && timestampScaleNs != 1_000_000L && seekOffsets.isNotEmpty()) {
                // Keep going until first Cluster or Tracks found — fast because headers are tiny
            }
        }

        // If Tracks or Info were placed at the end of the file, follow SeekHead offsets directly
        if (parsedTracks == null) {
            val tracksRelOffset = seekOffsets[ID_TRACKS]
            if (tracksRelOffset != null && segmentDataStart + tracksRelOffset < segmentEnd) {
                reader.seek(segmentDataStart + tracksRelOffset)
                val elem = reader.readElementHeader(segmentEnd)
                if (elem != null && elem.id == ID_TRACKS) {
                    parsedTracks = parseTracksElement(reader, elem.endPosition(reader.position, segmentEnd))
                }
            }
        }
        if (timestampScaleNs == 1_000_000L) {
            val infoRelOffset = seekOffsets[ID_INFO]
            if (infoRelOffset != null && segmentDataStart + infoRelOffset < segmentEnd) {
                reader.seek(segmentDataStart + infoRelOffset)
                val elem = reader.readElementHeader(segmentEnd)
                if (elem != null && elem.id == ID_INFO) {
                    timestampScaleNs = parseInfoTimestampScale(reader, elem.endPosition(reader.position, segmentEnd))
                }
            }
        }

        val (audio, textSubs, bitmapSubs) = parsedTracks
            ?: Triple(emptyList(), emptyList(), emptyList())
        return SegmentLayout(
            segmentDataStart = segmentDataStart,
            segmentEnd = segmentEnd,
            timestampScaleNs = timestampScaleNs,
            metadata = ParsedContainerMetadata(
                containerType = ContainerType.MKV,
                audioTracks = audio,
                textSubtitleTracks = textSubs,
                bitmapSubtitleTracks = bitmapSubs,
            ),
        )
    }

    private fun parseSeekHead(
        reader: BufferedSeekReader,
        end: Long,
        outOffsets: MutableMap<Long, Long>,
    ) {
        while (reader.position < end) {
            val elem = reader.readElementHeader(end) ?: break
            val payloadStart = reader.position
            val elemEnd = elem.endPosition(payloadStart, end)
            if (elem.id == ID_SEEK) {
                var targetId = -1L
                var targetPos = -1L
                while (reader.position < elemEnd) {
                    val child = reader.readElementHeader(elemEnd) ?: break
                    val cStart = reader.position
                    val cEnd = child.endPosition(cStart, elemEnd)
                    val cSize = (cEnd - cStart).toInt().coerceAtLeast(0)
                    when (child.id) {
                        ID_SEEK_ID -> if (cSize in 1..4) {
                            targetId = reader.readUnsignedInt(cSize)
                        }
                        ID_SEEK_POSITION -> if (cSize in 1..8) {
                            targetPos = reader.readUnsignedInt(cSize)
                        }
                    }
                    reader.seek(cEnd)
                }
                if (targetId > 0L && targetPos >= 0L) {
                    outOffsets.putIfAbsent(targetId, targetPos)
                }
            }
            reader.seek(elemEnd)
        }
    }

    private fun parseInfoTimestampScale(reader: BufferedSeekReader, end: Long): Long {
        var scale = 1_000_000L
        while (reader.position < end) {
            val elem = reader.readElementHeader(end) ?: break
            val start = reader.position
            val elemEnd = elem.endPosition(start, end)
            val size = (elemEnd - start).toInt().coerceAtLeast(0)
            if (elem.id == ID_TIMESTAMP_SCALE && size in 1..8) {
                scale = reader.readUnsignedInt(size).coerceAtLeast(1L)
            }
            reader.seek(elemEnd)
        }
        return scale
    }

    private fun parseTracksElement(
        reader: BufferedSeekReader,
        end: Long,
    ): Triple<List<ParsedContainerTrack>, List<ParsedContainerTrack>, List<ParsedContainerTrack>> {
        val audio = mutableListOf<ParsedContainerTrack>()
        val textSubs = mutableListOf<ParsedContainerTrack>()
        val bitmapSubs = mutableListOf<ParsedContainerTrack>()

        while (reader.position < end) {
            val elem = reader.readElementHeader(end) ?: break
            val start = reader.position
            val elemEnd = elem.endPosition(start, end)
            if (elem.id == ID_TRACK_ENTRY) {
                parseTrackEntry(reader, elemEnd, audio, textSubs, bitmapSubs)
            }
            reader.seek(elemEnd)
        }
        return Triple(audio, textSubs, bitmapSubs)
    }

    private fun parseTrackEntry(
        reader: BufferedSeekReader,
        end: Long,
        audioOut: MutableList<ParsedContainerTrack>,
        textSubOut: MutableList<ParsedContainerTrack>,
        bitmapSubOut: MutableList<ParsedContainerTrack>,
    ) {
        var trackNumber = -1
        var trackType = -1
        var codecId = ""
        var name: String? = null
        var language: String? = null
        var languageBcp47: String? = null
        var flagDefault = true // Per Matroska spec, FlagDefault defaults to 1 if omitted
        var flagForced = false
        var compAlgo = -1
        var compSettings: ByteArray? = null

        while (reader.position < end) {
            val elem = reader.readElementHeader(end) ?: break
            val start = reader.position
            val elemEnd = elem.endPosition(start, end)
            val size = (elemEnd - start).toInt().coerceAtLeast(0)
            when (elem.id) {
                ID_TRACK_NUMBER -> if (size in 1..8) trackNumber = reader.readUnsignedInt(size).toInt()
                ID_TRACK_TYPE -> if (size in 1..8) trackType = reader.readUnsignedInt(size).toInt()
                ID_FLAG_DEFAULT -> if (size in 1..8) flagDefault = reader.readUnsignedInt(size) != 0L
                ID_FLAG_FORCED -> if (size in 1..8) flagForced = reader.readUnsignedInt(size) != 0L
                ID_NAME -> if (size in 1..4096) name = reader.readUtf8String(size).trim().ifEmpty { null }
                ID_LANGUAGE -> if (size in 1..64) language = reader.readUtf8String(size).trim().ifEmpty { null }
                ID_LANGUAGE_BCP47 -> if (size in 1..64) languageBcp47 = reader.readUtf8String(size).trim().ifEmpty { null }
                ID_CODEC_ID -> if (size in 1..256) codecId = reader.readUtf8String(size).trim()
                ID_CONTENT_ENCODINGS -> {
                    val (algo, settings) = parseContentEncodings(reader, elemEnd)
                    compAlgo = algo
                    compSettings = settings
                }
            }
            reader.seek(elemEnd)
        }

        if (trackNumber <= 0) return
        val rawLang = languageBcp47 ?: language
        val iso3 = SubtitleTrackConverter.normalizeLanguageToIso639_2(rawLang)
        val bcp47 = languageBcp47?.takeIf { it.contains('-') || it.contains('_') }

        when (trackType) {
            TRACK_TYPE_AUDIO -> {
                audioOut.add(
                    ParsedContainerTrack(
                        containerTrackId = trackNumber,
                        ordinalInKind = audioOut.size,
                        isAudio = true,
                        isTextSubtitle = false,
                        isBitmapSubtitle = false,
                        codecId = codecId,
                        name = name,
                        languageIso3 = iso3,
                        languageBcp47 = bcp47,
                        isDefault = flagDefault,
                        isForced = flagForced,
                    ),
                )
            }
            TRACK_TYPE_SUBTITLE -> {
                val isText = isSupportedMkvTextSubtitleCodec(codecId)
                val isBitmap = !isText && isMkvBitmapSubtitleCodec(codecId)
                val parsed = ParsedContainerTrack(
                    containerTrackId = trackNumber,
                    ordinalInKind = if (isText) textSubOut.size else bitmapSubOut.size,
                    isAudio = false,
                    isTextSubtitle = isText,
                    isBitmapSubtitle = isBitmap,
                    codecId = codecId,
                    name = name,
                    languageIso3 = iso3,
                    languageBcp47 = bcp47,
                    isDefault = flagDefault,
                    isForced = flagForced,
                    compressionAlgo = compAlgo,
                    strippedHeaderBytes = compSettings,
                )
                if (isText) {
                    textSubOut.add(parsed)
                } else if (isBitmap) {
                    bitmapSubOut.add(parsed)
                }
            }
        }
    }

    private fun parseContentEncodings(reader: BufferedSeekReader, end: Long): Pair<Int, ByteArray?> {
        var algo = -1
        var settings: ByteArray? = null
        while (reader.position < end) {
            val enc = reader.readElementHeader(end) ?: break
            val encEnd = enc.endPosition(reader.position, end)
            if (enc.id == ID_CONTENT_ENCODING) {
                while (reader.position < encEnd) {
                    val child = reader.readElementHeader(encEnd) ?: break
                    val childEnd = child.endPosition(reader.position, encEnd)
                    if (child.id == ID_CONTENT_COMPRESSION) {
                        // Matroska default ContentCompAlgo when omitted is 0 (zlib)
                        algo = 0
                        while (reader.position < childEnd) {
                            val cc = reader.readElementHeader(childEnd) ?: break
                            val ccStart = reader.position
                            val ccEnd = cc.endPosition(ccStart, childEnd)
                            val ccSize = (ccEnd - ccStart).toInt().coerceAtLeast(0)
                            when (cc.id) {
                                ID_CONTENT_COMP_ALGO -> if (ccSize in 1..8) {
                                    algo = reader.readUnsignedInt(ccSize).toInt()
                                }
                                ID_CONTENT_COMP_SETTINGS -> if (ccSize in 1..1024) {
                                    settings = reader.readBytesExact(ccSize)
                                }
                            }
                            reader.seek(ccEnd)
                        }
                    }
                    reader.seek(childEnd)
                }
            }
            reader.seek(encEnd)
        }
        return algo to settings
    }

    private fun scanClusterForSubtitles(
        reader: BufferedSeekReader,
        clusterEnd: Long,
        timestampScaleNs: Long,
        trackByNumber: Map<Int, ParsedContainerTrack>,
        output: Map<Int, MutableList<RawSubtitleCue>>,
        windowMinUs: Long,
        windowMaxUs: Long,
        isCancelled: () -> Boolean,
    ): Long? {
        var clusterTimestamp = 0L
        var hasClusterTimestamp = false
        while (reader.position < clusterEnd) {
            if (isCancelled()) break
            val elemStartPos = reader.position
            val elem = reader.readElementHeader(clusterEnd) ?: break
            // If this Cluster had unknown EBML size, stop cleanly right before the next Segment-level element
            if (elem.id == ID_CLUSTER || elem.id == 0x1C53BB6BL || elem.id == 0x1254C367L ||
                elem.id == 0x1941A469L || elem.id == 0x1043A770L
            ) {
                reader.seek(elemStartPos)
                break
            }
            val start = reader.position
            val elemEnd = elem.endPosition(start, clusterEnd)
            val size = elemEnd - start

            when (elem.id) {
                ID_CLUSTER_TIMESTAMP -> {
                    if (size in 1..8) {
                        clusterTimestamp = reader.readUnsignedInt(size.toInt())
                        hasClusterTimestamp = true
                    }
                }
                ID_SIMPLE_BLOCK -> {
                    if (size > 4 && size <= 512 * 1024) {
                        parseBlockIfWanted(
                            reader = reader,
                            blockEnd = elemEnd,
                            clusterTimestamp = clusterTimestamp,
                            timestampScaleNs = timestampScaleNs,
                            blockDurationTicks = null,
                            trackByNumber = trackByNumber,
                            output = output,
                            windowMinUs = windowMinUs,
                            windowMaxUs = windowMaxUs,
                        )
                    }
                }
                ID_BLOCK_GROUP -> {
                    parseBlockGroupIfWanted(
                        reader = reader,
                        groupEnd = elemEnd,
                        clusterTimestamp = clusterTimestamp,
                        timestampScaleNs = timestampScaleNs,
                        trackByNumber = trackByNumber,
                        output = output,
                        windowMinUs = windowMinUs,
                        windowMaxUs = windowMaxUs,
                    )
                }
            }
            if (elemEnd <= start && elem.unknownSize) break
            reader.seek(elemEnd)
        }
        return if (hasClusterTimestamp) (clusterTimestamp * timestampScaleNs) / 1000L else null
    }

    private fun parseBlockGroupIfWanted(
        reader: BufferedSeekReader,
        groupEnd: Long,
        clusterTimestamp: Long,
        timestampScaleNs: Long,
        trackByNumber: Map<Int, ParsedContainerTrack>,
        output: Map<Int, MutableList<RawSubtitleCue>>,
        windowMinUs: Long,
        windowMaxUs: Long,
    ) {
        var blockPayloadStart = -1L
        var blockPayloadEnd = -1L
        var blockTrackNum = -1
        var relTimestamp = 0
        var blockDurationTicks: Long? = null

        while (reader.position < groupEnd) {
            val elem = reader.readElementHeader(groupEnd) ?: break
            val start = reader.position
            val elemEnd = elem.endPosition(start, groupEnd)
            val size = elemEnd - start

            when (elem.id) {
                ID_BLOCK -> {
                    if (size > 4 && size <= 512 * 1024) {
                        val trkNum = reader.readVintDataValue()?.toInt() ?: -1
                        if (trkNum in trackByNumber && reader.position + 3 <= elemEnd) {
                            val tsHi = reader.readUnsignedByte()
                            val tsLo = reader.readUnsignedByte()
                            relTimestamp = ((tsHi shl 8) or tsLo).toShort().toInt()
                            reader.readUnsignedByte() // flags (ignore lacing for standard text sub blocks)
                            blockTrackNum = trkNum
                            blockPayloadStart = reader.position
                            blockPayloadEnd = elemEnd
                        }
                    }
                }
                ID_BLOCK_DURATION -> {
                    if (size in 1..8) {
                        blockDurationTicks = reader.readUnsignedInt(size.toInt())
                    }
                }
            }
            reader.seek(elemEnd)
        }

        if (blockTrackNum in trackByNumber && blockPayloadStart >= 0L && blockPayloadEnd > blockPayloadStart) {
            val startUs = (((clusterTimestamp + relTimestamp) * timestampScaleNs) / 1000L).coerceAtLeast(0L)
            val endUs = blockDurationTicks?.takeIf { it > 0L }?.let { dur ->
                startUs + (dur * timestampScaleNs) / 1000L
            }
            val effectiveEnd = endUs ?: (startUs + 5_000_000L)
            if (effectiveEnd >= windowMinUs && startUs <= windowMaxUs) {
                reader.seek(blockPayloadStart)
                val raw = reader.readBytesExact((blockPayloadEnd - blockPayloadStart).toInt())
                emitSubtitleCue(trackByNumber[blockTrackNum]!!, raw, startUs, endUs, output)
            }
        }
    }

    private fun parseBlockIfWanted(
        reader: BufferedSeekReader,
        blockEnd: Long,
        clusterTimestamp: Long,
        timestampScaleNs: Long,
        blockDurationTicks: Long?,
        trackByNumber: Map<Int, ParsedContainerTrack>,
        output: Map<Int, MutableList<RawSubtitleCue>>,
        windowMinUs: Long,
        windowMaxUs: Long,
    ) {
        val trkNum = reader.readVintDataValue()?.toInt() ?: return
        val track = trackByNumber[trkNum] ?: return
        if (reader.position + 3 > blockEnd) return

        val tsHi = reader.readUnsignedByte()
        val tsLo = reader.readUnsignedByte()
        val relTs = ((tsHi shl 8) or tsLo).toShort().toInt()
        reader.readUnsignedByte() // flags

        val startUs = (((clusterTimestamp + relTs) * timestampScaleNs) / 1000L).coerceAtLeast(0L)
        val endUs = blockDurationTicks?.takeIf { it > 0L }?.let { dur ->
            startUs + (dur * timestampScaleNs) / 1000L
        }
        val effectiveEnd = endUs ?: (startUs + 5_000_000L)
        if (effectiveEnd < windowMinUs || startUs > windowMaxUs) return

        val remaining = (blockEnd - reader.position).toInt()
        if (remaining <= 0) return
        val raw = reader.readBytesExact(remaining)
        emitSubtitleCue(track, raw, startUs, endUs, output)
    }

    private fun emitSubtitleCue(
        track: ParsedContainerTrack,
        rawBytes: ByteArray,
        startUs: Long,
        endUs: Long?,
        output: Map<Int, MutableList<RawSubtitleCue>>,
    ) {
        val decodedBytes = decodeCompressedPayload(rawBytes, track.compressionAlgo, track.strippedHeaderBytes)
        val mime = mkvCodecIdToMime(track.codecId)
        val text = SubtitleTrackConverter.extractCleanText(mime, decodedBytes)
        if (text.isNotEmpty()) {
            output[track.containerTrackId]?.add(
                RawSubtitleCue(startTimeUs = startUs, endTimeUs = endUs, text = text),
            )
        }
    }

    private fun decodeCompressedPayload(
        raw: ByteArray,
        algo: Int,
        strippedHeader: ByteArray?,
    ): ByteArray {
        return when (algo) {
            0 -> inflateZlib(raw) ?: raw
            3 -> if (strippedHeader != null && strippedHeader.isNotEmpty()) {
                strippedHeader + raw
            } else {
                raw
            }
            else -> raw
        }
    }

    private fun inflateZlib(data: ByteArray): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(data.size * 2)
            val buf = ByteArray(1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    fun isSupportedMkvTextSubtitleCodec(codecId: String): Boolean {
        val upper = codecId.uppercase()
        return upper.startsWith("S_TEXT/") || upper == "S_ASS" || upper == "S_SSA"
    }

    fun isMkvBitmapSubtitleCodec(codecId: String): Boolean {
        val upper = codecId.uppercase()
        return upper.startsWith("S_HDMV/") || upper == "S_VOBSUB" || upper == "S_DVBSUB"
    }

    fun mkvCodecIdToMime(codecId: String): String = when (codecId.uppercase()) {
        "S_TEXT/ASS", "S_ASS" -> "text/x-ass"
        "S_TEXT/SSA", "S_SSA" -> "text/x-ssa"
        "S_TEXT/WEBVTT" -> "text/vtt"
        "S_TEXT/UTF8", "S_TEXT/ASCII" -> "application/x-subrip"
        else -> "text/plain"
    }

    private data class EbmlElement(
        val id: Long,
        val size: Long,
        val unknownSize: Boolean,
    ) {
        fun endPosition(payloadStart: Long, parentEnd: Long): Long {
            return if (unknownSize) parentEnd else (payloadStart + size).coerceAtMost(parentEnd)
        }
    }

    /**
     * Fast 64 KB buffered reader over [RandomAccessSource]: small EBML reads happen in RAM with zero
     * syscalls while large video/audio block skips jump directly in O(1).
     */
    private class BufferedSeekReader(
        private val source: RandomAccessSource,
        val fileLength: Long,
    ) {
        private val buf = ByteArray(64 * 1024)
        private var bufStartPos: Long = 0L
        private var bufLen: Int = 0
        var position: Long = 0L
            private set

        fun seek(newPos: Long) {
            position = newPos.coerceIn(0L, fileLength)
        }

        private fun ensureAvailable(minBytes: Int): Boolean {
            if (position >= fileLength) return false
            val inBufOffset = position - bufStartPos
            if (inBufOffset >= 0L && inBufOffset + minBytes <= bufLen) return true
            source.seek(position)
            bufStartPos = position
            bufLen = source.read(buf, 0, buf.size).coerceAtLeast(0)
            return bufLen >= minBytes
        }

        fun readUnsignedByte(): Int {
            if (!ensureAvailable(1)) return -1
            val idx = (position - bufStartPos).toInt()
            position++
            return buf[idx].toInt() and 0xFF
        }

        fun readBytesExact(length: Int): ByteArray {
            if (length <= 0) return ByteArray(0)
            val out = ByteArray(length)
            var dst = 0
            while (dst < length && position < fileLength) {
                if (!ensureAvailable(1)) break
                val idx = (position - bufStartPos).toInt()
                val avail = bufLen - idx
                val toCopy = min(avail, length - dst)
                System.arraycopy(buf, idx, out, dst, toCopy)
                position += toCopy
                dst += toCopy
            }
            return if (dst == length) out else out.copyOf(dst)
        }

        fun readUnsignedInt(byteCount: Int): Long {
            var value = 0L
            repeat(byteCount) {
                val b = readUnsignedByte()
                if (b < 0) return value
                value = (value shl 8) or b.toLong()
            }
            return value
        }

        fun readUtf8String(byteCount: Int): String {
            val raw = readBytesExact(byteCount)
            var len = raw.size
            while (len > 0 && raw[len - 1] == 0.toByte()) len--
            return String(raw, 0, len, StandardCharsets.UTF_8)
        }

        fun readVintDataValue(): Long? {
            val first = readUnsignedByte()
            if (first <= 0) return null
            var mask = 0x80
            var length = 1
            while (length <= 8 && (first and mask) == 0) {
                mask = mask ushr 1
                length++
            }
            if (length > 8) return null
            var value = (first and (mask - 1)).toLong()
            for (i in 1 until length) {
                val b = readUnsignedByte()
                if (b < 0) return null
                value = (value shl 8) or b.toLong()
            }
            return value
        }

        fun readElementHeader(limit: Long): EbmlElement? {
            if (position >= limit) return null
            // 1. Read Element ID (keep leading VINT marker bit)
            val firstId = readUnsignedByte()
            if (firstId <= 0) return null
            var idMask = 0x80
            var idLen = 1
            while (idLen <= 4 && (firstId and idMask) == 0) {
                idMask = idMask ushr 1
                idLen++
            }
            if (idLen > 4 || position + (idLen - 1) > limit) return null
            var id = firstId.toLong()
            for (i in 1 until idLen) {
                val b = readUnsignedByte()
                if (b < 0) return null
                id = (id shl 8) or b.toLong()
            }

            // 2. Read Element Data Size (strip leading VINT marker bit)
            if (position >= limit) return null
            val firstSz = readUnsignedByte()
            if (firstSz <= 0) return null
            var szMask = 0x80
            var szLen = 1
            while (szLen <= 8 && (firstSz and szMask) == 0) {
                szMask = szMask ushr 1
                szLen++
            }
            if (szLen > 8 || position + (szLen - 1) > limit) return null
            var size = (firstSz and (szMask - 1)).toLong()
            val allOnes = (1L shl (7 * szLen)) - 1L
            for (i in 1 until szLen) {
                val b = readUnsignedByte()
                if (b < 0) return null
                size = (size shl 8) or b.toLong()
            }
            val unknownSize = size == allOnes
            return EbmlElement(id = id, size = size, unknownSize = unknownSize)
        }
    }
}
