package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.TargetFpsPreset

/**
 * Tactile Strawberry Milk / Blush Pink Custom FPS selector card for PurrMo Studio.
 *
 * Displays a compact full-width "Custom FPS" chip beneath the 4 preset chips so narrow phones
 * stay spacious; when selected, smoothly expands inline with:
 * - One-tap "Match My Screen (XX Hz)" detection pill + live hardware-cap status badge
 * - Quick display refresh-rate pills (48, 72, 90, 144, 165 Hz)
 * - Direct numeric input (15–240 fps) flanked by 48 dp − / + stepper buttons
 */
@Composable
fun CustomFpsSelectorCard(
    selected: Boolean,
    customFps: Int,
    deviceDisplayRefreshHz: Int?,
    cappedAtFps: Int?,
    onSelectCustom: () -> Unit,
    onUpdateCustomFps: (Int) -> Unit,
    onTextInputFocusChanged: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val isHardwareCapped = cappedAtFps != null
    val focusManager = LocalFocusManager.current
    var draftText by remember { mutableStateOf(customFps.toString()) }
    var inputFocused by remember { mutableStateOf(false) }
    val latestCustomFps by rememberUpdatedState(customFps)

    DisposableEffect(Unit) {
        onDispose { onTextInputFocusChanged?.invoke(false) }
    }

    // Keep text input synced whenever external controls (quick pills, Match Screen, steppers) change customFps
    LaunchedEffect(customFps) {
        if (!inputFocused || draftText.toIntOrNull() != customFps) {
            draftText = customFps.toString()
        }
    }

    fun commitDraftAndClamp() {
        val parsed = TargetFpsPreset.parseCustomFpsInput(draftText)
        if (parsed != null) {
            draftText = parsed.toString()
            if (parsed != customFps) {
                onUpdateCustomFps(parsed)
            }
        } else {
            draftText = customFps.toString()
        }
    }

    val containerColor = when {
        selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f)
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val borderColor = when {
        selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiary
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header chip row (always >= 52 dp touch height)
            Surface(
                onClick = onSelectCustom,
                color = androidx.compose.ui.graphics.Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .purrFocusRing(RoundedCornerShape(18.dp), scaleOnFocus = false)
                    .handHoverCursor()
                    .testTag("target_fps_custom"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = when {
                                selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
                                selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = PurrMoIcons.Tune,
                                    contentDescription = null,
                                    tint = when {
                                        selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiary
                                        selected -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = stringResource(R.string.fps_custom_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = when {
                                    selected && isHardwareCapped -> MaterialTheme.colorScheme.onTertiaryContainer
                                    selected -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (cappedAtFps != null) {
                                    stringResource(R.string.fps_custom_cap_subtitle, cappedAtFps)
                                } else {
                                    stringResource(R.string.fps_custom_subtitle)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    isHardwareCapped -> MaterialTheme.colorScheme.tertiary
                                    selected -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = when {
                            selected && isHardwareCapped -> MaterialTheme.colorScheme.tertiary
                            selected -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ) {
                        Text(
                            text = stringResource(R.string.fps_value_short, customFps),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                selected && isHardwareCapped -> MaterialTheme.colorScheme.onTertiary
                                selected -> MaterialTheme.colorScheme.onPrimary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            // Inline Custom FPS Controls (smooth spring reveal when Custom is active)
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn() + expandVertically(
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                ),
                exit = fadeOut() + shrinkVertically(
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(
                        color = borderColor.copy(alpha = 0.22f),
                    )

                    // Row 1: One-tap Match My Screen button + Hardware Safety badge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (deviceDisplayRefreshHz != null) {
                            val isScreenMatched = customFps == deviceDisplayRefreshHz
                            Surface(
                                onClick = {
                                    focusManager.clearFocus()
                                    onUpdateCustomFps(deviceDisplayRefreshHz)
                                },
                                shape = RoundedCornerShape(50),
                                color = if (isScreenMatched) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isScreenMatched) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .purrFocusRing(RoundedCornerShape(50))
                                    .handHoverCursor()
                                    .testTag("custom_fps_match_screen_button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(
                                        imageVector = PurrMoIcons.Speed,
                                        contentDescription = null,
                                        tint = if (isScreenMatched) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(
                                            R.string.fps_custom_match_screen,
                                            deviceDisplayRefreshHz,
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isScreenMatched) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (isHardwareCapped) {
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                            },
                            modifier = Modifier.testTag("custom_fps_hw_status"),
                        ) {
                            Text(
                                text = if (cappedAtFps != null) {
                                    stringResource(R.string.fps_chip_cap_hint, cappedAtFps)
                                } else {
                                    stringResource(R.string.fps_custom_hw_ok)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isHardwareCapped) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }

                    // Row 2: Quick Screen-Hz Pills (48, 72, 90, 144, 165)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TargetFpsPreset.QUICK_CUSTOM_FPS_PRESETS.forEach { hz ->
                            val isActive = customFps == hz
                            Surface(
                                onClick = {
                                    focusManager.clearFocus()
                                    onUpdateCustomFps(hz)
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    width = if (isActive) 1.5.dp else 1.dp,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .purrFocusRing(RoundedCornerShape(14.dp))
                                    .handHoverCursor()
                                    .testTag("custom_fps_quick_$hz"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = "$hz",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isActive) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = "Hz",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isActive) {
                                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    // Row 3: Fine stepper (−) + Direct Numeric FPS Box + (+)
                    val decLabel = stringResource(R.string.cd_custom_fps_decrement)
                    val incLabel = stringResource(R.string.cd_custom_fps_increment)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onMouseWheelStep(key = "custom_fps_wheel") { step ->
                                val next = TargetFpsPreset.clampCustomFps(latestCustomFps + step)
                                if (next != latestCustomFps) {
                                    onUpdateCustomFps(next)
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val canDecrement = customFps > TargetFpsPreset.MIN_CUSTOM_FPS
                        Surface(
                            onClick = {
                                focusManager.clearFocus()
                                onUpdateCustomFps(customFps - 1)
                            },
                            enabled = canDecrement,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (canDecrement) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                },
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .purrFocusRing(CircleShape)
                                .handHoverCursor(enabled = canDecrement)
                                .semantics {
                                    contentDescription = decLabel
                                    role = Role.Button
                                }
                                .testTag("custom_fps_decrement"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "−",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canDecrement) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                    },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = draftText,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(3)
                                draftText = digits
                                val typed = digits.toIntOrNull()
                                if (typed != null && typed in TargetFpsPreset.MIN_CUSTOM_FPS..TargetFpsPreset.MAX_CUSTOM_FPS) {
                                    onUpdateCustomFps(typed)
                                }
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                textAlign = TextAlign.Center,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            suffix = {
                                Text(
                                    text = "fps",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    commitDraftAndClamp()
                                    focusManager.clearFocus()
                                },
                            ),
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { state ->
                                    if (inputFocused && !state.isFocused) {
                                        commitDraftAndClamp()
                                    }
                                    inputFocused = state.isFocused
                                    onTextInputFocusChanged?.invoke(state.isFocused)
                                }
                                .testTag("custom_fps_input"),
                        )

                        val canIncrement = customFps < TargetFpsPreset.MAX_CUSTOM_FPS
                        Surface(
                            onClick = {
                                focusManager.clearFocus()
                                onUpdateCustomFps(customFps + 1)
                            },
                            enabled = canIncrement,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (canIncrement) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                },
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .purrFocusRing(CircleShape)
                                .handHoverCursor(enabled = canIncrement)
                                .semantics {
                                    contentDescription = incLabel
                                    role = Role.Button
                                }
                                .testTag("custom_fps_increment"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "+",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (canIncrement) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                    },
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.fps_custom_range_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
