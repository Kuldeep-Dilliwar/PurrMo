package com.example

import com.example.engine.BufferedChannelRandomAccessSource
import com.example.engine.ContainerTrackInspector
import com.example.engine.ContainerType
import com.example.engine.ImportStreamStrategy
import com.example.engine.PurrTempCacheManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files

class PurrTempCacheAndZeroCopyTest {

    @Test
    fun decideImportStrategy_usesZeroCopyForSeekableContentAndLocalFiles() {
        assertEquals(
            ImportStreamStrategy.DIRECT_ZERO_COPY,
            PurrTempCacheManager.decideImportStrategy(
                uriScheme = "content",
                isDirectDescriptorSeekable = true,
            ),
        )
        assertEquals(
            ImportStreamStrategy.DIRECT_ZERO_COPY,
            PurrTempCacheManager.decideImportStrategy(
                uriScheme = "file",
                isDirectDescriptorSeekable = false,
            ),
        )
        assertEquals(
            ImportStreamStrategy.DIRECT_ZERO_COPY,
            PurrTempCacheManager.decideImportStrategy(
                uriScheme = null,
                isDirectDescriptorSeekable = false,
            ),
        )
        assertEquals(
            ImportStreamStrategy.STAGE_TO_TEMP_CACHE,
            PurrTempCacheManager.decideImportStrategy(
                uriScheme = "content",
                isDirectDescriptorSeekable = false,
            ),
        )
    }

    @Test
    fun sweepTempCache_deletesAllLegacySharedImportsWithZeroRetention() {
        val root = Files.createTempDirectory("purrmo_cache_test").toFile()
        try {
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val importsDir = File(cacheDir, PurrTempCacheManager.SHARED_IMPORTS_DIR_NAME).apply { mkdirs() }
            val permanentClipsDir = File(root, "files/purrmo_clips").apply { mkdirs() }

            // Simulate 4 repeated large imports (the v1.0.4 bug!)
            val files = (1..4).map { idx ->
                File(importsDir, "import_$idx.mp4").apply { writeBytes(ByteArray(4096) { idx.toByte() }) }
            }
            val orphanedScratch = File(cacheDir, "purrmo_vid_123456.mp4").apply {
                writeBytes(ByteArray(2048))
            }
            val permanentClip = File(permanentClipsDir, "purrmo_final_clip.mp4").apply {
                writeBytes(ByteArray(8192))
            }

            val before = PurrTempCacheManager.inspectTempCache(cacheDir)
            assertEquals(4 * 4096L + 2048L, before.totalBytes)
            assertEquals(5, before.reclaimableFileCount)

            val sweep = PurrTempCacheManager.sweepTempCache(
                cacheDir = cacheDir,
                protectedPaths = emptySet(),
                hasActiveRender = false,
                includeSampleClip = false,
            )

            assertEquals(5, sweep.deletedFileCount)
            assertEquals(4 * 4096L + 2048L, sweep.freedBytes)
            assertEquals(0L, sweep.remainingBytes)
            files.forEach { assertFalse(it.exists()) }
            assertFalse(orphanedScratch.exists())
            // Permanent rendered clips in filesDir are strictly untouched
            assertTrue(permanentClip.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sweepTempCache_protectsActiveStudioQueuedInputsAndActiveRenderScratch() {
        val cacheDir = Files.createTempDirectory("purrmo_cache_protect").toFile()
        try {
            val importsDir = File(cacheDir, PurrTempCacheManager.SHARED_IMPORTS_DIR_NAME).apply { mkdirs() }
            val activeStudioFile = File(importsDir, "import_studio.mp4").apply { writeBytes(ByteArray(3000)) }
            val queuedJobFile = File(importsDir, "import_queued.mp4").apply { writeBytes(ByteArray(5000)) }
            val staleFile = File(importsDir, "import_old.mp4").apply { writeBytes(ByteArray(7000)) }
            val activeRenderScratch = File(cacheDir, "purrmo_vid_999.mp4").apply { writeBytes(ByteArray(4000)) }
            val sampleClip = File(cacheDir, PurrTempCacheManager.SAMPLE_CLIP_FILE_NAME).apply {
                writeBytes(ByteArray(1500))
            }

            val protected = setOf(activeStudioFile.absolutePath, queuedJobFile.absolutePath)

            val summary = PurrTempCacheManager.inspectTempCache(
                cacheDir = cacheDir,
                protectedPaths = protected,
                hasActiveRender = true,
                includeSampleClip = true,
            )
            assertEquals(3000L + 5000L + 4000L, summary.protectedBytes)
            assertEquals(7000L + 1500L, summary.reclaimableBytes)

            // Automatic sweep (includeSampleClip = false) deletes ONLY staleFile
            val autoSweep = PurrTempCacheManager.sweepTempCache(
                cacheDir = cacheDir,
                protectedPaths = protected,
                hasActiveRender = true,
                includeSampleClip = false,
            )
            assertEquals(1, autoSweep.deletedFileCount)
            assertEquals(7000L, autoSweep.freedBytes)
            assertFalse(staleFile.exists())
            assertTrue(activeStudioFile.exists())
            assertTrue(queuedJobFile.exists())
            assertTrue(activeRenderScratch.exists())
            assertTrue(sampleClip.exists())

            // Manual Clear Temp Cache (includeSampleClip = true) reclaims sample clip too,
            // while still protecting active render scratch & queued/studio inputs
            val manualSweep = PurrTempCacheManager.sweepTempCache(
                cacheDir = cacheDir,
                protectedPaths = protected,
                hasActiveRender = true,
                includeSampleClip = true,
            )
            assertEquals(1, manualSweep.deletedFileCount)
            assertEquals(1500L, manualSweep.freedBytes)
            assertFalse(sampleClip.exists())
            assertTrue(activeStudioFile.exists())
            assertTrue(queuedJobFile.exists())
            assertTrue(activeRenderScratch.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun formatStorageSize_formatsZeroBytesKbMbAndGbCleanly() {
        assertEquals("0 MB", PurrTempCacheManager.formatStorageSize(0L))
        assertEquals("512 B", PurrTempCacheManager.formatStorageSize(512L))
        assertEquals("1.5 KB", PurrTempCacheManager.formatStorageSize(1536L))
        assertEquals("42.5 MB", PurrTempCacheManager.formatStorageSize((42.5 * 1024 * 1024).toLong()))
        assertEquals("2.50 GB", PurrTempCacheManager.formatStorageSize((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun bufferedChannelRandomAccessSource_detectsMkvAndMp4HeadersZeroCopy() {
        val dir = Files.createTempDirectory("purrmo_channel_test").toFile()
        try {
            val mkvFile = File(dir, "sample.mkv").apply {
                writeBytes(
                    byteArrayOf(
                        0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(),
                        0x9F.toByte(), 0x42, 0x86.toByte(), 0x81.toByte(),
                        0x01, 0x42, 0xF7.toByte(), 0x81.toByte(),
                    ),
                )
            }
            val mp4File = File(dir, "sample.mp4").apply {
                writeBytes(
                    byteArrayOf(
                        0x00, 0x00, 0x00, 0x14,
                        'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                        'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                        0x00, 0x00, 0x02, 0x00,
                        'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
                    ),
                )
            }

            FileInputStream(mkvFile).use { fis ->
                BufferedChannelRandomAccessSource(fis.channel).use { source ->
                    assertEquals(ContainerType.MKV, ContainerTrackInspector.detectContainerType(source))
                    source.seek(0L)
                    assertEquals(0x1A45DFA3, source.readInt())
                }
            }
            FileInputStream(mp4File).use { fis ->
                BufferedChannelRandomAccessSource(fis.channel).use { source ->
                    assertEquals(ContainerType.MP4, ContainerTrackInspector.detectContainerType(source))
                    source.seek(4L)
                    val fourCc = ByteArray(4)
                    source.readFully(fourCc)
                    assertEquals("ftyp", String(fourCc, Charsets.US_ASCII))
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
