package com.ridmark.agentbridgehub.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.TextStyle
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * AgentBridge Hub Material 3 theme.
 *
 * Uses a custom dark color scheme (DarkColorScheme) rather than the system
 * dynamic color scheme, so that the UI stays consistent across devices.
 */
@Composable
fun AgentBridgeHubTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) {
        DarkColorScheme
    } else {
        lightColorScheme(
            primary = Color(0xFF10B981),
            secondary = Color(0xFF238636),
            background = Color(0xFFFFFFFF),
            surface = Color(0xFFF6F8FA),
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = DefaultTypography,
        shapes = DefaultShapes,
        content = content
    )
}

private val DefaultTypography = Typography(
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp),
    headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 40.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp),
)

private val DefaultShapes = Shapes(
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(16.dp),
)

@Composable fun PlaceholderThemeContent(content: @Composable () -> Unit) = content
