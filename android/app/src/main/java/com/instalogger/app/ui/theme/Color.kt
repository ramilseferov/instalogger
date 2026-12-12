package com.instalogger.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Primary brand & Instagram semantic accents
val AccentBlue = Color(0xFF0095F6)
val AccentBlueDark = Color(0xFF0074CC)
val AccentBlueLight = Color(0xFFE0F1FF)
val AccentBlueSubtleLight = Color(0xFFEAF5FF)
val AccentBlueSubtleDark = Color(0xFF102438)

// Instagram-authentic semantic tokens
val InstagramLikeRed = Color(0xFFFF3040)
val InstagramVerifiedBlue = Color(0xFF0095F6)
val InstagramVanishedRose = Color(0xFFE11D48)
val InstagramVanishedSoft = Color(0xFFFB7185)
val InstagramOverlayScrim = Color(0xCC000000)
val InstagramTileScrim = Color(0x8A000000)
val InstagramViewerChromeDark = Color(0xFF121316)

val InstagramStoryGradientColors = listOf(
    Color(0xFFFEDA75),
    Color(0xFFFA7E1E),
    Color(0xFFD62976),
    Color(0xFF962FBF),
    Color(0xFF4F5BD5)
)

val InstagramStoryGradientBrush: Brush = Brush.linearGradient(InstagramStoryGradientColors)

val InstagramVanishedGradientBrush: Brush = Brush.linearGradient(
    listOf(InstagramVanishedRose, InstagramVanishedSoft)
)

// Modern Minimal Instagram Light surfaces
val BackgroundLight = Color(0xFFFAFAFA)
val SurfaceLight = Color(0xFFFFFFFF)
val SurfaceVariantLight = Color(0xFFF2F2F4)
val SurfaceContainerLowestLight = Color(0xFFFFFFFF)
val SurfaceContainerLowLight = Color(0xFFFAFAFC)
val SurfaceContainerLight = Color(0xFFF4F4F6)
val SurfaceContainerHighLight = Color(0xFFEBEBEF)
val SurfaceContainerHighestLight = Color(0xFFE2E2E8)
val TextPrimaryLight = Color(0xFF0F1114)
val TextSecondaryLight = Color(0xFF737373)
val BorderLight = Color(0xFFE6E6EA)
val HairlineBorderLight = Color(0x18000000)

// Modern Minimal Instagram Dark surfaces
val BackgroundDark = Color(0xFF0A0A0C)
val SurfaceDark = Color(0xFF121316)
val SurfaceVariantDark = Color(0xFF1E2025)
val SurfaceContainerLowestDark = Color(0xFF070709)
val SurfaceContainerLowDark = Color(0xFF111215)
val SurfaceContainerDark = Color(0xFF17181C)
val SurfaceContainerHighDark = Color(0xFF202228)
val SurfaceContainerHighestDark = Color(0xFF2A2C34)
val TextPrimaryDark = Color(0xFFF5F5F7)
val TextSecondaryDark = Color(0xFFA2A5AE)
val BorderDark = Color(0xFF262830)
val HairlineBorderDark = Color(0x22FFFFFF)

// Status tokens
val StatusGreen = Color(0xFF10B981)
val StatusGreenLight = Color(0xFFE6F4EA)
val StatusGreenDark = Color(0xFF064E3B)
val StatusGreenSubtleDark = Color(0xFF112920)

val StatusAmber = Color(0xFFF59E0B)
val StatusAmberLight = Color(0xFFFEF3C7)
val StatusAmberDark = Color(0xFF78350F)
val StatusAmberSubtleDark = Color(0xFF33200B)

val StatusRed = Color(0xFFFF3040)
val StatusRedLight = Color(0xFFFEE2E2)
val StatusRedDark = Color(0xFF7F1D1D)
val StatusRedSubtleDark = Color(0xFF351212)

val AccentViolet = Color(0xFF8B5CF6)
val AccentCyan = Color(0xFF06B6D4)
