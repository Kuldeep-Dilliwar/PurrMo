package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PurrMoLightColorScheme = lightColorScheme(
    primary = BerryRosePrimary,
    onPrimary = PureCreamOnPrimary,
    primaryContainer = CottonCandyPrimaryContainer,
    onPrimaryContainer = DeepBerryOnPrimaryContainer,
    secondary = DustyMauveSecondary,
    onSecondary = PureCreamOnPrimary,
    secondaryContainer = SoftMauveSecondaryContainer,
    onSecondaryContainer = EspressoPlumOnSecondaryContainer,
    tertiary = PeachCreamTertiary,
    onTertiary = PureCreamOnPrimary,
    tertiaryContainer = SoftPeachTertiaryContainer,
    onTertiaryContainer = DeepTerracottaOnTertiaryContainer,
    background = VanillaMilkBackground,
    onBackground = EspressoCocoaOnSurface,
    surface = VanillaMilkBackground,
    onSurface = EspressoCocoaOnSurface,
    surfaceVariant = BlushPetalContainer,
    onSurfaceVariant = WarmPlumOnSurfaceVariant,
    surfaceContainerLowest = PureCreamOnPrimary,
    surfaceContainerLow = CreamBlossomSurface,
    surfaceContainer = BlushPetalContainer,
    surfaceContainerHigh = StrawberryYogurtContainer,
    surfaceContainerHighest = RoseSorbetContainerHigh,
    outline = SoftRoseOutline,
    outlineVariant = SoftRoseOutlineVariant,
    error = BerryError,
    onError = PureCreamOnPrimary,
    errorContainer = BerryErrorContainer,
    onErrorContainer = DeepBerryOnPrimaryContainer,
)

private val ColorErrorDark = androidx.compose.ui.graphics.Color(0xFFFFB2BE)

private val PurrMoDarkColorScheme = darkColorScheme(
    primary = NeonStrawberryPrimary,
    onPrimary = DeepCocoaOnPrimaryDark,
    primaryContainer = VelvetRosePrimaryContainer,
    onPrimaryContainer = SoftBlushOnPrimaryContainerDark,
    secondary = SoftLilacMauveSecondary,
    onSecondary = DeepCocoaOnPrimaryDark,
    secondaryContainer = DarkMauveSecondaryContainer,
    onSecondaryContainer = RoseCreamOnSurfaceDark,
    tertiary = PeachGlowTertiary,
    onTertiary = DeepTerracottaOnTertiaryContainer,
    tertiaryContainer = DarkPeachTertiaryContainer,
    onTertiaryContainer = SoftPeachTertiaryContainer,
    background = VelvetPlumBackground,
    onBackground = RoseCreamOnSurfaceDark,
    surface = VelvetPlumBackground,
    onSurface = RoseCreamOnSurfaceDark,
    surfaceVariant = DarkBerryContainer,
    onSurfaceVariant = MutedRoseOnSurfaceVariantDark,
    surfaceContainerLowest = VelvetPlumBackground,
    surfaceContainerLow = DarkBerrySurface,
    surfaceContainer = DarkBerryContainer,
    surfaceContainerHigh = DarkBerryContainerHigh,
    surfaceContainerHighest = DarkBerryContainerHighest,
    outline = SoftRoseOutline,
    outlineVariant = DarkRoseOutlineVariant,
    error = ColorErrorDark,
    onError = DeepCocoaOnPrimaryDark,
)

val PurrMoShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

@Composable
fun PurrMoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) PurrMoDarkColorScheme else PurrMoLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = PurrMoTypography,
        shapes = PurrMoShapes,
        content = content,
    )
}
