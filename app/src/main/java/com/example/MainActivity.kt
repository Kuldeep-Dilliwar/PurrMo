package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ClipRepository
import com.example.data.PurrMoDatabase
import com.example.ui.components.CatEarBrandMark
import com.example.ui.components.strawberryMilkAtmosphere
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.PurrMoTheme
import com.example.ui.viewmodel.PurrMoViewModel

enum class PurrMoDestination {
    STUDIO,
    MY_CLIPS,
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val database = PurrMoDatabase.getInstance(applicationContext)
        val repository = ClipRepository(database.slowMoClipDao())
        val viewModelFactory = PurrMoViewModel.provideFactory(application, repository)

        setContent {
            val viewModel: PurrMoViewModel = viewModel(factory = viewModelFactory)
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val savedClips by viewModel.savedClips.collectAsStateWithLifecycle()

            PurrMoTheme(darkTheme = uiState.darkThemeEnabled) {
                PurrMoAppShell(
                    viewModel = viewModel,
                    uiState = uiState,
                    savedClips = savedClips,
                )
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
) {
    var activeTab by rememberSaveable { mutableStateOf(PurrMoDestination.STUDIO) }
    var pendingDetailClipId by rememberSaveable { mutableStateOf<Long?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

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

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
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
