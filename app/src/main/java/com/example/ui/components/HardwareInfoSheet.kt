package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.AccelerationMode
import com.example.engine.DeviceHardwareInspector
import com.example.engine.DeviceHardwareProfile
import com.example.engine.ResolutionFpsCapability

/**
 * Cute, glanceable, tappable Hardware & Acceleration status pill rendered directly beneath the
 * Studio FPS presets. Tapping opens [HardwareInfoBottomSheet] with full GPU, codec, and
 * 720p/1080p/4K max-FPS details.
 */
@Composable
fun HardwareStatusPill(
    profile: DeviceHardwareProfile?,
    outputWidth: Int,
    outputHeight: Int,
    currentMaxFps: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSoftware = profile != null && profile.encoderAcceleration == AccelerationMode.SOFTWARE
    val resLabel = DeviceHardwareInspector.formatResolutionShortLabel(outputWidth, outputHeight)

    val containerColor = when {
        profile == null -> MaterialTheme.colorScheme.surfaceContainerHigh
        isSoftware -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    }
    val borderColor = when {
        profile == null -> MaterialTheme.colorScheme.outlineVariant
        isSoftware -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    }
    val accentTint = when {
        profile == null -> MaterialTheme.colorScheme.onSurfaceVariant
        isSoftware -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val titleColor = when {
        profile == null -> MaterialTheme.colorScheme.onSurface
        isSoftware -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }

    val titleText = when {
        profile == null -> stringResource(R.string.hw_pill_checking)
        profile.isFullyHardwareAccelerated && profile.supportsZeroCopyGpu ->
            stringResource(R.string.hw_pill_zero_copy_title)
        profile.isFullyHardwareAccelerated -> stringResource(R.string.hw_pill_hardware_title)
        profile.encoderAcceleration == AccelerationMode.SOFTWARE &&
            profile.gpuAcceleration == AccelerationMode.SOFTWARE -> stringResource(R.string.hw_pill_software_title)
        profile.encoderAcceleration == AccelerationMode.SOFTWARE -> stringResource(R.string.hw_pill_hybrid_sw_encoder_title)
        else -> stringResource(R.string.hw_pill_hybrid_sw_gpu_title)
    }
    val subtitleText = if (profile == null) {
        stringResource(R.string.hw_pill_checking_sub)
    } else {
        stringResource(R.string.hw_pill_max_fps_sub, currentMaxFps, resLabel)
    }

    Surface(
        onClick = onClick,
        enabled = profile != null,
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("hardware_info_pill"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                modifier = Modifier.size(32.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = PurrMoIcons.Memory,
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.labelLarge,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = PurrMoIcons.Info,
                contentDescription = stringResource(R.string.cd_hardware_info),
                tint = accentTint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Plush Strawberry Milk / Velvet Berry "Purr Engine Specs" bottom sheet showing:
 * 1. A warm, plain-language cat-themed summary tailored to the user's phone and clip resolution
 * 2. Real H.264 Encoder (HW/SW) & OpenGL ES 3.0 GPU + CPU Optical Flow cards
 * 3. Real 720p HD / 1080p Full HD / 4K UHD max supported FPS table with active-tier highlight
 * 4. Zero-worry safety reassurance
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HardwareInfoBottomSheet(
    profile: DeviceHardwareProfile,
    outputWidth: Int,
    outputHeight: Int,
    currentMaxFps: Int,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeTier = profile.matchingTierForDimensions(outputWidth, outputHeight)
    val cuteSummary = profile.cuteSummaryForCurrentVideo(outputWidth, outputHeight, currentMaxFps)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        modifier = Modifier.testTag("hardware_info_sheet"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
            // 1. Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = PurrMoIcons.Pets,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.hw_sheet_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = profile.deviceChipLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 2. Cute Plain-Language Hero Summary Card
            val summaryIsSoftware = profile.encoderAcceleration == AccelerationMode.SOFTWARE
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = if (summaryIsSoftware) {
                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                },
                border = BorderStroke(
                    1.dp,
                    if (summaryIsSoftware) {
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = if (currentMaxFps >= 240) PurrMoIcons.Bolt else PurrMoIcons.AutoAwesome,
                        contentDescription = null,
                        tint = if (summaryIsSoftware) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp),
                    )
                    Text(
                        text = cuteSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (summaryIsSoftware) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                    )
                }
            }

            // 3. Hardware vs. Software Acceleration Cards (2-Column)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EngineSpecCard(
                    title = stringResource(R.string.hw_card_encoder_title),
                    acceleration = profile.encoderAcceleration,
                    hwBadgeLabel = stringResource(R.string.hw_badge_hardware),
                    swBadgeLabel = stringResource(R.string.hw_badge_software),
                    primarySpec = profile.encoderVendorLabel,
                    secondarySpec = profile.encoderName,
                    footnote = stringResource(
                        R.string.hw_card_encoder_max_res,
                        profile.maxSupportedWidth,
                        profile.maxSupportedHeight,
                    ),
                    modifier = Modifier.weight(1f),
                )
                val isZeroCopyGpuReady = profile.gpuAcceleration == AccelerationMode.HARDWARE &&
                    profile.supportsZeroCopyGpu
                EngineSpecCard(
                    title = stringResource(R.string.hw_card_gpu_title),
                    acceleration = profile.gpuAcceleration,
                    hwBadgeLabel = if (isZeroCopyGpuReady) {
                        stringResource(R.string.hw_badge_zero_copy_gpu)
                    } else {
                        stringResource(R.string.hw_badge_hardware_gpu)
                    },
                    swBadgeLabel = stringResource(R.string.hw_badge_software_gpu),
                    primarySpec = profile.gpuRenderer,
                    secondarySpec = if (isZeroCopyGpuReady) {
                        stringResource(R.string.hw_card_gpu_zero_copy_sub)
                    } else {
                        stringResource(R.string.hw_card_cpu_cores, profile.cpuCoreCount)
                    },
                    footnote = when {
                        isZeroCopyGpuReady && profile.supportsHalfFloatFlow ->
                            stringResource(R.string.hw_card_gles_zero_copy_fp16)
                        isZeroCopyGpuReady ->
                            stringResource(R.string.hw_card_gles_zero_copy_rgba8)
                        else ->
                            stringResource(R.string.hw_card_gles_label)
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // 4. 720p / 1080p / 4K Max Supported FPS Table
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.hw_table_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        profile.allTiers.forEachIndexed { index, tierCap ->
                            ResolutionFpsRow(
                                capability = tierCap,
                                isCurrentTier = tierCap.tier == activeTier,
                            )
                            if (index < profile.allTiers.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 5. Reassurance Footer
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = PurrMoIcons.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.hw_sheet_reassurance),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                FilledTonalButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("hardware_sheet_close_button"),
                ) {
                    Text(
                        text = stringResource(R.string.hw_sheet_got_it),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun EngineSpecCard(
    title: String,
    acceleration: AccelerationMode,
    hwBadgeLabel: String,
    swBadgeLabel: String,
    primarySpec: String,
    secondarySpec: String,
    footnote: String,
    modifier: Modifier = Modifier,
) {
    val isHardware = acceleration == AccelerationMode.HARDWARE
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Surface(
                shape = CircleShape,
                color = if (isHardware) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (isHardware) PurrMoIcons.Bolt else PurrMoIcons.Memory,
                        contentDescription = null,
                        tint = if (isHardware) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        },
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = if (isHardware) hwBadgeLabel else swBadgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isHardware) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = primarySpec,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = secondarySpec,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = footnote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ResolutionFpsRow(
    capability: ResolutionFpsCapability,
    isCurrentTier: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = capability.tier.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (isCurrentTier) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.hw_table_current_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text = "${capability.tier.width}×${capability.tier.height}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        val fpsPillColor = when {
            !capability.isSupported -> MaterialTheme.colorScheme.surfaceContainer
            capability.maxFps >= 240 -> MaterialTheme.colorScheme.primaryContainer
            capability.maxFps >= 120 -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        }
        val fpsTextColor = when {
            !capability.isSupported -> MaterialTheme.colorScheme.onSurfaceVariant
            capability.maxFps >= 240 -> MaterialTheme.colorScheme.primary
            capability.maxFps >= 120 -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        }
        Surface(
            shape = CircleShape,
            color = fpsPillColor,
            border = if (isCurrentTier && capability.isSupported) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            } else {
                null
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (capability.isSupported && capability.maxFps >= 120) {
                    Icon(
                        imageVector = if (capability.maxFps >= 240) PurrMoIcons.Bolt else PurrMoIcons.AutoAwesome,
                        contentDescription = null,
                        tint = fpsTextColor,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Text(
                    text = if (capability.isSupported) {
                        stringResource(R.string.hw_table_up_to_fps, capability.maxFps)
                    } else {
                        stringResource(R.string.hw_table_unsupported)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = fpsTextColor,
                )
            }
        }
    }
}
