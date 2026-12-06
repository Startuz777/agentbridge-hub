package com.ridmark.agentbridgehub.ui.thetheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/**
 * AgentBridge Hub color palette — dark theme (OLED-friendly).
 *
 * Project standard:
 *   - Background:        #0E1116
 *   - Surface / cards:   #161B22
 *   - Surface (raised):  #1F2630
 *   - Accent:            #10B981 (emerald)
 */
object Colors {
    val Background = Color(0xFF0E1116)
    val Surface = Color(0xFF161B22)
    val SurfaceRaised = Color(0xFF1F2630)

    val Accent = Color(0xFF10B981)
    val AccentContainer = Color(0xFF0D9488)

    val OnSurface = Color(0xFFE6EDF3)
    val OnSurfaceVariant = Color(0xFF8B949E)
    val Outline = Color(0xFF30363D)
    val OutlineVariant = Color(0xFF21262D)

    val Error = Color(0xFFF85149)
    val Success = Color(0xFF3FB950)
    val Warning = Color(0xFFD29922)
}

private val Primary = Colors.Accent
private val PrimaryContainer = Colors.AccentContainer
private val Secondary = Color(0xFF238636)
private val SecondaryContainer = Color(0xFF1D6B23)

/** Dark Material3 color scheme for the whole app. */
val DarkColorScheme = darkColorScheme(
    primary = Primary,
    primaryContainer = PrimaryContainer,
    secondary = Secondary,
    secondaryContainer = SecondaryContainer,
    tertiary = Primary,
    tertiaryContainer = PrimaryContainer,
    error = Colors.Error,
    errorContainer = Color(0xFF7A1F1C),
    background = Colors.Background,
    surface = Colors.Surface,
    surfaceDim = Colors.Background,
    surfaceBright = Colors.SurfaceRaised,
    surfaceContainer = Colors.Surface,
    surfaceContainerHigh = Colors.SurfaceRaised,
    surfaceContainerHighest = Color(0xFF2D3440),
    onPrimary = Color(0xFF0F172A),
    onPrimaryContainer = Colors.OnSurface,
    onSecondary = Color(0xFFFFFFFF),
    onSecondaryContainer = Colors.OnSurface,
    onTertiary = Color(0xFF0F172A),
    onTertiaryContainer = Colors.OnSurface,
    onError = Color(0xFFFFFFFF),
    onErrorContainer = Color(0xFFFFFEFA),
    onBackground = Colors.OnSurface,
    onSurface = Colors.OnSurface,
    onSurfaceVariant = Colors.OnSurfaceVariant,
    outline = Colors.Outline,
    outlineVariant = Colors.OutlineVariant,
    shadow = Color.Black,
    scrim = Color.Black,
    inverseSurface = Colors.OnSurface,
    inverseOnSurface = Colors.Background,
    inversePrimary = Primary,
)