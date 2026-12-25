package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ClipRepository
import com.example.data.PurrMoDatabase
import com.example.data.SlowMoClipEntity
import com.example.engine.IncomingVideoRequest
import com.example.engine.MediaExportHelper
import com.example.engine.SharedVideoIntentParser
import com.example.engine.TrimBoundTarget
import com.example.engine.TrimTimeWheelHelper
import com.example.service.PurrMoNotifications
import com.example.service.RenderQueueSnapshot
import com.example.ui.components.AboutLicensesSheet
import com.example.ui.components.CatEarBrandMark
import com.example.ui.components.FullscreenPlayerRequest
import com.example.ui.components.FullscreenVideoPlayerOverlay
import com.example.ui.components.HardwareInfoBottomSheet
import com.example.ui.components.LocalIsTelevisionMode
import com.example.ui.components.PurrMoIcons
import com.example.ui.components.PurrTooltipBox
import com.example.ui.components.PurrTooltipHost
import com.example.ui.components.RenderQueueSheet
import com.example.ui.components.TrimTimeWheelBottomSheet
import com.example.ui.components.VideoStageCommand
import com.example.ui.components.VideoStageCommandEvent
import com.example.ui.components.handHoverCursor
import com.example.ui.components.isAndroidTelevision
import com.example.ui.components.purrBackgroundFocusLock
import com.example.ui.components.purrFocusRing
import com.example.ui.components.strawberryMilkAtmosphere
import com.example.ui.components.toShortcutKeyOrNull
import com.example.ui.input.StudioShortcutAction
import com.example.ui.input.StudioShortcutResolver
import com.example.ui.screens.ClipDetailPlayerOverlay
import com.example.ui.screens.DeleteClipConfirmDialog
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.RenameClipDialog
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.PurrMoTheme
import com.example.ui.viewmodel.PurrMoViewModel
import com.example.ui.viewmodel.RenderState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Allow 3-button navigation bar to blend seamlessly with PurrMo's bottom bar
            window.isNavigationBarContrastEnforced = false
        }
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

            val view = LocalView.current
            val darkThemeEnabled = uiState.darkThemeEnabled
            SideEffect {
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkThemeEnabled
                insetsController.isAppearanceLightNavigationBars = !darkThemeEnabled
            }

            PurrMoTheme(darkTheme = darkThemeEnabled) {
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
                noBackupFilesDir?.path,
                codeCacheDir?.path,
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
    val context = LocalContext.current
    val isTelevisionMode = remember(context) { isAndroidTelevision(context) }
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val rootFocusRequester = remember { FocusRequester() }

    var activeTab by rememberSaveable { mutableStateOf(PurrMoDestination.STUDIO) }
    var pendingDetailClipId by rememberSaveable { mutableStateOf<Long?>(null) }
    var clipPendingRename by remember { mutableStateOf<SlowMoClipEntity?>(null) }
    var clipPendingDelete by remember { mutableStateOf<SlowMoClipEntity?>(null) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showAboutSheet by rememberSaveable { mutableStateOf(false) }
    var showHardwareInfoSheet by rememberSaveable { mutableStateOf(false) }
    var wheelPickerTarget by remember(uiState.sourceVideo?.uri) { mutableStateOf<TrimBoundTarget?>(null) }
    var fullscreenRequest by remember { mutableStateOf<FullscreenPlayerRequest?>(null) }
    var fullscreenResumePositions by remember { mutableStateOf<Map<Uri, Long>>(emptyMap()) }
    var livePlayheadMs by remember(uiState.sourceVideo?.uri) { mutableLongStateOf(0L) }
    var isTextInputFocused by remember { mutableStateOf(false) }
    var playerCommandSeq by remember { mutableLongStateOf(0L) }
    var playerCommand by remember { mutableStateOf<VideoStageCommandEvent?>(null) }
    var renderShortcutSignal by remember { mutableLongStateOf(0L) }
    var pendingDocumentExportClip by remember { mutableStateOf<SlowMoClipEntity?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val activeDetailClip = remember(savedClips, pendingDetailClipId) {
        savedClips.firstOrNull { it.id == pendingDetailClipId }
    }
    val activeDetailUri = remember(activeDetailClip?.filePath) {
        activeDetailClip?.let { Uri.fromFile(File(it.filePath)) }
    }
    var lastStudioSourceUri by remember { mutableStateOf<Uri?>(uiState.sourceVideo?.uri) }
    LaunchedEffect(uiState.sourceVideo?.uri) {
        val currentUri = uiState.sourceVideo?.uri
        val previousUri = lastStudioSourceUri
        if (previousUri != null && previousUri != currentUri) {
            fullscreenResumePositions = fullscreenResumePositions - previousUri
        }
        lastStudioSourceUri = currentUri
    }
    var lastDetailClipUri by remember { mutableStateOf<Uri?>(activeDetailUri) }
    LaunchedEffect(activeDetailUri) {
        val previousUri = lastDetailClipUri
        if (previousUri != null && previousUri != activeDetailUri) {
            fullscreenResumePositions = fullscreenResumePositions - previousUri
        }
        lastDetailClipUri = activeDetailUri
    }
    val completedResultUri = remember(uiState.renderState) {
        (uiState.renderState as? RenderState.Completed)?.clip?.filePath?.let { Uri.fromFile(File(it)) }
    }
    var lastCompletedResultUri by remember { mutableStateOf<Uri?>(completedResultUri) }
    LaunchedEffect(completedResultUri) {
        val previousUri = lastCompletedResultUri
        if (previousUri != null && previousUri != completedResultUri) {
            fullscreenResumePositions = fullscreenResumePositions - previousUri
        }
        lastCompletedResultUri = completedResultUri
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4"),
    ) { destinationUri ->
        val clipToSave = pendingDocumentExportClip
        pendingDocumentExportClip = null
        if (clipToSave != null && destinationUri != null) {
            viewModel.saveClipToDocumentUri(clipToSave, destinationUri)
        }
    }

    fun handleSaveToGallery(clip: com.example.data.SlowMoClipEntity) {
        if (MediaExportHelper.shouldUseDocumentSavePicker()) {
            pendingDocumentExportClip = clip
            runCatching {
                createDocumentLauncher.launch(MediaExportHelper.buildExportFileName(clip.title))
            }.onFailure {
                pendingDocumentExportClip = null
                viewModel.saveClipToAndroidGallery(clip)
            }
        } else {
            viewModel.saveClipToAndroidGallery(clip)
        }
    }

    fun dispatchPlayerCommand(command: VideoStageCommand) {
        playerCommandSeq += 1L
        playerCommand = VideoStageCommandEvent(id = playerCommandSeq, command = command)
    }

    val isRenderBlockingDialogOpen = uiState.renderState is RenderState.Rendering && !uiState.isRenderDialogMinimized
    val hasAnyOverlayOpen = showQueueSheet ||
        showAboutSheet ||
        showHardwareInfoSheet ||
        wheelPickerTarget != null ||
        activeDetailClip != null ||
        clipPendingRename != null ||
        clipPendingDelete != null ||
        fullscreenRequest != null ||
        isRenderBlockingDialogOpen

    fun showTransientMessage(message: String) {
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(hasAnyOverlayOpen, activeTab, isTelevisionMode) {
        if (!isTelevisionMode && !hasAnyOverlayOpen && !isTextInputFocused) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(notificationClipId) {
        if (notificationClipId != null && notificationClipId > 0L) {
            showQueueSheet = false
            showHardwareInfoSheet = false
            pendingDetailClipId = notificationClipId
            activeTab = PurrMoDestination.MY_CLIPS
            onConsumeNotificationClip()
        }
    }

    LaunchedEffect(openMyClipsRequested) {
        if (openMyClipsRequested) {
            showQueueSheet = false
            showHardwareInfoSheet = false
            activeTab = PurrMoDestination.MY_CLIPS
            onConsumeOpenMyClips()
        }
    }

    LaunchedEffect(openQueueSheetRequested) {
        if (openQueueSheetRequested) {
            viewModel.minimizeRenderDialog()
            showHardwareInfoSheet = false
            showQueueSheet = true
            onConsumeOpenQueueSheet()
        }
    }

    LaunchedEffect(incomingSharedVideo?.eventId) {
        val request = incomingSharedVideo
        if (request != null) {
            showQueueSheet = false
            showHardwareInfoSheet = false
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

    CompositionLocalProvider(LocalIsTelevisionMode provides isTelevisionMode) {
    PurrTooltipHost(
        dismissTrigger = Triple(hasAnyOverlayOpen, activeTab, uiState.sourceVideo?.uri),
        modifier = Modifier.fillMaxSize(),
    ) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .strawberryMilkAtmosphere()
            .then(
                if (isTelevisionMode) {
                    Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
                } else {
                    Modifier
                },
            )
            .focusRequester(rootFocusRequester)
            .focusTarget()
            .onPreviewKeyEvent { keyEvent ->
                val action = StudioShortcutResolver.resolveStudioKey(
                    key = keyEvent.toShortcutKeyOrNull(),
                    isShiftPressed = keyEvent.isShiftPressed,
                    isCtrlOrMetaPressed = keyEvent.isCtrlPressed || keyEvent.isMetaPressed,
                    isTextInputFocused = isTextInputFocused,
                    isOnStudioTab = activeTab == PurrMoDestination.STUDIO,
                    hasActiveVideo = uiState.sourceVideo != null,
                    hasOverlayOpen = hasAnyOverlayOpen,
                    isTelevisionMode = isTelevisionMode,
                ) ?: return@onPreviewKeyEvent false

                when (action) {
                    StudioShortcutAction.DISMISS -> {
                        when {
                            clipPendingDelete != null -> clipPendingDelete = null
                            clipPendingRename != null -> clipPendingRename = null
                            fullscreenRequest != null -> fullscreenRequest = null
                            activeDetailClip != null -> pendingDetailClipId = null
                            wheelPickerTarget != null -> wheelPickerTarget = null
                            showHardwareInfoSheet -> showHardwareInfoSheet = false
                            showAboutSheet -> showAboutSheet = false
                            showQueueSheet -> showQueueSheet = false
                            isTextInputFocused -> focusManager.clearFocus()
                        }
                    }
                    StudioShortcutAction.TOGGLE_PLAY_PAUSE -> {
                        dispatchPlayerCommand(VideoStageCommand.TogglePlayPause)
                    }
                    StudioShortcutAction.SEEK_BACKWARD -> {
                        dispatchPlayerCommand(
                            VideoStageCommand.SeekRelative(-StudioShortcutResolver.SEEK_STEP_NORMAL_MS),
                        )
                    }
                    StudioShortcutAction.SEEK_FORWARD -> {
                        dispatchPlayerCommand(
                            VideoStageCommand.SeekRelative(StudioShortcutResolver.SEEK_STEP_NORMAL_MS),
                        )
                    }
                    StudioShortcutAction.SEEK_BACKWARD_FINE -> {
                        dispatchPlayerCommand(
                            VideoStageCommand.SeekRelative(-StudioShortcutResolver.SEEK_STEP_FINE_MS),
                        )
                    }
                    StudioShortcutAction.SEEK_FORWARD_FINE -> {
                        dispatchPlayerCommand(
                            VideoStageCommand.SeekRelative(StudioShortcutResolver.SEEK_STEP_FINE_MS),
                        )
                    }
                    StudioShortcutAction.SET_TRIM_START -> {
                        val video = uiState.sourceVideo ?: return@onPreviewKeyEvent false
                        val (nextStart, nextEnd) = TrimTimeWheelHelper.updateStartMs(
                            newStartMs = livePlayheadMs,
                            currentStartMs = uiState.trimStartMs,
                            currentEndMs = uiState.trimEndMs,
                            totalDurationMs = video.durationMs,
                        )
                        viewModel.updateTrimRange(nextStart, nextEnd, isCommitted = true)
                        val label = TrimTimeWheelHelper.formatClockTime(
                            ms = nextStart,
                            forceHours = TrimTimeWheelHelper.shouldShowHours(video.durationMs),
                            showMillis = true,
                        )
                        coroutineScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            snackbarHostState.showSnackbar(
                                context.getString(R.string.snackbar_shortcut_trim_in, label),
                            )
                        }
                    }
                    StudioShortcutAction.SET_TRIM_END -> {
                        val video = uiState.sourceVideo ?: return@onPreviewKeyEvent false
                        val (nextStart, nextEnd) = TrimTimeWheelHelper.updateEndMs(
                            newEndMs = livePlayheadMs,
                            currentStartMs = uiState.trimStartMs,
                            currentEndMs = uiState.trimEndMs,
                            totalDurationMs = video.durationMs,
                        )
                        viewModel.updateTrimRange(nextStart, nextEnd, isCommitted = true)
                        val label = TrimTimeWheelHelper.formatClockTime(
                            ms = nextEnd,
                            forceHours = TrimTimeWheelHelper.shouldShowHours(video.durationMs),
                            showMillis = true,
                        )
                        coroutineScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            snackbarHostState.showSnackbar(
                                context.getString(R.string.snackbar_shortcut_trim_out, label),
                            )
                        }
                    }
                    StudioShortcutAction.TOGGLE_MUTE -> {
                        if (uiState.sourceVideo?.hasAudio == true) {
                            viewModel.setMuteAudio(!uiState.muteAudio)
                        }
                    }
                    StudioShortcutAction.START_RENDER -> {
                        renderShortcutSignal += 1L
                    }
                }
                true
            },
    ) {
        val useNavigationRail = maxWidth >= 600.dp
        val isCompactLandscape = StudioShortcutResolver.isCompactLandscapeHeight(maxHeight.value.toInt())

        Box(
            modifier = Modifier
                .fillMaxSize()
                .purrBackgroundFocusLock(locked = hasAnyOverlayOpen),
        ) {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    expandedHeight = if (isCompactLandscape) {
                        48.dp
                    } else {
                        TopAppBarDefaults.TopAppBarExpandedHeight
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
                    ),
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CatEarBrandMark(size = if (isCompactLandscape) 26.dp else 34.dp)
                            Spacer(modifier = Modifier.width(if (isCompactLandscape) 8.dp else 10.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = if (isCompactLandscape) {
                                        MaterialTheme.typography.titleMedium
                                    } else {
                                        MaterialTheme.typography.titleLarge
                                    },
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!isCompactLandscape) {
                                    Text(
                                        text = stringResource(R.string.tagline_studio),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        PurrTooltipBox(
                            tooltipText = stringResource(R.string.tooltip_about_licenses),
                            modifier = Modifier.wrapContentSize(),
                        ) {
                            IconButton(
                                onClick = { showAboutSheet = true },
                                modifier = Modifier
                                    .purrFocusRing(RoundedCornerShape(50))
                                    .handHoverCursor()
                                    .testTag("about_licenses_button"),
                            ) {
                                Icon(
                                    imageVector = PurrMoIcons.Info,
                                    contentDescription = stringResource(R.string.cd_about_licenses),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        PurrTooltipBox(
                            tooltipText = stringResource(R.string.tooltip_toggle_theme),
                            modifier = Modifier.wrapContentSize(),
                        ) {
                            IconButton(
                                onClick = viewModel::toggleDarkTheme,
                                modifier = Modifier
                                    .purrFocusRing(RoundedCornerShape(50))
                                    .handHoverCursor()
                                    .testTag("toggle_theme_button"),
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
                            modifier = Modifier
                                .purrFocusRing(RoundedCornerShape(16.dp))
                                .testTag("nav_studio_tab"),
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
                            modifier = Modifier
                                .purrFocusRing(RoundedCornerShape(16.dp))
                                .testTag("nav_my_clips_tab"),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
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
                                modifier = Modifier
                                    .purrFocusRing(RoundedCornerShape(16.dp))
                                    .handHoverCursor()
                                    .testTag("nav_studio_rail"),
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
                                modifier = Modifier
                                    .purrFocusRing(RoundedCornerShape(16.dp))
                                    .handHoverCursor()
                                    .testTag("nav_my_clips_rail"),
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
                                .purrFocusRing(RoundedCornerShape(20.dp))
                                .handHoverCursor()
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
                                onUpdateCustomTargetFps = viewModel::updateCustomTargetFps,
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
                                onSaveToGallery = ::handleSaveToGallery,
                                onOpenGalleryTab = { activeTab = PurrMoDestination.MY_CLIPS },
                                onSelectRecentClip = { clip ->
                                    pendingDetailClipId = clip.id
                                    activeTab = PurrMoDestination.MY_CLIPS
                                },
                                onOpenHardwareInfo = { showHardwareInfoSheet = true },
                                onOpenFullscreen = { req -> fullscreenRequest = req },
                                isFullscreenActive = fullscreenRequest != null,
                                fullscreenResumePositions = fullscreenResumePositions,
                                onConsumeFullscreenResume = { uri ->
                                    fullscreenResumePositions = fullscreenResumePositions - uri
                                },
                                playerCommand = playerCommand,
                                onDispatchPlayerCommand = ::dispatchPlayerCommand,
                                onTextInputFocusChanged = { focused -> isTextInputFocused = focused },
                                renderShortcutSignal = renderShortcutSignal,
                                onShowSnackbar = ::showTransientMessage,
                            )

                            PurrMoDestination.MY_CLIPS -> GalleryScreen(
                                clips = savedClips,
                                onSelectClip = { clip -> pendingDetailClipId = clip.id },
                                onGoToStudio = { activeTab = PurrMoDestination.STUDIO },
                                onSaveToGallery = ::handleSaveToGallery,
                                onRequestRenameClip = { clip -> clipPendingRename = clip },
                                onRequestDeleteClip = { clip -> clipPendingDelete = clip },
                            )
                        }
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
            AboutLicensesSheet(
                onDismiss = { showAboutSheet = false },
                onInspectTempCache = viewModel::inspectTempCache,
                onClearTempCache = viewModel::clearTempCache,
            )
        }

        val hardwareProfile = uiState.hardwareProfile
        if (showHardwareInfoSheet && hardwareProfile != null) {
            val (outW, outH) = uiState.projectedOutputDimensions
            HardwareInfoBottomSheet(
                profile = hardwareProfile,
                outputWidth = outW,
                outputHeight = outH,
                currentMaxFps = uiState.currentMaxHardwareFps,
                onDismiss = { showHardwareInfoSheet = false },
            )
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

        // Full-screen in-Activity overlay for Clip Detail so it re-measures immediately from
        // MainActivity's live window bounds when returning from landscape fullscreen.
        val shareTitle = stringResource(R.string.share_chooser_title)
        val noShareTip = stringResource(
            if (isTelevisionMode) R.string.tv_no_share_app_tip else R.string.device_no_share_app_tip,
        )
        if (activeDetailClip != null && fullscreenRequest == null) {
            val detailUri = activeDetailUri
            ClipDetailPlayerOverlay(
                clip = activeDetailClip,
                onDismiss = { pendingDetailClipId = null },
                onSaveToGallery = { handleSaveToGallery(activeDetailClip) },
                onShare = {
                    val launched = MediaExportHelper.shareClip(
                        context,
                        File(activeDetailClip.filePath),
                        shareTitle,
                    )
                    if (!launched) {
                        showTransientMessage(noShareTip)
                    }
                },
                onRenameClick = { clipPendingRename = activeDetailClip },
                onDeleteClick = { clipPendingDelete = activeDetailClip },
                onOpenFullscreen = { req -> fullscreenRequest = req },
                initialResumePositionMs = detailUri?.let { fullscreenResumePositions[it] },
                onResumePositionConsumed = {
                    if (detailUri != null) {
                        fullscreenResumePositions = fullscreenResumePositions - detailUri
                    }
                },
            )
        }

        // Full-screen in-Activity overlay so it uses MainActivity's exact edge-to-edge window
        // (avoids OEM floating Dialog clamping, dimmed host bleed, and clipped bottom controls).
        val activeFullscreenRequest = fullscreenRequest
        if (activeFullscreenRequest != null) {
            FullscreenVideoPlayerOverlay(
                request = activeFullscreenRequest,
                onExit = { lastPosMs ->
                    val safePos = lastPosMs.coerceAtLeast(0L)
                    fullscreenResumePositions =
                        fullscreenResumePositions + (activeFullscreenRequest.videoUri to safePos)
                    if (activeTab == PurrMoDestination.STUDIO &&
                        activeFullscreenRequest.videoUri == uiState.sourceVideo?.uri
                    ) {
                        livePlayheadMs = safePos
                    }
                    fullscreenRequest = null
                },
            )
        }

        clipPendingRename?.let { target ->
            RenameClipDialog(
                initialTitle = target.title,
                onDismiss = { clipPendingRename = null },
                onConfirm = { newTitle ->
                    viewModel.renameClip(target.id, newTitle)
                    clipPendingRename = null
                },
            )
        }

        clipPendingDelete?.let { target ->
            DeleteClipConfirmDialog(
                onDismiss = { clipPendingDelete = null },
                onConfirm = {
                    if (pendingDetailClipId == target.id) {
                        pendingDetailClipId = null
                    }
                    viewModel.deleteClip(target)
                    clipPendingDelete = null
                },
            )
        }
    }
    }
    }
}
