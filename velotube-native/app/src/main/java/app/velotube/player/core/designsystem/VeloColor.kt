package app.velotube.player.core.designsystem

import androidx.compose.ui.graphics.Color
import app.velotube.player.core.model.AccentKey

// Base Obsidian Dark surfaces (#09090B anchor)
val ObsidianBackground = Color(0xFF09090B)
val ObsidianSurface = Color(0xFF111114)
val ObsidianSurfaceContainerLowest = Color(0xFF050507)
val ObsidianSurfaceContainerLow = Color(0xFF131317)
val ObsidianSurfaceContainer = Color(0xFF18181D)
val ObsidianSurfaceContainerHigh = Color(0xFF222229)
val ObsidianSurfaceContainerHighest = Color(0xFF2C2C35)
val ObsidianOnSurface = Color(0xFFF4F4F5)
val ObsidianOnSurfaceVariant = Color(0xFFA1A1AA)
val ObsidianOutline = Color(0xFF3F3F46)
val ObsidianOutlineVariant = Color(0xFF27272A)

// Base Crisp Light surfaces (#F8FAFC anchor)
val CrispBackground = Color(0xFFF8FAFC)
val CrispSurface = Color(0xFFFFFFFF)
val CrispSurfaceContainerLowest = Color(0xFFFFFFFF)
val CrispSurfaceContainerLow = Color(0xFFF1F5F9)
val CrispSurfaceContainer = Color(0xFFE2E8F0)
val CrispSurfaceContainerHigh = Color(0xFFD5DCE6)
val CrispSurfaceContainerHighest = Color(0xFFCBD5E1)
val CrispOnSurface = Color(0xFF0F172A)
val CrispOnSurfaceVariant = Color(0xFF475569)
val CrispOutline = Color(0xFF64748B)
val CrispOutlineVariant = Color(0xFFCBD5E1)

// Fixed semantic extended colors
val SponsorGreen = Color(0xFF16A34A)
val AbLoopAmber = Color(0xFFD97706)
val LiveBadgeRed = Color(0xFFEF4444)
val MiniProgressTrackDark = Color(0x33FFFFFF)
val MiniProgressTrackLight = Color(0x260F172A)

data class AccentPalette(
    val primaryDark: Color,
    val onPrimaryDark: Color,
    val primaryContainerDark: Color,
    val onPrimaryContainerDark: Color,
    val primaryLight: Color,
    val onPrimaryLight: Color,
    val primaryContainerLight: Color,
    val onPrimaryContainerLight: Color,
)

fun accentPaletteFor(accentKey: AccentKey): AccentPalette = when (accentKey) {
    AccentKey.CRIMSON -> AccentPalette(
        primaryDark = Color(0xFFFF5252),
        onPrimaryDark = Color(0xFF2D0004),
        primaryContainerDark = Color(0xFF7F1D1D),
        onPrimaryContainerDark = Color(0xFFFFDAD6),
        primaryLight = Color(0xFFDC2626),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFEE2E2),
        onPrimaryContainerLight = Color(0xFF450A0A),
    )

    AccentKey.AMBER -> AccentPalette(
        primaryDark = Color(0xFFFBBF24),
        onPrimaryDark = Color(0xFF2B1900),
        primaryContainerDark = Color(0xFF78350F),
        onPrimaryContainerDark = Color(0xFFFEF3C7),
        primaryLight = Color(0xFFD97706),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFEF3C7),
        onPrimaryContainerLight = Color(0xFF451A03),
    )

    AccentKey.SKY -> AccentPalette(
        primaryDark = Color(0xFF38BDF8),
        onPrimaryDark = Color(0xFF002436),
        primaryContainerDark = Color(0xFF0C4A6E),
        onPrimaryContainerDark = Color(0xFFE0F2FE),
        primaryLight = Color(0xFF0284C7),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFE0F2FE),
        onPrimaryContainerLight = Color(0xFF082F49),
    )

    AccentKey.EMERALD -> AccentPalette(
        primaryDark = Color(0xFF34D399),
        onPrimaryDark = Color(0xFF002619),
        primaryContainerDark = Color(0xFF064E3B),
        onPrimaryContainerDark = Color(0xFFD1FAE5),
        primaryLight = Color(0xFF059669),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFD1FAE5),
        onPrimaryContainerLight = Color(0xFF022C22),
    )

    AccentKey.VIOLET -> AccentPalette(
        primaryDark = Color(0xFFA78BFA),
        onPrimaryDark = Color(0xFF20005E),
        primaryContainerDark = Color(0xFF4C1D95),
        onPrimaryContainerDark = Color(0xFFEDE9FE),
        primaryLight = Color(0xFF7C3AED),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFEDE9FE),
        onPrimaryContainerLight = Color(0xFF2E1065),
    )
}
