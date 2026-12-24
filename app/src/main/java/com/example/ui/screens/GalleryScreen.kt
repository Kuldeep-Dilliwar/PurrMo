package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.SlowMoClipEntity
import com.example.engine.ClipBenchmarkFormatter
import com.example.engine.ClipBenchmarkStats
import com.example.engine.MediaExportHelper
import com.example.engine.SpeedPreset
import com.example.ui.components.FullscreenPlayerRequest
import com.example.ui.components.LocalIsTelevisionMode
import com.example.ui.components.LocalThumbnailImage
import com.example.ui.components.PurrMoIcons
import com.example.ui.components.VideoPlayerStage
import com.example.ui.components.VideoStageCommand
import com.example.ui.components.VideoStageCommandEvent
import com.example.ui.components.formatDurationMs
import com.example.ui.components.handHoverCursor
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.example.ui.components.purrFocusRing
import com.example.ui.components.purrModalFocusTrap
import com.example.ui.components.purrTvReadableCard
import com.example.ui.components.toShortcutKeyOrNull
import com.example.ui.input.ShortcutKey
import com.example.ui.input.StudioShortcutResolver
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GalleryScreen(
    clips: List<SlowMoClipEntity>,
    initialSelectedClipId: Long?,
    onClearInitialSelectedClip: () -> Unit,
    onGoToStudio: () -> Unit,
    onSaveToGallery: (SlowMoClipEntity) -> Unit,
    onRenameClip: (Long, String) -> Unit,
    onDeleteClip: (SlowMoClipEntity) -> Unit,
    onOpenFullscreen: (FullscreenPlayerRequest) -> Unit = {},
    isFullscreenActive: Boolean = false,
    onShowSnackbar: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTelevisionMode = LocalIsTelevisionMode.current
    val shareTitle = stringResource(R.string.share_chooser_title)
    val noShareTip = stringResource(
        if (isTelevisionMode) R.string.tv_no_share_app_tip else R.string.device_no_share_app_tip,
    )

    var selectedClipId by remember(initialSelectedClipId) { mutableStateOf(initialSelectedClipId) }
    var clipPendingRename by remember { mutableStateOf<SlowMoClipEntity?>(null) }
    var clipPendingDelete by remember { mutableStateOf<SlowMoClipEntity?>(null) }

    val activeDetailClip = remember(clips, selectedClipId) {
        clips.firstOrNull { it.id == selectedClipId }
    }

    if (activeDetailClip != null && !isFullscreenActive) {
        ClipDetailPlayerDialog(
            clip = activeDetailClip,
            onDismiss = {
                selectedClipId = null
                onClearInitialSelectedClip()
            },
            onSaveToGallery = { onSaveToGallery(activeDetailClip) },
            onShare = {
                val launched = MediaExportHelper.shareClip(context, File(activeDetailClip.filePath), shareTitle)
                if (!launched) {
                    onShowSnackbar(noShareTip)
                }
            },
            onRenameClick = { clipPendingRename = activeDetailClip },
            onDeleteClick = { clipPendingDelete = activeDetailClip },
            onOpenFullscreen = onOpenFullscreen,
            isFullscreenActive = isFullscreenActive,
        )
    }

    clipPendingRename?.let { target ->
        RenameClipDialog(
            initialTitle = target.title,
            onDismiss = { clipPendingRename = null },
            onConfirm = { newTitle ->
                onRenameClip(target.id, newTitle)
                clipPendingRename = null
            },
        )
    }

    clipPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { clipPendingDelete = null },
            title = { Text(stringResource(R.string.dialog_delete_title)) },
            text = { Text(stringResource(R.string.dialog_delete_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        if (selectedClipId == target.id) {
                            selectedClipId = null
                            onClearInitialSelectedClip()
                        }
                        onDeleteClip(target)
                        clipPendingDelete = null
                    },
                    modifier = Modifier
                        .purrFocusRing(CircleShape)
                        .testTag("confirm_delete_clip_button"),
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { clipPendingDelete = null },
                    modifier = Modifier.purrFocusRing(CircleShape),
                ) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (clips.isEmpty()) {
            GalleryEmptyState(onGoToStudio = onGoToStudio)
        } else {
            Column(
                modifier = Modifier
                    .widthIn(max = 1200.dp)
                    .fillMaxSize()
                    .padding(horizontal = 18.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.gallery_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = "${clips.size} ${if (clips.size == 1) "clip" else "clips"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 158.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("clips_gallery_grid"),
                ) {
                    items(clips, key = { it.id }) { clip ->
                        GalleryClipCard(
                            clip = clip,
                            onPlay = { selectedClipId = clip.id },
                            onSaveToGallery = { onSaveToGallery(clip) },
                            onShare = { MediaExportHelper.shareClip(context, File(clip.filePath), shareTitle) },
                            onRename = { clipPendingRename = clip },
                            onDelete = { clipPendingDelete = clip },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryEmptyState(
    onGoToStudio: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val illustrationHeight = (maxHeight * 0.34f).coerceIn(110.dp, 190.dp)
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_purrmo_empty_gallery),
                contentDescription = stringResource(R.string.cd_empty_gallery_illustration),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .height(illustrationHeight)
                    .clip(RoundedCornerShape(28.dp)),
            )
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.gallery_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.gallery_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onGoToStudio,
                shape = CircleShape,
                modifier = Modifier
                    .height(50.dp)
                    .purrFocusRing(CircleShape)
                    .handHoverCursor()
                    .testTag("empty_gallery_open_studio_button"),
            ) {
                Text(
                    text = stringResource(R.string.action_go_to_studio),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun GalleryClipCard(
    clip: SlowMoClipEntity,
    onPlay: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val dateLabel = remember(clip.createdAt) {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(clip.createdAt))
    }
    val benchmark = remember(
        clip.averageRenderFps,
        clip.renderElapsedMs,
        clip.totalRenderedFrames,
    ) {
        ClipBenchmarkFormatter.format(
            averageRenderFps = clip.averageRenderFps,
            renderElapsedMs = clip.renderElapsedMs,
            totalRenderedFrames = clip.totalRenderedFrames,
        )
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .purrFocusRing(RoundedCornerShape(22.dp))
            .handHoverCursor()
            .clickable(onClick = onPlay)
            .testTag("gallery_clip_card_${clip.id}"),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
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
                            .size(36.dp),
                    )
                }

                // Subtle center play pill
                Surface(
                    shape = CircleShape,
                    color = Color(0x9926141D),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                // Speed badge
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                ) {
                    Text(
                        text = SpeedPreset.badgeLabelForClip(clip.speedFactor, clip.fps),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                // Saved to Gallery indicator
                if (clip.savedToGallery) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.95f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = stringResource(R.string.action_saved_gallery),
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier
                                .padding(4.dp)
                                .size(14.dp),
                        )
                    }
                }

                // Output duration pill
                Surface(
                    shape = CircleShape,
                    color = Color(0xAA26141D),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                ) {
                    Text(
                        text = formatDurationMs(clip.outputDurationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFFEEF4),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 4.dp,
                        top = 8.dp,
                        bottom = if (benchmark != null) 4.dp else 10.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = clip.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$dateLabel · ${clip.qualityPreset}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("clip_menu_button_${clip.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Clip actions",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_save_gallery)) },
                            leadingIcon = { Icon(PurrMoIcons.SaveAlt, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onSaveToGallery()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_share_clip)) },
                            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShare()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_rename)) },
                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete)) },
                            leadingIcon = {
                                Icon(
                                    PurrMoIcons.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }

            if (benchmark != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                        .testTag("gallery_clip_benchmark_${clip.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = PurrMoIcons.Speed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = benchmark.compactSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipDetailPlayerDialog(
    clip: SlowMoClipEntity,
    onDismiss: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
    onRenameClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onOpenFullscreen: (FullscreenPlayerRequest) -> Unit,
    isFullscreenActive: Boolean,
) {
    val isTelevisionMode = LocalIsTelevisionMode.current
    var commandSeq by remember { mutableLongStateOf(0L) }
    var stageCommand by remember { mutableStateOf<VideoStageCommandEvent?>(null) }
    val dialogFocusRequester = remember { FocusRequester() }
    val primaryActionFocusRequester = remember { FocusRequester() }

    LaunchedEffect(clip.id, isTelevisionMode) {
        if (isTelevisionMode) {
            runCatching { primaryActionFocusRequester.requestFocus() }
        } else {
            runCatching { dialogFocusRequester.requestFocus() }
        }
    }

    val benchmark = remember(
        clip.averageRenderFps,
        clip.renderElapsedMs,
        clip.totalRenderedFrames,
    ) {
        ClipBenchmarkFormatter.format(
            averageRenderFps = clip.averageRenderFps,
            renderElapsedMs = clip.renderElapsedMs,
            totalRenderedFrames = clip.totalRenderedFrames,
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler { onDismiss() }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .pointerInput(onDismiss) {
                    detectTapGestures { onDismiss() }
                }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            val isWideModal = StudioShortcutResolver.isTwoPaneStudio(
                availableWidthDp = maxWidth.value.toInt(),
                availableHeightDp = maxHeight.value.toInt(),
            )
            val isCompactHeight = StudioShortcutResolver.isCompactLandscapeHeight(maxHeight.value.toInt())
            val maxDialogHeight = maxHeight * 0.94f
            val modalMaxWidth = if (isWideModal) 900.dp else 560.dp
            val stageMaxHeight = if (isWideModal) {
                (maxDialogHeight - 124.dp).coerceIn(170.dp, 420.dp)
            } else {
                (maxDialogHeight * 0.42f).coerceIn(150.dp, 320.dp)
            }
            val stageMinHeight = stageMaxHeight.coerceAtMost(170.dp)

            val clipActionsSection: @Composable () -> Unit = {
                ClipRenderBenchmarkCard(
                    benchmark = benchmark,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onSaveToGallery,
                        enabled = !clip.savedToGallery,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .then(
                                if (!clip.savedToGallery) {
                                    Modifier.focusRequester(primaryActionFocusRequester)
                                } else {
                                    Modifier
                                },
                            )
                            .purrFocusRing(CircleShape)
                            .handHoverCursor(enabled = !clip.savedToGallery)
                            .testTag("detail_save_gallery_button"),
                    ) {
                        Icon(
                            imageVector = if (clip.savedToGallery) Icons.Rounded.CheckCircle else PurrMoIcons.SaveAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (clip.savedToGallery) R.string.action_saved_gallery else R.string.action_save_gallery,
                            ),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = onShare,
                        shape = CircleShape,
                        modifier = Modifier
                            .height(48.dp)
                            .then(
                                if (clip.savedToGallery) {
                                    Modifier.focusRequester(primaryActionFocusRequester)
                                } else {
                                    Modifier
                                },
                            )
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("detail_share_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_share_clip),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onRenameClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("detail_rename_button"),
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_rename))
                    }
                    TextButton(
                        onClick = onDeleteClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("detail_delete_button"),
                    ) {
                        Icon(
                            PurrMoIcons.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                tonalElevation = 8.dp,
                shadowElevation = 14.dp,
                modifier = Modifier
                    .widthIn(max = modalMaxWidth)
                    .fillMaxWidth()
                    .heightIn(max = maxDialogHeight)
                    .pointerInput(Unit) {
                        detectTapGestures { /* Absorb taps inside modal card */ }
                    }
                    .then(
                        if (!isTelevisionMode) {
                            Modifier
                                .focusRequester(dialogFocusRequester)
                                .focusTarget()
                        } else {
                            Modifier
                        },
                    )
                    .purrModalFocusTrap()
                    .onPreviewKeyEvent { keyEvent ->
                        when (keyEvent.toShortcutKeyOrNull()) {
                            ShortcutKey.ESCAPE -> {
                                onDismiss()
                                true
                            }
                            ShortcutKey.SPACE,
                            ShortcutKey.K,
                            ShortcutKey.MEDIA_PLAY_PAUSE,
                            ShortcutKey.MEDIA_PLAY,
                            ShortcutKey.MEDIA_PAUSE,
                            -> {
                                commandSeq += 1L
                                stageCommand = VideoStageCommandEvent(
                                    id = commandSeq,
                                    command = VideoStageCommand.TogglePlayPause,
                                )
                                true
                            }
                            ShortcutKey.MEDIA_REWIND -> {
                                commandSeq += 1L
                                stageCommand = VideoStageCommandEvent(
                                    id = commandSeq,
                                    command = VideoStageCommand.SeekRelative(
                                        -StudioShortcutResolver.SEEK_STEP_NORMAL_MS,
                                    ),
                                )
                                true
                            }
                            ShortcutKey.MEDIA_FAST_FORWARD -> {
                                commandSeq += 1L
                                stageCommand = VideoStageCommandEvent(
                                    id = commandSeq,
                                    command = VideoStageCommand.SeekRelative(
                                        StudioShortcutResolver.SEEK_STEP_NORMAL_MS,
                                    ),
                                )
                                true
                            }
                            ShortcutKey.LEFT -> {
                                if (isTelevisionMode) return@onPreviewKeyEvent false
                                val delta = if (keyEvent.isShiftPressed) {
                                    -StudioShortcutResolver.SEEK_STEP_FINE_MS
                                } else {
                                    -StudioShortcutResolver.SEEK_STEP_NORMAL_MS
                                }
                                commandSeq += 1L
                                stageCommand = VideoStageCommandEvent(
                                    id = commandSeq,
                                    command = VideoStageCommand.SeekRelative(delta),
                                )
                                true
                            }
                            ShortcutKey.RIGHT -> {
                                if (isTelevisionMode) return@onPreviewKeyEvent false
                                val delta = if (keyEvent.isShiftPressed) {
                                    StudioShortcutResolver.SEEK_STEP_FINE_MS
                                } else {
                                    StudioShortcutResolver.SEEK_STEP_NORMAL_MS
                                }
                                commandSeq += 1L
                                stageCommand = VideoStageCommandEvent(
                                    id = commandSeq,
                                    command = VideoStageCommand.SeekRelative(delta),
                                )
                                true
                            }
                            else -> false
                        }
                    }
                    .testTag("clip_detail_dialog"),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Pinned full-width modal header (never overlapped by video stage)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = 20.dp,
                                end = 10.dp,
                                top = if (isCompactHeight) 10.dp else 14.dp,
                                bottom = if (isCompactHeight) 8.dp else 12.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = clip.title,
                                style = if (isCompactHeight) {
                                    MaterialTheme.typography.titleMedium
                                } else {
                                    MaterialTheme.typography.titleLarge
                                },
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${formatDurationMs(clip.originalDurationMs)} → ${formatDurationMs(clip.outputDurationMs)} · ${clip.qualityPreset}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .purrFocusRing(CircleShape)
                                .handHoverCursor()
                                .testTag("detail_close_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.action_close),
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    )

                    if (isWideModal) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .padding(
                                    horizontal = 18.dp,
                                    vertical = if (isCompactHeight) 12.dp else 16.dp,
                                )
                                .testTag("clip_detail_two_pane"),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(0.54f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VideoPlayerStage(
                                    videoUri = Uri.fromFile(File(clip.filePath)),
                                    badgeLabel = "PurrMo ${SpeedPreset.badgeLabelForClip(clip.speedFactor, clip.fps)}",
                                    resolutionLabel = "${clip.width}×${clip.height} · ${clip.fps}fps",
                                    playbackSpeed = 1.0f,
                                    suspendHardwareDecoder = isFullscreenActive,
                                    onEnterFullscreen = { posMs ->
                                        onOpenFullscreen(
                                            FullscreenPlayerRequest(
                                                videoUri = Uri.fromFile(File(clip.filePath)),
                                                title = clip.title,
                                                badgeLabel = "PurrMo ${SpeedPreset.badgeLabelForClip(clip.speedFactor, clip.fps)}",
                                                resolutionLabel = "${clip.width}×${clip.height} · ${clip.fps}fps",
                                                initialPositionMs = posMs,
                                                initialPlaybackSpeed = 1.0f,
                                                initialMute = false,
                                            ),
                                        )
                                    },
                                    externalCommand = stageCommand,
                                    minStageHeight = stageMinHeight,
                                    maxStageHeight = stageMaxHeight,
                                )
                                Text(
                                    text = stringResource(R.string.clip_detail_shortcuts_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(0.46f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                clipActionsSection()
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            VideoPlayerStage(
                                videoUri = Uri.fromFile(File(clip.filePath)),
                                badgeLabel = "PurrMo ${SpeedPreset.badgeLabelForClip(clip.speedFactor, clip.fps)}",
                                resolutionLabel = "${clip.width}×${clip.height} · ${clip.fps}fps",
                                playbackSpeed = 1.0f,
                                suspendHardwareDecoder = isFullscreenActive,
                                onEnterFullscreen = { posMs ->
                                    onOpenFullscreen(
                                        FullscreenPlayerRequest(
                                            videoUri = Uri.fromFile(File(clip.filePath)),
                                            title = clip.title,
                                            badgeLabel = "PurrMo ${SpeedPreset.badgeLabelForClip(clip.speedFactor, clip.fps)}",
                                            resolutionLabel = "${clip.width}×${clip.height} · ${clip.fps}fps",
                                            initialPositionMs = posMs,
                                            initialPlaybackSpeed = 1.0f,
                                            initialMute = false,
                                        ),
                                    )
                                },
                                externalCommand = stageCommand,
                                minStageHeight = stageMinHeight,
                                maxStageHeight = stageMaxHeight,
                            )
                            clipActionsSection()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipRenderBenchmarkCard(
    benchmark: ClipBenchmarkStats?,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = modifier
            .purrTvReadableCard(RoundedCornerShape(20.dp))
            .testTag("clip_detail_benchmark_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = PurrMoIcons.Speed,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.clip_benchmark_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (benchmark != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ClipBenchmarkStatTile(
                        label = stringResource(R.string.clip_benchmark_avg_speed),
                        value = benchmark.avgSpeedLabel,
                        modifier = Modifier.weight(1f),
                    )
                    ClipBenchmarkStatTile(
                        label = stringResource(R.string.clip_benchmark_total_time),
                        value = benchmark.elapsedLabel,
                        modifier = Modifier.weight(1f),
                    )
                    ClipBenchmarkStatTile(
                        label = stringResource(R.string.clip_benchmark_frames),
                        value = benchmark.framesLabel,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.clip_benchmark_legacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ClipBenchmarkStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RenameClipDialog(
    initialTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember(initialTitle) { mutableStateOf(initialTitle) }
    val isValid = draft.trim().isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_rename_title)) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= 48) draft = it },
                label = { Text(stringResource(R.string.dialog_rename_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (isValid) onConfirm(draft.trim()) },
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_clip_input"),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(draft.trim()) },
                enabled = isValid,
                modifier = Modifier
                    .purrFocusRing(CircleShape)
                    .handHoverCursor(enabled = isValid)
                    .testTag("confirm_rename_clip_button"),
            ) {
                Text(stringResource(R.string.dialog_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .purrFocusRing(CircleShape)
                    .handHoverCursor(),
            ) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
    )
}
