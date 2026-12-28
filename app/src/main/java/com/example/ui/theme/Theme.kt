package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PodVoiceDarkColorScheme = darkColorScheme(
    primary = SpatialCyan,
    onPrimary = OnSpatialCyan,
    primaryContainer = SpatialCyanContainer,
    onPrimaryContainer = OnSpatialCyanContainer,
    secondary = VoiceIris,
    onSecondary = OnVoiceIris,
    secondaryContainer = VoiceIrisContainer,
    onSecondaryContainer = OnVoiceIrisContainer,
    tertiary = LiveMint,
    onTertiary = OnLiveMint,
    tertiaryContainer = LiveMintContainer,
    onTertiaryContainer = OnLiveMintContainer,
    error = CoralError,
    onError = OnCoralError,
    errorContainer = CoralErrorContainer,
    onErrorContainer = OnCoralErrorContainer,
    background = ObsidianBackground,
    onBackground = TextPrimaryDark,
    surface = ObsidianSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianSurfaceContainer,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = ObsidianSurfaceLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineVariant,
)

private val PodVoiceLightColorScheme = lightColorScheme(
    primary = DeepAcousticTeal,
    onPrimary = OnDeepAcousticTeal,
    primaryContainer = DeepAcousticTealContainer,
    onPrimaryContainer = OnDeepAcousticTealContainer,
    secondary = IndigoVoiceLight,
    onSecondary = OnIndigoVoiceLight,
    secondaryContainer = IndigoVoiceContainerLight,
    onSecondaryContainer = OnIndigoVoiceContainerLight,
    tertiary = MintConnectedLight,
    onTertiary = OnMintConnectedLight,
    tertiaryContainer = MintConnectedContainerLight,
    onTertiaryContainer = OnMintConnectedContainerLight,
    background = CeramicBackground,
    onBackground = TextPrimaryLight,
    surface = CeramicSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = CeramicSurfaceContainer,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = CeramicSurface,
    surfaceContainerLow = CeramicSurfaceLow,
    surfaceContainer = CeramicSurfaceContainer,
    surfaceContainerHigh = CeramicSurfaceHigh,
    outline = CeramicOutline,
    outlineVariant = CeramicOutlineVariant,
)

private val PodVoiceShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) PodVoiceDarkColorScheme else PodVoiceLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = PodVoiceShapes,
        content = content,
    )
}
