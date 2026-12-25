package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SlowMoClipEntity
import com.example.engine.ClipBenchmarkFormatter
import com.example.engine.DeviceHardwareInspector
import com.example.engine.GpuThermalMode
import com.example.engine.MediaExportHelper
import com.example.engine.OutputQualityPreset
import com.example.engine.OutputResolutionHelper
import com.example.engine.PreviewDecoderMode
import com.example.engine.PreviewHardwarePolicy
import com.example.engine.RenderEngineMode
import com.example.engine.SmoothnessPreset
import com.example.engine.SpeedPreset
import com.example.engine.TargetFpsPreset
import com.example.engine.TrimBoundTarget
import com.example.ui.components.CustomFpsSelectorCard
import com.example.ui.components.HardwareStatusPill
import com.example.ui.components.LocalIsTelevisionMode
import com.example.ui.components.LocalThumbnailImage
import com.example.ui.components.PurrMoIcons
import com.example.ui.components.RenderProgressDialog
import com.example.ui.components.TrimFilmstripBar
import com.example.ui.components.VideoPlayerStage
import com.example.ui.components.VideoStageCommand
import com.example.ui.components.VideoStageCommandEvent
import com.example.ui.components.formatDurationMs
import com.example.ui.components.handHoverCursor
import com.example.ui.components.purrFocusRing
import com.example.ui.components.FullscreenPlayerRequest
import com.example.ui.input.StudioShortcutResolver
import com.example.ui.input.TvVideoPickerStrategy
import com.example.ui.viewmodel.PreviewMode
import com.example.ui.viewmodel.RenderState
import com.example.ui.viewmodel.StudioUiState
import java.io.File
import java.util.Locale

@Composable
fun StudioScreen(
    uiState: StudioUiState,
    recentClips: List<SlowMoClipEntity>,
    queuedWaitingCount: Int = 0,
    onPickVideo: (Uri) -> Unit,
    onTrySampleClip: () -> Unit,
    onUpdateTrim: (Long, Long, Boolean) -> Unit,
    onOpenTrimWheel: (TrimBoundTarget) -> Unit,
    onPlayheadChanged: (Long) -> Unit,
    onSelectSpeed: (SpeedPreset) -> Unit,
    onSelectTargetFps: (TargetFpsPreset) -> Unit,
    onUpdateCustomTargetFps: (Int) -> Unit,
    onSelectSmoothness: (SmoothnessPreset) -> Unit,
    onSelectRenderEngine: (RenderEngineMode) -> Unit,
    onSelectGpuThermalMode: (GpuThermalMode) -> Unit,
    onSelectOutputQuality: (OutputQualityPreset) -> Unit,
    onSetMuteAudio: (Boolean) -> Unit,
    onSetPreserveSubtitles: (Boolean) -> Unit,
    onSetPreviewMode: (PreviewMode) -> Unit,
    onStartRender: () -> Unit,
    onMinimizeRender: () -> Unit,
    onCancelRender: () -> Unit,
    onDismissError: () -> Unit,
    onClearVideo: () -> Unit,
    onSaveToGallery: (SlowMoClipEntity) -> Unit,
    onOpenGalleryTab: () -> Unit,
    onSelectRecentClip: (SlowMoClipEntity) -> Unit,
    onOpenHardwareInfo: () -> Unit = {},
    onOpenFullscreen: (FullscreenPlayerRequest) -> Unit = {},
    isFullscreenActive: Boolean = false,
    fullscreenResumePositions: Map<Uri, Long> = emptyMap(),
    onConsumeFullscreenResume: (Uri) -> Unit = {},
    playerCommand: VideoStageCommandEvent? = null,
    onDispatchPlayerCommand: (VideoStageCommand) -> Unit = {},
    onTextInputFocusChanged: (Boolean) -> Unit = {},
    renderShortcutSignal: Long = 0L,
    onShowSnackbar: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTelevisionMode = LocalIsTelevisionMode.current
    val shareTitle = stringResource(R.string.share_chooser_title)
    val noPickerTip = stringResource(
        if (isTelevisionMode) R.string.tv_no_video_picker_tip else R.string.device_no_video_picker_tip,
    )
    val noShareTip = stringResource(
        if (isTelevisionMode) R.string.tv_no_share_app_tip else R.string.device_no_share_app_tip,
    )

    var pendingRenderAfterPermission by remember { mutableStateOf(false) }

    LaunchedEffect(pendingRenderAfterPermission) {
        if (pendingRenderAfterPermission) {
            pendingRenderAfterPermission = false
            onStartRender()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = {
            pendingRenderAfterPermission = true
        },
    )

    val triggerRenderWithNotificationCheck: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onStartRender()
        }
    }

    LaunchedEffect(renderShortcutSignal) {
        if (renderShortcutSignal > 0L && uiState.sourceVideo != null && !uiState.isLoadingVideo) {
            triggerRenderWithNotificationCheck()
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) onPickVideo(uri)
        },
    )

    val openDocumentVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                onPickVideo(uri)
            }
        },
    )

    val getContentVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
        onResult = { uri ->
            if (uri != null) onPickVideo(uri)
        },
    )

    val launchVideoPicker: () -> Unit = {
        val pm = context.packageManager
        val isPhotoPickerAvailable = runCatching {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)
        }.getOrDefault(false)
        val canOpenDocument = runCatching {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
            }.resolveActivity(pm) != null
        }.getOrDefault(false)
        val canGetContent = runCatching {
            Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
            }.resolveActivity(pm) != null
        }.getOrDefault(false)

        val strategies = StudioShortcutResolver.resolveVideoPickerFallbackOrder(
            isTelevisionMode = isTelevisionMode,
            isPhotoPickerAvailable = isPhotoPickerAvailable,
            canOpenDocument = canOpenDocument,
            canGetContent = canGetContent,
        )

        var launched = false
        for (strategy in strategies) {
            if (launched) break
            launched = when (strategy) {
                TvVideoPickerStrategy.PHOTO_PICKER -> runCatching {
                    videoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                    )
                    true
                }.getOrDefault(false)
                TvVideoPickerStrategy.OPEN_DOCUMENT -> runCatching {
                    openDocumentVideoLauncher.launch(arrayOf("video/*"))
                    true
                }.getOrDefault(false)
                TvVideoPickerStrategy.GET_CONTENT -> runCatching {
                    getContentVideoLauncher.launch("video/*")
                    true
                }.getOrDefault(false)
                TvVideoPickerStrategy.UNAVAILABLE -> false
            }
        }
        if (!launched) {
            onShowSnackbar(noPickerTip)
        }
    }

    if (uiState.renderState is RenderState.Rendering && !uiState.isRenderDialogMinimized) {
        RenderProgressDialog(
            progress = uiState.renderState.progress,
            queuedWaitingCount = queuedWaitingCount,
            onMinimize = onMinimizeRender,
            onCancel = onCancelRender,
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (uiState.sourceVideo == null) {
            StudioZeroStateHero(
                isLoadingVideo = uiState.isLoadingVideo,
                isGeneratingSample = uiState.isGeneratingSample,
                recentClips = recentClips,
                onPickVideoClick = launchVideoPicker,
                onTrySampleClick = onTrySampleClip,
                onOpenGalleryTab = onOpenGalleryTab,
                onSelectRecentClip = onSelectRecentClip,
            )
        } else {
            BackHandler(enabled = uiState.renderState !is RenderState.Rendering) {
                onClearVideo()
            }
            StudioEditorContent(
                uiState = uiState,
                onChangeVideo = launchVideoPicker,
                onBackToHome = onClearVideo,
                onUpdateTrim = onUpdateTrim,
                onOpenTrimWheel = onOpenTrimWheel,
                onPlayheadChanged = onPlayheadChanged,
                onSelectSpeed = onSelectSpeed,
                onSelectTargetFps = onSelectTargetFps,
                onUpdateCustomTargetFps = onUpdateCustomTargetFps,
                onSelectSmoothness = onSelectSmoothness,
                onSelectRenderEngine = onSelectRenderEngine,
                onSelectGpuThermalMode = onSelectGpuThermalMode,
                onSelectOutputQuality = onSelectOutputQuality,
                onSetMuteAudio = onSetMuteAudio,
                onSetPreserveSubtitles = onSetPreserveSubtitles,
                onSetPreviewMode = onSetPreviewMode,
                onStartRender = triggerRenderWithNotificationCheck,
                onDismissError = onDismissError,
                onSaveToGallery = onSaveToGallery,
                onShareClip = { clip ->
                    val launched = MediaExportHelper.shareClip(context, File(clip.filePath), shareTitle)
                    if (!launched) {
                        onShowSnackbar(noShareTip)
                    }
                },
                onOpenHardwareInfo = onOpenHardwareInfo,
                playerCommand = playerCommand,
                onDispatchPlayerCommand = onDispatchPlayerCommand,
                onTextInputFocusChanged = onTextInputFocusChanged,
                onOpenFullscreen = onOpenFullscreen,
                isFullscreenActive = isFullscreenActive,
                fullscreenResumePositions = fullscreenResumePositions,
                onConsumeFullscreenResume = onConsumeFullscreenResume,
            )
        }
    }
}

@Composable
private fun StudioZeroStateHero(
    isLoadingVideo: Boolean,
    isGeneratingSample: Boolean,
    recentClips: List<SlowMoClipEntity>,
    onPickVideoClick: () -> Unit,
    onTrySampleClick: () -> Unit,
    onOpenGalleryTab: () -> Unit,
    onSelectRecentClip: (SlowMoClipEntity) -> Unit,
) {
    val isTelevisionMode = LocalIsTelevisionMode.current
    val primaryPickFocusRequester = remember { FocusRequester() }

    LaunchedEffect(isTelevisionMode) {
        if (isTelevisionMode) {
            runCatching { primaryPickFocusRequester.requestFocus() }
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isTwoPaneHero = StudioShortcutResolver.isTwoPaneStudio(
            availableWidthDp = maxWidth.value.toInt(),
            availableHeightDp = maxHeight.value.toInt(),
        )
        val heroBannerHeight = (maxHeight * 0.32f).coerceIn(145.dp, 215.dp)

        val heroCard: @Composable () -> Unit = {
            Card(
                shape = RoundedCornerShape(30.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(heroBannerHeight),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_purrmo_hero_cat),
                            contentDescription = stringResource(R.string.cd_hero_illustration),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.0f to Color.Transparent,
                                        0.65f to Color.Transparent,
                                        1.0f to MaterialTheme.colorScheme.surfaceContainerLow,
                                    ),
                                ),
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = PurrMoIcons.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(R.string.hero_badge_engine),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 18.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.hero_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.hero_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(20.dp))

                        Button(
                            onClick = onPickVideoClick,
                            enabled = !isLoadingVideo && !isGeneratingSample,
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(vertical = 15.dp, horizontal = 22.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .focusRequester(primaryPickFocusRequester)
                                .purrFocusRing(RoundedCornerShape(50))
                                .handHoverCursor(enabled = !isLoadingVideo && !isGeneratingSample)
                                .testTag("pick_video_button"),
                        ) {
                            if (isLoadingVideo) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(20.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = PurrMoIcons.VideoLibrary,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.action_pick_video),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        FilledTonalButton(
                            onClick = onTrySampleClick,
                            enabled = !isLoadingVideo && !isGeneratingSample,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .purrFocusRing(RoundedCornerShape(50))
                                .handHoverCursor(enabled = !isLoadingVideo && !isGeneratingSample)
                                .testTag("try_sample_clip_button"),
                        ) {
                            if (isGeneratingSample) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.sample_generating),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            } else {
                                Icon(
                                    imageVector = PurrMoIcons.Pets,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.action_try_sample),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }

        val highlightsAndRecent: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TechFeaturePillCard(
                        icon = PurrMoIcons.SlowMotionVideo,
                        title = "Up to 8× Slower",
                        subtitle = "7 GPU-warped frames per beat",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    TechFeaturePillCard(
                        icon = PurrMoIcons.Tune,
                        title = "15–240 Custom FPS",
                        subtitle = "Match any screen refresh Hz",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }

                if (recentClips.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.hero_recent_header),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            TextButton(
                                onClick = onOpenGalleryTab,
                                modifier = Modifier
                                    .purrFocusRing(CircleShape)
                                    .handHoverCursor()
                                    .testTag("hero_view_all_clips_button"),
                            ) {
                                Text(text = stringResource(R.string.hero_view_all))
                            }
                        }

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(recentClips.take(6), key = { it.id }) { clip ->
                                RecentClipCard(
                                    clip = clip,
                                    onClick = { onSelectRecentClip(clip) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isTwoPaneHero) {
            Row(
                modifier = Modifier
                    .widthIn(max = 1140.dp)
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.54f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    heroCard()
                    Spacer(modifier = Modifier.height(12.dp))
                }
                Column(
                    modifier = Modifier
                        .weight(0.46f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    highlightsAndRecent()
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                heroCard()
                highlightsAndRecent()
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun TechFeaturePillCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RecentClipCard(
    clip: SlowMoClipEntity,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .width(142.dp)
            .purrFocusRing(RoundedCornerShape(20.dp))
            .handHoverCursor()
            .clickable(onClick = onClick)
            .testTag("recent_clip_card_${clip.id}"),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(98.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                if (clip.thumbnailPath.isNotBlank()) {
                    LocalThumbnailImage(
                        filePath = clip.thumbnailPath,
                        contentDescription = clip.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = PurrMoIcons.MovieCreation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(32.dp),
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.90f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                ) {
                    Text(
                        text = SpeedPreset.badgeLabelForClip(clip.speedFactor, clip.fps),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatDurationMs(clip.outputDurationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudioEditorContent(
    uiState: StudioUiState,
    onChangeVideo: () -> Unit,
    onBackToHome: () -> Unit,
    onUpdateTrim: (Long, Long, Boolean) -> Unit,
    onOpenTrimWheel: (TrimBoundTarget) -> Unit,
    onPlayheadChanged: (Long) -> Unit,
    onSelectSpeed: (SpeedPreset) -> Unit,
    onSelectTargetFps: (TargetFpsPreset) -> Unit,
    onUpdateCustomTargetFps: (Int) -> Unit,
    onSelectSmoothness: (SmoothnessPreset) -> Unit,
    onSelectRenderEngine: (RenderEngineMode) -> Unit,
    onSelectGpuThermalMode: (GpuThermalMode) -> Unit,
    onSelectOutputQuality: (OutputQualityPreset) -> Unit,
    onSetMuteAudio: (Boolean) -> Unit,
    onSetPreserveSubtitles: (Boolean) -> Unit,
    onSetPreviewMode: (PreviewMode) -> Unit,
    onStartRender: () -> Unit,
    onDismissError: () -> Unit,
    onSaveToGallery: (SlowMoClipEntity) -> Unit,
    onShareClip: (SlowMoClipEntity) -> Unit,
    onOpenHardwareInfo: () -> Unit,
    playerCommand: VideoStageCommandEvent?,
    onDispatchPlayerCommand: (VideoStageCommand) -> Unit,
    onTextInputFocusChanged: (Boolean) -> Unit,
    onOpenFullscreen: (FullscreenPlayerRequest) -> Unit,
    isFullscreenActive: Boolean,
    fullscreenResumePositions: Map<Uri, Long>,
    onConsumeFullscreenResume: (Uri) -> Unit,
) {
    val video = uiState.sourceVideo ?: return
    val completedState = uiState.renderState as? RenderState.Completed
    val completedClip = completedState?.clip
    val isRendering = uiState.renderState is RenderState.Rendering
    var scrubPreviewMs by remember(video.uri) { mutableStateOf<Long?>(null) }
    var userRequestedPlayDuringRender by remember(video.uri, isRendering) { mutableStateOf(false) }
    LaunchedEffect(uiState.trimCommitVersion) {
        scrubPreviewMs = null
    }

    val previewDecoderMode = PreviewHardwarePolicy.resolveMode(
        isRendering = isRendering,
        isRenderDialogMinimized = uiState.isRenderDialogMinimized,
        userRequestedPlayDuringRender = userRequestedPlayDuringRender,
    )
    val suspendPreviewDecoder = PreviewHardwarePolicy.shouldReleaseDecoder(previewDecoderMode)
    val suspendedPreviewBadge = when (previewDecoderMode) {
        PreviewDecoderMode.RELEASED_FOR_RENDER_MODAL -> stringResource(R.string.preview_hw_boost_rendering)
        PreviewDecoderMode.RELEASED_PAUSED_UNTIL_TAP -> stringResource(R.string.preview_hw_boost_tap_to_play)
        PreviewDecoderMode.ACTIVE_PLAYBACK -> null
    }
    val onResumeSuspendedPreview: (() -> Unit)? =
        if (previewDecoderMode == PreviewDecoderMode.RELEASED_PAUSED_UNTIL_TAP) {
            { userRequestedPlayDuringRender = true }
        } else {
            null
        }

    val (projectedOutW, projectedOutH) = uiState.projectedOutputDimensions
    val currentMaxHwFps = uiState.currentMaxHardwareFps

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isTwoPane = StudioShortcutResolver.isTwoPaneStudio(
            availableWidthDp = maxWidth.value.toInt(),
            availableHeightDp = maxHeight.value.toInt(),
        )
        val isCompactLandscape = StudioShortcutResolver.isCompactLandscapeHeight(maxHeight.value.toInt())
        val showInlineLandscapeMeta = isCompactLandscape && maxWidth >= 460.dp
        val stageMaxHeight = StudioShortcutResolver
            .resolveVideoStageMaxHeightDp(maxHeight.value.toInt(), isTwoPane)
            .dp
        val stageMinHeight = stageMaxHeight.coerceAtMost(180.dp)

        val previewAndResultPane: @Composable () -> Unit = {
        // Inline loading indicator when replacing a clip via Share / Change Video
        AnimatedVisibility(
            visible = uiState.isLoadingVideo,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("studio_importing_banner"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.studio_importing_shared),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        // Before / After Comparison Switcher (appears smoothly after rendering)
        AnimatedVisibility(
            visible = completedClip != null,
            enter = fadeIn() + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut() + shrinkVertically(),
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("before_after_toggle"),
            ) {
                SegmentedButton(
                    selected = uiState.previewMode == PreviewMode.ORIGINAL,
                    onClick = { onSetPreviewMode(PreviewMode.ORIGINAL) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    modifier = Modifier
                        .purrFocusRing(SegmentedButtonDefaults.itemShape(index = 0, count = 2), scaleOnFocus = false)
                        .handHoverCursor()
                        .testTag("preview_original_tab"),
                ) {
                    Text(
                        text = stringResource(R.string.preview_tab_original),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SegmentedButton(
                    selected = uiState.previewMode == PreviewMode.PURRMO,
                    onClick = { onSetPreviewMode(PreviewMode.PURRMO) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    modifier = Modifier
                        .purrFocusRing(SegmentedButtonDefaults.itemShape(index = 1, count = 2), scaleOnFocus = false)
                        .handHoverCursor()
                        .testTag("preview_purrmo_tab"),
                ) {
                    Text(
                        text = stringResource(R.string.preview_tab_purrmo),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Native MediaPlayer Video Stage (releases hardware decoder automatically during renders)
        if (completedClip != null && uiState.previewMode == PreviewMode.PURRMO) {
            val donePreset = SpeedPreset.fromFactor(completedClip.speedFactor)
            val resultStageBadge = if (donePreset.isFpsBoostOnly) {
                "PurrMo ${completedClip.fps}fps · GLES"
            } else {
                "PurrMo ${donePreset.label} · ${completedClip.fps}fps"
            }
            val resultUri = Uri.fromFile(File(completedClip.filePath))
            VideoPlayerStage(
                videoUri = resultUri,
                badgeLabel = resultStageBadge,
                resolutionLabel = "${completedClip.width}×${completedClip.height} · ${completedClip.fps}fps",
                playbackSpeed = 1.0f,
                muteAudio = false,
                suspendHardwareDecoder = suspendPreviewDecoder || isFullscreenActive,
                posterBitmap = video.filmstripThumbnails.firstOrNull(),
                suspendedBadgeText = suspendedPreviewBadge,
                onRequestResumeFromSuspended = onResumeSuspendedPreview,
                resumePositionMs = fullscreenResumePositions[resultUri],
                onResumePositionConsumed = { onConsumeFullscreenResume(resultUri) },
                onEnterFullscreen = { posMs ->
                    onOpenFullscreen(
                        FullscreenPlayerRequest(
                            videoUri = resultUri,
                            title = completedClip.title,
                            badgeLabel = resultStageBadge,
                            resolutionLabel = "${completedClip.width}×${completedClip.height} · ${completedClip.fps}fps",
                            initialPositionMs = posMs,
                            initialPlaybackSpeed = 1.0f,
                            initialMute = false,
                        ),
                    )
                },
                externalCommand = playerCommand,
                minStageHeight = stageMinHeight,
                maxStageHeight = stageMaxHeight,
            )
        } else {
            val previewStageBadge = if (uiState.speedPreset.isFpsBoostOnly) {
                "Preview 1x → ${uiState.resolvedTargetFps}fps"
            } else {
                "Preview ${uiState.speedPreset.label}"
            }
            VideoPlayerStage(
                videoUri = video.uri,
                badgeLabel = previewStageBadge,
                resolutionLabel = "${video.displayWidth}×${video.displayHeight} · ${video.fps}fps",
                trimStartMs = uiState.trimStartMs,
                trimEndMs = uiState.trimEndMs,
                trimCommitVersion = uiState.trimCommitVersion,
                scrubPreviewMs = scrubPreviewMs,
                playbackSpeed = uiState.speedPreset.factor,
                muteAudio = uiState.muteAudio,
                suspendHardwareDecoder = suspendPreviewDecoder || isFullscreenActive,
                posterBitmap = video.filmstripThumbnails.firstOrNull(),
                suspendedBadgeText = suspendedPreviewBadge,
                onRequestResumeFromSuspended = onResumeSuspendedPreview,
                onAbsolutePositionChanged = onPlayheadChanged,
                resumePositionMs = fullscreenResumePositions[video.uri],
                onResumePositionConsumed = { onConsumeFullscreenResume(video.uri) },
                onEnterFullscreen = { posMs ->
                    onOpenFullscreen(
                        FullscreenPlayerRequest(
                            videoUri = video.uri,
                            title = video.displayName,
                            badgeLabel = previewStageBadge,
                            resolutionLabel = "${video.displayWidth}×${video.displayHeight} · ${video.fps}fps",
                            initialPositionMs = posMs,
                            initialPlaybackSpeed = uiState.speedPreset.factor,
                            initialMute = uiState.muteAudio,
                            trimStartMs = uiState.trimStartMs,
                            trimEndMs = uiState.trimEndMs,
                        ),
                    )
                },
                externalCommand = playerCommand,
                minStageHeight = stageMinHeight,
                maxStageHeight = stageMaxHeight,
            )
        }

        // On wide tablets, PCs, and Waydroid (>= 840dp), pair the Trim Filmstrip directly under
        // the Video Stage in the left pane so timeline scrubbing stays pinned beside controls.
        if (isTwoPane) {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(modifier = Modifier.padding(16.dp)) {
                    TrimFilmstripBar(
                        thumbnails = video.filmstripThumbnails,
                        totalDurationMs = video.durationMs,
                        trimStartMs = uiState.trimStartMs,
                        trimEndMs = uiState.trimEndMs,
                        projectedOutputDurationMs = uiState.projectedOutputDurationMs,
                        onTrimChanged = { startMs, endMs -> onUpdateTrim(startMs, endMs, false) },
                        onScrubbingChanged = { scrubPos -> scrubPreviewMs = scrubPos },
                        onTrimCommitted = { startMs, endMs -> onUpdateTrim(startMs, endMs, true) },
                        onOpenTimeWheel = onOpenTrimWheel,
                        onWheelSeekDeltaMs = { deltaMs ->
                            onDispatchPlayerCommand(VideoStageCommand.SeekRelative(deltaMs))
                        },
                    )
                }
            }
        }

        // Celebratory Result Action Card after rendering completes
        AnimatedVisibility(
            visible = completedState != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            if (completedState != null) {
                val resultClip = completedState.clip
                val isBoostResult = SpeedPreset.fromFactor(resultClip.speedFactor).isFpsBoostOnly
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("render_result_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = PurrMoIcons.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (isBoostResult) {
                                    stringResource(R.string.result_ready_fps_boost_title, resultClip.fps)
                                } else {
                                    stringResource(R.string.result_ready_title)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Text(
                            text = "${formatDurationMs(resultClip.originalDurationMs)} → ${formatDurationMs(resultClip.outputDurationMs)} · Saved in My Clips",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                        // Output Resolution & Render Speed Stats Badges (wraps cleanly on narrow screens)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                                modifier = Modifier.testTag("result_resolution_badge"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = PurrMoIcons.HighQuality,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "${resultClip.width}×${resultClip.height} · ${resultClip.fps}fps",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                }
                            }
                            val benchmarkStats = ClipBenchmarkFormatter.format(
                                averageRenderFps = completedState.averageRenderFps,
                                renderElapsedMs = completedState.renderElapsedMs,
                                totalRenderedFrames = resultClip.totalRenderedFrames,
                            )
                            if (benchmarkStats != null) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                                    modifier = Modifier.testTag("result_speed_badge"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            imageVector = PurrMoIcons.Speed,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = benchmarkStats.compactSummary,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        if (completedState.wasFpsHardwareCapped) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("fps_hw_capped_notice"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = PurrMoIcons.HighQuality,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.fps_hw_capped_notice,
                                            completedState.requestedFps,
                                            resultClip.fps,
                                            resultClip.width,
                                            resultClip.height,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }
                        if (completedState.wasAudioDropped) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.error.copy(alpha = 0.28f),
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("audio_dropped_notice"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = PurrMoIcons.VolumeOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.audio_dropped_notice),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { onSaveToGallery(resultClip) },
                                enabled = !resultClip.savedToGallery,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .purrFocusRing(RoundedCornerShape(50))
                                    .testTag("result_save_gallery_button"),
                            ) {
                                Icon(
                                    imageVector = if (resultClip.savedToGallery) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        PurrMoIcons.SaveAlt
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (resultClip.savedToGallery) {
                                            R.string.action_saved_gallery
                                        } else {
                                            R.string.action_save_gallery
                                        },
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = { onShareClip(resultClip) },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .height(48.dp)
                                    .purrFocusRing(RoundedCornerShape(50))
                                    .testTag("result_share_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_share_clip))
                            }
                        }
                    }
                }
            }
        }

        // Error Banner (if rendering failed)
        if (uiState.renderState is RenderState.Error) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = uiState.renderState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onDismissError,
                        modifier = Modifier
                            .purrFocusRing(CircleShape)
                            .handHoverCursor(),
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                }
            }
        }
        }

        val controlsAndRenderPane: @Composable () -> Unit = {
        // Full Studio Control Deck Card
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // 1. Visual Trim Timeline (shown inline inside the Control Deck on phones/medium)
                if (!isTwoPane) {
                    TrimFilmstripBar(
                        thumbnails = video.filmstripThumbnails,
                        totalDurationMs = video.durationMs,
                        trimStartMs = uiState.trimStartMs,
                        trimEndMs = uiState.trimEndMs,
                        projectedOutputDurationMs = uiState.projectedOutputDurationMs,
                        onTrimChanged = { startMs, endMs -> onUpdateTrim(startMs, endMs, false) },
                        onScrubbingChanged = { scrubPos -> scrubPreviewMs = scrubPos },
                        onTrimCommitted = { startMs, endMs -> onUpdateTrim(startMs, endMs, true) },
                        onOpenTimeWheel = onOpenTrimWheel,
                        onWheelSeekDeltaMs = { deltaMs ->
                            onDispatchPlayerCommand(VideoStageCommand.SeekRelative(deltaMs))
                        },
                    )
                }

                // 2. Speed & FPS Boost Mode Presets
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.label_speed_preset),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SpeedPreset.entries.forEach { preset ->
                            val selected = uiState.speedPreset == preset
                            Surface(
                                onClick = { onSelectSpeed(preset) },
                                shape = RoundedCornerShape(20.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (selected) 0.dp else 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .purrFocusRing(RoundedCornerShape(20.dp))
                                    .testTag("speed_preset_${preset.name.lowercase()}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (preset.isFpsBoostOnly) {
                                            "FPS Boost"
                                        } else {
                                            preset.multiplierText
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.88f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                // 2.5 Cute Output Frame Rate (FPS Boost & High-FPS Slow-Mo)
                val targetFpsValue = uiState.resolvedTargetFps
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.label_target_fps),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (targetFpsValue > video.fps) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            modifier = Modifier.testTag("projected_fps_badge"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = PurrMoIcons.Pets,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = if (targetFpsValue != video.fps) {
                                        "${video.fps} → ${targetFpsValue} fps"
                                    } else {
                                        "${targetFpsValue} fps"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (targetFpsValue > video.fps) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                )
                            }
                        }
                    }

                    val standardFpsPresets = remember {
                        TargetFpsPreset.entries.filter { it != TargetFpsPreset.CUSTOM }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        standardFpsPresets.forEach { preset ->
                            val selected = uiState.targetFpsPreset == preset
                            val cappedAtFps = uiState.hardwareProfile?.let {
                                DeviceHardwareInspector.cappedFpsForPreset(
                                    preset = preset,
                                    sourceFps = video.fps,
                                    maxHardwareFps = currentMaxHwFps,
                                )
                            }
                            val isHardwareCapped = cappedAtFps != null
                            val subtitleText = when {
                                cappedAtFps != null -> stringResource(R.string.fps_chip_cap_hint, cappedAtFps)
                                preset == TargetFpsPreset.MATCH_SOURCE -> "${video.fps} fps"
                                else -> preset.cuteHint
                            }
                            val presetIcon = when {
                                isHardwareCapped -> PurrMoIcons.Pets
                                preset == TargetFpsPreset.MATCH_SOURCE -> null
                                preset == TargetFpsPreset.FPS_60 -> PurrMoIcons.Pets
                                preset == TargetFpsPreset.FPS_120 -> PurrMoIcons.AutoAwesome
                                preset == TargetFpsPreset.FPS_240 -> PurrMoIcons.Bolt
                                else -> null
                            }
                            val subtitleColor = when {
                                selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiary
                                selected -> MaterialTheme.colorScheme.primary
                                isHardwareCapped -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Surface(
                                onClick = { onSelectTargetFps(preset) },
                                shape = RoundedCornerShape(18.dp),
                                color = when {
                                    selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
                                    selected -> MaterialTheme.colorScheme.primaryContainer
                                    isHardwareCapped -> MaterialTheme.colorScheme.surfaceContainerLow
                                    else -> MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = when {
                                        selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiary
                                        selected -> MaterialTheme.colorScheme.primary
                                        isHardwareCapped -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .purrFocusRing(RoundedCornerShape(18.dp))
                                    .testTag("target_fps_${preset.name.lowercase()}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = preset.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = when {
                                            selected && isHardwareCapped -> MaterialTheme.colorScheme.onTertiaryContainer
                                            selected -> MaterialTheme.colorScheme.onPrimaryContainer
                                            isHardwareCapped -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        if (presetIcon != null) {
                                            Icon(
                                                imageVector = presetIcon,
                                                contentDescription = null,
                                                tint = subtitleColor,
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                        Text(
                                            text = subtitleText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = subtitleColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val customCappedAtFps = uiState.hardwareProfile?.let {
                        DeviceHardwareInspector.cappedFpsForPreset(
                            preset = TargetFpsPreset.CUSTOM,
                            sourceFps = video.fps,
                            maxHardwareFps = currentMaxHwFps,
                            customTargetFps = uiState.customTargetFps,
                        )
                    }
                    CustomFpsSelectorCard(
                        selected = uiState.targetFpsPreset == TargetFpsPreset.CUSTOM,
                        customFps = uiState.customTargetFps,
                        deviceDisplayRefreshHz = uiState.deviceDisplayRefreshHz,
                        cappedAtFps = customCappedAtFps,
                        onSelectCustom = { onSelectTargetFps(TargetFpsPreset.CUSTOM) },
                        onUpdateCustomFps = onUpdateCustomTargetFps,
                        onTextInputFocusChanged = onTextInputFocusChanged,
                    )

                    HardwareStatusPill(
                        profile = uiState.hardwareProfile,
                        outputWidth = projectedOutW,
                        outputHeight = projectedOutH,
                        currentMaxFps = currentMaxHwFps,
                        onClick = onOpenHardwareInfo,
                    )

                    if (uiState.speedPreset.isFpsBoostOnly && video.fps >= targetFpsValue) {
                        Text(
                            text = stringResource(R.string.fps_already_smooth_hint, video.fps),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // 3. Optical-Flow Smoothness Preset
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.label_smoothness_quality),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SmoothnessPreset.entries.forEach { preset ->
                            val selected = uiState.smoothnessPreset == preset
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectSmoothness(preset) },
                                label = {
                                    Text(
                                        text = preset.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .purrFocusRing(CircleShape)
                                    .testTag("smoothness_${preset.name.lowercase()}"),
                            )
                        }
                    }
                }

                // 3.25 Render Engine Mode (Hybrid CPU+GPU vs Zero-Copy GPU) + Adaptive Thermal Mode
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.label_render_engine),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (uiState.renderEngineMode == RenderEngineMode.ZERO_COPY_GPU) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            modifier = Modifier.testTag("render_engine_active_badge"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (uiState.renderEngineMode == RenderEngineMode.ZERO_COPY_GPU) {
                                        PurrMoIcons.Bolt
                                    } else {
                                        PurrMoIcons.Memory
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = uiState.renderEngineMode.shortBadge,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (uiState.renderEngineMode == RenderEngineMode.ZERO_COPY_GPU) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RenderEngineMode.entries.forEach { mode ->
                            val selected = uiState.renderEngineMode == mode
                            val titleRes = if (mode == RenderEngineMode.HYBRID_CPU_GPU) {
                                R.string.engine_hybrid_title
                            } else {
                                R.string.engine_zerocopy_title
                            }
                            val hintRes = if (mode == RenderEngineMode.HYBRID_CPU_GPU) {
                                R.string.engine_hybrid_hint
                            } else {
                                R.string.engine_zerocopy_hint
                            }
                            Surface(
                                onClick = { onSelectRenderEngine(mode) },
                                shape = RoundedCornerShape(18.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .purrFocusRing(RoundedCornerShape(18.dp))
                                    .testTag("render_engine_${mode.name.lowercase()}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (mode == RenderEngineMode.ZERO_COPY_GPU) {
                                                PurrMoIcons.Bolt
                                            } else {
                                                PurrMoIcons.Memory
                                            },
                                            contentDescription = null,
                                            tint = if (selected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = stringResource(titleRes),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(hintRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Contextual GPU Thermal Control — smoothly revealed when Zero-Copy (GPU) is active
                    AnimatedVisibility(
                        visible = uiState.renderEngineMode == RenderEngineMode.ZERO_COPY_GPU,
                        enter = fadeIn() + expandVertically(
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        ),
                        exit = fadeOut() + shrinkVertically(
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        ),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gpu_thermal_panel"),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.label_gpu_thermal_mode),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    GpuThermalMode.entries.forEach { thermal ->
                                        val selected = uiState.gpuThermalMode == thermal
                                        val titleRes = if (thermal == GpuThermalMode.SMART_THERMAL) {
                                            R.string.thermal_smart_title
                                        } else {
                                            R.string.thermal_uncapped_title
                                        }
                                        val hintRes = if (thermal == GpuThermalMode.SMART_THERMAL) {
                                            R.string.thermal_smart_hint
                                        } else {
                                            R.string.thermal_uncapped_hint
                                        }
                                        Surface(
                                            onClick = { onSelectGpuThermalMode(thermal) },
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (selected) {
                                                if (thermal == GpuThermalMode.SMART_THERMAL) {
                                                    MaterialTheme.colorScheme.tertiaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                }
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerLow
                                            },
                                            border = BorderStroke(
                                                width = if (selected) 1.5.dp else 1.dp,
                                                color = if (selected) {
                                                    if (thermal == GpuThermalMode.SMART_THERMAL) {
                                                        MaterialTheme.colorScheme.tertiary
                                                    } else {
                                                        MaterialTheme.colorScheme.primary
                                                    }
                                                } else {
                                                    MaterialTheme.colorScheme.outlineVariant
                                                },
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 52.dp)
                                                .purrFocusRing(RoundedCornerShape(16.dp))
                                                .testTag("gpu_thermal_${thermal.name.lowercase()}"),
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center,
                                            ) {
                                                Text(
                                                    text = stringResource(titleRes),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (selected) {
                                                        if (thermal == GpuThermalMode.SMART_THERMAL) {
                                                            MaterialTheme.colorScheme.onTertiaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                        }
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = stringResource(hintRes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (selected) {
                                                        if (thermal == GpuThermalMode.SMART_THERMAL) {
                                                            MaterialTheme.colorScheme.tertiary
                                                        } else {
                                                            MaterialTheme.colorScheme.primary
                                                        }
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = stringResource(
                                        if (uiState.gpuThermalMode == GpuThermalMode.SMART_THERMAL) {
                                            R.string.thermal_smart_note
                                        } else {
                                            R.string.thermal_uncapped_note
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // 3.5 Output Quality & Resolution Tier (Compact / Full HD / Original)
                val (projectedW, projectedH) = remember(
                    video.width,
                    video.height,
                    video.rotation,
                    uiState.outputQuality,
                ) {
                    OutputResolutionHelper.resolveDisplayDimensions(
                        rawWidth = video.width,
                        rawHeight = video.height,
                        rotation = video.rotation,
                        preset = uiState.outputQuality,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.label_output_quality),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.testTag("projected_resolution_badge"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = PurrMoIcons.HighQuality,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = "${projectedW}×${projectedH}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutputQualityPreset.entries.forEach { preset ->
                            val selected = uiState.outputQuality == preset
                            Surface(
                                onClick = { onSelectOutputQuality(preset) },
                                shape = RoundedCornerShape(18.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .purrFocusRing(RoundedCornerShape(18.dp))
                                    .testTag("output_quality_${preset.name.lowercase()}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = preset.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = preset.shortHint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. Soundtrack Toggle (Audio ON by default; preserves all detected audio tracks)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.label_audio_track),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val audioBadges = video.audioTracks.mapNotNull { it.languageBadge }.distinct()
                        if (audioBadges.isNotEmpty()) {
                            TrackLanguageBadgeRow(badges = audioBadges)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val audioTrackCount = video.audioTracks.size
                        FilterChip(
                            selected = !uiState.muteAudio && video.hasAudio,
                            enabled = video.hasAudio,
                            onClick = { onSetMuteAudio(false) },
                            leadingIcon = {
                                Icon(
                                    imageVector = PurrMoIcons.VolumeUp,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = when {
                                        !video.hasAudio -> stringResource(R.string.audio_no_audio_label)
                                        audioTrackCount > 1 -> stringResource(R.string.audio_keep_all_tracks, audioTrackCount)
                                        uiState.speedPreset.isFpsBoostOnly -> stringResource(R.string.audio_original_label)
                                        else -> stringResource(R.string.audio_slowmo_label)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .purrFocusRing(CircleShape)
                                .handHoverCursor(enabled = video.hasAudio)
                                .testTag("audio_keep_chip"),
                        )
                        FilterChip(
                            selected = uiState.muteAudio || !video.hasAudio,
                            onClick = { onSetMuteAudio(true) },
                            leadingIcon = {
                                Icon(
                                    imageVector = PurrMoIcons.VolumeOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.audio_mute_label),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .purrFocusRing(CircleShape)
                                .handHoverCursor()
                                .testTag("audio_mute_chip"),
                        )
                    }
                    if (!uiState.muteAudio && video.audioTracks.isNotEmpty()) {
                        val namedLabels = video.audioTracks.mapNotNull { it.trackName }.take(4)
                        val hintText = when {
                            namedLabels.isNotEmpty() -> {
                                val overflow = (video.audioTracks.size - namedLabels.size).coerceAtLeast(0)
                                val joined = namedLabels.joinToString(" · ") + if (overflow > 0) " · +$overflow" else ""
                                stringResource(R.string.audio_tracks_named_hint, joined)
                            }
                            video.audioTracks.size > 1 ->
                                stringResource(R.string.audio_tracks_detected_hint, video.audioTracks.size)
                            else -> null
                        }
                        if (hintText != null) {
                            Text(
                                text = hintText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 5. Soft Subtitles Toggle (auto-revealed whenever embedded text or bitmap subtitles exist)
                AnimatedVisibility(
                    visible = video.hasSubtitles || video.bitmapSubtitleCount > 0,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.label_subtitles),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            val subtitleBadges = video.subtitleTracks.mapNotNull { it.languageBadge }.distinct()
                            if (subtitleBadges.isNotEmpty()) {
                                TrackLanguageBadgeRow(badges = subtitleBadges)
                            }
                        }
                        if (video.hasSubtitles) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                FilterChip(
                                    selected = uiState.preserveSubtitles,
                                    onClick = { onSetPreserveSubtitles(true) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = PurrMoIcons.Subtitles,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(
                                                R.string.subtitles_keep_label,
                                                video.subtitleTracks.size,
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .purrFocusRing(CircleShape)
                                        .handHoverCursor()
                                        .testTag("subtitles_keep_chip"),
                                )
                                FilterChip(
                                    selected = !uiState.preserveSubtitles,
                                    onClick = { onSetPreserveSubtitles(false) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = PurrMoIcons.SubtitlesOff,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(R.string.subtitles_off_label),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .purrFocusRing(CircleShape)
                                        .handHoverCursor()
                                        .testTag("subtitles_off_chip"),
                                )
                            }
                            if (uiState.preserveSubtitles) {
                                Text(
                                    text = stringResource(R.string.subtitles_soft_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (video.bitmapSubtitleCount > 0) {
                            Text(
                                text = stringResource(
                                    R.string.subtitles_bitmap_skipped_note,
                                    video.bitmapSubtitleCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Primary Create PurrMo / Boost FPS / Add to Queue Action Button (never blocks the user!)
        val isQueueActive = uiState.renderState is RenderState.Rendering
        val primaryCtaLabel = when {
            isQueueActive && uiState.speedPreset.isFpsBoostOnly ->
                "${stringResource(R.string.action_add_to_queue)} · ${uiState.resolvedTargetFps}fps Boost"
            isQueueActive ->
                "${stringResource(R.string.action_add_to_queue)} · ${uiState.speedPreset.label} · ${uiState.resolvedTargetFps}fps"
            uiState.speedPreset.isFpsBoostOnly ->
                "${stringResource(R.string.action_boost_fps, uiState.resolvedTargetFps)} · ${uiState.outputQuality.displayName}"
            uiState.targetFpsPreset != TargetFpsPreset.MATCH_SOURCE ->
                "${stringResource(R.string.action_create_purrmo)} · ${uiState.speedPreset.label} · ${uiState.resolvedTargetFps}fps"
            else ->
                "${stringResource(R.string.action_create_purrmo)} · ${uiState.speedPreset.label} · ${uiState.outputQuality.displayName}"
        }
        Button(
            onClick = onStartRender,
            enabled = !uiState.isLoadingVideo,
            shape = RoundedCornerShape(50),
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .purrFocusRing(RoundedCornerShape(50))
                .handHoverCursor(enabled = !uiState.isLoadingVideo)
                .testTag("create_purrmo_button"),
        ) {
            Icon(
                imageVector = if (isQueueActive) {
                    PurrMoIcons.PlaylistAdd
                } else {
                    PurrMoIcons.AutoAwesome
                },
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = primaryCtaLabel,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        }

        Column(
            modifier = Modifier
                .widthIn(max = if (isTwoPane) 1280.dp else 660.dp)
                .fillMaxSize(),
        ) {
            StudioEditorHeaderBar(
                title = video.displayName,
                metadataSummary = "${video.displayWidth}×${video.displayHeight} · ${video.fps} fps",
                isCompactLandscape = isCompactLandscape,
                showInlineLandscapeMeta = showInlineLandscapeMeta,
                isTwoPane = isTwoPane,
                onBackToHome = onBackToHome,
                onChangeVideo = onChangeVideo,
            )

            if (isTwoPane) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(
                            horizontal = 20.dp,
                            vertical = if (isCompactLandscape) 8.dp else 12.dp,
                        )
                        .testTag("studio_two_pane_layout"),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.49f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(if (isCompactLandscape) 10.dp else 14.dp),
                    ) {
                        previewAndResultPane()
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    Column(
                        modifier = Modifier
                            .weight(0.51f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(if (isCompactLandscape) 12.dp else 16.dp),
                    ) {
                        controlsAndRenderPane()
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    previewAndResultPane()
                    controlsAndRenderPane()
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun StudioEditorHeaderBar(
    title: String,
    metadataSummary: String,
    isCompactLandscape: Boolean,
    showInlineLandscapeMeta: Boolean,
    isTwoPane: Boolean,
    onBackToHome: () -> Unit,
    onChangeVideo: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (isTwoPane) 20.dp else 14.dp,
                vertical = if (isCompactLandscape) 2.dp else 6.dp,
            )
            .testTag("studio_editor_header_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isCompactLandscape) 8.dp else 10.dp),
    ) {
        IconButton(
            onClick = onBackToHome,
            modifier = Modifier
                .purrFocusRing(CircleShape)
                .handHoverCursor()
                .testTag("editor_back_button"),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.action_close),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }

        if (showInlineLandscapeMeta) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                ),
            ) {
                Text(
                    text = metadataSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        } else {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = if (isCompactLandscape) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.titleLarge
                    },
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = metadataSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        FilledTonalButton(
            onClick = onChangeVideo,
            shape = CircleShape,
            contentPadding = PaddingValues(
                horizontal = if (isCompactLandscape) 12.dp else 14.dp,
                vertical = if (isCompactLandscape) 6.dp else 8.dp,
            ),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .purrFocusRing(CircleShape)
                .handHoverCursor()
                .testTag("change_video_button"),
        ) {
            Icon(
                imageVector = PurrMoIcons.SwapHoriz,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.action_change_video),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun TrackLanguageBadgeRow(
    badges: List<String>,
    modifier: Modifier = Modifier,
) {
    val visible = badges.take(3)
    val overflow = (badges.size - visible.size).coerceAtLeast(0)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        visible.forEach { code ->
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = code,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        if (overflow > 0) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Text(
                    text = "+$overflow",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
    }
}

