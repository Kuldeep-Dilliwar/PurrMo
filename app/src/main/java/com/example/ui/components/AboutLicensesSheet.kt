package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.engine.PurrTempCacheManager
import com.example.engine.TempCacheSummary
import com.example.engine.TempCacheSweepResult
import com.example.ui.input.ShortcutGuideEntry
import com.example.ui.input.StudioShortcutResolver
import kotlinx.coroutines.launch

/**
 * Strawberry Milk & Velvet Berry adaptive sheet/modal displaying PurrMo app details,
 * zero-tracking offline engine summary, PC/Waydroid keyboard & mouse shortcuts guide,
 * and complete third-party font & library licenses.
 */
@Composable
fun AboutLicensesSheet(
    onDismiss: () -> Unit,
    onInspectTempCache: suspend () -> TempCacheSummary = { TempCacheSummary() },
    onClearTempCache: suspend () -> TempCacheSweepResult = { TempCacheSweepResult() },
) {
    var expandedLicense by rememberSaveable { mutableStateOf<LicenseType?>(null) }
    val initialCardFocusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var cacheSummary by remember { mutableStateOf<TempCacheSummary?>(null) }
    var isClearingCache by remember { mutableStateOf(false) }
    var clearStatusMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        cacheSummary = runCatching { onInspectTempCache() }.getOrDefault(TempCacheSummary())
    }

    AdaptivePurrSheet(
        onDismiss = onDismiss,
        sheetTestTag = "about_licenses_sheet",
        maxDesktopWidth = 620.dp,
        initialFocusRequester = initialCardFocusRequester,
        footer = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .purrFocusRing(RoundedCornerShape(50))
                        .handHoverCursor()
                        .testTag("about_licenses_dismiss_button"),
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                CatEarBrandMark(size = 40.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.about_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.about_sheet_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // Pure-Kotlin & Zero-FFmpeg / Zero-OpenCV Privacy Highlight Card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(initialCardFocusRequester)
                    .purrTvReadableCard(RoundedCornerShape(20.dp), isTopCard = true),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.about_engine_badge),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = stringResource(R.string.about_engine_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Storage & Temp Cache Inspector + Manual Clear Button
            StorageTempCacheCard(
                summary = cacheSummary,
                isClearing = isClearingCache,
                statusMessage = clearStatusMessage,
                onClearClick = {
                    if (isClearingCache) return@StorageTempCacheCard
                    isClearingCache = true
                    scope.launch {
                        val result = runCatching { onClearTempCache() }
                            .getOrDefault(TempCacheSweepResult())
                        val updated = runCatching { onInspectTempCache() }
                            .getOrDefault(TempCacheSummary())
                        cacheSummary = updated
                        clearStatusMessage = when {
                            result.freedBytes > 0L -> context.getString(
                                R.string.about_storage_cleared_freed,
                                PurrTempCacheManager.formatStorageSize(result.freedBytes),
                            )
                            updated.protectedBytes > 0L -> context.getString(
                                R.string.about_storage_cleared_active_protected,
                                PurrTempCacheManager.formatStorageSize(updated.protectedBytes),
                            )
                            else -> context.getString(R.string.about_storage_cleared_already_clean)
                        }
                        isClearingCache = false
                    }
                },
            )

            // Keyboard & Mouse Shortcuts Reference (PC / ChromeOS / Waydroid)
            KeyboardShortcutsReferenceCard(
                entries = StudioShortcutResolver.STUDIO_SHORTCUT_GUIDE_ENTRIES,
            )

            // Section 1: Bundled Fonts (SIL OFL 1.1)
            Text(
                text = stringResource(R.string.about_section_fonts),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OpenSourceLicenses.bundledFonts.forEach { component ->
                    LicenseComponentCard(component = component)
                }
            }

            // Section 2: Runtime Libraries & Icons (Apache 2.0)
            Text(
                text = stringResource(R.string.about_section_libraries),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OpenSourceLicenses.runtimeLibraries.forEach { component ->
                    LicenseComponentCard(component = component)
                }
            }

            // Section 3: Full Verbatim License Texts
            Text(
                text = stringResource(R.string.about_section_full_texts),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    LicenseType.SIL_OFL_1_1,
                    LicenseType.APACHE_2_0,
                    LicenseType.GPL_3_0,
                ).forEach { licenseType ->
                    ExpandableLicenseTextCard(
                        licenseType = licenseType,
                        expanded = expandedLicense == licenseType,
                        onToggle = {
                            expandedLicense = if (expandedLicense == licenseType) null else licenseType
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StorageTempCacheCard(
    summary: TempCacheSummary?,
    isClearing: Boolean,
    statusMessage: String?,
    onClearClick: () -> Unit,
) {
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var cardSize by remember { mutableStateOf(IntSize.Zero) }

    val badgeLabel = when {
        summary == null -> stringResource(R.string.about_storage_measuring)
        summary.totalBytes <= 0L -> stringResource(R.string.about_storage_clean_badge)
        else -> stringResource(
            R.string.about_storage_usage_badge,
            PurrTempCacheManager.formatStorageSize(summary.totalBytes),
        )
    }
    val isClean = summary != null && summary.totalBytes <= 0L

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { cardSize = it }
            .bringIntoViewRequester(bringIntoViewRequester)
            .testTag("about_storage_cache_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.about_storage_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (isClean) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isClean) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("about_storage_cache_size_badge"),
                    )
                }
            }

            Text(
                text = stringResource(R.string.about_storage_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (summary != null && summary.protectedBytes > 0L) {
                Text(
                    text = stringResource(
                        R.string.about_storage_protected_note,
                        PurrTempCacheManager.formatStorageSize(summary.protectedBytes),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            AnimatedVisibility(visible = !statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("about_storage_cache_status"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = statusMessage.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            FilledTonalButton(
                onClick = onClearClick,
                enabled = !isClearing,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .onFocusChanged { state ->
                        if (state.isFocused) {
                            scope.launch {
                                val padPx = with(density) { 44.dp.toPx() }
                                val w = cardSize.width.toFloat().coerceAtLeast(1f)
                                val h = cardSize.height.toFloat().coerceAtLeast(1f)
                                bringIntoViewRequester.bringIntoView(
                                    Rect(left = 0f, top = -padPx, right = w, bottom = h + padPx),
                                )
                            }
                        }
                    }
                    .purrFocusRing(RoundedCornerShape(50))
                    .handHoverCursor()
                    .testTag("about_clear_cache_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isClearing) {
                        stringResource(R.string.about_storage_clearing_button)
                    } else {
                        stringResource(R.string.about_storage_clear_button)
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun KeyboardShortcutsReferenceCard(
    entries: List<ShortcutGuideEntry>,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .purrTvReadableCard(RoundedCornerShape(20.dp))
            .testTag("about_shortcuts_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.about_section_shortcuts),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.about_shortcuts_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                entries.forEach { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                            ),
                        ) {
                            Text(
                                text = entry.keys,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Text(
                            text = entry.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseComponentCard(
    component: OpenSourceComponent,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .purrTvReadableCard(RoundedCornerShape(18.dp)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = component.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = component.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = component.licenseType.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }
            Text(
                text = component.copyright,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = component.details,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ExpandableLicenseTextCard(
    licenseType: LicenseType,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val isTelevisionMode = LocalIsTelevisionMode.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (expanded) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("license_accordion_${licenseType.name.lowercase()}"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .purrFocusRing(RoundedCornerShape(18.dp), scaleOnFocus = false)
                    .handHoverCursor()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = licenseType.fullName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (expanded) {
                            stringResource(R.string.about_tap_to_collapse)
                        } else {
                            stringResource(R.string.about_tap_to_read)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = if (expanded) {
                        Icons.Rounded.KeyboardArrowUp
                    } else {
                        Icons.Rounded.KeyboardArrowDown
                    },
                    contentDescription = licenseType.fullName,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (isTelevisionMode) {
                        val licenseScrollState = rememberScrollState()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.tv_license_reader_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp)
                                    .purrTvScrollableTextPanel(
                                        scrollState = licenseScrollState,
                                        shape = RoundedCornerShape(14.dp),
                                    )
                                    .verticalScroll(licenseScrollState)
                                    .padding(10.dp)
                                    .testTag("license_text_reader_${licenseType.name.lowercase()}"),
                            ) {
                                Text(
                                    text = OpenSourceLicenses.fullTextFor(licenseType),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = OpenSourceLicenses.fullTextFor(licenseType),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }
        }
    }
}
