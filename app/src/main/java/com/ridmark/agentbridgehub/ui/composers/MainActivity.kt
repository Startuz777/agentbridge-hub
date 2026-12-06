package com.ridmark.agentbridgehub.ui.composers

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ridmark.agentbridgehub.R
import com.ridmark.agentbridgehub.ui.theme.AgentBridgeHubTheme

/**
 * Main entry activity for AgentBridge Hub.
 *
 * Displays the shell scaffold with the app bar and initial content area.
 * A lightweight placeholder screen is shown until project/task navigation is
 * implemented in subsequent commits.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AgentBridgeHubTheme {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(stringResource(R.string.app_name)) },
                            subtitle = { Text("v1.0.0 (build 1)") }
                        )
                    }
                ) {
                    AgentBridgeHubPlaceholder(modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

/**
 * Placeholder composer for Commit 1 skeleton.
 * Replaced with the real DashboardScreen / AgentHub UI in later commits.
 */
@Composable
fun AgentBridgeHubPlaceholder(modifier: Modifier = Modifier) {
    Text(
        text = "AgentBridge Hub — Запуск коммита 1",
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium
    )
}