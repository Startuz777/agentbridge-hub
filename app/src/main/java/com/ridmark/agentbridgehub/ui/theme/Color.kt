package com.ridmark.agentbridgehub.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * AgentBridge Hub palette.
 *
 * Project standard (dark, OLED friendly):
 *   - Background: #0E1116
 *   - Surface:    #161B22
 *   - Raised:     #1F2630
 *   - Accent:     #10B981 (emerald)
 *
 * NOTE: this file used to be declared in the wrong package (`ui.thetheme`), which
 * prevented the theme from compiling together with `ui.theme.Theme`. It now lives
 * in `ui.theme`, matching its directory and the `Theme.kt` consumer.
 */
object HubColors {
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

/** Dark Material 3 color scheme used by the whole app. */
val DarkColors = darkColorScheme(
    primary = HubColors.Accent,
    onPrimary = Color(0xFF0F172A),
    primaryContainer = HubColors.AccentContainer,
    onPrimaryContainer = HubColors.OnSurface,
    secondary = Color(0xFF238636),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF1D6B23),
    onSecondaryContainer = HubColors.OnSurface,
    tertiary = HubColors.Accent,
    onTertiary = Color(0xFF0F172A),
    background = HubColors.Background,
    onBackground = HubColors.OnSurface,
    surface = HubColors.Surface,
    onSurface = HubColors.OnSurface,
    surfaceVariant = HubColors.SurfaceRaised,
    onSurfaceVariant = HubColors.OnSurfaceVariant,
    error = HubColors.Error,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF7A1F1C),
    onErrorContainer = Color(0xFFFFFEFA),
    outline = HubColors.Outline,
    outlineVariant = HubColors.OutlineVariant
)

/** Light fallback scheme (kept so the app stays readable if the system forces light). */
val LightColors = lightColorScheme(
    primary = HubColors.Accent,
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF238636),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0E1116),
    surface = Color(0xFFF6F8FA),
    onSurface = Color(0xFF0E1116),
    surfaceVariant = Color(0xFFEDEFF2),
    onSurfaceVariant = Color(0xFF57606A),
    error = HubColors.Error,
    onError = Color(0xFFFFFFFF),
    outline = Color(0xFFD0D7DE)
)