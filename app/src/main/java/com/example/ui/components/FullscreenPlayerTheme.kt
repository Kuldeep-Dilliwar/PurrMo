package com.example.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Shared Light & Dark visual palette for PurrMo's Fullscreen Video Player, glowing swipe HUD
 * pills, and floating Audio & Subtitles picker. Derived directly from [MaterialTheme.colorScheme]
 * so switching PurrMo's sun/moon toggle updates the entire player instantly.
 */
@Immutable
data class FullscreenPlayerPalette(
    val isDark: Boolean,
    val backdrop: Color,
    val topScrim: Color,
    val bottomScrim: Color,
    val glassSurface: Color,
    val glassSurfaceSubtle: Color,
    val glassSurfaceStrong: Color,
    val glassBorder: Color,
    val modalScrim: Color,
    val contentPrimary: Color,
    val contentSecondary: Color,
    val contentMuted: Color,
    val activeAccentTint: Color,
    val divider: Color,
    val trackInactive: Color,
    val chipUnselected: Color,
    val rowUnselected: Color,
    val rowBorderUnselected: Color,
    val badgeUnselected: Color,
    val subtitleBg: Color,
    val subtitleText: Color,
    val hudBg: Color,
    val hudTrackBg: Color,
    val hudPercentText: Color,
    val hudBrightnessGlow: Color,
    val hudBrightnessFillTop: Color,
    val hudBrightnessFillBottom: Color,
    val hudBrightnessBorder: Color,
    val hudBrightnessIcon: Color,
    val hudVolumeMutedIcon: Color,
    val hudVolumeMutedGlow: Color,
    val hudVolumeMutedTop: Color,
    val hudVolumeMutedBottom: Color,
    val hudVolumeMutedBorder: Color,
    val hudVolumeActiveFillTop: Color,
    val hudVolumeActiveFillBottom: Color,
    val hudVolumeActiveGlow: Color,
    val hudVolumeActiveBorder: Color,
)

@Composable
fun rememberFullscreenPlayerPalette(
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
): FullscreenPlayerPalette {
    val isDark = colorScheme.background.luminance() < 0.5f
    return remember(colorScheme, isDark) {
        if (isDark) {
            FullscreenPlayerPalette(
                isDark = true,
                backdrop = Color.Black,
                topScrim = Color(0xC810070C),
                bottomScrim = Color(0xD910070C),
                glassSurface = Color(0x9926141D),
                glassSurfaceSubtle = Color(0x5526141D),
                glassSurfaceStrong = Color(0xF01C0E16),
                glassBorder = Color(0x3DFFD6E4),
                modalScrim = Color(0x990D060A),
                contentPrimary = Color(0xFFFFEEF4),
                contentSecondary = Color(0xCCFFE0EC),
                contentMuted = Color(0xB8FFE6EF),
                activeAccentTint = colorScheme.primaryContainer,
                divider = Color(0x28FFD6E4),
                trackInactive = Color(0x55FFFFFF),
                chipUnselected = Color(0x22FFFFFF),
                rowUnselected = Color(0x16FFFFFF),
                rowBorderUnselected = Color(0x1AFFFFFF),
                badgeUnselected = Color(0x33FFD6E4),
                subtitleBg = Color(0xBF12080E),
                subtitleText = Color(0xFFFFF8FA),
                hudBg = Color(0xCC22101A),
                hudTrackBg = Color(0x40FFFFFF),
                hudPercentText = Color(0xFFFFF4F8),
                hudBrightnessGlow = Color(0xFFFFCA80),
                hudBrightnessFillTop = Color(0xFFFFE6A8),
                hudBrightnessFillBottom = Color(0xFFFFA870),
                hudBrightnessBorder = Color(0x66FFE2A8),
                hudBrightnessIcon = Color(0xFFFFF0C8),
                hudVolumeMutedIcon = Color(0xFFD2C0C9),
                hudVolumeMutedGlow = Color(0xFF9E8A94),
                hudVolumeMutedTop = Color(0xFF8C7A84),
                hudVolumeMutedBottom = Color(0xFF6B5A64),
                hudVolumeMutedBorder = Color(0x40C9B5BF),
                hudVolumeActiveFillTop = colorScheme.primaryContainer,
                hudVolumeActiveFillBottom = colorScheme.primary,
                hudVolumeActiveGlow = colorScheme.primaryContainer,
                hudVolumeActiveBorder = Color(0x66FFD6E4),
            )
        } else {
            FullscreenPlayerPalette(
                isDark = false,
                backdrop = colorScheme.background,
                topScrim = colorScheme.surface.copy(alpha = 0.88f),
                bottomScrim = colorScheme.surface.copy(alpha = 0.92f),
                glassSurface = colorScheme.surfaceContainerLowest.copy(alpha = 0.88f),
                glassSurfaceSubtle = colorScheme.surfaceContainerLowest.copy(alpha = 0.80f),
                glassSurfaceStrong = colorScheme.surfaceContainerLowest.copy(alpha = 0.96f),
                glassBorder = colorScheme.outline.copy(alpha = 0.42f),
                modalScrim = Color(0x663A202B),
                contentPrimary = colorScheme.onSurface,
                contentSecondary = colorScheme.onSurfaceVariant,
                contentMuted = colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                activeAccentTint = colorScheme.primary,
                divider = colorScheme.outlineVariant.copy(alpha = 0.65f),
                trackInactive = colorScheme.outlineVariant.copy(alpha = 0.85f),
                chipUnselected = colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                rowUnselected = colorScheme.surfaceContainerLow,
                rowBorderUnselected = colorScheme.outlineVariant.copy(alpha = 0.55f),
                badgeUnselected = colorScheme.primaryContainer.copy(alpha = 0.72f),
                subtitleBg = colorScheme.surfaceContainerLowest.copy(alpha = 0.92f),
                subtitleText = colorScheme.onSurface,
                hudBg = colorScheme.surfaceContainerLowest.copy(alpha = 0.94f),
                hudTrackBg = colorScheme.surfaceContainerHighest.copy(alpha = 0.88f),
                hudPercentText = colorScheme.onSurface,
                hudBrightnessGlow = Color(0xFFFFBC6B),
                hudBrightnessFillTop = Color(0xFFFFD17A),
                hudBrightnessFillBottom = Color(0xFFF58F52),
                hudBrightnessBorder = Color(0x88EBA457),
                hudBrightnessIcon = Color(0xFFD67322),
                hudVolumeMutedIcon = colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                hudVolumeMutedGlow = colorScheme.outlineVariant,
                hudVolumeMutedTop = Color(0xFFC4B0B9),
                hudVolumeMutedBottom = Color(0xFF9E8B95),
                hudVolumeMutedBorder = colorScheme.outlineVariant.copy(alpha = 0.75f),
                hudVolumeActiveFillTop = colorScheme.primaryContainer,
                hudVolumeActiveFillBottom = colorScheme.primary,
                hudVolumeActiveGlow = colorScheme.primary.copy(alpha = 0.65f),
                hudVolumeActiveBorder = colorScheme.primary.copy(alpha = 0.40f),
            )
        }
    }
}
