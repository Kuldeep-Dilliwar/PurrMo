package com.example.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Pure-Kotlin multi-track MP4 remuxer that combines PurrMo's rendered H.264 video with:
 * - ALL embedded audio tracks (bit-exact AAC passthrough in 1× mode, AAC-LC transcode for non-MP4
 *   codecs like Opus/Vorbis/AC-3/FLAC, and duration-locked time-stretch in slow-mo modes), each
 *   tagged with its ISO 639-2 language code and friendly display name.
 * - ALL embedded text subtitle tracks (`tx3g`, SRT, WebVTT, ASS/SSA, TTML), trimmed, speed-scaled,
 *   and converted to soft toggleable MP4 3GPP Timed Text (`tx3g`) tracks.
 */
object MultiTrackMediaRemuxer {

    private const val TAG = "MultiTrackMediaRemuxer"
    private const val SUBTITLE_PREROLL_US = 5_000_000L
    private const val MAX_DECODED_AUDIO_SECONDS = 120

    private data class EncodedPacket(
        val bytes: ByteArray,
        val ptsUs: Long,
    )

    private data class PreparedAudioTrack(
        val config: MultiTrackMp4Muxer.AudioTrackConfig,
        val packets: List<EncodedPacket>,
    )

    private data class PreparedSubtitleTrack(
        val config: MultiTrackMp4Muxer.SubtitleTrackConfig,
        val samples: List<TimedTx3gSample>,
    )

    fun remux(
        context: Context,
        originalUri: Uri,
        videoOnlyFile: File,
        finalOutputFile: File,
        videoOriginPtsUs: Long,
        videoEndPtsUs: Long,
        actualVideoDurationUs: Long,
        speedFactor: Float,
        includeAudio: Boolean,
        includeSubtitles: Boolean,
        isCancelled: AtomicBoolean,
        onProgress: ((Float, String) -> Unit)? = null,
    ): Boolean {
        val videoExtractor = MediaExtractor()
        val probeExtractor = MediaExtractor()
        var muxer: MultiTrackMp4Muxer? = null

        return try {
            videoExtractor.setDataSource(videoOnlyFile.absolutePath)
            val vTrackIdx = (0 until videoExtractor.trackCount).firstOrNull {
                videoExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return false
            videoExtractor.selectTrack(vTrackIdx)
            val videoFormat = videoExtractor.getTrackFormat(vTrackIdx)
            val videoWidth = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
            val videoHeight = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)

            val (sps, pps) = extractAvcSpsPps(videoFormat) ?: return false

            val containerMeta = MediaExportHelper.inspectContainerMetadata(context, originalUri)

            probeExtractor.setDataSource(context, originalUri, null)
            val audioTrackIndices = mutableListOf<Int>()
            val extractorSubtitleTrackIndices = mutableListOf<Int>()
            for (i in 0 until probeExtractor.trackCount) {
                val mime = probeExtractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                when {
                    includeAudio && mime.startsWith("audio/") -> audioTrackIndices.add(i)
                    includeSubtitles && SubtitleTrackConverter.isSupportedTextSubtitleMime(mime) ->
                        extractorSubtitleTrackIndices.add(i)
                }
            }

            val useContainerSubtitles = includeSubtitles &&
                containerMeta != null &&
                containerMeta.textSubtitleTracks.isNotEmpty()
            val subtitleCountToProcess = if (useContainerSubtitles) {
                containerMeta.textSubtitleTracks.size
            } else if (includeSubtitles) {
                extractorSubtitleTrackIndices.size
            } else {
                0
            }

            if (audioTrackIndices.isEmpty() && subtitleCountToProcess == 0) {
                return false
            }

            val totalWorkUnits = (audioTrackIndices.size + if (subtitleCountToProcess > 0) 1 else 0)
                .coerceAtLeast(1)
            var completedUnits = 0

            // Resolve at most ONE default audio track so alternate_group=1 plays cleanly in VLC & MX Player
            val defaultAudioOrdinal = containerMeta?.audioTracks
                ?.indexOfFirst { it.isDefault }
                ?.takeIf { it >= 0 }
                ?: 0

            // 1. Prepare all audio tracks with real container names & languages
            val preparedAudioTracks = mutableListOf<PreparedAudioTrack>()
            for ((idx, trackIdx) in audioTrackIndices.withIndex()) {
                if (isCancelled.get()) return false
                val fmt = probeExtractor.getTrackFormat(trackIdx)
                val containerAudio = containerMeta?.audioTracks?.getOrNull(idx)
                val extractorLang = readLanguageSafe(fmt)
                val iso3 = containerAudio?.languageIso3?.takeIf { it != "und" }
                    ?: SubtitleTrackConverter.normalizeLanguageToIso639_2(extractorLang)
                val bcp47 = containerAudio?.languageBcp47
                val trackLabel = containerAudio?.resolveDisplayTitle(idx + 1)
                    ?: SubtitleTrackConverter.displayLanguageName(extractorLang, idx + 1)
                val isDefaultTrack = idx == defaultAudioOrdinal
                val progressBase = completedUnits.toFloat() / totalWorkUnits.toFloat()
                val stageText = if (audioTrackIndices.size > 1) {
                    "Preparing audio ${idx + 1}/${audioTrackIndices.size} ($trackLabel)…"
                } else if (speedFactor >= 0.99f) {
                    "Keeping soundtrack in sync…"
                } else {
                    "Stretching slow-mo soundtrack…"
                }
                onProgress?.invoke(progressBase * 0.65f, stageText)

                val prepared = runCatching {
                    prepareAudioTrack(
                        context = context,
                        originalUri = originalUri,
                        trackIndex = trackIdx,
                        inFormat = fmt,
                        languageIso3 = iso3,
                        languageBcp47 = bcp47,
                        trackName = trackLabel,
                        isDefault = isDefaultTrack,
                        videoOriginPtsUs = videoOriginPtsUs,
                        videoEndPtsUs = videoEndPtsUs,
                        actualVideoDurationUs = actualVideoDurationUs,
                        speedFactor = speedFactor,
                        isCancelled = isCancelled,
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Skipping audio track #$trackIdx ($trackLabel): ${err.message}")
                }.getOrNull()

                if (prepared != null && prepared.packets.isNotEmpty()) {
                    preparedAudioTracks.add(prepared)
                }
                completedUnits++
            }

            // 2. Prepare all soft subtitle tracks (prefer 1-pass pure-Kotlin MKV/MP4 parser so
            //    all 37+ ASS/SSA/SRT/VTT/tx3g tracks & real names survive Android MediaExtractor)
            val preparedSubtitleTracks = mutableListOf<PreparedSubtitleTrack>()
            if (useContainerSubtitles) {
                if (isCancelled.get()) return false
                val subTracks = containerMeta.textSubtitleTracks
                val progressBase = completedUnits.toFloat() / totalWorkUnits.toFloat()
                onProgress?.invoke(
                    progressBase * 0.65f,
                    "Syncing ${subTracks.size} subtitle track${if (subTracks.size == 1) "" else "s"}…",
                )
                val extractedCuesByTrackId = MediaExportHelper.extractContainerSubtitleCues(
                    context = context,
                    uri = originalUri,
                    metadata = containerMeta,
                    windowStartUs = videoOriginPtsUs,
                    windowEndUs = videoEndPtsUs,
                    isCancelled = { isCancelled.get() },
                )
                val defaultSubIdx = subTracks.indexOfFirst { it.isDefault }
                for ((idx, subTrack) in subTracks.withIndex()) {
                    if (isCancelled.get()) return false
                    val rawCues = extractedCuesByTrackId[subTrack.containerTrackId].orEmpty()
                    val timedSamples = SubtitleTrackConverter.buildTimedTx3gSamples(
                        rawCues = rawCues,
                        videoOriginPtsUs = videoOriginPtsUs,
                        videoEndPtsUs = videoEndPtsUs,
                        actualVideoDurationUs = actualVideoDurationUs,
                        speedFactor = speedFactor,
                        keepTrackWhenQuiet = true,
                    )
                    if (timedSamples.isNotEmpty()) {
                        preparedSubtitleTracks.add(
                            PreparedSubtitleTrack(
                                config = MultiTrackMp4Muxer.SubtitleTrackConfig(
                                    videoWidth = videoWidth,
                                    videoHeight = videoHeight,
                                    languageIso3 = subTrack.languageIso3,
                                    languageBcp47 = subTrack.languageBcp47,
                                    trackName = subTrack.resolveDisplayTitle(idx + 1),
                                    isDefault = idx == defaultSubIdx,
                                ),
                                samples = timedSamples,
                            ),
                        )
                    }
                }
                completedUnits++
            } else if (includeSubtitles && extractorSubtitleTrackIndices.isNotEmpty()) {
                for ((idx, trackIdx) in extractorSubtitleTrackIndices.withIndex()) {
                    if (isCancelled.get()) return false
                    val fmt = probeExtractor.getTrackFormat(trackIdx)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    val rawLang = readLanguageSafe(fmt)
                    val iso3 = SubtitleTrackConverter.normalizeLanguageToIso639_2(rawLang)
                    val trackLabel = SubtitleTrackConverter.displayLanguageName(rawLang, idx + 1)
                    val progressBase = completedUnits.toFloat() / totalWorkUnits.toFloat()
                    onProgress?.invoke(
                        progressBase * 0.65f,
                        "Syncing subtitles ${idx + 1}/${extractorSubtitleTrackIndices.size} ($trackLabel)…",
                    )

                    val prepared = runCatching {
                        prepareSubtitleTrack(
                            context = context,
                            originalUri = originalUri,
                            trackIndex = trackIdx,
                            mimeType = mime,
                            languageIso3 = iso3,
                            trackName = trackLabel,
                            videoWidth = videoWidth,
                            videoHeight = videoHeight,
                            videoOriginPtsUs = videoOriginPtsUs,
                            videoEndPtsUs = videoEndPtsUs,
                            actualVideoDurationUs = actualVideoDurationUs,
                            speedFactor = speedFactor,
                            isCancelled = isCancelled,
                        )
                    }.onFailure { err ->
                        Log.w(TAG, "Skipping subtitle track #$trackIdx ($trackLabel): ${err.message}")
                    }.getOrNull()

                    if (prepared != null && prepared.samples.isNotEmpty()) {
                        preparedSubtitleTracks.add(prepared)
                    }
                }
                completedUnits++
            }

            if (isCancelled.get()) return false
            if (includeAudio && audioTrackIndices.isNotEmpty() && preparedAudioTracks.isEmpty()) {
                Log.w(TAG, "Multi-track remux prepared 0 audio tracks despite ${audioTrackIndices.size} source track(s); yielding to fallback")
                return false
            }
            if (preparedAudioTracks.isEmpty() && preparedSubtitleTracks.isEmpty()) {
                return false
            }

            // 3. Stream video + all prepared audio & subtitle tracks into our pure-Kotlin MP4 muxer
            val summaryParts = buildList {
                if (preparedAudioTracks.isNotEmpty()) add("${preparedAudioTracks.size} audio")
                if (preparedSubtitleTracks.isNotEmpty()) add("${preparedSubtitleTracks.size} sub")
            }.joinToString(" + ")
            onProgress?.invoke(0.75f, "Muxing MP4 ($summaryParts)…")

            muxer = MultiTrackMp4Muxer(finalOutputFile)
            val muxVideoTrack = muxer.addVideoTrack(
                MultiTrackMp4Muxer.VideoTrackConfig(
                    width = videoWidth,
                    height = videoHeight,
                    sps = sps,
                    pps = pps,
                ),
            )
            val muxAudioTracks = preparedAudioTracks.map { muxer.addAudioTrack(it.config) }
            val muxSubtitleTracks = preparedSubtitleTracks.map { muxer.addSubtitleTrack(it.config) }

            // Stream H.264 video frames directly from videoOnlyFile with dynamic 4K/8K buffer sizing
            val videoReader = DynamicSampleBufferReader.forVideoFormat(videoFormat)
            var videoSamplesWritten = 0
            var lastVideoPtsUs = -1L
            while (true) {
                if (isCancelled.get()) return false
                val size = videoReader.readSample(videoExtractor)
                val pts = videoExtractor.sampleTime
                if (size < 0 || pts < 0L) break
                val safePts = pts.coerceAtLeast(if (lastVideoPtsUs < 0L) 0L else lastVideoPtsUs + 1L)
                lastVideoPtsUs = safePts
                val bytes = ByteArray(size)
                val copyBuf = videoReader.buffer
                copyBuf.position(0)
                copyBuf.limit(size)
                copyBuf.get(bytes)
                val isKey = (videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                muxer.writeSample(
                    trackIndex = muxVideoTrack,
                    data = bytes,
                    presentationTimeUs = safePts,
                    isKeyFrame = isKey,
                )
                videoSamplesWritten++
                videoExtractor.advance()
            }
            if (videoSamplesWritten == 0) return false
            onProgress?.invoke(0.88f, "Writing audio & subtitle tracks…")

            // Write all audio tracks
            for (i in preparedAudioTracks.indices) {
                if (isCancelled.get()) return false
                val muxIdx = muxAudioTracks[i]
                var lastPts = -1L
                for (pkt in preparedAudioTracks[i].packets) {
                    if (isCancelled.get()) return false
                    val safePts = pkt.ptsUs.coerceAtLeast(if (lastPts < 0L) 0L else lastPts + 1L)
                    lastPts = safePts
                    muxer.writeSample(
                        trackIndex = muxIdx,
                        data = pkt.bytes,
                        presentationTimeUs = safePts,
                        isKeyFrame = true,
                    )
                }
            }

            // Write all soft tx3g subtitle tracks
            for (i in preparedSubtitleTracks.indices) {
                if (isCancelled.get()) return false
                val muxIdx = muxSubtitleTracks[i]
                for (sample in preparedSubtitleTracks[i].samples) {
                    if (isCancelled.get()) return false
                    muxer.writeSample(
                        trackIndex = muxIdx,
                        data = sample.payload,
                        presentationTimeUs = sample.startTimeUs,
                        isKeyFrame = true,
                        explicitDurationUs = sample.durationUs,
                    )
                }
            }

            muxer.finish()
            muxer.close()
            muxer = null

            val ok = finalOutputFile.exists() && finalOutputFile.length() > 0L
            if (ok) {
                onProgress?.invoke(1.0f, "Finalized MP4 ($summaryParts)")
            }
            ok
        } catch (t: Throwable) {
            Log.w(TAG, "Multi-track remux failed: ${t.message}", t)
            false
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { probeExtractor.release() }
            runCatching { muxer?.close() }
        }
    }

    private fun prepareAudioTrack(
        context: Context,
        originalUri: Uri,
        trackIndex: Int,
        inFormat: MediaFormat,
        languageIso3: String,
        languageBcp47: String?,
        trackName: String,
        isDefault: Boolean,
        videoOriginPtsUs: Long,
        videoEndPtsUs: Long,
        actualVideoDurationUs: Long,
        speedFactor: Float,
        isCancelled: AtomicBoolean,
    ): PreparedAudioTrack? {
        val mime = inFormat.getString(MediaFormat.KEY_MIME) ?: return null
        val isNormalSpeed = speedFactor >= 0.99f
        if (isNormalSpeed && mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
            val passthrough = extractAacPassthroughTrack(
                context = context,
                originalUri = originalUri,
                trackIndex = trackIndex,
                inFormat = inFormat,
                languageIso3 = languageIso3,
                languageBcp47 = languageBcp47,
                trackName = trackName,
                isDefault = isDefault,
                videoOriginPtsUs = videoOriginPtsUs,
                actualVideoDurationUs = actualVideoDurationUs,
                isCancelled = isCancelled,
            )
            if (passthrough != null) return passthrough
        }

        // Slow-mo audio stretch OR 1× transcode of non-MP4 audio (Opus, Vorbis, AC-3, FLAC, MP3)
        return decodeStretchAndEncodeAacTrack(
            context = context,
            originalUri = originalUri,
            trackIndex = trackIndex,
            inFormat = inFormat,
            languageIso3 = languageIso3,
            languageBcp47 = languageBcp47,
            trackName = trackName,
            isDefault = isDefault,
            videoOriginPtsUs = videoOriginPtsUs,
            videoEndPtsUs = videoEndPtsUs,
            actualVideoDurationUs = actualVideoDurationUs,
            speedFactor = speedFactor,
            isCancelled = isCancelled,
        )
    }

    private fun extractAacPassthroughTrack(
        context: Context,
        originalUri: Uri,
        trackIndex: Int,
        inFormat: MediaFormat,
        languageIso3: String,
        languageBcp47: String?,
        trackName: String,
        isDefault: Boolean,
        videoOriginPtsUs: Long,
        actualVideoDurationUs: Long,
        isCancelled: AtomicBoolean,
    ): PreparedAudioTrack? {
        val sampleRate = runCatching { inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrNull() ?: return null
        val channelCount = runCatching { inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrNull() ?: 2
        val asc = readByteBufferSafe(inFormat, "csd-0")
            ?: buildAacLcAudioSpecificConfig(sampleRate, channelCount)
        val bitrate = runCatching { inFormat.getInteger(MediaFormat.KEY_BIT_RATE) }.getOrDefault(192_000)

        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, originalUri, null)
            extractor.selectTrack(trackIndex)
            if (videoOriginPtsUs > 0L) {
                extractor.seekTo(videoOriginPtsUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val audioReader = DynamicSampleBufferReader.forAudioFormat(inFormat)
            val packets = ArrayList<EncodedPacket>(512)
            var lastPtsUs = -1L
            val maxSourcePtsUs = videoOriginPtsUs + actualVideoDurationUs + 25_000L

            while (true) {
                if (isCancelled.get()) return null
                val size = audioReader.readSample(extractor)
                val ptsUs = extractor.sampleTime
                if (size < 0 || ptsUs > maxSourcePtsUs) break

                val shiftedPts = FrameRateScheduler.shiftPassthroughAudioPtsUs(
                    sampleTimeUs = ptsUs,
                    videoOriginPtsUs = videoOriginPtsUs,
                    maxVideoDurationUs = actualVideoDurationUs,
                    lastWrittenAudioPtsUs = lastPtsUs,
                )
                if (shiftedPts != null && size > 0) {
                    lastPtsUs = shiftedPts
                    val readBuf = audioReader.buffer
                    readBuf.position(0)
                    readBuf.limit(size)
                    val bytes = ByteArray(size)
                    readBuf.get(bytes)
                    packets.add(EncodedPacket(bytes = bytes, ptsUs = shiftedPts))
                }
                extractor.advance()
            }

            if (packets.isEmpty()) return null
            PreparedAudioTrack(
                config = MultiTrackMp4Muxer.AudioTrackConfig(
                    sampleRate = sampleRate,
                    channelCount = channelCount,
                    audioSpecificConfig = asc,
                    languageIso3 = languageIso3,
                    languageBcp47 = languageBcp47,
                    trackName = trackName,
                    averageBitrate = bitrate.coerceIn(64_000, 384_000),
                    isDefault = isDefault,
                ),
                packets = packets,
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun decodeStretchAndEncodeAacTrack(
        context: Context,
        originalUri: Uri,
        trackIndex: Int,
        inFormat: MediaFormat,
        languageIso3: String,
        languageBcp47: String?,
        trackName: String,
        isDefault: Boolean,
        videoOriginPtsUs: Long,
        videoEndPtsUs: Long,
        actualVideoDurationUs: Long,
        speedFactor: Float,
        isCancelled: AtomicBoolean,
    ): PreparedAudioTrack? {
        val mime = inFormat.getString(MediaFormat.KEY_MIME) ?: return null
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null

        return try {
            extractor.setDataSource(context, originalUri, null)
            extractor.selectTrack(trackIndex)
            val srcFmt = extractor.getTrackFormat(trackIndex)
            var sampleRate = runCatching { srcFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(48_000)
            var decodedChannels = runCatching { srcFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                .getOrDefault(2).coerceAtLeast(1)

            decoder = MediaCodec.createDecoderByType(mime).apply {
                configure(srcFmt, null, null, 0)
                start()
            }
            if (videoOriginPtsUs > 0L) {
                extractor.seekTo(videoOriginPtsUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val pcmChunks = mutableListOf<ShortArray>()
            var totalStereoOrMonoSamples = 0
            var outChannels = decodedChannels.coerceIn(1, 2)
            var maxSamples = sampleRate * outChannels * MAX_DECODED_AUDIO_SECONDS
            var decInputDone = false
            var decOutputDone = false
            val decInfo = MediaCodec.BufferInfo()

            while (!decOutputDone && totalStereoOrMonoSamples < maxSamples) {
                if (isCancelled.get()) return null
                if (!decInputDone) {
                    val inIdx = decoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            val size = extractor.readSampleData(buf, 0)
                            val pts = extractor.sampleTime
                            if (size < 0 || pts > videoEndPtsUs + 50_000L) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                decInputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, size, pts, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = decoder.outputFormat
                        sampleRate = runCatching { outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }
                            .getOrDefault(sampleRate)
                        decodedChannels = runCatching { outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                            .getOrDefault(decodedChannels).coerceAtLeast(1)
                        outChannels = decodedChannels.coerceIn(1, 2)
                        maxSamples = sampleRate * outChannels * MAX_DECODED_AUDIO_SECONDS
                    }
                    outIdx >= 0 -> {
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val decPts = decInfo.presentationTimeUs
                        if (decInfo.size > 0 && decPts >= videoOriginPtsUs - 25_000L && decPts <= videoEndPtsUs + 25_000L) {
                            val outBuf = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                outBuf.position(decInfo.offset)
                                outBuf.limit(decInfo.offset + decInfo.size)
                                val rawShorts = ShortArray(decInfo.size / 2)
                                outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(rawShorts)
                                val normalized = if (decodedChannels > 2) {
                                    downmixToStereo(rawShorts, decodedChannels)
                                } else {
                                    rawShorts
                                }
                                pcmChunks.add(normalized)
                                totalStereoOrMonoSamples += normalized.size
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                        if (eos) decOutputDone = true
                    }
                }
            }
            if (totalStereoOrMonoSamples < outChannels * 64) return null

            val flatPcm = ShortArray(totalStereoOrMonoSamples)
            var cursor = 0
            for (chunk in pcmChunks) {
                chunk.copyInto(flatPcm, cursor)
                cursor += chunk.size
            }
            val inFrames = totalStereoOrMonoSamples / outChannels
            val outFrames = if (speedFactor >= 0.99f) {
                val maxFrames = ((actualVideoDurationUs * sampleRate.toLong()) / 1_000_000L).toInt()
                    .coerceAtLeast(1)
                min(inFrames, maxFrames)
            } else {
                FrameRateScheduler.resolveStretchedAudioOutFrames(
                    inPcmFrames = inFrames,
                    sampleRate = sampleRate,
                    speedFactor = speedFactor,
                    actualVideoDurationUs = actualVideoDurationUs,
                )
            }
            if (outFrames <= 0) return null

            val pcmBytes = ByteArray(outFrames * outChannels * 2)
            var bytePos = 0
            if (speedFactor >= 0.99f) {
                for (f in 0 until outFrames) {
                    if ((f and 0x3FFF) == 0 && isCancelled.get()) return null
                    for (ch in 0 until outChannels) {
                        val v = flatPcm[f * outChannels + ch].toInt()
                        pcmBytes[bytePos++] = (v and 0xFF).toByte()
                        pcmBytes[bytePos++] = ((v shr 8) and 0xFF).toByte()
                    }
                }
            } else {
                val ratio = outFrames.toFloat() / inFrames.toFloat()
                for (f in 0 until outFrames) {
                    if ((f and 0x3FFF) == 0 && isCancelled.get()) return null
                    val srcPos = f / ratio
                    val i0 = srcPos.toInt().coerceIn(0, inFrames - 1)
                    val i1 = (i0 + 1).coerceIn(0, inFrames - 1)
                    val frac = srcPos - i0
                    for (ch in 0 until outChannels) {
                        val s0 = flatPcm[i0 * outChannels + ch].toFloat()
                        val s1 = flatPcm[i1 * outChannels + ch].toFloat()
                        val v = (s0 + (s1 - s0) * frac).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        pcmBytes[bytePos++] = (v and 0xFF).toByte()
                        pcmBytes[bytePos++] = ((v shr 8) and 0xFF).toByte()
                    }
                }
            }
            if (isCancelled.get()) return null

            // Encode PCM to AAC-LC
            val encBitrate = if (speedFactor >= 0.99f) 192_000 else 128_000
            val encFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                outChannels,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, encBitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            val packets = ArrayList<EncodedPacket>(512)
            val encInfo = MediaCodec.BufferInfo()
            var srcBytePos = 0
            var encInputDone = false
            var encOutputDone = false
            var ascBytes: ByteArray? = null

            while (!encOutputDone) {
                if (isCancelled.get()) return null
                if (!encInputDone) {
                    val inIdx = encoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val buf = encoder.getInputBuffer(inIdx)
                        if (buf != null) {
                            buf.clear()
                            val remaining = pcmBytes.size - srcBytePos
                            if (remaining <= 0) {
                                encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                encInputDone = true
                            } else {
                                val toCopy = min(remaining, buf.capacity())
                                val ptsUs = ((srcBytePos / (2L * outChannels)) * 1_000_000L) / sampleRate.toLong()
                                buf.put(pcmBytes, srcBytePos, toCopy)
                                encoder.queueInputBuffer(inIdx, 0, toCopy, ptsUs, 0)
                                srcBytePos += toCopy
                            }
                        }
                    }
                }
                val outIdx = encoder.dequeueOutputBuffer(encInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        ascBytes = readByteBufferSafe(encoder.outputFormat, "csd-0")
                    }
                    outIdx >= 0 -> {
                        val eos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val isConfig = (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (encInfo.size > 0) {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                val copy = ByteArray(encInfo.size)
                                outBuf.get(copy)
                                if (isConfig && ascBytes == null) {
                                    ascBytes = copy
                                } else if (!isConfig) {
                                    packets.add(EncodedPacket(bytes = copy, ptsUs = encInfo.presentationTimeUs))
                                }
                            }
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if (eos) encOutputDone = true
                    }
                }
            }

            if (packets.isEmpty()) return null
            val finalAsc = ascBytes ?: buildAacLcAudioSpecificConfig(sampleRate, outChannels)
            PreparedAudioTrack(
                config = MultiTrackMp4Muxer.AudioTrackConfig(
                    sampleRate = sampleRate,
                    channelCount = outChannels,
                    audioSpecificConfig = finalAsc,
                    languageIso3 = languageIso3,
                    languageBcp47 = languageBcp47,
                    trackName = trackName,
                    averageBitrate = encBitrate,
                    isDefault = isDefault,
                ),
                packets = packets,
            )
        } finally {
            runCatching { extractor.release() }
            runCatching { decoder?.stop() }; runCatching { decoder?.release() }
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
        }
    }

    private fun prepareSubtitleTrack(
        context: Context,
        originalUri: Uri,
        trackIndex: Int,
        mimeType: String,
        languageIso3: String,
        trackName: String,
        videoWidth: Int,
        videoHeight: Int,
        videoOriginPtsUs: Long,
        videoEndPtsUs: Long,
        actualVideoDurationUs: Long,
        speedFactor: Float,
        isCancelled: AtomicBoolean,
    ): PreparedSubtitleTrack? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, originalUri, null)
            extractor.selectTrack(trackIndex)
            val seekTargetUs = (videoOriginPtsUs - SUBTITLE_PREROLL_US).coerceAtLeast(0L)
            if (seekTargetUs > 0L) {
                extractor.seekTo(seekTargetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val subReader = DynamicSampleBufferReader.forSubtitleFormat(null)
            val rawCues = mutableListOf<RawSubtitleCue>()
            while (true) {
                if (isCancelled.get()) return null
                val size = subReader.readSample(extractor)
                val ptsUs = extractor.sampleTime
                if (size < 0 || ptsUs < 0L || ptsUs > videoEndPtsUs + 50_000L) break

                val bytes = ByteArray(size)
                val readBuf = subReader.buffer
                readBuf.position(0)
                readBuf.limit(size)
                readBuf.get(bytes)

                val text = SubtitleTrackConverter.extractCleanText(mimeType, bytes)
                rawCues.add(RawSubtitleCue(startTimeUs = ptsUs, endTimeUs = null, text = text))
                extractor.advance()
            }

            val timedSamples = SubtitleTrackConverter.buildTimedTx3gSamples(
                rawCues = rawCues,
                videoOriginPtsUs = videoOriginPtsUs,
                videoEndPtsUs = videoEndPtsUs,
                actualVideoDurationUs = actualVideoDurationUs,
                speedFactor = speedFactor,
                keepTrackWhenQuiet = true,
            )
            if (timedSamples.isEmpty()) return null

            PreparedSubtitleTrack(
                config = MultiTrackMp4Muxer.SubtitleTrackConfig(
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    languageIso3 = languageIso3,
                    trackName = trackName,
                ),
                samples = timedSamples,
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun extractAvcSpsPps(format: MediaFormat): Pair<ByteArray, ByteArray>? {
        val csd0 = readByteBufferSafe(format, "csd-0") ?: return null
        val csd1 = readByteBufferSafe(format, "csd-1")
        if (csd1 != null) {
            val sps = stripAnnexBStartCode(csd0)
            val pps = stripAnnexBStartCode(csd1)
            if (sps.isNotEmpty() && pps.isNotEmpty()) return sps to pps
        }
        // Some Android encoders pack both SPS + PPS separated by Annex-B start codes inside csd-0
        val nalus = splitAnnexBNalus(csd0)
        val sps = nalus.firstOrNull { (it[0].toInt() and 0x1F) == 7 }
        val pps = nalus.firstOrNull { (it[0].toInt() and 0x1F) == 8 }
        return if (sps != null && pps != null) sps to pps else null
    }

    private fun stripAnnexBStartCode(data: ByteArray): ByteArray {
        return when {
            data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() &&
                data[2] == 0.toByte() && data[3] == 1.toByte() -> data.copyOfRange(4, data.size)
            data.size >= 3 && data[0] == 0.toByte() && data[1] == 0.toByte() &&
                data[2] == 1.toByte() -> data.copyOfRange(3, data.size)
            else -> data
        }
    }

    private fun splitAnnexBNalus(data: ByteArray): List<ByteArray> {
        val starts = mutableListOf<Int>()
        val headerLengths = mutableListOf<Int>()
        var i = 0
        while (i + 2 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                    starts.add(i)
                    headerLengths.add(4)
                    i += 4
                    continue
                } else if (data[i + 2] == 1.toByte()) {
                    starts.add(i)
                    headerLengths.add(3)
                    i += 3
                    continue
                }
            }
            i++
        }
        if (starts.isEmpty()) return listOf(data)
        val out = mutableListOf<ByteArray>()
        for (idx in starts.indices) {
            val from = starts[idx] + headerLengths[idx]
            val to = if (idx + 1 < starts.size) starts[idx + 1] else data.size
            if (to > from) {
                out.add(data.copyOfRange(from, to))
            }
        }
        return out
    }

    private fun downmixToStereo(pcm: ShortArray, srcChannels: Int): ShortArray {
        val frames = pcm.size / srcChannels
        val stereo = ShortArray(frames * 2)
        for (f in 0 until frames) {
            val base = f * srcChannels
            stereo[f * 2] = pcm[base]
            stereo[f * 2 + 1] = pcm[base + 1]
        }
        return stereo
    }

    private fun readByteBufferSafe(format: MediaFormat, key: String): ByteArray? {
        if (!format.containsKey(key)) return null
        val buf = runCatching { format.getByteBuffer(key) }.getOrNull() ?: return null
        val dup = buf.duplicate()
        val bytes = ByteArray(dup.remaining())
        dup.get(bytes)
        return bytes.takeIf { it.isNotEmpty() }
    }

    private fun readLanguageSafe(format: MediaFormat): String? {
        return if (format.containsKey(MediaFormat.KEY_LANGUAGE)) {
            runCatching { format.getString(MediaFormat.KEY_LANGUAGE) }.getOrNull()
        } else {
            null
        }
    }

    private fun buildAacLcAudioSpecificConfig(sampleRate: Int, channelCount: Int): ByteArray {
        val freqIndex = when (sampleRate) {
            96_000 -> 0
            88_200 -> 1
            64_000 -> 2
            48_000 -> 3
            44_100 -> 4
            32_000 -> 5
            24_000 -> 6
            22_050 -> 7
            16_000 -> 8
            12_000 -> 9
            11_025 -> 10
            8_000 -> 11
            else -> 4
        }
        val audioObjectType = 2 // AAC-LC
        val ch = channelCount.coerceIn(1, 7)
        val b0 = ((audioObjectType shl 3) or (freqIndex shr 1)) and 0xFF
        val b1 = (((freqIndex and 0x01) shl 7) or (ch shl 3)) and 0xFF
        return byteArrayOf(b0.toByte(), b1.toByte())
    }
}
