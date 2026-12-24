package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.FullscreenGestureMath
import com.example.engine.SwipeControlKind

/**
 * Glowing vertical capsule HUD shown on the opposite side of the active thumb while
 * swiping to adjust screen brightness (left swipe → right pill) or system media volume
 * (right swipe → left pill) inside PurrMo's Fullscreen Video Player.
 */
@Composable
fun FullscreenSwipeHudPill(
    kind: SwipeControlKind,
    normalizedLevel: Float,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val isBrightness = kind == SwipeControlKind.BRIGHTNESS
    val clampedLevel = normalizedLevel.coerceIn(0f, 1f)
    val percent = FullscreenGestureMath.toPercent(clampedLevel)
    val animatedFill by animateFloatAsState(
        targetValue = clampedLevel,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "hud_fill_level",
    )

    val palette = rememberFullscreenPlayerPalette()

    val glowColor = when {
        isBrightness -> palette.hudBrightnessGlow
        percent == 0 -> palette.hudVolumeMutedGlow
        else -> palette.hudVolumeActiveGlow
    }
    val fillBrush = when {
        isBrightness -> Brush.verticalGradient(
            colors = listOf(palette.hudBrightnessFillTop, palette.hudBrightnessFillBottom),
        )
        percent == 0 -> Brush.verticalGradient(
            colors = listOf(palette.hudVolumeMutedTop, palette.hudVolumeMutedBottom),
        )
        else -> Brush.verticalGradient(
            colors = listOf(palette.hudVolumeActiveFillTop, palette.hudVolumeActiveFillBottom),
        )
    }
    val borderColor = when {
        isBrightness -> palette.hudBrightnessBorder
        percent == 0 -> palette.hudVolumeMutedBorder
        else -> palette.hudVolumeActiveBorder
    }
    val iconVector = when {
        isBrightness && percent >= 67 -> PurrMoIcons.BrightnessHigh
        isBrightness && percent >= 34 -> PurrMoIcons.BrightnessMedium
        isBrightness -> PurrMoIcons.BrightnessLow
        percent == 0 -> PurrMoIcons.VolumeOff
        percent < 50 -> PurrMoIcons.VolumeDown
        else -> PurrMoIcons.VolumeUp
    }
    val iconTint = when {
        isBrightness -> palette.hudBrightnessIcon
        percent == 0 -> palette.hudVolumeMutedIcon
        else -> palette.contentPrimary
    }
    val a11yLabel = if (isBrightness) {
        stringResource(R.string.fullscreen_brightness_level, percent)
    } else {
        stringResource(R.string.fullscreen_volume_level, percent)
    }
    val pillTag = if (isBrightness) "fullscreen_brightness_hud" else "fullscreen_volume_hud"
    val glowAlpha = if (palette.isDark) {
        (0.14f + 0.24f * animatedFill).coerceIn(0.10f, 0.42f)
    } else {
        (0.16f + 0.22f * animatedFill).coerceIn(0.12f, 0.38f)
    }

    AnimatedVisibility(
        visible = visible && kind != SwipeControlKind.NONE,
        enter = fadeIn() + scaleIn(
            initialScale = 0.88f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        ),
        exit = fadeOut() + scaleOut(targetScale = 0.92f),
        modifier = modifier,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glowColor.copy(alpha = glowAlpha),
                                Color.Transparent,
                            ),
                            center = Offset(size.width / 2f, size.height / 2f),
                            radius = size.maxDimension * 0.72f,
                        ),
                        radius = size.maxDimension * 0.72f,
                    )
                },
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = palette.hudBg,
                border = BorderStroke(1.dp, borderColor),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .width(56.dp)
                    .height(204.dp)
                    .semantics { contentDescription = a11yLabel }
                    .testTag(pillTag),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                ) {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp),
                    )

                    // Recessed vertical track with smooth bottom-anchored glowing fill
                    Box(
                        contentAlignment = Alignment.BottomCenter,
                        modifier = Modifier
                            .width(8.dp)
                            .weight(1f)
                            .clip(CircleShape)
                            .background(palette.hudTrackBg),
                    ) {
                        if (animatedFill > 0.005f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(animatedFill.coerceIn(0f, 1f))
                                    .clip(CircleShape)
                                    .background(fillBrush),
                            )
                        }
                    }

                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = palette.hudPercentText,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
