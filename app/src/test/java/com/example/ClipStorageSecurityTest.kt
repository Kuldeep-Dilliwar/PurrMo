package com.example

import com.example.data.ClipRepository
import com.example.engine.SharedVideoIntentParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClipStorageSecurityTest {

    @Test
    fun `isPathConfinedToDirectory allows normal files inside purrmo_clips`() {
        val clipsDir = File("/tmp/purrmo_test_app/files/purrmo_clips")
        val insideClip = File(clipsDir, "purrmo_12345.mp4")
        val insideThumb = File(clipsDir, "thumb_12345.jpg")

        assertTrue(ClipRepository.isPathConfinedToDirectory(insideClip, clipsDir))
        assertTrue(ClipRepository.isPathConfinedToDirectory(insideThumb, clipsDir))
    }

    @Test
    fun `isPathConfinedToDirectory blocks traversal sibling prefix and external paths`() {
        val clipsDir = File("/tmp/purrmo_test_app/files/purrmo_clips")
        val traversalDb = File("/tmp/purrmo_test_app/files/purrmo_clips/../../databases/purrmo_clips.db")
        val siblingPrefixTrick = File("/tmp/purrmo_test_app/files/purrmo_clips_evil/secret.mp4")
        val directoryItself = File("/tmp/purrmo_test_app/files/purrmo_clips")
        val outsidePath = File("/etc/hosts")

        assertFalse(ClipRepository.isPathConfinedToDirectory(traversalDb, clipsDir))
        assertFalse(ClipRepository.isPathConfinedToDirectory(siblingPrefixTrick, clipsDir))
        assertFalse(ClipRepository.isPathConfinedToDirectory(directoryItself, clipsDir))
        assertFalse(ClipRepository.isPathConfinedToDirectory(outsidePath, clipsDir))
    }

    @Test
    fun `sanitizeClipTitle strips control characters collapses spaces and enforces max length`() {
        val dirty = "  My\nCute\r\tCat\u0000   Jump!!  "
        assertEquals("My Cute Cat Jump!!", ClipRepository.sanitizeClipTitle(dirty))

        val huge = "A".repeat(150)
        assertEquals(ClipRepository.MAX_CLIP_TITLE_LENGTH, ClipRepository.sanitizeClipTitle(huge).length)

        assertEquals("", ClipRepository.sanitizeClipTitle("   \n\t\u0007  "))
    }

    @Test
    fun `isExternalFilePathAllowed blocks private app roots and traversal while allowing media paths`() {
        val privateRoots = listOf(
            "/data/user/0/com.aistudio.purrmo.ktnpqr",
            "/data/user/0/com.aistudio.purrmo.ktnpqr/files",
            "/data/user/0/com.aistudio.purrmo.ktnpqr/cache",
        )

        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/data/user/0/com.aistudio.purrmo.ktnpqr/databases/purrmo_clips.db",
                privateRoots,
            ),
        )
        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/data/user/0/com.aistudio.purrmo.ktnpqr/files/purrmo_clips/../shared_prefs/purrmo_prefs.xml",
                privateRoots,
            ),
        )
        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed("", privateRoots),
        )

        assertTrue(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/storage/emulated/0/DCIM/Camera/kitten_jump.mp4",
                privateRoots,
            ),
        )
        assertTrue(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/data/user/0/com.aistudio.purrmo.ktnpqr_other/video.mp4",
                privateRoots,
            ),
        )
    }

    @Test
    fun `isExternalFilePathAllowed blocks proc sys dev and null-byte bypass paths`() {
        val privateRoots = listOf(
            "/data/user/0/com.aistudio.purrmo.ktnpqr",
        )

        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/proc/self/fd/3",
                privateRoots,
            ),
        )
        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/proc/self/root/data/user/0/com.aistudio.purrmo.ktnpqr/databases/purrmo_clips.db",
                privateRoots,
            ),
        )
        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/sys/kernel/debug/something",
                privateRoots,
            ),
        )
        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/dev/zero",
                privateRoots,
            ),
        )
        assertFalse(
            SharedVideoIntentParser.isExternalFilePathAllowed(
                "/storage/emulated/0/DCIM/cat.mp4\u0000.txt",
                privateRoots,
            ),
        )
    }
}
