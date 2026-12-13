package com.ridmark.agentbridgehub.ui.composers

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import com.ridmark.agentbridgehub.BuildConfig
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ridmark.agentbridgehub.bridges.HubForegroundService
import com.ridmark.agentbridgehub.core.HubServerRuntime
import com.ridmark.agentbridgehub.core.OrchestratorBridge
import com.ridmark.agentbridgehub.data.AppDatabase
import com.ridmark.agentbridgehub.ui.navigation.HubTab
import com.ridmark.agentbridgehub.ui.screens.AgentsScreen
import com.ridmark.agentbridgehub.ui.screens.ChatScreen
import com.ridmark.agentbridgehub.ui.screens.HubOverviewScreen
import com.ridmark.agentbridgehub.ui.screens.AboutScreen
import com.ridmark.agentbridgehub.ui.screens.AutoReplyScreen
import com.ridmark.agentbridgehub.ui.screens.GroupScreen
import com.ridmark.agentbridgehub.ui.screens.GroupsScreen
import com.ridmark.agentbridgehub.ui.screens.ProviderScreen
import com.ridmark.agentbridgehub.ui.screens.ProvidersScreen
import com.ridmark.agentbridgehub.ui.screens.BridgesScreen
import com.ridmark.agentbridgehub.ui.screens.VoiceScreen

import com.ridmark.agentbridgehub.ui.screens.SchedulesScreen
import com.ridmark.agentbridgehub.ui.screens.SkillsScreen
import com.ridmark.agentbridgehub.ui.screens.SettingsMenuScreen
import com.ridmark.agentbridgehub.ui.screens.LogsScreen
import com.ridmark.agentbridgehub.ui.screens.ToolJournalScreen
import com.ridmark.agentbridgehub.ui.screens.KanbanScreen
import com.ridmark.agentbridgehub.ui.screens.TerminalScreen
import com.ridmark.agentbridgehub.ui.screens.WorkspaceScreen
import com.ridmark.agentbridgehub.ui.screens.StorageScreen
import com.ridmark.agentbridgehub.ui.screens.BackupScreen
import com.ridmark.agentbridgehub.data.ThemePrefs
import com.ridmark.agentbridgehub.ui.theme.AgentBridgeHubTheme

/**
 * Launcher activity of AgentBridge Hub.
 *
 * Declared in AndroidManifest.xml as `.ui.composers.MainActivity`; its absence in the
 * release APK (commits after 39c0945) was the ClassNotFoundException on startup.
 *
 * Commit 20 turns this from a single dashboard screen into a four-section app:
 *   - «Хаб»      overview: server status + start/stop, counters, latest activity;
 *   - «Чат»      message feed and composer for one agent (or all agents, read-only);
 *   - «Агенты»   agent registry with detail, block toggle and chat shortcut;
 *   - «Настройки» addresses, port, endpoint list, version/package/prefix.
 *
 * The foreground service ([HubForegroundService]) still owns the Ktor server; the UI only
 * observes [HubServerRuntime] and the Room flows.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        setContent {
            // The theme used to be dark-only; it now follows the system unless the user pinned
            // light or dark in Settings -> Тема оформления.
            val themeMode by ThemePrefs.mode.collectAsState()
            val dark = when (themeMode) {
                ThemePrefs.Mode.LIGHT -> false
                ThemePrefs.Mode.DARK -> true
                ThemePrefs.Mode.SYSTEM -> isSystemInDarkTheme()
            }
            AgentBridgeHubTheme(darkTheme = dark) {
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

/**
 * Host of the whole app: app bar, bottom navigation and the four screens.
 *
 * All Room flows are collected once here and handed down, so switching tabs never re-queries
 * or loses state.
 */
@Composable
private fun HubRoot() {
    val context = LocalContext.current
    val database = remember(context) { AppDatabase.getInstance(context) }
    val bridge = remember(database) { OrchestratorBridge(database) }
    val status by HubServerRuntime.status.collectAsState()
    val autoOfflineCount by HubServerRuntime.autoOfflineCount.collectAsState()

    var route by rememberSaveable { mutableStateOf(HubTab.OVERVIEW.route) }
    val tab = HubTab.fromRoute(route)

    // Sub-navigation of «Настройки»: null section = the menu, a provider id = its detail screen.
    // Kept as two plain strings instead of a back stack so the whole thing survives rotation.
    var settingsSection by rememberSaveable { mutableStateOf<String?>(null) }
    var openProviderId by rememberSaveable { mutableStateOf<String?>(null) }
    var openGroupId by rememberSaveable { mutableStateOf<String?>(null) }

    // System back inside settings steps one level up before it leaves the app.
    BackHandler(
        enabled = tab == HubTab.SETTINGS &&
            (settingsSection != null || openProviderId != null || openGroupId != null)
    ) {
        when {
            openProviderId != null -> openProviderId = null
            openGroupId != null -> openGroupId = null
            else -> settingsSection = null
        }
    }

    // Selection of the chat screen, hoisted so "Агенты → Открыть чат" can target an agent.
    var chatAgent by rememberSaveable { mutableStateOf<String?>(null) }

    val agents by database.agentKeyDao().getAllAgentsFlow().collectAsState(initial = emptyList())
    val messages by database.messageDao().getRecentMessagesFlow().collectAsState(initial = emptyList())
    val agentCount by database.agentKeyDao().countFlow().collectAsState(initial = 0)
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

    // Android 15+ enforces edge-to-edge for apps targeting SDK 35+, so `adjustResize` no longer
    // moves the content: the IME inset must be consumed by the app itself. Without this the chat
    // composer stayed behind the keyboard and the user could not see what they were typing.
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tab == HubTab.SETTINGS &&
                        (settingsSection != null || openProviderId != null || openGroupId != null)
                    ) {
                        // Выход из любого раздела настроек всегда есть в шапке — независимо от того,
                        // нарисовал ли сам экран раздела свою кнопку «назад».
                        TextButton(
                            onClick = {
                                when {
                                    openProviderId != null -> openProviderId = null
                                    openGroupId != null -> openGroupId = null
                                    else -> settingsSection = null
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp)
                        ) { Text("‹", style = MaterialTheme.typography.headlineSmall) }
                    }
                    // Заголовок шапки — имя открытого раздела: раньше всегда стояло «Настройки».
                    val headerTitle = when {
                        tab != HubTab.SETTINGS -> tab.title
                        openProviderId != null -> "Провайдер"
                        openGroupId != null -> "Группа моделей"
                        settingsSection != null -> HubTab.SECTION_TITLES[settingsSection] ?: tab.title
                        else -> tab.title
                    }
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})" +
                        " · порт ${status.port} · " +
                        (if (status.running) "сервер запущен" else "сервер остановлен"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        bottomBar = {
            // While the keyboard is up the navigation bar would sit between the composer and the
            // keyboard, so it steps aside: the composer then rests directly on the keyboard.
            if (!imeVisible) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    HubTab.entries.forEach { entry ->
                        NavigationBarItem(
                            selected = entry == tab,
                            onClick = { route = entry.route },
                            icon = { Icon(imageVector = entry.icon, contentDescription = entry.label) },
                            label = { Text(entry.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding).imePadding()) {
            when (tab) {
                HubTab.OVERVIEW -> HubOverviewScreen(
                    status = status,
                    agents = agents,
                    messages = messages,
                    agentCount = agentCount,
                    messageCount = messageCount,
                    autoOfflineCount = autoOfflineCount,
                    onStart = {
                        runCatching { HubForegroundService.start(context) }
                            .onFailure {
                                HubServerRuntime.markFailed(it.message ?: "foreground_service_start_failed")
                            }
                    },
                    onStop = { runCatching { HubForegroundService.stop(context) } }
                )

                HubTab.CHAT -> ChatScreen(
                    agents = agents,
                    selectedAgent = chatAgent,
                    onSelectAgent = { chatAgent = it },
                    database = database,
                    bridge = bridge
                )

                HubTab.AGENTS -> AgentsScreen(
                    agents = agents,
                    status = status,
                    bridge = bridge,
                    onOpenChat = { agentKey ->
                        chatAgent = agentKey
                        route = HubTab.CHAT.route
                    }
                )

                HubTab.SETTINGS -> {
                    val section = settingsSection
                    val providerId = openProviderId
                    val groupId = openGroupId
                    when {
                        // A detail screen wins over its list: it is only reachable from that list.
                        providerId != null -> ProviderScreen(
                            providerId = providerId,
                            onBack = { openProviderId = null }
                        )

                        groupId != null -> GroupScreen(
                            groupId = groupId,
                            onBack = { openGroupId = null }
                        )

                        section == "providers" -> ProvidersScreen(
                            onBack = { settingsSection = null },
                            onOpenProvider = { openProviderId = it }
                        )

                        section == "autoreply" -> AutoReplyScreen(
                            status = status,
                            onBack = { settingsSection = null },
                            onOpenProviders = { settingsSection = "providers" },
                            onOpenGroups = { settingsSection = "groups" },
                            onOpenAgents = {
                                settingsSection = null
                                route = HubTab.AGENTS.route
                            }
                        )

                        section == "groups" -> GroupsScreen(
                            onBack = { settingsSection = null },
                            onOpenGroup = { openGroupId = it }
                        )

                        section == "backup" -> BackupScreen(
                            database = database,
                            onBack = { settingsSection = null }
                        )

                        section == "storage" -> StorageScreen(
                            database = database,
                            onBack = { settingsSection = null },
                            onWiped = {
                                // A full reset emptied every table and every preference, so any
                                // screen-level selection that pointed at the old data goes too.
                                settingsSection = null
                                openProviderId = null
                                openGroupId = null
                                chatAgent = null
                            }
                        )

                        section == "bridges" -> BridgesScreen(onBack = { settingsSection = null })

                        section == "voice" -> VoiceScreen(onBack = { settingsSection = null })

                        section == "logs" -> LogsScreen(onBack = { settingsSection = null })

                        section == "tools" -> ToolJournalScreen(onBack = { settingsSection = null })

                        section == "workspace" -> WorkspaceScreen(onBack = { settingsSection = null })

                        section == "kanban" -> KanbanScreen(onBack = { settingsSection = null })

                        section == "terminal" -> TerminalScreen(onBack = { settingsSection = null })
                        section == "skills" -> SkillsScreen(onBack = { settingsSection = null })
                        section == "schedule" -> SchedulesScreen(onBack = { settingsSection = null })

                        section == "about" -> AboutScreen(onBack = { settingsSection = null })

                        else -> SettingsMenuScreen(
                            status = status,
                            onOpenProviders = { settingsSection = "providers" },
                            onOpenGroups = { settingsSection = "groups" },
                            onOpenAutoReply = { settingsSection = "autoreply" },
                            onOpenBridges = { settingsSection = "bridges" },
                            onOpenVoice = { settingsSection = "voice" },
                            onOpenStorage = { settingsSection = "storage" },
                            onOpenBackup = { settingsSection = "backup" },
                            onOpenLogs = { settingsSection = "logs" },
                            onOpenTools = { settingsSection = "tools" },
                            onOpenWorkspace = { settingsSection = "workspace" },
                            onOpenKanban = { settingsSection = "kanban" },
                            onOpenTerminal = { settingsSection = "terminal" },
                            onOpenSkills = { settingsSection = "skills" },
                            onOpenSchedules = { settingsSection = "schedule" },
                            onOpenAbout = { settingsSection = "about" }
                        )
                    }
                }
            }
        }
    }
}
