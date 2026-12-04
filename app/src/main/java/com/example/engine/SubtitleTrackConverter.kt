package com.example.engine

import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Raw subtitle cue extracted from a container track prior to trimming, speed-scaling, and `tx3g`
 * encoding.
 */
data class RawSubtitleCue(
    val startTimeUs: Long,
    val endTimeUs: Long?,
    val text: String,
)

/**
 * Single 3GPP Timed Text (`tx3g`) sample ready for ISO-BMFF MP4 muxing.
 * Empty cues (`payload = [0x00, 0x00]`) explicitly clear the previous caption at [startTimeUs].
 */
data class TimedTx3gSample(
    val startTimeUs: Long,
    val durationUs: Long,
    val payload: ByteArray,
    val plainText: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TimedTx3gSample) return false
        return startTimeUs == other.startTimeUs &&
            durationUs == other.durationUs &&
            payload.contentEquals(other.payload) &&
            plainText == other.plainText
    }

    override fun hashCode(): Int {
        var result = startTimeUs.hashCode()
        result = 31 * result + durationUs.hashCode()
        result = 31 * result + payload.contentHashCode()
        result = 31 * result + plainText.hashCode()
        return result
    }
}

/**
 * Pure Kotlin subtitle normalizer, time-scaler, and ISO 639-2 language packer for MP4 `tx3g`
 * soft subtitle preservation.
 */
object SubtitleTrackConverter {

    private const val DEFAULT_FALLBACK_CUE_DURATION_US = 3_500_000L
    private const val MIN_CUE_DURATION_US = 100_000L

    private val SUPPORTED_TEXT_SUBTITLE_MIMES = setOf(
        "text/3gpp-tt",
        "application/x-subrip",
        "text/vtt",
        "text/x-ssa",
        "text/x-ass",
        "application/ttml+xml",
        "text/plain",
    )

    private val ISO_639_1_TO_2 = mapOf(
        "ar" to "ara",
        "bg" to "bul",
        "bn" to "ben",
        "ca" to "cat",
        "cs" to "ces",
        "da" to "dan",
        "de" to "deu",
        "el" to "ell",
        "en" to "eng",
        "es" to "spa",
        "et" to "est",
        "eu" to "eus",
        "fa" to "fas",
        "fi" to "fin",
        "fr" to "fra",
        "gl" to "glg",
        "he" to "heb",
        "hi" to "hin",
        "hr" to "hrv",
        "hu" to "hun",
        "id" to "ind",
        "is" to "isl",
        "it" to "ita",
        "ja" to "jpn",
        "kn" to "kan",
        "ko" to "kor",
        "lt" to "lit",
        "lv" to "lav",
        "ml" to "mal",
        "mr" to "mar",
        "ms" to "msa",
        "nb" to "nob",
        "nl" to "nld",
        "no" to "nor",
        "pa" to "pan",
        "pl" to "pol",
        "pt" to "por",
        "ro" to "ron",
        "ru" to "rus",
        "sk" to "slk",
        "sl" to "slv",
        "sr" to "srp",
        "sv" to "swe",
        "ta" to "tam",
        "te" to "tel",
        "th" to "tha",
        "tl" to "fil",
        "tr" to "tur",
        "uk" to "ukr",
        "ur" to "urd",
        "vi" to "vie",
        "zh" to "zho",
    )

    private val ISO_639_2_DISPLAY_NAMES = mapOf(
        "ara" to "Arabic",
        "baq" to "Basque",
        "ben" to "Bengali",
        "bul" to "Bulgarian",
        "cat" to "Catalan",
        "ces" to "Czech",
        "cze" to "Czech",
        "dan" to "Danish",
        "deu" to "German",
        "dut" to "Dutch",
        "ell" to "Greek",
        "eng" to "English",
        "est" to "Estonian",
        "eus" to "Basque",
        "spa" to "Spanish",
        "fas" to "Persian",
        "per" to "Persian",
        "fil" to "Filipino",
        "fin" to "Finnish",
        "fra" to "French",
        "fre" to "French",
        "ger" to "German",
        "glg" to "Galician",
        "gre" to "Greek",
        "heb" to "Hebrew",
        "hin" to "Hindi",
        "hrv" to "Croatian",
        "hun" to "Hungarian",
        "ice" to "Icelandic",
        "ind" to "Indonesian",
        "isl" to "Icelandic",
        "ita" to "Italian",
        "jpn" to "Japanese",
        "kan" to "Kannada",
        "kor" to "Korean",
        "lav" to "Latvian",
        "lit" to "Lithuanian",
        "mal" to "Malayalam",
        "mar" to "Marathi",
        "may" to "Malay",
        "msa" to "Malay",
        "nld" to "Dutch",
        "nob" to "Norwegian",
        "nor" to "Norwegian",
        "pan" to "Punjabi",
        "pol" to "Polish",
        "por" to "Portuguese",
        "ron" to "Romanian",
        "rum" to "Romanian",
        "rus" to "Russian",
        "slk" to "Slovak",
        "slo" to "Slovak",
        "slv" to "Slovenian",
        "srp" to "Serbian",
        "swe" to "Swedish",
        "tam" to "Tamil",
        "tel" to "Telugu",
        "tha" to "Thai",
        "tur" to "Turkish",
        "ukr" to "Ukrainian",
        "urd" to "Urdu",
        "vie" to "Vietnamese",
        "zho" to "Chinese",
        "chi" to "Chinese",
    )

    private val ASS_OVERRIDE_REGEX = Regex("\\{[^}]*\\}")
    private val HTML_XML_TAG_REGEX = Regex("<[^>]+>")

    fun isSupportedTextSubtitleMime(mime: String?): Boolean {
        if (mime.isNullOrBlank()) return false
        val lower = mime.lowercase(Locale.US)
        return lower in SUPPORTED_TEXT_SUBTITLE_MIMES || lower.startsWith("text/")
    }

    /**
     * Normalizes a BCP-47, ISO 639-1 (`en`, `ja`, `en-US`), or ISO 639-2 (`eng`, `jpn`) tag
     * into a 3-letter lowercase ISO 639-2 code for MP4 `mdhd` boxes (fallback: `"und"`).
     */
    fun normalizeLanguageToIso639_2(raw: String?): String {
        if (raw.isNullOrBlank()) return "und"
        val primary = raw.trim()
            .lowercase(Locale.US)
            .substringBefore('-')
            .substringBefore('_')
        if (primary.length == 2 && primary.all { it in 'a'..'z' }) {
            return ISO_639_1_TO_2[primary] ?: "und"
        }
        if (primary.length == 3 && primary.all { it in 'a'..'z' }) {
            return primary
        }
        return "und"
    }

    /**
     * Returns a short uppercase badge code (`ENG`, `JPN`, `HIN`) or `null` when undetermined.
     */
    fun shortLanguageBadge(raw: String?): String? {
        val iso3 = normalizeLanguageToIso639_2(raw)
        return if (iso3 == "und") null else iso3.uppercase(Locale.US)
    }

    /**
     * Returns a friendly human-readable track language name (e.g. `"Japanese"`, `"English"`).
     */
    fun displayLanguageName(raw: String?, fallbackTrackNumber: Int): String {
        val iso3 = normalizeLanguageToIso639_2(raw)
        if (iso3 == "und") return "Track $fallbackTrackNumber"
        return ISO_639_2_DISPLAY_NAMES[iso3] ?: iso3.uppercase(Locale.US)
    }

    /**
     * Packs a 3-letter ISO 639-2 language code into the standard 16-bit ISO-BMFF `mdhd` field
     * (three 5-bit unsigned differences from `0x60`).
     */
    fun packIso639Language(iso3: String): Int {
        val norm = normalizeLanguageToIso639_2(iso3)
        val c0 = (norm[0].code - 0x60) and 0x1F
        val c1 = (norm[1].code - 0x60) and 0x1F
        val c2 = (norm[2].code - 0x60) and 0x1F
        return (c0 shl 10) or (c1 shl 5) or c2
    }

    /**
     * Extracts clean UTF-8 caption text from an extracted container subtitle packet across
     * `text/3gpp-tt` (`tx3g`), `text/x-ssa` / ASS, `application/x-subrip` (SRT), `text/vtt`,
     * and `application/ttml+xml`.
     */
    fun extractCleanText(mimeType: String, payload: ByteArray): String {
        if (payload.isEmpty()) return ""
        val lowerMime = mimeType.lowercase(Locale.US)
        val rawText = when (lowerMime) {
            "text/3gpp-tt" -> decodeTx3gPayload(payload)
            "text/vtt" -> decodeMp4WvttOrPlainUtf8(payload)
            else -> String(payload, StandardCharsets.UTF_8)
        }
        if (rawText.isBlank()) return ""

        val stripped = when {
            lowerMime == "text/x-ssa" || lowerMime == "text/x-ass" -> cleanAssDialogue(rawText)
            lowerMime == "application/x-subrip" || lowerMime == "text/vtt" || lowerMime == "application/ttml+xml" ->
                cleanMarkupText(rawText)
            else -> rawText.replace("\r\n", "\n").replace("\r", "\n")
        }
        return stripped.trim()
    }

    /**
     * Encodes plain UTF-8 text into a 3GPP TS 26.245 `tx3g` timed-text sample payload
     * (`uint16` big-endian byte length + UTF-8 bytes; empty string -> `[0x00, 0x00]`).
     */
    fun encodeTx3gSample(text: String): ByteArray {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return byteArrayOf(0, 0)
        }
        val utf8 = trimmed.toByteArray(StandardCharsets.UTF_8)
        val clampedLen = utf8.size.coerceAtMost(0xFFFF)
        val out = ByteArray(2 + clampedLen)
        out[0] = ((clampedLen shr 8) and 0xFF).toByte()
        out[1] = (clampedLen and 0xFF).toByte()
        System.arraycopy(utf8, 0, out, 2, clampedLen)
        return out
    }

    /**
     * Trims, shifts against [videoOriginPtsUs], speed-scales by `1 / speedFactor`, and compiles
     * raw cues into a monotonic, gap-free sequence of `tx3g` samples (with explicit empty clear
     * cues so captions vanish at the exact scaled end time).
     *
     * When [keepTrackWhenQuiet] is true and no dialogue falls inside the trimmed window, emits a
     * single silent `[0x00, 0x00]` sample spanning [actualVideoDurationUs] so the subtitle track
     * remains selectable in VLC and MX Player.
     */
    fun buildTimedTx3gSamples(
        rawCues: List<RawSubtitleCue>,
        videoOriginPtsUs: Long,
        videoEndPtsUs: Long,
        actualVideoDurationUs: Long,
        speedFactor: Float,
        keepTrackWhenQuiet: Boolean = false,
    ): List<TimedTx3gSample> {
        if (actualVideoDurationUs <= 0L) return emptyList()
        if (rawCues.isEmpty()) {
            return if (keepTrackWhenQuiet) silentPlaceholderSample(actualVideoDurationUs) else emptyList()
        }
        val safeSpeed = speedFactor.coerceIn(0.05f, 4.0f).toDouble()
        val safeOrigin = videoOriginPtsUs.coerceAtLeast(0L)
        val safeEnd = videoEndPtsUs.coerceAtLeast(safeOrigin + 1_000L)

        // 1. Sort cues by source start time and resolve missing end times cleanly
        val sorted = rawCues.sortedBy { it.startTimeUs }
        data class ScaledCue(val startUs: Long, val endUs: Long, val text: String)

        val scaled = mutableListOf<ScaledCue>()
        for (i in sorted.indices) {
            val cue = sorted[i]
            val clean = cue.text.trim()
            if (clean.isEmpty()) continue

            val nextStart = sorted.getOrNull(i + 1)?.startTimeUs
            val inferredEnd = cue.endTimeUs?.takeIf { it > cue.startTimeUs }
                ?: if (nextStart != null && nextStart > cue.startTimeUs) {
                    minOf(nextStart, cue.startTimeUs + DEFAULT_FALLBACK_CUE_DURATION_US)
                } else {
                    cue.startTimeUs + DEFAULT_FALLBACK_CUE_DURATION_US
                }

            // Skip cues completely outside the trimmed video window
            if (inferredEnd <= safeOrigin || cue.startTimeUs >= safeEnd) continue

            val clippedStart = cue.startTimeUs.coerceAtLeast(safeOrigin)
            val clippedEnd = inferredEnd.coerceAtMost(safeEnd)
            val newStartUs = (((clippedStart - safeOrigin).toDouble()) / safeSpeed)
                .roundToLong()
                .coerceIn(0L, actualVideoDurationUs)
            val newEndUs = (((clippedEnd - safeOrigin).toDouble()) / safeSpeed)
                .roundToLong()
                .coerceIn(newStartUs, actualVideoDurationUs)

            if (newEndUs - newStartUs < 20_000L) continue
            scaled.add(ScaledCue(newStartUs, newEndUs, clean))
        }

        if (scaled.isEmpty()) {
            return if (keepTrackWhenQuiet) silentPlaceholderSample(actualVideoDurationUs) else emptyList()
        }

        // 2. Resolve any overlaps monotonically (if cue B starts before cue A ends, trim A cleanly)
        val nonOverlapping = mutableListOf<ScaledCue>()
        for (cue in scaled) {
            if (nonOverlapping.isNotEmpty()) {
                val prev = nonOverlapping.last()
                if (cue.startUs < prev.endUs) {
                    val trimmedPrevEnd = cue.startUs
                    if (trimmedPrevEnd - prev.startUs >= 20_000L) {
                        nonOverlapping[nonOverlapping.lastIndex] = prev.copy(endUs = trimmedPrevEnd)
                    } else {
                        nonOverlapping.removeAt(nonOverlapping.lastIndex)
                    }
                }
            }
            nonOverlapping.add(cue)
        }
        if (nonOverlapping.isEmpty()) {
            return if (keepTrackWhenQuiet) silentPlaceholderSample(actualVideoDurationUs) else emptyList()
        }

        // 3. Emit gap-free timeline of tx3g samples + explicit [0x00, 0x00] clear cues
        val emptyPayload = byteArrayOf(0, 0)
        val out = mutableListOf<TimedTx3gSample>()
        var cursorUs = 0L

        for (cue in nonOverlapping) {
            if (cue.startUs > cursorUs) {
                out.add(
                    TimedTx3gSample(
                        startTimeUs = cursorUs,
                        durationUs = (cue.startUs - cursorUs).coerceAtLeast(1_000L),
                        payload = emptyPayload,
                        plainText = "",
                    ),
                )
            }
            val cueDur = (cue.endUs - cue.startUs).coerceAtLeast(MIN_CUE_DURATION_US.coerceAtMost(actualVideoDurationUs - cue.startUs).coerceAtLeast(1_000L))
            out.add(
                TimedTx3gSample(
                    startTimeUs = cue.startUs,
                    durationUs = cueDur,
                    payload = encodeTx3gSample(cue.text),
                    plainText = cue.text,
                ),
            )
            cursorUs = cue.startUs + cueDur
        }

        if (cursorUs < actualVideoDurationUs) {
            out.add(
                TimedTx3gSample(
                    startTimeUs = cursorUs,
                    durationUs = (actualVideoDurationUs - cursorUs).coerceAtLeast(1_000L),
                    payload = emptyPayload,
                    plainText = "",
                ),
            )
        }

        return out
    }

    private fun silentPlaceholderSample(durationUs: Long): List<TimedTx3gSample> = listOf(
        TimedTx3gSample(
            startTimeUs = 0L,
            durationUs = durationUs.coerceAtLeast(1_000L),
            payload = byteArrayOf(0, 0),
            plainText = "",
        ),
    )

    /**
     * Unwraps ISO/IEC 14496-30 MP4 `wvtt` cue boxes (`vttc` -> `payl` UTF-8 text; `vtte` empty)
     * when present, otherwise treats the payload as plain UTF-8 WebVTT text (e.g. from MKV).
     */
    private fun decodeMp4WvttOrPlainUtf8(payload: ByteArray): String {
        if (payload.size >= 8) {
            val topType = String(payload, 4, 4, StandardCharsets.US_ASCII)
            if (topType == "vtte") return ""
            if (topType == "vttc") {
                val cues = mutableListOf<String>()
                var pos = 0
                while (pos + 8 <= payload.size) {
                    val boxSize = readBeInt(payload, pos)
                    if (boxSize < 8 || pos + boxSize > payload.size) break
                    val boxType = String(payload, pos + 4, 4, StandardCharsets.US_ASCII)
                    if (boxType == "vttc") {
                        var inner = pos + 8
                        val boxEnd = pos + boxSize
                        while (inner + 8 <= boxEnd) {
                            val childSize = readBeInt(payload, inner)
                            if (childSize < 8 || inner + childSize > boxEnd) break
                            val childType = String(payload, inner + 4, 4, StandardCharsets.US_ASCII)
                            if (childType == "payl" && childSize > 8) {
                                val text = String(payload, inner + 8, childSize - 8, StandardCharsets.UTF_8).trim()
                                if (text.isNotEmpty()) cues.add(text)
                            }
                            inner += childSize
                        }
                    }
                    pos += boxSize
                }
                return cues.joinToString("\n")
            }
        }
        return String(payload, StandardCharsets.UTF_8)
    }

    private fun readBeInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun decodeTx3gPayload(payload: ByteArray): String {
        if (payload.size < 2) return ""
        val declaredLen = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
        if (declaredLen == 0) return ""
        val avail = (payload.size - 2).coerceAtLeast(0)
        val len = declaredLen.coerceAtMost(avail)
        if (len <= 0) return ""
        return String(payload, 2, len, StandardCharsets.UTF_8)
    }

    private fun cleanAssDialogue(raw: String): String {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
        // Matroska ASS/SSA packets encode 8 comma-separated header fields before the dialogue text:
        // ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text
        // Classic Dialogue: lines have 9 comma-separated fields before Text.
        val body = when {
            normalized.startsWith("Dialogue:", ignoreCase = true) ->
                stripLeadingCommaFields(normalized.substringAfter(':'), fieldsToSkip = 9)
            normalized.count { it == ',' } >= 8 ->
                stripLeadingCommaFields(normalized, fieldsToSkip = 8)
            else -> normalized
        }
        return unescapeEntities(
            body
                .replace(ASS_OVERRIDE_REGEX, "")
                .replace("\\N", "\n")
                .replace("\\n", "\n")
                .replace("\\h", " "),
        ).trim()
    }

    private fun stripLeadingCommaFields(input: String, fieldsToSkip: Int): String {
        var idx = 0
        var commas = 0
        while (idx < input.length && commas < fieldsToSkip) {
            if (input[idx] == ',') commas++
            idx++
        }
        return if (commas == fieldsToSkip && idx <= input.length) {
            input.substring(idx)
        } else {
            input
        }
    }

    private fun cleanMarkupText(raw: String): String {
        return unescapeEntities(
            raw
                .replace("\r\n", "\n")
                .replace("\r", "\n")
                .replace(HTML_XML_TAG_REGEX, ""),
        ).trim()
    }

    private fun unescapeEntities(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }
}
