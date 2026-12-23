package app.velotube.player.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.velotube.player.core.model.AccentKey
import app.velotube.player.core.model.ThemeMode

@Immutable
data class VeloExtendedColors(
    val sponsor: Color,
    val abLoop: Color,
    val liveBadge: Color,
    val miniProgressTrack: Color,
)

private val DefaultDarkExtendedColors = VeloExtendedColors(
    sponsor = SponsorGreen,
    abLoop = AbLoopAmber,
    liveBadge = LiveBadgeRed,
    miniProgressTrack = MiniProgressTrackDark,
)

private val DefaultLightExtendedColors = VeloExtendedColors(
    sponsor = SponsorGreen,
    abLoop = AbLoopAmber,
    liveBadge = LiveBadgeRed,
    miniProgressTrack = MiniProgressTrackLight,
)

val LocalVeloExtendedColors = staticCompositionLocalOf { DefaultDarkExtendedColors }

object VeloTheme {
    val extendedColors: VeloExtendedColors
        @Composable
        get() = LocalVeloExtendedColors.current
}

private fun veloDarkColorScheme(accentKey: AccentKey): ColorScheme {
    val accent = accentPaletteFor(accentKey)
    return darkColorScheme(
        primary = accent.primaryDark,
        onPrimary = accent.onPrimaryDark,
        primaryContainer = accent.primaryContainerDark,
        onPrimaryContainer = accent.onPrimaryContainerDark,
        secondary = ObsidianOnSurfaceVariant,
        onSecondary = ObsidianBackground,
        secondaryContainer = ObsidianSurfaceContainerHigh,
        onSecondaryContainer = ObsidianOnSurface,
        tertiary = SponsorGreen,
        onTertiary = Color(0xFF00210A),
        background = ObsidianBackground,
        onBackground = ObsidianOnSurface,
        surface = ObsidianSurface,
        onSurface = ObsidianOnSurface,
        surfaceVariant = ObsidianSurfaceContainer,
        onSurfaceVariant = ObsidianOnSurfaceVariant,
        surfaceContainerLowest = ObsidianSurfaceContainerLowest,
        surfaceContainerLow = ObsidianSurfaceContainerLow,
        surfaceContainer = ObsidianSurfaceContainer,
        surfaceContainerHigh = ObsidianSurfaceContainerHigh,
        surfaceContainerHighest = ObsidianSurfaceContainerHighest,
        outline = ObsidianOutline,
        outlineVariant = ObsidianOutlineVariant,
        error = Color(0xFFF87171),
        onError = Color(0xFF450A0A),
    )
}

private fun veloLightColorScheme(accentKey: AccentKey): ColorScheme {
    val accent = accentPaletteFor(accentKey)
    return lightColorScheme(
        primary = accent.primaryLight,
        onPrimary = accent.onPrimaryLight,
        primaryContainer = accent.primaryContainerLight,
        onPrimaryContainer = accent.onPrimaryContainerLight,
        secondary = CrispOnSurfaceVariant,
        onSecondary = Color.White,
        secondaryContainer = CrispSurfaceContainer,
        onSecondaryContainer = CrispOnSurface,
        tertiary = SponsorGreen,
        onTertiary = Color.White,
        background = CrispBackground,
        onBackground = CrispOnSurface,
        surface = CrispSurface,
        onSurface = CrispOnSurface,
        surfaceVariant = CrispSurfaceContainerLow,
        onSurfaceVariant = CrispOnSurfaceVariant,
        surfaceContainerLowest = CrispSurfaceContainerLowest,
        surfaceContainerLow = CrispSurfaceContainerLow,
        surfaceContainer = CrispSurfaceContainer,
        surfaceContainerHigh = CrispSurfaceContainerHigh,
        surfaceContainerHighest = CrispSurfaceContainerHighest,
        outline = CrispOutline,
        outlineVariant = CrispOutlineVariant,
        error = Color(0xFFDC2626),
        onError = Color.White,
    )
}

@Composable
fun VeloTubeTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accentKey: AccentKey = AccentKey.CRIMSON,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }

    val context = LocalContext.current
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (useDark) veloDarkColorScheme(accentKey) else veloLightColorScheme(accentKey)
    }

    val extendedColors = if (useDark) DefaultDarkExtendedColors else DefaultLightExtendedColors

    CompositionLocalProvider(LocalVeloExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = VeloTypography,
            content = content,
        )
    }
}
