package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.SlowMoClipEntity
import com.example.engine.RenderProgressTracker
import com.example.service.BatteryOptimizationHelper
import com.example.service.QueuedRenderJob
import com.example.service.RenderQueueSnapshot
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive Strawberry Milk & Blush Pink bottom sheet for viewing live background rendering,
 * reordering waiting clips by priority, cancelling jobs, and enabling screen-off battery boost.
 */
@Composable
fun RenderQueueSheet(
    snapshot: RenderQueueSnapshot,
    onDismiss: () -> Unit,
    onMoveUp: (Long) -> Unit,
    onMoveDown: (Long) -> Unit,
    onBumpToNext: (Long) -> Unit,
    onRemoveQueued: (Long) -> Unit,
    onCancelCurrent: () -> Unit,
    onCancelAll: () -> Unit,
    onOpenCompletedClip: (SlowMoClipEntity) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var batteryUnrestricted by remember {
        mutableStateOf(BatteryOptimizationHelper.isBatteryUnrestricted(context))
    }

    // Re-check battery status automatically when user returns from system Settings
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryUnrestricted = BatteryOptimizationHelper.isBatteryUnrestricted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val doneButtonFocusRequester = remember { FocusRequester() }

    AdaptivePurrSheet(
        onDismiss = onDismiss,
        sheetTestTag = "render_queue_sheet",
        maxDesktopWidth = 600.dp,
        initialFocusRequester = doneButtonFocusRequester,
        footer = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .focusRequester(doneButtonFocusRequester)
                        .purrFocusRing(RoundedCornerShape(50))
                        .handHoverCursor()
                        .testTag("render_queue_close_button"),
                ) {
                    Text(
                        text = stringResource(R.string.about_sheet_done),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = PurrMoIcons.Pets,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.queue_sheet_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val remaining = snapshot.totalRemainingCount
                        Text(
                            text = if (remaining > 0) {
                                "$remaining clip${if (remaining == 1) "" else "s"} in progress · Auto-saves one by one"
                            } else {
                                "All caught up!"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (snapshot.totalRemainingCount > 0) {
                    TextButton(
                        onClick = onCancelAll,
                        modifier = Modifier
                            .purrFocusRing(RoundedCornerShape(50))
                            .handHoverCursor()
                            .testTag("queue_cancel_all_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.queue_cancel_all),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            // Screen-Off Battery Boost Helper (shown when phone battery saver may pause screen-off rendering)
            if (!batteryUnrestricted) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("battery_boost_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = PurrMoIcons.BatteryChargingFull,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(R.string.battery_boost_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        Text(
                            text = stringResource(R.string.battery_boost_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f),
                        )
                        FilledTonalButton(
                            onClick = { BatteryOptimizationHelper.openBatterySettings(context) },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .purrFocusRing(RoundedCornerShape(50))
                                .handHoverCursor()
                                .testTag("open_battery_settings_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.battery_boost_action),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            // 1. Active Job Card ("Now Weaving")
            val activeJob = snapshot.activeJob
            val activeProgress = snapshot.activeProgress
            if (activeJob != null) {
                Text(
                    text = stringResource(R.string.queue_now_weaving),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            JobThumbBox(job = activeJob)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeJob.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${activeJob.speedPreset.label} · ${activeJob.targetFpsDisplayLabel} · ${activeJob.outputQuality.displayName} · ${formatDurationMs(activeJob.trimmedDurationMs)} → ${formatDurationMs(activeJob.projectedOutputDurationMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val pct = ((activeProgress?.fraction ?: 0f) * 100f).roundToInt().coerceIn(0, 100)
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                            ) {
                                Text(
                                    text = "$pct%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { (activeProgress?.fraction ?: 0f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(50)),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val etaLabel = RenderProgressTracker.formatEtaShort(activeProgress?.estimatedRemainingMs)
                            val etaText = if (etaLabel != null) "$etaLabel · " else ""
                            val currentFps = activeProgress?.currentFps ?: 0f
                            val liveFpsText = if (currentFps >= 0.5f) {
                                " · ${String.format(Locale.US, "%.1f", currentFps)} fps"
                            } else {
                                ""
                            }
                            Text(
                                text = "$etaText${activeProgress?.stageLabel ?: "Weaving silky frames…"}$liveFpsText",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onCancelCurrent,
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .purrFocusRing(RoundedCornerShape(50))
                                    .handHoverCursor()
                                    .testTag("queue_cancel_current_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.queue_cancel_current),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }

            // 2. Up Next (Editable Priority Queue)
            Text(
                text = stringResource(R.string.queue_up_next),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (snapshot.queuedJobs.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .purrTvReadableCard(RoundedCornerShape(18.dp)),
                ) {
                    Text(
                        text = stringResource(R.string.queue_empty_next),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    snapshot.queuedJobs.forEachIndexed { index, job ->
                        QueuedJobRowCard(
                            position = index + 1,
                            isFirst = index == 0,
                            isLast = index == snapshot.queuedJobs.lastIndex,
                            job = job,
                            onMoveUp = { onMoveUp(job.jobId) },
                            onMoveDown = { onMoveDown(job.jobId) },
                            onBumpToNext = { onBumpToNext(job.jobId) },
                            onRemove = { onRemoveQueued(job.jobId) },
                        )
                    }
                }
            }

            // 3. Recently Completed in This Batch
            if (snapshot.completedInBatch.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.queue_just_finished),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    snapshot.completedInBatch.asReversed().forEach { clip ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .purrFocusRing(RoundedCornerShape(18.dp))
                                .handHoverCursor()
                                .clickable {
                                    onDismiss()
                                    onOpenCompletedClip(clip)
                                }
                                .testTag("queue_completed_clip_${clip.id}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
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
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = clip.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${clip.width}×${clip.height} · ${formatDurationMs(clip.outputDurationMs)} · Tap to watch",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueuedJobRowCard(
    position: Int,
    isFirst: Boolean,
    isLast: Boolean,
    job: QueuedRenderJob,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onBumpToNext: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("queued_job_card_${job.jobId}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "#$position",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                JobThumbBox(job = job)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${job.speedPreset.label} · ${job.targetFpsDisplayLabel} · ${job.engineMode.shortBadge} · ${job.outputQuality.displayName} · ${formatDurationMs(job.trimmedDurationMs)} → ${formatDurationMs(job.projectedOutputDurationMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Priority Reorder Controls (all >= 48dp accessible touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isFirst) {
                    IconButton(
                        onClick = onBumpToNext,
                        modifier = Modifier
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("queue_bump_${job.jobId}"),
                    ) {
                        Icon(
                            imageVector = PurrMoIcons.VerticalAlignTop,
                            contentDescription = stringResource(R.string.cd_queue_bump_next),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(
                    onClick = onMoveUp,
                    enabled = !isFirst,
                    modifier = Modifier
                        .purrFocusRing(CircleShape)
                        .handHoverCursor(enabled = !isFirst)
                        .testTag("queue_up_${job.jobId}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = stringResource(R.string.cd_queue_move_up),
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = !isLast,
                    modifier = Modifier
                        .purrFocusRing(CircleShape)
                        .handHoverCursor(enabled = !isLast)
                        .testTag("queue_down_${job.jobId}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.cd_queue_move_down),
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .purrFocusRing(CircleShape)
                        .handHoverCursor()
                        .testTag("queue_remove_${job.jobId}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_queue_remove),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun JobThumbBox(job: QueuedRenderJob) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = job.previewBitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = job.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = PurrMoIcons.MovieCreation,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
