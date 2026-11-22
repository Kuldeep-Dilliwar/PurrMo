package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R

/**
 * Interactive visual trim timeline displaying decoded filmstrip thumbnails with shaded out-of-range
 * wings, a plush blush-pink Material 3 RangeSlider, and live original -> slow-mo duration readouts.
 */
@Composable
fun TrimFilmstripBar(
    thumbnails: List<Bitmap>,
    totalDurationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    projectedOutputDurationMs: Long,
    onTrimChanged: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeTotal = totalDurationMs.coerceAtLeast(500L).toFloat()
    val startFrac = (trimStartMs.toFloat() / safeTotal).coerceIn(0f, 1f)
    val endFrac = (trimEndMs.toFloat() / safeTotal).coerceIn(startFrac, 1f)
    val trimmedMs = (trimEndMs - trimStartMs).coerceAtLeast(0L)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.label_trim_range),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Text(
                    text = "${formatDurationMs(trimmedMs)} → ${formatDurationMs(projectedOutputDurationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Filmstrip visual track with shaded excluded wings
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(
                    width = 1.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(16.dp),
                ),
        ) {
            if (thumbnails.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxSize()) {
                    thumbnails.forEach { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }

            // Shaded overlays outside the active trim range
            Row(modifier = Modifier.fillMaxSize()) {
                if (startFrac > 0.005f) {
                    Box(
                        modifier = Modifier
                            .weight(startFrac)
                            .fillMaxHeight()
                            .background(Color(0xA6200D16)),
                    )
                }
                val activeWeight = (endFrac - startFrac).coerceAtLeast(0.02f)
                Box(
                    modifier = Modifier
                        .weight(activeWeight)
                        .fillMaxHeight()
                        .border(
                            width = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(12.dp),
                        ),
                )
                val rightWeight = (1f - endFrac)
                if (rightWeight > 0.005f) {
                    Box(
                        modifier = Modifier
                            .weight(rightWeight)
                            .fillMaxHeight()
                            .background(Color(0xA6200D16)),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        RangeSlider(
            value = trimStartMs.toFloat()..trimEndMs.toFloat(),
            onValueChange = { range ->
                onTrimChanged(range.start.toLong(), range.endInclusive.toLong())
            },
            valueRange = 0f..safeTotal,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("trim_range_slider"),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "In ${formatDurationMs(trimStartMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Out ${formatDurationMs(trimEndMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
