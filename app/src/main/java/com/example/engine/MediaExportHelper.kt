package com.example.engine

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.R
import com.example.data.ClipRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object MediaExportHelper {

    suspend fun inspectVideo(context: Context, uri: Uri): VideoMetadata = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        var hasAudio = false
        var detectedFps = 30
        val audioTracks = mutableListOf<MediaTrackInfo>()
        val extractorSubtitleTracks = mutableListOf<MediaTrackInfo>()
        val containerMeta = inspectContainerMetadata(context, uri)

        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(500L) ?: 2000L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()?.coerceAtLeast(16) ?: 480
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()?.coerceAtLeast(16) ?: 640
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0

            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    when {
                        mime.startsWith("video/") && fmt.containsKey(MediaFormat.KEY_FRAME_RATE) -> {
                            detectedFps = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE) }
                                .getOrElse {
                                    runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toInt() }.getOrDefault(30)
                                }.coerceIn(15, 240)
                        }
                        mime.startsWith("audio/") -> {
                            hasAudio = true
                            val audioOrdinal = audioTracks.size
                            val containerAudio = containerMeta?.audioTracks?.getOrNull(audioOrdinal)
                            val extractorLang = if (fmt.containsKey(MediaFormat.KEY_LANGUAGE)) {
                                runCatching { fmt.getString(MediaFormat.KEY_LANGUAGE) }.getOrNull()
                            } else {
                                null
                            }
                            val iso3 = containerAudio?.languageIso3?.takeIf { it != "und" }
                                ?: SubtitleTrackConverter.normalizeLanguageToIso639_2(extractorLang)
                            val bcp47 = containerAudio?.languageBcp47
                            val badge = SubtitleTrackConverter.shortLanguageBadge(iso3)
                            val realName = containerAudio?.name?.trim()?.takeIf { it.isNotEmpty() }
                            val baseLabel = realName ?: SubtitleTrackConverter.displayLanguageName(
                                bcp47 ?: iso3,
                                audioOrdinal + 1,
                            )
                            val codecTag = shortCodecLabel(mime)
                            audioTracks.add(
                                MediaTrackInfo(
                                    trackIndex = i,
                                    mimeType = mime,
                                    languageIso3 = iso3,
                                    languageBadge = badge,
                                    displayLabel = if (realName != null || codecTag == null) baseLabel else "$baseLabel · $codecTag",
                                    isSubtitle = false,
                                    trackName = realName,
                                    languageBcp47 = bcp47,
                                ),
                            )
                        }
                        SubtitleTrackConverter.isSupportedTextSubtitleMime(mime) -> {
                            val rawLang = if (fmt.containsKey(MediaFormat.KEY_LANGUAGE)) {
                                runCatching { fmt.getString(MediaFormat.KEY_LANGUAGE) }.getOrNull()
                            } else {
                                null
                            }
                            val iso3 = SubtitleTrackConverter.normalizeLanguageToIso639_2(rawLang)
                            val badge = SubtitleTrackConverter.shortLanguageBadge(rawLang)
                            val langName = SubtitleTrackConverter.displayLanguageName(rawLang, extractorSubtitleTracks.size + 1)
                            val codecTag = shortCodecLabel(mime)
                            extractorSubtitleTracks.add(
                                MediaTrackInfo(
                                    trackIndex = i,
                                    mimeType = mime,
                                    languageIso3 = iso3,
                                    languageBadge = badge,
                                    displayLabel = if (codecTag != null) "$langName · $codecTag" else langName,
                                    isSubtitle = true,
                                ),
                            )
                        }
                    }
                }
            } finally {
                runCatching { extractor.release() }
            }

            // Prefer pure-Kotlin MKV/MP4 container subtitle discovery (Android MediaExtractor hides
            // MKV ASS/SSA/VTT/SRT tracks and strips MP4/MKV track names).
            val finalSubtitleTracks = if (containerMeta != null && containerMeta.textSubtitleTracks.isNotEmpty()) {
                containerMeta.textSubtitleTracks.mapIndexed { idx, ct ->
                    val mime = when (containerMeta.containerType) {
                        ContainerType.MKV -> MatroskaTrackParser.mkvCodecIdToMime(ct.codecId)
                        ContainerType.MP4 -> Mp4ContainerTrackParser.mp4FourCcToMime(ct.codecId)
                        ContainerType.UNKNOWN -> "text/plain"
                    }
                    MediaTrackInfo(
                        trackIndex = ct.containerTrackId,
                        mimeType = mime,
                        languageIso3 = ct.languageIso3,
                        languageBadge = SubtitleTrackConverter.shortLanguageBadge(ct.languageIso3),
                        displayLabel = ct.resolveDisplayTitle(idx + 1),
                        isSubtitle = true,
                        trackName = ct.name,
                        languageBcp47 = ct.languageBcp47,
                    )
                }
            } else {
                extractorSubtitleTracks
            }
            val bitmapSubCount = containerMeta?.bitmapSubtitleTracks?.size ?: 0

            // Extract 8 lightweight filmstrip thumbnails across the clip
            val thumbCount = 8
            val thumbnails = mutableListOf<Bitmap>()
            for (i in 0 until thumbCount) {
                val timeUs = ((durationMs * i) / thumbCount.coerceAtLeast(1)) * 1000L
                val raw = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            120,
                            120,
                        )
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?.let { Bitmap.createScaledBitmap(it, 96, 96, true) }
                    }
                }.getOrNull()
                if (raw != null) thumbnails.add(raw)
            }

            VideoMetadata(
                uri = uri,
                displayName = resolveDisplayName(context, uri),
                durationMs = durationMs,
                width = width,
                height = height,
                rotation = rotation,
                fps = detectedFps,
                hasAudio = hasAudio,
                audioTracks = audioTracks,
                subtitleTracks = finalSubtitleTracks,
                bitmapSubtitleCount = bitmapSubCount,
                filmstripThumbnails = thumbnails,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Resolves a readable local [File] for a `file://` video URI when applicable.
     */
    fun resolveLocalFile(context: Context, uri: Uri): File? {
        if (uri.scheme == "file" || uri.scheme == null) {
            val path = uri.path ?: return null
            return File(path).takeIf { it.exists() && it.isFile && it.canRead() }
        }
        return null
    }

    /**
     * Opens a zero-copy [RandomAccessSource] over either a local `file://` or an Android
     * `content://` URI (`ParcelFileDescriptor` + buffered `FileChannel`), copying **0 bytes** to disk.
     * Returns `null` if the provider is not directly seekable (e.g., an unseekable pipe).
     */
    fun openRandomAccessSource(context: Context, uri: Uri): RandomAccessSource? {
        val localFile = resolveLocalFile(context, uri)
        if (localFile != null) {
            return runCatching { FileRandomAccessSource(localFile) }.getOrNull()
        }
        if (uri.scheme != "content") return null

        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            ?: return null
        val fis = try {
            FileInputStream(pfd.fileDescriptor)
        } catch (_: Throwable) {
            runCatching { pfd.close() }
            return null
        }
        return try {
            val channel = fis.channel
            val size = channel.size()
            if (size < 12L) {
                runCatching { fis.close() }
                runCatching { pfd.close() }
                return null
            }
            // Verify random-access seeking works (throws IOException on pipes/sockets)
            channel.position(0L)
            BufferedChannelRandomAccessSource(
                channel = channel,
                extraCloseable = Closeable {
                    runCatching { fis.close() }
                    runCatching { pfd.close() }
                },
            )
        } catch (_: Throwable) {
            runCatching { fis.close() }
            runCatching { pfd.close() }
            null
        }
    }

    /**
     * Inspects MKV/MP4 container track names, languages, and subtitle tracks directly over the
     * source URI with **zero bytes copied**.
     */
    fun inspectContainerMetadata(context: Context, uri: Uri): ParsedContainerMetadata? {
        return openRandomAccessSource(context, uri)?.use { source ->
            ContainerTrackInspector.inspect(source)
        }
    }

    /**
     * Extracts text subtitle cues directly from an MKV or MP4 `content://` or `file://` source
     * without copying the video into app cache.
     */
    fun extractContainerSubtitleCues(
        context: Context,
        uri: Uri,
        metadata: ParsedContainerMetadata,
        windowStartUs: Long,
        windowEndUs: Long,
        isCancelled: () -> Boolean = { false },
    ): Map<Int, List<RawSubtitleCue>> {
        if (metadata.textSubtitleTracks.isEmpty()) return emptyMap()
        return openRandomAccessSource(context, uri)?.use { source ->
            ContainerTrackInspector.extractAllSubtitleCues(
                source = source,
                metadata = metadata,
                windowStartUs = windowStartUs,
                windowEndUs = windowEndUs,
                isCancelled = isCancelled,
            )
        } ?: emptyMap()
    }

    private fun shortCodecLabel(mimeType: String): String? = when (mimeType.lowercase()) {
        "audio/mp4a-latm" -> "AAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        "audio/flac" -> "FLAC"
        "audio/mpeg" -> "MP3"
        "text/3gpp-tt" -> "TX3G"
        "application/x-subrip" -> "SRT"
        "text/vtt" -> "VTT"
        "text/x-ssa", "text/x-ass" -> "ASS"
        "application/ttml+xml" -> "TTML"
        else -> null
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) {
                                val name = cursor.getString(idx)
                                if (!name.isNullOrBlank()) return name.substringBeforeLast('.')
                            }
                        }
                    }
            }
        }
        return uri.lastPathSegment?.substringBeforeLast('.')?.ifBlank { "PurrMo Clip" } ?: "PurrMo Clip"
    }

    /**
     * Prepares an imported or shared video URI for Studio with **true zero-copy streaming**
     * whenever the provider supports direct seekable reads (`PickVisualMedia`, `OpenDocument`,
     * `GetContent`, gallery/file shares).
     *
     * Falls back to a single temporary staging file ONLY for non-seekable pipes or virtual streams,
     * and immediately sweeps all unreferenced temp cache files (`0` old copies retained).
     */
    suspend fun prepareVideoForStudio(
        context: Context,
        uri: Uri,
        protectedPaths: Set<String> = emptySet(),
    ): Pair<Uri, String> = withContext(Dispatchers.IO) {
        val originalName = resolveDisplayName(context, uri)
        val queueProtected = com.example.service.RenderServiceController.referencedInputPaths()
        val hasActiveRender = com.example.service.RenderServiceController.hasActiveRender()
        val allProtected = queueProtected + protectedPaths

        if (uri.scheme == "content") {
            // Request persistable read permission when offered (e.g. OpenDocument on Android/TV/PC)
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }

        val isDirectlySeekable = if (uri.scheme == "content") {
            probeDirectSeekableReadable(context, uri)
        } else {
            true
        }

        val strategy = PurrTempCacheManager.decideImportStrategy(
            uriScheme = uri.scheme,
            isDirectDescriptorSeekable = isDirectlySeekable,
        )

        if (strategy == ImportStreamStrategy.DIRECT_ZERO_COPY) {
            // Sweep any legacy or previously staged temp imports since we stream directly with 0 copies
            PurrTempCacheManager.sweepTempCache(
                cacheDir = context.cacheDir,
                protectedPaths = allProtected,
                hasActiveRender = hasActiveRender,
                includeSampleClip = false,
            )
            return@withContext uri to originalName
        }

        // Rare fallback: unseekable external pipe/stream. Sweep old unreferenced temp imports first
        // so storage never multiplies across repeated imports.
        PurrTempCacheManager.sweepTempCache(
            cacheDir = context.cacheDir,
            protectedPaths = allProtected,
            hasActiveRender = hasActiveRender,
            includeSampleClip = false,
        )

        val stageDir = File(context.cacheDir, PurrTempCacheManager.SHARED_IMPORTS_DIR_NAME).apply { mkdirs() }
        val ext = resolveExtension(context, uri)
        val destFile = File(stageDir, "import_${System.currentTimeMillis()}.$ext")

        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: return@withContext uri to originalName

            if (destFile.length() <= 0L) {
                runCatching { destFile.delete() }
                return@withContext uri to originalName
            }

            // Retain 0 old unreferenced copies — keep only the newly staged file + protected queue inputs
            PurrTempCacheManager.sweepTempCache(
                cacheDir = context.cacheDir,
                protectedPaths = allProtected + destFile.absolutePath,
                hasActiveRender = hasActiveRender,
                includeSampleClip = false,
            )

            Uri.fromFile(destFile) to originalName
        } catch (_: Throwable) {
            runCatching { destFile.delete() }
            uri to originalName
        }
    }

    /**
     * Backward-compatible alias that delegates to zero-copy [prepareVideoForStudio].
     */
    suspend fun stageExternalVideo(context: Context, uri: Uri): Pair<Uri, String> =
        prepareVideoForStudio(context, uri)

    /**
     * Checks whether a `content://` URI can be opened as a seekable, non-empty file descriptor
     * so `MediaPlayer`, `MediaMetadataRetriever`, `MediaExtractor`, and `ContainerTrackInspector`
     * can all stream it directly with 0 bytes copied.
     */
    private fun probeDirectSeekableReadable(context: Context, uri: Uri): Boolean {
        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            ?: return false
        return try {
            FileInputStream(pfd.fileDescriptor).use { fis ->
                val channel = fis.channel
                val size = channel.size()
                if (size <= 0L) return false
                channel.position(0L)
                val probe = java.nio.ByteBuffer.allocate(16)
                val read = channel.read(probe)
                read > 0
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { pfd.close() }
        }
    }

    suspend fun inspectTempCache(
        context: Context,
        extraProtectedPaths: Set<String> = emptySet(),
    ): TempCacheSummary = withContext(Dispatchers.IO) {
        val protected = com.example.service.RenderServiceController.referencedInputPaths() + extraProtectedPaths
        val hasActiveRender = com.example.service.RenderServiceController.hasActiveRender()
        PurrTempCacheManager.inspectTempCache(
            cacheDir = context.cacheDir,
            protectedPaths = protected,
            hasActiveRender = hasActiveRender,
            includeSampleClip = true,
        )
    }

    suspend fun sweepUnusedTempCache(
        context: Context,
        extraProtectedPaths: Set<String> = emptySet(),
        includeSampleClip: Boolean = false,
    ): TempCacheSweepResult = withContext(Dispatchers.IO) {
        val protected = com.example.service.RenderServiceController.referencedInputPaths() + extraProtectedPaths
        val hasActiveRender = com.example.service.RenderServiceController.hasActiveRender()
        PurrTempCacheManager.sweepTempCache(
            cacheDir = context.cacheDir,
            protectedPaths = protected,
            hasActiveRender = hasActiveRender,
            includeSampleClip = includeSampleClip,
        )
    }

    private fun resolveExtension(context: Context, uri: Uri): String {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase()
        return when {
            mime == null -> "mp4"
            mime.contains("webm") -> "webm"
            mime.contains("3gp") -> "3gp"
            mime.contains("quicktime") || mime.contains("mov") -> "mov"
            mime.contains("matroska") || mime.contains("mkv") -> "mkv"
            else -> "mp4"
        }
    }

    suspend fun saveThumbnailForVideo(context: Context, videoFile: File, outThumbFile: File): String =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(videoFile.absolutePath)
                val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        480,
                        480,
                    )
                } else {
                    retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (frame != null) {
                    FileOutputStream(outThumbFile).use { fos ->
                        frame.compress(Bitmap.CompressFormat.JPEG, 86, fos)
                    }
                    frame.recycle()
                    return@withContext outThumbFile.absolutePath
                }
            } catch (_: Throwable) {
                // ignore thumbnail extraction errors gracefully
            } finally {
                runCatching { retriever.release() }
            }
            ""
        }

    /**
     * Returns true on Android 7–9 (API 24–28), where zero-permission MediaStore `RELATIVE_PATH`
     * is unavailable so PurrMo uses the system Save As picker (`ACTION_CREATE_DOCUMENT`).
     */
    fun shouldUseDocumentSavePicker(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        return sdkInt < Build.VERSION_CODES.Q
    }

    /**
     * Builds a sanitized `.mp4` filename shared across MediaStore (API 29+) and SAF Save As
     * (`CreateDocument`, API 24–28) clip exports.
     */
    fun buildExportFileName(
        displayTitle: String,
        fallbackEpochMs: Long = System.currentTimeMillis(),
    ): String {
        val safeTitle = displayTitle
            .replace(Regex("[^a-zA-Z0-9 _-]"), "")
            .trim()
            .ifBlank { "PurrMo_$fallbackEpochMs" }
        return "$safeTitle.mp4"
    }

    /**
     * Copies a rendered PurrMo clip directly into a user-selected `ACTION_CREATE_DOCUMENT` Uri
     * on Android 7–9 without requiring any broad storage permissions.
     */
    suspend fun copyClipToDocumentUri(
        context: Context,
        sourceFile: File,
        destinationUri: Uri,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || !sourceFile.isFile) return@withContext false
        runCatching {
            context.contentResolver.openOutputStream(destinationUri, "w")?.use { outStream ->
                FileInputStream(sourceFile).use { inStream ->
                    inStream.copyTo(outStream, bufferSize = 64 * 1024)
                }
                outStream.flush()
            } ?: return@withContext false
            true
        }.getOrDefault(false)
    }

    /**
     * Saves a rendered MP4 clip to the public Android Gallery (`Movies/PurrMo`) via MediaStore
     * without requiring broad storage permissions.
     */
    suspend fun saveToAndroidGallery(
        context: Context,
        sourceFile: File,
        displayTitle: String,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!sourceFile.exists()) return@withContext false

        val fileName = buildExportFileName(displayTitle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/PurrMo")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext false
            try {
                resolver.openOutputStream(uri)?.use { outStream ->
                    FileInputStream(sourceFile).use { inStream ->
                        inStream.copyTo(outStream)
                    }
                } ?: return@withContext false

                val doneValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                true
            } catch (_: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                false
            }
        } else {
            val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "PurrMo")
            outDir.mkdirs()
            val target = File(outDir, fileName)
            runCatching {
                sourceFile.copyTo(target, overwrite = true)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(target.absolutePath),
                    arrayOf("video/mp4"),
                    null,
                )
                true
            }.getOrDefault(false)
        }
    }

    /**
     * Launches the standard Android Share Sheet using FileProvider for zero-permission secure sharing.
     * Confines sharing strictly to PurrMo's clips directory and handles missing share targets safely.
     */
    fun shareClip(context: Context, sourceFile: File, chooserTitle: String): Boolean {
        val clipsDir = getClipsDirectory(context)
        if (!sourceFile.exists() || !sourceFile.isFile ||
            !ClipRepository.isPathConfinedToDirectory(sourceFile, clipsDir)
        ) {
            Toast.makeText(context, R.string.toast_share_failed, Toast.LENGTH_SHORT).show()
            return false
        }
        val launched = runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                sourceFile,
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
        if (!launched) {
            Toast.makeText(context, R.string.toast_share_failed, Toast.LENGTH_SHORT).show()
        }
        return launched
    }

    fun getClipsDirectory(context: Context): File {
        return File(context.filesDir, "purrmo_clips").apply { mkdirs() }
    }
}
