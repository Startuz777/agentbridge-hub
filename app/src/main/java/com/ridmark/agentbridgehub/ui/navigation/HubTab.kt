package com.ridmark.agentbridgehub.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Top-level destinations of the hub.
 *
 * `route` is a stable string id: the bottom bar switches on it, and screens can ask the
 * host to navigate (e.g. the agents screen jumps straight into the chat with one agent).
 * The set is deliberately small — four sections covering the whole app.
 */
enum class HubTab(
    /** Caption under the bottom-bar icon. */
    val label: String,
    /** Icon shown in the bottom bar. */
    val icon: ImageVector,
    /** Stable route id. */
    val route: String,
    /** Title shown in the app bar. */
    val title: String
) {
    OVERVIEW("Хаб", Icons.Filled.Home, "overview", "AgentBridge Hub"),
    CHAT("Чат", Icons.Filled.Chat, "chat", "Чат с агентами"),
    AGENTS("Агенты", Icons.Filled.Storage, "agents", "Агенты и задачи"),
    SETTINGS("Настройки", Icons.Filled.Settings, "settings", "Настройки");

    companion object {
        /** Человеческие имена разделов настроек: их показывает шапка вместо общего «Настройки». */
        val SECTION_TITLES: Map<String, String> = mapOf(
            "providers" to "Провайдеры моделей",
            "autoreply" to "Авто-ответ агента",
            "groups" to "Группы моделей",
            "network" to "Доступ по сети",
            "backup" to "Резервная копия",
            "storage" to "Хранилище",
            "bridges" to "Мосты с системой",
            "voice" to "Голос и распознавание",
            "logs" to "Логи хаба",
            "tools" to "Журнал инструментов",
            "workspace" to "Рабочее пространство",
            "kanban" to "Доска задач",
            "terminal" to "Терминал",
            "skills" to "Навыки",
            "schedule" to "Расписания",
            "about" to "О приложении"
        )

        /** Resolves a route back to a tab; unknown routes fall back to the overview. */
        fun fromRoute(route: String?): HubTab =
            entries.firstOrNull { it.route == route } ?: OVERVIEW
    }
}
