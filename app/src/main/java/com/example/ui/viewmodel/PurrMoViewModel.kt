package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ClipRepository
import com.example.data.SlowMoClipEntity
import com.example.engine.DeviceHardwareInspector
import com.example.engine.DeviceHardwareProfile
import com.example.engine.GpuThermalMode
import com.example.engine.MediaExportHelper
import com.example.engine.OutputQualityPreset
import com.example.engine.OutputResolutionHelper
import com.example.engine.RenderEngineMode
import com.example.engine.RenderProgress
import com.example.engine.SampleCatClipGenerator
import com.example.engine.SmoothnessPreset
import com.example.engine.SpeedPreset
import com.example.engine.TargetFpsPreset
import com.example.engine.VideoMetadata
import com.example.service.RenderJobRequest
import com.example.service.RenderQueueSnapshot
import com.example.service.RenderServiceController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class PreviewMode {
    ORIGINAL,
    PURRMO,
}

sealed interface RenderState {
    data object Idle : RenderState
    data class Rendering(val progress: RenderProgress) : RenderState
    data class Completed(
        val clip: SlowMoClipEntity,
        val requestedFps: Int = clip.fps,
        val renderElapsedMs: Long = 0L,
        val averageRenderFps: Float = 0f,
        val wasAudioDropped: Boolean = false,
    ) : RenderState {
        val wasFpsHardwareCapped: Boolean
            get() = requestedFps > clip.fps
    }
    data class Error(val message: String) : RenderState
}

data class StudioUiState(
    val sourceVideo: VideoMetadata? = null,
    val isLoadingVideo: Boolean = false,
    val isGeneratingSample: Boolean = false,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val trimCommitVersion: Long = 0L,
    val speedPreset: SpeedPreset = SpeedPreset.QUARTER,
    val targetFpsPreset: TargetFpsPreset = TargetFpsPreset.MATCH_SOURCE,
    val customTargetFps: Int = TargetFpsPreset.DEFAULT_CUSTOM_FPS,
    val deviceDisplayRefreshHz: Int? = null,
    val smoothnessPreset: SmoothnessPreset = SmoothnessPreset.BALANCED,
    val outputQuality: OutputQualityPreset = OutputQualityPreset.ORIGINAL,
    val renderEngineMode: RenderEngineMode = RenderEngineMode.HYBRID_CPU_GPU,
    val gpuThermalMode: GpuThermalMode = GpuThermalMode.SMART_THERMAL,
    val muteAudio: Boolean = false,
    val preserveSubtitles: Boolean = true,
    val previewMode: PreviewMode = PreviewMode.ORIGINAL,
    val renderState: RenderState = RenderState.Idle,
    val isRenderDialogMinimized: Boolean = false,
    val darkThemeEnabled: Boolean = false,
    val snackbarMessage: String? = null,
    val hardwareProfile: DeviceHardwareProfile? = null,
) {
    val trimmedDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)

    val projectedOutputDurationMs: Long
        get() = (trimmedDurationMs / speedPreset.factor).toLong()

    val resolvedTargetFps: Int
        get() = targetFpsPreset.resolveTargetFps(
            sourceFps = sourceVideo?.fps ?: 30,
            customTargetFps = customTargetFps,
        )

    val projectedOutputDimensions: Pair<Int, Int>
        get() {
            val video = sourceVideo ?: return 1920 to 1080
            return OutputResolutionHelper.resolveDisplayDimensions(
                rawWidth = video.width,
                rawHeight = video.height,
                rotation = video.rotation,
                preset = outputQuality,
            )
        }

    val currentMaxHardwareFps: Int
        get() {
            val profile = hardwareProfile ?: return 240
            val (w, h) = projectedOutputDimensions
            return profile.maxFpsForDimensions(w, h)
        }
}

class PurrMoViewModel(
    application: Application,
    private val repository: ClipRepository,
) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val detectedDisplayHz: Int? = DeviceHardwareInspector.detectDisplayRefreshHz(application)

    private val _uiState = MutableStateFlow(
        StudioUiState(
            customTargetFps = TargetFpsPreset.clampCustomFps(
                prefs.getInt(KEY_CUSTOM_TARGET_FPS, detectedDisplayHz ?: TargetFpsPreset.DEFAULT_CUSTOM_FPS),
            ),
            deviceDisplayRefreshHz = detectedDisplayHz,
            renderEngineMode = RenderEngineMode.fromStorageKey(prefs.getString(KEY_RENDER_ENGINE_MODE, null)),
            gpuThermalMode = GpuThermalMode.fromStorageKey(prefs.getString(KEY_GPU_THERMAL_MODE, null)),
            darkThemeEnabled = prefs.getBoolean(KEY_DARK_THEME, false),
        ),
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val savedClips: StateFlow<List<SlowMoClipEntity>> = repository.allClips
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    val queueSnapshot: StateFlow<RenderQueueSnapshot> = RenderServiceController.queueSnapshot

    init {
        viewModelScope.launch {
            val profile = withContext(Dispatchers.Default) {
                DeviceHardwareInspector.inspect()
            }
            _uiState.update { it.copy(hardwareProfile = profile) }
        }
        // Automatically sweep orphaned v1.0.4 cached imports & crashed scratch files on app startup
        viewModelScope.launch {
            runCatching { MediaExportHelper.sweepUnusedTempCache(getApplication()) }
        }
        viewModelScope.launch {
            RenderServiceController.renderState.collect { serviceState ->
                _uiState.update { current ->
                    val becameCompleted = serviceState is RenderState.Completed &&
                        current.renderState !is RenderState.Completed
                    val completionNotice = when {
                        becameCompleted && serviceState.wasAudioDropped ->
                            getApplication<Application>().getString(com.example.R.string.audio_dropped_notice)
                        becameCompleted && serviceState.wasFpsHardwareCapped ->
                            getApplication<Application>().getString(
                                com.example.R.string.fps_hw_capped_notice,
                                serviceState.requestedFps,
                                serviceState.clip.fps,
                                serviceState.clip.width,
                                serviceState.clip.height,
                            )
                        else -> null
                    }
                    current.copy(
                        renderState = serviceState,
                        previewMode = if (becameCompleted) PreviewMode.PURRMO else current.previewMode,
                        isRenderDialogMinimized = if (serviceState !is RenderState.Rendering) {
                            false
                        } else {
                            current.isRenderDialogMinimized
                        },
                        snackbarMessage = completionNotice ?: current.snackbarMessage,
                    )
                }
            }
        }
    }

    fun loadVideo(uri: Uri) {
        loadVideoInternal(uri = uri, fromExternalShare = false)
    }

    fun loadSharedVideo(uri: Uri) {
        loadVideoInternal(uri = uri, fromExternalShare = true)
    }

    private fun loadVideoInternal(uri: Uri, fromExternalShare: Boolean) {
        viewModelScope.launch {
            val isCurrentlyRendering = _uiState.value.renderState is RenderState.Rendering
            RenderServiceController.resetIfNotRendering()
            _uiState.update {
                it.copy(
                    isLoadingVideo = true,
                    previewMode = PreviewMode.ORIGINAL,
                    // Keep any active background render tucked neatly in the top banner
                    // so the user can immediately trim & preview the newly shared video.
                    isRenderDialogMinimized = if (isCurrentlyRendering) true else it.isRenderDialogMinimized,
                )
            }
            try {
                val app = getApplication<Application>()
                // Release old Studio file reference first so any previously staged temp copy can be swept
                RenderServiceController.updateActiveStudioInputPath(null)
                val (preparedUri, resolvedName) = MediaExportHelper.prepareVideoForStudio(app, uri)
                RenderServiceController.updateActiveStudioInputPath(
                    preparedUri.takeIf { it.scheme == "file" }?.path,
                )
                val metadata = MediaExportHelper.inspectVideo(app, preparedUri)
                    .copy(displayName = resolvedName)
                val stillRendering = _uiState.value.renderState is RenderState.Rendering
                val greeting = when {
                    !fromExternalShare -> null
                    stillRendering -> app.getString(com.example.R.string.share_incoming_while_rendering)
                    else -> app.getString(com.example.R.string.share_incoming_loaded)
                }
                _uiState.update {
                    it.copy(
                        sourceVideo = metadata,
                        isLoadingVideo = false,
                        trimStartMs = 0L,
                        trimEndMs = metadata.durationMs,
                        trimCommitVersion = 0L,
                        muteAudio = !metadata.hasAudio,
                        preserveSubtitles = metadata.hasSubtitles,
                        previewMode = PreviewMode.ORIGINAL,
                        isRenderDialogMinimized = if (stillRendering) true else it.isRenderDialogMinimized,
                        snackbarMessage = greeting ?: it.snackbarMessage,
                    )
                }
            } catch (t: Throwable) {
                val app = getApplication<Application>()
                _uiState.update {
                    it.copy(
                        isLoadingVideo = false,
                        snackbarMessage = if (fromExternalShare) {
                            app.getString(com.example.R.string.share_incoming_invalid)
                        } else {
                            "Could not open that video (${t.localizedMessage ?: "unsupported format"})."
                        },
                    )
                }
            }
        }
    }

    fun loadSampleCatClip() {
        if (_uiState.value.isGeneratingSample || _uiState.value.isLoadingVideo) return
        viewModelScope.launch {
            RenderServiceController.resetIfNotRendering()
            _uiState.update { it.copy(isGeneratingSample = true) }
            try {
                val app = getApplication<Application>()
                val sampleUri = SampleCatClipGenerator.getOrCreateSampleClip(app)
                RenderServiceController.updateActiveStudioInputPath(
                    sampleUri.takeIf { it.scheme == "file" }?.path,
                )
                runCatching { MediaExportHelper.sweepUnusedTempCache(app) }
                val metadata = MediaExportHelper.inspectVideo(app, sampleUri)
                    .copy(displayName = "Kitten Yarn Leap")
                _uiState.update {
                    it.copy(
                        sourceVideo = metadata,
                        isGeneratingSample = false,
                        trimStartMs = 0L,
                        trimEndMs = metadata.durationMs,
                        trimCommitVersion = 0L,
                        muteAudio = true,
                        preserveSubtitles = false,
                        previewMode = PreviewMode.ORIGINAL,
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isGeneratingSample = false,
                        snackbarMessage = "Could not create sample clip: ${t.localizedMessage ?: "codec error"}",
                    )
                }
            }
        }
    }

    fun updateTrimRange(startMs: Long, endMs: Long, isCommitted: Boolean = true) {
        val video = _uiState.value.sourceVideo ?: return
        val minSpan = 500L.coerceAtMost(video.durationMs)
        val clampedStart = startMs.coerceIn(0L, (video.durationMs - minSpan).coerceAtLeast(0L))
        val clampedEnd = endMs.coerceIn(clampedStart + minSpan, video.durationMs)
        if (isCommitted) {
            RenderServiceController.resetIfNotRendering()
        }
        _uiState.update {
            it.copy(
                trimStartMs = clampedStart,
                trimEndMs = clampedEnd,
                trimCommitVersion = if (isCommitted) it.trimCommitVersion + 1L else it.trimCommitVersion,
                previewMode = PreviewMode.ORIGINAL,
            )
        }
    }

    fun selectSpeedPreset(preset: SpeedPreset) {
        RenderServiceController.resetIfNotRendering()
        _uiState.update { current ->
            val srcFps = current.sourceVideo?.fps ?: 30
            val nextFps = if (preset.isFpsBoostOnly && current.targetFpsPreset == TargetFpsPreset.MATCH_SOURCE) {
                when {
                    srcFps >= 120 -> TargetFpsPreset.FPS_240
                    srcFps >= 60 -> TargetFpsPreset.FPS_120
                    else -> TargetFpsPreset.FPS_60
                }
            } else {
                current.targetFpsPreset
            }
            val nextMute = if (preset.isFpsBoostOnly && current.sourceVideo?.hasAudio == true) {
                false // Keep original untouched audio by default in 1x FPS Boost mode
            } else {
                current.muteAudio
            }
            current.copy(
                speedPreset = preset,
                targetFpsPreset = nextFps,
                muteAudio = nextMute,
            )
        }
    }

    fun selectTargetFps(preset: TargetFpsPreset) {
        RenderServiceController.resetIfNotRendering()
        _uiState.update { current ->
            val nextSpeed = if (preset == TargetFpsPreset.MATCH_SOURCE && current.speedPreset.isFpsBoostOnly) {
                // Avoid a no-op 1x + Match combination by gently switching to 0.5x slow-mo
                SpeedPreset.HALF
            } else {
                current.speedPreset
            }
            current.copy(
                speedPreset = nextSpeed,
                targetFpsPreset = preset,
            )
        }
    }

    fun updateCustomTargetFps(fps: Int) {
        RenderServiceController.resetIfNotRendering()
        val clamped = TargetFpsPreset.clampCustomFps(fps)
        prefs.edit().putInt(KEY_CUSTOM_TARGET_FPS, clamped).apply()
        _uiState.update { current ->
            current.copy(
                targetFpsPreset = TargetFpsPreset.CUSTOM,
                customTargetFps = clamped,
            )
        }
    }

    fun selectSmoothnessPreset(preset: SmoothnessPreset) {
        RenderServiceController.resetIfNotRendering()
        _uiState.update { it.copy(smoothnessPreset = preset) }
    }

    fun selectOutputQuality(preset: OutputQualityPreset) {
        RenderServiceController.resetIfNotRendering()
        _uiState.update { it.copy(outputQuality = preset) }
    }

    fun selectRenderEngineMode(mode: RenderEngineMode) {
        RenderServiceController.resetIfNotRendering()
        prefs.edit().putString(KEY_RENDER_ENGINE_MODE, mode.name).apply()
        _uiState.update { it.copy(renderEngineMode = mode) }
    }

    fun selectGpuThermalMode(mode: GpuThermalMode) {
        RenderServiceController.resetIfNotRendering()
        prefs.edit().putString(KEY_GPU_THERMAL_MODE, mode.name).apply()
        _uiState.update { it.copy(gpuThermalMode = mode) }
    }

    fun setMuteAudio(muted: Boolean) {
        _uiState.update { it.copy(muteAudio = muted) }
    }

    fun setPreserveSubtitles(preserve: Boolean) {
        _uiState.update { it.copy(preserveSubtitles = preserve) }
    }

    fun setPreviewMode(mode: PreviewMode) {
        _uiState.update { it.copy(previewMode = mode) }
    }

    fun clearSourceVideo() {
        RenderServiceController.resetIfNotRendering()
        RenderServiceController.updateActiveStudioInputPath(null)
        _uiState.update {
            it.copy(
                sourceVideo = null,
                trimStartMs = 0L,
                trimEndMs = 0L,
                trimCommitVersion = 0L,
                previewMode = PreviewMode.ORIGINAL,
            )
        }
        viewModelScope.launch {
            runCatching { MediaExportHelper.sweepUnusedTempCache(getApplication()) }
        }
    }

    suspend fun inspectTempCache(): com.example.engine.TempCacheSummary {
        val activeStudioPath = _uiState.value.sourceVideo?.uri
            ?.takeIf { it.scheme == "file" }?.path
        return MediaExportHelper.inspectTempCache(
            context = getApplication(),
            extraProtectedPaths = activeStudioPath?.let { setOf(it) } ?: emptySet(),
        )
    }

    suspend fun clearTempCache(): com.example.engine.TempCacheSweepResult {
        val activeStudioPath = _uiState.value.sourceVideo?.uri
            ?.takeIf { it.scheme == "file" }?.path
        return MediaExportHelper.sweepUnusedTempCache(
            context = getApplication(),
            extraProtectedPaths = activeStudioPath?.let { setOf(it) } ?: emptySet(),
            includeSampleClip = true,
        )
    }

    fun startRender() {
        val state = _uiState.value
        val source = state.sourceVideo ?: return

        val app = getApplication<Application>()
        val outcome = RenderServiceController.enqueueRender(
            context = app,
            request = RenderJobRequest(
                inputUri = source.uri,
                displayName = source.displayName,
                trimStartMs = state.trimStartMs,
                trimEndMs = state.trimEndMs,
                speedPreset = state.speedPreset,
                smoothnessPreset = state.smoothnessPreset,
                outputQuality = state.outputQuality,
                targetFpsPreset = state.targetFpsPreset,
                customTargetFps = if (state.targetFpsPreset == TargetFpsPreset.CUSTOM) state.customTargetFps else null,
                engineMode = state.renderEngineMode,
                gpuThermalMode = state.gpuThermalMode,
                muteAudio = state.muteAudio || !source.hasAudio,
                preserveSubtitles = state.preserveSubtitles && source.hasSubtitles,
                previewBitmap = source.filmstripThumbnails.firstOrNull(),
            ),
        )

        if (outcome.startedImmediately) {
            _uiState.update { it.copy(isRenderDialogMinimized = false) }
        } else {
            _uiState.update {
                it.copy(
                    isRenderDialogMinimized = true,
                    snackbarMessage = app.getString(
                        com.example.R.string.queue_added_snackbar,
                        outcome.queuePosition,
                    ),
                )
            }
        }
    }

    fun moveQueuedJobUp(jobId: Long) {
        RenderServiceController.moveQueuedJobUp(getApplication(), jobId)
    }

    fun moveQueuedJobDown(jobId: Long) {
        RenderServiceController.moveQueuedJobDown(getApplication(), jobId)
    }

    fun moveQueuedJobToNext(jobId: Long) {
        RenderServiceController.moveQueuedJobToNext(getApplication(), jobId)
    }

    fun removeQueuedJob(jobId: Long) {
        val removed = RenderServiceController.removeQueuedJob(getApplication(), jobId)
        if (removed) {
            val app = getApplication<Application>()
            _uiState.update {
                it.copy(snackbarMessage = app.getString(com.example.R.string.queue_removed_snackbar))
            }
        }
    }

    fun minimizeRenderDialog() {
        _uiState.update {
            it.copy(
                isRenderDialogMinimized = true,
                snackbarMessage = "Rendering in background — PurrMo will meow when it's ready!",
            )
        }
    }

    fun expandRenderDialog() {
        _uiState.update { it.copy(isRenderDialogMinimized = false) }
    }

    fun cancelRender() {
        val outcome = RenderServiceController.cancelCurrentJob(getApplication())
        val app = getApplication<Application>()
        _uiState.update { state ->
            when (outcome) {
                com.example.service.CancelCurrentOutcome.CANCELLING_ADVANCING_QUEUE -> state.copy(
                    isRenderDialogMinimized = false,
                    snackbarMessage = app.getString(com.example.R.string.queue_cancelling_current_snackbar),
                )
                com.example.service.CancelCurrentOutcome.CANCELLING_SINGLE -> state.copy(
                    isRenderDialogMinimized = true,
                    snackbarMessage = app.getString(com.example.R.string.render_cancelled_snackbar),
                )
                com.example.service.CancelCurrentOutcome.NO_ACTIVE_JOB -> state.copy(
                    isRenderDialogMinimized = true,
                )
            }
        }
    }

    fun cancelAllRenders() {
        RenderServiceController.cancelAll(getApplication())
        val app = getApplication<Application>()
        _uiState.update {
            it.copy(
                isRenderDialogMinimized = false,
                snackbarMessage = app.getString(com.example.R.string.queue_all_cancelled_snackbar),
            )
        }
    }

    fun dismissRenderError() {
        RenderServiceController.resetIfNotRendering()
    }

    fun saveClipToAndroidGallery(clip: SlowMoClipEntity) {
        viewModelScope.launch {
            val saved = MediaExportHelper.saveToAndroidGallery(
                context = getApplication(),
                sourceFile = File(clip.filePath),
                displayTitle = clip.title,
            )
            if (saved) {
                repository.markSavedToGallery(clip.id)
                val current = RenderServiceController.renderState.value
                if (current is RenderState.Completed && current.clip.id == clip.id) {
                    RenderServiceController.updateState(
                        current.copy(clip = current.clip.copy(savedToGallery = true)),
                    )
                }
                _uiState.update {
                    it.copy(snackbarMessage = "Saved to Movies/PurrMo in your Gallery!")
                }
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Could not save to Android Gallery.")
                }
            }
        }
    }

    fun saveClipToDocumentUri(clip: SlowMoClipEntity, destinationUri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val saved = MediaExportHelper.copyClipToDocumentUri(
                context = app,
                sourceFile = File(clip.filePath),
                destinationUri = destinationUri,
            )
            if (saved) {
                repository.markSavedToGallery(clip.id)
                val current = RenderServiceController.renderState.value
                if (current is RenderState.Completed && current.clip.id == clip.id) {
                    RenderServiceController.updateState(
                        current.copy(clip = current.clip.copy(savedToGallery = true)),
                    )
                }
                _uiState.update {
                    it.copy(snackbarMessage = app.getString(com.example.R.string.toast_saved_device))
                }
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = app.getString(com.example.R.string.toast_save_failed))
                }
            }
        }
    }

    fun renameClip(id: Long, newTitle: String) {
        viewModelScope.launch {
            val savedTitle = repository.renameClip(id, newTitle) ?: return@launch
            val current = RenderServiceController.renderState.value
            if (current is RenderState.Completed && current.clip.id == id) {
                RenderServiceController.updateState(
                    current.copy(clip = current.clip.copy(title = savedTitle)),
                )
            }
            _uiState.update { it.copy(snackbarMessage = "Clip renamed.") }
        }
    }

    fun deleteClip(clip: SlowMoClipEntity) {
        viewModelScope.launch {
            repository.deleteClip(clip)
            val current = RenderServiceController.renderState.value
            if (current is RenderState.Completed && current.clip.id == clip.id) {
                RenderServiceController.updateState(RenderState.Idle)
            }
            _uiState.update { state ->
                state.copy(
                    previewMode = if (current is RenderState.Completed && current.clip.id == clip.id) {
                        PreviewMode.ORIGINAL
                    } else {
                        state.previewMode
                    },
                    snackbarMessage = "Clip deleted.",
                )
            }
        }
    }

    fun toggleDarkTheme() {
        val nextDark = !_uiState.value.darkThemeEnabled
        prefs.edit().putBoolean(KEY_DARK_THEME, nextDark).apply()
        _uiState.update { it.copy(darkThemeEnabled = nextDark) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    companion object {
        private const val PREFS_NAME = "purrmo_prefs"
        private const val KEY_DARK_THEME = "dark_theme_enabled"
        private const val KEY_RENDER_ENGINE_MODE = "render_engine_mode"
        private const val KEY_GPU_THERMAL_MODE = "gpu_thermal_mode"
        private const val KEY_CUSTOM_TARGET_FPS = "custom_target_fps"

        fun provideFactory(
            application: Application,
            repository: ClipRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return PurrMoViewModel(application, repository) as T
            }
        }
    }
}
