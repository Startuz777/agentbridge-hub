package com.ridmark.agentbridgehub.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/**
 * AgentBridge Hub Material 3 theme.
 *
 * The hub is designed as a dark console, so the dark scheme is the default
 * regardless of the system setting; [darkTheme] exists only for previews/tests.
 */
@Composable
fun AgentBridgeHubTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}