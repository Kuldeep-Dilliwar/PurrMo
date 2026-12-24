package com.example.engine

import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Pure-Kotlin streaming ISO-BMFF (`.mp4` / `.mov` / `.m4v`) track metadata & subtitle cue parser.
 *
 * Solves Android `MediaExtractor` limitations on MP4/MOV files:
 * 1. Preserves real track names from `trak/udta/name`, `trak/udta/meta/ilst/©nam`, and non-generic
 *    `mdia/hdlr` handler names (supporting both ISO-BMFF null-terminated and QuickTime Pascal strings).
 * 2. Preserves extended BCP-47 languages from `mdia/elng` (e.g., `es-419`, `pt-BR`, `zh-Hans`) and
 *    `tkhd` default-track enabled flags.
 * 3. Extracts ALL text subtitle tracks (`tx3g`, QuickTime `text`, `wvtt` WebVTT `vttc`/`payl`,
 *    `stpp` TTML) directly from `stbl` + `mdat` with 100% exact `stts` durations and `edts`/`elst`
 *    edit-list offsets — bypassing Android `MPEG4Extractor` sparse-subtitle seek failures.
 */
object Mp4ContainerTrackParser {

    private val GENERIC_HANDLER_NAMES = setOf(
        "soundhandler",
        "soundhandle",
        "videohandler",
        "videohandle",
        "subtitlehandler",
        "subtitlehandle",
        "core media audio",
        "core media video",
        "core media text",
        "gpac iso audio handler",
        "gpac iso video handler",
        "gpac iso subtitle handler",
        "isomedia file produced by google",
        "audio",
        "video",
        "subtitles",
        "subtitle",
    )

    private val TEXT_SUBTITLE_FOURCCS = setOf("tx3g", "text", "wvtt", "stpp")
    private val BITMAP_SUBTITLE_FOURCCS = setOf("mp4s", "subp", "c608", "c708")

    private data class BoxHeader(
        val type: String,
        val payloadStart: Long,
        val end: Long,
    )

    private data class ParsedStblTrack(
        val trackId: Int,
        val codecFourCc: String,
        val movieTimescale: Long,
        val mediaTimescale: Long,
        val editOffsetUs: Long,
        val sttsEntries: List<Pair<Int, Int>>,
        val stscEntries: List<Triple<Int, Int, Int>>,
        val sampleSizes: IntArray,
        val chunkOffsets: LongArray,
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
            val fileLen = source.length
            val moov = findBox(source, 0L, fileLen, "moov") ?: return@runCatching null
            val audio = mutableListOf<ParsedContainerTrack>()
            val textSubs = mutableListOf<ParsedContainerTrack>()
            val bitmapSubs = mutableListOf<ParsedContainerTrack>()

            forEachBox(source, moov.payloadStart, moov.end) { box ->
                if (box.type == "trak") {
                    parseTrackMetadata(source, box, audio, textSubs, bitmapSubs)
                }
            }
            ParsedContainerMetadata(
                containerType = ContainerType.MP4,
                audioTracks = audio,
                textSubtitleTracks = textSubs,
                bitmapSubtitleTracks = bitmapSubs,
            )
        }.getOrNull()
    }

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
        val wantedIds = subtitleTracks.map { it.containerTrackId }.toSet()
        val result = subtitleTracks.associate { it.containerTrackId to mutableListOf<RawSubtitleCue>() }

        return runCatching {
            val fileLen = source.length
            val moov = findBox(source, 0L, fileLen, "moov") ?: return@runCatching result
            val movieTimescale = readMvhdTimescale(source, moov)
            val stblTracks = mutableListOf<ParsedStblTrack>()

            forEachBox(source, moov.payloadStart, moov.end) { box ->
                if (box.type == "trak") {
                    val parsed = parseTrackSampleTable(source, box, movieTimescale, wantedIds)
                    if (parsed != null) stblTracks.add(parsed)
                }
            }

            val safeMinUs = (windowStartUs - 8_000_000L).coerceAtLeast(0L)
            val safeMaxUs = windowEndUs + 2_000_000L

            for (st in stblTracks) {
                if (isCancelled()) break
                val outList = result[st.trackId] ?: continue
                val mime = mp4FourCcToMime(st.codecFourCc)
                extractTrackSamples(
                    raf = source,
                    fileLen = fileLen,
                    st = st,
                    mime = mime,
                    windowMinUs = safeMinUs,
                    windowMaxUs = safeMaxUs,
                    outCues = outList,
                    isCancelled = isCancelled,
                )
            }
            result
        }.getOrElse { result }
    }

    private fun parseTrackMetadata(
        raf: RandomAccessSource,
        trak: BoxHeader,
        audioOut: MutableList<ParsedContainerTrack>,
        textSubOut: MutableList<ParsedContainerTrack>,
        bitmapSubOut: MutableList<ParsedContainerTrack>,
    ) {
        var trackId = -1
        var isDefault = false
        var udtaName: String? = null
        var handlerType = ""
        var handlerName: String? = null
        var packedLanguage = 0
        var elngBcp47: String? = null
        var sampleFourCc = ""

        forEachBox(raf, trak.payloadStart, trak.end) { child ->
            when (child.type) {
                "tkhd" -> {
                    val (id, flags) = readTkhdIdAndFlags(raf, child)
                    trackId = id
                    isDefault = (flags and 0x01) != 0
                }
                "udta" -> {
                    udtaName = readUdtaTrackName(raf, child) ?: udtaName
                }
                "mdia" -> {
                    forEachBox(raf, child.payloadStart, child.end) { mdiaChild ->
                        when (mdiaChild.type) {
                            "mdhd" -> packedLanguage = readMdhdTimescaleAndLanguage(raf, mdiaChild).second
                            "elng" -> elngBcp47 = readElngLanguage(raf, mdiaChild)
                            "hdlr" -> {
                                val (hType, hName) = readHdlrTypeAndName(raf, mdiaChild)
                                handlerType = hType
                                handlerName = hName
                            }
                            "minf" -> {
                                val stbl = findBox(raf, mdiaChild.payloadStart, mdiaChild.end, "stbl")
                                if (stbl != null) {
                                    val stsd = findBox(raf, stbl.payloadStart, stbl.end, "stsd")
                                    if (stsd != null) {
                                        sampleFourCc = readFirstStsdFourCc(raf, stsd) ?: ""
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (trackId <= 0) return
        val mdhdIso3 = unpackIso639Language(packedLanguage)
        val iso3 = if (!elngBcp47.isNullOrBlank()) {
            SubtitleTrackConverter.normalizeLanguageToIso639_2(elngBcp47)
        } else {
            SubtitleTrackConverter.normalizeLanguageToIso639_2(mdhdIso3)
        }
        val bcp47 = elngBcp47?.takeIf { it.contains('-') || it.contains('_') }
        val cleanHandler = handlerName?.takeIf { it.lowercase() !in GENERIC_HANDLER_NAMES }
        val resolvedName = udtaName?.takeIf { it.isNotBlank() } ?: cleanHandler

        when {
            handlerType == "soun" -> {
                audioOut.add(
                    ParsedContainerTrack(
                        containerTrackId = trackId,
                        ordinalInKind = audioOut.size,
                        isAudio = true,
                        isTextSubtitle = false,
                        isBitmapSubtitle = false,
                        codecId = sampleFourCc.ifEmpty { "mp4a" },
                        name = resolvedName,
                        languageIso3 = iso3,
                        languageBcp47 = bcp47,
                        isDefault = isDefault,
                    ),
                )
            }
            handlerType == "sbtl" || handlerType == "text" || handlerType == "subt" ||
                sampleFourCc in TEXT_SUBTITLE_FOURCCS || sampleFourCc in BITMAP_SUBTITLE_FOURCCS -> {
                val isText = sampleFourCc in TEXT_SUBTITLE_FOURCCS
                val isBitmap = !isText && (sampleFourCc in BITMAP_SUBTITLE_FOURCCS || handlerType == "subp")
                val parsed = ParsedContainerTrack(
                    containerTrackId = trackId,
                    ordinalInKind = if (isText) textSubOut.size else bitmapSubOut.size,
                    isAudio = false,
                    isTextSubtitle = isText,
                    isBitmapSubtitle = isBitmap,
                    codecId = sampleFourCc.ifEmpty { handlerType },
                    name = resolvedName,
                    languageIso3 = iso3,
                    languageBcp47 = bcp47,
                    isDefault = isDefault,
                )
                if (isText) {
                    textSubOut.add(parsed)
                } else if (isBitmap) {
                    bitmapSubOut.add(parsed)
                }
            }
        }
    }

    private fun parseTrackSampleTable(
        raf: RandomAccessSource,
        trak: BoxHeader,
        movieTimescale: Long,
        wantedIds: Set<Int>,
    ): ParsedStblTrack? {
        val tkhd = findBox(raf, trak.payloadStart, trak.end, "tkhd") ?: return null
        val trackId = readTkhdIdAndFlags(raf, tkhd).first
        if (trackId !in wantedIds) return null

        val edts = findBox(raf, trak.payloadStart, trak.end, "edts")
        val editOffsetUs = if (edts != null) readEditListOffsetUs(raf, edts, movieTimescale) else 0L

        val mdia = findBox(raf, trak.payloadStart, trak.end, "mdia") ?: return null
        val mdhd = findBox(raf, mdia.payloadStart, mdia.end, "mdhd") ?: return null
        val mediaTimescale = readMdhdTimescaleAndLanguage(raf, mdhd).first.coerceAtLeast(1L)

        val minf = findBox(raf, mdia.payloadStart, mdia.end, "minf") ?: return null
        val stbl = findBox(raf, minf.payloadStart, minf.end, "stbl") ?: return null

        var codecFourCc = "tx3g"
        var stts = emptyList<Pair<Int, Int>>()
        var stsc = emptyList<Triple<Int, Int, Int>>()
        var sampleSizes = IntArray(0)
        var chunkOffsets = LongArray(0)

        forEachBox(raf, stbl.payloadStart, stbl.end) { child ->
            when (child.type) {
                "stsd" -> codecFourCc = readFirstStsdFourCc(raf, child) ?: codecFourCc
                "stts" -> stts = readStts(raf, child)
                "stsc" -> stsc = readStsc(raf, child)
                "stsz" -> sampleSizes = readStsz(raf, child)
                "stco" -> chunkOffsets = readStco(raf, child)
                "co64" -> chunkOffsets = readCo64(raf, child)
            }
        }
        if (sampleSizes.isEmpty() || chunkOffsets.isEmpty() || stts.isEmpty()) return null

        return ParsedStblTrack(
            trackId = trackId,
            codecFourCc = codecFourCc,
            movieTimescale = movieTimescale,
            mediaTimescale = mediaTimescale,
            editOffsetUs = editOffsetUs,
            sttsEntries = stts,
            stscEntries = stsc,
            sampleSizes = sampleSizes,
            chunkOffsets = chunkOffsets,
        )
    }

    private fun extractTrackSamples(
        raf: RandomAccessSource,
        fileLen: Long,
        st: ParsedStblTrack,
        mime: String,
        windowMinUs: Long,
        windowMaxUs: Long,
        outCues: MutableList<RawSubtitleCue>,
        isCancelled: () -> Boolean,
    ) {
        val sampleCount = st.sampleSizes.size
        // Build per-sample durations from stts
        val durationsTicks = IntArray(sampleCount)
        var sIdx = 0
        for ((count, delta) in st.sttsEntries) {
            var remaining = count
            while (remaining > 0 && sIdx < sampleCount) {
                durationsTicks[sIdx++] = delta.coerceAtLeast(0)
                remaining--
            }
        }

        // Map each sample index to its exact file byte offset via stsc + stco/co64
        val sampleOffsets = LongArray(sampleCount)
        var sampleCursor = 0
        val totalChunks = st.chunkOffsets.size
        for (chunkIdx in 0 until totalChunks) {
            if (sampleCursor >= sampleCount) break
            val chunkNumber1Based = chunkIdx + 1
            val samplesInChunk = samplesPerChunkFor(st.stscEntries, chunkNumber1Based)
            var bytePos = st.chunkOffsets[chunkIdx]
            for (k in 0 until samplesInChunk) {
                if (sampleCursor >= sampleCount) break
                sampleOffsets[sampleCursor] = bytePos
                bytePos += st.sampleSizes[sampleCursor].toLong()
                sampleCursor++
            }
        }

        var ptsTicks = 0L
        val ts = st.mediaTimescale.toDouble()
        for (i in 0 until sampleCount) {
            if (isCancelled()) break
            val durTicks = durationsTicks[i].toLong()
            val startUs = (((ptsTicks.toDouble() / ts) * 1_000_000.0).roundToLong() + st.editOffsetUs)
                .coerceAtLeast(0L)
            val durUs = ((durTicks.toDouble() / ts) * 1_000_000.0).roundToLong().coerceAtLeast(0L)
            val endUs = if (durUs > 0L) startUs + durUs else null
            ptsTicks += durTicks

            val effectiveEnd = endUs ?: (startUs + 5_000_000L)
            if (effectiveEnd < windowMinUs) continue
            if (startUs > windowMaxUs) break

            val size = st.sampleSizes[i]
            val offset = sampleOffsets[i]
            if (size <= 0 || size > 512 * 1024 || offset < 0L || offset + size > fileLen) continue

            val payload = ByteArray(size)
            raf.seek(offset)
            raf.readFully(payload)
            val text = SubtitleTrackConverter.extractCleanText(mime, payload)
            if (text.isNotEmpty()) {
                outCues.add(RawSubtitleCue(startTimeUs = startUs, endTimeUs = endUs, text = text))
            }
        }
    }

    private fun samplesPerChunkFor(stsc: List<Triple<Int, Int, Int>>, chunk1Based: Int): Int {
        var spc = 1
        for ((firstChunk, samplesPerChunk, _) in stsc) {
            if (firstChunk <= chunk1Based) {
                spc = samplesPerChunk
            } else {
                break
            }
        }
        return spc.coerceAtLeast(1)
    }

    private fun readMvhdTimescale(raf: RandomAccessSource, moov: BoxHeader): Long {
        val mvhd = findBox(raf, moov.payloadStart, moov.end, "mvhd") ?: return 1_000L
        raf.seek(mvhd.payloadStart)
        val version = raf.readUnsignedByte()
        raf.skipBytes(3) // flags
        if (version == 1) {
            raf.skipBytes(16) // creation + modification (64-bit)
        } else {
            raf.skipBytes(8) // creation + modification (32-bit)
        }
        return readUInt32(raf).coerceAtLeast(1L)
    }

    private fun readEditListOffsetUs(raf: RandomAccessSource, edts: BoxHeader, movieTimescale: Long): Long {
        val elst = findBox(raf, edts.payloadStart, edts.end, "elst") ?: return 0L
        if (elst.end - elst.payloadStart < 12L) return 0L
        raf.seek(elst.payloadStart)
        val version = raf.readUnsignedByte()
        raf.skipBytes(3)
        val entryCount = readUInt32(raf).toInt().coerceAtMost(8)
        if (entryCount <= 0) return 0L
        val segDuration: Long
        val mediaTime: Long
        if (version == 1) {
            segDuration = raf.readLong()
            mediaTime = raf.readLong()
        } else {
            segDuration = readUInt32(raf)
            mediaTime = raf.readInt().toLong()
        }
        // Empty initial edit (mediaTime == -1) shifts the track start forward by segDuration
        return if (mediaTime == -1L && segDuration > 0L) {
            ((segDuration.toDouble() / movieTimescale.toDouble()) * 1_000_000.0).roundToLong()
        } else {
            0L
        }
    }

    private fun readTkhdIdAndFlags(raf: RandomAccessSource, tkhd: BoxHeader): Pair<Int, Int> {
        raf.seek(tkhd.payloadStart)
        val version = raf.readUnsignedByte()
        val f0 = raf.readUnsignedByte()
        val f1 = raf.readUnsignedByte()
        val f2 = raf.readUnsignedByte()
        val flags = (f0 shl 16) or (f1 shl 8) or f2
        if (version == 1) {
            raf.skipBytes(16)
        } else {
            raf.skipBytes(8)
        }
        val trackId = readUInt32(raf).toInt()
        return trackId to flags
    }

    private fun readMdhdTimescaleAndLanguage(raf: RandomAccessSource, mdhd: BoxHeader): Pair<Long, Int> {
        raf.seek(mdhd.payloadStart)
        val version = raf.readUnsignedByte()
        raf.skipBytes(3)
        val timescale: Long
        if (version == 1) {
            raf.skipBytes(16)
            timescale = readUInt32(raf)
            raf.skipBytes(8) // duration
        } else {
            raf.skipBytes(8)
            timescale = readUInt32(raf)
            raf.skipBytes(4) // duration
        }
        val lang = raf.readUnsignedShort()
        return timescale to lang
    }

    private fun readElngLanguage(raf: RandomAccessSource, elng: BoxHeader): String? {
        val payloadLen = (elng.end - elng.payloadStart).toInt()
        if (payloadLen <= 4 || payloadLen > 128) return null
        raf.seek(elng.payloadStart + 4L) // skip version + flags
        val bytes = ByteArray(payloadLen - 4)
        raf.readFully(bytes)
        var len = bytes.size
        while (len > 0 && bytes[len - 1] == 0.toByte()) len--
        return String(bytes, 0, len, StandardCharsets.UTF_8).trim().ifEmpty { null }
    }

    private fun readHdlrTypeAndName(raf: RandomAccessSource, hdlr: BoxHeader): Pair<String, String?> {
        val payloadLen = (hdlr.end - hdlr.payloadStart).toInt()
        if (payloadLen < 24) return "" to null
        raf.seek(hdlr.payloadStart + 8L) // skip ver/flags(4) + pre_defined(4)
        val typeBytes = ByteArray(4)
        raf.readFully(typeBytes)
        val hType = String(typeBytes, StandardCharsets.US_ASCII)
        raf.skipBytes(12) // reserved[3]
        val nameLen = (hdlr.end - raf.filePointer).toInt().coerceIn(0, 512)
        if (nameLen <= 0) return hType to null
        val nameBytes = ByteArray(nameLen)
        raf.readFully(nameBytes)
        val parsedName = decodeIsoOrPascalString(nameBytes)
        return hType to parsedName
    }

    private fun readUdtaTrackName(raf: RandomAccessSource, udta: BoxHeader): String? {
        var found: String? = null
        forEachBox(raf, udta.payloadStart, udta.end) { child ->
            if (found != null) return@forEachBox
            when (child.type) {
                "name" -> {
                    val len = (child.end - child.payloadStart).toInt().coerceIn(0, 1024)
                    if (len > 0) {
                        raf.seek(child.payloadStart)
                        val bytes = ByteArray(len)
                        raf.readFully(bytes)
                        found = decodeCleanUtf8(bytes)
                    }
                }
                "meta" -> {
                    // MP4 meta is a FullBox (4-byte ver/flags before child boxes); QuickTime meta has no ver/flags
                    val startOffset = if (child.end - child.payloadStart >= 12L) {
                        raf.seek(child.payloadStart + 4L)
                        val probe = ByteArray(4)
                        raf.readFully(probe)
                        val probeStr = String(probe, StandardCharsets.US_ASCII)
                        if (probeStr == "hdlr" || probeStr == "ilst") child.payloadStart else child.payloadStart + 4L
                    } else {
                        child.payloadStart
                    }
                    val ilst = findBox(raf, startOffset, child.end, "ilst")
                    if (ilst != null) {
                        forEachBox(raf, ilst.payloadStart, ilst.end) { item ->
                            if (item.type == "\u00A9nam" || item.type == "nam ") {
                                val dataBox = findBox(raf, item.payloadStart, item.end, "data")
                                if (dataBox != null && dataBox.end - dataBox.payloadStart > 8L) {
                                    val len = (dataBox.end - dataBox.payloadStart - 8L).toInt().coerceIn(0, 1024)
                                    raf.seek(dataBox.payloadStart + 8L)
                                    val bytes = ByteArray(len)
                                    raf.readFully(bytes)
                                    found = decodeCleanUtf8(bytes)
                                }
                            }
                        }
                    }
                }
            }
        }
        return found
    }

    private fun readFirstStsdFourCc(raf: RandomAccessSource, stsd: BoxHeader): String? {
        if (stsd.end - stsd.payloadStart < 16L) return null
        raf.seek(stsd.payloadStart + 12L) // ver/flags(4) + entry_count(4) + entry_size(4)
        val fourCc = ByteArray(4)
        raf.readFully(fourCc)
        return String(fourCc, StandardCharsets.US_ASCII)
    }

    private fun readStts(raf: RandomAccessSource, box: BoxHeader): List<Pair<Int, Int>> {
        raf.seek(box.payloadStart + 4L)
        val count = readUInt32(raf).toInt().coerceIn(0, 200_000)
        val list = ArrayList<Pair<Int, Int>>(min(count, 4096))
        repeat(count) {
            if (raf.filePointer + 8L > box.end) return list
            val sampleCount = readUInt32(raf).toInt()
            val sampleDelta = readUInt32(raf).toInt()
            list.add(sampleCount to sampleDelta)
        }
        return list
    }

    private fun readStsc(raf: RandomAccessSource, box: BoxHeader): List<Triple<Int, Int, Int>> {
        raf.seek(box.payloadStart + 4L)
        val count = readUInt32(raf).toInt().coerceIn(0, 200_000)
        val list = ArrayList<Triple<Int, Int, Int>>(min(count, 4096))
        repeat(count) {
            if (raf.filePointer + 12L > box.end) return list
            val firstChunk = readUInt32(raf).toInt()
            val spc = readUInt32(raf).toInt()
            val sdi = readUInt32(raf).toInt()
            list.add(Triple(firstChunk, spc, sdi))
        }
        return list
    }

    private fun readStsz(raf: RandomAccessSource, box: BoxHeader): IntArray {
        raf.seek(box.payloadStart + 4L)
        val fixedSize = readUInt32(raf).toInt()
        val count = readUInt32(raf).toInt().coerceIn(0, 500_000)
        val arr = IntArray(count)
        if (fixedSize > 0) {
            arr.fill(fixedSize)
            return arr
        }
        for (i in 0 until count) {
            if (raf.filePointer + 4L > box.end) break
            arr[i] = readUInt32(raf).toInt()
        }
        return arr
    }

    private fun readStco(raf: RandomAccessSource, box: BoxHeader): LongArray {
        raf.seek(box.payloadStart + 4L)
        val count = readUInt32(raf).toInt().coerceIn(0, 500_000)
        val arr = LongArray(count)
        for (i in 0 until count) {
            if (raf.filePointer + 4L > box.end) break
            arr[i] = readUInt32(raf)
        }
        return arr
    }

    private fun readCo64(raf: RandomAccessSource, box: BoxHeader): LongArray {
        raf.seek(box.payloadStart + 4L)
        val count = readUInt32(raf).toInt().coerceIn(0, 500_000)
        val arr = LongArray(count)
        for (i in 0 until count) {
            if (raf.filePointer + 8L > box.end) break
            arr[i] = raf.readLong()
        }
        return arr
    }

    private fun decodeIsoOrPascalString(raw: ByteArray): String? {
        if (raw.isEmpty()) return null
        // QuickTime hdlr uses 1-byte Pascal length prefix when raw[0] == remaining length
        val first = raw[0].toInt() and 0xFF
        val slice = if (first > 0 && first == raw.size - 1 && raw[raw.lastIndex] != 0.toByte()) {
            raw.copyOfRange(1, raw.size)
        } else {
            raw
        }
        return decodeCleanUtf8(slice)
    }

    private fun decodeCleanUtf8(raw: ByteArray): String? {
        var len = raw.size
        while (len > 0 && raw[len - 1] == 0.toByte()) len--
        if (len <= 0) return null
        return String(raw, 0, len, StandardCharsets.UTF_8).trim().ifEmpty { null }
    }

    private fun unpackIso639Language(packed: Int): String {
        val c0 = ((packed ushr 10) and 0x1F)
        val c1 = ((packed ushr 5) and 0x1F)
        val c2 = (packed and 0x1F)
        if (c0 !in 1..26 || c1 !in 1..26 || c2 !in 1..26) return "und"
        return charArrayOf((c0 + 0x60).toChar(), (c1 + 0x60).toChar(), (c2 + 0x60).toChar()).concatToString()
    }

    fun mp4FourCcToMime(fourCc: String): String = when (fourCc) {
        "tx3g", "text" -> "text/3gpp-tt"
        "wvtt" -> "text/vtt"
        "stpp" -> "application/ttml+xml"
        else -> "text/plain"
    }

    private fun findBox(raf: RandomAccessSource, start: Long, end: Long, targetType: String): BoxHeader? {
        var found: BoxHeader? = null
        forEachBox(raf, start, end) { box ->
            if (found == null && box.type == targetType) {
                found = box
            }
        }
        return found
    }

    private inline fun forEachBox(
        raf: RandomAccessSource,
        start: Long,
        end: Long,
        action: (BoxHeader) -> Unit,
    ) {
        var pos = start
        val typeBuf = ByteArray(4)
        while (pos + 8L <= end) {
            raf.seek(pos)
            val size32 = readUInt32(raf)
            raf.readFully(typeBuf)
            val type = String(typeBuf, StandardCharsets.ISO_8859_1)
            val boxSize: Long
            val headerSize: Long
            when (size32) {
                0L -> {
                    boxSize = end - pos
                    headerSize = 8L
                }
                1L -> {
                    if (pos + 16L > end) break
                    boxSize = raf.readLong()
                    headerSize = 16L
                }
                else -> {
                    boxSize = size32
                    headerSize = 8L
                }
            }
            if (boxSize < headerSize) break
            val boxEnd = (pos + boxSize).coerceAtMost(end)
            action(BoxHeader(type = type, payloadStart = pos + headerSize, end = boxEnd))
            pos = boxEnd
        }
    }

    private fun readUInt32(raf: RandomAccessSource): Long {
        val b0 = raf.readUnsignedByte().toLong()
        val b1 = raf.readUnsignedByte().toLong()
        val b2 = raf.readUnsignedByte().toLong()
        val b3 = raf.readUnsignedByte().toLong()
        return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
    }
}
