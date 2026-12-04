package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Draws a subtle strawberry-milk radial glow atmosphere behind primary screens.
 */
@Composable
fun Modifier.strawberryMilkAtmosphere(): Modifier {
    val bg = MaterialTheme.colorScheme.background
    val blush = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    val peach = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.32f)
    return this.drawBehind {
        drawRect(color = bg)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(blush, Color.Transparent),
                center = Offset(size.width * 0.15f, size.height * 0.08f),
                radius = size.maxDimension * 0.58f,
            ),
            radius = size.maxDimension * 0.58f,
            center = Offset(size.width * 0.15f, size.height * 0.08f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(peach, Color.Transparent),
                center = Offset(size.width * 0.88f, size.height * 0.30f),
                radius = size.maxDimension * 0.48f,
            ),
            radius = size.maxDimension * 0.48f,
            center = Offset(size.width * 0.88f, size.height * 0.30f),
        )
    }
}

/**
 * Playful minimal cat-silhouette brand emblem with tiny inner pink ears for the top studio bar.
 */
@Composable
fun CatEarBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    val primary = MaterialTheme.colorScheme.primary
    val innerEar = MaterialTheme.colorScheme.primaryContainer
    val eyeColor = MaterialTheme.colorScheme.onPrimary

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        // Left & right cat ears
        val leftEar = Path().apply {
            moveTo(w * 0.14f, h * 0.50f)
            lineTo(w * 0.18f, h * 0.10f)
            lineTo(w * 0.44f, h * 0.32f)
            close()
        }
        val rightEar = Path().apply {
            moveTo(w * 0.86f, h * 0.50f)
            lineTo(w * 0.82f, h * 0.10f)
            lineTo(w * 0.56f, h * 0.32f)
            close()
        }
        drawPath(leftEar, color = primary, style = Fill)
        drawPath(rightEar, color = primary, style = Fill)

        // Inner ear blush triangles
        val leftInner = Path().apply {
            moveTo(w * 0.21f, h * 0.42f)
            lineTo(w * 0.23f, h * 0.20f)
            lineTo(w * 0.37f, h * 0.33f)
            close()
        }
        val rightInner = Path().apply {
            moveTo(w * 0.79f, h * 0.42f)
            lineTo(w * 0.77f, h * 0.20f)
            lineTo(w * 0.63f, h * 0.33f)
            close()
        }
        drawPath(leftInner, color = innerEar, style = Fill)
        drawPath(rightInner, color = innerEar, style = Fill)

        // Round kitty face
        drawOval(
            color = primary,
            topLeft = Offset(w * 0.10f, h * 0.28f),
            size = Size(w * 0.80f, h * 0.64f),
        )

        // Tiny eyes & nose sparkle
        drawCircle(color = eyeColor, radius = w * 0.055f, center = Offset(w * 0.36f, h * 0.57f))
        drawCircle(color = eyeColor, radius = w * 0.055f, center = Offset(w * 0.64f, h * 0.57f))
        drawCircle(color = innerEar, radius = w * 0.04f, center = Offset(w * 0.50f, h * 0.65f))
    }
}

/**
 * Custom animated paw-print progress meter for optical-flow rendering.
 */
@Composable
fun PawProgressMeter(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessHigh,
        ),
        label = "paw_progress",
    )
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val fillStart = MaterialTheme.colorScheme.primary
    val fillEnd = MaterialTheme.colorScheme.tertiary
    val pawPadColor = MaterialTheme.colorScheme.onPrimary

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(26.dp),
    ) {
        val trackHeight = 12.dp.toPx()
        val cy = size.height / 2f
        val radius = trackHeight / 2f
        val padRadius = 11.dp.toPx()
        val usableWidth = (size.width - padRadius * 2f).coerceAtLeast(1f)
        val fillX = padRadius + usableWidth * animatedProgress

        // Track background
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, cy - trackHeight / 2f),
            size = Size(size.width, trackHeight),
            cornerRadius = CornerRadius(radius, radius),
        )

        // Gradient progress fill
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(fillStart, fillEnd)),
            topLeft = Offset(0f, cy - trackHeight / 2f),
            size = Size(fillX.coerceAtLeast(trackHeight), trackHeight),
            cornerRadius = CornerRadius(radius, radius),
        )

        // Cute cat paw badge riding at the progress head
        drawCircle(
            color = fillStart,
            radius = padRadius,
            center = Offset(fillX, cy),
        )
        // Main center pad + 3 tiny toe beans
        drawCircle(
            color = pawPadColor,
            radius = padRadius * 0.34f,
            center = Offset(fillX, cy + padRadius * 0.14f),
        )
        drawCircle(
            color = pawPadColor,
            radius = padRadius * 0.15f,
            center = Offset(fillX - padRadius * 0.34f, cy - padRadius * 0.22f),
        )
        drawCircle(
            color = pawPadColor,
            radius = padRadius * 0.16f,
            center = Offset(fillX, cy - padRadius * 0.34f),
        )
        drawCircle(
            color = pawPadColor,
            radius = padRadius * 0.15f,
            center = Offset(fillX + padRadius * 0.34f, cy - padRadius * 0.22f),
        )
    }
}

fun formatDurationMs(ms: Long): String {
    val totalTenths = (ms.coerceAtLeast(0L) / 100L)
    val seconds = totalTenths / 10L
    val tenths = totalTenths % 10L
    return when {
        seconds >= 3600L -> {
            val hours = seconds / 3600L
            val mins = (seconds % 3600L) / 60L
            val remSecs = seconds % 60L
            "%d:%02d:%02d".format(hours, mins, remSecs)
        }
        seconds >= 60L -> {
            val mins = seconds / 60L
            val remSecs = seconds % 60L
            "%d:%02d.%d".format(mins, remSecs, tenths)
        }
        else -> "%d.%ds".format(seconds, tenths)
    }
}
