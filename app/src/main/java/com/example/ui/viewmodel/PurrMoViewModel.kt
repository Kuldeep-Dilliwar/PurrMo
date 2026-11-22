package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ClipRepository
import com.example.data.SlowMoClipEntity
import com.example.engine.MediaExportHelper
import com.example.engine.RenderCancelledException
import com.example.engine.RenderProgress
import com.example.engine.SampleCatClipGenerator
import com.example.engine.SlowMoVideoProcessor
import com.example.engine.SmoothnessPreset
import com.example.engine.SpeedPreset
import com.example.engine.VideoMetadata
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

enum class PreviewMode {
    ORIGINAL,
    PURRMO,
}

sealed interface RenderState {
    data object Idle : RenderState
    data class Rendering(val progress: RenderProgress) : RenderState
    data class Completed(val clip: SlowMoClipEntity) : RenderState
    data class Error(val message: String) : RenderState
}

data class StudioUiState(
    val sourceVideo: VideoMetadata? = null,
    val isLoadingVideo: Boolean = false,
    val isGeneratingSample: Boolean = false,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val speedPreset: SpeedPreset = SpeedPreset.QUARTER,
    val smoothnessPreset: SmoothnessPreset = SmoothnessPreset.BALANCED,
    val muteAudio: Boolean = true,
    val previewMode: PreviewMode = PreviewMode.ORIGINAL,
    val renderState: RenderState = RenderState.Idle,
    val darkThemeEnabled: Boolean = false,
    val snackbarMessage: String? = null,
) {
    val trimmedDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)

    val projectedOutputDurationMs: Long
        get() = (trimmedDurationMs / speedPreset.factor).toLong()
}

class PurrMoViewModel(
    application: Application,
    private val repository: ClipRepository,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val savedClips: StateFlow<List<SlowMoClipEntity>> = repository.allClips
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    private var renderJob: Job? = null
    private val cancelFlag = AtomicBoolean(false)

    fun loadVideo(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingVideo = true,
                    renderState = RenderState.Idle,
                    previewMode = PreviewMode.ORIGINAL,
                )
            }
            try {
                val metadata = MediaExportHelper.inspectVideo(getApplication(), uri)
                _uiState.update {
                    it.copy(
                        sourceVideo = metadata,
                        isLoadingVideo = false,
                        trimStartMs = 0L,
                        trimEndMs = metadata.durationMs,
                        muteAudio = if (!metadata.hasAudio) true else it.muteAudio,
                        previewMode = PreviewMode.ORIGINAL,
                        renderState = RenderState.Idle,
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isLoadingVideo = false,
                        snackbarMessage = "Could not open that video (${t.localizedMessage ?: "unsupported format"}).",
                    )
                }
            }
        }
    }

    fun loadSampleCatClip() {
        if (_uiState.value.isGeneratingSample || _uiState.value.isLoadingVideo) return
        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingSample = true) }
            try {
                val sampleUri = SampleCatClipGenerator.getOrCreateSampleClip(getApplication())
                val metadata = MediaExportHelper.inspectVideo(getApplication(), sampleUri)
                    .copy(displayName = "Kitten Yarn Leap")
                _uiState.update {
                    it.copy(
                        sourceVideo = metadata,
                        isGeneratingSample = false,
                        trimStartMs = 0L,
                        trimEndMs = metadata.durationMs,
                        muteAudio = true,
                        previewMode = PreviewMode.ORIGINAL,
                        renderState = RenderState.Idle,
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

    fun updateTrimRange(startMs: Long, endMs: Long) {
        val video = _uiState.value.sourceVideo ?: return
        val minSpan = 500L.coerceAtMost(video.durationMs)
        val clampedStart = startMs.coerceIn(0L, (video.durationMs - minSpan).coerceAtLeast(0L))
        val clampedEnd = endMs.coerceIn(clampedStart + minSpan, video.durationMs)
        _uiState.update {
            it.copy(
                trimStartMs = clampedStart,
                trimEndMs = clampedEnd,
                renderState = if (it.renderState is RenderState.Completed) RenderState.Idle else it.renderState,
                previewMode = PreviewMode.ORIGINAL,
            )
        }
    }

    fun selectSpeedPreset(preset: SpeedPreset) {
        _uiState.update {
            it.copy(
                speedPreset = preset,
                renderState = if (it.renderState is RenderState.Completed) RenderState.Idle else it.renderState,
            )
        }
    }

    fun selectSmoothnessPreset(preset: SmoothnessPreset) {
        _uiState.update {
            it.copy(
                smoothnessPreset = preset,
                renderState = if (it.renderState is RenderState.Completed) RenderState.Idle else it.renderState,
            )
        }
    }

    fun setMuteAudio(muted: Boolean) {
        _uiState.update { it.copy(muteAudio = muted) }
    }

    fun setPreviewMode(mode: PreviewMode) {
        _uiState.update { it.copy(previewMode = mode) }
    }

    fun clearSourceVideo() {
        cancelRender()
        _uiState.update {
            it.copy(
                sourceVideo = null,
                trimStartMs = 0L,
                trimEndMs = 0L,
                previewMode = PreviewMode.ORIGINAL,
                renderState = RenderState.Idle,
            )
        }
    }

    fun startRender() {
        val state = _uiState.value
        val source = state.sourceVideo ?: return
        if (state.renderState is RenderState.Rendering) return

        cancelFlag.set(false)
        renderJob?.cancel()

        renderJob = viewModelScope.launch {
            val timestamp = System.currentTimeMillis()
            val clipsDir = MediaExportHelper.getClipsDirectory(getApplication())
            val outVideo = File(clipsDir, "purrmo_$timestamp.mp4")
            val outThumb = File(clipsDir, "purrmo_${timestamp}_thumb.jpg")

            _uiState.update {
                it.copy(
                    renderState = RenderState.Rendering(
                        RenderProgress(
                            fraction = 0.01f,
                            currentSourceFrame = 0,
                            estimatedSourceFrames = 1,
                            generatedOutputFrames = 0,
                            stageLabel = "Preparing optical-flow studio…",
                        ),
                    ),
                )
            }

            try {
                val result = SlowMoVideoProcessor.processVideo(
                    context = getApplication(),
                    inputUri = source.uri,
                    outputFile = outVideo,
                    thumbnailFile = outThumb,
                    trimStartMs = state.trimStartMs,
                    trimEndMs = state.trimEndMs,
                    speedPreset = state.speedPreset,
                    smoothnessPreset = state.smoothnessPreset,
                    muteAudio = state.muteAudio || !source.hasAudio,
                    isCancelled = cancelFlag,
                    onProgress = { progress ->
                        _uiState.update { current ->
                            if (current.renderState is RenderState.Rendering) {
                                current.copy(renderState = RenderState.Rendering(progress))
                            } else {
                                current
                            }
                        }
                    },
                )

                val clipTitle = "${source.displayName} (${state.speedPreset.label})"
                val entity = SlowMoClipEntity(
                    title = clipTitle,
                    filePath = result.outputFilePath,
                    thumbnailPath = result.thumbnailPath,
                    speedFactor = state.speedPreset.factor,
                    qualityPreset = state.smoothnessPreset.displayName,
                    originalDurationMs = result.originalTrimDurationMs,
                    outputDurationMs = result.outputDurationMs,
                    width = result.outputWidth,
                    height = result.outputHeight,
                    fps = result.fps,
                    savedToGallery = false,
                )
                val insertedId = repository.insertClip(entity)
                val savedEntity = entity.copy(id = insertedId)

                _uiState.update {
                    it.copy(
                        renderState = RenderState.Completed(savedEntity),
                        previewMode = PreviewMode.PURRMO,
                    )
                }
            } catch (_: RenderCancelledException) {
                _uiState.update {
                    it.copy(
                        renderState = RenderState.Idle,
                        snackbarMessage = "Render cancelled gently.",
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        renderState = RenderState.Error(
                            t.localizedMessage ?: "Rendering hit a snag. Try a shorter trim or Fast smoothness.",
                        ),
                    )
                }
            }
        }
    }

    fun cancelRender() {
        cancelFlag.set(true)
        renderJob?.cancel()
        renderJob = null
        _uiState.update {
            if (it.renderState is RenderState.Rendering) {
                it.copy(renderState = RenderState.Idle, snackbarMessage = "Render cancelled gently.")
            } else {
                it
            }
        }
    }

    fun dismissRenderError() {
        _uiState.update {
            if (it.renderState is RenderState.Error) it.copy(renderState = RenderState.Idle) else it
        }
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
                _uiState.update { current ->
                    val updatedRender = when (val rs = current.renderState) {
                        is RenderState.Completed -> if (rs.clip.id == clip.id) {
                            RenderState.Completed(rs.clip.copy(savedToGallery = true))
                        } else {
                            rs
                        }
                        else -> rs
                    }
                    current.copy(
                        renderState = updatedRender,
                        snackbarMessage = "Saved to Movies/PurrMo in your Gallery!",
                    )
                }
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Could not save to Android Gallery.")
                }
            }
        }
    }

    fun renameClip(id: Long, newTitle: String) {
        viewModelScope.launch {
            repository.renameClip(id, newTitle)
            _uiState.update { current ->
                val updatedRender = when (val rs = current.renderState) {
                    is RenderState.Completed -> if (rs.clip.id == id) {
                        RenderState.Completed(rs.clip.copy(title = newTitle.trim()))
                    } else {
                        rs
                    }
                    else -> rs
                }
                current.copy(renderState = updatedRender, snackbarMessage = "Clip renamed.")
            }
        }
    }

    fun deleteClip(clip: SlowMoClipEntity) {
        viewModelScope.launch {
            repository.deleteClip(clip)
            _uiState.update { current ->
                val updatedRender = when (val rs = current.renderState) {
                    is RenderState.Completed -> if (rs.clip.id == clip.id) RenderState.Idle else rs
                    else -> rs
                }
                current.copy(
                    renderState = updatedRender,
                    previewMode = if (updatedRender is RenderState.Idle) PreviewMode.ORIGINAL else current.previewMode,
                    snackbarMessage = "Clip deleted.",
                )
            }
        }
    }

    fun toggleDarkTheme() {
        _uiState.update { it.copy(darkThemeEnabled = !it.darkThemeEnabled) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    companion object {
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
