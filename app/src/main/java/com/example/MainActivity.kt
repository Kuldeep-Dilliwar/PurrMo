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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.VideoLibrary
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ClipRepository
import com.example.data.PurrMoDatabase
import com.example.engine.IncomingVideoRequest
import com.example.engine.SharedVideoIntentParser
import com.example.service.PurrMoNotifications
import com.example.ui.components.CatEarBrandMark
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
    private val incomingSharedVideoFlow = MutableStateFlow<IncomingVideoRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PurrMoNotifications.ensureChannels(this)
        // Only consume a share/view intent on fresh launch so screen rotation doesn't wipe edits
        handleIncomingIntent(intent, allowSharedVideo = savedInstanceState == null)

        val database = PurrMoDatabase.getInstance(applicationContext)
        val repository = ClipRepository(database.slowMoClipDao())
        val viewModelFactory = PurrMoViewModel.provideFactory(application, repository)

        setContent {
            val viewModel: PurrMoViewModel = viewModel(factory = viewModelFactory)
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val savedClips by viewModel.savedClips.collectAsStateWithLifecycle()
            val notificationClipId by notificationClipIdFlow.collectAsStateWithLifecycle()
            val incomingSharedVideo by incomingSharedVideoFlow.collectAsStateWithLifecycle()

            PurrMoTheme(darkTheme = uiState.darkThemeEnabled) {
                PurrMoAppShell(
                    viewModel = viewModel,
                    uiState = uiState,
                    savedClips = savedClips,
                    notificationClipId = notificationClipId,
                    incomingSharedVideo = incomingSharedVideo,
                    onConsumeNotificationClip = { notificationClipIdFlow.value = null },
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
        val clipId = intent?.getLongExtra(PurrMoNotifications.EXTRA_OPEN_CLIP_ID, -1L) ?: -1L
        if (clipId > 0L) {
            notificationClipIdFlow.value = clipId
        }
        if (allowSharedVideo) {
            val sharedRequest = SharedVideoIntentParser.extractIncomingVideo(intent)
            if (sharedRequest != null) {
                incomingSharedVideoFlow.value = sharedRequest
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PurrMoAppShell(
    viewModel: PurrMoViewModel,
    uiState: com.example.ui.viewmodel.StudioUiState,
    savedClips: List<com.example.data.SlowMoClipEntity>,
    notificationClipId: Long?,
    incomingSharedVideo: IncomingVideoRequest?,
    onConsumeNotificationClip: () -> Unit,
    onConsumeSharedVideo: () -> Unit,
) {
    var activeTab by rememberSaveable { mutableStateOf(PurrMoDestination.STUDIO) }
    var pendingDetailClipId by rememberSaveable { mutableStateOf<Long?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(notificationClipId) {
        if (notificationClipId != null && notificationClipId > 0L) {
            pendingDetailClipId = notificationClipId
            activeTab = PurrMoDestination.MY_CLIPS
            onConsumeNotificationClip()
        }
    }

    LaunchedEffect(incomingSharedVideo?.eventId) {
        val request = incomingSharedVideo
        if (request != null) {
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
                            onClick = viewModel::toggleDarkTheme,
                            modifier = Modifier.testTag("toggle_theme_button"),
                        ) {
                            Icon(
                                imageVector = if (uiState.darkThemeEnabled) {
                                    Icons.Rounded.LightMode
                                } else {
                                    Icons.Rounded.DarkMode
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
                                        Icons.Rounded.AutoAwesome
                                    } else {
                                        Icons.Outlined.AutoAwesome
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
                                            Icons.Rounded.VideoLibrary
                                        } else {
                                            Icons.Outlined.VideoLibrary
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
                                            Icons.Rounded.AutoAwesome
                                        } else {
                                            Icons.Outlined.AutoAwesome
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
                                                Icons.Rounded.VideoLibrary
                                            } else {
                                                Icons.Outlined.VideoLibrary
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
                    // Compact live background render banner when modal is minimized
                    val activeRender = uiState.renderState as? RenderState.Rendering
                    AnimatedVisibility(
                        visible = activeRender != null && uiState.isRenderDialogMinimized,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        if (activeRender != null) {
                            val pct = (activeRender.progress.fraction * 100f).roundToInt().coerceIn(0, 100)
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 6.dp)
                                    .clickable {
                                        activeTab = PurrMoDestination.STUDIO
                                        viewModel.expandRenderDialog()
                                    }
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
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Rounded.Pets,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Weaving in background · $pct%",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                        Text(
                                            text = "Tap to view",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { activeRender.progress.fraction.coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(50)),
                                    )
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (activeTab) {
                            PurrMoDestination.STUDIO -> StudioScreen(
                                uiState = uiState,
                                recentClips = savedClips,
                                onPickVideo = viewModel::loadVideo,
                                onTrySampleClip = viewModel::loadSampleCatClip,
                                onUpdateTrim = viewModel::updateTrimRange,
                                onSelectSpeed = viewModel::selectSpeedPreset,
                                onSelectSmoothness = viewModel::selectSmoothnessPreset,
                                onSetMuteAudio = viewModel::setMuteAudio,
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
    }
}
