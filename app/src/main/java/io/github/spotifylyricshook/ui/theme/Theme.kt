package io.github.spotifylyricshook.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import io.github.spotifylyricshook.config.LyricsSource
import io.github.spotifylyricshook.config.ThemeMode

val SpotifyGreen = Color(0xFF1ED760)
val SpotifyGreenDeep = Color(0xFF118A3B)

// 歌词平台品牌识别色（在卡片徽章中以柔和透明底色呈现）
object SourceBrandColors {
    val NetEase = Color(0xFFE84855)
    val QqMusic = Color(0xFF1DB954)
    val KuGou = Color(0xFF2B8CEE)
    val LrcLib = Color(0xFF7B6EF6)

    fun colorFor(source: LyricsSource): Color = when (source) {
        LyricsSource.NETEASE -> NetEase
        LyricsSource.QQ -> QqMusic
        LyricsSource.KUGOU -> KuGou
        LyricsSource.LRCLIB -> LrcLib
    }
}

private val DarkColors = darkColorScheme(
    primary = SpotifyGreen,
    onPrimary = Color(0xFF00210B),
    primaryContainer = Color(0xFF0C381D),
    onPrimaryContainer = Color(0xFFB7F8CB),
    secondary = Color(0xFF8CE2AA),
    onSecondary = Color(0xFF05381A),
    secondaryContainer = Color(0xFF182C20),
    onSecondaryContainer = Color(0xFFCCF6DA),
    tertiary = Color(0xFFFFB84D),
    onTertiary = Color(0xFF3E2200),
    tertiaryContainer = Color(0xFF3F2909),
    onTertiaryContainer = Color(0xFFFFE1B3),
    background = Color(0xFF090C0A),
    onBackground = Color(0xFFF0F4F1),
    surface = Color(0xFF101412),
    onSurface = Color(0xFFF0F4F1),
    surfaceVariant = Color(0xFF1A221D),
    onSurfaceVariant = Color(0xFF9AA89F),
    surfaceContainerLowest = Color(0xFF0C100E),
    surfaceContainerLow = Color(0xFF131916),
    surfaceContainer = Color(0xFF171E1A),
    surfaceContainerHigh = Color(0xFF1F2823),
    surfaceContainerHighest = Color(0xFF28332D),
    outline = Color(0xFF425048),
    outlineVariant = Color(0xFF232E27),
    error = Color(0xFFFF6E6E),
    onError = Color(0xFF470006),
    errorContainer = Color(0xFF431619),
    onErrorContainer = Color(0xFFFFDAD8)
)

private val LightColors = lightColorScheme(
    primary = SpotifyGreenDeep,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6F6E0),
    onPrimaryContainer = Color(0xFF043817),
    secondary = Color(0xFF2D6A46),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE5F3EA),
    onSecondaryContainer = Color(0xFF0E351E),
    tertiary = Color(0xFFC26A00),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFEBCE),
    onTertiaryContainer = Color(0xFF3A1F00),
    background = Color(0xFFF3F6F4),
    onBackground = Color(0xFF121A15),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF121A15),
    surfaceVariant = Color(0xFFE7EFEA),
    onSurfaceVariant = Color(0xFF56645C),
    surfaceContainerLowest = Color(0xFFF9FBF9),
    surfaceContainerLow = Color(0xFFF6F9F7),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEDF3EF),
    surfaceContainerHighest = Color(0xFFE2EBE5),
    outline = Color(0xFFB0BFB6),
    outlineVariant = Color(0xFFE0E8E3),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val AppTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp
    )
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SpotifyLyricsHookTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !useDark
                    isAppearanceLightNavigationBars = !useDark
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = if (useDark) DarkColors else LightColors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
