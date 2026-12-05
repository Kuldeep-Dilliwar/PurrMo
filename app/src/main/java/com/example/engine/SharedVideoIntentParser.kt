package com.example.engine

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import java.io.File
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
 * Extracts and validates incoming video URIs from Android Share Sheet (`ACTION_SEND`) and
 * "Open with" (`ACTION_VIEW`) intents across all supported Android versions and OEMs.
 */
object SharedVideoIntentParser {

    private val eventIdCounter = AtomicLong(1L)

    fun extractIncomingVideo(
        intent: Intent?,
        privateAppRoots: List<String> = emptyList(),
    ): IncomingVideoRequest? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (!isSupportedIncomingAction(action)) return null

        return when (action) {
            Intent.ACTION_SEND -> {
                if (!isSupportedVideoMimeType(intent.type)) return null
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    ?: return null
                if (!isSupportedIncomingUri(uri, privateAppRoots)) return null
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
                if (!isSupportedIncomingUri(uri, privateAppRoots)) return null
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

    private fun isSupportedIncomingUri(uri: Uri, privateAppRoots: List<String>): Boolean {
        val scheme = uri.scheme
        if (!isSupportedVideoScheme(scheme)) return false
        if (scheme.equals("file", ignoreCase = true)) {
            if (!isExternalFilePathAllowed(uri.path, privateAppRoots)) return false
        }
        return true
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

    /**
     * Rejects external `file://` URIs containing null bytes, targeting virtual system filesystems
     * (`/proc`, `/sys`, `/dev`), or resolving inside PurrMo's own private app data, cache, or
     * database directories so third-party apps cannot probe internal files via `ACTION_VIEW`.
     */
    internal fun isExternalFilePathAllowed(
        filePath: String?,
        privateAppRoots: List<String>,
    ): Boolean {
        if (filePath.isNullOrBlank()) return false
        if (filePath.indexOf('\u0000') >= 0) return false

        val normalizedRaw = filePath.replace('\\', '/').trim()
        if (isBlockedSystemPath(normalizedRaw)) return false

        val canonicalTarget = runCatching { File(filePath).canonicalPath }.getOrNull() ?: return false
        if (isBlockedSystemPath(canonicalTarget)) return false
        if (privateAppRoots.isEmpty()) return true
        return privateAppRoots
            .filter { it.isNotBlank() }
            .none { root ->
                val canonicalRoot = runCatching { File(root).canonicalPath }.getOrNull() ?: return@none false
                val normalizedRoot = canonicalRoot.trimEnd(File.separatorChar)
                canonicalTarget == normalizedRoot ||
                    canonicalTarget.startsWith(normalizedRoot + File.separatorChar)
            }
    }

    private fun isBlockedSystemPath(path: String): Boolean {
        val lower = path.lowercase()
        return lower == "/proc" || lower.startsWith("/proc/") ||
            lower == "/sys" || lower.startsWith("/sys/") ||
            lower == "/dev" || lower.startsWith("/dev/")
    }
}
