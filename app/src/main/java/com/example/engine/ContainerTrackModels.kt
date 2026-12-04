package com.example.engine

import java.io.File
import java.io.RandomAccessFile

enum class ContainerType {
    MKV,
    MP4,
    UNKNOWN,
}

/**
 * Container-level audio or subtitle track metadata parsed directly from MKV (EBML) or MP4 (`moov`)
 * headers — preserving real track names, BCP-47 region codes, default flags, and codec IDs that
 * Android's built-in `MediaExtractor` omits.
 */
data class ParsedContainerTrack(
    val containerTrackId: Int,
    val ordinalInKind: Int,
    val isAudio: Boolean,
    val isTextSubtitle: Boolean,
    val isBitmapSubtitle: Boolean,
    val codecId: String,
    val name: String?,
    val languageIso3: String,
    val languageBcp47: String? = null,
    val isDefault: Boolean = false,
    val isForced: Boolean = false,
    val compressionAlgo: Int = -1,
    val strippedHeaderBytes: ByteArray? = null,
) {
    /**
     * Resolves the best human-readable title to embed into MP4 (`udta/name` & `hdlr`) and display
     * in Studio, prioritizing the original container title over a generic language fallback.
     */
    fun resolveDisplayTitle(fallbackTrackNumber: Int): String {
        val cleaned = name?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned != null) return cleaned
        val langSource = languageBcp47 ?: languageIso3
        return SubtitleTrackConverter.displayLanguageName(langSource, fallbackTrackNumber)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedContainerTrack) return false
        return containerTrackId == other.containerTrackId &&
            ordinalInKind == other.ordinalInKind &&
            isAudio == other.isAudio &&
            isTextSubtitle == other.isTextSubtitle &&
            isBitmapSubtitle == other.isBitmapSubtitle &&
            codecId == other.codecId &&
            name == other.name &&
            languageIso3 == other.languageIso3 &&
            languageBcp47 == other.languageBcp47 &&
            isDefault == other.isDefault &&
            isForced == other.isForced &&
            compressionAlgo == other.compressionAlgo &&
            (strippedHeaderBytes contentEquals other.strippedHeaderBytes)
    }

    override fun hashCode(): Int {
        var result = containerTrackId
        result = 31 * result + ordinalInKind
        result = 31 * result + isAudio.hashCode()
        result = 31 * result + isTextSubtitle.hashCode()
        result = 31 * result + isBitmapSubtitle.hashCode()
        result = 31 * result + codecId.hashCode()
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + languageIso3.hashCode()
        result = 31 * result + (languageBcp47?.hashCode() ?: 0)
        result = 31 * result + isDefault.hashCode()
        result = 31 * result + isForced.hashCode()
        result = 31 * result + compressionAlgo
        result = 31 * result + (strippedHeaderBytes?.contentHashCode() ?: 0)
        return result
    }
}

data class ParsedContainerMetadata(
    val containerType: ContainerType,
    val audioTracks: List<ParsedContainerTrack> = emptyList(),
    val textSubtitleTracks: List<ParsedContainerTrack> = emptyList(),
    val bitmapSubtitleTracks: List<ParsedContainerTrack> = emptyList(),
)

/**
 * Pure-Kotlin container detector & dispatcher for Matroska (`.mkv`/`.webm`) and ISO-BMFF
 * (`.mp4`/`.mov`/`.m4v`) files. Zero Android framework dependencies for fast JVM unit testing.
 */
object ContainerTrackInspector {

    fun detectContainerType(file: File): ContainerType {
        if (!file.exists() || !file.isFile || file.length() < 12L) return ContainerType.UNKNOWN
        return runCatching {
            val header = ByteArray(12)
            RandomAccessFile(file, "r").use { raf ->
                val read = raf.read(header)
                if (read < 8) return@runCatching ContainerType.UNKNOWN
                if (header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
                    header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
                ) {
                    return@runCatching ContainerType.MKV
                }
                val boxType = String(header, 4, 4, Charsets.US_ASCII)
                if (boxType == "ftyp" || boxType == "moov" || boxType == "mdat" ||
                    boxType == "free" || boxType == "wide" || boxType == "skip"
                ) {
                    return@runCatching ContainerType.MP4
                }
                ContainerType.UNKNOWN
            }
        }.getOrDefault(ContainerType.UNKNOWN)
    }

    fun inspect(file: File): ParsedContainerMetadata? {
        return when (detectContainerType(file)) {
            ContainerType.MKV -> MatroskaTrackParser.inspect(file)
            ContainerType.MP4 -> Mp4ContainerTrackParser.inspect(file)
            ContainerType.UNKNOWN -> null
        }
    }

    fun extractAllSubtitleCues(
        file: File,
        metadata: ParsedContainerMetadata,
        windowStartUs: Long,
        windowEndUs: Long,
        isCancelled: () -> Boolean = { false },
    ): Map<Int, List<RawSubtitleCue>> {
        if (metadata.textSubtitleTracks.isEmpty()) return emptyMap()
        return when (metadata.containerType) {
            ContainerType.MKV -> MatroskaTrackParser.extractAllSubtitleCues(
                file = file,
                subtitleTracks = metadata.textSubtitleTracks,
                windowStartUs = windowStartUs,
                windowEndUs = windowEndUs,
                isCancelled = isCancelled,
            )
            ContainerType.MP4 -> Mp4ContainerTrackParser.extractAllSubtitleCues(
                file = file,
                subtitleTracks = metadata.textSubtitleTracks,
                windowStartUs = windowStartUs,
                windowEndUs = windowEndUs,
                isCancelled = isCancelled,
            )
            ContainerType.UNKNOWN -> emptyMap()
        }
    }
}
