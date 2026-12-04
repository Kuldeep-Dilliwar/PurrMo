package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ClipRepository
import com.example.data.PurrMoDatabase
import com.example.engine.IncomingVideoRequest
import com.example.engine.MediaExportHelper
import com.example.engine.SharedVideoIntentParser
import com.example.engine.TrimBoundTarget
import com.example.service.PurrMoNotifications
import com.example.service.RenderQueueSnapshot
import com.example.ui.components.AboutLicensesSheet
import com.example.ui.components.CatEarBrandMark
import com.example.ui.components.PurrMoIcons
import com.example.ui.components.RenderQueueSheet
import com.example.ui.components.TrimTimeWheelBottomSheet
import com.example.ui.components.strawberryMilkAtmosphere
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.PurrMoTheme
import com.example.ui.viewmodel.PurrMoViewModel
import com.example.ui.viewmodel.RenderState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.roundToInt

enum class PurrMoDestination {
    STUDIO,
    MY_CLIPS,
}

class MainActivity : ComponentActivity() {

    private val notificationClipIdFlow = MutableStateFlow<Long?>(null)
    private val openMyClipsFlow = MutableStateFlow(false)
    private val openQueueSheetFlow = MutableStateFlow(false)
    private val incomingSharedVideoFlow = MutableStateFlow<IncomingVideoRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PurrMoNotifications.ensureChannels(this)
        // Only consume a share/view intent on fresh launch so screen rotation doesn't wipe edits
        handleIncomingIntent(intent, allowSharedVideo = savedInstanceState == null)

        val database = PurrMoDatabase.getInstance(applicationContext)
        val repository = ClipRepository(
            dao = database.slowMoClipDao(),
            clipsDirectory = MediaExportHelper.getClipsDirectory(applicationContext),
        )
        val viewModelFactory = PurrMoViewModel.provideFactory(application, repository)

        setContent {
            val viewModel: PurrMoViewModel = viewModel(factory = viewModelFactory)
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val savedClips by viewModel.savedClips.collectAsStateWithLifecycle()
            val queueSnapshot by viewModel.queueSnapshot.collectAsStateWithLifecycle()
            val notificationClipId by notificationClipIdFlow.collectAsStateWithLifecycle()
            val openMyClips by openMyClipsFlow.collectAsStateWithLifecycle()
            val openQueueSheet by openQueueSheetFlow.collectAsStateWithLifecycle()
            val incomingSharedVideo by incomingSharedVideoFlow.collectAsStateWithLifecycle()

            PurrMoTheme(darkTheme = uiState.darkThemeEnabled) {
                PurrMoAppShell(
                    viewModel = viewModel,
                    uiState = uiState,
                    savedClips = savedClips,
                    queueSnapshot = queueSnapshot,
                    notificationClipId = notificationClipId,
                    openMyClipsRequested = openMyClips,
                    openQueueSheetRequested = openQueueSheet,
                    incomingSharedVideo = incomingSharedVideo,
                    onConsumeNotificationClip = { notificationClipIdFlow.value = null },
                    onConsumeOpenMyClips = { openMyClipsFlow.value = false },
                    onConsumeOpenQueueSheet = { openQueueSheetFlow.value = false },
                    onConsumeSharedVideo = { incomingSharedVideoFlow.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent, allowSharedVideo = true)
    }

    private fun handleIncomingIntent(intent: Intent?, allowSharedVideo: Boolean) {
        var consumedAction = false
        val clipId = intent?.getLongExtra(PurrMoNotifications.EXTRA_OPEN_CLIP_ID, -1L) ?: -1L
        if (clipId > 0L) {
            notificationClipIdFlow.value = clipId
            consumedAction = true
        }
        if (intent?.getBooleanExtra(PurrMoNotifications.EXTRA_OPEN_MY_CLIPS, false) == true) {
            openMyClipsFlow.value = true
            consumedAction = true
        }
        if (intent?.getBooleanExtra(PurrMoNotifications.EXTRA_OPEN_QUEUE_SHEET, false) == true) {
            openQueueSheetFlow.value = true
            consumedAction = true
        }
        if (allowSharedVideo) {
            val privateRoots = listOfNotNull(
                applicationInfo?.dataDir,
                filesDir?.path,
                cacheDir?.path,
            )
            val sharedRequest = SharedVideoIntentParser.extractIncomingVideo(intent, privateRoots)
            if (sharedRequest != null) {
                incomingSharedVideoFlow.value = sharedRequest
                consumedAction = true
            }
        }
        // Clear consumed share/notification intent extras so switching back from Android
        // Recents or rotating the screen never replays an old clip or notification jump.
        if (consumedAction) {
            setIntent(Intent(this, MainActivity::class.java).apply { action = Intent.ACTION_MAIN })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PurrMoAppShell(
    viewModel: PurrMoViewModel,
    uiState: com.example.ui.viewmodel.StudioUiState,
    savedClips: List<com.example.data.SlowMoClipEntity>,
    queueSnapshot: RenderQueueSnapshot,
    notificationClipId: Long?,
    openMyClipsRequested: Boolean,
    openQueueSheetRequested: Boolean,
    incomingSharedVideo: IncomingVideoRequest?,
    onConsumeNotificationClip: () -> Unit,
    onConsumeOpenMyClips: () -> Unit,
    onConsumeOpenQueueSheet: () -> Unit,
    onConsumeSharedVideo: () -> Unit,
) {
    var activeTab by rememberSaveable { mutableStateOf(PurrMoDestination.STUDIO) }
    var pendingDetailClipId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showAboutSheet by rememberSaveable { mutableStateOf(false) }
    var wheelPickerTarget by remember(uiState.sourceVideo?.uri) { mutableStateOf<TrimBoundTarget?>(null) }
    var livePlayheadMs by remember(uiState.sourceVideo?.uri) { mutableLongStateOf(0L) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(notificationClipId) {
        if (notificationClipId != null && notificationClipId > 0L) {
            showQueueSheet = false
            pendingDetailClipId = notificationClipId
            activeTab = PurrMoDestination.MY_CLIPS
            onConsumeNotificationClip()
        }
    }

    LaunchedEffect(openMyClipsRequested) {
        if (openMyClipsRequested) {
            showQueueSheet = false
            activeTab = PurrMoDestination.MY_CLIPS
            onConsumeOpenMyClips()
        }
    }

    LaunchedEffect(openQueueSheetRequested) {
        if (openQueueSheetRequested) {
            viewModel.minimizeRenderDialog()
            showQueueSheet = true
            onConsumeOpenQueueSheet()
        }
    }

    LaunchedEffect(incomingSharedVideo?.eventId) {
        val request = incomingSharedVideo
        if (request != null) {
            showQueueSheet = false
            activeTab = PurrMoDestination.STUDIO
            viewModel.loadSharedVideo(request.uri)
            onConsumeSharedVideo()
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val message = uiState.snackbarMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeSnackbar()
        }
    }

    if (activeTab == PurrMoDestination.MY_CLIPS) {
        BackHandler { activeTab = PurrMoDestination.STUDIO }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .strawberryMilkAtmosphere(),
    ) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
                    ),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CatEarBrandMark(size = 34.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.tagline_studio),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showAboutSheet = true },
                            modifier = Modifier.testTag("about_licenses_button"),
                        ) {
                            Icon(
                                imageVector = PurrMoIcons.Info,
                                contentDescription = stringResource(R.string.cd_about_licenses),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(
                            onClick = viewModel::toggleDarkTheme,
                            modifier = Modifier.testTag("toggle_theme_button"),
                        ) {
                            Icon(
                                imageVector = if (uiState.darkThemeEnabled) {
                                    PurrMoIcons.LightMode
                                } else {
                                    PurrMoIcons.DarkMode
                                },
                                contentDescription = stringResource(R.string.cd_toggle_theme),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                )
            },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 3.dp,
                    ) {
                        NavigationBarItem(
                            selected = activeTab == PurrMoDestination.STUDIO,
                            onClick = { activeTab = PurrMoDestination.STUDIO },
                            icon = {
                                Icon(
                                    imageVector = if (activeTab == PurrMoDestination.STUDIO) {
                                        PurrMoIcons.AutoAwesome
                                    } else {
                                        PurrMoIcons.AutoAwesomeOutlined
                                    },
                                    contentDescription = stringResource(R.string.nav_studio),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_studio)) },
                            modifier = Modifier.testTag("nav_studio_tab"),
                        )
                        NavigationBarItem(
                            selected = activeTab == PurrMoDestination.MY_CLIPS,
                            onClick = { activeTab = PurrMoDestination.MY_CLIPS },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (savedClips.isNotEmpty()) {
                                            Badge { Text("${savedClips.size}") }
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = if (activeTab == PurrMoDestination.MY_CLIPS) {
                                            PurrMoIcons.VideoLibrary
                                        } else {
                                            PurrMoIcons.VideoLibraryOutlined
                                        },
                                        contentDescription = stringResource(R.string.nav_my_clips),
                                    )
                                }
                            },
                            label = { Text(stringResource(R.string.nav_my_clips)) },
                            modifier = Modifier.testTag("nav_my_clips_tab"),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(top = 16.dp),
                        ) {
                            NavigationRailItem(
                                selected = activeTab == PurrMoDestination.STUDIO,
                                onClick = { activeTab = PurrMoDestination.STUDIO },
                                icon = {
                                    Icon(
                                        imageVector = if (activeTab == PurrMoDestination.STUDIO) {
                                            PurrMoIcons.AutoAwesome
                                        } else {
                                            PurrMoIcons.AutoAwesomeOutlined
                                        },
                                        contentDescription = stringResource(R.string.nav_studio),
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_studio)) },
                                modifier = Modifier.testTag("nav_studio_rail"),
                            )
                            NavigationRailItem(
                                selected = activeTab == PurrMoDestination.MY_CLIPS,
                                onClick = { activeTab = PurrMoDestination.MY_CLIPS },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (savedClips.isNotEmpty()) {
                                                Badge { Text("${savedClips.size}") }
                                            }
                                        },
                                    ) {
                                        Icon(
                                            imageVector = if (activeTab == PurrMoDestination.MY_CLIPS) {
                                                PurrMoIcons.VideoLibrary
                                            } else {
                                                PurrMoIcons.VideoLibraryOutlined
                                            },
                                            contentDescription = stringResource(R.string.nav_my_clips),
                                        )
                                    }
                                },
                                label = { Text(stringResource(R.string.nav_my_clips)) },
                                modifier = Modifier.testTag("nav_my_clips_rail"),
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    // Compact live Queue banner at top — tap anytime to open the Priority Queue Sheet
                    val activeJob = queueSnapshot.activeJob
                    val activeProgress = queueSnapshot.activeProgress
                        ?: (uiState.renderState as? RenderState.Rendering)?.progress
                    val showTopQueueBanner = (activeJob != null || queueSnapshot.pendingCount > 0) &&
                        (uiState.isRenderDialogMinimized || activeTab != PurrMoDestination.STUDIO)

                    AnimatedVisibility(
                        visible = showTopQueueBanner,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        val pct = ((activeProgress?.fraction ?: 0f) * 100f).roundToInt().coerceIn(0, 100)
                        val etaShort = com.example.engine.RenderProgressTracker.formatEtaShort(activeProgress?.estimatedRemainingMs)
                        val etaBannerSuffix = if (etaShort != null) " · $etaShort" else ""
                        val batchLabel = if (queueSnapshot.batchTotalCount > 1) {
                            "${queueSnapshot.currentBatchIndex}/${queueSnapshot.batchTotalCount}"
                        } else {
                            "$pct%"
                        }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 6.dp)
                                .clickable { showQueueSheet = true }
                                .testTag("background_render_banner"),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            imageVector = PurrMoIcons.Pets,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (activeJob != null) {
                                                "${activeJob.displayName} · $pct%$etaBannerSuffix"
                                            } else {
                                                "Weaving queue · $pct%$etaBannerSuffix"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                    ) {
                                        Text(
                                            text = if (queueSnapshot.pendingCount > 0) {
                                                "$batchLabel · +${queueSnapshot.pendingCount} queued"
                                            } else {
                                                stringResource(R.string.queue_tap_to_manage)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { (activeProgress?.fraction ?: 0f).coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(50)),
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (activeTab) {
                            PurrMoDestination.STUDIO -> StudioScreen(
                                uiState = uiState,
                                recentClips = savedClips,
                                queuedWaitingCount = queueSnapshot.pendingCount,
                                onPickVideo = viewModel::loadVideo,
                                onTrySampleClip = viewModel::loadSampleCatClip,
                                onUpdateTrim = viewModel::updateTrimRange,
                                onOpenTrimWheel = { target -> wheelPickerTarget = target },
                                onPlayheadChanged = { posMs -> livePlayheadMs = posMs },
                                onSelectSpeed = viewModel::selectSpeedPreset,
                                onSelectTargetFps = viewModel::selectTargetFps,
                                onSelectSmoothness = viewModel::selectSmoothnessPreset,
                                onSelectRenderEngine = viewModel::selectRenderEngineMode,
                                onSelectGpuThermalMode = viewModel::selectGpuThermalMode,
                                onSelectOutputQuality = viewModel::selectOutputQuality,
                                onSetMuteAudio = viewModel::setMuteAudio,
                                onSetPreserveSubtitles = viewModel::setPreserveSubtitles,
                                onSetPreviewMode = viewModel::setPreviewMode,
                                onStartRender = viewModel::startRender,
                                onMinimizeRender = viewModel::minimizeRenderDialog,
                                onCancelRender = viewModel::cancelRender,
                                onDismissError = viewModel::dismissRenderError,
                                onClearVideo = viewModel::clearSourceVideo,
                                onSaveToGallery = viewModel::saveClipToAndroidGallery,
                                onOpenGalleryTab = { activeTab = PurrMoDestination.MY_CLIPS },
                                onSelectRecentClip = { clip ->
                                    pendingDetailClipId = clip.id
                                    activeTab = PurrMoDestination.MY_CLIPS
                                },
                            )

                            PurrMoDestination.MY_CLIPS -> GalleryScreen(
                                clips = savedClips,
                                initialSelectedClipId = pendingDetailClipId,
                                onClearInitialSelectedClip = { pendingDetailClipId = null },
                                onGoToStudio = { activeTab = PurrMoDestination.STUDIO },
                                onSaveToGallery = viewModel::saveClipToAndroidGallery,
                                onRenameClip = viewModel::renameClip,
                                onDeleteClip = viewModel::deleteClip,
                            )
                        }
                    }
                }
            }
        }

        if (showQueueSheet) {
            RenderQueueSheet(
                snapshot = queueSnapshot,
                onDismiss = { showQueueSheet = false },
                onMoveUp = viewModel::moveQueuedJobUp,
                onMoveDown = viewModel::moveQueuedJobDown,
                onBumpToNext = viewModel::moveQueuedJobToNext,
                onRemoveQueued = viewModel::removeQueuedJob,
                onCancelCurrent = viewModel::cancelRender,
                onCancelAll = {
                    viewModel.cancelAllRenders()
                    showQueueSheet = false
                },
                onOpenCompletedClip = { clip ->
                    pendingDetailClipId = clip.id
                    activeTab = PurrMoDestination.MY_CLIPS
                },
            )
        }

        if (showAboutSheet) {
            AboutLicensesSheet(onDismiss = { showAboutSheet = false })
        }

        // Full-screen in-Activity overlay for Purr-cise Time Wheel so it uses MainActivity's
        // exact edge-to-edge WindowInsets.navigationBars and never hides behind the gesture bar.
        val activeSourceVideo = uiState.sourceVideo
        val activeWheelTarget = wheelPickerTarget
        if (activeSourceVideo != null && activeWheelTarget != null) {
            TrimTimeWheelBottomSheet(
                videoUri = activeSourceVideo.uri,
                totalDurationMs = activeSourceVideo.durationMs,
                initialStartMs = uiState.trimStartMs,
                initialEndMs = uiState.trimEndMs,
                initialTarget = activeWheelTarget,
                currentPlayheadMs = livePlayheadMs,
                speedFactor = uiState.speedPreset.factor,
                onApplyTrim = { startMs, endMs ->
                    viewModel.updateTrimRange(startMs, endMs, isCommitted = true)
                },
                onDismiss = { wheelPickerTarget = null },
            )
        }
    }
}
