package com.example.engine

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.min

/**
 * Pure-Kotlin random-access byte reader abstraction supporting both local [File]s (fast JVM tests)
 * and Android `content://` [FileChannel] descriptors (true zero-copy streaming with 0 bytes copied).
 */
interface RandomAccessSource : Closeable {
    val length: Long
    val filePointer: Long
    fun seek(position: Long)
    fun read(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size): Int
    fun readFully(buffer: ByteArray)
    fun readUnsignedByte(): Int
    fun readUnsignedShort(): Int
    fun readInt(): Int
    fun readLong(): Long
    fun skipBytes(count: Int): Int
}

class FileRandomAccessSource(file: File) : RandomAccessSource {
    private val raf = RandomAccessFile(file, "r")
    override val length: Long = file.length()
    override val filePointer: Long get() = raf.filePointer
    override fun seek(position: Long) = raf.seek(position)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = raf.read(buffer, offset, length)
    override fun readFully(buffer: ByteArray) = raf.readFully(buffer)
    override fun readUnsignedByte(): Int = raf.readUnsignedByte()
    override fun readUnsignedShort(): Int = raf.readUnsignedShort()
    override fun readInt(): Int = raf.readInt()
    override fun readLong(): Long = raf.readLong()
    override fun skipBytes(count: Int): Int = raf.skipBytes(count)
    override fun close() = raf.close()
}

/**
 * Fast 32 KB buffered random-access reader over a [FileChannel]. Keeps small MP4/MKV header reads
 * in RAM (avoiding per-byte FUSE/Binder syscalls on Android `content://` FDs) while allowing O(1)
 * seeks across multi-gigabyte videos with zero disk copies.
 */
class BufferedChannelRandomAccessSource(
    private val channel: FileChannel,
    private val extraCloseable: Closeable? = null,
    bufferSize: Int = 32 * 1024,
) : RandomAccessSource {
    override val length: Long = channel.size()
    private val buf = ByteArray(bufferSize.coerceAtLeast(1024))
    private var bufStartPos: Long = 0L
    private var bufLen: Int = 0
    private var pos: Long = 0L

    override val filePointer: Long get() = pos

    override fun seek(position: Long) {
        pos = position.coerceIn(0L, length)
    }

    private fun ensureAvailable(minBytes: Int): Boolean {
        if (pos >= length) return false
        val inBufOffset = pos - bufStartPos
        if (inBufOffset >= 0L && inBufOffset + minBytes <= bufLen) return true
        channel.position(pos)
        bufStartPos = pos
        val bb = ByteBuffer.wrap(buf)
        var total = 0
        while (total < buf.size) {
            val n = channel.read(bb)
            if (n <= 0) break
            total += n
            if (total >= minBytes) break
        }
        bufLen = total
        return bufLen >= minBytes
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        if (pos >= this.length) return -1
        var copied = 0
        while (copied < length && pos < this.length) {
            if (!ensureAvailable(1)) break
            val idx = (pos - bufStartPos).toInt()
            val avail = bufLen - idx
            val toCopy = min(avail, length - copied)
            System.arraycopy(buf, idx, buffer, offset + copied, toCopy)
            pos += toCopy
            copied += toCopy
        }
        return if (copied == 0) -1 else copied
    }

    override fun readFully(buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val n = read(buffer, offset, buffer.size - offset)
            if (n < 0) throw EOFException("Unexpected EOF at $pos / $length")
            offset += n
        }
    }

    override fun readUnsignedByte(): Int {
        if (!ensureAvailable(1)) throw EOFException("Unexpected EOF at $pos / $length")
        val idx = (pos - bufStartPos).toInt()
        pos++
        return buf[idx].toInt() and 0xFF
    }

    override fun readUnsignedShort(): Int {
        val b0 = readUnsignedByte()
        val b1 = readUnsignedByte()
        return (b0 shl 8) or b1
    }

    override fun readInt(): Int {
        val b0 = readUnsignedByte()
        val b1 = readUnsignedByte()
        val b2 = readUnsignedByte()
        val b3 = readUnsignedByte()
        return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
    }

    override fun readLong(): Long {
        val hi = readInt().toLong()
        val lo = readInt().toLong() and 0xFFFFFFFFL
        return (hi shl 32) or lo
    }

    override fun skipBytes(count: Int): Int {
        if (count <= 0) return 0
        val before = pos
        pos = (pos + count.toLong()).coerceAtMost(length)
        return (pos - before).toInt()
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { extraCloseable?.close() }
    }
}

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
            FileRandomAccessSource(file).use { source ->
                detectContainerType(source)
            }
        }.getOrDefault(ContainerType.UNKNOWN)
    }

    fun detectContainerType(source: RandomAccessSource): ContainerType {
        if (source.length < 12L) return ContainerType.UNKNOWN
        return runCatching {
            val header = ByteArray(12)
            source.seek(0L)
            val read = source.read(header, 0, header.size)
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
        }.getOrDefault(ContainerType.UNKNOWN)
    }

    fun inspect(file: File): ParsedContainerMetadata? {
        if (!file.exists() || !file.isFile || file.length() < 12L) return null
        return runCatching {
            FileRandomAccessSource(file).use { source ->
                inspect(source)
            }
        }.getOrNull()
    }

    fun inspect(source: RandomAccessSource): ParsedContainerMetadata? {
        return when (detectContainerType(source)) {
            ContainerType.MKV -> MatroskaTrackParser.inspect(source)
            ContainerType.MP4 -> Mp4ContainerTrackParser.inspect(source)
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
        return runCatching {
            FileRandomAccessSource(file).use { source ->
                extractAllSubtitleCues(
                    source = source,
                    metadata = metadata,
                    windowStartUs = windowStartUs,
                    windowEndUs = windowEndUs,
                    isCancelled = isCancelled,
                )
            }
        }.getOrDefault(emptyMap())
    }

    fun extractAllSubtitleCues(
        source: RandomAccessSource,
        metadata: ParsedContainerMetadata,
        windowStartUs: Long,
        windowEndUs: Long,
        isCancelled: () -> Boolean = { false },
    ): Map<Int, List<RawSubtitleCue>> {
        if (metadata.textSubtitleTracks.isEmpty()) return emptyMap()
        return when (metadata.containerType) {
            ContainerType.MKV -> MatroskaTrackParser.extractAllSubtitleCues(
                source = source,
                subtitleTracks = metadata.textSubtitleTracks,
                windowStartUs = windowStartUs,
                windowEndUs = windowEndUs,
                isCancelled = isCancelled,
            )
            ContainerType.MP4 -> Mp4ContainerTrackParser.extractAllSubtitleCues(
                source = source,
                subtitleTracks = metadata.textSubtitleTracks,
                windowStartUs = windowStartUs,
                windowEndUs = windowEndUs,
                isCancelled = isCancelled,
            )
            ContainerType.UNKNOWN -> emptyMap()
        }
    }
}
