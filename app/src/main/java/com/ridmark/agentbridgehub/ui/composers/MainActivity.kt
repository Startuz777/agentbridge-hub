package com.ridmark.agentbridgehub.ui.composers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ridmark.agentbridgehub.BuildConfig
import com.ridmark.agentbridgehub.bridges.HubForegroundService
import com.ridmark.agentbridgehub.core.HubServerRuntime
import com.ridmark.agentbridgehub.core.HubServerStatus
import com.ridmark.agentbridgehub.data.AgentKey
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.data.Message
import com.ridmark.agentbridgehub.data.Task
import com.ridmark.agentbridgehub.core.HubKeys
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.ui.theme.AgentBridgeHubTheme
import com.ridmark.agentbridgehub.ui.theme.HubColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

/**
 * Launcher activity of AgentBridge Hub.
 *
 * Declared in AndroidManifest.xml as `.ui.composers.MainActivity`; its absence in the
 * release APK (commits after 39c0945) was the ClassNotFoundException on startup.
 *
 * The screen is a single-activity Compose hub:
 *   - live status of the embedded server (port / LAN URL / state) with start-stop control;
 *   - agents registered in Room;
 *   - recent tasks and messages coming from Room (written by /agent/{key}/messages);
 *   - a settings pane with the real endpoint list.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        setContent {
            AgentBridgeHubTheme {
                HubRoot()
            }
        }
    }

    /**
     * Android 13+ needs a runtime grant for POST_NOTIFICATIONS before the foreground
     * service notification becomes visible. The service still runs without it.
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST_CODE
            )
        }
    }

    private companion object {
        const val NOTIFICATION_PERMISSION_REQUEST_CODE = 1001
    }
}

private enum class HubTab { HUB, SETTINGS }

private val timestampFormat = SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault())

private fun formatTimestamp(instant: Instant?): String =
    if (instant == null || instant.toEpochMilli() <= 0L) "—" else timestampFormat.format(Date.from(instant))

@Composable
private fun HubRoot() {
    val context = LocalContext.current
    val database = remember(context) { AppDatabase.getInstance(context) }
    val status by HubServerRuntime.status.collectAsState()
    var tab by remember { mutableStateOf(HubTab.HUB) }

    val bridge = remember(database) { OrchestratorBridge(database) }
    val scope = rememberCoroutineScope()

    val agents by database.agentKeyDao().getAllAgentsFlow().collectAsState(initial = emptyList())
    val tasks by database.taskDao().getRecentTasksFlow().collectAsState(initial = emptyList())
    val messages by database.messageDao().getRecentMessagesFlow().collectAsState(initial = emptyList())
    val agentCount by database.agentKeyDao().countFlow().collectAsState(initial = 0)
    val taskCount by database.taskDao().countFlow().collectAsState(initial = 0)
    val messageCount by database.messageDao().countFlow().collectAsState(initial = 0)

    // The server is owned by the foreground service: start it once the UI is on screen.
    LaunchedEffect(Unit) {
        if (!HubServerRuntime.status.value.running) {
            try {
                HubForegroundService.start(context)
            } catch (t: Throwable) {
                HubServerRuntime.markFailed(t.message ?: "foreground_service_start_failed")
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            HubTopBar(tab) {
                tab = if (tab == HubTab.HUB) HubTab.SETTINGS else HubTab.HUB
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (tab == HubTab.HUB) {
                HubContent(
                    status = status,
                    agents = agents,
                    tasks = tasks,
                    messages = messages,
                    agentCount = agentCount,
                    taskCount = taskCount,
                    messageCount = messageCount,
                    onStart = {
                        runCatching { HubForegroundService.start(context) }
                            .onFailure { HubServerRuntime.markFailed(it.message ?: "foreground_service_start_failed") }
                    },
                    onStop = { runCatching { HubForegroundService.stop(context) } },
                    onToggleBlock = { agent ->
                        val blocked = agent.status == OrchestratorBridge.STATUS_BLOCKED
                        scope.launch { bridge.setBlocked(agent.agentId, !blocked) }
                    }
                )
            } else {
                SettingsContent(status = status, context = context)
            }
        }
    }
}

@Composable
private fun HubTopBar(tab: HubTab, onToggleTab: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (tab == HubTab.HUB) "AgentBridge Hub" else "Настройки",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onToggleTab) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = if (tab == HubTab.HUB) "Настройки" else "Назад к хабу",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun HubContent(
    status: HubServerStatus,
    agents: List<AgentKey>,
    tasks: List<Task>,
    messages: List<Message>,
    agentCount: Int,
    taskCount: Int,
    messageCount: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onToggleBlock: (AgentKey) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { ServerCard(status = status, onStart = onStart, onStop = onStop) }

        item { SectionTitle("Агенты", agentCount) }
        if (agents.isEmpty()) {
            item { EmptyRow("Нет подключённых агентов. Выдайте агенту URL из настроек.") }
        } else {
            items(agents, key = { it.id }) { agent ->
                AgentRow(agent = agent, onToggleBlock = { onToggleBlock(agent) })
            }
        }

        item { SectionTitle("Задачи", taskCount) }
        if (tasks.isEmpty()) {
            item { EmptyRow("Задач в базе нет.") }
        } else {
            items(tasks, key = { it.id }) { task -> TaskRow(task) }
        }

        item { SectionTitle("Сообщения", messageCount) }
        if (messages.isEmpty()) {
            item { EmptyRow("Сообщений в базе нет.") }
        } else {
            items(messages, key = { it.id }) { message -> MessageRow(message) }
        }
    }
}

@Composable
private fun ServerCard(status: HubServerStatus, onStart: () -> Unit, onStop: () -> Unit) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (status.running) HubColors.Success else HubColors.Error)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (status.running) "Сервер запущен" else "Сервер остановлен",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "порт ${status.port}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        KeyValueRow("LAN", status.lanUrl)
        KeyValueRow("Локально", status.localUrl)
        if (status.lastError != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Ошибка: ${status.lastError}",
                style = MaterialTheme.typography.bodySmall,
                color = HubColors.Error
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onStart,
                enabled = !status.running,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Запустить")
            }
            OutlinedButton(onClick = onStop, enabled = status.running) {
                Text("Остановить")
            }
        }
    }
}

@Composable
private fun AgentRow(agent: AgentKey, onToggleBlock: () -> Unit) {
    val blocked = agent.status == OrchestratorBridge.STATUS_BLOCKED
    val statusText = when {
        blocked -> "ЗАБЛОКИРОВАН"
        agent.isOnline -> "ОНЛАЙН"
        else -> "ОФФЛАЙН"
    }
    val statusColor = when {
        blocked -> HubColors.Error
        agent.isOnline -> HubColors.Success
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val maskedKey = agent.hubKeyMasked.ifBlank { "—" }
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = agent.displayName.ifBlank { agent.agentId },
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "id ${agent.agentId} · ключ $maskedKey",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "активность ${formatTimestamp(agent.lastSeenAt)} · проект ${agent.projectId}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        TextButton(onClick = onToggleBlock) {
            Text(if (blocked) "Разблокировать" else "Заблокировать")
        }
    }
}

@Composable
private fun TaskRow(task: Task) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = task.taskId,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = task.status,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "обновлено ${formatTimestamp(task.updatedAt)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MessageRow(message: Message) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = message.sender,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = formatTimestamp(message.timestamp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = message.content,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsContent(status: HubServerStatus, context: Context) {
    val hubKeySample = "${HubKeys.PREFIX}<your-key>"
    val baseUrl = status.lanUrl

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            InfoCard {
                Text(
                    text = "Сервер",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                KeyValueRow("Состояние", if (status.running) "запущен" else "остановлен")
                KeyValueRow("Порт", status.port.toString())
                KeyValueRow("LAN URL", baseUrl)
                KeyValueRow("Локально", status.localUrl)
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = { openUrl(context, "${status.localUrl}/health") }) {
                    Text("Открыть /health в браузере")
                }
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Эндпоинты агента",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                KeyValueRow("Режим", "Long-Polling / SSE via port ${status.port}")
                KeyValueRow("Проверка", "$baseUrl/health")
                KeyValueRow("Карточка", "$baseUrl/agent/<key>/card?hubKey=$hubKeySample")
                KeyValueRow("Long-poll", "$baseUrl/agent/<key>/poll?hubKey=$hubKeySample")
                KeyValueRow("SSE", "$baseUrl/agent/<key>/sse?hubKey=$hubKeySample")
                KeyValueRow("POST", "$baseUrl/agent/<key>/messages?hubKey=$hubKeySample")
                KeyValueRow("История", "$baseUrl/agent/<key>/messages?hubKey=$hubKeySample")
                KeyValueRow("Регистрация", "$baseUrl/agent/<key>/register?hubKey=$hubKeySample")
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Ключ должен начинаться с ${HubKeys.PREFIX} и привязывается к агенту при первой регистрации.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "WebSocket-эндпоинт не реализован: используйте long-polling или SSE.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            InfoCard {
                Text(
                    text = "Приложение",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                KeyValueRow("Версия", "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                KeyValueRow("Пакет", BuildConfig.APPLICATION_ID)
                KeyValueRow("Hub key prefix", HubKeys.PREFIX)
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun InfoCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(14.dp),
        content = content
    )
}

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun EmptyRow(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (t: Throwable) {
        // No browser installed / intent not handled — nothing to do here.
    }
}
