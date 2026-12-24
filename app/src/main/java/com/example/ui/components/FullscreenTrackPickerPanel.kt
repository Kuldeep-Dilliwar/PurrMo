package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R

data class FullscreenAudioTrackOption(
    val mediaPlayerTrackIndex: Int,
    val label: String,
    val languageBadge: String?,
)

data class FullscreenSubtitleTrackOption(
    val id: String,
    val label: String,
    val languageBadge: String?,
    val isContainerParsed: Boolean,
    val containerTrackId: Int = -1,
    val mediaPlayerTrackIndex: Int = -1,
)

/**
 * Compact dark-berry floating Audio & Subtitle track picker shown over the Fullscreen Video Player.
 * Supports touch, mouse hover, keyboard focus, and Android TV D-pad navigation.
 */
@Composable
fun FullscreenTrackPickerPanel(
    audioTracks: List<FullscreenAudioTrackOption>,
    selectedAudioTrackIndex: Int?,
    subtitleTracks: List<FullscreenSubtitleTrackOption>,
    selectedSubtitleId: String?,
    isLoadingSubtitles: Boolean,
    onSelectAudio: (FullscreenAudioTrackOption) -> Unit,
    onSelectSubtitle: (FullscreenSubtitleTrackOption?) -> Unit,
    onDismiss: () -> Unit,
) {
    val closeFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { closeFocusRequester.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x990D060A))
            .pointerInput(onDismiss) {
                detectTapGestures { onDismiss() }
            }
            .safeDrawingPadding()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xF01C0E16),
            border = BorderStroke(1.dp, Color(0x44FFD6E4)),
            tonalElevation = 10.dp,
            shadowElevation = 16.dp,
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .pointerInput(Unit) {
                    detectTapGestures { /* Absorb inside taps */ }
                }
                .purrModalFocusTrap()
                .testTag("fullscreen_track_picker_panel"),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.fullscreen_tracks_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFFFFEEF4),
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .focusRequester(closeFocusRequester)
                            .purrFocusRing(CircleShape)
                            .handHoverCursor()
                            .testTag("fullscreen_track_picker_close"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = Color(0xFFFFEEF4),
                        )
                    }
                }

                HorizontalDivider(color = Color(0x28FFD6E4))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Audio Tracks section
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = PurrMoIcons.AudioTrack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.fullscreen_section_audio),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primaryContainer,
                        )
                    }

                    if (audioTracks.isEmpty()) {
                        Text(
                            text = stringResource(R.string.fullscreen_audio_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xB8FFE6EF),
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    } else {
                        audioTracks.forEach { track ->
                            TrackOptionRow(
                                label = track.label,
                                languageBadge = track.languageBadge,
                                isSelected = track.mediaPlayerTrackIndex == selectedAudioTrackIndex,
                                onClick = { onSelectAudio(track) },
                                tag = "fullscreen_audio_track_${track.mediaPlayerTrackIndex}",
                            )
                        }
                    }

                    Spacer(modifier = Modifier.size(4.dp))
                    HorizontalDivider(color = Color(0x20FFD6E4))
                    Spacer(modifier = Modifier.size(2.dp))

                    // Subtitles section
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = if (selectedSubtitleId != null) {
                                PurrMoIcons.Subtitles
                            } else {
                                PurrMoIcons.SubtitlesOff
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.fullscreen_section_subtitles),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primaryContainer,
                        )
                        if (isLoadingSubtitles) {
                            Spacer(modifier = Modifier.width(6.dp))
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }

                    TrackOptionRow(
                        label = stringResource(R.string.fullscreen_subtitles_off),
                        languageBadge = null,
                        isSelected = selectedSubtitleId == null,
                        onClick = { onSelectSubtitle(null) },
                        tag = "fullscreen_subtitle_off",
                    )

                    if (subtitleTracks.isEmpty()) {
                        Text(
                            text = stringResource(R.string.fullscreen_subtitles_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xB8FFE6EF),
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    } else {
                        subtitleTracks.forEach { track ->
                            TrackOptionRow(
                                label = track.label,
                                languageBadge = track.languageBadge,
                                isSelected = track.id == selectedSubtitleId,
                                onClick = { onSelectSubtitle(track) },
                                tag = "fullscreen_subtitle_track_${track.id}",
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackOptionRow(
    label: String,
    languageBadge: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
        } else {
            Color(0x16FFFFFF)
        },
        border = if (isSelected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
        } else {
            BorderStroke(1.dp, Color(0x1AFFFFFF))
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .purrFocusRing(RoundedCornerShape(14.dp), scaleOnFocus = false)
            .clickable(onClick = onClick)
            .handHoverCursor()
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!languageBadge.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color(0x33FFD6E4)
                    },
                ) {
                    Text(
                        text = languageBadge,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else Color(0xFFFFEEF4),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = Color(0xFFFFEEF4),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
