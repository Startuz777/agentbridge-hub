package com.ridmark.agentbridgehub.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * AgentBridge Hub color palette — Dark theme primary (OLED-friendly).
 *
 * Surface: #0B0C10 (near-black, dark grey)
 * Primary: #1F6FEB (accent blue)
 * Secondary: #1C2128 (elevated surface)
 * OnPrimary: #FFFFFF
 * OnSurface: #E6EDF3
 */
object Colors {
    val DarkSurface = Color(0xFF0B0C10)
    val DarkSurfaceVariant = Color(0xFF161B22)
    val DarkPrimary = Color(0xFF1F6FEB)
    val DarkPrimaryVariant = Color(0xFF388BFD)
    val DarkSecondary = Color(0xFF238636) // green for success/positive
    val DarkSecondaryVariant = Color(0xFF2EA043)
    val DarkError = Color(0xFFF85149)
    val DarkOnPrimary = Color(0xFFFFFFFF)
    val DarkOnSurface = Color(0xFFE6EDF3)
    val DarkOnSurfaceVariant = Color(0xFF8B949E)
    val DarkOutline = Color(0xFF30363D)
    val DarkOutlineVariant = Color(0xFF21262D)
    val DarkBackground = Color(0xFF0D1117)
    val DarkSurfaceContainer = Color(0xFF1C2128)
    val DarkSurfaceContainerHigh = Color(0xFF21262D)
    val DarkSurfaceContainerHighest = Color(0xFF30363D)
}

private val DarkColorScheme = androidx.compose.material3.darkColorScheme(
    primary = Colors.DarkPrimary,
    primaryContainer = Colors.DarkPrimaryVariant,
    secondary = Colors.DarkSecondary,
    secondaryContainer = Colors.DarkSecondaryVariant,
    tertiary = Colors.DarkPrimary,
    tertiaryContainer = Colors.DarkPrimaryVariant,
    error = Colors.DarkError,
    errorContainer = Color(0xFF7A1F1C),
    background = Colors.DarkBackground,
    surface = Colors.DarkSurface,
    surfaceDim = Colors.DarkSurface,
    surfaceBright = Colors.DarkSurfaceVariant,
    surfaceContainer = Colors.DarkSurfaceContainer,
    surfaceContainerHigh = Colors.DarkSurfaceContainerHigh,
    surfaceContainerHighest = Colors.DarkSurfaceContainerHighest,
    onPrimary = Colors.DarkOnPrimary,
    onPrimaryContainer = Colors.DarkOnPrimary,
    onSecondary = Colors.DarkOnPrimary,
    onSecondaryContainer = Colors.DarkOnPrimary,
    onTertiary = Colors.DarkOnPrimary,
    onTertiaryContainer = Colors.DarkOnPrimary,
    onError = Colors.DarkOnPrimary,
    onErrorContainer = Colors.DarkOnPrimary,
    onBackground = Colors.DarkOnSurface,
    onSurface = Colors.DarkOnSurface,
    onSurfaceVariant = Colors.DarkOnSurfaceVariant,
    outline = Colors.DarkOutline,
    outlineVariant = Colors.DarkOutlineVariant,
    shadow = Color.Black,
    scrim = Color.Black,
    inverseSurface = Colors.DarkOnSurface,
    inverseOnSurface = Colors.DarkSurface,
    inversePrimary = Colors.DarkPrimary,
)

/** Default color scheme — dark only for this commit. */
val DefaultColorScheme = DarkColorScheme