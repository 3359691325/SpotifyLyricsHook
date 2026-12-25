package io.github.spotifylyricshook.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val SpotifyGreen = Color(0xFF1DB954)
val SpotifyGreenDark = Color(0xFF169C46)
val SpotifyGreenSoft = Color(0xFF1ED760)

private val DarkColors = darkColorScheme(
    primary = SpotifyGreen,
    onPrimary = Color(0xFF00210B),
    primaryContainer = Color(0xFF0E3A1E),
    onPrimaryContainer = Color(0xFFA7F3C0),
    secondary = Color(0xFF7AD69A),
    onSecondary = Color(0xFF06381A),
    secondaryContainer = Color(0xFF1B2E22),
    onSecondaryContainer = Color(0xFFC8F5D6),
    tertiary = Color(0xFFFFB74D),
    onTertiary = Color(0xFF3E2200),
    tertiaryContainer = Color(0xFF422A06),
    onTertiaryContainer = Color(0xFFFFDFB0),
    background = Color(0xFF0C0F0D),
    onBackground = Color(0xFFECEFED),
    surface = Color(0xFF121614),
    onSurface = Color(0xFFECEFED),
    surfaceVariant = Color(0xFF1D2420),
    onSurfaceVariant = Color(0xFF9EA9A2),
    surfaceContainerLowest = Color(0xFF0B0E0C),
    surfaceContainerLow = Color(0xFF141916),
    surfaceContainer = Color(0xFF191F1B),
    surfaceContainerHigh = Color(0xFF202723),
    surfaceContainerHighest = Color(0xFF28312C),
    outline = Color(0xFF3D4942),
    outlineVariant = Color(0xFF27312B),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF470006),
    errorContainer = Color(0xFF451619),
    onErrorContainer = Color(0xFFFFDAD8)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF138A3E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6F5DF),
    onPrimaryContainer = Color(0xFF053816),
    secondary = Color(0xFF2E6B47),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3F2E8),
    onSecondaryContainer = Color(0xFF103520),
    tertiary = Color(0xFFB86B00),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE7C2),
    onTertiaryContainer = Color(0xFF3A2000),
    background = Color(0xFFF4F7F5),
    onBackground = Color(0xFF141B16),
    surface = Color(0xFFFAFCFB),
    onSurface = Color(0xFF141B16),
    surfaceVariant = Color(0xFFE6ECE8),
    onSurfaceVariant = Color(0xFF55625A),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F9F7),
    surfaceContainer = Color(0xFFEEF3F0),
    surfaceContainerHigh = Color(0xFFE7EDE9),
    surfaceContainerHighest = Color(0xFFDFE6E2),
    outline = Color(0xFFB5C2B9),
    outlineVariant = Color(0xFFD8E1DC),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SpotifyLyricsHookTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = AppShapes,
        content = content
    )
}
