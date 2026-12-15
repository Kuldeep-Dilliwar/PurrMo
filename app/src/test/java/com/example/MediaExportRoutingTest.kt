package com.example

import com.example.engine.MediaExportHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaExportRoutingTest {

    @Test
    fun documentSavePickerUsedStrictlyOnAndroid7Through9() {
        assertTrue(MediaExportHelper.shouldUseDocumentSavePicker(sdkInt = 24))
        assertTrue(MediaExportHelper.shouldUseDocumentSavePicker(sdkInt = 27))
        assertTrue(MediaExportHelper.shouldUseDocumentSavePicker(sdkInt = 28))
        assertFalse(MediaExportHelper.shouldUseDocumentSavePicker(sdkInt = 29))
        assertFalse(MediaExportHelper.shouldUseDocumentSavePicker(sdkInt = 35))
        assertFalse(MediaExportHelper.shouldUseDocumentSavePicker(sdkInt = 36))
    }

    @Test
    fun buildExportFileNameSanitizesUnsafeCharactersAndAddsMp4Extension() {
        assertEquals(
            "Kitten Yarn Leap 0125x 204fps.mp4",
            MediaExportHelper.buildExportFileName("Kitten Yarn Leap 0.125x 204fps"),
        )
        assertEquals(
            "my_clip-01.mp4",
            MediaExportHelper.buildExportFileName("../my_clip-01:<>?*"),
        )
    }

    @Test
    fun buildExportFileNameUsesDeterministicFallbackWhenTitleBlank() {
        assertEquals(
            "PurrMo_1700000000000.mp4",
            MediaExportHelper.buildExportFileName("   ///...   ", fallbackEpochMs = 1700000000000L),
        )
    }
}
