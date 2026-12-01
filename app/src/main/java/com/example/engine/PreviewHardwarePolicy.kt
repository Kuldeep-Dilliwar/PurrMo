package com.example.engine

/**
 * Hardware-priority lifecycle mode for PurrMo's Studio preview player during active rendering.
 */
enum class PreviewDecoderMode {
    /** Normal playback: MediaPlayer & hardware video decoder active. */
    ACTIVE_PLAYBACK,

    /** Render progress modal is open: MediaPlayer & hardware decoder released for 100% render speed. */
    RELEASED_FOR_RENDER_MODAL,

    /** Render minimized in background: MediaPlayer stays released until user explicitly taps Play. */
    RELEASED_PAUSED_UNTIL_TAP,
}

/**
 * Pure policy determining when the Studio preview player must release its hardware video decoder
 * so PurrMo's optical-flow + H.264 render pipeline gets uncontested VPU, GPU, and audio resources.
 */
object PreviewHardwarePolicy {

    fun resolveMode(
        isRendering: Boolean,
        isRenderDialogMinimized: Boolean,
        userRequestedPlayDuringRender: Boolean,
    ): PreviewDecoderMode {
        if (!isRendering) return PreviewDecoderMode.ACTIVE_PLAYBACK
        if (!isRenderDialogMinimized) return PreviewDecoderMode.RELEASED_FOR_RENDER_MODAL
        return if (userRequestedPlayDuringRender) {
            PreviewDecoderMode.ACTIVE_PLAYBACK
        } else {
            PreviewDecoderMode.RELEASED_PAUSED_UNTIL_TAP
        }
    }

    fun shouldReleaseDecoder(mode: PreviewDecoderMode): Boolean =
        mode != PreviewDecoderMode.ACTIVE_PLAYBACK
}
