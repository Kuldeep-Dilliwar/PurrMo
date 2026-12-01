package com.example.engine

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import java.util.concurrent.atomic.AtomicLong

enum class IncomingVideoSource {
    SHARE_SHEET,
    OPEN_WITH,
}

data class IncomingVideoRequest(
    val uri: Uri,
    val source: IncomingVideoSource,
    val eventId: Long,
)

/**
 * Extracts incoming video URIs from Android Share Sheet (`ACTION_SEND`) and
 * "Open with" (`ACTION_VIEW`) intents across all supported Android versions and OEMs.
 */
object SharedVideoIntentParser {

    private val eventIdCounter = AtomicLong(1L)

    fun extractIncomingVideo(intent: Intent?): IncomingVideoRequest? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (!isSupportedIncomingAction(action)) return null

        return when (action) {
            Intent.ACTION_SEND -> {
                if (!isSupportedVideoMimeType(intent.type)) return null
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    ?: return null
                if (!isSupportedVideoScheme(uri.scheme)) return null
                IncomingVideoRequest(
                    uri = uri,
                    source = IncomingVideoSource.SHARE_SHEET,
                    eventId = eventIdCounter.getAndIncrement(),
                )
            }

            Intent.ACTION_VIEW -> {
                val uri = intent.data
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    ?: return null
                if (!isSupportedVideoScheme(uri.scheme)) return null
                if (intent.type != null && !isSupportedVideoMimeType(intent.type)) return null
                IncomingVideoRequest(
                    uri = uri,
                    source = IncomingVideoSource.OPEN_WITH,
                    eventId = eventIdCounter.getAndIncrement(),
                )
            }

            else -> null
        }
    }

    internal fun isSupportedIncomingAction(action: String?): Boolean =
        action == Intent.ACTION_SEND || action == Intent.ACTION_VIEW

    internal fun isSupportedVideoMimeType(mimeType: String?): Boolean {
        if (mimeType.isNullOrBlank()) return true
        val normalized = mimeType.trim().lowercase()
        return normalized.startsWith("video/") || normalized == "*/*"
    }

    internal fun isSupportedVideoScheme(scheme: String?): Boolean {
        if (scheme.isNullOrBlank()) return false
        val normalized = scheme.trim().lowercase()
        return normalized == "content" || normalized == "file"
    }
}
