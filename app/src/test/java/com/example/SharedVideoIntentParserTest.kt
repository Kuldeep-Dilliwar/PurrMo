package com.example

import com.example.engine.SharedVideoIntentParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedVideoIntentParserTest {

    @Test
    fun `extractIncomingVideo returns null for null intent`() {
        assertNull(SharedVideoIntentParser.extractIncomingVideo(null))
    }

    @Test
    fun `isSupportedVideoMimeType accepts video mimes and wildcard`() {
        assertTrue(SharedVideoIntentParser.isSupportedVideoMimeType("video/mp4"))
        assertTrue(SharedVideoIntentParser.isSupportedVideoMimeType("video/quicktime"))
        assertTrue(SharedVideoIntentParser.isSupportedVideoMimeType("VIDEO/WEBM"))
        assertTrue(SharedVideoIntentParser.isSupportedVideoMimeType("video/*"))
        assertTrue(SharedVideoIntentParser.isSupportedVideoMimeType("*/*"))
        assertTrue(SharedVideoIntentParser.isSupportedVideoMimeType(null))
    }

    @Test
    fun `isSupportedVideoMimeType rejects non-video mimes`() {
        assertFalse(SharedVideoIntentParser.isSupportedVideoMimeType("image/jpeg"))
        assertFalse(SharedVideoIntentParser.isSupportedVideoMimeType("text/plain"))
        assertFalse(SharedVideoIntentParser.isSupportedVideoMimeType("application/pdf"))
        assertFalse(SharedVideoIntentParser.isSupportedVideoMimeType("audio/mpeg"))
    }

    @Test
    fun `isSupportedVideoScheme allows content and file only`() {
        assertTrue(SharedVideoIntentParser.isSupportedVideoScheme("content"))
        assertTrue(SharedVideoIntentParser.isSupportedVideoScheme("file"))
        assertTrue(SharedVideoIntentParser.isSupportedVideoScheme("CONTENT"))

        assertFalse(SharedVideoIntentParser.isSupportedVideoScheme("http"))
        assertFalse(SharedVideoIntentParser.isSupportedVideoScheme("https"))
        assertFalse(SharedVideoIntentParser.isSupportedVideoScheme("javascript"))
        assertFalse(SharedVideoIntentParser.isSupportedVideoScheme(null))
        assertFalse(SharedVideoIntentParser.isSupportedVideoScheme(""))
    }

    @Test
    fun `isSupportedIncomingAction accepts SEND and VIEW and ignores sanitized MAIN`() {
        assertTrue(SharedVideoIntentParser.isSupportedIncomingAction("android.intent.action.SEND"))
        assertTrue(SharedVideoIntentParser.isSupportedIncomingAction("android.intent.action.VIEW"))
        assertFalse(SharedVideoIntentParser.isSupportedIncomingAction("android.intent.action.MAIN"))
        assertFalse(SharedVideoIntentParser.isSupportedIncomingAction(null))
    }
}
